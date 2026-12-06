"""An independent USD ledger and append-only decision/experiment memory."""
from contextlib import contextmanager
from dataclasses import asdict
from decimal import Decimal, ROUND_DOWN, localcontext
import json
import os
import sqlite3
import uuid

from .market import VERSION

INITIAL_CENTS = 10000
MAX_CONTRIBUTIONS = 100_000_000
ORDER_CENTS = 500
FEE = Decimal(".01")
SLIPPAGE = Decimal(".005")
SCHEMA = """
CREATE TABLE IF NOT EXISTS wallet(
    id INTEGER PRIMARY KEY CHECK(id=1), cash INTEGER NOT NULL CHECK(cash>=0),
    contributed INTEGER NOT NULL CHECK(contributed>=10000), realized INTEGER NOT NULL,
    nav_units TEXT NOT NULL, nav_peak TEXT NOT NULL, max_drawdown TEXT NOT NULL);
INSERT OR IGNORE INTO wallet VALUES(1,10000,10000,0,'10000','1','0');
CREATE TABLE IF NOT EXISTS funding(
    id TEXT PRIMARY KEY, cents INTEGER NOT NULL CHECK(cents>0), at_ms INTEGER NOT NULL);
CREATE TABLE IF NOT EXISTS sessions(
    id TEXT PRIMARY KEY, mints TEXT NOT NULL, strategy TEXT NOT NULL, started_ms INTEGER NOT NULL,
    state TEXT NOT NULL, ended_ms INTEGER);
CREATE TABLE IF NOT EXISTS missions(
    session TEXT PRIMARY KEY REFERENCES sessions(id), goal TEXT NOT NULL CHECK(goal IN ('observe','paper')),
    security TEXT NOT NULL, summary TEXT);
CREATE TABLE IF NOT EXISTS quote_observations(
    session TEXT NOT NULL REFERENCES sessions(id), slot INTEGER NOT NULL, observed_ms INTEGER NOT NULL,
    evidence TEXT NOT NULL, PRIMARY KEY(session,slot));
CREATE TABLE IF NOT EXISTS positions(
    mint TEXT PRIMARY KEY, pool TEXT NOT NULL, cost INTEGER NOT NULL CHECK(cost>0),
    quantity TEXT NOT NULL, entry_usd TEXT NOT NULL, opened_ms INTEGER NOT NULL,
    strategy TEXT NOT NULL, evidence TEXT NOT NULL);
CREATE TABLE IF NOT EXISTS fills(
    id INTEGER PRIMARY KEY, session TEXT NOT NULL REFERENCES sessions(id), mint TEXT NOT NULL,
    side TEXT NOT NULL, at_ms INTEGER NOT NULL, cash_delta INTEGER NOT NULL, pnl INTEGER,
    source_trade TEXT NOT NULL, evidence TEXT NOT NULL);
CREATE INDEX IF NOT EXISTS fills_by_mint ON fills(mint,side,id);
CREATE TABLE IF NOT EXISTS decisions(
    id INTEGER PRIMARY KEY, session TEXT NOT NULL REFERENCES sessions(id), mint TEXT NOT NULL,
    at_ms INTEGER NOT NULL, action TEXT NOT NULL, reason TEXT NOT NULL,
    strategy TEXT NOT NULL, version TEXT NOT NULL, evidence TEXT NOT NULL);
CREATE INDEX IF NOT EXISTS decisions_session ON decisions(session,id);
CREATE TABLE IF NOT EXISTS observations(
    session TEXT NOT NULL REFERENCES sessions(id), id TEXT NOT NULL, mint TEXT NOT NULL, pool TEXT NOT NULL,
    wallet TEXT NOT NULL, buy INTEGER NOT NULL, event_ms INTEGER NOT NULL, seen_ms INTEGER NOT NULL,
    tokens REAL NOT NULL, sol REAL NOT NULL, PRIMARY KEY(session,id));
CREATE INDEX IF NOT EXISTS observations_order ON observations(session,mint,seen_ms,id);
CREATE TABLE IF NOT EXISTS coverage(
    id INTEGER PRIMARY KEY, session TEXT NOT NULL REFERENCES sessions(id), at_ms INTEGER NOT NULL,
    kind TEXT NOT NULL, pool TEXT);
CREATE TABLE IF NOT EXISTS experiments(
    id TEXT PRIMARY KEY, session TEXT NOT NULL REFERENCES sessions(id),
    method TEXT NOT NULL, created_ms INTEGER NOT NULL, result TEXT NOT NULL);
CREATE TABLE IF NOT EXISTS experiment_cases(
    experiment TEXT NOT NULL REFERENCES experiments(id), phase TEXT NOT NULL, strategy TEXT NOT NULL,
    pool TEXT NOT NULL, entry_ms INTEGER NOT NULL, method TEXT NOT NULL, result TEXT NOT NULL,
    PRIMARY KEY(experiment,phase,strategy,pool,entry_ms));
"""


