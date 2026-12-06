#!/usr/bin/env bash
# Explicitly started, no automatic installs or global Termux changes.
set -euo pipefail
cd "$HOME/nexus-builder/workspace/nexus-os"
export CODEX_HOME="$HOME/nexus-builder/codex-lab"
export NEXUS_AUTOTRADE_ENABLED=1
export NEXUS_GMGN_ENABLED=1
export NEXUS_PERSISTENT_PAIRING=1
exec python3 tools/nexus_chat_v3.py
