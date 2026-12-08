# Nexus Core — owner device acceptance
Date: 2026-12-08.
Candidate referenced by the supplied QA instructions: 1db7e16759fd41c41742813dd5e2e324642cd2b4 (PR #42).
Evidence source: owner-submitted device checklist, not independently captured telemetry.
All ten owner-reported checks passed:
- Codex connection
- Existing conversations
- Background operation
- Android force-stop
- Partial reply recovery
- Session status reconciliation
- Bridge restart
- GMGN
- Shrine Live
- Recovery backup inspection

The owner reports 10/10. The device report does not include raw build/test logs, APK digest, signer comparison, performance measurements, actual installed commit attestation or destructive restore evidence. Recovery acceptance means the requested export/inspection check, not independently verified restoration. No proof of uninterrupted background operation or remote Codex turn resumption. Preserve the reported working candidate as the next development reference; no merge or production promotion implied.
Next: separate branch for scoped, local project memory and workspaces, initially explicit owner-managed facts with provenance, bounded retrieval and no automatic ingestion of credentials or market data. Existing trading research memory remains separate.
