# Nexus Core Batch Coordinator V1
2026-12-08. Base 2580c0d0ac1e7fbfef439bd57350fd70477952c8 (Agent Router V1). Latest owner-tested functional reference remains 467028a9 (15/15).

## Implemented
Existing explicitly requested /core and /core plan Codex turns expose nexus_core_batch in addition to nexus_core_read. The model may request two or three distinct local evidence sources (status, events, goals, skills, runtime, mcp, workflows, performance) in one dynamic tool call. Sequential local reads reuse the existing CoreRead implementation, Guardian/resource permission checks, cancellation and deadline, shared five-read budget and 32,000 UTF-8 byte result envelope. A coordinator also bounds tool request attempts to five. Invalid/duplicate batches are rejected before reading. Permission denial during collection prevents returning collected evidence. Individual result status and all_succeeded distinguish partial results from complete evidence; transport success alone is not evidence that every source succeeded. Oversized aggregate fails explicitly.

No new permission, worker, provider call, cache, parallel execution, model agent or scheduling. Detail reads remain individual and retain existing explicit skill-ID restrictions. Local router commands and ordinary market/attachment turns unchanged. Batch selection may reduce model/tool round trips, but actual latency and token effects have not been measured. Reuse evidence in the current answer instead of repeating reads; no cross-turn freshness claim.

## Actual tests
Seven isolated Python tests passed on Linux in 0.001s using the real CoreRead and coordinator with fixture source callbacks. Exact tested Git blob hashes verified:
- tools/nexus_core_read.py e4bfda27c05e41be7345afd4eca705bfb95574d3
- tools/nexus_core_batch.py 04cf06dbc5dd6f2717dc7e5d8e37dd8881811378
- tools/test_nexus_core_batch.py 61bd9f94b4c8e247d04a21837d674204b142099c

Reproduce: python -m unittest discover -s tools -p 'test_nexus_core_batch.py'.
Coverage: multi-source read, validation, shared budget, partial outcomes, revocation, cancellation, aggregate limit. Integrated Codex app-server protocol, full regression, Android build, on-device performance and acceptance not yet tested.

## Device gate
Build combined Router + Batch candidate separately. Enable previous flags plus NEXUS_AGENT_ROUTER_ENABLED=1. Ask /core افحص حالة النظام والأهداف وآخر الأحداث باستخدام قراءة مجمعة. Verify nexus_core_batch tool trace and individual results; use existing performance route to compare actual bridge timings. Confirm previous /core plan approval flow and normal market/attachment turns. No stable merge.
