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

from nexus_capabilities import CATALOG, capability_rows
from nexus_plan import PLAN_ID, valid_steps, execute_plan, valid_adaptive, execute_adaptive

SKILLS = ("gpt-taste", "nexus-codex-integration", "nexus-forge-workflow", "nexus-mobile-qa",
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
                            or row["id"] in ids or row["script"] not in set(CATALOG) | {PLAN_ID}
                            or row["status"] not in ACTIVE | {"COMPLETED","FAILED","STOPPED","TIMEOUT","INTERRUPTED"}
                            or type(row["started"]) is not int or type(row["elapsed_ms"]) is not int
                            or not isinstance(row["log"], str) or len(row["log"]) > 4096):
                        raise ValueError("Invalid job record")
                    ids.add(row["id"])
                    if row["status"] in ACTIVE:
                        if row["script"] == PLAN_ID:
                            try:
                                plan = json.loads(row["log"])
                                if plan.get("workflow") not in {"multi_step_v1", "adaptive_v1"}:
                                    raise ValueError()
                                plan["state"] = "INTERRUPTED"
                                for step in plan["steps"]:
                                    if step["status"] == "RUNNING":
                                        step["status"] = "UNKNOWN_AFTER_RESTART"
                                    elif step["status"] == "PENDING":
                                        step["status"] = "NOT_RUN"
                                plan["note"] = "Not resumed. A completed memory write may persist."
                                log = json.dumps(plan, separators=(",", ":"), ensure_ascii=True)
                                if len(log) > 4096:
                                    raise ValueError()
                            except (ValueError, TypeError, KeyError, AttributeError):
                                log = "Bridge restarted; prior plan outcome unknown. Not resumed."
                            row.update(status="INTERRUPTED", log=log)
                        else:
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

    def catalog(self, policy=None):
        return {"scripts": capability_rows(policy or {}), "skills": [
            {"id": name, "present": (ROOT / ".agents" / "skills" / name / "SKILL.md").is_file()}
            for name in SKILLS]}

    def list(self):
        with self.lock:
            return {"jobs": [dict(r) for r in self.rows], "persistent": self.ledger is not None, "ledger_error": self.ledger_error}

    def start(self, name):
        if not isinstance(name, str) or name not in CATALOG:
            raise ValueError("unknown script")
        return self._start(name)

    def start_plan(self, steps, authorize, adaptive=False):
        if not (valid_adaptive(steps) if adaptive else valid_steps(steps)) or not callable(authorize):
            raise ValueError("invalid plan")
        return self._start(PLAN_ID, tuple(steps), authorize, adaptive)

    def _start(self, name, steps=None, authorize=None, adaptive=False):
        with self.lock:
            if name == "api_anything_read" and self.api_read_last is not None and time.time() - self.api_read_last < 60:
                return None
            if self.closing or self.ledger_error or not self.shared_lock.acquire(False):
                return None
            row = {"id": str(uuid.uuid4()), "script": name, "status": "QUEUED",
                   "started": int(time.time()), "elapsed_ms": 0, "log": ""}
            if steps:
                row["log"] = json.dumps({"workflow":"adaptive_v1" if adaptive else "multi_step_v1","state":"QUEUED","steps":[dict(tool=step,status="PENDING", **({"role":("ROOT","ON_SUCCESS","ON_PARTIAL")[i]} if adaptive else {})) for i,step in enumerate(steps)]}, separators=(",",":"))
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
                target = self._run if steps is None else self._run_plan
                args = (row, stop) if steps is None else (row, stop, steps, authorize, adaptive)
                threading.Thread(target=target, args=args, daemon=True,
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

    def _execute(self, name, stop):
        status, log = "FAILED", "Diagnostic failed"
        p = None
        try:
            if stop.is_set():
                return "STOPPED", "Cancelled before execution"
            prefix = os.environ.get("PREFIX", "")
            if not prefix or not Path(prefix).is_absolute():
                raise ValueError("Termux PREFIX missing")
            with tempfile.TemporaryDirectory(prefix="nexus-job-") as work:
                env = {"PREFIX": prefix, "PATH": prefix + "/bin:/system/bin",
                       "HOME": work, "TMPDIR": work, "LANG": "C.UTF-8"}
                if name == "build_environment_check":
                    env["NEXUS_BUILDER_DIR"] = str(Path.home() / "nexus-builder")
                if name in ("session_research", "session_learn"):
                    env["NEXUS_RESEARCH_DB"] = str(Path.home() / "nexus-builder/market-data/autotrade.sqlite3")
                if name == "session_learn":
                    env["NEXUS_MEMORY_DB"] = str(Path.home() / "nexus-builder/knowledge-data/core-memory.sqlite3")
                # Fixed, repository-owned code only. No arbitrary paths or arguments.
                p = subprocess.Popen([sys.executable, "-I", str(ROOT / "tools" / "nexus_job_tasks.py"), name],
                                     cwd=work, env=env, stdin=subprocess.DEVNULL,
                                     stdout=subprocess.PIPE, stderr=subprocess.PIPE, start_new_session=True)
                limit = CATALOG[name]["timeout_seconds"]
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
                    elif name in ("api_anything_check", "api_anything_read") and 0 < len(out) <= 4096:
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
        return status, log

    def _begin(self, row, stop):
        with self.lock:
            if stop.is_set() or self.ledger_error:
                return False
            row["status"] = "RUNNING"
            self._record()
            return not self.ledger_error

    def _finish(self, row, status, log, started):
        with self.lock:
            row.update(status=status, log=log[:4096],
                       elapsed_ms=int((time.monotonic()-started)*1000))
            self.cancel.pop(row["id"], None)
            self._record()
            self.shared_lock.release()

    def _run(self, row, stop):
        started = time.monotonic()
        status, log = "FAILED", "Job ledger unavailable; execution blocked"
        try:
            if self._begin(row, stop):
                status, log = self._execute(row["script"], stop)
            elif stop.is_set():
                status, log = "STOPPED", "Cancelled before execution"
        except Exception as exc:
            status, log = "FAILED", type(exc).__name__
        finally:
            if stop.is_set() and status == "COMPLETED":
                log += "\nStop requested at completion."
            if row["script"] == "session_learn" and status in {"STOPPED", "TIMEOUT"}:
                log += " Memory commit may already have completed; a repeated approved review is deduplicated."
            self._finish(row, status, log, started)

    def _run_plan(self, row, stop, steps, authorize, adaptive=False):
        started = time.monotonic()
        status, log = "FAILED", row["log"]
        def checkpoint(payload):
            nonlocal log
            log = json.dumps(payload, separators=(",", ":"), ensure_ascii=True)
            with self.lock:
                row["log"] = log
                row["elapsed_ms"] = int((time.monotonic()-started)*1000)
                self._record()
                return not self.ledger_error
        try:
            if self._begin(row, stop):
                runner = execute_adaptive if adaptive else execute_plan
                status, payload = runner(steps, lambda name: authorize(name, row["id"]),
                                               lambda name: self._execute(name, stop),
                                               stop.is_set, checkpoint)
                if status == "PARTIAL":
                    # Preserve existing terminal job status schema; the payload retains semantic PARTIAL.
                    status = "COMPLETED"
                if status in {"STOPPED", "TIMEOUT", "FAILED"} and "session_learn" in steps:
                    payload["note"] = "If interrupted during memory write, commit may have completed; repeat approved review to verify."
                log = json.dumps(payload, separators=(",", ":"), ensure_ascii=True)
            elif stop.is_set():
                status = "STOPPED"
        except Exception as exc:
            status = "FAILED"
            payload = json.loads(log)
            payload["state"] = "FAILED"
            payload["reason"] = type(exc).__name__
            log = json.dumps(payload, separators=(",", ":"))
        finally:
            self._finish(row, status, log, started)
