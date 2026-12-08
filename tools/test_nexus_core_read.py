import json
import unittest
from nexus_core_read import CoreRead, TOOL_NAME, MAX_CALLS, requested

GOAL={"id":"goal-1","title":"Build","state":"OPEN","revision":2,"objective":"Verified APK",
      "steps":[{"text":"Build","done":True,"evidence":"Owner passed"},{"text":"Test","done":False,"evidence":""}]}

class CoreTests(unittest.TestCase):
    def setUp(self):
        self.allowed=True
        self.cancelled=False
        self.calls=[]
        self.sources={"status":lambda:{"ok":True},"events":lambda:["event"],"goals":lambda:[GOAL],
                      "skills":lambda:[],"skill_detail":self.skill,"runtime":lambda:[],"mcp":lambda:{"enabled":True}}
        self.core=self.make("/core review nexus-mobile-qa")
    def skill(self,name):
        self.calls.append(name)
        return {"id":name,"content":"Reference"}
    def make(self,prompt):
        return CoreRead(prompt,self.sources,lambda:self.allowed,lambda:self.cancelled,clock=lambda:100)
    def call(self,action,**kw):
        r=self.core.dispatch(TOOL_NAME,dict(action=action,**kw),101)
        return r["success"],json.loads(r["contentItems"][0]["text"])
    def test_explicit_scope(self):
        self.assertTrue(requested("/core report"))
        for p in ("/core", "/core ","report /core now","normal"):
            self.assertFalse(requested(p))
            self.core=self.make(p)
            self.assertFalse(self.call("status")[0])
    def test_status_and_events(self):
        self.assertEqual(self.call("status")[1]["data"],{"ok":True})
        self.assertEqual(self.call("events")[1]["authority"],"REFERENCE_ONLY")
    def test_goal_summary_and_detail(self):
        ok,data=self.call("goals")
        self.assertTrue(ok)
        self.assertEqual(data["data"][0]["next"],"Test")
        self.assertNotIn("evidence",json.dumps(data))
        self.assertEqual(self.call("goal_detail",id="goal-1")[1]["data"],GOAL)
        self.assertFalse(self.call("goal_detail",id="missing")[0])
    def test_named_skill_only(self):
        self.assertFalse(self.call("skill_detail",id="mobile-qa")[0])
        self.assertFalse(self.call("skill_detail",id="gpt-taste")[0])
        self.assertTrue(self.call("skill_detail",id="nexus-mobile-qa")[0])
        self.assertEqual(self.calls,["nexus-mobile-qa"])
    def test_cancel_and_revoke(self):
        self.cancelled=True
        self.assertFalse(self.call("status")[0])
        self.cancelled=False
        def source():
            self.allowed=False
            return {"private":"not returned"}
        self.sources["status"]=source
        ok,data=self.call("status")
        self.assertFalse(ok);self.assertNotIn("private",data)
        self.assertFalse(self.call("mcp")[0])
    def test_limits(self):
        self.sources["status"]=lambda:{"large":"x"*33000}
        self.assertEqual(self.call("status")[1]["error"],"CORE_RESULT_LIMIT")
        for _ in range(MAX_CALLS-1): self.assertTrue(self.call("mcp")[0])
        self.assertEqual(self.call("mcp")[1]["error"],"CORE_CALL_LIMIT")
    def test_reject_mutation_and_unknown_fields(self):
        self.assertFalse(self.call("delete_goal")[0])
        self.assertFalse(self.call("goals",id="goal-1")[0])
        self.assertFalse(self.core.dispatch("nexus_gmgn_read",{},101)["success"])
        self.assertFalse(self.core.dispatch(TOOL_NAME,{"action":"status"},100)["success"])
    def test_source_unavailable(self):
        def fail(): raise OSError("secret path")
        self.sources["runtime"]=fail
        self.assertEqual(self.call("runtime")[1],{"error":"CORE_SOURCE_UNAVAILABLE_OR_INVALID"})

if __name__=="__main__":
    unittest.main()
