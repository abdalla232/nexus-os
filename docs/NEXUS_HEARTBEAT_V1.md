# Nexus Heartbeat Engine V1
2026-12-08. Base a6c7c5280f858eec617793c3554007f3be9fb4e1, documentation-only acceptance of owner-tested candidate 69593ee85b04768d54119b9d6c7c7cd26f1ec650 (12/12 checklist).

## Implemented
Opt-in via NEXUS_HEARTBEAT_ENABLED=1 when starting the matching Termux bridge. Reuses existing bridge main loop and Supervisor telemetry, with no additional worker thread, model calls, remote network probes, scheduled trading, process launches or automatic retries. Initial sample after bridge starts, then nominal 60-second monotonic cadence; late ticks are not replayed. Samples Guardian ready/paused/unavailable, memory admission, local Codex child state, job ledger and turn ledger health. NOT_STARTED can be normal; RUNNING is not evidence of cloud connectivity. Memory UNKNOWN is not a pass. GMGN/Shrine remote availability is not measured by this version. Observation only; no changes to authority or admission policies.

Persistent bounded journal at ~/nexus-builder/manager-data/heartbeat-v1.json, max 48 recent events; atomic replacement, fsync, size validation and nonregular/symlink refusal at read. Records start, graceful stop, prior stop unconfirmed, sampling gaps over 120 seconds, sampling failure/recovery and observed state changes. No prompts, secrets, trade records or tool outputs. Storage failure disables heartbeat, not existing bridge features. Last sample older than 120 seconds is marked stale using in-process monotonic age; restart never displays prior sample as current. A normal stop records STOPPED; crash/Android kill may leave a running marker, detected on next enabled start. Not proof of a crash cause. No restart of Codex or interrupted actions. No guaranteed sampling while Android suspends or kills Termux; no wake lock or new Android permissions. File is app-workspace-local but not a UID sandbox or tamper-proof audit.

Authenticated GET /heartbeat; native Heartbeat launcher tile and Supervisor shortcut; status, sample age/time, bounded event history and manual refresh. Screen observes local endpoint every 15 seconds while composed; this does not trigger a new sample. No OS notification or scheduler yet.

## Evidence
Seven isolated Python tests actually ran successfully (0.062 s, Linux container), verified exact Git blob hashes:
- tools/nexus_heartbeat.py 3f887fb3d4c3d7ee3f9c494e7debfc621a810ddd
- tools/test_nexus_heartbeat.py ec7e834de2d2b7a87a1679340264ff7d92b505ce
Reproduce: python -m unittest discover -s tools -p 'test_nexus_heartbeat.py'.
Tests cover fake clock cadence/staleness, gaps, transitions and bounded retention, restart/clean stop, sample failure/recovery, corrupt storage, write failure, status projection. Full checkout failed DNS; actual bridge endpoint, Android compilation, resource/power measurements, full regressions and phone acceptance pending.

## Phone gate
Build separate candidate, verify signer, stop idle old bridge and launch matching checkout with approved existing flags plus NEXUS_HEARTBEAT_ENABLED=1. Open Heartbeat, observe two consecutive samples and increasing/resetting age, pause/resume Guardian and verify next sampled state (do not resume active trading), check expected Codex local state, graceful bridge restart, event retention. Check existing chat, skills, MCP, market and paper features unchanged. Verify disabling flag prevents observation. No forced process kill necessary; unclean restart covered in isolated tests. Next increment: durable owner-managed goals and explicit scheduling/admission policies. No stable promotion.
