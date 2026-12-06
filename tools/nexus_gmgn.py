"""Fixed read-only GMGN CLI adapter; local quota, not account-wide coordination."""
import json, math, os, re, shutil, signal, subprocess, tempfile, time, threading
from collections import OrderedDict
from urllib.parse import urlsplit, urlencode
import http.client, ssl, uuid, stat
from pathlib import Path
from nexus_social_auto import social_links

ALPHABET="123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz"
WEIGHT={"trending":1,"trending24":1,"new":3,"near":3,"completed":3,"info":1,"security":1,"pool":1,"candles":2,"holders":5,"traders":5}
INTEL_WEIGHTS={"smart_holders":5,"dev_holders":5,"smart_traders":5,"wallet_activity":3,"wallet_stats":3,"dev_history":2,"smartmoney":1,"kol":1}
WEIGHT.update(INTEL_WEIGHTS)
# Additional explicit holder filters from PR #6; use CLI for unverified direct ordering.
HOLDER_INTEL={
    "smart_buy":("smart_degen","buy_volume_cur"),
    "smart_sell":("smart_degen","sell_volume_cur"),
    "kol_holders":("renowned","amount_percentage"),
    "bundler_holders":("bundler","amount_percentage"),
    "insider_holders":("rat_trader","amount_percentage"),
    "sniper_holders":("sniper","amount_percentage"),
    "fresh_holders":("fresh_wallet","amount_percentage"),
}
WEIGHT.update({route:5 for route in HOLDER_INTEL})
FEEDS={"smartmoney","kol"}
WALLET_ROUTES={"wallet_activity","wallet_stats","dev_history"}
TAGGED={"smart_holders":("holders","smart_degen"),"dev_holders":("holders","dev"),"smart_traders":("traders","smart_degen")}
DIRECT_ROUTES={"info":"/v1/token/info","security":"/v1/token/security","pool":"/v1/token/pool_info",
    "candles":"/v1/market/token_kline","holders":"/v1/market/token_top_holders","traders":"/v1/market/token_top_traders",
    "smart_holders":"/v1/market/token_top_holders","dev_holders":"/v1/market/token_top_holders","smart_traders":"/v1/market/token_top_traders",
    "wallet_activity":"/v1/user/wallet_activity","wallet_stats":"/v1/user/wallet_stats","dev_history":"/v1/user/created_tokens",
    "smartmoney":"/v1/user/smartmoney","kol":"/v1/user/kol"}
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
    if action in FEEDS:
        if address!="":raise ValueError("Unexpected address")
        return ["track",action,"--chain","sol","--limit","15","--raw"]
    if not valid_mint(address):raise ValueError("Invalid address")
    if action in WALLET_ROUTES:
        sub={"wallet_activity":"activity","wallet_stats":"stats","dev_history":"created-tokens"}[action]
        args=["portfolio",sub,"--chain","sol","--wallet",address]
        if action=="wallet_stats":args+=["--period","7d"]
        if action=="wallet_activity":args+=["--limit","15"]
        return args+["--raw"]
    if action in HOLDER_INTEL:
        tag,order=HOLDER_INTEL[action]
        return ["token","holders","--chain","sol","--address",address,"--tag",tag,"--order-by",order,"--limit","10","--raw"]
    if action in TAGGED:
        sub,tag=TAGGED[action]
        return ["token",sub,"--chain","sol","--address",address,"--limit","10","--tag",tag,"--raw"]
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

def lifecycle(row,action,now):
    """Provider-reported lifecycle, never infer graduation from token age."""
    def stamp(key):
        n=number(row.get(key),True)
        return int(n) if n is not None and n==int(n) and 1_000_000_000<=n<=now else None
    created=stamp("created_timestamp" if action in ("new","near","completed") else "creation_timestamp")
    completed=stamp("complete_timestamp") if action in ("new","near","completed") else None
    opened=stamp("open_timestamp")
    status=number(row.get("launchpad_status"),True)
    pump=row.get("launchpad_platform") in PLATFORMS or row.get("launchpad")=="pump"
    migrated=action=="completed" or (pump and status==2) or (pump and row.get("exchange")=="pump_amm")
    stage="graduated" if migrated else "bonding" if action in ("new","near") or (pump and status in (0,1)) else "unknown"
    if action in ("new","near"):stage="bonding"
    if stage!="graduated":opened=None
    if created is not None:
        if completed is not None and completed<created:completed=None
        if opened is not None and opened<created:opened=None
    if completed is not None and opened is not None and opened<completed:opened=None
    return {"created_s":created,"completed_s":completed,"listed_s":opened,"stage":stage}

