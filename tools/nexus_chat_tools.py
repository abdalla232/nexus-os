"""Opt-in bounded public market tools for a single Codex chat turn.

No arbitrary shell, filesystem, generic HTTP, wallet writes, or trade execution.
The caller owns the bridge lock for the entire turn.
"""
import json
import re
import time
import shutil
from pathlib import Path
from nexus_gmgn import WEIGHT, FRAMES, valid_mint
from nexus_market.providers import inspect_pool, quote_reserves
from nexus_api import run as api_run
from nexus_supervisor import job_gate

MAX_CALLS = 8
MAX_RESULT = 64000
MARKET_FRAMES = (1, 5, 15, 30)

def spec(name, description, properties, required):
    return {"name": name, "description": description,
            "inputSchema": {"type": "object", "properties": properties,
                            "required": required, "additionalProperties": False}}

ADDRESS = {"type": "string", "description": "Exact public Solana base58 address"}
TOOLS = [
    spec("nexus_gmgn_read", "Read public GMGN market information, security, pool, candles, holders, traders, wallet intelligence or discovery. Address is empty only for discovery/feed routes. Data includes source, cache and retrieval time.",
         {"action": {"type": "string", "enum": sorted(WEIGHT)},
          "address": ADDRESS, "frame": {"type": "string", "enum": list(FRAMES)}},
         ["action", "address"]),
    spec("nexus_shrine_live_read", "Read independent Shrine observation for an exact mint and 1, 5, 15 or 30 second timeframe, including freshness, trades, flow and candles. Owner starts observation from Shrine Live screen. Never starts trading or a network session.",
         {"mint": ADDRESS, "frame": {"type": "integer", "enum": list(MARKET_FRAMES)}}, ["mint", "frame"]),
    spec("nexus_market_snapshot", "Read an existing local market observation for this exact mint, including actual recorded trade candles if available. Does not start or renew a mission. A 1-second frame requires real recorded trades; missing coverage is not a candle.",
         {"mint": ADDRESS, "frame": {"type": "integer", "enum": list(MARKET_FRAMES)}},
         ["mint", "frame"]),
    spec("nexus_solana_pool", "Verify a PumpSwap pool against the token mint using public Solana RPC and read both native vault balances. Reserve ratio is not a trade price. Obtain the pool address from actual GMGN evidence first.",
         {"mint": ADDRESS, "pool": ADDRESS}, ["mint", "pool"]),
]
TOOLS.append(spec("nexus_api_catalog", "Check the installed pinned API Anything MCP and list a bounded sample of its available sites. Does not call arbitrary sites or operations.", {}, []))
TOOLS.append(spec("nexus_api_x_read", "Read a known public X token-related post or profile via pinned API Anything, only when useful to the current user question. Resolve actual linked post/profile using GMGN token.social if needed; no keyword search or guessed handles. Persistent Guardian grant permits direct read without a per-call prompt. No login, cookies, generic URLs or saved evidence.",
                  {"mint": ADDRESS, "link": {"type": "string"}, "operation": {"type": "string", "enum": ["getTweet", "getProfile", "getUser"]}},
                  ["mint", "link", "operation"]))
SHRINE_CONTROLS={"nexus_shrine_start":"start","nexus_shrine_switch":"switch","nexus_shrine_stop":"stop"}
MINTS={"type":"array","items":ADDRESS}
TOOLS.extend([
    spec("nexus_shrine_start","Start read-only Shrine observation for one or two exact verified Solana mints, when the current user requests monitoring. Requires saved Guardian Shrine chat control permission. Does not replace an active different session or trade.",{"mints":MINTS},["mints"]),
    spec("nexus_shrine_switch","Replace the current read-only Shrine session only when the user explicitly requests changing the monitored token(s). Verifies new pools before stopping the old session. Requires saved Guardian permission. No trading.",{"mints":MINTS},["mints"]),
    spec("nexus_shrine_stop","Stop Shrine read-only observation when explicitly requested by the current user. Requires saved Guardian permission. Does not stop or affect paper trading.",{},[]),
    spec("nexus_shrine_status","Read the independent Shrine service status and monitored mints. Optionally wait up to 12 seconds for subscription and fresh trades after starting. No start, trade or permission change.",{"mint":ADDRESS,"frame":{"type":"integer","enum":list(MARKET_FRAMES)},"wait_seconds":{"type":"integer","minimum":0,"maximum":12}},[]),
])
NAMES = frozenset(t["name"] for t in TOOLS)

