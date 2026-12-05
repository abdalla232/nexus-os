import tempfile
import threading
import unittest
from pathlib import Path
from unittest.mock import Mock,patch
from nexus_forge_ui_tester import Tester
from nexus_forge_tester import EXPECTED

class UITesterTests(unittest.TestCase):
    def setUp(self):
        t=tempfile.TemporaryDirectory();self.addCleanup(t.cleanup)
        self.base=Path(t.name);self.cid="a"*12;(self.base/self.cid).mkdir()
        self.digest="b"*64;self.data={"id":self.cid,"base":"c"*40}
        self.guard=Mock();self.guard.lock=threading.RLock()
        self.guard.paused=False;self.guard.failed=False;self.guard.path=self.base
        self.guard.authorize_forge_test.return_value=True
        self.runner=Mock(return_value=("KOTLIN_TESTED",EXPECTED,"kotlin-compiler-embeddable-1.9.23.jar"))
        self.lock=threading.Lock()
        self.t=Tester(self.lock,self.guard,self.base,self.runner,lambda:True)
        self.req={"id":self.cid,"source_sha256":self.digest,"approved":True}
    def test_success(self):
        with patch("nexus_forge_ui_tester.verified_candidate",return_value=(dict(self.data),"source",self.digest)):
            code,result=self.t.run(self.req)
        self.assertEqual(code,200);self.assertEqual(result["passed"],23)
        self.assertTrue((self.base/self.cid/"manifest.json").exists())
        self.runner.assert_called_once_with("source")
    def test_approval(self):
        with self.assertRaises(ValueError):self.t.run({**self.req,"approved":False})
        self.runner.assert_not_called()
    def test_changed(self):
        with patch("nexus_forge_ui_tester.verified_candidate",return_value=(self.data,"source","d"*64)):
            self.assertEqual(self.t.run(self.req)[0],409)
        self.runner.assert_not_called()
    def test_pause(self):
        self.guard.authorize_forge_test.return_value=False
        with patch("nexus_forge_ui_tester.verified_candidate",return_value=(self.data,"source",self.digest)):
            self.assertEqual(self.t.run(self.req)[0],409)
        self.runner.assert_not_called()
    def test_busy(self):
        self.lock.acquire()
        try:self.assertEqual(self.t.run(self.req)[0],409)
        finally:self.lock.release()
        self.runner.assert_not_called()
    def test_bad_success(self):
        self.runner.return_value=("KOTLIN_TESTED","not pass","kotlin-compiler-embeddable-1.9.23.jar")
        with patch("nexus_forge_ui_tester.verified_candidate",return_value=(self.data,"source",self.digest)):
            self.assertEqual(self.t.run(self.req)[0],503)
        self.assertFalse((self.base/self.cid/"manifest.json").exists())
    def test_pause_during_test(self):
        def run(_):
            self.guard.paused=True
            return ("KOTLIN_TESTED",EXPECTED,"kotlin-compiler-embeddable-1.9.23.jar")
        self.t.runner=run
        with patch("nexus_forge_ui_tester.verified_candidate",return_value=(self.data,"source",self.digest)):
            self.assertEqual(self.t.run(self.req)[0],409)
        self.assertFalse((self.base/self.cid/"manifest.json").exists())
