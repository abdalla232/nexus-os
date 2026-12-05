"""Fixed read-only GMGN CLI adapter; local quota, not account-wide coordination."""
import json, math, os, re, shutil, signal, subprocess, tempfile, time, threading
from collections import OrderedDict

ALPHABET="123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz"
WEIGHT={"trending":1,"trending24":1,"new":3,"near":3,"completed":3,"info":1,"security":1,"pool":1,"candles":2,"holders":5,"traders":5}
PLATFORMS={"Pump.fun","pool_pump_amm"}
FRAMES={"30s":30,"1m":60,"5m":300,"15m":900,"1h":3600,"4h":14400,"1d":86400}
CANDLE_COUNT=60
def valid_mint(v):
    if not isinstance(v,str) or not 32<=len(v)<=44 or any(c not in ALPHABET for c in v):return False
    n=0
    for c in v:n=n*58+ALPHABET.index(c)
    return (n.bit_length()+7)//8+len(v)-len(v.lstrip("1"))==32

def command(action,address="",now=None,frame="1m"):
    if action not in WEIGHT:raise ValueError("Unknown read route")
    if action in ("trending","trending24","new","near","completed"):
        if address!="":raise ValueError("Unexpected address")
        if action in ("trending","trending24"):return ["market","trending","--chain","sol","--interval","24h" if action=="trending24" else "5m","--platform","Pump.fun","--platform","pool_pump_amm","--order-by","volume","--limit","15","--raw"]
        kind={"new":"new_creation","near":"near_completion","completed":"completed"}[action]
        return ["market","trenches","--chain","sol","--type",kind,"--launchpad-platform","Pump.fun","--limit","15","--raw"]
    if not valid_mint(address):raise ValueError("Invalid address")
    if action=="candles":
        if not isinstance(frame,str) or frame not in FRAMES:raise ValueError("Unsupported timeframe")
        step=FRAMES[frame]
        end=int(time.time() if now is None else now)//step*step
        return ["market","kline","--chain","sol","--address",address,"--resolution",frame,"--from",str(end-CANDLE_COUNT*step),"--to",str(end),"--raw"]
    args=["token",action,"--chain","sol","--address",address]
    if action in ("holders","traders"):args+=["--limit","10"]
    return args+["--raw"]

def number(v,nonnegative=False):
    if isinstance(v,bool) or not isinstance(v,(str,int,float)):return None
    try:n=float(v)
    except (ValueError,OverflowError):return None
    return n if math.isfinite(n) and abs(n)<=1e30 and (not nonnegative or n>=0) else None

def label(v):
    return "".join(c for c in v if c.isprintable())[:48] if isinstance(v,str) else ""

def fields(d,keys):
    return {k:number(d.get(k)) for k in keys}

def unwrap(raw):
    if isinstance(raw,dict) and "code" in raw:
        if raw["code"] not in (0,"0"):raise ValueError("Provider rejected request")
        return raw.get("data")
    return raw

