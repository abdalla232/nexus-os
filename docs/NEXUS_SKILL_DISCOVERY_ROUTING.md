# Nexus Skill Discovery and Routing V1
2026-12-08. Based on Skills Manager V2 d8395d0a366065d7434da9dbd859e6ac09fd018b. The last reported phone acceptance was the earlier attachments candidate; newer stages await device validation.

## Discovery
Existing explicit chat install command accepts a public GitHub repository root link and opens Skills with link prefilled. Owner taps Discover skills. Authenticated POST /skills/discover uses the existing shared lock. Three bounded public GitHub REST metadata reads resolve default branch, commit, tree SHA, then recursive tree. No credentials, clones, arbitrary hosts, redirects, scripts or dependency downloads. Return up to 30 sorted valid SKILL.md paths pinned to the same commit. Report truncation, result cap and skipped unsupported paths/modes. 2 MiB per JSON response cap, bounded socket timeout and deadline checks; GitHub rate limits/network failures may prevent discovery. Large repos may require a direct pinned skill link. Select a single result and use existing preview/review/save flow. The returned path is not an installed package.

## Routing
Load approved installed-skill registry on entering chat; only name, description, key and enabled flag retained for ranking. Debounce draft changes by 350 ms. Deterministic local Arabic/English normalized keyword overlap, weight name matches above description matches, at most three ranked candidates; show highest-ranked suggestion. Ignore disabled skills, blank/unrelated queries, commands, GMGN snapshot envelopes, existing skill-reference draft marker and heuristic secret patterns. Attachment drafts excluded. Tap opens Skills and revalidates selected key against current enabled registry before displaying review. Existing exact excerpt and explicit Send gates remain. No model call for ranking, no automatic transmission, no native CLI install, no execution or authority grant. Only approved external instruction registry is ranked; built-in or imported skills remain manually selectable. Keyword matching is not semantic understanding. No new permission or trading change.

## Evidence
Six isolated Python unit tests ran successfully (0.001 s); 12 pure Kotlin smoke checks passed. All compiled source/test blobs matched the GitHub branch.
- nexus_skill_discovery.py 4299e8db7b9afeb8ae6445fc4c7715e00d5093fc
- test_nexus_skill_discovery.py a96e257a4e8e6b554515e84897a5820dda59479c
- nexus_skill_preview.py d99c7181e0477bb63879fe8f29449679962ff22e
- SkillRouting.kt a78cb5307c79d04f95f97582ea1505bea55dd73a
- SkillRoutingSmoke.kt baeb1728c8e3cd36abfab325ac639a5df5639ada
- AutomaticMemoryRules.kt e92d40d88f76758dbd501dbe67869e2aa54a4255
- ProjectMemoryRules.kt f4b7361ec78420a4e90491095c966b4b4a0e6ad0
- ChatPresentation.kt da1eeca9f0260b08e906f8c671a7cc56c5b1383a

Reproduce:
```sh
python -m unittest discover -s tools -p 'test_nexus_skill_discovery.py'
kotlinc app/src/main/java/com/nexus/os/{SkillRouting,AutomaticMemoryRules,ProjectMemoryRules,ChatPresentation}.kt tools/qa/SkillRoutingSmoke.kt -include-runtime -d /tmp/nexus-skill-routing.jar
java -jar /tmp/nexus-skill-routing.jar
```
Discovery uses mocked API responses in tests. Actual GitHub connectivity and REST responses were not tested; full checkout failed DNS. No Android build, full regression suite, HTTP integration or device QA. Updated bridge required. No release promotion.

## Acceptance
Build separate candidate and verify signer. Stop existing idle bridge and start matching checkout. Paste a harmless public repo root via chat install command; explicit Discover, select pinned result, preview, approve and persist. Check empty, partial, oversized and unavailable repository states. Write a relevant task and confirm suggestion, disable skill and revisit chat to verify absence. Verify review before draft insertion, no auto-send, no changes to attachment/command/market flows. Next: reviewed package/dependency manifest and scoped runtime activation before MCP registry expansion.
