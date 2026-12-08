#!/usr/bin/env python3
"""Owner-operated candidate workflow. No execution endpoint, push or deployment."""
import argparse
import json
import os
import re
import subprocess
import tempfile
import time
import uuid
import unicodedata
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
BASE = Path.home() / "nexus-builder" / "forge-workspaces"
ID = re.compile(r"[0-9a-f]{12}")
SHA = re.compile(r"[0-9a-f]{40}")
SCOPES = {
    "docs": {"docs/FORGE_NOTES.md"},
    "chat-ui": {"app/src/main/java/com/nexus/os/NexusText.kt",
                "app/src/main/java/com/nexus/os/ChatPresentation.kt",
                "docs/FORGE_NOTES.md"},
}

def git(directory, *args):
    env = dict(os.environ)
    for key in list(env):
        if key.startswith("GIT_"):
            env.pop(key)
    env.update(GIT_CONFIG_NOSYSTEM="1", GIT_CONFIG_GLOBAL=os.devnull,
               GIT_TERMINAL_PROMPT="0", GIT_OPTIONAL_LOCKS="0")
    result = subprocess.run(["git","-c","core.hooksPath=/dev/null","-c","core.fsmonitor=false",
                             "-c","core.attributesFile=/dev/null","-C",str(directory),*args],
                            env=env, stdin=subprocess.DEVNULL, stdout=subprocess.PIPE,
                            stderr=subprocess.PIPE, timeout=60, check=False)
    if result.returncode:
        raise RuntimeError("Git operation failed: "+args[0])
    if len(result.stdout)>1048576:
        raise RuntimeError("Git output limit")
    return result.stdout.decode("utf-8",errors="strict")

def check_base(base):
    base = Path(base)
    base.mkdir(mode=0o700, parents=True, exist_ok=True)
    if base.is_symlink() or not base.is_dir():
        raise ValueError("Invalid Forge directory")
    os.chmod(base,0o700)
    return base

def save(directory, data):
    fd, tmp = tempfile.mkstemp(prefix=".manifest-",dir=directory)
    try:
        with os.fdopen(fd,"w",encoding="utf-8") as out:
            json.dump(data,out,ensure_ascii=False)
            out.flush()
            os.fsync(out.fileno())
        os.replace(tmp,directory/"manifest.json")
    finally:
        if os.path.exists(tmp):
            os.unlink(tmp)

def load(directory):
    p=directory/"manifest.json"
    if p.is_symlink() or not p.is_file() or p.stat().st_size>32768:
        raise ValueError("Invalid manifest")
    d=json.loads(p.read_text(encoding="utf-8"))
    if not isinstance(d,dict) or d.get("id")!=directory.name or not ID.fullmatch(directory.name):
        raise ValueError("Invalid candidate identity")
    if d.get("scope") not in SCOPES or not isinstance(d.get("base"),str) or not SHA.fullmatch(d["base"]):
        raise ValueError("Invalid candidate scope or base")
    if not isinstance(d.get("task"),str) or not 0<len(d["task"])<=500:
        raise ValueError("Invalid task")
    return d

def validate_title(value):
    if not isinstance(value,str) or not 1<=len(value.strip())<=80 or len(value)>80:
        raise ValueError("Invalid task title")
    if any(unicodedata.category(c).startswith("C") or c in ("\u2028","\u2029") for c in value):
        raise ValueError("Invalid title characters")
    return value.strip()

def prepare(task, scope, root=ROOT, base=BASE, title=None):
    if title is not None:title=validate_title(title)
    if not isinstance(task,str) or not 0<len(task.strip())<=500 or scope not in SCOPES:
        raise ValueError("Invalid task or scope")
    root=Path(root).resolve()
    if git(root,"status","--porcelain","--untracked-files=all").strip():
        raise ValueError("Source repository must be clean; do not reset it")
    commit=git(root,"rev-parse","HEAD").strip()
    if not SHA.fullmatch(commit):
        raise ValueError("Invalid base commit")
    base=check_base(base)
    # Refuse nested candidate creation and any destination inside the source.
    if base.resolve()==root or root in base.resolve().parents or base.resolve() in root.parents:
        raise ValueError("Forge and source must be separate")
    cid=uuid.uuid4().hex[:12]
    directory=base/cid
    directory.mkdir(mode=0o700)
    checkout=directory/"checkout"
    data={"id":cid,"base":commit,"scope":scope,"task":task.strip(),
          "created":int(time.time()),"status":"PREPARING","changed":[]}
    if title is not None:data["title"]=title
    save(directory,data)
    try:
        # No shared objects/worktree, remote access, checkout hooks or automatic push.
        git(directory,"clone","--no-local","--no-hardlinks","--no-checkout","--",str(root),str(checkout))
        git(checkout,"remote","remove","origin")
        git(checkout,"switch","-c","forge/"+cid,commit)
        if git(checkout,"rev-parse","HEAD").strip()!=commit:
            raise RuntimeError("Base mismatch")
        data["status"]="PREPARED"
    except Exception:
        data["status"]="PREPARE_FAILED"
        save(directory,data)
        raise
    save(directory,data)
    return data, checkout

