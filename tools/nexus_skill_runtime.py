"""Bounded declarative skill runtime. No shell, plugins, file reads, or network."""
import hashlib
import json
import os
import re
import stat
import tempfile
import threading
import time
from pathlib import Path

OPS = ("line_count", "word_count", "sha256", "json_validate", "json_keys")
MAX_INPUT = 16384
MAX_ROWS = 12
ID = re.compile(r"[a-z0-9][a-z0-9-]{0,39}\Z")

def validate(manifest):
    if not isinstance(manifest, dict) or set(manifest) != {"schema", "id", "description", "steps", "dependencies"}:
        raise ValueError("MANIFEST_FIELDS")
    if manifest["schema"] != "nexus-skill-runtime-v1":
        raise ValueError("MANIFEST_SCHEMA")
    name, desc, steps = manifest["id"], manifest["description"], manifest["steps"]
    if not isinstance(name, str) or not ID.fullmatch(name):
        raise ValueError("MANIFEST_ID")
    if not isinstance(desc, str) or not 0 < len(desc.strip()) <= 300 or len(desc) > 300 or any(ord(c) < 32 for c in desc):
        raise ValueError("MANIFEST_DESCRIPTION")
    if (not isinstance(steps, list) or not 1 <= len(steps) <= 5
            or any(not isinstance(s, str) or s not in OPS for s in steps)
            or len(set(steps)) != len(steps)):
        raise ValueError("MANIFEST_STEPS")
    if manifest["dependencies"] != []:
        raise ValueError("DEPENDENCIES_UNSUPPORTED")
    return manifest

def digest(manifest):
    return hashlib.sha256(json.dumps(validate(manifest), sort_keys=True, ensure_ascii=False, separators=(",", ":")).encode()).hexdigest()

def execute(manifest, value):
    validate(manifest)
    if not isinstance(value, str) or len(value.encode("utf-8")) > MAX_INPUT:
        raise ValueError("INPUT_SIZE")
    raw = value.encode("utf-8")
    results = {}
    parsed = None
    valid_json = False
    if any(s.startswith("json_") for s in manifest["steps"]):
        def reject_constant(_):
            raise ValueError("Nonstandard JSON")
        try:
            parsed = json.loads(value, parse_constant=reject_constant)
            valid_json = True
        except (ValueError, RecursionError):
            pass
    for step in manifest["steps"]:
        if step == "line_count":
            results[step] = len(value.splitlines())
        elif step == "word_count":
            results[step] = len(value.split())
        elif step == "sha256":
            results[step] = hashlib.sha256(raw).hexdigest()
        elif step == "json_validate":
            results[step] = valid_json
        elif step == "json_keys":
            if valid_json and isinstance(parsed, dict):
                keys = list(parsed)
                results[step] = {"keys": [k[:120] for k in keys[:20]], "total": len(keys),
                                 "partial": len(keys) > 20 or any(len(k) > 120 for k in keys[:20])}
            else:
                results[step] = {"error": "JSON_OBJECT_REQUIRED"}
    return {"status": "COMPLETED", "id": manifest["id"], "sha256": digest(manifest),
            "results": results, "input_bytes": len(raw), "scope": "TEXT_ONLY"}

class RuntimeRegistry:
    def __init__(self, directory):
        self.path = Path(directory) / "skill-runtime-v1.json"
        self.lock = threading.RLock()
        self.failed = False

    def _load(self):
        if self.failed:
            raise OSError("REGISTRY_UNAVAILABLE")
        try:
            fd = os.open(self.path, os.O_RDONLY | os.O_NOFOLLOW | os.O_NONBLOCK)
        except FileNotFoundError:
            return []
        with os.fdopen(fd, "rb") as stream:
            info = os.fstat(stream.fileno())
            if not stat.S_ISREG(info.st_mode) or info.st_size > 65536:
                raise ValueError("REGISTRY_INVALID")
            raw = stream.read(65537)
        if len(raw) > 65536:
            raise ValueError("REGISTRY_INVALID")
        rows = json.loads(raw)
        if not isinstance(rows, list) or len(rows) > MAX_ROWS:
            raise ValueError("REGISTRY_INVALID")
        for row in rows:
            if (not isinstance(row, dict) or set(row) != {"manifest", "sha256"}
                    or digest(row["manifest"]) != row["sha256"]):
                raise ValueError("REGISTRY_INVALID")
        if len({r["manifest"]["id"] for r in rows}) != len(rows):
            raise ValueError("REGISTRY_DUPLICATE")
        return rows

    def _save(self, rows):
        tmp = None
        try:
            fd, tmp = tempfile.mkstemp(prefix=".runtime-", dir=self.path.parent)
            with os.fdopen(fd, "w", encoding="utf-8") as out:
                json.dump(rows, out, ensure_ascii=False)
                out.flush()
                os.fsync(out.fileno())
            os.replace(tmp, self.path)
            tmp = None
        except (OSError, ValueError):
            self.failed = True
            raise
        finally:
            if tmp is not None:
                try:
                    os.unlink(tmp)
                except OSError:
                    pass

    def list(self):
        with self.lock:
            return self._load()

    def install(self, manifest, expected, previous):
        with self.lock:
            actual = digest(manifest)
            if actual != expected:
                raise ValueError("MANIFEST_CHANGED")
            rows = self._load()
            old = next((r for r in rows if r["manifest"]["id"] == manifest["id"]), None)
            if previous != (old["sha256"] if old else None):
                raise ValueError("REGISTRY_CHANGED")
            if old is None and len(rows) >= MAX_ROWS:
                raise ValueError("REGISTRY_FULL")
            row = {"manifest": manifest, "sha256": actual}
            self._save([r for r in rows if r is not old] + [row])
            return row

    def remove(self, name, expected):
        with self.lock:
            rows = self._load()
            matches = [r for r in rows if r["manifest"]["id"] == name and r["sha256"] == expected]
            if len(matches) != 1:
                raise ValueError("REGISTRY_CHANGED")
            self._save([r for r in rows if r is not matches[0]])

    def run(self, name, expected, value):
        with self.lock:
            rows = self._load()
            for row in rows:
                if row["manifest"]["id"] == name and row["sha256"] == expected:
                    return execute(row["manifest"], value)
            raise ValueError("REGISTRY_CHANGED")
