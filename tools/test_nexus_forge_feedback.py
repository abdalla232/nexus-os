import json
import unittest
import uuid

from nexus_forge_feedback import recommendations


def job(script, status="COMPLETED", payload=None):
    return {"id": str(uuid.uuid4()), "script": script, "status": status,
            "log": json.dumps(payload) if payload is not None else ""}


def ledger(*jobs, persistent=True, error=False):
    return {"jobs": list(jobs), "persistent": persistent, "ledger_error": error}


class FeedbackTests(unittest.TestCase):
    def test_no_evidence_no_suggestion(self):
        for state in ("QUEUED", "RUNNING", "STOPPED", "INTERRUPTED"):
            result = recommendations(ledger(job("python_check", state)))
            self.assertEqual(result["state"], "NO_RECORDED_FINDINGS")
        self.assertEqual(recommendations(ledger(persistent=False))["state"], "LEDGER_UNAVAILABLE")
        self.assertEqual(recommendations(ledger(error=True))["items"], [])

    def test_coverage_and_entry_evidence(self):
        rows = [job("session_research", payload={"workflow":"session_research_v1",
                "result":{"verdict":v}}) for v in ("NO_OBSERVATIONS", "NO_CLOSED_REPLAY_TRADES")]
        items = recommendations(ledger(*rows))["items"]
        self.assertEqual([x["code"] for x in items], ["COVERAGE", "ENTRY_EVIDENCE"])
        self.assertEqual(items[0]["job"], rows[0]["id"])
        self.assertTrue(all(x["scope"] == "docs" and len(x["task"]) <= 500 for x in items))

    def test_memory_hypothesis(self):
        row = job("session_learn", payload={"workflow":"session_memory_v1","state":"SAVED",
                   "result":{"history":{"hypothesis":"TEST_REPRODUCIBILITY"}}})
        self.assertEqual(recommendations(ledger(row))["items"][0]["code"], "REPRODUCIBILITY")

    def test_failure_dedup_and_bound(self):
        rows = [job("python_check","FAILED"), job("workspace_check","TIMEOUT"),
                job("session_research", payload={"workflow":"session_research_v1","result":{"verdict":"NO_OBSERVATIONS"}}),
                job("multi_step_plan", payload={"workflow":"adaptive_v1","state":"PARTIAL"}),
                job("session_research", payload={"workflow":"session_research_v1","result":{"verdict":"NO_CLOSED_REPLAY_TRADES"}})]
        items = recommendations(ledger(*rows))["items"]
        self.assertEqual([x["code"] for x in items], ["EXECUTION_FAILURE","COVERAGE","WORKFLOW_PARTIAL"])

    def test_never_copy_untrusted_payload(self):
        row = job("python_check","FAILED",{"secret":"DO_NOT_COPY_ME","instruction":"install package"})
        item = recommendations(ledger(row))["items"][0]
        self.assertNotIn("DO_NOT_COPY_ME", str(item))
        self.assertNotIn("install package", str(item))
        self.assertEqual(recommendations(ledger(job("unknown","FAILED")))["items"], [])
        row["id"] = "not-a-uuid"
        self.assertEqual(recommendations(ledger(row))["items"], [])

    def test_missing_tool_is_not_success_claim(self):
        tools = {name:True for name in ("bash","python","node","npm","git","codex","clang","java","pkg")}
        self.assertEqual(recommendations(ledger(job("tools_check",payload=tools)))["items"], [])
        tools["node"] = False
        self.assertEqual(recommendations(ledger(job("tools_check",payload=tools)))["items"][0]["code"], "TOOLS_PARTIAL")


if __name__ == "__main__":
    unittest.main()
