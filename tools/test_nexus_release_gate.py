import unittest
from unittest.mock import patch
from nexus_release_gate import release_gate,PIN
from nexus_forge_tester import EXPECTED

class ReleaseGateTests(unittest.TestCase):
    def test_pass(self):
        data={"base":PIN,"test_status":"KOTLIN_TESTED","test_source_sha256":"digest","test_log":EXPECTED}
        with patch("nexus_release_gate.verified_candidate",return_value=(data,"source","digest")):
            self.assertEqual(release_gate("candidate")[2],"digest")
    def test_wrong_base(self):
        data={"base":"other","test_status":"KOTLIN_TESTED","test_source_sha256":"digest","test_log":EXPECTED}
        with patch("nexus_release_gate.verified_candidate",return_value=(data,"source","digest")):
            with self.assertRaises(ValueError):release_gate("candidate")
    def test_missing_or_changed_test(self):
        for evidence in ({},{"test_status":"KOTLIN_TESTED","test_source_sha256":"wrong","test_log":EXPECTED},
                         {"test_status":"CONTRACT_FAILED","test_source_sha256":"digest","test_log":EXPECTED}):
            data={"base":PIN,**evidence}
            with patch("nexus_release_gate.verified_candidate",return_value=(data,"source","digest")):
                with self.assertRaises(ValueError):release_gate("candidate")

if __name__=="__main__":unittest.main()
