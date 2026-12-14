#!/usr/bin/env bash
# Settings smoke checks (sourced by preview_side_by_side_smoke.sh after smoke_checks.sh; also by the smoke-sim harness with synthetic dumps).
# Same rules as smoke_checks.sh: OK only with data, "FAIL: smoke-check" only when the data contradicts, NOT VERIFIED otherwise. Never exits, never set -e.
nc_esc() { printf '%s' "$1" | sed -e 's/[][().*+?|{}^$\\]/\\&/g'; }
nc_sw_list() { # $1 dump -> "name<TAB>state" for each native switch (content-desc + checkable + checked), first occurrence only
  grep -oE 'content-desc="[^"]+" checkable="true" checked="(true|false)"' "$1" 2>/dev/null | sed -E 's/^content-desc="([^"]+)" checkable="true" checked="(true|false)"$/\1\t\2/' | awk -F'\t' '!s[$1]++' || true; }
nc_sw_get() { # $1 dump, $2 name -> true|false|""
  grep -oE "content-desc=\"$(nc_esc "$2")\" checkable=\"true\" checked=\"(true|false)\"" "$1" 2>/dev/null | head -1 | grep -oE 'checked="(true|false)"' | grep -oE '(true|false)' || true; }
nc_flip() { case "$1" in true) echo false;; false) echo true;; *) echo "";; esac; }
nc_first_shelf() { # $1 Accueil settings dump -> title of the first Spotify shelf ("Afficher X" that is not one of the four personal sections)
  nc_sw_list "$1" | cut -f1 | grep '^Afficher ' | sed 's/^Afficher //' | grep -vxE 'Reprendre la lecture|Écoutés récemment|Consultés récemment|Artistes écoutés' | head -1 || true; }
nc_has_title() { grep -qF "=\"$2\"" "$1" 2>/dev/null; } # the title as a whole text/content-desc value
nc_shelf_effect() { # $1 title, $2 home dump before hiding (title must be there), $3 home dump after, $4 state of its switch after the tap (false = hidden)
  if [ -z "$1" ]; then nc_nv "hide home section: no Spotify shelf listed on the Accueil settings page"; return; fi
  if ! nc_has_title "$2" "$1"; then nc_nv "hide home section: '$1' not in the home dump before hiding"; return; fi
  if [ "$4" != false ]; then nc_nv "hide home section: its switch did not turn off (${4:-unreadable})"; return; fi
  if [ ! -s "$3" ]; then nc_nv "hide home section: no home dump after hiding"; return; fi
  if nc_has_title "$3" "$1"; then nc_fail "hide home section: '$1' still on the home after being hidden"; else nc_ok "hide home section: '$1' removed from the home"; fi; }
nc_colcount() { # $1 library dump -> number of distinct left edges among clickable cards between 15 % and 60 % of the screen width (a grid has cards side by side)
  local W; W=$(grep -oE 'bounds="\[0,0\]\[[0-9]+,[0-9]+\]' "$1" 2>/dev/null | head -1 | grep -oE '\]\[[0-9]+' | tr -d '][' || true); [ -n "$W" ] || { echo 0; return; }
  grep -oE 'clickable="true"[^>]*bounds="\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]' "$1" 2>/dev/null | grep -oE '\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]' | tr '][,' '   ' \
    | awk -v w="$W" '{ cw = $3 - $1; if ($4 - $2 > 100 && cw * 100 >= w * 15 && cw * 100 <= w * 60) print $1 }' | sort -u | wc -l | tr -d ' '; }
nc_layout_effect() { # $1 dump with layout=list, $2 dump with layout=grid
  local l g; l=$(nc_colcount "$1"); g=$(nc_colcount "$2")
  if [ "${l:-0}" = 0 ] && [ "${g:-0}" = 0 ]; then nc_nv "library layout: no cards in either dump (empty or signed-out library)"; return; fi
  if [ "$g" -gt "$l" ]; then nc_ok "library layout: grid has $g card column(s) against $l in the list"; else nc_nv "library layout: dumps do not tell the layouts apart (list=$l grid=$g)"; fi; }
