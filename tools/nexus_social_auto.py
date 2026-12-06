"""Session-scoped social observations through explicitly selected authorized source; no trading decisions."""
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


def public_count(value):
    # Display abbreviations are rounded; never fabricate precise deltas.
    if type(value) is int and 0 <= value <= 10**12:
        return value
    if isinstance(value,str) and re.fullmatch(r"(?:[0-9]{1,12}|[0-9]{1,3}(?:,[0-9]{3}){1,3})",value.strip()):
        return int(value.replace(",","").strip())
    return None


def anything_read(mint, post_id, *, profile=False, allowed=lambda: True):
    """Only known posts. No keyword search, no enumeration of participants."""
    if os.environ.get("NEXUS_X_ANYTHING_AUTHORIZED") != "1":
        raise SourceError("AUTHORIZED_SOURCE_REQUIRED")
    if not isinstance(post_id,str) or not POST.fullmatch(post_id):
        raise SourceError("LINKED_POST_REQUIRED")
    from nexus_api import read_x, ApiUnavailable
    from nexus_social import one_record, field
    try:
        row=one_record(read_x("getTweet",post_id))
        handle=field(row,"screen_name")
        text=field(row,"text")
        if not isinstance(handle,str) or not HANDLE.fullmatch(handle.lstrip("@")) or not isinstance(text,str) or not text.strip():
            raise SourceError("SOURCE_SCHEMA")
        handle=handle.lstrip("@").lower()
        result={"id":post_id,"text":text,"author_id":None,
                "public_metrics":{k:public_count(field(row,v)) for k,v in
                                  (("like_count","likes"),("retweet_count","reposts"),("reply_count","replies"))},
                "author_profile":{"handle":handle,"verification":"UNKNOWN","identity":"REQUEST_BOUND_AUTHOR_HANDLE"},
                "post_identity":"REQUEST_BOUND_ID_NOT_RETURNED"}
        if profile:
            if not allowed():
                raise SourceError("SOCIAL_CANCELLED")
            user=one_record(read_x("getUser",handle))
            uid=field(user,"rest_id")
            observed=field(user,"core.screen_name")
            if not isinstance(observed,str) or observed.lower()!=handle or field(user,"privacy.protected") is not False or not isinstance(uid,str) or not POST.fullmatch(uid):
                raise SourceError("PROFILE_IDENTITY_UNVERIFIED")
            blue=field(user,"verification.is_blue_verified")
            kind=field(user,"verification.verified_type")
            result["author_id"]=uid
            result["author_profile"]={"handle":handle,
                "verification": "BLUE_REPORTED" if blue is True else "TYPE_REPORTED" if kind in ("Business","Government") else "NO_BLUE_REPORTED" if blue is False else "UNKNOWN",
                "verification_type":kind if kind in ("Business","Government") else None,
                "followers":public_count(field(user,"relationship_counts.followers")),
                "identity":"PROVIDER_MATCHED_PUBLIC_PROFILE"}
        return [result]
    except ApiUnavailable as exc:
        raise SourceError("ANYTHING_READ_UNAVAILABLE") from exc


