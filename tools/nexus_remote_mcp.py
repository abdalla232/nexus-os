"""Owner-requested public HTTPS MCP catalog probe. No tool invocation or credentials."""
import http.client
import hashlib
import ipaddress
import json
import re
import socket
import ssl
import time
from urllib.parse import urlsplit

MAX_BODY = 128 * 1024
VERSIONS = ("2025-11-25", "2025-06-18", "2025-03-26")
HOST = re.compile(r"(?:[a-zA-Z0-9](?:[a-zA-Z0-9-]{0,61}[a-zA-Z0-9])?\.)+[a-zA-Z][a-zA-Z0-9-]{0,62}\Z")
PATH = re.compile(r"/[A-Za-z0-9._~/-]{0,511}\Z")
TOOL = re.compile(r"[A-Za-z0-9_.-]{1,128}\Z")

def endpoint(url):
    if not isinstance(url, str) or not 1 <= len(url) <= 768 or not url.isascii() or any(c.isspace() or ord(c)<32 for c in url):
        raise ValueError("MCP_URL")
    p = urlsplit(url)
    host = p.hostname
    if (p.scheme != "https" or not host or not HOST.fullmatch(host)
            or p.netloc.lower() not in (host, host + ":443") or p.query or p.fragment
            or "?" in url or "#" in url or not PATH.fullmatch(p.path or "/")
            or any(part in (".", "..") for part in p.path.split("/"))
            or host.endswith((".local", ".localhost", ".internal", ".onion", ".test"))):
        raise ValueError("MCP_URL")
    return host, p.path or "/"

def public_address(address):
    ip = ipaddress.ip_address(address)
    if not ip.is_global or ip.is_multicast or ip.is_reserved or ip.is_loopback or ip.is_link_local:
        raise ValueError("MCP_ADDRESS_BLOCKED")
    if ip.version == 6 and (ip.ipv4_mapped or ip.sixtofour or ip.teredo or ip in ipaddress.ip_network("64:ff9b::/96") or ip in ipaddress.ip_network("64:ff9b:1::/48")):
        raise ValueError("MCP_ADDRESS_BLOCKED")
    return str(ip)

def resolve(host):
    rows = socket.getaddrinfo(host, 443, type=socket.SOCK_STREAM, proto=socket.IPPROTO_TCP)
    addresses = [public_address(row[4][0]) for row in rows]
    if not addresses:
        raise ValueError("MCP_DNS")
    return addresses[0]

class PinnedHTTPS(http.client.HTTPSConnection):
    def __init__(self, host, address, timeout):
        super().__init__(host, port=443, timeout=timeout, context=ssl.create_default_context())
        self.address = public_address(address)

    def connect(self):
        # Connect to the checked IP, retain original DNS name for certificate validation/SNI.
        raw = socket.create_connection((self.address, 443), self.timeout)
        try:
            self.sock = self._context.wrap_socket(raw, server_hostname=self.host)
        except BaseException:
            raw.close()
            raise

