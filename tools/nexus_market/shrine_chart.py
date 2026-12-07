"""Read-only native quote charts. Provider candles are never paper fills."""
import math
from collections import defaultdict
from .market import FRAMES, trade_order

def history_bars(raw, now):
    """Reject zero/partial/malformed candles. Provider volume unit is unspecified."""
    if not isinstance(raw,list) or len(raw)>60:
        raise ValueError("SHRINE_HISTORY_SCHEMA")
    result={}
    end=now//1000*1000
    for row in raw:
        if not isinstance(row,list) or len(row)!=6:
            continue
        t,o,h,l,c,v=row
        if type(t) is not int or t%1000 or not end-120000<=t<end:
            continue
        if not all(type(x) in (float,int) and math.isfinite(x) and 0<x<=1e18 for x in (o,h,l,c)):
            continue
        if not l<=min(o,c)<=max(o,c)<=h:
            continue
        if type(v) not in (int,float) or not math.isfinite(v) or not 0<=v<=1e18:
            continue
        result[t]={"time":t,"open":o,"high":h,"low":l,"close":c,"provider_volume":v,"origin":"HISTORY"}
    return result

def native_chart(events, historical, now, frame, quote_mint, count=60):
    if frame not in FRAMES:raise ValueError("INVALID_FRAME")
    step=frame*1000
    end=now//step*step
    start=end-count*step
    # History may overlap restored/live events. Use one source per second,
    # prefer the provider's completed second over possibly partial observed trades.
    seconds={t:dict(row) for t,row in historical.items() if start<=t<now//1000*1000}
    live=defaultdict(list)
    for t in sorted(events,key=trade_order):
        if start<=t.event_ms<=now and t.seen_ms<=now:
            live[t.event_ms//1000*1000].append(t)
    for t,trades in live.items():
        if t in seconds:continue
        prices=[trade.price for trade in trades]
        # The existing Trade.sol storage field means native quote here ONLY.
        # This module is never imported by the paper execution engine.
        seconds[t]={"time":t,"open":prices[0],"high":max(prices),"low":min(prices),
                    "close":prices[-1],"volume_quote":sum(x.sol for x in trades),"origin":"OBSERVED"}
    groups=defaultdict(list)
    for t,row in sorted(seconds.items()):
        groups[t//step*step].append(row)
    closed=[];forming=None
    for t,rows in groups.items():
        origins={x["origin"] for x in rows}
        row={"time":t,"open":rows[0]["open"],"high":max(x["high"] for x in rows),
             "low":min(x["low"] for x in rows),"close":rows[-1]["close"],
             "origin":next(iter(origins)) if len(origins)==1 else "MIXED",
             "observed_seconds":len(rows)}
        # Historical provider volume unit is not documented. Never sum it with
        # native quote volume or claim that missing volume equals zero.
        if origins=={"OBSERVED"}:
            row["volume_quote"]=sum(x["volume_quote"] for x in rows)
        elif origins=={"HISTORY"}:
            row["provider_volume"]=sum(x["provider_volume"] for x in rows)
        if t<end:closed.append(row)
        elif t==end:forming=row
    return {"frame":f"{frame}s","step_ms":step,"expected_count":count,
            "window_start_ms":start,"window_end_ms":end,"missing_count":count-len(closed),
            "candles":closed,"forming":forming,"quote_mint":quote_mint,
            "volume_unit":"NATIVE_QUOTE_OBSERVED_ONLY","history_volume_unit":"PROVIDER_UNSPECIFIED",
            "coverage":"PARTIAL_SECONDS_POSSIBLE"}
