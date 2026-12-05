# GMGN-first integration contract — V0.20
Owner confirmed an existing paid GMGN Agent AI API subscription and requested maximum practical benefit. GMGN is the intended primary market intelligence source; DEX Screener is a separately labelled secondary source, not a substitute for missing security or candle evidence. Current Android market lookup is still DEX Screener only. No account access, key inspection, API call, installation, or trading was performed in this change.

## Scope and priorities
Solana only; discovery focused on Pump.fun and PumpSwap, no sniping. Start with owner-invoked read-only operations, then bounded monitoring only after integration tests and shared quota coordination.
- Trending: 1m/5m, provider platform filters Pump.fun and pool_pump_amm; verify returned platform and mint before claiming coverage.
- Trenches: new_creation, near_completion, completed, Pump.fun launchpad filter. Discovery only, no trading.
- Token info, security, pool: retrieve together for selected candidates; preserve nullable evidence, exact address, source and timestamps. Security metrics and wallet tags are estimates, never guarantees.
- Holders and traders: selected candidates only, concentration and wallet behavior.
- Kline: 30s/1m/5m after checking installed CLI capability and timestamp/coverage; validate OHLC, order, gaps, nonnegative volume. Use token amount for token-unit OBV, distinguish USD volume. Do not invent candles or indicators when history is insufficient.
- Public wallet activity/holdings/stats, smart-money/KOL events and comparison; no assumption that historical wallet performance implies future copy profitability. Defer signed/account-specific endpoints until explicitly authorized.
- Paper simulations, decision journal, research-only signal review; real swaps, orders, launches, private-key operations remain out of scope.
- Codex receives only a bounded, labelled, sanitized snapshot; no secrets or untrusted token descriptions treated as instructions. Keep owner approval and existing agent boundaries.

## API budget and gateway
Use existing owner-installed gmgn-cli through a fixed allowlisted Termux provider (or a validated official API adapter), no new global installs and no arbitrary shell endpoint. Check installed version and configuration on device without printing credentials. API key stays in local provider configuration, never APK, GitHub, chat, logs, or backups. Do not ask for wallet seed/private key.
Existing owner-reported test indicated two API keys share a 20 weight/s bucket. Reconfirm active entitlement and response headers; do not assume another key increases capacity. GMGN skill documentation currently lists weights: trending/info/security/pool 1 each, kline 2, trenches/signal/hot-searches 3, holders/traders 5 each. Verify route weights for all other operations before enabling.
One account-level budget coordinator shared with bot where feasible, deduplicate identical in-flight requests, cache by route+parameters with explicit source/fetch time, prioritized queue: existing active research/monitoring first; on-demand user checks next; heavy holder/trader research last. Initial Nexus budget conservative and disabled for continuous polling until existing bot usage is known. Illustrative target allocation 12 weight/s existing bot, 5 Nexus on-demand, 3 reserve, NOT an enacted setting or guarantee; actual allocations must be measured and negotiated. Do not change the existing bot or its configuration in this branch. Respect 429/reset_at/X-RateLimit-Reset; no retry storm, key rotation or parallel clients to evade quotas. Missing or stale data fails closed for paper entry logic.
Measure useful fresh observations per weight, p50/p95 latency, cache hits, quota errors, cooldown, stale/missing coverage and provider agreement. High request rate alone is not a success metric.

## Acceptance before enabling
Confirm read-only CLI with redacted status, no keys in UI or logs; contract-test every route and response schema using fixtures plus owner-approved live reads; valid base58 and Pump filters, duplicate/cooldown behavior, shared budget and bot unaffected, stale data rejected, chart coverage gaps visible, no order endpoints. Keep bundled V0.20 build plan. No runtime GMGN integration implemented by this documentation change.

References (official upstream):
- https://docs.gmgn.ai/index/gmgn-agent-api
- https://github.com/GMGNAI/gmgn-skills/blob/main/docs/cli-usage.md
- https://github.com/GMGNAI/gmgn-skills/blob/main/skills/gmgn-token/SKILL.md
- https://github.com/GMGNAI/gmgn-skills/blob/main/skills/gmgn-market/SKILL.md

## Initial implementation in combined candidate
Fixed CLI read routes implemented for trending, new/near/completed, info/security/pool, 1m candles, holders/traders. Explicit read approval, local enable env flag, CLI timeout/output cap, 30s cache, at least 3s between calls, 300s conservative cooldown on error, shared bridge lock, local counters, no secrets exposed. Source schema projections deliberately fail closed or show unknown; actual installed CLI schemas and account quota remain unverified. Chart shows closed OHLC bars; no indicators or automated trading. Wallet monitoring, account-wide budget coordination, continuous scanning, smart-money tracking and execution simulation engine remain pending. DEX cross-check manual. Tests authored, device/API tests pending. Launch with NEXUS_GMGN_ENABLED=1 only after stopping any bot using same quota; no external bot mutation.

24h volume integration: explicit USD volume fields for 5m/1h/24h, separate manual trending24 route. Generic trending volume mapped only to its requested interval; missing/negative volume remains unknown. Fixed near_completion response key pump and market cap field usd_market_cap. DEX Screener pair volume.h24 displayed independently. No automatic extra calls. Added window regression test; not run on device.

Multi-timeframe update: 30s/1m/5m/15m/1h/4h/1d direct GMGN CLI resolution, 60 closed intervals per request, cache keyed by frame, original request timestamp pins the window. Normalize seconds vs milliseconds only if unambiguous in requested window; reject malformed OHLC/duplicate/order errors. No synthetic candles; missing slots remain blank in chart. Correct candle volume label from USD to documented base token units, no OBV activation pending live confirmation. 1s excluded (Pro-only, entitlement unverified). UI and fixture tests added, not run on phone. References: https://github.com/GMGNAI/gmgn-skills/blob/main/skills/gmgn-market/SKILL.md and https://github.com/GMGNAI/gmgn-skills/blob/main/skills/gmgn-contract-dd/SKILL.md (timestamp examples).

Market UI redesign: separate market/token/engine tabs, compact tappable rows with MCAP/LIQ/VOL 5m/1h/24h, local search and sorting without API calls, selected mint detail and section-specific explicit read approval, independent engine telemetry, larger gap-aware candles and token-volume bars, compact USD formatting, snapshot labels. Preserve existing route allowlist and manual quota admission. Accent now tints global background. No live chart streaming, gestures or indicators. Android compile and device UX QA pending.
