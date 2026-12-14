#!/usr/bin/env bash
# Pure check helpers for preview_side_by_side_smoke.sh (sourced; also sourced by the smoke-sim harness with fake dumps).
# Rules: OK only with data, "FAIL: smoke-check" only when the data shows a defect, NOT VERIFIED when data is absent.
# Each helper reads files, appends one line to $out/result.txt, never exits. The smoke's final gate greps '^FAIL: smoke-check'.
nc_ok() { echo "OK: smoke-check $*" | tee -a "${out:-.}/result.txt"; }
nc_fail() { echo "FAIL: smoke-check $*" | tee -a "${out:-.}/result.txt"; }
nc_nv() { echo "NOT VERIFIED: smoke-check $*" | tee -a "${out:-.}/result.txt"; }
nc_bounds() { # $1 dump, $2 attribute regex (e.g. content-desc="Aléatoire") -> "x1 y1 x2 y2" of the first match, or nothing
  grep -oE "$2[^>]*bounds=\"\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]" "$1" 2>/dev/null | head -1 | grep -oE '\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]' | tr '][,' '  ' || true; }
nc_screen() { nc_bounds "$1" 'class="android.widget.FrameLayout"' | awk '{ print $3, $4 }'; } # "W H" of the first (root) FrameLayout
nc_tog() { grep -oE "content-desc=\"$2\" checkable=\"true\" checked=\"(true|false)\"" "$1" 2>/dev/null | head -1 | grep -oE 'checked="(true|false)"' | grep -oE '(true|false)' || true; }
nc_norm() { echo "$1" | tr -d ': \r' | tr 'a-f' 'A-F'; }
nc_pref() { # $1 = prefs xml text, $2 = key -> true|false|"" (as stored)
  echo "$1" | grep -oE "name=\"$2\" value=\"(true|false)\"" | head -1 | grep -oE 'value="(true|false)"' | grep -oE '(true|false)' || true; } # (it grepped checked=, so it always returned empty)
nc_prefstr() { echo "$1" | grep -oE "<string name=\"$2\">[^<]*" | head -1 | sed -E 's/.*>//' || true; } # $1 prefs xml, $2 key -> stored string
nc_saver() { grep -oE 'content-desc="Économiseur de données, (Automatique|Toujours activé|Toujours désactivé)"' "$1" 2>/dev/null | head -1 | sed -E 's/.*, ([^"]+)"$/\1/' || true; } # $1 dump -> the mode shown
nc_saver_label() { case "$1" in auto) echo Automatique;; on) echo "Toujours activé";; off) echo "Toujours désactivé";; *) echo "";; esac; }
nc_persist() { # $1 name, $2 state before toggle, $3 state after toggle, $4 state after restart, $5 optional stored pref after restart
  if [ -z "$2" ] || [ -z "$3" ] || [ "$2" = "$3" ]; then nc_nv "persistence $1: the switch did not flip in the dump (before=${2:-none} toggled=${3:-none})"; return; fi
  if [ -z "$4" ]; then nc_nv "persistence $1: switch not readable after restart"; return; fi
  if [ "$4" != "$3" ]; then nc_fail "persistence $1: toggled to $3 but $4 after an app restart"; return; fi
  if [ -n "${5:-}" ] && [ "$5" != "$3" ]; then nc_fail "persistence $1: screen says $4 after restart but the stored pref is $5"; return; fi
  nc_ok "persistence $1: $3 kept across restart${5:+ (pref $5)}"; }
nc_cert() { # $1 about dump, $2 expected SHA-256 (may be empty)
  local exp shown; exp=$(nc_norm "${2:-}")
  shown=$(grep -oE 'SHA-256 [0-9A-Fa-f:]{64,95}' "$1" 2>/dev/null | head -1 | cut -c9- || true); shown=$(nc_norm "$shown")
  if [ -z "$exp" ]; then nc_nv "about certificate: expected PREVIEW_CERT not available"; return; fi
  if [ -z "$shown" ]; then nc_nv "about certificate: no fingerprint shown in the dump"; return; fi
  if [ "$shown" = "$exp" ]; then nc_ok "about certificate matches PREVIEW_CERT"; else nc_fail "about certificate $shown differs from PREVIEW_CERT $exp"; fi; }
nc_version() { # $1 about dump, $2 = versionName installed, $3 = versionCode installed (info only)
  local shown; shown=$(grep -oE 'content-desc="Version, [^"]*"' "$1" 2>/dev/null | head -1 | sed 's/^content-desc="Version, //; s/"$//' || true)
  # The About page lists "Version" and its value as two text nodes (the value follows the label): read that form when there is no "Version, X" content-desc.
  [ -n "$shown" ] || shown=$(grep -oE 'text="[^"]*"' "$1" 2>/dev/null | sed 's/^text="//; s/"$//' | awk 'f&&NF{print;exit} $0=="Version"{f=1}' || true)
  if [ -z "${2:-}" ]; then nc_nv "about version: installed versionName unreadable"; return; fi
  if [ -z "$shown" ]; then nc_nv "about version: row value not in the dump (installed $2 code ${3:-?})"; return; fi
  if [ "$shown" = "$2" ]; then nc_ok "about version $shown = installed versionName (code ${3:-?})"; else nc_fail "about version '$shown' differs from installed versionName '$2'"; fi; }
