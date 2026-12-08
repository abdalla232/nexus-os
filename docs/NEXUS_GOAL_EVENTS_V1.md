# Nexus Goal Events and Scheduler V1
2026-12-08. Based on Core Agent Integration candidate 546be6885addc4cc57d88de98f123d3a8f9d917f. Last owner-tested reference remains 69593ee (12/12); subsequent stacked candidates still need integrated device QA.

## Implemented
One-shot, owner-approved local health evidence capture linked to an OPEN goal's exact revision and next pending step. Triggers: AFTER_60S, AFTER_300S, NEXT_HEALTHY_SAMPLE. Requires a valid fresh Heartbeat at approval; execution waits for a newer valid sample, and healthy trigger requires READY Guardian, OK memory, job and turn ledger status. Codex need not be running. A timed task captures the latest valid sample newer than the approval baseline once the delay has elapsed; not an exact-time fresh probe. Timeout after 30 minutes measured with the existing process monotonic clock, checked when the bridge can tick. One armed task globally, at most 12 retained receipts. No periodic recurrence or remote calls.

Enable NEXUS_GOAL_EVENTS_ENABLED=1 alongside NEXUS_HEARTBEAT_ENABLED=1 and NEXUS_GOALS_ENABLED=1. Reuses the existing main bridge loop and nonblocking shared operation lock; when busy, defer until available. Checks current Guardian and resource admission and goal revision at tick and just before recording. A detected denial or changed/paused/deleted goal cancels the scheduled operation. This is sampled policy checking, not an instantaneous revocation event stream. Captured evidence is a local snapshot tied to the original revision, not proof of overall system health or goal success. Does not mark goal steps complete automatically. No arbitrary commands, Codex invocations, market trades, external MCP execution, background wake locks or new permissions.

Persistent bounded local file ~/nexus-builder/manager-data/goal-events-v1.json with owner-only regular-file validation, atomic replacement, fsync, fail-closed storage failure. Saves ARMED before dispatch and RUNNING before recording. Pending and running receipts are marked INTERRUPTED on next enabled bridge startup; never automatically replayed. Terminal receipts can be explicitly deleted. No encryption or tamper-proof audit; no new Recovery export support.

Authenticated GET /goals/events and POST /goals/events/arm, /goals/events/change. Explicit owner confirmation via existing local bearer trust model. Native collapsible scheduling section inside existing Goals panel with exact goal and trigger review, receipt display, cancellation and deletion. Existing /core events read includes scheduler receipts; no model-side schedule creation or mutation. No new standalone dashboard. Android suspension/kill and bridge downtime prevent scheduled processing.

## Actual evidence
Nine isolated Python tests ran successfully in Linux (0.024 s); the tested file blobs match the uploaded branch:
- tools/nexus_goal_events.py f87c0cce8ccdfcc81bd3f150ba624b8df73303cc
- tools/test_nexus_goal_events.py d5516fde8e3659a93084b7cf74514b8e07758cb9
Reproduce: python -m unittest discover -s tools -p 'test_nexus_goal_events.py'.
Coverage: timing, exactly-once local receipt, healthy condition, stale snapshot, shared lock, observed permission/revision change, expiry, restart/no replay, cancellation/deletion, write failure and invalid arming. Fake clock and fixture goal/heartbeat sources used; real bridge HTTP integration, full regression, Kotlin/Android compilation, device/power and Codex acceptance not yet performed.

## Next gate
Build matching integrated candidate and run all stacked tests. Start matching bridge with approved existing flags plus Heartbeat, Goals, Core reads and goal events. Create harmless goal, approve a one-minute local report, verify receipt, inspect via /core events, confirm goal remains unchanged. Test cancellation, stale data, paused Guardian and restart without replay. Verify previous GMGN/Shrine/paper and chat/skills/MCP flows. Next development should prioritize broader approved goal task execution and agent orchestration only after real integrated acceptance. No stable promotion.
