#!/usr/bin/env bash
# Explicitly started, no automatic installs or global Termux changes.
set -euo pipefail
cd "$HOME/nexus-builder/workspace/nexus-os"
export CODEX_HOME="$HOME/nexus-builder/codex-lab"
export NEXUS_AUTOTRADE_ENABLED=1
export NEXUS_SHRINE_LIVE_ENABLED=1
export NEXUS_GMGN_ENABLED=1
export NEXUS_PERSISTENT_PAIRING=1
export NEXUS_CHAT_MARKET_READS=1
# Owner's on-demand public X policy; saved Guardian grant remains mandatory.
# Set either flag to 0 to disable. Never enable automatic polling here.
export NEXUS_SOCIAL_ENABLED="${NEXUS_SOCIAL_ENABLED:-1}"
export NEXUS_CHAT_SOCIAL_READS="${NEXUS_CHAT_SOCIAL_READS:-1}"
key="$HOME/nexus-builder/connection-data/pairing.key"
if [[ ! -e "$key" ]]; then
    python3 tools/nexus_pairing.py init
fi
# Explicit opt-in; Termux wake lock is shared by its sessions.
if [[ "${NEXUS_TERMUX_WAKE_LOCK:-0}" == 1 ]]; then
    if command -v termux-wake-lock >/dev/null && termux-wake-lock; then
        printf '%s\n' "Termux wake lock acquired; release with termux-wake-unlock when finished."
    else
        printf '%s\n' "Termux wake lock unavailable; check battery settings." >&2
    fi
fi
exec python3 -u tools/nexus_chat_v3.py
