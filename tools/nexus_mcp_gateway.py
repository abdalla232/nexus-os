"""Explicit owner-reviewed remote MCP calls. Never infer safety from tool hints."""
import hashlib
import json
import os
import re
import stat
from pathlib import Path
from nexus_remote_mcp import endpoint, TOOL, Transport, VERSIONS, request

MAX_MANIFEST = 32768
MAX_RESULT = 12000
ID = re.compile(r"[a-z0-9][a-z0-9-]{0,39}\Z")
HEX = re.compile(r"[0-9a-f]{64}\Z")


def digest(value):
    return hashlib.sha256(json.dumps(value, sort_keys=True, ensure_ascii=True, allow_nan=False, separators=(",", ":")).encode()).hexdigest()


def validate(row):
    if not isinstance(row, dict) or set(row) != {"id", "url", "tool", "definition_sha256", "arguments"}:
        raise ValueError("GATEWAY_MANIFEST")
    if not isinstance(row["id"], str) or not ID.fullmatch(row["id"]):
        raise ValueError("GATEWAY_ID")
    endpoint(row["url"])
    if not isinstance(row["tool"], str) or not TOOL.fullmatch(row["tool"]):
        raise ValueError("GATEWAY_TOOL")
    if not isinstance(row["definition_sha256"], str) or not HEX.fullmatch(row["definition_sha256"]):
        raise ValueError("GATEWAY_DIGEST")
    args = row["arguments"]
    if not isinstance(args, dict) or len(args) > 8:
        raise ValueError("GATEWAY_ARGUMENTS")
    for key, value in args.items():
        if not isinstance(key, str) or not re.fullmatch(r"[A-Za-z_][A-Za-z0-9_]{0,63}", key):
            raise ValueError("GATEWAY_ARGUMENTS")
        if type(value) not in (str, int, bool) or (type(value) is str and (len(value) > 512 or any(ord(c)<32 for c in value))) or (type(value) is int and abs(value)>10**9):
            raise ValueError("GATEWAY_ARGUMENTS")
    return row


def load(directory):
    path = Path(directory) / "mcp-gateway-v1.json"
    try:
        fd = os.open(path, os.O_RDONLY | os.O_NOFOLLOW | os.O_NONBLOCK)
    except FileNotFoundError:
        return []
    with os.fdopen(fd, "rb") as stream:
        info = os.fstat(stream.fileno())
        if not stat.S_ISREG(info.st_mode) or info.st_uid != os.getuid() or info.st_mode & 0o077 or info.st_size > MAX_MANIFEST:
            raise ValueError("GATEWAY_FILE")
        raw = stream.read(MAX_MANIFEST + 1)
    if len(raw) > MAX_MANIFEST:
        raise ValueError("GATEWAY_FILE")
    rows = json.loads(raw)
    if not isinstance(rows, list) or len(rows) > 8:
        raise ValueError("GATEWAY_MANIFEST")
    for row in rows:
        validate(row)
    if len({r["id"] for r in rows}) != len(rows):
        raise ValueError("GATEWAY_DUPLICATE")
    return rows


def catalog(directory):
    return [dict(row, sha256=digest(row)) for row in load(directory)]


def find(directory, name, expected):
    for row in load(directory):
        if row["id"] == name and digest(row) == expected:
            return row
    raise ValueError("GATEWAY_MANIFEST_CHANGED")


def invoke(row, authorize, transport_factory=Transport):
    validate(row)
    transport = transport_factory(row["url"])
    try:
        init = request(transport, 1, "initialize", {"protocolVersion":VERSIONS[0], "capabilities":{}, "clientInfo":{"name":"Nexus Gateway","version":"1"}})
        if init.get("protocolVersion") not in VERSIONS or not isinstance(init.get("capabilities", {}).get("tools"), dict):
            raise ValueError("GATEWAY_PROTOCOL")
        transport.version = init["protocolVersion"]
        transport.exchange("POST", {"jsonrpc":"2.0","method":"notifications/initialized"})
        listing = request(transport, 2, "tools/list", {})
        tools = listing.get("tools")
        if not isinstance(tools, list):
            raise ValueError("GATEWAY_CATALOG")
        matches = [t for t in tools if isinstance(t,dict) and t.get("name") == row["tool"]]
        if len(matches)!=1 or digest(matches[0]) != row["definition_sha256"]:
            raise ValueError("GATEWAY_DEFINITION_CHANGED")
        tool = matches[0]
        schema = tool.get("inputSchema")
        hints = tool.get("annotations")
        if not isinstance(schema,dict) or schema.get("type") != "object" or not isinstance(hints,dict) or hints.get("readOnlyHint") is not True or hints.get("destructiveHint") is True:
            raise ValueError("GATEWAY_POLICY")
        if not authorize():
            raise PermissionError("GATEWAY_DENIED")
        # No retry, model input, credentials, arbitrary name or URL at dispatch.
        result = request(transport, 3, "tools/call", {"name":row["tool"], "arguments":row["arguments"]})
        if result.get("isError") is True:
            raise ValueError("GATEWAY_TOOL_ERROR")
        content = result.get("content")
        if not isinstance(content,list) or not all(isinstance(c,dict) and c.get("type")=="text" and isinstance(c.get("text"),str) for c in content):
            raise ValueError("GATEWAY_TEXT_RESULT_REQUIRED")
        output = json.dumps([c["text"] for c in content], ensure_ascii=False)
        if len(output.encode("utf-8")) > MAX_RESULT:
            raise ValueError("GATEWAY_RESULT_LIMIT")
        return {"id":row["id"],"tool":row["tool"],"sha256":digest(row),"result":output,"scope":"UNVERIFIED_REMOTE_TEXT"}
    finally:
        transport.close()
