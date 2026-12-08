"""Deterministic, owner-explicit local dispatch; no model, network or shell."""
import collections
import json
import re
import threading
import time

from nexus_core_read import CoreRead, TOOL_NAME

PREFIX = "/core local"
READS = frozenset({"status","events","goals","skills","runtime","mcp","workflows","performance"})
RUN = re.compile(r"/core local run ([a-z0-9][a-z0-9-]{0,39}) ([a-f0-9]{64})\n([\s\S]+)")
MAX_REPLY = 6000

def requested(prompt):
    return isinstance(prompt,str) and (prompt == PREFIX or prompt.startswith(PREFIX+" ") or prompt.startswith(PREFIX+"\n"))

def execute(prompt, sources, runtime, authorize, allowed, cancelled):
    if not requested(prompt):
        raise ValueError("Not a local route")
    try:
        if cancelled() or not allowed():
            return {"success":False,"error":"CORE_DENIED"}
        match = RUN.fullmatch(prompt)
        if match:
            name, digest, value = match.groups()
            if runtime is None:
                return {"success":False,"error":"SKILL_RUNTIME_DISABLED"}
            if len(value.encode("utf-8")) > 16384:
                return {"success":False,"error":"INPUT_SIZE"}
            if cancelled() or not authorize("run",name):
                return {"success":False,"error":"GUARDIAN_DENIED"}
            if cancelled() or not allowed():
                return {"success":False,"error":"CORE_DENIED"}
            result = runtime.run(name,digest,value)
            data = {"success":True,"route":"LOCAL_SKILL","data":result}
        else:
            action = prompt[len(PREFIX):].strip()
            if action not in READS:
                return {"success":False,"error":"LOCAL_ROUTE_UNKNOWN","reads":sorted(READS),
                        "run":" /core local run ID SHA256 newline INPUT".strip()}
            reader = CoreRead(prompt,sources,allowed,cancelled)
            result = reader.dispatch(TOOL_NAME,{"action":action},time.monotonic()+10)
            data = {"success":result["success"],"route":"LOCAL_READ","data":json.loads(result["contentItems"][0]["text"])}
        if cancelled() or not allowed():
            return {"success":False,"error":"CORE_DENIED"}
        return data
    except (OSError,ValueError,TypeError,KeyError,AttributeError,RuntimeError,RecursionError):
        return {"success":False,"error":"LOCAL_ROUTE_UNAVAILABLE_OR_CHANGED"}

def render(result):
    value = json.dumps(result,ensure_ascii=False,allow_nan=False,indent=2)
    if len(value.encode("utf-8")) > MAX_REPLY:
        return '{"success":false,"error":"LOCAL_DISPLAY_LIMIT"}'
    return value

class Metrics:
    """Process-local aggregate timings, never stores request text or identifiers."""
    def __init__(self):
        self.lock = threading.Lock()
        self.rows = collections.deque(maxlen=32)

    def record(self, route, outcome, elapsed_ms):
        if route not in ("LOCAL_CORE","LOCAL_OTHER","CODEX") or outcome not in ("COMPLETED_ON_BRIDGE","STOPPED_ON_BRIDGE","FAILED_OR_INTERRUPTED"):
            return
        with self.lock:
            self.rows.append((route,outcome,max(0,int(elapsed_ms))))

    def snapshot(self):
        with self.lock:
            rows = list(self.rows)
        groups = {}
        for route in ("LOCAL_CORE","LOCAL_OTHER","CODEX"):
            matching = [r for r in rows if r[0]==route]
            completed = sorted(r[2] for r in matching if r[1]=="COMPLETED_ON_BRIDGE")
            groups[route] = {"turns":len(matching),"completed_transport":len(completed),
                             "failed_or_stopped":len(matching)-len(completed),
                             "median_ms":(completed[(len(completed)-1)//2]+completed[len(completed)//2])/2 if completed else None}
        return {"scope":"PROCESS_LOCAL_LAST_32_TURNS","groups":groups,
                "note":"Completed transport is not proof of tool success. Includes bridge processing, excludes client network and UI. No token usage estimate."}