def project(action,raw,address="",now=None,frame="1m"):
    data=unwrap(raw);now=int(time.time() if now is None else now)
    if action in ("trending","trending24","new","near","completed"):
        if action in ("trending","trending24"):rows=data.get("rank") if isinstance(data,dict) else data
        else:
            kind={"new":"new_creation","near":"pump","completed":"completed"}[action]
            rows=data.get(kind) if isinstance(data,dict) else data
        if not isinstance(rows,list):raise ValueError("Unsupported discovery schema")
        out=[];seen=set()
        for row in rows[:100]:
            if not isinstance(row,dict):continue
            mint=row.get("address")
            platform=row.get("launchpad_platform")
            if not valid_mint(mint) or mint in seen or platform not in PLATFORMS or row.get("chain","sol")!="sol":continue
            seen.add(mint)
            metrics=fields(row,("price","liquidity","market_cap","price_change_percent","buys","sells"))
            if metrics["market_cap"] is None:metrics["market_cap"]=number(row.get("usd_market_cap"),True)
            metrics["volume_5m"]=number(row.get("volume_5m"),True)
            metrics["volume_1h"]=number(row.get("volume_1h"),True)
            metrics["volume_24h"]=number(row.get("volume_24h"),True)
            # Generic volume describes the requested trending window, never infer 24h from 5m.
            if action=="trending" and metrics["volume_5m"] is None:metrics["volume_5m"]=number(row.get("volume"),True)
            if action=="trending24" and metrics["volume_24h"] is None:metrics["volume_24h"]=number(row.get("volume"),True)
            if metrics["price_change_percent"] is None and action=="trending":metrics["price_change_percent"]=number(row.get("price_change_percent5m"))
            out.append({"address":mint,"symbol":label(row.get("symbol")),"platform":platform,**metrics})
        return {"rows":out[:15],"schema_note":"Exact returned platform match; unverified rows omitted"}
    if action=="candles":
        if not isinstance(frame,str) or frame not in FRAMES:raise ValueError("Unsupported timeframe")
        step=FRAMES[frame]*1000
        rows=data.get("list") if isinstance(data,dict) else data
        if not isinstance(rows,list) or len(rows)>200:raise ValueError("Unsupported candle schema")
        candles=[]
        end=now*1000//step*step
        start=end-CANDLE_COUNT*step
        for row in rows:
            if not isinstance(row,dict):raise ValueError("Invalid candle")
            t=number(row.get("time"),True);o,h,l,c,v=[number(row.get(k),True) for k in ("open","high","low","close","volume")]
            if None in (t,o,h,l,c,v) or t!=int(t) or min(o,h,l,c)<=0 or not l<=min(o,c)<=max(o,c)<=h:
                raise ValueError("Invalid candle fields")
            # Normalize real Unix seconds and milliseconds; documentation/examples differ.
            # For synthetic historical fixtures or tiny epochs, choose only a unique in-window interpretation.
            options=[int(t),int(t)*1000]
            options=list(dict.fromkeys(x for x in options if start<=x<=end and x%step==0))
            if len(options)>1:raise ValueError("Ambiguous candle timestamp")
            if not options:continue
            t=options[0]
            if t==end:continue
            if candles and t<=candles[-1]["time"]:raise ValueError("Unordered candles")
            candles.append(dict(time=t,open=o,high=h,low=l,close=c,volume_tokens=v))
        gaps=sum((b["time"]-a["time"])//step-1 for a,b in zip(candles,candles[1:]))
        return {"candles":candles,"frame":frame,"step_ms":step,"window_start_ms":start,"window_end_ms":end,
                "expected_count":CANDLE_COUNT,"missing_count":CANDLE_COUNT-len(candles),"gaps":gaps,
                "coverage_complete":len(candles)==CANDLE_COUNT and gaps==0 and candles[-1]["time"]==end-step,
                "volume_unit":"base_token (provider documented; live schema not verified)"}
    if action in ("holders","traders"):
        rows=data.get("list") if isinstance(data,dict) else data
        if not isinstance(rows,list):raise ValueError("Unsupported wallet list schema")
        out=[]
        for r in rows[:10]:
            if not isinstance(r,dict):continue
            wallet=r.get("address")
            if not valid_mint(wallet):continue
            out.append({"address":wallet,**fields(r,("amount_percentage","profit","unrealized_profit","buy_volume_cur","sell_volume_cur"))})
        return {"rows":out}
    if not isinstance(data,dict):raise ValueError("Unsupported token schema")
    if "address" in data and data["address"]!=address:raise ValueError("Address mismatch")
    if action=="security":
        result=fields(data,("rug_ratio","top_10_holder_rate","buy_tax","sell_tax","sniper_count"))
        for k in ("rug_ratio","top_10_holder_rate"):
            if result[k] is not None and not 0<=result[k]<=1:result[k]=None
        for k in ("renounced_mint","renounced_freeze_account","is_wash_trading"):
            result[k]=data.get(k) if type(data.get(k)) is bool else None
        result["is_honeypot"]=data.get("is_honeypot") if data.get("is_honeypot") in ("yes","no","unknown") else None
        return {"metrics":result}
    if action=="info":
        p=data.get("price") if isinstance(data.get("price"),dict) else {}
        stat=data.get("stat") if isinstance(data.get("stat"),dict) else {}
        tags=data.get("wallet_tags_stat") if isinstance(data.get("wallet_tags_stat"),dict) else {}
        return {"metrics":{"symbol":label(data.get("symbol")),**fields(data,("liquidity","holder_count","circulating_supply")),
            "volume_24h":number(p.get("volume_24h"),True),"volume_1h":number(p.get("volume_1h"),True),**fields(p,("price","volume_5m","buy_volume_5m","sell_volume_5m","buys_5m","sells_5m","price_change_percent_5m")),
            **fields(stat,("top_10_holder_rate",)),**fields(tags,("smart_wallets","renowned_wallets"))}}
    return {"metrics":fields(data,("liquidity","base_reserve","quote_reserve","base_reserve_value","quote_reserve_value"))}

def run_cli(args):
    exe=shutil.which("gmgn-cli")
    if not exe:raise RuntimeError("CLI unavailable")
    # Only existing configured executable; no shell, arbitrary arguments, or credential output.
    with tempfile.TemporaryFile() as output:
        p=subprocess.Popen([exe,*args],stdin=subprocess.DEVNULL,stdout=output,stderr=subprocess.DEVNULL,start_new_session=True)
        try:
            deadline=time.monotonic()+25
            while p.poll() is None:
                if time.monotonic()>=deadline or os.fstat(output.fileno()).st_size>524288:raise RuntimeError("CLI time/output limit")
                time.sleep(.1)
            if p.returncode!=0:raise RuntimeError("CLI returned failure")
            output.seek(0)
            raw=output.read(524289)
            if len(raw)>524288:raise RuntimeError("CLI output limit")
            return json.loads(raw)
        finally:
            if p.poll() is None:
                try:os.killpg(p.pid,signal.SIGKILL)
                except ProcessLookupError:pass
                p.wait()

class Engine:
    def __init__(self,shared,guardian,runner=run_cli,enabled=None):
        self.shared=shared;self.guardian=guardian;self.runner=runner
        self.enabled=(os.environ.get("NEXUS_GMGN_ENABLED")=="1") if enabled is None else enabled
        self.lock=threading.Lock();self.cache=OrderedDict();self.next=0;self.cooldown=0
        self.calls=0;self.hits=0;self.errors=0;self.weight=0;self.last_ms=None
    def status(self):
        return {"enabled":self.enabled,"cli_present":shutil.which("gmgn-cli") is not None,
                "calls":self.calls,"cache_hits":self.hits,"errors":self.errors,"estimated_weight":self.weight,
                "last_ms":self.last_ms,"cooldown_s":max(0,int(self.cooldown-time.monotonic()+.999)),
                "account_quota_verified":False}
    def query(self,request):
        if not isinstance(request,dict) or set(request) not in ({"action","address","approved"},{"action","address","approved","frame"}) or request["approved"] is not True:raise ValueError("Explicit read approval required")
        action=request["action"];address=request["address"]
        if not isinstance(action,str) or not isinstance(address,str):raise ValueError("Invalid fields")
        frame=request.get("frame","1m")
        if "frame" in request and action!="candles":raise ValueError("Unexpected timeframe")
        if not isinstance(frame,str) or frame not in FRAMES:raise ValueError("Unsupported timeframe")
        args=command(action,address,frame=frame)
        if not self.enabled:return 409,{"error":"GMGN_DISABLED"}
        if not self.lock.acquire(False):return 409,{"error":"GMGN_BUSY"}
        try:
            now=time.monotonic();key=(action,address,frame)
            with self.guardian.lock:
                if self.guardian.paused or self.guardian.failed or self.guardian.path is None:return 409,{"error":"GUARDIAN_PAUSED"}
            hit=self.cache.get(key)
            if hit and now-hit[0]<30:
                self.hits+=1
                return 200,{**hit[1],"cached":True}
            if now<self.cooldown:return 429,{"error":"GMGN_COOLDOWN","retry_seconds":int(self.cooldown-now+1)}
            if now<self.next:return 429,{"error":"GMGN_LOCAL_INTERVAL"}
            if not self.shared.acquire(False):return 409,{"error":"BRIDGE_BUSY"}
            try:
                self.next=now+3
                self.calls+=1;self.weight+=WEIGHT[action]
                try:
                    request_time=int(time.time())
                    args=command(action,address,now=request_time,frame=frame)
                    raw=self.runner(args)
                    result=project(action,raw,address,now=request_time,frame=frame)
                    with self.guardian.lock:
                        if self.guardian.paused or self.guardian.failed or self.guardian.path is None:return 409,{"error":"GUARDIAN_PAUSED"}
                    self.last_ms=int((time.monotonic()-now)*1000)
                    body={"source":"GMGN","action":action,"address":address,"retrieved_ms":int(time.time()*1000),
                          "cached":False,"elapsed_ms":self.last_ms,"estimated_weight":WEIGHT[action],**result}
                    self.cache[key]=(time.monotonic(),body);self.cache.move_to_end(key)
                    while len(self.cache)>32:self.cache.popitem(last=False)
                    return 200,body
                except (ValueError,OSError,RuntimeError,TypeError,KeyError,OverflowError,subprocess.SubprocessError):
                    self.errors+=1;self.cooldown=time.monotonic()+300
                    return 503,{"error":"GMGN_READ_FAILED","retry_seconds":300}
            finally:self.shared.release()
        finally:self.lock.release()
