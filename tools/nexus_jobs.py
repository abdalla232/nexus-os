"""Bounded single-job registry for explicitly approved built-in diagnostics."""
import os
import subprocess
import sys
import tempfile
import threading
import time
import uuid
from pathlib import Path

CATALOG = {
    "python_check": {"id": "python_check", "en": "Python self-test", "ar": "اختبار Python", "scope": "read-only"},
    "tools_check": {"id": "tools_check", "en": "Tool availability", "ar": "فحص الأدوات", "scope": "read-only"},
    "workspace_check": {"id": "workspace_check", "en": "Temporary workspace test", "ar": "اختبار مساحة عمل مؤقتة", "scope": "temporary-write"},
}
SKILLS = ("nexus-codex-integration", "nexus-forge-workflow", "nexus-mobile-qa",
          "nexus-release-guardian", "nexus-runtime-compat")
ROOT = Path(__file__).resolve().parent.parent
ACTIVE = {"QUEUED", "RUNNING", "STOPPING"}
class Registry:
    def __init__(self, shared_lock):
        self.shared_lock = shared_lock
        self.lock = threading.Lock()
        self.rows = []
        self.cancel = {}
        self.closing = False

    def catalog(self):
        return {"scripts": list(CATALOG.values()), "skills": [
            {"id": name, "present": (ROOT / ".agents" / "skills" / name / "SKILL.md").is_file()}
            for name in SKILLS]}

    def list(self):
        with self.lock:
            return {"jobs": [dict(r) for r in self.rows]}

    def start(self, name):
        if not isinstance(name, str) or name not in CATALOG:
            raise ValueError("unknown script")
        with self.lock:
            if self.closing or not self.shared_lock.acquire(False):
                return None
            row = {"id": str(uuid.uuid4()), "script": name, "status": "QUEUED",
                   "started": int(time.time()), "elapsed_ms": 0, "log": ""}
            stop = threading.Event()
            self.rows.insert(0, row)
            del self.rows[20:]
            self.cancel[row["id"]] = stop
            try:
                threading.Thread(target=self._run, args=(row, stop), daemon=True,
                                 name="nexus-diagnostic").start()
            except Exception:
                row.update(status="FAILED", log="Unable to start worker")
                self.cancel.pop(row["id"], None)
                self.shared_lock.release()
                raise
            return dict(row)

    def stop(self, identifier):
        with self.lock:
            row = next((r for r in self.rows if r["id"] == identifier), None)
            if not row or row["status"] not in ACTIVE:
                return False
            self.cancel[identifier].set()
            row["status"] = "STOPPING"
            return True

    def shutdown(self):
        with self.lock:
            self.closing = True
            for event in self.cancel.values():
                event.set()

    def _run(self, row, stop):
        started = time.monotonic()
        status, log = "FAILED", "Diagnostic failed"
        p = None
        try:
            with self.lock:
                if not stop.is_set():
                    row["status"] = "RUNNING"
            if stop.is_set():
                status, log = "STOPPED", "Cancelled before execution"
                return
            prefix = os.environ.get("PREFIX", "")
            if not prefix or not Path(prefix).is_absolute():
                raise ValueError("Termux PREFIX missing")
            with tempfile.TemporaryDirectory(prefix="nexus-job-") as work:
                env = {"PREFIX": prefix, "PATH": prefix + "/bin:/system/bin",
                       "HOME": work, "TMPDIR": work, "LANG": "C.UTF-8"}
                # Fixed, repository-owned code only. No arbitrary paths or arguments.
                p = subprocess.Popen([sys.executable, "-I", str(ROOT / "tools" / "nexus_job_tasks.py"), row["script"]],
                                     cwd=work, env=env, stdin=subprocess.DEVNULL,
                                     stdout=subprocess.PIPE, stderr=subprocess.PIPE)
                deadline = time.monotonic() + 10
                while True:
                    if stop.is_set():
                        status, log = "STOPPED", "Cancelled by user"
                        break
                    if time.monotonic() >= deadline:
                        status, log = "TIMEOUT", "10 second limit reached"
                        break
                    try:
                        out, err = p.communicate(timeout=0.2)
                    except subprocess.TimeoutExpired:
                        continue
                    # Output is bounded by the fixed task implementation.
                    if p.returncode == 0 and len(out) <= 4096:
                        status, log = "COMPLETED", out.decode("utf-8", errors="replace")
                    else:
                        status, log = "FAILED", "Diagnostic exit or output limit"
                    break
                if p.poll() is None:
                    p.kill()
                    p.communicate(timeout=2)
        except Exception as exc:
            status, log = "FAILED", type(exc).__name__
        finally:
            if p is not None and p.poll() is None:
                try:
                    p.kill()
                    p.communicate(timeout=2)
                except Exception:
                    pass
            with self.lock:
                if stop.is_set() and status == "COMPLETED":
                    # A late cancel does not undo completed work.
                    log += "\nStop requested at completion."
                row.update(status=status, log=log[:4096],
                           elapsed_ms=int((time.monotonic()-started)*1000))
                self.cancel.pop(row["id"], None)
                self.shared_lock.release()
