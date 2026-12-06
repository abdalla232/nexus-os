#!/usr/bin/env bash
set -euo pipefail
cd "$HOME/nexus-builder/workspace/nexus-os"
umask 077
dir="$HOME/.shortcuts"
mkdir -p "$dir"
test ! -L "$dir"
path="$dir/Nexus-Bridge"
# Do not replace an existing shortcut.
(set -o noclobber; printf '#!%s/bin/bash\nexec "%s/bin/bash" "$HOME/nexus-builder/workspace/nexus-os/tools/start_nexus_bridge.sh"\n' "$PREFIX" "$PREFIX" > "$path")
chmod 700 "$path"
printf '%s\n' "Shortcut created. Refresh Termux:Widget and select Nexus-Bridge."
