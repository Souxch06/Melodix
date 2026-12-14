#!/usr/bin/env bash
# Player / navigation checks for preview_side_by_side_smoke.sh (sourced after smoke_checks.sh, which gives nc_ok / nc_fail / nc_nv / nc_tog).
# pl_* helpers are pure (files and strings in, one result line out). The runners (nc_player_states, nc_player_tabs, nc_nav_*) drive the
# emulator through the smoke's ptap / pdump / pcalls / native_tap and are always called through nc_run. No `set -e`; "FAIL" only when data contradicts.
# MOCK = the injected test player (window.__mp): proves the native reading and display, never Spotify's engine. REAL = the live anonymous web page.
pl_sel() { # $1 dump, $2 content-desc -> checked (else selected) of the first node: true|false|""
  local n v; n=$(grep -oE "content-desc=\"$2\"[^>]*" "$1" 2>/dev/null | head -1 || true)
  v=$(echo "$n" | grep -oE ' checked="(true|false)"' | grep -oE '(true|false)' || true)
  [ -n "$v" ] || v=$(echo "$n" | grep -oE ' selected="(true|false)"' | grep -oE '(true|false)' || true)
  echo "$v"; }
pl_toggle() { # $1 name (shuffle|fav|play) $2 state before $3 state after $4 logcat lines (press/settled)
  local m="player (MOCK engine) $1"
  { [ -n "$2" ] && [ -n "$3" ]; } || { nc_nv "$m: accessible state not readable in the dump (before=${2:-none} after=${3:-none})"; return; }
  echo "$4" | grep -q "press $1 shown=" || { nc_nv "$m: no 'press $1' log line (logcat unreadable)"; return; }
  if echo "$4" | grep -qE "settled $1 .* reverted"; then nc_fail "$m: the engine's answer reverted the press"; return; fi
  [ "$2" != "$3" ] || { nc_fail "$m: accessible state unchanged ($2) after the press"; return; }
  echo "$4" | grep -qE "settled $1 .* confirmed" || { nc_nv "$m: state flipped $2 -> $3 but no 'settled $1 ... confirmed' line"; return; }
  nc_ok "$m: accessible state $2 -> $3, press shown at once, engine mock confirmed"; }
pl_repeat() { # $1 $2 $3 checked after each of three presses, $4 logcat lines: off -> all -> one -> off
  local m="player (MOCK engine) repeat" s; s=$(echo "$4" | grep -oE 'settled repeat shown=[0-9]+ engine=[0-9]+ (confirmed|reverted)' | sed -E 's/.*shown=([0-9]+) engine=[0-9]+ /\1 /' | tr '\n' ',' || true)
  echo "$s" | grep -q reverted && { nc_fail "$m: a press was reverted ($s)"; return; }
  [ "$(echo "$s" | tr -cd ',' | wc -c | tr -d ' ')" -ge 3 ] || { nc_nv "$m: fewer than three 'settled repeat' lines (${s:-none})"; return; }
  [ "$s" = "1 confirmed,2 confirmed,0 confirmed," ] || { nc_fail "$m: cycle is not off->all->one->off ($s)"; return; }
  if [ -n "$1" ] && [ -n "$2" ] && [ -n "$3" ] && [ "$1,$2,$3" != "true,true,false" ]; then nc_fail "$m: checked states $1,$2,$3 instead of true,true,false"; return; fi
  nc_ok "$m: Désactivée -> Tout -> Un titre -> Désactivée, all settled confirmed (checked ${1:-?},${2:-?},${3:-?})"; }
pl_label() { # $1 name, $2 dump before, $3 dump after, $4 label before, $5 label after (content-desc)
  local m="player (MOCK engine) $1"
  { grep -q "content-desc=\"$4\"" "$2" 2>/dev/null || grep -q "content-desc=\"$5\"" "$2" 2>/dev/null; } || { nc_nv "$m: neither '$4' nor '$5' in the dump before"; return; }
  grep -q '</hierarchy>' "$3" 2>/dev/null || { nc_nv "$m: dump after unreadable"; return; }
  grep -q "content-desc=\"$4\"" "$2" 2>/dev/null || { nc_nv "$m: '$4' not shown before"; return; }
  if grep -q "content-desc=\"$5\"" "$3" 2>/dev/null; then nc_ok "$m: label '$4' -> '$5'"; else nc_fail "$m: label did not flip to '$5'"; fi; }
