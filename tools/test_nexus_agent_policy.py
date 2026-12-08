import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch
from nexus_agent_policy import AgentPolicy, RULES


class PolicyTests(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.root = Path(self.tmp.name)
        self.policy = AgentPolicy(self.root)
        self.guardian = {"ready":True,"paused":False}
        self.flags = dict.fromkeys(RULES,True)

    def row(self, name="core_model_read", **overrides):
        args = dict(guardian=self.guardian,flags=self.flags,resource_ok=True,runtime_ready=True)
        args.update(overrides)
        return self.policy.snapshot(**args)["capabilities"][name]

    def test_existing_behavior(self):
        self.assertTrue(all(self.row(name)["eligible"] for name in RULES))
        self.assertFalse(self.policy.path.exists())

    def test_persistence_and_independent_rules(self):
        self.policy.update("local_core_read",False,0,True)
        self.policy = AgentPolicy(self.root)
        self.assertEqual(self.policy.revision,1)
        self.assertEqual(self.row("local_core_read")["reason"],"RULE_DISABLED")
        self.assertTrue(self.row("local_skill_run")["eligible"])
        self.assertTrue(self.row()["eligible"])
        self.assertEqual(self.policy.path.stat().st_mode & 0o777,0o600)

    def test_approval_and_revision(self):
        for args in [("local_core_read",False,0,False),("unknown",False,0,True),("local_core_read",1,0,True)]:
            with self.assertRaises(ValueError):
                self.policy.update(*args)
        self.policy.update("core_model_read",False,0,True)
        with self.assertRaises(ValueError):
            self.policy.update("core_model_read",True,0,True)
        self.assertEqual(self.row()["reason"],"RULE_DISABLED")

    def test_existing_gates(self):
        self.assertEqual(self.row(flags={})["reason"],"FEATURE_DISABLED")
        self.assertEqual(self.row(guardian={})["reason"],"GUARDIAN_UNAVAILABLE")
        self.assertEqual(self.row(guardian={"ready":True,"paused":True})["reason"],"GUARDIAN_PAUSED")
        self.assertEqual(self.row(resource_ok=False)["reason"],"RESOURCE_DENIED")
        self.assertEqual(self.row("local_skill_run",runtime_ready=False)["reason"],"RUNTIME_DISABLED")

    def test_corruption(self):
        self.policy.path.write_text("{broken",encoding="utf-8")
        self.policy.path.chmod(0o600)
        self.policy = AgentPolicy(self.root)
        self.assertEqual(self.row()["reason"],"POLICY_UNAVAILABLE")
        with self.assertRaises(OSError):
            self.policy.update("core_model_read",True,0,True)

    def test_symlink_and_permissions(self):
        target = self.root/"other"
        target.write_text("{}",encoding="utf-8")
        self.policy.path.symlink_to(target)
        self.assertTrue(AgentPolicy(self.root).failed)
        self.policy.path.unlink()
        self.policy.update("core_model_read",True,0,True)
        self.policy.path.chmod(0o644)
        self.assertTrue(AgentPolicy(self.root).failed)

    def test_write_failure_closes_policy(self):
        with patch("nexus_agent_policy.os.replace",side_effect=OSError("test")):
            with self.assertRaises(OSError):
                self.policy.update("core_model_read",False,0,True)
        self.assertTrue(all(not self.row(name)["eligible"] for name in RULES))
        self.assertEqual(list(self.root.iterdir()),[])


if __name__ == "__main__":
    unittest.main()
