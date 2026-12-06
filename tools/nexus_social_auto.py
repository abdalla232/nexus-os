"""Session-scoped social observations. Official X API only; no trading decisions."""
import http.client
import json
import os
import re
import sqlite3
import threading
import time
from pathlib import Path
from urllib.parse import urlencode, urlsplit

HANDLE = re.compile(r"[A-Za-z0-9_]{1,15}")
POST = re.compile(r"[1-9][0-9]{0,19}")
MINT = re.compile(r"[1-9A-HJ-NP-Za-km-z]{32,44}")
INTERVAL = 60
MAX_RECORDS = 5000
METRICS = ("like_count","retweet_count","reply_count","quote_count","impression_count")


def social_links(raw):
    """Treat token metadata as untrusted; only extract typed X identifiers."""
    links = raw.get("link")
    if not isinstance(links, dict):
        return {}
    out = {}
    for key in ("twitter_username","twitter","twitter_url","website"):
        value = links.get(key)
        if not isinstance(value, str) or not 1 <= len(value) <= 300:
            continue
        value = value.strip()
        if key == "twitter_username" and HANDLE.fullmatch(value.lstrip("@")):
            out.setdefault("handle",value.lstrip("@").lower())
            continue
        try:
            parsed = urlsplit(value)
        except ValueError:
            continue
        if parsed.scheme != "https" or parsed.netloc.lower() not in ("x.com","www.x.com","twitter.com","www.twitter.com"):
            continue
        parts = parsed.path.strip("/").split("/")
        if len(parts) == 3 and HANDLE.fullmatch(parts[0]) and parts[1] == "status" and POST.fullmatch(parts[2]):
            out.setdefault("post_id",parts[2])
            out.setdefault("post_handle",parts[0].lower())
        elif len(parts) == 1 and HANDLE.fullmatch(parts[0]) and parts[0].lower() not in {"home","search","explore","i","login","intent","settings"}:
            out.setdefault("handle",parts[0].lower())
    return out


class SourceError(RuntimeError):
    pass


def official_read(mint, post_id=None):
    if not MINT.fullmatch(mint) or (post_id is not None and not POST.fullmatch(post_id)):
        raise SourceError("INVALID_TARGET")
    token = os.environ.get("NEXUS_X_BEARER_TOKEN","")
    if not token or len(token)>4096 or not token.isascii() or any(c.isspace() for c in token):
        raise SourceError("AUTHORIZED_SOURCE_REQUIRED")
    params = {"tweet.fields":"created_at,author_id,public_metrics"}
    if post_id:
        path = "/2/tweets/"+post_id
    else:
        path = "/2/tweets/search/recent"
        params.update(query='"'+mint+'" -is:retweet', max_results=10)
    conn = http.client.HTTPSConnection("api.x.com",timeout=8)
    try:
        conn.request("GET",path+"?"+urlencode(params),headers={"Authorization":"Bearer "+token,"Accept":"application/json"})
        response = conn.getresponse()
        if response.status != 200:
            raise SourceError("SOURCE_RATE_LIMIT" if response.status==429 else "SOURCE_ACCESS_DENIED" if response.status in (401,403) else "SOURCE_UNAVAILABLE")
        raw = response.read(262145)
        if len(raw)>262144:
            raise SourceError("SOURCE_OUTPUT_LIMIT")
        obj = json.loads(raw)
        if not isinstance(obj,dict):
            raise SourceError("SOURCE_SCHEMA")
        if obj.get("errors"):
            raise SourceError("SOURCE_PARTIAL_ERROR")
        data = obj.get("data")
        if post_id:
            if not isinstance(data,dict) or data.get("id")!=post_id:
                raise SourceError("POST_ID_UNVERIFIED")
            return [data]
        if data is None and (obj.get("meta") or {}).get("result_count")==0:
            return []
        if not isinstance(data,list) or len(data)>10:
            raise SourceError("SOURCE_SCHEMA")
        return data
    finally:
        conn.close()


def project(rows,mint,linked=None):
    valid=[]
    for row in rows:
        if not isinstance(row,dict):
            continue
        pid, text, author = row.get("id"), row.get("text"), row.get("author_id")
        if not isinstance(pid,str) or not POST.fullmatch(pid) or not isinstance(text,str):
            continue
        mention=bool(re.search(r"(?<![A-Za-z0-9])"+re.escape(mint)+r"(?![A-Za-z0-9])",text))
        if linked is not None and pid!=linked:
            continue
        if linked is None and not mention:
            continue
        metrics=row.get("public_metrics")
        metrics=metrics if isinstance(metrics,dict) else {}
        values={k:metrics[k] if type(metrics.get(k)) is int and 0<=metrics[k]<=10**12 else None for k in METRICS}
        valid.append({"post_id":pid,"mint_mentioned":mention,"metrics":values,
                      "author_id":author if isinstance(author,str) and POST.fullmatch(author) else None})
    if not valid:
        return None
    # Search sample is bounded, not a census. Prefer strongest observed engagement.
    chosen=max(valid,key=lambda r:sum(r["metrics"][k] or 0 for k in METRICS[:4]))
    chosen["sample_posts"]=len({r["post_id"] for r in valid})
    chosen["sample_authors"]=len({r["author_id"] for r in valid if r["author_id"]})
    chosen.pop("author_id")
    return chosen


