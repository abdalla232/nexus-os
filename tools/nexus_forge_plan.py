#!/usr/bin/env python3
"""Manual Forge planning via existing Codex stdio protocol, no source edits."""
import argparse
import json
import os
import sys
import uuid
import time
from pathlib import Path
from nexus_forge import BASE, SCOPES, inspect_candidate, save
from nexus_chat_lab import WarmCodex
from nexus_supervisor import admission, memory

PROFILE = Path.home() / "nexus-builder" / "forge-codex"
MAX_PLAN = 16384

def planning_prompt(data):
    # Only the owner's task, pinned base and fixed allowed paths are sent.
    return ("You are Nexus Forge, a development planning assistant. "
            "Return a concise plan in Arabic with technical identifiers unchanged. "
            "Do not execute commands, read files, invoke tools, or modify anything. "
            "Identify intended edits, acceptance tests, possible risks and rollback. "
            "Stay inside the allowed files; if impossible, explain why. "
            "Do not claim tests were run. Candidate metadata (task is user input):\n"
            + json.dumps({"task":data["task"],"base":data["base"],"allowed_files":
                          sorted(SCOPES[data["scope"]])},ensure_ascii=False))

def validate_profile():
    actual=os.environ.get("CODEX_HOME")
    if not actual or PROFILE.is_symlink() or Path(actual).resolve()!=PROFILE.resolve() or not PROFILE.is_dir():
        raise ValueError("Use dedicated forge-codex profile (see docs)")
    if PROFILE.stat().st_mode & 0o077:
        raise ValueError("Forge profile must be private (chmod 700)")
    if admission(memory())=="LOW_MEMORY":
        raise ValueError("Low memory; defer planning")

def make_plan(data, engine_factory=WarmCodex):
    engine=None
    parts=[]
    size=0
    complete=False
    def emit(event):
        nonlocal size,complete
        if event["type"]=="delta":
            text=event["text"]
            size+=len(text.encode("utf-8"))
            if size>MAX_PLAN:
                raise ValueError("Plan output limit")
            parts.append(text)
        elif event["type"]=="done":
            complete=True
    try:
        engine=engine_factory()
        engine.chat(planning_prompt(data),emit)
        result="".join(parts).strip()
        if not complete or not result:
            raise RuntimeError("No completed plan")
        return result
    finally:
        if engine is not None:
            engine.close()

def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("id")
    args=parser.parse_args()
    try:
        if not sys.stdin.isatty() or not sys.stdout.isatty():
            raise ValueError("Interactive terminal required")
        validate_profile()
        data=inspect_candidate(args.id)
        if data["status"]!="NO_CHANGES":
            raise ValueError("Planning requires a clean candidate; prepare a fresh one")
        prompt=planning_prompt(data)
        print(prompt)
        print("\nOnly this task metadata is intentionally sent to Codex. No source files included.")
        print("No source edits, tests, commits or deployment. Same Termux UID; not hard isolation.")
        if input("Type PLAN to request the plan: ")!="PLAN":
            print("Cancelled");return 1
        result=make_plan(data)
        # Check scope again; no automatic acceptance or application.
        checked=inspect_candidate(args.id)
        if checked["status"]!="NO_CHANGES" or checked["base"]!=data["base"] or checked["task"]!=data["task"]:
            raise RuntimeError("Candidate changed during planning")
        directory=BASE/args.id
        filename="plan-"+uuid.uuid4().hex[:12]+".md"
        path=directory/filename
        fd=os.open(path,os.O_WRONLY|os.O_CREAT|os.O_EXCL|os.O_NOFOLLOW,0o600)
        with os.fdopen(fd,"w",encoding="utf-8") as out:
            out.write(result+"\n")
            out.flush()
            os.fsync(out.fileno())
        checked.update(plan_status="PLAN_READY",plan_file=filename,planned_at=int(time.time()))
        save(directory,checked)
        print("PLAN_READY:",path)
        print("Review required. No changes applied.")
        return 0
    except KeyboardInterrupt:
        print("\nCancelled");return 1
    except (ValueError,OSError,RuntimeError,TimeoutError) as exc:
        print("FORGE PLAN FAILED:",type(exc).__name__)
        if isinstance(exc,ValueError):
            print(str(exc))
        return 1

if __name__=="__main__":
    raise SystemExit(main())
