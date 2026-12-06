"""Chronological replay with a cash control and paired counterfactuals."""
from bisect import bisect_right
from collections import Counter, defaultdict, deque
from dataclasses import asdict
from decimal import Decimal
import hashlib
import json

from .ledger import FEE, SLIPPAGE, encode
from .market import MAX_AGE, STRATEGIES, VERSION, Trade, evidence, invalidation, signal, trade_order

METHOD = "shrine-observed-replay-3"
MAX_REPLAY_ROWS = 60000
NOTIONAL_SOL = Decimal(".05")


def load_session(db, session):
    row = db.execute("SELECT started_ms,ended_ms FROM sessions WHERE id=?", (session,)).fetchone()
    if not row or not row["ended_ms"] or not 120000 <= row["ended_ms"]-row["started_ms"] <= 3600000:
        raise ValueError("REPLAY_COVERAGE")
    events = []
    for record in db.execute("""SELECT id,mint,pool,wallet,buy,event_ms,seen_ms,tokens,sol
                               FROM observations WHERE session=? ORDER BY seen_ms,id LIMIT ?""",
                             (session, MAX_REPLAY_ROWS+1)):
        event = dict(record)
        event["buy"] = bool(event["buy"])
        events.append(Trade(**event))
    if not events or len(events) > MAX_REPLAY_ROWS:
        raise ValueError("REPLAY_VOLUME")
    coverage = [tuple(x) for x in db.execute(
        "SELECT at_ms,kind,pool FROM coverage WHERE session=? ORDER BY at_ms,id LIMIT 10001", (session,))]
    if not coverage or len(coverage) > 10000:
        raise ValueError("REPLAY_COVERAGE")
    return row["started_ms"], row["ended_ms"], events, coverage


def opportunity_outcomes(samples, end, events, coverage, cases):
    """V17.5-style rejection diagnostics using later observable reference prices."""
    observations = defaultdict(list)
    for row in events:
        observations[row.pool].append(row)
    arrivals = {pool: [row.seen_ms for row in rows] for pool, rows in observations.items()}

    def next_price(pool, stamp, wait):
        start_index = bisect_right(arrivals[pool], stamp)
        for index in range(start_index, len(arrivals[pool])):
            trade = observations[pool][index]
            if trade.seen_ms > min(stamp+wait, end):
                break
            if stamp < trade.event_ms <= trade.seen_ms and trade.seen_ms-trade.event_ms <= MAX_AGE:
                return trade
        return None

    outcomes = Counter()
    net = []
    for stamp, pool in samples:
        entry = next_price(pool, stamp, 5000)
        exit_trade = None
        payload = {}
        if entry is None:
            status = "NO_ENTRY_PRICE"
        elif entry.seen_ms+60000 >= end:
            status = "SESSION_END"
        else:
            exit_trade = next_price(pool, entry.seen_ms+60000, 10000)
            if exit_trade is None:
                status = "NO_EXIT_PRICE"
            elif any(stamp < at <= exit_trade.seen_ms and kind in {"CONNECT", "DISCONNECT", "CONNECT_ERROR", "STOP"}
                     for at, kind, _ in coverage):
                status = "CONNECTION_GAP"
            else:
                status = "EVALUATED"
                ratio = Decimal(str(exit_trade.price))/Decimal(str(entry.price))
                result = float(ratio*(1-SLIPPAGE)*(1-FEE)/((1+SLIPPAGE)*(1+FEE))-1)
                net.append(result)
                payload = dict(net_return=result, entry_trade=entry.id, exit_trade=exit_trade.id,
                               entry_print_sol=entry.sol, exit_print_sol=exit_trade.sol)
        outcomes[status] += 1
        if cases is not None:
            cases.append(("MOMENTUM", pool, stamp, status, dict(payload, reason="THESIS_UNCONFIRMED")))
    return dict(sampled=len(samples), outcomes=dict(outcomes),
                mean_net_return=sum(net)/len(net) if net else None)


