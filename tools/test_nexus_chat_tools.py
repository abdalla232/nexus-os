"""Offline bridge and protocol fixtures; live providers and Android remain separate acceptance."""
import json
import threading
import time
import unittest
from types import SimpleNamespace
from unittest.mock import Mock, patch

from nexus_chat_tools import MarketTools, TOOLS, MAX_CALLS, response, chart_event
from nexus_gmgn import Engine as GmgnEngine

MINT = "So11111111111111111111111111111111111111112"
OTHER = "11111111111111111111111111111111"

def body(result):
    return json.loads(result["contentItems"][0]["text"])

class ChatToolTests(unittest.TestCase):
    def setUp(self):
        self.guardian = SimpleNamespace(lock=threading.RLock(), paused=False,
                                        failed=False, path="ready", allowed={})
        self.cancel = threading.Event()
        self.gmgn = Mock()
        self.market = Mock()
        self.market.enabled = True
        self.api = Mock(return_value={"provider":"api-anything","result":{"site_count":1}})
        self.inspect = Mock(return_value={"mint":MINT,"pool":OTHER})
        self.reserves = Mock(return_value={"quote_per_token":0.5,"slot":1})
        self.tools = MarketTools(self.gmgn, self.market, self.guardian, self.cancel,
                                 admission=lambda: True, api=self.api,
                                 inspect=self.inspect, reserves=self.reserves)
        self.deadline = time.monotonic()+20
    def call(self, name, args):
        return self.tools.dispatch(name,args,self.deadline)
    def test_registered_tools_are_read_only(self):
        self.assertEqual({t["name"] for t in TOOLS}, {"nexus_gmgn_read","nexus_market_snapshot","nexus_shrine_live_read",
                         "nexus_solana_pool","nexus_api_catalog","nexus_api_x_read","nexus_shrine_start",
                         "nexus_shrine_switch","nexus_shrine_stop","nexus_shrine_status"})
        self.assertTrue(all(not t["inputSchema"]["additionalProperties"] for t in TOOLS))
        self.assertFalse(self.call("swap",{})["success"])
        self.assertFalse(self.call([], {})["success"])
        self.gmgn.query.assert_not_called()
    def test_independent_shrine_read_only(self):
        self.tools.shrine=Mock()
        self.tools.shrine.handle.return_value=(200,{"source":"SHRINE_LIVE","active":True,"monitors":[{"mint":MINT,"fresh":True}]})
        result=self.call("nexus_shrine_live_read",{"mint":MINT,"frame":1})
        self.assertTrue(result["success"])
        self.assertTrue(body(result)["monitor"]["fresh"])
        self.tools.shrine.handle.assert_called_once_with("status",{"mint":MINT,"frame":1})
        self.market.handle.assert_not_called()
    def test_shrine_control_requires_saved_permission_and_current_intent(self):
        self.tools.shrine=Mock()
        self.tools.current_prompt="راقب "+MINT
        args={"mints":[MINT]}
        self.assertEqual(body(self.call("nexus_shrine_start",args))["error"],"SHRINE_CONTROL_PERMISSION_REQUIRED")
        self.guardian.allowed["shrine_chat_control"]=True
        self.tools.current_prompt="حلل "+MINT
        self.assertEqual(body(self.call("nexus_shrine_start",args))["error"],"SHRINE_EXPLICIT_CONTROL_REQUEST_REQUIRED")
        self.tools.shrine.agent_control.assert_not_called()
        self.tools.current_prompt="راقب "+MINT
        self.tools.shrine.agent_control.return_value=(200,{"source":"SHRINE_LIVE","active":True,"stream_state":"CONNECTING"})
        self.assertTrue(self.call("nexus_shrine_start",args)["success"])
        self.tools.shrine.agent_control.assert_called_once_with("start",[MINT],self.cancel,self.deadline)
        self.assertEqual(body(self.call("nexus_shrine_start",args))["error"],"SHRINE_ONE_CONTROL_PER_TURN")
        self.market.handle.assert_not_called()

    def test_shrine_named_token_requires_current_gmgn_evidence(self):
        self.tools.shrine=Mock()
        self.guardian.allowed["shrine_chat_control"]=True
        self.tools.current_prompt="راقب BITCOINER"
        args={"mints":[MINT]}
        self.assertEqual(body(self.call("nexus_shrine_start",args))["error"],"SHRINE_MINT_NOT_RESOLVED")
        self.gmgn.query.return_value=(200,{"source":"GMGN","action":"trending","address":"","rows":[{"address":MINT,"symbol":"BITCOINER"}]})
        self.assertTrue(self.call("nexus_gmgn_read",{"action":"trending","address":""})["success"])
        self.tools.shrine.agent_control.return_value=(200,{"source":"SHRINE_LIVE","active":True})
        self.assertTrue(self.call("nexus_shrine_start",args)["success"])
        self.tools.shrine.agent_control.assert_called_once()

    def test_ambiguous_named_token_is_not_started(self):
        self.tools.shrine=Mock()
        self.guardian.allowed["shrine_chat_control"]=True
        self.tools.current_prompt="راقب BITCOINER"
        self.gmgn.query.return_value=(200,{"source":"GMGN","action":"trending","address":"","rows":[{"address":MINT,"symbol":"BITCOINER"},{"address":OTHER,"symbol":"BITCOINER"}]})
        self.call("nexus_gmgn_read",{"action":"trending","address":""})
        self.assertEqual(body(self.call("nexus_shrine_start",{"mints":[MINT]}))["error"],"SHRINE_MINT_NOT_RESOLVED")
        self.tools.shrine.agent_control.assert_not_called()

    def test_shrine_status_without_control_grant(self):
        self.tools.shrine=Mock()
        self.tools.shrine.handle.return_value=(200,{"source":"SHRINE_LIVE","active":True,"monitors":[{"mint":MINT,"connected":True,"fresh":True}]})
        self.assertTrue(self.call("nexus_shrine_status",{"mint":MINT,"frame":1,"wait_seconds":12})["success"])
        self.tools.shrine.handle.assert_called_once_with("status",{"mint":MINT,"frame":1})

    def test_explicit_shrine_preflight_reads_exact_mint_and_frame(self):
        self.tools.shrine=Mock()
        self.tools.shrine.handle.return_value=(200,{"source":"SHRINE_LIVE","active":True,"monitors":[{"mint":MINT,"fresh":True}]})
        args,result=self.tools.shrine_preflight("حلل Shrine "+MINT+" بفريم 5s",self.deadline)
        self.assertEqual(args,{"mint":MINT,"frame":5})
        self.assertTrue(result["success"])
        self.market.handle.assert_not_called()
        self.gmgn.query.assert_not_called()

    def test_shrine_preflight_does_not_guess_between_two_mints(self):
        self.tools.shrine=Mock()
        self.tools.shrine.handle.return_value=(200,{"source":"SHRINE_LIVE","active":True,"mints":[MINT,OTHER]})
        self.assertIsNone(self.tools.shrine_preflight("حلل Shrine",self.deadline))
        self.tools.shrine.handle.assert_called_once_with("status",{})

    def test_old_snapshot_routes_to_active_same_mint_shrine(self):
        self.market.handle.return_value=(200,{"monitors":[],"failure":{"code":"POOL_MINT"}})
        self.tools.shrine=Mock()
        self.tools.shrine.handle.return_value=(200,{"source":"SHRINE_LIVE","active":True,"monitors":[{"mint":MINT,"fresh":True}]})
        result=self.call("nexus_market_snapshot",{"mint":MINT,"frame":1})
        self.assertTrue(result["success"])
        self.assertEqual(body(result)["source"],"SHRINE_LIVE")
        self.assertEqual(body(result)["routed_from"],"nexus_market_snapshot")
        self.assertNotIn("failure",body(result))

    def test_gmgn_result_is_returned_without_invention(self):
        data={"source":"GMGN","action":"info","address":MINT,"retrieved_ms":123,"cached":False,"token":{"price":0.1}}
        self.gmgn.query.return_value=(200,data)
        result=self.call("nexus_gmgn_read",{"action":"info","address":MINT})
        self.assertTrue(result["success"]); self.assertEqual(body(result),data)
        self.gmgn.query.assert_called_once_with({"action":"info","address":MINT,"approved":True},_shared_held=True)
    def test_rejects_unknown_route_and_identity_mismatch(self):
        self.assertFalse(self.call("nexus_gmgn_read",{"action":"swap","address":MINT})["success"])
        self.gmgn.query.assert_not_called()
        self.gmgn.query.return_value=(200,{"source":"GMGN","action":"info","address":OTHER})
        self.assertEqual(body(self.call("nexus_gmgn_read",{"action":"info","address":MINT}))["error"],"GMGN_IDENTITY")
    def test_shared_lock_owned_by_chat_not_released(self):
        shared=threading.Lock()
        gmgn=GmgnEngine(shared,self.guardian,Mock(return_value={"code":0,"data":{}}),True)
        req={"action":"security","address":MINT,"approved":True}
        with self.assertRaises(ValueError): gmgn.query(req,_shared_held=True)
        with shared:
            self.assertEqual(gmgn.query(req,_shared_held=True)[0],200)
            self.assertTrue(shared.locked())
        self.assertFalse(shared.locked())
    def test_existing_one_second_candles_exact_mint_only(self):
        candle={"start_ms":1,"close":0.01}
        self.market.handle.return_value=(200,{"active":True,"stream_state":"LIVE",
            "monitors":[{"mint":OTHER,"chart":[{"close":99}]},{"mint":MINT,"chart":[candle]}],
            "quote_monitor":None,"price_currency":"SOL"})
        result=self.call("nexus_market_snapshot",{"mint":MINT,"frame":1})
        self.assertTrue(result["success"]); self.assertEqual(body(result)["monitor"]["chart"],[candle])
        self.market.handle.assert_called_once_with("status",{"mint":MINT,"frame":1})
        self.market.handle.return_value=(200,{"monitors":[{"mint":OTHER}]})
        self.assertEqual(body(self.call("nexus_market_snapshot",{"mint":MINT,"frame":1}))["error"],"NO_OBSERVATION_FOR_MINT")
    def test_rpc_ratio_is_not_trade_price(self):
        result=self.call("nexus_solana_pool",{"mint":MINT,"pool":OTHER})
        self.assertTrue(result["success"])
        self.assertEqual(body(result)["kind"],"NATIVE_RESERVE_RATIO_NOT_TRADE_PRICE")
        self.inspect.assert_called_once_with(MINT,OTHER)
    def test_catalog_requires_guardian_permission(self):
        result=self.call("nexus_api_catalog",{})
        self.assertEqual(body(result)["error"],"API_CATALOG_PERMISSION_REQUIRED")
        self.api.assert_not_called()
        self.guardian.allowed["api_anything_check"]=True
        self.assertTrue(self.call("nexus_api_catalog",{})["success"])
        self.api.assert_called_once_with("api_anything_check")
    def test_social_requires_explicit_opt_in_and_does_not_save(self):
        args={"mint":MINT,"link":"https://x.com/example","operation":"getProfile"}
        self.assertEqual(body(self.call("nexus_api_x_read",args))["error"],"CHAT_SOCIAL_DISABLED")
        self.tools.social_enabled=True
        self.tools.social=Mock()
        self.assertEqual(body(self.call("nexus_api_x_read",args))["error"],"API_READ_PERMISSION_REQUIRED")
        self.tools.social.query.assert_not_called()
        self.guardian.allowed["api_anything_read"]=True
        self.tools.social.query.return_value=(200,{"source":"API Anything / X public tier 1"})
        result=self.call("nexus_api_x_read",args)
        self.assertTrue(result["success"]); self.assertFalse(body(result)["persisted"])
        self.tools.social.query.assert_called_once_with(dict(args,approved=True),_shared_held=True,_persist=False)
    def test_x_saved_grant_reused_and_revocable(self):
        args={"mint":MINT,"link":"https://x.com/example","operation":"getUser"}
        self.tools.social_enabled=True
        self.tools.social=Mock()
        self.tools.social.query.return_value=(200,{"source":"API Anything / X public tier 1"})
        self.guardian.allowed["api_anything_read"]=True
        self.assertTrue(self.call("nexus_api_x_read",args)["success"])
        self.assertTrue(self.call("nexus_api_x_read",args)["success"])
        self.guardian.allowed["api_anything_read"]=False
        self.assertEqual(body(self.call("nexus_api_x_read",args))["error"],"API_READ_PERMISSION_REQUIRED")
        self.assertEqual(self.tools.social.query.call_count,2)
    def test_x_revoked_during_provider_call(self):
        args={"mint":MINT,"link":"https://x.com/example","operation":"getUser"}
        self.tools.social_enabled=True
        self.guardian.allowed["api_anything_read"]=True
        def read(*a,**kw):
            self.guardian.allowed["api_anything_read"]=False
            return 200,{"source":"API Anything / X public tier 1"}
        self.tools.social=Mock()
        self.tools.social.query.side_effect=read
        self.assertEqual(body(self.call("nexus_api_x_read",args))["error"],"API_READ_PERMISSION_REVOKED")
    def test_pause_cancel_budget(self):
        self.guardian.paused=True
        self.assertEqual(body(self.call("nexus_gmgn_read",{"action":"info","address":MINT}))["error"],"GUARDIAN_PAUSED")
        self.guardian.paused=False
        self.cancel.set()
        self.assertEqual(body(self.call("nexus_gmgn_read",{"action":"info","address":MINT}))["error"],"CANCELLED_OR_TIMEOUT")
        self.cancel.clear()
        self.tools.calls=MAX_CALLS
        self.assertEqual(body(self.call("nexus_gmgn_read",{"action":"info","address":MINT}))["error"],"TOOL_CALL_BUDGET")
        self.gmgn.query.assert_not_called()
    def test_provider_failure_never_success(self):
        self.gmgn.query.return_value=(429,{"error":"GMGN_RATE_LIMIT"})
        result=self.call("nexus_gmgn_read",{"action":"info","address":MINT})
        self.assertFalse(result["success"])
        self.assertEqual(body(result),{"error":"GMGN_RATE_LIMIT"})

