"""V0.15.3 bounded developer: reviewed documentation and exact Kotlin contract only."""
import difflib
import hashlib
import json
import os
import signal
import subprocess
import sys
import time
from pathlib import Path
from nexus_forge import BASE
from nexus_forge_planner import metadata,read_plan,sha,DIGEST
from nexus_forge_plan import PROFILE,validate_profile
from nexus_forge_apply import candidate_plan,apply_document,TARGET as DOC
from nexus_forge_developer import clean_candidate,propose,apply,TARGET as KT
from nexus_forge_reviewer import review,verify_backend,reference_source
from nexus_supervisor import admission,memory

def digest_bytes(raw):
    return hashlib.sha256(raw).hexdigest()

def inputs(cid,base=BASE):
    data,_=metadata(cid,base)
    plan=read_plan(cid,base)
    if plan["status"]!="PLAN_READY":raise ValueError("A ready plan is required")
    if data["scope"]=="docs":
        checked,doc=candidate_plan(cid,base)
        if (Path(base)/cid/"checkout"/DOC).exists():raise ValueError("Document already exists")
        if checked.get("plan_sha256") and checked["plan_sha256"]!=plan["sha256"]:raise ValueError("Plan changed")
        return checked,"",doc.decode("utf-8"),DOC,plan["sha256"]
    checked,old=clean_candidate(cid,base)
    new=reference_source()
    if not review(old,new)[0] or not verify_backend()[0]:raise ValueError("No reviewed code contract for this baseline")
    return checked,old,new,KT,plan["sha256"]

def preview(cid,base=BASE):
    d,old,new,target,plan_digest=inputs(cid,base)
    diff="".join(difflib.unified_diff(old.splitlines(keepends=True),new.splitlines(keepends=True),
                                     fromfile="a/"+target if old else "/dev/null",tofile="b/"+target))
    approval=sha(json.dumps([cid,d["base"],d["task"],target,plan_digest,sha(old),sha(new)],ensure_ascii=False))
    return {"id":cid,"scope":d["scope"],"target":target,"task":d["task"],"base":d["base"],
            "plan_sha256":plan_digest,"approval_sha256":approval,"source_sha256":sha(new),
            "diff":diff,"mode":"DOCUMENT_DRAFT" if target==DOC else "REVIEWED_KOTLIN_CONTRACT"}

def worker(cid,approval):
    validate_profile()
    p=preview(cid)
    if p["approval_sha256"]!=approval or p["mode"]!="REVIEWED_KOTLIN_CONTRACT":raise ValueError("Approval changed")
    d,old,new,_,_=inputs(cid)
    output=propose(d,old)
    if not review(old,output)[0] or output!=new or not verify_backend()[0]:
        raise ValueError("Model proposal failed reviewed contract")
    print(json.dumps({"source_sha256":sha(output)}),flush=True)

def invoke(cid,approval):
    if PROFILE.is_symlink() or not PROFILE.is_dir() or PROFILE.stat().st_mode & 0o077:
        raise ValueError("Private Forge profile unavailable")
    env=dict(os.environ);env["CODEX_HOME"]=str(PROFILE)
    p=subprocess.Popen([sys.executable,str(Path(__file__).resolve()),"--worker",cid,approval],
        env=env,stdin=subprocess.DEVNULL,stdout=subprocess.PIPE,stderr=subprocess.DEVNULL,start_new_session=True)
    try:out,_=p.communicate(timeout=225)
    except BaseException:
        try:os.killpg(p.pid,signal.SIGTERM)
        except ProcessLookupError:pass
        try:p.communicate(timeout=8)
        except subprocess.TimeoutExpired:
            try:os.killpg(p.pid,signal.SIGKILL)
            except ProcessLookupError:pass
            p.communicate()
        raise
    if p.returncode or len(out)>65536:raise ValueError("Model proposal rejected or unavailable")
    return json.loads(out.decode("utf-8").splitlines()[-1])["source_sha256"]

class Developer:
    def __init__(self,lock,guardian,base=BASE,invoke_fn=invoke,resource_ok=None):
        self.lock=lock;self.guardian=guardian;self.base=base;self.invoke=invoke_fn
        self.resource_ok=resource_ok or (lambda:admission(memory())=="OK")
        self.tickets={}
    def action(self,action,data):
        if not isinstance(data,dict) or set(data)!={"id","approval_sha256","approved"} or data["approved"] is not True:
            raise ValueError("Explicit approval required")
        cid=data["id"];digest=data["approval_sha256"]
        if not isinstance(digest,str) or not DIGEST.fullmatch(digest):raise ValueError("Invalid approval")
        if action not in ("propose","apply"):raise ValueError("Invalid action")
        if not self.lock.acquire(False):return 409,{"error":"busy"}
        try:
            p=preview(cid,self.base)
            if p["approval_sha256"]!=digest:return 409,{"error":"preview changed"}
            if not self.resource_ok():return 409,{"error":"resources unavailable"}
            if not self.guardian.authorize_forge_developer(action):return 409,{"error":"guardian paused or unavailable"}
            if action=="propose":
                if p["mode"]!="REVIEWED_KOTLIN_CONTRACT":raise ValueError("Documentation is a draft, not a model code proposal")
                if self.invoke(cid,digest)!=p["source_sha256"]:raise ValueError("Model proposal rejected")
                if preview(cid,self.base)!=p:raise ValueError("Candidate changed")
                with self.guardian.lock:
                    if self.guardian.paused or self.guardian.failed:return 409,{"error":"guardian paused"}
                    self.guardian._event("FORGE_PROPOSAL_REVIEWED","forge_developer","owner",cid)
                    self.tickets={k:v for k,v in self.tickets.items() if v[1]>time.monotonic()}
                    if len(self.tickets)>=32:self.tickets.clear()
                    self.tickets[cid]=(digest,time.monotonic()+600)
                return 200,{**p,"status":"STATIC_CONTRACT_MATCH"}
            with self.guardian.lock:
                if self.guardian.paused or self.guardian.failed or self.guardian.path is None:return 409,{"error":"guardian unavailable"}
                if p["mode"]=="REVIEWED_KOTLIN_CONTRACT":
                    ticket=self.tickets.pop(cid,None)
                    if not ticket or ticket[0]!=digest or ticket[1]<time.monotonic():return 409,{"error":"Generate reviewed proposal again"}
                d,old,new,target,_=inputs(cid,self.base)
                if preview(cid,self.base)!=p:raise ValueError("Candidate changed")
                result=apply_document(cid,new.encode("utf-8"),self.base) if target==DOC else apply(cid,d,old,new,self.base)
                status=result["plan_status"] if target==DOC else result["developer_status"]
                self.guardian._event("FORGE_APPLIED","forge_developer","owner",cid)
                return 200,{"id":cid,"status":status,"source_sha256":p["source_sha256"]}
        except (ValueError,OSError,RuntimeError,subprocess.TimeoutExpired,TypeError,KeyError,IndexError):
            return 503,{"error":"developer stopped; refresh and review candidate"}
        finally:self.lock.release()

if __name__=="__main__":
    if len(sys.argv)!=4 or sys.argv[1]!="--worker":raise SystemExit(2)
    def terminate(_sig,_frame):raise KeyboardInterrupt()
    signal.signal(signal.SIGTERM,terminate)
    worker(sys.argv[2],sys.argv[3])