nc_storage_val() { # $1 dump, $2 label -> the shown value text (empty when the row is absent)
  grep -oE "(content-desc|text)=\"$2[^\"]*\"" "$1" 2>/dev/null | head -1 | sed -E "s/^[a-z-]+=\"//; s/\"$//" || true; }
nc_storage() { # $1 dump read after >= 10 s; records both values, FAIL when one is still 'Calcul…'
  local l v seen=0 stuck=""
  for l in 'Cache d’images' 'Copies enregistrées'; do v=$(nc_storage_val "$1" "$l"); [ -n "$v" ] || continue; seen=$((seen+1))
    echo "storage row: $v" >> "${out:-.}/result.txt"; case "$v" in *'Calcul…'*) stuck="$stuck [$l]";; esac; done
  if [ "$seen" = 0 ]; then nc_nv "storage rows not in the dump"; elif [ -n "$stuck" ]; then nc_fail "storage still 'Calcul…' after 10 s:$stuck"; else nc_ok "storage sizes computed ($seen row(s))"; fi; }
nc_cats() { # $1 search-home dump, $2 density (default 2.6 = dp scale, i.e. 416 dpi)
  local b w h x1 y1 x2 y2 sw sh min; grep -q 'Parcourir tout' "$1" 2>/dev/null || { nc_nv "search categories: no 'Parcourir tout' header"; return; }
  b=$(nc_bounds "$1" 'content-desc="Catégorie [^"]*"'); [ -n "$b" ] || { nc_nv "search categories: no 'Catégorie …' card in the dump"; return; }
  read -r x1 y1 x2 y2 <<< "$b"; read -r sw sh <<< "$(nc_screen "$1")"; min=$(awk -v d="${2:-2.6}" 'BEGIN { printf "%d", 130 * d }')
  echo "search first category card: [$x1,$y1][$x2,$y2] width=$((x2 - x1)) min=$min screen=${sw:-?}x${sh:-?}" >> "${out:-.}/result.txt"
  if [ "$((x2 - x1))" -le 0 ] || [ "$((y2 - y1))" -le 0 ]; then nc_fail "search category card is empty ($b)"; return; fi
  if [ -n "${sw:-}" ] && [ "$x1" -ge "$sw" ]; then nc_fail "search category card starts off-screen (x1=$x1 >= $sw)"; return; fi
  if [ "$((x2 - x1))" -lt "$min" ]; then nc_fail "search category card too narrow ($((x2 - x1)) < $min px)"; return; fi
  nc_ok "search category card ${x1},${y1}-${x2},${y2} is sane"; }
nc_toggles() { # $1 full-player dump: Aléatoire / Répéter inside the screen, centres symmetric about the screen centre within 12 %
  local a r a1 a2 r1 r2 sw sh ca cr d; a=$(nc_bounds "$1" 'content-desc="Aléatoire"'); r=$(nc_bounds "$1" 'content-desc="Répéter"')
  { [ -n "$a" ] && [ -n "$r" ]; } || { nc_nv "player toggles: Aléatoire/Répéter not both in the dump"; return; }
  read -r a1 _ a2 _ <<< "$a"; read -r r1 _ r2 _ <<< "$r"; read -r sw sh <<< "$(nc_screen "$1")"
  [ -n "${sw:-}" ] && [ "$sw" -gt 0 ] || { nc_nv "player toggles: screen size unreadable"; return; }
  if [ "$a1" -lt 0 ] || [ "$a2" -gt "$sw" ] || [ "$r1" -lt 0 ] || [ "$r2" -gt "$sw" ] || [ "$a2" -le "$a1" ] || [ "$r2" -le "$r1" ]; then nc_fail "player toggles outside the screen (shuffle $a1-$a2, repeat $r1-$r2, width $sw)"; return; fi
  ca=$(( (a1 + a2) / 2 )); cr=$(( (r1 + r2) / 2 ))
  echo "player toggles centres: shuffle=$ca repeat=$cr screen-centre=$((sw / 2))" >> "${out:-.}/result.txt"
  if [ "$(( (ca + cr) / 2 - sw / 2 ))" -lt 0 ]; then d=$(( sw / 2 - (ca + cr) / 2 )); else d=$(( (ca + cr) / 2 - sw / 2 )); fi
  if [ "$((d * 100))" -gt "$((sw * 12))" ]; then nc_fail "player toggles not symmetric: midpoint off the screen centre by $d px (> 12 % of $sw)"; else nc_ok "player toggles symmetric (off by $d px of $sw)"; fi; }
nc_restore() { # $1 = the 'cache restored ...' log line (may be empty)
  local u; [ -n "${1:-}" ] || { nc_nv "restore log: no 'cache restored' line"; return; }
  u=$(echo "$1" | grep -oE 'unreadable=[0-9]+' | head -1 | cut -d= -f2 || true)
  if [ -z "$u" ]; then nc_nv "restore log: no unreadable= field in '$1'"; elif [ "$u" -gt 0 ]; then nc_fail "restore log reports unreadable=$u on a clean update: $1"; else nc_ok "restore log unreadable=0"; fi; }
