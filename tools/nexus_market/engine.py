"""Single bounded foreground Shrine session behind the authenticated Nexus bridge."""
from collections import deque
from concurrent.futures import ThreadPoolExecutor
from dataclasses import asdict
from decimal import Decimal
from pathlib import Path
import fcntl
import json
import os
import selectors
import shutil
import sqlite3
import subprocess
import threading
import time
import uuid

from nexus_gmgn import number, valid_mint
from nexus_supervisor import job_gate
from nexus_social_auto import SessionSocial
from .ledger import Ledger, ORDER_CENTS, FEE, SLIPPAGE, cents, decimal
from .market import FRAMES, MAX_AGE, STRATEGIES, candles, evidence, invalidation, shrine_trade, signal, trade_order
from .providers import liquidity_sample, reserves, usd_rate, verify_pool, inspect_pool, quote_reserves, WSOL, PoolMintError
from .research import codex_brief, experiment
from .review import session_report, review_brief
from .mission import GOALS, security_check, mission_status, finalize_mission
from .setup import plan_setup

DATA = Path("~/nexus-builder/market-data").expanduser()
STREAM = Path(__file__).parent / "shrine" / "stream.cjs"
SESSION_SECONDS = 15*60
LEASE_SECONDS = 20
WARMUP_MS = 60000
RESERVE_MAX_AGE = 40000
RATE_MAX_AGE = 25000
MAX_EVENTS = 24000
MAX_BATCH = 2000
MAX_NOTIONAL_FRACTION = Decimal(".001")
MAX_PRINT_FRACTION = Decimal(".25")
MAX_DRAWDOWN = Decimal(".15")
MIN_QUOTE_RESERVE = 10


def ms():
    return time.time_ns()//1_000_000


def execution_price(trade, rate, liquidity, now):
    if (not trade or not 0 <= now-trade.event_ms <= MAX_AGE or not rate
            or not 0 <= now-rate["event_ms"] <= RATE_MAX_AGE or not liquidity
            or not 0 <= now-liquidity["seen_ms"] <= RESERVE_MAX_AGE
            or liquidity["sol_reserve"] < MIN_QUOTE_RESERVE):
        return None
    return decimal(trade.price)*decimal(rate["usd_per_sol"])


def capacity(trade, rate, liquidity, position=None):
    """Require an observed print and reserve capacity for the full virtual order."""
    sol = min(decimal(trade.sol)*MAX_PRINT_FRACTION, decimal(liquidity["sol_reserve"])*MAX_NOTIONAL_FRACTION)
    if position and decimal(position["quantity"]) > decimal(liquidity["base_reserve"])*MAX_NOTIONAL_FRACTION:
        return False
    order_sol = (decimal(position["quantity"])*decimal(trade.price) if position else
                 decimal(ORDER_CENTS)/100/decimal(rate["usd_per_sol"]))
    return sol >= order_sol


def strategy_step(strategy, features, mark, price, liquidity, rate, position, pending,
                  now, ready, paused, force_close, locked):
    """The live policy uses fresh subsequent observations for both sides."""
    if pending and now-pending["at"] > MAX_AGE:
        return "REJECT", "SIGNAL_EXPIRED", None
    if price is None:
        return ("HOLD" if position else "WAIT"), "EVIDENCE_UNAVAILABLE", None
    risk = features["risk"] or liquidity.get("risk", False)
    reason = invalidation(features)
    if liquidity.get("risk"):
        reason = "RESERVE_DECLINE"
    if position:
        loss = cents(position["quantity"], price) <= position["cost"] * Decimal(".92")
        exit_reason = "OWNER_CLOSE" if force_close else reason or ("LOSS_LIMIT" if loss else None)
        if pending and pending["side"] == "SELL" and mark.event_ms > pending["at"]:
            if capacity(mark, rate, liquidity, position):
                return "EXIT", pending["reason"], None
            return "HOLD", "EXIT_CAPACITY", pending
        if not pending and exit_reason:
            return "HOLD", exit_reason, dict(side="SELL", at=now, reason=exit_reason)
        return "HOLD", "THESIS_MONITORING", pending

    if paused or locked or risk or not ready:
        return "WAIT", "ENTRIES_PAUSED" if paused else "RISK_LIMIT" if locked or risk else "WARMUP", None
    if not signal(strategy, features):
        return "WAIT", "THESIS_UNCONFIRMED", None
    if pending and mark.event_ms > pending["at"]:
        if capacity(mark, rate, liquidity):
            return "ENTER", "THESIS_CONFIRMED", None
        return "WAIT", "ENTRY_CAPACITY", pending
    return "WAIT", "THESIS_CONFIRMED", pending or dict(side="BUY", at=now)


