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
from nexus_market.shrine_chart import history_bars, native_chart
from nexus_market.providers import WSOL

MINT="CiYjMv6g6QvsAExDtdpcHPraCcZPRNu28Fad4ekEETCH"
POOL="GjEKrkpqLEyWAH8spViksbdXsQBJA3tBsihwih4MEbNn"
OTHER="3NZ9JMVBmGAqocybic2c7LQCJScmgsAZ6vQqTDzcqmJh"

class ShrineLiveTests(unittest.TestCase):
    def setUp(self):
        self.temp=tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.guardian=SimpleNamespace(lock=threading.RLock(),path="ready",paused=False,failed=False,
            allowed={"shrine_chat_control":False},authorize_shrine_control=Mock(return_value=True))
        self.gmgn=Mock()
        self.verify=Mock(return_value=dict(mint=MINT,pool=POOL,quote_mint=OTHER,token_first=True))
        self.service=ShrineLive(self.gmgn,self.guardian,Path(self.temp.name)/"prints.db",True,self.verify)
    def test_agent_start_prepares_pool_under_chat_lock_and_revokes(self):
        self.guardian.allowed["shrine_chat_control"]=True
        self.gmgn.query.return_value=(200,{"identity_verified":True,"address":MINT,"token":{"platform":"Pump.fun","pool_address":POOL}})
        with patch("nexus_market.shrine_live.job_gate",return_value=True), patch("nexus_market.shrine_live.shutil.which",return_value="/fake/node"), patch.object(Path,"is_file",return_value=True), patch.object(self.service,"run") as worker:
            code,row=self.service.agent_control("start",[MINT],threading.Event(),time.monotonic()+10)
            self.assertEqual(code,200)
            self.service.worker.join(timeout=2)
            worker.assert_called_once_with([MINT],{POOL:MINT})
            self.gmgn.query.assert_called_once_with({"action":"info","address":MINT,"approved":True},_shared_held=True)
            self.assertEqual(self.service.quote_mints[MINT],OTHER)
            self.assertEqual(row["origin"],"CODEX")
            self.assertTrue(self.service.allowed())
            self.guardian.allowed["shrine_chat_control"]=False
            self.assertFalse(self.service.allowed())

    def test_agent_switch_bad_identity_preserves_previous_observer(self):
        self.guardian.allowed["shrine_chat_control"]=True
        self.service.worker=Mock()
        self.service.worker.is_alive.return_value=True
        self.service.mints=[OTHER]
        self.gmgn.query.return_value=(200,{"identity_verified":False,"address":MINT})
        with patch("nexus_market.shrine_live.job_gate",return_value=True), patch("nexus_market.shrine_live.shutil.which",return_value="/fake/node"), patch.object(Path,"is_file",return_value=True):
            code,row=self.service.agent_control("switch",[MINT],threading.Event(),time.monotonic()+10)
        self.assertEqual(code,503)
        self.assertEqual(row["error"],"GMGN_IDENTITY")
        self.assertEqual(self.service.mints,[OTHER])
        self.assertFalse(self.service.stop.is_set())
        self.service.worker.join.assert_not_called()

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
            self.assertEqual(self.service.quote_mints[MINT],OTHER)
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
        self.service.quote_mints[MINT]=WSOL
        _,row=self.service.handle("status",{"mint":MINT,"frame":1})
        self.assertFalse(row["monitors"][0]["fresh"])
        self.assertEqual(row["monitors"][0]["price_sol"],0.001)
        self.assertEqual(len(row["monitors"][0]["chart"]["candles"]),1)

    def test_non_sol_quote_never_reported_as_sol(self):
        now=ms()
        trade=Trade("example",MINT,POOL,OTHER,True,now-2000,now-1900,10.,0.01)
        self.service.mints=[MINT]
        self.service.history[MINT]=[trade]
        self.service.pools[MINT]=POOL
        self.service.quote_mints[MINT]=OTHER
        _,row=self.service.handle("status",{"mint":MINT,"frame":1})
        monitor=row["monitors"][0]
        self.assertIsNone(monitor["price_sol"])
        self.assertEqual(monitor["price_quote"],0.001)
        self.assertEqual(monitor["quote_mint"],OTHER)
        self.assertEqual(monitor["chart"]["quote_mint"],OTHER)
        self.assertEqual(monitor["evidence"]["amount_unit"],OTHER)

    def test_filtered_snapshot_keeps_exact_mint_pool_frame_and_stale_state(self):
        now=1796615155000
        self.service.mints=[MINT,OTHER]
        self.service.pools={MINT:POOL,OTHER:MINT}
        self.service.quote_mints={MINT:OTHER,OTHER:WSOL}
        self.service.history={MINT:[Trade("old",MINT,POOL,OTHER,True,now-6000,now-5900,10.,0.01)],
                              OTHER:[Trade("other",OTHER,MINT,POOL,True,now-1000,now-900,10.,10.)]}
        self.service.worker=Mock()
        self.service.worker.is_alive.return_value=True
        self.service.connected={MINT:now-10000,OTHER:now-10000}
        with patch("nexus_market.shrine_live.ms",return_value=now):
            for frame in (1,5,15,30):
                _, row=self.service.handle("status",{"mint":MINT,"frame":frame})
                self.assertTrue(row["read_only"])
                self.assertEqual(row["source"],"SHRINE_LIVE")
                self.assertEqual(len(row["monitors"]),1)
                monitor=row["monitors"][0]
                self.assertEqual((monitor["mint"],monitor["pool"],monitor["quote_mint"]),(MINT,POOL,OTHER))
                self.assertEqual(monitor["chart"]["step_ms"],frame*1000)
                self.assertEqual(monitor["price_age_ms"],6000)
                self.assertFalse(monitor["fresh"])
                self.assertIsNone(monitor["price_sol"])
            _, row=self.service.handle("status",{"mint":POOL,"frame":1})
            self.assertEqual(row["monitors"],[])

    def test_history_rejects_zero_partial_and_future_candles(self):
        now=1796615153000
        data=[
            [1796615149000,0,0,0,0,0],
            [1796615150000,1.0596738422264044e-8,1.0769448978025334e-8,
                1.0596738422264044e-8,1.0644201202145192e-8,0.0020234999999999997],
            [1796615151000,1e-8,1.1e-8,0,0,0.001],
            [1796615153000,1e-8,1.1e-8,1e-8,1.1e-8,0.001]
        ]
        seed=history_bars(data,now)
        self.assertEqual(list(seed),[1796615150000])
        self.assertEqual(seed[1796615150000]["origin"],"HISTORY")
        chart=native_chart([],seed,now,1,OTHER)
        self.assertEqual(len(chart["candles"]),1)
        self.assertEqual(chart["missing_count"],59)
        self.assertNotIn("volume_quote",chart["candles"][0])

    def test_history_and_trade_overlap_never_double_count(self):
        now=1796615155000
        t=now-3000
        seed=history_bars([[t,1.,2.,1.,2.,3.]],now)
        old=Trade("old",MINT,POOL,OTHER,True,t,t+100,1.,5.)
        live=Trade("new",MINT,POOL,OTHER,True,t+1000,t+1100,2.,4.)
        chart=native_chart([old,live],seed,now,1,OTHER)
        self.assertEqual(len(chart["candles"]),2)
        self.assertEqual(chart["candles"][0]["close"],2.)
        self.assertEqual(chart["candles"][1]["volume_quote"],4.)
        self.assertNotIn("volume_quote",chart["candles"][0])
        aggregate=native_chart([old,live],seed,now,5,OTHER)
        self.assertEqual(aggregate["candles"][0]["origin"],"MIXED")
        self.assertNotIn("volume_quote",aggregate["candles"][0])

    def test_reversed_pool_denied_without_false_quote(self):
        self.service.expires=time.monotonic()+10
        self.verify.return_value=dict(mint=MINT,pool=POOL,quote_mint=OTHER,token_first=False)
        self.gmgn.query.return_value=(200,{"identity_verified":True,"address":MINT,"token":{"platform":"Pump.fun","pool_address":POOL}})
        with patch("nexus_market.shrine_live.job_gate",return_value=True):
            with self.assertRaisesRegex(ValueError,"POOL_REVERSED_UNSUPPORTED"):
                self.service.discover([MINT])

if __name__=="__main__":
    unittest.main()
