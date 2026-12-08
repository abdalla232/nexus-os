"""Bounded durable chat receipts. Caller serializes access with ACTIVE_LOCK."""
import json
import os
import stat
import tempfile
import uuid
from pathlib import Path

TERMINAL = {"COMPLETED_ON_BRIDGE", "STOPPED_ON_BRIDGE", "FAILED_OR_INTERRUPTED"}
LIMIT = 32


def canonical(value):
    try:
        return isinstance(value, str) and str(uuid.UUID(value)) == value
    except (ValueError, TypeError, AttributeError):
        return False


class TurnLedger:
    def __init__(self, directory):
        directory = Path(directory)
        if directory.is_symlink() or not directory.is_dir():
            raise ValueError("Invalid receipt directory")
        self.path = directory / "chat-turns-v1.json"
        self.failed = False
        self.rows = []
        if self.path.is_symlink():
            raise ValueError("Invalid receipt file")
        if self.path.exists():
            info = self.path.stat()
            if not stat.S_ISREG(info.st_mode) or info.st_size > 32768:
                raise ValueError("Invalid receipt file")
            data = json.loads(self.path.read_text(encoding="utf-8"))
            if not isinstance(data, dict) or set(data) != {"version", "rows"} or type(data["version"]) is not int or data["version"] != 1:
                raise ValueError("Invalid receipt schema")
            rows = data["rows"]
            if not isinstance(rows, list) or len(rows) > LIMIT:
                raise ValueError("Invalid receipt rows")
            ids = set()
            for row in rows:
                if (not isinstance(row, dict) or set(row) != {"id", "session", "status"}
                        or not canonical(row["id"]) or not canonical(row["session"])
                        or row["id"] in ids or not isinstance(row["status"], str)
                        or row["status"] not in TERMINAL | {"RUNNING"}):
                    raise ValueError("Invalid receipt row")
                ids.add(row["id"])
                if row["status"] == "RUNNING":
                    row["status"] = "FAILED_OR_INTERRUPTED"
            self.rows = rows
        self._commit(self.rows)

    def _commit(self, rows):
        tmp = None
        try:
            fd, tmp = tempfile.mkstemp(prefix=".chat-turns-", dir=self.path.parent)
            with os.fdopen(fd, "w", encoding="utf-8") as file:
                json.dump({"version": 1, "rows": rows}, file, separators=(",", ":"))
                file.flush()
                os.fsync(file.fileno())
            os.replace(tmp, self.path)
            tmp = None
            directory_fd = os.open(self.path.parent, os.O_RDONLY | os.O_DIRECTORY)
            try:
                os.fsync(directory_fd)
            finally:
                os.close(directory_fd)
            self.rows = rows
        except (OSError, ValueError):
            self.failed = True
            raise
        finally:
            if tmp is not None:
                try:
                    os.unlink(tmp)
                except OSError:
                    pass

    def begin(self, identifier, session):
        if self.failed:
            raise RuntimeError("Receipt storage unavailable")
        if not canonical(identifier) or not canonical(session):
            raise ValueError("Invalid receipt ID")
        if any(row["status"] == "RUNNING" or row["id"] == identifier for row in self.rows):
            return False
        self._commit(([{"id": identifier, "session": session, "status": "RUNNING"}] + self.rows)[:LIMIT])
        return True

    def finish(self, identifier, session, status):
        if self.failed:
            raise RuntimeError("Receipt storage unavailable")
        if status not in TERMINAL:
            raise ValueError("Invalid terminal status")
        if not any(row["id"] == identifier and row["session"] == session and row["status"] == "RUNNING" for row in self.rows):
            raise ValueError("No matching active receipt")
        self._commit([dict(row, status=status) if row["id"] == identifier and row["session"] == session else row for row in self.rows])

    def status(self, identifier, session):
        if self.failed:
            return "UNKNOWN"
        return next((row["status"] for row in self.rows if row["id"] == identifier and row["session"] == session), "UNKNOWN")
