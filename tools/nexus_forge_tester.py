#!/usr/bin/env python3
"""Compile and test only a byte-identical, reviewed presentation candidate on JVM."""
import argparse
import hashlib
import os
import subprocess
import sys
import tempfile
import time
from pathlib import Path
from nexus_forge import BASE, ID, git, inspect_candidate, save
from nexus_forge_developer import TARGET, source_dir, read_source
from nexus_forge_reviewer import review, verify_backend
from nexus_supervisor import memory, admission

BUILDER=Path.home()/"nexus-builder"
HARNESS=Path(__file__).resolve().with_name("ForgeChatContract.kt")
EXPECTED="KOTLIN_CONTRACT_PASS 23"

def verified_candidate(cid,base=BASE,*,persist=True):
    if not isinstance(cid,str) or not ID.fullmatch(cid) or Path(base).is_symlink():
        raise ValueError("Invalid candidate")
    data=inspect_candidate(cid,base) if persist else inspect_candidate(cid,base,persist=False)
    checkout=Path(base)/cid/"checkout"
    if (data["scope"]!="chat-ui" or data["status"]!="REVIEW_REQUIRED"
        or data["changed"]!=[TARGET] or data.get("blocked")
        or data.get("developer_status")!="CODE_APPLIED_UNTESTED"
        or git(checkout,"rev-parse","HEAD").strip()!=data["base"]):
        raise ValueError("Expected one applied, untested chat-ui candidate")
    old=git(checkout,"show",data["base"]+":"+TARGET)
    fd=source_dir(checkout)
    try:
        current=read_source(fd)
    finally:
        os.close(fd)
    digest=hashlib.sha256(current.encode("utf-8")).hexdigest()
    if digest!=data.get("source_sha256") or not review(old,current)[0]:
        raise ValueError("Candidate does not match reviewed source and digest")
    if not verify_backend()[0]:
        raise ValueError("Backend contract changed")
    return data,current,digest

def toolchain():
    prefix=os.environ.get("PREFIX")
    if not prefix:
        raise ValueError("Run from Termux")
    java=Path(prefix)/"lib/jvm/java-17-openjdk/bin/java"
    lib=BUILDER/"tools/gradle-8.9/lib"
    compiler=list(lib.glob("kotlin-compiler-embeddable-*.jar"))
    stdlib=list(lib.glob("kotlin-stdlib-[0-9]*.jar"))
    if not java.is_file() or len(compiler)!=1 or len(stdlib)!=1:
        raise ValueError("Java 17 or Gradle embedded Kotlin compiler/stdlib missing")
    return java,lib,compiler[0],stdlib[0]

def run_command(args,cwd,timeout):
    # Use a fixed environment, not a Codex profile or candidate build scripts.
    env={k:os.environ[k] for k in ("PATH","HOME","PREFIX","TMPDIR","LANG","LD_LIBRARY_PATH") if k in os.environ}
    try:
        result=subprocess.run([str(a) for a in args],cwd=cwd,env=env,stdin=subprocess.DEVNULL,
                              stdout=subprocess.PIPE,stderr=subprocess.STDOUT,
                              text=True,encoding="utf-8",errors="replace",timeout=timeout)
        return result.returncode,result.stdout[-12000:]
    except subprocess.TimeoutExpired:
        return 124,"Timeout"

def run_contract(source):
    java,lib,compiler,stdlib=toolchain()
    harness=HARNESS.read_text(encoding="utf-8")
    with tempfile.TemporaryDirectory(prefix="nexus-forge-test-") as tmp:
        work=Path(tmp)
        (work/"ChatPresentation.kt").write_text(source,encoding="utf-8")
        (work/"ForgeChatContract.kt").write_text(harness,encoding="utf-8")
        jar=work/"contract.jar"
        rc,log=run_command([java,"-Xmx768m","-cp",str(lib/"*"),
                            "org.jetbrains.kotlin.cli.jvm.K2JVMCompiler",
                            "-no-stdlib","-no-reflect","-classpath",stdlib,
                            "-jvm-target","17","-d",jar,
                            work/"ChatPresentation.kt",work/"ForgeChatContract.kt"],work,120)
        if rc!=0 or not jar.is_file():
            return "COMPILE_FAILED",log,compiler.name
        rc,log=run_command([java,"-Xmx128m","-cp",str(jar)+os.pathsep+str(stdlib),
                            "com.nexus.os.ForgeChatContractKt"],work,20)
        if rc!=0 or log.strip()!=EXPECTED:
            return "CONTRACT_FAILED",log,compiler.name
        return "KOTLIN_TESTED",log,compiler.name

def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("id")
    args=p.parse_args()
    try:
        if admission(memory())!="OK":
            raise ValueError("Memory pressure or unavailable memory telemetry; defer tests")
        data,source,digest=verified_candidate(args.id)
        if not sys.stdin.isatty():
            raise ValueError("Interactive terminal required")
        print("Reviewed source SHA256:",digest)
        print("Compile one pure Kotlin file and a fixed JVM harness; no APK, no deployment.")
        if input("Type TEST to compile and run the contract: ")!="TEST":
            print("Cancelled");return 1
        if admission(memory())!="OK":
            raise ValueError("Memory pressure or unavailable memory telemetry; defer tests")
        started=time.monotonic()
        status,log,compiler=run_contract(source)
        checked,_,after=verified_candidate(args.id)
        if after!=digest or checked["base"]!=data["base"]:
            raise ValueError("Candidate changed during test")
        checked.update(test_status=status,test_source_sha256=digest,tested_at=int(time.time()),
                       test_duration_ms=int((time.monotonic()-started)*1000),
                       test_compiler=compiler,test_log=log[-4000:])
        save(BASE/args.id,checked)
        print(log.strip())
        print("FORGE_TEST:",status)
        print("Compiler:",compiler)
        print("Duration ms:",checked["test_duration_ms"])
        print("Full Android build, device UI QA and release remain pending.")
        return 0 if status=="KOTLIN_TESTED" else 1
    except (ValueError,OSError,RuntimeError,KeyboardInterrupt) as exc:
        print("FORGE_TEST_STOPPED:",str(exc))
        return 1

if __name__=="__main__":
    raise SystemExit(main())
