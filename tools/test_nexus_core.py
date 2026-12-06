import json
import sqlite3
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

from nexus_core import review_latest, evaluate
from nexus_market.ledger import SCHEMA
from nexus_market.research import METHOD
from nexus_market.market import VERSION


class CoreWorkflowTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.path = Path(self.temp.name) / "test.sqlite3"
        self.db = sqlite3.connect(self.path)
        self.addCleanup(self.db.close)
        self.db.executescript(SCHEMA)

    def session(self, sid="latest", state="STOPPED", end=180000):
        self.db.execute("INSERT INTO sessions VALUES(?,?,?,?,?,?)",
                        (sid, '["mint"]', "MOMENTUM", 0, state, end))
        self.db.commit()

    def observation(self):
        self.db.execute("INSERT INTO observations VALUES(?,?,?,?,?,?,?,?,?,?)",
                        ("latest","trade","mint","pool","wallet",1,1000,1000,1.,1.))
        self.db.execute("INSERT INTO coverage(session,at_ms,kind,pool) VALUES(?,?,?,?)",
                        ("latest",0,"SUB_ACK","pool"))
        self.db.commit()

    def test_missing_and_active_blocked(self):
        self.assertEqual(review_latest(self.path.with_name("absent"))["state"], "BLOCKED")
        self.assertEqual(review_latest(self.path)["steps"][0]["state"], "NO_COMPLETED_SESSION")
        self.session(state="STARTING",end=None)
        self.assertEqual(review_latest(self.path)["steps"][0]["state"], "SESSION_ACTIVE")

    def test_partial_is_not_profitability(self):
        self.session()
        before = self.path.read_bytes()
        result = review_latest(self.path)
        self.assertEqual(result["state"], "PARTIAL")
        self.assertEqual(result["result"]["verdict"], "NO_OBSERVATIONS")
        self.assertIsNone(result["result"]["held_out_sol_reference"])
        self.assertFalse(result["result"]["promotion_allowed"])
        self.assertEqual(self.path.read_bytes(), before)

    def test_reuses_exact_session_only(self):
        self.session("old")
        self.session()
        self.observation()
        held = {"metrics": {"CASH":{"closed":0}}, "rejected_entry_diagnostic":{"sampled":0}}
        old = dict(id="oldexp",method=METHOD,version=VERSION,observed_trades=1,notional_sol=.05,held_out=held)
        self.db.execute("INSERT INTO experiments VALUES(?,?,?,?,?)", ("oldexp","old",METHOD,1,json.dumps(old)))
        self.db.commit()
        with patch("nexus_core.replay",return_value=held) as replay:
            result = review_latest(self.path)
            self.assertEqual(result["steps"][2]["state"],"HELD_OUT_REPLAY")
            self.assertEqual(replay.call_count,1)
        same = dict(old,id="same")
        self.db.execute("INSERT INTO experiments VALUES(?,?,?,?,?)", ("same","latest",METHOD,2,json.dumps(same)))
        self.db.commit()
        with patch("nexus_core.replay") as replay:
            result = review_latest(self.path)
            replay.assert_not_called()
        self.assertEqual(result["steps"][2]["state"],"REUSED_SAME_SESSION")
        self.assertEqual(result["result"]["verdict"],"NO_CLOSED_REPLAY_TRADES")
        self.assertFalse(result["result"]["promotion_allowed"])

    def test_evaluator_never_promotes(self):
        self.assertEqual(evaluate({"observed_trades":10},{"MOMENTUM":{"closed":2}}),
                         "RESEARCH_ONLY_INSUFFICIENT_FOR_PROMOTION")


if __name__ == "__main__":
    unittest.main()
