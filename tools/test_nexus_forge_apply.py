import tempfile
import unittest
import subprocess
from pathlib import Path
from nexus_forge import prepare,save
from nexus_forge_apply import candidate_plan,apply_document

class ApplyTests(unittest.TestCase):
    def setUp(self):
        tmp=tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root=Path(tmp.name)/"source"
        self.base=Path(tmp.name)/"candidates"
        self.root.mkdir()
        def git(*args):
            subprocess.check_output(["git","-C",str(self.root),*args],stderr=subprocess.DEVNULL)
        git("init");git("config","user.name","Test");git("config","user.email","test@example.invalid")
        (self.root/"docs").mkdir()
        (self.root/"docs"/"original.md").write_text("original")
        git("add",".");git("commit","-m","initial")
        data,self.checkout=prepare("Recovery design","docs",self.root,self.base)
        self.cid=data["id"]
        self.directory=self.base/self.cid
        self.plan=self.directory/"plan-abcdef123456.md"
        self.plan.write_text("Design proposal\n")
        data.update(plan_status="PLAN_READY",plan_file=self.plan.name)
        save(self.directory,data)
    def test_apply(self):
        _,approved=candidate_plan(self.cid,self.base)
        result=apply_document(self.cid,approved,self.base)
        self.assertEqual(result["plan_status"],"DOCUMENT_APPLIED")
        self.assertEqual(result["changed"],["docs/FORGE_NOTES.md"])
        self.assertEqual((self.checkout/"docs/FORGE_NOTES.md").read_bytes(),approved)
        self.assertFalse((self.root/"docs/FORGE_NOTES.md").exists())
        with self.assertRaises(ValueError):apply_document(self.cid,approved,self.base)
    def test_changed_plan(self):
        _,approved=candidate_plan(self.cid,self.base)
        self.plan.write_text("Different")
        with self.assertRaises(ValueError):apply_document(self.cid,approved,self.base)
    def test_dirty(self):
        (self.checkout/"docs/original.md").write_text("Changed")
        with self.assertRaises(ValueError):candidate_plan(self.cid,self.base)
    def test_symlink_plan(self):
        self.plan.unlink()
        self.plan.symlink_to(self.root/"docs/original.md")
        with self.assertRaises(OSError):candidate_plan(self.cid,self.base)

if __name__=="__main__":unittest.main()
