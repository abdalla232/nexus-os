# Nexus OS engineering policy
- Native Android UI, Kotlin and Compose, portrait-first lavender glass design, Arabic/English and RTL.
- Preserve original Termux, its packages and projects. Use independent package identities and work only in this repository.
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
