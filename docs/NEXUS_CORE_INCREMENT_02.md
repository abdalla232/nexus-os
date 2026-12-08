# Nexus Core Foundation — increment 2: request reconciliation
2026-12-08. Extends increment 1 in draft PR #42. No version promotion.

## Contract
Authenticated POST /chat/status, exact JSON {id, session}, canonical UUIDs, read-only. Returns status, scope=bridge_process, response_recoverable=false. No prompt, response, bearer, tool payload or other session identifiers. Active request matched by both UUIDs under ACTIVE_LOCK. STOPPING means cancellation requested, not confirmed. Last 32 terminal receipts held only in process memory; unknown after bridge restart or eviction. COMPLETED_ON_BRIDGE means bridge generated a completion event, not that Android received/persisted it or that a tool side effect is verified. No remote response recovery, replay, cancel or new permission from this endpoint.

Android adds a manual check in the unresolved-turn banner. Old bridges returning HTTP 404 remain supported with an explicit unsupported label. Known RUNNING/STOPPING snapshots disable acknowledgement until a subsequent check changes the status; unknown/unavailable outcomes remain explicitly uncertain. No background polling or automatic dispatch. Existing manual mission and job ledger paths unchanged.

## Verification
Five new unit test methods in tools/test_nexus_chat_v3.py: exact active/session matching and stopping, receipt semantics/restart loss, bounded retention, strict payload, authenticated route. Tests authored, not executed here. Source inspection only; no APK, Android build, full regression, or phone validation.

Run from repository on reference phone:
python -m unittest discover -s tools -p 'test_nexus_chat_v3.py'
python -m unittest discover -s tools -p 'test_nexus*.py'

Device gate: build both matching app and bridge candidate using existing project-scoped setup; test normal completion, interrupt/force-stop UI during harmless request, inspect status while running and after termination, verify no new chat auto-replay, confirm incorrect session returns UNKNOWN, old bridge reports unsupported, and restarting bridge yields UNKNOWN. Confirm reconnect, saved pairing, navigation and existing read-only market workflows remain intact. Do not interpret UNKNOWN as permission to repeat a side-effecting operation.

Next increment: testable durable local response checkpointing and recovery compatibility; remote ephemeral thread restoration remains unimplemented. No live trading or new tool authorization.
