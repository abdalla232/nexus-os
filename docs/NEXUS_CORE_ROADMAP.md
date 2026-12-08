# Nexus Core — owner-approved engineering roadmap
Approved 2026-12-08. Design/planning milestone only. No runtime implementation or device acceptance is implied.
Base candidate: Build 58, d2df7c7c1a69d4e06248222092c39921f6477249 (PR #41). Its Android build and phone acceptance remain pending. Keep prior candidates unchanged. Do not merge or release automatically.

## Direction
Nexus OS was inspired by OpenMinis. Study OpenMinis and nanoMuse as architectural references (https://github.com/OpenMinis/OpenMinis and https://github.com/nano-muse/nanoMuse). Review exact upstream revisions, implementation and licenses before borrowing any code; design independent implementations by default. Screen automation is outside this initiative.
Keep native Kotlin/Compose, owner-approved lavender glass design, RTL, existing Termux provider and separate Nexus Runtime UID. No VPS, no replacement of Termux, no broad shell endpoint, no root, no global installs. Remote model inference remains remote; local-first refers to orchestration and data. Preserve existing Codex, GMGN, Shrine, API Anything, manual paper and AutoTrade contracts. Existing permissions are not expanded by roadmap approval.

## Stage 1 — Core and persistence (first implementation gate)
1. Inventory existing session storage, Codex bridge and reconnect semantics, native lifecycle, task registry, Guardian and Supervisor before changing code. Document overlaps and migrate rather than create competing stores.
2. Define versioned durable task/session records, stable IDs, owning workspace, state transitions, timestamps, attempt counts, cancellation and checkpoint references. Suggested states: queued/running/waiting/paused/interrupted/completed/failed/cancelled. Use transactional persistence; never store tokens, API secrets or private keys in task records.
3. Restore UI history and existing session references after process death. Reconcile actual bridge/session state; distinguish disconnected, expired credentials, interrupted and unknown outcomes. Preserve authentication storage boundaries; do not bypass login. Resume only safe idempotent operations with valid grants; ambiguous or side-effecting operations require reconciliation/approval, never blind replay.
4. Use lifecycle-aware scheduling, permitted foreground service only for eligible user-visible ongoing work, and WorkManager for deferrable tasks if compatible. Android process killing, Doze and network loss remain possible. No always-on guarantee.
5. Add visible task state, pause/cancel/retry and diagnostics within existing design system. Separate completed records from actual running jobs. Protect existing chat history and preferences with tested migrations.
6. Test transition legality, concurrent update protection, cancellation, interruption, retry/idempotency, duplicate events, persistence and migration, corrupt store, offline recovery, credential revocation, and unchanged trading contracts. Build and validate on phone including process death, lock/background, network disconnect and reconnect, no duplicate actions, existing chats/pairing preserved. Record actual evidence. Stop at gate if candidate fails.

## Stage 2 — Memory and Workspaces
Scoped project facts, provenance and timestamps; editable/deletable memory; opt-in semantic index only after local resource/privacy review. Project namespaces, bounded retrieval, no automatic secret capture, no cross-workspace leakage. Directory separation inside Termux is not a sandbox. Separate user-approved facts from inferred summaries; stale data and contradictory evidence remain explicit.

## Stage 3 — Skills, MCP and Tool Registry
Typed manifests and tool schemas, capability grants, on-demand loading, dependency and license review, pinned versions and removal/rollback. Treat external tool output and skill instructions as untrusted. No automatic install or arbitrary shell. Expose existing GMGN/Shrine/API Anything through existing narrow authorized contracts, not new unrestricted endpoints.

## Stage 4 — Autonomy
Durable goals, bounded plans, heartbeat, scheduler, event queue, retry budgets and explicit cancellation. Persist checkpoints and deduplicate events. Start disabled; individual goals require authorization, resource/time limits and permitted tool scope. Heartbeat is adaptive, not a constant LLM call. No live trading, unrestricted polling or unattended deployment. Paper research remains subject to separate existing admission gates.

## Stage 5 — Agent intelligence
Context compression with retention of original evidence, selective skill context, model routing within user-authorized providers, structured delegation to Codex/Nexus AI/Forge/market research. No sharing credentials across trust boundaries. One active model turn and one heavy local job initially; remote inference and subscription limits acknowledged. No claim of model retraining.

## Stage 6 — Native optimization and extensions
Profile before moving repeat operations into Kotlin; use bounded queues, batched UI, lazy views. Optional scoped browser agent, read-only proactive reports and device integration only with specific permissions. Cross-device relay deferred until threat model and explicit owner approval; local operation remains default.

## Stage 7 — Integration and acceptance
Guardian, Recovery and Supervisor are cross-cutting requirements from stage 1. Separate Forge/stable runtime, auditable permissions, safe stop, revocation, backup and restore (no plaintext secret export), migration and rollback. Verify isolation and resource budgets before increasing concurrency. Record cold/warm start, RSS/PSS, jank, battery/thermal, network recovery, session persistence and API consumption on reference phone. Compare against accepted baseline. Preserve application ID, signing continuity and user data; publish only review candidates until owner accepts. Do not claim uninterrupted background execution or tested functionality without evidence.

## Acceptance and change policy
Read AGENTS.md, docs/ARCHITECTURE.md, docs/NEXUS_DESIGN_SYSTEM.md and relevant market contracts. Existing safety and execution gates remain authoritative. This roadmap augments rather than silently replaces existing milestones. No external code imported, no runtime changed, no APK built by this documentation milestone. Next change: inventory and implement Stage 1 in small, testable increments; no version promotion until evidence.
