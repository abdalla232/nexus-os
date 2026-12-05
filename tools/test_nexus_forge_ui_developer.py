import unittest
from unittest.mock import Mock,patch
import threading
from nexus_forge_ui_developer import Developer

class DeveloperTests(unittest.TestCase):
    def test_approval_required(self):
        guard=Mock()
        d=Developer(threading.Lock(),guard)
        with self.assertRaises(ValueError):d.action("apply",{"id":"a"*12,"approval_sha256":"b"*64,"approved":False})
        guard.authorize_forge_developer.assert_not_called()
    def test_digest_mismatch(self):
        guard=Mock();d=Developer(threading.Lock(),guard)
        with patch("nexus_forge_ui_developer.preview",return_value={"approval_sha256":"c"*64}):
            self.assertEqual(d.action("apply",{"id":"a"*12,"approval_sha256":"b"*64,"approved":True})[0],409)
        guard.authorize_forge_developer.assert_not_called()
    def test_kotlin_requires_ticket(self):
        guard=Mock();guard.lock=threading.RLock();guard.paused=False;guard.failed=False;guard.path="present"
        guard.authorize_forge_developer.return_value=True
        d=Developer(threading.Lock(),guard,resource_ok=lambda:True)
        p={"approval_sha256":"b"*64,"mode":"REVIEWED_KOTLIN_CONTRACT"}
        with patch("nexus_forge_ui_developer.preview",return_value=p):
            self.assertEqual(d.action("apply",{"id":"a"*12,"approval_sha256":"b"*64,"approved":True})[0],409)
    def test_busy(self):
        lock=threading.Lock();lock.acquire()
        d=Developer(lock,Mock())
        self.assertEqual(d.action("propose",{"id":"a"*12,"approval_sha256":"b"*64,"approved":True})[0],409)