class ChartEventTests(unittest.TestCase):
    def setUp(self):
        self.row={"time":60000,"open":1,"high":2,"low":0.5,"close":1.5,"volume_tokens":10}
        self.data={"source":"GMGN","action":"candles","address":MINT,"frame":"1m",
                   "step_ms":60000,"expected_count":1,"window_start_ms":60000,
                   "window_end_ms":120000,"missing_count":0,"candles":[self.row],
                   "retrieved_ms":121000,"cached":False}
        self.args={"action":"candles","address":MINT,"frame":"1m"}
    def test_native_chart_is_exact_provider_data(self):
        event=chart_event("nexus_gmgn_read",self.args,response(True,self.data))
        self.assertEqual(event["data"]["candles"],[self.row])
        self.assertEqual(event["source"],"GMGN")
        self.assertFalse(event["cached"])
    def test_failed_or_wrong_mint_has_no_chart(self):
        self.assertIsNone(chart_event("nexus_gmgn_read",self.args,response(False,{"error":"UNAVAILABLE"})))
        self.assertIsNone(chart_event("nexus_gmgn_read",dict(self.args,address=OTHER),response(True,self.data)))
        self.assertIsNone(chart_event("nexus_gmgn_read",self.args,response(True,dict(self.data,candles=[]))))
    def test_shrine_not_mislabeled_as_gmgn(self):
        chart={k:v for k,v in self.data.items() if k not in ("source","action","address","retrieved_ms","cached")}
        chart.update(frame="1s",step_ms=1000,window_end_ms=61000)
        data={"source":"NEXUS_MARKET","mint":MINT,"snapshot_ms":62000,"monitor":{"mint":MINT,"chart":chart}}
        event=chart_event("nexus_market_snapshot",{"mint":MINT,"frame":1},response(True,data))
        self.assertEqual(event["source"],"SHRINE")
        self.assertEqual(event["data"]["frame"],"1s")
        self.assertIsNone(chart_event("nexus_market_snapshot",{"mint":MINT,"frame":1},response(True,dict(data,monitor=None))))

    def test_native_quote_shrine_chart_provenance(self):
        quote="3NZ9JMVBmGAqocybic2c7LQCJScmgsAZ6vQqTDzcqmJh"
        row={"time":60000,"open":1e-8,"high":1.1e-8,"low":1e-8,"close":1.1e-8,
             "origin":"HISTORY","observed_seconds":1,"provider_volume":0.001}
        chart={"frame":"1s","step_ms":1000,"expected_count":1,"window_start_ms":60000,
               "window_end_ms":61000,"missing_count":0,"candles":[row],"forming":None,
               "quote_mint":quote,"volume_unit":"NATIVE_QUOTE_OBSERVED_ONLY",
               "history_volume_unit":"PROVIDER_UNSPECIFIED","coverage":"PARTIAL_SECONDS_POSSIBLE"}
        data={"source":"SHRINE_LIVE","mint":MINT,"snapshot_ms":62000,"monitor":{"mint":MINT,"chart":chart}}
        event=chart_event("nexus_shrine_live_read",{"mint":MINT,"frame":1},response(True,data))
        self.assertEqual(event["data"]["quote_mint"],quote)
        self.assertEqual(event["data"]["candles"],[row])
        self.assertEqual(event["data"]["history_volume_unit"],"PROVIDER_UNSPECIFIED")

