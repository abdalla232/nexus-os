"""Built-in Nexus diagnostics. No user supplied code, filenames, or network."""
import json
import os
import platform
import sys
import tempfile
from pathlib import Path

def run(name):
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
    raise ValueError("unknown script")

if __name__ == "__main__":
    if len(sys.argv) != 2:
        raise SystemExit(2)
    print(json.dumps(run(sys.argv[1]), indent=2))
