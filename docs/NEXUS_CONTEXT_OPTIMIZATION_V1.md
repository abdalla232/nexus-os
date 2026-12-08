# Nexus Context Optimization V1
2026-12-08. Base: Core Batch candidate aef14cadf6b59290e64142642003eaa732ccb654. Latest owner-tested reference remains 467028a9 (15/15).

Enable NEXUS_CONTEXT_OPTIMIZATION_ENABLED=1. Applies only when the bridge reconstructs a conversation in a fresh Codex thread, without an attachment. History JSON larger than 24,000 UTF-8 bytes with more than three turns is eligible. All owner messages and latest three assistant answers are retained exactly; older assistant answers longer than 1,200 characters can be replaced by exact 600-character head and tail excerpts with an explicit omission count. If the projection is not smaller, use full history. No model summarization, hard byte cap, changes to stored chat history, or cross-turn memory claims. Omitted older assistant details may require a new lookup or user-provided context. Current request and permission gates remain unchanged.

Performance action reports actual original/sent/saved history JSON bytes across last 32 non-attachment recovery submissions to the local app-server. Excludes current prompt, protocol overhead and actual provider token accounting. No text persisted, reset on restart. Not a guaranteed reduction in cloud tokens, latency or cost.

Six isolated Python tests actually passed in Linux (0.005 seconds). Exact tested and uploaded blobs verified:
- tools/nexus_context.py 7b466072bb587cf4b794e9edbe819cc1b23cf23f
- tools/test_nexus_context.py 4a75d34842cb05cc475043c58d11a16818e3fecc
Reproduce: python -m unittest discover -s tools -p 'test_nexus_context.py'.
Coverage: disabled baseline, short history, exact user text/current request/latest three turns, no input mutation, actual UTF-8 byte accounting and bounded metrics. Full regression, Android build, app-server integration and on-device acceptance pending. Keep draft. Test long chat recovery, disabled mode, attachments, /core local performance, and previous market/workflow features before promotion.
