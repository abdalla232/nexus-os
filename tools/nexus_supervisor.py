"""Read-only resource telemetry and conservative admission for managed diagnostics."""
import os
import time
import threading
from pathlib import Path

MIB = 1024 * 1024
MIN_AVAILABLE = 256 * MIB
START = time.monotonic()

def proc_kb(path, names):
    values = {}
    try:
        with open(path, encoding="ascii", errors="replace") as stream:
            for line in stream:
                key, sep, value = line.partition(":")
                if sep and key in names:
                    fields = value.split()
                    if len(fields) == 2 and fields[1] == "kB":
                        n = int(fields[0])
                        if n >= 0:
                            values[key] = n * 1024
    except (OSError, ValueError):
        return {}
    return values

def memory():
    data = proc_kb("/proc/meminfo", {"MemAvailable","MemTotal","SwapTotal","SwapFree"})
    total, available = data.get("MemTotal"), data.get("MemAvailable")
    if total is not None and (total <= 0 or (available is not None and available > total)):
        total = available = None
    return {"total_bytes":total,"available_bytes":available,
            "swap_total_bytes":data.get("SwapTotal"),"swap_free_bytes":data.get("SwapFree")}

def admission(sample):
    available = sample.get("available_bytes")
    total = sample.get("total_bytes")
    if available is None:
        return "UNKNOWN"
    threshold = max(MIN_AVAILABLE, total // 20 if total else 0)
    return "LOW_MEMORY" if available < threshold else "OK"

def job_gate():
    # Unknown telemetry does not block these existing lightweight fixed diagnostics.
    # This is deliberately not an admission policy for future arbitrary/heavy work.
    return admission(memory()) != "LOW_MEMORY"

class Supervisor:
    def __init__(self):
        self.lock = threading.Lock()
        self.last = None
        self.percent = None

    def cpu(self):
        with self.lock:
            now, cpu = time.monotonic(), time.process_time()
            if self.last is None:
                self.last = (now,cpu)
            elif now-self.last[0] >= 1:
                self.percent = round(100*(cpu-self.last[1])/(now-self.last[0]),1)
                self.last = (now,cpu)
            return self.percent

    def snapshot(self, jobs, guardian, engine=None, chat_active=False):
        mem = memory()
        rss = proc_kb("/proc/self/status",{"VmRSS"}).get("VmRSS")
        # Only our own child process is inspected; no enumeration of other apps.
        engine_running = None
        if engine is not None:
            try:
                engine_running = engine.p.poll() is None
            except (AttributeError, OSError):
                engine_running = None
        rows = jobs.list()
        policy = guardian.snapshot()
        active = [r for r in rows["jobs"] if r["status"] in ("QUEUED","RUNNING","STOPPING")]
        return {"version":"0.11","uptime_s":int(time.monotonic()-START),
                "memory":mem,"admission":admission(mem),
                "bridge_rss_bytes":rss,"bridge_cpu_one_core_pct":self.cpu(),
                "codex_process":"NOT_STARTED" if engine is None else
                    ("RUNNING" if engine_running is True else "EXITED" if engine_running is False else "UNKNOWN"),
                "chat_active":bool(chat_active),"active_jobs":len(active),
                "interrupted_jobs":sum(r["status"]=="INTERRUPTED" for r in rows["jobs"]),
                "failed_jobs":sum(r["status"] in ("FAILED","TIMEOUT") for r in rows["jobs"]),
                "ledger_error":rows["ledger_error"],"guardian_ready":policy["ready"],
                "guardian_paused":policy["paused"]}
