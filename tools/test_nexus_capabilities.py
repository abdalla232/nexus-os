import unittest
from unittest.mock import Mock

from nexus_capabilities import CATALOG, allowed_ids, capability_rows, planner_context
from nexus_agent import Proposals, local_answer, parse_proposal, instructions_for


def policy(*names, ready=True, paused=False):
    return {"ready": ready, "paused": paused,
            "allowed": {name: name in names for name in CATALOG}}


class CapabilityTests(unittest.TestCase):
    def test_exact_registry_and_defaults(self):
        self.assertEqual(set(CATALOG), {
            "python_check", "tools_check", "workspace_check",
            "api_anything_check", "api_anything_read", "session_research", "session_learn",
            "project_syntax_check", "project_regression_check", "build_environment_check",
        })
        self.assertEqual({name for name, row in CATALOG.items() if row["default_allowed"]},
                         {"python_check", "tools_check", "workspace_check"})
        self.assertTrue(all(name == row["id"] and row["approval"] == "single_use_owner"
                            for name, row in CATALOG.items()))
        self.assertEqual(CATALOG["session_learn"]["timeout_seconds"], 25)

    def test_policy_fail_closed(self):
        self.assertEqual(allowed_ids({}), frozenset())
        self.assertEqual(allowed_ids(policy("python_check", ready=False)), frozenset())
        self.assertEqual(allowed_ids(policy("python_check", paused=True)), frozenset())
        self.assertEqual(allowed_ids(policy("session_learn")), {"session_learn"})
        self.assertEqual(allowed_ids({"ready":True,"paused":False,"allowed":{"python_check":1}}), frozenset())

    def test_live_rows_not_runtime_claims(self):
        rows = {r["id"]:r for r in capability_rows(policy("session_learn"))}
        self.assertEqual(rows["session_learn"]["policy_state"], "ALLOWED")
        self.assertEqual(rows["python_check"]["policy_state"], "DENIED")
        self.assertTrue(all(r["runtime_state"] == "NOT_CHECKED" for r in rows.values()))
        self.assertEqual(capability_rows(policy(paused=True))[0]["policy_state"], "PAUSED_OR_UNAVAILABLE")

    def test_model_context_excludes_denied_tools(self):
        offered = allowed_ids(policy("session_research"))
        self.assertIn("session_research:", instructions_for(offered))
        self.assertNotIn("session_learn:", instructions_for(offered))
        self.assertIn("None. Do not propose any action.", planner_context(set()))

    def test_local_routes_and_inventory(self):
        offered = allowed_ids(policy("session_research"))
        self.assertEqual(parse_proposal(local_answer("/research session", offered)), "session_research")
        self.assertIsNone(parse_proposal(local_answer("/learn session", offered)))
        self.assertIn("غير مسموحة", local_answer("/learn session", offered))
        self.assertIsNone(parse_proposal(local_answer("/tools", offered)))

    def test_proposal_restricted_to_offered_intersection(self):
        registry = Mock()
        broker = Proposals(registry)
        before = allowed_ids(policy("session_research", "session_learn"))
        after = allowed_ids(policy("session_research"))
        self.assertIsNone(broker.issue("NEXUS_ACTION: session_learn", "s", "r", before & after))
        self.assertIsNotNone(broker.issue("NEXUS_ACTION: session_research", "s", "r", before & after))
        registry.start.assert_not_called()


if __name__ == "__main__":
    unittest.main()
