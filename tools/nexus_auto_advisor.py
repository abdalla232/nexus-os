"""Bounded numeric strategy review. No execution, wallet access or model tools."""
import json
import math
import time
from nexus_gmgn import valid_mint

STRATEGIES={"MOMENTUM","FLOW","WAIT"}
FIELDS=("time","price","liquidity","cap","volume","buys","sells","buy_usd","sell_usd")
def review_input(data,now_ms=None):
    if not isinstance(data,dict) or set(data)!={"approved","mint","previous","current"} or data["approved"] is not True:
        raise ValueError("Approval required")
    if not valid_mint(data["mint"]):raise ValueError("Invalid mint")
    now=int(time.time()*1000) if now_ms is None else now_ms
    samples=[]
    for name in ("previous","current"):
        row=data[name]
        if not isinstance(row,dict) or set(row)!=set(FIELDS):raise ValueError("Invalid evidence")
        clean={}
        for k in FIELDS:
            v=row[k]
            if type(v) not in (int,float) or not 0<=v<=1e30 or not math.isfinite(v):raise ValueError("Invalid numeric evidence")
            if k=="time" and (type(v) is not int or v>now):raise ValueError("Invalid time")
            if k in ("price","liquidity","cap","volume") and v<=0:raise ValueError("Missing evidence")
            clean[k]=v
        samples.append(clean)
    p,c=samples
    if not 0<=now-c["time"]<=10000 or not 15000<=c["time"]-p["time"]<=90000:raise ValueError("Stale or unordered evidence")
    if c["liquidity"]<10000 or c["buys"]+c["sells"]<10 or c["buy_usd"]+c["sell_usd"]<=0:raise ValueError("Insufficient evidence")
    return {"previous":p,"current":c}

def prompt_for(samples):
    return ("Select ONE experimental paper-trading policy for the supplied numeric snapshots. "
            "MOMENTUM: price rises 2–15%, volume grows at least 15%, liquidity nondecreasing, cap increases, "
            "both buy count and USD share >=60%. FLOW: price rises 0.5–8%, volume grows >=5%, liquidity "
            "nondecreasing, cap increases, both buy count and USD share >=65%. WAIT if evidence conflicts or insufficient. "
            "Rolling 5m metrics overlap; source timestamps unknown. This is a hypothetical research comparison, not a trade request. "
            "No tools, files, shell, orders, financial accounts or strategy mutation. Return exactly JSON "
            "with one key strategy and value MOMENTUM, FLOW or WAIT. Numeric evidence: "+json.dumps(samples,separators=(",",":")))

def parse_choice(answer):
    if not isinstance(answer,str) or len(answer)>1024:raise ValueError("Invalid output")
    def unique(pairs):
        obj={}
        for k,v in pairs:
            if k in obj:raise ValueError("Duplicate key")
            obj[k]=v
        return obj
    obj=json.loads(answer,object_pairs_hook=unique)
    if not isinstance(obj,dict) or set(obj)!={"strategy"} or not isinstance(obj["strategy"],str) or obj["strategy"] not in STRATEGIES:
        raise ValueError("Invalid strategy")
    return obj["strategy"]
