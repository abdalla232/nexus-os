# Nexus API Intelligence — Phase 1 candidate

This is an independent, guarded Termux provider, layered on top of AutoTrade V2.
It is not the unrestricted upstream MCP server exposed to Nexus agents.

## Install on the phone
From the repository root, with Node >=22.13 and npm installed:
```bash
npm --prefix tools/nexus_api install --ignore-scripts --no-audit --no-fund
```
The exact top-level dependency is api-anything 0.6.1. npm resolves the transitive
dependencies and creates a local lockfile; a reviewed transitive lockfile has not
yet been committed. No global installation, Playwright browser installation,
or existing personal Codex configuration is required. Do not copy personal
API Anything credentials, sessions or browser profiles.

## Usage
1. Stop the previous Nexus bridge and restart it from the candidate checkout
   with the existing dedicated CODEX_HOME and enable flags. Pair again if needed.
2. Open Guardian and enable the two new rules explicitly. Existing rules and
   pause state are retained; the new rules default to disabled.
3. In Nexus AI, enter /check api and approve the proposed MCP initialization,
   tools/list and local list_sites operation. Inspect Details or Jobs.
4. Enter /check api public and approve the single public HTTPS Hacker News
   frontPage read. It must return a tier 1 result and public title samples.
   This is a functional API Anything smoke test, not market intelligence.
   A failed or timed-out read is not a successful integration test.
   The same two jobs are also visible from Scripts.
5. The public read is locally rate-gated to one admission per minute per
   running registry (recent job ledger restores the last admission at restart).
   Every operation requires approval. Guardian pause requests cancellation.

## Boundaries
- Direct Termux Node interpreter invocation avoids the upstream shebang issue.
- Fresh disposable home and local-only mode; no inherited API tokens or login state.
- MCP startup is limited to fixed requests. No raw tools passed to the model,
  no generic tool dispatch, no write, no login, no learning or browser tier.
- Eight-second MCP deadline, bounded frames, fixed-field result projection.
  Existing job timeout, shared job lock and process-group cancellation apply.
- The upstream server is not an OS-level sandbox. No independent egress filter
  or redirect enforcement was verified. Do not add arbitrary URLs or learned
  operation specs to this adapter without a separate review.
- The fixed public operation uses the upstream bundled Hacker News frontPage
  operation from v0.6.1. Results are untrusted public data, shown as text.
- No changes to the AutoTrade engine, market data stores or trading policies.
- Guardian migrates the old three-rule format additively. Older bridge versions
  reject the new rule/job schema; before first boot, back up manager-data via
  a supported backup or an owner-controlled private copy. Do not delete the
  ledger or silently discard API job history when rolling back.

## Evidence and outstanding gates
The upstream v0.6.1 tag confirms the Node CLI entry point, MCP schema,
--no-learn and maxTier=1, and bundled public GET operation. Prior owner's audit
verified direct Node MCP startup on Android but not this adapter. This candidate
includes offline unit test cases for launch path, version pin, environment,
projection, allowed operations, Guardian migration and approvals, and cooldown.
No Android build, live MCP call, network request, or complete regression suite
has been verified from the editing environment.

Remaining work: review and commit npm transitive lockfile; real Android MCP and
public read acceptance; reusable reviewed typed operation registry; independent
market snapshots and approved operation expansion; direct Forge research/result
integration; persistent reviewed operation specs; generic extraction/discovery
interface; supported isolated browser worker. Android Playwright incompatibility
is unresolved. Do not enable the upstream raw MCP server in the text-only Nexus
Chat or Forge profiles.
