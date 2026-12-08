# Nexus Skills Manager V1
2026-12-08. Based on automatic-memory candidate 5cf0aaa89ecdb1c03bbc0fa8c402e656843ccb2c. Automatic Memory's Android acceptance has not been separately reported. No stable branch promotion.

## Scope
Replace the old read-only Skills list screen with a searchable native catalog combining the six existing project-local allowlisted skills and local library items of kind Skill. Project metadata and instructions come from the matching authenticated Termux bridge on demand; library content can be reviewed offline. Existing library import remains the way to save a UTF-8 skill document (12 items, up to 32 KiB each); not an agent-runtime installation. No fetching arbitrary remote URLs, downloading dependencies, global installation, executing skill scripts, registering MCP servers or modifying permissions.

GET /skills/registry returns bounded metadata only (id, availability, description, manual-only flag, bytes and SHA-256). POST /skills/detail accepts exactly id and the reviewed catalog SHA-256. Resolve only the fixed project skill IDs under the running checkout's .agents/skills; reject symlink directories/files, nonregular files, oversized (>64 KiB), invalid UTF-8 and control characters. No arbitrary paths or network reads. Digest mismatch requires catalog refresh. Metadata is a minimal single-line display parser, not general YAML or a full Agent Skills manifest validator. Android checks returned content digest again before preview.

Review full original text; explicitly select an exact excerpt up to 2400 characters (short documents prefilled). Confirm review to append to existing ordinary draft or create an editable task draft. Combined draft <=4000 chars. No insertion into slash commands, app-owned GMGN snapshots, attachment drafts or unresolved/active requests. Final send remains separate. These are owner-reviewed user-context instructions, not a privileged tool grant or hard prompt-injection sandbox. Existing Guardian and action rules stay in force; never trust third-party instructions blindly. gpt-taste remains manual only. No automatic skill routing, loading referenced resources, tool execution, dependency install or dynamic MCP discovery yet.

## Evidence
Six isolated Python unit tests executed and passed (0.009 s on Linux). Exact source/test Git blob hashes checked against the locally executed files:
- nexus_skill_registry.py 9f4c86a709e85bfb84eace09f8ba6d730faaab1e
- test_nexus_skill_registry.py 54f82e210eb45bd6980ad0c9c1062ed1036ff28a
Reproduce: python -m unittest discover -s tools -p 'test_nexus_skill_registry.py'
Tests cover metadata/missing status, exact content/digest change, malformed/path requests, file and directory symlinks, invalid content, oversized and nonregular files. No Android build, HTTP integration, full regressions, or device acceptance in this increment. Match updated Android and bridge; old bridge lacks the new endpoints.

## Phone acceptance
Build in separate candidate worktree; verify signer before installation. Restart bridge from same checkout after stopping active jobs. Open Skills; verify project catalog, search, full preview, digest, manual-only label and missing/error handling. Import a harmless short SKILL.md via My Library and review offline. Verify exact excerpt selection for large skills, explicit review, draft insertion (no auto-send), no overwrite of existing draft, size/command/attachment/unresolved guards, and unchanged Codex, memory, market, jobs, keyboard and attachments. Skill execution and installation are not claimed. Next: typed capabilities and MCP registry, after phone acceptance.
