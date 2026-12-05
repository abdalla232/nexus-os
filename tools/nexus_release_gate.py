#!/usr/bin/env python3
"""First release gate: build a pinned, reviewed debug candidate without installation."""
import argparse
import hashlib
import json
import os
import re
import shutil
import signal
import subprocess
import sys
import time
import uuid
from pathlib import Path
from nexus_forge import BASE, ROOT, git, check_base, save
from nexus_forge_developer import TARGET
from nexus_forge_tester import verified_candidate, EXPECTED
from nexus_supervisor import memory, admission, MIB

BUILDER=Path.home()/"nexus-builder"
RELEASES=BUILDER/"release-candidates"
PIN="4ae75c326f689844250491ad5701913680329eec"
PACKAGE="com.nexus.os.preview"

def release_gate(cid,base=BASE):
    data,source,digest=verified_candidate(cid,base)
    if data["base"]!=PIN:
        raise ValueError("Base not authorized for this release experiment")
    if (data.get("test_status")!="KOTLIN_TESTED"
        or data.get("test_source_sha256")!=digest
        or data.get("test_log","").strip()!=EXPECTED):
        raise ValueError("Matching successful JVM test evidence required")
    return data,source,digest

def require_resources():
    m=memory()
    if admission(m)!="OK" or (m.get("available_bytes") or 0)<1536*MIB:
        raise ValueError("At least 1536 MiB available RAM required; close heavy jobs")
    if shutil.disk_usage(BUILDER).free<3*1024*MIB:
        raise ValueError("At least 3 GiB free storage required")

def environment():
    prefix=os.environ.get("PREFIX")
    if not prefix:
        raise ValueError("Run from Termux")
    p=Path(prefix)
    java=p/"lib/jvm/java-17-openjdk"
    sdk=BUILDER/"android-sdk"
    gradle=BUILDER/"tools/gradle-8.9/bin/gradle"
    aapt=p/"bin/aapt2"
    if not all(f.is_file() for f in (java/"bin/java",gradle,aapt)):
        raise ValueError("Existing Nexus build tools unavailable")
    if not (sdk/"platforms/android-35/android.jar").is_file():
        raise ValueError("Android SDK 35 unavailable")
    # Reuse existing debug signing key only; never create or replace the owner's key.
    android_home=Path.home()/".android"
    key=android_home/"debug.keystore"
    if not key.is_file() or key.is_symlink():
        raise ValueError("Existing debug keystore not found; do not generate or replace it")
    env={k:os.environ[k] for k in ("HOME","PREFIX","TMPDIR","LANG","LD_LIBRARY_PATH") if k in os.environ}
    env.update(PATH=str(java/"bin")+os.pathsep+str(p/"bin"),JAVA_HOME=str(java),
               ANDROID_HOME=str(sdk),ANDROID_SDK_ROOT=str(sdk),
               ANDROID_USER_HOME=str(android_home),GRADLE_USER_HOME=str(BUILDER/"cache/gradle"))
    return env,java,sdk,gradle,aapt

def sha_file(path):
    h=hashlib.sha256()
    with open(path,"rb") as stream:
        for chunk in iter(lambda:stream.read(1024*1024),b""):
            h.update(chunk)
    return h.hexdigest()

def run_logged(args,cwd,env,log,timeout):
    with open(log,"xb") as output:
        p=subprocess.Popen([str(x) for x in args],cwd=cwd,env=env,stdin=subprocess.DEVNULL,
                           stdout=output,stderr=subprocess.STDOUT,start_new_session=True)
        try:
            return p.wait(timeout=timeout)
        except (subprocess.TimeoutExpired,KeyboardInterrupt):
            try:os.killpg(p.pid,signal.SIGTERM)
            except ProcessLookupError:pass
            try:p.wait(timeout=10)
            except subprocess.TimeoutExpired:
                try:os.killpg(p.pid,signal.SIGKILL)
                except ProcessLookupError:pass
                p.wait()
            raise

def verify_apk(apk,work,env,java,sdk,aapt,version_code=16):
    result=subprocess.run([str(aapt),"dump","badging",str(apk)],cwd=work,env=env,
                          stdout=subprocess.PIPE,stderr=subprocess.PIPE,text=True,timeout=30)
    if result.returncode!=0:
        raise RuntimeError("APK identity check failed")
    first=next((x for x in result.stdout.splitlines() if x.startswith("package: ")), "")
    if not re.search(r"\bname='com\.nexus\.os\.preview'(?:\s|$)",first):
        raise RuntimeError("Unexpected APK package")
    if not re.search(rf"\bversionCode='{int(version_code)}'(?:\s|$)",first):
        raise RuntimeError("Unexpected APK version")
    jars=sorted((sdk/"build-tools").glob("*/lib/apksigner.jar"))
    if not jars:
        return first,None
    signer=subprocess.run([str(java/"bin/java"),"-Xmx128m","-jar",str(jars[-1]),
                           "verify","--print-certs",str(apk)],cwd=work,env=env,
                          stdout=subprocess.PIPE,stderr=subprocess.PIPE,text=True,timeout=60)
    if signer.returncode!=0:
        raise RuntimeError("APK signature verification failed")
    certs=re.findall(r"Signer #\d+ certificate SHA-256 digest: ([0-9a-fA-F]{64})",signer.stdout)
    if len(certs)!=1:
        raise RuntimeError("Expected a single verified signer digest")
    return first,certs[0].lower()

