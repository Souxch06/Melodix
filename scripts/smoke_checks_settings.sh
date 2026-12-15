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
nc_layout_toggle() { # $1 library dump after "Liste", $2 after "Grille": the header button must offer the other layout (works on an empty library too)
  grep -q 'content-desc="Affichage en' "$1" 2>/dev/null && grep -q 'content-desc="Affichage en' "$2" 2>/dev/null || { nc_nv "library layout button: not in the dumps"; return; }
  if grep -q 'content-desc="Affichage en grille"' "$1" && grep -q 'content-desc="Affichage en liste"' "$2"; then nc_ok "library layout button follows the setting (list offers grid, grid offers list)"
  else nc_fail "library layout button does not follow the setting (after Liste: $(grep -o 'Affichage en [a-z]*' "$1" | head -1); after Grille: $(grep -o 'Affichage en [a-z]*' "$2" | head -1))"; fi; }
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
# The settings gear is in the Home header only, and it scrolls away with the home (CI 49422290377: 13 "'Paramètres' not found" after the
# hide-section block scrolled the home and after the layout block showed the Library tab). Home tab first, scrolled to the top, then the gear.
nc_settings() { native_tap "Accueil" >/dev/null 2>&1; sleep 2; to_top; native_tap "Paramètres"; }
# The root is recognised by its title; a root scrolled down (CI 49407647134: its rows on screen, the title above) is scrolled back up first,
# otherwise every block took it for a sub-page, found no "Retour" and gave up ("settings root not reachable") or spent its time limit.
nc_to_root() { local i; for i in 1 2 3 4; do root_shown && return 0; to_top; root_shown && return 0; native_tap "Retour" >/dev/null 2>&1 || nc_settings >/dev/null 2>&1; sleep 2; done; root_shown; }
nc_open_page() { row_tap "${1%%:*}" "${1#*:}" && sleep 2; } # "kind:regex"
nc_focus_line() { adb shell dumpsys window 2>/dev/null | tr -d '\r' | grep -m1 'mCurrentFocus' | sed 's/^ *//' || true; }
nc_intents() { # the three system rows: the action the row fires has a handler on this image, the tap opens a system screen (read from a dump), then the Preview is relaunched
  local spec name via act f
  for spec in 'Notifications|content-desc:Notifications|android.settings.APP_NOTIFICATION_SETTINGS' 'Bluetooth|content-desc:Appareils audio et Bluetooth|android.settings.BLUETOOTH_SETTINGS' 'Accessibilité|content-desc:Accessibilité|android.settings.ACCESSIBILITY_SETTINGS'; do
    name="${spec%%|*}"; via="${spec#*|}"; act="${via#*|}"; via="${via%%|*}"
    if adb shell cmd package resolve-activity --brief -a "$act" 2>/dev/null | tr -d '\r' | grep -q '/'; then nc_ok "intent $name: the action it fires ($act) has a handler on this device"
    else nc_nv "intent $name: no handler resolved for $act on this device"; continue; fi
    nc_to_root || { nc_nv "intent $name: settings root not reachable"; continue; }
    if [ "$name" = Accessibilité ]; then nc_open_page 'content-desc:Accessibilité' && row_tap content-desc 'Taille du texte' || { nc_nv "intent $name: row not found"; nc_recover; continue; }
    elif ! row_tap "${via%%:*}" "${via#*:}"; then nc_nv "intent $name: row not found"; continue; fi
    sleep 4; nc_sdump "$out/ui-nc-intent.xml"; f=$(nc_front_pkg "$out/ui-nc-intent.xml")
    case "$f" in "") nc_nv "intent $name: nothing readable after the tap";; "$pkg") nc_nv "intent $name: the tap did not leave the app (the row may open a dialog)";;
      *) if grep -qiE 'has stopped|keeps stopping|isn.t responding|ne répond pas|s.est arrêté' "$out/ui-nc-intent.xml"; then nc_fail "intent $name: crash or ANR dialog after the tap"; else nc_ok "intent $name: the tap opens a system screen ($f), no crash"; fi;; esac
    nc_recover
  done; }
