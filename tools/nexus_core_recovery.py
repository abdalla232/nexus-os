"""Private, bounded, owner-operated recovery for goals and declarative skills only."""
import hashlib
import json
import os
import stat
import tempfile
import time
import uuid
from pathlib import Path
import nexus_goals as goals_module
import nexus_skill_runtime as skills_module

MAX_BYTES=262144

def canonical(value):
    return json.dumps(value,ensure_ascii=False,sort_keys=True,separators=(",",":"),allow_nan=False).encode("utf-8")

def digest(value):
    return hashlib.sha256(canonical(value)).hexdigest()

def validate(payload):
    if not isinstance(payload,dict) or set(payload)!={"schema","created","goals","skills"} or payload["schema"]!="nexus-core-recovery-v2" or type(payload["created"]) is not int or payload["created"]<1:
        raise ValueError("RECOVERY_SCHEMA")
    goals,skills=payload["goals"],payload["skills"]
    if not isinstance(goals,list) or len(goals)>goals_module.LIMIT or not isinstance(skills,list) or len(skills)>skills_module.MAX_ROWS:
        raise ValueError("RECOVERY_LIMIT")
    for row in goals:
        goals_module.valid_goal(row)
    if len({r["id"] for r in goals})!=len(goals):
        raise ValueError("RECOVERY_DUPLICATE")
    for row in skills:
        if not isinstance(row,dict) or set(row)!={"manifest","sha256"} or skills_module.digest(row["manifest"])!=row["sha256"]:
            raise ValueError("RECOVERY_SKILL")
    if len({r["manifest"]["id"] for r in skills})!=len(skills):
        raise ValueError("RECOVERY_DUPLICATE")
    if len(canonical({"schema":"nexus-goals-v1","goals":goals}))>goals_module.MAX_BYTES or len(json.dumps(skills,ensure_ascii=False).encode())>65536:
        raise ValueError("RECOVERY_SECTION_LIMIT")
    return payload

class RecoveryStore:
    def __init__(self,directory):
        self.path=Path(directory)/"core-recovery-v2.json"

    def read(self):
        try:
            fd=os.open(self.path,os.O_RDONLY|os.O_NOFOLLOW|os.O_NONBLOCK)
        except FileNotFoundError:
            return None
        with os.fdopen(fd,"rb") as stream:
            info=os.fstat(stream.fileno())
            if not stat.S_ISREG(info.st_mode) or info.st_uid!=os.getuid() or info.st_mode&0o077 or info.st_size>MAX_BYTES:
                raise ValueError("RECOVERY_STORAGE")
            raw=stream.read(MAX_BYTES+1)
        if len(raw)>MAX_BYTES:
            raise ValueError("RECOVERY_LIMIT")
        data=json.loads(raw.decode("utf-8"))
        if not isinstance(data,dict) or set(data)!={"payload","sha256"}:
            raise ValueError("RECOVERY_SCHEMA")
        validate(data["payload"])
        if digest(data["payload"])!=data["sha256"]:
            raise ValueError("RECOVERY_CHECKSUM")
        return data

    def status(self,goals,runtime):
        data=self.read()
        with goals.lock,runtime.lock:
            current={"goals":len(goals.list()),"skills":len(runtime.list())}
        payload=data["payload"] if data else None
        counts={key:len(payload[key]) if payload else 0 for key in current}
        return {"schema":"nexus-core-recovery-v2","exists":data is not None,
                "sha256":data["sha256"] if data else None,
                "created":payload["created"] if payload else None,"counts":counts,
                "current":current,"restorable":{key:current[key]==0 and counts[key]>0 for key in current},
                "encrypted":False,"automatic_restore":False}

    def capture(self,goals,runtime,expected,approved):
        if approved is not True:
            raise ValueError("RECOVERY_APPROVAL")
        previous=self.read()
        if expected!=(previous["sha256"] if previous else None):
            raise ValueError("RECOVERY_CHANGED")
        with goals.lock,runtime.lock:
            payload=validate({"schema":"nexus-core-recovery-v2","created":max(1,int(time.time())),
                              "goals":goals.list(),"skills":runtime.list()})
        data={"payload":payload,"sha256":digest(payload)}
        raw=canonical(data)
        if len(raw)>MAX_BYTES:
            raise ValueError("RECOVERY_LIMIT")
        tmp=None
        try:
            fd,tmp=tempfile.mkstemp(prefix=".core-recovery-",dir=self.path.parent)
            with os.fdopen(fd,"wb") as out:
                out.write(raw)
                out.flush()
                os.fsync(out.fileno())
            os.replace(tmp,self.path)
            tmp=None
        finally:
            if tmp is not None:
                try: os.unlink(tmp)
                except OSError: pass
        return self.status(goals,runtime)

    def restore(self,goals,runtime,section,expected,approved,allowed,authorize):
        if approved is not True or section not in ("goals","skills") or not isinstance(expected,str):
            raise ValueError("RECOVERY_APPROVAL")
        data=self.read()
        if data is None or expected!=data["sha256"]:
            raise ValueError("RECOVERY_CHANGED")
        rows=data["payload"][section]
        if not rows or not allowed():
            raise ValueError("RECOVERY_DENIED")
        registry=goals if section=="goals" else runtime
        with registry.lock:
            if registry.list():
                raise ValueError("RECOVERY_TARGET_NOT_EMPTY")
            if section=="goals":
                now=max(1,int(time.time()))
                rows=[dict(row,id=str(uuid.uuid4()),revision=1,created=now,updated=now,
                           state="COMPLETE" if row["state"]=="COMPLETE" else "PAUSED") for row in rows]
            else:
                for row in rows:
                    if not allowed() or not authorize("install",row["manifest"]["id"]):
                        raise ValueError("RECOVERY_DENIED")
            if not allowed():
                raise ValueError("RECOVERY_DENIED")
            registry._save(rows)
        return {"restored":section,"count":len(rows),"automatic_execution":False}
