import unittest
from nexus_forge_preflight import decide


class PreflightTests(unittest.TestCase):
    def setUp(self):
        self.facts = dict(scope="chat-ui",status="REVIEW_REQUIRED",head_matches=True,
                          guardian_ready=True,plan_recorded=True,plan_matches=True,
                          source_matches=True,test_matches=True,test_failed=False,
                          test_resources=True,build_base_pinned=True,build_resources=True)

    def check(self, expected, **changes):
        self.assertEqual(decide(dict(self.facts, **changes)), expected)

    def test_build_preview(self):
        self.check(("BUILD_PREVIEW", []))

    def test_scope_and_head(self):
        self.check(("BLOCKED", ["CANDIDATE_SCOPE_OR_BASE"]), head_matches=False)
        self.check(("BLOCKED", ["CANDIDATE_SCOPE_OR_BASE"]), status="OUT_OF_SCOPE")

    def test_plan_and_guardian(self):
        self.check(("BLOCKED", ["PLAN_EVIDENCE_MISMATCH"]), plan_matches=False)
        self.check(("BLOCKED", ["GUARDIAN_PAUSED_OR_UNAVAILABLE"]), guardian_ready=False)

    def test_plan_missing(self):
        self.check(("PLAN_REVIEW", []), plan_recorded=False, status="NO_CHANGES")
        self.check(("MANUAL_REVIEW", ["CHANGES_WITHOUT_PLAN"]), plan_recorded=False)

    def test_document(self):
        self.check(("REVIEW_DOCUMENT", []), scope="docs")

    def test_source_contract(self):
        self.check(("BLOCKED", ["STATIC_CONTRACT_OR_SOURCE_MISMATCH"]), source_matches=False)
        self.check(("PROPOSE_EDIT", []), status="NO_CHANGES")

    def test_test_failure_and_resources(self):
        self.check(("REVIEW_TEST_FAILURE", []), test_matches=False, test_failed=True)
        self.check(("TEST_PREVIEW", []), test_matches=False)
        self.check(("BLOCKED", ["TEST_RESOURCES_OR_TOOLCHAIN"]), test_matches=False, test_resources=False)

    def test_build_pin_and_resources(self):
        self.check(("BLOCKED", ["BUILD_BASE_NOT_PINNED"]), build_base_pinned=False)
        self.check(("BLOCKED", ["BUILD_RESOURCES_OR_TOOLCHAIN"]), build_resources=False)


if __name__ == "__main__":
    unittest.main()
