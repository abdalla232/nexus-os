"""Explicit public X evidence snapshots, separate from the trading engine."""
import json
import os
import re
import sqlite3
import time
from pathlib import Path
from urllib.parse import urlsplit

from nexus_api import ApiUnavailable, read_x, VERSION
from nexus_gmgn import valid_mint
from nexus_supervisor import job_gate

MAX_RECORDS = 5000
INTERVAL = 30
HANDLE = re.compile(r"[A-Za-z0-9_]{1,15}")
POST = re.compile(r"[1-9][0-9]{0,19}")
HOSTS = {"x.com", "www.x.com", "twitter.com", "www.twitter.com"}
SCHEMA = """CREATE TABLE IF NOT EXISTS snapshots(
    id INTEGER PRIMARY KEY, mint TEXT NOT NULL, target TEXT NOT NULL,
    operation TEXT NOT NULL, observed_ms INTEGER NOT NULL,
    evidence TEXT NOT NULL)"""


def target_for(link, operation):
    if not isinstance(link, str) or not 1 <= len(link) <= 300:
        raise ValueError("SOCIAL_INVALID_LINK")
    if operation not in ("getTweet", "getProfile", "getUser"):
        raise ValueError("SOCIAL_INVALID_OPERATION")
    try:
        p = urlsplit(link.strip())
        if p.scheme != "https" or p.netloc.lower() not in HOSTS or p.fragment:
            raise ValueError()
        parts = p.path.strip("/").split("/")
        if operation == "getTweet":
            if len(parts) != 3 or parts[1] != "status" or not HANDLE.fullmatch(parts[0]) or not POST.fullmatch(parts[2]):
                raise ValueError()
            return parts[2], parts[0].lower()
        if len(parts) != 1 or not HANDLE.fullmatch(parts[0]) or parts[0].lower() in {"home","search","explore","settings","messages","i","intent","login","compose","notifications"}:
            raise ValueError()
        return parts[0].lower(), parts[0].lower()
    except ValueError:
        raise ValueError("SOCIAL_INVALID_LINK") from None


def one_record(raw):
    if isinstance(raw, dict) and isinstance(raw.get("columns"), list) and isinstance(raw.get("rows"), list):
        columns, rows = raw["columns"], raw["rows"]
        if len(rows) != 1 or not isinstance(rows[0], list) or len(columns) != len(rows[0]) or not all(isinstance(x, str) for x in columns):
            raise ApiUnavailable("SOCIAL_SCHEMA")
        raw = dict(zip(columns, rows[0]))
    elif isinstance(raw, list):
        if len(raw) != 1:
            raise ApiUnavailable("SOCIAL_SCHEMA")
        raw = raw[0]
    if not isinstance(raw, dict):
        raise ApiUnavailable("SOCIAL_SCHEMA")
    return raw


def field(row, key):
    if key in row:
        return row[key]
    value = row
    for part in key.split("."):
        if not isinstance(value, dict):
            return None
        value = value.get(part)
    return value


def short(value, limit=180):
    if not isinstance(value, str):
        return None
    clean = " ".join(value.split())
    clean = "".join(c for c in clean if c.isprintable())
    return clean[:limit] or None


def count(value):
    return value if type(value) is int and 0 <= value <= 10**12 else None


def project(operation, raw, expected, mint):
    row = one_record(raw)
    handle = short(field(row, "core.screen_name" if operation == "getUser" else "screen_name"), 32)
    if not handle or handle.lstrip("@").lower() != expected:
        # x.com/i/status/<id> has no author hint; accept only valid returned handle.
        if not (operation == "getTweet" and expected == "i" and handle and HANDLE.fullmatch(handle.lstrip("@"))):
            raise ApiUnavailable("SOCIAL_AUTHOR_MISMATCH")
    handle = handle.lstrip("@")
    if not HANDLE.fullmatch(handle):
        raise ApiUnavailable("SOCIAL_SCHEMA")
    result = {"handle": handle, "association": "OWNER_SUPPLIED_LINK_NOT_VERIFIED",
              "mint_literal_in_text": None}
    if operation == "getTweet":
        text = field(row, "text")
        if not isinstance(text, str) or not text.strip():
            raise ApiUnavailable("SOCIAL_SCHEMA")
        result.update(text=short(text, 1000), created_at_display=short(field(row,"created_at")),
                      replies_display=short(field(row,"replies"),80),
                      reposts_display=short(field(row,"reposts"),80),
                      likes_display=short(field(row,"likes"),80),
                      mint_literal_in_text=bool(re.search(r"(?<![A-Za-z0-9])"+re.escape(mint)+r"(?![A-Za-z0-9])",text)))
    elif operation == "getProfile":
        bio = field(row,"bio")
        result.update(bio=short(bio,500), posts_display=short(field(row,"posts"),80),
                      joined_display=short(field(row,"joined"),80))
    else:
        if field(row,"privacy.protected") is not False:
            raise ApiUnavailable("SOCIAL_PUBLIC_PROFILE_UNVERIFIED")
        result.update(bio=short(field(row,"profile_bio.description"),500),
                      followers=count(field(row,"relationship_counts.followers")),
                      following=count(field(row,"relationship_counts.following")),
                      posts=count(field(row,"tweet_counts.tweets")))
        created=field(row,"core.created_at_ms")
        result["account_created_ms"]=created if type(created) is int and 0 < created <= int(time.time()*1000) else None
    return result


