"""Bounded ordered plans over existing local capabilities. No generated code or arguments."""
import json
import re
from nexus_capabilities import CATALOG

PLAN_ID = "multi_step_plan"
PLAN_MARKER = "NEXUS_PLAN:"
ADAPT_MARKER = "NEXUS_ADAPT:"
# A partial outcome can only trigger a read-only diagnostic, not a memory write.
PARTIAL_TOOLS = frozenset({"python_check", "tools_check", "api_anything_check"})
# Public-network reads remain single actions until shared persistent quota handling
# is extended. Memory writes must be last, and are explicitly approved.
PLAN_TOOLS = frozenset(CATALOG) - {"api_anything_read"}


def valid_adaptive(steps):
    return (isinstance(steps, (tuple, list)) and len(steps) == 3
            and all(isinstance(s, str) and s in PLAN_TOOLS for s in steps)
            and len(set(steps)) == 3 and steps[0] != "session_learn"
            and steps[2] in PARTIAL_TOOLS
            and CATALOG[steps[0]]["timeout_seconds"] + max(CATALOG[s]["timeout_seconds"] for s in steps[1:]) <= 60)


def parse_adaptive(answer):
    if (not isinstance(answer, str) or answer.count(ADAPT_MARKER) != 1
            or PLAN_MARKER in answer or "NEXUS_ACTION:" in answer):
        return None
    lines = answer.rstrip().splitlines()
    if not lines:
        return None
    match = re.fullmatch(r"NEXUS_ADAPT: ([a-z_]+,[a-z_]+,[a-z_]+)", lines[-1])
    if not match:
        return None
    steps = tuple(match.group(1).split(","))
    return steps if valid_adaptive(steps) else None


def valid_steps(steps):
    return (isinstance(steps, (tuple, list)) and 2 <= len(steps) <= 3
            and all(isinstance(s, str) and s in PLAN_TOOLS for s in steps)
            and len(set(steps)) == len(steps)
            and ("session_learn" not in steps or steps[-1] == "session_learn")
            and sum(CATALOG[s]["timeout_seconds"] for s in steps) <= 60)


def parse_plan(answer):
    if not isinstance(answer, str) or answer.count(PLAN_MARKER) != 1 or "NEXUS_ACTION:" in answer or ADAPT_MARKER in answer:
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
    elif name == "project_syntax_check":
        row["result"] = {k:data.get(k) for k in ("files","bytes","syntax_errors","complete")}
        if data.get("complete") is not True or type(data.get("files")) is not int or data["files"]<1 or data.get("syntax_errors")!=0:
            row["status"]="PARTIAL"
    elif name == "project_regression_check":
        row["result"] = {k:data.get(k) for k in ("tests_run","failures","errors","skipped","expected_failures","passed")}
        if data.get("passed") is not True or type(data.get("tests_run")) is not int or data["tests_run"]<1 or any(data.get(k)!=0 for k in ("failures","errors","skipped","expected_failures")):
            row["status"]="PARTIAL"
    elif name == "build_environment_check":
        checks=data.get("checks")
        row["result"] = {"ready":data.get("ready"),"checks":checks,"build_executed":False}
        if data.get("ready") is not True or data.get("build_executed") is not False or not isinstance(checks,dict) or set(checks)!={"java17","gradle89","sdk35","aapt2","apksigner"} or not all(v is True for v in checks.values()):
            row["status"]="PARTIAL"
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


def execute_adaptive(steps, authorize, execute, stopped, checkpoint):
    """Select one of two pre-approved branches from the projected root result.

    Failure, cancellation, timeout, invalid result, denial and storage failure
    never trigger a fallback. Only a valid semantic PARTIAL result can do so.
    """
    if not valid_adaptive(steps):
        raise ValueError("INVALID_ADAPTIVE_PLAN")
    rows = [{"tool": name, "role": role, "status": "PENDING"}
            for name, role in zip(steps, ("ROOT", "ON_SUCCESS", "ON_PARTIAL"))]
    selected = None

    def snapshot(state):
        return {"workflow": "adaptive_v1", "state": state, "selected_branch": selected,
                "steps": [dict(row) for row in rows]}

    def run_step(i):
        if stopped():
            return "STOPPED"
        if not authorize(steps[i]):
            rows[i]["status"] = "DENIED"
            return "DENIED"
        if stopped():
            return "STOPPED"
        rows[i]["status"] = "RUNNING"
        if not checkpoint(snapshot("RUNNING")):
            rows[i]["status"] = "NOT_RUN_STORAGE"
            return "STORAGE_FAILURE"
        status, log = execute(steps[i])
        rows[i] = dict(result_summary(steps[i], status, log), role=rows[i]["role"])
        if not checkpoint(snapshot("RUNNING")):
            return "STORAGE_FAILURE"
        if stopped():
            return "STOPPED"
        return rows[i]["status"]

    root = run_step(0)
    if root in ("COMPLETED", "PARTIAL"):
        selected = "ON_SUCCESS" if root == "COMPLETED" else "ON_PARTIAL"
        chosen = 1 if root == "COMPLETED" else 2
        rows[3-chosen]["status"] = "BRANCH_NOT_SELECTED"
        outcome = run_step(chosen)
        if outcome == "COMPLETED":
            # A diagnostic fallback does not mean the original goal succeeded.
            state = "COMPLETED" if chosen == 1 else "PARTIAL"
        elif outcome in ("STOPPED", "TIMEOUT"):
            state = outcome
        else:
            state = "FAILED"
    else:
        state = root if root in ("STOPPED", "TIMEOUT") else "FAILED"
    for row in rows:
        if row["status"] == "PENDING":
            row["status"] = "NOT_RUN"
    return state, snapshot(state)