def inspect_candidate(cid, base=BASE, *, persist=True):
    if not isinstance(cid,str) or not ID.fullmatch(cid):
        raise ValueError("Invalid candidate ID")
    directory=Path(base)/cid
    if directory.is_symlink() or not directory.is_dir():
        raise ValueError("Invalid candidate directory")
    data=load(directory)
    checkout=directory/"checkout"
    if checkout.is_symlink() or not checkout.is_dir() or (checkout/".git").is_symlink() or not (checkout/".git").is_dir():
        raise ValueError("Invalid checkout")
    if git(checkout,"rev-parse","--show-toplevel").strip()!=str(checkout.resolve()):
        raise ValueError("Wrong repository")
    if git(checkout,"remote").strip():
        raise ValueError("Unexpected remote")
    # Compare committed, staged and unstaged changes to the pinned base.
    changed=set(filter(None,git(checkout,"diff","--name-only","--no-renames","-z",data["base"],"--").split("\x00")))
    changed.update(filter(None,git(checkout,"ls-files","--others","--exclude-standard","-z").split("\x00")))
    allowed=SCOPES[data["scope"]]
    blocked=set(changed)-allowed
    for path in changed & allowed:
        target=checkout/path
        if any((checkout/Path(*Path(path).parts[:n])).is_symlink() for n in range(1,len(Path(path).parts)+1)):
            blocked.add(path)
        if target.exists() and not target.is_file():
            blocked.add(path)
        if not target.exists():
            blocked.add(path)
    status="OUT_OF_SCOPE" if blocked else ("REVIEW_REQUIRED" if changed else "NO_CHANGES")
    data.update(status=status,changed=sorted(changed)[:50],blocked=sorted(blocked)[:50],
                reviewed_at=int(time.time()))
    if persist:
        save(directory,data)
    return data

def list_candidates(base=BASE):
    base=Path(base)
    if not base.is_dir() or base.is_symlink():
        return []
    rows=[]
    for directory in sorted(base.iterdir(),key=lambda p:p.name)[:100]:
        if not ID.fullmatch(directory.name) or directory.is_symlink() or not directory.is_dir():
            continue
        try:
            data=load(directory)
            # Do not send task text, source code, file paths or credentials to bridge UI.
            rows.append({k:data[k] for k in ("id","base","scope","status","created")})
        except (OSError,ValueError,KeyError,TypeError):
            continue
    return sorted(rows,key=lambda r:r["created"],reverse=True)[:12]

def main():
    p=argparse.ArgumentParser(description=__doc__)
    sub=p.add_subparsers(dest="cmd",required=True)
    create=sub.add_parser("prepare")
    create.add_argument("--scope",choices=sorted(SCOPES),required=True)
    create.add_argument("--task",required=True)
    review=sub.add_parser("review")
    review.add_argument("id")
    sub.add_parser("list")
    args=p.parse_args()
    try:
        if args.cmd=="prepare":
            data,path=prepare(args.task,args.scope)
            print("CANDIDATE:",data["id"])
            print("BASE:",data["base"])
            print("CHECKOUT:",path)
            print("ALLOWED FILES:",", ".join(sorted(SCOPES[data["scope"]])))
            print("Prepared only. No build, merge or deployment.")
        elif args.cmd=="review":
            print(json.dumps(inspect_candidate(args.id),ensure_ascii=False,indent=2))
        else:
            print(json.dumps(list_candidates(),ensure_ascii=False,indent=2))
    except (ValueError,OSError,RuntimeError,subprocess.TimeoutExpired) as exc:
        print("FORGE ERROR:",str(exc))
        return 1
    return 0

if __name__=="__main__":
    raise SystemExit(main())
