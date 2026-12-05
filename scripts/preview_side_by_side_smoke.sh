#!/usr/bin/env bash
# Real Android check of a built Preview APK, without any Spotify account:
#  1. the normal app (com.melodix.music) and the Preview (com.melodix.music.preview) install side by side;
#  2. the new Preview installs as an update over the previous one (same signer, higher versionCode), data kept;
#  3. cold start and relaunch: no crash, screenshots, WebView page state read through DevTools.
# Usage: preview_side_by_side_smoke.sh <normal.apk> <previous-preview.apk> <new-preview.apk>
# Fails (exit 1) on an install/update refusal, a missing package, a wrong versionCode or a crash of the Preview.
set -u
normal=$1 previous=$2 new=$3
pkg=com.melodix.music.preview
out=smoke-evidence; mkdir -p "$out"
fail() { echo "FAIL: $*" | tee -a "$out/result.txt"; exit 1; }
ok() { echo "OK: $*" | tee -a "$out/result.txt"; }
vc() { adb shell dumpsys package "$1" | grep -m1 -oE 'versionCode=[0-9]+' | cut -d= -f2; }
sha256sum "$normal" "$previous" "$new" > "$out/apks.sha256"

adb install -r -g "$normal" > "$out/install-normal.txt" 2>&1 || fail "normal app install: $(cat "$out/install-normal.txt")"
adb install -r -g "$previous" > "$out/install-previous.txt" 2>&1 || fail "previous Preview install: $(cat "$out/install-previous.txt")"
before=$(vc $pkg)
# A marker in the Preview's private storage: an in-place update must keep it (an uninstall/reinstall would not).
adb shell "run-as $pkg sh -c 'mkdir -p files && echo kept > files/smoke-marker'" > "$out/run-as.txt" 2>&1 || true
adb install -r -g "$new" > "$out/install-update.txt" 2>&1 || fail "update over the previous Preview refused: $(cat "$out/install-update.txt")"
after=$(vc $pkg)
adb shell pm list packages | tr -d '\r' | grep -E 'com\.melodix\.' | sort > "$out/packages.txt"
grep -qx 'package:com.melodix.music' "$out/packages.txt" || fail "normal app missing after the Preview install"
grep -qx "package:$pkg" "$out/packages.txt" || fail "Preview missing"
ok "side by side: $(tr '\n' ' ' < "$out/packages.txt")"
{ [ -n "$before" ] && [ -n "$after" ] && [ "$after" -gt "$before" ]; } || fail "versionCode $before -> $after"
ok "update in place: versionCode $before -> $after"
marker=$(adb shell run-as $pkg cat files/smoke-marker 2>/dev/null | tr -d '\r')
if [ "$marker" = kept ]; then ok "app data kept across the update"; else echo "INFO: data marker not readable (run-as: $marker)" | tee -a "$out/result.txt"; fi
adb shell dumpsys package $pkg | grep -E 'versionCode|versionName|firstInstallTime|lastUpdateTime' > "$out/preview-package.txt"

probe() { # WebView page state through DevTools (read-only), or a note that DevTools is unavailable.
  local pid; pid=$(adb shell pidof "$pkg" | tr -d '\r')
  [ -n "$pid" ] || { echo "no process" > "$out/dom-$1.json"; return; }
  adb forward tcp:9222 localabstract:webview_devtools_remote_"$pid" >/dev/null 2>&1 || true
  curl -s --max-time 5 http://127.0.0.1:9222/json > "$out/devtools-$1.json" || echo "devtools unavailable" > "$out/devtools-$1.json"
  node scripts/devtools_eval.js > "$out/dom-$1.json" 2>&1 || true
  adb forward --remove tcp:9222 >/dev/null 2>&1 || true
}
adb logcat -c
adb shell am start -W -n "$pkg/com.melodix.music.MainActivity" > "$out/am-start-cold.txt"
grep -E 'TotalTime|WaitTime' "$out/am-start-cold.txt" | tee -a "$out/result.txt"
prev=0
for t in 3 10 25 45; do
  sleep $((t - prev)); prev=$t
  adb exec-out screencap -p > "$out/preview-cold-${t}s.png"
  probe "cold-${t}s"
