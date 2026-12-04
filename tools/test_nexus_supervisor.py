import tempfile
import unittest
from unittest.mock import Mock, patch
from nexus_supervisor import admission, job_gate, MIB, proc_kb
from nexus_guardian import Guardian

class SupervisorTests(unittest.TestCase):
    def test_memory_threshold(self):
        self.assertEqual(admission({"total_bytes":8192*MIB,"available_bytes":400*MIB}),"LOW_MEMORY")
        self.assertEqual(admission({"total_bytes":8192*MIB,"available_bytes":500*MIB}),"OK")
        self.assertEqual(admission({"total_bytes":None,"available_bytes":None}),"UNKNOWN")
    def test_missing_proc(self):
        self.assertEqual(proc_kb("/nonexistent/nexus-proc-file",{"MemTotal"}),{})
    def test_unknown_lightweight_only(self):
        with patch("nexus_supervisor.memory",return_value={"total_bytes":None,"available_bytes":None}):
            self.assertTrue(job_gate())
    def test_guardian_gate(self):
        jobs=Mock()
        with tempfile.TemporaryDirectory() as directory:
            guard=Guardian(jobs,admission=lambda:False)
            guard.attach(directory)
            for source in ("manual","agent"):
                self.assertIsNone(guard.start("python_check",source))
            jobs.start.assert_not_called()
            self.assertEqual(guard.snapshot()["audit"][0]["event"],"RESOURCE_DENIED")
            self.assertFalse(guard.snapshot()["paused"])
    def test_low_memory_gate(self):
        with patch("nexus_supervisor.memory",return_value={"total_bytes":8192*MIB,"available_bytes":100*MIB}):
            self.assertFalse(job_gate())

if __name__=="__main__":unittest.main()
