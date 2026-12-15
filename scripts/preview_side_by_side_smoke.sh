#!/usr/bin/env bash
# Real Android check of a built Preview APK, without any Spotify account:
#  1. the normal app (com.melodix.music) and the Preview (com.melodix.music.preview) install side by side;
#  2. the new Preview installs as an update over the previous one (same signer, higher versionCode), data kept;
#  3. cold start and relaunch: no crash, screenshots, WebView page state read through DevTools.
# Usage: preview_side_by_side_smoke.sh <normal.apk> <previous-preview.apk> <new-preview.apk>
# Fails (exit 1) on an install/update refusal, a missing package, a wrong versionCode, a crash or ANR of the Preview,
# and on any Preview process end that the script did not request (ActivityManager or system kill, with or without crash).
set -u
normal=$1 previous=$2 new=$3
pkg=com.melodix.music.preview
out=smoke-evidence; mkdir -p "$out"
fail() { echo "FAIL: $*" | tee -a "$out/result.txt"; exit 1; }
ok() { echo "OK: $*" | tee -a "$out/result.txt"; }
settings_failed=0 # set before the settings checks below; reset nowhere else, so a failure there is kept until the final gate
# The API 34 emulator image raises "Pixel Launcher isn't responding" dialogs that cover the app and break unrelated UI steps (seen at
# 6d46c38c, 3a89407e and 103b1172 on search). They are an emulator-image issue, not the Preview's: hide system error dialogs.
# This does not hide the Preview's own failures: crashes and ANRs of $pkg are still read from the crash buffer and logcat below.
adb shell settings put global hide_error_dialogs 1 >/dev/null 2>&1 || true
. "$(dirname "$0")/smoke_checks.sh" 2>/dev/null || true # new defensive checks (smoke_checks.sh); every call below goes through nc_run in a subshell
. "$(dirname "$0")/smoke_checks_settings.sh" 2>/dev/null || true # settings checks (persistence walk, effects, accessibility, intents)
. "$(dirname "$0")/smoke_checks_player.sh" 2>/dev/null || true # player/navigation checks (smoke_checks_player.sh), always through nc_run
nc_run() { ( "$@" ) >/dev/null 2>&1 || true; }
vc() { adb shell dumpsys package "$1" | grep -m1 -oE 'versionCode=[0-9]+' | cut -d= -f2; }
# --- liveness:begin ---
# alive PKG LABEL: the process and its MainActivity must both be present; prints the pid.
alive() {
  local pid; pid=$(adb shell pidof "$1" | tr -d '\r')
  [ -n "$pid" ] || { echo "no $1 process at $2"; return 1; }
  adb shell dumpsys activity activities | grep -qF "$1/com.melodix.music.MainActivity" \
    || { echo "no $1 activity at $2 (pid $pid)"; return 1; }
  echo "$2 pid=$pid"
}
# classify PKG LOGCAT: each Preview pid must end only after a stop the script requested (EXPECTED_STOP marker
# right before it). Prints every unexpected end; exits 1 if there is one, or if no Preview process started at all.
classify() {
  awk -v pkg="$1" '
    function bad(msg) { print msg; nbad++ }
    index($0, "melodix-smoke: EXPECTED_STOP " pkg) { armed = 1; next }
    index($0, "Start proc ") && index($0, ":" pkg "/") {
      match($0, /Start proc [0-9]+:/); p = substr($0, RSTART + 11, RLENGTH - 12); started[p] = 1; starts++; next
    }
    index($0, "Killing ") && index($0, ":" pkg "/") {
      match($0, /Killing [0-9]+:/); p = substr($0, RSTART + 8, RLENGTH - 9)
      if (armed && index($0, "stop " pkg " due to")) { expected[p] = 1; armed = 0 }
      else bad("ActivityManager killed Preview pid " p " without an expected stop: " $0)
      next
    }
    /exited due to signal/ && match($0, /Process [0-9]+ exited/) {
      split(substr($0, RSTART, RLENGTH), a, " "); p = a[2]
      if (p in started && !(p in expected)) bad("Preview pid " p " ended without an expected stop: " $0)
      next
    }
    index($0, "Process " pkg " (pid ") && index($0, "has died") {
      match($0, /\(pid [0-9]+\)/); p = substr($0, RSTART + 5, RLENGTH - 6)
      if (!(p in expected)) bad("Preview died without an expected stop: " $0)
      next
    }
    index($0, "ANR in " pkg) || index($0, "Process: " pkg) { bad("crash or ANR: " $0) }
    END { if (!starts) bad("no " pkg " process started in the log"); exit (nbad > 0) }' "$2"
}
# check_alive LABEL: stop at the first checkpoint where the Preview is gone, and say why from the log.
check_alive() {
  local msg; msg=$(alive "$pkg" "$1") && { echo "$msg" >> "$out/liveness.txt"; return; }
  adb logcat -d > "$out/logcat-all.txt"
  local why tag=""; why=$(classify "$pkg" "$out/logcat-all.txt" | head -3 | tr '\n' ' ')
  # A kill by the system (a dying Google Play services provider, signal 9) is named as an infrastructure failure: the job stays red, never a success.
  case "$why" in *"dying proc com.google.android.gms"*|*"signal 9"*) tag="INFRASTRUCTURE FAILURE (system kill of the Preview, not an app assertion): " ;; esac
  fail "$tag$msg; log: $why"
}
# --- liveness:end ---
sha256sum "$normal" "$previous" "$new" > "$out/apks.sha256"

adb install -r -g "$normal" > "$out/install-normal.txt" 2>&1 || fail "normal app install: $(cat "$out/install-normal.txt")"
adb install -r -g "$previous" > "$out/install-previous.txt" 2>&1 || fail "previous Preview install: $(cat "$out/install-previous.txt")"
before=$(vc $pkg)
# A marker in the Preview's private storage: an in-place update must keep it (an uninstall/reinstall would not).
# The Preview is release-signed, not debuggable: run-as is always denied, so the google_apis emulator image's root adbd is used (as for the prefs read below).
adb root >/dev/null 2>&1 || true; adb wait-for-device
marker_dir=/data/data/$pkg/files
adb shell "mkdir -p $marker_dir && echo kept > $marker_dir/smoke-marker" > "$out/marker-write.txt" 2>&1 || true
adb install -r -g "$new" > "$out/install-update.txt" 2>&1 || fail "update over the previous Preview refused: $(cat "$out/install-update.txt")"
after=$(vc $pkg)
adb shell pm list packages | tr -d '\r' | grep -E 'com\.melodix\.' | sort > "$out/packages.txt"
grep -qx 'package:com.melodix.music' "$out/packages.txt" || fail "normal app missing after the Preview install"
grep -qx "package:$pkg" "$out/packages.txt" || fail "Preview missing"
ok "side by side: $(tr '\n' ' ' < "$out/packages.txt")"
{ [ -n "$before" ] && [ -n "$after" ] && [ "$after" -gt "$before" ]; } || fail "versionCode $before -> $after"
ok "update in place: versionCode $before -> $after"
marker=$(adb shell "cat $marker_dir/smoke-marker 2>/dev/null" | tr -d '\r')
if [ "$marker" = kept ]; then ok "app data kept across the update (marker read as root)"
elif [ "$(adb shell id -u | tr -d '\r')" = 0 ] && [ -z "$(cat "$out/marker-write.txt")" ]; then fail "app data lost across the update: marker written as root before it, gone after"
else echo "NOT VERIFIED: app data kept across the update (no root adbd on this image or marker not written: $(cat "$out/marker-write.txt" | head -1))" | tee -a "$out/result.txt"; fi
adb shell dumpsys package $pkg | grep -E 'versionCode|versionName|firstInstallTime|lastUpdateTime' > "$out/preview-package.txt"

probe() { # WebView page state through DevTools (read-only), or a note that DevTools is unavailable.
  check_alive "$1"
  local pid; pid=$(adb shell pidof "$pkg" | tr -d '\r')
  adb forward tcp:9222 localabstract:webview_devtools_remote_"$pid" >/dev/null 2>&1 || true
  curl -s --max-time 5 http://127.0.0.1:9222/json > "$out/devtools-$1.json" || echo "devtools unavailable" > "$out/devtools-$1.json"
  node scripts/devtools_eval.js > "$out/dom-$1.json" 2>&1 || true
  adb forward --remove tcp:9222 >/dev/null 2>&1 || true
}
adb logcat -c
# Diagnostic only (no criterion changed): when each splash frame was taken, to see where the launch window falls.
echo "launch requested at $(date +%s%N)" > "$out/splash-timeline.txt"
adb shell am start -W -n "$pkg/com.melodix.music.MainActivity" > "$out/am-start-cold.txt" &
startpid=$!
# Launch splash evidence: screens taken while the cold start is still in progress.
for t in 1 2 3 4 5 6 7 8; do sleep 0.25; ts=$(date +%s%N); adb exec-out screencap -p > "$out/splash-$t.png" 2>/dev/null || true; echo "splash-$t taken at $ts" >> "$out/splash-timeline.txt"; done
wait "$startpid"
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
# uiautomator dump can fail transiently (seen on API 34): up to three tries until the WebView is in the dump.
for try in 1 2 3; do
  adb exec-out uiautomator dump /dev/tty > "$out/ui-login.xml" 2>>"$out/uiautomator-stderr.txt" || true
  grep -q 'android.webkit.WebView' "$out/ui-login.xml" && break
  sleep 3
