import json
import unittest
from unittest.mock import Mock
from nexus_core_read import CoreRead
from nexus_core_batch import Coordinator
from nexus_orchestrator import requested, collect, proposal_allowed, ACTIONS


class OrchestratorTests(unittest.TestCase):
    def setUp(self):
        self.allowed = True
        self.cancelled = False
        self.status = {"supervisor":{"guardian_ready":True,"guardian_paused":False,
                      "admission":"OK","ledger_error":False,"active_jobs":0},"goals_enabled":True}
        self.workflows = {"jobs":[],"ledger_error":False}
        self.sources = {"status":Mock(return_value=self.status),
                        "goals":Mock(return_value=[]),"workflows":Mock(return_value=self.workflows)}
        self.reader = CoreRead("/core plan orchestrate check", self.sources,
                               lambda:self.allowed,lambda:self.cancelled,clock=lambda:1)
        self.coordinator = Coordinator(self.reader)

    def test_exact_intent(self):
        self.assertTrue(requested("/core plan orchestrate check"))
        for prompt in ("/core plan check","/core plan orchestrate ","orchestrate check"):
            self.assertFalse(requested(prompt))

    def test_evidence_and_shared_budget(self):
        result = collect(self.coordinator,10)
        self.assertTrue(result["success"])
        payload = json.loads(result["contentItems"][0]["text"])
        self.assertEqual(list(payload["evidence"]),list(ACTIONS))
        self.assertEqual(payload["execution"],"NOT_STARTED")
        self.assertEqual(self.reader.calls,3)
        self.assertEqual(self.coordinator.requests,1)
        self.assertTrue(proposal_allowed(result,self.coordinator,10))

    def test_failed_source_blocks(self):
        self.sources["goals"].side_effect=ValueError("disabled")
        result=collect(self.coordinator,10)
        self.assertFalse(result["success"])
        self.assertFalse(proposal_allowed(result,self.coordinator,10))

    def test_unhealthy_states_block(self):
        for key,value in (("guardian_ready",False),("guardian_paused",True),("admission","UNKNOWN"),
                          ("admission","LOW_MEMORY"),("ledger_error",True),("active_jobs",1)):
            with self.subTest(key=key,value=value):
                self.setUp()
                self.status["supervisor"][key]=value
                self.assertFalse(collect(self.coordinator,10)["success"])

    def test_workflow_ledger_error_blocks(self):
        self.workflows["ledger_error"]=True
        self.assertFalse(collect(self.coordinator,10)["success"])

    def test_permission_revocation_and_cancel(self):
        result=collect(self.coordinator,10)
        self.assertTrue(result["success"])
        self.allowed=False
        self.assertFalse(proposal_allowed(result,self.coordinator,10))
        self.allowed=True
        self.cancelled=True
        self.assertFalse(proposal_allowed(result,self.coordinator,10))

    def test_expired_deadline_blocks(self):
        self.assertFalse(collect(self.coordinator,1)["success"])
        self.assertEqual(self.reader.calls,0)


if __name__=="__main__":
    unittest.main()
