"""Opt-in local bridge heartbeat; observation only, no automatic dispatch."""
import json
import os
import stat
import tempfile
import threading
import time
from pathlib import Path

INTERVAL = 60
MAX_EVENTS = 48
STATES = {
    "guardian": {"READY", "PAUSED", "UNAVAILABLE"},
    "memory": {"OK", "LOW_MEMORY", "UNKNOWN"},
    "codex": {"RUNNING", "EXITED", "NOT_STARTED", "UNKNOWN"},
    "jobs": {"OK", "LEDGER_ERROR"},
    "turns": {"OK", "LEDGER_ERROR", "UNKNOWN"},
}
EVENTS = {"STARTED", "STOPPED", "PREVIOUS_STOP_UNKNOWN", "SAMPLE_FAILED", "SAMPLE_RECOVERED", "STATE_CHANGED", "TICK_GAP"}


def project(sample, turn_failed):
    return {
        "guardian": "UNAVAILABLE" if not sample["guardian_ready"] else "PAUSED" if sample["guardian_paused"] else "READY",
        "memory": sample["admission"],
        "codex": sample["codex_process"],
        "jobs": "LEDGER_ERROR" if sample["ledger_error"] else "OK",
        "turns": "UNKNOWN" if turn_failed is None else "LEDGER_ERROR" if turn_failed else "OK",
    }


def valid_states(value):
    return isinstance(value, dict) and set(value) == set(STATES) and all(isinstance(v, str) and v in STATES[k] for k, v in value.items())


def nonnegative(value):
    return type(value) is int and value >= 0


class Heartbeat:
    def __init__(self, directory, sampler, *, monotonic=time.monotonic, wall=time.time):
        self.path = Path(directory) / "heartbeat-v1.json"
        self.sampler = sampler
        self.monotonic, self.wall = monotonic, wall
        self.lock = threading.RLock()
        self.failed = False
        self.running = False
        self.next_due = None
        self.last_tick = None
        self.data = {"schema": 1, "running": False, "last_sample": None,
                     "sample_ok": None, "states": None, "events": []}

    def _read(self):
        try:
            fd = os.open(self.path, os.O_RDONLY | os.O_NOFOLLOW | os.O_NONBLOCK)
        except FileNotFoundError:
            return
        with os.fdopen(fd, "rb") as stream:
            info = os.fstat(stream.fileno())
            if not stat.S_ISREG(info.st_mode) or info.st_size > 65536:
                raise ValueError("HEARTBEAT_STORAGE")
            raw = stream.read(65537)
        if len(raw) > 65536:
            raise ValueError("HEARTBEAT_STORAGE")
        data = json.loads(raw)
        if (not isinstance(data, dict) or set(data) != set(self.data) or data["schema"] != 1
                or type(data["running"]) is not bool
                or (data["last_sample"] is not None and not nonnegative(data["last_sample"]))
                or (data["sample_ok"] is not None and type(data["sample_ok"]) is not bool)
                or (data["states"] is not None and not valid_states(data["states"]))
                or not isinstance(data["events"], list) or len(data["events"]) > MAX_EVENTS):
            raise ValueError("HEARTBEAT_STORAGE")
        for event in data["events"]:
            if (not isinstance(event, dict) or set(event) != {"at", "event", "service", "before", "after"}
                    or not nonnegative(event["at"]) or event["event"] not in EVENTS):
                raise ValueError("HEARTBEAT_EVENT")
            if event["event"] == "STATE_CHANGED":
                if (event["service"] not in STATES or event["before"] not in STATES[event["service"]]
                        or event["after"] not in STATES[event["service"]]):
                    raise ValueError("HEARTBEAT_EVENT")
            elif any(event[k] != "" for k in ("service", "before", "after")):
                raise ValueError("HEARTBEAT_EVENT")
        self.data = data

    def _event(self, event, service="", before="", after=""):
        self.data["events"].insert(0, {"at": max(0, int(self.wall())), "event": event,
                                      "service": service, "before": before, "after": after})
        del self.data["events"][MAX_EVENTS:]

    def _save(self):
        tmp = None
        try:
            fd, tmp = tempfile.mkstemp(prefix=".heartbeat-", dir=self.path.parent)
            with os.fdopen(fd, "w", encoding="utf-8") as out:
                json.dump(self.data, out, separators=(",", ":"), allow_nan=False)
                out.flush()
                os.fsync(out.fileno())
            os.replace(tmp, self.path)
            tmp = None
        finally:
            if tmp is not None:
                try:
                    os.unlink(tmp)
                except OSError:
                    pass

    def start(self):
        with self.lock:
            if self.running or self.failed:
                return False
            try:
                self._read()
                if self.data["running"]:
                    self._event("PREVIOUS_STOP_UNKNOWN")
                self.data.update(running=True, last_sample=None, sample_ok=None, states=None)
                self._event("STARTED")
                self._save()
                self.running = True
                self.next_due = self.monotonic()
                return True
            except (OSError, ValueError, TypeError, KeyError, RecursionError):
                self.failed = True
                return False

    def tick(self):
        with self.lock:
            if not self.running or self.failed or self.monotonic() < self.next_due:
                return False
            now = self.monotonic()
            self.next_due = now + INTERVAL
            if self.last_tick is not None and now - self.last_tick > 2 * INTERVAL:
                self._event("TICK_GAP")
            self.last_tick = now
            try:
                states = self.sampler()
                if not valid_states(states):
                    raise ValueError("HEARTBEAT_SAMPLE")
            except Exception:
                if self.data["sample_ok"] is not False:
                    self._event("SAMPLE_FAILED")
                self.data.update(sample_ok=False, states=None)
            else:
                if self.data["sample_ok"] is False:
                    self._event("SAMPLE_RECOVERED")
                previous = self.data["states"]
                if previous is not None:
                    for key, value in states.items():
                        if previous[key] != value:
                            self._event("STATE_CHANGED", key, previous[key], value)
                self.data.update(sample_ok=True, states=states)
            self.data["last_sample"] = max(0, int(self.wall()))
            try:
                self._save()
                return True
            except (OSError, ValueError, TypeError):
                self.failed = True
                self.running = False
                return False

    def stop(self):
        with self.lock:
            if not self.running:
                return
            self.running = False
            self.data["running"] = False
            self._event("STOPPED")
            try:
                self._save()
            except (OSError, ValueError, TypeError):
                self.failed = True

    def snapshot(self):
        with self.lock:
            age = None if self.last_tick is None else max(0, int(self.monotonic()-self.last_tick))
            return {"schema": "nexus-heartbeat-v1", "enabled": self.running and not self.failed,
                    "storage_error": self.failed, "interval_seconds": INTERVAL,
                    "age_seconds": age, "stale": age is None or age > 2 * INTERVAL,
                    "last_sample": self.data["last_sample"], "sample_ok": self.data["sample_ok"],
                    "states": dict(self.data["states"]) if self.data["states"] is not None else None,
                    "events": [dict(row) for row in self.data["events"]],
                    "scope": "LOCAL_OBSERVATION_ONLY"}
