import unittest,threading
from unittest.mock import Mock
from nexus_gmgn import valid_mint,command,project,Engine
MINT="So11111111111111111111111111111111111111112"

class GmgnTests(unittest.TestCase):
    def test_address(self):
        self.assertTrue(valid_mint(MINT));self.assertFalse(valid_mint("a"*32))
        self.assertFalse(valid_mint(MINT+";ls"))
    def test_read_only(self):
        with self.assertRaises(ValueError):command("swap",MINT)
        self.assertEqual(command("info",MINT)[:2],["token","info"])
    def test_filter(self):
        rows=[{"address":MINT,"launchpad_platform":"Pump.fun","price":"1"},{"address":MINT,"launchpad_platform":"other"}]
        self.assertEqual(len(project("trending",{"code":0,"data":{"rank":rows}})["rows"]),1)
    def test_missing(self):
        self.assertIsNone(project("security",{})["metrics"]["rug_ratio"])
    def test_candles(self):
        row={"time":60000,"open":1,"high":2,"low":1,"close":2,"volume":5}
        r=project("candles",{"list":[row]},now=180)
        self.assertFalse(r["coverage_complete"]);self.assertEqual(r["candles"][0]["volume_usd"],5)
        with self.assertRaises(ValueError):project("candles",{"list":[{**row,"high":0}]},now=180)
    def test_cache(self):
        guard=Mock();guard.lock=threading.RLock();guard.paused=False;guard.failed=False;guard.path="ready"
        runner=Mock(return_value={"code":0,"data":{}})
        e=Engine(threading.Lock(),guard,runner,True)
        req={"action":"security","address":MINT,"approved":True}
        self.assertEqual(e.query(req)[0],200)
        self.assertTrue(e.query(req)[1]["cached"]);self.assertEqual(runner.call_count,1)
        self.assertEqual(e.query({**req,"action":"info"})[0],429)
    def test_cooldown(self):
        guard=Mock();guard.lock=threading.RLock();guard.paused=False;guard.failed=False;guard.path="ready"
        e=Engine(threading.Lock(),guard,Mock(side_effect=RuntimeError()),True)
        req={"action":"security","address":MINT,"approved":True}
        self.assertEqual(e.query(req)[0],503);self.assertEqual(e.query(req)[0],429)
