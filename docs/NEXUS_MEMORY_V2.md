# Nexus Memory V2

Smart Memory now searches within one explicitly selected workspace, supports optional search text and category filtering, ranks lexical matches by matching terms then recency, suppresses normalized duplicates, and shows up to eight results. No embeddings or model call. Potential secrets are excluded by the existing heuristic; this is not comprehensive secret detection.

Select at most four records explicitly. The exact preview packs whole selected records in relevance order within both the 2400-character context limit and the remaining 4000-character draft budget. Omitted records are disclosed. Slash commands and GMGN snapshots are excluded from smart context insertion. Nothing is sent or saved without the owner's action. Existing explicit memory-save workflow and storage schema are preserved. No automatic synchronization with server goals, knowledge files or other projects is introduced.

## Validation

Added `tools/qa/MemoryV2Smoke.kt` with 16 assertions covering scope, categories, Arabic normalization, duplicate suppression, secret heuristics, selection and context budgets. Existing memory smoke fixtures remain applicable. Neither the new fixture nor the Android build was executed in this session. Device validation remains pending, including prior stacked UI and workflow changes.

## Device acceptance

Open a normal chat draft, select Smart Memory, choose a workspace, search and filter, select records, review exact context, append, and manually send only if desired. Verify other workspace records are not offered and no records are saved or sent automatically. Check that long drafts show omitted context and that command drafts cannot receive smart memory context.
