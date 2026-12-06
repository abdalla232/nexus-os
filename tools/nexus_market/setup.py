"""Conservative, read-only scenario research from observed closed candles."""
import math

from .market import STRATEGIES, signal
from .ledger import FEE as LEDGER_FEE, SLIPPAGE as LEDGER_SLIPPAGE

METHOD = "observed-structure-v1"
FEE = float(LEDGER_FEE)
SLIP = float(LEDGER_SLIPPAGE)


def plan_setup(chart, features, current_price, now, *, fresh, security):
    """No forecast probabilities or invented resistance. Never an execution input."""
    candidates = [name for name in STRATEGIES if name != "CASH" and signal(name, features)]
    result = {"method":METHOD,"state":"WAIT","reason":"NO_SIGNAL",
              "candidate_strategies":candidates,"execution_effect":False,
              "probability":None,"price_unit":"SOL/token","frame_seconds":15}
    def wait(reason):
        return dict(result,reason=reason)
    if not fresh or type(current_price) not in (int,float) or not math.isfinite(current_price) or current_price<=0:
        return wait("STALE_OR_INCOMPLETE_EVIDENCE")
    if features.get("risk") or security == "FLAGGED":
        return wait("RISK_FLAGGED")
    if security != "CHECKS_PASS":
        return wait("SECURITY_UNCONFIRMED")
    if not candidates:
        return result
    if chart.get("step_ms") != 15000:
        return wait("INVALID_RESEARCH_FRAME")
    closed = sorted(chart.get("candles",[]),key=lambda c:c["time"])[-6:]
    if len(closed)!=6 or any(b["time"]-a["time"]!=15000 for a,b in zip(closed,closed[1:])):
        return wait("CANDLE_GAPS")
    anchor=closed[-1]
    if not 0<=now-(anchor["time"]+15000)<15000:
        return wait("CANDLE_STALE")
    for row in closed:
        if any(type(row.get(k)) not in (int,float) or not math.isfinite(row[k]) or row[k]<=0 for k in ("open","high","low","close")):
            return wait("CANDLE_INVALID")
        if not row["low"]<=min(row["open"],row["close"])<=max(row["open"],row["close"])<=row["high"]:
            return wait("CANDLE_INVALID")
    if anchor["close"]<=anchor["open"] or anchor["close"]<=closed[-2]["close"]:
        return wait("NO_CLOSED_CONFIRMATION")
    # Reference scenario: a green recovery candle, recent low and previously observed high.
    # This is deliberately not a breakout projection.
    entry_high=anchor["close"]
    entry_low=max(anchor["open"],entry_high*.995)
    stop=min(row["low"] for row in closed[-3:])
    target=max(row["high"] for row in closed[:-1])
    if not 0<stop<entry_low<=entry_high<target:
        return wait("NO_OBSERVED_TARGET")
    entry_cost=entry_high*(1+SLIP)*(1+FEE)
    stop_net=stop*(1-SLIP)*(1-FEE)
    target_net=target*(1-SLIP)*(1-FEE)
    risk=(entry_cost-stop_net)/entry_cost
    reward=(target_net-entry_cost)/entry_cost
    if not 0<risk<=.08 or reward<=0 or reward/risk<1.5:
        return wait("NET_REWARD_RISK_INSUFFICIENT")
    if current_price<stop or current_price>=target:
        return wait("SCENARIO_INVALIDATED")
    return dict(result,state="CONDITIONAL",reason="OBSERVED_RECOVERY_REFERENCE",
                anchor_ms=anchor["time"],entry_low=entry_low,entry_high=entry_high,
                invalidation=stop,target=target,net_risk_pct=100*risk,
                net_reward_pct=100*reward,net_rr=reward/risk,
                current_price=current_price,
                price_in_zone=entry_low<=current_price<=entry_high,
                expires_ms=anchor["time"]+30000,
                fee_each_side_pct=100*FEE,slippage_each_side_pct=100*SLIP)
