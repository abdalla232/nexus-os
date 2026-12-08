"""Read-only project skill catalog. Never executes, installs, or resolves user paths."""
import hashlib
import os
import re
import stat
from contextlib import ExitStack

MAX_BYTES = 64 * 1024
SKILL_ID = re.compile(r"[a-z0-9][a-z0-9-]{0,63}\Z")


def _read(root, name, allowed):
    if not isinstance(name, str) or not SKILL_ID.fullmatch(name) or name not in allowed:
        raise ValueError("SKILL_UNKNOWN")
    flags = os.O_RDONLY | os.O_DIRECTORY | os.O_NOFOLLOW
    with ExitStack() as stack:
        def opened(path, mode, parent=None):
            fd = os.open(path, mode, dir_fd=parent)
            stack.callback(os.close, fd)
            return fd

        fd = opened(root, flags)
        for part in (".agents", "skills", name):
            fd = opened(part, flags, fd)
        file_fd = opened("SKILL.md", os.O_RDONLY | os.O_NOFOLLOW | os.O_NONBLOCK, fd)
        info = os.fstat(file_fd)
        if not stat.S_ISREG(info.st_mode) or not 0 < info.st_size <= MAX_BYTES:
            raise ValueError("SKILL_SIZE_OR_TYPE")
        data = bytearray()
        while len(data) <= MAX_BYTES:
            chunk = os.read(file_fd, min(8192, MAX_BYTES + 1 - len(data)))
            if not chunk:
                break
            data.extend(chunk)
        if not 0 < len(data) <= MAX_BYTES:
            raise ValueError("SKILL_SIZE_OR_TYPE")
        raw = bytes(data)
        text = raw.decode("utf-8", errors="strict")
        if not text.strip() or any(ord(c) < 32 and c not in "\r\n\t" for c in text):
            raise ValueError("SKILL_TEXT")
        return raw, text


def _metadata(name, raw, text):
    # Deliberately not a YAML loader. Only read single-line display metadata.
    fields = {}
    lines = text.splitlines()
    if lines and lines[0].strip() == "---":
        for line in lines[1:21]:
            if line.strip() == "---":
                break
            key, sep, value = line.partition(":")
            if sep and key in ("description", "disable-model-invocation") and key not in fields:
                fields[key] = value.strip().strip('"\'')
    return {"id": name, "status": "AVAILABLE", "source": "PROJECT",
            "description": fields.get("description", "")[:300],
            "manual_only": fields.get("disable-model-invocation", "").lower() == "true",
            "bytes": len(raw), "sha256": hashlib.sha256(raw).hexdigest()}


def catalog(root, allowed):
    if len(allowed) > 20:
        raise ValueError("SKILL_CATALOG_LIMIT")
    rows = []
    for name in allowed:
        try:
            raw, text = _read(root, name, allowed)
            rows.append(_metadata(name, raw, text))
        except FileNotFoundError:
            rows.append({"id": name, "status": "MISSING", "source": "PROJECT"})
        except (OSError, ValueError):
            rows.append({"id": name, "status": "UNAVAILABLE", "source": "PROJECT"})
    return {"schema": "nexus-skill-registry-v1", "skills": rows}


def detail(root, allowed, request):
    if not isinstance(request, dict) or set(request) != {"id", "sha256"}:
        raise ValueError("SKILL_REQUEST")
    name, expected = request["id"], request["sha256"]
    if not isinstance(expected, str) or not re.fullmatch(r"[0-9a-f]{64}", expected):
        raise ValueError("SKILL_DIGEST")
    raw, text = _read(root, name, allowed)
    row = _metadata(name, raw, text)
    if row["sha256"] != expected:
        raise ValueError("SKILL_CHANGED")
    return {**row, "content": text}
