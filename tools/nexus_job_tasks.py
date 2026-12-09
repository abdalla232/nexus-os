"""Built-in Nexus diagnostics and fixed public API probes. No user supplied code or paths."""
import json
import os
import platform
import sys
import tempfile
from pathlib import Path

def run(name):
    if name in ("project_syntax_check","project_regression_check","build_environment_check"):
        sys.dont_write_bytecode=True
        sys.path.insert(0,str(Path(__file__).resolve().parent))
        from nexus_developer_tools import run as developer_run
        builder=Path(os.environ["NEXUS_BUILDER_DIR"]) if name=="build_environment_check" else None
        return developer_run(name,Path(__file__).resolve().parent.parent,Path(os.environ["PREFIX"]),builder)
    if name == "session_learn":
        sys.path.insert(0, str(Path(__file__).resolve().parent))
        from nexus_memory import learn_latest
        return learn_latest(os.environ["NEXUS_RESEARCH_DB"], os.environ["NEXUS_MEMORY_DB"])
    if name == "session_research":
        sys.path.insert(0, str(Path(__file__).resolve().parent))
        from nexus_core import review_latest
        return review_latest(os.environ["NEXUS_RESEARCH_DB"])
    if name == "python_check":
        return {"python": platform.python_version(), "architecture": platform.machine(),
                "json_roundtrip": json.loads(json.dumps({"ok": True}))["ok"]}
    if name == "tools_check":
        prefix = Path(os.environ["PREFIX"])
        names = ("bash", "python", "node", "npm", "git", "codex", "clang", "java", "pkg")
        return {n: (prefix / "bin" / n).is_file() and os.access(prefix / "bin" / n, os.X_OK) for n in names}
    if name == "workspace_check":
        # Only the newly created disposable working directory is touched.
        with tempfile.TemporaryDirectory(dir=os.getcwd()) as directory:
            p = Path(directory) / "probe.txt"
            p.write_text("NEXUS_WORKSPACE_OK", encoding="utf-8")
            return {"write_read": p.read_text(encoding="utf-8") == "NEXUS_WORKSPACE_OK",
                    "temporary_workspace": True}
    if name in ("api_anything_check", "api_anything_read"):
        # -I drops script directory; insert only this trusted repository directory.
        sys.path.insert(0, str(Path(__file__).resolve().parent))
        from nexus_api import run as api_run
        return api_run(name)
    raise ValueError("unknown script")

if __name__ == "__main__":
    if len(sys.argv) != 2:
        raise SystemExit(2)
    try:
        print(json.dumps(run(sys.argv[1]), separators=(",", ":"), allow_nan=False) if sys.argv[1] in ("session_research", "session_learn") else json.dumps(run(sys.argv[1]), indent=2))
    except Exception as exc:
        if sys.argv[1] not in ("api_anything_check", "api_anything_read"):
            raise
        from nexus_api import ApiUnavailable
        code = str(exc) if isinstance(exc, ApiUnavailable) else type(exc).__name__
        print(json.dumps({"provider": "api-anything", "ok": False, "reason": code}))
        raise SystemExit(1) from None