def official_read(mint, post_id=None):
    if not MINT.fullmatch(mint) or (post_id is not None and not POST.fullmatch(post_id)):
        raise SourceError("INVALID_TARGET")
    token = os.environ.get("NEXUS_X_BEARER_TOKEN","")
    if not token or len(token)>4096 or not token.isascii() or any(c.isspace() for c in token):
        raise SourceError("AUTHORIZED_SOURCE_REQUIRED")
    params = {"tweet.fields":"created_at,author_id,public_metrics","expansions":"author_id","user.fields":"username,verified,verified_type,public_metrics"}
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
            data=[data]
        if data is None and (obj.get("meta") or {}).get("result_count")==0:
            return []
        if not isinstance(data,list) or len(data)>10:
            raise SourceError("SOURCE_SCHEMA")
        includes=obj.get("includes")
        users=includes.get("users",[]) if isinstance(includes,dict) else []
        profiles={u.get("id"):u for u in users[:20] if isinstance(u,dict) and isinstance(u.get("id"),str)}
        for row in data:
            if not isinstance(row,dict):
                continue
            user=profiles.get(row.get("author_id"))
            if not user:
                continue
            handle=user.get("username")
            if isinstance(handle,str) and HANDLE.fullmatch(handle):
                pm=user.get("public_metrics")
                row["author_profile"]={"handle":handle.lower(),"verification":"VERIFIED_REPORTED" if user.get("verified") is True else "NOT_VERIFIED_REPORTED" if user.get("verified") is False else "UNKNOWN","followers":public_count(pm.get("followers_count")) if isinstance(pm,dict) else None,"identity":"PROVIDER_MATCHED_PUBLIC_PROFILE"}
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
                      "author_id":author if isinstance(author,str) and POST.fullmatch(author) else None,
                      "author_profile":row.get("author_profile"),"post_identity":row.get("post_identity","RETURNED_ID")})
    if not valid:
        return None
    # Search sample is bounded, not a census. Prefer strongest observed engagement.
    chosen=max(valid,key=lambda r:sum(r["metrics"][k] or 0 for k in METRICS[:4]))
    chosen["sample_posts"]=len({r["post_id"] for r in valid})
    chosen["sample_authors"]=len({r["author_id"] for r in valid if r["author_id"]})
    chosen["sample_verified_authors"]=len({r["author_id"] for r in valid if r["author_id"] and isinstance(r["author_profile"],dict) and r["author_profile"].get("verification") in ("BLUE_REPORTED","TYPE_REPORTED","VERIFIED_REPORTED")})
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
    if previous.get("author_profile") and current.get("author_profile") and previous["author_profile"].get("handle")!=current["author_profile"].get("handle"):
        return {"interest":"UNKNOWN","reason":"AUTHOR_CHANGED"}
    keys=METRICS[:3] if current.get("post_identity")=="REQUEST_BOUND_ID_NOT_RETURNED" and previous.get("post_identity")==current.get("post_identity") else METRICS[:4]
    a,b=previous["metrics"],current["metrics"]
    if any(a.get(k) is None or b.get(k) is None for k in keys):
        return {"interest":"UNKNOWN","reason":"MISSING_METRICS"}
    delta={k:b[k]-a[k] for k in keys}
    if any(v<0 for v in delta.values()):
        return {"interest":"UNKNOWN","reason":"COUNTER_DECREASE"}
    total=sum(delta.values())
    per_min=round(total*60/elapsed,2)
    if per_min>=10 and delta["retweet_count"]+delta["reply_count"]+delta.get("quote_count",0)>=2:
        interest="ACTIVE"
    elif total==0:
        interest="WEAK_OBSERVED"
    else:
        interest="LOW_OR_MODERATE"
    return {"interest":interest,"reason":"UNVALIDATED_ACTIVITY_HEURISTIC","delta":delta,
            "interactions_per_minute":per_min,"interval_seconds":round(elapsed,1),"organic_verified":False,"metrics_compared":list(keys)}


def repost_users(post_id):
    """Optional separately authorized official endpoint; single bounded page."""
    if not isinstance(post_id,str) or not POST.fullmatch(post_id):
        raise SourceError("INVALID_TARGET")
    token=os.environ.get("NEXUS_X_BEARER_TOKEN","")
    if not token or len(token)>4096 or not token.isascii() or any(c.isspace() for c in token):
        raise SourceError("AUTHORIZED_SOURCE_REQUIRED")
    conn=http.client.HTTPSConnection("api.x.com",timeout=8)
    try:
        conn.request("GET","/2/tweets/"+post_id+"/retweeted_by?"+urlencode({"max_results":20,"user.fields":"username,verified,verified_type"}),headers={"Authorization":"Bearer "+token,"Accept":"application/json"})
        response=conn.getresponse()
        if response.status!=200:
            raise SourceError("PARTICIPANTS_RATE_LIMIT" if response.status==429 else "PARTICIPANTS_UNAVAILABLE")
        raw=response.read(262145)
        if len(raw)>262144:
            raise SourceError("SOURCE_OUTPUT_LIMIT")
        obj=json.loads(raw)
        if not isinstance(obj,dict) or obj.get("errors"):
            raise SourceError("SOURCE_SCHEMA")
        rows=obj.get("data")
        if rows is None and (obj.get("meta") or {}).get("result_count")==0:
            return []
        if not isinstance(rows,list) or len(rows)>20:
            raise SourceError("SOURCE_SCHEMA")
        return rows
    finally:
        conn.close()


