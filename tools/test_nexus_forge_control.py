import threading
import unittest
import uuid
from unittest.mock import Mock
from nexus_forge_control import ForgeControl,validate

class ForgeControlTests(unittest.TestCase):
    def setUp(self):
        self.guard=Mock();self.guard.authorize_forge_prepare.return_value=True
        self.lock=threading.Lock()
        self.prepare=Mock(return_value=({"id":"a"*12,"scope":"docs"},None))
        self.control=ForgeControl(self.lock,self.guard,prepare_fn=self.prepare,resource_ok=lambda:True)
        self.data={"request":str(uuid.uuid4()),"task":"Write recovery notes","scope":"docs","approved":True}
    def test_create_and_duplicate(self):
        self.assertEqual(self.control.create(self.data)[0],200)
        self.assertEqual(self.control.create(self.data)[0],409)
        self.prepare.assert_called_once()
    def test_explicit_title(self):
        self.assertEqual(self.control.create({**self.data,"title":"Recovery notes"})[0],200)
        self.assertEqual(self.prepare.call_args.kwargs["title"],"Recovery notes")
    def test_invalid_title(self):
        for value in ("", "a"*81, "a\nb", 3):
            with self.assertRaises(ValueError):validate({**self.data,"title":value})
    def test_pause(self):
        self.guard.authorize_forge_prepare.return_value=False
        self.assertEqual(self.control.create(self.data)[0],409)
        self.prepare.assert_not_called()
    def test_busy(self):
        self.lock.acquire()
        try:self.assertEqual(self.control.create(self.data)[0],409)
        finally:self.lock.release()
        self.prepare.assert_not_called()
    def test_invalid(self):
        for changes in ({"approved":False},{"approved":1},{"scope":"guardian"},{"task":""},{"task":"x"*501},{"path":"/tmp"}):
            with self.assertRaises(ValueError):validate({**self.data,**changes})
        self.prepare.assert_not_called()
    def test_failed_prepare_consumes_request(self):
        self.prepare.side_effect=OSError("private path")
        code,body=self.control.create(self.data)
        self.assertEqual(code,503);self.assertNotIn("private path",str(body))
        self.assertEqual(self.control.create(self.data)[0],409)
    def test_resources(self):
        self.control.resource_ok=lambda:False
        self.assertEqual(self.control.create(self.data)[0],409)
        self.prepare.assert_not_called()
if __name__=="__main__":unittest.main()
