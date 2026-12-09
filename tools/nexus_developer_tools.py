"""Bounded developer diagnostics for the current trusted Nexus checkout."""
import ast
import importlib
import io
import os
import stat
import unittest
from pathlib import Path

MAX_FILES = 256
MAX_FILE = 512 * 1024
MAX_TOTAL = 16 * 1024 * 1024
TEST_MODULES = (
    "test_nexus_workflow_builder",
    "test_nexus_orchestrator",
    "test_nexus_missions",
)
BUILD_KEYS = ("java17", "gradle89", "sdk35", "aapt2", "apksigner")


def syntax_check(root):
    root = Path(root)
    files = 0
    size = 0
    errors = 0
    issues = []
    complete = True
    for directory in (root / "tools", root / "tools" / "nexus_market"):
        if directory.is_symlink() or not directory.is_dir():
            complete = False
            continue
        try:
            # Enumerate at most MAX_FILES + 1 matching entries.
            entries = []
            with os.scandir(directory) as scan:
                for entry in scan:
                    if not entry.name.endswith(".py"):
                        continue
                    entries.append(entry.name)
                    if len(entries) + files > MAX_FILES:
                        break
            if len(entries) + files > MAX_FILES:
                complete = False
                break
        except OSError:
            complete = False
            continue
        for name in sorted(entries):
            path = directory / name
            relative = str(path.relative_to(root))
            try:
                fd = os.open(path, os.O_RDONLY | os.O_NOFOLLOW | os.O_NONBLOCK)
                with os.fdopen(fd, "rb") as stream:
                    info = os.fstat(stream.fileno())
                    if not stat.S_ISREG(info.st_mode) or info.st_size > MAX_FILE or size + info.st_size > MAX_TOTAL:
                        raise ValueError("file limit")
                    raw = stream.read(min(MAX_FILE, MAX_TOTAL-size) + 1)
                if len(raw) > MAX_FILE or size + len(raw) > MAX_TOTAL:
                    raise ValueError("byte limit")
                size += len(raw)
                files += 1
                ast.parse(raw, filename=relative)
            except SyntaxError as exc:
                errors += 1
                if len(issues) < 8:
                    issues.append({"file":relative[:180], "line":exc.lineno or 0, "kind":"SYNTAX"})
            except (OSError, ValueError, RecursionError):
                complete = False
                if len(issues) < 8:
                    issues.append({"file":relative[:180], "line":0, "kind":"UNREADABLE_OR_LIMIT"})
    return {"files":files, "bytes":size, "syntax_errors":errors,
            "complete":complete and files > 0, "issues":issues}


def regression_check():
    loader = unittest.TestLoader()
    suite = unittest.TestSuite()
    for name in TEST_MODULES:
        suite.addTests(loader.loadTestsFromModule(importlib.import_module(name)))
    result = unittest.TextTestRunner(stream=io.StringIO(), verbosity=0).run(suite)
    return {"tests_run":result.testsRun, "failures":len(result.failures),
            "errors":len(result.errors), "skipped":len(result.skipped),
            "expected_failures":len(result.expectedFailures),
            "passed":result.testsRun > 0 and result.wasSuccessful() and not result.skipped and not result.expectedFailures,
            "modules":list(TEST_MODULES)}


def build_check(prefix, builder):
    prefix, builder = Path(prefix), Path(builder)
    def executable(path):
        return path.is_file() and os.access(path, os.X_OK)
    checks = {
        "java17":executable(prefix / "lib/jvm/java-17-openjdk/bin/java"),
        "gradle89":executable(builder / "tools/gradle-8.9/bin/gradle"),
        "sdk35":(builder / "android-sdk/platforms/android-35/android.jar").is_file(),
        "aapt2":executable(prefix / "bin/aapt2"),
        "apksigner":executable(prefix / "bin/apksigner"),
    }
    return {"ready":all(checks.values()),"checks":checks,"build_executed":False}


def run(name, root, prefix, builder=None):
    if name == "project_syntax_check":
        return syntax_check(root)
    if name == "project_regression_check":
        return regression_check()
    if name == "build_environment_check" and builder is not None:
        return build_check(prefix,builder)
    raise ValueError("unknown developer tool")