class Transport:
    def __init__(self, url):
        self.host, self.path = endpoint(url)
        self.address = resolve(self.host)
        self.deadline = time.monotonic() + 20
        self.version = VERSIONS[0]
        self.session = None

    def exchange(self, method, message=None):
        remaining = self.deadline - time.monotonic()
        if remaining <= 0:
            raise TimeoutError("MCP_TIMEOUT")
        conn = PinnedHTTPS(self.host, self.address, min(5, remaining))
        headers = {"Accept": "application/json, text/event-stream", "MCP-Protocol-Version": self.version,
                   "User-Agent": "Nexus-MCP-Catalog/1"}
        if self.session:
            headers["Mcp-Session-Id"] = self.session
        body = None
        if message is not None:
            body = json.dumps(message, separators=(",", ":")).encode()
            headers["Content-Type"] = "application/json"
        try:
            conn.request(method, self.path, body=body, headers=headers)
            response = conn.getresponse()
            if method == "DELETE":
                return None
            if message is not None and "id" not in message:
                if response.status != 202:
                    raise ValueError("MCP_NOTIFICATION")
                return None
            if response.status != 200:
                raise ValueError("MCP_HTTP")
            if response.headers.get_content_type() != "application/json":
                raise ValueError("MCP_JSON_RESPONSE_REQUIRED")
            session = response.getheader("Mcp-Session-Id")
            if session is not None:
                if not re.fullmatch(r"[!-~]{1,256}", session) or (self.session and self.session != session):
                    raise ValueError("MCP_SESSION")
                self.session = session
            length = response.getheader("Content-Length")
            if length is not None and not 0 < int(length) <= MAX_BODY:
                raise ValueError("MCP_RESPONSE_LIMIT")
            data = bytearray()
            while len(data) <= MAX_BODY:
                if time.monotonic() > self.deadline:
                    raise TimeoutError("MCP_TIMEOUT")
                chunk = response.read1(min(8192, MAX_BODY + 1 - len(data)))
                if not chunk:
                    break
                data.extend(chunk)
            if not 0 < len(data) <= MAX_BODY:
                raise ValueError("MCP_RESPONSE_LIMIT")
            return json.loads(data)
        finally:
            conn.close()

    def close(self):
        if self.session:
            try:
                self.exchange("DELETE")
            except (OSError, ValueError, http.client.HTTPException):
                pass

def request(transport, identifier, method, params):
    response = transport.exchange("POST", {"jsonrpc":"2.0", "id":identifier, "method":method, "params":params})
    if (not isinstance(response, dict) or response.get("jsonrpc") != "2.0"
            or type(response.get("id")) is not int or response["id"] != identifier
            or "error" in response or not isinstance(response.get("result"), dict)):
        raise ValueError("MCP_RPC")
    return response["result"]

def text(value, limit):
    return " ".join(value.split())[:limit] if isinstance(value, str) else ""

def probe(url, transport_factory=Transport):
    endpoint(url)
    transport = transport_factory(url)
    try:
        init = request(transport, 1, "initialize", {"protocolVersion":VERSIONS[0], "capabilities":{},
            "clientInfo":{"name":"Nexus Catalog", "version":"1"}})
        version = init.get("protocolVersion")
        if version not in VERSIONS or not isinstance(init.get("capabilities"), dict) or not isinstance(init["capabilities"].get("tools"), dict):
            raise ValueError("MCP_VERSION_OR_TOOLS")
        transport.version = version
        transport.exchange("POST", {"jsonrpc":"2.0","method":"notifications/initialized"})
        listing = request(transport, 2, "tools/list", {})
        tools = listing.get("tools")
        if not isinstance(tools, list):
            raise ValueError("MCP_TOOLS")
        rows = []
        names = set()
        for tool in tools[:20]:
            if not isinstance(tool, dict) or not isinstance(tool.get("name"), str) or not TOOL.fullmatch(tool["name"]) or tool["name"] in names:
                raise ValueError("MCP_TOOL_NAME")
            schema = tool.get("inputSchema")
            if not isinstance(schema, dict) or schema.get("type") != "object":
                raise ValueError("MCP_SCHEMA")
            serialized = json.dumps(schema, ensure_ascii=True, sort_keys=True, allow_nan=False, separators=(",",":"))
            names.add(tool["name"])
            annotations = tool.get("annotations")
            rows.append({"name":tool["name"], "description":text(tool.get("description"), 300),
                         "read_only_hint":isinstance(annotations,dict) and annotations.get("readOnlyHint") is True,
                         "definition_sha256":hashlib.sha256(json.dumps(tool,sort_keys=True,ensure_ascii=True,allow_nan=False,separators=(",",":")).encode()).hexdigest(),
                         "schema":serialized if len(serialized)<=4096 else None})
        info = init.get("serverInfo")
        return {"schema":"nexus-remote-mcp-catalog-v1", "url":url, "protocol":version,
                "server":text(info.get("name"),100) if isinstance(info,dict) else "",
                "observed_at":int(time.time()), "tools":rows,
                "partial":len(tools)>20 or bool(listing.get("nextCursor")),
                "execution_enabled":False}
    finally:
        transport.close()
