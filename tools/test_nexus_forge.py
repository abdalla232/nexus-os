import subprocess
import tempfile
import unittest
from pathlib import Path
from nexus_forge import prepare,inspect_candidate,list_candidates

class ForgeTests(unittest.TestCase):
    def setUp(self):
        self.tmp=tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.root=Path(self.tmp.name)/"source"
        self.base=Path(self.tmp.name)/"candidates"
        self.root.mkdir()
        self.git("init")
        self.git("config","user.name","Test")
        self.git("config","user.email","test@example.invalid")
        (self.root/"docs").mkdir()
        (self.root/"docs"/"original.md").write_text("original")
        self.git("add",".");self.git("commit","-m","initial")
    def git(self,*args):
        return subprocess.check_output(["git","-C",str(self.root),*args],stderr=subprocess.DEVNULL)
    def test_candidate_review(self):
        data,checkout=prepare("test","docs",self.root,self.base)
        self.assertEqual(inspect_candidate(data["id"],self.base)["status"],"NO_CHANGES")
        (checkout/"docs"/"FORGE_NOTES.md").write_text("candidate")
        self.assertEqual(inspect_candidate(data["id"],self.base)["status"],"REVIEW_REQUIRED")
        self.assertFalse((self.root/"docs"/"FORGE_NOTES.md").exists())
        (checkout/"docs"/"original.md").write_text("changed")
        self.assertEqual(inspect_candidate(data["id"],self.base)["status"],"OUT_OF_SCOPE")
        self.assertEqual(list_candidates(self.base)[0]["id"],data["id"])
    def test_dirty_source_rejected(self):
        (self.root/"untracked").write_text("dirty")
        with self.assertRaises(ValueError):prepare("test","docs",self.root,self.base)
    def test_unknown_scope(self):
        with self.assertRaises(ValueError):prepare("test","all",self.root,self.base)

if __name__=="__main__":unittest.main()
