"""Offline HTTP adapter tests; no Codex account or network service required."""
import http.client
import json
import threading
import unittest
from unittest.mock import patch
import nexus_chat_lab as lab

class BridgeTests(unittest.TestCase):
    def setUp(self):
        self.server = lab.HTTPServer(("127.0.0.1", 0), lab.Handler)
        self.thread = threading.Thread(target=self.server.serve_forever, daemon=True)
        self.thread.start()
    def tearDown(self):
        self.server.shutdown()
        self.server.server_close()
        self.thread.join(timeout=3)
    def request(self, method, path, body=None, token=None):
        c = http.client.HTTPConnection("127.0.0.1", self.server.server_port, timeout=5)
        headers = {"Content-Type": "application/json"}
        if token is not None:
            headers["Authorization"] = "Bearer " + token
        try:
            c.request(method, path, body=body, headers=headers)
            r = c.getresponse()
            return r.status, r.read().decode()
        finally:
            c.close()
    def test_auth(self):
        self.assertEqual(self.request("GET", "/health")[0], 401)
        self.assertEqual(self.request("GET", "/health", token="wrong")[0], 401)
        status, body = self.request("GET", "/health", token=lab.TOKEN)
        self.assertEqual(status, 200)
        self.assertEqual(json.loads(body)["service"], "nexus-lab-v1")
    def test_reject_unknown_route(self):
        self.assertEqual(self.request("POST", "/command", "{}", lab.TOKEN)[0], 404)
    def test_reject_invalid_body(self):
        with patch.object(lab, "stream_codex") as mock:
            self.assertEqual(self.request("POST", "/chat", '{"prompt":""}', lab.TOKEN)[0], 400)
            mock.assert_not_called()
    def test_stream(self):
        def fake(prompt, emit):
            self.assertEqual(prompt, "hello")
            emit({"type": "delta", "text": "مرحبا"})
            emit({"type": "done"})
        with patch.object(lab, "stream_codex", side_effect=fake):
            status, body = self.request("POST", "/chat", '{"prompt":"hello"}', lab.TOKEN)
        self.assertEqual(status, 200)
        self.assertEqual([json.loads(l)["type"] for l in body.splitlines()], ["delta", "done"])

if __name__ == "__main__":
    unittest.main()
