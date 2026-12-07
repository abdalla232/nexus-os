"""Bounded, read-only dashboard projection; recorded evidence, not a live release gate."""
import itertools
import json
import os
import re
import stat
import unicodedata
from pathlib import Path

BUILDER=Path.home()/"nexus-builder"
ID=re.compile(r"[0-9a-f]{12}")
RID=re.compile(r"[0-9a-f]{12}-[0-9a-f]{8}")
SID=re.compile(r"[0-9a-f]{12}-[0-9a-f]{8}-[0-9a-f]{8}")
SHA=re.compile(r"[0-9a-f]{40}")
DIGEST=re.compile(r"[0-9a-f]{64}")
CANDIDATE={"PREPARING","PREPARED","PREPARE_FAILED","NO_CHANGES","REVIEW_REQUIRED","OUT_OF_SCOPE"}
PLAN={"PLAN_READY","DOCUMENT_APPLIED"}
DEVELOPER={"CODE_APPLIED_UNTESTED"}
TEST={"KOTLIN_TESTED","COMPILE_FAILED","CONTRACT_FAILED"}
RELEASE={"BUILDING","APK_BUILT_VERIFICATION_PENDING","APK_BUILT_SIGNATURE_VERIFIED","BUILD_OR_VERIFICATION_FAILED"}
RECOVERY={"SNAPSHOT_IN_PROGRESS","APK_SNAPSHOT_VERIFIED","SNAPSHOT_FAILED"}

def one(value,allowed):
    return value if isinstance(value,str) and value in allowed else "NOT_RECORDED"

def matches(value,pattern):
    return isinstance(value,str) and pattern.fullmatch(value) is not None

def integer(value,max_value=10**13):
    return value if type(value) is int and 0<=value<=max_value else None

def short_digest(value):
    return value[:12] if matches(value,DIGEST) else None

def read_rows(root,pattern,project):
    root=Path(root)
    if not root.exists():return [],False,0
    if root.is_symlink() or not root.is_dir():raise OSError("Invalid dashboard directory")
    rows=[];invalid=0
    # Bound directory work even if a malformed workspace is unusually large.
    with os.scandir(root) as scan:
        entries=list(itertools.islice(scan,201))
    for entry in entries[:200]:
        if not pattern.fullmatch(entry.name):continue
        try:
            if not entry.is_dir(follow_symlinks=False):raise ValueError("Invalid directory")
            path=Path(entry.path)/"manifest.json"
            fd=os.open(path,os.O_RDONLY|os.O_NOFOLLOW|os.O_NONBLOCK)
            with os.fdopen(fd,"rb") as f:
                info=os.fstat(f.fileno())
                if not stat.S_ISREG(info.st_mode) or info.st_size>32768:raise ValueError("Invalid manifest")
                raw=f.read(32769)
            if len(raw)>32768:raise ValueError("Manifest too large")
            data=json.loads(raw)
            if not isinstance(data,dict):raise ValueError("Invalid manifest")
            rows.append(project(entry.name,data))
        except (OSError,ValueError,TypeError,KeyError,RecursionError):
            invalid+=1
    rows.sort(key=lambda x:(x.get("created") or 0,x["id"]),reverse=True)
    return rows[:12],len(entries)>200 or len(rows)>12,invalid

def display_title(d):
    # Local authenticated owner dashboard only. Never return the entire long task,
    # arbitrary manifest fields, or control/bidi override characters.
    title=d.get("title")
    value=title if isinstance(title,str) and title.strip() else d.get("task")
    if not isinstance(value,str):return None
    first=next((line for line in value.splitlines() if line.strip()),"")
    clean="".join(c for c in first if not unicodedata.category(c).startswith("C"))
    clean=" ".join(clean.split())
    return (clean[:79]+"…" if len(clean)>80 else clean) or None

def candidate(cid,d):
    if d.get("id")!=cid or not matches(d.get("base"),SHA) or one(d.get("scope"),{"docs","chat-ui"})=="NOT_RECORDED":
        raise ValueError("Candidate identity mismatch")
    source=d.get("source_sha256")
    test=one(d.get("test_status"),TEST)
    # Historical test evidence is associated with recorded source digest only.
    if test=="KOTLIN_TESTED" and (not matches(source,DIGEST) or source!=d.get("test_source_sha256")
        or (not isinstance(d.get("test_log"),str) or d["test_log"].strip()!="KOTLIN_CONTRACT_PASS 23")
        or d.get("status")!="REVIEW_REQUIRED"):
        test="EVIDENCE_MISMATCH"
    expected = "docs/FORGE_NOTES.md" if d["scope"] == "docs" else "app/src/main/java/com/nexus/os/ChatPresentation.kt"
    changed = [expected] if d.get("status") == "REVIEW_REQUIRED" and d.get("changed") == [expected] else []
    return {"id":cid,"title":display_title(d),"scope":d["scope"],"base":d["base"][:12],"status":one(d.get("status"),CANDIDATE),
            "plan":one(d.get("plan_status"),PLAN),"developer":one(d.get("developer_status"),DEVELOPER),
            "test":test,"test_ms":integer(d.get("test_duration_ms")),"source_digest":short_digest(source),
            "created":integer(d.get("created")),"changed_files":changed,
            "_base":d["base"],"_source":source if matches(source,DIGEST) else None,
            "_document":matches(d.get("document_sha256"),DIGEST)}

