---
name: nexus-codex-integration
description: Implement and verify Codex CLI or App Server integration, authentication, events and approvals.
---

# nexus-codex-integration

Discover installed version, platform and supported options without reading tokens. Consult version-matched official docs at https://developers.openai.com/codex/ and upstream https://github.com/openai/codex. Verify stdio initialization against that version, auth status without printing credentials, then one scoped task in a disposable directory. Check cancel, process exit, timeouts, approval enforcement and denied operations. No unrestricted execution endpoint; do not bypass sandbox failures. Report CLI availability, handshake, authentication and actual task results separately.