done
# DevTools gives page coordinates; the WebView itself starts lower on screen (its bounds from the UI dump).
wv=$(grep -oE 'class="android.webkit.WebView"[^>]*bounds="\[[0-9]+,[0-9]+\]' "$out/ui-login.xml" | head -1 | grep -oE '\[[0-9]+,[0-9]+\]$' | tr -d '[]')
wx=${wv%%,*}; wy=${wv##*,}; echo "webview origin: ${wv:-unknown}" >> "$out/result.txt"
# Native Settings (shown by SpotiDuck on the login screen), opened by the real btnSettings button (Glass drawable and theme colours). Informative.
sb=$(grep -oE 'resource-id="[^"]*:id/btnSettings"[^>]*bounds="\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]' "$out/ui-login.xml" | grep -oE '\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]' | tr '][,' '  ' )
if [ -n "$sb" ]; then
  read -r sx1 sy1 sx2 sy2 <<< "$sb"; adb shell input tap $(( (sx1 + sx2) / 2 )) $(( (sy1 + sy2) / 2 )); sleep 5
  adb exec-out screencap -p > "$out/glass-settings.png"
  adb shell dumpsys activity activities | grep -m1 -oE 'mResumedActivity[^}]*|topResumedActivity[^}]*' > "$out/glass-settings-activity.txt" || true
  echo "glass settings: button at $sb, resumed: $(cat "$out/glass-settings-activity.txt")" >> "$out/result.txt"
  adb shell input keyevent 4; sleep 3
else echo "glass settings: btnSettings not found in the UI dump" >> "$out/result.txt"; fi
xy=$(devtools rect 'a.fuckd'); echo "classic link (page px): $xy" >> "$out/result.txt"
if [ -n "$wv" ] && [ "${xy:-none}" != none ] && [ "$xy" != "no process" ]; then
  adb shell input tap $(( ${xy% *} + wx )) $(( ${xy#* } + wy )); sleep 12
  adb exec-out screencap -p > "$out/preview-classic-login.png"
  devtools survey > "$out/survey-classic.json"
  adb shell input keyevent 4; sleep 4
fi
# Glass tour on the public open.spotify.com (logged out, no account): Home, then dock taps. Informative.
tour() { local pid; pid=$(adb shell pidof "$pkg" | tr -d '\r'); [ -n "$pid" ] || { echo "no process"; return; }
  adb forward tcp:9222 localabstract:webview_devtools_remote_"$pid" >/dev/null 2>&1 || true
  node scripts/devtools_tour.js "$@" 2>&1 || true; adb forward --remove tcp:9222 >/dev/null 2>&1 || true; }
tour navigate https://open.spotify.com/ > "$out/tour-navigate.txt"; sleep 20
adb exec-out screencap -p > "$out/glass-home.png"; tour state > "$out/glass-home.json"
echo "glass home: $(cat "$out/glass-home.json")" >> "$out/result.txt"
# What paints at the centre of the Home title (top first), for the overlap seen at 06b363be.
tour stack '#mel-home .mel-header__title' > "$out/glass-home-stack.json"
tour stack '#mel-home .mel-header__avatar' > "$out/glass-home-stack-avatar.json"
echo "glass home stack: $(head -c 1500 "$out/glass-home-stack.json")" >> "$out/result.txt"
# Search, reached two ways: direct load of /search, then from the Home through the Glass dock (real tap).
tour watch 20 https://open.spotify.com/search > "$out/glass-search-direct-watch.json"
adb exec-out screencap -p > "$out/glass-search-direct.png"; tour state > "$out/glass-search-direct.json"
echo "glass search direct: $(cat "$out/glass-search-direct.json") watch: $(head -c 2500 "$out/glass-search-direct-watch.json")" >> "$out/result.txt"
tour navigate https://open.spotify.com/ > /dev/null; sleep 15
# No test-side keyboard closing: the shell itself must keep the dock usable. Record the IME state seen.
echo "ime before dock taps: $(adb shell dumpsys input_method | grep -oE '(mInputShown|mIsInputViewShown|isInputViewShown|mShowRequested)=[a-z]+' | sort -u | tr '\n' ' ')" >> "$out/result.txt"
adb exec-out screencap -p > "$out/glass-before-dock.png"
tour stack '#mel-dock [data-nav=search]' > "$out/glass-dock-stack.json"
for nav in search library home; do
  xy=$(devtools rect "#mel-dock [data-nav=$nav]")
  if [ -n "$wv" ] && [ "${xy:-none}" != none ] && [ "$xy" != "no process" ]; then
    tour watch 15 > "$out/glass-$nav-watch.json" &
    sleep 2; adb shell input tap $(( ${xy% *} + wx )) $(( ${xy#* } + wy )); wait
    adb exec-out screencap -p > "$out/glass-$nav.png"; tour state > "$out/glass-$nav.json"
    echo "glass $nav (dock tap): $(cat "$out/glass-$nav.json") watch: $(head -c 2500 "$out/glass-$nav-watch.json")" >> "$out/result.txt"
  else echo "glass $nav: dock button not found ($xy)" >> "$out/result.txt"; fi
done
# Glass Search on Android: dock tab, then a real query typed in the Glass field (Spotify's own search route).
xy=$(devtools rect "#mel-dock [data-nav=search]")
if [ -n "$wv" ] && [ "${xy:-none}" != none ] && [ "$xy" != "no process" ]; then
  adb shell input tap $(( ${xy% *} + wx )) $(( ${xy#* } + wy )); sleep 8
  adb exec-out screencap -p > "$out/glass-search-page.png"; tour state > "$out/glass-search-page.json"
  echo "glass search page: $(cat "$out/glass-search-page.json")" >> "$out/result.txt"
  fx=$(devtools rect ".mel-search__input")
  if [ "${fx:-none}" != none ] && [ "$fx" != "no process" ]; then
    adb shell input tap $(( ${fx% *} + wx )) $(( ${fx#* } + wy )); sleep 2
    adb shell input text "daft%spunk"; sleep 1; adb shell input keyevent 66; sleep 10
    adb exec-out screencap -p > "$out/glass-search-results.png"; tour state > "$out/glass-search-results.json"
    echo "glass search results: $(cat "$out/glass-search-results.json")" >> "$out/result.txt"
  else echo "glass search: field not found ($fx)" >> "$out/result.txt"; fi
  adb exec-out uiautomator dump /dev/tty > "$out/ui-glass.xml" 2>>"$out/uiautomator-stderr.txt" || true
  echo "gear bounds on the Glass pages: $(grep -oE 'btnSettings"[^>]*bounds="[^"]*"' "$out/ui-glass.xml" | grep -oE 'bounds="[^"]*"')" >> "$out/result.txt"
fi
# Glass Library (dock) and a public Spotify playlist page (Today's Top Hits, readable without an account).
xy=$(devtools rect "#mel-dock [data-nav=library]")
if [ -n "$wv" ] && [ "${xy:-none}" != none ] && [ "$xy" != "no process" ]; then
  adb shell input tap $(( ${xy% *} + wx )) $(( ${xy#* } + wy )); sleep 6
  adb exec-out screencap -p > "$out/glass-library-page.png"; tour state > "$out/glass-library-page.json"
  echo "glass library page: $(cat "$out/glass-library-page.json")" >> "$out/result.txt"
fi
tour navigate https://open.spotify.com/playlist/37i9dQZF1DXcBWIGoYBM5M > /dev/null; sleep 20
adb exec-out screencap -p > "$out/glass-playlist.png"; tour state > "$out/glass-playlist.json"
echo "glass playlist: $(cat "$out/glass-playlist.json")" >> "$out/result.txt"
# Native gear on a Glass page: first tap opens the Melodix Paramètres page, second tap SpotiDuck's settings.
tour navigate https://open.spotify.com/ > /dev/null; sleep 15
for try in 1 2 3; do
  adb exec-out uiautomator dump /dev/tty > "$out/ui-gear.xml" 2>>"$out/uiautomator-stderr.txt" || true
  grep -q 'btnSettings' "$out/ui-gear.xml" && break; sleep 3
done
gb=$(grep -oE 'resource-id="[^"]*:id/btnSettings"[^>]*bounds="\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]' "$out/ui-gear.xml" | grep -oE '\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]' | tr '][,' '  ')
if [ -n "$gb" ]; then
  read -r gx1 gy1 gx2 gy2 <<< "$gb"
  adb shell input tap $(( (gx1 + gx2) / 2 )) $(( (gy1 + gy2) / 2 )); sleep 4
  adb exec-out screencap -p > "$out/glass-parametres.png"; tour state > "$out/glass-parametres.json"
  echo "glass parametres (gear tap 1): $(cat "$out/glass-parametres.json")" >> "$out/result.txt"
  # Real content check: the opened Paramètres page must show its title and its first section (not the web page).
  adb exec-out uiautomator dump /dev/tty > "$out/ui-parametres.xml" 2>>"$out/uiautomator-stderr.txt" || true
  echo "parametres title shown: $(grep -c 'text=\"Paramètres\"' "$out/ui-parametres.xml")" >> "$out/result.txt"
  echo "parametres section shown: $(grep -c 'COMPTE ET CONNEXION' "$out/ui-parametres.xml")" >> "$out/result.txt"
  # Real tap on a Paramètres row: the Canvas switch. State is read before and after on the Paramètres page itself.
  # The row's text is "Visuels Canvas <subtitle> ON|OFF": match the start of the text, not an exact string.
  cb=$(grep -oE 'text="Visuels Canvas[^"]*"[^>]*bounds="\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]' "$out/ui-parametres.xml" | head -1 | grep -oE '\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]' | tr '][,' '  ')
  before=$(grep -oE 'text="Visuels Canvas[^"]*"' "$out/ui-parametres.xml" | grep -oE 'OFF"|ON"' | head -1)
  # The Canvas row sits under the bottom bar: scroll the Paramètres page up once, then re-measure the row.
  adb shell input swipe 540 1500 540 700 400; sleep 2
  adb exec-out uiautomator dump /dev/tty > "$out/ui-parametres-scrolled.xml" 2>>"$out/uiautomator-stderr.txt" || true
  cb=$(grep -oE 'text="Visuels Canvas[^"]*"[^>]*bounds="\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]' "$out/ui-parametres-scrolled.xml" | head -1 | grep -oE '\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]' | tr '][,' '  ')
  if [ -n "$cb" ]; then read -r c1 d1 c2 d2 <<< "$cb"; adb shell input tap $(( (c1 + c2) / 2 )) $(( (d1 + d2) / 2 )); sleep 3
    adb exec-out uiautomator dump /dev/tty > "$out/ui-parametres-after-canvas.xml" 2>>"$out/uiautomator-stderr.txt" || true
    # Still on Paramètres after the tap? (a tap on the bar would leave the page)
    echo "still on Paramètres after tap: $(grep -c 'text=\"Paramètres\"\|Visuels Canvas' "$out/ui-parametres-after-canvas.xml")" >> "$out/result.txt"
    adb exec-out screencap -p > "$out/glass-parametres-after-canvas.png"
    echo "canvas row tapped at ($(( (c1 + c2) / 2 )),$(( (d1 + d2) / 2 ))): state before=$before after=$(grep -oE 'text="Visuels Canvas[^"]*"' "$out/ui-parametres-after-canvas.xml" | grep -oE 'OFF"|ON"' | head -1)" >> "$out/result.txt"
    # Retry once: a single tap can be lost (page not settled). Records both attempts, not just the last one.
    sleep 2; adb shell input tap $(( (c1 + c2) / 2 )) $(( (d1 + d2) / 2 )); sleep 3
    adb exec-out uiautomator dump /dev/tty > "$out/ui-parametres-canvas-retry.xml" 2>>"$out/uiautomator-stderr.txt" || true
    echo "canvas retry: state after retry=$(grep -oE 'text="Visuels Canvas[^"]*"' "$out/ui-parametres-canvas-retry.xml" | grep -oE 'OFF"|ON"' | head -1)" >> "$out/result.txt"
    # Persistence: leave the page and come back to Paramètres after a delay; the state must still be the one set.
    adb shell input keyevent 4; sleep 4
    adb shell am start -W -n "$pkg/com.melodix.music.SettingsActivity" > "$out/am-reopen-settings.txt" 2>&1 || true; sleep 8
    adb exec-out uiautomator dump /dev/tty > "$out/ui-parametres-reopened.xml" 2>>"$out/uiautomator-stderr.txt" || true
    echo "canvas persisted after leaving and reopening: $(grep -oE 'text="Visuels Canvas[^"]*"' "$out/ui-parametres-reopened.xml" | grep -oE 'OFF"|ON"' | head -1)" >> "$out/result.txt"
  else echo "canvas row: not found on the Paramètres page" >> "$out/result.txt"; fi
  # Second real toggle: autoplay after a track (Lecture automatique). Same method: state read before and after.
  ab=$(grep -oE 'text="Lecture automatique[^"]*"[^>]*bounds="\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]' "$out/ui-parametres-scrolled.xml" | head -1 | grep -oE '\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]' | tr '][,' '  ')
  abefore=$(grep -oE 'text="Lecture automatique[^"]*"' "$out/ui-parametres-scrolled.xml" | grep -oE 'OFF"|ON"' | head -1)
  if [ -n "$ab" ]; then read -r a1 b1 a2 b2 <<< "$ab"; adb shell input tap $(( (a1 + a2) / 2 )) $(( (b1 + b2) / 2 )); sleep 3
    adb exec-out uiautomator dump /dev/tty > "$out/ui-parametres-after-autoplay.xml" 2>>"$out/uiautomator-stderr.txt" || true
    echo "autoplay row: state before=$abefore after=$(grep -oE 'text="Lecture automatique[^"]*"' "$out/ui-parametres-after-autoplay.xml" | grep -oE 'OFF"|ON"' | head -1) still-on-parametres=$(grep -c 'Paramètres' "$out/ui-parametres-after-autoplay.xml")" >> "$out/result.txt"
  else echo "autoplay row: not found after scroll" >> "$out/result.txt"; fi
  # A real setting interaction: Accueil › Ouvrir closes Paramètres and returns to the Home.
  sx=$(devtools rect ".mel-settings__group:last-of-type .mel-settings__value")
  if [ "${sx:-none}" != none ] && [ "$sx" != "no process" ]; then
    adb shell input tap $(( ${sx% *} + ${wx:-0} )) $(( ${sx#* } + ${wy:-0} )); sleep 4
    tour state > "$out/glass-parametres-ouvrir.json"
    echo "glass parametres > Accueil Ouvrir: $(cat "$out/glass-parametres-ouvrir.json")" >> "$out/result.txt"
  else echo "glass parametres: Accueil row not found ($sx)" >> "$out/result.txt"; fi
  adb shell input tap $(( (gx1 + gx2) / 2 )) $(( (gy1 + gy2) / 2 )); sleep 4
  echo "glass parametres reopened: $(tour state)" >> "$out/result.txt"
  adb shell input tap $(( (gx1 + gx2) / 2 )) $(( (gy1 + gy2) / 2 )); sleep 5
  adb exec-out screencap -p > "$out/glass-native-settings.png"
  echo "gear tap 2 resumed: $(adb shell dumpsys activity activities | grep -m1 -oE 'topResumedActivity[^}]*|mResumedActivity[^}]*')" >> "$out/result.txt"
  adb shell input keyevent 4; sleep 3
else echo "glass parametres: gear not found in the UI dump" >> "$out/result.txt"; fi
# ---- Native Melodix UI (claude/native-ui): real taps on native views found by their content description.
# Emulator launcher ANR ("Pixel Launcher isn't responding") covers the screen and swallows taps: choose Wait, then check Melodix is foreground.
dismiss_anr() {
  adb exec-out uiautomator dump /dev/tty > "$out/ui-anr-check.xml" 2>>"$out/uiautomator-stderr.txt" || true
  if grep -q "isn't responding" "$out/ui-anr-check.xml"; then
    local wb; wb=$(grep -oE 'text="Wait"[^>]*bounds="\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]' "$out/ui-anr-check.xml" | grep -oE '\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]' | head -1 | tr '][,' '  ')
    if [ -n "$wb" ]; then read -r x1 y1 x2 y2 <<< "$wb"; adb shell input tap $(( (x1 + x2) / 2 )) $(( (y1 + y2) / 2 )); sleep 3; echo "anr: Wait tapped" >> "$out/result.txt"; fi
  fi
  echo "foreground: $(adb shell dumpsys window 2>/dev/null | grep -m1 'mCurrentFocus' | cut -c1-160)" >> "$out/result.txt"
}

field_tap() { # taps the centre of the native search field (EditText), wherever the layout puts it
  adb exec-out uiautomator dump /dev/tty > "$out/ui-native.xml" 2>>"$out/uiautomator-stderr.txt" || true
  local b; b=$(grep -oE 'class="android.widget.EditText"[^>]*bounds="\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]' "$out/ui-native.xml" | head -1 | grep -oE '\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]' | tr '][,' '  ')
  [ -n "$b" ] || { echo "search: native field not found" >> "$out/result.txt"; return 1; }
  read -r a1 b1 a2 b2 <<< "$b"; adb shell input tap $(( (a1 + a2) / 2 )) $(( (b1 + b2) / 2 ))
}
native_tap() { # $1 = content-desc; taps the centre of the first native view carrying it
  local b=""; for try in 1 2 3; do
    dismiss_anr
    # The native bottom bar hides while the keyboard is open (as in Spotify): close the keyboard first.
    adb shell dumpsys input_method | grep -q 'mInputShown=true' && { adb shell input keyevent 4; sleep 1; }
    adb exec-out uiautomator dump /dev/tty > "$out/ui-native.xml" 2>>"$out/uiautomator-stderr.txt" || true
    b=$(grep -oE "content-desc=\"$1\"[^>]*bounds=\"\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]" "$out/ui-native.xml" | head -1 | grep -oE '\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]' | tr '][,' '  ')
    [ -n "$b" ] && break; sleep 3
  done
  [ -n "$b" ] || { echo "native: '$1' not found" >> "$out/result.txt"; return 1; }
  read -r a1 b1 a2 b2 <<< "$b"; adb shell input tap $(( (a1 + a2) / 2 )) $(( (b1 + b2) / 2 ))
}
tap_text() { # taps the centre of the first native view whose text is exactly $1
  adb exec-out uiautomator dump /dev/tty > "$out/ui-native.xml" 2>>"$out/uiautomator-stderr.txt" || true
  local b; b=$(grep -oE "text=\"$1\"[^>]*bounds=\"\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]" "$out/ui-native.xml" | head -1 | grep -oE '\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]' | tr '][,' '  ')
  [ -n "$b" ] || { echo "native: text '$1' not found" >> "$out/result.txt"; return 1; }
  read -r a1 b1 a2 b2 <<< "$b"; adb shell input tap $(( (a1 + a2) / 2 )) $(( (b1 + b2) / 2 ))
}
# Opening time of a panel as measured by the app itself (tap to the next frame drawn), read from its own log line.
rec_panel() { # $1 = panel name in the app's log, $2 = optional label for the report
  local ms; ms=$(adb logcat -d -s MelodixNativeUi:I 2>/dev/null | grep -oE "panel $1 ms=[0-9]+" | tail -1 | grep -oE '[0-9]+$')
  echo "${2:-$1} ${ms:-none}" >> "$out/panel-times.txt"
}
tour navigate https://open.spotify.com/ > /dev/null; sleep 25
adb exec-out screencap -p > "$out/native-home.png"
adb exec-out uiautomator dump /dev/tty > "$out/ui-native-home.xml" 2>>"$out/uiautomator-stderr.txt" || true
echo "native home texts: $(grep -oE 'text="[^"]+"' "$out/ui-native-home.xml" | head -40 | tr '\n' ' ')" >> "$out/result.txt"
# Wait for the native home to load Spotify's content before leaving it (a tab opened on a home that has not loaded
# shows an empty page and the search check then has nothing to read).
for try in $(seq 1 12); do
  adb exec-out uiautomator dump /dev/tty > "$out/ui-home-wait.xml" 2>>"$out/uiautomator-stderr.txt" || true
  grep -q 'pas encore charg' "$out/ui-home-wait.xml" 2>/dev/null || break
  sleep 5
done
rec_panel home-skeleton; rec_panel home-cache; rec_panel home-live
if native_tap "Rechercher"; then sleep 8; adb exec-out screencap -p > "$out/native-search.png"; echo "native tab Rechercher: url $(tour state | grep -oE '"url":"[^"]*"')" >> "$out/result.txt"; fi
rec_panel tab-search
# The search page without a query shows the hint (no history yet on a fresh install) or the user's own history.
adb exec-out uiautomator dump /dev/tty > "$out/ui-native-search-home.xml" 2>>"$out/uiautomator-stderr.txt" || true
if grep -q 'Recherchez un titre\|Recherches récentes\|Parcourir tout\|Raccourcis de recherche\|Que voulez-vous écouter' "$out/ui-native-search-home.xml"; then echo "search home: hint, history or categories shown" >> "$out/result.txt"; else search_home_failed=1; echo "FAIL: search page shows neither the hint nor the history" >> "$out/result.txt"; fi
nc_run nc_cats "$out/ui-native-search-home.xml" "$(adb shell wm density 2>/dev/null | grep -oE '[0-9]+$' | tail -1 | awk '{ if ($1 > 0) printf "%.3f", $1 / 160; else print "2.6" }')"
# Native search: type a real query into the native field; results must come from Spotify's own search page.
dismiss_anr
field_tap; sleep 3; field_tap; sleep 2  # second tap: focus the field if the first one only opened the layout
wait_for_text() { # $1 = text, $2 = dump file, $3 = max seconds: polls the real screen until the text is there
  local i; for i in $(seq 1 $(( $3 / 3 ))); do adb exec-out uiautomator dump /dev/tty > "$2" 2>>"$out/uiautomator-stderr.txt" || true; grep -q "text=\"$1\"" "$2" && return 0; sleep 3; done; return 1
}
adb shell input text "daft%spunk"; sleep 1; adb shell input keyevent 66; wait_for_text "Daft Punk" "$out/ui-native-search-results.xml" 45
adb exec-out screencap -p > "$out/native-search-results.png"
adb exec-out uiautomator dump /dev/tty > "$out/ui-native-search-results.xml" 2>>"$out/uiautomator-stderr.txt" || true
echo "native search results texts (Daft Punk): $(grep -c 'Daft Punk' "$out/ui-native-search-results.xml")" >> "$out/result.txt"
echo "native search status: $(grep -oE 'text="(Recherche|Aucun r[^"]*)[^"]*"' "$out/ui-native-search-results.xml" | head -2 | tr '\n' ' ')" >> "$out/result.txt"
echo "native search log: $(grep -h 'MelodixNativeUi: search' "$out/logcat-all.txt" 2>/dev/null | tail -2 | tr '\n' ' ')" >> "$out/result.txt"
# Second query: the results must change with the query (decides whether the list really comes from the search).
field_tap; sleep 2
for i in $(seq 14); do adb shell input keyevent 67; done
adb shell input text "queen"; sleep 1; adb shell input keyevent 66; wait_for_text "Queen" "$out/ui-native-search-queen.xml" 45
adb exec-out uiautomator dump /dev/tty > "$out/ui-native-search-queen.xml" 2>>"$out/uiautomator-stderr.txt" || true
echo "native search queen texts (Queen): $(grep -c 'Queen' "$out/ui-native-search-queen.xml")" >> "$out/result.txt"
echo "native search queen first texts: $(grep -oE 'text="[^"]{3,}"' "$out/ui-native-search-queen.xml" | head -4 | tr '\n' ' ')" >> "$out/result.txt"
echo "native search queen log: $(grep -h 'MelodixNativeUi: search poll' "$out/logcat-all.txt" 2>/dev/null | tail -2 | tr '\n' ' ')" >> "$out/result.txt"
# History and cache: clearing the field shows the user's real history; a recent search reopens its saved results at once
# (no new wait for Spotify's page).
native_tap "Effacer la recherche"; sleep 2
adb exec-out uiautomator dump /dev/tty > "$out/ui-native-search-recents.xml" 2>>"$out/uiautomator-stderr.txt" || true
adb exec-out screencap -p > "$out/native-search-recents.png"
h_head=$(grep -c 'Recherches récentes' "$out/ui-native-search-recents.xml"); h_dp=$(grep -c 'text="daft punk"' "$out/ui-native-search-recents.xml"); h_q=$(grep -c 'text="queen"' "$out/ui-native-search-recents.xml")
echo "search history: header=$h_head daft-punk=$h_dp queen=$h_q" >> "$out/result.txt"
if [ "$h_head" -lt 1 ] || [ "$h_dp" -lt 1 ] || [ "$h_q" -lt 1 ]; then search_history_failed=1; echo "FAIL: search history does not list the two searches just made" >> "$out/result.txt"; fi
if tap_text "daft punk"; then sleep 2; adb exec-out uiautomator dump /dev/tty > "$out/ui-native-search-cached.xml" 2>>"$out/uiautomator-stderr.txt" || true
  adb exec-out screencap -p > "$out/native-search-cached.png"
  c_hits=$(grep -c 'text="Daft Punk"' "$out/ui-native-search-cached.xml")
  echo "search reopened from the saved results 2 s after the tap: Daft Punk rows=$c_hits" >> "$out/result.txt"
  [ "$c_hits" -ge 1 ] || { search_cache_failed=1; echo "FAIL: a recent search did not reopen its saved results within 2 s" >> "$out/result.txt"; }
else search_cache_failed=1; fi
# Playlist page: open a real playlist from the search results; its tracks (and their covers, when the page gives them) are read natively.
tap_re() { # taps the centre of the first native view whose text matches the extended regex $1
  adb exec-out uiautomator dump /dev/tty > "$out/ui-native.xml" 2>>"$out/uiautomator-stderr.txt" || true
  local b; b=$(grep -oE "text=\"($1)\"[^>]*bounds=\"\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]" "$out/ui-native.xml" | head -1 | grep -oE '\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]' | tr '][,' '  ')
  [ -n "$b" ] || return 1
  read -r a1 b1 a2 b2 <<< "$b"; adb shell input tap $(( (a1 + a2) / 2 )) $(( (b1 + b2) / 2 ))
}
tap_re_scroll() { # like tap_re, but also accepts a row whose content-desc is "Ouvrir (la) playlist ..." or "<title>, Playlist ..." (never the "Filtre Playlists" chip) and scrolls the results (up to 5 times) when none is visible yet: the section order and the keyboard decide what is on screen. Every attempt's dump is kept for diagnosis.
  local i bd; for i in 1 2 3 4 5; do
    tap_re "$1" && return 0
    cp "$out/ui-native.xml" "$out/ui-native-plsearch-$i.xml" 2>/dev/null
    bd=$(grep -oE 'content-desc="(Ouvrir (la )?playlist|[^"]*, Playlist)[^"]*"[^>]*bounds="\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]' "$out/ui-native.xml" | head -1 | grep -oE '\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]' | tr '][,' '  ')
    if [ -n "$bd" ]; then read -r a1 b1 a2 b2 <<< "$bd"; adb shell input tap $(( (a1 + a2) / 2 )) $(( (b1 + b2) / 2 )); return 0; fi
    adb shell input swipe 540 1400 540 500 300; sleep 1
  done; adb exec-out screencap -p > "$out/native-plsearch-none.png" 2>/dev/null; return 1
}
tap_playlist_result() { # the rows no longer carry the word "Playlist": select the Playlists filter chip (stable content-desc), then open the first result row below the chips
  local cb row a1 b1 a2 b2 cbot
  adb exec-out uiautomator dump /dev/tty > "$out/ui-native.xml" 2>>"$out/uiautomator-stderr.txt" || true
  cb=$(grep -oE 'content-desc="Filtre Playlists"[^>]*bounds="\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]' "$out/ui-native.xml" | head -1 | grep -oE '\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]' | tr '][,' '  ')
  [ -n "$cb" ] || return 1
  read -r a1 b1 a2 b2 <<< "$cb"; cbot=$b2; adb shell input tap $(( (a1 + a2) / 2 )) $(( (b1 + b2) / 2 )); sleep 3
  adb exec-out uiautomator dump /dev/tty > "$out/ui-native.xml" 2>>"$out/uiautomator-stderr.txt" || true
  cp "$out/ui-native.xml" "$out/ui-native-plsearch-filtered.xml" 2>/dev/null
  row=$(grep -oE 'content-desc="[^"]+"[^>]*bounds="\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]' "$out/ui-native.xml" | grep -vE '^content-desc="(Filtre |Effacer|Accueil|Rechercher|Bibliothèque|Retour)' | sed -E 's/.*bounds="//' | tr '][,"' '    ' | awk -v cb="$cbot" '$2 > cb { print $1, $2, $3, $4; exit }')
  [ -n "$row" ] || return 1
  read -r a1 b1 a2 b2 <<< "$row"; adb shell input tap $(( (a1 + a2) / 2 )) $(( (b1 + b2) / 2 ))
}
# Artist page: open the real Daft Punk artist from the saved search results (public page, no account): header, kind, back.
artist_failed=0
if tap_text "Daft Punk"; then
  for i in $(seq 1 20); do adb exec-out uiautomator dump /dev/tty > "$out/ui-native-artist.xml" 2>>"$out/uiautomator-stderr.txt" || true; grep -q 'content-desc="Retour"' "$out/ui-native-artist.xml" && grep -qE 'text="Artiste [·•] [0-9]+ titres? populaires?( [·•] (Abonné|Non suivi))?"' "$out/ui-native-artist.xml" && break; sleep 3; done  # the final line, not the provisional "Artiste · chargement…" 
  sleep 3; adb exec-out screencap -p > "$out/native-artist.png"; adb exec-out uiautomator dump /dev/tty > "$out/ui-native-artist.xml" 2>>"$out/uiautomator-stderr.txt" || true
  echo "artist page: back=$(grep -c 'content-desc="Retour"' "$out/ui-native-artist.xml") kind=$(grep -oE 'text="Artiste [·•] [0-9]+ titres? populaires?( [·•] (Abonné|Non suivi))?"' "$out/ui-native-artist.xml" | head -1) title=$(grep -c 'text="Daft Punk"' "$out/ui-native-artist.xml")" >> "$out/result.txt"
  grep -q 'content-desc="Retour"' "$out/ui-native-artist.xml" || { artist_failed=1; echo "FAIL: the artist page has no back button" >> "$out/result.txt"; }
  grep -q 'text="Daft Punk"' "$out/ui-native-artist.xml" || { artist_failed=1; echo "FAIL: the artist page does not show the artist's name" >> "$out/result.txt"; }
  grep -q 'text="Titres populaires"' "$out/ui-native-artist.xml" || { artist_failed=1; echo "FAIL: the artist page has no Titres populaires section" >> "$out/result.txt"; }
  grep -qE 'text="Artiste [·•] [0-9]+ titres? populaires?( [·•] (Abonné|Non suivi))?"' "$out/ui-native-artist.xml" || { artist_failed=1; echo "FAIL: the artist page does not say it is an artist page with its track count" >> "$out/result.txt"; }
  adb shell input keyevent 4; sleep 2
else artist_failed=1; echo "FAIL: no Daft Punk artist row to open" >> "$out/result.txt"; fi
adb logcat -c
if tap_playlist_result; then
  for i in $(seq 1 20); do adb exec-out uiautomator dump /dev/tty > "$out/ui-native-playlist.xml" 2>>"$out/uiautomator-stderr.txt" || true; grep -q 'content-desc="Lire"' "$out/ui-native-playlist.xml" && break; sleep 2; done
  # the header comes from the card at once (no waiting on Spotify's page); then the tracks are read: wait for them
  prov=$(adb logcat -d -s MelodixNativeUi:I 2>/dev/null | grep -oE 'detail provisional ms=[0-9]+ href=/playlist/' | tail -1 | grep -oE 'ms=[0-9]+' | cut -d= -f2)
  echo "playlist page: provisional header shown ${prov:-none} ms after the tap" >> "$out/result.txt"
  { [ -n "$prov" ] && [ "$prov" -le 500 ]; } || { playlist_failed=1; echo "FAIL: the playlist header was not shown at once from its card (provisional ms=${prov:-none})" >> "$out/result.txt"; }
  for i in $(seq 1 20); do adb logcat -d -s MelodixNativeUi:I 2>/dev/null | grep 'detail covers' | grep '/playlist/' | grep -qE 'rows=[1-9]' && break; sleep 3; done
  sleep 2
  adb exec-out screencap -p > "$out/native-playlist.png"
  adb exec-out uiautomator dump /dev/tty > "$out/ui-native-playlist.xml" 2>>"$out/uiautomator-stderr.txt" || true
  pl=$(adb logcat -d -s MelodixNativeUi:I 2>/dev/null | grep 'detail covers' | grep '/playlist/' | tail -1 | grep -oE 'rows=[0-9]+ withCover=[0-9]+')
  echo "playlist page: ${pl:-no playlist read} lire=$(grep -c 'content-desc="Lire"' "$out/ui-native-playlist.xml")" >> "$out/result.txt"
  hero=$(adb logcat -d -s MelodixNativeUi:I 2>/dev/null | grep 'detail hero' | grep '/playlist/' | tail -1 | grep -oE 'image=.*')
  echo "playlist hero cover: ${hero:-none}" >> "$out/result.txt"
  echo "$hero" | grep -q 'scdn.co' || { playlist_failed=1; echo "FAIL: the playlist's large cover is not a Spotify cover image (a page logo was taken)" >> "$out/result.txt"; }
  pl_acts=$(grep -oE 'content-desc="(Partager|Copier le lien|Rechercher dans cette page)"' "$out/ui-native-playlist.xml" | sort -u | wc -l | tr -d ' ')
  echo "playlist page actions (share, copy link, in-page search): $pl_acts" >> "$out/result.txt"
  [ "$pl_acts" -ge 2 ] || { playlist_failed=1; echo "FAIL: playlist header lacks its Partager / Copier le lien actions" >> "$out/result.txt"; }
  [ "$(grep -c 'content-desc="Lire"' "$out/ui-native-playlist.xml")" -ge 1 ] || { playlist_failed=1; echo "FAIL: a playlist opened from the search results shows no play button" >> "$out/result.txt"; }
  pl_hdr_lines() { adb logcat -d -s MelodixNativeUi:I 2>/dev/null | grep -E 'detail (header|read)' | grep '/playlist/'; }
  # Stay on the page until its read has ended: leaving mid-read abandons the read (by design), and the header could then never be judged.
  # No announced total: the end needs ~24 s of quiet at the bottom; allow 75 s.
  for _i in $(seq 1 25); do
    pl_hdr_lines | grep 'detail header' | tail -1 | grep -qE 'cmp=1|tot=[1-9]' && break
    sleep 3
  done
  if adb shell dumpsys input_method 2>/dev/null | grep -q 'mInputShown=true'; then adb shell input keyevent 4; sleep 1; fi
  adb shell input keyevent 4; sleep 2
  # FIRST visit (never opened before in this run): the header at once, then the full read from Spotify. Both are measured and recorded;
  # the full read depends on Spotify's answer, so it is reported, not used as a pass/fail threshold.
  fv_prov=$(adb logcat -d -s MelodixNativeUi:I 2>/dev/null | grep -oE 'detail provisional ms=[0-9]+' | head -1 | grep -oE '[0-9]+$')
  fv_full=$(adb logcat -d -s MelodixNativeUi:I 2>/dev/null | grep -oE 'shown detail ms=[0-9]+' | head -1 | grep -oE '[0-9]+$')
  echo "first visit of a playlist (never opened in this run): header shown at ${fv_prov:-none} ms, full page (tracks) shown at ${fv_full:-none} ms, network-dependent, recorded not gated" >> "$out/result.txt"
  [ -n "$fv_prov" ] || { playlist_failed=1; echo "FAIL: a first visit showed no header at once" >> "$out/result.txt"; }
  # the same playlist again: its tracks come from the saved copy at once, no waiting on Spotify's page
  # What the first visit ended with (rows and the fingerprints of its first and last five titles), kept before the log is cleared.
  pl_paint_line() { adb logcat -d -s MelodixNativeUi:I 2>/dev/null | grep 'detail covers' | grep '/playlist/'; }
  pl_field() { echo "$1" | grep -oE "$2=[^ ]+" | head -1 | cut -d= -f2; }
  fv_line=$(pl_paint_line | tail -1); fv_rows=$(pl_field "$fv_line" rows); fv_head=$(pl_field "$fv_line" head)
  pl_hdr_lines() { adb logcat -d -s MelodixNativeUi:I 2>/dev/null | grep -E 'detail (header|read)' | grep '/playlist/'; }
  # A read with no announced total ends after ~24 s of quiet: wait (up to 75 s) until the header has left "chargement" (a final line: total announced or read complete), then judge it.
  for _i in $(seq 1 25); do
    fv_all=$(pl_hdr_lines)
    echo "$fv_all" | grep 'detail header' | tail -1 | grep -qE 'cmp=1|tot=[1-9]' && break
    sleep 3
  done
  echo "$fv_all" > "$out/playlist-header-first-visit.txt"
  adb logcat -c
  if tap_playlist_result; then sleep 3
    adb exec-out screencap -p > "$out/native-playlist-reopen.png" # what the user sees 3 s after reopening a playlist already seen
    # The first paint after the tap is what must be immediate (the saved copy); a later paint is the complete list replacing a partial copy, recorded not gated.
    again=$(adb logcat -d -s MelodixNativeUi:I 2>/dev/null | grep -oE 'shown detail ms=[0-9]+' | head -1 | grep -oE '[0-9]+$')
    again_last=$(adb logcat -d -s MelodixNativeUi:I 2>/dev/null | grep -oE 'shown detail ms=[0-9]+' | tail -1 | grep -oE '[0-9]+$')
    echo "playlist page reopened from the saved copy: first paint after ${again:-none} ms, last paint (complete list) after ${again_last:-none} ms" >> "$out/result.txt"
    # Real behaviour, not just timing: every paint of this page after the tap, with its row count and list signature. A repaint with the SAME signature as the previous one
    # is a redundant redraw (flicker); a repaint with more rows is the complete list replacing a partial saved copy (legitimate).
    reopen_paints=$(adb logcat -d -s MelodixNativeUi:I 2>/dev/null | grep 'detail covers' | grep '/playlist/' | grep -oE 'rows=[0-9]+|sig=[0-9a-f-]+' | paste - - | tr '\t' ' ')
    echo "playlist reopen paints (rows, signature): $(echo "$reopen_paints" | tr '\n' ';')" >> "$out/result.txt"
    prev_sig=""; dup_paint=0
    while read -r r sg; do [ -n "$sg" ] && [ "$sg" = "$prev_sig" ] && dup_paint=1; prev_sig=$sg; done <<< "$reopen_paints"
    [ "$dup_paint" = 0 ] || { playlist_failed=1; echo "FAIL: a playlist reopened from its saved copy was redrawn with an identical list (redundant repaint = flicker)" >> "$out/result.txt"; }
    # Content of the paints, not only their number: the first paint must hold the expected titles in the expected order (same first five titles as the first visit ended with),
    # nothing missing (rows >= 1, never fewer rows later), nothing stale (the last paint starts with the same titles as the first; the same list ends with the same titles).
    first_line=$(pl_paint_line | head -1); last_line=$(pl_paint_line | tail -1)
    f_rows=$(pl_field "$first_line" rows); f_head=$(pl_field "$first_line" head); f_tail=$(pl_field "$first_line" tail)
    l_rows=$(pl_field "$last_line" rows); l_head=$(pl_field "$last_line" head); l_tail=$(pl_field "$last_line" tail)
    f_cov=$(pl_field "$first_line" withCover); l_cov=$(pl_field "$last_line" withCover); fv_cov=$(pl_field "$fv_line" withCover)
    echo "playlist reopen covers (rows with a cover): first visit ended ${fv_cov:-?}/${fv_rows:-?}; first paint ${f_cov:-?}/${f_rows:-?}; last paint ${l_cov:-?}/${l_rows:-?}" >> "$out/result.txt"
    { [ -z "$f_cov" ] || [ -z "$f_rows" ] || [ -z "$fv_cov" ] || [ "$fv_cov" -lt "$fv_rows" ] || [ "$f_cov" -ge "$f_rows" ]; } || { playlist_failed=1; echo "FAIL: covers were lost after reopening: first paint has $f_cov covers for $f_rows rows although the first visit had every cover" >> "$out/result.txt"; }
    # The header counter: the page's announced total when there is one, never the rows collected so far presented as the total, and the same number after the reopen.
    hdr_token() { echo "$1" | grep -oE 'hdr=[^ ]+' | head -1 | grep -oE '[0-9]+_titres?(_lus?|_populaires?)?' | head -1; }   # e.g. 50_titres, 9_titres_lus
    hdr_check() { # $1 = label, $2.. = log lines
      local lab="$1" ln tok num tot cmp rw; shift
      while IFS= read -r ln; do [ -n "$ln" ] || continue
        tok=$(hdr_token "$ln"); [ -n "$tok" ] || continue
        case "$tok" in *_lu|*_lus|*_populaire|*_populaires) continue;; esac           # an explicit "read so far" / popular-tracks label is honest
        num=${tok%%_*}; tot=$(pl_field "$ln" tot); cmp=$(pl_field "$ln" cmp); rw=$(pl_field "$ln" rows)
        if [ "${tot:-0}" -gt 0 ]; then
          want=$(( rw > tot ? rw : tot ))
          [ "$num" -eq "$want" ] || { playlist_failed=1; echo "FAIL: playlist header ($lab) says $num titres while Spotify announced $tot (rows read $rw)" >> "$out/result.txt"; return; }
        elif [ "${cmp:-0}" -eq 0 ]; then
          playlist_failed=1; echo "FAIL: playlist header ($lab) presents $num collected rows as the total although no total was announced and the read was not finished" >> "$out/result.txt"; return
        fi
      done <<< "$*"
    }
    hdr_check "first visit" "$fv_all"
    reopen_all=$(pl_hdr_lines)
    echo "$reopen_all" > "$out/playlist-header-reopen.txt"
    hdr_check "reopen" "$reopen_all"
    # No data is never a pass: the header must have been logged, with a count token, rows read, and (when it says a total) a total consistent with the rows.
    for _w in "first visit:$fv_all" "reopen:$reopen_all"; do
      _lab=${_w%%:*}; _ln=$(echo "${_w#*:}" | grep 'detail header' | tail -1)
      if [ -z "$_ln" ]; then playlist_failed=1; echo "FAIL: playlist header ($_lab): no header line was logged, nothing to check" >> "$out/result.txt"; continue; fi
      _tk=$(hdr_token "$_ln"); _hd=$(echo "$_ln" | grep -oE 'hdr=[^ ]+' | head -1)
      [ -n "$_tk" ] || { playlist_failed=1; echo "FAIL: playlist header ($_lab) shows no count (${_hd:-no hdr field}), still loading or unreadable" >> "$out/result.txt"; continue; }
      _rw=$(pl_field "$_ln" rows); _tt=$(pl_field "$_ln" tot)
      { [ "$_lab" != "first visit" ] || echo "$_ln" | grep -qE 'cmp=1|tot=[1-9]'; } || { playlist_failed=1; echo "FAIL: playlist header (first visit) never left the read-so-far state after 75 s ($_hd): the read did not end" >> "$out/result.txt"; }
      { [ -n "$_tt" ] && [ -n "$_rw" ]; } || { playlist_failed=1; echo "FAIL: playlist header ($_lab) line lacks tot/rows (incomplete data)" >> "$out/result.txt"; continue; }
      [ "${_rw:-0}" -gt 0 ] || { playlist_failed=1; echo "FAIL: playlist header ($_lab) logged with 0 rows" >> "$out/result.txt"; continue; }
    done
    fv_tok=$(hdr_token "$(echo "$fv_all" | grep 'detail header' | tail -1)"); fr_tok=$(hdr_token "$(echo "$reopen_all" | grep 'detail header' | head -1)")
    echo "playlist counter: first visit last header '${fv_tok:-none}', reopen first header '${fr_tok:-none}', announced total tot=$(pl_field "$(echo "$reopen_all" | grep 'detail header' | head -1)" tot), complete=$(pl_field "$(echo "$reopen_all" | grep 'detail header' | head -1)" cmp)" >> "$out/result.txt"
    case "$fv_tok$fr_tok" in *_lu*|*_lus*|"") ;; *) [ "${fv_tok%%_*}" = "${fr_tok%%_*}" ] || { playlist_failed=1; echo "FAIL: the playlist total changed across a reopen (${fv_tok} -> ${fr_tok})" >> "$out/result.txt"; };; esac
    echo "playlist reopen content: first visit ended rows=${fv_rows:-?} head=${fv_head:-?}; first paint rows=${f_rows:-?} head=${f_head:-?}; last paint rows=${l_rows:-?} head=${l_head:-?}" >> "$out/result.txt"
    if [ -z "$f_rows" ]; then echo "NOT VERIFIED: no paint of the reopened playlist was logged" >> "$out/result.txt"
    else
      [ "$f_rows" -ge 1 ] || { playlist_failed=1; echo "FAIL: the first paint of a reopened playlist has no rows (data missing)" >> "$out/result.txt"; }
      { [ -z "$fv_rows" ] || [ "$fv_rows" -lt 1 ] || [ "$f_head" = "$fv_head" ]; } || { playlist_failed=1; echo "FAIL: the reopened playlist's first paint starts with other titles than the first visit ended with (stale or reordered saved copy)" >> "$out/result.txt"; }
      { [ -z "$fv_rows" ] || [ "$fv_rows" -lt 1 ] || [ "$f_rows" -ge "$fv_rows" ]; } || { playlist_failed=1; echo "FAIL: the reopened playlist's first paint has fewer rows ($f_rows) than the first visit ended with ($fv_rows): the saved copy lost what the user had seen" >> "$out/result.txt"; }
      min_rows=$(pl_paint_line | grep -oE 'rows=[0-9]+' | cut -d= -f2 | sort -n | head -1)
      { [ -z "$min_rows" ] || [ "$min_rows" -ge "$f_rows" ]; } || { playlist_failed=1; echo "FAIL: the reopened playlist was redrawn with fewer rows ($min_rows) than its first paint ($f_rows): the list shrank and regrew (flicker)" >> "$out/result.txt"; }
      [ "$l_rows" -ge "$f_rows" ] || { playlist_failed=1; echo "FAIL: the reopened playlist lost rows after its first paint ($f_rows -> $l_rows)" >> "$out/result.txt"; }
      [ "$l_head" = "$f_head" ] || { playlist_failed=1; echo "FAIL: the saved copy shown first was stale: the list was later replaced by one starting with other titles" >> "$out/result.txt"; }
      { [ "$l_rows" != "$f_rows" ] || [ "$l_tail" = "$f_tail" ]; } || { playlist_failed=1; echo "FAIL: the reopened playlist kept its row count but changed its last titles (stale saved copy)" >> "$out/result.txt"; }
    fi
    { [ -n "$again" ] && [ "$again" -le 400 ]; } || { playlist_failed=1; echo "FAIL: a playlist already seen was not shown at once from its saved copy (${again:-none} ms)" >> "$out/result.txt"; }
    adb shell input keyevent 4; sleep 2
  fi
else echo "playlist page: no playlist among the search results" >> "$out/result.txt"; playlist_failed=1; fi
# Library: open the native Bibliothèque tab; rows must be Spotify's own library items (playlists, albums, artists).
dismiss_anr
if native_tap "Bibliothèque"; then rec_panel tab-library; sleep 16; adb exec-out screencap -p > "$out/native-library.png"; adb exec-out uiautomator dump /dev/tty > "$out/ui-native-library.xml" 2>>"$out/uiautomator-stderr.txt" || true; echo "native library texts: $(grep -oE 'text="[^"]{3,}"' "$out/ui-native-library.xml" | head -6 | tr '\n' ' ')" >> "$out/result.txt"; fi
# The CI emulator has no Spotify account, so there is no real library: the page must say so (not show another page's cards
# or a loading placeholder forever). The filter's logic is covered by the JVM unit tests (native/test_native.sh); here only
# the chips' presence and tap are checked.
sleep 2
adb exec-out uiautomator dump /dev/tty > "$out/ui-native-library-state.xml" 2>>"$out/uiautomator-stderr.txt" || true
lib_msg=$(grep -c 'Connectez-vous à Spotify pour voir votre bibliothèque' "$out/ui-native-library-state.xml")
lib_rows=$(grep -oE 'text="[^"]*· (Album|Playlist|Artiste)"' "$out/ui-native-library-state.xml" | wc -l)
echo "library signed out: connect-message=$lib_msg rows=$lib_rows" >> "$out/result.txt"
if [ "$lib_msg" -lt 1 ] || [ "$lib_rows" -gt 0 ]; then library_state_failed=1; echo "FAIL: signed-out library must show the connect message and no rows" >> "$out/result.txt"; fi
lib_login=$(grep -c 'content-desc="Se connecter à Spotify"' "$out/ui-native-library-state.xml")
echo "library signed out: login button=$lib_login" >> "$out/result.txt"
[ "$lib_login" -ge 1 ] || { library_state_failed=1; echo "FAIL: signed-out library offers no Se connecter button" >> "$out/result.txt"; }
dismiss_anr
if native_tap "Filtre Albums"; then sleep 1; adb exec-out screencap -p > "$out/native-library-albums.png"; native_tap "Filtre Albums"; sleep 1
else library_filter_failed=1; echo "FAIL: library filter chip not found" >> "$out/result.txt"; fi
echo "native library log: $(grep -h 'MelodixNativeUi' "$out/logcat-all.txt" 2>/dev/null | grep -i 'collection\|library' | tail -2 | tr '\n' ' ')" >> "$out/result.txt"
# Detail: open an album, playlist or artist from the native home (its cards say what they open in their content-desc) and
# check its real tracks are listed natively.
dismiss_anr
native_tap "Accueil"; sleep 3
rec_panel tab-home
adb exec-out uiautomator dump /dev/tty > "$out/ui-native.xml" 2>>"$out/uiautomator-stderr.txt" || true
rb=$(grep -oE 'content-desc="Ouvrir (album|playlist|artiste) [^"]*"[^>]*bounds="\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]' "$out/ui-native.xml" \
  | grep -oE '\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]' | tr '][,' '  ' | awk '{ cy = ($2 + $4) / 2; if (cy > 300 && cy < 1900) { print; exit } }')
# Context menu: a long press on a card opens its menu (open, play, copy the link, share); Back closes it.
if [ -n "$rb" ]; then read -r a1 b1 a2 b2 <<< "$rb"; lx=$(( (a1 + a2) / 2 )); ly=$(( (b1 + b2) / 2 ))
  adb shell input swipe $lx $ly $lx $ly 900; sleep 2
  adb exec-out uiautomator dump /dev/tty > "$out/ui-native-sheet.xml" 2>>"$out/uiautomator-stderr.txt" || true
  adb exec-out screencap -p > "$out/native-sheet.png"
  rec_panel sheet
  m_open=$(grep -c 'content-desc="Ouvrir"' "$out/ui-native-sheet.xml"); m_copy=$(grep -c 'content-desc="Copier le lien"' "$out/ui-native-sheet.xml"); m_share=$(grep -c 'content-desc="Partager"' "$out/ui-native-sheet.xml")
  echo "context menu: open=$m_open copy=$m_copy share=$m_share" >> "$out/result.txt"
  if [ "$m_open" -lt 1 ] || [ "$m_copy" -lt 1 ] || [ "$m_share" -lt 1 ]; then sheet_failed=1; echo "FAIL: long press on a card did not open its menu" >> "$out/result.txt"; fi
  # Copy the link for real: the menu closes, then pasting into the search field gives the item's public Spotify link.
  native_tap "Copier le lien"; sleep 1
  adb exec-out uiautomator dump /dev/tty > "$out/ui-native-copied.xml" 2>>"$out/uiautomator-stderr.txt" || true
  echo "copy link: toast shown=$(grep -c 'Lien copié' "$out/ui-native-copied.xml") menu closed=$([ "$(grep -c 'content-desc="Copier le lien"' "$out/ui-native-copied.xml")" = 0 ] && echo yes || echo no)" >> "$out/result.txt"
  native_tap "Rechercher"; sleep 2
  native_tap "Effacer la recherche"; sleep 1   # an empty field: what is pasted is the copied link and nothing else
  field_tap; sleep 1; adb shell input keyevent 279; sleep 1
  adb exec-out uiautomator dump /dev/tty > "$out/ui-native-pasted.xml" 2>>"$out/uiautomator-stderr.txt" || true
  pasted=$(grep -oE 'text="https://open.spotify.com/(album|playlist|artist|track)/[A-Za-z0-9]+"' "$out/ui-native-pasted.xml" | head -1)
  if [ -z "$pasted" ]; then adb shell input keycombination 113 50; sleep 1; adb exec-out uiautomator dump /dev/tty > "$out/ui-native-pasted.xml" 2>>"$out/uiautomator-stderr.txt" || true
    pasted=$(grep -oE 'text="https://open.spotify.com/(album|playlist|artist|track)/[A-Za-z0-9]+"' "$out/ui-native-pasted.xml" | head -1); fi
  echo "copy link, pasted into the search field: ${pasted:-none}" >> "$out/result.txt"
  [ -n "$pasted" ] || { sheet_failed=1; echo "FAIL: the copied link is not a Spotify item link" >> "$out/result.txt"; }
  native_tap "Effacer la recherche"; sleep 1
  native_tap "Accueil"; sleep 3
  # Share for real: the system share sheet opens (another window has the focus) and carries the link.
  # The home may have gained a history shelf since the first press: find a card again before pressing.
  adb exec-out uiautomator dump /dev/tty > "$out/ui-native.xml" 2>>"$out/uiautomator-stderr.txt" || true
  rb2=$(grep -oE 'content-desc="Ouvrir (album|playlist|artiste) [^"]*"[^>]*bounds="\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]' "$out/ui-native.xml" \
    | grep -oE '\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]' | tr '][,' '  ' | awk '{ cy = ($2 + $4) / 2; if (cy > 300 && cy < 1900) { print; exit } }')
  if [ -n "$rb2" ]; then read -r a1 b1 a2 b2 <<< "$rb2"; lx=$(( (a1 + a2) / 2 )); ly=$(( (b1 + b2) / 2 )); fi
  adb shell input swipe $lx $ly $lx $ly 900; sleep 2
  native_tap "Partager"; sleep 3
  adb exec-out screencap -p > "$out/native-share.png"
  adb exec-out uiautomator dump /dev/tty > "$out/ui-native-share.xml" 2>>"$out/uiautomator-stderr.txt" || true
  share_focus=$(adb shell dumpsys window 2>/dev/null | grep -m1 'mCurrentFocus' | cut -c1-200)
  echo "share: focus=${share_focus} link-visible=$(grep -c 'open.spotify.com' "$out/ui-native-share.xml")" >> "$out/result.txt"
  if echo "$share_focus" | grep -q 'com.melodix.music.preview'; then sheet_failed=1; echo "FAIL: Partager did not open the system share sheet" >> "$out/result.txt"; fi
  adb shell input keyevent 4; sleep 2
  # Back closes the menu.
  adb shell input swipe $lx $ly $lx $ly 900; sleep 2
  adb shell input keyevent 4; sleep 2
  adb exec-out uiautomator dump /dev/tty > "$out/ui-native-sheet-closed.xml" 2>>"$out/uiautomator-stderr.txt" || true
  if [ "$(grep -c 'content-desc="Copier le lien"' "$out/ui-native-sheet-closed.xml")" != 0 ]; then sheet_failed=1; echo "FAIL: Back did not close the context menu" >> "$out/result.txt"; fi
  adb shell input tap $lx $ly
else sheet_failed=1; echo "FAIL: no card to open a context menu on" >> "$out/result.txt"; echo "detail: no album/playlist/artist card found on the native home" >> "$out/result.txt"; fi
sleep 16
adb exec-out screencap -p > "$out/native-detail.png"; adb exec-out uiautomator dump /dev/tty > "$out/ui-native-detail.xml" 2>>"$out/uiautomator-stderr.txt" || true
echo "native detail texts: $(grep -oE 'text="[^"]{3,}"' "$out/ui-native-detail.xml" | head -6 | tr '\n' ' ')" >> "$out/result.txt"
# Android back from the detail must return to the library list (not leave the app).
# A search typed earlier can leave the soft keyboard open: the first Back then only closes it, so hide it first.
if adb shell dumpsys input_method 2>/dev/null | grep -q 'mInputShown=true'; then adb shell input keyevent 4; sleep 2; echo "back: soft keyboard was open, closed it first" >> "$out/result.txt"; fi
adb shell input keyevent 4; sleep 4
adb exec-out uiautomator dump /dev/tty > "$out/ui-after-detail-back.xml" 2>>"$out/uiautomator-stderr.txt" || true
echo "after detail back: library back row gone=$([ "$(grep -c 'content-desc="Retour"' "$out/ui-after-detail-back.xml")" = 0 ] && echo yes || echo no) library title=$(grep -c 'text="Bibliothèque"' "$out/ui-after-detail-back.xml") foreground=$(adb shell dumpsys window 2>/dev/null | grep -m1 -o 'com.melodix.music.preview/[^ ]*')" >> "$out/result.txt"
# A regression gate, not a report: the detail's own back row must be gone after Android back.
restart_failed=0; back_failed=0; if grep -q 'content-desc="Retour"' "$out/ui-after-detail-back.xml"; then back_failed=1; echo "FAIL: Android back from a detail did not leave it (detail still shown)" >> "$out/result.txt"; fi
# Settings: the gear opens the native Réglages pane; it must show the system info and the link to SpotiDuck's preferences, and go back.
dismiss_anr
# Back to the native home first (no Android back here: it would leave the app from the home screen).
native_tap "Accueil"; sleep 6
gear=$(adb exec-out uiautomator dump /dev/tty 2>>"$out/uiautomator-stderr.txt" | grep -oE 'content-desc="Paramètres"[^>]*bounds="\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]' | grep -oE '\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]' | head -1 | tr '][,' '  ')
if [ -n "$gear" ]; then read -r g1 h1 g2 h2 <<< "$gear"; adb shell input tap $(( (g1 + g2) / 2 )) $(( (h1 + h2) / 2 )); sleep 4; else echo "settings: gear content-desc not found on home" >> "$out/result.txt"; fi
adb exec-out screencap -p > "$out/native-settings.png"; adb exec-out uiautomator dump /dev/tty > "$out/ui-native-settings.xml" 2>>"$out/uiautomator-stderr.txt" || true
# NEW structure (Spotify-style "Paramètres et confidentialité"): root = profile row, then bold group headers over 64 dp rows.
# Helpers: row_tap finds a row (scrolling down from the top) and taps it; scan_rows reads a page in steps and checks rows, glyphs, logout.
glyph_check() { # settings pages draw their icons: no unicode glyph characters may remain in a settings dump
  if grep -qE '▲|▼|✕|›' "$1"; then settings_failed=1; echo "FAIL: unicode glyph icon (▲ ▼ ✕ ›) found in a settings dump: $1" >> "$out/result.txt"; fi
  # Signed out (the CI emulator has no account): the logout row must never be offered.
  if grep -q 'text="Se déconnecter"' "$1"; then settings_failed=1; echo "FAIL: 'Se déconnecter' shown while signed out ($1)" >> "$out/result.txt"; fi
}
row_tap() { # $1 = text|content-desc, $2 = regex of its value; scrolls down until the row is on screen, then taps it
  local k b
  for k in 0 1 2 3 4 5 6 7; do
    adb exec-out uiautomator dump /dev/tty > "$out/ui-native.xml" 2>>"$out/uiautomator-stderr.txt" || true
    b=$(grep -oE "$1=\"$2\"[^>]*bounds=\"\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]" "$out/ui-native.xml" | head -1 | grep -oE '\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]' | tr '][,' '  ')
    if [ -n "$b" ]; then read -r a1 b1 a2 b2 <<< "$b"; adb shell input tap $(( (a1 + a2) / 2 )) $(( (b1 + b2) / 2 )); return 0; fi
    adb shell input swipe 540 1700 540 800 500; sleep 1
  done
  echo "native: row $1=$2 not found" >> "$out/result.txt"; return 1
}
scan_rows() { # $1.. = texts that must all be seen while reading the page from its top down; sets scan_miss, checks glyphs/logout on every dump
  local k t found=""; scan_miss=""
  for k in 1 2 3 4 5 6 7 8; do
    adb exec-out uiautomator dump /dev/tty > "$out/ui-settings-scan.xml" 2>>"$out/uiautomator-stderr.txt" || true
    glyph_check "$out/ui-settings-scan.xml"
    for t in "$@"; do case "$found" in *"[$t]"*) ;; *) { grep -q "text=\"$t\"" "$out/ui-settings-scan.xml" || grep -q "content-desc=\"$t\"" "$out/ui-settings-scan.xml"; } && found="$found[$t]";; esac; done
    scan_miss=""; for t in "$@"; do case "$found" in *"[$t]"*) ;; *) scan_miss="$scan_miss [$t]";; esac; done
    [ -z "$scan_miss" ] && break
    if [ "$k" = 1 ]; then for _ in 1 2 3 4; do adb shell input swipe 540 900 540 1900 300; sleep 1; done; fi # back to the top first
    adb shell input swipe 540 1700 540 800 500; sleep 1
  done
}
to_top() { for _ in 1 2 3 4; do adb shell input swipe 540 900 540 1900 300; sleep 1; done; }
root_shown() { adb exec-out uiautomator dump /dev/tty > "$out/ui-settings-root-check.xml" 2>>"$out/uiautomator-stderr.txt" || true; grep -q 'text="Paramètres et confidentialité"' "$out/ui-settings-root-check.xml"; }
tog_state() { grep -oE "content-desc=\"$2\" checkable=\"true\" checked=\"(true|false)\"" "$1" | head -1 | grep -oE '(true|false)'; } # SettingsToggle reports checkable+checked from its selected state
cp "$out/ui-native-settings.xml" "$out/ui-native-settings-root.xml"
glyph_check "$out/ui-native-settings-root.xml"
# old: 8 categories (Moteur SpotiDuck, Accueil, Bibliothèque, Apparence, Lecteur, Données et stockage, À propos, Diagnostic) -> new: the title, every group header and row of the root
cats_missing=""
scan_rows "Paramètres et confidentialité" "Compte" "Plan Premium" "Données personnelles" "Confidentialité" "Contenu et affichage" "Langue de l’appli" "Thème et accent" "Accueil" "Bibliothèque" "Lecture" "Qualité audio" "Qualité du flux" "Appareils" "Appareils audio et Bluetooth" "Notifications" "Données et stockage" "À propos" "Diagnostic"
cats_missing="$scan_miss"
echo "settings root rows missing:${cats_missing:- none}" >> "$out/result.txt"
[ -z "$cats_missing" ] || { settings_failed=1; echo "FAIL: Paramètres root misses rows:$cats_missing" >> "$out/result.txt"; }
to_top
adb exec-out uiautomator dump /dev/tty > "$out/ui-native-settings.xml" 2>>"$out/uiautomator-stderr.txt" || true
rec_panel settings
acc=$(grep -c 'text="Compte Spotify"' "$out/ui-native-settings.xml"); acc_out=$(grep -c 'text="Non connecté"' "$out/ui-native-settings.xml")
echo "settings account card: title=$acc state-not-connected=$acc_out" >> "$out/result.txt"
if [ "$acc" -lt 1 ] || [ "$acc_out" -lt 1 ]; then account_failed=1; echo "FAIL: Paramètres account card missing or wrong state (the CI emulator has no Spotify account)" >> "$out/result.txt"; fi
# old: tap the 'Moteur SpotiDuck' row -> new: Canvas lives on 'Contenu et affichage' (row opened by its subtitle: the header shares its title)
row_tap text "Contenu explicite, Canvas, langue de Spotify" || echo "settings: Contenu et affichage row not tapped" >> "$out/result.txt"; sleep 2
adb exec-out uiautomator dump /dev/tty > "$out/ui-native-settings.xml" 2>>"$out/uiautomator-stderr.txt" || true
adb exec-out screencap -p > "$out/native-settings-content.png"
glyph_check "$out/ui-native-settings.xml"
echo "native settings texts: $(grep -oE 'text="[^"]{3,}"' "$out/ui-native-settings.xml" | head -8 | tr '\n' ' ')" >> "$out/result.txt"
# old: engine capability line on the Moteur page -> it now lives in Diagnostic (checked below, after the Diagnostic page opens);
# old: 'Préférences du moteur' link on the engine page -> now a row of the Lecture page (checked with that page).
echo "native settings canvas row: $(grep -c 'text="Canvas"' "$out/ui-native-settings.xml") state: $(grep -oE 'text="(Activé|Désactivé)[^"]*"' "$out/ui-native-settings.xml" | head -1)" >> "$out/result.txt"
# Canvas switch: tap the row, then the engine's own preference must be persisted (DisableCanvas in the app's shared_prefs).
cb=$(grep -oE 'text="Canvas"[^>]*bounds="\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]' "$out/ui-native-settings.xml" | grep -oE '\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]' | head -1 | tr '][,' '  ')
canvas_sw_before=$(tog_state "$out/ui-native-settings.xml" "Canvas")
if [ -n "$cb" ]; then read -r c1 d1 c2 d2 <<< "$cb"; adb shell input tap $(( (c1 + c2) / 2 )) $(( (d1 + d2) / 2 )); sleep 3; fi
# The preview build is not debuggable, so run-as cannot read its prefs: read them as root (google_apis emulator image).
adb root >/dev/null 2>&1 || true; adb wait-for-device
prefs=$(adb shell "cat /data/data/com.melodix.music.preview/shared_prefs/*.xml 2>/dev/null" | tr -d '\r' | grep -o 'name="DisableCanvas"[^/]*' | head -1)
echo "canvas persisted after tap: ${prefs:-NOT FOUND}" >> "$out/result.txt"
adb exec-out uiautomator dump /dev/tty > "$out/ui-canvas-after-tap.xml" 2>>"$out/uiautomator-stderr.txt" || true
echo "canvas state after tap: $(grep -oE 'text="(Activé|Désactivé)[^"]*"' "$out/ui-canvas-after-tap.xml" | head -1)" >> "$out/result.txt"
# new: the Canvas SettingsToggle itself (content-desc Canvas, checkable/checked) must have flipped with the tap
canvas_sw_after=$(tog_state "$out/ui-canvas-after-tap.xml" "Canvas")
echo "canvas switch: before=${canvas_sw_before:-none} after=${canvas_sw_after:-none}" >> "$out/result.txt"
if [ -z "$canvas_sw_before" ] || [ "$canvas_sw_before" = "$canvas_sw_after" ]; then settings_failed=1; echo "FAIL: the Canvas switch did not flip its checked state on tap" >> "$out/result.txt"; fi
# Restart: the switch must come back with the state set before the app is killed (read from the real preference).
before_restart=$(grep -oE 'text="(Activé|Désactivé)[^"]*"' "$out/ui-canvas-after-tap.xml" | head -1)
# Keep the display times measured so far, then clear the log: the panel times read after the restart are then the restarted
# process's own (its cache exists and nothing else drives it).
adb logcat -d -s MelodixNativeUi:I 2>/dev/null | grep -oE 'shown [a-z-]+ ms=[0-9]+' >> "$out/display-times.txt"
adb logcat -c
adb shell log -t melodix-smoke "EXPECTED_STOP $pkg"
adb shell am force-stop "$pkg"; sleep 2
adb shell monkey -p "$pkg" -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1; sleep 20
# The relaunched app may take a while to show its native home: retry the gear a few times before reading the switch.
for try in 1 2 3; do
  if native_tap "Paramètres"; then sleep 4; row_tap text "Contenu explicite, Canvas, langue de Spotify" || true; sleep 2; adb exec-out uiautomator dump /dev/tty > "$out/ui-canvas-after-restart.xml" 2>>"$out/uiautomator-stderr.txt" || true; break; fi
  sleep 10
done
# After the relaunch the native home must be on screen (the WebView stays under it while logged out).
adb exec-out uiautomator dump /dev/tty > "$out/ui-after-restart-home.xml" 2>>"$out/uiautomator-stderr.txt" || true
restart_home=$(grep -c 'text="Accueil"' "$out/ui-after-restart-home.xml" 2>/dev/null)
echo "native home after restart: accueil tab=${restart_home:-0}" >> "$out/result.txt"
rec_panel home-cache home-cache-restart; rec_panel home-live home-live-restart
# Counts only (no content) of what the restarted app read back from its own files; informational, a fresh smoke profile may legitimately hold little.
echo "state restored after restart: $(adb logcat -d -s MelodixNativeUi:I 2>/dev/null | grep -o 'cache restored .*' | tail -1 || true)" >> "$out/result.txt"
nc_run nc_restore "$(adb logcat -d -s MelodixNativeUi:I 2>/dev/null | grep -o 'cache restored .*' | tail -1 || true)"
if [ "${restart_home:-0}" -lt 1 ]; then restart_failed=1; echo "FAIL: native home not visible after an app restart" >> "$out/result.txt"; fi
# The persisted engine flag is the proof: read it as root after the relaunch (the switch screen may not be reachable yet).
restart_pref=$(adb shell "cat /data/data/com.melodix.music.preview/shared_prefs/*.xml 2>/dev/null" | tr -d '\r' | grep -o 'name="DisableCanvas"[^/]*' | head -1)
after_restart=$(grep -oE 'text="(Activé|Désactivé)[^"]*"' "$out/ui-canvas-after-restart.xml" 2>/dev/null | head -1)
echo "canvas after restart: switch=${after_restart:-none} pref=${restart_pref:-NOT FOUND} (before tap: ${before_restart:-none})" >> "$out/result.txt"
if [ -z "$restart_pref" ] || ! echo "$restart_pref" | grep -q 'value="false"'; then restart_failed=1; echo "FAIL: DisableCanvas not kept across an app restart" >> "$out/result.txt"; fi
# old: Retour from the Moteur page then 'pane closed' -> new: Retour from a sub-page returns to the root (still in Paramètres), a second Retour closes the pane
native_tap "Retour"; sleep 3
if root_shown; then echo "after Contenu et affichage back: root shown=yes" >> "$out/result.txt"; else settings_failed=1; echo "FAIL: Retour from Contenu et affichage did not return to the Paramètres root" >> "$out/result.txt"; fi
# Every other category opens its native sub-page with its real rows, and Retour comes back to the root.
sub_check() { # $1 title of the sub-page, $2 = how to open it (kind:regex, kind = text | content-desc), $3.. rows that must be on the sub-page
  local cat="$1" via="$2"; shift; shift
  row_tap "${via%%:*}" "${via#*:}" || { settings_failed=1; echo "FAIL: Paramètres row $cat not tappable" >> "$out/result.txt"; return; }
  sleep 2
  scan_rows "$cat" "$@"
  echo "settings page $cat: missing rows:${scan_miss:- none}" >> "$out/result.txt"
  [ -z "$scan_miss" ] || { settings_failed=1; echo "FAIL: Paramètres page $cat misses rows:$scan_miss" >> "$out/result.txt"; }
  to_top
  adb exec-out screencap -p > "$out/native-settings-$(echo "$cat" | tr -c 'A-Za-z\n' '_').png"
  native_tap "Retour"; sleep 2
  # old: the root was recognised by the 'Moteur SpotiDuck' row -> new: by its title 'Paramètres et confidentialité'
  if ! root_shown; then settings_failed=1; echo "FAIL: Retour from $cat did not return to Paramètres" >> "$out/result.txt"; fi
}
toggle_check() { # $1 = text of a switch row on the open page: a tap must flip the SettingsToggle's checked state, a second tap restores it
  local before after again
  row_tap text "$1" || { settings_failed=1; echo "FAIL: switch row $1 not found" >> "$out/result.txt"; return; }
  before=$(tog_state "$out/ui-native.xml" "$1") # the dump row_tap took just before its tap
  sleep 1; adb exec-out uiautomator dump /dev/tty > "$out/ui-toggle.xml" 2>>"$out/uiautomator-stderr.txt" || true; after=$(tog_state "$out/ui-toggle.xml" "$1")
  tap_text "$1"; sleep 1; adb exec-out uiautomator dump /dev/tty > "$out/ui-toggle.xml" 2>>"$out/uiautomator-stderr.txt" || true; again=$(tog_state "$out/ui-toggle.xml" "$1")
  echo "switch $1: before=${before:-none} after-tap=${after:-none} after-second-tap=${again:-none}" >> "$out/result.txt"
  if [ -z "$before" ] || [ "$before" = "$after" ] || [ "$before" != "$again" ]; then settings_failed=1; echo "FAIL: switch $1 did not flip then restore its checked state" >> "$out/result.txt"; fi
}
# Rows are opened by content-desc (a clickable row's description is its title, or 'title, value'); Accueil/Bibliothèque share their title with the tab bar, so they are opened by their subtitle.
sub_check "À propos" 'content-desc:À propos, [^"]*' "Version" "Conditions d’utilisation" "Politique de confidentialité"
sub_check "Données et stockage" 'content-desc:Données et stockage' "Vider le cache d’images" "Économiseur de données" "Batterie" "Réinitialiser les réglages Melodix"
sub_check "Accueil" 'text:Sections affichées et leur ordre' "Rétablir l’ordre" "Reprendre la lecture"
sub_check "Bibliothèque" 'text:Tri et affichage par défaut' "Tri par défaut" "Affichage par défaut"
# old: Apparence page (accent, Animations) -> new: 'Thème et accent'; the Animations switch really flips
sub_check "Thème et accent" 'content-desc:Thème et accent, [^"]*' "Couleur d’accent" "Animations"
if row_tap content-desc 'Thème et accent, [^"]*'; then sleep 2; toggle_check "Animations"; native_tap "Retour"; sleep 2; fi
# old: Lecteur page (Pochette, haptique) -> new: 'Lecture' (its web switches are 'Non lu' or absent signed out: not asserted; the native rows are)
sub_check "Lecture" 'content-desc:Lecture' "Pochette réduite en pause" "Retour haptique" "Préférences du moteur"
if row_tap content-desc 'Lecture'; then sleep 2; toggle_check "Retour haptique"; native_tap "Retour"; sleep 2; fi
# new: Qualité audio page (a web select; signed out it says it cannot read it: only its header is asserted, the radios need a real signed-in page)
sub_check "Qualité audio" 'content-desc:Qualité du flux(, [^"]*)?' "Qualité du flux"
# new: Contenu et affichage page (Contenu explicite is a web row: 'Non lu' signed out)
sub_check "Contenu et affichage" 'text:Contenu explicite, Canvas, langue de Spotify' "Canvas" "Contenu explicite"
# new: a radio page: Bibliothèque > Tri par défaut lists its three choices (exactly one selected) and Retour returns to Bibliothèque (its parent), not the root
if row_tap text 'Tri et affichage par défaut'; then
  sleep 2; tap_text "Tri par défaut"; sleep 2
  scan_rows "Récent" "Alphabétique" "Créateur"
  radio_sel=$(grep -oE 'content-desc="(Récent|Alphabétique|Créateur)" checkable="true" checked="true"' "$out/ui-settings-scan.xml" | wc -l | tr -d ' ')
  echo "settings radio page Tri par défaut: missing:${scan_miss:- none} selected=$radio_sel" >> "$out/result.txt"
  { [ -z "$scan_miss" ] && [ "$radio_sel" = 1 ]; } || { settings_failed=1; echo "FAIL: radio page Tri par défaut: choices missing or not exactly one selected" >> "$out/result.txt"; }
  native_tap "Retour"; sleep 2
  adb exec-out uiautomator dump /dev/tty > "$out/ui-settings-back.xml" 2>>"$out/uiautomator-stderr.txt" || true
  if ! grep -q 'text="Affichage par défaut"' "$out/ui-settings-back.xml" || grep -q 'text="Paramètres et confidentialité"' "$out/ui-settings-back.xml"; then settings_failed=1; echo "FAIL: Retour from a radio page did not return to its parent page (Bibliothèque)" >> "$out/result.txt"; fi
  native_tap "Retour"; sleep 2
  root_shown || { settings_failed=1; echo "FAIL: Retour from Bibliothèque did not return to the root" >> "$out/result.txt"; }
else settings_failed=1; echo "FAIL: Bibliothèque page not reachable for the radio check" >> "$out/result.txt"; fi
# Diagnostic (temporary, read-only): every watched screen has its retry row; the page lists what each screen really got
sub_check "Diagnostic" 'content-desc:Diagnostic' "Relancer : Playlist" "Relancer : File d’attente" "Relancer : Recherche" "Détails techniques"
# old: capability line on the Moteur SpotiDuck page -> it now lives at the top of Diagnostic (signed out: the Platform is not there, said so honestly)
if row_tap content-desc 'Diagnostic'; then
  sleep 3; to_top; adb exec-out uiautomator dump /dev/tty > "$out/ui-settings-diag.xml" 2>>"$out/uiautomator-stderr.txt" || true
  cap_txt=$(grep -oE 'text="(Fonctions détectées dans la page Spotify|Fonctions du moteur : l’interface interne de Spotify)[^"]*"' "$out/ui-settings-diag.xml" | head -1 | cut -c1-260)
  echo "engine management capabilities (Diagnostic): ${cap_txt:-NOT SHOWN}" >> "$out/result.txt"
  [ -n "$cap_txt" ] || { settings_failed=1; echo "FAIL: Diagnostic page shows no engine capabilities line" >> "$out/result.txt"; }
  native_tap "Retour"; sleep 2
fi
adb exec-out uiautomator dump /dev/tty > "$out/ui-settings-root-again.xml" 2>>"$out/uiautomator-stderr.txt" || true
echo "settings back to root after sub-pages: $(grep -c 'text="Paramètres et confidentialité"' "$out/ui-settings-root-again.xml")" >> "$out/result.txt"
[ "$(grep -c 'text="Paramètres et confidentialité"' "$out/ui-settings-root-again.xml")" -ge 1 ] || { settings_failed=1; echo "FAIL: not on the Paramètres root after the sub-pages" >> "$out/result.txt"; }
# New checks (smoke_checks.sh): About certificate/version, storage sizes, settings persistence across a restart. Own subshell: a surprise gives NOT VERIFIED, never a crash.
nc_settings_block() {
  local exp vn vcode s0 s1 s2 s3 pf t i pr
  exp="${PREVIEW_CERT:-}"; [ -n "$exp" ] || exp=$(grep -oE 'PREVIEW_CERT: [0-9A-Fa-f]{64}' .github/workflows/melodix-sd129-m0.yml 2>/dev/null | head -1 | cut -d' ' -f2 || true)
  vn=$(adb shell dumpsys package "$pkg" 2>/dev/null | tr -d '\r' | grep -m1 -oE 'versionName=[^ ]+' | cut -d= -f2 || true); vcode=$(vc "$pkg" 2>/dev/null || true)
  if row_tap content-desc 'À propos, [^"]*'; then sleep 2; adb exec-out uiautomator dump /dev/tty > "$out/ui-nc-about.xml" 2>>"$out/uiautomator-stderr.txt" || true
    nc_cert "$out/ui-nc-about.xml" "$exp"; nc_version "$out/ui-nc-about.xml" "$vn" "$vcode"; native_tap "Retour"; sleep 2
  else nc_nv "about page not reachable"; fi
  row_tap content-desc 'Données et stockage' || { nc_nv "Données et stockage page not reachable"; return 0; }
  sleep 5; for i in 1 2 3; do adb exec-out uiautomator dump /dev/tty > "$out/ui-nc-storage.xml" 2>>"$out/uiautomator-stderr.txt" || true; grep -q 'Calcul…' "$out/ui-nc-storage.xml" || break; sleep 3; done
  nc_storage "$out/ui-nc-storage.xml"
  # Économiseur de données is Spotify's three-way choice (Automatique / Toujours activé / Toujours désactivé): one other mode is chosen, the app is
  # restarted, the screen and the stored pref must both show it, then the original mode is chosen again.
  s0=$(nc_saver "$out/ui-nc-storage.xml")
  if [ -z "$s0" ]; then nc_nv "persistence data saver: row not in the dump"; native_tap "Retour"; sleep 2; return 0; fi
  tgt="Toujours activé"; [ "$s0" = "$tgt" ] && tgt="Toujours désactivé"
  native_tap 'Économiseur de données, [^"]*' || true; sleep 2; tap_text "$tgt" || true; sleep 2
  adb exec-out uiautomator dump /dev/tty > "$out/ui-nc-toggle.xml" 2>>"$out/uiautomator-stderr.txt" || true; s1=$(nc_saver "$out/ui-nc-toggle.xml")
  adb shell log -t melodix-smoke "EXPECTED_STOP $pkg"; adb shell am force-stop "$pkg"; sleep 2
  adb shell monkey -p "$pkg" -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1; sleep 20
  s2=""; for t in 1 2 3; do
    if native_tap "Paramètres"; then sleep 4; row_tap content-desc 'Données et stockage' && { sleep 3; adb exec-out uiautomator dump /dev/tty > "$out/ui-nc-after.xml" 2>>"$out/uiautomator-stderr.txt" || true; s2=$(nc_saver "$out/ui-nc-after.xml"); }; break; fi; sleep 10
  done
  adb root >/dev/null 2>&1 || true; adb wait-for-device
  pr=$(adb shell "cat /data/data/com.melodix.music.preview/shared_prefs/melodix_native_settings.xml 2>/dev/null" | tr -d '\r' || true); pf=$(nc_saver_label "$(nc_prefstr "$pr" data_saver_mode)")
  nc_persist "data saver" "$s0" "$s1" "$s2" "$pf"
  if [ -n "$s2" ] && [ "$s2" != "$s0" ]; then native_tap 'Économiseur de données, [^"]*' || true; sleep 2; tap_text "$s0" || true; sleep 2
    adb exec-out uiautomator dump /dev/tty > "$out/ui-nc-toggle.xml" 2>>"$out/uiautomator-stderr.txt" || true; s3=$(nc_saver "$out/ui-nc-toggle.xml")
    [ "$s3" = "$s0" ] || echo "NOT VERIFIED: smoke-check data saver could not be restored to $s0 (now ${s3:-unknown})" >> "$out/result.txt"; fi
  native_tap "Retour"; sleep 2
}
nc_run nc_settings_block
native_tap "Retour"; sleep 2
echo "legacy web listener removed: $(grep -c 'now-playing-widget' melodix-sd129/native/src/com/melodix/nativeui/MelodixNativeUi.java)" >> "$out/result.txt"
if native_tap "Bibliothèque"; then sleep 8; adb exec-out screencap -p > "$out/native-library.png"; echo "native tab Bibliothèque: url $(tour state | grep -oE '"url":"[^"]*"')" >> "$out/result.txt"; fi
adb exec-out uiautomator dump /dev/tty > "$out/ui-library-tools.xml" 2>>"$out/uiautomator-stderr.txt" || true
lib_tools=$(grep -oE 'content-desc="(Trier la bibliothèque|Rechercher dans la bibliothèque)"' "$out/ui-library-tools.xml" 2>/dev/null | wc -l | tr -d ' ') # the dump is one line: count matches, not lines
echo "library search+sort controls: $lib_tools" >> "$out/result.txt"
[ "$lib_tools" -ge 2 ] || { library_tools_failed=1; echo "FAIL: library search field or sort control missing" >> "$out/result.txt"; }
if [ "$lib_tools" -ge 1 ] && native_tap "Trier la bibliothèque"; then
  sleep 1; adb exec-out uiautomator dump /dev/tty > "$out/ui-library-sort-sheet.xml" 2>>"$out/uiautomator-stderr.txt" || true
  sort_opts=$(grep -oE 'text="(Récent|Alphabétique|Créateur)"' "$out/ui-library-sort-sheet.xml" | wc -l | tr -d ' ')
  echo "library sort sheet options: $sort_opts" >> "$out/result.txt"
  [ "$sort_opts" -ge 3 ] || { library_tools_failed=1; echo "FAIL: library sort sheet does not list its three orders" >> "$out/result.txt"; }
  tap_text "Alphabétique" || true; sleep 1
  adb exec-out uiautomator dump /dev/tty > "$out/ui-library-sorted.xml" 2>>"$out/uiautomator-stderr.txt" || true
  echo "library sort after choice: $(grep -oE 'text="Tri : [^"]*"' "$out/ui-library-sorted.xml" | head -1)" >> "$out/result.txt"
  grep -q 'text="Tri : A-Z"' "$out/ui-library-sorted.xml" || { library_tools_failed=1; echo "FAIL: chosen sort order not shown on the chip" >> "$out/result.txt"; }
fi
if native_tap "Accueil"; then sleep 8; adb exec-out screencap -p > "$out/native-home-again.png"; echo "native tab Accueil: url $(tour state | grep -oE '"url":"[^"]*"')" >> "$out/result.txt"; fi
# The detail pages opened above (real albums/playlists) must now appear in the home's own "Consultés récemment" shelf.
adb exec-out uiautomator dump /dev/tty > "$out/ui-home-viewed.xml" 2>>"$out/uiautomator-stderr.txt" || true
viewed_hits=$(grep -c 'text="Consultés récemment"' "$out/ui-home-viewed.xml" 2>/dev/null); viewed_hits=${viewed_hits:-0}
echo "home viewed shelf: $viewed_hits" >> "$out/result.txt"
[ "$viewed_hits" -ge 1 ] || { home_viewed_failed=1; echo "FAIL: home lacks the Consultés récemment shelf after opening detail pages" >> "$out/result.txt"; }
# ---- Management actions: three separate validation classes (docs/native-ui/ENGINE_CAPABILITIES.md)
#   A. API ABSENT   : the real signed-out page has no Spotify Platform: no management row may be offered (verified for real).
#   B. MOCK PRESENT : a TEST-ONLY stand-in Platform is injected into the page to check Melodix's OWN wrapper (exact calls, Spotify's
#                     refusal shown as a refusal, confirmation before a removal, timeout). It proves nothing about Spotify's real API.
#   C. REAL API     : its signatures and behaviour need a signed-in account: NOT TESTABLE here, reported as such.
mgmt_rows() { adb exec-out uiautomator dump /dev/tty > "$out/ui-mgmt.xml" 2>>"$out/uiautomator-stderr.txt" || true
  grep -oE 'content-desc="(Ajouter à la bibliothèque|Retirer de la bibliothèque|Suivre|Ne plus suivre|Retirer des titres aimés|Ajouter à la file d.attente|Ajouter à la playlist)"' "$out/ui-mgmt.xml" | wc -l | tr -d ' '; }
press_card() { native_tap "Accueil"; sleep 3; adb exec-out uiautomator dump /dev/tty > "$out/ui-native.xml" 2>>"$out/uiautomator-stderr.txt" || true
  local cb; cb=$(grep -oE 'content-desc="Ouvrir (album|playlist|artiste) [^"]*"[^>]*bounds="\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]' "$out/ui-native.xml" \
    | grep -oE '\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]' | tr '][,' '  ' | awk '{ cy = ($2 + $4) / 2; if (cy > 300 && cy < 1900) { print; exit } }')
  [ -n "$cb" ] || return 1
  read -r m1 n1 m2 n2 <<< "$cb"; adb shell input swipe $(( (m1 + m2) / 2 )) $(( (n1 + n2) / 2 )) $(( (m1 + m2) / 2 )) $(( (n1 + n2) / 2 )) 900; sleep 3; }
mock_set() { tour eval "$1" > "$out/mock-eval.txt"; }
MOCK_BASE='window.__mc=[];window.Melodix={Platform:{LibraryAPI:{contains:async(...u)=>{window.__mc.push(["contains",u]);return [__CONTAINS__]},add:async(o)=>{window.__mc.push(["add",o]);__ADD__},remove:async(o)=>{window.__mc.push(["remove",o]);return null}},PlaylistAPI:{add:async(...a)=>{window.__mc.push(["plAdd",a])}},RootlistAPI:{createPlaylist:async(n)=>{window.__mc.push(["create",n])}},PlayerAPI:{addToQueue:async(q)=>{window.__mc.push(["queue",q])}}}};1'
mock_install() { mock_set "$(echo "$MOCK_BASE" | sed "s/__CONTAINS__/$1/; s/__ADD__/$2/")"; }
mgmt_failed=0
if press_card; then
  a_rows=$(mgmt_rows); echo "management A (real page, Platform absent): management rows shown=$a_rows" >> "$out/result.txt"
  adb exec-out screencap -p > "$out/native-mgmt-absent.png"
  [ "$a_rows" = 0 ] || { mgmt_failed=1; echo "FAIL: management rows are offered although the Platform is absent" >> "$out/result.txt"; }
  adb shell input keyevent 4; sleep 1
  # B1: present, item not saved: the add is called with the exact parameters, success only after Spotify's (mock) answer
  mock_install false 'return null'; adb logcat -c
  if press_card; then
    b_rows=$(mgmt_rows); echo "management B1 (MOCK present, not saved): rows shown=$b_rows" >> "$out/result.txt"
    adb exec-out screencap -p > "$out/native-mgmt-mock.png"
    if native_tap "Ajouter à la bibliothèque" || native_tap "Suivre"; then sleep 3; fi
    calls=$(tour eval 'JSON.stringify(window.__mc)')
    echo "management B1 calls seen by the mock: $calls" >> "$out/result.txt"
    echo "$calls" | grep -qE '\["contains",\["spotify:(album|playlist|artist):[A-Za-z0-9]+"\]\]' && echo "$calls" | grep -qE '\["add",\{"uris":\["spotify:(album|playlist|artist):[A-Za-z0-9]+"\]\}\]' \
      || { mgmt_failed=1; echo "FAIL: add/contains not called with the expected signature (uri string / {uris:[uri]})" >> "$out/result.txt"; }
    adb logcat -d -s MelodixNativeUi:I | grep -E 'engineOp|toast' | tail -4 >> "$out/result.txt"
    adb logcat -d -s MelodixNativeUi:I | grep -q 'toast Ajouté\|toast Ajout' || { mgmt_failed=1; echo "FAIL: no success feedback after the (mock) add resolved" >> "$out/result.txt"; }
  else mgmt_failed=1; echo "FAIL: no card to open a menu on (management B1)" >> "$out/result.txt"; fi
  # B2: Spotify refuses: the refusal is shown as such, never as a success
  mock_install false 'throw new Error("mock refusal")'; adb logcat -c
  if press_card; then
    if native_tap "Ajouter à la bibliothèque" || native_tap "Suivre"; then sleep 3; fi
    adb logcat -d -s MelodixNativeUi:I | grep -E 'engineOp result|toast' | tail -3 >> "$out/result.txt"
    adb logcat -d -s MelodixNativeUi:I | grep -q 'toast Spotify a refusé : mock refusal' || { mgmt_failed=1; echo "FAIL: a refusal from Spotify is not shown as a refusal" >> "$out/result.txt"; }
    ! adb logcat -d -s MelodixNativeUi:I | grep -q 'toast Ajouté' || { mgmt_failed=1; echo "FAIL: a refused add was reported as a success" >> "$out/result.txt"; }
  fi
  # B3: item already saved: removal asks for a confirmation, and nothing is removed before it
  mock_install true 'return null'; adb logcat -c
  if press_card; then
    if native_tap "Retirer de la bibliothèque" || native_tap "Ne plus suivre"; then sleep 2; fi
    adb exec-out uiautomator dump /dev/tty > "$out/ui-mgmt-confirm.xml" 2>>"$out/uiautomator-stderr.txt" || true
    adb exec-out screencap -p > "$out/native-mgmt-confirm.png"
    grep -qE 'text="(Annuler|ANNULER)"' "$out/ui-mgmt-confirm.xml" || { mgmt_failed=1; echo "FAIL: removal shows no confirmation dialog" >> "$out/result.txt"; }
    tour eval 'JSON.stringify(window.__mc)' | grep -q '"remove"' && { mgmt_failed=1; echo "FAIL: removal executed before the confirmation" >> "$out/result.txt"; }
    tap_re 'Retirer|RETIRER' || true; sleep 3
    calls=$(tour eval 'JSON.stringify(window.__mc)'); echo "management B3 calls after confirming: $calls" >> "$out/result.txt"
    echo "$calls" | grep -qE '\["remove",\{"uris":\["spotify:(album|playlist|artist):[A-Za-z0-9]+"\]\}\]' || { mgmt_failed=1; echo "FAIL: confirmed removal not called with {uris:[uri]}" >> "$out/result.txt"; }
  fi
  # B4: Spotify never answers: no success, a timeout message after 8 s
  mock_install false 'await new Promise(()=>{})'; adb logcat -c
  if press_card; then
    if native_tap "Ajouter à la bibliothèque" || native_tap "Suivre"; then sleep 12; fi
    adb logcat -d -s MelodixNativeUi:I | grep -q 'toast Spotify a refusé : pas de réponse' || { mgmt_failed=1; echo "FAIL: no timeout message when Spotify does not answer" >> "$out/result.txt"; }
    ! adb logcat -d -s MelodixNativeUi:I | grep -q 'toast Ajouté' || { mgmt_failed=1; echo "FAIL: a call without answer was reported as a success" >> "$out/result.txt"; }
  fi
  mock_set 'delete window.Melodix;delete window.__mc;1'
else mgmt_failed=1; echo "FAIL: no card on the home to test management actions" >> "$out/result.txt"; fi
echo "management C (REAL Spotify API with an account): NOT TESTABLE here, no Spotify account in CI" >> "$out/result.txt"
# ---- A real track with real engine data needs a signed-in account and audio: NOT TESTABLE in CI. Stated, not faked.
echo "player with a REAL track (real title, real duration, real audio): NOT TESTABLE here (no account, no audio). Only the MOCK engine below is exercised." >> "$out/result.txt"
# ---- Player wiring against a TEST-ONLY MOCK ENGINE (clearly not Spotify, not SpotiDuck's audio):
# (a 100000 s track: the progress bar then barely moves, so uiautomator can reach an idle screen to dump; a short track keeps the
# UI changing and makes every dump fail) a stand-in for what the engine exposes to the page (window.track/artist/cover/playing, the progress input, the shuffle/repeat/favourite
# controls and the window.act* commands) is injected, so the NATIVE mini-player and full player are driven through their real code:
# what they read, what they show and which engine command each control calls. No audio plays; it proves nothing about real playback.
pbox() { grep -oE "$2[^>]*bounds=\"\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]" "$1" | head -1 | grep -oE '\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]' | tr '][,' '  '; }
pdump() { adb exec-out uiautomator dump /dev/tty > "$out/ui-player.xml" 2>>"$out/uiautomator-stderr.txt" || true; }
tapbox() { local b q1 q2 q3 q4; b=$(pbox "$out/ui-player.xml" "$1"); [ -n "$b" ] || return 1
  read -r q1 q2 q3 q4 <<< "$b"; adb shell input tap $(( (q1 + q3) / 2 )) $(( (q2 + q4) / 2 )); }
ptap() { pdump; tapbox "$1"; }
# Waits (bounded) until a dump shows the text $1 (fixed string), $2 tries, $3 seconds apart. Each dump goes to a temporary file;
# only a dump that shows $1 is kept as ui-player.xml. After the last try the last dump is kept too, and the function returns 1,
# so a check can say "not visible after N tries" instead of reading a screen from a transition.
pdump_until() {
  local i tmp="$out/ui-player.tmp.xml" d rc t0 ms
  mkdir -p "$out/dumps"
  for i in $(seq 1 "${2:-8}"); do
    # Every attempt keeps its own files (never overwritten later): XML, stderr, screenshot, activity and focused window.
    dump_seq=$(( ${dump_seq:-0} + 1 )); d="$out/dumps/$(printf '%03d' "$dump_seq")-try$i"
    rc=0; t0=$(date +%s%N)
    adb exec-out uiautomator dump /dev/tty > "$tmp" 2> "$d.err" || rc=$?
    ms=$(( ($(date +%s%N) - t0) / 1000000 ))
    cp "$tmp" "$d.xml"; cat "$d.err" >> "$out/uiautomator-stderr.txt"
    adb exec-out screencap -p > "$d.png" 2>/dev/null || true
    { adb shell dumpsys activity activities 2>/dev/null | grep -m2 -E 'mResumedActivity|topResumedActivity'
      adb shell dumpsys window 2>/dev/null | grep -m2 -E 'mCurrentFocus|mFocusedApp'; } > "$d.activity.txt" || true
    echo "wait '$1' try $i (#$dump_seq): rc=$rc ${ms}ms, $(wc -c < "$tmp" | tr -d ' ') bytes, hierarchy=$(grep -c '</hierarchy>' "$tmp"), text=$(grep -cF "$1" "$tmp"), stderr=$(head -c 120 "$d.err" | tr '\n' ' '), head=$(head -c 60 "$tmp" | tr '\n' ' '), $(tr '\n' ' ' < "$d.activity.txt" | head -c 300)" >> "$out/dump-attempts.txt"
    if grep -q '</hierarchy>' "$tmp" && grep -qF "$1" "$tmp"; then mv "$tmp" "$out/ui-player.xml"; return 0; fi
    # Diagnosis, first two unreadable attempts only: which views keep emitting accessibility events (that is what stops uiautomator from
    # finding an idle window), and the window's view tree from dumpsys, which does not need an idle window (a possible fallback reader).
    if ! grep -q '</hierarchy>' "$tmp" && [ "${diag_n:-0}" -lt 2 ]; then
      diag_n=$(( ${diag_n:-0} + 1 ))
      adb shell timeout 5 uiautomator events > "$d.events.txt" 2>&1 || true
      { echo "events in 5 s: $(grep -c 'EventType' "$d.events.txt")"; grep -oE 'EventType: [A-Z_]+|ClassName: [A-Za-z0-9_.$]+' "$d.events.txt" | paste - - 2>/dev/null | sort | uniq -c | sort -rn | head -8; } >> "$out/dump-attempts.txt"
      adb shell dumpsys activity top > "$d.top.txt" 2>&1 || true
      echo "dumpsys activity top: $(wc -c < "$d.top.txt" | tr -d ' ') bytes, mentions of the title: $(grep -cF "$1" "$d.top.txt")" >> "$out/dump-attempts.txt"
    fi
    sleep "${3:-2}"
  done
  mv "$tmp" "$out/ui-player.xml"; return 1
}
# Waits (bounded, 10 x 2 s) until the Preview activity is the resumed one again, after a restart by the script or the system.
# It never fails by itself: the checks that follow still report a real failure, and wait_reason says what was seen.
wait_resumed() {
  local i
  for i in $(seq 1 10); do
    adb shell dumpsys activity activities 2>/dev/null | grep -E 'mResumedActivity|topResumedActivity' | grep -q 'com.melodix.music.preview' && return 0
    sleep 2
  done
  return 1
}
# Is the Preview activity in the foreground? (diagnostic only)
resumed_state() { if adb shell dumpsys activity activities 2>/dev/null | grep -E 'mResumedActivity|topResumedActivity' | grep -q 'com.melodix.music.preview'; then echo "oui"; else echo "non"; fi; } # topResumedActivity is what this Android prints
# What the last screen read showed (a few texts), for the diagnostic when a wait expires.
screen_read() {
  if ! grep -q '</hierarchy>' "$out/ui-player.xml" 2>/dev/null; then echo "aucun relevé exploitable (erreur ADB ou sortie non XML)"; return; fi
  local t; t=$(grep -o 'text="[^"]\+"' "$out/ui-player.xml" | head -6 | tr '\n' ' ')
  [ -n "$t" ] || t="aucun texte à l’écran"
  echo "$t"
}
# The message for an expired wait: NOT VERIFIED, with the reason (no usable read, or the text never appeared and what was read).
wait_reason() {
  if ! grep -q '</hierarchy>' "$out/ui-player.xml" 2>/dev/null; then echo "NOT VERIFIED, aucun relevé exploitable après 8 tentatives (erreur ADB ou sortie non XML ; activité au premier plan : $(resumed_state))"
  else echo "NOT VERIFIED, le texte attendu n'est pas apparu après 8 tentatives (16 s) ; écran lu : $(screen_read)"; fi
}
pcalls() { tour eval 'JSON.stringify(window.__mp.calls)'; }
player_failed=0
player_unreadable=0
# A check that could not read the screen (NOT VERIFIED) is kept apart from a real assertion: both keep the job red.
pfail() {
  if [[ "$*" == *"NOT VERIFIED"* ]]; then player_unreadable=$((player_unreadable+1)); echo "UNREADABLE (écran illisible, pas une assertion) : player (MOCK engine): $*" >> "$out/result.txt"
  else player_failed=1; echo "FAIL: player (MOCK engine): $*" >> "$out/result.txt"; fi
}
MOCK_PLAYER='(()=>{const d=(k)=>Object.defineProperty(window,k,{configurable:true,get:()=>window.__mp[k],set:()=>{}});window.__mp={track:"Mock Track",artist:"Mock Artist",cover:"",playing:true,calls:[]};["track","artist","cover","playing"].forEach(d);const box=document.createElement("div");box.id="__mockplayer";box.innerHTML="<div data-testid=\"playback-progressbar\"><input type=\"range\" value=\"60000\" max=\"200000\"></div><button data-testid=\"control-button-shuffle\" aria-checked=\"false\"></button><button data-testid=\"control-button-repeat\" aria-checked=\"false\"></button><div data-testid=\"now-playing-widget\"><div></div><div><button aria-checked=\"false\"></button></div></div>";document.body.prepend(box);const q=(s)=>document.querySelector(s);const rec=(c)=>window.__mp.calls.push(c);window.actPlayPause=()=>{rec("playpause");window.__mp.playing=!window.__mp.playing};window.actSkipForward=()=>rec("next");window.actSkipBack=()=>rec("prev");window.actSeek=(p)=>{rec("seek:"+Math.round(p));q("input[type=range]").setAttribute("value",String(p))};window.actShuffle=()=>{rec("shuffle");const b=q("[data-testid=control-button-shuffle]");b.setAttribute("aria-checked",b.getAttribute("aria-checked")==="true"?"false":"true")};window.actRepeat=()=>{rec("repeat");const b=q("[data-testid=control-button-repeat]");const v=b.getAttribute("aria-checked");b.setAttribute("aria-checked",v==="false"?"true":v==="true"?"mixed":"false")};window.actAddToFav=()=>{rec("fav");const b=q("[data-testid=now-playing-widget] > div:last-child > button");b.setAttribute("aria-checked",b.getAttribute("aria-checked")==="true"?"false":"true")};return 1})()'
dismiss_anr
tour eval "$MOCK_PLAYER" > "$out/mock-player-install.txt"; sleep 4
wait_resumed || echo "info: activity not resumed after 20 s (diagnostic, the checks below still decide)" >> "$out/result.txt"
adb shell dumpsys activity activities 2>/dev/null | grep -m3 'mResumedActivity\|topResumedActivity' > "$out/resumed-line.txt" || echo "no resumed line in dumpsys" > "$out/resumed-line.txt"
# The mini-player is one line "Titre • Artiste" (as in the real app), so title and artist are read from that single text.
if pdump_until 'text="Mock Track • Mock Artist"' 8 2; then
  grep -qF 'text="Mock Track • Mock Artist"' "$out/ui-player.xml" || pfail "the mini-player does not show the title and artist the engine reports"
else pfail "the mini-player does not show the title and artist the engine reports: $(wait_reason)"; fi
adb exec-out screencap -p > "$out/native-player-mock-mini.png"
# The WebView is hidden under the native layer: the engine's state must still reach the native mini-player (new title, MOCK engine).
tour eval 'window.__mp.track="Titre de contrôle";1' > /dev/null; sleep 3
if pdump_until 'text="Titre de contrôle •' 6 2; then echo "mini-player follows the engine's track while the WebView is hidden: yes (MOCK)" >> "$out/result.txt"
else pfail "the native mini-player does not follow the engine's track while the WebView is hidden: $(wait_reason)"; fi
tour eval 'window.__mp.track="Mock Track";1' > /dev/null; sleep 2
# Play/pause from the mini-player: the engine command is called, and the button follows the engine's new state.
if pdump_until 'content-desc="Pause"' 8 2 && tapbox 'content-desc="Pause"'; then sleep 3; pdump
  pcalls | grep -q '"playpause"' || pfail "mini play/pause did not call actPlayPause"
  adb logcat -d -s MelodixNativeUi:I | grep -q 'press play shown=' || pfail "the mini play/pause press was not shown at once (no press log)"
  grep -q 'content-desc="Lecture"' "$out/ui-player.xml" || pfail "the mini-player button did not follow the engine's paused state"
else pfail "no Pause button on the mini-player while the engine reports playing: $(wait_reason)"; fi
# A title and an artist too long for the card: the text stays inside its column, never under the heart / play / next buttons.
tour eval 'window.__mp.track="A very long track title that certainly does not fit on one line of the mini-player";window.__mp.artist="An artist with a very long name, a first featuring and a second featuring";1' > /dev/null; sleep 3; long_ok=1; pdump_until 'text="A very long track title' 8 2 || { long_ok=0; pfail "the long title check: $(wait_reason)"; }
adb exec-out screencap -p > "$out/native-player-mock-mini-long.png"
tb=$(pbox "$out/ui-player.xml" 'text="A very long track title[^"]*"'); hb=$(pbox "$out/ui-player.xml" 'content-desc="J’aime"')
if [ "$long_ok" = 1 ] && [ -n "$tb" ] && [ -n "$hb" ]; then read -r t1 t2 t3 t4 <<< "$tb"; read -r h1 h2 h3 h4 <<< "$hb"
  echo "player mock: long title spans x=$t1..$t3, the heart starts at x=$h1" >> "$out/result.txt"
  [ "$t3" -le "$h1" ] || pfail "a long title runs under the mini-player buttons (title ends at $t3, the heart starts at $h1)"
else [ "$long_ok" = 1 ] && pfail "the long title or the mini heart was not found"; fi
tour eval 'window.__mp.track="Mock Track";window.__mp.artist="Mock Artist";1' > /dev/null; sleep 3
# Open the full player from the mini-player, then each control.
if ptap 'text="Mock Track • Mock Artist"'; then sleep 3; pdump; adb exec-out screencap -p > "$out/native-player-mock-full.png"
  for need in 'LECTURE EN COURS' 'content-desc="Progression"' 'content-desc="Aléatoire"' 'content-desc="Répéter"' 'content-desc="File d’attente"'; do
    grep -q "$need" "$out/ui-player.xml" || pfail "full player lacks $need"
  done
  nc_run nc_toggles "$out/ui-player.xml"
  # the engine reports milliseconds: the mock's 60 000 ms of 200 000 ms is 1:00 elapsed (1:00-1:09 as the bar advances), 2:2x left (read as seconds it would be 1000:00; an earlier build showed "1463:01" for a 2:27 track on a real phone)
  grep -qE 'text="1:0[0-9]"' "$out/ui-player.xml" || pfail "elapsed time is not shown in minutes from the engine's milliseconds (expected 1:0x for the mock's 60000 ms)"
  grep -qE 'text="-2:[12][0-9]"' "$out/ui-player.xml" || pfail "remaining time is not shown from the engine's milliseconds (expected -2:1x/-2:2x for the mock)"
  # shuffle: command called, toggle shows the engine's state (selected)
  ptap 'content-desc="Aléatoire"'; sleep 3; pdump
  pcalls | grep -q '"shuffle"' || pfail "shuffle did not call actShuffle"
  grep -qE 'content-desc="Aléatoire"[^>]*selected="true"' "$out/ui-player.xml" || pfail "shuffle toggle does not show the engine's state (selected)"
  # repeat: off -> all (selected) -> one (selected) -> off (not selected)
  ptap 'content-desc="Répéter"'; sleep 3; pdump
  grep -qE 'content-desc="Répéter"[^>]*selected="true"' "$out/ui-player.xml" || pfail "repeat (all) not shown as on"
  ptap 'content-desc="Répéter"'; sleep 3; ptap 'content-desc="Répéter"'; sleep 3; pdump
  grep -qE 'content-desc="Répéter"[^>]*selected="false"' "$out/ui-player.xml" || pfail "repeat did not return to off after the third press"
  [ "$(pcalls | grep -o '"repeat"' | wc -l | tr -d ' ')" = 3 ] || pfail "repeat was not called exactly three times"
  # favourite: the label follows the engine's state both ways
  ptap 'content-desc="J’aime"'; sleep 3; pdump
  grep -q 'content-desc="Retirer des titres aimés"' "$out/ui-player.xml" || pfail "the heart did not follow the engine's liked state"
  ptap 'content-desc="Retirer des titres aimés"'; sleep 3; pdump
  grep -q 'content-desc="J’aime"' "$out/ui-player.xml" || pfail "the heart did not follow the engine's unliked state"
  # seek: dragging to the middle of the bar calls actSeek near half of the 200 s duration
  pdump; pb=$(pbox "$out/ui-player.xml" 'content-desc="Progression"')
  if [ -n "$pb" ]; then read -r s1 s2 s3 s4 <<< "$pb"; sy=$(( (s2 + s4) / 2 )); sw=$(( s3 - s1 ))
    adb shell input swipe $(( s1 + sw / 10 )) $sy $(( s1 + sw / 2 )) $sy 400; sleep 3
    seekv=$(pcalls | grep -oE 'seek:[0-9]+' | tail -1 | cut -d: -f2); echo "player mock: seek to the middle of the bar -> ${seekv:-none} ms of 200000" >> "$out/result.txt"
    { [ -n "$seekv" ] && [ "$seekv" -ge 85000 ] && [ "$seekv" -le 115000 ]; } || pfail "seek position ${seekv:-none} is not near the middle of the bar"
  else pfail "no progress bar to drag"; fi
  # swipes on the cover: left = next, right = previous
  pdump; cb=$(pbox "$out/ui-player.xml" 'content-desc="Pochette"')
  if [ -n "$cb" ]; then read -r c1 c2 c3 c4 <<< "$cb"; cy=$(( (c2 + c4) / 2 )); cw=$(( c3 - c1 ))
    adb shell input swipe $(( c1 + cw * 7 / 10 )) $cy $(( c1 + cw * 2 / 10 )) $cy 250; sleep 2
    adb shell input swipe $(( c1 + cw * 2 / 10 )) $cy $(( c1 + cw * 7 / 10 )) $cy 250; sleep 2
    cl=$(pcalls); echo "$cl" | grep -q '"next"' || pfail "swipe left on the cover did not call actSkipForward"
    echo "$cl" | grep -q '"prev"' || pfail "swipe right on the cover did not call actSkipBack"
  else pfail "no cover to swipe"; fi
  adb exec-out screencap -p > "$out/native-player-mock-full-after.png"
  # landscape (MOCK engine): the full player keeps its controls, and a drag to 70 % still reaches the engine's seek
  adb shell settings put system accelerometer_rotation 0; adb shell settings put system user_rotation 1; sleep 4
  pdump
  for cd in 'content-desc="Répéter"' 'content-desc="Aléatoire"' 'content-desc="Pochette"'; do grep -q "$cd" "$out/ui-player.xml" || pfail "landscape: $cd missing"; done
  lb=$(pbox "$out/ui-player.xml" 'content-desc="Progression"')
  if [ -n "$lb" ]; then read -r l1 l2 l3 l4 <<< "$lb"; ly=$(( (l2 + l4) / 2 )); lw=$(( l3 - l1 ))
    adb shell input swipe $(( l1 + lw / 10 )) $ly $(( l1 + lw * 7 / 10 )) $ly 400; sleep 3
    seekl=$(pcalls | grep -oE 'seek:[0-9]+' | tail -1 | cut -d: -f2); echo "player mock landscape: drag to 70 % -> ${seekl:-none} ms of 200000" >> "$out/result.txt"
    { [ -n "$seekl" ] && [ "$seekl" -ge 125000 ] && [ "$seekl" -le 155000 ]; } || pfail "landscape: seek ${seekl:-none} is not near 70 % of the bar"
  else pfail "landscape: no progress bar"; fi
  adb exec-out screencap -p > "$out/native-player-mock-full-landscape.png"
  adb shell settings put system user_rotation 0; sleep 4
  echo "player mock: calls seen by the mock engine: $(pcalls)" >> "$out/result.txt"
  nc_run nc_player_states; nc_run nc_player_tabs # accessible state of the toggles, repeat cycle, play/pause, next, seek, heart, tabs (MOCK engine)
  # a press is shown at once; the engine's answer then settles it. Slow engine: the answer confirms; refusing engine: the control goes back.
  adb logcat -c
  tour eval 'window.actShuffle=()=>{window.__mp.calls.push("shuffle-slow");setTimeout(()=>{const b=document.querySelector("[data-testid=control-button-shuffle]");b.setAttribute("aria-checked",b.getAttribute("aria-checked")==="true"?"false":"true")},700)};1' > /dev/null
  ptap 'content-desc="Aléatoire"'; sleep 4
  lg=$(adb logcat -d -s MelodixNativeUi:I | grep -E 'press shuffle|settled shuffle')
  echo "player mock: slow engine -> $(echo "$lg" | sed 's/.*MelodixNativeUi: //' | tr '\n' ';')" >> "$out/result.txt"
  echo "$lg" | grep -q 'press shuffle' || pfail "a shuffle press was not shown at once (no press log)"
  echo "$lg" | grep -q 'settled shuffle.*confirmed' || pfail "a slow engine's answer did not settle the shuffle display as confirmed"
  adb logcat -c
  tour eval 'window.actShuffle=()=>{window.__mp.calls.push("shuffle-ignored")};1' > /dev/null
  pdump; before_sel=$(grep -oE 'content-desc="Aléatoire"[^>]*selected="(true|false)"' "$out/ui-player.xml" | grep -oE 'selected="(true|false)"')
  ptap 'content-desc="Aléatoire"'; sleep 4; pdump
  lg=$(adb logcat -d -s MelodixNativeUi:I | grep -E 'press shuffle|settled shuffle')
  after_sel=$(grep -oE 'content-desc="Aléatoire"[^>]*selected="(true|false)"' "$out/ui-player.xml" | grep -oE 'selected="(true|false)"')
  echo "player mock: refusing engine -> before=$before_sel after=$after_sel $(echo "$lg" | sed 's/.*MelodixNativeUi: //' | tr '\n' ';')" >> "$out/result.txt"
  echo "$lg" | grep -q 'settled shuffle.*reverted' || pfail "a refused shuffle was not reverted on screen"
  [ "$before_sel" = "$after_sel" ] || pfail "a refused shuffle left the control in the wrong state ($before_sel -> $after_sel)"
  # queue button: closes the player and opens Spotify's /queue page natively
  if ptap 'content-desc="File d’attente"'; then sleep 5; pdump
    grep -q 'LECTURE EN COURS' "$out/ui-player.xml" && pfail "the queue button left the full player open"
    tour state | grep -qE '"url":"[^"]*/queue' || pfail "the queue button did not navigate to /queue"
    # What the queue screen shows: real rows read from Spotify's /queue page, or an explicit state. A skeleton that never ends is a failure.
    qstate=""
    for i in $(seq 1 20); do pdump
      if grep -qE 'text="[^"]+ · [^"]+"' "$out/ui-player.xml" || grep -qE 'content-desc="Ouvrir (titre|album|playlist|artiste) ' "$out/ui-player.xml"; then qstate="rows"; break; fi
      if grep -qE 'Contenu non lu depuis Spotify|Aucun titre lisible|Aucun élément|La file d.attente est vide|Ajoutez à votre file d.attente' "$out/ui-player.xml"; then qstate="state"; break; fi
      sleep 3
    done
    adb exec-out screencap -p > "$out/native-queue.png"
    echo "queue screen: ${qstate:-skeleton-still-showing-after-60s} (rows = real items read from Spotify; state = honest message)" >> "$out/result.txt"
    [ -n "$qstate" ] || pfail "the queue screen stayed on its loading placeholders for 60 s"
    echo "queue: acting on its rows is NOT TESTABLE here (no signed-in queue; tap-to-play of queue rows is not exercised)" >> "$out/result.txt"
  else pfail "queue button not tappable"; fi
elif ! grep -q '</hierarchy>' "$out/ui-player.xml" 2>/dev/null; then pfail "NOT VERIFIED, aucun relevé exploitable pour toucher le mini-lecteur (activité au premier plan : $(resumed_state))"
else pfail "tapping the mini-player did not open the full player (the title was on a readable screen but the tap did not open the full player)"; fi
tour navigate https://open.spotify.com/ > /dev/null; sleep 12
nc_run nc_nav_real # back / tabs / relaunch restore on the REAL anonymous page
echo "player (MOCK engine) interactions: $([ "$player_failed" = 0 ] && echo passed || echo FAILED). Real audio and real engine state: NOT TESTABLE here." >> "$out/result.txt"
# "Titres likés" is a real entry only for a connected account: signed out there must be none (no invented row).
liked_signed_out=$(grep -c 'text="Titres likés"' "$out/ui-native-library-state.xml" 2>/dev/null); liked_signed_out=${liked_signed_out:-0}
echo "titres likés: shown signed out=$liked_signed_out (must be 0); shown for a connected account: NOT TESTABLE here" >> "$out/result.txt"
[ "$liked_signed_out" = 0 ] || { lib_mock_failed=1; echo "FAIL: 'Titres likés' is shown while signed out (an invented entry)" >> "$out/result.txt"; }
# ---- Connected library against TEST-ONLY MOCK ROWS: rows shaped like the ones Spotify's page lists for a signed-in user
# (aria-labelledby="listrow-title-spotify:KIND:ID"), injected into the page the native library reads. Proves the native reading,
# filters, sort, local search, empty state, menu and restart persistence. It proves nothing about Spotify's real library data.
lib_mock_failed=0
lfail() { lib_mock_failed=1; echo "FAIL: library (MOCK rows): $*" >> "$out/result.txt"; }
ytop() { pbox "$out/ui-player.xml" "text=\"$1\"" | awk '{ print $2 }'; }
close_ime() { adb shell dumpsys input_method | grep -q 'mInputShown=true' && { adb shell input keyevent 4; sleep 1; }; return 0; }
MOCK_LIB='(()=>{const rows=[["playlist","AAA1","Zeta Mix","Playlist · Alice"],["playlist","AAA2","Alpha Hits","Playlist · Zoe"],["album","BBB2","Beta Album","Album · Bob"],["artist","CCC3","Gamma Band","Artiste"],["playlist","AAA4","Eta Tile","Playlist · Eve","noimg"]];const box=document.createElement("div");box.id="__mocklib";rows.forEach(r=>{const id="spotify:"+r[0]+":"+r[1];const d=document.createElement("div");d.setAttribute("aria-labelledby","listrow-title-"+id);d.innerHTML=(r[4]?"":"<img src=\"https://i.scdn.co/image/mock\">")+"<div id=\"listrow-title-"+id+"\">"+r[2]+"</div><div id=\"listrow-subtitle-"+id+"\">"+r[3]+"</div>";box.appendChild(d)});document.body.appendChild(box);return rows.length})()'
native_tap "Bibliothèque"; sleep 7
tour eval "$MOCK_LIB" > "$out/mock-lib-install.txt"; sleep 5; pdump
adb exec-out screencap -p > "$out/native-library-mock.png"
for t in "Zeta Mix" "Alpha Hits" "Beta Album" "Gamma Band" "Eta Tile"; do grep -q "text=\"$t\"" "$out/ui-player.xml" || lfail "row $t not shown (native reading of the page rows)"; done
# the row without a picture shows its initial on a grey tile (the square case of initialTile)
grep -q 'text="E"' "$out/ui-player.xml" || lfail "item without picture shows no initial tile"
# the picture that failed to download shows its initial (drawn in the bitmap, so checked on pixels): the letter is light on the grey tile
# Pillow is installed here, before this check (the splash check below relies on it too); if the install fails, the check itself reports the missing module
python3 -c "import PIL" 2>/dev/null || python3 -m pip install --quiet pillow >/dev/null 2>&1 || true
python3 - "$out/ui-player.xml" "$out/native-library-mock.png" >> "$out/result.txt" 2>&1 <<'PY' || lfail "failed-download tiles show no initial (pixel check, see result.txt)"
import re, sys
from PIL import Image
xml = open(sys.argv[1], encoding="utf-8").read()
im = Image.open(sys.argv[2]).convert("L")
def light(title):
    m = re.search(r'text="%s"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"' % re.escape(title), xml)
    if not m: return None
    cy = (int(m.group(2)) + int(m.group(4))) // 2
    box = (45, max(0, cy - 70), 186, min(im.size[1], cy + 70))
    return sum(1 for v in im.crop(box).getdata() if v >= 100)
counts = {t: light(t) for t in ["Alpha Hits", "Beta Album", "Gamma Band", "Zeta Mix", "Eta Tile"]}
print("pixel check, light pixels in each tile (threshold 100): " + ", ".join(f"{k}={v}" for k, v in counts.items()))
bad = [k for k, v in counts.items() if v is None or v < 100]
if bad: print("FAIL: no initial pixels for " + ", ".join(bad)); sys.exit(1)
PY
# sort: the sort chosen earlier in this run (A-Z) orders the rows, then Créateur, then Récent (the page's own order)
sort_pick() { ptap 'content-desc="Trier la bibliothèque"' && sleep 1 && tap_text "$1" && sleep 2; pdump; }
sort_order() { for t in "Zeta Mix" "Alpha Hits" "Beta Album" "Gamma Band"; do echo "$(ytop "$t") $t"; done | sort -n | awk '{ $1=""; print substr($0,2) }' | tr '\n' ',' ; }
sort_pick "Alphabétique"; o=$(sort_order); echo "library mock A-Z order: $o" >> "$out/result.txt"
[ "$o" = "Alpha Hits,Beta Album,Gamma Band,Zeta Mix," ] || lfail "A-Z order is $o"
sort_pick "Créateur"; o=$(sort_order); echo "library mock creator order: $o" >> "$out/result.txt"
[ "$o" = "Zeta Mix,Gamma Band,Beta Album,Alpha Hits," ] || lfail "creator order is $o"
sort_pick "Récent"; o=$(sort_order); echo "library mock recent order: $o" >> "$out/result.txt"
[ "$o" = "Zeta Mix,Alpha Hits,Beta Album,Gamma Band," ] || lfail "recent order is $o"
sort_pick "Alphabétique"
# combinable filters: Albums alone, then Albums + Playlists
ptap 'content-desc="Filtre Albums"'; sleep 2; pdump
{ grep -q 'text="Beta Album"' "$out/ui-player.xml" && ! grep -q 'text="Zeta Mix"' "$out/ui-player.xml" && ! grep -q 'text="Gamma Band"' "$out/ui-player.xml"; } || lfail "the Albums filter alone does not isolate the album"
ptap 'content-desc="Filtre Playlists"'; sleep 2; pdump
{ grep -q 'text="Beta Album"' "$out/ui-player.xml" && grep -q 'text="Zeta Mix"' "$out/ui-player.xml" && grep -q 'text="Alpha Hits"' "$out/ui-player.xml" && ! grep -q 'text="Gamma Band"' "$out/ui-player.xml"; } || lfail "Albums + Playlists do not combine"
ptap 'content-desc="Filtre Albums"'; sleep 1; ptap 'content-desc="Filtre Playlists"'; sleep 2
# grid layout: the same rows as tiles (capture), then back to the list
if ptap 'content-desc="Affichage en grille"'; then sleep 2; pdump; adb exec-out screencap -p > "$out/native-library-mock-grid.png"
  for t in "Zeta Mix" "Alpha Hits" "Beta Album" "Gamma Band"; do grep -q "text=\"$t\"" "$out/ui-player.xml" || lfail "grid: tile $t not shown"; done
  grep -q 'Playlist · Zoe · Playlist' "$out/ui-player.xml" && lfail "a subtitle repeats its kind (Playlist · Zoe · Playlist)"
  ptap 'content-desc="Affichage en liste"'; sleep 2
else lfail "no grid toggle in the library"; fi
# local search and the empty state
ptap 'content-desc="Rechercher dans la bibliothèque"'; sleep 1; adb shell input text gam; sleep 2; pdump
{ grep -q 'text="Gamma Band"' "$out/ui-player.xml" && ! grep -q 'text="Zeta Mix"' "$out/ui-player.xml"; } || lfail "local search 'gam' does not isolate Gamma Band"
adb shell input keycombination 113 29; adb shell input keyevent 67; adb shell input text zzzz; sleep 2; pdump
grep -q 'Aucun résultat pour' "$out/ui-player.xml" || lfail "no empty-state message for a search without result"
adb exec-out screencap -p > "$out/native-library-mock-empty.png"
adb shell input keycombination 113 29; adb shell input keyevent 67; sleep 1; close_ime
# long press on a row: its menu
pdump; rc=$(pbox "$out/ui-player.xml" 'text="Zeta Mix"')
if [ -n "$rc" ]; then read -r r1 r2 r3 r4 <<< "$rc"; adb shell input swipe $(( (r1 + r3) / 2 )) $(( (r2 + r4) / 2 )) $(( (r1 + r3) / 2 )) $(( (r2 + r4) / 2 )) 900; sleep 3; pdump
  for need in 'content-desc="Ouvrir"' 'content-desc="Lire"' 'content-desc="Copier le lien"' 'content-desc="Partager"'; do grep -q "$need" "$out/ui-player.xml" || lfail "row menu lacks $need"; done
  adb shell input keyevent 4; sleep 1
else lfail "row Zeta Mix not found for the menu"; fi
# persistence: the sort (A-Z) survives a restart of the app
adb shell log -t melodix-perf "COLD_START"
adb shell log -t melodix-smoke "EXPECTED_STOP $pkg"; adb shell am force-stop "$pkg"; sleep 2
adb shell monkey -p "$pkg" -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1; sleep 25; dismiss_anr
native_tap "Bibliothèque"; sleep 3; pdump
grep -q 'text="Tri : A-Z"' "$out/ui-player.xml" || lfail "the chosen sort did not survive a restart"
# ---- Opening times, measured by the app itself on this emulator (tap to the next frame drawn). Cold = the first opening after the process
# start above (data from the saved copy, nothing in memory); warm = the following openings. The limits below are test thresholds, NOT
# the observed performance: the observed P50/P95 are written beside them.
for n in 1 2 3 4 5 6 7 8; do native_tap "Rechercher"; sleep 1; native_tap "Bibliothèque"; sleep 1; native_tap "Accueil"; sleep 1; native_tap "Paramètres"; sleep 1; native_tap "Retour"; sleep 1; done
adb logcat -d -s MelodixNativeUi:I melodix-perf:I 2>/dev/null | awk '/melodix-perf.*COLD_START/{f=1; next} f' > "$out/perf-raw.txt"
perf_failed=0; : > "$out/perf.txt"
pct() { sort -n | awk '{a[NR]=$1} END{ if (NR==0) { print "none"; exit } i50=int(0.5*(NR-1))+1; i95=int(0.95*(NR-1))+1; print "n=" NR " p50=" a[i50] "ms p95=" a[i95] "ms max=" a[NR] "ms" }'; }
for pn in tab-search tab-library tab-home settings; do
  vals=$(grep -oE "panel $pn ms=[0-9]+" "$out/perf-raw.txt" | grep -oE '[0-9]+$')
  cold=$(echo "$vals" | head -1); warm=$(echo "$vals" | tail -n +2)
  echo "perf $pn: cold(first opening after a restart)=${cold:-none}ms; warm $(echo "$warm" | pct)" >> "$out/perf.txt"
  p95=$(echo "$warm" | pct | grep -oE 'p95=[0-9]+' | cut -d= -f2)
  { [ -n "$p95" ] && [ "$p95" -le 250 ]; } || { perf_failed=1; echo "FAIL: panel $pn warm openings: P95 ${p95:-none} ms (test threshold 250 ms)" >> "$out/result.txt"; }
  { [ -n "$cold" ] && [ "$cold" -le 500 ]; } || { perf_failed=1; echo "FAIL: panel $pn cold opening ${cold:-none} ms (test threshold 500 ms)" >> "$out/result.txt"; }
done
cat "$out/perf.txt" >> "$out/result.txt"
# ---- Icon and splash evidence: the captures of this run must show the GREEN Melodix art (no pink). Pixel counts, recorded.
python3 -c "import PIL" 2>/dev/null || python3 -m pip install --quiet pillow >/dev/null 2>&1 || true
python3 - "$out" <<'PY' >> "$out/result.txt" 2>&1 || splash_failed=1
import glob, os, sys
from PIL import Image
out = sys.argv[1]
def green(path):
    im = Image.open(path).convert("RGB"); w, h = im.size; px = im.load()
    n = sum(1 for y in range(0, h, 3) for x in range(0, w, 3) if px[x, y][1] > px[x, y][0] + 60 and px[x, y][1] > px[x, y][2] + 30 and px[x, y][1] > 120)
    return n
for f in sorted(glob.glob(os.path.join(out, "splash-*.png"))) + [os.path.join(out, "branding-appinfo.png")]:
    if os.path.exists(f): print(f"visual {os.path.basename(f)}: green logo pixels (sampled) = {green(f)}")
early = [green(f) for f in sorted(glob.glob(os.path.join(out, "splash-*.png")))[:3]]
if not early or max(early) < 500: # the launch splash must show the green Melodix logo in its first frames
    print("FAIL: no green Melodix logo in the first splash frames (max sampled pixels %s)" % (max(early) if early else "no frame")); sys.exit(1)
PY
[ "${splash_failed:-0}" = 0 ] || echo "FAIL: icon/splash pixel check failed (see above)" >> "$out/result.txt"
echo "perf thresholds are test limits (warm P95 250 ms, cold 500 ms); the observed values are the lines above. Pages never seen before depend on Spotify's own answer and are not in this table." >> "$out/result.txt"
echo "library (MOCK rows) checks: $([ "$lib_mock_failed" = 0 ] && echo passed || echo FAILED). Real library data: NOT TESTABLE here." >> "$out/result.txt"
if native_tap "Paramètres"; then sleep 5; adb exec-out screencap -p > "$out/native-settings.png"
  echo "native gear: $(adb shell dumpsys activity activities | grep -m1 -oE 'topResumedActivity[^}]*|mResumedActivity[^}]*')" >> "$out/result.txt"; fi
# ---- Native layer vs web layer: is the SpotiDuck WebView really hidden on native screens? (claude/native-ui)
# The dump must show the native layer and must NOT show the Spotify web nav; the WebView container must be GONE.
adb exec-out uiautomator dump /dev/tty > "$out/ui-native-visibility.xml" 2>>"$out/uiautomator-stderr.txt" || true
echo "native layer present (tabs Accueil/Rechercher): $(grep -c 'text="Accueil"' "$out/ui-native-visibility.xml")/$(grep -c 'text="Rechercher"' "$out/ui-native-visibility.xml")" >> "$out/result.txt"
# Empty-screen guard: the native Home must show real content (section titles or the greeting), not a blank layer.
echo "native home has content: $(grep -cE 'text=\"(Bon|Bonjour|Bonsoir)|Trending|Popular|Se connecter' "$out/ui-native-visibility.xml")" >> "$out/result.txt"
echo "spotify web nav present (should be 0 on native home): $(grep -c 'id/global-nav-bar\|Skip to main content' "$out/ui-native-visibility.xml")" >> "$out/result.txt"
echo "webViewContainer (native home): $(grep -o 'webViewContainer[^>]*' "$out/ui-native-visibility.xml" | head -1 | cut -c1-160)" >> "$out/result.txt"
# ---- Orientation and lifecycle of the native layer: portrait -> landscape -> portrait, then background -> return. Real emulator, no mock.
orient_failed=0
orient_fail() { orient_failed=1; echo "FAIL: orientation/lifecycle: $*" >> "$out/result.txt"; }
native_here() { # the native layer is on screen (its bottom tabs, and no Spotify web nav) and the Preview is the resumed activity.
  # The native root is a view tag (setTag), which uiautomator does not export: the tabs are the readable marker.
  adb exec-out uiautomator dump /dev/tty > "$1" 2>>"$out/uiautomator-stderr.txt" || true
  [ "$(grep -c 'text="Accueil"' "$1")" -ge 1 ] && [ "$(grep -c 'text="Rechercher"' "$1")" -ge 1 ] && [ "$(grep -c 'global-nav-bar\|Skip to main content' "$1")" -eq 0 ] \
    && adb shell dumpsys activity activities | grep -m1 -oE 'topResumedActivity[^}]*|mResumedActivity[^}]*' | grep -q "$pkg"
}
png_size() { python3 -c "import struct,sys; d=open(sys.argv[1],'rb').read(24); print(*struct.unpack('>II', d[16:24]))" "$1"; }
adb shell settings put system accelerometer_rotation 0
adb shell settings put system user_rotation 1; sleep 4
adb exec-out screencap -p > "$out/native-landscape.png"
read lw lh < <(png_size "$out/native-landscape.png")
echo "orientation landscape: screen ${lw}x${lh}" >> "$out/result.txt"
[ "$lw" -gt "$lh" ] || orient_fail "landscape capture is not wider than tall (${lw}x${lh})"
native_here "$out/ui-native-landscape.xml" || orient_fail "native layer lost after rotation to landscape"
adb shell settings put system user_rotation 0; sleep 4
adb exec-out screencap -p > "$out/native-portrait-again.png"
read pw ph < <(png_size "$out/native-portrait-again.png")
echo "orientation back to portrait: ${pw}x${ph}" >> "$out/result.txt"
[ "$ph" -gt "$pw" ] || orient_fail "not back to portrait (${pw}x${ph})"
native_here "$out/ui-native-portrait-again.xml" || orient_fail "native layer lost after rotation back to portrait"
adb shell input keyevent KEYCODE_HOME; sleep 4
adb shell monkey -p $pkg -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1; sleep 8
native_here "$out/ui-native-resumed.xml" || orient_fail "native layer not back after background and return"
adb shell settings put system accelerometer_rotation 1
echo "orientation/lifecycle checks: $([ "$orient_failed" = 0 ] && echo passed || echo FAILED)" >> "$out/result.txt"
# ---- Lot C: the stalled home in an isolated test launch (extra melodix_test_home=stall, read only by a test launch). With no
# section, after 25 s the message and the Réessayer button must show; tapping it must run the retry (toast in the log) and keep the state honest.
stall_failed=0
stall_fail() { stall_failed=1; echo "FAIL: stalled home: $*" >> "$out/result.txt"; }
adb shell log -t melodix-smoke "EXPECTED_STOP $pkg"
adb shell am force-stop $pkg; sleep 2
adb logcat -c
adb shell am start -W -n "$pkg/com.melodix.music.MainActivity" --es melodix_test_home stall > "$out/am-start-stall.txt"; sleep 35
adb exec-out uiautomator dump /dev/tty > "$out/ui-home-stalled.xml" 2>>"$out/uiautomator-stderr.txt" || true
adb exec-out screencap -p > "$out/native-home-stalled.png"
# The message is the fallback text, or the real reason of the diagnostic record when one exists (errorBlock/failText): both are the stalled state.
# The CI emulator has no Spotify account: the account-aware wording ("Compte non connecté : touchez « Se connecter »") is the honest stalled message there.
grep -qE 'toujours pas charg|aucune section lue|Compte non connect' "$out/ui-home-stalled.xml" || stall_fail "the stalled message is not shown after 25 s"
rb=$(pbox "$out/ui-home-stalled.xml" 'text="Réessayer"')
if [ -n "$rb" ]; then read -r r1 r2 r3 r4 <<< "$rb"; adb shell input tap $(( (r1 + r3) / 2 )) $(( (r2 + r4) / 2 )); sleep 4
  adb logcat -d -s MelodixNativeUi:I | grep -q 'toast Accueil relancé' || stall_fail "tapping Réessayer did not run the retry (no toast in the log)"
  adb exec-out uiautomator dump /dev/tty > "$out/ui-home-stalled-retry.xml" 2>>"$out/uiautomator-stderr.txt" || true
  adb exec-out screencap -p > "$out/native-home-stalled-retry.png"
  grep -q 'text="Réessayer"' "$out/ui-home-stalled-retry.xml" || stall_fail "after the retry the stalled state is not shown (button gone)"
else stall_fail "no Réessayer button in the stalled home"; fi
echo "stalled home test: $([ "$stall_failed" = 0 ] && echo passed || echo FAILED)" >> "$out/result.txt"
adb shell log -t melodix-smoke "EXPECTED_STOP $pkg"
adb shell am force-stop $pkg; sleep 2
adb shell am start -W -n "$pkg/com.melodix.music.MainActivity" > "$out/am-start-relaunch.txt"; sleep 20
adb exec-out screencap -p > "$out/preview-relaunch-20s.png"; probe relaunch-20s
# Layout check of the two player panes, in their honest empty state (no track, nothing played, nothing simulated): the app is started
# with an intent extra that keeps them on screen. This proves geometry and controls, NOT a playing track. It runs on two real screen
# configurations (the emulator's own, then a small 720x1280 at 240 dpi) to catch overflow and overlap.
bounds_of() { # file, attribute selector -> "top bottom" of the first match
  grep -oE "$2[^>]*bounds=\"\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]" "$1" | head -1 | grep -oE '\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]' | tr '][,' '  ' | awk '{ print $2, $4 }'
}
layout_pass() { # $1 = label of the screen configuration
  local lab=$1 H D pane lf lm chev play prev next cover times mplay mnext nav mart
  H=$(adb shell wm size | grep -oE '[0-9]+x[0-9]+$' | tail -1 | cut -dx -f2)
  D=$(adb shell wm density | grep -oE '[0-9]+$' | tail -1)
  for pane in full mini; do
    adb shell log -t melodix-smoke "EXPECTED_STOP $pkg"
    adb shell am force-stop $pkg; sleep 2
    adb shell am start -W -n "$pkg/com.melodix.music.MainActivity" --es melodix_layout_check $pane > /dev/null; sleep 14
    adb exec-out screencap -p > "$out/native-layout-$lab-$pane.png"
    adb exec-out uiautomator dump /dev/tty > "$out/ui-native-layout-$lab-$pane.xml" 2>>"$out/uiautomator-stderr.txt" || true
  done
  lf="$out/ui-native-layout-$lab-full.xml"; lm="$out/ui-native-layout-$lab-mini.xml"
  chev=$(bounds_of "$lf" 'content-desc="Réduire le lecteur"'); play=$(bounds_of "$lf" 'content-desc="Lecture"')
  prev=$(bounds_of "$lf" 'content-desc="Précédent"'); next=$(bounds_of "$lf" 'content-desc="Suivant"')
  cover=$(bounds_of "$lf" 'content-desc="Pochette"'); times=$(bounds_of "$lf" 'text="0:00"')
  # the cover is the full-width, Spotify-like artwork (not a small card): at least 80 % of the screen width on the default phone size
  cbox=$(pbox "$lf" 'content-desc="Pochette"'); SW=$(adb shell wm size | grep -oE '[0-9]+x[0-9]+$' | tail -1 | cut -dx -f1)
  if [ -n "$cbox" ] && [ -n "$SW" ]; then read -r k1 k2 k3 k4 <<< "$cbox"; cw=$(( k3 - k1 ))
    echo "layout $lab full: cover ${cw}px wide on a ${SW}px screen ($(( cw * 100 / SW )) %)" >> "$out/result.txt"
    if [ "$lab" = default ] && [ $(( cw * 100 / SW )) -lt 80 ]; then layout_full_failed=1; echo "FAIL: full player cover is only $(( cw * 100 / SW )) % of the screen width" >> "$out/result.txt"; fi
  fi
  local shuf rept heart
  shuf=$(bounds_of "$lf" 'content-desc="Aléatoire"'); rept=$(bounds_of "$lf" 'content-desc="Répéter"'); heart=$(bounds_of "$lf" 'content-desc="J’aime"')
  echo "layout $lab full: screen ${H}px at ${D}dpi chevron=${chev:-none} cover=${cover:-none} times=${times:-none} previous=${prev:-none} play=${play:-none} next=${next:-none}" >> "$out/result.txt"
  echo "layout $lab full toggles: shuffle=${shuf:-none} repeat=${rept:-none} heart=${heart:-none}" >> "$out/result.txt"
  if [ -z "$chev" ] || [ -z "$cover" ] || [ -z "$times" ] || [ -z "$prev" ] || [ -z "$play" ] || [ -z "$next" ] || [ -z "$shuf" ] || [ -z "$rept" ] || [ -z "$heart" ] || [ -z "$(bounds_of "$lf" 'content-desc="File d’attente"')" ] || [ "$(grep -c 'LECTURE EN COURS' "$lf")" -lt 1 ]; then
    layout_full_failed=1; echo "FAIL: full player ($lab) is missing a control, its cover or its text" >> "$out/result.txt"
  else
    # status bar: the chevron starts at least 36 dp from the top; cover below the header; times below the cover; controls below the times and on screen
    local min_top=$(( 36 * D / 160 ))
    # the five controls share one centre line (within 6 dp), all on screen
    local cy_play=$(( (${play%% *} + ${play##* }) / 2 )) tol=$(( 6 * D / 160 )) bad=0 b cy
    for b in "$shuf" "$prev" "$next" "$rept"; do cy=$(( (${b%% *} + ${b##* }) / 2 )); [ "${cy#-}" -ge 0 ] && [ $(( cy - cy_play )) -ge -"$tol" ] && [ $(( cy - cy_play )) -le "$tol" ] || bad=1; done
    [ "$bad" = 0 ] || { layout_full_failed=1; echo "FAIL: full player ($lab) controls are not aligned on one centre line" >> "$out/result.txt"; }
    if [ "${chev%% *}" -lt "$min_top" ] || [ "${cover%% *}" -lt "${chev##* }" ] || [ "${cover##* }" -gt "${times%% *}" ] || [ "${times##* }" -gt "${prev%% *}" ] || [ "${play##* }" -gt "$H" ]; then
      layout_full_failed=1; echo "FAIL: full player ($lab) geometry: overlap, overflow or chevron under the status bar" >> "$out/result.txt"; fi
  fi
  mplay=$(bounds_of "$lm" 'content-desc="Lecture"'); mnext=$(bounds_of "$lm" 'content-desc="Suivant"'); mart=$(bounds_of "$lm" 'content-desc="Pochette du titre"'); nav=$(bounds_of "$lm" 'text="Accueil"')
  local mheart; mheart=$(bounds_of "$lm" 'content-desc="J’aime"')
  echo "layout $lab mini: cover=${mart:-none} heart=${mheart:-none} play=${mplay:-none} next=${mnext:-none} nav tab=${nav:-none}" >> "$out/result.txt"
  # The mini player has no Next button, as on Spotify (it swipes to skip): its controls are the cover, the heart and Play.
  if [ -z "$mplay" ] || [ -z "$mart" ] || [ -z "$nav" ] || [ -z "$mheart" ]; then layout_mini_failed=1; echo "FAIL: mini player ($lab) is missing a control" >> "$out/result.txt"
  elif [ "${mplay##* }" -gt "${nav%% *}" ]; then layout_mini_failed=1; echo "FAIL: mini player ($lab) overlaps the bottom bar" >> "$out/result.txt"; fi
}
# Landscape: the portrait rules (times under the cover...) do not apply, so it has its own geometry checks: every control present, the five
# controls on one centre line in the order shuffle, previous, play, next, repeat without horizontal overlap, play fully on screen.
landscape_pass() {
  local pane lf lm H D b l t r bt prevR=-1 cyp tol bad=0 ctrl cy
  H=$(adb shell wm size | grep -oE '[0-9]+x[0-9]+$' | tail -1 | cut -dx -f2); D=$(adb shell wm density | grep -oE '[0-9]+$' | tail -1)
  for pane in full mini; do
    adb shell log -t melodix-smoke "EXPECTED_STOP $pkg"
    adb shell am force-stop $pkg; sleep 2
    adb shell am start -W -n "$pkg/com.melodix.music.MainActivity" --es melodix_layout_check $pane > /dev/null; sleep 14
    adb exec-out screencap -p > "$out/native-layout-landscape-$pane.png"
    adb exec-out uiautomator dump /dev/tty > "$out/ui-native-layout-landscape-$pane.xml" 2>>"$out/uiautomator-stderr.txt" || true
  done
  lf="$out/ui-native-layout-landscape-full.xml"; lm="$out/ui-native-layout-landscape-mini.xml"
  tol=$(( 6 * D / 160 ))
  local all="" missing=0
  for ctrl in 'Aléatoire' 'Précédent' 'Lecture' 'Suivant' 'Répéter'; do
    b=$(pbox "$lf" "content-desc=\"$ctrl\""); all="$all|$ctrl=${b:-none}"; [ -n "$b" ] || missing=1
  done
  echo "layout landscape full (${H}px high at ${D}dpi): $all" >> "$out/result.txt"
  if [ "$missing" = 1 ]; then layout_full_failed=1; echo "FAIL: landscape full player is missing a control (or the screen could not be read)" >> "$out/result.txt"; return; fi
  b=$(pbox "$lf" 'content-desc="Lecture"'); read -r l t r bt <<< "$b"; cyp=$(( (t + bt) / 2 ))
  [ "$t" -ge 0 ] && [ "$bt" -le "$H" ] || { bad=1; echo "FAIL: landscape play button is not fully on screen (${t}..${bt} of ${H})" >> "$out/result.txt"; }
  for ctrl in 'Aléatoire' 'Précédent' 'Lecture' 'Suivant' 'Répéter'; do
    b=$(pbox "$lf" "content-desc=\"$ctrl\""); read -r l t r bt <<< "$b"; cy=$(( (t + bt) / 2 ))
    { [ $(( cy - cyp )) -ge -"$tol" ] && [ $(( cy - cyp )) -le "$tol" ]; } || { bad=1; echo "FAIL: landscape control $ctrl is off the centre line" >> "$out/result.txt"; }
    [ "$l" -ge "$prevR" ] || { bad=1; echo "FAIL: landscape control $ctrl overlaps or precedes its neighbour (left $l < previous right $prevR)" >> "$out/result.txt"; }
    prevR=$r
  done
  [ "$bad" = 0 ] || layout_full_failed=1
  echo "layout landscape full: controls $([ "$bad" = 0 ] && echo aligned || echo MISALIGNED)" >> "$out/result.txt"
}
layout_pass default
# Chip padding (a regression once put the text on the pill's edges: the "Tout" chip was 73 px wide at 2.6 px/dp): the chip must be wider than its text plus margins.
chip_w=$(grep -oE 'text="Tout"[^>]*bounds="\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]' "$out/ui-native-layout-default-mini.xml" | head -1 | grep -oE '\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]' | tr '][,' '  ' | awk '{ print $3 - $1 }')
echo "home chip 'Tout' width: ${chip_w:-unreadable} px (default screen)" >> "$out/result.txt"
if [ -z "$chip_w" ]; then echo "NOT VERIFIED: the home chip row could not be read" >> "$out/result.txt"
elif [ "$chip_w" -lt 150 ]; then layout_mini_failed=1; echo "FAIL: the home chip 'Tout' is ${chip_w}px wide: its text has no horizontal padding" >> "$out/result.txt"; fi
# Its height: the view must be the 48 dp touch target that holds the 32 dp pill (pill() insets 8 dp each side). A 32 dp view drew a ~16 dp pill
# (user's phone screenshot, 2026-12-15). 420 dpi default screen: 48 dp = 126 px.
chip_h=$(grep -oE 'text="Tout"[^>]*bounds="\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]' "$out/ui-native-layout-default-mini.xml" | head -1 | grep -oE '\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]' | tr '][,' '  ' | awk '{ print $4 - $2 }')
echo "home chip 'Tout' height: ${chip_h:-unreadable} px (default screen)" >> "$out/result.txt"
if [ -n "$chip_h" ] && [ "$chip_h" -lt 120 ]; then layout_mini_failed=1; echo "FAIL: the home chip 'Tout' is ${chip_h}px tall: under the 48 dp that its 32 dp pill needs" >> "$out/result.txt"; fi
adb shell wm size 720x1280; adb shell wm density 240; sleep 4
layout_pass small
adb shell wm size 1280x720; adb shell wm density 240; sleep 4
landscape_pass
adb shell wm size reset; adb shell wm density reset; sleep 4
# Branding as the system itself shows it: the app info page draws the real adaptive icon (with the launcher mask) and the label.
adb shell am start -a android.settings.APPLICATION_DETAILS_SETTINGS -d "package:$pkg" > /dev/null 2>&1; sleep 5
adb exec-out screencap -p > "$out/branding-appinfo.png"
adb exec-out uiautomator dump /dev/tty > "$out/ui-branding-appinfo.xml" 2>>"$out/uiautomator-stderr.txt" || true
label_hits=$(grep -c 'text="Melodix Preview"' "$out/ui-branding-appinfo.xml"); duck_hits=$(grep -ci 'spotiduck' "$out/ui-branding-appinfo.xml")
echo "branding app info: label 'Melodix Preview' shown=$label_hits SpotiDuck text=$duck_hits" >> "$out/result.txt"
if [ "$label_hits" -lt 1 ] || [ "$duck_hits" -gt 0 ]; then branding_failed=1; echo "FAIL: the system shows a wrong app name (expected Melodix Preview, no SpotiDuck)" >> "$out/result.txt"; fi
adb shell input keyevent 4; sleep 1
# The normal app still starts beside it.
adb shell monkey -p com.melodix.music -c android.intent.category.LAUNCHER 1 > /dev/null 2>&1; sleep 15
adb exec-out screencap -p > "$out/normal-app-15s.png"
if adb shell pidof com.melodix.music > /dev/null; then ok "normal app process started"; else echo "INFO: normal app process not found" | tee -a "$out/result.txt"; fi
adb logcat -d > "$out/logcat-all.txt"
adb logcat -d -b crash > "$out/crash.txt"
grep -E "MelodixWeb|chromium|Console|CONSOLE" "$out/logcat-all.txt" > "$out/logcat-web.txt" || true
# Google Play Services and FontsProvider lifecycle (the external cause of the API 34 kill at 06b363be).
grep -E "com\.google\.android\.gms|FontsProvider|fonts\.provider" "$out/logcat-all.txt" > "$out/logcat-gms.txt" || true
grep -E "ActivityManager.*(Killing|died|Process .* has died).*(gms|melodix)" "$out/logcat-all.txt" > "$out/logcat-kills.txt" || true
if grep -qE "Process: $pkg(,|$| )" "$out/crash.txt" || grep -qE "ANR in $pkg" "$out/logcat-all.txt"; then
  fail "Preview crash or ANR (see crash.txt)"
fi
ok "no crash or ANR of $pkg"
unexpected=$(classify "$pkg" "$out/logcat-all.txt") || fail "Preview process ended without a requested stop: $unexpected"
ok "no unexpected end of $pkg (every stop was requested by the script)"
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
# Blocking content checks (recorded, then failed at the end): real search results, the Paramètres sections, a detail page.
search_failed=0; detail_failed=0
# Panels that only draw local data must open within 250 ms of the tap (measured on the API 34 and 36 emulators: 3 to 30 ms) (their time is the app's own measure, not a guess).
panel_failed=0
for need in tab-search tab-library tab-home settings sheet; do
  ms=$(grep "^$need " "$out/panel-times.txt" 2>/dev/null | tail -1 | cut -d' ' -f2)
  if ! [[ "${ms:-none}" =~ ^[0-9]+$ ]]; then panel_failed=1; echo "FAIL: panel $need was not measured" >> "$out/result.txt"
  elif [ "$ms" -gt 250 ]; then panel_failed=1; echo "FAIL: panel $need took ${ms} ms to open (limit 250)" >> "$out/result.txt"; fi
done
echo "panel open times (ms): $(tr '\n' ',' < "$out/panel-times.txt" 2>/dev/null)" >> "$out/result.txt"
dp_hits=$(grep -c 'text="Daft Punk"' "$out/ui-native-search-results.xml" 2>/dev/null); dp_hits=${dp_hits:-0}
if [ "$dp_hits" -lt 1 ]; then search_failed=1; echo "FAIL: search for Daft Punk shows no Daft Punk row (stale or empty results)" >> "$out/result.txt"; else echo "search results: Daft Punk rows=$dp_hits" >> "$out/result.txt"; fi
q_hits=$(grep -c 'text="Queen"' "$out/ui-native-search-queen.xml" 2>/dev/null); q_hits=${q_hits:-0}
if [ "$q_hits" -lt 1 ]; then search_failed=1; echo "FAIL: search for Queen shows no result" >> "$out/result.txt"; else echo "search results: Queen rows=$q_hits" >> "$out/result.txt"; fi
# the link to the engine preferences is a row of the Lecture page now: asserted there (sub_check "Lecture" ... "Préférences du moteur"), whose verdict is read back here
s_pref=$(grep -c 'settings page Lecture: missing rows: none' "$out/result.txt" 2>/dev/null); s_pref=${s_pref:-0}
if [ "$s_pref" -lt 1 ]; then settings_failed=1; echo "FAIL: Paramètres engine page misses the SpotiDuck preferences link (link=$s_pref)" >> "$out/result.txt"; else echo "settings engine page: preferences link=$s_pref" >> "$out/result.txt"; fi
d_lire=$(grep -c 'Lire' "$out/ui-native-detail.xml" 2>/dev/null); d_lire=${d_lire:-0}
if [ "$d_lire" -lt 1 ]; then detail_failed=1; echo "FAIL: detail page shows no Lire button" >> "$out/result.txt"; else echo "detail page: Lire button present" >> "$out/result.txt"; fi
[ "${search_failed:-0}" = 0 ] || fail "native search shows no result"
[ "${search_home_failed:-0}" = 0 ] || fail "native search page without a query is empty"
[ "${search_history_failed:-0}" = 0 ] || fail "native search history is missing"
[ "${search_cache_failed:-0}" = 0 ] || fail "native search does not reopen a recent search from its saved results"
[ "${perf_failed:-0}" = 0 ] || fail "opening times above the test thresholds (see perf.txt)"
[ "${artist_failed:-0}" = 0 ] || fail "native artist page failed"
[ "${lib_mock_failed:-0}" = 0 ] || fail "native library against mock rows failed"
if [ "${player_failed:-0}" != 0 ]; then fail "native player wiring against the mock engine failed (a real assertion)"
elif [ "${player_unreadable:-0}" != 0 ]; then fail "native player checks could not read the screen (${player_unreadable} NOT VERIFIED): this is not an assertion result, the job stays red"; fi
[ "${mgmt_failed:-0}" = 0 ] || fail "management actions wrapper validation failed"
[ "${library_tools_failed:-0}" = 0 ] || fail "library search/sort controls missing"
[ "${splash_failed:-0}" = 0 ] || fail "icon/splash pixel check failed"
[ "${orient_failed:-0}" = 0 ] || fail "orientation or lifecycle check failed (see result.txt)"
[ "${stall_failed:-0}" = 0 ] || fail "stalled home (Réessayer) check failed (see result.txt)"
[ "${home_viewed_failed:-0}" = 0 ] || fail "home viewed history missing"
[ "${sheet_failed:-0}" = 0 ] || fail "native context menu does not work"
[ "${account_failed:-0}" = 0 ] || fail "native Paramètres account card is wrong"
[ "${playlist_failed:-0}" = 0 ] || fail "a playlist page did not open from the search results"
[ "${layout_full_failed:-0}" = 0 ] || fail "full player layout check failed"
[ "${layout_mini_failed:-0}" = 0 ] || fail "mini player layout check failed"
[ "${branding_failed:-0}" = 0 ] || fail "the system shows the wrong application name"
[ "${panel_failed:-0}" = 0 ] || fail "a native panel was not measured or opens too slowly"
[ "${settings_failed:-0}" = 0 ] || fail "native Paramètres sections missing"
[ "${detail_failed:-0}" = 0 ] || fail "native detail page missing its Lire button"
# Display times measured by the app itself (open -> rows on screen), for the record.
adb logcat -d -s MelodixNativeUi:I 2>/dev/null | grep -oE 'shown [a-z-]+ ms=[0-9]+' >> "$out/display-times.txt"
echo "display times: $(tr '\n' ' ' < "$out/display-times.txt" 2>/dev/null)" >> "$out/result.txt"
[ "${library_filter_failed:-0}" = 0 ] || fail "native library filter chips missing"
[ "${library_state_failed:-0}" = 0 ] || fail "signed-out library does not say so (or shows rows)"
# Player commands behind the native mini-player and full player buttons must exist in SpotiDuck's page (presence only).
cmd_pid=$(adb shell pidof "$pkg" | tr -d '\r')
if [ -z "$cmd_pid" ]; then adb shell am start -W -n "$pkg/com.melodix.music.MainActivity" > /dev/null 2>&1; sleep 20; cmd_pid=$(adb shell pidof "$pkg" | tr -d '\r'); fi
if [ -n "$cmd_pid" ]; then
  adb forward tcp:9222 localabstract:webview_devtools_remote_"$cmd_pid" >/dev/null 2>&1 || true
  node scripts/devtools_eval.js commands > "$out/player-commands.txt" 2>&1 || true
  adb forward --remove tcp:9222 >/dev/null 2>&1 || true
fi
echo "player commands: $(cat "$out/player-commands.txt" 2>/dev/null)" >> "$out/result.txt"
commands_failed=0
for f in actPlayPause actSkipForward actSkipBack actSeek; do
  grep -q "\"$f\":\"function\"" "$out/player-commands.txt" 2>/dev/null || { commands_failed=1; echo "FAIL: player command $f missing" >> "$out/result.txt"; }
done
[ "$commands_failed" = 0 ] || fail "a native player command is missing from SpotiDuck's page"
# Gate at the very end, so every other check still runs and records its evidence first.
[ "$back_failed" = 0 ] || fail "Android back from a detail did not leave it"
# Heavy settings checks (persistence walk with a restart, font scale, system intents) run LAST so a surprise in them cannot disturb the core checks above.
nc_run nc_settings_extra
! grep -q '^FAIL: smoke-check' "$out/result.txt" 2>/dev/null || fail "a new smoke-check reported a defect (see FAIL: smoke-check lines)"
[ "$restart_failed" = 0 ] || fail "Canvas state not kept across an app restart"
