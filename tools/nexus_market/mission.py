"""Fixed, approved token goals over the existing paper engine."""
import json

GOALS = {"observe":"CASH","paper":"MOMENTUM"}


def security_check(code, row, mint):
    if code != 200 or not isinstance(row,dict) or row.get("address") != mint or row.get("source") != "GMGN" or row.get("action") != "security":
        return {"state":"UNKNOWN","reason":"SECURITY_READ_UNAVAILABLE"}
    m=row.get("metrics")
    if not isinstance(m,dict):
        return {"state":"UNKNOWN","reason":"SECURITY_SCHEMA"}
    flags={k:m.get(k) for k in ("is_honeypot","is_wash_trading","renounced_mint","renounced_freeze_account")}
    if flags["is_honeypot"]=="yes" or flags["is_wash_trading"] is True or flags["renounced_mint"] is False or flags["renounced_freeze_account"] is False:
        state="FLAGGED"
    elif flags["is_honeypot"]=="no" and flags["is_wash_trading"] is False and flags["renounced_mint"] is True and flags["renounced_freeze_account"] is True:
        state="CHECKS_PASS"
    else:
        state="UNKNOWN"
    return {"state":state,"flags":flags,"retrieved_ms":row.get("retrieved_ms"),"scope":"PROVIDER_FLAGS_ONLY_NOT_SAFETY_GUARANTEE"}


def mission_status(db, session):
    row=db.execute("SELECT goal,security,summary FROM missions WHERE session=?", (session,)).fetchone()
    if row is None:
        return None
    return {"session":session,"goal":row[0],"security":json.loads(row[1]),
            "summary":json.loads(row[2]) if row[2] else None,
            "policy":GOALS[row[0]],"paper_only":True}


def finalize_mission(db, session, report, social, *, quote=None, failure=None):
    mission=mission_status(db,session)
    if mission is None:
        return
    summary={"state":"RECORDED","duration_ms":report["duration_ms"],"session_state":report["state"],
             "observed_trades":report["observed_trades"],"decisions":report["decisions"],
             "fills":report["fills"],"top_reasons":report["reasons"][:5],
             "open_at_review":report["open_at_review"],
             "replay_eligible":report["replay_eligible"],"social":social,
             "promotion_allowed":False,"failure":failure,
             "quote_observation":{k:v for k,v in quote.items() if k!="chart"} if quote else None}
    db.execute("UPDATE missions SET summary=? WHERE session=? AND summary IS NULL",
               (json.dumps(summary,allow_nan=False,separators=(",",":")),session))
