import sqlite3
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

from nexus_memory import learn_latest, summarize


def workflow(session="one", comparison=None, version="v1"):
    report = {
        "session": session, "replay_method": "r1", "policy_version": version,
        "observed_trades": 100, "verdict": "RESEARCH_ONLY",
        "top_reasons": [{"reason": "WARMUP", "count": 10}],
        "coverage_events": {"DISCONNECT": 1},
        "held_out_sol_reference": comparison,
        "rejected_entry_diagnostic": None,
        "promotion_allowed": False,
    }
    return {"steps": [], "result": report}


class MemoryTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.path = Path(self.temp.name) / "memory.sqlite3"

    def learn(self, result):
        with patch("nexus_memory.review_latest", return_value=result):
            return learn_latest("source", self.path)

    def test_dedup_and_upgrade_without_downgrade(self):
        first = self.learn(workflow())["result"]
        self.assertEqual(first["memory_status"], "NEW")
        self.assertEqual(first["history"]["sessions_in_window"], 1)
        self.assertEqual(self.learn(workflow())["result"]["memory_status"], "ALREADY_SAVED")
        comp = {"MOMENTUM": {"closed": 2}}
        upgraded = self.learn(workflow(comparison=comp))["result"]
        self.assertEqual(upgraded["memory_status"], "UPGRADED")
        self.assertEqual(upgraded["history"]["closed_reference_trades"]["MOMENTUM"], 2)
        last = self.learn(workflow())["result"]
        self.assertEqual(last["history"]["sessions_with_comparison"], 1)
        self.assertEqual(last["total_records"], 1)

    def test_compatible_versions_and_persistence(self):
        self.learn(workflow())
        self.learn(workflow("two"))
        current = self.learn(workflow("three", version="v2"))["result"]
        self.assertEqual(current["total_records"], 3)
        self.assertEqual(current["history"]["sessions_in_window"], 1)
        with sqlite3.connect(self.path) as db:
            self.assertEqual(db.execute("SELECT COUNT(*) FROM research_memory").fetchone()[0], 3)
        self.assertFalse(current["history"]["promotion_allowed"])

    def test_blocked_does_not_create_memory(self):
        result = self.learn({"steps": [], "result": None})
        self.assertEqual(result["state"], "BLOCKED")
        self.assertFalse(self.path.exists())

    def test_limit_no_silent_eviction(self):
        self.learn(workflow())
        with patch("nexus_memory.MAX_RECORDS", 1):
            with self.assertRaisesRegex(ValueError, "MEMORY_FULL"):
                self.learn(workflow("two"))
        self.assertEqual(self.learn(workflow())["result"]["total_records"], 1)

    def test_hypothesis_is_research_only(self):
        self.assertEqual(summarize([])["hypothesis"], "COLLECT_COMPARABLE_RECORDINGS")
        r = workflow(comparison={"CASH": {"closed": 0}})["result"]
        self.assertEqual(summarize([r])["hypothesis"], "INSPECT_ENTRY_GATES")
        r = workflow(comparison={"MOMENTUM": {"closed": 1}})["result"]
        summary = summarize([r])
        self.assertEqual(summary["hypothesis"], "TEST_REPRODUCIBILITY")
        self.assertFalse(summary["promotion_allowed"])


if __name__ == "__main__":
    unittest.main()
