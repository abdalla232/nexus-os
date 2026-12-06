"""Nexus Core v1: one fixed research workflow, no generated code or arbitrary paths."""
import sqlite3
from pathlib import Path

from nexus_market.review import session_report
from nexus_market.research import load_session, replay, METHOD
from nexus_market.market import VERSION

MAX_OBS = 4000
MAX_DURATION = 900000


def evaluate(report, comparison):
    if not report["observed_trades"]:
        return "NO_OBSERVATIONS"
    if not comparison:
        return "COMPARISON_UNAVAILABLE"
    if not any(row["closed"] for name, row in comparison.items() if name != "CASH"):
        return "NO_CLOSED_REPLAY_TRADES"
    return "RESEARCH_ONLY_INSUFFICIENT_FOR_PROMOTION"


def review_latest(path):
    steps = []
    result = {"workflow": "session_research_v1", "steps": steps, "result": None}
    def step(name, state):
        steps.append({"name": name, "state": state})
    def blocked(reason):
        step("select_session", reason)
        result["state"] = "BLOCKED"
        return result

    path = Path(path)
    if not path.is_file() or path.is_symlink():
        return blocked("NO_RECORDING")
    # Open a consistent read-only snapshot; never initialize or migrate the ledger.
    db = sqlite3.connect(path.resolve().as_uri() + "?mode=ro", uri=True, timeout=2)
    db.row_factory = sqlite3.Row
    try:
        db.execute("PRAGMA query_only=ON")
        db.execute("BEGIN")
        if db.execute("SELECT 1 FROM sessions WHERE ended_ms IS NULL LIMIT 1").fetchone():
            return blocked("SESSION_ACTIVE")
        row = db.execute("SELECT id FROM sessions WHERE state!='ARCHIVE' ORDER BY rowid DESC LIMIT 1").fetchone()
        if not row:
            return blocked("NO_COMPLETED_SESSION")
        session = row[0]
        step("select_session", "DONE")
        report = session_report(db, session)
        step("read_evidence", "DONE")
        stored = report["comparison"]
        comparison = diagnostic = None
        if stored and stored["method"] == METHOD and stored["version"] == VERSION:
            comparison = stored["held_out"]
            diagnostic = stored["rejected_entry_diagnostic"]
            step("compare_strategies", "REUSED_SAME_SESSION")
        elif report["replay_eligible"] and report["observed_trades"] <= MAX_OBS and report["duration_ms"] <= MAX_DURATION:
            start, end, events, coverage = load_session(db, session)
            split = start + ((end-start)//2000)*1000
            # Fixed strategies, chronological held-out half; no parameter selection.
            held = replay(split, end, events, coverage)
            comparison = held["metrics"]
            diagnostic = held["rejected_entry_diagnostic"]
            step("compare_strategies", "HELD_OUT_REPLAY")
        else:
            step("compare_strategies", "SKIPPED_COVERAGE_OR_LIMIT")
        verdict = evaluate(report, comparison)
        step("evaluate", verdict)
        result["state"] = "RESEARCH_READY" if comparison is not None else "PARTIAL"
        result["result"] = {
            "session": session, "strategy": report["strategy"], "session_state": report["state"],
            "duration_ms": report["duration_ms"], "observed_trades": report["observed_trades"],
            "decisions": report["decisions"], "top_reasons": report["reasons"][:5],
            "coverage_events": report["coverage_events"], "fills_usd_cents": report["fills"],
            "open_at_review": report["open_at_review"],
            "held_out_sol_reference": comparison, "rejected_entry_diagnostic": diagnostic,
            "replay_method": METHOD, "policy_version": VERSION, "verdict": verdict,
            "promotion_allowed": False,
        }
        return result
    finally:
        db.close()
