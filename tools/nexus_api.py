"""Bounded Nexus adapter for the pinned API Anything MCP server.

The local process is not an Android UID sandbox. Never expose its raw MCP
catalog to an agent. Only approved, typed operations below are routed.
"""
import json
import os
import selectors
import re
import subprocess
import tempfile
import time
from pathlib import Path

VERSION = "0.6.1"
ROOT = Path(__file__).resolve().parent / "nexus_api"
PACKAGE = ROOT / "node_modules" / "api-anything"
MAX_FRAME = 262144
APPROVED = frozenset(("api_anything_check", "api_anything_read"))
PUBLIC_OPERATION = {"site": "hacker-news", "op": "frontPage", "args": {}, "maxTier": 1}


class ApiUnavailable(RuntimeError):
    """Fixed diagnostic codes only; never propagate provider stderr."""


def launch_command(prefix, package=PACKAGE):
    if not prefix or not Path(prefix).is_absolute():
        raise ApiUnavailable("TERMUX_PREFIX_MISSING")
    node = Path(prefix) / "bin" / "node"
    if not node.is_file() or not os.access(node, os.X_OK):
        raise ApiUnavailable("NODE_MISSING")
    try:
        manifest = json.loads((package / "package.json").read_text(encoding="utf-8"))
        cli = package / "dist" / "cli.js"
        if manifest.get("name") != "api-anything" or manifest.get("version") != VERSION or not cli.is_file():
            raise ApiUnavailable("API_ANYTHING_VERSION_MISMATCH")
    except (OSError, ValueError, TypeError, AttributeError):
        raise ApiUnavailable("API_ANYTHING_NOT_INSTALLED") from None
    # Invoke Node directly. Android does not have /usr/bin/env.
    return [str(node), str(cli), "mcp", "--no-learn"]


def child_env(prefix, work):
    return {"PREFIX": prefix, "PATH": prefix + "/bin:/system/bin",
            "HOME": work, "TMPDIR": work, "LANG": "C.UTF-8",
            "XDG_CACHE_HOME": work, "XDG_CONFIG_HOME": work, "XDG_DATA_HOME": work,
            "API_ANYTHING_HOME": str(Path(work) / "api"),
            "API_ANYTHING_LOCAL_ONLY": "1", "NO_COLOR": "1"}


class Session:
    def __init__(self, process, deadline):
        self.p = process
        self.deadline = deadline
        self.buffer = bytearray()
        self.next_id = 0

    def send(self, message):
        self.p.stdin.write((json.dumps(message, separators=(",", ":")) + "\n").encode())
        self.p.stdin.flush()

    def receive(self):
        with selectors.DefaultSelector() as sel:
            sel.register(self.p.stdout, selectors.EVENT_READ)
            while b"\n" not in self.buffer:
                remaining = self.deadline - time.monotonic()
                if remaining <= 0 or not sel.select(remaining):
                    raise ApiUnavailable("MCP_TIMEOUT")
                chunk = os.read(self.p.stdout.fileno(), 4096)
                if not chunk:
                    raise ApiUnavailable("MCP_DISCONNECTED")
                self.buffer.extend(chunk)
                if len(self.buffer) > MAX_FRAME:
                    raise ApiUnavailable("MCP_OUTPUT_LIMIT")
        line, _, rest = self.buffer.partition(b"\n")
        self.buffer = bytearray(rest)
        try:
            obj = json.loads(line)
        except (ValueError, UnicodeError):
            raise ApiUnavailable("MCP_INVALID_JSON") from None
        if not isinstance(obj, dict) or obj.get("jsonrpc") != "2.0":
            raise ApiUnavailable("MCP_INVALID_MESSAGE")
        return obj

    def request(self, method, params):
        self.next_id += 1
        identifier = self.next_id
        self.send({"jsonrpc": "2.0", "id": identifier, "method": method, "params": params})
        for _ in range(32):
            msg = self.receive()
            if "method" in msg and "id" in msg:
                raise ApiUnavailable("MCP_SERVER_REQUEST_BLOCKED")
            if msg.get("id") != identifier:
                continue
            result = msg.get("result")
            if "error" in msg or not isinstance(result, dict):
                raise ApiUnavailable("MCP_REQUEST_FAILED")
            return result
        raise ApiUnavailable("MCP_MESSAGE_LIMIT")

    def initialize(self):
        result = self.request("initialize", {"protocolVersion": "2024-11-05",
            "capabilities": {}, "clientInfo": {"name": "nexus-api-intelligence", "version": "0.1.0"}})
        if not isinstance(result.get("protocolVersion"), str):
            raise ApiUnavailable("MCP_INITIALIZE_FAILED")
        self.send({"jsonrpc": "2.0", "method": "notifications/initialized"})
        listing = self.request("tools/list", {})
        tools = listing.get("tools")
        if not isinstance(tools, list):
            raise ApiUnavailable("MCP_TOOL_LIST_INVALID")
        names = {t.get("name") for t in tools if isinstance(t, dict) and isinstance(t.get("name"), str)}
        if not {"list_sites", "call_operation"}.issubset(names) or "call_write_operation" in names or "learn_site" in names:
            raise ApiUnavailable("MCP_TOOL_POLICY_MISMATCH")
        return names

    def fixed_call(self, action):
        # No model/user-provided tool names, URLs, credentials or arbitrary args.
        if action == "api_anything_check":
            name, args = "list_sites", {}
        elif action == "api_anything_read":
            name, args = "call_operation", dict(PUBLIC_OPERATION)
        else:
            raise ApiUnavailable("OPERATION_NOT_ALLOWED")
        return self.call_read(name, args)

    def call_read(self, name, args):
        result = self.request("tools/call", {"name": name, "arguments": args})
        if result.get("isError") is True:
            raise ApiUnavailable("MCP_TOOL_FAILED")
        value = result.get("structuredContent")
        if value is None:
            content = result.get("content")
            if not isinstance(content, list) or len(content) != 1 or not isinstance(content[0], dict):
                raise ApiUnavailable("MCP_RESULT_INVALID")
            try:
                value = json.loads(content[0].get("text", ""))
            except (ValueError, TypeError):
                raise ApiUnavailable("MCP_RESULT_INVALID") from None
        return value


