#!/usr/bin/env python3
"""Interactive, owner-approved execution of a reviewed Nexus script bundle.
Not a sandbox. Never invoked by the HTTP bridge or Codex.
"""
import argparse
import hashlib
import json
import os
import re
import selectors
import signal
import stat
import subprocess
import sys
import tempfile
import time
from pathlib import Path

LIMIT = 32768
BUNDLE_LIMIT = 262144
OUTPUT_LIMIT = 16384
TIMEOUT = 30

def load_bundle(path):
    fd = os.open(path, os.O_RDONLY | os.O_NOFOLLOW | os.O_NONBLOCK)
    with os.fdopen(fd, "rb") as f:
        if not stat.S_ISREG(os.fstat(f.fileno()).st_mode):
            raise ValueError("Regular file required")
        raw = f.read(BUNDLE_LIMIT + 1)
    if len(raw) > BUNDLE_LIMIT:
        raise ValueError("Bundle too large")
    d = json.loads(raw.decode("utf-8"))
    if not isinstance(d, dict) or set(d) != {"format","name","kind","content","sha256"}:
        raise ValueError("Invalid bundle")
    if d["format"] != "nexus-script-v1" or d["kind"] not in ("Python","Bash"):
        raise ValueError("Unsupported bundle")
    if not isinstance(d["name"],str) or not 0 < len(d["name"]) <= 64:
        raise ValueError("Invalid name")
    if not isinstance(d["content"],str) or "\x00" in d["content"]:
        raise ValueError("Invalid content")
    code = d["content"].encode("utf-8")
    if not 0 < len(code) <= LIMIT or not isinstance(d["sha256"],str) or not re.fullmatch("[0-9a-f]{64}",d["sha256"]):
        raise ValueError("Invalid content size or digest")
    if hashlib.sha256(code).hexdigest() != d["sha256"]:
        raise ValueError("Digest mismatch")
    return d, code

def safe_display(value):
    # Escape terminal controls, bidi overrides and other non-printing characters.
    return "".join(c if c in "\n\t" or c.isprintable() else ascii(c)[1:-1] for c in value)

def execute(kind, code, prefix):
    start = time.monotonic()
    with tempfile.TemporaryDirectory(prefix="nexus-user-script-") as work:
        work = Path(work)
        script = work / ("script.py" if kind == "Python" else "script.sh")
        script.write_bytes(code)
        script.chmod(0o600)
        executable = prefix / "bin" / ("python" if kind == "Python" else "bash")
        if not executable.is_file() or not os.access(executable,os.X_OK):
            raise ValueError("Interpreter missing")
        args = [str(executable)] + (["-I", str(script)] if kind == "Python" else ["--noprofile","--norc",str(script)])
        env = {"PATH":str(prefix / "bin")+":/system/bin","PREFIX":str(prefix),
               "HOME":str(work),"TMPDIR":str(work),"LANG":"C.UTF-8","NO_COLOR":"1"}
        p = subprocess.Popen(args,cwd=work,env=env,stdin=subprocess.DEVNULL,
                             stdout=subprocess.PIPE,stderr=subprocess.STDOUT,start_new_session=True)
        output = bytearray()
        status = "FAILED"
        try:
            with selectors.DefaultSelector() as selector:
                selector.register(p.stdout,selectors.EVENT_READ)
                while True:
                    remaining = start + TIMEOUT - time.monotonic()
                    if remaining <= 0 or not selector.select(remaining):
                        status = "TIMEOUT"
                        break
                    chunk = os.read(p.stdout.fileno(),1024)
                    if not chunk:
                        try:
                            status = "COMPLETED" if p.wait(timeout=max(.01, start+TIMEOUT-time.monotonic()))==0 else "FAILED"
                        except subprocess.TimeoutExpired:
                            status = "TIMEOUT"
                        break
                    room = OUTPUT_LIMIT-len(output)
                    output.extend(chunk[:room])
                    if len(chunk)>room:
                        status = "OUTPUT_LIMIT"
                        break
        except KeyboardInterrupt:
            status = "STOPPED"
        finally:
            # Best effort group cleanup. A script can escape the process group.
            try:
                os.killpg(p.pid,signal.SIGKILL)
            except ProcessLookupError:
                pass
            try:
                p.wait(timeout=2)
            except subprocess.TimeoutExpired:
                status = "CLEANUP_UNCONFIRMED"
            p.stdout.close()
        return status, safe_display(output.decode("utf-8",errors="replace")),int((time.monotonic()-start)*1000)

def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("bundle",type=Path)
    args=parser.parse_args()
    if not sys.stdin.isatty() or not sys.stdout.isatty():
        raise SystemExit("Interactive terminal required")
    try:
        d,code=load_bundle(args.bundle)
        prefix=Path(os.environ.get("PREFIX",""))
        if not prefix.is_absolute() or not prefix.is_dir():
            raise ValueError("Run in Termux")
        print("NEXUS USER SCRIPT — manual approval")
        print("Name:", safe_display(d["name"]), "| Interpreter:",d["kind"])
        print("SHA-256:",d["sha256"])
        print("WARNING: trusted code only. Termux UID can access other Termux files and network.")
        print("Temporary working directory; 30s timeout; 16 KiB output. No sandbox or rollback.")
        print("--- reviewed source ---")
        print(safe_display(d["content"]))
        print("--- end source ---")
        if input("Type RUN to execute this exact content: ") != "RUN":
            print("Cancelled");return 1
        status,output,ms=execute(d["kind"],code,prefix)
        print(output)
        print(status, "|",ms,"ms")
        return 0 if status=="COMPLETED" else 1
    except (OSError,ValueError,TypeError,UnicodeError) as e:
        print("Rejected:",safe_display(str(e)),file=sys.stderr);return 2
    except (KeyboardInterrupt,EOFError):
        print("\nCancelled");return 1

if __name__=="__main__":
    raise SystemExit(main())