def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("id")
    args=p.parse_args()
    release_dir=None
    record=None
    try:
        data,source,digest=release_gate(args.id)
        require_resources()
        env,java,sdk,gradle,aapt=environment()
        if not sys.stdin.isatty():
            raise ValueError("Interactive terminal required")
        print("Verified candidate:",args.id)
        print("Pinned base:",PIN)
        print("Reviewed and JVM-tested source:",digest)
        print("Offline debug build in a fresh checkout. No installation or merge.")
        print("Stop the bridge and other builds before proceeding.")
        if input("Type BUILD to create a release candidate: ")!="BUILD":
            print("Cancelled");return 1
        require_resources()
        data,source,digest=release_gate(args.id)
        parent=check_base(RELEASES)
        release_id=args.id+"-"+uuid.uuid4().hex[:8]
        release_dir=parent/release_id
        release_dir.mkdir(mode=0o700)
        record={"candidate":args.id,"base":PIN,"source_sha256":digest,
                "test_status":"KOTLIN_TESTED","created":int(time.time()),
                "status":"BUILDING","installed":False,"production_release":False}
        save(release_dir,record)
        work=release_dir/"checkout"
        # Build from trusted source repository's pinned commit, not candidate-controlled
        # build files, ignored files or Git config. Only verified source bytes are copied.
        git(release_dir,"clone","--no-local","--no-hardlinks","--no-checkout","--",str(ROOT),str(work))
        git(work,"remote","remove","origin")
        git(work,"switch","--detach",PIN)
        if git(work,"rev-parse","HEAD").strip()!=PIN or git(work,"status","--porcelain","--untracked-files=all").strip():
            raise RuntimeError("Staged checkout not clean at pinned commit")
        target=work/TARGET
        if target.is_symlink() or not target.is_file():
            raise RuntimeError("Unexpected staged source")
        target.write_text(source,encoding="utf-8")
        changed=git(work,"diff","--name-only",PIN,"--").splitlines()
        if changed!=[TARGET] or sha_file(target)!=digest:
            raise RuntimeError("Staged source mismatch")
        log=release_dir/"build.log"
        print("Build log:",log,flush=True)
        start=time.monotonic()
        rc=run_logged(["bash",gradle,"--offline","--no-daemon",
                       "-Dorg.gradle.native=false",
                       "-Dorg.gradle.jvmargs=-Xmx1536m -Dfile.encoding=UTF-8",
                       "-Pandroid.aapt2FromMavenOverride="+str(aapt),
                       "-Pkotlin.compiler.execution.strategy=in-process",
                       "--max-workers=2","--no-watch-fs","--console=plain",
                       ":app:assembleDebug"],work,env,log,900)
        record["build_duration_ms"]=int((time.monotonic()-start)*1000)
        if rc!=0:
            raise RuntimeError("Gradle build failed; inspect build.log")
        if sha_file(target)!=digest:
            raise RuntimeError("Staged source changed during build")
        _,_,after=release_gate(args.id)
        if after!=digest:
            raise RuntimeError("Candidate changed during build")
        built=work/"app/build/outputs/apk/debug/app-debug.apk"
        if not built.is_file() or built.is_symlink() or built.stat().st_size<=0:
            raise RuntimeError("No debug APK produced")
        apk=release_dir/"NexusOS-candidate.apk"
        with open(built,"rb") as src,open(apk,"xb") as dst:
            shutil.copyfileobj(src,dst)
        record.update(apk_file=apk.name,apk_sha256=sha_file(apk),apk_bytes=apk.stat().st_size,
                      status="APK_BUILT_VERIFICATION_PENDING")
        save(release_dir,record)
        identity,signer=verify_apk(apk,work,env,java,sdk,aapt)
        record.update(package=PACKAGE,version_code=16,apk_identity=identity,signer_sha256=signer,
                      status="APK_BUILT_SIGNATURE_VERIFIED" if signer else "APK_BUILT_VERIFICATION_PENDING")
        save(release_dir,record)
        print("RELEASE_GATE:",record["status"])
        print("APK:",apk)
        print("SHA256:",record["apk_sha256"])
        print("Signer SHA256:",signer or "UNAVAILABLE")
        print("Duration ms:",record["build_duration_ms"])
        print("Not installed. Installed signer comparison, device QA and recovery remain pending.")
        return 0 if signer else 1
    except (ValueError,OSError,RuntimeError,subprocess.TimeoutExpired,KeyboardInterrupt) as exc:
        if release_dir is not None and record is not None:
            record["status"]="BUILD_OR_VERIFICATION_FAILED"
            record["failure_type"]=type(exc).__name__
            try:save(release_dir,record)
            except OSError:pass
        print("RELEASE_GATE_STOPPED:",str(exc))
        if release_dir is not None:print("Evidence directory:",release_dir)
        print("No installation or rollback performed.")
        return 1

if __name__=="__main__":
    raise SystemExit(main())
