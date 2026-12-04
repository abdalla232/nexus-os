#!/usr/bin/env python3
"""Read-only Termux tool availability inventory. No execution, network or secrets."""
import json
import os
import sys
from pathlib import Path

TOOLS = ("bash", "python", "node", "npm", "git", "codex", "clang", "java", "pkg")
def inspect(prefix):
    base = Path(prefix)
    if not base.is_absolute() or not base.is_dir():
        raise ValueError("Run in Termux with a valid PREFIX")
    result = {}
    for name in TOOLS:
        path = base / "bin" / name
        result[name] = "AVAILABLE" if path.is_file() and os.access(path, os.X_OK) else "MISSING"
    return result

if __name__ == "__main__":
    try:
        result = inspect(os.environ.get("PREFIX", ""))
    except (ValueError, OSError) as exc:
        print(str(exc), file=sys.stderr)
        sys.exit(1)
    print(json.dumps({"mode": "availability-only", "tools": result}, indent=2))