def participant_summary(users,kol_rows,mint,now):
    if not isinstance(users,list):
        return {"state":"UNKNOWN","reason":"PARTICIPANT_LIST_UNAVAILABLE"}
    known={}
    for user in users[:20]:
        if not isinstance(user,dict):
            continue
        uid,handle=user.get("id"),user.get("username")
        if isinstance(uid,str) and POST.fullmatch(uid) and isinstance(handle,str) and HANDLE.fullmatch(handle):
            known.setdefault(uid,user)
    verified={u["username"].lower() for u in known.values() if u.get("verified") is True}
    kol_handles=set()
    if isinstance(kol_rows,list):
        kol_handles={r["reported_x_handle"] for r in kol_rows[:15] if isinstance(r,dict)
                     and r.get("address")==mint and type(r.get("timestamp")) is int
                     and 0<=now-r["timestamp"]<=900 and isinstance(r.get("reported_x_handle"),str)}
    return {"state":"SAMPLED","sample_reposters":len(known),
            "verified_reposters":sum(u.get("verified") is True for u in known.values()),
            "verification_unknown":sum(type(u.get("verified")) is not bool for u in known.values()),
            "verified_kol_handle_matches":len(verified & kol_handles) if isinstance(kol_rows,list) else None,
            "human_verified":False,"scope":"BOUNDED_OFFICIAL_REPOSTER_SAMPLE_NOT_FULL_AUDIENCE"}


def kol_evidence(rows,mint,handle,now):
    if not isinstance(rows,list):
        return {"state":"UNKNOWN","reason":"KOL_FEED_UNAVAILABLE"}
    valid=[r for r in rows[:15] if isinstance(r,dict) and r.get("address")==mint
           and type(r.get("timestamp")) is int and 0<=now-r["timestamp"]<=900
           and isinstance(r.get("wallet"),str) and MINT.fullmatch(r["wallet"])
           and r.get("side") in ("buy","sell")]
    buyers={r["wallet"] for r in valid if r["side"]=="buy"}
    sellers={r["wallet"] for r in valid if r["side"]=="sell"}
    match=bool(handle and any(r.get("reported_x_handle")==handle for r in valid))
    return {"state":"SAMPLED","unique_buy_wallets":len(buyers),"unique_sell_wallets":len(sellers),
            "author_handle_match":match if handle else None,
            "identity_verified":False,"scope":"GMGN_TAGGED_RECENT_FEED_SAMPLE_NOT_X_PARTICIPANTS"}


