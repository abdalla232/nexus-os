import base64
import http.client
from collections import deque
from decimal import Decimal
import json
from pathlib import Path
from tempfile import TemporaryDirectory
import threading
import unittest
import uuid
from unittest.mock import patch

from nexus_gmgn import project
from nexus_market.archive import import_v18
from nexus_market.engine import MarketEngine, execution_price, strategy_step
from nexus_market.ledger import Ledger, cents
from nexus_market.market import Trade, candles, evidence, shrine_trade, signal
from nexus_market.providers import (POOL_DISCRIMINATOR, PUMPSWAP, TOKEN_PROGRAMS, WSOL,
                                    base58, liquidity_sample, reserves, verify_pool)
from nexus_market.research import codex_brief, experiment, opportunity_outcomes, replay

MINT = base58(bytes([2])*32)
POOL = base58(bytes([3])*32)
WALLET = base58(bytes([4])*32)
VAULT_A = base58(bytes([5])*32)
VAULT_B = base58(bytes([6])*32)
START = 1800000000000
RAW = dict(pool=POOL, mint=MINT, wallet=WALLET, signature=base58(bytes([7])*64), protocol="PUMPSWAP",
           timestamp=START//1000, is_buy=True, token_amount=10, quote_amount=20)


def trade(second, price=2, buy=True, seen_delay=0):
    return Trade(str(second), MINT, POOL, WALLET, buy,
                 START+second*1000, START+second*1000+seen_delay, 10, 10*price)


class MarketTest(unittest.TestCase):
    def test_shrine_normalization(self):
        a = shrine_trade(RAW, {POOL: MINT}, START)
        b = shrine_trade(dict(RAW, token_amount=10.0), {POOL: MINT}, START+50)
        self.assertEqual(a.id, b.id)
        self.assertEqual(a.price, 2)
        for change in (dict(mint=WSOL), dict(is_buy=1), dict(quote_amount=float("nan")),
                       dict(signature="0"*86), dict(timestamp=START//1000+1), dict(protocol="PUMP")):
            with self.subTest(change=change), self.assertRaises(ValueError):
                shrine_trade(dict(RAW, **change), {POOL: MINT}, START)
        with self.assertRaises(ValueError):
            shrine_trade(RAW, {POOL: MINT}, START+5001)

    def test_all_candle_intervals_and_gaps(self):
        rows = [trade(0, 2), trade(1, 3), trade(5, 1), trade(15, 4), trade(30, 5)]
        for frame, expected in ((1, 4), (5, 3), (15, 2), (30, 1)):
            with self.subTest(frame=frame):
                chart = candles(reversed(rows), START+30000, frame)
                self.assertEqual(len(chart["candles"]), expected)
                self.assertEqual(chart["forming"]["close"], 5)
                self.assertEqual(chart["missing_count"], 60-expected)
        self.assertEqual(candles(rows, START+30000, 30)["candles"][0],
                         dict(time=START, open=2, low=1, high=4, close=4, volume_tokens=40))
        self.assertEqual(candles([trade(0, seen_delay=5000)], START+2000, 1)["candles"], [])

    def test_indicators_and_regime(self):
        rows = [trade(i, 2) for i in range(25)] + [trade(i, 3) for i in range(25, 32)]
        f = evidence(rows, START+32000)
        self.assertEqual(f["regime"], "ACCUMULATION")
        self.assertEqual(f["obv"], 10)
        self.assertAlmostEqual(f["vwap"], (25*20+7*30)/320)
        self.assertEqual(f["cvd"], 710)
        self.assertEqual(f["wallet_concentration"], 1)
        self.assertTrue(signal("MOMENTUM", f))
        self.assertFalse(signal("WALLET_CONFIRM", f))
        reverse = [trade(i, 3) for i in range(25)] + [trade(i, 1, False) for i in range(25, 32)]
        self.assertEqual(evidence(reverse, START+32000)["regime"], "DISTRIBUTION")

    def test_gmgn_pool_must_have_identity_and_valid_address(self):
        valid = dict(address=MINT, launchpad_platform="pool_pump_amm", pool={"pool_address": POOL})
        self.assertEqual(project("info", valid, MINT)["token"]["pool_address"], POOL)
        self.assertNotIn("pool_address", project("info", dict(valid, pool={"pool_address": "?"}), MINT)["token"])
        with self.assertRaisesRegex(ValueError, "Address mismatch"):
            project("info", valid, WSOL)

    def test_rpc_layout_mints_and_vault_ownership(self):
        raw = bytearray(203)
        raw[:8] = POOL_DISCRIMINATOR
        raw[43:75] = bytes([2])*32
        n = 0
        from nexus_gmgn import ALPHABET
        for c in WSOL:
            n = n*58+ALPHABET.index(c)
        raw[75:107] = n.to_bytes(32, "big")
        raw[139:171] = bytes([5])*32
        raw[171:203] = bytes([6])*32
        account = dict(owner=PUMPSWAP, data=[base64.b64encode(raw).decode(), "base64"])
        verified = verify_pool(MINT, POOL, lambda method, params: dict(context={"slot": 50}, value=account))
        self.assertEqual(verified["base_vault"], VAULT_A)
        self.assertEqual(verified["sol_vault"], VAULT_B)
        account["owner"] = VAULT_A
        with self.assertRaises(ValueError):
            verify_pool(MINT, POOL, lambda method, params: dict(context={"slot": 50}, value=account))

        def vault(mint, decimals, amount, authority=POOL):
            parsed = dict(type="account", info=dict(mint=mint, owner=authority,
                                                   tokenAmount=dict(amount=amount, decimals=decimals)))
            return dict(owner=next(iter(TOKEN_PROGRAMS)), data=dict(parsed=parsed))

        rows = [vault(MINT, 6, "5000000000"), vault(WSOL, 9, "123000000000")]

        def rpc(method, params):
            self.assertEqual(method, "getMultipleAccounts")
            self.assertEqual(params[1]["minContextSlot"], 50)
            return dict(context={"slot": 51}, value=rows)

        self.assertEqual(reserves(verified, rpc), dict(slot=51, base_reserve=5000, sol_reserve=123))
        rows[1] = vault(WSOL, 9, "123000000000", MINT)
        with self.assertRaises(ValueError):
            reserves(verified, rpc)

    def test_liquidity_audit_only_classifies_verified_pool_instructions(self):
        signature = RAW["signature"]
        pool = dict(pool=POOL, base_vault=VAULT_A, sol_vault=VAULT_B)
        add = dict(programId=PUMPSWAP, accounts=[POOL, VAULT_A, VAULT_B],
                   data=base58(bytes([242, 35, 198, 137, 82, 225, 242, 182])))
        remove = dict(add, data=base58(bytes([183, 18, 70, 156, 148, 105, 161, 34])))
        wrong = dict(remove, accounts=[MINT, VAULT_A, VAULT_B])
        tx = dict(meta=dict(err=None, innerInstructions=[dict(instructions=[remove])]),
                  transaction=dict(signatures=[signature], message=dict(instructions=[add, wrong])))
        requests = []

        def provider(method, params):
            requests.append((method, params))
            if method == "getSignaturesForAddress":
                return [dict(signature=signature, err=None), dict(signature=signature, err=None)]
            return tx

        self.assertEqual(liquidity_sample(pool, provider),
                         dict(scanned=1, deposits=1, withdrawals=1, unavailable=0))
        self.assertEqual([request[0] for request in requests], ["getSignaturesForAddress", "getTransaction"])
        self.assertEqual(requests[0][1][1]["limit"], 4)

    def test_execution_needs_fresh_fx_reserves_and_later_print(self):
        now = START+100000
        mark = trade(100)
        features = dict(risk=False, n=30, slow=3, quick=2, buys=20, sells=10, buy_pct=68)
        position = dict(quantity="0.01", cost=500)
        rate = dict(usd_per_sol=100, event_ms=now)
        liquidity = dict(sol_reserve=100, base_reserve=10000, seen_ms=now)
        price = execution_price(mark, rate, liquidity, now)
        self.assertEqual(price, Decimal("200"))
        self.assertIsNone(execution_price(mark, rate, liquidity, now+5001))
        self.assertIsNone(execution_price(mark, dict(rate, event_ms=now+1), liquidity, now))
        self.assertIsNone(execution_price(mark, rate, dict(liquidity, seen_ms=now-40001), now))
        args = ("MOMENTUM", features, mark, price, liquidity, rate)
        action, reason, pending = strategy_step(*args, None, None, now, True, False, False, False)
        self.assertEqual(action, "WAIT")
        self.assertEqual(pending["side"], "BUY")
        self.assertEqual(strategy_step(*args, None, pending, now+1, True, False, False, False)[0], "WAIT")
        later = trade(101)
        later_args = ("MOMENTUM", features, later, price, liquidity, rate)
        self.assertEqual(strategy_step(*later_args, None, pending, now+1000, True, False, False, False)[0], "ENTER")
        self.assertEqual(strategy_step(*later_args, None, pending, now+1000, True, True, False, False)[0], "WAIT")
        self.assertEqual(strategy_step(*later_args, position, None, now+1000, True, True, True, False)[2]["side"], "SELL")
        healthy = dict(position, cost=100)
        self.assertIsNone(strategy_step(*later_args, healthy, None, now+120000, True, False, False, False)[2])


class LedgerTest(unittest.TestCase):
    def setUp(self):
        self.folder = TemporaryDirectory()
        self.addCleanup(self.folder.cleanup)
        self.directory = Path(self.folder.name)
        self.ledger = Ledger(self.directory/"autotrade.sqlite3")

    def test_fill_funding_and_recovery(self):
        run = self.ledger.start([MINT], "MOMENTUM", START)
        with self.ledger.transaction() as db:
            self.assertTrue(self.ledger.fill(db, run, trade(1), "BUY", "MOMENTUM", START+1000, 2, {}))
            self.assertFalse(self.ledger.fill(db, run, trade(1), "BUY", "MOMENTUM", START+1000, 2, {}))
            position = self.ledger.positions(db)[MINT]
            self.assertEqual(self.ledger.snapshot(db, {})["wallet"]["cash_cents"], 9500)
            self.assertIsNone(self.ledger.snapshot(db, {})["wallet"]["equity_cents"])
        self.ledger.recover(START+2000)
        with self.assertRaisesRegex(ValueError, "RECOVERED_SELECTION"):
            self.ledger.start([WSOL], "MOMENTUM", START+3000)
        with self.assertRaisesRegex(ValueError, "FUNDING_OPEN_POSITION"):
            self.ledger.topup("test", 500, START+3000)
        second = self.ledger.start([MINT], "MOMENTUM", START+3000)
        with self.ledger.transaction() as db:
            self.assertTrue(self.ledger.fill(db, second, trade(4), "SELL", "MOMENTUM", START+4000, 1, {}))
            loss = cents(position["quantity"], 1)-500
            wallet = self.ledger.snapshot(db, {})["wallet"]
            self.assertEqual(wallet["realized_cents"], loss)
        self.ledger.finish(second, "STOPPED", START+5000)
        for _ in range(2):
            self.ledger.topup("test", 5000, START+6000)
        with self.assertRaisesRegex(ValueError, "FUNDING_CONFLICT"):
            self.ledger.topup("test", 6000, START+6000)
        with self.ledger.transaction() as db:
            after = self.ledger.snapshot(db, {})["wallet"]
        self.assertEqual(after["contributed_cents"], 15000)
        self.assertEqual(after["pnl_cents"], loss)
        self.assertEqual(after["index"], wallet["index"])
        self.assertEqual(after["drawdown"], wallet["drawdown"])

    def test_rollback_keeps_fills_and_decisions_atomic(self):
        run = self.ledger.start([MINT], "MOMENTUM", START)
        with self.assertRaises(RuntimeError), self.ledger.transaction() as db:
            self.ledger.fill(db, run, trade(1), "BUY", "MOMENTUM", START+1000, 2, {})
            self.ledger.journal(db, run, MINT, START+1000, "ENTER", "TEST", "MOMENTUM", {})
            raise RuntimeError()
        with self.ledger.transaction() as db:
            snapshot = self.ledger.snapshot(db, {})
        self.assertEqual(snapshot["positions"], [])
        self.assertEqual(snapshot["decisions"], [])
        self.assertEqual(snapshot["fills"], [])
        self.assertEqual(snapshot["wallet"]["cash_cents"], 10000)

    def test_experiment_is_idempotent_and_codex_has_aggregates_only(self):
        run = self.ledger.start([MINT], "MOMENTUM", START)
        with self.ledger.transaction() as db:
            db.execute("INSERT INTO coverage(session,at_ms,kind) VALUES(?,?,?)", (run, START, "CONNECT"))
            db.execute("INSERT INTO coverage(session,at_ms,kind,pool) VALUES(?,?,?,?)", (run, START, "SUB_ACK", POOL))
            for second in range(300):
                t = trade(second, 2 if second % 70 < 50 else 3, second % 70 < 63)
                self.assertTrue(self.ledger.observe(db, run, t))
                self.assertFalse(self.ledger.observe(db, run, t))
        self.ledger.finish(run, "STOPPED", START+300000)
        result = experiment(self.ledger, run, START+301000)
        self.assertEqual(result, experiment(self.ledger, run, START+302000))
        self.assertIn("counterfactuals", result["held_out"])
        brief = codex_brief(result)
        self.assertLess(len(brief), 4000)
        self.assertNotIn(POOL, brief)
        self.assertNotIn(WALLET, brief)
        self.assertNotIn(run, brief)
        self.assertIn("held_out", brief)
        with self.ledger.transaction() as db:
            self.assertEqual(db.execute("SELECT count(*) FROM experiments").fetchone()[0], 1)

    def test_replay_does_not_carry_coverage_or_pending_across_gaps(self):
        rows = [trade(i, 2 if i < 51 else 3) for i in range(120)]
        health = [(START, "CONNECT", None), (START, "SUB_ACK", POOL),
                  (START+61000, "DISCONNECT", None)]
        result = replay(START, START+120000, rows, health)
        self.assertEqual(result["metrics"]["MOMENTUM"]["entries"], 0)
        self.assertEqual(result["metrics"]["CASH"]["closed"], 0)

    def test_rejected_entry_diagnostic_uses_later_prices_and_rejects_gaps(self):
        later = [trade(2, 2, seen_delay=500), trade(64, 3, seen_delay=500)]
        cases = []
        result = opportunity_outcomes([(START, POOL)], START+75000, later, [], cases)
        self.assertEqual(result["outcomes"], {"EVALUATED": 1})
        self.assertGreater(result["mean_net_return"], 0)
        self.assertEqual(cases[0][-1]["entry_trade"], "2")
        result = opportunity_outcomes([(START, POOL)], START+75000, later,
                                      [(START+10000, "DISCONNECT", None)], [])
        self.assertEqual(result["outcomes"], {"CONNECTION_GAP": 1})
        self.assertIsNone(result["mean_net_return"])

    def test_archive_import_is_read_only_and_idempotent(self):
        folder = self.directory/"recording"
        folder.mkdir()
        market = folder/"paper-market-v18.jsonl"
        health = folder/"stream-v18.log"
        config = folder/"dynamic-pools-v72.json"
        market.write_text(json.dumps(dict(RAW, source="LIVE", availableAt=START))+"\n")
        health.write_text("HEALTH "+json.dumps(dict(kind="CONNECT", at=START))+"\n"+
                          "HEALTH "+json.dumps(dict(kind="STOP", at=START+150000))+"\n")
        config.write_text(json.dumps([dict(pool=POOL, mint=MINT, verified=True)]))
        original = [p.read_bytes() for p in (market, health, config)]
        self.assertEqual(import_v18(self.ledger, folder), import_v18(self.ledger, folder))
        self.assertEqual([p.read_bytes() for p in (market, health, config)], original)


class EngineTest(unittest.TestCase):
    def setUp(self):
        self.folder = TemporaryDirectory()
        self.addCleanup(self.folder.cleanup)
        self.guardian = type("Guardian", (), {"lock": threading.Lock(), "paused": False,
                                             "failed": False, "path": "fixture"})()
        self.engine = MarketEngine(None, self.guardian, Path(self.folder.name), enabled=True)
        self.addCleanup(self.engine.shutdown)

    def test_disabled_guarded_and_strict_scope(self):
        self.engine.enabled = False
        self.assertEqual(self.engine.handle("status", {}), (409, {"error": "AUTOTRADE_DISABLED"}))
        self.engine.enabled = True
        start = dict(approved=True, mints=[MINT], strategy="MOMENTUM")
        self.guardian.paused = True
        self.assertEqual(self.engine.handle("start", start)[1]["error"], "GUARDIAN_PAUSED")
        self.guardian.paused = False
        for body in (dict(start, approved=False), dict(start, mints=[MINT,MINT]),
                     dict(start, mints=[MINT,POOL,WALLET]), dict(start, command="arbitrary")):
            with self.subTest(body=body), self.assertRaises(ValueError):
                self.engine.handle("start", body)
        self.assertEqual(self.engine.handle("stop", {})[0], 200)
        funds = dict(approved=True, cents=5000, id=str(uuid.uuid4()))
        for _ in range(2):
            self.assertEqual(self.engine.handle("fund", funds)[1]["wallet"]["cash_cents"], 15000)

    def test_restart_claim_recovers_without_renewing_session(self):
        self.engine.ledger.start([MINT], "MOMENTUM", START)
        _, status = self.engine.handle("status", {"lease": True})
        self.assertFalse(status["active"])
        self.assertEqual(status["last_session"]["state"], "RECOVERED")
        self.assertEqual(self.engine.deadline, 0)

    def test_real_handler_requires_authentication(self):
        import nexus_chat_v3 as bridge
        with patch.object(bridge, "MARKET", self.engine), bridge.ThreadingHTTPServer(
            ("127.0.0.1", 0), bridge.Handler
        ) as server:
            thread = threading.Thread(target=server.serve_forever, daemon=True)
            thread.start()
            try:
                for authenticated in (False, True):
                    headers = {"Authorization": "Bearer "+bridge.base.TOKEN} if authenticated else {}
                    connection = http.client.HTTPConnection("127.0.0.1", server.server_port, timeout=4)
                    try:
                        connection.request("POST", "/market/status", "{}", headers)
                        result = connection.getresponse()
                        self.assertEqual(result.status, 200 if authenticated else 401)
                        self.assertEqual(json.loads(result.read()).get("currency"), "USD" if authenticated else None)
                    finally:
                        connection.close()
            finally:
                server.shutdown()
                thread.join(timeout=2)

    def test_tick_honors_ack_warmup_pause_and_position_persistence(self):
        run = self.engine.ledger.start([MINT], "MOMENTUM", START)
        history = {MINT: deque()}
        state, pending = {}, {}
        rate = {"event_ms": START+63000, "usd_per_sol": 100}
        liquidity = {POOL: dict(seen_ms=START+63000, sol_reserve=100, base_reserve=10000)}
        rows = [trade(i, 2 if i < 53 else 3) for i in range(4, 66)]
        for second in (63, 64, 65):
            now = START+second*1000
            self.engine.paused = second == 65
            self.engine.tick(run, "MOMENTUM", {POOL: MINT}, history,
                             [r for r in rows if r.event_ms <= now], [], liquidity, rate,
                             state, pending, False, now)
            if second == 63:
                self.assertIsNone(pending[MINT])
                state[POOL] = START
        with self.engine.ledger.transaction() as db:
            self.assertEqual(self.engine.ledger.positions(db), {})
            journal = [row[0] for row in db.execute("SELECT reason FROM decisions ORDER BY id")]
        self.assertEqual(journal, ["EVIDENCE_UNAVAILABLE", "THESIS_CONFIRMED", "ENTRIES_PAUSED"])

    def test_tick_paper_entry_disconnected_hold_and_later_manual_exit(self):
        run = self.engine.ledger.start([MINT], "MOMENTUM", START)
        history = {MINT: deque()}
        state, pending = {POOL: START}, {}
        rate = {"event_ms": START+63000, "usd_per_sol": 100}
        liquidity = {POOL: dict(seen_ms=START+63000, sol_reserve=100, base_reserve=10000)}
        rows = [trade(i, 2 if i < 53 else 3) for i in range(4, 71)]
        self.engine.paused = False
        for second in (63, 65, 66, 67, 69):
            if second == 66:
                state.clear()
                self.engine.close_requests.add(MINT)
            if second == 67:
                state[POOL] = START+67000
            now = START+second*1000
            self.engine.tick(run, "MOMENTUM", {POOL: MINT}, history,
                             [r for r in rows if r.event_ms <= now], [], liquidity, rate,
                             state, pending, False, now)
            with self.engine.ledger.transaction() as db:
                holdings = self.engine.ledger.positions(db)
                self.assertEqual(MINT in holdings, second in (65, 66, 67))
            if second == 66:
                self.assertEqual(self.engine.marks, {})
        with self.engine.ledger.transaction() as db:
            fills = [tuple(r) for r in db.execute("SELECT side,pnl FROM fills ORDER BY id")]
        self.assertEqual([side for side, _ in fills], ["BUY", "SELL"])
        self.assertLess(fills[-1][1], 0)



if __name__ == "__main__":
    unittest.main()
