"""Evidence-first coordination inside an explicitly requested Core planning turn."""
import json
from nexus_core_batch import BATCH_NAME
from nexus_core_read import envelope

PREFIX = "/core plan orchestrate "
ACTIONS = ("status", "goals", "workflows")

def requested(prompt):
    return isinstance(prompt, str) and prompt.startswith(PREFIX) and bool(prompt[len(PREFIX):].strip())

def collect(coordinator, deadline):
    try:
        result = coordinator.dispatch(BATCH_NAME, {"actions":list(ACTIONS)}, deadline)
        if result["success"] is not True:
            return envelope(False, {"error":"ORCHESTRATOR_PREFLIGHT_FAILED"})
        batch = json.loads(result["contentItems"][0]["text"])
        rows = batch["results"]
        if (batch.get("source") != "NEXUS_CORE_BATCH" or batch.get("authority") != "REFERENCE_ONLY"
                or batch.get("all_succeeded") is not True or not isinstance(rows,list)
                or len(rows) != len(ACTIONS)):
            return envelope(False, {"error":"ORCHESTRATOR_EVIDENCE_INCOMPLETE"})
        evidence = {}
        for action, row in zip(ACTIONS, rows):
            data = row["data"]
            if (row["action"] != action or row["success"] is not True
                    or data.get("source") != "NEXUS_CORE_LOCAL" or data.get("action") != action
                    or data.get("authority") != "REFERENCE_ONLY" or type(data.get("observed_at")) is not int):
                return envelope(False, {"error":"ORCHESTRATOR_EVIDENCE_INCOMPLETE"})
            evidence[action] = data
        status = evidence["status"]["data"]
        supervisor = status["supervisor"]
        workflows = evidence["workflows"]["data"]
        if (supervisor.get("guardian_ready") is not True or supervisor.get("guardian_paused") is not False
                or supervisor.get("admission") != "OK" or supervisor.get("ledger_error") is not False
                or supervisor.get("active_jobs") != 0 or status.get("goals_enabled") is not True
                or not isinstance(evidence["goals"]["data"],list)
                or workflows.get("ledger_error") is not False or not isinstance(workflows.get("jobs"),list)):
            return envelope(False, {"error":"ORCHESTRATOR_NOT_READY"})
        if not coordinator.reader.permitted(deadline):
            return envelope(False, {"error":"ORCHESTRATOR_PERMISSION_CHANGED"})
        return envelope(True, {"source":"NEXUS_ORCHESTRATOR", "authority":"REFERENCE_ONLY",
                               "evidence":evidence,"execution":"NOT_STARTED"})
    except (OSError,ValueError,TypeError,KeyError,AttributeError,RuntimeError,RecursionError):
        return envelope(False, {"error":"ORCHESTRATOR_PREFLIGHT_FAILED"})

def proposal_allowed(result, coordinator, deadline):
    try:
        return result["success"] is True and coordinator.reader.permitted(deadline)
    except (OSError,ValueError,TypeError,KeyError,AttributeError,RuntimeError,RecursionError):
        return False
