#!/usr/bin/env bash
# Settings preference core tests (pure Java, no Android SDK needed).
# If ANDROID_JAR points to a framework jar, also compile the Android-facing settings code against it.
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
OUT="$(mktemp -d)"
trap 'rm -rf "$OUT"' EXIT
PURE=$(find "$ROOT/settings/src/com/melodix/settings/prefs" "$ROOT/settings/src/com/melodix/settings/events" "$ROOT/settings/src/com/melodix/settings/system" -name '*.java' ! -name 'AndroidPrefStore.java')
javac -encoding UTF-8 --release 8 -nowarn -d "$OUT" $PURE $(find "$ROOT/settings/test" -name '*.java') 2>/dev/null
java -cp "$OUT" com.melodix.settings.prefs.PreferencesTest
java -cp "$OUT" com.melodix.settings.events.EventLogTest
java -cp "$OUT" com.melodix.settings.system.StorageInfoTest
java -cp "$OUT" com.melodix.settings.prefs.BehaviourTest
if [[ -n "${ANDROID_JAR:-}" ]]; then
  javac -encoding UTF-8 --release 8 -nowarn -classpath "$ANDROID_JAR" -d "$OUT/android" $(find "$ROOT/settings/src" -name '*.java')
  echo "android compile (API jar: $ANDROID_JAR): OK"
fi
