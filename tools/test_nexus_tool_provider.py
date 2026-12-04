import http.client
import json
import os
import tempfile
import threading
import unittest
from pathlib import Path
from unittest.mock import patch
import nexus_tool_provider as provider
import nexus_chat_v3 as v3

class ProviderTests(unittest.TestCase):
    def test_availability_does_not_execute(self):
        with tempfile.TemporaryDirectory() as tmp:
            p=Path(tmp)/"bin"
            p.mkdir()
            exe=p/"bash"
            exe.write_text("not a program")
            exe.chmod(0o700)
            with patch.object(provider,"run_version") as run:
                result=provider.snapshot(tmp)
                run.assert_not_called()
            self.assertEqual(result["tools"][0], {"name":"bash","status":"AVAILABLE"})
            self.assertEqual(len(result["tools"]),9)
    def test_parse_version_only(self):
        self.assertEqual(provider.version_number("python","Python 3.13.1\nprivate text"),"3.13.1")
        self.assertIsNone(provider.version_number("git","unknown"))
        self.assertEqual(provider.version_number("java",'openjdk version "17.0.12"'),"17.0.12")
    def test_reject_unknown_tool(self):
        with self.assertRaises(ValueError):
            provider.run_version("/tmp","sh","/tmp")

class HTTPTests(unittest.TestCase):
    def setUp(self):
        self.server=v3.ThreadingHTTPServer(("127.0.0.1",0),v3.Handler)
        self.thread=threading.Thread(target=self.server.serve_forever,daemon=True)
        self.thread.start()
    def tearDown(self):
        self.server.shutdown();self.server.server_close();self.thread.join(3)
    def request(self, method,path,body=None,token=None):
        c=http.client.HTTPConnection("127.0.0.1",self.server.server_port,timeout=5)
        headers={}
        if token is not None: headers["Authorization"]="Bearer "+token
        try:
            c.request(method,path,body=body,headers=headers)
            r=c.getresponse();return r.status,json.loads(r.read())
        finally:c.close()
    def test_auth_and_fixed_route(self):
        with patch.object(v3.tool_provider,"snapshot",return_value={"tools":[]}) as snap:
            self.assertEqual(self.request("GET","/tools")[0],401)
            self.assertEqual(self.request("POST","/tools/check","{}", "bad")[0],401)
            self.assertEqual(self.request("POST","/tools/check",'{"command":"id"}',v3.base.TOKEN)[0],400)
            snap.assert_not_called()
            self.assertEqual(self.request("GET","/tools",token=v3.base.TOKEN)[0],200)
            snap.assert_called_once()
    def test_check_explicit_empty_body(self):
        with patch.object(v3.tool_provider,"snapshot",return_value={"tools":[]}) as snap:
            self.assertEqual(self.request("POST","/tools/check","{}",v3.base.TOKEN)[0],200)
            snap.assert_called_once_with(os.environ.get("PREFIX",""),versions=True)

if __name__=="__main__":
    unittest.main()
