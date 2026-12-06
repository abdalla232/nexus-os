import tempfile
import unittest
from pathlib import Path

from nexus_market.ledger import Ledger
from nexus_market.mission import GOALS, security_check, mission_status, finalize_mission
from nexus_market.review import session_report

MINT="So11111111111111111111111111111111111111112"

def good_flags():
    return {"source":"GMGN","action":"security","address":MINT,"retrieved_ms":1000,
            "metrics":{"is_honeypot":"no","is_wash_trading":False,
                       "renounced_mint":True,"renounced_freeze_account":True}}

class MissionTests(unittest.TestCase):
    def test_explicit_goal_policies(self):
        self.assertEqual(GOALS,{"observe":"CASH","paper":"MOMENTUM"})
    def test_security_fail_closed(self):
        self.assertEqual(security_check(200,good_flags(),MINT)["state"],"CHECKS_PASS")
        self.assertEqual(security_check(429,{},MINT)["state"],"UNKNOWN")
        self.assertEqual(security_check(200,good_flags(),"other")["state"],"UNKNOWN")
        for key,bad in (("is_honeypot","yes"),("is_wash_trading",True),
                        ("renounced_mint",False),("renounced_freeze_account",False)):
            row=good_flags()
            row["metrics"][key]=bad
            self.assertEqual(security_check(200,row,MINT)["state"],"FLAGGED")
        row=good_flags()
        del row["metrics"]["is_wash_trading"]
        self.assertEqual(security_check(200,row,MINT)["state"],"UNKNOWN")
    def test_report_exact_session_and_no_wallet_reset(self):
        with tempfile.TemporaryDirectory() as root:
            ledger=Ledger(Path(root)/"test.db")
            old=ledger.start([MINT],"CASH",1000)
            ledger.finish(old,"STOPPED",2000)
            mission=ledger.start([MINT],"CASH",3000,goal="observe")
            with ledger.transaction() as db:
                self.assertIsNone(mission_status(db,old))
                self.assertEqual(mission_status(db,mission)["goal"],"observe")
                self.assertIsNone(mission_status(db,mission)["summary"])
                self.assertEqual(db.execute("SELECT cash FROM wallet").fetchone()[0],10000)
            ledger.finish(mission,"STOPPED",180000)
            with ledger.transaction() as db:
                finalize_mission(db,mission,session_report(db,mission),{})
                result=mission_status(db,mission)["summary"]
                self.assertEqual(result["observed_trades"],0)
                self.assertEqual(result["fills"]["entries"],0)
                self.assertFalse(result["promotion_allowed"])
                finalize_mission(db,mission,session_report(db,mission),{"later":True})
                self.assertEqual(mission_status(db,mission)["summary"],result)
    def test_mission_cannot_inherit_positions(self):
        with tempfile.TemporaryDirectory() as root:
            ledger=Ledger(Path(root)/"test.db")
            with ledger.transaction() as db:
                db.execute("INSERT INTO positions VALUES(?,?,?,?,?,?,?,?)",(MINT,"pool",500,"1","5",1000,"MOMENTUM","{}"))
            with self.assertRaisesRegex(ValueError,"MISSION_OPEN_POSITIONS"):
                ledger.start([MINT],"MOMENTUM",2000,goal="paper")
            with ledger.transaction() as db:
                self.assertEqual(db.execute("SELECT COUNT(*) FROM missions").fetchone()[0],0)
                self.assertEqual(db.execute("SELECT COUNT(*) FROM sessions").fetchone()[0],0)

if __name__=="__main__":
    unittest.main()
