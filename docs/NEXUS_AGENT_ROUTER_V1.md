# Nexus Agent Router V1
2026-12-08. Base: 06c94a53abc72cb6f827740d6c2e0a263764d44f (documentation-only after owner-tested 467028a9, 15/15).

## Implemented
Deterministic local dispatch integrated into existing authenticated chat handler, shared operation lock and turn ledger. Enable NEXUS_AGENT_ROUTER_ENABLED=1. Exact /core local status|events|goals|skills|runtime|mcp|workflows|performance routes work without invoking Codex, including local-only chat. Invalid local commands and disabled router do not fall through to the model. Existing /core and /core plan retain their model-assisted behavior and proposal approval policy.

An explicit owner command may run an installed, digest-pinned declarative text skill: /core local run ID SHA256 followed by newline and input. Read the actual digest with /core local runtime. Only existing Skill Runtime fixed operations are supported (no shell, network, arbitrary code, installation, or model-generated execution). Explicit submission authorizes this exact local operation; Guardian and resource gates, exact digest validation, cancellation checks, and existing lock remain. Text and result are part of ordinary chat history, so may be included in later Codex context; do not enter secrets. Input also constrained by existing chat validation (4000 trimmed characters), result limited to 6000 UTF-8 bytes with explicit limit response, no truncation. No automatic repeat or trading.

Performance snapshot aggregates last 32 admitted chat turns in process memory, split by LOCAL_CORE, LOCAL_OTHER, CODEX. Measures bridge processing time and median completed transport duration, excludes client network and UI. Does not estimate tokens, and successful transport is not proof of tool success. No prompts, payloads, identifiers, disk writes, new worker or new permissions. Reset on bridge restart. Accessible by local route and existing model-assisted Core performance action. Native chat tool shortcuts for fast status and performance.

## Evidence
Eight isolated Python unit tests ran successfully (0.002s, Linux) with mocked CoreRead and runtime callbacks. Verified exact uploaded Git blob hashes:
- tools/nexus_agent_router.py 58b77093678b99f6e1b8f9ec2a27204485c54488
- tools/test_nexus_agent_router.py 5210ea3be4e357048fb42395c0c5ebb8c7a82f41
Coverage: exact route, read dispatch, digest forwarding, malformed/denied requests, cancellation/revocation, changed registry, display bound, bounded median metrics. Actual bridge integration, full regression, Android build, on-device timing and battery acceptance pending.

## Acceptance
Separate candidate; enable previous flags plus NEXUS_AGENT_ROUTER_ENABLED=1. Compare /core local status versus /core status; verify local result without model call, including local-only mode. Query /core local runtime; run a reviewed installed text skill with exact ID/digest and simple owner input. Wrong digest must fail. Pause Guardian and verify denial. Query /core local performance after several local and Codex turns; compare measured timings without inferring actual token savings. Verify normal chat, market, workflows, attachment and existing skills/MCP flows.

V1 is a single-process route coordinator, not independent multiple model agents or general autonomous MCP calling. No new remote action authority or live trading. Keep draft until device QA.
