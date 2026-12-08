"""Durable owner-managed goals. This registry never dispatches work."""
import copy
import json
import os
import stat
import tempfile
import threading
import time
import uuid
from pathlib import Path

LIMIT = 12
MAX_BYTES = 131072
MAX_STEPS = 8


def text(value, limit):
    if not isinstance(value, str) or not 1 <= len(value.strip()) <= limit or len(value) > limit:
        raise ValueError("GOAL_TEXT")
    if any(ord(c) < 32 and c not in "\n\t" for c in value):
        raise ValueError("GOAL_TEXT")
    return value.strip()


def number(value):
    return type(value) is int and value >= 1


def identifier(value):
    return isinstance(value, str) and str(uuid.UUID(value)) == value


def valid_goal(row):
    if not isinstance(row, dict) or set(row) != {"id","title","objective","state","steps","revision","created","updated"}:
        raise ValueError("GOAL_RECORD")
    if not identifier(row["id"]) or not number(row["revision"]) or not number(row["created"]) or not number(row["updated"]):
        raise ValueError("GOAL_RECORD")
    text(row["title"],120)
    text(row["objective"],600)
    if row["state"] not in ("OPEN","PAUSED","COMPLETE"):
        raise ValueError("GOAL_STATE")
    steps = row["steps"]
    if not isinstance(steps,list) or not 1 <= len(steps) <= MAX_STEPS:
        raise ValueError("GOAL_STEPS")
    pending = False
    for step in steps:
        if not isinstance(step,dict) or set(step) != {"text","done","evidence"} or type(step["done"]) is not bool:
            raise ValueError("GOAL_STEP")
        text(step["text"],240)
        if step["done"]:
            if pending:
                raise ValueError("GOAL_ORDER")
            text(step["evidence"],400)
        else:
            pending = True
            if step["evidence"] != "":
                raise ValueError("GOAL_EVIDENCE")
    if (row["state"] == "COMPLETE") == pending:
        raise ValueError("GOAL_STATE")
    return row


class GoalRegistry:
    def __init__(self,directory,*,clock=time.time):
        self.path=Path(directory)/"goals-v1.json"
        self.clock=clock
        self.lock=threading.RLock()
        self.failed=False

    def _load(self):
        if self.failed:
            raise OSError("GOAL_STORAGE_UNAVAILABLE")
        try:
            fd=os.open(self.path,os.O_RDONLY|os.O_NOFOLLOW|os.O_NONBLOCK)
        except FileNotFoundError:
            return []
        with os.fdopen(fd,"rb") as stream:
            info=os.fstat(stream.fileno())
            if not stat.S_ISREG(info.st_mode) or info.st_uid!=os.getuid() or info.st_mode&0o077 or info.st_size>MAX_BYTES:
                raise ValueError("GOAL_STORAGE")
            raw=stream.read(MAX_BYTES+1)
        if len(raw)>MAX_BYTES:
            raise ValueError("GOAL_STORAGE")
        data=json.loads(raw)
        if not isinstance(data,dict) or set(data)!={"schema","goals"} or data["schema"]!="nexus-goals-v1":
            raise ValueError("GOAL_STORAGE")
        rows=data["goals"]
        if not isinstance(rows,list) or len(rows)>LIMIT:
            raise ValueError("GOAL_STORAGE")
        for row in rows:
            valid_goal(row)
        if len({r["id"] for r in rows})!=len(rows):
            raise ValueError("GOAL_DUPLICATE")
        return rows

    def _save(self,rows):
        for row in rows:
            valid_goal(row)
        raw=json.dumps({"schema":"nexus-goals-v1","goals":rows},ensure_ascii=False,allow_nan=False,separators=(",",":")).encode()
        if len(raw)>MAX_BYTES:
            raise ValueError("GOAL_STORAGE_LIMIT")
        tmp=None
        try:
            fd,tmp=tempfile.mkstemp(prefix=".goals-",dir=self.path.parent)
            with os.fdopen(fd,"wb") as out:
                out.write(raw)
                out.flush()
                os.fsync(out.fileno())
            os.replace(tmp,self.path)
            tmp=None
        except OSError:
            self.failed=True
            raise
        finally:
            if tmp is not None:
                try: os.unlink(tmp)
                except OSError: pass

    def list(self):
        with self.lock:
            return copy.deepcopy(self._load())

    def create(self,title,objective,steps):
        title=text(title,120)
        objective=text(objective,600)
        if not isinstance(steps,list) or not 1<=len(steps)<=MAX_STEPS:
            raise ValueError("GOAL_STEPS")
        entries=[{"text":text(s,240),"done":False,"evidence":""} for s in steps]
        with self.lock:
            rows=self._load()
            if len(rows)>=LIMIT:
                raise ValueError("GOAL_LIMIT")
            now=max(1,int(self.clock()))
            row={"id":str(uuid.uuid4()),"title":title,"objective":objective,"state":"OPEN","steps":entries,
                 "revision":1,"created":now,"updated":now}
            self._save([row]+rows)
            return copy.deepcopy(row)

    def change(self,identifier_value,revision,action,evidence=None):
        if not identifier(identifier_value) or not number(revision):
            raise ValueError("GOAL_ID")
        if action not in ("pause","resume","complete_step","reopen_step","delete"):
            raise ValueError("GOAL_ACTION")
        if action=="complete_step":
            evidence=text(evidence,400)
        elif evidence is not None:
            raise ValueError("GOAL_EVIDENCE")
        with self.lock:
            rows=self._load()
            row=next((r for r in rows if r["id"]==identifier_value),None)
            if row is None or row["revision"]!=revision:
                raise ValueError("GOAL_CHANGED")
            state=row["state"]
            if action=="delete":
                self._save([r for r in rows if r is not row])
                return {"deleted":identifier_value}
            if action=="pause" and state=="OPEN":
                row["state"]="PAUSED"
            elif action=="resume" and state=="PAUSED":
                row["state"]="OPEN"
            elif action=="complete_step" and state=="OPEN":
                step=next(s for s in row["steps"] if not s["done"])
                step.update(done=True,evidence=evidence)
                if all(s["done"] for s in row["steps"]):
                    row["state"]="COMPLETE"
            elif action=="reopen_step" and state in ("OPEN","COMPLETE"):
                completed=[s for s in row["steps"] if s["done"]]
                if not completed:
                    raise ValueError("GOAL_NO_COMPLETED_STEP")
                completed[-1].update(done=False,evidence="")
                row["state"]="OPEN"
            else:
                raise ValueError("GOAL_TRANSITION")
            row["revision"]+=1
            row["updated"]=max(row["updated"],int(self.clock()))
            self._save(rows)
            return copy.deepcopy(row)
