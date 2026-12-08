# Nexus MCP Execution Gateway V1
2026-12-08. Based on MCP remote registry candidate 02bf9471484a734d6b02759ba8b55ed5ad66dfea.

## Implemented scope
A deliberately narrow external MCP execution path for pre-reviewed fixed calls. This is not unrestricted dynamic Codex tool registration. Enable both NEXUS_REMOTE_MCP_ENABLED=1 and NEXUS_MCP_GATEWAY_ENABLED=1. The owner reviews trusted endpoint, tool definition and exact arguments, then creates ~/nexus-builder/manager-data/mcp-gateway-v1.json as a regular owner-only file (chmod 600). Never put credentials, private data or trading operations in this file. Example format (illustrative, not a verified provider):
```json
[
  {
    "id": "public-search",
    "url": "https://mcp.example.com/mcp",
    "tool": "search",
    "definition_sha256": "REPLACE_WITH_FULL_DEFINITION_DIGEST_FROM_FRESH_CATALOG",
    "arguments": {"query": "android"}
  }
]
```
At most eight entries, eight scalar arguments per entry. No arbitrary runtime model-supplied URL, tool or parameters. The actual server schema/semantics must be independently reviewed; this is not a full JSON Schema validator. The remote catalog now reports canonical SHA-256 of the complete returned tool definition. Re-probe older catalogs to obtain this digest.
Authenticated GET /mcp/gateway lists owner-local manifests with their digests; POST /mcp/gateway/run accepts only id, manifest SHA-256 and approved=true. Under shared lock, checks exact current manifest, Guardian and resource admission, reinitializes provider with existing public HTTPS JSON transport, re-lists tools, verifies complete definition digest, requires readOnlyHint and no affirmative destructiveHint, rechecks manifest and Guardian immediately before a single tools/call. Provider claims and catalog hashes do not prove read-only behavior; owner must trust and review the server and operation. No automatic retry; failure after dispatch is ambiguous. No credential handling or dynamic code installation. Existing network/protocol restrictions apply, including no SSE. Result is bounded text only, marked untrusted; never interpreted as authorization.
Native MCP panel displays fixed call and exact arguments, requires explicit confirmation, displays returned text, allows appending to ordinary editable Codex draft under existing limits. No auto-send, no direct autonomous model tool invocation. Registry configured manually in Termux; no configuration mutation endpoint. Prior API Anything and trading contracts untouched.

## Evidence
Seven Python tests executed on Linux, 0.002s, using isolated stub of transport dependency and Fake MCP session (not a real server). Exact tested source and test Git blob hashes match:
- tools/nexus_mcp_gateway.py f436dff4022240fa97c736db767caaeaad9e1f46
- tools/test_nexus_mcp_gateway.py 6384895c276cd304cb1d902014bda67063a23904
Checks cover exact call once, changed definition, revocation before call, contradictory hints, text result limits, owner-only manifest and argument limits. Reproduce in checkout: python -m unittest discover -s tools -p 'test_nexus_mcp_gateway.py'.
Actual TLS/HTTP tools/call, complete bridge integration, Android compile, device QA and full regression suite not tested. All stacked candidates since owner-tested attachments need integrated acceptance before stable promotion.

## Acceptance
Build a separate candidate worktree using tools/qa/nexus_core_candidate.sh; verify APK signer. Stop idle old bridge and launch matching checkout with existing flags and both gateway flags. Review a known harmless public MCP tool and real arguments, capture full definition digest, manually create restricted manifest. Verify no calls for unconfigured, changed or denied operations, explicit owner confirmation, one successful real call with text result, and draft handoff. Do not use sensitive or trading actions. Verify pause and no retries. Next priority integrated build/test and direct model binding only via independently enforced per-turn grants after successful real provider testing.
