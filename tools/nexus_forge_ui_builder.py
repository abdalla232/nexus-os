"""Owner-approved, pinned Android lab build. Never installs or merges."""
import os
import re
import shutil
import signal
import subprocess
import threading
import time
import uuid
from pathlib import Path
from nexus_forge import BASE, ROOT, git, check_base, save
from nexus_forge_developer import TARGET
from nexus_forge_tester import verified_candidate, EXPECTED
from nexus_release_gate import RELEASES, PACKAGE, environment, require_resources, sha_file, verify_apk
from nexus_supervisor import memory, MIB

# Only the actual reviewed candidate base is enabled. No candidate-controlled build scripts.
PINS={"605c290a5d7f90528fc13b5b6235cb5de5f56c5c":21}
SIGNER="091868252c13587677d72ea3b2bca1ac12b9f5f9168e084f3cb8b90abccdbaa8"
ID=re.compile(r"[0-9a-f]{12}")
DIGEST=re.compile(r"[0-9a-f]{64}")
TASK=re.compile(r"^> Task (:app:[A-Za-z0-9_]+)(?: (UP-TO-DATE|FROM-CACHE|NO-SOURCE|SKIPPED|FAILED))?$")

def eligible(cid,base=BASE,root=ROOT):
    d,source,digest=verified_candidate(cid,base)
    if d["base"] not in PINS:raise ValueError("Candidate base is not approved for Android lab build")
    if d.get("test_status")!="KOTLIN_TESTED" or d.get("test_source_sha256")!=digest or d.get("test_log","").strip()!=EXPECTED:
        raise ValueError("Matching 23-case JVM test evidence required")
    if git(root,"rev-parse",d["base"]+"^{commit}").strip()!=d["base"]:
        raise ValueError("Trusted base missing")
    return d,source,digest

def preview(cid,base=BASE,root=ROOT):
    d,_,digest=eligible(cid,base,root)
    return {"id":cid,"base":d["base"],"source_sha256":digest,"version_code":PINS[d["base"]],
            "mode":"LAB_ONLY","install_allowed":False}

def task_tail(path):
    try:
        with open(path,"rb") as f:
            f.seek(max(0,os.fstat(f.fileno()).st_size-65536))
            lines=f.read(65536).decode("utf-8","replace").splitlines()
        return [line for line in lines if TASK.fullmatch(line)][-8:]
    except OSError:return []