nc_rows_sane() { # $1 settings root dump read at a big font scale
  grep -q 'text="Paramètres et confidentialité"' "$1" 2>/dev/null || { nc_nv "font scale: settings root not in the dump"; return; }
  local rows empty; rows=$(grep -oE 'content-desc="[^"]+"[^>]*bounds="\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]' "$1" | grep -vE 'content-desc="(Retour|Accueil|Rechercher|Bibliothèque)' | wc -l | tr -d ' ')
  empty=$(grep -oE '(text|content-desc)="[^"]+"[^>]*bounds="\[([0-9]+),([0-9]+)\]\[([0-9]+),([0-9]+)\]' "$1" | grep -oE '\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]$' | tr '[],' '   ' | awk '$3 <= $1 || $4 <= $2 { n++ } END { print n + 0 }')
  if [ "${rows:-0}" -lt 5 ]; then nc_nv "font scale: only $rows row(s) readable"; elif [ "${empty:-0}" -gt 0 ]; then nc_fail "font scale: $empty labelled node(s) with empty bounds"; else nc_ok "font scale: $rows rows, none with empty bounds"; fi; }
nc_defaults_back() { # $1 name, $2 default (true|false), $3 state before the tap, $4 state after the tap, $5 state after Réinitialiser
  if [ -z "$3" ] || [ -z "$4" ] || [ "$3" = "$4" ]; then nc_nv "reset $1: the switch did not flip (before=${3:-none} toggled=${4:-none})"; return; fi
  if [ -z "$5" ]; then nc_nv "reset $1: switch not readable after the reset"; return; fi
  if [ "$5" = "$2" ]; then nc_ok "reset $1: back to its default ($2)"; else nc_fail "reset $1: $5 after Réinitialiser, default is $2"; fi; }
nc_focus() { # $1 what, $2 focus text (dumpsys window mCurrentFocus / top activity), $3 package
  if [ -z "$2" ]; then nc_nv "$1: no focus line readable"; return; fi
  if echo "$2" | grep -qiE 'Application Error|has stopped|keeps stopping|isn.t responding|not responding|ne répond pas|s.est arrêté'; then nc_fail "$1: crash or ANR dialog in focus ($2)"; return; fi
  if echo "$2" | grep -qE "$3|com.android.settings|permissioncontroller|com.google.android.settings|bluetooth|chooser"; then nc_ok "$1: no crash (focus: $2)"; else nc_nv "$1: focus is $2 (neither Melodix nor a settings screen)"; fi; }

# ---- device part: uses the main smoke's helpers (native_tap, row_tap, tap_text, to_top, root_shown). Each block ends back on the settings root, or says NOT VERIFIED.
nc_sdump() { adb exec-out uiautomator dump /dev/tty > "$1" 2>>"${out:-.}/uiautomator-stderr.txt" || true; }
nc_to_root() { local i; for i in 1 2 3 4; do root_shown && return 0; native_tap "Retour" >/dev/null 2>&1 || native_tap "Paramètres" >/dev/null 2>&1; sleep 2; done; root_shown; }
nc_open_page() { row_tap "${1%%:*}" "${1#*:}" && sleep 2; } # "kind:regex"
nc_focus_line() { adb shell dumpsys window 2>/dev/null | tr -d '\r' | grep -m1 'mCurrentFocus' | sed 's/^ *//' || true; }
nc_intents() { # system-intent rows: no crash, Back returns to Melodix
  local spec name via i f; for spec in 'Notifications|content-desc:Notifications' 'Bluetooth|content-desc:Appareils audio et Bluetooth'; do
    name="${spec%%|*}"; via="${spec#*|}"; nc_to_root || { nc_nv "intent $name: settings root not reachable"; continue; }
    if ! row_tap "${via%%:*}" "${via#*:}"; then nc_nv "intent $name: row not found"; continue; fi
    sleep 3; f=$(nc_focus_line); nc_focus "intent $name" "$f" "$pkg"
    for i in 1 2 3; do adb shell input keyevent 4; sleep 2; echo "$(nc_focus_line)" | grep -q "$pkg" && break; done
    nc_dump_back_ok "intent $name"
  done
  nc_to_root || { nc_nv "intent Accessibilité: settings root not reachable"; return 0; }
  if nc_open_page 'content-desc:Accessibilité' && row_tap content-desc 'Taille du texte'; then
    sleep 3; f=$(nc_focus_line); nc_focus "intent Accessibilité" "$f" "$pkg"
    for i in 1 2 3; do adb shell input keyevent 4; sleep 2; echo "$(nc_focus_line)" | grep -q "$pkg" && break; done
    nc_dump_back_ok "intent Accessibilité"; nc_to_root >/dev/null 2>&1 || true
  else nc_nv "intent Accessibilité: row not found"; fi; }
