"""Bounded public GitHub discovery. Metadata only; no clone or dependency execution."""
import json
import re
import time
import urllib.parse
import urllib.request

from nexus_skill_preview import COMPONENT, NoRedirect, parse_source

REPO = re.compile(rf"https://github\.com/({COMPONENT})/({COMPONENT})/?\Z")
SHA = re.compile(r"[0-9a-f]{40}\Z")
MAX_JSON = 2 * 1024 * 1024
MAX_SKILLS = 30


def repository(source):
    if not isinstance(source, str) or len(source) > 256:
        raise ValueError("REPOSITORY_URL")
    match = REPO.fullmatch(source)
    if not match:
        raise ValueError("PUBLIC_GITHUB_REPOSITORY_REQUIRED")
    owner, name = match.groups()
    if name.lower().endswith(".git"):
        raise ValueError("REPOSITORY_URL")
    return owner, name


def get_json(url, deadline):
    opener = urllib.request.build_opener(urllib.request.ProxyHandler({}), NoRedirect())
    request = urllib.request.Request(url, headers={"Accept": "application/vnd.github+json",
        "User-Agent": "Nexus-Skill-Discovery/1", "X-GitHub-Api-Version": "2022-11-28"})
    remaining = deadline - time.monotonic()
    if remaining <= 0:
        raise TimeoutError("DISCOVERY_TIMEOUT")
    with opener.open(request, timeout=min(5, remaining)) as response:
        if response.status != 200 or response.geturl() != url:
            raise ValueError("DISCOVERY_HTTP")
        length = response.headers.get("Content-Length")
        if length is not None and not 0 < int(length) <= MAX_JSON:
            raise ValueError("DISCOVERY_SIZE")
        data = bytearray()
        while len(data) <= MAX_JSON:
            if time.monotonic() > deadline:
                raise TimeoutError("DISCOVERY_TIMEOUT")
            chunk = response.read1(min(8192, MAX_JSON + 1 - len(data)))
            if not chunk:
                break
            data.extend(chunk)
        if not 0 < len(data) <= MAX_JSON:
            raise ValueError("DISCOVERY_SIZE")
        result = json.loads(data)
        if not isinstance(result, dict):
            raise ValueError("DISCOVERY_RESPONSE")
        return result


def discover(source, fetch=None):
    owner, name = repository(source)
    deadline = time.monotonic() + 20
    fetch = fetch or get_json
    base = f"https://api.github.com/repos/{owner}/{name}"
    info = fetch(base, deadline)
    if info.get("private") is not False:
        raise ValueError("PUBLIC_REPOSITORY_REQUIRED")
    branch = info.get("default_branch")
    if not isinstance(branch, str) or not 0 < len(branch) <= 200:
        raise ValueError("DEFAULT_BRANCH")
    resolved = fetch(base + "/commits/" + urllib.parse.quote(branch, safe=""), deadline)
    commit = resolved.get("sha")
    tree = resolved.get("commit", {}).get("tree", {}).get("sha")
    if not isinstance(commit, str) or not SHA.fullmatch(commit) or not isinstance(tree, str) or not SHA.fullmatch(tree):
        raise ValueError("DISCOVERY_COMMIT")
    response = fetch(base + "/git/trees/" + tree + "?recursive=1", deadline)
    entries = response.get("tree")
    if response.get("sha") != tree or not isinstance(entries, list) or type(response.get("truncated")) is not bool:
        raise ValueError("DISCOVERY_TREE")
    paths = {}
    skipped = 0
    for entry in entries:
        if not isinstance(entry, dict):
            raise ValueError("DISCOVERY_ENTRY")
        path = entry.get("path")
        if not isinstance(path, str) or path.rsplit("/", 1)[-1] != "SKILL.md":
            continue
        # Skip symlinks, gitlinks and nonregular blobs.
        if entry.get("type") != "blob" or entry.get("mode") not in ("100644", "100755"):
            skipped += 1
            continue
        url = f"https://github.com/{owner}/{name}/blob/{commit}/{path}"
        try:
            parse_source(url)
        except ValueError:
            skipped += 1
            continue
        paths[path] = url
    result = [{"path": p, "source": paths[p]} for p in sorted(paths)[:MAX_SKILLS]]
    return {"schema": "nexus-skill-discovery-v1", "repository": f"https://github.com/{owner}/{name}",
            "commit": commit, "branch": branch, "skills": result, "skipped": skipped,
            "partial": response["truncated"] or len(paths) > MAX_SKILLS}
