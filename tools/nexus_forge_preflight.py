"""Owner-requested Forge readiness inspection; no execution or manifest writes."""
import subprocess
import time
from pathlib import Path


def decide(facts):
    """Report a recommended stage, never a permission grant."""
    if not facts["head_matches"] or facts["status"] not in ("NO_CHANGES","REVIEW_REQUIRED"):
        return "BLOCKED", ["CANDIDATE_SCOPE_OR_BASE"]
    if facts["plan_recorded"] and not facts["plan_matches"]:
        return "BLOCKED", ["PLAN_EVIDENCE_MISMATCH"]
    if not facts["guardian_ready"]:
        return "BLOCKED", ["GUARDIAN_PAUSED_OR_UNAVAILABLE"]
    if not facts["plan_recorded"]:
        return ("PLAN_REVIEW", []) if facts["status"]=="NO_CHANGES" else ("MANUAL_REVIEW", ["CHANGES_WITHOUT_PLAN"])
    if facts["scope"]=="docs":
        return "REVIEW_DOCUMENT", []
    if not facts["source_matches"]:
        return "BLOCKED", ["STATIC_CONTRACT_OR_SOURCE_MISMATCH"]
    if facts["status"]=="NO_CHANGES":
        return "PROPOSE_EDIT", []
    if not facts["test_matches"]:
        if facts["test_failed"]:
            return "REVIEW_TEST_FAILURE", []
        return ("TEST_PREVIEW", []) if facts["test_resources"] else ("BLOCKED", ["TEST_RESOURCES_OR_TOOLCHAIN"])
    if not facts["build_base_pinned"]:
        return "BLOCKED", ["BUILD_BASE_NOT_PINNED"]
    if not facts["build_resources"]:
        return "BLOCKED", ["BUILD_RESOURCES_OR_TOOLCHAIN"]
    return "BUILD_PREVIEW", []


def report(cid, guardian, base=None, root=None):
    from nexus_forge import BASE, ROOT, ID, git, load, inspect_candidate
    from nexus_forge_planner import read_plan
    from nexus_forge_developer import TARGET, source_dir, read_source
    from nexus_forge_reviewer import review, reference_source, verify_backend
    from nexus_forge_tester import verified_candidate, EXPECTED, toolchain
    from nexus_forge_ui_tester import resources
    from nexus_forge_ui_builder import PINS
    from nexus_release_gate import require_resources, environment
    import os

    base, root = Path(BASE if base is None else base), Path(ROOT if root is None else root)
    if not isinstance(cid,str) or not ID.fullmatch(cid) or base.is_symlink():
        raise ValueError("Invalid candidate")
    directory = base/cid
    if directory.is_symlink() or not directory.is_dir():
        raise ValueError("Invalid candidate directory")
    recorded = load(directory)
    if recorded["status"] in ("PREPARING","PREPARE_FAILED"):
        raise ValueError("Preparation incomplete")
    data = inspect_candidate(cid,base,persist=False)
    checkout = directory/"checkout"
    policy = guardian.snapshot()
    facts = {
        "scope":data["scope"], "status":data["status"],
        "head_matches":git(checkout,"rev-parse","HEAD").strip()==data["base"],
        "guardian_ready":policy.get("ready") is True and policy.get("paused") is False,
        "plan_recorded":data.get("plan_status") is not None, "plan_matches":False,
        "source_matches":False,"test_matches":False,"test_failed":False,
        "test_resources":False,"build_base_pinned":data["base"] in PINS,"build_resources":False}
    if facts["plan_recorded"]:
        try:
            plan = read_plan(cid,base)
            facts["plan_matches"] = bool(data.get("plan_sha256")) and plan["sha256"]==data["plan_sha256"]
        except (OSError,ValueError,TypeError,KeyError,RecursionError):
            pass
    if facts["head_matches"] and data["scope"]=="chat-ui":
        try:
            if data["status"]=="NO_CHANGES":
                old = git(checkout,"show",data["base"]+":"+TARGET)
                fd = source_dir(checkout)
                try:
                    current = read_source(fd)
                finally:
                    os.close(fd)
                facts["source_matches"] = (current==old and review(old,reference_source())[0] and verify_backend()[0]
                                           and not git(checkout,"status","--porcelain","--untracked-files=all").strip())
            elif data["status"]=="REVIEW_REQUIRED":
                checked,_,digest = verified_candidate(cid,base,persist=False)
                facts["source_matches"] = checked["base"]==data["base"]
                facts["test_matches"] = facts["source_matches"] and checked.get("test_status")=="KOTLIN_TESTED" and checked.get("test_source_sha256")==digest and checked.get("test_log","").strip()==EXPECTED
                facts["test_failed"] = checked.get("test_status") in ("COMPILE_FAILED","CONTRACT_FAILED") and checked.get("test_source_sha256")==digest
        except (OSError,ValueError,TypeError,KeyError,RuntimeError,subprocess.TimeoutExpired):
            pass
        if facts["source_matches"] and not facts["test_matches"]:
            try:
                toolchain()
                facts["test_resources"] = bool(resources())
            except (OSError,ValueError,RuntimeError):
                pass
        if facts["test_matches"] and facts["build_base_pinned"]:
            try:
                require_resources()
                environment()
                facts["build_resources"] = git(root,"rev-parse",data["base"]+"^{commit}").strip()==data["base"]
            except (OSError,ValueError,RuntimeError,subprocess.TimeoutExpired):
                pass
    stage, blockers = decide(facts)
    return {"schema":"nexus-forge-preflight-v1","id":cid,"base":data["base"],"next":stage,
            "blockers":blockers,"evidence":facts,"observed_at":int(time.time()),
            "approval_required":True,"execution_performed":False,"install_allowed":False}