def token_logo(value):
    # Only public GMGN-hosted raster image paths. Never forward arbitrary token URLs.
    if not isinstance(value,str) or len(value)>512:return None
    try:u=urlsplit(value)
    except ValueError:return None
    if u.scheme!="https" or u.netloc!="gmgn.ai" or u.query or u.fragment:return None
    if not re.fullmatch(r"/external-res/[A-Za-z0-9_-]{1,200}\.(?:png|jpe?g|webp)",u.path,re.I):return None
    return value

def fields(d,keys):
    return {k:number(d.get(k)) for k in keys}


# Only fixed diagnostic codes leave this process. Never return CLI stderr, headers or keys.
class ReadFailure(RuntimeError):
    def __init__(self,code,wait=0,scope="route",status=503):
        super().__init__(code)
        self.code=code;self.wait=wait;self.scope=scope;self.status=status

def classify_failure(text,now=None):
    text=text[:65536]
    upper=text.upper()
    now=time.time() if now is None else now
    def has(pattern):return re.search(pattern,upper) is not None
    limited=has(r'\bRATE_LIMIT_(?:EXCEEDED|BANNED)\b|\bHTTP(?: STATUS)?[: ]+429\b|["\x27]?(?:CODE|STATUS)["\x27]?\s*:\s*429\b|TOO MANY REQUESTS')
    if limited:
        # Use a provider reset if explicitly exposed; otherwise conservative fallback.
        matches=re.findall(r'(?:RESET_AT|X-RATELIMIT-RESET)["\x27]?\s*[:=]\s*["\x27]?(\d{10})(?!\d)',upper)
        delay=max([math.ceil(int(x)-now) for x in matches]+[0])
        if not matches:delay=300 if "RATE_LIMIT_BANNED" in upper else 15
        return ReadFailure("GMGN_RATE_LIMIT",max(1,delay),"account",429)
    if has(r'\bHTTP(?: STATUS)?[: ]+(?:401|403)\b|["\x27]?(?:CODE|STATUS)["\x27]?\s*:\s*(?:401|403)\b|\bUNAUTHORIZED\b|\bFORBIDDEN\b|INVALID API KEY|API KEY (?:IS )?(?:MISSING|REQUIRED|INVALID)|GMGN_API_KEY (?:IS )?(?:NOT SET|MISSING|REQUIRED)'):
        return ReadFailure("GMGN_AUTH",15,"route",403)
    if has(r'UNKNOWN (?:OPTION|COMMAND)|UNRECOGNIZED (?:OPTION|ARGUMENT)|INVALID --|MISSING REQUIRED ARGUMENT|REQUIRED OPTION|TOO MANY ARGUMENTS'):
        return ReadFailure("GMGN_COMMAND",0,"route",422)
    if has(r'\b(?:ENOTFOUND|EAI_AGAIN|ECONNREFUSED|ECONNRESET|ENETUNREACH|EHOSTUNREACH|ETIMEDOUT|UND_ERR_CONNECT_TIMEOUT)\b|FETCH FAILED|NETWORK ERROR|CERTIFICATE (?:HAS EXPIRED|VERIFY FAILED)|TLS HANDSHAKE'):
        return ReadFailure("GMGN_NETWORK",10,"route",503)
    if has(r'\bHTTP(?: STATUS)?[: ]+5\d\d\b|["\x27]?(?:CODE|STATUS)["\x27]?\s*:\s*5\d\d\b'):
        return ReadFailure("GMGN_UPSTREAM",15,"route",503)
    if has(r'\bHTTP(?: STATUS)?[: ]+(?:400|404|422)\b|["\x27]?(?:CODE|STATUS)["\x27]?\s*:\s*(?:400|404|422)\b'):
        return ReadFailure("GMGN_PROVIDER_REQUEST",0,"route",422)
    return ReadFailure("GMGN_CLI_UNKNOWN",10,"route",503)