class MarketEngine:
    def __init__(self, gmgn, guardian, directory=DATA, enabled=None):
        self.gmgn = gmgn
        self.guardian = guardian
        self.ledger = Ledger(directory / "autotrade.sqlite3")
        self.social = SessionSocial(directory / "social-observations.sqlite3", kol_read=lambda: self.gmgn.query(dict(action="kol", address="", approved=True)))
        self.enabled = os.environ.get("NEXUS_AUTOTRADE_ENABLED") == "1" if enabled is None else enabled
        self.lock = threading.RLock()
        self.worker = None
        self.stop = threading.Event()
        self.deadline = 0
        self.paused = True
        self.close_requests = set()
        self.status = "STOPPED"
        self.market = {}
        self.gmgn_context = {}
        self.audit_requests = {}
        self.audit_results = {}
        self.audit_last = {}
        self.marks = {}
        self.owner = None
        self.lab_worker = None
        self.lab_error = None
        self.mission_goal = None
        self.mission_security = {}
        self.setup_joined = {}
        self.quote_monitor = None
        self.failure = None

    def lab_running(self):
        return self.lab_worker is not None and self.lab_worker.is_alive()

    def acquire_owner(self):
        if self.owner is not None:
            return
        self.ledger.path.parent.mkdir(mode=0o700, parents=True, exist_ok=True)
        fd = os.open(self.ledger.path.parent / "worker.lock", os.O_CREAT | os.O_NOFOLLOW | os.O_RDWR, 0o600)
        try:
            fcntl.flock(fd, fcntl.LOCK_EX | fcntl.LOCK_NB)
            self.ledger.recover(ms())
        except BaseException:
            os.close(fd)
            raise
        self.owner = fd

    def allowed(self):
        with self.guardian.lock:
            return not self.guardian.paused and not self.guardian.failed and self.guardian.path is not None

    def active(self):
        return self.worker is not None and self.worker.is_alive()

    def handle(self, action, body):
        if not isinstance(body, dict):
            raise ValueError("INVALID_REQUEST")
        if not self.enabled:
            return 409, {"error": "AUTOTRADE_DISABLED"}
        if not self.lock.acquire(timeout=2):
            return 409, {"error": "AUTOTRADE_BUSY"}
        try:
            return self._handle(action, body)
        finally:
            self.lock.release()

    def _handle(self, action, body):
        self.acquire_owner()
        if action == "status":
            if set(body)-{"mint", "frame", "lease", "session"} or ("lease" in body and body["lease"] is not True):
                raise ValueError("INVALID_REQUEST")
            mint = body.get("mint")
            frame = body.get("frame", 5)
            if ("mint" in body and not valid_mint(mint)) or type(frame) is not int or frame not in FRAMES:
                raise ValueError("INVALID_CHART_SELECTION")
            if "session" in body:
                with self.ledger.transaction() as db:
                    row=db.execute("SELECT id FROM sessions WHERE state!='ARCHIVE' ORDER BY rowid DESC LIMIT 1").fetchone()
                if not row or body["session"]!=row[0]:
                    return 409,{"error":"MISSION_SESSION_MISMATCH"}
            if body.get("lease") and self.active() and self.allowed() and time.monotonic() < self.deadline:
                self.deadline = time.monotonic()+LEASE_SECONDS
            return 200, self.snapshot(mint, frame)

        if action == "stop" and (body=={} or set(body)=={"session"}):
            if "session" in body:
                with self.ledger.transaction() as db:
                    row=db.execute("SELECT id FROM sessions WHERE ended_ms IS NULL").fetchone()
                if not row or body["session"]!=row[0]:
                    return 409,{"error":"MISSION_SESSION_MISMATCH"}
            self.stop.set()
            self.paused = True
            self.marks.clear()
            if self.active():
                self.status = "STOPPING"
            return 200, self.snapshot()

        if not self.allowed():
            return 409, {"error": "GUARDIAN_PAUSED"}
        if body.get("approved") is not True:
            raise ValueError("APPROVAL_REQUIRED")
        if action == "review" and set(body) == {"approved", "session"}:
            if self.active() or self.lab_running() or not job_gate():
                raise ValueError("AUTOTRADE_BUSY")
            with self.ledger.transaction() as db:
                latest = db.execute("SELECT id FROM sessions WHERE state!='ARCHIVE' ORDER BY rowid DESC LIMIT 1").fetchone()
                if not latest or body["session"] != latest[0]:
                    raise ValueError("REVIEW_SESSION_UNAVAILABLE")
                report = session_report(db, latest[0])
            return 200, {"review": report, "codex_brief": review_brief(report)}
        if action == "lab" and set(body) == {"approved", "session"}:
            session = body["session"]
            if not isinstance(session, str) or len(session) not in (36, 64):
                raise ValueError("INVALID_SESSION")
            if self.active() or self.lab_running() or not job_gate():
                raise ValueError("AUTOTRADE_BUSY")
            self.lab_error = None
            self.lab_worker = threading.Thread(target=self.run_lab, args=(session,), daemon=True)
            self.lab_worker.start()
        elif (action == "start" and set(body) == {"mints", "strategy", "approved"}) or (action == "mission" and set(body) == {"mint", "goal", "approved"}):
            goal = None
            if action == "mission":
                goal = body["goal"]
                if not isinstance(goal,str) or goal not in GOALS:
                    raise ValueError("INVALID_MISSION_GOAL")
                mints, strategy = [body["mint"]], GOALS[goal]
            else:
                mints, strategy = body["mints"], body["strategy"]
            if (not isinstance(mints, list) or not 1 <= len(mints) <= 2
                    or any(not valid_mint(mint) for mint in mints) or len(set(mints)) != len(mints)
                    or strategy not in STRATEGIES):
                raise ValueError("INVALID_SELECTION")
            if self.active() or self.lab_running() or not job_gate():
                raise ValueError("AUTOTRADE_BUSY")
            if goal is None and (not shutil.which("node") or not (STREAM.parent / "node_modules/socket.io-client/package.json").is_file()):
                return 503, {"error": "SHRINE_DEPENDENCY"}
            session = self.ledger.start(mints, strategy, ms(), goal=goal) if goal is not None else self.ledger.start(mints, strategy, ms())
            self.mission_goal = goal
            self.mission_security = {}
            self.setup_joined.clear()
            self.quote_monitor = None
            self.failure = None
            self.stop.clear()
            self.deadline = time.monotonic()+LEASE_SECONDS
            self.paused = False
            self.close_requests.clear()
            self.market.clear()
            self.marks.clear()
            self.gmgn_context.clear()
            self.audit_requests.clear()
            self.audit_results.clear()
            self.status = "STARTING"
            self.worker = threading.Thread(target=self.run, args=(session, mints, strategy), daemon=True)
            self.worker.start()
        elif action in {"pause", "resume"} and set(body) == {"approved"} and self.active():
            self.paused = action == "pause"
        elif action == "close" and set(body) == {"approved", "mint"} and self.active():
            with self.ledger.transaction() as db:
                if body["mint"] not in self.ledger.positions(db):
                    raise ValueError("POSITION_MISSING")
            self.close_requests.add(body["mint"])
        elif action == "audit" and set(body) == {"approved", "mint"} and self.active():
            mint = body["mint"]
            if not valid_mint(mint) or mint not in self.market or not self.market[mint][3]:
                raise ValueError("AUDIT_POOL_UNAVAILABLE")
            now = time.monotonic()
            if self.audit_requests or now-self.audit_last.get(mint, -60) < 60:
                raise ValueError("AUDIT_INTERVAL")
            pool = self.gmgn_context[mint]["pool"]
            self.audit_requests[pool] = mint
            self.audit_last[mint] = now
            self.audit_results[mint] = {"running": True}
        elif action == "fund" and set(body) == {"approved", "id", "cents"} and not self.active():
            operation = body["id"]
            if not isinstance(operation, str) or len(operation) != 36 or str(uuid.UUID(operation)) != operation:
                raise ValueError("INVALID_FUNDING_ID")
            self.ledger.topup(operation, body["cents"], ms())
        else:
            raise ValueError("INVALID_OPERATION")
        return 200, self.snapshot()

    def snapshot(self, mint=None, frame=5):
        now = ms()
        marks = {m: float(price) for m, (price, expires) in self.marks.items() if now <= expires}
        with self.ledger.transaction() as db:
            snapshot = self.ledger.snapshot(db, marks)
            latest = snapshot.get("last_session")
            snapshot["mission"] = mission_status(db, latest["id"]) if latest else None
            recent = db.execute("SELECT result FROM experiments ORDER BY rowid DESC LIMIT 1").fetchone()
            eligible = db.execute("""
                SELECT id FROM sessions WHERE ended_ms-started_ms>=120000
                AND EXISTS (SELECT 1 FROM observations WHERE session=sessions.id)
                ORDER BY started_ms DESC LIMIT 1
            """).fetchone()
        result = json.loads(recent[0]) if recent else None
        snapshot["lab"] = dict(active=self.lab_running(), error=self.lab_error,
                               session=eligible[0] if eligible else None, result=result,
                               codex_brief=codex_brief(result) if result else None)
        for row in snapshot["positions"]:
            row["close_requested"] = row["mint"] in self.close_requests
            row["mark_usd"] = marks.get(row["mint"])
        monitors = []
        for address, (rows, summary, liquidity, connected) in self.market.items():
            latest_trade = max(rows, key=trade_order, default=None)
            age_ms = now-latest_trade.event_ms if latest_trade is not None else None
            item = dict(mint=address, evidence=summary, rpc=liquidity, connected=connected,
                        gmgn=self.gmgn_context.get(address), audit=self.audit_results.get(address),
                        social=self.social.snapshot(address), price_age_ms=age_ms,
                        fresh=bool(connected and self.active() and not self.stop.is_set()
                                   and age_ms is not None and 0 <= age_ms <= MAX_AGE))
            if address == (mint or next(iter(self.market))):
                item["chart"] = candles(rows, now, frame)
                if snapshot["mission"] is not None:
                    # Only current, connected session evidence; never a trade input.
                    latest = max(rows, key=trade_order, default=None)
                    joined = self.setup_joined.get(address)
                    fresh = (connected and joined is not None and joined <= now//15000*15000-90000
                             and self.active() and not self.stop.is_set()
                             and self.allowed() and now <= self.marks.get(address,(None,0))[1]
                             and latest is not None and 0 <= now-latest.event_ms <= MAX_AGE)
                    item["trade_setup"] = plan_setup(item["chart"] if frame==15 else candles(rows,now,15),
                        summary, latest.price if latest else None, now, fresh=fresh,
                        security=self.mission_security.get(address,{}).get("state"))
            monitors.append(item)
        return dict(snapshot, stream_state=self.status, active=self.active(), entries_paused=self.paused,
                    monitors=monitors, currency="USD", price_currency="SOL", fill_model="REFERENCE_V1",
                    quote_monitor=self.quote_monitor, failure=self.failure)

    def run_lab(self, session):
        try:
            experiment(self.ledger, session, ms())
        except (OSError, ValueError, ArithmeticError, sqlite3.Error):
            with self.lock:
                self.lab_error = "REPLAY_UNAVAILABLE"

    def running(self, end):
        return (not self.stop.is_set() and time.monotonic() < min(self.deadline, end) and self.allowed())

    def discover(self, mints, end):
        pools = {}
        with self.ledger.transaction() as db:
            recovered = self.ledger.positions(db)
        for mint in mints:
            # One paid identity lookup per selected mint; retries apply only to local admission.
            for attempt in range(6):
                if not self.running(end):
                    return {}
                code, row = self.gmgn.query(dict(action="info", address=mint, approved=True))
                if code == 200:
                    break
                if row.get("error") not in {"GMGN_LOCAL_INTERVAL", "BRIDGE_BUSY", "GMGN_BUSY"} or attempt == 5:
                    code = row.get("error")
                    self.failure = {"stage":"GMGN_DISCOVERY","code":code if isinstance(code,str) and code.startswith(("GMGN_","BRIDGE_","GUARDIAN_")) and code.isascii() and len(code)<64 and code.replace("_","").isalnum() else "GMGN_DISCOVERY"}
                    raise ValueError("GMGN_DISCOVERY")
                self.stop.wait(min(3, max(1, row.get("retry_seconds", 1))))
            token = row.get("token") or {}
            if (not row.get("identity_verified") or row.get("address") != mint
                    or token.get("platform") not in {"Pump.fun", "pool_pump_amm"}
                    or not self.running(end)):
                raise ValueError("GMGN_IDENTITY")
            pool_address = recovered[mint]["pool"] if mint in recovered else token.get("pool_address")
            try:
                if self.mission_goal is not None:
                    inspected=inspect_pool(mint,pool_address)
                    if inspected["quote_mint"]==WSOL and inspected["token_first"]:
                        pool=dict(mint=mint,pool=pool_address,base_vault=inspected["base_vault"],sol_vault=inspected["quote_vault"],verified_slot=inspected["verified_slot"])
                    else:
                        pool=inspected
                else:
                    pool = verify_pool(mint, pool_address)
            except PoolMintError as exc:
                with self.lock:
                    self.failure = {"stage":"SOLANA_RPC","code":"POOL_MINT",
                                    "reason":exc.reason,"mint":mint,"pool":pool_address}
                raise
            if pool["pool"] in pools:
                raise ValueError("POOL_DUPLICATE")
            pools[pool["pool"]] = pool
            metrics = row.get("metrics") or {}
            with self.lock:
                self.gmgn_context[mint] = {
                    **{k: number(metrics.get(k), True) for k in (
                        "liquidity", "holder_count", "market_cap", "top_10_holder_rate", "smart_wallets", "renowned_wallets")},
                    "retrieved_ms": row.get("retrieved_ms"), "pool": pool["pool"],
                    "social": token.get("social") or {},
                }
        with self.ledger.transaction() as db:
            for mint, position in self.ledger.positions(db).items():
                if position["pool"] not in pools or pools[position["pool"]]["mint"] != mint:
                    raise ValueError("RECOVERED_POOL_MISMATCH")
        return pools

    def security_read(self,mint,end):
        for attempt in range(5):
            if not self.running(end):
                return {"state":"UNKNOWN","reason":"SESSION_STOPPED"}
            code,raw=self.gmgn.query(dict(action="security",address=mint,approved=True))
            if code==200:
                return security_check(code,raw,mint)
            reason=raw.get("error")
            if reason not in ("GMGN_LOCAL_INTERVAL","BRIDGE_BUSY","GMGN_BUSY") or attempt==4:
                return {"state":"UNKNOWN","reason":reason if reason in ("GMGN_RATE_LIMIT","GMGN_AUTH","GMGN_LOCAL_INTERVAL","BRIDGE_BUSY","GMGN_BUSY") else "SECURITY_READ_UNAVAILABLE"}
            self.stop.wait(min(3,max(1,raw.get("retry_seconds",1))))
        return {"state":"UNKNOWN","reason":"SECURITY_READ_UNAVAILABLE"}

    def observe_quote_pool(self,session,pool,end):
        # Distinct research lane: reserve ratios are not trades, fills or candles.
        mint=pool["mint"]
        state=dict(mint=mint,pool=pool["pool"],quote_mint=pool["quote_mint"],mode="RESERVE_OBSERVATION",
                   paper_execution=False,sample_count=0,source="SOLANA_RPC",latest=None,chart=None)
        with self.lock:
            self.quote_monitor=dict(state)
            self.status="QUOTE_OBSERVING"
            self.paused=True
        next_chart=0
        while self.running(end):
            if not job_gate():
                raise ValueError("MEMORY_PRESSURE")
            try:
                sample=quote_reserves(pool)
                previous=state["latest"]
                if previous is None or sample["slot"]>previous["slot"]:
                    stamp=ms()
                    record=dict(sample,observed_ms=stamp)
                    with self.ledger.transaction() as db:
                        db.execute("INSERT INTO quote_observations(session,slot,observed_ms,evidence) VALUES(?,?,?,?)",
                                   (session,sample["slot"],stamp,json.dumps(record,allow_nan=False)))
                    state.update(latest=record,sample_count=state["sample_count"]+1,error=None)
            except (OSError,ValueError,TypeError,KeyError,AttributeError,ArithmeticError,IndexError):
                state["error"]="QUOTE_RESERVES_UNAVAILABLE"
            if self.running(end) and time.monotonic()>=next_chart:
                next_chart=time.monotonic()+35
                try:
                    code,row=self.gmgn.query(dict(action="candles",address=mint,approved=True,frame="30s"))
                    if code==200 and row.get("address")==mint and row.get("source")=="GMGN" and row.get("action")=="candles":
                        state["chart"]={k:row[k] for k in ("candles","frame","step_ms","window_start_ms","window_end_ms","expected_count","missing_count","retrieved_ms")}
                        state["chart_error"]=None
                    else:
                        state["chart_error"]="GMGN_CANDLES_UNAVAILABLE"
                except (OSError,ValueError,TypeError,KeyError,RuntimeError):
                    state["chart_error"]="GMGN_CANDLES_UNAVAILABLE"
            with self.lock:
                self.quote_monitor=dict(state,social=self.social.snapshot(mint,session))
            self.stop.wait(3)
        if not state["sample_count"]:
            raise ValueError("QUOTE_RESERVES_UNAVAILABLE")

    def run(self, session, mints, strategy):
        end = time.monotonic()+SESSION_SECONDS
        outcome = "STOPPED"
        try:
            pools = self.discover(mints, end)
            if pools and self.running(end):
                if self.mission_goal is not None:
                    # One bounded provider check, before streaming; never bypass existing risk checks.
                    mint = mints[0]
                    check = {"state":"UNKNOWN","reason":"SECURITY_READ_UNAVAILABLE"}
                    try:
                        check = self.security_read(mint,end)
                    except (ValueError,TypeError,OSError,RuntimeError,KeyError):
                        pass
                    self.mission_security[mint] = check
                    with self.ledger.transaction() as db:
                        db.execute("UPDATE missions SET security=? WHERE session=?",
                                   (json.dumps(check,allow_nan=False),session))
                try:
                    self.social.start(session, self.gmgn_context, lambda: self.running(end) and job_gate())
                except (RuntimeError, ValueError, OSError):
                    self.social.stop()
                quote_pool=next((p for p in pools.values() if "quote_mint" in p),None)
                if quote_pool is not None:
                    self.observe_quote_pool(session,quote_pool,end)
                elif self.running(end):
                    if not shutil.which("node") or not (STREAM.parent / "node_modules/socket.io-client/package.json").is_file():
                        raise ValueError("SHRINE_DEPENDENCY")
                    self.stream(session, strategy, pools, end)
            if not self.stop.is_set():
                outcome = "SESSION_EXPIRED" if self.allowed() else "GUARDIAN_PAUSED"
        except (OSError, ValueError, RuntimeError, sqlite3.Error, KeyError, AttributeError,
                TypeError, IndexError, ArithmeticError, subprocess.SubprocessError) as exc:
            outcome = "DATA_UNAVAILABLE"
            known={"GMGN_DISCOVERY","GMGN_IDENTITY","POOL_IDENTITY","POOL_OWNER","POOL_LAYOUT","POOL_MINT","POOL_VAULTS","POOL_DUPLICATE","RECOVERED_POOL_MISMATCH","PROVIDER_HTTP","PROVIDER_TIMEOUT","RPC_SCHEMA","RPC_SLOT","SHRINE_DEPENDENCY","STREAM_ENDED","STREAM_FRAME","STREAM_BACKPRESSURE","MEMORY_PRESSURE","OBSERVATION_LIMIT","QUOTE_RESERVES_UNAVAILABLE"}
            if self.failure is None:
                self.failure={"stage":self.status,"code":str(exc) if isinstance(exc,ValueError) and str(exc) in known else type(exc).__name__}
            print("MARKET_FAILURE stage=%s code=%s" % (self.failure["stage"],self.failure["code"]),flush=True)
        finally:
            self.social.stop()
            with self.lock:
                self.paused = True
                self.close_requests.clear()
                self.audit_requests.clear()
                for mint, result in self.audit_results.items():
                    if result.get("running"):
                        self.audit_results[mint] = {"running": False, "unavailable": True}
                self.marks.clear()
                for mint, item in self.market.items():
                    self.market[mint] = (*item[:3], False)
                try:
                    self.ledger.finish(session, outcome, ms())
                    if self.mission_goal is not None:
                        with self.ledger.transaction() as db:
                            report=session_report(db,session)
                            finalize_mission(db,session,report,{m:self.social.snapshot(m,session) for m in mints},
                                             quote=self.quote_monitor,failure=self.failure)
                except (sqlite3.Error, OSError, ValueError, TypeError, KeyError):
                    outcome = "STORAGE_UNAVAILABLE"
                self.status = outcome

    def stream(self, session, strategy, pools, end):
        node = shutil.which("node")
        # Only process-launch essentials. No GMGN, Codex, npm or API environment reaches Node.
        env = {key: os.environ[key] for key in ("PATH", "PREFIX", "TMPDIR", "LD_LIBRARY_PATH") if key in os.environ}
        with subprocess.Popen([node, str(STREAM), *pools], stdin=subprocess.PIPE,
                              stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, env=env) as process:
            try:
                self.consume(process, session, strategy, pools, end)
            finally:
                process.stdin.close()
                try:
                    process.wait(timeout=2)
                except subprocess.TimeoutExpired:
                    process.kill()
                    process.wait()

    def consume(self, process, session, strategy, pools, end):
        mint_by_pool = {key: value["mint"] for key, value in pools.items()}
        history = {mint: deque(maxlen=MAX_EVENTS) for mint in mint_by_pool.values()}
        liquidity = {}
        pending = {}
        connections = {}
        buffered = b""
        batch = []
        health = []
        rate = None
        exposure_lock = False
        next_tick = time.monotonic()+1
        jobs = [("rate", None), *(("reserves", pool) for pool in pools)]
        due = {job: 0 for job in jobs}
        future = None
        with selectors.DefaultSelector() as selector, ThreadPoolExecutor(max_workers=1) as reads:
            selector.register(process.stdout, selectors.EVENT_READ)
            while self.running(end):
                if future is not None and future.done():
                    try:
                        result = future.result()
                        if job[0] == "rate":
                            rate = result
                        elif job[0] == "audit":
                            with self.lock:
                                mint = mint_by_pool[job[1]]
                                self.audit_requests.pop(job[1], None)
                                self.audit_results[mint] = dict(result, running=False, retrieved_ms=ms())
                        else:
                            old = liquidity.get(job[1])
                            if not old or result["slot"] > old["slot"]:
                                liquidity[job[1]] = dict(result, seen_ms=ms(),
                                    risk=bool(old and result["sol_reserve"] < old["sol_reserve"]*.80))
                    except (OSError, ValueError, TypeError, KeyError, IndexError, ArithmeticError, AttributeError):
                        if job[0] == "audit":
                            with self.lock:
                                self.audit_requests.pop(job[1], None)
                                self.audit_results[mint_by_pool[job[1]]] = {"running": False, "unavailable": True}
                        # A failed refresh never extends the freshness of an older observation.
                    future = None
                if future is None:
                    with self.lock:
                        audit_pool = next(iter(self.audit_requests), None)
                    job = min(jobs, key=due.get)
                    if due[job] <= time.monotonic():
                        due[job] = time.monotonic()+(10 if job[0] == "rate" else 15)
                        future = reads.submit(usd_rate) if job[0] == "rate" else reads.submit(reserves, pools[job[1]])
                    elif audit_pool is not None:
                        job = ("audit", audit_pool)
                        future = reads.submit(liquidity_sample, pools[audit_pool], active=lambda: self.running(end))
                if selector.select(timeout=.2):
                    part = os.read(process.stdout.fileno(), 16384)
                    if not part:
                        raise ValueError("STREAM_ENDED")
                    lines = (buffered+part).split(b"\n")
                    buffered = lines.pop()
                    if len(buffered) > 2048:
                        raise ValueError("STREAM_FRAME")
                    for line in lines:
                        if len(line) > 2048:
                            raise ValueError("STREAM_FRAME")
                        item = json.loads(line)
                        kind = item.get("kind")
                        now = ms()
                        if kind in {"CONNECT", "DISCONNECT", "CONNECT_ERROR"}:
                            connections.clear()
                            pending.clear()
                            health.append((now, kind, None))
                            with self.lock:
                                self.marks.clear()
                                self.status = "CONNECTING"
                        elif kind == "SUB_ACK" and item.get("ok") is True and item.get("pool") in pools:
                            connections[item["pool"]] = now
                            health.append((now, kind, item["pool"]))
                        elif kind == "TRADE" and item.get("pool") in connections:
                            try:
                                batch.append(shrine_trade(item, mint_by_pool, now))
                            except ValueError:
                                continue
                    if len(batch) > MAX_BATCH or len(health) > MAX_BATCH:
                        raise ValueError("STREAM_BACKPRESSURE")
                if time.monotonic() >= next_tick:
                    next_tick = time.monotonic()+1
                    with self.lock, self.guardian.lock:
                        if (self.stop.is_set() or time.monotonic() >= min(self.deadline, end)
                                or self.guardian.failed or self.guardian.paused or self.guardian.path is None):
                            break
                        if not job_gate():
                            raise ValueError("MEMORY_PRESSURE")
                        exposure_lock = self.tick(session, strategy, mint_by_pool, history, batch, health,
                                                  liquidity, rate, connections, pending, exposure_lock, ms())
                    batch.clear()
                    health.clear()

    def tick(self, session, strategy, pools, history, batch, health, liquidity,
             rate, connections, pending, locked, now):
        with self.ledger.transaction() as db:
            db.executemany("INSERT INTO coverage(session,at_ms,kind,pool) VALUES(?,?,?,?)",
                           [(session, *item) for item in health])
            for trade in batch:
                if self.ledger.observe(db, session, trade):
                    queue = history[trade.mint]
                    if len(queue) == MAX_EVENTS and now-queue[0].seen_ms <= WARMUP_MS:
                        raise ValueError("OBSERVATION_LIMIT")
                    queue.append(trade)
            self.status = "STREAMING" if connections else "CONNECTING"
            positions = self.ledger.positions(db)
            self.marks.clear()
            observations = {}
            for pool, mint in pools.items():
                queue = history[mint]
                while queue and queue[0].seen_ms < now-1805000:
                    queue.popleft()
                rows = tuple(queue)
                joined = connections.get(pool)
                window = []
                if joined is not None:
                    for trade in reversed(queue):
                        if trade.seen_ms < max(joined, now-60000):
                            break
                        if trade.event_ms >= joined:
                            window.append(trade)
                mark = max(window, key=trade_order, default=None)
                summary = evidence(window, now)
                basis = liquidity.get(pool)
                price = execution_price(mark, rate, basis, now)
                if price is not None:
                    self.marks[mint] = (price, min(mark.event_ms+MAX_AGE, basis["seen_ms"]+RESERVE_MAX_AGE,
                                                  rate["event_ms"]+RATE_MAX_AGE))
                self.market[mint] = (rows, summary, basis, joined is not None)
                self.setup_joined[mint] = joined
                observations[mint] = (joined, mark, summary, basis, price)
            wallet = self.ledger.marked_wallet(db, positions, {mint: v[0] for mint, v in self.marks.items()})
            locked = locked or wallet["drawdown"] >= float(MAX_DRAWDOWN)
            for mint, (joined, mark, summary, basis, price) in observations.items():
                position = positions.get(mint)
                previous_exit = db.execute(
                    "SELECT at_ms FROM fills WHERE mint=? AND side='SELL' ORDER BY id DESC LIMIT 1", (mint,)
                ).fetchone()
                cooling = previous_exit and now-previous_exit[0] < 15000
                action, reason, next_pending = strategy_step(
                    strategy, summary, mark, price, basis, rate, position, pending.get(mint), now,
                    joined is not None and now-joined >= WARMUP_MS and not cooling,
                    self.paused, mint in self.close_requests, locked,
                )
                if self.mission_goal is not None and position is None:
                    if self.mission_goal == "observe" or self.mission_security.get(mint,{}).get("state") != "CHECKS_PASS":
                        action,reason,next_pending="WAIT", "MISSION_OBSERVE_ONLY" if self.mission_goal=="observe" else "MISSION_SECURITY_UNCONFIRMED",None
                proof = dict(features=summary, quote=asdict(mark) if mark else None, sol_usd=rate,
                             rpc=basis, entry_ready=joined is not None and now-joined >= WARMUP_MS,
                             fee=float(FEE), slippage=float(SLIPPAGE), signal=pending.get(mint),
                             next_signal=next_pending, source="SHRINE_PUMPSWAP")
                if self.mission_goal is not None:
                    proof["mission_security"]=self.mission_security.get(mint)
                    proof["mission_goal"]=self.mission_goal
                if action in {"ENTER", "EXIT"}:
                    filled = self.ledger.fill(db, session, mark, "BUY" if action == "ENTER" else "SELL",
                                              strategy, now, price, proof)
                    if not filled:
                        action, reason = "REJECT", "LEDGER_LIMIT"
                    elif action == "EXIT":
                        self.close_requests.discard(mint)
                pending[mint] = next_pending
                self.ledger.journal(db, session, mint, now, action, reason, strategy, proof)
        return locked

    def shutdown(self):
        self.social.stop()
        self.stop.set()
        if self.worker:
            self.worker.join(timeout=30)
        if self.lab_worker:
            self.lab_worker.join(timeout=5)
        if self.owner is not None and not self.active():
            os.close(self.owner)
            self.owner = None