def replay(start, end, events, coverage, cases=None):
    accounts = {name: defaultdict(dict) for name in STRATEGIES}
    connected = {}
    windows = defaultdict(deque)
    stream = iter(events)
    trade = next(stream, None)
    health = iter(coverage)
    update = next(health, None)
    closed = {name: [] for name in STRATEGIES}
    opportunities = Counter()
    rejected = {}
    samples = []
    for now in range(start, end+1, 1000):
        while update and update[0] <= now:
            at, kind, pool = update
            if kind in {"CONNECT", "DISCONNECT", "CONNECT_ERROR", "STOP"}:
                connected.clear()
                windows.clear()
                for state in accounts.values():
                    for account in state.values():
                        account.pop("pending", None)
            elif kind == "SUB_ACK":
                connected[pool] = at
            update = next(health, None)
        while trade and trade.seen_ms <= now:
            if trade.pool in connected and trade.event_ms >= max(start, connected[trade.pool]):
                windows[trade.pool].append(trade)
            trade = next(stream, None)
        for pool, rows in windows.items():
            while rows and rows[0].seen_ms < now-60000:
                rows.popleft()
            mark = max(rows, key=trade_order, default=None)
            if not mark or now-mark.event_ms > MAX_AGE:
                continue
            f = evidence(rows, now)
            for name in STRATEGIES[:-1]:
                account = accounts[name][pool]
                position = account.get("position")
                pending = account.get("pending")
                if pending and now-pending[0] > MAX_AGE:
                    account.pop("pending")
                    pending = None
                if position:
                    fraction = (Decimal(str(mark.price))/position[0]
                                * (1-SLIPPAGE)*(1-FEE)/((1+SLIPPAGE)*(1+FEE)))
                    if pending and mark.event_ms > pending[0] and Decimal(str(mark.sol))*Decimal(".25") >= NOTIONAL_SOL*fraction:
                        closed[name].append((position[1], pool, float(fraction-1), position[2], mark.id))
                        account.clear()
                        account["cooldown"] = now+15000
                    elif not pending and (invalidation(f) or fraction <= Decimal(".92")):
                        account["pending"] = (now, "EXIT")
                    continue
                if now-max(start, connected[pool]) < 60000 or now < account.get("cooldown", 0):
                    continue
                if not signal(name, f):
                    if (name == "MOMENTUM" and not pending and f["n"] >= 20 and not f["risk"]
                            and f["quick"] is not None and f["slow"] is not None
                            and now-rejected.get(pool, start-75000) >= 75000):
                        rejected[pool] = now
                        samples.append((now, pool))
                    account.pop("pending", None)
                    continue
                if pending and mark.event_ms > pending[0] and Decimal(str(mark.sol))*Decimal(".25") >= NOTIONAL_SOL:
                    account["position"] = (Decimal(str(mark.price)), now, mark.id)
                    account.pop("pending")
                    opportunities[name] += 1
                elif not pending:
                    account["pending"] = (now, "ENTER")

    metrics = {}
    for name, trades in closed.items():
        returns = [x[2] for x in trades]
        value, peak, drawdown = 0.0, 0.0, 0.0
        for result in returns:
            value += result
            peak = max(peak, value)
            drawdown = max(drawdown, peak-value)
        metrics[name] = dict(closed=len(trades), mean_net_return=sum(returns)/len(returns) if returns else None,
                             net_return_sum=value, drawdown_return_sum=drawdown,
                             open=sum("position" in account for account in accounts[name].values()),
                             entries=opportunities[name])
    baseline = {(at, pool): value for at, pool, value, _, _ in closed["MOMENTUM"]}
    counterfactuals = {}
    for name in STRATEGIES[1:]:
        alternative = {(at, pool): (value, entry_id, exit_id) for at, pool, value, entry_id, exit_id in closed[name]}
        paired = [trade[0]-baseline[key] for key, trade in alternative.items() if key in baseline]
        missed = [trade[0] for key, trade in alternative.items() if key not in baseline]
        omitted = [value for key, value in baseline.items() if key not in alternative]
        if cases is not None:
            for (stamp, pool), (net, entry_id, exit_id) in alternative.items():
                reference = baseline.get((stamp, pool))
                cases.append((name, pool, stamp, "PAIRED" if reference is not None else "ALTERNATE_ONLY",
                              dict(baseline_net=reference, alternate_net=net, entry_trade=entry_id, exit_trade=exit_id)))
            for (stamp, pool), net in baseline.items():
                if (stamp, pool) not in alternative:
                    cases.append((name, pool, stamp, "BASELINE_ONLY",
                                  dict(baseline_net=net, alternate_net=None)))
        counterfactuals[name] = dict(paired_closed=len(paired), paired_net_delta=sum(paired),
                                    alternate_only_closed=len(missed), alternate_only_net=sum(missed),
                                    baseline_only_closed=len(omitted), baseline_only_net=sum(omitted),
                                    cash_control_delta=-metrics["MOMENTUM"]["net_return_sum"] if name == "CASH" else None)
    missed_opportunities = opportunity_outcomes(samples, end, events, coverage, cases)
    return dict(metrics=metrics, counterfactuals=counterfactuals, rejected_entry_diagnostic=missed_opportunities)