def unwrap(raw):
    if isinstance(raw,dict) and "code" in raw:
        if raw["code"] not in (0,"0"):raise classify_failure(json.dumps({k:raw[k] for k in ("code","error","message","reset_at") if k in raw}))
        return raw.get("data")
    return raw

def direct_params(action,address,now,frame="1m"):
    command(action,address,now=now,frame=frame)
    if action not in DIRECT_ROUTES:raise ValueError("Unsupported direct route")
    params={"chain":"sol"}
    if action in FEEDS:params["limit"]=15
    elif action in WALLET_ROUTES:
        params["wallet_address"]=address
        if action=="wallet_stats":params["period"]="7d"
        if action=="wallet_activity":params["limit"]=15
    else:
        params["address"]=address
        if action in ("holders","traders") or action in TAGGED:params["limit"]=10
        if action in TAGGED:params["tag"]=TAGGED[action][1]
        if action=="candles":
            step=FRAMES[frame];end=int(now)//step*step
            params.update(resolution=frame,**{"from":end-CANDLE_COUNT*step,"to":end})
    return DIRECT_ROUTES[action],params


def intel_project(action,data,address,now):
    if action=="wallet_stats":
        if isinstance(data,list):
            if len(data)!=1 or not isinstance(data[0],dict):raise ValueError("Wallet stats shape")
            data=data[0]
        if not isinstance(data,dict):raise ValueError("Wallet stats shape")
        if "wallet_address" in data and data["wallet_address"]!=address:raise ValueError("Wallet mismatch")
        if not any(k in data for k in ("realized_profit","winrate","buy_count","sell_count")):raise ValueError("Wallet stats fields")
        out=fields(data,("realized_profit","unrealized_profit","winrate","total_cost","buy_count","sell_count","pnl"))
        if out["winrate"] is not None and not 0<=out["winrate"]<=1:out["winrate"]=None
        common=data.get("common")
        out["created_token_count"]=number(common.get("created_token_count"),True) if isinstance(common,dict) else None
        return {"metrics":out,"period":"7d","identity_verified":data.get("wallet_address")==address}
    if not isinstance(data,dict):raise ValueError("Unsupported intelligence schema")
    if action=="dev_history":
        rows=data.get("tokens")
        if not isinstance(rows,list):raise ValueError("Developer history shape")
        out=[]
        for r in rows[:15]:
            if not isinstance(r,dict) or not valid_mint(r.get("token_address")):continue
            if r.get("chain","sol")!="sol" or ("creator" in r and r["creator"]!=address):continue
            out.append({"address":r["token_address"],"symbol":label(r.get("token_symbol")),
                        "pool_liquidity":number(r.get("pool_liquidity"),True),
                        "is_open":r.get("is_open") if type(r.get("is_open")) is bool else None})
        summary={k:number(data.get(k),True) for k in ("inner_count","open_count","open_ratio")}
        if summary["open_ratio"] is not None and summary["open_ratio"]>1:summary["open_ratio"]=None
        return {"rows":out,"metrics":summary,"sample_limited":True,"platform_scope":"SOLANA_ALL_UNVERIFIED"}
    rows=data.get("activities" if action=="wallet_activity" else "list")
    if not isinstance(rows,list):raise ValueError("Activity shape")
    out=[];seen=set()
    for r in rows[:100]:
        if not isinstance(r,dict):continue
        wallet=address if action=="wallet_activity" else r.get("maker")
        if action=="wallet_activity" and "wallet_address" in r and r["wallet_address"]!=address:continue
        tok=r.get("token" if action=="wallet_activity" else "base_token")
        tok=tok if isinstance(tok,dict) else {}
        mint=tok.get("address") if action=="wallet_activity" else r.get("base_address")
        side=r.get("event_type",r.get("type")) if action=="wallet_activity" else r.get("side")
        ts=number(r.get("timestamp"),True)
        if not valid_mint(wallet) or not valid_mint(mint) or side not in ("buy","sell") or ts is None or ts!=int(ts) or not 1_000_000_000<=ts<=now:continue
        if r.get("chain","sol")!="sol":continue
        if r.get("launchpad_platform") not in PLATFORMS and tok.get("launchpad")!="pump":continue
        tx=r.get("tx_hash" if action=="wallet_activity" else "transaction_hash")
        if not isinstance(tx,str) or not 64<=len(tx)<=88 or any(c not in ALPHABET for c in tx):continue
        key=(tx,mint,wallet,side)
        if key in seen:continue
        seen.add(key)
        maker=r.get("maker_info")
        handle=maker.get("twitter_username") if isinstance(maker,dict) else None
        handle=handle.lstrip("@").lower() if isinstance(handle,str) and re.fullmatch(r"[A-Za-z0-9_]{1,15}",handle.lstrip("@")) else None
        out.append({"address":mint,"wallet":wallet,"symbol":label(tok.get("symbol")),"side":side,"timestamp":int(ts),
                    **({"reported_x_handle":handle} if action=="kol" else {}),
                    "amount_usd":number(r.get("cost_usd" if action=="wallet_activity" else "amount_usd"),True),
                    "price_usd":number(r.get("price_usd"),True),"tx_hash":tx})
        if len(out)>=15:break
    return {"rows":out,"sample_limited":True,"platform_scope":"EXPLICIT_PUMP_ONLY",
            "omitted_rows":len(rows)-len(out)}


