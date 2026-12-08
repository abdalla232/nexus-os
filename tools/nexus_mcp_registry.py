"""Project-owned MCP registry. No arbitrary server commands or tool dispatch."""
import json
from nexus_api import ApiUnavailable, VERSION, launch_command
from nexus_capabilities import allowed_ids

ACTIONS = ("api_anything_check", "api_anything_read")
ACTIVE = frozenset(("QUEUED", "RUNNING", "STOPPING"))
TERMINAL = frozenset(("COMPLETED", "FAILED", "STOPPED", "TIMEOUT", "INTERRUPTED"))

def _last(rows, action):
    for row in rows:
        if row.get("script") != action or row.get("status") not in ACTIVE | TERMINAL:
            continue
        evidence = {"id": row.get("id"), "status": row["status"], "started": row.get("started"),
                    "elapsed_ms": row.get("elapsed_ms")}
        # Project only explicitly supported, bounded evidence from trusted job types.
        if row["status"] == "COMPLETED":
            try:
                payload = json.loads(row.get("log", ""))
                if (payload.get("provider") == "api-anything" and payload.get("version") == VERSION
                        and payload.get("mcp_initialized") is True and payload.get("browser_enabled") is False):
                    result = payload.get("result")
                    if not isinstance(result, dict):
                        return evidence
                    evidence["initialized"] = True
                    count = payload.get("upstream_tools_count")
                    if type(count) is int and 0 <= count <= 10000:
                        evidence["upstream_tools_count"] = count
                    if action == "api_anything_check":
                        sites = result.get("site_count")
                        if type(sites) is int and 0 <= sites <= 100000:
                            evidence["site_count"] = sites
                        sample = result.get("sample_sites")
                        if isinstance(sample, list):
                            evidence["sample_sites"] = [s for s in sample[:15] if isinstance(s,str) and 0<len(s)<=64
                                and all(c.isascii() and (c.isalnum() or c in "-_.") for c in s)]
                    elif result.get("site") == "hacker-news" and result.get("operation") == "frontPage" and result.get("tier") == 1:
                        evidence["public_read_verified"] = True
            except (ValueError, TypeError, AttributeError, RecursionError):
                pass
        return evidence
    return None

def snapshot(prefix, policy, jobs, *, social_enabled=False, chat_social_enabled=False, probe=None):
    check = probe or launch_command
    try:
        check(prefix)
        runtime = "VERSION_MATCHED"
    except (ApiUnavailable, OSError, ValueError, TypeError):
        runtime = "UNAVAILABLE"
    allowed = allowed_ids(policy)
    rows = jobs.get("jobs", [])
    if not isinstance(rows, list):
        rows = []
    last = {name: _last(rows[:20], name) for name in ACTIONS}
    return {"schema": "nexus-mcp-registry-v1", "providers": [{
        "id": "api-anything", "version_pin": VERSION, "transport": "stdio",
        "runtime": runtime, "session_mode": "ON_DEMAND", "browser_enabled": False,
        "write_enabled": False, "persistent_connection": False,
        "actions": [{"id": name, "allowed": name in allowed, "last_job": last[name]} for name in ACTIONS],
        "chat_x_read": bool(social_enabled and chat_social_enabled and "api_anything_read" in allowed),
        "chat_operations": ["x.getTweet", "x.getProfile", "x.getUser"],
        "job_ledger_error": jobs.get("ledger_error") is True,
    }]}