def shrine_intent(prompt,action):
    # A standing grant is not authority to change sessions during unrelated
    # analysis or in response to provider text. Check the original current turn.
    if not isinstance(prompt,str):return False
    p=prompt.casefold()
    # Do not let control verbs applied to a different engine grant Shrine writes.
    if re.search(r"paper|التداول الورقي|التداول التلقائي|gmgn|api anything",p,re.I) and not re.search(r"shrine|شراين|شرين",p,re.I):
        return False
    patterns={
        "start":r"راقب|ارصد|أرصد|شغ[ّلل]|شغل|ابد[اأ]|أبدأ|ابدأ|بل[ّش]|بلش|\b(?:monitor|observe|start|watch)\b",
        "switch":r"بد[ّلل]|بدل|غي[ّري]|غير|استبدل|حو[ّلل]|حول|\b(?:switch|replace|change)\b",
        "stop":r"وقف|أوقف|اوقف|ايقاف|إيقاف|انه[يى]|أنهي|\b(?:stop|end|cancel)\b",
    }
    # Negations are fail-closed; use a clear affirmative request for mutations.
    if re.search(r"لا\s+(?:ت|تش|تو|تغ|تبد)|ما\s+بدي|don't|do not|never",p):
        return False
    return bool(re.search(patterns[action],p))


def prompt_mints(prompt):
    return list(dict.fromkeys(x for x in re.findall(r"(?<![A-Za-z0-9])[1-9A-HJ-NP-Za-km-z]{32,44}(?![A-Za-z0-9])",prompt) if valid_mint(x)))


def response(success, payload):
    raw = json.dumps(payload, ensure_ascii=False, allow_nan=False, separators=(",", ":"))
    if len(raw.encode("utf-8")) > MAX_RESULT:
        success, raw = False, '{"error":"RESULT_TOO_LARGE"}'
    return {"success": success, "contentItems": [{"type": "inputText", "text": raw}]}

