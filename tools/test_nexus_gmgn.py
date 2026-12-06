import unittest,threading,json
from urllib.parse import urlsplit,parse_qs
from unittest.mock import Mock
from nexus_gmgn import valid_mint,command,project,Engine,ReadFailure,classify_failure,token_logo,lifecycle,DirectInfo,direct_params
MINT="So11111111111111111111111111111111111111112"

class GmgnTests(unittest.TestCase):
    def test_address(self):
        self.assertTrue(valid_mint(MINT));self.assertFalse(valid_mint("a"*32))
        self.assertFalse(valid_mint(MINT+";ls"))
    def test_read_only(self):
        with self.assertRaises(ValueError):command("swap",MINT)
        self.assertEqual(command("info",MINT)[:2],["token","info"])
    def test_filter(self):
        rows=[{"address":MINT,"launchpad_platform":"Pump.fun","price":"1"},{"address":MINT,"launchpad_platform":"other"}]
        self.assertEqual(len(project("trending",{"code":0,"data":{"rank":rows}})["rows"]),1)
    def test_token_logo_allowlist(self):
        good="https://gmgn.ai/external-res/abc_123_v2.webp"
        self.assertEqual(token_logo(good),good)
        for bad in (None,42,"http://gmgn.ai/external-res/a.png",
                    "https://gmgn.ai.evil.test/external-res/a.png",
                    "https://gmgn.ai@evil.test/external-res/a.png",
                    "https://gmgn.ai:443/external-res/a.png",
                    "https://gmgn.ai/external-res/../a.png",
                    "https://gmgn.ai/external-res/a.svg",
                    "https://gmgn.ai/external-res/a.png?key=secret"):
            self.assertIsNone(token_logo(bad))
        row={"address":MINT,"launchpad_platform":"Pump.fun","logo":good,"name":"Sample","symbol":"S"}
        projected=project("trending",{"rank":[row]})["rows"][0]
        self.assertEqual(projected["logo"],good)
        self.assertEqual(projected["name"],"Sample")
        self.assertEqual(project("info",{"address":MINT,"logo":good},address=MINT)["token"]["logo"],good)
        self.assertIsNone(project("info",{"logo":good},address=MINT)["token"])
    def test_lifecycle(self):
        now=1785974400
        row={"address":MINT,"launchpad_platform":"Pump.fun","created_timestamp":now-3600,
             "complete_timestamp":now-1800,"open_timestamp":now-1700}
        d=project("completed",{"completed":[row]},now=now)["rows"][0]["lifecycle"]
        self.assertEqual(d,{"created_s":now-3600,"completed_s":now-1800,"listed_s":now-1700,"stage":"graduated"})
        self.assertIsNone(lifecycle(row,"near",now)["listed_s"])
        self.assertEqual(lifecycle(row,"near",now)["stage"],"bonding")
        self.assertIsNone(lifecycle({**row,"open_timestamp":now+1},"completed",now)["listed_s"])
        self.assertIsNone(lifecycle({**row,"open_timestamp":now-4000},"completed",now)["listed_s"])
        self.assertIsNone(lifecycle({**row,"open_timestamp":now-2000},"completed",now)["listed_s"])
        self.assertIsNone(lifecycle({"creation_timestamp":now*1000},"info",now)["created_s"])
        self.assertEqual(lifecycle({"launchpad_platform":"Pump.fun","launchpad_status":2,
                                  "creation_timestamp":now-60,"open_timestamp":now-30},"info",now)["listed_s"],now-30)
        self.assertIsNone(lifecycle({"creation_timestamp":now-60,"open_timestamp":now-30},"info",now)["listed_s"])
    def test_volume_windows(self):
        row={"address":MINT,"launchpad_platform":"Pump.fun","volume":"123"}
        raw={"rank":[row]}
        self.assertIsNone(project("trending",raw)["rows"][0]["volume_24h"])
        self.assertEqual(project("trending",raw)["rows"][0]["volume_5m"],123)
        self.assertEqual(project("trending24",raw)["rows"][0]["volume_24h"],123)
        self.assertIn("24h",command("trending24"))
        self.assertEqual(project("near",{"pump":[{**row,"volume_24h":"0","usd_market_cap":"100"}]})["rows"][0]["volume_24h"],0)
        self.assertIsNone(project("trending",{"rank":[{**row,"volume_24h":"-1"}]})["rows"][0]["volume_24h"])
    def test_missing(self):
        self.assertIsNone(project("security",{})["metrics"]["rug_ratio"])
        self.assertFalse(project("security",{},address=MINT)["identity_verified"])
        self.assertTrue(project("security",{"address":MINT},address=MINT)["identity_verified"])
    def test_candles(self):
        row={"time":60000,"open":1,"high":2,"low":1,"close":2,"volume":5}
        r=project("candles",{"list":[row]},now=180)
        self.assertFalse(r["coverage_complete"]);self.assertEqual(r["candles"][0]["volume_tokens"],5)
        with self.assertRaises(ValueError):project("candles",{"list":[{**row,"high":0}]},now=180)
    def test_frames(self):
        now=1785974400
        for frame,step in {"30s":30,"1m":60,"5m":300,"15m":900,"1h":3600,"4h":14400,"1d":86400}.items():
            args=command("candles",MINT,now=now,frame=frame)
            end=int(args[args.index("--to")+1])
            self.assertEqual(end%step,0)
            self.assertEqual(end-int(args[args.index("--from")+1]),60*step)
            self.assertEqual(args[args.index("--resolution")+1],frame)
            sample={"open":1,"high":2,"low":1,"close":2,"volume":5}
            rows=[{**sample,"time":end-step*2},{**sample,"time":(end-step)*1000},{**sample,"time":end*1000}]
            r=project("candles",{"list":rows},now=now,frame=frame)
            self.assertEqual(len(r["candles"]),2)
            self.assertEqual(r["frame"],frame)
            self.assertEqual(r["missing_count"],58)
            self.assertFalse(r["coverage_complete"])
        with self.assertRaises(ValueError):command("candles",MINT,frame="1s")
    def test_frame_cache_key(self):
        guard=Mock();guard.lock=threading.RLock();guard.paused=False;guard.failed=False;guard.path="ready"
        runner=Mock(return_value={"list":[]})
        e=Engine(threading.Lock(),guard,runner,True)
        req={"action":"candles","address":MINT,"approved":True,"frame":"30s"}
        self.assertEqual(e.query(req)[1]["frame"],"30s")
        self.assertTrue(e.query(req)[1]["cached"])
        e.next=0
        self.assertEqual(e.query({**req,"frame":"5m"})[1]["frame"],"5m")
        self.assertEqual(runner.call_count,2)
    def test_cache(self):
        guard=Mock();guard.lock=threading.RLock();guard.paused=False;guard.failed=False;guard.path="ready"
        runner=Mock(return_value={"code":0,"data":{}})
        e=Engine(threading.Lock(),guard,runner,True)
        req={"action":"security","address":MINT,"approved":True}
        self.assertEqual(e.query(req)[0],200)
        self.assertTrue(e.query(req)[1]["cached"]);self.assertEqual(runner.call_count,1)
        self.assertEqual(e.query({**req,"action":"info"})[0],429)
    def engine(self,runner):
        guard=Mock();guard.lock=threading.RLock();guard.paused=False;guard.failed=False;guard.path="ready"
        return Engine(threading.Lock(),guard,runner,True)
    def test_price_cache_and_fresh_bypass(self):
        e=self.engine(Mock(return_value={"address":MINT,"price":{"price":"1"}}))
        req={"action":"info","address":MINT,"approved":True}
        self.assertFalse(e.query(req)[1]["cached"])
        self.assertTrue(e.query(req)[1]["cached"])
        self.assertEqual(e.query(req,fresh=True)[1]["error"],"GMGN_LOCAL_INTERVAL")
        e.next=0
        self.assertFalse(e.query(req,fresh=True)[1]["cached"])
        self.assertEqual(e.runner.call_count,2)
        key=next(iter(e.cache));stamp,body=e.cache[key]
        e.cache[key]=(stamp-3,body);e.next=0
        self.assertFalse(e.query(req)[1]["cached"])
        self.assertEqual(e.runner.call_count,3)
    def test_fresh_respects_account_cooldown(self):
        import time
        e=self.engine(Mock(return_value={"address":MINT}))
        req={"action":"info","address":MINT,"approved":True}
        self.assertEqual(e.query(req)[0],200)
        e.cooldown=time.monotonic()+15
        self.assertEqual(e.query(req,fresh=True)[1]["error"],"GMGN_RATE_LIMIT")
        self.assertEqual(e.runner.call_count,1)
    def test_classification(self):
        for text,code in [
            ("error: unknown option '--limit'","GMGN_COMMAND"),
            ("TypeError: fetch failed; ENOTFOUND","GMGN_NETWORK"),
            ('{"code":401,"message":"invalid"}',"GMGN_AUTH"),
            ("HTTP 503","GMGN_UPSTREAM"),
            ("HTTP 400","GMGN_PROVIDER_REQUEST"),
            ("unknown failure","GMGN_CLI_UNKNOWN")]:
            self.assertEqual(classify_failure(text).code,code)
        f=classify_failure('{"code":429,"error":"RATE_LIMIT_BANNED","reset_at":1785974440}',now=1785974400)
        self.assertEqual((f.code,f.wait,f.scope),("GMGN_RATE_LIMIT",40,"account"))
    def test_route_failure_not_account(self):
        runner=Mock(side_effect=[ReadFailure("GMGN_NETWORK",10),{"rank":[]}])
        e=self.engine(runner)
        req={"action":"near","address":"","approved":True}
        self.assertEqual(e.query(req)[1]["error"],"GMGN_NETWORK")
        self.assertEqual(e.query(req)[0],409)
        self.assertEqual(e.status()["cooldown_s"],0)
        e.next=0
        self.assertEqual(e.query({**req,"action":"trending"})[0],200)
    def test_schema_not_account(self):
        e=self.engine(Mock(return_value={"unexpected":[]}))
        req={"action":"near","address":"","approved":True}
        self.assertEqual(e.query(req)[1]["error"],"GMGN_SCHEMA")
        self.assertEqual(e.status()["cooldown_s"],0)
    def test_account_rate_limit(self):
        runner=Mock(return_value={"code":429,"error":"RATE_LIMIT_BANNED"})
        e=self.engine(runner)
        req={"action":"near","address":"","approved":True}
        self.assertEqual(e.query(req)[0],429)
        e.next=0
        self.assertEqual(e.query({**req,"action":"trending"})[1]["error"],"GMGN_RATE_LIMIT")
        self.assertEqual(runner.call_count,1)
    def test_redaction(self):
        e=self.engine(Mock(side_effect=RuntimeError("secret-token-abcdef")))
        code,result=e.query({"action":"near","address":"","approved":True})
        self.assertEqual(code,503)
        self.assertNotIn("secret",str(result)+str(e.status()))

