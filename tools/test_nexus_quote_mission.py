import base64
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch, Mock

from nexus_market.providers import (POOL_DISCRIMINATOR,PUMPSWAP,TOKEN_PROGRAMS,
    WSOL,base58,inspect_pool,verify_pool,quote_reserves,PoolMintError)
from nexus_market.engine import MarketEngine
from nexus_market.ledger import Ledger
from nexus_market.mission import finalize_mission, mission_status
from nexus_market.review import session_report

MINT=base58(bytes([2])*32)
QUOTE=base58(bytes([3])*32)
POOL=base58(bytes([4])*32)
VA=base58(bytes([5])*32)
VB=base58(bytes([6])*32)

def account(reverse=False):
    raw=bytearray(203)
    raw[:8]=POOL_DISCRIMINATOR
    raw[43:75]=bytes([3 if reverse else 2])*32
    raw[75:107]=bytes([2 if reverse else 3])*32
    raw[139:171]=bytes([5])*32
    raw[171:203]=bytes([6])*32
    return {"context":{"slot":100},"value":{"owner":PUMPSWAP,
             "data":[base64.b64encode(raw).decode(),"base64"]}}

def vault(mint,amount,decimals,owner=POOL):
    return {"owner":next(iter(TOKEN_PROGRAMS)),"data":{"parsed":{"type":"account",
             "info":{"mint":mint,"owner":owner,"tokenAmount":{"amount":amount,"decimals":decimals}}}}}

class QuoteMissionTests(unittest.TestCase):
    def test_exact_quote_orientation(self):
        for reversed_order in (False,True):
            data=inspect_pool(MINT,POOL,lambda *a:account(reversed_order))
            self.assertEqual(data["quote_mint"],QUOTE)
            self.assertEqual(data["base_vault"],VB if reversed_order else VA)
            self.assertEqual(data["quote_vault"],VA if reversed_order else VB)
            self.assertEqual(data["token_first"],not reversed_order)
        with self.assertRaisesRegex(ValueError,"POOL_MINT"):
            inspect_pool(VA,POOL,lambda *a:account())
        with self.assertRaisesRegex(ValueError,"POOL_MINT"):
            verify_pool(MINT,POOL,lambda *a:account())

    def test_pool_failure_reasons_keep_existing_error_code(self):
        cases = [
            (inspect_pool, VA, False, "SELECTED_MINT_NOT_IN_POOL"),
            (verify_pool, MINT, False, "NON_SOL_QUOTE_UNSUPPORTED"),
            (verify_pool, MINT, True, "REVERSED_POOL_UNSUPPORTED"),
        ]
        for check, mint, reverse, reason in cases:
            with self.subTest(reason=reason), self.assertRaises(PoolMintError) as caught:
                check(mint, POOL, lambda *a: account(reverse))
            self.assertEqual(str(caught.exception), "POOL_MINT")
            self.assertEqual(caught.exception.reason, reason)

    def test_paper_discovery_reports_failed_pool_without_admitting_it(self):
        with tempfile.TemporaryDirectory() as root:
            gmgn = Mock()
            gmgn.query.return_value = (200, {"identity_verified": True, "address": MINT,
                "token": {"platform": "pool_pump_amm", "pool_address": POOL}})
            engine = MarketEngine(gmgn, Mock(), Path(root), enabled=True)
            with patch.object(engine, "running", return_value=True), patch(
                "nexus_market.engine.verify_pool", side_effect=PoolMintError("NON_SOL_QUOTE_UNSUPPORTED")
            ), self.assertRaises(PoolMintError):
                engine.discover([MINT], 100)
            self.assertEqual(engine.failure, {"stage": "SOLANA_RPC", "code": "POOL_MINT",
                "reason": "NON_SOL_QUOTE_UNSUPPORTED", "mint": MINT, "pool": POOL})
            self.assertEqual(engine.gmgn_context, {})

    def test_native_quote_units_and_vault_mismatch(self):
        pool=inspect_pool(MINT,POOL,lambda *a:account(True))
        rows=[vault(MINT,"5000000000",6),vault(QUOTE,"200000000",8)]
        def rpc(method,params):
            self.assertEqual(method,"getMultipleAccounts")
            self.assertEqual(params[0],[VB,VA])
            return {"context":{"slot":101},"value":rows}
        self.assertEqual(quote_reserves(pool,rpc),{"slot":101,"base_reserve":5000.0,"quote_reserve":2.0,"quote_per_token":0.0004})
        rows[1]=vault(WSOL,"200000000",8)
        with self.assertRaisesRegex(ValueError,"VAULT_IDENTITY"):
            quote_reserves(pool,rpc)

    def test_quote_evidence_is_not_a_trade(self):
        with tempfile.TemporaryDirectory() as root:
            ledger=Ledger(Path(root)/"test.db")
            session=ledger.start([MINT],"CASH",1000,goal="observe")
            with ledger.transaction() as db:
                db.execute("INSERT INTO quote_observations VALUES(?,?,?,?)",(session,101,1500,"{}"))
            ledger.finish(session,"STOPPED",2000)
            with ledger.transaction() as db:
                finalize_mission(db,session,session_report(db,session),{},
                                 quote={"sample_count":1,"paper_execution":False,"chart":{"candles":[]}})
                summary=mission_status(db,session)["summary"]
                self.assertEqual(summary["observed_trades"],0)
                self.assertEqual(summary["quote_observation"]["sample_count"],1)
                self.assertNotIn("chart",summary["quote_observation"])
                self.assertEqual(db.execute("SELECT cash FROM wallet").fetchone()[0],10000)

    def test_security_local_interval_retry(self):
        with tempfile.TemporaryDirectory() as root:
            gmgn=Mock()
            gmgn.query.side_effect=[(429,{"error":"GMGN_LOCAL_INTERVAL","retry_seconds":1}),
                (200,{"source":"GMGN","action":"security","address":MINT,"metrics":{
                    "is_honeypot":"no","is_wash_trading":False,"renounced_mint":True,"renounced_freeze_account":True}})]
            engine=MarketEngine(gmgn,Mock(),Path(root),enabled=True)
            with patch.object(engine,"running",return_value=True),patch.object(engine.stop,"wait"):
                result=engine.security_read(MINT,100)
            self.assertEqual(result["state"],"CHECKS_PASS")
            self.assertEqual(gmgn.query.call_count,2)

if __name__=="__main__":
    unittest.main()
