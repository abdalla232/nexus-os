import json
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

from nexus_goals import GoalRegistry
from nexus_skill_runtime import RuntimeRegistry, digest
from nexus_core_recovery import RecoveryStore


class RecoveryTests(unittest.TestCase):
    def setUp(self):
        self.temp=tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root=Path(self.temp.name)
        self.goals=GoalRegistry(self.root)
        self.skills=RuntimeRegistry(self.root)
        self.store=RecoveryStore(self.root)
        self.goal=self.goals.create("Example","Review local evidence",["Check status","Review report"])
        self.goals.change(self.goal["id"],1,"complete_step","Reviewed")
        manifest={"schema":"nexus-skill-runtime-v1","id":"count","description":"Count words",
                  "steps":["word_count"],"dependencies":[]}
        self.skills.install(manifest,digest(manifest),None)

    def capture(self):
        return self.store.capture(self.goals,self.skills,None,True)["sha256"]

    def restore(self,section,sha,allowed=lambda:True,authorize=lambda a,n:True):
        return self.store.restore(self.goals,self.skills,section,sha,True,allowed,authorize)

    def test_backup_is_private_and_checked(self):
        sha=self.capture()
        status=self.store.status(self.goals,self.skills)
        self.assertEqual(status["sha256"],sha)
        self.assertEqual(status["counts"],{"goals":1,"skills":1})
        self.assertEqual(self.store.path.stat().st_mode&0o777,0o600)
        self.assertNotIn("payload",status)
        self.assertFalse(status["automatic_restore"])

    def test_goal_recovery_paused_and_new_identity(self):
        sha=self.capture()
        self.goals.change(self.goal["id"],2,"delete")
        self.restore("goals",sha)
        row=self.goals.list()[0]
        self.assertNotEqual(row["id"],self.goal["id"])
        self.assertEqual(row["state"],"PAUSED")
        self.assertEqual(row["revision"],1)
        self.assertEqual(row["steps"][0]["evidence"],"Reviewed")
        with self.assertRaises(ValueError):
            self.restore("goals",sha)

    def test_skill_recovery_requires_authorization(self):
        sha=self.capture()
        row=self.skills.list()[0]
        self.skills.remove("count",row["sha256"])
        with self.assertRaises(ValueError):
            self.restore("skills",sha,authorize=lambda a,n:False)
        self.assertEqual(self.skills.list(),[])
        calls=[]
        result=self.restore("skills",sha,authorize=lambda a,n:calls.append((a,n)) or True)
        self.assertEqual(calls,[("install","count")])
        self.assertEqual(self.skills.list(),[row])
        self.assertFalse(result["automatic_execution"])

    def test_no_overwrite_or_stale_approval(self):
        sha=self.capture()
        with self.assertRaises(ValueError):
            self.restore("goals",sha)
        with self.assertRaises(ValueError):
            self.store.capture(self.goals,self.skills,None,True)
        with self.assertRaises(ValueError):
            self.store.capture(self.goals,self.skills,sha,False)
        with self.assertRaises(ValueError):
            self.restore("skills","wrong")
        self.assertEqual(self.store.read()["sha256"],sha)

    def test_corruption(self):
        self.capture()
        data=json.loads(self.store.path.read_text())
        data["payload"]["goals"][0]["title"]="Changed"
        self.store.path.write_text(json.dumps(data))
        with self.assertRaises(ValueError):
            self.store.read()

    def test_revocation_and_atomic_capture_failure(self):
        sha=self.capture()
        self.goals.change(self.goal["id"],2,"delete")
        with self.assertRaises(ValueError):
            self.restore("goals",sha,allowed=lambda:False)
        self.assertEqual(self.goals.list(),[])
        with patch("nexus_core_recovery.os.replace",side_effect=OSError("test")):
            with self.assertRaises(OSError):
                self.store.capture(self.goals,self.skills,sha,True)
        self.assertEqual(self.store.read()["sha256"],sha)

    def test_nonprivate_and_symlink_refused(self):
        self.capture()
        self.store.path.chmod(0o644)
        with self.assertRaises(ValueError):
            self.store.read()
        target=self.root/"other.json"
        self.store.path.rename(target)
        self.store.path.symlink_to(target)
        with self.assertRaises(OSError):
            self.store.read()


if __name__=="__main__":
    unittest.main()
