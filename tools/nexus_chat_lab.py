#!/usr/bin/env python3
"""Nexus V0.2 lab adapter. Not a production security boundary."""
import hmac
import json
import os
import queue
import secrets
import signal
import subprocess
import tempfile
import threading
import time
from http.server import BaseHTTPRequestHandler, HTTPServer

HOST, PORT = "127.0.0.1", 18765
MAX_BODY = 24 * 1024
MAX_REPLY = 64 * 1024
TOKEN = secrets.token_urlsafe(32)

def stream_codex(prompt, emit):
    with tempfile.TemporaryDirectory(prefix="nexus-chat-") as work:
        p = subprocess.Popen(
            ["codex", "app-server", "--listen", "stdio://"],
            cwd=work, stdin=subprocess.PIPE, stdout=subprocess.PIPE,
            stderr=subprocess.DEVNULL, text=True, encoding="utf-8",
            start_new_session=True,
        )
        events = queue.Queue(maxsize=256)
        stopped = threading.Event()
        deadline = time.monotonic() + 180
        def put(value):
            while not stopped.is_set():
                try:
                    events.put(value, timeout=0.25)
                    return
                except queue.Full:
                    pass
        def read():
            try:
                for line in p.stdout:
                    if stopped.is_set():
                        return
                    put(json.loads(line))
            except Exception:
                pass
            finally:
                put(None)
        threading.Thread(target=read, daemon=True).start()
        def send(message):
            p.stdin.write(json.dumps(message) + "\n")
            p.stdin.flush()
        def recv():
            remain = deadline - time.monotonic()
            if remain <= 0:
                raise TimeoutError()
            message = events.get(timeout=remain)
            if message is None:
                raise RuntimeError("Server disconnected")
            if "id" in message and "method" in message:
                # Fail closed: never approve requests or supply credentials.
                raise RuntimeError("Server requested unsupported interaction")
            return message
        def rpc(i, method, params):
            send({"id": i, "method": method, "params": params})
            while True:
                m = recv()
                if m.get("id") == i:
                    if "error" in m:
                        raise RuntimeError("RPC rejected")
                    return m["result"]
        try:
            rpc(1, "initialize", {"clientInfo": {"name": "nexus_lab", "title": "Nexus AI Lab", "version": "0.2.0"}})
            send({"method": "initialized"})
            thread_info = rpc(2, "thread/start", {
                "cwd": work, "sandbox": "read-only", "approvalPolicy": "never",
                "ephemeral": True,
                "developerInstructions": "This is a chat-only lab. Answer in text. Do not use tools, execute commands, access files, or modify anything."
            })["thread"]
            if thread_info.get("ephemeral") is not True:
                raise RuntimeError("Ephemeral session not confirmed")
            thread = thread_info["id"]
            send({"id": 3, "method": "turn/start", "params": {"threadId": thread,
                "input": [{"type": "text", "text": prompt}]}})
            size = 0
            while True:
                m = recv()
                if "error" in m:
                    raise RuntimeError("Turn rejected")
                method, params = m.get("method"), m.get("params", {})
                if method == "item/started":
                    kind = params.get("item", {}).get("type")
                    if kind not in {"userMessage", "agentMessage", "reasoning", "plan"}:
                        raise RuntimeError("Tool or unsupported item refused")
                if method == "item/agentMessage/delta":
                    text = params.get("delta", "")
                    size += len(text.encode("utf-8"))
                    if size > MAX_REPLY:
                        raise RuntimeError("Reply limit reached")
                    emit({"type": "delta", "text": text})
                if method == "turn/completed":
                    if params.get("turn", {}).get("status") != "completed":
                        raise RuntimeError("Turn did not complete")
                    emit({"type": "done"})
                    break
        finally:
            stopped.set()
            # Kill this invocation only, never unrelated Termux processes.
            try:
                os.killpg(p.pid, signal.SIGTERM)
            except ProcessLookupError:
                pass
            try:
                p.wait(timeout=3)
            except subprocess.TimeoutExpired:
                os.killpg(p.pid, signal.SIGKILL)
                p.wait()
            p.stdin.close()
            p.stdout.close()

class Handler(BaseHTTPRequestHandler):
    def log_message(self, *_):
        pass
    def setup(self):
        super().setup()
        self.connection.settimeout(8)
    def auth(self):
        return hmac.compare_digest(self.headers.get("Authorization", "").encode(), ("Bearer " + TOKEN).encode())
    def fixed(self, status, payload):
        data = (json.dumps(payload) + "\n").encode()
        self.send_response(status)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(data)))
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        self.wfile.write(data)
    def do_GET(self):
        if not self.auth():
            self.fixed(401, {"error": "unauthorized"})
        elif self.path == "/health":
            self.fixed(200, {"service": "nexus-lab-v1"})
        else:
            self.fixed(404, {"error": "not found"})
    def do_POST(self):
        if not self.auth():
            self.fixed(401, {"error": "unauthorized"})
            return
        if self.path != "/chat":
            self.fixed(404, {"error": "not found"})
            return
        try:
            if self.headers.get("Transfer-Encoding"):
                raise ValueError()
            n = int(self.headers.get("Content-Length", "0"))
            if not 0 < n <= MAX_BODY:
                raise ValueError()
            prompt = json.loads(self.rfile.read(n))["prompt"]
            if not isinstance(prompt, str) or not 0 < len(prompt.strip()) <= 4000:
                raise ValueError()
        except (ValueError, KeyError, TypeError, OSError):
            self.fixed(400, {"error": "invalid request"})
            return
        self.send_response(200)
        self.send_header("Content-Type", "application/x-ndjson; charset=utf-8")
        self.send_header("Cache-Control", "no-store")
        self.send_header("Connection", "close")
        self.end_headers()
        self.close_connection = True
        def emit(event):
            self.wfile.write((json.dumps(event, ensure_ascii=False) + "\n").encode("utf-8"))
            self.wfile.flush()
        try:
            stream_codex(prompt, emit)
        except (BrokenPipeError, ConnectionResetError):
            pass
        except Exception as exc:
            # No raw protocol errors, credentials, or prompts in output/logs.
            try:
                emit({"type": "error", "message": "Codex lab failed: " + type(exc).__name__})
            except OSError:
                pass

if __name__ == "__main__":
    expected = os.path.realpath(os.path.expanduser("~/nexus-builder/codex-lab"))
    actual = os.environ.get("CODEX_HOME")
    if not actual or os.path.realpath(actual) != expected or not os.path.isdir(expected):
        raise SystemExit("Set CODEX_HOME to the dedicated Nexus lab profile before starting.")
    with HTTPServer((HOST, PORT), Handler) as server:
        print("NEXUS LAB BRIDGE: 127.0.0.1:18765", flush=True)
        print("Temporary pairing token:", TOKEN, flush=True)
        print("Trusted local test only. Ctrl+C to stop.", flush=True)
        try:
            server.serve_forever()
        except KeyboardInterrupt:
            pass