def project(action,raw,address="",now=None,frame="1m"):
    data=unwrap(raw);now=int(time.time() if now is None else now)
    if action in WALLET_ROUTES or action in FEEDS:return intel_project(action,data,address,now)
    # Preserve the requested tagged route for holder metadata projection.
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
            out.append({"address":mint,"symbol":label(row.get("symbol")),"name":label(row.get("name")),"logo":token_logo(row.get("logo")),"platform":platform,"lifecycle":lifecycle(row,action,now),**metrics})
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
    if action in ("holders","traders") or action in TAGGED or action in HOLDER_INTEL:
        rows=data.get("list") if isinstance(data,dict) else data
        if not isinstance(rows,list):raise ValueError("Unsupported wallet list schema")
        out=[]
        for r in rows[:10]:
            if not isinstance(r,dict):continue
            wallet=r.get("address")
            if not valid_mint(wallet):continue
            out.append({"address":wallet,**fields(r,("amount_percentage","profit","unrealized_profit","buy_volume_cur","sell_volume_cur"))})
        result={"rows":out}
        if action in HOLDER_INTEL:
            tag,order=HOLDER_INTEL[action]
            result.update(holder_filter=tag,holder_order=order)
        elif action in TAGGED:
            result["holder_filter"]=TAGGED[action][1]
        if "holder_filter" in result:result["schema_note"]="Provider-tagged ranked snapshot; not a timed trade signal or proof of wallet identity."
        return result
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
        pool=data.get("pool") if isinstance(data.get("pool"),dict) else {}
        pool_address=pool.get("pool_address") or data.get("biggest_pool_address")
        stat=data.get("stat") if isinstance(data.get("stat"),dict) else {}
        tags=data.get("wallet_tags_stat") if isinstance(data.get("wallet_tags_stat"),dict) else {}
        return {"identity_verified":data.get("address")==address,"token":{"platform":data.get("launchpad_platform") if data.get("launchpad_platform") in PLATFORMS else None,"name":label(data.get("name")),"symbol":label(data.get("symbol")),"logo":token_logo(data.get("logo")),"lifecycle":lifecycle(data,action,now),"social":social_links(data),**({"pool_address":pool_address} if valid_mint(pool_address) else {})} if data.get("address")==address else None,"metrics":{"symbol":label(data.get("symbol")),**fields(data,("liquidity","holder_count","circulating_supply")),"market_cap":number(data.get("market_cap") if data.get("market_cap") is not None else data.get("usd_market_cap"),True),
            "volume_24h":number(p.get("volume_24h"),True),"volume_1h":number(p.get("volume_1h"),True),**fields(p,("price","volume_5m","buy_volume_5m","sell_volume_5m","buys_5m","sells_5m","price_change_percent_5m")),
            **fields(stat,("top_10_holder_rate",)),**fields(tags,("smart_wallets","renowned_wallets"))}}
    return {"metrics":fields(data,("liquidity","base_reserve","quote_reserve","base_reserve_value","quote_reserve_value"))}

