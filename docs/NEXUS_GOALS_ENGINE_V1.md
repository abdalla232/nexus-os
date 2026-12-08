# Nexus Goals Engine V1
Date: 2026-12-08. Base: Heartbeat candidate 63c92b7570d4a640ea2a27b8e2086c2bf01560a3, which descends from owner-accepted integrated candidate 69593ee85b04768d54119b9d6c7c7cd26f1ec650 (12/12 checklist). Heartbeat has not yet received integrated phone acceptance.

## Scope
Opt-in NEXUS_GOALS_ENABLED=1 when starting the matching Termux bridge. Owner-managed durable goal registry with title, objective/success criteria, 1–8 ordered steps, explicit evidence for each completed step, revision and timestamps. Up to 12 goals subject also to a 128 KiB UTF-8 registry cap. States OPEN, PAUSED, COMPLETE; completion requires all steps owner-marked done. Only next pending step may be completed. Reopen last completed step (clears its evidence), pause/resume or delete with confirmation. Revision checks reject stale changes; no automatic mutation retries. Completion evidence is owner-reported, not independently verified.

Storage: ~/nexus-builder/manager-data/goals-v1.json, owner-only regular file, atomic replacement and file fsync, strict schema/bounds, refusal of symlink/corrupt storage, fail closed on write errors until restart. Local unencrypted data; do not store secrets. Not an independent UID sandbox or tamper-proof audit. Not yet included in Recovery export. No goal data is sent to a model unless owner explicitly appends the goal to a draft and sends it.

Authenticated GET /goals and POST /goals/create, /goals/change require matching schema and explicit approved=true for mutations. The same trusted-local bearer authorization as existing bridge; UI confirmation, not a separate authentication factor. Bookkeeping remains available while Guardian is paused because it does not dispatch tasks or change execution permissions. Separate registry lock; no jobs, automatic planning, external tools, model calls, network calls, trades, process launch, scheduling or automatic task replay. Resume means change goal state and continue manually from next step, not restart a previous agent action.

Native Goals launcher and shortcut from Heartbeat. Bilingual create/review, progress bar, evidence, pause/resume/reopen/delete, explicit context handoff to ordinary Codex draft, existing 4000-character limit and chat safety gates. Large goals may not fit in draft. No automatic model-side goal updates.

## Evidence
Seven isolated Python tests executed successfully in Linux (0.044 s); both tested files matched exact Git blob hashes:
- tools/nexus_goals.py 2e30668dbd56c7fa840c2233cb5995f72b837eed
- tools/test_nexus_goals.py 44d2619cdfd1cf87e31687e3f1d89541682ae28f
Reproduce: python -m unittest discover -s tools -p 'test_nexus_goals.py'.
Coverage: ordered completion and persistence, pause/resume and stale revisions, reopen/delete, validation, capacity, corrupt/symlink refusal, failed replacement. HTTP integration, full regression, Android compilation, device tests and security review have not been run. No stable promotion.

## Acceptance
Build separate candidate using existing QA script and verify signer. Start matching bridge with approved existing flags plus NEXUS_HEARTBEAT_ENABLED=1 and NEXUS_GOALS_ENABLED=1. Create a harmless project goal; verify review, evidence-required ordered progress, pause/resume, reopening last step, registry persistence after graceful restart, manual context handoff without automatic send and confirmed deletion. Verify disabled flag and existing chat, skill, MCP, market and paper flows. Next: bounded Event Engine that observes local transitions; scheduling and goal execution require separate design, approval and verified admission gates.
