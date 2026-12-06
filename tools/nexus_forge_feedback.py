"""Convert bounded local job evidence into review-only Forge documentation tasks."""
import json
import uuid

from nexus_capabilities import CATALOG

# No free-form model/provider output becomes a Forge instruction.
RULES = {
    "COVERAGE": ("Review recording coverage",
        "Reproduce why a completed recording lacks comparable evidence. Check duration, observations, coverage gaps and replay limits. Document a falsifiable coverage test; do not lower entry gates or change trading policy."),
    "ENTRY_EVIDENCE": ("Review entry evidence",
        "Investigate recorded decision reasons and execution eligibility on fresh paper recordings. Specify tests separating valid rejection, missing evidence and execution constraints; do not change entry rules."),
    "REPRODUCIBILITY": ("Test research reproducibility",
        "Design an untouched chronological validation set, separate reference SOL replay from USD ledger outcomes, include costs and uncertainty. Define rejection criteria; do not promote strategies."),
    "TOOLS_PARTIAL": ("Review runtime tool availability",
        "Reproduce the missing-executable diagnostic and verify project-local paths and dependency checks. Document expected results and a test. Do not install packages or change global Termux."),
    "WORKFLOW_PARTIAL": ("Review incomplete workflow",
        "Reproduce the partial outcome with fixed test inputs. Verify that incomplete evidence remains distinct from success and that unselected steps never run. Document a regression test."),
    "EXECUTION_FAILURE": ("Investigate managed job failure",
        "Reproduce the failure using a bounded fixture and identify the cause before proposing changes. Document expected and observed behavior, failure handling and regression tests. Do not change permissions or automatically retry."),
}


def classify(row):
    """Only explicit recorded statuses and allowlisted aggregate fields are considered."""
    status = row.get("status")
    name = row.get("script")
    if name not in set(CATALOG) | {"multi_step_plan"}:
        return None
    if status in ("FAILED", "TIMEOUT"):
        return "EXECUTION_FAILURE"
    if status != "COMPLETED":
        return None
    try:
        log = row.get("log", "")
        if not isinstance(log, str) or len(log) > 4096:
            return None
        payload = json.loads(log)
        if not isinstance(payload, dict):
            return None
        if name == "session_research" and payload.get("workflow") == "session_research_v1":
            result = payload.get("result")
            if not isinstance(result, dict):
                return None
            if result.get("verdict") in ("NO_OBSERVATIONS", "COMPARISON_UNAVAILABLE"):
                return "COVERAGE"
            if result.get("verdict") == "NO_CLOSED_REPLAY_TRADES":
                return "ENTRY_EVIDENCE"
        if name == "session_learn" and payload.get("workflow") == "session_memory_v1" and payload.get("state") == "SAVED":
            result = payload.get("result")
            history = result.get("history") if isinstance(result, dict) else None
            if isinstance(history, dict):
                return {"COLLECT_COMPARABLE_RECORDINGS":"COVERAGE",
                        "INSPECT_ENTRY_GATES":"ENTRY_EVIDENCE",
                        "TEST_REPRODUCIBILITY":"REPRODUCIBILITY"}.get(history.get("hypothesis"))
        if name == "tools_check":
            keys = ("bash","python","node","npm","git","codex","clang","java","pkg")
            if all(type(payload.get(k)) is bool for k in keys) and any(payload[k] is False for k in keys):
                return "TOOLS_PARTIAL"
        if name == "multi_step_plan" and payload.get("workflow") == "adaptive_v1" and payload.get("state") == "PARTIAL":
            return "WORKFLOW_PARTIAL"
    except (ValueError, TypeError, RecursionError):
        return None
    return None


def recommendations(ledger):
    if ledger.get("ledger_error") is not False or ledger.get("persistent") is not True:
        return {"state":"LEDGER_UNAVAILABLE", "items":[]}
    rows = ledger.get("jobs", [])
    if not isinstance(rows, list) or len(rows) > 20:
        return {"state":"LEDGER_UNAVAILABLE", "items":[]}
    items = []
    seen = set()
    for row in rows:
        if not isinstance(row, dict):
            continue
        identifier = row.get("id")
        try:
            if not isinstance(identifier, str) or str(uuid.UUID(identifier)) != identifier:
                continue
        except ValueError:
            continue
        code = classify(row)
        if code not in RULES or code in seen:
            continue
        seen.add(code)
        title, task = RULES[code]
        items.append({"code":code, "job":identifier, "source_tool":row["script"],
                      "source_status":row["status"], "scope":"docs", "title":title,
                      "task":f"Evidence: job {identifier} ({row['script']}, {row['status']}). {task}"})
        if len(items) == 3:
            break
    return {"state":"READY" if items else "NO_RECORDED_FINDINGS", "items":items}
