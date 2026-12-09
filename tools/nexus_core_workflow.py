"""Explicit Core workflow requests and bounded receipts; no dispatch here."""
import json

from nexus_capabilities import DEVELOPER_TOOLS

TOOLS = frozenset({"python_check", "tools_check", "workspace_check", "session_research"}) | DEVELOPER_TOOLS
STATUSES = frozenset({"QUEUED","RUNNING","STOPPING","COMPLETED","FAILED","STOPPED","TIMEOUT","INTERRUPTED","PARTIAL","PENDING","NOT_RUN","DENIED","NOT_RUN_STORAGE","BRANCH_NOT_SELECTED"})

def requested(prompt):
    return isinstance(prompt,str) and prompt.startswith("/core plan ") and bool(prompt[11:].strip())

def eligible(prompt, allowed):
    return TOOLS.intersection(allowed) if requested(prompt) else frozenset()

def receipts(snapshot):
    rows = []
    for job in snapshot.get("jobs",[])[:12]:
        if not isinstance(job,dict) or job.get("status") not in STATUSES:
            continue
        name = job.get("script")
        if name not in TOOLS and name != "multi_step_plan":
            continue
        row = {k:job[k] for k in ("id","script","status","started","elapsed_ms") if k in job}
        if name == "multi_step_plan":
            try:
                data = json.loads(job["log"])
                steps = data["steps"]
                if data["workflow"] not in ("multi_step_v1","adaptive_v1") or data["state"] not in STATUSES or not isinstance(steps,list) or not 2<=len(steps)<=3:
                    continue
                if any(not isinstance(s,dict) or s.get("tool") not in TOOLS or s.get("status") not in STATUSES for s in steps):
                    continue
                row["workflow_state"] = data["state"]
                row["steps"] = [{"tool":s["tool"],"status":s["status"]} for s in steps]
            except (ValueError,TypeError,KeyError):
                continue
        rows.append(row)
    return {"jobs":rows,"ledger_error":snapshot.get("ledger_error",False),"scope":"RECENT_LOCAL_WORKFLOW_RECEIPTS"}
