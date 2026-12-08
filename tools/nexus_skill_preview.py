"""Explicit public GitHub SKILL.md preview, pinned to an immutable commit.
No git clone, archive extraction, dependency install, credentials or shell.
"""
import hashlib
import re
import time
import urllib.request

MAX_BYTES = 64 * 1024
COMPONENT = r"[A-Za-z0-9_][A-Za-z0-9_.-]{0,99}"
PATH_COMPONENT = r"(?:[A-Za-z0-9_][A-Za-z0-9_.-]{0,99}|\.[A-Za-z0-9_][A-Za-z0-9_.-]{0,98})"
SOURCE = re.compile(
    rf"https://github\.com/({COMPONENT})/({COMPONENT})/blob/([0-9a-f]{{40}})/"
    rf"((?:{PATH_COMPONENT}/){{0,12}}SKILL\.md)\Z"
)


def parse_source(url):
    if not isinstance(url, str) or len(url) > 1024:
        raise ValueError("SKILL_SOURCE")
    match = SOURCE.fullmatch(url)
    if not match:
        raise ValueError("USE_PINNED_GITHUB_SKILL_LINK")
    owner, repo, commit, path = match.groups()
    raw_url = f"https://raw.githubusercontent.com/{owner}/{repo}/{commit}/{path}"
    return raw_url


class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        raise ValueError("SKILL_REDIRECT")


def preview(source, fetch=None):
    raw_url = parse_source(source)
    raw = (fetch or download)(raw_url)
    if not isinstance(raw, bytes) or not 0 < len(raw) <= MAX_BYTES:
        raise ValueError("SKILL_SIZE")
    text = raw.decode("utf-8", errors="strict")
    if not text.strip() or any(ord(c) < 32 and c not in "\r\n\t" for c in text):
        raise ValueError("SKILL_TEXT")
    lines = text.splitlines()
    if not lines or lines[0].strip() != "---":
        raise ValueError("SKILL_FRONTMATTER")
    fields = {}
    closed = False
    for line in lines[1:41]:
        if line.strip() == "---":
            closed = True
            break
        key, sep, value = line.partition(":")
        if sep and key in ("name", "description"):
            if key in fields:
                raise ValueError("SKILL_METADATA")
            fields[key] = value.strip().strip("\"'")
    name = fields.get("name", "")
    description = fields.get("description", "")
    if not closed or not re.fullmatch(r"[a-z0-9][a-z0-9-]{0,63}", name) or not description:
        raise ValueError("SKILL_METADATA")
    return {"source": source, "name": name, "description": description[:300],
            "content": text, "sha256": hashlib.sha256(raw).hexdigest(),
            "bytes": len(raw), "mode": "INSTRUCTIONS_ONLY"}


def download(url):
    opener = urllib.request.build_opener(urllib.request.ProxyHandler({}), NoRedirect())
    request = urllib.request.Request(url, headers={"Accept": "text/plain", "User-Agent": "Nexus-Skill-Preview/1"})
    deadline = time.monotonic() + 15
    with opener.open(request, timeout=5) as response:
        if response.status != 200 or response.geturl() != url:
            raise ValueError("SKILL_HTTP")
        declared = response.headers.get("Content-Length")
        if declared is not None and not 0 < int(declared) <= MAX_BYTES:
            raise ValueError("SKILL_SIZE")
        data = bytearray()
        while len(data) <= MAX_BYTES:
            if time.monotonic() > deadline:
                raise TimeoutError("SKILL_TIMEOUT")
            chunk = response.read1(min(4096, MAX_BYTES + 1 - len(data)))
            if not chunk:
                break
            data.extend(chunk)
        if not 0 < len(data) <= MAX_BYTES:
            raise ValueError("SKILL_SIZE")
        return bytes(data)
