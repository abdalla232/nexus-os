import tempfile,unittest,threading,uuid
from pathlib import Path
from decimal import Decimal
from unittest.mock import Mock
from nexus_paper import PaperEngine,INITIAL
MINT="So11111111111111111111111111111111111111112"

class PaperTests(unittest.TestCase):
    def setUp(self):
        self.temp=tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.g=Mock();self.g.lock=threading.RLock();self.g.paused=False;self.g.failed=False;self.g.path="ready"
        self.now=1785974400000;self.tick=10.0;self.price=1.0;self.identity=True;self.cached=False;self.latency=350
        self.api=Mock();self.api.query.side_effect=self.quote
        self.path=Path(self.temp.name)/"paper.sqlite3"
        self.e=PaperEngine(self.api,self.g,self.path,lambda:self.now,lambda:self.tick)
        self.req={"id":str(uuid.uuid4()),"mint":MINT,"budget":"20","fee":"1","slippage":"0","approved":True}
    def quote(self,req,*,fresh=False):
        return 200,{"source":"GMGN","action":"info","address":req["address"],"identity_verified":self.identity,
            "retrieved_ms":self.now,"metrics":{"price":self.price},"cached":self.cached,"elapsed_ms":self.latency}
    def test_roundtrip(self):
        code,s=self.e.handle("open",self.req)
        self.assertEqual(code,200);self.assertEqual(s["cash"],80_000_000)
        self.assertEqual(Decimal(s["positions"][0]["qty"]),Decimal("19.8"))
        self.price=1.2;self.now+=1000
        code,s=self.e.handle("close",{"id":self.req["id"],"approved":True})
        self.assertEqual(code,200);self.assertEqual(s["cash"],103_522_400)
        self.assertEqual(s["realized"],3_522_400);self.assertEqual(s["wins"],1)
        self.assertEqual(s["positions"],[])
    def test_persistence_and_replay(self):
        self.e.handle("open",self.req)
        second=PaperEngine(self.api,self.g,self.path,lambda:self.now)
        self.assertEqual(second.handle("open",self.req)[1]["cash"],80_000_000)
        self.assertEqual(self.api.query.call_count,1)
        self.assertEqual(second.handle("open",{**self.req,"id":str(uuid.uuid4())})[1]["error"],"PAPER_DUPLICATE")
    def test_cash_and_identity(self):
        self.assertEqual(self.e.handle("open",{**self.req,"budget":"101"})[1]["error"],"PAPER_CASH")
        self.identity=False
        self.assertEqual(self.e.handle("open",self.req)[1]["error"],"PAPER_QUOTE_IDENTITY")
        self.assertEqual(self.e.handle("status",{})[1]["cash"],INITIAL)
    def test_pause(self):
        self.g.paused=True
        self.assertEqual(self.e.handle("open",self.req)[1]["error"],"GUARDIAN_PAUSED")
        self.api.query.assert_not_called()
    def test_mark_and_stale(self):
        self.e.handle("open",self.req)
        self.now+=31000
        self.assertFalse(self.e.handle("status",{})[1]["equity_fresh"])
        self.price=.5
        code,s=self.e.handle("mark",{"id":self.req["id"],"approved":True})
        self.assertEqual(code,200);self.assertTrue(s["equity_fresh"])
        self.assertEqual(s["cash"],80_000_000)
        self.assertEqual(s["positions"][0]["unrealized"],-10_199_000)
    def test_failed_quote_unchanged(self):
        self.api.query.side_effect=None;self.api.query.return_value=(429,{"error":"GMGN_RATE_LIMIT"})
        self.assertEqual(self.e.handle("open",self.req)[0],429)
        self.assertEqual(self.e.handle("status",{})[1]["cash"],INITIAL)
    def test_repeated_close_and_paused_after_quote(self):
        self.assertEqual(self.e.handle("open",self.req)[0],200)
        close={"id":self.req["id"],"approved":True}
        original=self.api.query.side_effect
        def paused(req,**kwargs):
            value=original(req,**kwargs);self.g.paused=True;return value
        self.api.query.side_effect=paused
        self.assertEqual(self.e.handle("close",close)[1]["error"],"GUARDIAN_PAUSED")
        self.assertEqual(self.e.handle("status",{})[1]["cash"],80_000_000)
        self.g.paused=False;self.api.query.side_effect=original
        self.assertEqual(self.e.handle("close",close)[0],200)
        calls=self.api.query.call_count
        self.assertEqual(self.e.handle("close",close)[0],200)
        self.assertEqual(self.api.query.call_count,calls)
        self.assertEqual(self.e.handle("status",{})[1]["closed_count"],1)
    def test_fresh_entry_exit_and_latency(self):
        code,s=self.e.handle("open",self.req)
        self.assertEqual(code,200)
        self.assertTrue(self.api.query.call_args.kwargs["fresh"])
        self.assertEqual(s["positions"][0]["entry_latency_ms"],350)
        self.latency=420
        close={"id":self.req["id"],"approved":True}
        code,s=self.e.handle("close",close)
        self.assertEqual(code,200)
        self.assertTrue(self.api.query.call_args.kwargs["fresh"])
        self.assertEqual(s["recent_closed"][0]["exit_latency_ms"],420)
    def test_cached_or_slow_quote_rejected_without_debit(self):
        self.cached=True
        self.assertEqual(self.e.handle("open",self.req)[1]["error"],"PAPER_CACHED_QUOTE")
        self.cached=False;self.latency=5001
        self.assertEqual(self.e.handle("open",self.req)[1]["error"],"PAPER_QUOTE_SLOW")
        self.assertEqual(self.e.handle("status",{})[1]["cash"],INITIAL)
    def test_cached_exit_does_not_close(self):
        self.assertEqual(self.e.handle("open",self.req)[0],200)
        self.cached=True
        self.assertEqual(self.e.handle("close",{"id":self.req["id"],"approved":True})[1]["error"],"PAPER_CACHED_QUOTE")
        self.assertEqual(len(self.e.handle("status",{})[1]["positions"]),1)
    def test_effective_entry_and_execution_diagnostics(self):
        original=self.api.query.side_effect
        def delayed(req,**kwargs):
            self.tick+=.4
            result=original(req,**kwargs)
            self.now+=120
            self.tick+=.2
            return result
        self.api.query.side_effect=delayed
        code,s=self.e.handle("open",self.req)
        self.assertEqual(code,200)
        p=s["positions"][0]
        self.assertAlmostEqual(float(p["effective_entry"]),20/19.8)
        self.assertEqual(p["entry_retrieval_age_ms"],120)
        self.assertTrue(599<=p["entry_total_ms"]<=601)
        self.assertIsNone(s["source_price_age_ms"])
        self.assertEqual(s["fill_model"],"REFERENCE_FIXED_SLIPPAGE_ESTIMATE")
        code,s=self.e.handle("close",{"id":self.req["id"],"approved":True})
        self.assertEqual(code,200)
        self.assertEqual(s["recent_closed"][0]["exit_retrieval_age_ms"],120)
        self.assertTrue(599<=s["recent_closed"][0]["exit_total_ms"]<=601)
    def test_uncached_but_pre_request_quote_refused(self):
        original=self.api.query.side_effect
        def old(req,**kwargs):
            code,body=original(req,**kwargs)
            body["retrieved_ms"]-=1
            return code,body
        self.api.query.side_effect=old
        self.assertEqual(self.e.handle("open",self.req)[1]["error"],"PAPER_STALE")
        self.assertEqual(self.e.handle("status",{})[1]["cash"],INITIAL)
    def test_total_execution_ceiling_preserves_ledger(self):
        original=self.api.query.side_effect
        def slow(req,**kwargs):
            self.tick+=5.1
            return original(req,**kwargs)
        self.api.query.side_effect=slow
        self.assertEqual(self.e.handle("open",self.req)[1]["error"],"PAPER_EXECUTION_SLOW")
        self.assertEqual(self.e.handle("status",{})[1]["cash"],INITIAL)
        self.api.query.side_effect=original
        self.assertEqual(self.e.handle("open",self.req)[0],200)
        self.api.query.side_effect=slow
        self.assertEqual(self.e.handle("close",{"id":self.req["id"],"approved":True})[1]["error"],"PAPER_EXECUTION_SLOW")
        self.assertEqual(len(self.e.handle("status",{})[1]["positions"]),1)
    def test_no_execution_routes(self):
        from nexus_paper import PaperError
        with self.assertRaises(PaperError):self.e.handle("swap",self.req)
