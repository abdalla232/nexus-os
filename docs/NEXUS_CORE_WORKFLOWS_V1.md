# Nexus Core Workflows V1
Date: 2026-12-08. Base: Goal Events candidate 4678bcc2d2ea1ddb2b61b8e9ac1119834d420013. Last owner-tested integrated reference remains 69593ee (12/12 checklist).

## Implemented
Opt-in existing NEXUS_CHAT_CORE_READS=1, Codex mode and explicit current owner /core plan <request>. The dedicated Core thread still exposes only nexus_core_read. Workflow requests may propose a single fixed diagnostic or ordered two-to-three-step plan via the existing proposal broker. Eligible IDs are intersection of Guardian policy and python_check, tools_check, workspace_check, session_research. The workspace check uses a disposable file; session research reviews completed local paper evidence without trading. No external MCP calls, arbitrary commands, network operations, session learning writes, adaptive proposals or automatic goal completion in this mode. Ordinary /core remains read-only with no executable proposal. Existing market and attachment paths are unchanged.

Existing single-use proposal approval remains required before dispatch, scoped to request and session, expires after five minutes, with revalidation by Guardian and existing plan executor. Existing checkpoints and job ledger track steps; stop on failure, partial result, denial or cancellation. No new worker, no scheduled model calls, no automatic retry. The workflow read action exposes at most 12 recent local job receipts, including step statuses and semantic plan state; it excludes raw logs and result bodies. A receipt is not independent evidence of goal success.

Existing Codex tools dialog has workflow command shortcut. Open Goals can prepare an editable /core plan draft with the exact goal ID; user sends and approves explicitly. Goal context informs proposal planning but jobs are not durably bound to goal IDs and goal progress is not changed automatically. No multi-agent orchestration or general autonomous tool execution yet.

## Actual evidence
Six isolated Python tests executed successfully on Linux; exact uploaded source/test Git blobs match:
- tools/nexus_core_workflow.py 2af487a8dfdda294ce4afc75f41a491684239796
- tools/test_nexus_core_workflow.py 6564069d35dfa491217750be9646676d928863a8
Reproduce: python -m unittest discover -s tools -p 'test_nexus_core_workflow.py'.
Coverage: explicit intent, allowlist intersection, receipt bound, exclusion of raw logs and external plans, semantic partial status. Full integrated bridge, Codex app-server, Android build, device QA, and full regression suite not executed. Draft only.

## Next acceptance gate
Build matching integrated candidate and bridge before additional layers. Enable existing Heartbeat, Goals, Core reads and goal events flags. Send /core plan check Python and tools; confirm proposed action/steps, approve, inspect Jobs, then ask /core show recent workflows. Verify ordinary /core cannot propose, denied tools cannot dispatch, no arbitrary command, and goal draft leaves progress unchanged. Verify previous market, chat, attachments, skills and MCP functionality.
