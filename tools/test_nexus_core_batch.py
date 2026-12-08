import json
import unittest
from nexus_core_batch import Coordinator, BATCH_NAME
from nexus_core_read import CoreRead, TOOL_NAME

def payload(result):
    return json.loads(result["contentItems"][0]["text"])

class BatchTests(unittest.TestCase):
    def setUp(self):
        self.invocations = []
        self.allowed = True
        self.cancelled = False
        def source(action):
            def read():
                self.invocations.append(action)
                return {"fixture":action}
            return read
        self.reader = CoreRead("/core inspect", {a:source(a) for a in ("status","events","skills","runtime","mcp","performance")},
                               lambda:self.allowed, lambda:self.cancelled)
        self.coordinator = Coordinator(self.reader)

    def call(self, actions):
        return self.coordinator.dispatch(BATCH_NAME,{"actions":actions},float("inf"))

    def test_batch(self):
        result = self.call(["status","events","skills"])
        self.assertTrue(result["success"])
        self.assertTrue(payload(result)["all_succeeded"])
        self.assertEqual(self.invocations,["status","events","skills"])
        self.assertEqual(self.reader.calls,3)

    def test_validation_before_reads(self):
        for actions in ([],["status"],["status","status"],["status","skill_detail"],["status",{}],["status","events","skills","runtime"]):
            self.assertFalse(self.call(actions)["success"])
        self.assertEqual(self.invocations,[])

    def test_shared_budget(self):
        self.call(["status","events","skills"])
        self.coordinator.dispatch(TOOL_NAME,{"action":"runtime"},float("inf"))
        self.assertFalse(self.call(["status","events"])["success"])
        self.assertEqual(len(self.invocations),4)
        self.assertTrue(self.coordinator.dispatch(TOOL_NAME,{"action":"mcp"},float("inf"))["success"])
        self.assertEqual(self.reader.calls,5)

    def test_partial(self):
        result=self.call(["status","goals"])
        self.assertTrue(result["success"])
        data=payload(result)
        self.assertFalse(data["all_succeeded"])
        self.assertTrue(data["results"][0]["success"])
        self.assertFalse(data["results"][1]["success"])

    def test_revocation(self):
        def revoke():
            self.allowed=False
            return {"fixture":"private"}
        self.reader.sources["status"]=revoke
        result=self.call(["status","events"])
        self.assertFalse(result["success"])
        self.assertEqual(payload(result)["error"],"CORE_DENIED")
        self.assertEqual(self.invocations,[])

    def test_cancelled(self):
        self.cancelled=True
        self.assertFalse(self.call(["status","events"])["success"])
        self.assertEqual(self.invocations,[])

    def test_result_limit(self):
        self.reader.sources["status"]=lambda:"a"*20000
        self.reader.sources["events"]=lambda:"b"*20000
        result=self.call(["status","events"])
        self.assertFalse(result["success"])
        self.assertEqual(payload(result)["error"],"CORE_RESULT_LIMIT")

if __name__=="__main__":
    unittest.main()
