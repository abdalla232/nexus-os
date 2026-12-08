import unittest
from unittest.mock import patch
from nexus_remote_mcp import endpoint, public_address, resolve, probe, VERSIONS

URL = "https://mcp.example.com/mcp"

class FakeTransport:
    def __init__(self, url, tools=None, version=VERSIONS[0], cursor=None):
        self.calls = []
        self.closed = False
        self.version = version
        self.tools = tools if tools is not None else [{"name":"search","description":"Public search","inputSchema":{"type":"object"},"annotations":{"readOnlyHint":True}}]
        self.cursor = cursor

    def exchange(self, verb, msg):
        self.calls.append(msg["method"])
        if msg["method"] == "initialize":
            result = {"protocolVersion":self.version,"capabilities":{"tools":{}},"serverInfo":{"name":"fixture"}}
        elif msg["method"] == "notifications/initialized":
            return None
        elif msg["method"] == "tools/list":
            result = {"tools":self.tools,"nextCursor":self.cursor}
        else:
            raise AssertionError("Unexpected invocation")
        return {"jsonrpc":"2.0","id":msg["id"],"result":result}

    def close(self):
        self.closed = True

class RemoteTests(unittest.TestCase):
    def test_endpoint(self):
        self.assertEqual(endpoint(URL),("mcp.example.com","/mcp"))
        for url in ("http://mcp.example.com", "https://localhost/mcp", "https://a.local/mcp", "https://127.0.0.1/mcp", "https://a.com:444/mcp", "https://user@a.com/mcp", "https://a.com/mcp?token=x", "https://a.com/../mcp", "https://a.com/%2e%2e", "https://a.com/#x"):
            with self.subTest(url=url), self.assertRaises(ValueError):
                endpoint(url)

    def test_public_addresses(self):
        self.assertEqual(public_address("8.8.8.8"),"8.8.8.8")
        for address in ("127.0.0.1","10.1.2.3","169.254.169.254","100.64.0.1","::1","::ffff:127.0.0.1","224.0.0.1","64:ff9b::a00:1"):
            with self.subTest(address=address), self.assertRaises(ValueError):
                public_address(address)

    def test_mixed_dns_rejected(self):
        with patch("nexus_remote_mcp.socket.getaddrinfo",return_value=[(0,0,0,"",("8.8.8.8",443)),(0,0,0,"",("127.0.0.1",443))]):
            with self.assertRaises(ValueError): resolve("mcp.example.com")

    def test_probe_only_lists(self):
        transport=FakeTransport(URL)
        result=probe(URL,lambda _:transport)
        self.assertEqual(transport.calls,["initialize","notifications/initialized","tools/list"])
        self.assertTrue(transport.closed)
        self.assertFalse(result["execution_enabled"])
        self.assertTrue(result["tools"][0]["read_only_hint"])

    def test_partial_and_schema_cap(self):
        tools=[{"name":f"t{i}","inputSchema":{"type":"object","description":"x"*5000}} for i in range(21)]
        result=probe(URL,lambda _:FakeTransport(URL,tools=tools))
        self.assertTrue(result["partial"])
        self.assertEqual(len(result["tools"]),20)
        self.assertIsNone(result["tools"][0]["schema"])
        self.assertTrue(probe(URL,lambda _:FakeTransport(URL,cursor="next"))["partial"])

    def test_invalid_schema_or_version(self):
        for transport in (FakeTransport(URL,version="2026-07-28"),FakeTransport(URL,tools=[{"name":"bad","inputSchema":{}}])):
            with self.assertRaises(ValueError): probe(URL,lambda _:transport)
            self.assertTrue(transport.closed)

if __name__ == "__main__":
    unittest.main()
