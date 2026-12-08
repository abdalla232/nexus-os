# Nexus Guardian V2 — scoped Core chat policy
2026-12-08. Base faa8723149c16bf5959702b2468b9eb12c60948c. Last owner-tested functional reference 467028a9 (15/15).

Three independent restrictions: core_model_read for /core and /core plan model-assisted reads, local_core_read for /core local reads, local_skill_run for exact owner-submitted installed digest-pinned text-skill commands. Existing feature flags, global Guardian readiness/pause, resource admission and skill-runtime authorization remain required. Rules default true when the separate policy is absent to preserve existing behavior, never bypass existing gates. Denied requests return locally rather than sending to Codex. Model-assisted Core reads recheck eligibility during tools.

Authenticated GET/POST /guardian/agent-policy. Update requires explicit approval, exact expected revision and idle shared operation lock. Clears pending diagnostic approvals after successful policy changes; does not cancel already admitted work. Existing diagnostic, market, paper trading, scheduler, Skills-panel and MCP gateway permissions remain unchanged. No general shell, network or remote action authority. Guardian V2 screen displays point-in-time eligibility and denial reasons; refresh after state changes.

Separate owner-private agent-policy-v1.json avoids changing the legacy guardian.json schema. Atomic replacement, revision checks, bounded last-change metadata, refusal on malformed/unreadable/symlink/nonprivate storage and fail-closed in-process on write failure. No automatic repair. Old bridge builds do not enforce this new policy; rollback therefore removes these additional restrictions, not existing Guardian rules.

Seven isolated Python tests actually passed in Linux (0.010 s). Exact tested source and test Git blobs verified:
- tools/nexus_agent_policy.py 0e91b1ec8d555db0286308691244cc48e3272654
- tools/test_nexus_agent_policy.py 44e34b49efee588582c746a01410d1d9b400205b
Reproduce: python -m unittest discover -s tools -p 'test_nexus_agent_policy.py'.
Tests cover default compatibility, persistence and independent permissions, explicit approval and stale revisions, existing gates, corrupted storage, symlink/mode checks and write failure. HTTP/Android integration, full regression and actual device validation remain pending.

Next: build combined Router, Batch, Context, Forge and Guardian candidate. Enable NEXUS_AGENT_ROUTER_ENABLED=1 and NEXUS_CONTEXT_OPTIMIZATION_ENABLED=1 alongside existing flags. Test each switch, local denial/no model submission, unrelated functionality, persistence after restart and prior accepted workflows. Keep draft until owner acceptance.