class SocialEngine:
    def __init__(self, lock, guardian, path=None, read=read_x, enabled=None, research_idle=lambda: True):
        self.lock=lock
        self.guardian=guardian
        self.path=Path(path or Path.home()/"nexus-builder/knowledge-data/social.sqlite3")
        self.read=read
        self.enabled=enabled if enabled is not None else os.environ.get("NEXUS_SOCIAL_ENABLED")=="1"
        self.last=None
        self.research_idle=research_idle

    def allowed(self):
        p=self.guardian.snapshot()
        return p.get("ready") is True and p.get("paused") is False

    def query(self, data, *, _shared_held=False, _persist=True):
        # Trusted chat path may reuse its held bridge lock only for non-persisted public reads.
        if type(_shared_held) is not bool or type(_persist) is not bool or (_shared_held and (_persist or not self.lock.locked())):
            raise ValueError("SOCIAL_BRIDGE_LOCK_REQUIRED")
        if not isinstance(data, dict) or set(data)!={"mint","link","operation","approved"} or data["approved"] is not True:
            raise ValueError("SOCIAL_APPROVAL_REQUIRED")
        mint, operation=data["mint"], data["operation"]
        if not valid_mint(mint):
            raise ValueError("SOCIAL_INVALID_MINT")
        target, expected=target_for(data["link"],operation)
        if not self.enabled:
            return 409, {"error":"SOCIAL_DISABLED"}
        if not _shared_held and not self.lock.acquire(False):
            return 409, {"error":"SOCIAL_BUSY"}
        try:
            if not self.research_idle():
                return 409, {"error":"SOCIAL_PAUSE_MARKET_FIRST"}
            if not self.allowed() or not job_gate():
                return 409, {"error":"SOCIAL_GUARDIAN_OR_RESOURCE_BLOCKED"}
            now=time.monotonic()
            if self.last is not None and now-self.last<INTERVAL:
                return 429, {"error":"SOCIAL_COOLDOWN","retry_seconds":max(1,int(INTERVAL-(now-self.last))+1)}
            self.last=now
            started=time.time_ns()//1000000
            raw=self.read(operation,target)
            evidence=project(operation,raw,expected,mint)
            observed=time.time_ns()//1000000
            with self.guardian.lock:
                if not self.allowed():
                    return 409, {"error":"SOCIAL_GUARDIAN_BLOCKED_AFTER_READ"}
                history=self.save(mint,target,operation,observed,evidence) if _persist else None
            return 200, {"source":"API Anything / X public tier 1", "adapter_version":VERSION,
                         "operation":operation,"target":target,"mint":mint,
                         "observed_ms":observed,"request_ms":max(0,observed-started),
                         "evidence":evidence,"previous":history,"paper_only":True}
        except ApiUnavailable as exc:
            return 503, {"error":str(exc)}
        except (OSError, sqlite3.Error):
            return 503, {"error":"SOCIAL_STORAGE_OR_RUNTIME_UNAVAILABLE"}
        finally:
            if not _shared_held:self.lock.release()

    def save(self,mint,target,operation,observed,evidence):
        self.path.parent.mkdir(mode=0o700,parents=True,exist_ok=True)
        if self.path.parent.is_symlink() or self.path.is_symlink():
            raise OSError("invalid memory")
        fd=os.open(self.path,os.O_CREAT|os.O_NOFOLLOW|os.O_RDWR,0o600)
        os.close(fd)
        # Keep only aggregate snapshots, not public post text, bios, raw response or media.
        compact={k:v for k,v in evidence.items() if k not in ("text","bio")}
        db=sqlite3.connect(self.path,timeout=2)
        try:
            db.execute(SCHEMA)
            db.execute("BEGIN IMMEDIATE")
            if db.execute("SELECT COUNT(*) FROM snapshots").fetchone()[0]>=MAX_RECORDS:
                raise OSError("memory full")
            prior=db.execute("SELECT observed_ms,evidence FROM snapshots WHERE mint=? AND target=? AND operation=? ORDER BY id DESC LIMIT 1",(mint,target,operation)).fetchone()
            db.execute("INSERT INTO snapshots(mint,target,operation,observed_ms,evidence) VALUES(?,?,?,?,?)",
                       (mint,target,operation,observed,json.dumps(compact,allow_nan=False)))
            db.commit()
            return {"observed_ms":prior[0],"evidence":json.loads(prior[1])} if prior else None
        finally:
            db.close()
