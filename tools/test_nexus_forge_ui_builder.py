import threading
import unittest
from unittest.mock import Mock,patch
from nexus_forge_ui_builder import Builder,eligible,PINS

class BuilderTests(unittest.TestCase):
    def setUp(self):
        self.guard=Mock();self.guard.lock=threading.RLock()
        self.guard.paused=False;self.guard.failed=False;self.guard.path="ready"
        self.guard.authorize_forge_build.return_value=True
        self.lock=threading.Lock();self.b=Builder(self.lock,self.guard)
        self.cid="a"*12;self.digest="b"*64;self.pin=next(iter(PINS))
        self.req={"id":self.cid,"base":self.pin,"source_sha256":self.digest,"approved":True}
    def test_unapproved(self):
        with self.assertRaises(ValueError):self.b.run({**self.req,"approved":False})
    def test_busy(self):
        self.lock.acquire()
        try:self.assertEqual(self.b.run(self.req)[0],409)
        finally:self.lock.release()
    def test_digest(self):
        with patch("nexus_forge_ui_builder.eligible",return_value=({"base":self.pin},"src","c"*64)):
            self.assertEqual(self.b.run(self.req)[0],409)
        self.guard.authorize_forge_build.assert_not_called()
    def test_paused(self):
        self.guard.authorize_forge_build.return_value=False
        with patch("nexus_forge_ui_builder.eligible",return_value=({"base":self.pin},"src",self.digest)):
            self.assertEqual(self.b.run(self.req)[0],409)
    def test_wrong_pin(self):
        with patch("nexus_forge_ui_builder.verified_candidate",return_value=({"base":"c"*40},"src",self.digest)):
            with self.assertRaises(ValueError):eligible(self.cid)
    def test_checkpoint(self):
        self.guard.paused=True
        with self.assertRaises(RuntimeError):self.b.checkpoint()
    def test_idle(self):
        self.assertFalse(self.b.status(self.cid)["active"])
