import json
import tempfile
import unittest
import uuid
from unittest.mock import Mock
from nexus_missions import Missions


class MissionTests(unittest.TestCase):
    def setUp(self):
        self.tmp=tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.rows=[]
        self.jobs=Mock()
        self.jobs.list.side_effect=lambda:{"persistent":True,"ledger_error":False,"jobs":self.rows}
        self.guardian=Mock()
        self.guardian.snapshot.return_value={"ready":True,"paused":False,"allowed":{"python_check":True,"workspace_check":True}}
        self.m=Missions(self.tmp.name,self.jobs,self.guardian)
        self.row=self.m.create("Test",["python_check","workspace_check"])

    def start(self):
        def dispatch(tool,source):
            self.assertEqual(self.m.snapshot()["missions"][0]["steps"][0]["state"],"UNCONFIRMED")
            job={"id":str(uuid.uuid4()),"script":tool,"status":"RUNNING","log":""}
            self.rows.append(job)
            return job
        self.guardian.start.side_effect=dispatch
        self.row=self.m.change(self.row["id"],self.row["revision"],"start")
        return self.row

    def change(self,action):
        self.row=self.m.change(self.row["id"],self.row["revision"],action)
        return self.row

    def test_create_never_dispatches(self):
        self.guardian.start.assert_not_called()
        for steps in ([],["python_check","python_check"],["session_learn"],["shell"]):
            with self.assertRaises(ValueError):
                self.m.create("Invalid",steps)

    def test_bound_receipt_and_stale_revision(self):
        original=self.row["revision"]
        self.start()
        self.assertEqual(self.row["steps"][0]["job"],self.rows[0]["id"])
        with self.assertRaises(ValueError):
            self.m.change(self.row["id"],original,"start")
        with self.assertRaises(ValueError):
            self.change("start")
        self.guardian.start.assert_called_once()

    def test_active_receipt_unchanged(self):
        self.start()
        revision=self.row["revision"]
        self.change("reconcile")
        self.assertEqual(self.row["revision"],revision)

    def test_restart_completed_receipt_advances(self):
        self.start()
        self.rows[0].update(status="COMPLETED",log=json.dumps({"json_roundtrip":True}))
        self.m=Missions(self.tmp.name,self.jobs,self.guardian)
        self.assertEqual(self.m.snapshot()["missions"][0]["steps"][0]["state"],"AWAITING_RECEIPT")
        self.change("reconcile")
        self.assertEqual([s["state"] for s in self.row["steps"]],["COMPLETE","PENDING"])
        self.guardian.start.assert_called_once()

    def test_failed_or_partial_receipt_blocks(self):
        self.start()
        self.rows[0].update(status="COMPLETED",log=json.dumps({"json_roundtrip":False}))
        self.change("reconcile")
        self.assertEqual(self.row["steps"][0]["state"],"BLOCKED")
        with self.assertRaises(ValueError):
            self.change("start")

    def test_missing_receipt_blocks(self):
        self.start()
        self.rows.clear()
        self.change("reconcile")
        self.assertEqual(self.row["steps"][0]["state"],"BLOCKED")

    def test_unconfirmed_dispatch_never_replays(self):
        self.guardian.start.return_value=None
        self.change("start")
        self.assertEqual(self.row["steps"][0]["state"],"UNCONFIRMED")
        self.m=Missions(self.tmp.name,self.jobs,self.guardian)
        with self.assertRaises(ValueError):
            self.change("start")
        self.guardian.start.assert_called_once()

    def test_denied_and_bad_ledger(self):
        self.guardian.snapshot.return_value={"ready":True,"paused":True}
        with self.assertRaises(ValueError):
            self.change("start")
        self.jobs.list.side_effect=None
        self.jobs.list.return_value={"persistent":True,"ledger_error":True,"jobs":[]}
        with self.assertRaises(ValueError):
            self.change("start")
        self.guardian.start.assert_not_called()
        self.assertEqual(self.m.snapshot()["missions"][0]["steps"][0]["state"],"PENDING")


if __name__=="__main__":
    unittest.main()
