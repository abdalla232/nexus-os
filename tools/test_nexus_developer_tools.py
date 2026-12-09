import json
import tempfile
import types
import unittest
from pathlib import Path
from unittest.mock import Mock, patch

from nexus_capabilities import CATALOG, DEVELOPER_TOOLS
from nexus_developer_tools import syntax_check, build_check, regression_check, TEST_MODULES, run
from nexus_guardian import Guardian, SHRINE_RULE
from nexus_plan import result_summary


class DeveloperToolsTests(unittest.TestCase):
    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.root = Path(directory.name)
        (self.root / "tools" / "nexus_market").mkdir(parents=True)

    def test_syntax_does_not_execute(self):
        (self.root / "tools" / "ok.py").write_text("raise RuntimeError('never execute')\n")
        (self.root / "tools" / "nexus_market" / "bad.py").write_text("if True\n")
        result = syntax_check(self.root)
        self.assertTrue(result["complete"])
        self.assertEqual(result["files"], 2)
        self.assertEqual(result["syntax_errors"], 1)
        self.assertEqual(result["issues"][0]["file"], "tools/nexus_market/bad.py")

    def test_symlink_is_not_read(self):
        target = self.root / "other.py"
        target.write_text("invalid !")
        (self.root / "tools" / "link.py").symlink_to(target)
        result = syntax_check(self.root)
        self.assertFalse(result["complete"])
        self.assertEqual(result["files"], 0)

    def test_size_limit(self):
        (self.root / "tools" / "large.py").write_text("# too large")
        with patch("nexus_developer_tools.MAX_FILE", 4):
            result = syntax_check(self.root)
        self.assertFalse(result["complete"])
        self.assertEqual(result["files"], 0)

    def test_build_paths_only(self):
        prefix, builder = self.root / "prefix", self.root / "builder"
        self.assertFalse(build_check(prefix, builder)["ready"])
        for path in (prefix / "lib/jvm/java-17-openjdk/bin/java",
                     builder / "tools/gradle-8.9/bin/gradle",
                     builder / "android-sdk/platforms/android-35/android.jar",
                     prefix / "bin/aapt2", prefix / "bin/apksigner"):
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text("not a real executable")
            path.chmod(0o700)
        result = build_check(prefix, builder)
        self.assertTrue(result["ready"])
        self.assertFalse(result["build_executed"])

    def test_fixed_regression_modules(self):
        class Fixture(unittest.TestCase):
            def test_ok(self):
                self.assertTrue(True)
        module = types.ModuleType("fixture")
        module.Fixture = Fixture
        with patch("nexus_developer_tools.importlib.import_module", return_value=module) as importer:
            result = regression_check()
        self.assertEqual(result["tests_run"], 3)
        self.assertTrue(result["passed"])
        self.assertEqual([call.args[0] for call in importer.call_args_list], list(TEST_MODULES))

    def test_failed_regression(self):
        class Fixture(unittest.TestCase):
            def test_failure(self):
                self.fail("fixture")
        module = types.ModuleType("fixture")
        module.Fixture = Fixture
        with patch("nexus_developer_tools.importlib.import_module", return_value=module):
            result = regression_check()
        self.assertFalse(result["passed"])
        self.assertEqual(result["failures"], 3)

    def test_incomplete_is_not_success(self):
        for name, result in (
            ("project_syntax_check", {"complete": False, "files": 1, "syntax_errors": 0}),
            ("project_regression_check", {"passed": True, "tests_run": 0}),
            ("build_environment_check", {"ready": True, "checks": {}, "build_executed": False}),
        ):
            self.assertEqual(result_summary(name, "COMPLETED", json.dumps(result))["status"], "PARTIAL")

    def test_successful_syntax_summary(self):
        result = {"complete": True, "files": 1, "syntax_errors": 0}
        self.assertEqual(result_summary("project_syntax_check", "COMPLETED", json.dumps(result))["status"], "COMPLETED")

    def test_unknown_task_denied(self):
        with self.assertRaises(ValueError):
            run("arbitrary_shell", self.root, self.root)

    def test_legacy_policy_preserved(self):
        old = {name: False for name in set(CATALOG) - DEVELOPER_TOOLS}
        old["python_check"] = True
        old[SHRINE_RULE] = True
        (self.root / "guardian.json").write_text(json.dumps({"paused": True, "allowed": old, "audit": []}))
        guard = Guardian(Mock())
        guard.attach(self.root)
        result = guard.snapshot()
        self.assertTrue(result["paused"])
        for key, value in old.items():
            self.assertEqual(result["allowed"][key], value)
        self.assertTrue(all(result["allowed"][name] is False for name in DEVELOPER_TOOLS))


if __name__ == "__main__":
    unittest.main()