class MarketTools:
    def __init__(self, gmgn, market, guardian, cancel, *, clock=time.monotonic,
                 inspect=inspect_pool, reserves=quote_reserves, admission=job_gate, api=api_run,
                 social=None, social_enabled=False, shrine=None, current_prompt=""):
        self.gmgn, self.market, self.guardian = gmgn, market, guardian
        self.cancel, self.clock = cancel, clock
        self.inspect, self.reserves = inspect, reserves
        self.admission, self.api = admission, api
        self.social, self.social_enabled = social, social_enabled
        self.shrine = shrine
        self.current_prompt = current_prompt
        self.calls = 0
        self.control_used = False
        self.name_evidence = {}

    def allowed(self):
        with self.guardian.lock:
            return not self.guardian.paused and not self.guardian.failed and self.guardian.path is not None

    def record_name_evidence(self, action, data):
        if action=="info" and data.get("identity_verified") is True:
            rows=[dict(data.get("token") or {},address=data.get("address"))]
        elif action in {"trending","trending24","new","near","completed"}:
            rows=data.get("rows",[])
        else:
            return
        for row in rows:
            if not isinstance(row,dict) or not valid_mint(row.get("address")):continue
            for key in ("symbol","name"):
                label=row.get(key)
                if isinstance(label,str) and 1<=len(label)<=48 and re.search(r"(?<![A-Za-z0-9_])"+re.escape(label.casefold())+r"(?![A-Za-z0-9_])",self.current_prompt.casefold()):
                    self.name_evidence.setdefault(label.casefold(),set()).add(row["address"])

    def control_targets_verified(self,mints):
        explicit=set(prompt_mints(self.current_prompt))
        unique={next(iter(v)) for v in self.name_evidence.values() if len(v)==1}
        ambiguous=set().union(*(v for v in self.name_evidence.values() if len(v)>1))
        return all(m in explicit or (m in unique and m not in ambiguous) for m in mints)

    def shrine_read(self, args):
        if self.shrine is None:
            return 503, {"error":"SHRINE_LIVE_DISABLED"}
        code,snapshot=self.shrine.handle("status",args)
        if code!=200:return code,snapshot
        if snapshot.get("source")!="SHRINE_LIVE":
            return 503,{"error":"SHRINE_SOURCE_MISMATCH"}
        monitor=next((m for m in snapshot.get("monitors",[]) if m.get("mint")==args["mint"]),None)
        if monitor is None:
            return 404,{"error":"SHRINE_NOT_OBSERVED","mint":args["mint"],
                        "active":snapshot.get("active"),"stream_state":snapshot.get("stream_state"),
                        "failure":snapshot.get("failure"),"next_step":"Start read-only observation in Shrine Live."}
        data={k:v for k,v in snapshot.items() if k!="monitors"}
        data.update(mint=args["mint"],frame=args["frame"],monitor=monitor)
        return 200,data

    def shrine_preflight(self, prompt, deadline):
        """Deterministic read for explicit Shrine questions, not a model-selected action.
        No start, GMGN query, or paper operation. Ambiguous mints remain unselected.
        """
        if self.shrine is None or not isinstance(prompt,str) or not re.search(r"shrine|شراين|شرين|شراين",prompt,re.I):
            return None
        if self.cancel.is_set() or self.clock()>=deadline or not self.allowed() or not self.admission():
            return None
        if any(shrine_intent(prompt,action) for action in ("start","switch","stop")):return None
        found=prompt_mints(prompt)
        try:
            if len(found)==1:
                mint=found[0]
            else:
                code,state=self.shrine.handle("status",{})
                if code!=200 or state.get("source")!="SHRINE_LIVE" or state.get("active") is not True:
                    return None
                candidates=[m for m in state.get("mints",[]) if valid_mint(m) and (not found or m in found)]
                if len(candidates)!=1:return None
                mint=candidates[0]
            frame_match=re.search(r"(?<![0-9])(1|5|15|30)\s*(?:s\b|seconds?\b|ثانية|ثواني|ثوان)",prompt,re.I)
            frame=int(frame_match.group(1)) if frame_match else 1
            args={"mint":mint,"frame":frame}
            return args,self.dispatch("nexus_shrine_live_read",args,deadline)
        except (ValueError,TypeError,KeyError,OSError,RuntimeError,AttributeError):
            return None

    def dispatch(self, name, args, deadline):
        self.calls += 1
        if self.calls > MAX_CALLS:
            return response(False, {"error": "TOOL_CALL_BUDGET"})
        if self.cancel.is_set() or self.clock() >= deadline:
            return response(False, {"error": "CANCELLED_OR_TIMEOUT"})
        if not self.allowed():
            return response(False, {"error": "GUARDIAN_PAUSED"})
        if not self.admission():
            return response(False, {"error": "RESOURCE_BLOCKED"})
        if not isinstance(name, str) or name not in NAMES or not isinstance(args, dict):
            return response(False, {"error": "TOOL_NOT_ALLOWED"})
        try:
            if name == "nexus_gmgn_read":
                if set(args) not in ({"action", "address"}, {"action", "address", "frame"}):
                    raise ValueError()
                action, address = args["action"], args["address"]
                if not isinstance(action, str) or action not in WEIGHT or not isinstance(address, str):
                    raise ValueError()
                if "frame" in args and (action != "candles" or args["frame"] not in FRAMES):
                    raise ValueError()
                request = dict(args, approved=True)
                # The handler already owns the same shared lock; no nested acquisition.
                code, data = self.gmgn.query(request, _shared_held=True)
                if code == 429 and data.get("error") == "GMGN_LOCAL_INTERVAL":
                    delay = data.get("retry_seconds", 0)
                    if type(delay) is int and 0 < delay <= 3 and self.clock()+delay+1 < deadline:
                        if not self.cancel.wait(delay+0.05) and self.allowed():
                            code, data = self.gmgn.query(request, _shared_held=True)
                if code == 200 and (data.get("source") != "GMGN" or data.get("action") != action or data.get("address") != address):
                    return response(False, {"error": "GMGN_IDENTITY"})
                if code==200:self.record_name_evidence(action,data)
            elif name in SHRINE_CONTROLS:
                action=SHRINE_CONTROLS[name]
                if (set(args)!=(set() if action=="stop" else {"mints"}) or
                    (action!="stop" and (not isinstance(args["mints"],list) or not 1<=len(args["mints"])<=2
                    or not all(valid_mint(m) for m in args["mints"]) or len(set(args["mints"]))!=len(args["mints"])))):
                    raise ValueError()
                if self.shrine is None:
                    return response(False,{"error":"SHRINE_LIVE_DISABLED"})
                if not shrine_intent(self.current_prompt,action):
                    return response(False,{"error":"SHRINE_EXPLICIT_CONTROL_REQUEST_REQUIRED"})
                if self.control_used:
                    return response(False,{"error":"SHRINE_ONE_CONTROL_PER_TURN"})
                with self.guardian.lock:
                    if self.guardian.allowed.get("shrine_chat_control") is not True:
                        return response(False,{"error":"SHRINE_CONTROL_PERMISSION_REQUIRED"})
                if action!="stop" and not self.control_targets_verified(args["mints"]):
                    return response(False,{"error":"SHRINE_MINT_NOT_RESOLVED","next_step":"Use an exact mint provided by the owner or resolve an exact name/symbol from current GMGN discovery. Ask if absent or ambiguous."})
                self.control_used=True
                code,data=self.shrine.agent_control(action,args.get("mints"),self.cancel,deadline)
            elif name == "nexus_shrine_status":
                if set(args)-{"mint","frame","wait_seconds"} or ("mint" in args and not valid_mint(args["mint"])) or type(args.get("frame",1)) is not int or args.get("frame",1) not in MARKET_FRAMES or type(args.get("wait_seconds",0)) is not int or not 0<=args.get("wait_seconds",0)<=12:
                    raise ValueError()
                if self.shrine is None:
                    return response(False,{"error":"SHRINE_LIVE_DISABLED"})
                query={k:v for k,v in args.items() if k!="wait_seconds"}
                until=min(deadline,self.clock()+args.get("wait_seconds",0))
                while True:
                    code,data=self.shrine.handle("status",query)
                    monitors=data.get("monitors",[])
                    if (code!=200 or not data.get("active") or not monitors or
                        all(m.get("connected") is True and m.get("fresh") is True for m in monitors) or self.clock()>=until):
                        break
                    if self.cancel.wait(min(0.5,max(0,until-self.clock()))) or not self.allowed():
                        return response(False,{"error":"CANCELLED_OR_DENIED"})
            elif name == "nexus_shrine_live_read":
                if set(args)!={"mint","frame"} or not valid_mint(args["mint"]) or type(args["frame"]) is not int or args["frame"] not in MARKET_FRAMES:
                    raise ValueError()
                code,data=self.shrine_read(args)
            elif name == "nexus_market_snapshot":
                if set(args) != {"mint", "frame"} or not valid_mint(args["mint"]) or type(args["frame"]) is not int or args["frame"] not in MARKET_FRAMES:
                    raise ValueError()
                code, snapshot = self.market.handle("status", args)
                if code != 200:
                    data = snapshot
                else:
                    mint = args["mint"]
                    monitor = next((r for r in snapshot.get("monitors", []) if r.get("mint") == mint), None)
                    quote = snapshot.get("quote_monitor")
                    if not isinstance(quote, dict) or quote.get("mint") != mint:
                        quote = None
                    # Older prompts may choose the paper snapshot tool for Shrine.
                    # Only use a same-mint active independent observation if the
                    # paper engine has no actual trade monitor. Preserve true source.
                    if monitor is None and self.shrine is not None:
                        shrine_code,shrine_data=self.shrine_read(args)
                        if shrine_code==200 and shrine_data.get("active") is True:
                            if self.cancel.is_set() or self.clock()>=deadline or not self.allowed():
                                return response(False,{"error":"CANCELLED_OR_DENIED"})
                            return response(True,dict(shrine_data,routed_from="nexus_market_snapshot"))
                    if monitor is None and quote is None:
                        return response(False, {"error": "NO_OBSERVATION_FOR_MINT", "mint": mint,
                            "active": snapshot.get("active"), "stream_state": snapshot.get("stream_state"),
                            "failure": snapshot.get("failure") if not snapshot.get("monitors") and not snapshot.get("quote_monitor") else None,
                            "node_present": shutil.which("node") is not None,
                            "shrine_dependency_present": (Path(__file__).parent / "nexus_market/shrine/node_modules/socket.io-client/package.json").is_file(),
                            "next_step": "Start an approved observe mission for an eligible PumpSwap mint and keep its screen open. No direct Shrine connection is started by this read."})
                    data = {"source": "NEXUS_MARKET", "mint": mint, "frame": args["frame"],
                            "snapshot_ms": int(time.time()*1000), "active": snapshot.get("active"),
                            "stream_state": snapshot.get("stream_state"), "monitor": monitor,
                            "quote_monitor": quote, "price_currency": snapshot.get("price_currency"),
                            "failure": snapshot.get("failure") if monitor is not None or quote is not None else None}
            elif name == "nexus_api_catalog":
                if args:
                    raise ValueError()
                with self.guardian.lock:
                    if not self.guardian.allowed.get("api_anything_check", False):
                        return response(False, {"error": "API_CATALOG_PERMISSION_REQUIRED"})
                data = self.api("api_anything_check")
                code = 200
            elif name == "nexus_api_x_read":
                if set(args) != {"mint", "link", "operation"} or not valid_mint(args["mint"]):
                    raise ValueError()
                if not self.social_enabled or self.social is None:
                    return response(False, {"error": "CHAT_SOCIAL_DISABLED"})
                with self.guardian.lock:
                    if not self.guardian.allowed.get("api_anything_read", False):
                        return response(False, {"error": "API_READ_PERMISSION_REQUIRED"})
                code, data = self.social.query(dict(args, approved=True), _shared_held=True, _persist=False)
                if code == 200:
                    with self.guardian.lock:
                        if not self.guardian.allowed.get("api_anything_read", False):
                            return response(False, {"error": "API_READ_PERMISSION_REVOKED"})
                    data = dict(data, persisted=False)
            else:
                if set(args) != {"mint", "pool"} or not valid_mint(args["mint"]) or not valid_mint(args["pool"]):
                    raise ValueError()
                if not self.market.enabled:
                    return response(False, {"error": "MARKET_DISABLED"})
                pool = self.inspect(args["mint"], args["pool"])
                if self.cancel.is_set() or self.clock() >= deadline or not self.allowed():
                    return response(False, {"error": "CANCELLED_OR_DENIED"})
                data = {"source": "SOLANA_RPC", "identity": pool, "reserves": self.reserves(pool),
                        "retrieved_ms": int(time.time()*1000), "kind": "NATIVE_RESERVE_RATIO_NOT_TRADE_PRICE"}
                code = 200
            if self.cancel.is_set() or self.clock() >= deadline or not self.allowed():
                return response(False, {"error": "CANCELLED_OR_DENIED"})
            return response(code == 200, data)
        except (ValueError, TypeError, KeyError, OSError, RuntimeError, ArithmeticError, AttributeError, IndexError):
            return response(False, {"error": "TOOL_INPUT_OR_PROVIDER_UNAVAILABLE"})


