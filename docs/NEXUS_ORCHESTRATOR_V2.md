# Nexus Agent Orchestrator V2

Base: 1310307150ea9523b6d7e4c1371414c404c0aaa7 (Core V3, owner reported working; no detailed test transcript).

An explicit `/core plan orchestrate <task>` uses the existing Codex Core planning turn, Guardian and local batch reader. Before model turn submission, collect status, goal summaries and recent bounded workflow receipts. This consumes three of the existing five reads. The snapshot is reference data sent to Codex, not authority. If collection fails or readiness is not established (Guardian ready/unpaused, known OK resource admission, no active managed jobs, goals enabled, valid ledgers), suppress the executable proposal. Check the existing Core read permission again before issuing a proposal. Existing approved plan constraints, one-use approval, per-step checks and job ledger remain. The model may explain a blocker but cannot bypass the proposal gate. No new worker, arbitrary command execution, autonomous goal completion, market action, additional permission or independent agents.

The existing Core tools menu exposes the new command; the Goals screen uses it to prefill a goal-specific planning draft. No automatic submission or dispatch. Ordinary /core plan and local routes remain unchanged.

Seven Python regression tests added using actual CoreRead and Batch Coordinator with fixture sources: explicit intent, shared budget, failed source, unhealthy states, ledger failure, permission revocation/cancellation, deadline. These tests have not been executed in this session. Full bridge integration, Android build and device validation are pending.

Acceptance: test `/core plan orchestrate Check Python and Termux tools`, verify preflight trace, proposal and explicit approval, then inspect workflow receipts. Verify denied permissions and unhealthy or unavailable evidence prevent proposal creation; use non-destructive test conditions. Test ordinary Core plan and previous features. Keep draft until validated. The earlier Core V3 owner report is not an independent full regression result.
