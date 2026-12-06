"""Versioned research knowledge store. No strategy mutation or model training."""
import json
import os
import sqlite3
import time
from collections import Counter
from pathlib import Path

from nexus_core import review_latest

MAX_RECORDS = 1000
HISTORY_LIMIT = 20
STRATEGIES = ("MOMENTUM", "WALLET_CONFIRM", "PULLBACK_RECOVERY", "CASH")
SCHEMA = """CREATE TABLE IF NOT EXISTS research_memory(
    session TEXT NOT NULL, method TEXT NOT NULL, policy TEXT NOT NULL,
    saved_ms INTEGER NOT NULL, compared INTEGER NOT NULL CHECK(compared IN (0,1)),
    evidence TEXT NOT NULL, PRIMARY KEY(session,method,policy))"""


def summarize(records):
    reasons = Counter()
    coverage = Counter()
    closed = Counter()
    evaluated = 0
    compared = 0
    for report in records:
        for reason in report["top_reasons"]:
            reasons[reason["reason"]] += reason["count"]
        coverage.update(report["coverage_events"])
        replay = report["held_out_sol_reference"]
        if replay is not None:
            compared += 1
            for name in STRATEGIES:
                if name in replay:
                    closed[name] += replay[name]["closed"]
        diagnostic = report["rejected_entry_diagnostic"]
        if diagnostic is not None:
            evaluated += diagnostic.get("outcomes", {}).get("EVALUATED", 0)
    if not compared:
        hypothesis = "COLLECT_COMPARABLE_RECORDINGS"
        test = "Compare fixed strategies on new chronological recordings with adequate coverage."
    elif not sum(closed.values()):
        hypothesis = "INSPECT_ENTRY_GATES"
        test = "Measure signal and execution rejection reasons on fresh recordings before changing any gate."
    else:
        hypothesis = "TEST_REPRODUCIBILITY"
        test = "Check whether observed strategy outcomes repeat on new untouched recordings after costs."
    return {
        "sessions_in_window": len(records), "sessions_with_comparison": compared,
        "closed_reference_trades": dict(closed), "evaluated_rejected_samples": evaluated,
        "top_recorded_reasons": [{"reason": k, "ticks": v} for k, v in reasons.most_common(3)],
        "recorded_disconnects": coverage["DISCONNECT"], "hypothesis": hypothesis,
        "falsification_task": test, "promotion_allowed": False,
    }


def learn_latest(source, memory):
    workflow = review_latest(source)
    report = workflow.get("result")
    if report is None:
        return {"workflow": "session_memory_v1", "state": "BLOCKED",
                "steps": workflow["steps"], "result": None}

    path = Path(memory)
    path.parent.mkdir(mode=0o700, parents=True, exist_ok=True)
    if path.parent.is_symlink() or path.is_symlink():
        raise ValueError("MEMORY_PATH")
    fd = os.open(path, os.O_CREAT | os.O_NOFOLLOW | os.O_RDWR, 0o600)
    os.close(fd)
    key = (report["session"], report["replay_method"], report["policy_version"])
    compared = int(report["held_out_sol_reference"] is not None)
    # Store aggregate evidence only; no prompts, wallet addresses or raw trades.
    payload = json.dumps(report, separators=(",", ":"), allow_nan=False)
    if len(payload.encode("utf-8")) > 8192:
        raise ValueError("MEMORY_RECORD_LIMIT")
    db = sqlite3.connect(path, timeout=2, isolation_level=None)
    try:
        db.execute(SCHEMA)
        db.execute("BEGIN IMMEDIATE")
        old = db.execute("SELECT compared FROM research_memory WHERE session=? AND method=? AND policy=?", key).fetchone()
        total = db.execute("SELECT COUNT(*) FROM research_memory").fetchone()[0]
        if old is None:
            if total >= MAX_RECORDS:
                raise ValueError("MEMORY_FULL")
            db.execute("INSERT INTO research_memory VALUES(?,?,?,?,?,?)",
                       (*key, time.time_ns()//1000000, compared, payload))
            saved = "NEW"
            total += 1
        elif old[0] == 0 and compared:
            db.execute("UPDATE research_memory SET compared=1,evidence=? WHERE session=? AND method=? AND policy=?",
                       (payload, *key))
            saved = "UPGRADED"
        else:
            saved = "ALREADY_SAVED"
        records = [json.loads(r[0]) for r in db.execute(
            """SELECT evidence FROM research_memory WHERE method=? AND policy=?
               ORDER BY saved_ms DESC, session DESC LIMIT ?""", (*key[1:], HISTORY_LIMIT))]
        # Include only a compatible, bounded research cohort. No averaging of
        # USD ledger P&L with SOL reference returns or profitability claims.
        summary = summarize(records)
        db.commit()
    except BaseException:
        db.rollback()
        raise
    finally:
        db.close()

    return {"workflow": "session_memory_v1", "state": "SAVED",
            "steps": workflow["steps"] + [{"name": "save_memory", "state": saved},
                                           {"name": "retrieve_history", "state": "DONE"}],
            "result": {"memory_status": saved, "total_records": total,
                       "policy_version": key[2], "replay_method": key[1],
                       "current_observed_trades": report["observed_trades"],
                       "current_verdict": report["verdict"], "history": summary}}
