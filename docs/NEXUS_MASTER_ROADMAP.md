# Nexus OS — master development roadmap

Owner approval: 2026-12-06. GitHub is the source of truth. This document governs development, not authorization to execute a trading session or to release untested code.

## Scope and invariants
- Android/Termux-first, native Compose, existing nexus-build/nexus-start workflow; preserve original Termux and unrelated projects.
- Solana Pump.fun/PumpSwap; existing paid GMGN access; local credentials only; never request wallet signing keys or submit real trades.
- Separate manual Paper and AutoTrade ledgers; preserve balances, losses and journals across updates. No silent resets.
- Explicit user session start/stop, max two selected mints for AutoTrade; no implicit selection changes or restart after crash.
- Sage glass design reference, Arabic RTL/English LTR, customizable accents, functional controls and accessible touch targets.
- Shared provider admission, quota/cooldown, Guardian and Supervisor; one model turn/heavy job at a time until measured safe. Do not imply account-wide quota coordination with external clients until demonstrated.

## Delivery sequence and acceptance gates

| Phase | Deliverable | Acceptance evidence |
|---|---|---|
| 0 | Stabilize current build and PR #10 | Android compile, Python tests, isolated ledger migration and accounting, explicit start/stop, stale-data refusal, actual GMGN/Codex authentication, recovery and bounded paper session |
| 1 | Trading Pro | Closed 30s+ candles, marked provisional candle, volume and EMA/OBV/VWAP/RSI only with sufficient verified samples, touch zoom, trade markers; paper limit/stop/target/trailing/partial exits, idempotency and gap/cost tests |
| 2 | AutoTrade AI | Bounded deterministic execution; Codex advisory only; validated evidence and later quotes; exposure/loss limits, exit management, journal and restart tests |
| 3 | Scanner and Watchlist | Pump-only discovery, liquidity/risk gates, dedupe, bounded scheduling, alerts and measured missed-opportunity rate |
| 4 | Wallet Intelligence and CopyTrade | Wallet history, developer activity, smart money; track one selected wallet; ordered simulated buys/sells, dedupe, latency/cost and missing-event tests; no actual wallet access |
| 5 | Strategy Lab | Versioned hypotheses, independent baseline and candidate ledgers, chronological evaluation with fees and realistic limitations; no automatic promotion from one result |
| 6 | Backtester | Point-in-time observations, no lookahead, no synthetic missing prices, explicit gaps, sample size, net expectancy and drawdown; held-out evaluation |
| 7 | Multi-Agent AI | Scout, Trader, Risk, Learning roles coordinated by Director; bounded structured messages, sequential inference and deterministic risk authority, no autonomous code edits |
| 8 | System Pro | Project-local skill management, verified update metadata and rollback, backup/recovery, resource/quota dashboard, permitted Android foreground service, explicit opt-in notifications |
| 9 | Design System | Apply approved reference screen by screen; test RTL/LTR, dark/light, navigation, empty/error/loading and real-device responsiveness |

Risk Center and Alerts are cross-cutting modules delivered with Scanner, Trading Pro and System Pro. The staged sequence can be reordered for dependencies, with rationale recorded.

## Current implementation boundary
The Sage theme and initial embedded trading charts are merged on feature/v0.20-token-logos (PR #9). Android build and phone validation are not established in this roadmap. PR #10 contains the separate Codex paper experiment candidate; it is not merged or activated. Remaining phases are planned, not complete. Existing GMGN data tools are available in source, not all live-account paths verified.

## Working method
1. Inspect current source and acceptance evidence. Record scope and dependencies.
2. Implement small reviewable candidate branches, with tests for new behavior and regressions.
3. Run available tests; report exactly what ran, failures, unavailable tests and outstanding safety gaps.
4. Merge only reviewed changes appropriate for the device-test branch; never publish an untested APK as a stable release.
5. Owner builds via nexus-build and tests on phone. Record observed results; fix regressions before expanding.
6. No promises of uninterrupted background operation, profitable strategies or actual model training. Learning means journal/replay/candidate comparison until further validated capabilities exist.

First technical priority: review PR #10 for accounting, stale quotes, cancellation/stop, recovery, strategy choice provenance, security-field availability, and manual exit handling. Do not activate it merely because the roadmap is approved.
