"""Bounded Forge planning bridge. No source edits, shell endpoint or automatic plan application."""
import hashlib
import json
import os
import re
import signal
import stat
import subprocess
import sys
import time
import uuid
from pathlib import Path
from nexus_forge import BASE, ID, SCOPES, git, inspect_candidate, load, save
from nexus_forge_plan import PROFILE, MAX_PLAN, planning_prompt, make_plan, validate_profile
from nexus_supervisor import admission, memory

PLAN_FILE=re.compile(r"plan-[0-9a-f]{12}\.md")
DIGEST=re.compile(r"[0-9a-f]{64}")

def sha(text):
    return hashlib.sha256(text.encode("utf-8")).hexdigest()

def metadata(cid,base=BASE):
    if not isinstance(cid,str) or not ID.fullmatch(cid) or Path(base).is_symlink():
        raise ValueError("Invalid candidate")
    directory=Path(base)/cid
    if directory.is_symlink() or not directory.is_dir():
        raise ValueError("Invalid candidate directory")
    d=load(directory)
    return d,{"id":cid,"task":d["task"],"base":d["base"],"scope":d["scope"],
              "files":sorted(SCOPES[d["scope"]]),"prompt_sha256":sha(planning_prompt(d))}

def clean(cid,base=BASE):
    d,_=metadata(cid,base)
    checked=inspect_candidate(cid,base)
    work=Path(base)/cid/"checkout"
    if checked["status"]!="NO_CHANGES" or git(work,"rev-parse","HEAD").strip()!=d["base"]:
        raise ValueError("Clean candidate at pinned base required")
    if checked.get("plan_status") is not None:
        raise ValueError("Candidate already has a plan")
    return checked

def read_plan(cid,base=BASE):
    d,_=metadata(cid,base)
    filename=d.get("plan_file")
    if d.get("plan_status") not in ("PLAN_READY","DOCUMENT_APPLIED") or not isinstance(filename,str) or not PLAN_FILE.fullmatch(filename):
        raise ValueError("No recorded plan")
    fd=os.open(Path(base)/cid/filename,os.O_RDONLY|os.O_NOFOLLOW|os.O_NONBLOCK)
    with os.fdopen(fd,"rb") as f:
        info=os.fstat(f.fileno())
        if not stat.S_ISREG(info.st_mode) or info.st_size>MAX_PLAN+1:
            raise ValueError("Invalid plan file")
        raw=f.read(MAX_PLAN+2)
    if len(raw)>MAX_PLAN+1:raise ValueError("Plan too large")
    text=raw.decode("utf-8")
    digest=sha(text)
    if d.get("plan_sha256") is not None and d["plan_sha256"]!=digest:
        raise ValueError("Plan checksum mismatch")
    return {"id":cid,"status":d["plan_status"],"plan":text,"sha256":digest}

def worker(cid,expected):
    validate_profile()
    d=clean(cid)
    if sha(planning_prompt(d))!=expected:
        raise ValueError("Approved prompt changed")
    # Child only returns the bounded model text. Parent performs all plan persistence.
    text=make_plan(d)
    sys.stdout.write(json.dumps({"plan":text},ensure_ascii=False))
    sys.stdout.flush()

def invoke_worker(cid,digest):
    if PROFILE.is_symlink() or not PROFILE.is_dir() or PROFILE.stat().st_mode & 0o077:
        raise ValueError("Dedicated private Forge profile unavailable")
    env=dict(os.environ)
    env["CODEX_HOME"]=str(PROFILE)
    # WarmCodex prints performance lines; keep them separate from JSON via final line.
    p=subprocess.Popen([sys.executable,str(Path(__file__).resolve()),"--worker",cid,digest],
        env=env,stdin=subprocess.DEVNULL,stdout=subprocess.PIPE,stderr=subprocess.DEVNULL,
        start_new_session=True)
    try:
        out,_=p.communicate(timeout=225)
    except BaseException:
        try:os.killpg(p.pid,signal.SIGTERM)
        except ProcessLookupError:pass
        try:p.communicate(timeout=5)
        except subprocess.TimeoutExpired:
            try:os.killpg(p.pid,signal.SIGKILL)
            except ProcessLookupError:pass
            p.communicate()
        raise
    if p.returncode!=0 or len(out)>65536:raise RuntimeError("Planner worker failed")
    obj=json.loads(out.decode("utf-8").splitlines()[-1])
    return obj["plan"]

class Planner:
    def __init__(self,lock,guardian,base=BASE,invoke=invoke_worker,resource_ok=None):
        self.lock=lock;self.guardian=guardian;self.base=base;self.invoke=invoke
        self.resource_ok=resource_ok or (lambda:admission(memory())=="OK")
    def generate(self,request):
        if not isinstance(request,dict) or set(request)!={"id","prompt_sha256","approved"} or request["approved"] is not True:
            raise ValueError("Approval required")
        cid,digest=request["id"],request["prompt_sha256"]
        if not isinstance(digest,str) or not DIGEST.fullmatch(digest):raise ValueError("Invalid approval digest")
        if not self.lock.acquire(False):return 409,{"error":"busy"}
        try:
            d=clean(cid,self.base)
            if sha(planning_prompt(d))!=digest:return 409,{"error":"task changed; review again"}
            if not self.resource_ok():return 409,{"error":"resources unavailable"}
            if not self.guardian.authorize_forge_plan():return 409,{"error":"guardian paused or unavailable"}
            text=self.invoke(cid,digest)
            if not isinstance(text,str) or not text.strip() or len(text.encode("utf-8"))>MAX_PLAN or "\x00" in text:
                raise ValueError("Invalid generated plan")
            checked=clean(cid,self.base)
            if sha(planning_prompt(checked))!=digest:raise ValueError("Candidate changed during planning")
            # A pause during inference blocks persistence, even though it cannot undo a sent model request.
            with self.guardian.lock:
                if self.guardian.paused or self.guardian.failed or self.guardian.path is None:
                    return 409,{"error":"guardian paused; plan not saved"}
                name="plan-"+uuid.uuid4().hex[:12]+".md"
                directory=Path(self.base)/cid
                content=text+"\n"
                fd=os.open(directory/name,os.O_WRONLY|os.O_CREAT|os.O_EXCL|os.O_NOFOLLOW,0o600)
                with os.fdopen(fd,"w",encoding="utf-8") as f:
                    f.write(content);f.flush();os.fsync(f.fileno())
                checked.update(plan_status="PLAN_READY",plan_file=name,plan_sha256=sha(content),planned_at=int(time.time()))
                save(directory,checked)
                self.guardian._event("FORGE_PLAN_READY","forge_plan","owner",cid)
            return 200,read_plan(cid,self.base)
        except (OSError,RuntimeError,subprocess.TimeoutExpired,ValueError,TypeError,KeyError,IndexError):
            return 503,{"error":"planning unavailable; refresh before retry"}
        finally:self.lock.release()

if __name__=="__main__":
    if len(sys.argv)!=4 or sys.argv[1]!="--worker":raise SystemExit(2)
    def terminate(_signum,_frame):
        raise KeyboardInterrupt()
    signal.signal(signal.SIGTERM,terminate)
    worker(sys.argv[2],sys.argv[3])
