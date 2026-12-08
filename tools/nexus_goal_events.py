"""One-shot owner-approved local health evidence tasks. Never calls models or network."""
import copy
import json
import os
import stat
import tempfile
import threading
import time
import uuid
from pathlib import Path

TRIGGERS = {"AFTER_60S": 60, "AFTER_300S": 300, "NEXT_HEALTHY_SAMPLE": 0}
STATES = {"ARMED", "RUNNING", "COMPLETE", "CANCELLED", "EXPIRED", "INTERRUPTED"}
LIMIT = 12
TTL = 1800
KEYS = {"id", "goal", "revision", "step", "trigger", "state", "created", "result"}

def validate(row):
    if not isinstance(row, dict) or set(row) != KEYS:
        raise ValueError("EVENT_RECORD")
    for key in ("id", "goal"):
        if not isinstance(row[key], str) or str(uuid.UUID(row[key])) != row[key]:
            raise ValueError("EVENT_ID")
    if (type(row["revision"]) is not int or row["revision"] < 1 or type(row["step"]) is not int
            or not 0 <= row["step"] < 8 or row["trigger"] not in TRIGGERS or row["state"] not in STATES
            or type(row["created"]) is not int or row["created"] < 1):
        raise ValueError("EVENT_FIELDS")
    result = row["result"]
    if row["state"] == "COMPLETE":
        if not isinstance(result, dict) or set(result) != {"sample_at", "states"} or type(result["sample_at"]) is not int:
            raise ValueError("EVENT_RESULT")
        states = result["states"]
        if not isinstance(states, dict) or set(states) != {"guardian", "memory", "codex", "jobs", "turns"} or any(not isinstance(v,str) or len(v)>32 for v in states.values()):
            raise ValueError("EVENT_RESULT")
    elif result is not None:
        raise ValueError("EVENT_RESULT")
    return row