class DirectTests(unittest.TestCase):
    def make_client(self,status=200,body=None,reset=None):
        conn=Mock()
        response=conn.getresponse.return_value
        response.status=status
        response.getheader.return_value=reset
        response.read.return_value=json.dumps(body if body is not None else {"code":0,"data":{"address":MINT,"price":{"price":"1"}}}).encode()
        factory=Mock(return_value=conn)
        return DirectInfo(lambda:"fixture-key",factory),conn,factory
    def test_https_route_and_connection_reuse(self):
        d,c,f=self.make_client()
        self.assertEqual(d(MINT)["data"]["address"],MINT)
        self.assertEqual(d(MINT)["code"],0)
        self.assertEqual(f.call_count,1)
        requests=c.request.call_args_list
        self.assertEqual(len(requests),2)
        ids=[]
        for call in requests:
            method,path=call.args
            self.assertEqual(method,"GET")
            self.assertEqual(urlsplit(path).path,"/v1/token/info")
            query=parse_qs(urlsplit(path).query)
            self.assertEqual(query["chain"],["sol"])
            self.assertEqual(query["address"],[MINT])
            self.assertNotIn("fixture-key",path)
            self.assertEqual(call.kwargs["headers"]["X-APIKEY"],"fixture-key")
            self.assertNotIn("X-Signature",call.kwargs["headers"])
            ids.append(query["client_id"][0])
        self.assertNotEqual(ids[0],ids[1])
    def test_rate_limit_no_retry(self):
        d,c,f=self.make_client(status=429)
        with self.assertRaises(ReadFailure) as ctx:d(MINT)
        self.assertEqual(ctx.exception.scope,"account")
        self.assertEqual(ctx.exception.wait,300)
        c.request.assert_called_once()
        c.close.assert_called_once()
    def test_redirect_refused(self):
        d,c,f=self.make_client(status=302)
        with self.assertRaises(ReadFailure):d(MINT)
        c.request.assert_called_once()
    def test_bad_json_and_invalid_mint(self):
        d,c,f=self.make_client()
        with self.assertRaises(ValueError):d("invalid")
        c.request.assert_not_called()
        c.getresponse.return_value.read.return_value=b"not json"
        with self.assertRaises(ReadFailure) as ctx:d(MINT)
        self.assertEqual(ctx.exception.code,"GMGN_INVALID_JSON")
    def test_direct_engine_uses_shared_throttle_and_no_cli_fallback(self):
        guard=Mock();guard.lock=threading.RLock();guard.paused=False;guard.failed=False;guard.path="ready"
        runner=Mock()
        engine=Engine(threading.Lock(),guard,runner,True)
        engine.direct=Mock(return_value={"code":0,"data":{"address":MINT,"price":{"price":"1"}}})
        req={"action":"info","address":MINT,"approved":True}
        code,result=engine.query(req)
        self.assertEqual((code,result["transport"]),(200,"DIRECT_HTTPS"))
        self.assertEqual(engine.query(req,fresh=True)[0],429)
        engine.next=0
        engine.direct.side_effect=ReadFailure("GMGN_RATE_LIMIT",300,"account",429)
        self.assertEqual(engine.query(req,fresh=True)[0],429)
        runner.assert_not_called()
        engine.next=0
        self.assertEqual(engine.query(req,fresh=True)[1]["error"],"GMGN_RATE_LIMIT")

