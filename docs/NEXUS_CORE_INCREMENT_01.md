# Nexus Core Foundation — increment 1: streamed chat interruption journal
2026-12-08. Candidate based on Build 58 (#41); no version bump or APK release.

## Inventory
- NexusChat.kt already persists 8 chats / 12 completed turns in nexus_chat_v3 preferences; in-flight state was process-local.
- NexusConnectionService.kt owns a process-level state and opt-in foreground reconnect; START_NOT_STICKY does not guarantee survival of process death.
- PairingVault handles existing encrypted saved pairing separately.
- nexus_chat_v3.py uses an ephemeral Codex thread and a single active request; it reconstructs context from client history, not a durable resumable remote turn API.
- nexus_jobs.py already has a persistent bounded job ledger, restart interruption handling, cancellation and fail-closed writes; tools/test_nexus_job_ledger.py covers its basic recovery. Do not duplicate it.
- tools/nexus_core.py is a fixed market-research workflow, not a generic orchestration core.
- RecoveryData.kt has an older backup format requiring exact user/assistant fields, while current chat serialization also includes tools/chart; backup compatibility is a separate open issue, not changed here.

## Implemented
For ordinary streamed chat only, save the request UUID and owning session UUID in versioned pending_chat_turn_v1, alongside existing history and selection, before network dispatch. No new prompt or secret in marker. Commit on IO dispatcher. Failed preflight blocks dispatch. On a confirmed done event commit completed history and clear marker in the same preference edit; failed commit restores conservative in-memory marker/prior history on a best-effort basis. Cold start with a marker displays a bilingual warning and blocks new chat sends until explicit acknowledgement; it does not resume/replay, confirm remote outcome, or cancel remote work. Explicit stop/error also retains the marker conservatively. Existing manual mission acknowledgement calls and permission rules remain unchanged.

## Phone acceptance (not executed yet)
1. Build Android candidate and run full existing Python regression suite. Verify app ID, signing and existing data upgrade from the installed candidate.
2. Use a harmless chat request; verify normal completion saves exactly one turn and next request works, with no warning after process recreation.
3. Start a harmless longer streamed request; force-stop Android app mid-turn, reopen, reconnect. Verify warning, previous completed turns and saved pairing remain available; no duplicate network request. New send must be blocked before explicit acknowledgement.
4. Repeat with disconnect midstream and explicit stop. Check bridge/job status before acknowledging; acknowledgement must not send or stop anything. Verify next deliberately issued harmless request works.
5. Exercise navigation, other saved chats, manual Shrine/market mission acknowledgements and cancellation, existing history limits, RTL/light/dark display. Check warning remains visible above scrolled history.
6. Simulate storage failure in a disposable debug environment: preflight fails without network dispatch, completion persistence failure retains warning, failed acknowledgement cannot unblock new sends. Inspect persisted history and marker; do not corrupt owner data.
7. Verify no raw token/prompt added to marker and no changes to trading/Guardian authorization. Record commit latency, UI responsiveness and memory before/after on reference phone.

## Known limits
Not a durable remote session resume, not a complete task engine, not guaranteed background uptime. Partial replies/prompts are not newly persisted by this increment; completed history keeps existing retention. Marker covers ordinary streamed chat, not manual market/shrine side flows or other jobs. Acknowledgement is an explicit user decision, not a reconciliation protocol. SharedPreferences durability depends on Android and storage; failure paths require device/instrumented testing. Source anchors and ordering reviewed through GitHub, no Android build, automated regression or phone tests run here. Next: reconcile actual bridge state and add testable journal abstraction/acceptance tests before promotion; later address backup compatibility and broader task coordination.