nc_dump_back_ok() { # after Back: Melodix focused again, else relaunch it so the rest of the smoke is not stranded
  if nc_focus_line | grep -q "$pkg"; then nc_ok "$1: Back returns to Melodix"
  else nc_nv "$1: Back did not return to Melodix (relaunched)"; adb shell monkey -p "$pkg" -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1; sleep 8; nc_settings >/dev/null 2>&1; sleep 3; fi; }
nc_fontscale() {
  local old; old=$(adb shell settings get system font_scale 2>/dev/null | tr -d '\r' || true); [ "$old" = null ] || [ -z "$old" ] && old=1.0
  adb shell settings put system font_scale 1.3 >/dev/null 2>&1; sleep 4
  nc_settings >/dev/null 2>&1; sleep 3; nc_to_root >/dev/null 2>&1 || true
  nc_sdump "$out/ui-nc-font.xml"; nc_rows_sane "$out/ui-nc-font.xml"
  adb shell settings put system font_scale "$old" >/dev/null 2>&1; sleep 4
  nc_settings >/dev/null 2>&1; sleep 3; nc_to_root >/dev/null 2>&1 || true; }
nc_home_scan() { # $1 title, $2 dump file (the dump that contains the title, or the last one read) -> 0 when found; scrolls the home down to 5 times
  local k; for k in 1 2 3 4 5; do nc_sdump "$2"; nc_has_title "$2" "$1" && return 0; adb shell input swipe 540 1700 540 800 400; sleep 1; done; return 1; }
nc_hide_shelf() {
  local t s; nc_to_root || { nc_nv "hide home section: settings root not reachable"; return 0; }
  nc_open_page 'text:Sections affichées et leur ordre' || { nc_nv "hide home section: Accueil settings page not reachable"; return 0; }
  nc_sdump "$out/ui-nc-homeset.xml"; t=$(nc_first_shelf "$out/ui-nc-homeset.xml")
  if [ -z "$t" ]; then nc_shelf_effect "" /dev/null /dev/null ""; nc_to_root >/dev/null 2>&1; return 0; fi
  native_tap "Retour" >/dev/null 2>&1; sleep 2; native_tap "Retour" >/dev/null 2>&1; sleep 2; native_tap "Accueil" >/dev/null 2>&1; sleep 4
  nc_home_scan "$t" "$out/ui-nc-home-before.xml" || true
  nc_settings >/dev/null 2>&1; sleep 3; nc_open_page 'text:Sections affichées et leur ordre' || { nc_nv "hide home section: Accueil settings page not reachable (2)"; return 0; }
  row_tap content-desc "Afficher $(nc_esc "$t")" || { nc_nv "hide home section: switch row not found"; return 0; }
  sleep 1; nc_sdump "$out/ui-nc-homeset2.xml"; s=$(nc_sw_get "$out/ui-nc-homeset2.xml" "Afficher $t")
  native_tap "Retour" >/dev/null 2>&1; sleep 2; native_tap "Retour" >/dev/null 2>&1; sleep 2; native_tap "Accueil" >/dev/null 2>&1; sleep 4
  : > "$out/ui-nc-home-after.xml"; nc_home_scan "$t" "$out/ui-nc-home-after.xml" || true
  nc_shelf_effect "$t" "$out/ui-nc-home-before.xml" "$out/ui-nc-home-after.xml" "$s"
  nc_settings >/dev/null 2>&1; sleep 3; nc_open_page 'text:Sections affichées et leur ordre' && row_tap content-desc "Afficher $(nc_esc "$t")" >/dev/null 2>&1; sleep 1
  nc_sdump "$out/ui-nc-homeset3.xml"; [ "$(nc_sw_get "$out/ui-nc-homeset3.xml" "Afficher $t")" = true ] || echo "NOT VERIFIED: smoke-check hide home section: '$t' could not be shown again" >> "$out/result.txt"
  nc_to_root >/dev/null 2>&1 || true; }
nc_set_layout() { # $1 = Liste|Grille: Bibliothèque > Affichage par défaut > choice, back to the root
  nc_to_root || return 1; nc_open_page 'text:Tri et affichage par défaut' || return 1
  row_tap content-desc 'Affichage par défaut, [^"]*' || return 1; sleep 2; native_tap "$1" || return 1; sleep 1
  native_tap "Retour" >/dev/null 2>&1; sleep 2; nc_to_root; }