def experiment(ledger, session, now):
    with ledger.transaction() as db:
        start, end, events, coverage = load_session(db, session)
    split = start+((end-start)//2000)*1000
    fingerprint = hashlib.sha256()
    for event in events:
        fingerprint.update(encode(asdict(event)).encode())
    fingerprint.update(encode(coverage).encode())
    trace = fingerprint.hexdigest()
    identity = hashlib.sha256(encode([session, trace, METHOD, VERSION]).encode()).hexdigest()
    partitions = {"development": (start, split-1), "held_out": (split, end)}
    cases = {name: [] for name in partitions}
    result = dict(id=identity, method=METHOD, version=VERSION, input_hash=trace, observed_trades=len(events),
                  notional_sol=float(NOTIONAL_SOL), fee=float(FEE), slippage=float(SLIPPAGE))
    for phase, (left, right) in partitions.items():
        result[phase] = replay(left, right, events, coverage, cases[phase])
    with ledger.transaction() as db:
        db.execute("INSERT OR IGNORE INTO experiments VALUES(?,?,?,?,?)", (identity, session, METHOD, now, encode(result)))
        db.executemany("INSERT OR IGNORE INTO experiment_cases VALUES(?,?,?,?,?,?,?)",
                       [(identity, phase, strategy, pool, stamp, kind, encode(details))
                        for phase, rows in cases.items() for strategy, pool, stamp, kind, details in rows])
    return result


def codex_brief(result):
    # Only fixed labels and aggregate scalars from our replay cross the Codex boundary.
    compact = {key: result[key] for key in ("method", "version", "observed_trades", "notional_sol", "fee", "slippage")}
    compact["development"] = result["development"]["metrics"]
    compact["held_out"] = result["held_out"]
    prefix = (
        "Review this Nexus paper-only chronological replay. The input is aggregate simulator data. "
        "Propose at most one bounded strategy hypothesis and its falsification test. Assess sample size, "
        "coverage, costs, missing vault/FX evidence and held-out performance. Do not use tools, "
        "execute anything, or suggest live orders. A response is research only and cannot activate a strategy.\n"
    )
    brief_fields = ("paired_closed", "paired_net_delta", "alternate_only_closed", "baseline_only_closed")
    compact["rejected_entries"] = result["held_out"].get("rejected_entry_diagnostic", {})
    compact["held_out_counterfactuals"] = {
        name: {key: row[key] for key in brief_fields}
        for name, row in result["held_out"]["counterfactuals"].items()
    }
    # Keep both partitions and the held-out comparisons within the existing chat prompt budget.
    return prefix + json.dumps(compact, separators=(",", ":"), default=str)
