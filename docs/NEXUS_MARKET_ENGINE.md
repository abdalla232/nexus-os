# Nexus AutoTrade market engine

The native AutoTrade screen has a Paper engine tab and the existing GMGN monitor. The paper engine uses the authenticated loopback bridge in `tools/nexus_chat_v3.py`. Its USD ledger is separate from the native research monitor and manual Nexus Paper.

## Termux setup

From the Nexus checkout, install the pinned Socket.IO dependency in the project directory. Enable the market feature explicitly when launching the existing bridge with the dedicated Nexus Codex profile and its usual GMGN configuration.

```sh
npm --prefix tools/nexus_market/shrine ci --ignore-scripts
NEXUS_AUTOTRADE_ENABLED=1 NEXUS_GMGN_ENABLED=1 python3 tools/nexus_chat_v3.py
```

The bridge remains disabled by default for the market feature. Start in the app selects one or two distinct Solana mints and one strategy. Guardian and the existing GMGN gateway authorize identity lookup. The session uses one GMGN info lookup per mint through the existing shared cache, local interval and cooldown. Manual GMGN actions keep the existing quota path. Coordinate the paid account budget with any other client that uses it. [GMGN integration contract](V020_GMGN_INTEGRATION.md)

The bridge accepts a PumpSwap pool holding the selected base mint and wrapped SOL after verifying its program and vaults via Solana RPC. A selected token still on its bonding curve can use the GMGN monitor. An open paper position revalidates its original pool on restart. Shrine is the trade source for the four 1s, 5s, 15s and 30s price series. Event time defines each bucket. Missing buckets remain empty and the current bucket is provisional. [GMGN token schema](https://github.com/GMGNAI/gmgn-skills/blob/main/skills/gmgn-token/SKILL.md) · [Solana RPC account reads](https://solana.com/developers/docs/rpc/http/getmultipleaccounts)

The monitor derives 60-second SOL CVD, token-volume OBV from observed closed 1s bars, SOL per token VWAP, buy/sell counts, wallet direction and trade concentration. GMGN liquidity and RPC token reserves have separate provenance. Reserve changes are measured across successive confirmed slots. The liquidity check samples up to four recent finalized signatures from the verified pool's SOL vault and counts matching PumpSwap deposit and withdrawal instructions for that pool and both vaults. A reserve decline can result from trading activity.

## Paper simulation and recovery

The fixed policies are momentum, wallet confirmation, pullback recovery and a cash control. Entry requires a warmed-up acknowledged subscription, sufficiently fresh trade, SOL/USD conversion, confirmed vault reserves, aligned count and amount flow, and a later observed trade after the signal. The loss limit, observed distribution, reserve retreat and weakened demand can invalidate a position. Stale or missing evidence produces a wait or hold. The owner can pause entries, stop the session, request a paper close, or start again to manage saved positions.

Initial funding is $100. Each position starts with a $5 virtual budget. The simulator applies assumed 1% fees and 0.5% adverse slippage per side, plus a subsequent-print and reserve capacity check. The resulting fills are reference-price simulations. Marked equity requires fresh evidence for every open position. The funding-adjusted index preserves losses when virtual cash is added after positions are settled. An exhausted ledger starts a new index segment while retaining historical maximum drawdown and realized losses. [Coinbase SOL/USD reference ticker](https://docs.cdp.coinbase.com/api-reference/exchange-api/rest-api/products/get-product-ticker) · [AutoTrade policy](NEXUS_AUTOTRADE_SPEC.md)

The foreground screen renews a 20-second lease for up to 15 minutes. A hard stop disables paper mutations and clears pending signals. The database retains positions, funding, fills, decisions, coverage and observations. After an interrupted bridge, the next session explicitly restores the mint selection and strategy. A feed gap clears entry readiness. Fresh subscriptions and observations are required after reconnect.

## Research and historical data

The strategy lab runs deterministic, chronological development and held-out partitions on the same observations and connection events. It compares the momentum baseline, wallet confirmation, pullback recovery and cash control. It stores aggregate results and paired, baseline-only and alternate-only counterfactual cases by input hash and method version. It also samples rejected momentum entries and checks for later observed entry and exit references across uninterrupted coverage. The 60-second horizon applies to that research diagnostic. Replay uses a fixed 0.05 SOL reference notional, print-size constraints and modeled fees and slippage. Historical SOL returns are a research measure. Live paper fill eligibility also requires contemporaneous USD and vault evidence.

Draft Codex research prepares aggregate replay metrics and a held-out comparison in existing Nexus Chat. The owner reviews and sends that draft. It contains fixed labels and numeric summaries, with a prompt for one hypothesis and its falsification test. Any resulting proposal is reviewed and implemented through the normal candidate process. Existing Codex tool and approval boundaries apply. [Codex App Server](https://developers.openai.com/codex/app-server)

The default ledger is `~/nexus-builder/market-data/autotrade.sqlite3`. Import a V18 recording offline with the checked-in importer. It uses a content-derived session identifier and opens the original files for reading. Import into an explicit local archive for research, or use the default database to expose the replay results in the app.

```sh
PYTHONPATH=tools python3 -m nexus_market.archive "$RECORDING_DIR" --database .market-data/historical.sqlite3
```

The local integration preserved both V18 sessions in `.market-data/historical.sqlite3`. The legacy strategy memory has a SQLite backup in `.market-data/strategy-memory-legacy.sqlite3` with 4 experiments, 29 trades, 36,172 decisions and 177 counterfactuals. Its historical balances remain denominated in the original simulator units. Database files, journals, dependency installations and local provider credentials stay outside Git history.

## Verification

Run the Python suite and check the Shrine reader syntax from the Nexus root.

```sh
PYTHONPATH=tools python3 -m unittest discover -s tools -p 'test_*.py'
node --check tools/nexus_market/shrine/stream.cjs
```

The Python suite passed 181 tests. The Termux Android debug build passed with Java 17, Gradle 8.9, native ARM64 AAPT2, a 1.5 GiB JVM heap and two workers. AAPT2 identified the output as `com.nexus.os.preview`, version code 27. Android lint remains unverified. Offline Gradle reported uncached analyzer dependencies, and both online attempts timed out during dependency resolution.

The public provider smoke verified one live Shrine subscription with 19 trade frames, Solana pool ownership and both vaults, and a timestamped Coinbase SOL/USD quote. The finalized liquidity sample decoded three public transactions for the verified pool. An authenticated loopback check used one GMGN identity fixture with live public market data, produced a Shrine candle, and verified cash control, pause and stop. The two original V18 sessions imported 6,825 and 7,264 observations. The rejected-entry replay stored 65 cases, including 48 with usable later prices and uninterrupted coverage. Paid GMGN discovery, Codex inference, Android installation and on-device UI and lifecycle acceptance are pending.

## Completed-session review candidate
From the paper terminal, explicitly stop the session and wait until the worker has stopped. Open **Last session review** and request the report. The authenticated, Guardian-gated review reads only the latest finished non-archive session; no additional provider queries or paper mutations. It shows observed prints, decision ticks by action and reason, realized P&L attributed to closing session, current open position count, and recorded connection events. Missing comparison is unknown. If the recording meets the existing duration and volume limits, explicitly run its chronological replay using the existing lab worker, then refresh the report. The comparison is bound to the exact session, not an unrelated prior experiment. Draft the aggregate report to Codex, review the prompt and send it manually. No automatic strategy promotion or real trading. Reference SOL returns and actual USD simulated close P&L are separate. A recorded disconnect count is not proof of complete coverage. New offline tests cover attribution, empty/active sessions and experiment identity; the editing environment did not run the suite or build an APK. Acceptance: one selected PumpSwap mint, 10–15 minutes foreground with explicit start, wait for stop, report, replay if eligible, refresh, review with Codex. Stop external clients sharing quota. No requirement to force entries or close on a timer.

## Nexus Core v1 candidate (Build 34)
In Guardian enable the new `session_research` rule (disabled by default; prior rules preserved). In Nexus AI say `حلل آخر جلسة تداول ورقي` or `/research session`, send and approve once. A fixed recipe selects the latest completed non-archive local session, refuses an active session, reads a SQLite query-only snapshot, reuses only a same-session current-method replay or performs a bounded held-out replay (max 4,000 observations, 15 minutes, 25-second job timeout), evaluates sufficiency, and returns a structured outcome. The existing job ledger saves up to 20 recent jobs; it is bounded execution memory, not a long-term knowledge store. No new network calls, arbitrary tool arguments, automated trading, strategy promotion, or changes to the trading ledger. New replay in this workflow is a read-only reference comparison, not a persisted experiment; the summary is in Jobs. The optional Codex review is an explicit editable draft; user sends it. Missing data or limits produce a blocked/partial workflow, not a fabricated zero. Rollback to older bridge requires restoring a compatible backed-up manager-data ledger and Guardian configuration; do not delete records. Candidate source and tests authored; full Python suite, APK and phone validation not executed here.

## Nexus Memory v1 candidate (Build 35)
Enable the separate `session_learn` Guardian rule (disabled by default; existing grants retained). In Nexus AI say `تعلم من جلسات التداول الورقي` or `/learn session` and approve once. This explicit workflow reads the latest completed session using Core v1, writes aggregate evidence to `~/nexus-builder/knowledge-data/core-memory.sqlite3`, and retrieves up to 20 compatible session/version records for a conservative research hypothesis and falsification task. It deduplicates by session/replay method/policy version; a partial record can be upgraded with a comparison, never downgraded. Maximum 1,000 records; new writes fail at capacity rather than silently deleting data. The store is independent of Jobs' 20-row retention and the paper ledger. Only saved sessions are compared, and recordings may overlap; repeated decision ticks are not independent opportunities. No model training, profitability claim, arbitrary memory writes, network use or policy promotion. The optional Codex draft is manually reviewed and sent. If interrupted after a memory commit, repeat the approved workflow to verify the deduplicated record; the task is not automatically resumed. Back up the knowledge database separately while no job is running; integration with Recovery is pending. Older bridges require compatible manager-data backups on rollback. Five new test cases and registry/permission/route regression updates authored; not executed here, Android compilation and phone acceptance pending.
