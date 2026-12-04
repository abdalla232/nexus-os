import hashlib
import subprocess
import tempfile
import unittest
from pathlib import Path
from nexus_forge import prepare,save
from nexus_forge_developer import TARGET,apply
from nexus_forge_reviewer import BASELINE,reference_source
from nexus_forge_tester import verified_candidate

class TesterGateTests(unittest.TestCase):
    def setUp(self):
        temp=tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root=Path(temp.name)/"source"
        self.base=Path(temp.name)/"candidates"
        self.root.mkdir()
        def git(*args):
            subprocess.check_output(["git","-C",str(self.root),*args],stderr=subprocess.DEVNULL)
        git("init");git("config","user.name","Test");git("config","user.email","test@example.invalid")
        p=self.root/TARGET
        p.parent.mkdir(parents=True)
        p.write_text(BASELINE)
        git("add",".");git("commit","-m","base")
        self.data,self.checkout=prepare("presentation","chat-ui",self.root,self.base)
        self.cid=self.data["id"]
    def test_gate(self):
        with self.assertRaises(ValueError):verified_candidate(self.cid,self.base)
        apply(self.cid,self.data,BASELINE,reference_source(),self.base)
        _,current,digest=verified_candidate(self.cid,self.base)
        self.assertEqual(current,reference_source())
        self.assertEqual(digest,hashlib.sha256(current.encode()).hexdigest())
    def test_modified_after_apply(self):
        apply(self.cid,self.data,BASELINE,reference_source(),self.base)
        (self.checkout/TARGET).write_text(reference_source()+"// extra\n")
        with self.assertRaises(ValueError):verified_candidate(self.cid,self.base)

if __name__=="__main__":unittest.main()
