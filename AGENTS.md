# Nexus OS engineering policy
- Native Android UI, Kotlin and Compose, portrait-first lavender glass design, Arabic/English and RTL.
- Preserve original Termux, its packages and projects. Owner approved hybrid architecture: use existing Termux as developer tools provider via a Nexus-specific workspace and explicit, bounded operations. Keep Nexus Runtime independent for isolated local tasks. Do not fork or rebuild Termux packages by default; no global installs, automatic permission changes, or access to unrelated projects. A workspace inside Termux is organizational separation, not an Android UID sandbox.
- The Python HTTP prototype is a lab fixture, not production architecture.
- No credential sharing, live trading, root, unrestricted shell endpoint or global installs.
- Separate Forge and stable runtime; protect Guardian and Recovery with independently enforced isolation. Directory separation and PRoot are not security boundaries.
- Use project-local skills in .agents/skills. Review upstream instructions and dependencies before use.
- Record actual test results; don't claim a build, runtime, integration or isolation succeeded without evidence.
- Publish candidate branches for review, do not overwrite stable or release untested APKs.

## Primary Android reference device and adaptive performance
- Reference hardware: Redmi Note 13 Pro+ 5G (8 GB LPDDR5, 256 GB UFS 3.1), Dimensity 7200-Ultra ARM64, 2 Cortex-A715 performance cores and 6 Cortex-A510 efficiency cores, Mali-G610 MC4, AMOLED up to 120 Hz. This is the primary development/QA device, not a hard-coded compatibility limit.
- Owner's on-device Termux baseline reported 7.2 GiB total usable RAM, 1.9 GiB available and 3.5 GiB swap in use at one snapshot; do not assume advertised RAM is free or swap is additional physical RAM. Re-measure before heavy work.
- Local Builder: project-local Java 17, Gradle 8.9 and native ARM64 AAPT2. Owner approved performance-first trial: 2048 MiB JVM heap, 3 workers, parallel build, build cache and daemon. Monitor actual RSS/thermal status; reduce only when necessary. Avoid concurrent builds and stop idle daemon when needed. Benchmark before promoting.
- Runtime: keep UI responsive using Kotlin coroutines, bounded queues, lazy/virtualized lists, batched streaming UI updates, on-demand modules and a bounded local cache. Avoid excessive blur/overdraw; respect display refresh and power settings. Do not pin cores, overclock, force refresh rate or bypass OS power/thermal protections.
- Supervisor: use Android ActivityManager.MemoryInfo, memory callbacks and PowerManager thermal status where available; reduce concurrency, release reclaimable caches and defer new heavy jobs under memory pressure or elevated thermal status; pause new heavy work at severe thermal levels. Preserve checkpoints and restore sessions safely after Android process death. Use permitted foreground/background mechanisms only, never promise uninterrupted service.
- Begin with one active model turn and one heavy local job at most, with no simultaneous heavy build by default. Share a Codex connection only within the intended trust boundary, and keep Guardian/Recovery isolation intact. Increase concurrency only after measuring real memory, latency and thermal behavior. Codex App Server is local orchestration with remote inference; do not claim Mali/NPU acceleration of cloud model inference.
- Benchmark on this reference phone: cold/warm startup, frame timing/jank, idle and active memory (PSS/RSS where available), build time/peak memory, thermal status, network recovery and session persistence; record actual results and compare before/after. No root, no global tuning, no changes to other Termux projects. Official hardware reference: https://www.mi.com/global/support/faq/details/KA-91441/ ; Android guidance: https://developer.android.com/topic/performance/memory/manage-app-memory and https://developer.android.com/games/optimize/adpf/thermal .

## Meme Desk data integration
- Prioritize owner's paid GMGN Agent AI API for Solana Pump.fun/PumpSwap research. DEX Screener is a separately labelled secondary market data source. Follow docs/V020_GMGN_INTEGRATION.md. Keep credentials local, preserve shared account quota and do not alter existing bot without approval. Paper-only; no live orders or wallet private-key handling.

- Owner explicitly approved direct, single-tap GMGN read-only requests without a repeated confirmation dialog. A deliberate read button tap supplies approval; do not extend to unattended polling, orders, transfers, arbitrary commands, Forge or other guarded operations. Keep Guardian, enable flag, authenticated bridge, allowlist, cooldown and quota safeguards.

- Nexus Paper v1 is a distinct virtual ledger, USD only, manual owner-operated entries/exits using the existing GMGN engine. No real wallet or swap endpoints. Persist balances and trade records atomically; preserve price provenance, refuse stale or unidentified prices, disclose assumed costs and unsupported execution modeling. Do not silently reset the ledger or alter other bots. No automatic strategies without a separate bounded research implementation and approval.

- Owner requires Nexus AutoTrade to be separate from manual paper, watch only one or two explicitly selected Solana mints, support audited virtual top-ups without erasing losses, make evidence/thesis-driven entries and exits (no compulsory holding duration), and learn through versioned decision journals and tested candidates. Follow docs/NEXUS_AUTOTRADE_SPEC.md. Native Android execution is a target, not a verified capability. No auto activation before implementation and acceptance gates.

## Owner-approved visual reference
Use docs/NEXUS_DESIGN_SYSTEM.md for all new and revised native Compose screens. Preserve functional controls, accessible contrast, localization and existing storage. The visual mockups are style references, not evidence of live balances or implemented features. Paper and research screens should include actual chart data, not illustrative candles.

## Opt-in interface design skill

- Use `.agents/skills/gpt-taste/SKILL.md` when the owner invokes `gpt-taste`. Read its Nexus OS Android adaptation before editing UI and follow the approved visual reference in `docs/NEXUS_DESIGN_SYSTEM.md`.
- Record the design check before implementation. Apply the skill through native Kotlin and Compose, including Arabic fallback and RTL, readable contrast, reduced motion and restrained foreground updates.
- External visual examples do not change runtime dependencies or authorize network access, execution, or trading. Preserve the existing permission and market-data contracts.
