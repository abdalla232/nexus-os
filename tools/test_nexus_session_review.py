import json
import sqlite3
import unittest

from nexus_market.ledger import SCHEMA
from nexus_market.review import session_report, review_brief


class SessionReviewTests(unittest.TestCase):
    def setUp(self):
        self.db = sqlite3.connect(":memory:")
        self.db.row_factory = sqlite3.Row
        self.db.executescript(SCHEMA)
        for sid, state, end in (("old", "STOPPED", 180000), ("new", "STOPPED", 360000), ("active", "STARTING", None)):
            start = {"old": 0, "new": 180000, "active": 360000}[sid]
            self.db.execute("INSERT INTO sessions VALUES(?,?,?,?,?,?)",
                            (sid, '["mint"]', "MOMENTUM", start, state, end))

    def tearDown(self):
        self.db.close()

    def test_exact_session_and_close_attribution(self):
        for sid, pnl in (("old", 100), ("new", -20), ("new", 30)):
            self.db.execute("INSERT INTO fills(session,mint,side,at_ms,cash_delta,pnl,source_trade,evidence) VALUES(?,?,?,?,?,?,?,?)",
                            (sid, "mint", "SELL", 1, 500+pnl, pnl, "trade", "{}"))
        self.db.execute("INSERT INTO decisions(session,mint,at_ms,action,reason,strategy,version,evidence) VALUES(?,?,?,?,?,?,?,?)",
                        ("new", "mint", 1, "WAIT", "WARMUP", "MOMENTUM", "v", "{}"))
        r = session_report(self.db, "new")
        self.assertEqual(r["fills"]["realized_cents"], 10)
        self.assertEqual(r["fills"]["exits"], 2)
        self.assertEqual(r["fills"]["wins"], 1)
        self.assertEqual(r["fills"]["losses"], 1)
        self.assertEqual(r["fills"]["attribution"], "CLOSE_SESSION")
        self.assertEqual(r["decisions"], {"WAIT": 1})
        self.assertEqual(r["reasons"][0]["reason"], "WARMUP")
        self.assertFalse(r["replay_eligible"])
        self.assertIsNone(r["comparison"])

    def test_empty_and_active(self):
        r = session_report(self.db, "new")
        self.assertEqual(r["fills"]["exits"], 0)
        self.assertEqual(r["observed_trades"], 0)
        self.assertIsNone(r["comparison"])
        for sid in ("active", "missing"):
            with self.assertRaises(ValueError):
                session_report(self.db, sid)

    def test_comparison_must_match_session(self):
        result = dict(id="e", method="replay", version="v", observed_trades=1, notional_sol=.05,
                      held_out=dict(metrics={"CASH": {"closed": 0}},
                                    rejected_entry_diagnostic={"sampled": 0, "outcomes": {}, "mean_net_return": None}))
        self.db.execute("INSERT INTO experiments VALUES(?,?,?,?,?)", ("e", "old", "replay", 1, json.dumps(result)))
        self.assertIsNone(session_report(self.db, "new")["comparison"])
        self.assertEqual(session_report(self.db, "old")["comparison"]["id"], "e")
        self.db.execute("INSERT INTO observations VALUES(?,?,?,?,?,?,?,?,?,?)",
                        ("new","id","mint","pool","wallet",1,200000,200000,1.,1.))
        self.db.execute("INSERT INTO coverage(session,at_ms,kind,pool) VALUES(?,?,?,?)", ("new",200000,"SUB_ACK","pool"))
        self.assertTrue(session_report(self.db, "new")["replay_eligible"])
        draft = review_brief(session_report(self.db, "new"))
        self.assertIn('"comparison":null', draft)
        self.assertIn("Do not execute tools", draft)
        self.assertLessEqual(len(draft), 4000)
        self.assertNotIn('"mints"', draft)


if __name__ == "__main__":
    unittest.main()