def run_cli(args):
    exe=shutil.which("gmgn-cli")
    if not exe:raise ReadFailure("GMGN_CLI_MISSING",0,"route",503)
    # Anonymous temporary files, bounded reads, never log or return raw output.
    env=dict(os.environ)
    env["GMGN_RATE_LIMIT_AUTO_RETRY_MAX_WAIT_MS"]="0"
    with tempfile.TemporaryFile() as output,tempfile.TemporaryFile() as errors:
        try:
            p=subprocess.Popen([exe,*args],stdin=subprocess.DEVNULL,stdout=output,stderr=errors,start_new_session=True,env=env)
        except OSError:
            raise ReadFailure("GMGN_CLI_START",0,"route",503) from None
        try:
            deadline=time.monotonic()+25
            while p.poll() is None:
                if time.monotonic()>=deadline:raise ReadFailure("GMGN_TIMEOUT",10,"route",504)
                if os.fstat(output.fileno()).st_size>524288 or os.fstat(errors.fileno()).st_size>65536:
                    raise ReadFailure("GMGN_OUTPUT_LIMIT",0,"route",502)
                time.sleep(.1)
            output.seek(0);errors.seek(0)
            raw=output.read(524289);err=errors.read(65537)
            if len(raw)>524288 or len(err)>65536:raise ReadFailure("GMGN_OUTPUT_LIMIT",0,"route",502)
            if p.returncode!=0:
                # Match known error markers in stderr, plus a structured stdout error if present.
                evidence=err.decode("utf-8","replace")
                try:
                    parsed=json.loads(raw)
                    if isinstance(parsed,dict) and parsed.get("code") not in (None,0,"0"):
                        evidence+="\n"+json.dumps({k:parsed[k] for k in ("code","error","message","reset_at") if k in parsed})
                except (ValueError,UnicodeError):pass
                raise classify_failure(evidence)
            try:return json.loads(raw)
            except (ValueError,UnicodeError):raise ReadFailure("GMGN_INVALID_JSON",0,"route",502) from None
        finally:
            if p.poll() is None:
                try:os.killpg(p.pid,signal.SIGKILL)
                except ProcessLookupError:pass
                p.wait()

def direct_key():
    # Only the read API key; never import the private signing key or execute .env.
    value=os.environ.get("GMGN_API_KEY")
    if not value:
        path=Path.home()/".config"/"gmgn"/".env"
        try:
            fd=os.open(path,os.O_RDONLY|os.O_NOFOLLOW)
            with os.fdopen(fd,"r",encoding="utf-8") as f:
                st=os.fstat(f.fileno())
                if not stat.S_ISREG(st.st_mode) or st.st_uid!=os.getuid() or st.st_mode&0o077 or st.st_size>65536:
                    raise ReadFailure("GMGN_AUTH",15,"route",403)
                for line in f:
                    if line.startswith("GMGN_API_KEY="):
                        value=line.split("=",1)[1].strip()
                        if len(value)>=2 and value[0]==value[-1] and value[0] in ('"',"'"):value=value[1:-1]
                        break
        except (OSError,UnicodeError):
            raise ReadFailure("GMGN_AUTH",15,"route",403) from None
    if not isinstance(value,str) or not re.fullmatch(r"[!-~]{1,512}",value):
        raise ReadFailure("GMGN_AUTH",15,"route",403)
    return value