nc_dump_back_ok() { # after Back: Melodix focused again, else relaunch it so the rest of the smoke is not stranded
  if nc_focus_line | grep -q "$pkg"; then nc_ok "$1: Back returns to Melodix"
  else nc_nv "$1: Back did not return to Melodix (relaunched)"; adb shell monkey -p "$pkg" -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1; sleep 8; native_tap "Paramètres" >/dev/null 2>&1; sleep 3; fi; }
nc_fontscale() {
  local old; old=$(adb shell settings get system font_scale 2>/dev/null | tr -d '\r' || true); [ "$old" = null ] || [ -z "$old" ] && old=1.0
  adb shell settings put system font_scale 1.3 >/dev/null 2>&1; sleep 4
  native_tap "Paramètres" >/dev/null 2>&1; sleep 3; nc_to_root >/dev/null 2>&1 || true
  nc_sdump "$out/ui-nc-font.xml"; nc_rows_sane "$out/ui-nc-font.xml"
  adb shell settings put system font_scale "$old" >/dev/null 2>&1; sleep 4
  native_tap "Paramètres" >/dev/null 2>&1; sleep 3; nc_to_root >/dev/null 2>&1 || true; }
nc_home_scan() { # $1 title, $2 dump file (the dump that contains the title, or the last one read) -> 0 when found; scrolls the home down to 5 times
  local k; for k in 1 2 3 4 5; do nc_sdump "$2"; nc_has_title "$2" "$1" && return 0; adb shell input swipe 540 1700 540 800 400; sleep 1; done; return 1; }
nc_hide_shelf() {
  local t s; nc_to_root || { nc_nv "hide home section: settings root not reachable"; return 0; }
  nc_open_page 'text:Sections affichées et leur ordre' || { nc_nv "hide home section: Accueil settings page not reachable"; return 0; }
  nc_sdump "$out/ui-nc-homeset.xml"; t=$(nc_first_shelf "$out/ui-nc-homeset.xml")
  if [ -z "$t" ]; then nc_shelf_effect "" /dev/null /dev/null ""; nc_to_root >/dev/null 2>&1; return 0; fi
  native_tap "Retour" >/dev/null 2>&1; sleep 2; native_tap "Retour" >/dev/null 2>&1; sleep 2; native_tap "Accueil" >/dev/null 2>&1; sleep 4
  nc_home_scan "$t" "$out/ui-nc-home-before.xml" || true
  native_tap "Paramètres" >/dev/null 2>&1; sleep 3; nc_open_page 'text:Sections affichées et leur ordre' || { nc_nv "hide home section: Accueil settings page not reachable (2)"; return 0; }
  row_tap content-desc "Afficher $(nc_esc "$t")" || { nc_nv "hide home section: switch row not found"; return 0; }
  sleep 1; nc_sdump "$out/ui-nc-homeset2.xml"; s=$(nc_sw_get "$out/ui-nc-homeset2.xml" "Afficher $t")
  native_tap "Retour" >/dev/null 2>&1; sleep 2; native_tap "Retour" >/dev/null 2>&1; sleep 2; native_tap "Accueil" >/dev/null 2>&1; sleep 4
  : > "$out/ui-nc-home-after.xml"; nc_home_scan "$t" "$out/ui-nc-home-after.xml" || true
  nc_shelf_effect "$t" "$out/ui-nc-home-before.xml" "$out/ui-nc-home-after.xml" "$s"
  native_tap "Paramètres" >/dev/null 2>&1; sleep 3; nc_open_page 'text:Sections affichées et leur ordre' && row_tap content-desc "Afficher $(nc_esc "$t")" >/dev/null 2>&1; sleep 1
  nc_sdump "$out/ui-nc-homeset3.xml"; [ "$(nc_sw_get "$out/ui-nc-homeset3.xml" "Afficher $t")" = true ] || echo "NOT VERIFIED: smoke-check hide home section: '$t' could not be shown again" >> "$out/result.txt"
  nc_to_root >/dev/null 2>&1 || true; }
