"""Shrine event normalization, observed candles and versioned market evidence."""
from collections import defaultdict
from dataclasses import dataclass
import hashlib
import json
import math
from statistics import median

from nexus_gmgn import ALPHABET, valid_mint

FRAMES = (1, 5, 15, 30)
STRATEGIES = ("MOMENTUM", "WALLET_CONFIRM", "PULLBACK_RECOVERY", "CASH")
VERSION = "nexus-shrine-1"
MAX_AGE = 5000


def positive(value):
    if type(value) not in (int, float) or not 1e-24 <= value <= 1e18:
        raise ValueError("INVALID_AMOUNT")
    return float(value)


@dataclass(frozen=True)
class Trade:
    id: str
    mint: str
    pool: str
    wallet: str
    buy: bool
    event_ms: int
    seen_ms: int
    tokens: float
    sol: float

    @property
    def price(self):
        return self.sol / self.tokens


def shrine_trade(raw, pools, seen_ms, *, historical=False):
    pool = raw.get("pool")
    mint = raw.get("mint")
    wallet = raw.get("wallet")
    signature = raw.get("signature")
    timestamp = raw.get("timestamp")
    side = raw.get("is_buy")
    if (
        not valid_mint(pool) or not valid_mint(mint) or pools.get(pool) != mint
        or not valid_mint(wallet) or raw.get("protocol") != "PUMPSWAP"
        or type(side) is not bool or type(timestamp) is not int
        or not isinstance(signature, str) or not 64 <= len(signature) <= 88
        or any(c not in ALPHABET for c in signature)
    ):
        raise ValueError("INVALID_TRADE")
    event_ms = timestamp * 1000
    if not 0 < event_ms <= seen_ms or (not historical and seen_ms - event_ms > MAX_AGE):
        raise ValueError("STALE_TRADE")
    tokens = positive(raw.get("token_amount"))
    sol = positive(raw.get("quote_amount"))
    key = json.dumps((pool, signature, wallet, side, timestamp, tokens, sol))
    return Trade(hashlib.sha256(key.encode()).hexdigest(), mint, pool, wallet, side,
                 event_ms, seen_ms, tokens, sol)


def candles(events, now, frame, count=60):
    if frame not in FRAMES or not 1 <= count <= 60:
        raise ValueError("INVALID_FRAME")
    step = frame * 1000
    end = now // step * step
    start = end - step * count
    buckets = defaultdict(list)
    visible = (t for t in events if start <= t.event_ms <= now and t.seen_ms <= now)
    for trade in sorted(visible, key=trade_order):
        buckets[trade.event_ms // step * step].append(trade)
    rows = []
    for bucket, trades in buckets.items():
        prices = [t.price for t in trades]
        rows.append(dict(time=bucket, open=prices[0], high=max(prices), low=min(prices),
                         close=prices[-1], volume_tokens=sum(t.tokens for t in trades)))
    closed = [row for row in rows if row["time"] < end]
    return dict(frame=f"{frame}s", step_ms=step, expected_count=count, candles=closed,
                window_start_ms=start, window_end_ms=end, missing_count=count-len(closed),
                forming=next((row for row in rows if row["time"] == end), None))


def trade_order(trade):
    return trade.event_ms, trade.seen_ms, trade.id


def flow(trades):
    wallets = defaultdict(lambda: [0.0, 0.0])
    buys = sells = 0
    for trade in trades:
        wallets[trade.wallet][0 if trade.buy else 1] += trade.sol
        buys += int(trade.buy)
        sells += int(not trade.buy)
    buy_sol = sum(v[0] for v in wallets.values())
    sell_sol = sum(v[1] for v in wallets.values())
    total = buy_sol + sell_sol
    return dict(n=len(trades), buys=buys, sells=sells, cvd=buy_sol-sell_sol,
                buy_pct=100*buy_sol/total if total else None, wallets=len(wallets),
                net_buyers=sum(b > s for b, s in wallets.values()),
                sell_only=sum(s > 0 and b == 0 for b, s in wallets.values()),
                direction_pct=100*sum(abs(b-s) for b, s in wallets.values())/total if total else None,
                wallet_concentration=max((sum(v) for v in wallets.values()), default=0)/total if total else None)


def change(previous, recent, min_previous, min_recent):
    if len(previous) < min_previous or len(recent) < min_recent:
        return None
    return 100*(median(t.price for t in recent)/median(t.price for t in previous)-1)


def evidence(events, now):
    trades = [t for t in events if now-60000 < t.event_ms <= now and t.seen_ms <= now]
    fast = [t for t in trades if t.event_ms > now-5000]
    recent = [t for t in trades if t.event_ms > now-10000]
    slow_change = change([t for t in trades if t.event_ms <= now-10000], recent, 5, 3)
    fast_change = change([t for t in trades if now-30000 < t.event_ms <= now-5000], fast, 3, 1)
    summary = flow(trades)
    fast_buy_pct = flow(fast)["buy_pct"]
    buy_pct = summary["buy_pct"]
    risk = (
        (fast_change is not None and fast_change <= -12 and fast_buy_pct is not None and fast_buy_pct <= 35)
        or (slow_change is not None and slow_change <= -8 and buy_pct is not None
            and buy_pct <= 30 and summary["sell_only"] >= 5 and summary["n"] >= 20)
    )
    if risk:
        regime = "DISTRIBUTION"
    elif slow_change is None or fast_change is None or summary["n"] < 20:
        regime = "UNKNOWN"
    elif slow_change >= 1 and fast_change > 0 and buy_pct >= 58:
        regime = "ACCUMULATION"
    elif slow_change < -1:
        regime = "PULLBACK"
    else:
        regime = "RANGE"
    rows = candles(trades, now, 1)["candles"]
    # OBV uses closed observed bars and base-token volume. Gaps remain visible in the chart.
    obv = sum(math.copysign(right["volume_tokens"], right["close"]-left["close"])
              for left, right in zip(rows, rows[1:]) if right["close"] != left["close"])
    return dict(summary, slow=slow_change, quick=fast_change, risk=risk, regime=regime,
                obv=obv if len(rows) >= 2 else None,
                vwap=sum(t.sol for t in trades)/sum(t.tokens for t in trades) if trades else None)


def signal(strategy, f):
    slow, quick, buy_pct = f["slow"], f["quick"], f["buy_pct"]
    if f["n"] < 20 or None in (slow, quick, buy_pct) or f["risk"] or f["buys"] <= f["sells"]:
        return False
    if strategy == "MOMENTUM":
        return slow >= 2 and quick > 0 and buy_pct >= 60
    if strategy == "WALLET_CONFIRM":
        return slow >= 1 and quick > 0 and buy_pct >= 58 and f["net_buyers"] >= 5 and f["direction_pct"] >= 35
    if strategy == "PULLBACK_RECOVERY":
        return -8 <= slow <= -1 and quick >= 1 and f["cvd"] > 0 and buy_pct >= 55
    return False


def invalidation(f):
    if f["risk"]:
        return "MARKET_RISK"
    if f["quick"] is not None and f["buy_pct"] is not None and f["quick"] < 0 and f["buy_pct"] < 48:
        return "DEMAND_WEAKENED"
    return None
