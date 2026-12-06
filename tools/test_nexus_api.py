import json
import os
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch
from nexus_api import ApiUnavailable, VERSION, child_env, launch_command, project_catalog, project_read, Session, run


class NexusApiTests(unittest.TestCase):
    def test_absolute_node_and_pin(self):
        with tempfile.TemporaryDirectory() as work:
            root = Path(work)
            node = root / "bin" / "node"
            node.parent.mkdir()
            node.write_text("")
            node.chmod(0o700)
            package = root / "package"
            (package / "dist").mkdir(parents=True)
            (package / "dist" / "cli.js").write_text("")
            (package / "package.json").write_text(json.dumps({"name": "api-anything", "version": VERSION}))
            self.assertEqual(launch_command(work, package), [str(node), str(package / "dist" / "cli.js"), "mcp", "--no-learn"])
            (package / "package.json").write_text(json.dumps({"name": "api-anything", "version": "other"}))
            with self.assertRaises(ApiUnavailable):
                launch_command(work, package)

    def test_environment_no_credentials(self):
        with patch.dict(os.environ, {"OPENAI_API_KEY": "secret", "API_ANYTHING_KEY": "secret"}):
            env = child_env("/termux", "/work")
            self.assertEqual(env["API_ANYTHING_LOCAL_ONLY"], "1")
            self.assertNotIn("OPENAI_API_KEY", env)
            self.assertNotIn("API_ANYTHING_KEY", env)
            self.assertEqual(env["API_ANYTHING_HOME"], "/work/api")

    def test_public_projection(self):
        value = {"ok": True, "tier": 1, "data": [{"title": "Public story", "url": "private", "headers": "secret"}]}
        result = project_read(value)
        self.assertEqual(result["sample_titles"], ["Public story"])
        self.assertNotIn("secret", json.dumps(result))
        self.assertNotIn("private", json.dumps(result))
        self.assertEqual(project_read({"ok": True, "tier": 1, "data": {"columns": ["title"], "rows": [["Story"]]}})["sample_titles"], ["Story"])
        for bad in ({"ok": False}, {"ok": True, "tier": 2, "data": value["data"]}, {"ok": True, "tier": 1, "data": []}):
            with self.assertRaises(ApiUnavailable):
                project_read(bad)

    def test_catalog_projection(self):
        self.assertEqual(project_catalog([{"name": "hacker-news", "secret": "x"}, {"name": "bad / name"}]),
                         {"site_count": 2, "sample_sites": ["hacker-news"]})

    def test_only_fixed_operations(self):
        with self.assertRaises(ApiUnavailable):
            run("login")
        with patch.object(Session, "request", return_value={"structuredContent": {"ok": True}}) as req:
            session = Session(None, 0)
            with self.assertRaises(ApiUnavailable):
                session.fixed_call("arbitrary")
            req.assert_not_called()
            session.fixed_call("api_anything_read")
            req.assert_called_once_with("tools/call", {"name": "call_operation",
                "arguments": {"site": "hacker-news", "op": "frontPage", "args": {}, "maxTier": 1}})

    def test_no_write_or_learning_tools(self):
        for forbidden in ("call_write_operation", "learn_site"):
            session = Session(None, 0)
            with patch.object(session, "send"), patch.object(session, "request",
                side_effect=[{"protocolVersion": "2024-11-05"}, {"tools": [{"name": n} for n in ("list_sites", "call_operation", forbidden)]}]):
                with self.assertRaises(ApiUnavailable):
                    session.initialize()


if __name__ == "__main__":
    unittest.main()
