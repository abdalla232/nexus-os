import tempfile
import json
from pathlib import Path
import unittest
from unittest.mock import Mock,patch
from nexus_guardian import Guardian

class GuardianTests(unittest.TestCase):
    def setUp(self):
        self.temp=tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.jobs=Mock()
        self.jobs.start.return_value={"id":"test-job"}
        self.jobs.stop_all.return_value=1
        self.guard=Guardian(self.jobs)
        self.guard.attach(self.temp.name)
    def test_api_defaults_disabled(self):
        self.assertFalse(self.guard.snapshot()["allowed"]["api_anything_check"])
        self.assertFalse(self.guard.snapshot()["allowed"]["api_anything_read"])
        self.assertFalse(self.guard.snapshot()["allowed"]["session_research"])
        self.assertFalse(self.guard.snapshot()["allowed"]["session_learn"])
        self.assertIsNone(self.guard.start("session_learn"))
        self.assertIsNone(self.guard.start("session_research"))
        self.assertIsNone(self.guard.start("api_anything_read"))
        self.jobs.start.assert_not_called()
    def test_old_policy_migrates_without_widening(self):
        path=Path(self.temp.name)/"guardian.json"
        data=json.loads(path.read_text())
        data["allowed"]={"python_check":False,"tools_check":True,"workspace_check":True}
        data["paused"]=True
        path.write_text(json.dumps(data))
        restored=Guardian(self.jobs)
        restored.attach(self.temp.name)
        self.assertTrue(restored.snapshot()["paused"])
        self.assertFalse(restored.snapshot()["allowed"]["python_check"])
        self.assertFalse(restored.snapshot()["allowed"]["api_anything_read"])
        self.assertFalse(restored.snapshot()["allowed"]["session_research"])
        self.assertFalse(restored.snapshot()["allowed"]["session_learn"])
    def test_shrine_permission_is_persistent_separate_and_revocable(self):
        self.assertFalse(self.guard.snapshot()["allowed"]["shrine_chat_control"])
        self.assertFalse(self.guard.authorize_shrine_control("start"))
        self.guard.set_rule("shrine_chat_control",True)
        restored=Guardian(self.jobs)
        restored.attach(self.temp.name)
        self.assertTrue(restored.authorize_shrine_control("switch"))
        with self.assertRaises(ValueError):restored.start("shrine_chat_control")
        restored.set_rule("shrine_chat_control",False)
        self.assertFalse(restored.authorize_shrine_control("stop"))
        self.jobs.start.assert_not_called()

    def test_approved(self):
        self.assertEqual(self.guard.start("python_check")["id"],"test-job")
        self.assertEqual(self.guard.snapshot()["audit"][0]["event"],"DISPATCHED")
    def test_deny_both_paths(self):
        self.guard.set_rule("python_check",False)
        for source in ("agent","manual"):
            self.assertIsNone(self.guard.start("python_check",source))
        self.jobs.start.assert_not_called()
    def test_pause_and_restore(self):
        self.guard.set_pause(True)
        self.jobs.stop_all.assert_called_once()
        self.assertIsNone(self.guard.start("tools_check"))
        restored=Guardian(self.jobs)
        restored.attach(self.temp.name)
        self.assertTrue(restored.snapshot()["paused"])
        self.assertIsNone(restored.start("workspace_check"))
        restored.set_pause(False)
        self.assertIsNotNone(restored.start("workspace_check"))
    def test_denied_rule_persists(self):
        self.guard.set_rule("tools_check",False)
        restored=Guardian(self.jobs)
        restored.attach(self.temp.name)
        self.assertFalse(restored.snapshot()["allowed"]["tools_check"])
    def test_audit_failure(self):
        with patch("nexus_guardian.os.replace",side_effect=OSError("disk")):
            self.assertIsNone(self.guard.start("python_check"))
        self.jobs.start.assert_not_called()
        self.assertFalse(self.guard.snapshot()["ready"])
        self.assertTrue(self.guard.snapshot()["paused"])
    def test_unknown(self):
        with self.assertRaises(ValueError):self.guard.start("shell")
    def test_reject(self):
        self.guard.reject("python_check")
        self.assertEqual(self.guard.snapshot()["audit"][0]["event"],"REJECTED")
        self.jobs.start.assert_not_called()

if __name__=="__main__":unittest.main()
