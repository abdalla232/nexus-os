import unittest

from nexus_market.setup import plan_setup

NOW=91000
FEATURES={"slow":-2,"quick":2,"buy_pct":62,"n":30,"risk":False,
          "buys":20,"sells":10,"cvd":2,"net_buyers":8,"direction_pct":70}

def chart():
    return {"step_ms":15000,"candles":[
        dict(time=i*15000,open=o,high=h,low=l,close=c)
        for i,(o,h,l,c) in enumerate([(115,118,110,112),(112,114,106,108),
          (108,110,100,102),(102,104,97,98),(98,100,97.5,99),(99.5,101,99,100)])]}

class SetupTests(unittest.TestCase):
    def plan(self, c=None, f=None, price=100, now=NOW, fresh=True, security="CHECKS_PASS"):
        return plan_setup(chart() if c is None else c, FEATURES if f is None else f, price, now,
                          fresh=fresh,security=security)
    def test_reference_scenario(self):
        r=self.plan()
        self.assertEqual(r["state"],"CONDITIONAL")
        self.assertEqual(r["anchor_ms"],75000)
        self.assertEqual(r["entry_high"],100)
        self.assertEqual(r["entry_low"],99.5)
        self.assertEqual(r["target"],118)
        self.assertEqual(r["invalidation"],97)
        self.assertGreater(r["net_rr"],1.5)
        self.assertIsNone(r["probability"])
        self.assertFalse(r["execution_effect"])
        self.assertEqual(r["candidate_strategies"],["PULLBACK_RECOVERY"])
    def test_wait_stale_and_security(self):
        self.assertEqual(self.plan(fresh=False)["reason"],"STALE_OR_INCOMPLETE_EVIDENCE")
        self.assertEqual(self.plan(security="UNKNOWN")["reason"],"SECURITY_UNCONFIRMED")
        self.assertEqual(self.plan(security="FLAGGED")["reason"],"RISK_FLAGGED")
        self.assertEqual(self.plan(now=106000)["reason"],"CANDLE_STALE")
    def test_gaps_and_no_future_confirmation(self):
        c=chart()
        del c["candles"][2]
        self.assertEqual(self.plan(c)["reason"],"CANDLE_GAPS")
        self.assertEqual(self.plan(now=89000)["reason"],"CANDLE_STALE")
    def test_no_invented_target_or_insufficient_reward(self):
        c=chart()
        for row in c["candles"][:-1]:
            row.update(open=99,high=101,low=97,close=99)
        self.assertEqual(self.plan(c)["reason"],"NET_REWARD_RISK_INSUFFICIENT")
        for row in c["candles"][:-1]:
            row["high"]=99.9
        self.assertEqual(self.plan(c)["reason"],"NO_OBSERVED_TARGET")
    def test_price_outside_zone_and_invalidation(self):
        self.assertFalse(self.plan(price=101)["price_in_zone"])
        self.assertEqual(self.plan(price=96)["reason"],"SCENARIO_INVALIDATED")
    def test_no_signal(self):
        self.assertEqual(self.plan(f=dict(FEATURES,n=0))["reason"],"NO_SIGNAL")

if __name__=="__main__":
    unittest.main()
