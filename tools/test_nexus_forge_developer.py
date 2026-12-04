import json
import subprocess
import tempfile
import unittest
from pathlib import Path
from nexus_forge import prepare
from nexus_forge_developer import TARGET,clean_candidate,apply,parse_replacement,propose

OLD="package com.nexus.os\ninternal object ChatPresentation {}\n"
NEW="package com.nexus.os\n// candidate comment\ninternal object ChatPresentation {}\n"

class DeveloperTests(unittest.TestCase):
    def setUp(self):
        tmp=tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root=Path(tmp.name)/"source"
        self.base=Path(tmp.name)/"candidates"
        self.root.mkdir()
        def git(*args):
            subprocess.check_output(["git","-C",str(self.root),*args],stderr=subprocess.DEVNULL)
        git("init");git("config","user.name","Test");git("config","user.email","test@example.invalid")
        target=self.root/TARGET
        target.parent.mkdir(parents=True)
        target.write_text(OLD)
        git("add",".");git("commit","-m","initial")
        self.data,self.checkout=prepare("Add comment","chat-ui",self.root,self.base)
        self.cid=self.data["id"]
    def test_apply(self):
        d,old=clean_candidate(self.cid,self.base)
        result=apply(self.cid,d,old,NEW,self.base)
        self.assertEqual(result["developer_status"],"CODE_APPLIED_UNTESTED")
        self.assertEqual(result["changed"],[TARGET])
        self.assertEqual((self.root/TARGET).read_text(),OLD)
        self.assertEqual((self.checkout/TARGET).read_text(),NEW)
    def test_dirty(self):
        d,old=clean_candidate(self.cid,self.base)
        (self.checkout/"unrelated.txt").write_text("dirty")
        with self.assertRaises(ValueError):apply(self.cid,d,old,NEW,self.base)
    def test_parse(self):
        self.assertEqual(parse_replacement(json.dumps({"replacement":NEW}),OLD),NEW)
        for raw in (json.dumps({"replacement":OLD}),json.dumps({"replacement":NEW,"path":"other"}),'{"replacement":"x","replacement":"y"}'):
            with self.assertRaises(ValueError):parse_replacement(raw,OLD)
    def test_model(self):
        class Engine:
            closed=False
            def chat(self,p,emit):
                emit({"type":"delta","text":json.dumps({"replacement":NEW})})
                emit({"type":"done"})
            def close(self):self.closed=True
        e=Engine()
        self.assertEqual(propose(self.data,OLD,lambda:e),NEW)
        self.assertTrue(e.closed)
    def test_symlink(self):
        p=self.checkout/TARGET
        p.unlink();p.symlink_to(self.root/TARGET)
        with self.assertRaises(ValueError):clean_candidate(self.cid,self.base)

if __name__=="__main__":unittest.main()
