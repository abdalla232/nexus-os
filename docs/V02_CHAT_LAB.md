# V0.2 local chat lab (not production)
Status: implementation candidate, not yet built or run on reference phone.
V0.1 was built and installed by the owner on Redmi Note 13 Pro+ 5G; the owner also reported successful Codex 0.174.0 stdio handshake and live text turn. This new adapter is not yet verified.

Architecture: Compose screen -> HTTP loopback 127.0.0.1:18765 -> manually started Python adapter -> Codex App Server stdio. Random per-run bearer token; no token saved in app preferences or Git. Only authenticated health and text chat routes, no raw RPC or shell endpoint. Single request at a time; bounded input, output and turn time. Each message starts a new ephemeral thread, no conversation history/resume yet. Android INTERNET permission is required for loopback; network security config permits cleartext only to 127.0.0.1, not external domains. This is not mutual authentication or an Android UID security boundary. A malicious local process could impersonate the port; never send sensitive prompts or use on untrusted devices. Stop bridge when not testing.

Use a separate Codex lab profile under ~/nexus-builder/codex-lab and authenticate it directly; do not copy credentials from existing projects or use original profile. Read-only and never-approve requests are defense in depth, not verified Android sandbox enforcement; tool item rejection may occur after a tool started. Use harmless prompts only. No Forge, Guardian, Recovery, arbitrary commands, real project access or autonomous modifications. Production requires independently packaged runtime and authenticated IPC with separate UIDs.

Run manually:
```sh
export CODEX_HOME="$HOME/nexus-builder/codex-lab"
mkdir -p "$CODEX_HOME"
chmod 700 "$CODEX_HOME"
codex login
cd "$HOME/nexus-builder/workspace/nexus-os"
python tools/nexus_chat_lab.py
```
Enter printed token in app; Connect, then send a harmless text prompt. Keep terminal open; Ctrl+C stops service. Don't share token. Use same debug signing key as V0.1 to update in place. V0.1 branch stays unchanged. Test unauthenticated health returns 401, wrong token fails, correct token connects, Arabic and English response streams, bridge shutdown disconnects, and no existing projects touched. Build/install and device verification pending.

Performance: owner prefers performance-first. Trial build profile 2 GiB Gradle heap, 3 workers, cache and daemon; do not run two builds simultaneously. Remove refresh-dependencies after successful download. Stop idle daemon if memory pressure. No forced clocks or thermal bypass. This does not change existing global Gradle settings.