class SessionSocial:
    def __init__(self, path, read=None, enabled=None, source=None, kol_read=None):
        self.path=Path(path)
        self.source=source or os.environ.get("NEXUS_SOCIAL_SOURCE","official")
        self.read=read or official_read
        self.kol_read=kol_read
        self.participants_enabled=os.environ.get("NEXUS_X_PARTICIPANTS_ENABLED")=="1"
        self.enabled=os.environ.get("NEXUS_SOCIAL_AUTO_ENABLED")=="1" if enabled is None else enabled
        self.lock=threading.Lock()
        self.rows={}
        self.session=None
        self.worker=None
        self.cancel=threading.Event()

    def snapshot(self,mint,session=None):
        with self.lock:
            if session is not None and self.session != session:
                return {"interest":"UNKNOWN","reason":"NOT_OBSERVED_IN_SESSION"}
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
        participants={}
        participants_blocked=False
        kol_rows=None
        kol_attempted=False
        # At most two post reads + one profile read per mint and one optional GMGN feed per session.
        for round_index in range(2):
            for mint,context in list(contexts.items())[:2]:
                if cancel.is_set() or not running():
                    return
                if round_index and mint not in first:
                    continue
                linked=(context.get("social") or {}).get("post_id")
                pid=first[mint][0]["post_id"] if round_index else linked
                try:
                    if self.source=="api_anything":
                        current=project(anything_read(mint,pid,profile=round_index==0,allowed=lambda: not cancel.is_set() and running()),mint,pid)
                    elif self.source=="official":
                        current=project(self.read(mint,pid),mint,pid)
                    else:
                        raise SourceError("INVALID_SOURCE")
                    stamp=int(time.time()*1000)
                    if cancel.is_set() or not running():
                        return
                    prior,previous_ms=first.get(mint,(None,0))
                    verdict=evaluate(current,prior,(stamp-previous_ms)/1000 if prior else 0)
                    if current is not None and round_index and prior and self.source=="api_anything":
                        previous_profile=prior.get("author_profile") or {}
                        if (current.get("author_profile") or {}).get("handle")==previous_profile.get("handle"):
                            current["author_profile"]=previous_profile
                            current["sample_verified_authors"]=prior["sample_verified_authors"]
                            current["sample_authors"]=prior["sample_authors"]
                            current["author_profile_cached"]=True
                    if current is not None and round_index==0:
                        first[mint]=(current,stamp)
                    if not kol_attempted and current is not None and self.kol_read is not None and not cancel.is_set() and running():
                        kol_attempted=True
                        try:
                            code,feed=self.kol_read()
                            if code==200 and isinstance(feed,dict) and feed.get("source")=="GMGN" and feed.get("action")=="kol":
                                kol_rows=feed.get("rows")
                        except (ValueError,TypeError,RuntimeError,OSError):
                            pass
                    if cancel.is_set() or not running():
                        return
                    kol=kol_evidence(kol_rows,mint,(current.get("author_profile") or {}).get("handle") if current else None,stamp//1000)
                    if round_index==0 and self.participants_enabled and not participants_blocked and current is not None and not cancel.is_set() and running():
                        try:
                            users=repost_users(current["post_id"])
                            participants[mint]=participant_summary(users,kol_rows,mint,int(time.time()))
                        except (SourceError,OSError,ValueError,TypeError,AttributeError):
                            participants[mint]={"state":"UNKNOWN","reason":"PARTICIPANTS_UNAVAILABLE"}
                            participants_blocked=True
                    if cancel.is_set() or not running():
                        return
                    row={"source":"API_ANYTHING_X" if self.source=="api_anything" else "X_API_V2","observed_ms":stamp,"evidence":current,
                         "gmgn_kol_holder_count":context.get("renowned_wallets"),"gmgn_smart_holder_count":context.get("smart_wallets"),
                         "participants":participants.get(mint,{"state":"UNKNOWN","reason":"NOT_OBSERVED"}),"kol_context":kol,
                         "linked_post":linked is not None,**verdict}
                    self.save(session,mint,stamp,row)
                    self.publish(session,mint,row,cancel)
                except (SourceError,OSError,ValueError,TypeError,KeyError,AttributeError,sqlite3.Error) as exc:
                    code=str(exc) if isinstance(exc,SourceError) else "SOCIAL_UNAVAILABLE"
                    self.publish(session,mint,{"interest":"UNKNOWN","reason":code},cancel)
                    if isinstance(exc,SourceError) and str(exc)!="LINKED_POST_REQUIRED":
                        return
            if round_index==0:
                for _ in range(INTERVAL):
                    if cancel.wait(1) or not running():
                        return
