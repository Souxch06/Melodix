#!/usr/bin/env bash
# Test-only: build the GlassTour instrumentation, sign it with the Preview key (an instrumentation must share
# the target's signer), run it on the already installed Preview with the network off, pull the screenshots.
# The instrumentation APK and the key never leave $work (deleted on exit); only PNGs and the result are kept.
set -Eeuo pipefail
: "${ANDROID_HOME:?}" "${MELODIX_PREVIEW_KEYSTORE_B64:?}" "${MELODIX_PREVIEW_KEYSTORE_PASSWORD:?}"
key_pass=${MELODIX_PREVIEW_KEY_PASSWORD:-$MELODIX_PREVIEW_KEYSTORE_PASSWORD}
out=${1:?output dir}; mkdir -p "$out"
base="$(cd "$(dirname "$0")" && pwd)"; work="$(mktemp -d)"; trap 'rm -rf "$work"' EXIT
umask 077
platform=$(ls -d "$ANDROID_HOME"/platforms/android-* | sort -V | tail -1)
tools=$(ls -d "$ANDROID_HOME"/build-tools/* | sort -V | tail -1)
echo "platform=$(basename "$platform") build-tools=$(basename "$tools")" > "$out/tour-toolchain.txt"
printf '%s' "$MELODIX_PREVIEW_KEYSTORE_B64" | base64 --decode > "$work/preview.jks"
mkdir -p "$work/classes" "$work/dex"
javac -encoding UTF-8 -source 8 -target 8 -classpath "$platform/android.jar" -d "$work/classes" "$base/GlassTour.java" 2> "$out/tour-javac.txt"
(cd "$work/classes" && jar cf "$work/tour.jar" .)
"$tools/d8" --min-api 24 --lib "$platform/android.jar" --output "$work/dex" "$work/tour.jar"
"$tools/aapt" package -f -M "$base/AndroidManifest.xml" -I "$platform/android.jar" -F "$work/unsigned.apk"
(cd "$work/dex" && zip -q "$work/unsigned.apk" classes.dex)
"$tools/zipalign" -f 4 "$work/unsigned.apk" "$work/aligned.apk"
KP=$MELODIX_PREVIEW_KEYSTORE_PASSWORD KEYP=$key_pass "$tools/apksigner" sign --ks "$work/preview.jks" --ks-key-alias MELODIX_PREVIEW \
  --ks-pass env:KP --key-pass env:KEYP --out "$work/tour.apk" "$work/aligned.apk"
# Offline and from a clean state: nothing from Spotify can redraw the screens under the synthetic rows.
adb shell svc wifi disable || true; adb shell svc data disable || true; sleep 3
adb shell dumpsys connectivity | tr -d '\r' | grep -m1 -E 'Active default network' > "$out/tour-network.txt" || true
adb shell pm clear com.melodix.music.preview > /dev/null
# pm clear also revokes what "install -g" granted: grant it again, as a user who allowed the prompts would have.
for p in BLUETOOTH_CONNECT POST_NOTIFICATIONS; do adb shell pm grant com.melodix.music.preview android.permission.$p 2> /dev/null || true; done
adb install -r "$work/tour.apk" > /dev/null
adb shell am instrument -w -r com.melodix.glasstour/.GlassTour | tr -d '\r' > "$out/tour-result.txt" || true
grep -E 'GLASS_TOUR_(DONE|FAIL)' "$out/tour-result.txt" || tail -20 "$out/tour-result.txt"
for f in $(adb shell ls /sdcard/Android/data/com.melodix.music.preview/files/ 2>/dev/null | tr -d '\r' | grep '^glass-tour-'); do
  adb pull "/sdcard/Android/data/com.melodix.music.preview/files/$f" "$out/$f" > /dev/null || true
done
adb uninstall com.melodix.glasstour > /dev/null || true
adb shell svc wifi enable || true; adb shell svc data enable || true
grep -q GLASS_TOUR_DONE "$out/tour-result.txt"