nc_layout() {
  local sh=1; nc_set_layout Liste || { nc_nv "library layout: setting not reachable"; return 0; }
  native_tap "Retour" >/dev/null 2>&1; sleep 2; native_tap "Bibliothèque" >/dev/null 2>&1 || { nc_nv "library layout: library tab not reachable"; return 0; }; sleep 6; nc_sdump "$out/ui-nc-lib-list.xml"
  nc_settings >/dev/null 2>&1; sleep 3; nc_set_layout Grille || { nc_nv "library layout: grid not selectable"; return 0; }
  native_tap "Retour" >/dev/null 2>&1; sleep 2; native_tap "Bibliothèque" >/dev/null 2>&1; sleep 5; nc_sdump "$out/ui-nc-lib-grid.xml"
  nc_layout_effect "$out/ui-nc-lib-list.xml" "$out/ui-nc-lib-grid.xml"
  nc_layout_toggle "$out/ui-nc-lib-list.xml" "$out/ui-nc-lib-grid.xml"
  nc_settings >/dev/null 2>&1; sleep 3; nc_set_layout Liste >/dev/null 2>&1 || true; }
nc_walk_pages() { # "title|kind:regex" of the pages whose switches are walked
  printf '%s\n' 'Thème et accent|content-desc:Thème et accent, [^"]*' 'Lecture|content-desc:Lecture' 'Données et stockage|content-desc:Données et stockage' 'Accueil|text:Sections affichées et leur ordre' 'Accessibilité|content-desc:Accessibilité' 'Contenu et affichage|text:Contenu explicite, Canvas, langue de Spotify'; }
nc_collect() { # $1 output file: "name<TAB>state<TAB>page" for the switches of every page (a name seen on an earlier page is skipped: shared prefs, one toggle)
  local spec title via k; local -a specs; : > "$1"; mapfile -t specs < <(nc_walk_pages)
  for spec in "${specs[@]}"; do title="${spec%%|*}"; via="${spec#*|}"
    nc_to_root >/dev/null 2>&1 || continue; nc_open_page "$via" || continue; to_top
    for k in 1 2 3; do nc_sdump "$out/ui-nc-walk.xml"
      nc_sw_list "$out/ui-nc-walk.xml" | while IFS=$'\t' read -r name st; do
        [ -n "$name" ] || continue; case "$name" in 'Réduire les animations'|'Filtre accueil '*) continue;; esac # the home chips (Filtre accueil …) sit in the home pane under the settings, not in them # same pref as Animations, inverted: toggling both would cancel out
        grep -qF "$name"$'\t' "$1" && continue
        case "$name" in 'Afficher '*) [ "$(grep -c '^Afficher ' "$1")" -ge 3 ] && continue;; esac # three home sections are enough, the walk stays short
        [ "$(wc -l < "$1")" -ge 30 ] && continue; printf '%s\t%s\t%s\t%s\n' "$name" "$st" "$title" "$via" >> "$1"; done
      adb shell input swipe 540 1700 540 800 500; sleep 1; done
  done; }
# ---- stranding guard: a tap that leaves the Preview (an Android settings row, the launcher) is LOGGED with the step that caused it, then undone
# by force-stopping the system Settings app and relaunching the Preview (Back/mCurrentFocus are not reliable enough on API 34).
nc_front_pkg() { grep -oE 'package="[^"]+"' "${1:-$out/ui-native.xml}" 2>/dev/null | grep -v 'com.android.systemui' | head -1 | cut -d'"' -f2 || true; }
nc_recover() { adb shell am force-stop com.android.settings >/dev/null 2>&1; adb shell am force-stop com.melodix.music >/dev/null 2>&1
  adb shell monkey -p "$pkg" -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1; sleep 10; nc_settings >/dev/null 2>&1; sleep 3; }
nc_stranded() { # $1 step, $2 dump taken AFTER the action ("" = take a fresh one: row_tap leaves the dump of the screen BEFORE its tap) -> 0 when the Preview is in front; else logs the step, recovers, returns 1
  local d="$2" f; if [ -z "$d" ]; then d="$out/ui-nc-strand.xml"; nc_sdump "$d"; fi
  f=$(nc_front_pkg "$d"); [ -z "$f" ] || [ "$f" = "$pkg" ] && return 0
  echo "INFO: settings walk stranded in $f after: $1 (recovered by relaunching the Preview)" >> "$out/result.txt"; nc_recover; return 1; }