class GoalEvents:
    def __init__(self, directory, goals, heartbeat, allowed, shared_lock, *, clock=time.monotonic, wall=time.time):
        self.path = Path(directory)/"goal-events-v1.json"
        self.goals, self.heartbeat, self.allowed = goals, heartbeat, allowed
        self.shared_lock = shared_lock
        self.clock, self.wall = clock, wall
        self.lock = threading.RLock()
        self.rows, self.armed = [], {}
        self.failed = False
        try:
            self._load()
            changed = False
            for row in self.rows:
                if row["state"] in ("ARMED", "RUNNING"):
                    row["state"] = "INTERRUPTED"
                    changed = True
            if changed:
                self._save()
        except (OSError, ValueError, TypeError, KeyError, RecursionError):
            self.failed = True

    def _load(self):
        try:
            fd = os.open(self.path, os.O_RDONLY|os.O_NOFOLLOW|os.O_NONBLOCK)
        except FileNotFoundError:
            return
        with os.fdopen(fd,"rb") as stream:
            info = os.fstat(stream.fileno())
            if not stat.S_ISREG(info.st_mode) or info.st_uid != os.getuid() or info.st_mode & 0o077 or info.st_size > 65536:
                raise ValueError("EVENT_STORAGE")
            raw = stream.read(65537)
        if len(raw)>65536:
            raise ValueError("EVENT_STORAGE")
        rows = json.loads(raw)
        if not isinstance(rows,list) or len(rows)>LIMIT:
            raise ValueError("EVENT_STORAGE")
        for row in rows:
            validate(row)
        if len({r["id"] for r in rows}) != len(rows):
            raise ValueError("EVENT_DUPLICATE")
        self.rows = rows

    def _save(self):
        temp = None
        try:
            fd,temp = tempfile.mkstemp(prefix=".goal-events-",dir=self.path.parent)
            with os.fdopen(fd,"w",encoding="utf-8") as out:
                json.dump(self.rows,out,separators=(",",":"),allow_nan=False)
                out.flush()
                os.fsync(out.fileno())
            os.replace(temp,self.path)
            temp = None
        except (OSError, ValueError, TypeError):
            self.failed = True
            raise
        finally:
            if temp is not None:
                try: os.unlink(temp)
                except OSError: pass

    def _goal(self, row):
        return next((g for g in self.goals.list() if g["id"]==row["goal"] and g["revision"]==row["revision"] and g["state"]=="OPEN" and sum(s["done"] for s in g["steps"])==row["step"]),None)

    def snapshot(self):
        with self.lock:
            return {"enabled":not self.failed,"storage_error":self.failed,"tasks":copy.deepcopy(self.rows) if not self.failed else [],"automatic_goal_completion":False}

    def arm(self, goal, revision, trigger):
        with self.lock:
            if self.failed or not self.allowed() or trigger not in TRIGGERS:
                raise ValueError("EVENT_DENIED")
            hb=self.heartbeat.snapshot()
            if not hb.get("enabled") or hb.get("stale") or not hb.get("sample_ok"):
                raise ValueError("EVENT_HEARTBEAT_REQUIRED")
            if any(r["state"] in ("ARMED","RUNNING") for r in self.rows) or len(self.rows)>=LIMIT:
                raise ValueError("EVENT_BUSY_OR_LIMIT")
            g=next((g for g in self.goals.list() if g["id"]==goal and g["revision"]==revision and g["state"]=="OPEN"),None)
            if g is None:
                raise ValueError("EVENT_GOAL_CHANGED")
            row={"id":str(uuid.uuid4()),"goal":goal,"revision":revision,"step":sum(s["done"] for s in g["steps"]),"trigger":trigger,"state":"ARMED","created":max(1,int(self.wall())),"result":None}
            validate(row)
            self.rows.insert(0,row)
            self._save()
            self.armed[row["id"]]=(self.clock(),hb["last_sample"])
            return copy.deepcopy(row)

    def change(self, identifier, action):
        with self.lock:
            if self.failed:
                raise ValueError("EVENT_STORAGE")
            row=next((r for r in self.rows if r["id"]==identifier),None)
            if row is None:
                raise ValueError("EVENT_UNKNOWN")
            if action=="cancel" and row["state"]=="ARMED":
                self._finish(row,"CANCELLED")
            elif action=="delete" and row["state"] not in ("ARMED","RUNNING"):
                self.rows.remove(row)
                self._save()
            else:
                raise ValueError("EVENT_TRANSITION")
            return {"ok":True}

    def _finish(self,row,state,result=None):
        row.update(state=state,result=result)
        self.armed.pop(row["id"],None)
        self._save()

    def tick(self):
        if not self.shared_lock.acquire(False):
            return
        try:
            with self.lock:
                if self.failed or not self.armed:
                    return
                row=next(r for r in self.rows if r["id"] in self.armed)
                start, baseline=self.armed[row["id"]]
                elapsed=self.clock()-start
                if elapsed>=TTL:
                    self._finish(row,"EXPIRED")
                    return
                if not self.allowed() or self._goal(row) is None:
                    self._finish(row,"CANCELLED")
                    return
                if elapsed<TRIGGERS[row["trigger"]]:
                    return
                hb=self.heartbeat.snapshot()
                if not hb.get("enabled") or hb.get("stale") or not hb.get("sample_ok") or hb.get("last_sample",0)<=baseline:
                    return
                states=hb["states"]
                if row["trigger"]=="NEXT_HEALTHY_SAMPLE" and any(states.get(k)!=v for k,v in {"guardian":"READY","memory":"OK","jobs":"OK","turns":"OK"}.items()):
                    return
                row["state"]="RUNNING"
                self._save()
                if not self.allowed() or self._goal(row) is None:
                    self._finish(row,"CANCELLED")
                    return
                self._finish(row,"COMPLETE",{"sample_at":hb["last_sample"],"states":dict(states)})
        except (OSError,ValueError,TypeError,KeyError,StopIteration,RecursionError):
            self.failed=True
        finally:
            self.shared_lock.release()
