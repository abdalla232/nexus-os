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

class WarmCodex:
    """One local process, one turn at a time, fresh ephemeral thread per turn."""
    def __init__(self):
        self.work = tempfile.TemporaryDirectory(prefix="nexus-chat-")
        self.p = None
        self.events = queue.Queue(maxsize=256)
        self.stopped = threading.Event()
        self.next_id = 0
        self.turns = 0
        self.last_used = time.monotonic()
        started = self.last_used
        try:
            self.p = subprocess.Popen(
                ["codex", "app-server", "--listen", "stdio://"],
                cwd=self.work.name, stdin=subprocess.PIPE, stdout=subprocess.PIPE,
                stderr=subprocess.DEVNULL, text=True, encoding="utf-8",
                start_new_session=True,
            )
            threading.Thread(target=self.read, daemon=True).start()
            init = {"clientInfo": {"name": "nexus_lab", "title": "Nexus AI Lab", "version": "0.2.1"}}
            if getattr(self, "experimental_api", False):
                init["capabilities"] = {"experimentalApi": True}
            self.rpc("initialize", init, time.monotonic() + 30)
            self.send({"method": "initialized"})
            print("PERF engine_init_ms=%d" % ((time.monotonic()-started)*1000), flush=True)
        except BaseException:
            self.close()
            raise

    def put(self, value):
        while not self.stopped.is_set():
            try:
                self.events.put(value, timeout=0.25)
                return
            except queue.Full:
                pass

    def read(self):
        try:
            for line in self.p.stdout:
                if self.stopped.is_set():
                    return
                self.put(json.loads(line))
        except Exception:
            pass
        finally:
            self.put(None)

    def send(self, message):
        self.p.stdin.write(json.dumps(message) + "\n")
        self.p.stdin.flush()

    def recv(self, deadline):
        remain = deadline - time.monotonic()
        if remain <= 0:
            raise TimeoutError()
        m = self.events.get(timeout=remain)
        if m is None:
            raise RuntimeError("Server disconnected")
        if "id" in m and "method" in m:
            raise RuntimeError("Server requested unsupported interaction")
        return m

    def request(self, method, params):
        self.next_id += 1
        self.send({"id": self.next_id, "method": method, "params": params})
        return self.next_id

    def rpc(self, method, params, deadline):
        i = self.request(method, params)
        while True:
            m = self.recv(deadline)
            if m.get("id") == i:
                if "error" in m:
                    raise RuntimeError("RPC rejected")
                return m["result"]

    def chat(self, prompt, emit):
        started = time.monotonic()
        deadline = started + 180
        thread_info = self.rpc("thread/start", {
            "cwd": self.work.name, "sandbox": "read-only", "approvalPolicy": "never",
            "ephemeral": True,
            "developerInstructions": "This is a chat-only lab. Answer in text. Do not use tools, execute commands, access files, or modify anything."
        }, deadline)["thread"]
        if thread_info.get("ephemeral") is not True:
            raise RuntimeError("Ephemeral session not confirmed")
        thread = thread_info["id"]
        thread_ms = int((time.monotonic()-started)*1000)
        turn_started = time.monotonic()
        turn_request = self.request("turn/start", {"threadId": thread,
            "input": [{"type": "text", "text": prompt}]})
        first = None
        size = 0
        while True:
            m = self.recv(deadline)
            if m.get("id") == turn_request and "error" in m:
                raise RuntimeError("Turn rejected")
            method, params = m.get("method"), m.get("params", {})
            if method == "error" and params.get("threadId") == thread:
                raise RuntimeError("Turn error")
            if method and (method.startswith("item/") or method.startswith("turn/")):
                if params.get("threadId") != thread:
                    continue
            if method == "item/started":
                kind = params.get("item", {}).get("type")
                if kind not in {"userMessage", "agentMessage", "reasoning", "plan"}:
                    raise RuntimeError("Tool or unsupported item refused")
            if method == "item/agentMessage/delta":
                text = params.get("delta", "")
                if not text:
                    continue
                size += len(text.encode("utf-8"))
                if size > MAX_REPLY:
                    raise RuntimeError("Reply limit reached")
                if first is None:
                    first = int((time.monotonic()-turn_started)*1000)
                emit({"type": "delta", "text": text})
            if method == "turn/completed":
                if params.get("turn", {}).get("status") != "completed":
                    raise RuntimeError("Turn did not complete")
                total = int((time.monotonic()-started)*1000)
                print("PERF thread_ms=%d first_delta_ms=%s turn_total_ms=%d" % (thread_ms, first, total), flush=True)
                emit({"type": "done"})
                self.turns += 1
                self.last_used = time.monotonic()
                # Release completed ephemeral thread; rotate engine if cleanup fails.
                try:
                    self.rpc("thread/unsubscribe", {"threadId": thread}, time.monotonic()+3)
                except Exception:
                    self.close()
                return

    def close(self):
        if self.stopped.is_set():
            return
        self.stopped.set()
        if self.p is not None:
            try:
                os.killpg(self.p.pid, signal.SIGTERM)
            except ProcessLookupError:
                pass
            try:
                self.p.wait(timeout=3)
            except subprocess.TimeoutExpired:
                try:
                    os.killpg(self.p.pid, signal.SIGKILL)
                except ProcessLookupError:
                    pass
                self.p.wait()
            self.p.stdin.close()
            self.p.stdout.close()
        self.work.cleanup()

ENGINE = None

def close_engine():
    global ENGINE
    if ENGINE is not None:
        ENGINE.close()
        ENGINE = None

def warm_engine():
    global ENGINE
    if ENGINE is not None and (ENGINE.stopped.is_set() or ENGINE.p.poll() is not None or ENGINE.turns >= 4):
        close_engine()
    if ENGINE is None:
        ENGINE = WarmCodex()
    return ENGINE

def stream_codex(prompt, emit):
    try:
        warm_engine().chat(prompt, emit)
    except BaseException:
        close_engine()
        raise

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
            # Prepare the engine after successful pairing; no model turn is sent.
            if getattr(self.server, "warm_on_pair", False):
                try:
                    warm_engine()
                except Exception as exc:
                    print("PERF warmup_failed=" + type(exc).__name__, flush=True)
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
        server.warm_on_pair = True
        print("NEXUS LAB BRIDGE: 127.0.0.1:18765", flush=True)
        print("Temporary pairing token:", TOKEN, flush=True)
        print("Trusted local test only. Ctrl+C to stop.", flush=True)
        try:
            server.timeout = 1
            while True:
                server.handle_request()
                if ENGINE is not None and time.monotonic() - ENGINE.last_used > 90:
                    close_engine()
        except KeyboardInterrupt:
            pass
        finally:
            close_engine()
