"""Nexus Paper v1: manual, quote-driven USD simulation. Never executes swaps."""
import contextlib
import os
import sqlite3
import threading
import time
import uuid
from decimal import Decimal, InvalidOperation, localcontext, ROUND_DOWN
from pathlib import Path
from nexus_gmgn import valid_mint

INITIAL=100_000_000  # USD micro-units
SCALE=Decimal(1_000_000)
MAX_BALANCE=10**15
MAX_OPEN=5
MAX_TRADES=1000
MAX_AGE=30_000  # stale-mark warning, not fill permission
MAX_FILL_AGE=2_000
MAX_QUOTE_LATENCY=5_000  # conservative lab threshold; not measured provider SLA
MAX_EXECUTION_MS=5_000  # local request-to-fill-decision ceiling; excludes SQLite commit/HTTP return
DEFAULT_DB=Path.home()/"nexus-builder"/"paper-data"/"paper-v1.sqlite3"

class PaperError(ValueError):
    def __init__(self,code):
        super().__init__(code);self.code=code

def dec(v,low,high):
    if not isinstance(v,str) or not 1<=len(v)<=40:raise PaperError("PAPER_INVALID")
    try:d=Decimal(v)
    except InvalidOperation:raise PaperError("PAPER_INVALID") from None
    if not d.is_finite() or not Decimal(low)<=d<=Decimal(high):raise PaperError("PAPER_INVALID")
    return d

def micros(value):
    with localcontext() as c:
        c.prec=80
        n=int((value*SCALE).to_integral_value(rounding=ROUND_DOWN))
    if not 0<=n<=MAX_BALANCE:raise PaperError("PAPER_VALUE_LIMIT")
    return n

def valid_id(value):
    try:return isinstance(value,str) and len(value)==36 and str(uuid.UUID(value))==value
    except (ValueError,TypeError):return False

def buy_fill(budget,price,fee,slip):
    with localcontext() as c:
        c.prec=60;c.rounding=ROUND_DOWN
        fill=price*(1+slip/100)
        quantity=(Decimal(budget)/SCALE)*(1-fee/100)/fill
        if quantity<=0:raise PaperError("PAPER_INVALID")
        return str(fill),str(quantity)

def sell_fill(quantity,price,fee,slip):
    with localcontext() as c:
        c.prec=80;c.rounding=ROUND_DOWN
        fill=price*(1-slip/100)
        return str(fill),micros(Decimal(quantity)*fill*(1-fee/100))