nc_discover() { # block 1: the switches of every page, found once; the page-opening spec of each is kept in the file (4th column)
  local f="$out/nc-sw-before.tsv" n; nc_collect "$f"; n=$(wc -l < "$f" | tr -d ' ')
  [ "${n:-0}" -gt 0 ] || { nc_nv "persistence: no native switch found in the settings tree"; return 0; }
  echo "persistence walk: $n switch(es): $(cut -f1 "$f" | tr '\n' ',')" >> "$out/result.txt"; }
nc_toggle() { # block 2: every discovered switch toggled once (pages opened once each), then an app restart
  local f="$out/nc-sw-before.tsv" name st title via lastp="" r; local -a rows
  [ -s "$f" ] || { nc_nv "persistence toggle: no discovery file (block 1 did not complete)"; return 0; }
  : > "$out/nc-sw-toggled.tsv"; rm -f "$out/nc-restarted"; mapfile -t rows < "$f"
  for r in "${rows[@]}"; do IFS=$'\t' read -r name st title via <<< "$r"
    if [ "$title" != "$lastp" ]; then nc_to_root >/dev/null 2>&1 || true; nc_open_page "$via" || { lastp=""; continue; }; nc_stranded "open $title" "" || { lastp=""; continue; }; lastp="$title"; to_top; fi
    row_tap content-desc "$(nc_esc "$name")" || continue; sleep 1; nc_sdump "$out/ui-nc-walk.xml"
    nc_stranded "tap $name" "$out/ui-nc-walk.xml" || { lastp=""; continue; }
    printf '%s\t%s\t%s\n' "$name" "$(nc_sw_get "$out/ui-nc-walk.xml" "$name")" "$title" >> "$out/nc-sw-toggled.tsv"
  done
  adb shell log -t melodix-smoke "EXPECTED_STOP $pkg" 2>/dev/null; adb shell am force-stop "$pkg"; sleep 2
  adb shell monkey -p "$pkg" -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1; sleep 20; : > "$out/nc-restarted"; }
nc_verify() { # block 3: after the restart, every toggled switch is read back (persistence), then restored to its start value
  local f="$out/nc-sw-before.tsv" name st title via cur res lastp="" r k; local -a rows
  [ -e "$out/nc-restarted" ] || { nc_nv "persistence verify: the toggle block did not reach its restart"; return 0; }
  nc_settings >/dev/null 2>&1 || { nc_nv "persistence: settings not reachable after the restart"; return 0; }; sleep 4
  mapfile -t rows < "$f"
  for r in "${rows[@]}"; do IFS=$'\t' read -r name st title via <<< "$r"
    cur=$(grep -F "$name"$'\t' "$out/nc-sw-toggled.tsv" | head -1 | cut -f2); [ -n "$cur" ] || continue
    if [ "$title" != "$lastp" ]; then nc_to_root >/dev/null 2>&1 || true; nc_open_page "$via" || { nc_nv "persistence $name: page $title not reachable after restart"; lastp=""; continue; }; nc_stranded "reopen $title" "" || { lastp=""; continue; }; lastp="$title"; to_top; fi
    res=""; for k in 1 2 3; do nc_sdump "$out/ui-nc-walk.xml"; res=$(nc_sw_get "$out/ui-nc-walk.xml" "$name"); [ -n "$res" ] && break; adb shell input swipe 540 1700 540 800 400; sleep 1; done
    nc_persist "$name" "$st" "$cur" "$res"
    if [ -n "$res" ] && [ "$res" != "$st" ]; then row_tap content-desc "$(nc_esc "$name")" >/dev/null 2>&1; sleep 1; nc_sdump "$out/ui-nc-walk.xml"
      [ "$(nc_sw_get "$out/ui-nc-walk.xml" "$name")" = "$st" ] || echo "NOT VERIFIED: smoke-check persistence $name could not be restored to $st" >> "$out/result.txt"; fi
  done
  nc_to_root >/dev/null 2>&1 || true; }