class IntelligenceTests(unittest.TestCase):
    def test_fixed_direct_routes(self):
        for a,path in [("smart_holders","/v1/market/token_top_holders"),("dev_history","/v1/user/created_tokens"),("wallet_activity","/v1/user/wallet_activity"),("smartmoney","/v1/user/smartmoney")]:
            route,params=direct_params(a,"" if a=="smartmoney" else MINT,1785974400)
            self.assertEqual(route,path)
            self.assertEqual(params["chain"],"sol")
        self.assertEqual(direct_params("smart_holders",MINT,1785974400)[1]["tag"],"smart_degen")
        self.assertEqual(direct_params("dev_holders",MINT,1785974400)[1]["tag"],"dev")
        self.assertEqual(direct_params("candles",MINT,1785974400,"30s")[1]["resolution"],"30s")
        with self.assertRaises(ValueError):direct_params("swap",MINT,1785974400)
    def test_feed_filters_and_dedup(self):
        now=1785974400
        row={"maker":MINT,"base_address":MINT,"base_token":{"launchpad":"pump"},"side":"buy","timestamp":now-1,"transaction_hash":"1"*88,"amount_usd":"10"}
        result=project("smartmoney",{"list":[row,row,{**row,"base_token":{}},{**row,"timestamp":now+1},{**row,"side":"transfer"}]},now=now)
        self.assertEqual(len(result["rows"]),1)
        self.assertEqual(result["rows"][0]["amount_usd"],10)
        self.assertEqual(result["omitted_rows"],4)
    def test_wallet_stats_identity_and_unknowns(self):
        r=project("wallet_stats",{"wallet_address":MINT,"realized_profit":"-2","winrate":"2"},MINT)
        self.assertEqual(r["metrics"]["realized_profit"],-2)
        self.assertIsNone(r["metrics"]["winrate"])
        with self.assertRaises(ValueError):project("wallet_stats",{"wallet_address":"other","winrate":.5},MINT)
    def test_dev_history_not_sample_total(self):
        r=project("dev_history",{"tokens":[],"inner_count":40,"open_count":10},MINT)
        self.assertEqual(r["metrics"]["open_count"],10)
        self.assertEqual(r["platform_scope"],"SOLANA_ALL_UNVERIFIED")

