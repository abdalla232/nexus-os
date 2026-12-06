"""Bounded single-job registry for explicitly approved built-in diagnostics."""
import os
import json
import stat
import signal
import subprocess
import sys
import tempfile
import threading
import time
import uuid
from pathlib import Path

CATALOG = {
    "session_learn": {"id": "session_learn", "en": "Learn from paper sessions", "ar": "التعلم من جلسات التداول الورقي", "scope": "local-read and research-memory-write (no trading changes)"},
    "session_research": {"id": "session_research", "en": "Review latest paper session", "ar": "بحث ومراجعة آخر جلسة ورقية", "scope": "local-read-only (paper ledger; bounded replay)"},
    "python_check": {"id": "python_check", "en": "Python self-test", "ar": "اختبار Python", "scope": "read-only"},
    "tools_check": {"id": "tools_check", "en": "Tool availability", "ar": "فحص الأدوات", "scope": "read-only"},
    "workspace_check": {"id": "workspace_check", "en": "Temporary workspace test", "ar": "اختبار مساحة عمل مؤقتة", "scope": "temporary-write"},
    "api_anything_check": {"id": "api_anything_check", "en": "API Anything MCP catalog test", "ar": "اختبار MCP وفهرس API Anything", "scope": "local-read-only"},
    "api_anything_read": {"id": "api_anything_read", "en": "API Anything public HTTP test", "ar": "اختبار قراءة HTTP عامة", "scope": "public-network-read (Hacker News front page)"},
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
        self.ledger = None
        self.ledger_error = False
        self.api_read_last = None

    def attach_ledger(self, directory):
        # Call after the listener has bound, before any requests are served.
        directory = Path(directory)
        directory.mkdir(mode=0o700, exist_ok=True)
        if directory.is_symlink() or not directory.is_dir():
            raise ValueError("Invalid ledger directory")
        os.chmod(directory, 0o700)
        path = directory / "jobs.json"
        with self.lock:
            if self.rows or self.cancel or self.ledger is not None:
                raise RuntimeError("Registry already initialized")
            if path.is_symlink():
                raise ValueError("Invalid ledger file")
            if path.exists():
                info = path.stat()
                if not stat.S_ISREG(info.st_mode) or info.st_size > 262144:
                    raise ValueError("Invalid ledger file")
                data = json.loads(path.read_text(encoding="utf-8"))
                if not isinstance(data, list) or len(data) > 20:
                    raise ValueError("Invalid ledger rows")
                ids = set()
                for row in data:
                    if not isinstance(row, dict) or set(row) != {"id","script","status","started","elapsed_ms","log"}:
                        raise ValueError("Invalid job record")
                    if (not isinstance(row["id"], str) or str(uuid.UUID(row["id"])) != row["id"]
                            or row["id"] in ids or row["script"] not in CATALOG
                            or row["status"] not in ACTIVE | {"COMPLETED","FAILED","STOPPED","TIMEOUT","INTERRUPTED"}
                            or type(row["started"]) is not int or type(row["elapsed_ms"]) is not int
                            or not isinstance(row["log"], str) or len(row["log"]) > 4096):
                        raise ValueError("Invalid job record")
                    ids.add(row["id"])
                    if row["status"] in ACTIVE:
                        row.update(status="INTERRUPTED", log="Bridge restarted; prior outcome unknown. Not resumed.")
                self.rows = data
                self.api_read_last = max((r["started"] for r in data if r["script"] == "api_anything_read"), default=None)
            self.ledger = path
            self._save()

    def _save(self):
        if self.ledger is None:
            return
        tmp = None
        try:
            fd, tmp = tempfile.mkstemp(prefix=".jobs-", dir=self.ledger.parent)
            with os.fdopen(fd, "w", encoding="utf-8") as file:
                json.dump(self.rows, file, ensure_ascii=False)
                file.flush()
                os.fsync(file.fileno())
            os.replace(tmp, self.ledger)
            tmp = None
        except (OSError, ValueError):
            self.ledger_error = True
            raise
        finally:
            if tmp is not None:
                try:
                    os.unlink(tmp)
                except OSError:
                    pass

    def _record(self):
        try:
            self._save()
        except (OSError, ValueError):
            # Expose persistence failure; refuse subsequent jobs until repair/restart.
            self.ledger_error = True

    def catalog(self):
        return {"scripts": list(CATALOG.values()), "skills": [
            {"id": name, "present": (ROOT / ".agents" / "skills" / name / "SKILL.md").is_file()}
            for name in SKILLS]}

    def list(self):
        with self.lock:
            return {"jobs": [dict(r) for r in self.rows], "persistent": self.ledger is not None, "ledger_error": self.ledger_error}

    def start(self, name):
        if not isinstance(name, str) or name not in CATALOG:
            raise ValueError("unknown script")
        with self.lock:
            if name == "api_anything_read" and self.api_read_last is not None and time.time() - self.api_read_last < 60:
                return None
            if self.closing or self.ledger_error or not self.shared_lock.acquire(False):
                return None
            row = {"id": str(uuid.uuid4()), "script": name, "status": "QUEUED",
                   "started": int(time.time()), "elapsed_ms": 0, "log": ""}
            stop = threading.Event()
            previous = self.rows[:]
            self.rows.insert(0, row)
            del self.rows[20:]
            try:
                self._save()
            except (OSError, ValueError):
                self.rows = previous
                self.shared_lock.release()
                return None
            if name == "api_anything_read":
                self.api_read_last = row["started"]
            self.cancel[row["id"]] = stop
            try:
                threading.Thread(target=self._run, args=(row, stop), daemon=True,
                                 name="nexus-diagnostic").start()
            except Exception:
                row.update(status="FAILED", log="Unable to start worker")
                self.cancel.pop(row["id"], None)
                self._record()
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
            self._record()
            return True

    def stop_all(self):
        with self.lock:
            count = 0
            for row in self.rows:
                event = self.cancel.get(row["id"])
                if event is not None and row["status"] in ACTIVE:
                    event.set()
                    row["status"] = "STOPPING"
                    count += 1
            if count:
                self._record()
            return count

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
                    self._record()
                    if self.ledger_error:
                        status, log = "FAILED", "Job ledger unavailable; execution blocked"
                        return
            if stop.is_set():
                status, log = "STOPPED", "Cancelled before execution"
                return
            prefix = os.environ.get("PREFIX", "")
            if not prefix or not Path(prefix).is_absolute():
                raise ValueError("Termux PREFIX missing")
            with tempfile.TemporaryDirectory(prefix="nexus-job-") as work:
                env = {"PREFIX": prefix, "PATH": prefix + "/bin:/system/bin",
                       "HOME": work, "TMPDIR": work, "LANG": "C.UTF-8"}
                if row["script"] in ("session_research", "session_learn"):
                    env["NEXUS_RESEARCH_DB"] = str(Path.home() / "nexus-builder/market-data/autotrade.sqlite3")
                if row["script"] == "session_learn":
                    env["NEXUS_MEMORY_DB"] = str(Path.home() / "nexus-builder/knowledge-data/core-memory.sqlite3")
                # Fixed, repository-owned code only. No arbitrary paths or arguments.
                p = subprocess.Popen([sys.executable, "-I", str(ROOT / "tools" / "nexus_job_tasks.py"), row["script"]],
                                     cwd=work, env=env, stdin=subprocess.DEVNULL,
                                     stdout=subprocess.PIPE, stderr=subprocess.PIPE, start_new_session=True)
                limit = 25 if row["script"] in ("session_research", "session_learn") else 10
                deadline = time.monotonic() + limit
                while True:
                    if stop.is_set():
                        status, log = "STOPPED", "Cancelled by user"
                        break
                    if time.monotonic() >= deadline:
                        status, log = "TIMEOUT", f"{limit} second limit reached"
                        break
                    try:
                        out, err = p.communicate(timeout=0.2)
                    except subprocess.TimeoutExpired:
                        continue
                    # Output is bounded by the fixed task implementation.
                    if p.returncode == 0 and len(out) <= 4096:
                        status, log = "COMPLETED", out.decode("utf-8", errors="replace")
                    elif row["script"] in ("api_anything_check", "api_anything_read") and 0 < len(out) <= 4096:
                        # Only fixed adapter code writes this bounded, sanitized failure envelope.
                        status, log = "FAILED", out.decode("utf-8", errors="replace")
                    else:
                        status, log = "FAILED", "Diagnostic exit or output limit"
                    break
                if p.poll() is None:
                    os.killpg(p.pid, signal.SIGKILL)
                    p.communicate(timeout=2)
        except Exception as exc:
            status, log = "FAILED", type(exc).__name__
        finally:
            if p is not None and p.poll() is None:
                try:
                    os.killpg(p.pid, signal.SIGKILL)
                    p.communicate(timeout=2)
                except Exception:
                    pass
            with self.lock:
                if stop.is_set() and status == "COMPLETED":
                    # A late cancel does not undo completed work.
                    log += "\nStop requested at completion."
                if row["script"] == "session_learn" and status in {"STOPPED", "TIMEOUT"}:
                    log += " Memory commit may already have completed; a repeated approved review is deduplicated."
                row.update(status=status, log=log[:4096],
                           elapsed_ms=int((time.monotonic()-started)*1000))
                self.cancel.pop(row["id"], None)
                self._record()
                self.shared_lock.release()