nc_set_layout() { # $1 = Liste|Grille: Bibliothèque > Affichage par défaut > choice, back to the root
  nc_to_root || return 1; nc_open_page 'text:Tri et affichage par défaut' || return 1
  row_tap content-desc 'Affichage par défaut, [^"]*' || return 1; sleep 2; native_tap "$1" || return 1; sleep 1
  native_tap "Retour" >/dev/null 2>&1; sleep 2; nc_to_root; }
nc_layout() {
  local sh=1; nc_set_layout Liste || { nc_nv "library layout: setting not reachable"; return 0; }
  native_tap "Retour" >/dev/null 2>&1; sleep 2; native_tap "Bibliothèque" >/dev/null 2>&1 || { nc_nv "library layout: library tab not reachable"; return 0; }; sleep 6; nc_sdump "$out/ui-nc-lib-list.xml"
  native_tap "Paramètres" >/dev/null 2>&1; sleep 3; nc_set_layout Grille || { nc_nv "library layout: grid not selectable"; return 0; }
  native_tap "Retour" >/dev/null 2>&1; sleep 2; native_tap "Bibliothèque" >/dev/null 2>&1; sleep 5; nc_sdump "$out/ui-nc-lib-grid.xml"
  nc_layout_effect "$out/ui-nc-lib-list.xml" "$out/ui-nc-lib-grid.xml"
  native_tap "Paramètres" >/dev/null 2>&1; sleep 3; nc_set_layout Liste >/dev/null 2>&1 || true; }
nc_walk_pages() { # "title|kind:regex" of the pages whose switches are walked
  printf '%s\n' 'Thème et accent|content-desc:Thème et accent, [^"]*' 'Lecture|content-desc:Lecture' 'Données et stockage|content-desc:Données et stockage' 'Accueil|text:Sections affichées et leur ordre' 'Accessibilité|content-desc:Accessibilité' 'Contenu et affichage|text:Contenu explicite, Canvas, langue de Spotify'; }
nc_collect() { # $1 output file: "name<TAB>state<TAB>page" for the switches of every page (a name seen on an earlier page is skipped: shared prefs, one toggle)
  local spec title via k; local -a specs; : > "$1"; mapfile -t specs < <(nc_walk_pages)
  for spec in "${specs[@]}"; do title="${spec%%|*}"; via="${spec#*|}"
    nc_to_root >/dev/null 2>&1 || continue; nc_open_page "$via" || continue; to_top
    for k in 1 2 3; do nc_sdump "$out/ui-nc-walk.xml"
      nc_sw_list "$out/ui-nc-walk.xml" | while IFS=$'\t' read -r name st; do
        [ -n "$name" ] || continue; case "$name" in 'Réduire les animations') continue;; esac # same pref as Animations, inverted: toggling both would cancel out
        grep -qF "$name"$'\t' "$1" && continue
        case "$name" in 'Afficher '*) [ "$(grep -c '^Afficher ' "$1")" -ge 3 ] && continue;; esac # three home sections are enough, the walk stays short
        [ "$(wc -l < "$1")" -ge 30 ] && continue; printf '%s\t%s\t%s\n' "$name" "$st" "$title" >> "$1"; done
      adb shell input swipe 540 1700 540 800 500; sleep 1; done
  done; }
