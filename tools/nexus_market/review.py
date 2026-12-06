"""Read-only, session-scoped review of observed paper trading evidence."""
import json


def session_report(db, session):
    row = db.execute("""SELECT id,mints,strategy,started_ms,ended_ms,state
                        FROM sessions WHERE id=? AND state!='ARCHIVE'""", (session,)).fetchone()
    if row is None or row["ended_ms"] is None:
        raise ValueError("REVIEW_SESSION_UNAVAILABLE")
    report = dict(row)
    report["mints"] = json.loads(row["mints"])
    report["duration_ms"] = row["ended_ms"] - row["started_ms"]
    report["observed_trades"] = db.execute(
        "SELECT COUNT(*) FROM observations WHERE session=?", (session,)).fetchone()[0]
    report["decisions"] = dict(db.execute(
        "SELECT action,COUNT(*) FROM decisions WHERE session=? GROUP BY action", (session,)).fetchall())
    report["reasons"] = [dict(r) for r in db.execute(
        """SELECT action,reason,COUNT(*) AS count FROM decisions WHERE session=?
           GROUP BY action,reason ORDER BY count DESC,action,reason LIMIT 12""", (session,))]
    report["coverage_events"] = dict(db.execute(
        "SELECT kind,COUNT(*) FROM coverage WHERE session=? GROUP BY kind", (session,)).fetchall())
    fills = db.execute("""SELECT COUNT(CASE WHEN side='BUY' THEN 1 END) AS entries,
                         COUNT(CASE WHEN side='SELL' THEN 1 END) AS exits,
                         COUNT(CASE WHEN side='SELL' AND pnl>0 THEN 1 END) AS wins,
                         COUNT(CASE WHEN side='SELL' AND pnl<0 THEN 1 END) AS losses,
                         COUNT(CASE WHEN side='SELL' AND pnl=0 THEN 1 END) AS flat,
                         COALESCE(SUM(CASE WHEN side='SELL' THEN pnl END),0) AS realized_cents
                         FROM fills WHERE session=?""", (session,)).fetchone()
    report["fills"] = dict(fills)
    # A close may settle a position opened in an earlier session. Attribute its
    # realized P&L to the closing session only; do not imply all entries closed.
    report["fills"]["attribution"] = "CLOSE_SESSION"
    report["open_at_review"] = db.execute("SELECT COUNT(*) FROM positions").fetchone()[0]
    # Do not call missing observations a missed trade. Use the existing replay
    # diagnostic, tied to this exact session, when available.
    experiment = db.execute(
        "SELECT result FROM experiments WHERE session=? ORDER BY rowid DESC LIMIT 1", (session,)).fetchone()
    report["comparison"] = None
    if experiment:
        result = json.loads(experiment[0])
        held = result["held_out"]
        report["comparison"] = {
            "id": result["id"], "method": result["method"], "version": result["version"],
            "observed_trades": result["observed_trades"], "held_out": held["metrics"],
            "rejected_entry_diagnostic": held["rejected_entry_diagnostic"],
            "unit": "SOL_REFERENCE_RETURN", "notional_sol": result["notional_sol"]}
    report["replay_eligible"] = (120000 <= report["duration_ms"] <= 3600000
        and 0 < report["observed_trades"] <= 60000
        and 0 < sum(report["coverage_events"].values()) <= 10000)
    return report


def review_brief(report):
    """Fixed aggregate-only evidence. Never include wallet metadata or raw text."""
    # Explicitly bound reason list and omit the mint addresses/identifiers.
    compact = {key: report[key] for key in ("strategy", "state", "duration_ms",
        "observed_trades", "decisions", "reasons", "coverage_events", "fills",
        "open_at_review", "comparison")}
    return (
        "Review this completed Nexus paper-only session in Arabic. Explain why the engine "
        "entered or waited, the realized P&L of closes in USD cents (including possible "
        "carried positions), data limitations and whether the same-session chronological "
        "SOL reference replay supports one testable hypothesis. Separate decision ticks "
        "from independent opportunities. Missing comparison is unknown, not zero. "
        "Open-at-review is current, not a historical snapshot. Do not execute tools, "
        "activate strategies, suggest live orders or claim profitability. "
        "Provide a concise diagnosis and one falsification test.\n"
        + json.dumps(compact, separators=(",", ":"), allow_nan=False)
    )
