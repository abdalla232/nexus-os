"""Offline independent Shrine service fixtures; no real providers or orders."""
import json
import sqlite3
import tempfile
import threading
import time
import unittest
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import Mock, patch
from nexus_market.shrine_live import ShrineLive, ms
from nexus_market.market import Trade

MINT="So11111111111111111111111111111111111111112"
POOL="11111111111111111111111111111111"
OTHER="TokenkegQfeZyiNwAJbNbGKPFXCWuBvf9Ss623VQ5DA"

class ShrineLiveTests(unittest.TestCase):
    def setUp(self):
        self.temp=tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.guardian=SimpleNamespace(lock=threading.RLock(),path="ready",paused=False,failed=False)
        self.gmgn=Mock()
        self.verify=Mock()
        self.service=ShrineLive(self.gmgn,self.guardian,Path(self.temp.name)/"prints.db",True,self.verify)
    def test_owner_approval_and_mint_limit(self):
        with self.assertRaises(ValueError):self.service.handle("start",{"mints":[MINT],"approved":False})
        with self.assertRaises(ValueError):self.service.handle("start",{"mints":[MINT,MINT],"approved":True})
        with self.assertRaises(ValueError):self.service.handle("start",{"mints":[MINT,POOL,OTHER],"approved":True})
        self.gmgn.query.assert_not_called()
    def test_guardian_denial(self):
        self.guardian.paused=True
        code,row=self.service.handle("start",{"mints":[MINT],"approved":True})
        self.assertEqual(code,409)
        self.assertEqual(row["error"],"SHRINE_DISABLED_OR_DENIED")
    def test_discovery_checks_exact_mint_and_pool(self):
        self.service.expires=time.monotonic()+10
        self.gmgn.query.return_value=(200,{"identity_verified":True,"address":MINT,"token":{"platform":"Pump.fun","pool_address":POOL}})
        with patch("nexus_market.shrine_live.job_gate",return_value=True):
            self.assertEqual(self.service.discover([MINT]),{POOL:MINT})
            self.verify.assert_called_once_with(MINT,POOL)
            self.gmgn.query.return_value=(200,{"identity_verified":True,"address":OTHER,"token":{"platform":"Pump.fun","pool_address":POOL}})
            with self.assertRaisesRegex(ValueError,"GMGN_IDENTITY"):self.service.discover([MINT])
    def test_deduplicated_archive_exact_pool(self):
        now=ms()
        trade=Trade("example",MINT,POOL,OTHER,True,now-2000,now-1900,10.,0.01)
        db=self.service.db()
        try:
            self.assertEqual(self.service.record(db,[trade,trade]),[trade])
            self.assertEqual(self.service.record(db,[trade]),[])
            self.assertEqual(self.service.restore(db,POOL,MINT),[trade])
            self.assertEqual(self.service.restore(db,OTHER,MINT),[])
        finally:db.close()
    def test_missing_data_never_fake_candles(self):
        self.service.mints=[MINT]
        code,row=self.service.handle("status",{"mint":MINT,"frame":1})
        self.assertEqual(code,200)
        monitor=row["monitors"][0]
        self.assertFalse(monitor["fresh"])
        self.assertIsNone(monitor["price_sol"])
        self.assertEqual(monitor["chart"]["candles"],[])
        self.assertEqual(monitor["chart"]["missing_count"],60)
        self.assertTrue(row["read_only"])
    def test_restored_price_is_not_live(self):
        now=ms()
        trade=Trade("example",MINT,POOL,OTHER,True,now-2000,now-1900,10.,0.01)
        self.service.mints=[MINT]
        self.service.history[MINT]=[trade]
        self.service.pools[MINT]=POOL
        _,row=self.service.handle("status",{"mint":MINT,"frame":1})
        self.assertFalse(row["monitors"][0]["fresh"])
        self.assertEqual(row["monitors"][0]["price_sol"],0.001)
        self.assertEqual(len(row["monitors"][0]["chart"]["candles"]),1)

if __name__=="__main__":
    unittest.main()
