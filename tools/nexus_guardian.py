"""Lab policy gate for managed fixed diagnostics only. Not a UID security boundary."""
import json
import os
import tempfile
import threading
import time
from pathlib import Path
from nexus_jobs import CATALOG
from nexus_capabilities import DEVELOPER_TOOLS
from nexus_plan import PLAN_ID, valid_steps, valid_adaptive

# Chat control is a separate persistent permission, not an executable diagnostic
# or proposal/plan identifier. Old policy files migrate with it disabled.
SHRINE_RULE = "shrine_chat_control"
RULES = frozenset(CATALOG) | {SHRINE_RULE}
LEGACY_CATALOG = set(CATALOG) - DEVELOPER_TOOLS
LEGACY_RULE_SETS = (
    set(CATALOG), LEGACY_CATALOG | {SHRINE_RULE}, LEGACY_CATALOG,
    LEGACY_CATALOG - {"session_learn"},
    LEGACY_CATALOG - {"session_research","session_learn"},
    LEGACY_CATALOG - {"api_anything_check","api_anything_read","session_research","session_learn"},
)

class Guardian:
    def __init__(self, registry, admission=None):
        self.registry = registry
        self.admission = admission
        self.lock = threading.RLock()
        self.path = None
        self.paused = True
        self.allowed = {name: False for name in RULES}
        self.audit = []
        self.failed = False

    def attach(self, directory):
        with self.lock:
            p = Path(directory) / "guardian.json"
            if p.is_symlink():
                raise ValueError("Invalid Guardian file")
            if p.exists():
                if not p.is_file() or p.stat().st_size > 262144:
                    raise ValueError("Invalid Guardian file")
                data = json.loads(p.read_text(encoding="utf-8"))
                if (not isinstance(data, dict) or set(data) != {"paused","allowed","audit"}
                        or type(data["paused"]) is not bool
                        or not isinstance(data["allowed"], dict)
                        or (set(data["allowed"]) != RULES and set(data["allowed"]) not in LEGACY_RULE_SETS)
                        or any(type(v) is not bool for v in data["allowed"].values())
                        or not isinstance(data["audit"], list) or len(data["audit"]) > 100):
                    raise ValueError("Invalid Guardian state")
                for row in data["audit"]:
                    if (not isinstance(row, dict) or set(row) != {"time","event","script","source","job"}
                            or type(row["time"]) is not int
                            or any(not isinstance(row[k],str) or len(row[k]) > 80 for k in ("event","script","source","job"))):
                        raise ValueError("Invalid audit row")
                self.paused = data["paused"]
                # Add new API capabilities disabled; preserve all existing rules and pause state.
                self.allowed = {name: data["allowed"].get(name, False) for name in RULES}
                self.audit = data["audit"]
            else:
                # Existing diagnostics remain available, but still require each approval.
                self.paused = False
                self.allowed = {name: CATALOG[name]["default_allowed"] if name in CATALOG else False for name in RULES}
            self.path = p
            self._event("BRIDGE_STARTED")

    def _save(self):
        if self.path is None or self.failed:
            raise OSError("Guardian not ready")
        temp = None
        try:
            fd, temp = tempfile.mkstemp(prefix=".guardian-", dir=self.path.parent)
            with os.fdopen(fd,"w",encoding="utf-8") as out:
                json.dump({"paused":self.paused,"allowed":self.allowed,"audit":self.audit},out)
                out.flush()
                os.fsync(out.fileno())
            os.replace(temp,self.path)
            temp = None
        except (OSError,ValueError):
            self.failed = True
            self.paused = True
            self.registry.stop_all()
            raise
        finally:
            if temp is not None:
                try:
                    os.unlink(temp)
                except OSError:
                    pass

    def _event(self, event, script="", source="", job=""):
        self.audit.insert(0,{"time":int(time.time()),"event":event,"script":script,"source":source,"job":job})
        del self.audit[100:]
        self._save()

    def snapshot(self):
        with self.lock:
            return {"ready":self.path is not None and not self.failed,
                    "paused":self.paused,"allowed":dict(self.allowed),
                    "audit":[dict(row) for row in self.audit[:30]],
                    "scope":"managed-fixed-diagnostics"}

    def start(self, name, source="agent"):
        if not isinstance(name,str) or name not in CATALOG or source not in ("agent","manual"):
            raise ValueError("Unknown action")
        with self.lock:
            if self.path is None or self.failed:
                return None
            try:
                if self.paused or not self.allowed[name]:
                    self._event("DENIED",name,source)
                    return None
                if self.admission is not None and not self.admission():
                    self._event("RESOURCE_DENIED",name,source)
                    return None
                self._event("APPROVED",name,source)
                row = self.registry.start(name)
                self._event("DISPATCHED" if row else "UNAVAILABLE",name,source,row["id"] if row else "")
                return row
            except (OSError,ValueError):
                return None

    def start_plan(self, steps, adaptive=False):
        if not (valid_adaptive(steps) if adaptive else valid_steps(steps)):
            raise ValueError("Invalid plan")
        with self.lock:
            if self.path is None or self.failed:
                return None
            try:
                if self.paused or any(not self.allowed[name] for name in steps):
                    self._event("DENIED",PLAN_ID,"agent")
                    return None
                if self.admission is not None and not self.admission():
                    self._event("RESOURCE_DENIED",PLAN_ID,"agent")
                    return None
                self._event("APPROVED",PLAN_ID,"agent")
                row = self.registry.start_plan(steps, self.authorize_plan_step, adaptive=True) if adaptive else self.registry.start_plan(steps, self.authorize_plan_step)
                self._event("DISPATCHED" if row else "UNAVAILABLE",PLAN_ID,"agent",row["id"] if row else "")
                return row
            except (OSError,ValueError):
                return None

    def authorize_plan_step(self, name, job):
        with self.lock:
            if self.path is None or self.failed:
                return False
            try:
                if self.paused or name not in CATALOG or not self.allowed[name]:
                    self._event("DENIED",name,"plan",job)
                    return False
                if self.admission is not None and not self.admission():
                    self._event("RESOURCE_DENIED",name,"plan",job)
                    return False
                self._event("PLAN_STEP_ALLOWED",name,"plan",job)
                return True
            except (OSError,ValueError):
                return False

    def reject_plan(self):
        with self.lock:
            self._event("REJECTED",PLAN_ID,"agent")

    def authorize_forge_prepare(self):
        with self.lock:
            if self.path is None or self.failed:
                return False
            try:
                if self.paused:
                    self._event("DENIED","forge_prepare","owner")
                    return False
                self._event("APPROVED","forge_prepare","owner")
                return True
            except (OSError,ValueError):
                return False

    def authorize_forge_plan(self):
        with self.lock:
            if self.path is None or self.failed:return False
            try:
                if self.paused:
                    self._event("DENIED","forge_plan","owner")
                    return False
                self._event("APPROVED","forge_plan","owner")
                return True
            except (OSError,ValueError):return False

    def authorize_forge_developer(self,action):
        if action not in ("propose","apply"):raise ValueError("Invalid Forge action")
        with self.lock:
            if self.path is None or self.failed:return False
            try:
                if self.paused:
                    self._event("DENIED","forge_developer","owner")
                    return False
                self._event("APPROVED","forge_"+action,"owner")
                return True
            except (OSError,ValueError):return False

    def authorize_forge_test(self):
        with self.lock:
            if self.path is None or self.failed:return False
            try:
                if self.paused:
                    self._event("DENIED","forge_test","owner")
                    return False
                self._event("APPROVED","forge_test","owner")
                return True
            except (OSError,ValueError):return False

    def authorize_forge_build(self):
        with self.lock:
            if self.path is None or self.failed:return False
            try:
                if self.paused:
                    self._event("DENIED","forge_build","owner")
                    return False
                self._event("APPROVED","forge_build","owner")
                return True
            except (OSError,ValueError):return False

    def record_forge_prepare(self,success,candidate=""):
        with self.lock:
            self._event("FORGE_PREPARED" if success else "FORGE_PREPARE_FAILED",
                        "forge_prepare","owner",candidate)

    def reject(self, name):
        with self.lock:
            if name not in CATALOG:
                raise ValueError("Unknown action")
            self._event("REJECTED",name,"agent")

    def authorize_mcp_gateway(self, name):
        if not isinstance(name, str) or not 1 <= len(name) <= 40 or not name.isascii() or not all(c.islower() or c.isdigit() or c == "-" for c in name):
            raise ValueError("Invalid gateway action")
        with self.lock:
            if self.path is None or self.failed:
                return False
            try:
                allowed = not self.paused and (self.admission is None or self.admission())
                self._event("MCP_CALL_APPROVED" if allowed else "MCP_CALL_DENIED", name, "owner")
                return allowed
            except (OSError, ValueError):
                return False

    def authorize_remote_mcp_probe(self):
        with self.lock:
            if self.path is None or self.failed:
                return False
            try:
                allowed = not self.paused and (self.admission is None or self.admission())
                self._event("MCP_PROBE_APPROVED" if allowed else "MCP_PROBE_DENIED", "remote_mcp_catalog", "owner")
                return allowed
            except (OSError, ValueError):
                return False

    def authorize_skill_runtime(self, action, name):
        if action not in ("install", "remove", "run") or not isinstance(name, str) or not 1 <= len(name) <= 40 or not name.isascii() or not all(c.islower() or c.isdigit() or c == "-" for c in name):
            raise ValueError("Invalid skill runtime action")
        with self.lock:
            if self.path is None or self.failed:
                return False
            try:
                allowed = not self.paused and (self.admission is None or self.admission())
                self._event("SKILL_RUNTIME_APPROVED" if allowed else "SKILL_RUNTIME_DENIED", name, "owner_" + action)
                return allowed
            except (OSError, ValueError):
                return False

    def authorize_shrine_control(self, action):
        if action not in ("start","switch","stop"):
            raise ValueError("Invalid Shrine control")
        with self.lock:
            if self.path is None or self.failed or self.paused:
                return False
            try:
                allowed = self.allowed.get(SHRINE_RULE) is True
                self._event("APPROVED" if allowed else "DENIED", "shrine_"+action, "codex")
                return allowed
            except OSError:
                return False

    def set_rule(self, name, enabled):
        if not isinstance(name,str) or name not in RULES or type(enabled) is not bool:
            raise ValueError("Invalid policy")
        with self.lock:
            if self.path is None or self.failed:
                raise OSError("Guardian unavailable")
            self.allowed[name] = enabled
            self._event("RULE_ENABLED" if enabled else "RULE_DISABLED",name,"owner")
            # Disabling affects future dispatches. Use pause to cancel running work.
            return self.snapshot()

    def set_pause(self, paused):
        if type(paused) is not bool:
            raise ValueError("Invalid pause")
        with self.lock:
            if paused:
                self.paused = True
                stopped = self.registry.stop_all()
            else:
                if self.path is None or self.failed:
                    raise OSError("Guardian unavailable")
                self.paused = False
                stopped = 0
            self._event("PAUSED" if paused else "RESUMED",source="owner")
            return {**self.snapshot(),"stop_requested":stopped}
