#!/usr/bin/env bash
# Run from a dedicated Nexus candidate checkout. No install or bridge restart.
set -euo pipefail
BASE="$HOME/nexus-builder"
ROOT="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/../.." && pwd -P)"
cd "$ROOT"
export JAVA_HOME="$PREFIX/lib/jvm/java-17-openjdk"
export ANDROID_HOME="$BASE/android-sdk"
export ANDROID_SDK_ROOT="$ANDROID_HOME"
export GRADLE_USER_HOME="$BASE/cache/gradle"
export PATH="$JAVA_HOME/bin:$PATH"
GRADLE="$BASE/tools/gradle-8.9/bin/gradle"
for path in "$JAVA_HOME/bin/java" "$GRADLE" "$PREFIX/bin/aapt2"; do
    [[ -x "$path" ]] || { printf 'Missing executable: %s\n' "$path" >&2; exit 1; }
done
[[ -d "$ANDROID_HOME/platforms/android-35" ]] || { echo 'Android SDK 35 missing' >&2; exit 1; }
command -v apksigner >/dev/null
[[ -d "$HOME/storage/downloads" ]] || { echo 'Downloads access missing' >&2; exit 1; }
[[ -z "$(git status --porcelain --untracked-files=no)" ]] || { echo 'Tracked checkout changes: stop' >&2; exit 1; }
SHA="$(git rev-parse HEAD)"
printf 'Candidate: %s\n' "$SHA"
python -m unittest discover -s tools -p 'test_nexus_turn_ledger.py'
python -m unittest discover -s tools -p 'test_nexus_chat_v3.py'
python -m unittest discover -s tools -p 'test_nexus*.py'
"$GRADLE" :app:assembleDebug --daemon --parallel --build-cache --no-watch-fs --max-workers=3 \
    -Pandroid.aapt2FromMavenOverride="$PREFIX/bin/aapt2" \
    -Pkotlin.compiler.execution.strategy=in-process '-Dorg.gradle.jvmargs=-Xmx2048m -Dfile.encoding=UTF-8'
APK="$ROOT/app/build/outputs/apk/debug/app-debug.apk"
[[ -s "$APK" ]]
apksigner verify --print-certs "$APK"
OUT="$HOME/storage/downloads/NexusOS-Core-QA-${SHA:0:8}.apk"
cp -- "$APK" "$OUT"
sha256sum "$OUT"
printf 'QA APK only (not installed): %s\n' "$OUT"