done
devtools() { # $@ = devtools_survey.js arguments, run against the Preview's WebView
  local pid; pid=$(adb shell pidof "$pkg" | tr -d '\r'); [ -n "$pid" ] || { echo "no process"; return; }
  adb forward tcp:9222 localabstract:webview_devtools_remote_"$pid" >/dev/null 2>&1 || true
  node scripts/devtools_survey.js "$@" 2>&1 || true
  adb forward --remove tcp:9222 >/dev/null 2>&1 || true
}
# Login screens as the WebView really receives them (structure only, no input typed, nothing submitted).
devtools survey > "$out/survey-login.json"
adb exec-out uiautomator dump /dev/tty > "$out/ui-login.xml" 2>/dev/null || true
# DevTools gives page coordinates; the WebView itself starts lower on screen (its bounds from the UI dump).
wv=$(grep -oE 'class="android.webkit.WebView"[^>]*bounds="\[[0-9]+,[0-9]+\]' "$out/ui-login.xml" | head -1 | grep -oE '\[[0-9]+,[0-9]+\]$' | tr -d '[]')
wx=${wv%%,*}; wy=${wv##*,}; echo "webview origin: ${wv:-unknown}" >> "$out/result.txt"
xy=$(devtools rect 'a.fuckd'); echo "classic link (page px): $xy" >> "$out/result.txt"
if [ -n "$wv" ] && [ "${xy:-none}" != none ] && [ "$xy" != "no process" ]; then
  adb shell input tap $(( ${xy% *} + wx )) $(( ${xy#* } + wy )); sleep 12
  adb exec-out screencap -p > "$out/preview-classic-login.png"
  devtools survey > "$out/survey-classic.json"
  adb shell input keyevent 4; sleep 4
fi
adb shell am force-stop $pkg; sleep 2
adb shell am start -W -n "$pkg/com.melodix.music.MainActivity" > "$out/am-start-relaunch.txt"; sleep 20
adb exec-out screencap -p > "$out/preview-relaunch-20s.png"; probe relaunch-20s
# The normal app still starts beside it.
adb shell monkey -p com.melodix.music -c android.intent.category.LAUNCHER 1 > /dev/null 2>&1; sleep 15
adb exec-out screencap -p > "$out/normal-app-15s.png"
if adb shell pidof com.melodix.music > /dev/null; then ok "normal app process started"; else echo "INFO: normal app process not found" | tee -a "$out/result.txt"; fi
adb logcat -d > "$out/logcat-all.txt"
adb logcat -d -b crash > "$out/crash.txt"
grep -E "MelodixWeb|chromium|Console|CONSOLE" "$out/logcat-all.txt" > "$out/logcat-web.txt" || true
if grep -qE "Process: $pkg(,|$| )" "$out/crash.txt" || grep -qE "ANR in $pkg" "$out/logcat-all.txt"; then
  fail "Preview crash or ANR (see crash.txt)"
fi
ok "no crash or ANR of $pkg"
# Native screens with synthetic rows (test-only instrumentation, network off). Informative: not a verdict.
if [ -n "${MELODIX_PREVIEW_KEYSTORE_B64:-}" ]; then
  mkdir -p "$out/tour"
  if bash scripts/glass-tour/run-glass-tour.sh "$out/tour" > "$out/tour-log.txt" 2>&1; then
    echo "INFO: glass tour done: $(grep -o 'GLASS_TOUR_DONE.*' "$out/tour/tour-result.txt" | head -c 600)" >> "$out/result.txt"
  else
    echo "INFO: glass tour did not complete (see tour-log.txt)" >> "$out/result.txt"
  fi
  adb logcat -d -b crash > "$out/tour/crash-after-tour.txt" || true
fi