nc_sw_find() { # $1 switch name, $2 dump file -> its state, scrolling down up to 4 times (a page longer than the screen)
  local k v; for k in 1 2 3 4 5; do nc_sdump "$2"; v=$(nc_sw_get "$2" "$1"); [ -n "$v" ] && { echo "$v"; return 0; }; adb shell input swipe 540 1700 540 800 400; sleep 1; done; echo ""; }
nc_reset() { # Données et stockage: data saver moved to another mode and "Confirmer avant d'effacer" toggled, Réinitialiser, both read back at their defaults
  local a0 a1 a2 b0 b1 b2 tgt c='Confirmer avant d’effacer'
  nc_to_root || { nc_nv "reset: settings root not reachable"; return 0; }; nc_open_page 'content-desc:Données et stockage' || { nc_nv "reset: Données et stockage not reachable"; return 0; }
  sleep 3; to_top; nc_sdump "$out/ui-nc-reset0.xml"; a0=$(nc_saver "$out/ui-nc-reset0.xml")
  tgt="Toujours activé"; [ "$a0" = "$tgt" ] && tgt="Toujours désactivé"
  [ -n "$a0" ] && { native_tap 'Économiseur de données, [^"]*' >/dev/null 2>&1; sleep 2; tap_text "$tgt" >/dev/null 2>&1; sleep 2; }
  nc_sdump "$out/ui-nc-reset1.xml"; a1=$(nc_saver "$out/ui-nc-reset1.xml")
  b0=$(nc_sw_find "$c" "$out/ui-nc-reset0b.xml")
  [ -n "$b0" ] && { row_tap content-desc "$c" >/dev/null 2>&1; sleep 1; }
  b1=$(nc_sw_find "$c" "$out/ui-nc-reset1b.xml")
  row_tap text 'Réinitialiser les réglages Melodix' >/dev/null 2>&1 || { nc_nv "reset: Réinitialiser row not found"; return 0; }; sleep 3
  nc_to_root >/dev/null 2>&1 || true; nc_open_page 'content-desc:Données et stockage' >/dev/null 2>&1; sleep 2; to_top
  nc_sdump "$out/ui-nc-reset2.xml"; a2=$(nc_saver "$out/ui-nc-reset2.xml"); b2=$(nc_sw_find "$c" "$out/ui-nc-reset2b.xml")
  nc_defaults_back 'data saver' Automatique "$a0" "$a1" "$a2"; nc_defaults_back 'confirm before clearing' true "$b0" "$b1" "$b2"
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
nc_settings_extra() { # called once, LAST in the smoke. Seven blocks, each with a foreground check and its own limit; the whole has a 28 min budget (the job is capped at 90 min)
  type row_tap >/dev/null 2>&1 && type native_tap >/dev/null 2>&1 || { nc_nv "settings extra checks: smoke helpers missing"; return 0; }
  local t0 spec b lim n rc t1; t0=$(date +%s)
  # The main smoke ends with the system app-info page and the normal app in front: start from a clean state, so that "Paramètres" is the Preview's row and not Android's.
  nc_recover
  # exit 137 in earlier runs = this function's own kill -9 at the limit (no memory kill: no lowmemorykiller line in logcat). Every block now logs its duration.
  for spec in "nc_discover 300" "nc_toggle 420" "nc_verify 420" "nc_reset 150" "nc_hide_shelf 240" "nc_layout 200" "nc_fontscale 90" "nc_intents 240"; do
    b="${spec% *}"; lim="${spec#* }"; n=$(( $(date +%s) - t0 ))
    if [ "$n" -ge 1680 ]; then nc_nv "$b skipped: the settings checks used their 28 min time budget"; continue; fi
    nc_ensure_fg || { nc_recover; nc_ensure_fg; } || { nc_nv "$b skipped: the Preview is not in the foreground and could not be brought back"; continue; }
    t1=$(date +%s); nc_timed "$lim" "$b"; rc=$?
    echo "timing: $b took $(( $(date +%s) - t1 )) s (limit ${lim} s, exit $rc)" >> "$out/result.txt"
    [ "$rc" -eq 0 ] || nc_nv "$b did not complete (exit $rc, limit ${lim}s): see the partial results above"
  done
  nc_ensure_fg >/dev/null 2>&1 || true
  nc_to_root >/dev/null 2>&1 || true; }