class DirectInfo:
    """Fixed HTTPS GET route, certificate validation, no redirect, no automatic retry."""
    def __init__(self,key_loader=direct_key,connection_factory=None):
        self.key_loader=key_loader
        self.factory=connection_factory or (lambda:http.client.HTTPSConnection("openapi.gmgn.ai",443,timeout=4,context=ssl.create_default_context()))
        self.conn=None

    def close(self):
        if self.conn is not None:
            try:self.conn.close()
            except OSError:pass
            self.conn=None

    def __call__(self,address):
        return self.read("info",address,int(time.time()))

    def read(self,action,address,now,frame="1m"):
        route,params=direct_params(action,address,now,frame)
        try:
            key=self.key_loader()
            if self.conn is None:self.conn=self.factory()
            path=route+"?"+urlencode({**params,"timestamp":int(time.time()),"client_id":str(uuid.uuid4())})
            self.conn.request("GET",path,headers={"X-APIKEY":key,"Accept":"application/json","User-Agent":"NexusOS/0.20","Cache-Control":"no-cache"})
            response=self.conn.getresponse()
            status=response.status
            reset=response.getheader("X-RateLimit-Reset") or ""
            # Fail closed on HTTP errors, including redirects. Do not retry.
            if status==429:
                wait=max(1,math.ceil(int(reset)-time.time())+1) if re.fullmatch(r"[0-9]{10}",reset) else 300
                raise ReadFailure("GMGN_RATE_LIMIT",wait,"account",429)
            if status in (401,403):raise ReadFailure("GMGN_AUTH",15,"route",403)
            if not 200<=status<300:
                raise ReadFailure("GMGN_UPSTREAM" if status>=500 else "GMGN_PROVIDER_REQUEST",15,"route",503)
            raw=response.read(524289)
            if len(raw)>524288:raise ReadFailure("GMGN_OUTPUT_LIMIT",0,"route",502)
            try:data=json.loads(raw)
            except (ValueError,UnicodeError):raise ReadFailure("GMGN_INVALID_JSON",0,"route",502) from None
            if not isinstance(data,dict) or "code" not in data:raise ReadFailure("GMGN_SCHEMA",0,"route",502)
            if data["code"] not in (0,"0"):
                evidence=json.dumps({k:data[k] for k in ("code","error","message","reset_at") if k in data})
                # Provider business-level limit codes can arrive with HTTP 200.
                if data.get("error") in ("RATE_LIMIT_BANNED_MAX","ERROR_RATE_LIMIT_BLOCKED"):
                    wait=max(1,math.ceil(int(reset)-time.time())+1) if re.fullmatch(r"[0-9]{10}",reset) else 300
                    raise ReadFailure("GMGN_RATE_LIMIT",wait,"account",429)
                if re.fullmatch(r"[0-9]{10}",reset):evidence+=" X-RateLimit-Reset: "+reset
                raise classify_failure(evidence)
            if not isinstance(data.get("data"),(dict,list)):raise ReadFailure("GMGN_SCHEMA",0,"route",502)
            return data
        except ReadFailure:
            self.close()
            raise
        except (OSError,http.client.HTTPException,ValueError):
            self.close()
            raise ReadFailure("GMGN_NETWORK",10,"route",503) from None