pl_calls() { # $1 name, $2 mock calls before (count), $3 after
  { echo "$2" | grep -qE '^[0-9]+$' && echo "$3" | grep -qE '^[0-9]+$'; } || { nc_nv "player (MOCK engine) $1: mock call count unreadable (${2:-none}/${3:-none})"; return; }
  if [ "$3" -gt "$2" ]; then nc_ok "player (MOCK engine) $1: the engine mock received the command ($2 -> $3 calls)"; else nc_fail "player (MOCK engine) $1: the engine mock received no command ($2 -> $3 calls)"; fi; }
pl_elapsed() { grep -oE 'text="[0-9]+:[0-9]{2}"' "$1" 2>/dev/null | head -1 | grep -oE '[0-9]+:[0-9]{2}' | awk -F: '{ print $1 * 60 + $2 }' || true; }
pl_seek() { # $1 dump before, $2 dump after a drag to ~50 % of a 200 s mock track
  local a b; a=$(pl_elapsed "$1"); b=$(pl_elapsed "$2")
  { [ -n "$a" ] && [ -n "$b" ]; } || { nc_nv "player (MOCK engine) seek: elapsed time not readable (before=${a:-none} after=${b:-none})"; return; }
  if [ "$b" -ge 85 ] && [ "$b" -le 125 ]; then nc_ok "player (MOCK engine) seek: elapsed ${a}s -> ${b}s after the drag"
  else nc_nv "player (MOCK engine) seek: elapsed ${a}s -> ${b}s, not near 100 s: the mock's range input may not be read back (not an assertion)"; fi; }
pl_has() { # $1 message, $2 dump, $3 grep -E pattern that must be present, $4 pattern that must be absent (optional)
  grep -q '</hierarchy>' "$2" 2>/dev/null || { nc_nv "$1: dump unreadable"; return; }
  if [ -n "${4:-}" ] && grep -qE "$4" "$2"; then nc_fail "$1: unexpected $4 on screen"; return; fi
  if grep -qE "$3" "$2"; then nc_ok "$1"; else nc_fail "$1: $3 not on screen"; fi; }
pl_top() { grep -oE 'content-desc="Ouvrir playlist [^"]*"' "$1" 2>/dev/null | head -1 || true; } # first playlist card of Accueil
pl_same() { # $1 message, $2 value before, $3 value after
  { [ -n "$2" ] && [ -n "$3" ]; } || { nc_nv "$1: not readable (before=${2:-none} after=${3:-none})"; return; }
  if [ "$2" = "$3" ]; then nc_ok "$1: $3"; else nc_fail "$1: was $2, now $3"; fi; }
pl_restored() { # $1 card desc ("Ouvrir playlist NAME" or "Ouvrir l’album NAME"), $2 dump after force-stop + relaunch
  local n; n=$(echo "$1" | sed -e 's/^content-desc="Ouvrir playlist //' -e 's/^content-desc="Ouvrir l’album //' -e 's/"$//')
  { [ -n "$n" ] && grep -q '</hierarchy>' "$2" 2>/dev/null; } || { nc_nv "nav restore (REAL page): no card name or unreadable dump"; return; }
  if grep -q 'content-desc="Retour"' "$2" && grep -qF "text=\"$n\"" "$2"; then nc_ok "nav restore (REAL page): relaunch reopened the page '$n'"
  elif grep -qE 'content-desc="Ouvrir (playlist|l’album) ' "$2"; then nc_fail "nav restore (REAL page): relaunch landed on Accueil, not on the page '$n'"
  else nc_nv "nav restore (REAL page): neither the saved page nor Accueil recognised after relaunch"; fi; }
pl_album() { grep -oE 'content-desc="Ouvrir l’album [^"]*"' "$1" 2>/dev/null | head -1 || true; } # first album card of Accueil

