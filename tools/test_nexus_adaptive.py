import json
import unittest
from unittest.mock import Mock

from nexus_plan import parse_adaptive, parse_plan, execute_adaptive, valid_adaptive
from nexus_agent import Proposals, local_answer, parse_proposal

STEPS = ("tools_check", "workspace_check", "python_check")
TOOLS = {name: True for name in ("bash","python","node","npm","git","codex","clang","java","pkg")}


def run_fixture(partial=False, status="COMPLETED"):
    data = dict(TOOLS)
    if partial:
        data["node"] = False
    return Mock(side_effect=lambda name: (
        (status, json.dumps(data)) if name == "tools_check" else
        ("COMPLETED", '{"write_read":true}') if name == "workspace_check" else
        ("COMPLETED", '{"python":"3.12","architecture":"arm64","json_roundtrip":true}')))


class AdaptiveTests(unittest.TestCase):
    def test_strict_grammar_and_scope(self):
        marker = "NEXUS_ADAPT: "
        self.assertEqual(parse_adaptive(marker + ",".join(STEPS)), STEPS)
        self.assertTrue(valid_adaptive(("session_research","session_learn","tools_check")))
        for bad in ("tools_check,workspace_check,workspace_check",
                    "tools_check,python_check,session_learn",
                    "session_learn,workspace_check,python_check",
                    "tools_check,api_anything_read,python_check",
                    "tools_check,workspace_check,python_check --force"):
            self.assertIsNone(parse_adaptive(marker+bad))
        self.assertIsNone(parse_adaptive("NEXUS_ACTION: python_check\n"+marker+",".join(STEPS)))
        self.assertIsNone(parse_plan(marker+",".join(STEPS)+"\nNEXUS_PLAN: python_check,workspace_check"))
        self.assertIsNone(parse_proposal(marker+",".join(STEPS)+"\nNEXUS_ACTION: python_check"))

    def test_success_only(self):
        execute = run_fixture()
        status, result = execute_adaptive(STEPS, lambda n: True, execute, lambda: False, lambda p: True)
        self.assertEqual(status,"COMPLETED")
        self.assertEqual(result["selected_branch"],"ON_SUCCESS")
        self.assertEqual([x.args[0] for x in execute.call_args_list],list(STEPS[:2]))
        self.assertEqual(result["steps"][2]["status"],"BRANCH_NOT_SELECTED")

    def test_partial_diagnostic_not_goal_success(self):
        execute = run_fixture(partial=True)
        status,result = execute_adaptive(STEPS,lambda n:True,execute,lambda:False,lambda p:True)
        self.assertEqual(status,"PARTIAL")
        self.assertEqual(result["selected_branch"],"ON_PARTIAL")
        self.assertEqual([x.args[0] for x in execute.call_args_list],[STEPS[0],STEPS[2]])
        self.assertEqual(result["steps"][1]["status"],"BRANCH_NOT_SELECTED")

    def test_failure_timeout_invalid_output_no_fallback(self):
        for execute in (run_fixture(status="FAILED"),run_fixture(status="TIMEOUT"),
                        Mock(return_value=("COMPLETED","not json"))):
            status,result=execute_adaptive(STEPS,lambda n:True,execute,lambda:False,lambda p:True)
            self.assertIn(status,("FAILED","TIMEOUT"))
            self.assertIsNone(result["selected_branch"])
            self.assertEqual(execute.call_count,1)

    def test_denial_storage_and_cancel(self):
        for authorize, stopped, checkpoint in (
                (lambda n:False,lambda:False,lambda p:True),
                (lambda n:True,lambda:True,lambda p:True),
                (lambda n:True,lambda:False,lambda p:False)):
            execute=run_fixture()
            status,result=execute_adaptive(STEPS,authorize,execute,stopped,checkpoint)
            self.assertNotEqual(status,"COMPLETED")
            self.assertIsNone(result["selected_branch"])
            execute.assert_not_called()
        execute=run_fixture()
        status,result=execute_adaptive(STEPS,lambda n:n=="tools_check",execute,lambda:False,lambda p:True)
        self.assertEqual(status,"FAILED")
        self.assertEqual(result["steps"][1]["status"],"DENIED")
        self.assertEqual(execute.call_count,1)

    def test_exact_approval_binds_both_branches(self):
        registry=Mock()
        registry.start_plan.return_value={"id":"job"}
        broker=Proposals(registry)
        answer=local_answer("/check adaptive",set(STEPS))
        self.assertIsNone(broker.issue(answer,"s","r",set(STEPS[:2])))
        p=broker.issue(answer,"s","r",set(STEPS))
        self.assertEqual(p["mode"],"adaptive")
        self.assertEqual(p["steps"],list(STEPS))
        p["steps"][0]="session_learn"
        registry.start_plan.assert_not_called()
        self.assertEqual(broker.decide(p["ticket"],"s","r",True)[0],200)
        registry.start_plan.assert_called_once_with(STEPS,adaptive=True)
        self.assertEqual(broker.decide(p["ticket"],"s","r",True)[0],409)


if __name__=="__main__":
    unittest.main()