class Engine:
    def __init__(self,shared,guardian,runner=run_cli,enabled=None):
        self.shared=shared;self.guardian=guardian;self.runner=runner
        # Explicit opt-in; fixture runners remain deterministic.
        self.direct=DirectInfo() if runner is run_cli and os.environ.get("NEXUS_GMGN_DIRECT")=="1" else None
        self.enabled=(os.environ.get("NEXUS_GMGN_ENABLED")=="1") if enabled is None else enabled
        self.lock=threading.Lock();self.cache=OrderedDict();self.next=0;self.cooldown=0
        self.calls=0;self.hits=0;self.errors=0;self.weight=0;self.last_ms=None
        self.route_cooldowns=OrderedDict();self.last_error=None
    def status(self):
        return {"enabled":self.enabled,"cli_present":shutil.which("gmgn-cli") is not None,
                "calls":self.calls,"cache_hits":self.hits,"errors":self.errors,"estimated_weight":self.weight,
                "last_ms":self.last_ms,"cooldown_s":max(0,int(self.cooldown-time.monotonic()+.999)),
                "account_quota_verified":False,"price_cache_seconds":2,"last_error":self.last_error,
                "info_transport":"DIRECT_HTTPS" if self.direct is not None else "CLI",
                "direct_routes":sorted(DIRECT_ROUTES) if self.direct is not None else [],
                "route_cooldowns":[{"action":k[0],"frame":k[2] if k[0]=="candles" else None,
                    "retry_seconds":max(0,math.ceil(v[0]-time.monotonic())),"error":v[1]}
                    for k,v in list(self.route_cooldowns.items()) if v[0]>time.monotonic()]}
    def query(self,request,*,fresh=False,_shared_held=False):
        # Private in-process chat path: caller owns bridge lock throughout the turn.
        if type(_shared_held) is not bool or (_shared_held and not self.shared.locked()):raise ValueError("Bridge lock required")
        if not isinstance(request,dict) or set(request) not in ({"action","address","approved"},{"action","address","approved","frame"}) or request["approved"] is not True:raise ValueError("Explicit read approval required")
        action=request["action"];address=request["address"]
        if not isinstance(action,str) or not isinstance(address,str):raise ValueError("Invalid fields")
        frame=request.get("frame","1m")
        if "frame" in request and action!="candles":raise ValueError("Unexpected timeframe")
        if not isinstance(frame,str) or frame not in FRAMES:raise ValueError("Unsupported timeframe")
        if type(fresh) is not bool or (fresh and action!="info"):raise ValueError("Invalid fresh quote request")
        args=command(action,address,frame=frame)
        if not self.enabled:return 409,{"error":"GMGN_DISABLED"}
        if not self.lock.acquire(False):return 409,{"error":"GMGN_BUSY"}
        try:
            now=time.monotonic();key=(action,address,frame)
            with self.guardian.lock:
                if self.guardian.paused or self.guardian.failed or self.guardian.path is None:return 409,{"error":"GUARDIAN_PAUSED"}
            hit=self.cache.get(key)
            ttl=2 if action in ("info","trending","trending24","new","near","completed") else 30
            if not fresh and hit and now-hit[0]<ttl:
                self.hits+=1
                return 200,{**hit[1],"cached":True}
            if now<self.cooldown:return 429,{"error":"GMGN_RATE_LIMIT","retry_seconds":math.ceil(self.cooldown-now),"scope":"account"}
            blocked=self.route_cooldowns.get(key)
            if blocked and now<blocked[0]:return 409,{"error":blocked[1],"retry_seconds":math.ceil(blocked[0]-now),"scope":"route"}
            if now<self.next:return 429,{"error":"GMGN_LOCAL_INTERVAL","retry_seconds":math.ceil(self.next-now),"scope":"local"}
            if not _shared_held and not self.shared.acquire(False):return 409,{"error":"BRIDGE_BUSY"}
            try:
                self.next=now+3
                self.calls+=1;self.weight+=WEIGHT[action]
                try:
                    request_time=int(time.time())
                    args=command(action,address,now=request_time,frame=frame)
                    direct=action in DIRECT_ROUTES and self.direct is not None
                    raw=(self.direct(address) if action=="info" else self.direct.read(action,address,request_time,frame)) if direct else self.runner(args)
                    try:result=project(action,raw,address,now=request_time,frame=frame)
                    except (ValueError,TypeError,KeyError,OverflowError):
                        raise ReadFailure("GMGN_SCHEMA",0,"route",502) from None
                    with self.guardian.lock:
                        if self.guardian.paused or self.guardian.failed or self.guardian.path is None:return 409,{"error":"GUARDIAN_PAUSED"}
                    self.last_ms=int((time.monotonic()-now)*1000)
                    body={"source":"GMGN","action":action,"address":address,"retrieved_ms":int(time.time()*1000),
                          "cached":False,"elapsed_ms":self.last_ms,"estimated_weight":WEIGHT[action],
                          "transport":"DIRECT_HTTPS" if direct else "CLI",**result}
                    self.route_cooldowns.pop(key,None)
                    self.cache[key]=(time.monotonic(),body);self.cache.move_to_end(key)
                    while len(self.cache)>32:self.cache.popitem(last=False)
                    return 200,body
                except (ValueError,OSError,RuntimeError,TypeError,KeyError,OverflowError,subprocess.SubprocessError) as exc:
                    failure=exc if isinstance(exc,ReadFailure) else ReadFailure("GMGN_INTERNAL",0,"route",503)
                    self.errors+=1
                    self.last_error={"action":action,"error":failure.code,"scope":failure.scope,
                                     "retry_seconds":failure.wait,"time_ms":int(time.time()*1000)}
                    if failure.scope=="account":self.cooldown=max(self.cooldown,time.monotonic()+failure.wait)
                    elif failure.wait>0:
                        self.route_cooldowns[key]=(time.monotonic()+failure.wait,failure.code)
                        self.route_cooldowns.move_to_end(key)
                        while len(self.route_cooldowns)>64:self.route_cooldowns.popitem(last=False)
                    return failure.status,{"error":failure.code,"retry_seconds":failure.wait,"scope":failure.scope,"action":action}
            finally:
                if not _shared_held:self.shared.release()
        finally:self.lock.release()
