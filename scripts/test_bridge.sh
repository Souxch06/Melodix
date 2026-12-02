#!/usr/bin/env bash
# Bridge router tests (pure Java). Compiles the settings, events and library modules it depends on.
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
OUT="$(mktemp -d)"
trap 'rm -rf "$OUT"' EXIT
SRC=$(find "$ROOT/library/src" "$ROOT/bridge/src" "$ROOT/settings/src/com/melodix/settings/prefs" "$ROOT/settings/src/com/melodix/settings/events" -name '*.java' ! -name 'AndroidPrefStore.java' ! -name 'NativeHooks.java')
javac -encoding UTF-8 --release 8 -nowarn -d "$OUT" $SRC "$ROOT/bridge/test/com/melodix/bridge/BridgeRouterTest.java" 2>/dev/null
java -cp "$OUT" com.melodix.bridge.BridgeRouterTest
