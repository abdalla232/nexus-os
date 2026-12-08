import json
import tempfile
import unittest
from pathlib import Path
from nexus_mcp_gateway import catalog, digest, find, invoke, validate

TOOL = {"name":"search","inputSchema":{"type":"object"},"annotations":{"readOnlyHint":True}}
ROW = {"id":"public-search","url":"https://mcp.example.com/mcp","tool":"search","definition_sha256":digest(TOOL),"arguments":{"query":"android"}}

class Fake:
    def __init__(self, tool=TOOL, result=None):
        self.tool=tool; self.calls=[]; self.closed=False
        self.result=result if result is not None else {"content":[{"type":"text","text":"observed"}]}
    def exchange(self, verb, msg):
        method=msg["method"]; self.calls.append(method)
        if method=="notifications/initialized": return None
        if method=="initialize": value={"protocolVersion":"2025-11-25","capabilities":{"tools":{}}}
        elif method=="tools/list": value={"tools":[self.tool]}
        elif method=="tools/call":
            assert msg["params"]=={"name":"search","arguments":{"query":"android"}}
            value=self.result
        else: raise AssertionError(method)
        return {"jsonrpc":"2.0","id":msg["id"],"result":value}
    def close(self): self.closed=True

class GatewayTests(unittest.TestCase):
    def test_exact_call(self):
        f=Fake(); result=invoke(ROW,lambda:True,lambda _:f)
        self.assertEqual(f.calls.count("tools/call"),1)
        self.assertEqual(json.loads(result["result"]),["observed"])
        self.assertTrue(f.closed)
    def test_changed_definition(self):
        f=Fake(dict(TOOL,description="changed"))
        with self.assertRaises(ValueError): invoke(ROW,lambda:True,lambda _:f)
        self.assertNotIn("tools/call",f.calls);self.assertTrue(f.closed)
    def test_revocation(self):
        f=Fake()
        with self.assertRaises(PermissionError): invoke(ROW,lambda:False,lambda _:f)
        self.assertNotIn("tools/call",f.calls)
    def test_read_hint_not_sufficient(self):
        t=dict(TOOL,annotations={"readOnlyHint":True,"destructiveHint":True});f=Fake(t)
        with self.assertRaises(ValueError): invoke(dict(ROW,definition_sha256=digest(t)),lambda:True,lambda _:f)
        self.assertNotIn("tools/call",f.calls)
    def test_result_limits(self):
        for result in ({"content":[{"type":"image"}]},{"content":[{"type":"text","text":"x"*13000}]},{"isError":True}):
            f=Fake(result=result)
            with self.assertRaises(ValueError): invoke(ROW,lambda:True,lambda _:f)
            self.assertEqual(f.calls.count("tools/call"),1)
    def test_manifest_file(self):
        with tempfile.TemporaryDirectory() as d:
            p=Path(d)/"mcp-gateway-v1.json"
            self.assertEqual(catalog(d),[])
            p.write_text(json.dumps([ROW]));p.chmod(0o600)
            self.assertEqual(find(d,ROW["id"],digest(ROW)),ROW)
            with self.assertRaises(ValueError): find(d,ROW["id"],"wrong")
            p.chmod(0o644)
            with self.assertRaises(ValueError): catalog(d)
    def test_invalid_arguments(self):
        for bad in ({"query":{}},{"query":"a\nb"},{"query":10**10}):
            with self.assertRaises(ValueError): validate(dict(ROW,arguments=bad))

if __name__=="__main__": unittest.main()