def encode(value):
    return json.dumps(value, sort_keys=True, separators=(",", ":"), allow_nan=False)


def decimal(value):
    return Decimal(str(value))


def cents(quantity, price):
    with localcontext() as ctx:
        ctx.prec = 50
        return int((decimal(quantity)*decimal(price)*(1-SLIPPAGE)*(1-FEE)*100)
                   .to_integral_value(rounding=ROUND_DOWN))


class Ledger:
    def __init__(self, path):
        self.path = path

    @contextmanager
    def transaction(self):
        self.path.parent.mkdir(mode=0o700, parents=True, exist_ok=True)
        fd = os.open(self.path, os.O_CREAT | os.O_NOFOLLOW | os.O_RDWR, 0o600)
        os.close(fd)
        db = sqlite3.connect(self.path, timeout=4, isolation_level=None)
        db.row_factory = sqlite3.Row
        try:
            db.execute("PRAGMA foreign_keys=ON")
            db.execute("PRAGMA journal_mode=WAL")
            db.executescript(SCHEMA)
            db.execute("BEGIN IMMEDIATE")
            yield db
            db.commit()
        except BaseException:
            db.rollback()
            raise
        finally:
            db.close()

    def recover(self, now):
        with self.transaction() as db:
            db.execute("UPDATE sessions SET state='RECOVERED',ended_ms=? WHERE ended_ms IS NULL", (now,))

    def start(self, mints, strategy, now, goal=None):
        session = str(uuid.uuid4())
        with self.transaction() as db:
            current = self.positions(db)
            if goal is not None and current:
                raise ValueError("MISSION_OPEN_POSITIONS")
            if current and (
                any(mint not in mints for mint in current)
                or any(row["strategy"] != strategy for row in current.values())
            ):
                raise ValueError("RECOVERED_SELECTION")
            if db.execute("SELECT 1 FROM sessions WHERE ended_ms IS NULL").fetchone():
                raise ValueError("SESSION_ACTIVE")
            db.execute("INSERT INTO sessions VALUES(?,?,?,?,?,NULL)",
                       (session, encode(mints), strategy, now, "STARTING"))
            if goal is not None:
                db.execute("INSERT INTO missions VALUES(?,?,?,NULL)",(session,goal,encode({"state":"UNKNOWN","reason":"PENDING"})))
        return session

    def finish(self, session, state, now):
        with self.transaction() as db:
            db.execute("UPDATE sessions SET state=?,ended_ms=? WHERE id=? AND ended_ms IS NULL", (state, now, session))

    def positions(self, db):
        return {r["mint"]: dict(r) for r in db.execute("SELECT * FROM positions")}

    def topup(self, operation, amount, now):
        with self.transaction() as db:
            existing = db.execute("SELECT cents FROM funding WHERE id=?", (operation,)).fetchone()
            if existing:
                if existing[0] != amount:
                    raise ValueError("FUNDING_CONFLICT")
                return
            if self.positions(db):
                raise ValueError("FUNDING_OPEN_POSITION")
            cash, funded, units = db.execute("SELECT cash,contributed,nav_units FROM wallet").fetchone()
            if type(amount) is not int or not 1 <= amount <= 100000 or funded+amount > MAX_CONTRIBUTIONS:
                raise ValueError("FUNDING_LIMIT")
            # A fully exhausted account starts a fresh NAV segment and preserves prior maximum drawdown.
            if cash:
                units = decimal(units) * (cash+amount) / cash
                db.execute("UPDATE wallet SET nav_units=? WHERE id=1", (str(units),))
            else:
                db.execute("UPDATE wallet SET nav_units=?,nav_peak='1' WHERE id=1", (str(amount),))
            db.execute("INSERT INTO funding VALUES(?,?,?)", (operation, amount, now))
            db.execute("UPDATE wallet SET cash=cash+?,contributed=contributed+? WHERE id=1", (amount, amount))

    def observe(self, db, session, trade):
        value = asdict(trade)
        return db.execute("""
            INSERT OR IGNORE INTO observations(session,id,mint,pool,wallet,buy,event_ms,seen_ms,tokens,sol)
            VALUES(:session,:id,:mint,:pool,:wallet,:buy,:event_ms,:seen_ms,:tokens,:sol)
        """, dict(value, session=session)).rowcount == 1

    def journal(self, db, session, mint, now, action, reason, strategy, evidence):
        db.execute("INSERT INTO decisions(session,mint,at_ms,action,reason,strategy,version,evidence) VALUES(?,?,?,?,?,?,?,?)",
                   (session, mint, now, action, reason, strategy, VERSION, encode(evidence)))

    def fill(self, db, session, trade, side, strategy, now, usd, evidence, budget=ORDER_CENTS):
        position = db.execute("SELECT * FROM positions WHERE mint=?", (trade.mint,)).fetchone()
        price = decimal(usd)
        with localcontext() as ctx:
            ctx.prec = 50
            if side == "BUY":
                if position or not 0 < budget <= ORDER_CENTS:
                    return False
                # Cost is fully debited and includes both adverse assumptions.
                quantity = decimal(budget)/100/(price*(1+SLIPPAGE)*(1+FEE))
                updated = db.execute("UPDATE wallet SET cash=cash-? WHERE id=1 AND cash>=?", (budget, budget))
                if not updated.rowcount:
                    return False
                delta, pnl = -budget, None
                db.execute("INSERT INTO positions VALUES(?,?,?,?,?,?,?,?)",
                           (trade.mint, trade.pool, budget, str(quantity), str(price), now, strategy, encode(evidence)))
            else:
                if not position or position["pool"] != trade.pool or position["strategy"] != strategy:
                    return False
                delta = cents(position["quantity"], price)
                pnl = delta-position["cost"]
                db.execute("UPDATE wallet SET cash=cash+?,realized=realized+? WHERE id=1", (delta, pnl))
                db.execute("DELETE FROM positions WHERE mint=?", (trade.mint,))
        db.execute("INSERT INTO fills(session,mint,side,at_ms,cash_delta,pnl,source_trade,evidence) VALUES(?,?,?,?,?,?,?,?)",
                   (session, trade.mint, side, now, delta, pnl, trade.id, encode(evidence)))
        return True

    def marked_wallet(self, db, positions, marks, *, record=True):
        wallet = dict(db.execute("SELECT cash,contributed,realized,nav_units,nav_peak,max_drawdown FROM wallet").fetchone())
        values = [cents(position["quantity"], marks[mint]) for mint, position in positions.items() if mint in marks]
        equity = wallet["cash"]+sum(values) if len(values) == len(positions) else None
        index = None
        if equity is not None:
            index = decimal(equity)/decimal(wallet["nav_units"])
            peak = max(index, decimal(wallet["nav_peak"]))
            drawdown = max(1-index/peak, decimal(wallet["max_drawdown"]))
            if record:
                db.execute("UPDATE wallet SET nav_peak=?,max_drawdown=? WHERE id=1", (str(peak), str(drawdown)))
            wallet["max_drawdown"] = str(drawdown)
        return dict(cash_cents=wallet["cash"], contributed_cents=wallet["contributed"],
                    realized_cents=wallet["realized"], equity_cents=equity,
                    pnl_cents=equity-wallet["contributed"] if equity is not None else None,
                    index=float(index) if index is not None else None, drawdown=float(wallet["max_drawdown"]))

    def snapshot(self, db, marks):
        positions = self.positions(db)
        wallet = self.marked_wallet(db, positions, marks, record=False)
        recent = [dict(r) for r in db.execute(
            "SELECT mint,at_ms,action,reason,strategy,version FROM decisions ORDER BY id DESC LIMIT 12")]
        fills = [dict(r) for r in db.execute(
            "SELECT mint,side,at_ms,cash_delta,pnl FROM fills ORDER BY id DESC LIMIT 12")]
        session = db.execute("SELECT id,mints,strategy,state FROM sessions WHERE state!='ARCHIVE' ORDER BY rowid DESC LIMIT 1").fetchone()
        latest = dict(session) if session else None
        if latest:
            latest["mints"] = json.loads(latest["mints"])
        return dict(wallet=wallet, positions=[{k: v for k, v in p.items() if k != "evidence"}
                                              for p in positions.values()],
                    decisions=recent, fills=fills, last_session=latest)
