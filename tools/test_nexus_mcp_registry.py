import json
import unittest
from nexus_mcp_registry import snapshot, ACTIONS, VERSION
from nexus_api import ApiUnavailable

def policy(allowed=True, paused=False):
    return {"ready":True,"paused":paused,"allowed":{a:allowed for a in ACTIONS}}

def row(action="api_anything_check", status="COMPLETED", result=None, **extra):
    payload={"provider":"api-anything","version":VERSION,"mcp_initialized":True,
             "browser_enabled":False,"upstream_tools_count":5,
             "result":result if result is not None else {"site_count":114,"sample_sites":["x","reddit","bad / name"],"secret":"never expose"}}
    payload.update(extra)
    return {"id":"test-id","script":action,"status":status,"started":100,"elapsed_ms":20,"log":json.dumps(payload)}

def get(rows=(), p=None, **kwargs):
    return snapshot("/test",p if p is not None else policy(),{"jobs":list(rows)},probe=lambda _:["node"],**kwargs)["providers"][0]

class RegistryTests(unittest.TestCase):
    def test_package_check_is_not_connection(self):
        data=get()
        self.assertEqual(data["runtime"],"VERSION_MATCHED")
        self.assertFalse(data["persistent_connection"])
        self.assertIsNone(data["actions"][0]["last_job"])
        self.assertFalse(data["write_enabled"])

    def test_missing_package(self):
        def missing(_): raise ApiUnavailable("missing")
        data=snapshot("",policy(),{},probe=missing)["providers"][0]
        self.assertEqual(data["runtime"],"UNAVAILABLE")

    def test_project_historical_evidence(self):
        result=get([row()])["actions"][0]["last_job"]
        self.assertTrue(result["initialized"])
        self.assertEqual(result["site_count"],114)
        self.assertEqual(result["sample_sites"],["x","reddit"])
        self.assertNotIn("secret",json.dumps(result))

    def test_running_and_failed_not_connected(self):
        for status in ("RUNNING","FAILED","INTERRUPTED"):
            result=get([row(status=status),row()])["actions"][0]["last_job"]
            self.assertEqual(result["status"],status)
            self.assertNotIn("initialized",result)

    def test_permission_and_chat_gates(self):
        self.assertTrue(get(social_enabled=True,chat_social_enabled=True)["chat_x_read"])
        self.assertFalse(get(social_enabled=True)["chat_x_read"])
        self.assertFalse(get(p=policy(paused=True),social_enabled=True,chat_social_enabled=True)["chat_x_read"])
        self.assertFalse(get(p=policy(False))["actions"][0]["allowed"])

    def test_version_and_tier_checks(self):
        self.assertNotIn("initialized",get([row(version="old")])["actions"][0]["last_job"])
        for tier in (1,2):
            result=get([row("api_anything_read",result={"site":"hacker-news","operation":"frontPage","tier":tier})])["actions"][1]["last_job"]
            self.assertEqual(result.get("public_read_verified",False),tier==1)

if __name__=="__main__":
    unittest.main()