def evaluate(current,previous=None,elapsed=0):
    """Uncalibrated activity flags, never certify organic engagement."""
    if current is None:
        return {"interest":"UNKNOWN","reason":"NO_MATCHING_POST"}
    if not current["mint_mentioned"]:
        return {"interest":"UNKNOWN","reason":"LINK_NOT_CORROBORATED"}
    if previous is None or elapsed<30 or current["post_id"]!=previous["post_id"]:
        return {"interest":"OBSERVING","reason":"NEED_SECOND_SAMPLE"}
    keys=METRICS[:4]
    a,b=previous["metrics"],current["metrics"]
    if any(a.get(k) is None or b.get(k) is None for k in keys):
        return {"interest":"UNKNOWN","reason":"MISSING_METRICS"}
    delta={k:b[k]-a[k] for k in keys}
    if any(v<0 for v in delta.values()):
        return {"interest":"UNKNOWN","reason":"COUNTER_DECREASE"}
    total=sum(delta.values())
    per_min=round(total*60/elapsed,2)
    if per_min>=10 and delta["retweet_count"]+delta["reply_count"]+delta["quote_count"]>=2:
        interest="ACTIVE"
    elif total==0:
        interest="WEAK_OBSERVED"
    else:
        interest="LOW_OR_MODERATE"
    return {"interest":interest,"reason":"UNVALIDATED_ACTIVITY_HEURISTIC","delta":delta,
            "interactions_per_minute":per_min,"interval_seconds":round(elapsed,1),"organic_verified":False}


class SessionSocial:
    def __init__(self, path, read=official_read, enabled=None):
        self.path=Path(path)
        self.read=read
        self.enabled=os.environ.get("NEXUS_SOCIAL_AUTO_ENABLED")=="1" if enabled is None else enabled
        self.lock=threading.Lock()
        self.rows={}
        self.session=None
        self.worker=None
        self.cancel=threading.Event()

    def snapshot(self,mint):
        with self.lock:
            return dict(self.rows.get(mint,{"interest":"UNKNOWN","reason":"NOT_OBSERVED"}))

    def stop(self):
        self.cancel.set()

    def start(self,session,contexts,running):
        self.stop()
        with self.lock:
            self.session=session
            self.rows={m:{"interest":"UNKNOWN","reason":"DISABLED" if not self.enabled else "PENDING"} for m in contexts}
            if not self.enabled:
                return
            if self.worker and self.worker.is_alive():
                self.rows={m:{"interest":"UNKNOWN","reason":"PREVIOUS_WORKER_BUSY"} for m in contexts}
                return
            cancel=threading.Event()
            self.cancel=cancel
            self.worker=threading.Thread(target=self._run,args=(session,dict(contexts),running,cancel),daemon=True,name="nexus-social")
            self.worker.start()

    def publish(self,session,mint,row,cancel):
        with self.lock:
            if self.session==session and not cancel.is_set():
                self.rows[mint]=row

    def save(self,session,mint,stamp,row):
        self.path.parent.mkdir(mode=0o700,parents=True,exist_ok=True)
        if self.path.is_symlink() or self.path.parent.is_symlink():
            raise OSError("Invalid social path")
        fd=os.open(self.path,os.O_CREAT|os.O_NOFOLLOW|os.O_RDWR,0o600)
        os.close(fd)
        with sqlite3.connect(self.path,timeout=2) as db:
            db.execute("CREATE TABLE IF NOT EXISTS auto_social(session TEXT,mint TEXT,observed_ms INTEGER,evidence TEXT)")
            db.execute("BEGIN IMMEDIATE")
            if db.execute("SELECT COUNT(*) FROM auto_social").fetchone()[0]>=MAX_RECORDS:
                raise OSError("Social memory full")
            db.execute("INSERT INTO auto_social VALUES(?,?,?,?)",(session,mint,stamp,json.dumps(row,allow_nan=False)))

    def _run(self,session,contexts,running,cancel):
        first={}
        # At most two calls per mint per session. No pagination or retries.
        for round_index in range(2):
            for mint,context in list(contexts.items())[:2]:
                if cancel.is_set() or not running():
                    return
                if round_index and mint not in first:
                    continue
                linked=(context.get("social") or {}).get("post_id")
                pid=first[mint][0]["post_id"] if round_index else linked
                try:
                    current=project(self.read(mint,pid),mint,pid)
                    stamp=int(time.time()*1000)
                    if cancel.is_set() or not running():
                        return
                    prior,previous_ms=first.get(mint,(None,0))
                    verdict=evaluate(current,prior,(stamp-previous_ms)/1000 if prior else 0)
                    if current is not None and round_index==0:
                        first[mint]=(current,stamp)
                    row={"source":"X_API_V2","observed_ms":stamp,"evidence":current,
                         "linked_post":linked is not None,**verdict}
                    self.save(session,mint,stamp,row)
                    self.publish(session,mint,row,cancel)
                except (SourceError,OSError,ValueError,TypeError,KeyError,AttributeError,sqlite3.Error) as exc:
                    code=str(exc) if isinstance(exc,SourceError) else "SOCIAL_UNAVAILABLE"
                    self.publish(session,mint,{"interest":"UNKNOWN","reason":code},cancel)
                    if isinstance(exc,SourceError):
                        return
            if round_index==0:
                for _ in range(INTERVAL):
                    if cancel.wait(1) or not running():
                        return
