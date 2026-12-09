# Nexus Mission Engine V1

Missions are separate, owner-created local records. The existing NEXUS_GOALS_ENABLED=1 setting enables the registry and Goals panel. The registry permits up to eight missions, each with one to four distinct fixed diagnostic or paper-session research steps. No arbitrary commands, model calls, trading, background worker, automatic goal completion, or automatic progression.

Each step requires an explicit approval and existing Guardian admission. Before dispatch, a private, bounded JSON checkpoint records UNCONFIRMED. The exact returned job ID is bound to the step as AWAITING_RECEIPT. An owner-requested reconciliation reads the existing job ledger; only a semantically successful completed receipt advances the mission. Missing, interrupted, failed or partial results block progression. Completed steps remain recorded on restart. Unconfirmed dispatch is never retried, including after a crash. V1 does not repair or retry blocked steps; inspect Jobs and, if appropriate, create a new mission containing only remaining confirmed-needed work. Deleting a mission does not cancel or delete jobs.

The registry is owner-private, not encrypted. It is not included in Core Recovery V2 snapshots. Job ledger retention remains unchanged. A missing receipt is not evidence of success. Existing execution permissions and resource checks remain unchanged.

Eight regression tests were added; they have not been executed in this session. Full Android compilation, bridge integration and device acceptance are pending. The owner reported Core V3 working, but the stacked Orchestrator V2 increment is not yet device-validated.

Acceptance: in Goals, open Mission Engine; create a Python/workspace check mission; approve first step, check Jobs, reconcile, restart only after the job is terminal, and confirm the completed step remains completed. Approve the remaining step separately. Verify denied permissions and uncertain dispatches do not cause replay. Do not induce storage failure on the live device. Keep the candidate draft until verified.