def project_catalog(value):
    if not isinstance(value, list):
        raise ApiUnavailable("MCP_CATALOG_INVALID")
    names = []
    for item in value:
        if isinstance(item, dict):
            name = item.get("name")
            if isinstance(name, str) and 0 < len(name) <= 64 and all(c.isascii() and (c.isalnum() or c in "-_.") for c in name):
                names.append(name)
    return {"site_count": len(value), "sample_sites": names[:15]}


def project_read(value):
    if not isinstance(value, dict) or value.get("ok") is not True or value.get("tier") != 1:
        raise ApiUnavailable("PUBLIC_HTTP_READ_UNVERIFIED")
    data = value.get("data")
    if isinstance(data, dict):
        columns, rows = data.get("columns"), data.get("rows")
        if isinstance(columns, list) and "title" in columns and isinstance(rows, list):
            index = columns.index("title")
            data = [{"title": row[index]} for row in rows if isinstance(row, list) and len(row) > index]
    if not isinstance(data, list):
        raise ApiUnavailable("PUBLIC_HTTP_SCHEMA_INVALID")
    # Return public titles only, not URLs, headers, raw provider errors or auth.
    titles = []
    for row in data[:5]:
        title = row.get("title") if isinstance(row, dict) else None
        if isinstance(title, str):
            titles.append(" ".join(title.split())[:180])
    if not titles:
        raise ApiUnavailable("PUBLIC_HTTP_NO_TITLES")
    return {"site": "hacker-news", "operation": "frontPage", "tier": 1,
            "observed_count": len(data), "sample_titles": titles,
            "source": "https://news.ycombinator.com/", "observed_at": int(time.time())}


def run(action):
    if action not in APPROVED:
        raise ApiUnavailable("OPERATION_NOT_ALLOWED")
    prefix = os.environ.get("PREFIX", "")
    command = launch_command(prefix)
    # Fresh disposable home each call, no existing personal API Anything session.
    with tempfile.TemporaryDirectory(prefix="nexus-api-") as work:
        process = subprocess.Popen(command, cwd=work, env=child_env(prefix, work),
                                   stdin=subprocess.PIPE, stdout=subprocess.PIPE,
                                   stderr=subprocess.DEVNULL)
        try:
            session = Session(process, time.monotonic() + 8)
            names = session.initialize()
            value = session.fixed_call(action)
            projected = project_catalog(value) if action == "api_anything_check" else project_read(value)
            return {"provider": "api-anything", "version": VERSION,
                    "mcp_initialized": True, "upstream_tools_count": len(names),
                    "browser_enabled": False, "result": projected}
        finally:
            if process.poll() is None:
                process.kill()
            process.wait(timeout=1)
            process.stdin.close()
            process.stdout.close()


def x_operation(operation, target):
    """Typed public X reads only. Never accept arbitrary URLs/headers or cookies."""
    if not isinstance(target, str):
        raise ApiUnavailable("SOCIAL_INVALID_TARGET")
    if operation == "getTweet" and re.fullmatch(r"[1-9][0-9]{0,19}", target):
        args = {"tweetId": target}
    elif operation in ("getProfile", "getUser") and re.fullmatch(r"[A-Za-z0-9_]{1,15}", target):
        args = {"screen_name": target}
    else:
        raise ApiUnavailable("SOCIAL_INVALID_TARGET")
    return {"site": "x", "op": operation, "args": args, "maxTier": 1}


def read_x(operation, target):
    args = x_operation(operation, target)
    prefix = os.environ.get("PREFIX", "")
    command = launch_command(prefix)
    with tempfile.TemporaryDirectory(prefix="nexus-x-") as work:
        process = subprocess.Popen(command, cwd=work, env=child_env(prefix, work),
                                   stdin=subprocess.PIPE, stdout=subprocess.PIPE,
                                   stderr=subprocess.DEVNULL)
        try:
            session = Session(process, time.monotonic() + 8)
            session.initialize()
            value = session.call_read("call_operation", args)
            if not isinstance(value, dict) or value.get("ok") is not True or value.get("tier") != 1:
                raise ApiUnavailable("SOCIAL_PUBLIC_READ_UNVERIFIED")
            return value.get("data")
        finally:
            if process.poll() is None:
                process.kill()
            process.wait(timeout=1)
            process.stdin.close()
            process.stdout.close()
