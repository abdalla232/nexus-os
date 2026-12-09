"""Trusted built-in capability descriptors. No external plugin discovery or executable input."""

def tool(identifier, ar, en, scope, description, needs, timeout=10, *, default=False):
    return {"id": identifier, "ar": ar, "en": en, "scope": scope,
            "description": description, "requires": needs, "timeout_seconds": timeout,
            "approval": "single_use_owner", "default_allowed": default}


CATALOG = {
    "python_check": tool("python_check", "اختبار Python", "Python self-test", "read-only",
                         "Python version, architecture and JSON roundtrip", "Termux Python", default=True),
    "tools_check": tool("tools_check", "فحص الأدوات", "Tool availability", "read-only",
                        "Check presence of nine existing Termux executables, not their versions", "Termux PREFIX", default=True),
    "workspace_check": tool("workspace_check", "اختبار مساحة عمل مؤقتة", "Temporary workspace test", "temporary-write",
                            "Read and write only a disposable file", "Writable temporary directory", default=True),
    "api_anything_check": tool("api_anything_check", "اختبار MCP وفهرس API Anything", "API Anything MCP catalog test",
                               "local-read-only", "Start pinned MCP and list local catalog", "Project-local API Anything and Node"),
    "api_anything_read": tool("api_anything_read", "اختبار قراءة HTTP عامة", "API Anything public HTTP test",
                              "public-network-read (Hacker News front page)", "Read fixed public Hacker News front page only; no arbitrary URLs or login",
                              "Project-local API Anything, Node, network and 60-second cooldown"),
    "session_research": tool("session_research", "بحث ومراجعة آخر جلسة ورقية", "Review latest paper session",
                             "local-read-only (paper ledger; bounded replay)", "Review completed paper session and compare fixed strategies on local evidence",
                             "Completed local paper session, sufficient coverage for replay", 25),
    "session_learn": tool("session_learn", "التعلم من جلسات التداول الورقي", "Learn from paper sessions",
                          "local-read and research-memory-write (no trading changes)",
                          "Review completed session, store aggregate evidence, retrieve compatible history and propose a research test; no policy changes",
                          "Completed local paper session and writable separate knowledge database", 25),
    "project_syntax_check": tool("project_syntax_check", "فحص صياغة كود المشروع", "Project Python syntax check",
                               "local-read-only", "Parse bounded Python source in the current Nexus checkout; no execution",
                               "Current Nexus tools source", 10),
    "project_regression_check": tool("project_regression_check", "اختبارات المشروع المحددة", "Project regression checks",
                                   "local fixture tests", "Run fixed workflow, orchestrator and mission regression tests; no live data",
                                   "Current trusted Nexus checkout", 25),
    "build_environment_check": tool("build_environment_check", "فحص بيئة بناء Android", "Android build environment check",
                                   "local-read-only", "Check existing Java 17, Gradle 8.9, SDK 35, AAPT2 and apksigner paths; no build",
                                   "Owner's Nexus builder and Termux toolchain", 10),
}

DEVELOPER_TOOLS = frozenset({"project_syntax_check","project_regression_check","build_environment_check"})


def allowed_ids(policy):
    """Permission eligibility only, not a runtime availability guarantee."""
    if policy.get("ready") is not True or policy.get("paused") is not False:
        return frozenset()
    allowed = policy.get("allowed", {})
    return frozenset(name for name in CATALOG if allowed.get(name) is True)


def capability_rows(policy):
    eligible = allowed_ids(policy)
    return [dict(row, policy_state="ALLOWED" if name in eligible else
                 "PAUSED_OR_UNAVAILABLE" if policy.get("ready") is not True or policy.get("paused") is not False
                 else "DENIED", runtime_state="NOT_CHECKED")
            for name, row in CATALOG.items()]


def planner_context(offered):
    lines = ["Currently permission-eligible built-in actions (runtime prerequisites are not checked):"]
    for name in CATALOG:
        if name in offered:
            row = CATALOG[name]
            lines.append(f"- {name}: {row['description']}. Scope: {row['scope']}. Requires: {row['requires']}.")
    if len(lines) == 1:
        lines.append("None. Do not propose any action.")
    return "\n".join(lines)
