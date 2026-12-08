"""Independent, rollback-compatible capability restrictions for Core chat routes."""
import json
import os
import stat
import tempfile
import threading
import time
from pathlib import Path

RULES = ("core_model_read", "local_core_read", "local_skill_run")


def reason(capability, rules, ready, guardian, flags, resource_ok, runtime_ready):
    if not ready:
        return "POLICY_UNAVAILABLE"
    if capability not in RULES or not flags.get(capability, False):
        return "FEATURE_DISABLED"
    if guardian.get("ready") is not True:
        return "GUARDIAN_UNAVAILABLE"
    if guardian.get("paused") is not False:
        return "GUARDIAN_PAUSED"
    if rules.get(capability) is not True:
        return "RULE_DISABLED"
    if not resource_ok:
        return "RESOURCE_DENIED"
    if capability == "local_skill_run" and not runtime_ready:
        return "RUNTIME_DISABLED"
    return "ELIGIBLE"


class AgentPolicy:
    def __init__(self, directory):
        self.path = Path(directory) / "agent-policy-v1.json"
        self.lock = threading.RLock()
        self.rules = dict.fromkeys(RULES, True)
        self.revision = 0
        self.last_change = None
        self.failed = False
        try:
            self._load()
        except (OSError, ValueError, TypeError, RecursionError):
            self.failed = True

    def _load(self):
        try:
            fd = os.open(self.path, os.O_RDONLY | os.O_NOFOLLOW | os.O_NONBLOCK)
        except FileNotFoundError:
            return
        with os.fdopen(fd, "rb") as stream:
            info = os.fstat(stream.fileno())
            if not stat.S_ISREG(info.st_mode) or info.st_uid != os.getuid() or info.st_mode & 0o077:
                raise ValueError("Invalid policy permissions")
            data = json.loads(stream.read(4097).decode("utf-8"))
            if info.st_size > 4096:
                raise ValueError("Oversized policy")
        if not isinstance(data, dict) or set(data) != {"schema","rules","revision","last_change"} or data["schema"] != "nexus-agent-policy-v1":
            raise ValueError("Invalid policy schema")
        rules, revision, change = data["rules"], data["revision"], data["last_change"]
        if not isinstance(rules, dict) or set(rules) != set(RULES) or any(type(v) is not bool for v in rules.values()) or type(revision) is not int or not 1 <= revision < 2**53:
            raise ValueError("Invalid policy")
        if not isinstance(change, dict) or set(change) != {"capability","enabled","at"} or change["capability"] not in RULES or type(change["enabled"]) is not bool or type(change["at"]) is not int or rules[change["capability"]] != change["enabled"]:
            raise ValueError("Invalid last change")
        self.rules, self.revision, self.last_change = rules, revision, change

    def update(self, capability, enabled, revision, approved):
        with self.lock:
            if self.failed:
                raise OSError("Policy unavailable")
            if capability not in RULES or type(enabled) is not bool or type(revision) is not int or approved is not True:
                raise ValueError("Explicit approval and valid rule required")
            if revision != self.revision:
                raise ValueError("Stale revision")
            if self.revision >= 2**53-1:
                raise ValueError("Revision exhausted")
            rules = dict(self.rules)
            rules[capability] = enabled
            change = {"capability":capability,"enabled":enabled,"at":int(time.time())}
            data = {"schema":"nexus-agent-policy-v1","rules":rules,"revision":revision+1,"last_change":change}
            temp = None
            try:
                fd,temp = tempfile.mkstemp(prefix=".agent-policy-",dir=self.path.parent)
                with os.fdopen(fd,"w",encoding="utf-8") as stream:
                    json.dump(data,stream)
                    stream.flush()
                    os.fsync(stream.fileno())
                os.replace(temp,self.path)
                temp = None
            except (OSError, ValueError):
                self.failed = True
                raise
            finally:
                if temp is not None:
                    try:
                        os.unlink(temp)
                    except OSError:
                        pass
            self.rules,self.revision,self.last_change = rules,revision+1,change

    def snapshot(self, guardian, flags, resource_ok, runtime_ready):
        with self.lock:
            rows = {}
            for capability in RULES:
                why = reason(capability,self.rules,not self.failed,guardian,flags,resource_ok,runtime_ready)
                rows[capability] = {"enabled":self.rules[capability],"reason":why,"eligible":why=="ELIGIBLE"}
            return {"schema":"nexus-agent-policy-v1","ready":not self.failed,
                    "revision":self.revision,"capabilities":rows,
                    "last_change":dict(self.last_change) if self.last_change else None,
                    "scope":"core-chat-routes-only","authorization":False}