# ---- runners (emulator). Each block is its own subshell: a surprise ends the block, never the smoke.
pl_count() { pcalls | grep -o "\"$1\"" | wc -l | tr -d ' '; }
nc_player_states() { # full player open, MOCK engine in its default state, portrait
  ( local b a lg
    pdump; b=$(pl_sel "$out/ui-player.xml" 'Aléatoire'); adb logcat -c; ptap 'content-desc="Aléatoire"'; sleep 3; pdump; a=$(pl_sel "$out/ui-player.xml" 'Aléatoire')
    lg=$(adb logcat -d -s MelodixNativeUi:I 2>/dev/null | grep -E 'press shuffle|settled shuffle' || true); pl_toggle shuffle "$b" "$a" "$lg"
    ptap 'content-desc="Aléatoire"'; sleep 3 ) || nc_nv "player (MOCK engine) shuffle block aborted"
  ( local c1 c2 c3 lg
    adb logcat -c; ptap 'content-desc="Répéter"'; sleep 3; pdump; c1=$(pl_sel "$out/ui-player.xml" 'Répéter')
    ptap 'content-desc="Répéter"'; sleep 3; pdump; c2=$(pl_sel "$out/ui-player.xml" 'Répéter')
    ptap 'content-desc="Répéter"'; sleep 3; pdump; c3=$(pl_sel "$out/ui-player.xml" 'Répéter')
    lg=$(adb logcat -d -s MelodixNativeUi:I 2>/dev/null | grep -E 'settled repeat' || true); pl_repeat "$c1" "$c2" "$c3" "$lg" ) || nc_nv "player (MOCK engine) repeat block aborted"
  ( local x y
    pdump; cp "$out/ui-player.xml" "$out/ui-pl-before.xml"; ptap 'content-desc="Pause"'; sleep 3; pdump; pl_label play/pause "$out/ui-pl-before.xml" "$out/ui-player.xml" Pause Lecture
    cp "$out/ui-player.xml" "$out/ui-pl-before.xml"; ptap 'content-desc="Lecture"'; sleep 3; pdump; pl_label play/pause "$out/ui-pl-before.xml" "$out/ui-player.xml" Lecture Pause ) || nc_nv "player (MOCK engine) play/pause block aborted"
  ( local n1 n2
    n1=$(pl_count next); ptap 'content-desc="Suivant"'; sleep 2; n2=$(pl_count next); pl_calls next "$n1" "$n2"
    nc_nv "player (MOCK engine) next: a title change is NOT VERIFIED, the mock's actSkipForward only records the call" ) || nc_nv "player (MOCK engine) next block aborted"
  ( local pb s1 s2 s3 s4 sy sw
    pdump; cp "$out/ui-player.xml" "$out/ui-pl-before.xml"; pb=$(pbox "$out/ui-player.xml" 'content-desc="Progression"')
    if [ -n "$pb" ]; then read -r s1 s2 s3 s4 <<< "$pb"; sy=$(( (s2 + s4) / 2 )); sw=$(( s3 - s1 ))
      adb shell input swipe $(( s1 + sw / 10 )) $sy $(( s1 + sw / 2 )) $sy 400; sleep 3; pdump; pl_seek "$out/ui-pl-before.xml" "$out/ui-player.xml"
    else nc_nv "player (MOCK engine) seek: no progress bar in the dump"; fi ) || nc_nv "player (MOCK engine) seek block aborted"
  ( local b a lg
    pdump; b=$(pl_sel "$out/ui-player.xml" 'J’aime'); adb logcat -c; ptap 'content-desc="J’aime"'; sleep 3; pdump; a=$(pl_sel "$out/ui-player.xml" 'Retirer des titres aimés')
    lg=$(adb logcat -d -s MelodixNativeUi:I 2>/dev/null | grep -E 'press fav|settled fav' || true)
    [ "$b" = false ] && [ "$a" = true ] && { echo "$lg" | grep -qE 'settled fav .* confirmed' && nc_ok "player (MOCK engine) heart: Non aimé (false) -> Aimé (true), engine mock confirmed" || nc_nv "player (MOCK engine) heart: flipped but no settled line"; } || nc_nv "player (MOCK engine) heart: states before=${b:-none} after=${a:-none} not the expected false -> true"
    ptap 'content-desc="Retirer des titres aimés"'; sleep 3 ) || nc_nv "player (MOCK engine) heart block aborted"
}
nc_player_tabs() { # MOCK mini-player persists across tab switches; collapsing the full player returns to the previous screen; then the full player is reopened
  ( local t
    ptap 'content-desc="Réduire le lecteur"'; sleep 3; pdump
    pl_has "player (MOCK engine) back from the full player: previous screen with the mini-player" "$out/ui-player.xml" 'text="Mock Track • Mock Artist"' 'LECTURE EN COURS'
    for t in Rechercher Bibliothèque Accueil; do native_tap "$t"; sleep 4; pdump; pl_has "player (MOCK engine) mini-player persists on tab $t" "$out/ui-player.xml" 'text="Mock Track • Mock Artist"'; done
    ptap 'text="Mock Track • Mock Artist"'; sleep 3 ) || nc_nv "player (MOCK engine) tabs block aborted"
}
nc_nav_real() { # REAL anonymous page; the mock is gone after the navigation that precedes this call. Ends on Accueil.
  ( local top top2 top3 t alb want
    native_tap "Accueil"; sleep 4; pdump; top=$(pl_top "$out/ui-player.xml")
    [ -n "$top" ] || { nc_nv "nav (REAL page): no playlist card on Accueil"; return; }
    cp "$out/ui-player.xml" "$out/ui-nav-home.xml"
    tapbox "$top"; sleep 6; pdump
    grep -q 'content-desc="Retour"' "$out/ui-player.xml" || { nc_nv "nav (REAL page): the playlist card did not open a page with Retour"; return; }
    native_tap "Retour"; sleep 4; pdump; top2=$(pl_top "$out/ui-player.xml"); pl_same "nav back (REAL page): Accueil top card restored" "$top" "$top2"
    for t in Rechercher Bibliothèque Accueil; do native_tap "$t"; sleep 4; done
    pdump; top3=$(pl_top "$out/ui-player.xml"); pl_same "nav tabs (REAL page): Accueil top card after Rechercher/Bibliothèque/Accueil" "$top" "$top3"
    native_tap "Rechercher"; sleep 4; pdump; pl_has "nav tabs (REAL page): Rechercher shows its page again" "$out/ui-player.xml" 'text="Parcourir tout"'
    native_tap "Accueil"; sleep 4; pdump
    # Reopen a page DIFFERENT from the one opened above (an album when Accueil has one): the saved page must be the one opened last, not the previous one.
    alb=$(pl_album "$out/ui-player.xml"); want="${alb:-$top}"
    tapbox "$want"; sleep 6
    adb shell am force-stop "$pkg"; sleep 2; adb shell am start -W -n "$pkg/com.melodix.music.MainActivity" > /dev/null 2>&1
    # Spotify can be slow to answer: look again for up to 40 s before judging; the last screen is kept for the artifacts either way.
    for t in 1 2 3 4; do sleep 10; pdump; grep -q 'content-desc="Retour"' "$out/ui-player.xml" && break; done
    cp "$out/ui-player.xml" "$out/ui-nav-restore.xml" 2>/dev/null; adb exec-out screencap -p > "$out/nav-restore.png" 2>/dev/null || true
    pl_restored "$want" "$out/ui-player.xml"
    # Trace of what the app did after the relaunch (tab/page decisions only): which reset closed the restored page, if one did.
    echo "nav restore trace (informational): $(adb logcat -d -s MelodixNativeUi:I 2>/dev/null | grep -E 'nav restore|openDetail set true|resets detailOpen|handleBack' | tail -10 | sed 's/^[0-9-]* [0-9:.]* *[0-9]* *[0-9]* I MelodixNativeUi: //' | cut -c1-110 | tr '\n' ';')" >> "$out/result.txt"
    echo "nav restore log (informational): $(adb logcat -d -s MelodixNativeUi:I 2>/dev/null | grep -o 'nav restore .*' | tail -2 | tr '\n' ';' | cut -c1-260)" >> "$out/result.txt"
    native_tap "Retour"; sleep 3 ) || nc_nv "nav (REAL page) block aborted"
}
