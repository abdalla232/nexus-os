#!/usr/bin/env python3
"""Owner-operated recovery evidence. No install, uninstall, downgrade or app-data access."""
import argparse
import hashlib
import json
import os
import re
import stat
import subprocess
import sys
import time
import uuid
from pathlib import Path
from nexus_forge import check_base, save
from nexus_release_gate import RELEASES, BUILDER, PACKAGE, PIN, environment, verify_apk, release_gate

RECOVERY=BUILDER/"recovery-snapshots"
RELEASE_ID=re.compile(r"[0-9a-f]{12}-[0-9a-f]{8}")
HEX=re.compile(r"[0-9a-f]{64}")
MAX_APK=256*1024*1024

def checked_release(rid, root=RELEASES):
    root=Path(root)
    if not isinstance(rid,str) or not RELEASE_ID.fullmatch(rid) or root.is_symlink():
        raise ValueError("Invalid release ID")
    directory=root/rid
    if directory.is_symlink() or not directory.is_dir():
        raise ValueError("Invalid release directory")
    p=directory/"manifest.json"
    if p.is_symlink() or not p.is_file() or p.stat().st_size>32768:
        raise ValueError("Invalid release manifest")
    data=json.loads(p.read_text(encoding="utf-8"))
    if (data.get("status")!="APK_BUILT_SIGNATURE_VERIFIED" or
        data.get("candidate")!=rid[:12] or data.get("base")!=PIN or
        data.get("package")!=PACKAGE or data.get("version_code")!=16 or
        data.get("apk_file")!="NexusOS-candidate.apk" or
        data.get("test_status")!="KOTLIN_TESTED" or
        data.get("installed") is not False):
        raise ValueError("Release evidence incomplete")
    for key in ("apk_sha256","signer_sha256","source_sha256"):
        if not isinstance(data.get(key),str) or not HEX.fullmatch(data[key]):
            raise ValueError("Invalid release digest")
    return data,directory/"NexusOS-candidate.apk"

def read_apk(path, destination=None):
    flags=os.O_RDONLY|os.O_NOFOLLOW|os.O_NONBLOCK
    fd=os.open(path,flags)
    with os.fdopen(fd,"rb") as src:
        info=os.fstat(src.fileno())
        if not stat.S_ISREG(info.st_mode) or not 0<info.st_size<=MAX_APK:
            raise ValueError("APK must be a bounded regular file")
        h=hashlib.sha256()
        total=0
        out=None
        try:
            if destination is not None:
                out=os.fdopen(os.open(destination,os.O_WRONLY|os.O_CREAT|os.O_EXCL|os.O_NOFOLLOW,0o600),"wb")
            while True:
                chunk=src.read(1024*1024)
                if not chunk:break
                total+=len(chunk)
                if total>MAX_APK:
                    raise ValueError("APK size exceeded")
                h.update(chunk)
                if out is not None:out.write(chunk)
            if total!=info.st_size:
                raise ValueError("APK changed during read")
            if out is not None:
                out.flush()
                os.fsync(out.fileno())
        finally:
            if out is not None:out.close()
    return h.hexdigest()

def parse_pm(output):
    lines=output.strip().splitlines()
    if len(lines)!=1 or not lines[0].startswith("package:"):
        raise ValueError("Installed APK unavailable or split APK; stop without installing")
    path=lines[0][len("package:"):]
    p=Path(path)
    if not p.is_absolute() or not path.startswith("/data/app/") or p.name!="base.apk" or ".." in p.parts:
        raise ValueError("Unexpected installed APK path")
    return p

def installed_path():
    result=subprocess.run(["/system/bin/pm","path",PACKAGE],stdin=subprocess.DEVNULL,
                          stdout=subprocess.PIPE,stderr=subprocess.PIPE,text=True,timeout=20)
    if result.returncode!=0:
        raise ValueError("Android package query unavailable from Termux")
    return parse_pm(result.stdout)

def compare(digest,signer,release):
    if digest!=release["apk_sha256"] or signer!=release["signer_sha256"]:
        raise ValueError("Candidate APK differs from verified release evidence")

def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("release_id")
    args=parser.parse_args()
    folder=None
    record=None
    try:
        data,apk=checked_release(args.release_id)
        _,_,source_digest=release_gate(data["candidate"])
        if source_digest!=data["source_sha256"]:
            raise ValueError("Tested source evidence changed")
        env,java,sdk,_,aapt=environment()
        if read_apk(apk)!=data["apk_sha256"]:
            raise ValueError("Candidate digest mismatch")
        current=installed_path()
        print("Installed package query: OK")
        print("Candidate SHA256:",data["apk_sha256"])
        print("Read and preserve current installed APK only. App-private data is NOT backed up.")
        print("No installation, uninstall or downgrade. Stop if access is unavailable.")
        if not sys.stdin.isatty() or input("Type SNAPSHOT to preserve current APK: ")!="SNAPSHOT":
            print("Cancelled");return 1
        parent=check_base(RECOVERY)
        folder=parent/(args.release_id+"-"+uuid.uuid4().hex[:8])
        folder.mkdir(mode=0o700)
        record={"release":args.release_id,"package":PACKAGE,"created":int(time.time()),
                "status":"SNAPSHOT_IN_PROGRESS","app_data_backed_up":False,
                "rollback_tested":False,"install_authorized":False}
        save(folder,record)
        stable=folder/"NexusOS-previous.apk"
        pending=folder/"NexusOS-candidate.apk"
        old_hash=read_apk(current,stable)
        new_hash=read_apk(apk,pending)
        old_identity,old_signer=verify_apk(stable,folder,env,java,sdk,aapt)
        new_identity,new_signer=verify_apk(pending,folder,env,java,sdk,aapt)
        compare(new_hash,new_signer,data)
        if not old_signer or old_signer!=new_signer:
            raise ValueError("Installed and candidate signer mismatch or unavailable")
        if installed_path()!=current or read_apk(current)!=old_hash or read_apk(stable)!=old_hash:
            raise ValueError("Installed APK changed during snapshot")
        if read_apk(pending)!=new_hash:
            raise ValueError("Candidate snapshot changed")
        record.update(status="APK_SNAPSHOT_VERIFIED",
                      previous_apk=stable.name,previous_sha256=old_hash,
                      previous_identity=old_identity,
                      candidate_apk=pending.name,candidate_sha256=new_hash,
                      candidate_identity=new_identity,signer_sha256=old_signer,
                      signer_match=True,version_code=16)
        save(folder,record)
        print("RECOVERY:",record["status"])
        print("SIGNER_MATCH: YES")
        print("Previous SHA256:",old_hash)
        print("Snapshot:",folder)
        print("APP_DATA_BACKUP: NOT_AVAILABLE")
        print("ROLLBACK_TEST: PENDING")
        print("INSTALL_AUTHORIZED: NO")
        return 0
    except (ValueError,OSError,RuntimeError,subprocess.TimeoutExpired,KeyboardInterrupt) as exc:
        if folder is not None and record is not None:
            record.update(status="SNAPSHOT_FAILED",failure_type=type(exc).__name__)
            try:save(folder,record)
            except OSError:pass
        print("RECOVERY_STOPPED:",str(exc))
        print("Do not uninstall, clear data, enable root or change permissions.")
        if folder is not None:print("Evidence:",folder)
        return 1

if __name__=="__main__":
    raise SystemExit(main())
