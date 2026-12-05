import tempfile
import threading
import unittest
from pathlib import Path
from unittest.mock import Mock,patch
from nexus_forge_planner import Planner,sha,planning_prompt

class PlannerTests(unittest.TestCase):
    def setUp(self):
        temp=tempfile.TemporaryDirectory();self.addCleanup(temp.cleanup)
        self.base=Path(temp.name);self.cid="a"*12;(self.base/self.cid).mkdir()
        self.data={"id":self.cid,"task":"Write notes","scope":"docs","base":"b"*40}
        self.guard=Mock();self.guard.lock=threading.RLock();self.guard.paused=False;self.guard.failed=False;self.guard.path=self.base
        self.guard.authorize_forge_plan.return_value=True
        self.lock=threading.Lock();self.invoke=Mock(return_value="Plan text")
        self.p=Planner(self.lock,self.guard,self.base,self.invoke,lambda:True)
        self.req={"id":self.cid,"prompt_sha256":sha(planning_prompt(self.data)),"approved":True}
    def test_approval(self):
        with self.assertRaises(ValueError):self.p.generate({**self.req,"approved":False})
        self.invoke.assert_not_called()
    def test_pause(self):
        self.guard.authorize_forge_plan.return_value=False
        with patch("nexus_forge_planner.clean",return_value=self.data):
            self.assertEqual(self.p.generate(self.req)[0],409)
        self.invoke.assert_not_called()
    def test_digest(self):
        with patch("nexus_forge_planner.clean",return_value=self.data):
            self.assertEqual(self.p.generate({**self.req,"prompt_sha256":"0"*64})[0],409)
        self.invoke.assert_not_called()
    def test_saved(self):
        with patch("nexus_forge_planner.clean",return_value=dict(self.data)):
            code,body=self.p.generate(self.req)
        self.assertEqual(code,200);self.assertEqual(body["plan"],"Plan text\n")
        self.assertEqual(body["sha256"],sha(body["plan"]))
    def test_pause_during_model(self):
        def invoke(*args):
            self.guard.paused=True
            return "Plan text"
        self.p.invoke=invoke
        with patch("nexus_forge_planner.clean",return_value=self.data):
            self.assertEqual(self.p.generate(self.req)[0],409)
        self.assertEqual(list((self.base/self.cid).iterdir()),[])
if __name__=="__main__":unittest.main()
