"""Durable fixed-diagnostic missions; no background execution or replay."""
import copy
import json
import os
import stat
import tempfile
import threading
import time
import uuid
from pathlib import Path
from nexus_goals import text, identifier, number
from nexus_core_workflow import TOOLS
from nexus_plan import result_summary
from nexus_capabilities import allowed_ids

LIMIT=8
MAX_BYTES=65536
ACTIVE={"QUEUED","RUNNING","STOPPING"}
STATES={"PENDING","UNCONFIRMED","AWAITING_RECEIPT","COMPLETE","BLOCKED"}

def validate(rows):
    if not isinstance(rows,list) or len(rows)>LIMIT:
        raise ValueError("MISSION_STORAGE")
    ids=set()
    jobs=set()
    for row in rows:
        if not isinstance(row,dict) or set(row)!={"id","title","steps","revision","created","updated"}:
            raise ValueError("MISSION_RECORD")
        if not identifier(row["id"]) or row["id"] in ids or not all(number(row[k]) for k in ("revision","created","updated")):
            raise ValueError("MISSION_RECORD")
        ids.add(row["id"])
        text(row["title"],120)
        steps=row["steps"]
        if not isinstance(steps,list) or not 1<=len(steps)<=4:
            raise ValueError("MISSION_STEPS")
        seen=set()
        incomplete=False
        for step in steps:
            if not isinstance(step,dict) or set(step)!={"tool","state","job"}:
                raise ValueError("MISSION_STEP")
            tool,state,job=step["tool"],step["state"],step["job"]
            if tool not in TOOLS or tool in seen or state not in STATES:
                raise ValueError("MISSION_STEP")
            seen.add(tool)
            if incomplete and state!="PENDING":
                raise ValueError("MISSION_ORDER")
            if state!="COMPLETE":
                incomplete=True
            if state in ("PENDING","UNCONFIRMED"):
                if job is not None:
                    raise ValueError("MISSION_JOB")
            else:
                if not identifier(job) or job in jobs:
                    raise ValueError("MISSION_JOB")
                jobs.add(job)
    return rows

class Missions:
    def __init__(self,directory,jobs,guardian,*,clock=time.time):
        self.path=Path(directory)/"missions-v1.json"
        self.jobs,self.guardian,self.clock=jobs,guardian,clock
        self.lock=threading.RLock()
        self.failed=False

    def _load(self):
        if self.failed:
            raise OSError("MISSION_STORAGE_UNAVAILABLE")
        try:
            fd=os.open(self.path,os.O_RDONLY|os.O_NOFOLLOW|os.O_NONBLOCK)
        except FileNotFoundError:
            return []
        with os.fdopen(fd,"rb") as stream:
            info=os.fstat(stream.fileno())
            if not stat.S_ISREG(info.st_mode) or info.st_uid!=os.getuid() or info.st_mode&0o077 or info.st_size>MAX_BYTES:
                raise ValueError("MISSION_STORAGE")
            raw=stream.read(MAX_BYTES+1)
        if len(raw)>MAX_BYTES:
            raise ValueError("MISSION_STORAGE")
        data=json.loads(raw)
        if not isinstance(data,dict) or set(data)!={"schema","missions"} or data["schema"]!="nexus-missions-v1":
            raise ValueError("MISSION_STORAGE")
        return validate(data["missions"])

    def _save(self,rows):
        validate(rows)
        raw=json.dumps({"schema":"nexus-missions-v1","missions":rows},ensure_ascii=False,allow_nan=False,separators=(",",":")).encode()
        if len(raw)>MAX_BYTES:
            raise ValueError("MISSION_LIMIT")
        tmp=None
        try:
            fd,tmp=tempfile.mkstemp(prefix=".missions-",dir=self.path.parent)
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

    def _ledger(self):
        snapshot=self.jobs.list()
        if snapshot.get("persistent") is not True or snapshot.get("ledger_error") is not False or not isinstance(snapshot.get("jobs"),list):
            raise ValueError("MISSION_LEDGER_UNAVAILABLE")
        return snapshot["jobs"]

    def snapshot(self):
        with self.lock:
            return {"schema":"nexus-missions-v1","enabled":True,"missions":copy.deepcopy(self._load()),"automatic_execution":False}

    def create(self,title,steps):
        title=text(title,120)
        if not isinstance(steps,list) or not 1<=len(steps)<=4 or any(not isinstance(s,str) or s not in TOOLS for s in steps) or len(set(steps))!=len(steps):
            raise ValueError("MISSION_STEPS")
        with self.lock:
            rows=self._load()
            if len(rows)>=LIMIT:
                raise ValueError("MISSION_LIMIT")
            now=max(1,int(self.clock()))
            row={"id":str(uuid.uuid4()),"title":title,"steps":[{"tool":s,"state":"PENDING","job":None} for s in steps],"revision":1,"created":now,"updated":now}
            self._save([row]+rows)
            return copy.deepcopy(row)

    def _find(self,rows,mid,revision):
        if not identifier(mid) or not number(revision):
            raise ValueError("MISSION_ID")
        row=next((r for r in rows if r["id"]==mid and r["revision"]==revision),None)
        if row is None:
            raise ValueError("MISSION_CHANGED")
        return row

    def _checkpoint(self,rows,row):
        row["revision"]+=1
        row["updated"]=max(row["updated"],int(self.clock()))
        self._save(rows)
        return copy.deepcopy(row)

    def change(self,mid,revision,action):
        with self.lock:
            rows=self._load()
            row=self._find(rows,mid,revision)
            step=next((s for s in row["steps"] if s["state"]!="COMPLETE"),None)
            if action=="delete":
                if any(j["status"] in ACTIVE for j in self._ledger()):
                    raise ValueError("MISSION_BUSY")
                self._save([r for r in rows if r is not row])
                return {"deleted":mid}
            if step is None:
                raise ValueError("MISSION_COMPLETE")
            if action=="start" and step["state"]=="PENDING":
                if any(j["status"] in ACTIVE for j in self._ledger()) or step["tool"] not in allowed_ids(self.guardian.snapshot()):
                    raise ValueError("MISSION_DENIED")
                # Persist intent before dispatch. A crash or uncertain dispatch is never retried.
                step["state"]="UNCONFIRMED"
                self._checkpoint(rows,row)
                job=self.guardian.start(step["tool"],source="manual")
                if not isinstance(job,dict) or job.get("script")!=step["tool"] or not identifier(job.get("id")):
                    return copy.deepcopy(row)
                step.update(state="AWAITING_RECEIPT",job=job["id"])
                return self._checkpoint(rows,row)
            if action=="reconcile" and step["state"]=="AWAITING_RECEIPT":
                job=next((j for j in self._ledger() if j["id"]==step["job"]),None)
                if job is not None and job.get("script")==step["tool"] and job.get("status") in ACTIVE:
                    return copy.deepcopy(row)
                complete=False
                if job is not None and job.get("script")==step["tool"] and job.get("status")=="COMPLETED":
                    try:
                        complete=result_summary(step["tool"],job["status"],job["log"])["status"]=="COMPLETED"
                    except (ValueError,TypeError,KeyError,AttributeError,RecursionError):
                        pass
                step["state"]="COMPLETE" if complete else "BLOCKED"
                return self._checkpoint(rows,row)
            raise ValueError("MISSION_TRANSITION")
