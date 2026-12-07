"""Independent, bounded read-only Shrine observer. Never imports the paper ledger."""
import json
import os
import selectors
import shutil
import sqlite3
import subprocess
import threading
import time
from pathlib import Path
from dataclasses import asdict
from collections import deque
from nexus_gmgn import valid_mint
from nexus_supervisor import job_gate
from .market import FRAMES, Trade, shrine_trade, candles, evidence, trade_order, positive
from .providers import verify_pool

STREAM=Path(__file__).parent/"shrine"/"stream.cjs"
DB=Path.home()/"nexus-builder/market-data/shrine-live.sqlite3"
MAX_ROWS=100000
MAX_SESSION=900
MAX_BATCH=2000
WINDOW_MS=30*60*1000

def ms():
    return time.time_ns()//1000000

class ShrineLive:
    def __init__(self,gmgn,guardian,path=DB,enabled=None,verify=verify_pool):
        self.gmgn,self.guardian,self.path,self.verify=gmgn,guardian,Path(path),verify
        self.enabled=os.environ.get("NEXUS_SHRINE_LIVE_ENABLED")=="1" if enabled is None else enabled
        self.lock=threading.RLock()
        self.stop=threading.Event()
        self.worker=None
        self.state="STOPPED"
        self.failure=None
        self.mints=[]
        self.pools={}
        self.connected={}
        self.history={}
        self.loaded={}
        self.expires=0
        self.accepted=0
        self.rejected=0
    def allowed(self):
        with self.guardian.lock:
            return self.guardian.path is not None and not self.guardian.paused and not self.guardian.failed
    def active(self):
        return self.worker is not None and self.worker.is_alive()
    def running(self):
        return not self.stop.is_set() and time.monotonic()<self.expires and self.allowed() and job_gate()
    def db(self):
        self.path.parent.mkdir(mode=0o700,parents=True,exist_ok=True)
        if self.path.parent.is_symlink() or self.path.is_symlink():
            raise OSError("INVALID_STORAGE")
        fd=os.open(self.path,os.O_CREAT|os.O_NOFOLLOW|os.O_RDWR,0o600)
        os.close(fd)
        db=sqlite3.connect(self.path,timeout=2)
        db.execute("PRAGMA journal_mode=WAL")
        db.execute("CREATE TABLE IF NOT EXISTS prints(id TEXT PRIMARY KEY,mint TEXT NOT NULL,pool TEXT NOT NULL,event_ms INTEGER NOT NULL,seen_ms INTEGER NOT NULL,trade TEXT NOT NULL)")
        db.execute("CREATE INDEX IF NOT EXISTS prints_mint_time ON prints(mint,event_ms)")
        return db
    def record(self,db,batch):
        added=[]
        with db:
            for t in batch:
                cur=db.execute("INSERT OR IGNORE INTO prints VALUES(?,?,?,?,?,?)",(t.id,t.mint,t.pool,t.event_ms,t.seen_ms,json.dumps(asdict(t),allow_nan=False)))
                if cur.rowcount: added.append(t)
            db.execute("DELETE FROM prints WHERE event_ms < ?",(ms()-WINDOW_MS,))
            db.execute("DELETE FROM prints WHERE rowid IN (SELECT rowid FROM prints ORDER BY rowid DESC LIMIT -1 OFFSET ?)",(MAX_ROWS,))
        return added
    def restore(self,db,pool,mint):
        now=ms()
        stored=db.execute("SELECT id,event_ms,seen_ms,trade FROM prints WHERE mint=? AND pool=? AND event_ms BETWEEN ? AND ? ORDER BY event_ms DESC,seen_ms DESC,id DESC LIMIT 24000",(mint,pool,now-WINDOW_MS,now)).fetchall()
        rows=[]
        for ident,event_ms,seen_ms,raw in reversed(stored):
            t=Trade(**json.loads(raw))
            if (t.id,t.event_ms,t.seen_ms,t.mint,t.pool)!=(ident,event_ms,seen_ms,mint,pool) or not valid_mint(t.wallet) or type(t.buy) is not bool or not 0<t.event_ms<=t.seen_ms<=now:
                raise ValueError("SHRINE_STORAGE_SCHEMA")
            positive(t.tokens);positive(t.sol)
            rows.append(t)
        return rows
    def handle(self,action,body):
        if not isinstance(body,dict):
            raise ValueError("SHRINE_INVALID")
        if action=="status":
            if set(body)-{"mint","frame"} or ("mint" in body and not valid_mint(body["mint"])) or type(body.get("frame",1)) is not int or body.get("frame",1) not in FRAMES:
                raise ValueError("SHRINE_INVALID")
            with self.lock:
                return 200,self.snapshot(body.get("mint"),body.get("frame",1))
        if action=="stop":
            if body!={}:raise ValueError("SHRINE_INVALID")
            self.stop.set()
            with self.lock:
                self.connected.clear()
                return 200,self.snapshot()
        if action!="start" or set(body)!={"mints","approved"} or body["approved"] is not True:
            raise ValueError("SHRINE_APPROVAL_REQUIRED")
        mints=body["mints"]
        if not isinstance(mints,list) or not 1<=len(mints)<=2 or not all(isinstance(m,str) and valid_mint(m) for m in mints) or len(set(mints))!=len(mints):
            raise ValueError("SHRINE_INVALID_MINTS")
        with self.lock:
            if not self.enabled or not self.allowed() or not job_gate():return 409,{"error":"SHRINE_DISABLED_OR_DENIED"}
            if self.active():return 409,{"error":"SHRINE_ALREADY_ACTIVE"}
            if not shutil.which("node") or not (STREAM.parent/"node_modules/socket.io-client/package.json").is_file():return 503,{"error":"SHRINE_DEPENDENCY"}
            self.stop.clear()
            self.mints=list(mints)
            self.pools={}
            self.connected={}
            self.history={m:deque(maxlen=24000) for m in mints}
            self.loaded={}
            self.accepted=self.rejected=0
            self.failure=None
            self.state="DISCOVERING"
            self.expires=time.monotonic()+MAX_SESSION
            self.worker=threading.Thread(target=self.run,args=(list(mints),),daemon=True,name="shrine-live")
            self.worker.start()
            return 200,self.snapshot()
    def snapshot(self,mint=None,frame=1):
        now=ms()
        monitors=[]
        for m in self.mints:
            if mint is not None and m!=mint:continue
            rows=list(self.history.get(m,()))
            latest=max(rows,key=trade_order,default=None)
            joined=self.connected.get(m)
            fresh=bool(self.active() and not self.stop.is_set() and joined and latest and latest.seen_ms>=joined and 0<=now-latest.event_ms<=5000)
            monitors.append({"mint":m,"pool":self.pools.get(m),"connected":bool(joined and self.active() and not self.stop.is_set()),
                             "fresh":fresh,"last_event_ms":latest.event_ms if latest else None,
                             "price_age_ms":max(0,now-latest.event_ms) if latest else None,
                             "restored_trades":self.loaded.get(m,0),
                             "price_sol":latest.price if latest else None,"chart":candles(rows,now,frame),
                             "evidence":evidence(rows,now)})
        return {"source":"SHRINE_LIVE","enabled":self.enabled,"active":self.active(),"stream_state":self.state,
                "failure":self.failure,"snapshot_ms":now,"mints":list(self.mints),"monitors":monitors,
                "price_currency":"SOL","accepted":self.accepted,"rejected":self.rejected,
                "remaining_seconds":max(0,int(self.expires-time.monotonic())) if self.active() else 0,
                "read_only":True,"coverage":"OBSERVED_ONLY_GAPS_POSSIBLE","retention_minutes":30}
    def discover(self,mints):
        pools={}
        for mint in mints:
            for attempt in range(8):
                if not self.running():return {}
                code,row=self.gmgn.query({"action":"info","address":mint,"approved":True})
                if code==200:break
                if row.get("error") not in {"BRIDGE_BUSY","GMGN_BUSY","GMGN_LOCAL_INTERVAL"}:raise ValueError("GMGN_DISCOVERY")
                self.stop.wait(2)
            else:raise ValueError("GMGN_DISCOVERY_BUSY")
            token=row.get("token") or {}
            if row.get("address")!=mint or row.get("identity_verified") is not True or token.get("platform") not in {"Pump.fun","pool_pump_amm"}:
                raise ValueError("GMGN_IDENTITY")
            pool=token.get("pool_address")
            # Deliberately only token-first WSOL pools; do not relabel other quotes SOL.
            self.verify(mint,pool)
            if pool in pools:raise ValueError("POOL_DUPLICATE")
            pools[pool]=mint
        return pools
    def run(self,mints):
        db=None
        proc=None
        try:
            pools=self.discover(mints)
            if not pools or not self.running():return
            db=self.db()
            restored={mint:self.restore(db,pool,mint) for pool,mint in pools.items()}
            with self.lock:
                self.pools={mint:pool for pool,mint in pools.items()}
                for mint,rows in restored.items():
                    self.history[mint].extend(rows)
                    self.loaded[mint]=len(rows)
                self.state="CONNECTING"
            env={k:os.environ[k] for k in ("PATH","PREFIX","TMPDIR","LD_LIBRARY_PATH") if k in os.environ}
            env["NEXUS_SHRINE_OBSERVER"]="1"
            proc=subprocess.Popen([shutil.which("node"),str(STREAM),*pools],stdin=subprocess.PIPE,stdout=subprocess.PIPE,stderr=subprocess.DEVNULL,env=env)
            with selectors.DefaultSelector() as sel:
                sel.register(proc.stdout,selectors.EVENT_READ)
                buffer=b""
                while self.running():
                    if not sel.select(.25):continue
                    data=os.read(proc.stdout.fileno(),16384)
                    if not data:raise ValueError("STREAM_ENDED")
                    lines=(buffer+data).split(b"\n")
                    buffer=lines.pop()
                    if len(buffer)>2048 or len(lines)>MAX_BATCH:raise ValueError("STREAM_FRAME")
                    batch=[]
                    for line in lines:
                        if len(line)>2048:raise ValueError("STREAM_FRAME")
                        row=json.loads(line)
                        kind=row.get("kind")
                        now=ms()
                        with self.lock:
                            if kind in {"CONNECT","DISCONNECT","CONNECT_ERROR"}:
                                self.connected.clear()
                                self.state="CONNECTING" if kind=="CONNECT" else kind
                                reason=row.get("reason")
                                self.failure=None if kind=="CONNECT" else (reason if reason in {"CONNECT_TIMEOUT","WEBSOCKET_ERROR","CONNECT_ERROR"} else kind)
                            elif kind=="SUB_ACK" and row.get("pool") in pools:
                                mint=pools[row["pool"]]
                                if row.get("ok") is True:
                                    self.connected[mint]=now
                                    self.state="STREAMING" if len(self.connected)==len(pools) else "PARTIAL"
                                    self.failure=None if self.state=="STREAMING" else self.failure
                                else:
                                    self.connected.pop(mint,None)
                                    self.state="PARTIAL" if self.connected else "SUBSCRIPTION_REJECTED"
                                    self.failure="SUBSCRIPTION_REJECTED"
                            elif kind=="TRADE" and pools.get(row.get("pool")) in self.connected:
                                try:batch.append(shrine_trade(row,pools,now))
                                except ValueError:self.rejected+=1
                    if batch and self.running():
                        added=self.record(db,batch)
                        with self.lock:
                            for t in added:self.history[t.mint].append(t)
                            self.accepted+=len(added)
            with self.lock:
                self.state="STOPPED" if self.stop.is_set() else "EXPIRED_OR_DENIED"
        except (OSError,ValueError,TypeError,KeyError,RuntimeError,sqlite3.Error,subprocess.SubprocessError) as exc:
            with self.lock:
                code=str(exc)
                self.failure=code if len(code)<=64 and code.isascii() and code.replace("_","").isalnum() else type(exc).__name__
                self.state="DATA_UNAVAILABLE"
            print("SHRINE_LIVE_FAILURE",self.failure,flush=True)
        finally:
            if proc is not None:
                try:proc.stdin.close()
                except OSError:pass
                try:proc.wait(timeout=2)
                except subprocess.TimeoutExpired:proc.kill();proc.wait()
                proc.stdout.close()
            if db is not None:db.close()
            with self.lock:
                self.connected.clear()
                if self.state in {"DISCOVERING","CONNECTING","STREAMING","PARTIAL","CONNECT_ERROR","DISCONNECT","SUBSCRIPTION_REJECTED"}:
                    self.state="STOPPED" if self.stop.is_set() else "EXPIRED_OR_DENIED"
    def shutdown(self):
        self.stop.set()
        if self.worker is not None:self.worker.join(timeout=25)
