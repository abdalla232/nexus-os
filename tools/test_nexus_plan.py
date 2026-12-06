import json
import threading
import time
import unittest
from unittest.mock import Mock, patch

from nexus_agent import Proposals, local_answer, parse_proposal
from nexus_plan import parse_plan, execute_plan, valid_steps
from nexus_jobs import Registry
from nexus_guardian import Guardian

STEPS = ("python_check", "workspace_check")
GOOD = {"python_check": json.dumps({"python":"3.12","architecture":"arm64","json_roundtrip":True}),
        "workspace_check": json.dumps({"write_read":True})}


class PlanTests(unittest.TestCase):
    def test_strict_grammar_and_limits(self):
        self.assertEqual(parse_plan("Plan.\nNEXUS_PLAN: python_check,workspace_check"), STEPS)
        for bad in ("python_check,python_check", "python_check,sh", "python_check,api_anything_read",
                    "session_learn,python_check", "python_check,workspace_check,tools_check,session_research",
                    "python_check,workspace_check --force"):
            self.assertIsNone(parse_plan("NEXUS_PLAN: "+bad))
        self.assertIsNone(parse_plan("NEXUS_ACTION: python_check\nNEXUS_PLAN: python_check,workspace_check"))
        self.assertIsNone(parse_proposal("NEXUS_PLAN: python_check,workspace_check\nNEXUS_ACTION: python_check"))

    def test_one_ticket_approved_order(self):
        reg = Mock()
        reg.start_plan.return_value = {"id":"plan-job"}
        broker = Proposals(reg)
        answer = local_answer("/check environment", set(STEPS))
        self.assertIsNone(broker.issue(answer,"s","r",{"python_check"}))
        p = broker.issue(answer,"s","r",set(STEPS))
        self.assertEqual(p["steps"],list(STEPS))
        reg.start_plan.assert_not_called()
        self.assertEqual(broker.decide(p["ticket"],"s","r",True)[0],200)
        self.assertEqual(broker.decide(p["ticket"],"s","r",True)[0],409)
        reg.start_plan.assert_called_once_with(STEPS)

    def test_success_and_checkpoints(self):
        executed = Mock(side_effect=lambda n: ("COMPLETED", GOOD[n]))
        checkpoints = []
        status, result = execute_plan(STEPS, lambda n: True, executed, lambda: False,
                                      lambda p: checkpoints.append(p) or True)
        self.assertEqual(status,"COMPLETED")
        self.assertEqual([s["status"] for s in result["steps"]],["COMPLETED","COMPLETED"])
        self.assertEqual([c.args[0] for c in executed.call_args_list],list(STEPS))
        self.assertEqual(len(checkpoints),4)

    def test_denial_partial_and_cancel_stop_following_steps(self):
        for authorize, execute, stopped in [
            (lambda n:False, Mock(), lambda:False),
            (lambda n:True, Mock(return_value=("COMPLETED",'{"json_roundtrip":false}')), lambda:False),
            (lambda n:True, Mock(), lambda:True),
        ]:
            status,result=execute_plan(STEPS,authorize,execute,stopped,lambda p:True)
            self.assertNotEqual(status,"COMPLETED")
            self.assertEqual(result["steps"][1]["status"],"NOT_RUN")
            self.assertLessEqual(execute.call_count,1)

    def test_checkpoint_failure_blocks_dispatch(self):
        run=Mock()
        status,result=execute_plan(STEPS,lambda n:True,run,lambda:False,lambda p:False)
        self.assertEqual(status,"FAILED")
        run.assert_not_called()

    def test_registry_shared_lock_and_result(self):
        lock=threading.Lock()
        registry=Registry(lock)
        with lock:
            self.assertIsNone(registry.start_plan(STEPS,lambda n,j:True))
        with patch.object(registry,"_execute",side_effect=lambda n,s:("COMPLETED",GOOD[n])):
            row=registry.start_plan(STEPS,lambda n,j:True)
            self.assertIsNotNone(row)
            deadline=time.monotonic()+3
            while time.monotonic()<deadline:
                final=registry.list()["jobs"][0]
                if final["status"]=="COMPLETED":
                    break
                time.sleep(.01)
            self.assertEqual(final["status"],"COMPLETED",final)
            self.assertEqual(json.loads(final["log"])["state"],"COMPLETED")
        self.assertTrue(lock.acquire(False))
        lock.release()


if __name__=="__main__":
    unittest.main()
