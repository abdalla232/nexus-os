#!/usr/bin/env python3
"""Materialize one reviewed Forge plan as documentation in a clean candidate."""
import argparse
import hashlib
import os
import re
import stat
import sys
import time
from pathlib import Path
from nexus_forge import BASE, ID, git, inspect_candidate, save

PLAN_NAME=re.compile(r"plan-[0-9a-f]{12}\.md")
TARGET="docs/FORGE_NOTES.md"
LIMIT=16385

def candidate_plan(cid, base=BASE):
    if not isinstance(cid,str) or not ID.fullmatch(cid):
        raise ValueError("Invalid candidate ID")
    base=Path(base)
    if base.is_symlink():
        raise ValueError("Invalid Forge base")
    directory=base/cid
    data=inspect_candidate(cid,base)
    checkout=directory/"checkout"
    if data["scope"]!="docs" or data.get("plan_status")!="PLAN_READY":
        raise ValueError("A ready docs plan is required")
    if (data["status"]!="NO_CHANGES" or
        git(checkout,"rev-parse","HEAD").strip()!=data["base"] or
        git(checkout,"status","--porcelain","--untracked-files=all").strip()):
        raise ValueError("Candidate must be clean at its pinned base")
    name=data.get("plan_file")
    if not isinstance(name,str) or not PLAN_NAME.fullmatch(name):
        raise ValueError("Invalid plan filename")
    fd=os.open(directory/name,os.O_RDONLY|os.O_NOFOLLOW|os.O_NONBLOCK)
    with os.fdopen(fd,"rb") as source:
        if not stat.S_ISREG(os.fstat(source.fileno()).st_mode):
            raise ValueError("Plan is not a regular file")
        raw=source.read(LIMIT+1)
    if not raw or len(raw)>LIMIT:
        raise ValueError("Plan size invalid")
    text=raw.decode("utf-8")
    if not text.strip() or any((ord(c)<32 and c not in "\n\t") or 127<=ord(c)<=159 for c in text):
        raise ValueError("Plan contains unsafe control characters")
    document=("# Nexus Forge — Recovery / development plan\n\n"
              "Candidate: "+cid+"\n\nBase: "+data["base"]+"\n\n"
              "Status: design proposal only; implementation and acceptance tests not performed.\n\n"
              +text.rstrip()+"\n").encode("utf-8")
    return data,document

def apply_document(cid, approved, base=BASE):
    data,document=candidate_plan(cid,base)
    if approved!=document:
        raise ValueError("Plan changed since preview")
    directory=Path(base)/cid
    flags=os.O_RDONLY|os.O_DIRECTORY|os.O_NOFOLLOW
    candidate_fd=os.open(directory,flags)
    try:
        checkout_fd=os.open("checkout",flags,dir_fd=candidate_fd)
        try:
            docs_fd=os.open("docs",flags,dir_fd=checkout_fd)
            try:
                fd=os.open("FORGE_NOTES.md",os.O_WRONLY|os.O_CREAT|os.O_EXCL|os.O_NOFOLLOW,
                           0o600,dir_fd=docs_fd)
                with os.fdopen(fd,"wb") as out:
                    out.write(document)
                    out.flush()
                    os.fsync(out.fileno())
            finally:
                os.close(docs_fd)
        finally:
            os.close(checkout_fd)
    finally:
        os.close(candidate_fd)
    # Never delete or roll back user files automatically if verification fails.
    checked=inspect_candidate(cid,base)
    if (checked["status"]!="REVIEW_REQUIRED" or checked["changed"]!=[TARGET]
        or checked.get("blocked") or checked["base"]!=data["base"]):
        raise RuntimeError("Post-write review failed; inspect candidate manually")
    checked.update(plan_status="DOCUMENT_APPLIED",document_sha256=hashlib.sha256(document).hexdigest(),
                   applied_at=int(time.time()))
    save(directory,checked)
    return checked

def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("id")
    args=p.parse_args()
    try:
        if not sys.stdin.isatty() or not sys.stdout.isatty():
            raise ValueError("Interactive terminal required")
        _,document=candidate_plan(args.id)
        print(document.decode("utf-8"))
        print("SHA256:",hashlib.sha256(document).hexdigest())
        print("Only creates "+TARGET+" in the candidate. No overwrite, execution or deployment.")
        if input("Type APPLY to create this document: ")!="APPLY":
            print("Cancelled");return 1
        result=apply_document(args.id,document)
        print("DOCUMENT_APPLIED")
        print("REVIEW_REQUIRED")
        print("SHA256:",result["document_sha256"])
        return 0
    except (ValueError,OSError,RuntimeError,KeyboardInterrupt) as exc:
        print("FORGE APPLY STOPPED:",str(exc))
        print("Inspect candidate before retrying. Nothing is automatically merged.")
        return 1

if __name__=="__main__":
    raise SystemExit(main())