class PaperEngine:
    def __init__(self,gmgn,guardian,path=DEFAULT_DB,clock=None,monotonic=None):
        self.gmgn=gmgn;self.guardian=guardian;self.path=Path(path)
        self.clock=clock or (lambda:int(time.time()*1000));self.monotonic=monotonic or time.monotonic;self.lock=threading.Lock()

    @contextlib.contextmanager
    def connection(self):
        parent=self.path.parent
        parent.mkdir(mode=0o700,parents=True,exist_ok=True)
        if parent.is_symlink() or self.path.is_symlink() or not parent.is_dir():raise PaperError("PAPER_STORAGE")
        if parent.stat().st_mode&0o077:raise PaperError("PAPER_STORAGE")
        if not self.path.exists():
            try:
                fd=os.open(self.path,os.O_CREAT|os.O_EXCL|os.O_WRONLY|os.O_NOFOLLOW,0o600);os.close(fd)
            except FileExistsError:pass
        if self.path.is_symlink() or not self.path.is_file() or self.path.stat().st_mode&0o077:raise PaperError("PAPER_STORAGE")
        db=sqlite3.connect(str(self.path),timeout=3,isolation_level=None)
        db.row_factory=sqlite3.Row
        try:
            db.execute("PRAGMA journal_mode=DELETE")
            db.execute("PRAGMA synchronous=FULL")
            db.execute("BEGIN IMMEDIATE")
            db.execute("CREATE TABLE IF NOT EXISTS wallet (id INTEGER PRIMARY KEY CHECK(id=1), cash INTEGER NOT NULL CHECK(cash>=0))")
            db.execute("CREATE TABLE IF NOT EXISTS trades (id TEXT PRIMARY KEY, mint TEXT NOT NULL, budget INTEGER NOT NULL, fee TEXT NOT NULL, slip TEXT NOT NULL, qty TEXT NOT NULL, entry TEXT NOT NULL, entry_quote TEXT NOT NULL, opened INTEGER NOT NULL, entry_at INTEGER NOT NULL, entry_cached INTEGER NOT NULL, mark TEXT NOT NULL, mark_at INTEGER NOT NULL, mark_cached INTEGER NOT NULL, exit TEXT, exit_quote TEXT, closed INTEGER, exit_at INTEGER, exit_cached INTEGER, proceeds INTEGER)")
            # Add nullable provenance to existing ledgers without rewriting historical fills.
            columns={r[1] for r in db.execute("PRAGMA table_info(trades)")}
            for column in ("entry_latency_ms","mark_latency_ms","exit_latency_ms",
                           "entry_total_ms","exit_total_ms","entry_retrieval_age_ms","exit_retrieval_age_ms"):
                if column not in columns:db.execute("ALTER TABLE trades ADD COLUMN "+column+" INTEGER")
            db.execute("CREATE UNIQUE INDEX IF NOT EXISTS one_open_mint ON trades(mint) WHERE closed IS NULL")
            db.execute("INSERT OR IGNORE INTO wallet(id,cash) VALUES(1,?)",(INITIAL,))
            yield db
            db.commit()
        except BaseException:
            db.rollback();raise
        finally:db.close()

    def permitted(self):
        if self.guardian.paused or self.guardian.failed or self.guardian.path is None:
            raise PaperError("GUARDIAN_PAUSED")

    def snapshot(self,db):
        now=self.clock()
        cash=db.execute("SELECT cash FROM wallet WHERE id=1").fetchone()[0]
        open_rows=[];total=0;fresh=True
        def with_cost(row):
            r=dict(row)
            with localcontext() as c:
                c.prec=60
                r["effective_entry"]=str(Decimal(r["budget"])/SCALE/Decimal(r["qty"]))
            return r
        for row in db.execute("SELECT * FROM trades WHERE closed IS NULL ORDER BY opened DESC"):
            r=with_cost(row)
            _,value=sell_fill(r["qty"],Decimal(r["mark"]),Decimal(r["fee"]),Decimal(r["slip"]))
            r.update(mark_value=value,unrealized=value-r["budget"],fresh=0<=now-r["mark_at"]<=MAX_AGE)
            total+=value;fresh=fresh and r["fresh"];open_rows.append(r)
        count,realized,wins=db.execute("SELECT COUNT(*),COALESCE(SUM(proceeds-budget),0),COALESCE(SUM(CASE WHEN proceeds>budget THEN 1 ELSE 0 END),0) FROM trades WHERE closed IS NOT NULL").fetchone()
        closed=[with_cost(r) for r in db.execute("SELECT * FROM trades WHERE closed IS NOT NULL ORDER BY closed DESC LIMIT 20")]
        return dict(mode="PAPER_ONLY",initial=INITIAL,cash=cash,marked_equity=cash+total,
                    equity_fresh=fresh,realized=realized,unrealized=sum(r["unrealized"] for r in open_rows),
                    closed_count=count,wins=wins,positions=open_rows,recent_closed=closed,max_open=MAX_OPEN,
                    now_ms=now,unit="USD_MICRO",source="GMGN_RETRIEVAL_TIME_ONLY",
                    source_price_age_ms=None,fill_model="REFERENCE_FIXED_SLIPPAGE_ESTIMATE")

    def quote(self,mint,*,fresh):
        requested_at=self.clock()
        code,r=self.gmgn.query({"action":"info","address":mint,"approved":True},fresh=fresh)
        if code!=200:return code,r
        if r.get("source")!="GMGN" or r.get("action")!="info" or r.get("address")!=mint:
            raise PaperError("PAPER_QUOTE_IDENTITY")
        m=r.get("metrics")
        if not isinstance(m,dict) or r.get("identity_verified") is not True:raise PaperError("PAPER_QUOTE_IDENTITY")
        stamp=r.get("retrieved_ms")
        limit=MAX_FILL_AGE if fresh else MAX_AGE
        if type(stamp) is not int or not 0<=self.clock()-stamp<=limit:raise PaperError("PAPER_STALE")
        if fresh and r.get("cached") is not False:raise PaperError("PAPER_CACHED_QUOTE")
        if fresh and stamp<requested_at:raise PaperError("PAPER_STALE")
        latency=r.get("elapsed_ms")
        if type(latency) is not int or latency<0:latency=None
        if fresh and (latency is None or latency>MAX_QUOTE_LATENCY):raise PaperError("PAPER_QUOTE_SLOW")
        if type(m.get("price")) not in (int,float):raise PaperError("PAPER_PRICE")
        try:price=dec(str(m["price"]),"1e-18","1e12")
        except PaperError:raise PaperError("PAPER_PRICE") from None
        return 200,(price,stamp,int(r.get("cached") is True),latency)

    def handle(self,action,request):
        if not isinstance(request,dict):raise PaperError("PAPER_INVALID")
        if action=="status":
            if request!={}:raise PaperError("PAPER_INVALID")
        elif action=="open":
            if set(request)!={"id","mint","budget","fee","slippage","approved"} or request["approved"] is not True or not valid_id(request["id"]) or not valid_mint(request["mint"]):raise PaperError("PAPER_INVALID")
            requested=dec(request["budget"],"0.01","1000000")
            budget=micros(requested)
            if Decimal(budget)/SCALE!=requested:raise PaperError("PAPER_INVALID")
            fee=dec(request["fee"],"0","10");slip=dec(request["slippage"],"0","20")
        elif action in ("close","mark"):
            if set(request)!={"id","approved"} or request["approved"] is not True or not valid_id(request["id"]):raise PaperError("PAPER_INVALID")
        else:raise PaperError("PAPER_INVALID")
        if not self.lock.acquire(False):return 409,{"error":"PAPER_BUSY"}
        started=self.monotonic()
        try:
            if action=="status":
                with self.connection() as db:return 200,self.snapshot(db)
            with self.guardian.lock:self.permitted()
            with self.connection() as db:
                row=db.execute("SELECT * FROM trades WHERE id=?",(request["id"],)).fetchone()
                if action=="open":
                    mint=request["mint"]
                    if row is not None:
                        if row["mint"]!=mint or row["budget"]!=budget or Decimal(row["fee"])!=fee or Decimal(row["slip"])!=slip:raise PaperError("PAPER_ID_CONFLICT")
                        return 200,self.snapshot(db)
                    self.check_entry(db,mint,budget)
                else:
                    if row is None:raise PaperError("PAPER_NOT_FOUND")
                    if row["closed"] is not None:
                        if action=="close":return 200,self.snapshot(db)
                        raise PaperError("PAPER_NOT_FOUND")
                    mint=row["mint"]
            # No SQLite transaction or Guardian lock across provider I/O.
            fresh=action in ("open","close")
            code,q=self.quote(mint,fresh=fresh)
            if code!=200:return code,q
            price,stamp,cached,latency=q
            with self.guardian.lock:
                self.permitted()
                with self.connection() as db:
                    now=self.clock()
                    if not 0<=now-stamp<=(MAX_FILL_AGE if fresh else MAX_AGE):raise PaperError("PAPER_STALE")
                    row=db.execute("SELECT * FROM trades WHERE id=?",(request["id"],)).fetchone()
                    def fill_diagnostics():
                        age=self.clock()-stamp
                        elapsed=int((self.monotonic()-started)*1000)
                        if not 0<=age<=MAX_FILL_AGE:raise PaperError("PAPER_STALE")
                        if not 0<=elapsed<=MAX_EXECUTION_MS:raise PaperError("PAPER_EXECUTION_SLOW")
                        return elapsed,age
                    if action=="open":
                        if row is not None:
                            if row["mint"]!=mint or row["budget"]!=budget or Decimal(row["fee"])!=fee or Decimal(row["slip"])!=slip:raise PaperError("PAPER_ID_CONFLICT")
                            return 200,self.snapshot(db)
                        self.check_entry(db,mint,budget)
                        entry,qty=buy_fill(budget,price,fee,slip)
                        elapsed,age=fill_diagnostics()
                        db.execute("UPDATE wallet SET cash=cash-? WHERE id=1",(budget,))
                        db.execute("INSERT INTO trades(id,mint,budget,fee,slip,qty,entry,entry_quote,opened,entry_at,entry_cached,mark,mark_at,mark_cached,entry_latency_ms,mark_latency_ms,entry_total_ms,entry_retrieval_age_ms) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
                            (request["id"],mint,budget,str(fee),str(slip),qty,entry,str(price),now,stamp,cached,str(price),stamp,cached,latency,latency,elapsed,age))
                    else:
                        if row is None:raise PaperError("PAPER_NOT_FOUND")
                        if row["closed"] is not None:
                            if action=="close":return 200,self.snapshot(db)
                            raise PaperError("PAPER_NOT_FOUND")
                        if row["mint"]!=mint or stamp<row["mark_at"]:raise PaperError("PAPER_STALE")
                        if action=="mark":
                            db.execute("UPDATE trades SET mark=?,mark_at=?,mark_cached=?,mark_latency_ms=? WHERE id=?",(str(price),stamp,cached,latency,row["id"]))
                        else:
                            fill,proceeds=sell_fill(row["qty"],price,Decimal(row["fee"]),Decimal(row["slip"]))
                            cash=db.execute("SELECT cash FROM wallet WHERE id=1").fetchone()[0]
                            if cash+proceeds>MAX_BALANCE:raise PaperError("PAPER_VALUE_LIMIT")
                            elapsed,age=fill_diagnostics()
                            db.execute("UPDATE trades SET exit=?,exit_quote=?,closed=?,exit_at=?,exit_cached=?,proceeds=?,mark=?,mark_at=?,mark_cached=?,exit_latency_ms=?,mark_latency_ms=?,exit_total_ms=?,exit_retrieval_age_ms=? WHERE id=?",
                                (fill,str(price),now,stamp,cached,proceeds,str(price),stamp,cached,latency,latency,elapsed,age,row["id"]))
                            db.execute("UPDATE wallet SET cash=cash+? WHERE id=1",(proceeds,))
                    return 200,self.snapshot(db)
        except PaperError as e:return 409,{"error":e.code}
        except (OSError,sqlite3.Error,InvalidOperation):return 503,{"error":"PAPER_STORAGE"}
        finally:self.lock.release()

    def check_entry(self,db,mint,budget):
        if db.execute("SELECT 1 FROM trades WHERE mint=? AND closed IS NULL",(mint,)).fetchone():raise PaperError("PAPER_DUPLICATE")
        if db.execute("SELECT COUNT(*) FROM trades WHERE closed IS NULL").fetchone()[0]>=MAX_OPEN:raise PaperError("PAPER_POSITION_LIMIT")
        if db.execute("SELECT COUNT(*) FROM trades").fetchone()[0]>=MAX_TRADES:raise PaperError("PAPER_HISTORY_LIMIT")
        if db.execute("SELECT cash FROM wallet WHERE id=1").fetchone()[0]<budget:raise PaperError("PAPER_CASH")
