#!/usr/bin/env bash
# Exercises scripts/smoke_checks_player.sh on synthetic dumps/logs (no adb). Usage: bash player.sh
here=$(cd "$(dirname "$0")" && pwd); root=$(cd "$here/../../../.." && pwd)
out=$(mktemp -d); export out; trap 'find "$out" -delete 2>/dev/null' EXIT; . "$root/scripts/smoke_checks.sh"; . "$root/scripts/smoke_checks_player.sh"
fails=0
expect() { local want="$1"; shift; : > "$out/result.txt"; "$@" >/dev/null 2>&1
  local got; got=$(grep -E '^(OK|FAIL|NOT VERIFIED): smoke-check' "$out/result.txt" | head -1 | sed -E 's/: smoke-check.*//')
  if [ "$got" = "$want" ]; then echo "pass  $want  $1 $2"; else echo "WRONG want=$want got=${got:-none}: $*"; fails=$((fails+1)); fi; }
d() { printf '%s' "$1" > "$out/$2"; }
H='</hierarchy>'
d '<n content-desc="Aléatoire" checkable="true" checked="false" clickable="true" selected="false"/>'"$H" s0
d '<n content-desc="Aléatoire" checkable="true" checked="true" clickable="true" selected="true"/>'"$H" s1
d '<n content-desc="Aléatoire" clickable="true" selected="true"/>' s2
[ "$(pl_sel "$out/s0" Aléatoire)" = false ] && [ "$(pl_sel "$out/s1" Aléatoire)" = true ] && [ "$(pl_sel "$out/s2" Aléatoire)" = true ] && [ -z "$(pl_sel "$out/s2" Autre)" ] && echo "pass  pl_sel" || { echo "WRONG pl_sel"; fails=$((fails+1)); }
P='I MelodixNativeUi: press shuffle shown=true
I MelodixNativeUi: settled shuffle shown=true engine=true confirmed'
expect OK pl_toggle shuffle false true "$P"
expect FAIL pl_toggle shuffle false false "$P"
expect FAIL pl_toggle shuffle false true "$(echo "$P" | sed 's/confirmed/reverted/')"
expect NOT\ VERIFIED pl_toggle shuffle "" true "$P"
expect NOT\ VERIFIED pl_toggle shuffle false true ""
expect NOT\ VERIFIED pl_toggle shuffle false true "press shuffle shown=true"
R='settled repeat shown=1 engine=1 confirmed
settled repeat shown=2 engine=2 confirmed
settled repeat shown=0 engine=0 confirmed'
expect OK pl_repeat true true false "$R"
expect OK pl_repeat "" "" "" "$R"
expect FAIL pl_repeat true true true "$R"
expect FAIL pl_repeat true true false "$(echo "$R" | sed '2s/shown=2 engine=2/shown=0 engine=0/')"
expect FAIL pl_repeat true true false "$(echo "$R" | sed '3s/confirmed/reverted/; 3s/engine=0/engine=2/')"
expect NOT\ VERIFIED pl_repeat true true false "$(echo "$R" | head -2)"
expect NOT\ VERIFIED pl_repeat true true false ""
d '<n content-desc="Pause"/>'"$H" l0; d '<n content-desc="Lecture"/>'"$H" l1; d '<n text="x"/>' l2
expect OK pl_label play "$out/l0" "$out/l1" Pause Lecture
expect FAIL pl_label play "$out/l0" "$out/l0" Pause Lecture
expect NOT\ VERIFIED pl_label play "$out/l2" "$out/l1" Pause Lecture
expect NOT\ VERIFIED pl_label play "$out/l0" "$out/l2" Pause Lecture
expect OK pl_calls next 2 3; expect FAIL pl_calls next 3 3; expect NOT\ VERIFIED pl_calls next "" 3; expect NOT\ VERIFIED pl_calls next 1 x
d '<n text="1:02"/><n text="-2:58"/>'"$H" e0; d '<n text="1:41"/><n text="-1:19"/>'"$H" e1; d '<n text="1:03"/>'"$H" e2; d '<n text="x"/>' e3
expect OK pl_seek "$out/e0" "$out/e1"; expect NOT\ VERIFIED pl_seek "$out/e0" "$out/e2"; expect NOT\ VERIFIED pl_seek "$out/e0" "$out/e3"
d '<n text="Mock Track"/>'"$H" m1; d '<n text="Mock Track"/><n text="LECTURE EN COURS"/>'"$H" m2
expect OK pl_has msg "$out/m1" 'text="Mock Track"' 'LECTURE EN COURS'; expect FAIL pl_has msg "$out/m2" 'text="Mock Track"' 'LECTURE EN COURS'
expect FAIL pl_has msg "$out/m1" 'text="Absent"'; expect NOT\ VERIFIED pl_has msg "$out/e3" 'text="Mock Track"'
expect OK pl_same msg 'a' 'a'; expect FAIL pl_same msg 'a' 'b'; expect NOT\ VERIFIED pl_same msg '' 'b'
C='content-desc="Ouvrir playlist Top Hits"'
d '<n content-desc="Retour"/><n text="Top Hits"/>'"$H" r1; d "<n $C/>$H" r2; d '<n text="Chargement"/>'"$H" r3
[ "$(pl_top "$out/r2")" = "$C" ] && echo "pass  pl_top" || { echo "WRONG pl_top"; fails=$((fails+1)); }
expect OK pl_restored "$C" "$out/r1"; expect FAIL pl_restored "$C" "$out/r2"; expect NOT\ VERIFIED pl_restored "$C" "$out/r3"; expect NOT\ VERIFIED pl_restored "" "$out/r1"; expect NOT\ VERIFIED pl_restored "$C" "$out/e3"
echo "failures: $fails"; exit "$fails"
