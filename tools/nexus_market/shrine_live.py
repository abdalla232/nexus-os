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
from nexus_guardian import SHRINE_RULE
from .market import FRAMES, Trade, shrine_trade, candles, evidence, trade_order, positive
from .providers import inspect_pool, WSOL
from .shrine_chart import history_bars, native_chart

STREAM=Path(__file__).parent/"shrine"/"stream.cjs"
DB=Path.home()/"nexus-builder/market-data/shrine-live.sqlite3"
MAX_ROWS=100000
MAX_SESSION=900
MAX_BATCH=2000
WINDOW_MS=30*60*1000

def ms():
    return time.time_ns()//1000000

class ShrineLive:
    def __init__(self,gmgn,guardian,path=DB,enabled=None,verify=inspect_pool):
        self.gmgn,self.guardian,self.path,self.verify=gmgn,guardian,Path(path),verify
        self.enabled=os.environ.get("NEXUS_SHRINE_LIVE_ENABLED")=="1" if enabled is None else enabled
        self.lock=threading.RLock()
        self.control_lock=threading.RLock()
        self.agent_owned=False
        self.stop=threading.Event()
        self.worker=None
        self.state="STOPPED"
        self.failure=None
        self.mints=[]
        self.pools={}
        self.quote_mints={}
        self.seed={}
        self.history_status={}
        self.last_history_request=None
        self.connected={}
        self.history={}
        self.loaded={}
        self.expires=0
        self.accepted=0
        self.rejected=0
    def allowed(self):
        with self.guardian.lock:
            return self.guardian.path is not None and not self.guardian.paused and not self.guardian.failed and (not self.agent_owned or self.guardian.allowed.get(SHRINE_RULE) is True)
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
        if action=="status":
            return self._handle(action,body)
        if not self.control_lock.acquire(False):
            return 409,{"error":"SHRINE_CONTROL_BUSY"}
        try:return self._handle(action,body)
        finally:self.control_lock.release()

    def control_allowed(self):
        with self.guardian.lock:
            return (self.guardian.path is not None and not self.guardian.paused
                    and not self.guardian.failed and self.guardian.allowed.get(SHRINE_RULE) is True)

    def agent_control(self,action,mints,cancel,deadline):
        """Trusted chat-only entry point. Caller holds GMGN's shared bridge lock.
        Resolve and verify BEFORE spawning a worker; worker never borrows that lock.
        """
        if action not in {"start","switch","stop"}:
            raise ValueError("SHRINE_INVALID_CONTROL")
        if action!="stop" and not self.valid_mints(mints):
            raise ValueError("SHRINE_INVALID_MINTS")
        if action=="stop" and mints is not None:
            raise ValueError("SHRINE_INVALID_CONTROL")
        def permitted():
            return not cancel.is_set() and time.monotonic()<deadline and self.control_allowed() and job_gate()
        if not permitted() or not self.guardian.authorize_shrine_control(action):
            return 403,{"error":"SHRINE_CONTROL_PERMISSION_REQUIRED"}
        if not self.control_lock.acquire(False):
            return 409,{"error":"SHRINE_CONTROL_BUSY"}
        try:
            if not permitted():return 403,{"error":"SHRINE_CONTROL_DENIED"}
            if action=="stop":
                code,_=self._handle("stop",{})
                worker=self.worker
                if worker is not None:worker.join(timeout=max(0,min(4,deadline-time.monotonic())))
                with self.lock:
                    return code,dict(self.snapshot(),stop_requested=True)
            if not self.enabled:return 409,{"error":"SHRINE_DISABLED_OR_DENIED"}
            if not shutil.which("node") or not (STREAM.parent/"node_modules/socket.io-client/package.json").is_file():
                return 503,{"error":"SHRINE_DEPENDENCY"}
            with self.lock:
                if self.active() and not self.stop.is_set() and self.mints==mints:
                    return 200,dict(self.snapshot(),already_observing=True)
                if self.active() and action=="start":
                    return 409,{"error":"SHRINE_ALREADY_ACTIVE","mints":list(self.mints)}
            # Use the caller's held bridge lock only on this synchronous path.
            pools={};quotes={}
            for mint in mints:
                for attempt in range(3):
                    if not permitted():return 403,{"error":"SHRINE_CONTROL_DENIED"}
                    code,row=self.gmgn.query({"action":"info","address":mint,"approved":True},_shared_held=True)
                    if code==200:break
                    delay=row.get("retry_seconds",1)
                    if row.get("error") not in {"GMGN_BUSY","GMGN_LOCAL_INTERVAL"} or attempt==2:
                        return code,{"error":row.get("error","GMGN_DISCOVERY")}
                    if type(delay) is not int or not 1<=delay<=3 or time.monotonic()+delay+0.1>=deadline:
                        return code,{"error":"GMGN_DISCOVERY_BUSY"}
                    if cancel.wait(delay+0.05):return 409,{"error":"CANCELLED_OR_TIMEOUT"}
                if not permitted():return 403,{"error":"SHRINE_CONTROL_DENIED"}
                pool,quote=self.verified_identity(mint,row)
                if pool in pools:raise ValueError("POOL_DUPLICATE")
                pools[pool]=mint;quotes[mint]=quote
            if not permitted():return 403,{"error":"SHRINE_CONTROL_DENIED"}
            if self.active():
                self._handle("stop",{})
                self.worker.join(timeout=max(0,min(4,deadline-time.monotonic())))
                if self.active():return 409,{"error":"SHRINE_STOP_PENDING"}
            if not permitted():return 403,{"error":"SHRINE_CONTROL_DENIED"}
            return self._handle("start",{"mints":mints,"approved":True},
                                prepared=(pools,quotes),agent=True)
        except (ValueError,OSError,RuntimeError,TypeError,KeyError) as exc:
            code=str(exc)
            return 503,{"error":code if len(code)<=64 and code.isascii() and code.replace("_","").isalnum() else "SHRINE_CONTROL_FAILED"}
        finally:self.control_lock.release()

    @staticmethod
    def valid_mints(mints):
        return isinstance(mints,list) and 1<=len(mints)<=2 and all(isinstance(m,str) and valid_mint(m) for m in mints) and len(set(mints))==len(mints)

    def _handle(self,action,body,*,prepared=None,agent=False):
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
        if not self.valid_mints(mints):
            raise ValueError("SHRINE_INVALID_MINTS")
        with self.lock:
            if self.active():return 409,{"error":"SHRINE_ALREADY_ACTIVE"}
            with self.guardian.lock:
                permitted=self.guardian.path is not None and not self.guardian.paused and not self.guardian.failed and (not agent or self.guardian.allowed.get(SHRINE_RULE) is True)
            if not self.enabled or not permitted or not job_gate():return 409,{"error":"SHRINE_DISABLED_OR_DENIED"}
            if not shutil.which("node") or not (STREAM.parent/"node_modules/socket.io-client/package.json").is_file():return 503,{"error":"SHRINE_DEPENDENCY"}
            self.stop.clear()
            self.agent_owned=agent
            self.mints=list(mints)
            self.pools={}
            self.quote_mints={} if prepared is None else dict(prepared[1])
            self.seed={m:{} for m in mints}
            self.history_status={m:"PENDING" for m in mints}
            self.connected={}
            self.history={m:deque(maxlen=24000) for m in mints}
            self.loaded={}
            self.accepted=self.rejected=0
            self.failure=None
            self.state="DISCOVERING"
            self.expires=time.monotonic()+MAX_SESSION
            self.worker=threading.Thread(target=self.run,args=(list(mints),None if prepared is None else dict(prepared[0])),daemon=True,name="shrine-live")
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
            quote=self.quote_mints.get(m)
            monitors.append({"mint":m,"pool":self.pools.get(m),"quote_mint":quote,"history_status":self.history_status.get(m),"connected":bool(joined and self.active() and not self.stop.is_set()),
                             "fresh":fresh,"last_event_ms":latest.event_ms if latest else None,
                             "price_age_ms":max(0,now-latest.event_ms) if latest else None,
                             "restored_trades":self.loaded.get(m,0),
                             "price_quote":latest.price if latest and quote else None,
                             "price_sol":latest.price if latest and quote==WSOL else None,
                             "chart":native_chart(rows,self.seed.get(m,{}),now,frame,quote),
                             "evidence":dict(evidence(rows,now),amount_unit=quote)})
        return {"source":"SHRINE_LIVE","enabled":self.enabled,"active":self.active(),"stream_state":self.state,
                "failure":self.failure,"snapshot_ms":now,"mints":list(self.mints),"monitors":monitors,
                "price_currency":"PER_POOL_NATIVE_QUOTE","accepted":self.accepted,"rejected":self.rejected,
                "remaining_seconds":max(0,int(self.expires-time.monotonic())) if self.active() else 0,
                "read_only":True,"origin":"CODEX" if self.agent_owned else "OWNER","coverage":"OBSERVED_ONLY_GAPS_POSSIBLE","retention_minutes":30}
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
            pool,quote=self.verified_identity(mint,row)
            if pool in pools:raise ValueError("POOL_DUPLICATE")
            pools[pool]=mint
            with self.lock:self.quote_mints[mint]=quote
        return pools

    def verified_identity(self,mint,row):
        token=row.get("token") or {}
        if row.get("address")!=mint or row.get("identity_verified") is not True or token.get("platform") not in {"Pump.fun","pool_pump_amm"}:
            raise ValueError("GMGN_IDENTITY")
        pool=token.get("pool_address")
        verified=self.verify(mint,pool)
        if verified.get("mint")!=mint or verified.get("pool")!=pool or not valid_mint(verified.get("quote_mint")):
            raise ValueError("POOL_IDENTITY")
        if verified.get("token_first") is not True:raise ValueError("POOL_REVERSED_UNSUPPORTED")
        return pool,verified["quote_mint"]

    def run(self,mints,prepared_pools=None):
        db=None
        proc=None
        try:
            pools=self.discover(mints) if prepared_pools is None else prepared_pools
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
            delay=0 if self.last_history_request is None else max(0,61-(time.monotonic()-self.last_history_request))
            env["NEXUS_SHRINE_HISTORY_DELAY_MS"]=str(int(delay*1000)+1)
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
                    if len(buffer)>16384 or len(lines)>MAX_BATCH:raise ValueError("STREAM_FRAME")
                    batch=[]
                    for line in lines:
                        if len(line)>16384:raise ValueError("STREAM_FRAME")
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
                            elif kind=="HISTORY_REQUEST" and row.get("pool") in pools:
                                self.last_history_request=time.monotonic()
                                self.history_status[pools[row["pool"]]]="REQUESTED"
                            elif kind=="HISTORY" and row.get("pool") in pools:
                                mint=pools[row["pool"]]
                                try:
                                    bars=history_bars(row.get("data"),now)
                                    self.seed[mint]=bars
                                    self.history_status[mint]="READY" if bars else "NO_VALID_BARS"
                                except ValueError:
                                    self.history_status[mint]="INVALID"
                            elif kind=="HISTORY_ERROR" and row.get("pool") in pools:
                                self.history_status[pools[row["pool"]]]=row.get("code") if row.get("code") in {"RATE_LIMITED","TIMEOUT","UNAVAILABLE"} else "UNAVAILABLE"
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
