#!/usr/bin/env bash
# Compiles the Melodix Java modules (settings + events, library, bridge) into one DEX for the Preview APK.
#   ANDROID_JAR  framework jar to compile against (CI: $ANDROID_HOME/platforms/android-36/android.jar)
#   D8           d8 command (CI: "$build_tools/d8"); if unset, R8_JAR must point to r8.jar (java -cp r8.jar D8)
#   $1           output directory; the DEX is written there as classes.dex
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
OUT="${1:?usage: build_modules_dex.sh OUTPUT_DIR}"
: "${ANDROID_JAR:?set ANDROID_JAR}"
mkdir -p "$OUT/classes" "$OUT/dex"
javac -encoding UTF-8 --release 8 -nowarn -classpath "$ANDROID_JAR" -d "$OUT/classes" \
  $(find "$ROOT/settings/src" "$ROOT/library/src" "$ROOT/bridge/src" -name '*.java')
mapfile -t CLASSES < <(find "$OUT/classes" -name '*.class')
if [[ -n "${D8:-}" ]]; then
  "$D8" --release --min-api 24 --lib "$ANDROID_JAR" --output "$OUT/dex" "${CLASSES[@]}"
else
  : "${R8_JAR:?set D8 or R8_JAR}"
  java -cp "$R8_JAR" com.android.tools.r8.D8 --release --min-api 24 --lib "$ANDROID_JAR" --output "$OUT/dex" "${CLASSES[@]}"
fi
test -s "$OUT/dex/classes.dex"
echo "modules DEX: $OUT/dex/classes.dex ($(stat -c %s "$OUT/dex/classes.dex") bytes, ${#CLASSES[@]} classes)"
