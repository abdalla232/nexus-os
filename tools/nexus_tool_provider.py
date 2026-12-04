"""Fixed local inventory and version probes, not a general command executor."""
import os
import re
import selectors
import signal
import subprocess
import tempfile
import time
from pathlib import Path
from nexus_termux_inventory import TOOLS, inspect

ARGS = {n: ("--version",) for n in ("bash", "python", "node", "npm", "git", "codex", "clang")}
ARGS["java"] = ("-version",)
PATTERNS = {
    "bash": r"GNU bash, version ([0-9]+(?:\.[0-9]+){1,3})",
    "python": r"Python ([0-9]+(?:\.[0-9]+){1,3})",
    "node": r"^v([0-9]+(?:\.[0-9]+){1,3})",
    "npm": r"^([0-9]+(?:\.[0-9]+){1,3})",
    "git": r"git version ([0-9]+(?:\.[0-9]+){1,3})",
    "codex": r"codex(?:-cli)?\s+([0-9]+(?:\.[0-9]+){1,3})",
    "clang": r"clang version ([0-9]+(?:\.[0-9]+){1,3})",
    "java": r'(?:openjdk|java) version "([0-9]+(?:\.[0-9]+){0,3})',
}
MAX_OUTPUT = 8192
TIMEOUT = 3

def version_number(name, output):
    match = re.search(PATTERNS[name], output, re.MULTILINE)
    return match.group(1) if match else None

def run_version(prefix, name, work):
    if name not in ARGS:
        raise ValueError("Unsupported probe")
    exe = Path(prefix) / "bin" / name
    if not exe.is_file() or not os.access(exe, os.X_OK):
        return {"status": "MISSING"}
    # Known installed tools only. No user-supplied arguments, inherited auth,
    # shell interpolation, persistent working directory or raw output.
    env = {"PATH": str(Path(prefix) / "bin") + ":/system/bin",
           "PREFIX": str(prefix), "HOME": work, "TMPDIR": work,
           "LANG": "C", "LC_ALL": "C", "CODEX_HOME": str(Path(work) / "codex"),
           "XDG_CACHE_HOME": work, "XDG_CONFIG_HOME": work, "XDG_DATA_HOME": work,
           "npm_config_cache": str(Path(work) / "npm-cache"),
           "npm_config_update_notifier": "false", "NO_COLOR": "1"}
    p = None
    try:
        p = subprocess.Popen([str(exe), *ARGS[name]], cwd=work, env=env,
                             stdin=subprocess.DEVNULL, stdout=subprocess.PIPE,
                             stderr=subprocess.STDOUT, start_new_session=True)
        deadline = time.monotonic() + TIMEOUT
        chunks = bytearray()
        with selectors.DefaultSelector() as sel:
            sel.register(p.stdout, selectors.EVENT_READ)
            while True:
                remaining = deadline - time.monotonic()
                if remaining <= 0 or not sel.select(remaining):
                    return {"status": "TIMEOUT"}
                chunk = os.read(p.stdout.fileno(), 1024)
                if not chunk:
                    break
                chunks.extend(chunk)
                if len(chunks) > MAX_OUTPUT:
                    return {"status": "OUTPUT_LIMIT"}
        try:
            code = p.wait(timeout=max(0.01, deadline-time.monotonic()))
        except subprocess.TimeoutExpired:
            return {"status": "TIMEOUT"}
        if code != 0:
            return {"status": "FAILED"}
        value = version_number(name, chunks.decode("utf-8", errors="replace"))
        return {"status": "VERIFIED", "version": value} if value else {"status": "UNRECOGNIZED"}
    except (OSError, ValueError):
        return {"status": "FAILED"}
    finally:
        if p is not None:
            if p.poll() is None:
                try:
                    os.killpg(p.pid, signal.SIGKILL)
                except ProcessLookupError:
                    pass
                try:
                    p.wait(timeout=1)
                except subprocess.TimeoutExpired:
                    pass
            p.stdout.close()

def snapshot(prefix, versions=False):
    availability = inspect(prefix)
    result = []
    for name in TOOLS:
        state = availability[name]
        row = {"name": name, "status": state}
        if versions and state == "AVAILABLE":
            if name not in ARGS:
                row["status"] = "AVAILABLE"
            else:
                with tempfile.TemporaryDirectory(prefix="nexus-tool-probe-") as work:
                    row.update(run_version(prefix, name, work))
        result.append(row)
    return {"mode": "fixed-version-check" if versions else "availability-only", "tools": result}