class Builder:
    def __init__(self,lock,guardian,close_engine=lambda:None,base=BASE,root=ROOT,releases=RELEASES):
        self.lock=lock;self.guardian=guardian;self.close_engine=close_engine
        self.base=Path(base);self.root=Path(root);self.releases=Path(releases)
        self.state_lock=threading.Lock();self.stop=threading.Event();self.row=None;self.log=None
    def status(self,cid):
        if not isinstance(cid,str) or not ID.fullmatch(cid):raise ValueError("Invalid ID")
        with self.state_lock:
            row=dict(self.row) if self.row and self.row["id"]==cid else None
            log=self.log if row else None
        if row is None:return {"id":cid,"stage":"IDLE","active":False}
        if row["active"]:row["elapsed_ms"]=int((time.monotonic()-row.pop("_start"))*1000)
        else:row.pop("_start",None)
        row["tasks"]=task_tail(log) if log else []
        ram=memory().get("available_bytes")
        row["available_mib"]=ram//MIB if ram is not None else None
        return row
    def update(self,**fields):
        with self.state_lock:
            self.row.update(fields)
    def checkpoint(self):
        if self.stop.is_set():raise RuntimeError("Bridge stopping")
        with self.guardian.lock:
            if self.guardian.paused or self.guardian.failed or self.guardian.path is None:
                raise RuntimeError("Guardian stopped build")
    def compile(self,args,work,env,log):
        with open(log,"xb") as f:
            p=subprocess.Popen([str(a) for a in args],cwd=work,env=env,stdin=subprocess.DEVNULL,
                stdout=f,stderr=subprocess.STDOUT,start_new_session=True)
            deadline=time.monotonic()+900
            try:
                while p.poll() is None:
                    self.checkpoint()
                    if time.monotonic()>deadline:raise TimeoutError("Build timed out")
                    if log.stat().st_size>16*1024*1024:raise RuntimeError("Build log limit")
                    ram=memory().get("available_bytes")
                    if ram is not None and ram<256*MIB:raise RuntimeError("Memory pressure")
                    time.sleep(1)
                self.checkpoint()
                if p.returncode!=0:raise RuntimeError("Gradle failed")
            finally:
                if p.poll() is None:
                    try:os.killpg(p.pid,signal.SIGTERM)
                    except ProcessLookupError:pass
                    try:p.wait(timeout=10)
                    except subprocess.TimeoutExpired:
                        try:os.killpg(p.pid,signal.SIGKILL)
                        except ProcessLookupError:pass
                        p.wait()
    def run(self,request):
        if not isinstance(request,dict) or set(request)!={"id","source_sha256","base","approved"} or request["approved"] is not True:
            raise ValueError("Approval required")
        cid=request["id"];digest=request["source_sha256"]
        if not isinstance(digest,str) or not DIGEST.fullmatch(digest):raise ValueError("Invalid digest")
        if not self.lock.acquire(False):return 409,{"error":"busy"}
        directory=None;record=None;started=time.monotonic();admitted=False
        try:
            d,source,actual=eligible(cid,self.base,self.root)
            if actual!=digest or request["base"]!=d["base"]:return 409,{"error":"candidate changed"}
            if self.stop.is_set():return 409,{"error":"bridge stopping"}
            if not self.guardian.authorize_forge_build():return 409,{"error":"guardian paused or unavailable"}
            self.close_engine()
            require_resources()
            env,java,sdk,gradle,aapt=environment()
            version=PINS[d["base"]]
            with self.state_lock:
                self.row={"id":cid,"stage":"PREPARING","active":True,"_start":started,"version_code":version}
                self.log=None
            admitted=True
            self.checkpoint()
            rid=cid+"-"+uuid.uuid4().hex[:8]
            directory=check_base(self.releases)/rid;directory.mkdir(mode=0o700)
            record={"candidate":cid,"base":d["base"],"source_sha256":digest,"test_status":"KOTLIN_TESTED",
                    "created":int(time.time()),"status":"BUILDING","installed":False,"production_release":False,
                    "version_code":version,"mode":"LAB_ONLY"}
            save(directory,record)
            self.update(release_id=rid)
            work=directory/"checkout"
            git(directory,"clone","--no-local","--no-hardlinks","--no-checkout","--",str(self.root),str(work))
            git(work,"remote","remove","origin")
            git(work,"switch","--detach",d["base"])
            if git(work,"rev-parse","HEAD").strip()!=d["base"] or git(work,"status","--porcelain","--untracked-files=all").strip():
                raise RuntimeError("Trusted checkout mismatch")
            target=work/TARGET
            if target.is_symlink() or not target.is_file():raise RuntimeError("Unexpected target")
            target.write_text(source,encoding="utf-8")
            if git(work,"diff","--name-only",d["base"],"--").splitlines()!=[TARGET] or sha_file(target)!=digest:
                raise RuntimeError("Source mismatch")
            self.checkpoint()
            log=directory/"build.log"
            with self.state_lock:self.log=log
            self.update(stage="BUILDING")
            self.compile(["bash",gradle,"--offline","--no-daemon","-Dorg.gradle.native=false",
                "-Dorg.gradle.jvmargs=-Xmx1536m -Dfile.encoding=UTF-8",
                "-Pandroid.aapt2FromMavenOverride="+str(aapt),
                "-Pkotlin.compiler.execution.strategy=in-process","--max-workers=2","--no-watch-fs",
                "--console=plain",":app:assembleDebug"],work,env,log)
            self.update(stage="VERIFYING")
            checked,_,after=eligible(cid,self.base,self.root)
            if after!=digest or checked["base"]!=d["base"] or sha_file(target)!=digest:
                raise RuntimeError("Candidate changed")
            built=work/"app/build/outputs/apk/debug/app-debug.apk"
            if built.is_symlink() or not built.is_file() or not 0<built.stat().st_size<=256*1024*1024:
                raise RuntimeError("Invalid APK")
            apk=directory/"NexusOS-candidate.apk"
            with open(built,"rb") as src,open(apk,"xb") as dst:shutil.copyfileobj(src,dst)
            apk_digest=sha_file(apk)
            identity,signer=verify_apk(apk,work,env,java,sdk,aapt,version_code=version)
            if signer!=SIGNER:raise RuntimeError("Expected signing certificate mismatch")
            self.checkpoint()
            with self.guardian.lock:
                self.checkpoint()
                self.guardian._event("FORGE_BUILD_VERIFIED","forge_build","owner",rid)
                elapsed=int((time.monotonic()-started)*1000)
                record.update(status="APK_BUILT_SIGNATURE_VERIFIED",package=PACKAGE,apk_identity=identity,
                    signer_sha256=signer,apk_file=apk.name,apk_sha256=apk_digest,apk_bytes=apk.stat().st_size,
                    build_duration_ms=elapsed)
                save(directory,record)
            self.update(stage="APK_BUILT_SIGNATURE_VERIFIED",active=False,elapsed_ms=elapsed,
                        apk_sha256=apk_digest,apk_bytes=record["apk_bytes"],signer_sha256=signer,install_allowed=False)
            return 200,self.status(cid)
        except (OSError,ValueError,RuntimeError,TypeError,KeyError,subprocess.TimeoutExpired):
            elapsed=int((time.monotonic()-started)*1000)
            if record is not None and directory is not None:
                record.update(status="BUILD_OR_VERIFICATION_FAILED",build_duration_ms=elapsed)
                try:save(directory,record)
                except OSError:pass
            if admitted:
                self.update(stage="BUILD_OR_VERIFICATION_FAILED",active=False,elapsed_ms=elapsed)
                return 200,self.status(cid)
            return 409,{"error":"build admission failed; check candidate, RAM, disk, toolchain and Guardian"}
        finally:self.lock.release()
