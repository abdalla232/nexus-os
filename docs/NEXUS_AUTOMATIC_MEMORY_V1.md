# Nexus Automatic Memory — first increment
2026-12-08. Based on e8c361e2e5b46b143d6bc87f2ff980f15321442d (attachment candidate). Owner explicitly confirmed all requested phone checks passed in the conversation, including keyboard, high refresh UI, inline chart, attachments and memory V1. This is owner-reported acceptance, not independent telemetry or signed build attestation.

## Scope
Deterministic local smart-memory assistance, not model training or autonomous ingestion. After a completed chat, a single-line owner message starting with an explicit remember/save phrase in Arabic or English may produce a save suggestion. Never extract assistant assertions or attachment contents. Owner chooses an exact workspace, edits and classifies the fact, and explicitly approves save. Existing owner-authored fact schema, data and limits unchanged. Normalized exact duplicates are blocked in this new save flow; no semantic contradiction detection. Secret-pattern and long-token filters are conservative heuristics, not comprehensive secret detection or encryption.

Smart memory in Codex menu can rank existing facts for a nonempty draft using normalized Arabic/English word overlap, scoped to the explicitly selected workspace. At most four results; the existing 2400-character context budget may omit a record. Exact preview and selection before appending, no auto-send. Combined draft <=4000 characters. No insertion into slash commands, app-owned GMGN snapshots, attachment drafts, unresolved turns or changed draft. No server/API/model calls for ranking. Context remains ordinary editable user text, not a privilege grant; existing tool policies remain unchanged. No new permissions. Existing market research memory untouched. Store read/compare/save operations now synchronized within the Android process.

## Verification
23 pure Kotlin/JVM smoke checks executed and passed. Git blob hashes of all four compiled files matched branch sources:
- AutomaticMemoryRules.kt e92d40d88f76758dbd501dbe67869e2aa54a4255
- AutomaticMemorySmoke.kt b44c7bfde9b802b77c82339830d03eaa69d85ed9
- ProjectMemoryRules.kt f4b7361ec78420a4e90491095c966b4b4a0e6ad0
- ChatPresentation.kt da1eeca9f0260b08e906f8c671a7cc56c5b1383a

Reproduce from repository root:
```sh
kotlinc app/src/main/java/com/nexus/os/{AutomaticMemoryRules,ProjectMemoryRules,ChatPresentation}.kt tools/qa/AutomaticMemorySmoke.kt -include-runtime -d /tmp/nexus-auto-memory.jar
java -jar /tmp/nexus-auto-memory.jar
```

Full checkout failed DNS in editing environment. No Android APK build, Compose/storage instrumentation, full Python regressions, or new phone acceptance yet. No release promotion or automatic merge.

Phone acceptance: type and send a harmless explicit remember message; confirm a suggestion appears, select workspace, edit and approve save. Verify duplicate rejection, persistence, scoped relevance from a draft, preview and manual insertion, no automatic send, no insertion into attachment or slash command drafts, no unrelated workspace data, no suggestion for ordinary assistant claims or synthetic secret examples. Verify existing keyboard, chats, attachments, chart, GMGN and Shrine remain functional. Future work: scoped user opt-in automatic context, provenance-linked proposals, contradiction review and memory backup, after this acceptance.
