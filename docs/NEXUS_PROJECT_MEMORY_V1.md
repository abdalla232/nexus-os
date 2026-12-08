# Nexus Project Memory — V1
2026-12-08. Candidate based on keyboard fix 50232cad7a84f20fa58d2134679d38bcc992eb1b, itself based on owner-accepted Core Foundation. Keyboard fix device acceptance remains unreported.

## Scope
Native local owner-authored fact records, separated by exact workspace name; no automatic ingestion, embeddings, model training, shell, network, or new tool permission. Four kinds: FACT, DECISION, LESSON, PREFERENCE. Each record has UUID, workspace, kind, text, updated timestamp; provenance is explicitly owner-authored. Maximum 100 total records, 600 characters per record, 40-character workspace name. Case-sensitive workspace identity and case-insensitive substring search within it. Show first 20 matching records; narrow search for more. Edit/delete with explicit UI controls. Store in app-private SharedPreferences nexus_project_memory_v1, separate from chat history and Termux research memory. Plaintext; do not enter credentials. This is organizational scoping, not a hard multi-user security sandbox. No automatic backup or cloud sync.

## Codex context
Choose up to four records in a single workspace, generate up to 2400 characters (whole records only; budget may omit a record), review and insert into an empty chat draft. Existing chat send remains a separate owner action; no automatic submission, no overwrite of a nonempty draft, no bypass of unresolved-turn guard. Selected text may reach remote model provider if sent. The context is ordinary user text, not privileged instructions. No automatic retrieval, long-term cross-chat memory injection, or semantic search yet.

## Evidence
Pure Kotlin ProjectMemorySmoke passed 15 assertions on Linux/JVM. Exact Git blob hashes checked against the locally compiled source: ProjectMemoryRules.kt f4b7361ec78420a4e90491095c966b4b4a0e6ad0; ProjectMemorySmoke.kt bee231658cd56bef3a81e3119fd5bf6ccb50781c.
Reproduce:
kotlinc app/src/main/java/com/nexus/os/ProjectMemoryRules.kt tools/qa/ProjectMemorySmoke.kt -include-runtime -d /tmp/nexus-memory-smoke.jar
java -jar /tmp/nexus-memory-smoke.jar
Full checkout unavailable due to DNS. Android build, store and Compose instrumentation, device acceptance and full regression suite not run. No APK or version promotion. No server changes.

## Phone acceptance
Build candidate with existing QA script; verify signer before installation. Check keyboard fix, Codex/pairing, old chats, add/edit/delete and persistence after force-stop, exact workspace isolation, Arabic and English search, preview and manual insertion into empty draft, refusal to overwrite existing draft, unresolved chat guard, no automatic send, GMGN and Shrine remain unaffected. Confirm no secrets in memory. Backups currently exclude project memory; deletion from current memory does not remove previously sent chat content.
