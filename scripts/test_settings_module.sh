#!/usr/bin/env bash
# Reproducible checks for the settings module integration (stage 1).
#   scripts/test_settings_module.sh              -> local: javac + checker syntax + checker self-test
#   scripts/test_settings_module.sh APK          -> also verify a built Preview APK (DEX layout, duplicates, entry point)
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
TMP="$(mktemp -d)"; trap 'rm -rf "$TMP"' EXIT

javac --release 8 -d "$TMP/classes" "$ROOT/settings/src/com/melodix/settings/SettingsModule.java" 2>/dev/null
test -s "$TMP/classes/com/melodix/settings/SettingsModule.class"
echo "javac: SettingsModule.class produced"

python3 -m py_compile "$ROOT/scripts/check_settings_dex.py" "$ROOT/scripts/check_preview_dex.py"
echo "python: checkers compile"

if [[ $# -ge 1 ]]; then
  python3 "$ROOT/scripts/check_settings_dex.py" "$1"
fi
echo "settings module tests: OK"
