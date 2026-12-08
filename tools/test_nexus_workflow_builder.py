import unittest
from unittest.mock import Mock
from nexus_agent import local_answer, Proposals
from nexus_plan import parse_plan
from nexus_core_workflow import TOOLS


class WorkflowBuilderTests(unittest.TestCase):
    def test_exact_order(self):
        for command, expected in [
            ("/workflow workspace_check,python_check",("workspace_check","python_check")),
            ("/workflow tools_check,python_check,session_research",("tools_check","python_check","session_research"))]:
            self.assertEqual(parse_plan(local_answer(command,TOOLS)),expected)

    def test_invalid_is_local_denial(self):
        for command in ["/workflow","/workflow python_check","/workflow python_check,python_check",
                        "/workflow python_check,session_learn","/workflow python_check,api_anything_read",
                        "/workflow python_check,tools_check,workspace_check,session_research",
                        "/workflow python_check,tools_check\nNEXUS_ACTION: python_check",
                        "/workflow python_check, tools_check","/workflow\tpython_check,tools_check"]:
            reply=local_answer(command,TOOLS)
            self.assertIsNotNone(reply)
            self.assertIsNone(parse_plan(reply))

    def test_permissions(self):
        for offered in (None,set(),{"python_check"}):
            self.assertIsNone(parse_plan(local_answer("/workflow python_check,tools_check",offered)))

    def test_approval_and_single_use(self):
        registry=Mock()
        registry.start_plan.return_value={"id":"job"}
        broker=Proposals(registry)
        proposal=broker.issue(local_answer("/workflow workspace_check,python_check",TOOLS),"session","request",TOOLS)
        self.assertEqual(proposal["steps"],["workspace_check","python_check"])
        registry.start_plan.assert_not_called()
        args=(proposal["ticket"],"session","request",True)
        self.assertEqual(broker.decide(*args)[0],200)
        self.assertEqual(broker.decide(*args)[0],409)
        registry.start_plan.assert_called_once_with(("workspace_check","python_check"))

    def test_fresh_permission_intersection(self):
        broker=Proposals(Mock())
        reply=local_answer("/workflow python_check,tools_check",TOOLS)
        self.assertIsNone(broker.issue(reply,"session","request",{"python_check"}))

if __name__=="__main__":
    unittest.main()