nc_persistence() {
  local f="$out/nc-sw-before.tsv" name st title via cur res=0 n k r; local -a rows
  nc_collect "$f"; n=$(wc -l < "$f" | tr -d ' '); [ "${n:-0}" -gt 0 ] || { nc_nv "persistence: no native switch found in the settings tree"; return 0; }
  echo "persistence walk: $n switch(es): $(cut -f1 "$f" | tr '\n' ',')" >> "$out/result.txt"
  # toggle every switch once (page by page, in dump order)
  : > "$out/nc-sw-toggled.tsv"; local lastp=""
  mapfile -t rows < "$f"
  for r in "${rows[@]}"; do IFS=$'\t' read -r name st title <<< "$r"
    via=$(nc_walk_pages | grep -F "$title|" | head -1); via="${via#*|}"
    if [ "$title" != "$lastp" ]; then nc_to_root >/dev/null 2>&1 || true; nc_open_page "$via" || { lastp=""; continue; }; lastp="$title"; to_top; fi
    row_tap content-desc "$(nc_esc "$name")" || continue; sleep 1; nc_sdump "$out/ui-nc-walk.xml"
    printf '%s\t%s\t%s\n' "$name" "$(nc_sw_get "$out/ui-nc-walk.xml" "$name")" "$title" >> "$out/nc-sw-toggled.tsv"
  done
  adb shell log -t melodix-smoke "EXPECTED_STOP $pkg" 2>/dev/null; adb shell am force-stop "$pkg"; sleep 2
  adb shell monkey -p "$pkg" -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1; sleep 20
  native_tap "Paramètres" >/dev/null 2>&1 || { nc_nv "persistence: settings not reachable after the restart"; return 0; }; sleep 4
  # read every switch back after the restart, and restore the ones that differ from their start value
  lastp=""
  for r in "${rows[@]}"; do IFS=$'\t' read -r name st title <<< "$r"
    cur=$(grep -F "$name"$'\t' "$out/nc-sw-toggled.tsv" | head -1 | cut -f2)
    via=$(nc_walk_pages | grep -F "$title|" | head -1); via="${via#*|}"
    if [ "$title" != "$lastp" ]; then nc_to_root >/dev/null 2>&1 || true; nc_open_page "$via" || { nc_nv "persistence $name: page $title not reachable after restart"; lastp=""; continue; }; lastp="$title"; to_top; fi
    for k in 1 2 3; do nc_sdump "$out/ui-nc-walk.xml"; res=$(nc_sw_get "$out/ui-nc-walk.xml" "$name"); [ -n "$res" ] && break; adb shell input swipe 540 1700 540 800 400; sleep 1; done
    nc_persist "$name" "$st" "$cur" "$res"
    if [ -n "$res" ] && [ "$res" != "$st" ]; then row_tap content-desc "$(nc_esc "$name")" >/dev/null 2>&1; sleep 1; nc_sdump "$out/ui-nc-walk.xml"
      [ "$(nc_sw_get "$out/ui-nc-walk.xml" "$name")" = "$st" ] || echo "NOT VERIFIED: smoke-check persistence $name could not be restored to $st" >> "$out/result.txt"; fi
  done
  nc_to_root >/dev/null 2>&1 || true; }