def chart_event(name, args, result):
    """Emit real projected candle data, never parse model-written charts."""
    if not result.get("success") or not isinstance(args, dict):
        return None
    data = json.loads(result["contentItems"][0]["text"])
    if not isinstance(data, dict):
        return None
    if name == "nexus_gmgn_read" and args.get("action") == "candles":
        if data.get("source") != "GMGN" or data.get("address") != args.get("address") or data.get("action") != "candles" or data.get("frame") != args.get("frame", "1m"):
            return None
        chart, source, mint = data, "GMGN", data["address"]
        retrieved = data.get("retrieved_ms")
        cached = data.get("cached")
    elif ((name == "nexus_market_snapshot" and data.get("source") == "NEXUS_MARKET") or (name in {"nexus_shrine_live_read","nexus_market_snapshot"} and data.get("source") == "SHRINE_LIVE")) and data.get("mint") == args.get("mint"):
        monitor = data.get("monitor")
        if not isinstance(monitor, dict) or monitor.get("mint") != args.get("mint"):
            return None
        chart, source, mint = monitor.get("chart"), "SHRINE", data["mint"]
        retrieved = data.get("snapshot_ms")
        cached = None
        if not isinstance(chart, dict) or chart.get("frame") != str(args.get("frame"))+"s":
            return None
    else:
        return None
    rows = chart.get("candles")
    if not valid_mint(mint) or not isinstance(rows, list) or not 0 <= len(rows) <= 60 or (not rows and not (source=="SHRINE" and isinstance(chart.get("forming"),dict))):
        return None
    keys = ("frame","step_ms","expected_count","window_start_ms","window_end_ms","missing_count","candles")
    if any(k not in chart for k in keys):
        return None
    projected = {k:chart[k] for k in keys}
    if source == "SHRINE":
        projected["forming"] = chart.get("forming")
        if valid_mint(chart.get("quote_mint")):
            projected.update(quote_mint=chart["quote_mint"],volume_unit=chart.get("volume_unit"),history_volume_unit=chart.get("history_volume_unit"),coverage=chart.get("coverage"))
    event = {"type":"chart","source":source,"mint":mint,"retrieved_ms":retrieved,"cached":cached,"data":projected}
    if len(json.dumps(event, allow_nan=False).encode("utf-8")) > 24000:
        return None
    return event
