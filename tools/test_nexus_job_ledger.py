import json
import tempfile
import threading
import unittest
import uuid
from pathlib import Path
from nexus_jobs import Registry

class LedgerTests(unittest.TestCase):
    def test_recovery_and_persistence(self):
        with tempfile.TemporaryDirectory() as tmp:
            path=Path(tmp)/"jobs.json"
            row={"id":str(uuid.uuid4()),"script":"python_check","status":"RUNNING","started":1,"elapsed_ms":0,"log":""}
            path.write_text(json.dumps([row]))
            registry=Registry(threading.Lock())
            registry.attach_ledger(tmp)
            self.assertEqual(registry.list()["jobs"][0]["status"],"INTERRUPTED")
            self.assertEqual(json.loads(path.read_text())[0]["status"],"INTERRUPTED")
            self.assertTrue(registry.list()["persistent"])
    def test_bad_ledger_fails_closed(self):
        with tempfile.TemporaryDirectory() as tmp:
            path=Path(tmp)/"jobs.json"
            path.write_text("bad")
            with self.assertRaises(ValueError): Registry(threading.Lock()).attach_ledger(tmp)
            self.assertEqual(path.read_text(),"bad")
    def test_failed_write_blocks_new_jobs(self):
        from unittest.mock import patch
        with tempfile.TemporaryDirectory() as tmp:
            lock=threading.Lock()
            registry=Registry(lock)
            registry.attach_ledger(tmp)
            with patch("nexus_jobs.os.replace",side_effect=OSError("disk")):
                self.assertIsNone(registry.start("python_check"))
            self.assertTrue(registry.list()["ledger_error"])
            self.assertIsNone(registry.start("python_check"))
            self.assertTrue(lock.acquire(False));lock.release()

if __name__=="__main__": unittest.main()