class CombinedHolderTests(unittest.TestCase):
    def test_fixed_cli_filters(self):
        from nexus_gmgn import HOLDER_INTEL
        for route,(tag,order) in HOLDER_INTEL.items():
            self.assertEqual(command(route,MINT),["token","holders","--chain","sol","--address",MINT,"--tag",tag,"--order-by",order,"--limit","10","--raw"])
            with self.assertRaises(ValueError):command(route,MINT+";ls")
    def test_tagged_projection(self):
        from nexus_gmgn import TAGGED, HOLDER_INTEL
        filters={route:tag for route,(_,tag) in TAGGED.items()}
        filters.update({route:tag for route,(tag,_) in HOLDER_INTEL.items()})
        for route,tag in filters.items():
            r=project(route,{"list":[{"address":MINT,"sell_volume_cur":"42","secret":"never-forward"},{"address":"bad"}]},address=MINT)
            self.assertEqual(len(r["rows"]),1)
            self.assertEqual(r["rows"][0]["sell_volume_cur"],42)
            self.assertNotIn("secret",str(r))
            self.assertEqual(r["holder_filter"],tag)
            if route in HOLDER_INTEL:self.assertEqual(r["holder_order"],HOLDER_INTEL[route][1])
            with self.assertRaises(ValueError):project(route,{"unexpected":[]})
    def test_intelligence_shared_throttle(self):
        guard=Mock();guard.lock=threading.RLock();guard.paused=False;guard.failed=False;guard.path="ready"
        runner=Mock(return_value={"list":[]})
        e=Engine(threading.Lock(),guard,runner,True)
        req={"action":"smart_buy","address":MINT,"approved":True}
        self.assertEqual(e.query(req)[0],200)
        self.assertTrue(e.query(req)[1]["cached"])
        self.assertEqual(e.query({**req,"action":"smart_sell"})[0],429)
        self.assertEqual(runner.call_count,1)
