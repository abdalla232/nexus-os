import os
import threading
import time
import unittest
from unittest.mock import patch
from nexus_jobs import Registry
from nexus_job_tasks import run

class JobTests(unittest.TestCase):
    def test_catalog_and_allowlist(self):
        registry=Registry(threading.Lock())
        self.assertEqual(len(registry.catalog()["scripts"]),10)
        skills = {row["id"]: row["present"] for row in registry.catalog()["skills"]}
        self.assertEqual(set(skills), {"gpt-taste", "nexus-codex-integration", "nexus-forge-workflow",
                                       "nexus-mobile-qa", "nexus-release-guardian", "nexus-runtime-compat"})
        self.assertIs(skills["gpt-taste"], True)
        with self.assertRaises(ValueError): registry.start("sh")
        with self.assertRaises(ValueError): registry.start(["python_check"])
    def test_busy(self):
        lock=threading.Lock()
        registry=Registry(lock)
        with lock: self.assertIsNone(registry.start("python_check"))
    def test_python_job(self):
        lock=threading.Lock()
        registry=Registry(lock)
        with patch.dict(os.environ, {"PREFIX": "/system"}):
            row=registry.start("python_check")
            self.assertIsNotNone(row)
            deadline=time.monotonic()+12
            while time.monotonic()<deadline:
                result=registry.list()["jobs"][0]
                if result["status"] not in {"QUEUED","RUNNING","STOPPING"}: break
                time.sleep(.05)
            self.assertEqual(result["status"],"COMPLETED",result)
            self.assertIn("json_roundtrip", result["log"])
            self.assertFalse(registry.stop(row["id"]))
        self.assertTrue(lock.acquire(False));lock.release()
    def test_api_read_rate_gate(self):
        registry=Registry(threading.Lock())
        registry.api_read_last=time.time()
        self.assertIsNone(registry.start("api_anything_read"))
    def test_fixed_task(self):
        self.assertTrue(run("python_check")["json_roundtrip"])
        with self.assertRaises(ValueError): run("arbitrary")
if __name__=="__main__":
    unittest.main()