class ProtocolFixture(unittest.TestCase):
    def test_freeform_chat_tool_result_returns_to_same_turn(self):
        import nexus_chat_v3 as bridge
        # Exercise the real Engine initializer without starting the Codex process.
        with patch.object(bridge.base.WarmCodex,"__init__",return_value=None), patch.dict("os.environ",{"NEXUS_CHAT_CORE_READS":"0","NEXUS_CHAT_MARKET_READS":"1"}):
            engine=bridge.Engine()
        engine.cancel=threading.Event()
        self.assertFalse(engine.core_enabled)
        self.assertFalse(engine.core_mode)
        self.assertFalse(engine.core_plan)
        engine.work=SimpleNamespace(name="/tmp"); engine.turns=0
        engine.rpc=Mock(return_value={"thread":{"id":"fixture-thread","ephemeral":True}})
        engine.request=Mock(return_value=4); engine.send=Mock()
        engine.recv=Mock(side_effect=[
            {"method":"item/started","params":{"threadId":"fixture-thread","item":{"type":"dynamicToolCall"}}},
            {"id":5,"method":"item/tool/call","params":{"threadId":"fixture-thread","callId":"c1",
             "tool":"nexus_gmgn_read","arguments":{"action":"info","address":MINT}}},
            {"method":"item/agentMessage/delta","params":{"threadId":"fixture-thread","delta":"Provider evidence received."}},
            {"method":"turn/completed","params":{"threadId":"fixture-thread","turn":{"status":"completed"}}},
        ])
        guardian=Mock(); guardian.snapshot.return_value={"ready":True,"paused":False,"allowed":{}}
        market_tools=Mock()
        market_tools.shrine_preflight.return_value=None
        actual=response(True,{"source":"GMGN","address":MINT,"action":"info","retrieved_ms":1})
        market_tools.dispatch.return_value=actual
        events=[]
        with patch.object(bridge,"GUARDIAN",guardian), patch.object(bridge,"MarketTools",return_value=market_tools), patch.object(bridge,"PROPOSALS") as proposals:
            proposals.issue.return_value=None
            engine.run_chat({"id":"request","session":"session","model":"fixture","history":[],
                             "prompt":"Why did "+MINT+" change price?","effort":"low","tier":"default"},events.append)
        engine.send.assert_called_once_with({"id":5,"result":actual})
        self.assertEqual(engine.rpc.call_args.args[1]["dynamicTools"],TOOLS)
        self.assertTrue(any(e.get("stage")=="tool_done" and e.get("success") for e in events))
        self.assertEqual(events[-1],{"type":"done"})

if __name__=="__main__":
    unittest.main()
