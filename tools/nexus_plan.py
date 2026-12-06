"""Bounded ordered plans over existing local capabilities. No generated code or arguments."""
import json
import re
from nexus_capabilities import CATALOG

PLAN_ID = "multi_step_plan"
PLAN_MARKER = "NEXUS_PLAN:"
# Public-network reads remain single actions until shared persistent quota handling
# is extended. Memory writes must be last, and are explicitly approved.
PLAN_TOOLS = frozenset(CATALOG) - {"api_anything_read"}


def valid_steps(steps):
    return (isinstance(steps, (tuple, list)) and 2 <= len(steps) <= 3
            and all(isinstance(s, str) and s in PLAN_TOOLS for s in steps)
            and len(set(steps)) == len(steps)
            and ("session_learn" not in steps or steps[-1] == "session_learn")
            and sum(CATALOG[s]["timeout_seconds"] for s in steps) <= 60)


def parse_plan(answer):
    if not isinstance(answer, str) or answer.count(PLAN_MARKER) != 1 or "NEXUS_ACTION:" in answer:
        return None
    lines = answer.rstrip().splitlines()
    if not lines:
        return None
    match = re.fullmatch(r"NEXUS_PLAN: ([a-z_]+(?:,[a-z_]+){1,2})", lines[-1])
    if not match:
        return None
    steps = tuple(match.group(1).split(","))
    return steps if valid_steps(steps) else None


def result_summary(name, status, log):
    """Project trusted fixed-task output; never forward raw provider text to a model."""
    row = {"tool": name, "status": status}
    if status != "COMPLETED":
        row["reason"] = "EXECUTION_NOT_COMPLETED"
        return row
    try:
        data = json.loads(log)
        if not isinstance(data, dict):
            raise ValueError()
    except (ValueError, TypeError):
        return dict(row, status="FAILED", reason="INVALID_RESULT")
    if name == "python_check":
        row["result"] = {k: data.get(k) for k in ("python", "architecture", "json_roundtrip")}
        if data.get("json_roundtrip") is not True:
            row["status"] = "PARTIAL"
    elif name == "tools_check":
        row["result"] = {k: data.get(k) for k in ("bash","python","node","npm","git","codex","clang","java","pkg")}
        if not all(v is True for v in row["result"].values()):
            row["status"] = "PARTIAL"
    elif name == "workspace_check":
        row["result"] = {"write_read": data.get("write_read")}
        if data.get("write_read") is not True:
            row["status"] = "PARTIAL"
    elif name == "api_anything_check":
        row["result"] = {"mcp_initialized":data.get("mcp_initialized"),
                         "upstream_tools_count":data.get("upstream_tools_count"),
                         "site_count":(data.get("result") or {}).get("site_count")}
        if data.get("mcp_initialized") is not True:
            row["status"] = "PARTIAL"
    elif name in ("session_research", "session_learn"):
        result = data.get("result") or {}
        row["result"] = {k:result.get(k) for k in (
            "observed_trades", "verdict", "current_observed_trades", "current_verdict",
            "memory_status", "total_records") if k in result}
        if name == "session_research":
            row["result"]["fills_usd_cents"] = result.get("fills_usd_cents")
            row["result"]["comparison_available"] = result.get("held_out_sol_reference") is not None
            expected = "RESEARCH_READY"
        else:
            row["result"]["history"] = {k:(result.get("history") or {}).get(k) for k in
                ("sessions_in_window", "sessions_with_comparison", "hypothesis", "promotion_allowed")}
            expected = "SAVED"
        if data.get("state") != expected:
            row["status"] = "PARTIAL"
            row["reason"] = data.get("state", "UNKNOWN")
    else:
        return dict(row, status="FAILED", reason="UNKNOWN_TOOL")
    # Keep the entire plan within the existing 4 KiB job-log budget.
    if len(json.dumps(row, ensure_ascii=True)) > 900:
        row.pop("result", None)
        row["summary_omitted"] = True
    return row


def execute_plan(steps, authorize, execute, stopped, checkpoint):
    if not valid_steps(steps):
        raise ValueError("INVALID_PLAN")
    rows = [{"tool":name,"status":"PENDING"} for name in steps]
    def snapshot(state):
        return {"workflow":"multi_step_v1", "state":state, "steps":[dict(r) for r in rows]}
    state = "COMPLETED"
    for i, name in enumerate(steps):
        if stopped():
            state = "STOPPED"
            break
        if not authorize(name):
            rows[i]["status"] = "DENIED"
            state = "FAILED"
            break
        if stopped():
            state = "STOPPED"
            break
        rows[i]["status"] = "RUNNING"
        if not checkpoint(snapshot("RUNNING")):
            state = "FAILED"
            rows[i]["status"] = "NOT_RUN_STORAGE"
            break
        status, log = execute(name)
        rows[i] = result_summary(name, status, log)
        if not checkpoint(snapshot("RUNNING")):
            state = "FAILED"
            break
        if rows[i]["status"] != "COMPLETED":
            state = status if status in ("STOPPED","TIMEOUT") else "FAILED"
            break
    if stopped() and state == "COMPLETED":
        state = "STOPPED"
    for row in rows:
        if row["status"] == "PENDING":
            row["status"] = "NOT_RUN"
    return state, snapshot(state)