nc_reset() { # last: toggle two switches of Données et stockage away from their defaults, Réinitialiser, read them back
  local a0 a1 a2 b0 b1 b2
  nc_to_root || { nc_nv "reset: settings root not reachable"; return 0; }; nc_open_page 'content-desc:Données et stockage' || { nc_nv "reset: Données et stockage not reachable"; return 0; }
  sleep 3; nc_sdump "$out/ui-nc-reset0.xml"; a0=$(nc_sw_get "$out/ui-nc-reset0.xml" 'Économiseur de données'); b0=$(nc_sw_get "$out/ui-nc-reset0.xml" 'Confirmer avant d’effacer')
  [ -n "$a0" ] && native_tap 'Économiseur de données' >/dev/null 2>&1; [ -n "$b0" ] && row_tap content-desc 'Confirmer avant d’effacer' >/dev/null 2>&1; sleep 1
  nc_sdump "$out/ui-nc-reset1.xml"; a1=$(nc_sw_get "$out/ui-nc-reset1.xml" 'Économiseur de données'); b1=$(nc_sw_get "$out/ui-nc-reset1.xml" 'Confirmer avant d’effacer')
  row_tap text 'Réinitialiser les réglages Melodix' >/dev/null 2>&1 || { nc_nv "reset: Réinitialiser row not found"; return 0; }; sleep 3
  nc_to_root >/dev/null 2>&1 || true; nc_open_page 'content-desc:Données et stockage' >/dev/null 2>&1; sleep 2
  nc_sdump "$out/ui-nc-reset2.xml"; a2=$(nc_sw_get "$out/ui-nc-reset2.xml" 'Économiseur de données'); b2=$(nc_sw_get "$out/ui-nc-reset2.xml" 'Confirmer avant d’effacer')
  nc_defaults_back 'data saver' false "$a0" "$a1" "$a2"; nc_defaults_back 'confirm before clearing' true "$b0" "$b1" "$b2"
  nc_to_root >/dev/null 2>&1 || true; }
# Foreground = a uiautomator dump with nodes of the Preview. `dumpsys window mCurrentFocus` is NOT reliable on API 34: it showed the launcher 114 times in one run while the app answered every tap and dump.
nc_fg() { nc_sdump "$out/ui-nc-fg.xml"; grep -q "package=\"$pkg\"" "$out/ui-nc-fg.xml" 2>/dev/null || nc_focus_line | grep -q "$pkg"; }
nc_ensure_fg() { nc_fg && return 0; adb shell monkey -p "$pkg" -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1; sleep 10; nc_fg; }
nc_timed() { # $1 = seconds, then a command: it runs in a subshell that is killed after $1 s (a stuck block must never use the job's time)
  local lim="$1" p w rc; shift
  ( "$@" ) & p=$!
  ( sleep "$lim"; kill -9 "$p" 2>/dev/null ) >/dev/null 2>&1 & w=$!
  wait "$p" 2>/dev/null; rc=$?
  kill "$w" 2>/dev/null; wait "$w" 2>/dev/null
  return $rc; }
nc_settings_extra() { # called once, LAST in the smoke. Each block: foreground check, own time limit; the whole thing has a 14 min budget (the CI job is capped at 60 min)
  type row_tap >/dev/null 2>&1 && type native_tap >/dev/null 2>&1 || { nc_nv "settings extra checks: smoke helpers missing"; return 0; }
  local t0 spec b lim n rc; t0=$(date +%s)
  # System intents (Notifications, Bluetooth, Accessibilité) are NOT exercised in CI: they leave the app for system screens and, on API 34, stranded the
  # run on the launcher until the job timeout. nc_intents stays in this file for a manual run; the gap is stated, not hidden.
  nc_nv "system intents (Notifications, Bluetooth, Accessibilité): not exercised in CI (they left the app and exhausted the job time)"
  # On the launcher, tapping "Paramètres" opens ANDROID's Settings app (same label): so the Preview must be in front before every block.
  for spec in "nc_persistence 420" "nc_reset 90" "nc_hide_shelf 120" "nc_layout 100" "nc_fontscale 60"; do
    b="${spec% *}"; lim="${spec#* }"; n=$(( $(date +%s) - t0 ))
    if [ "$n" -ge 840 ]; then nc_nv "$b skipped: the heavy settings checks used their 14 min time budget"; continue; fi
    nc_ensure_fg || { nc_nv "$b skipped: the Preview is not in the foreground and could not be brought back"; continue; }
    nc_timed "$lim" "$b"; rc=$?
    [ "$rc" -eq 0 ] || nc_nv "$b did not complete (exit $rc, limit ${lim}s): see the partial results above"
  done
  nc_ensure_fg >/dev/null 2>&1 || true
  nc_to_root >/dev/null 2>&1 || true; }