def release(rid,d):
    if d.get("candidate")!=rid[:12]:raise ValueError("Release identity mismatch")
    status=one(d.get("status"),RELEASE)
    if status=="APK_BUILT_SIGNATURE_VERIFIED" and (d.get("package")!="com.nexus.os.preview"
        or not all(matches(d.get(k),DIGEST) for k in ("apk_sha256","signer_sha256","source_sha256"))):
        status="EVIDENCE_MISMATCH"
    return {"id":rid,"candidate":rid[:12],"status":status,"build_ms":integer(d.get("build_duration_ms")),
            "apk_digest":short_digest(d.get("apk_sha256")),"source_digest":short_digest(d.get("source_sha256")),
            "created":integer(d.get("created")),
            "_base":d.get("base") if matches(d.get("base"),SHA) else None,
            "_source":d.get("source_sha256") if matches(d.get("source_sha256"),DIGEST) else None,
            "_apk":matches(d.get("apk_sha256"),DIGEST)}

def recovery(sid,d):
    if d.get("release")!=sid[:21]:raise ValueError("Snapshot identity mismatch")
    status=one(d.get("status"),RECOVERY)
    if status=="APK_SNAPSHOT_VERIFIED" and (d.get("signer_match") is not True or
        not all(matches(d.get(k),DIGEST) for k in ("previous_sha256","candidate_sha256","signer_sha256"))):
        status="EVIDENCE_MISMATCH"
    return {"id":sid,"release":sid[:21],"status":status,"signer_match":status=="APK_SNAPSHOT_VERIFIED",
            "app_data_backed_up":False,"rollback_tested":False,"created":integer(d.get("created"))}

def recorded_progress(row,releases):
    """Count recorded milestones, not elapsed time or release authorization."""
    prepared=row["status"] in {"PREPARED","NO_CHANGES","REVIEW_REQUIRED","OUT_OF_SCOPE"}
    planned=row["plan"] in {"PLAN_READY","DOCUMENT_APPLIED"}
    if row["scope"]=="docs":
        drafted=(row["plan"]=="DOCUMENT_APPLIED" and row["status"]=="REVIEW_REQUIRED" and row["_document"])
        steps=[prepared,planned,drafted]
    else:
        applied=(row["developer"]=="CODE_APPLIED_UNTESTED" and row["status"]=="REVIEW_REQUIRED" and bool(row["_source"]))
        tested=applied and row["test"]=="KOTLIN_TESTED"
        matching=[r for r in releases if r["candidate"]==row["id"] and row["_source"]
                  and r["_source"]==row["_source"] and r["_base"]==row["_base"]]
        built=tested and any(r["_apk"] and r["status"] in {"APK_BUILT_VERIFICATION_PENDING","APK_BUILT_SIGNATURE_VERIFIED"} for r in matching)
        verified=built and any(r["_apk"] and r["status"]=="APK_BUILT_SIGNATURE_VERIFIED" for r in matching)
        steps=[prepared,planned,applied,tested,built,verified]
    return {"done":sum(bool(s) for s in steps),"total":len(steps),
            "steps":[bool(s) for s in steps],"basis":"recorded"}

def dashboard(builder=BUILDER):
    builder=Path(builder)
    if builder.is_symlink():raise OSError("Invalid builder directory")
    groups=[("candidates","forge-workspaces",ID,candidate),
            ("releases","release-candidates",RID,release),
            ("snapshots","recovery-snapshots",SID,recovery)]
    result={"schema":1,"mode":"recorded-read-only","live_validation":False}
    truncated=False;invalid=0
    for key,path,pattern,project in groups:
        rows,limited,bad=read_rows(builder/path,pattern,project)
        result[key]=rows;truncated|=limited;invalid+=bad
    for row in result["candidates"]:
        row["progress"]=recorded_progress(row,result["releases"])
    for key in ("candidates","releases"):
        for row in result[key]:
            for private in [k for k in row if k.startswith("_")]:del row[private]
    result.update(truncated=truncated,invalid_records=invalid)
    return result
