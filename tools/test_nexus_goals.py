import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch
from nexus_goals import GoalRegistry, LIMIT

class GoalTests(unittest.TestCase):
    def setUp(self):
        self.tmp=tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.g=GoalRegistry(self.tmp.name,clock=lambda:100)

    def create(self):
        return self.g.create("Build Nexus","Verify an APK",["Build","Test"])

    def change(self,row,action,evidence=None):
        return self.g.change(row["id"],row["revision"],action,evidence)

    def test_persistence_and_order(self):
        row=self.create()
        row=self.change(row,"complete_step","Build succeeded")
        self.assertEqual(row["state"],"OPEN")
        self.assertEqual(row["steps"][0]["evidence"],"Build succeeded")
        self.assertFalse(row["steps"][1]["done"])
        restarted=GoalRegistry(self.tmp.name)
        self.assertEqual(restarted.list(),[row])
        row=restarted.change(row["id"],row["revision"],"complete_step","Device test passed")
        self.assertEqual(row["state"],"COMPLETE")

    def test_pause_resume_and_stale_revision(self):
        original=self.create()
        paused=self.change(original,"pause")
        self.assertEqual(paused["state"],"PAUSED")
        with self.assertRaises(ValueError): self.change(paused,"complete_step","result")
        with self.assertRaises(ValueError): self.change(original,"complete_step","result")
        resumed=self.change(paused,"resume")
        self.assertEqual(resumed["state"],"OPEN")

    def test_reopen_and_delete(self):
        row=self.create()
        with self.assertRaises(ValueError): self.change(row,"reopen_step")
        row=self.change(row,"complete_step","first")
        row=self.change(row,"complete_step","second")
        row=self.change(row,"reopen_step")
        self.assertEqual(row["state"],"OPEN")
        self.assertEqual(row["steps"][1],{"text":"Test","done":False,"evidence":""})
        self.assertEqual(row["steps"][0]["evidence"],"first")
        self.assertEqual(self.change(row,"delete"),{"deleted":row["id"]})
        self.assertEqual(self.g.list(),[])

    def test_validation(self):
        for args in (("", "objective", ["step"]), ("title","objective",[]), ("title","objective",["x"]*9), ("title","objective",["x"*241]), ("title","objective",["x\0"])):
            with self.subTest(args=args), self.assertRaises(ValueError): self.g.create(*args)
        row=self.create()
        for action,evidence in (("complete_step",""),("complete_step",None),("pause","unexpected"),("unknown",None)):
            with self.assertRaises(ValueError): self.change(row,action,evidence)
        self.assertEqual(self.g.list(),[row])

    def test_capacity(self):
        for _ in range(LIMIT): self.create()
        with self.assertRaises(ValueError): self.create()
        self.assertEqual(len(self.g.list()),LIMIT)

    def test_corruption_and_symlink(self):
        self.g.path.write_text("bad")
        self.g.path.chmod(0o600)
        with self.assertRaises(ValueError): self.create()
        self.assertEqual(self.g.path.read_text(),"bad")
        self.g.path.unlink()
        target=Path(self.tmp.name)/"other"
        target.write_text("unchanged")
        self.g.path.symlink_to(target)
        with self.assertRaises(OSError): self.g.list()
        self.assertEqual(target.read_text(),"unchanged")

    def test_failed_replace_stops_further_writes(self):
        row=self.create()
        with patch("nexus_goals.os.replace",side_effect=OSError("disk")):
            with self.assertRaises(OSError): self.change(row,"pause")
        with self.assertRaises(OSError): self.g.list()
        self.assertEqual(GoalRegistry(self.tmp.name).list(),[row])

if __name__=="__main__":
    unittest.main()
