import unittest
from unittest.mock import Mock
from nexus_agent import Proposals,parse_proposal,local_answer

class AgentTests(unittest.TestCase):
    def setUp(self):
        self.now=10
        self.jobs=Mock()
        self.jobs.start.return_value={"id":"job"}
        self.broker=Proposals(self.jobs,lambda:self.now)
    def issue(self):
        return self.broker.issue("I can check Python.\nNEXUS_ACTION: python_check","session","request")
    def decide(self,p,approved=True):
        return self.broker.decide(p["ticket"],p["session"],p["request"],approved)
    def test_allowlist(self):
        self.assertEqual(parse_proposal("Check.\nNEXUS_ACTION: tools_check"),"tools_check")
        for bad in ("NEXUS_ACTION: sh","NEXUS_ACTION: python_check --help","NEXUS_ACTION: tools_check\nNEXUS_ACTION: python_check","NEXUS_ACTION: python_check\nmore","ordinary answer"):
            self.assertIsNone(parse_proposal(bad))
    def test_api_proposal(self):
        self.assertEqual(parse_proposal(local_answer("/check api")),"api_anything_check")
        self.assertEqual(parse_proposal(local_answer("/check api public")),"api_anything_read")
        self.assertEqual(parse_proposal(local_answer("حلل آخر جلسة تداول ورقي")),"session_research")
        self.assertEqual(parse_proposal(local_answer("تعلم من جلسات التداول الورقي")),"session_learn")
        self.assertIsNone(parse_proposal("NEXUS_ACTION: api_anything_read https://example.com"))
    def test_proposal_does_not_run(self):
        self.issue()
        self.jobs.start.assert_not_called()
    def test_single_use(self):
        p=self.issue()
        self.assertEqual(self.decide(p)[0],200)
        self.assertEqual(self.decide(p)[0],409)
        self.jobs.start.assert_called_once_with("python_check")
    def test_reject(self):
        p=self.issue()
        self.assertEqual(self.decide(p,False)[0],200)
        self.assertEqual(self.decide(p)[0],409)
        self.jobs.start.assert_not_called()
    def test_expiry(self):
        p=self.issue();self.now+=301
        self.assertEqual(self.decide(p)[0],409)
        self.jobs.start.assert_not_called()
    def test_wrong_session(self):
        p=self.issue();p["session"]="wrong"
        self.assertEqual(self.decide(p)[0],409)
        self.jobs.start.assert_not_called()
    def test_busy_consumes_ticket(self):
        p=self.issue();self.jobs.start.return_value=None
        self.assertEqual(self.decide(p)[0],409)
        self.assertEqual(self.decide(p)[0],409)
        self.jobs.start.assert_called_once()
    def test_new_turn_invalidates(self):
        p=self.issue();self.broker.clear()
        self.assertEqual(self.decide(p)[0],409)
        self.jobs.start.assert_not_called()

if __name__=="__main__":unittest.main()
