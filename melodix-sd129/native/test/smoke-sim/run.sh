#!/usr/bin/env bash
# Exercises scripts/smoke_checks.sh on synthetic dumps (no adb, no emulator). Usage: bash run.sh   (wired into nothing)
here=$(cd "$(dirname "$0")" && pwd); root=$(cd "$here/../../../.." && pwd)
out=$(mktemp -d); export out; . "$root/scripts/smoke_checks.sh"
fails=0
expect() { # $1 = expected prefix (OK|FAIL|NOT VERIFIED), rest = command
  local want="$1"; shift; : > "$out/result.txt"; "$@" >/dev/null 2>&1
  local got; got=$(grep -E '^(OK|FAIL|NOT VERIFIED): smoke-check' "$out/result.txt" | head -1 | sed -E 's/: smoke-check.*//')
  if [ "$got" = "$want" ]; then echo "pass  $want  $*"; else echo "WRONG want=$want got=${got:-none}: $*"; fails=$((fails+1)); fi; }
d() { printf '%s' "$1" > "$out/$2"; }
SCR='<node class="android.widget.FrameLayout" bounds="[0,0][1080,2400]"/>'
C=E3CEB66F4F67CCBD53D92272F5C6422C3B10664AA57A28512BBAFDB89657802F
CC=$(echo $C | sed -E 's/(..)/\1:/g; s/:$//')
d "<n text=\"SHA-256 $CC\"/>" a1; d '<n text="SHA-256 AA:BB"/>' a2; d '<n text="x"/>'  a3
d "<n text=\"SHA-256 $(echo $CC | tr A-F a-f)\"/>" a4
expect OK nc_cert "$out/a1" "$C"; expect OK nc_cert "$out/a4" "$C"; expect NOT\ VERIFIED nc_cert "$out/a3" "$C"; expect NOT\ VERIFIED nc_cert "$out/a1" ""
d "<n text=\"SHA-256 ${CC/E3/00}\"/>" a5; expect FAIL nc_cert "$out/a5" "$C"; expect NOT\ VERIFIED nc_cert "$out/a2" "$C"
d '<n content-desc="Version, 1.2.9-p3"/>' v1; d '<n text="Version"/>' v2
expect OK nc_version "$out/v1" 1.2.9-p3 42; expect FAIL nc_version "$out/v1" 1.2.9-p4 42; expect NOT\ VERIFIED nc_version "$out/v2" 1.2.9-p3 42; expect NOT\ VERIFIED nc_version "$out/v1" "" 42
d '<n content-desc="Cache d’images, 12 Mo sur cet appareil"/><n text="Copies enregistrées"/><n content-desc="Copies enregistrées, 3 Mo de pages"/>' s1
d '<n content-desc="Cache d’images, Calcul…"/>' s2; d '<n text="x"/>' s3
expect OK nc_storage "$out/s1"; expect FAIL nc_storage "$out/s2"; expect NOT\ VERIFIED nc_storage "$out/s3"
d "$SCR"'<n content-desc="Parcourir tout"/><n text="Parcourir tout"/><n content-desc="Catégorie Pop" bounds="[40,900][520,1100]"/>' c1
d "$SCR"'<n text="Parcourir tout"/><n content-desc="Catégorie Pop" bounds="[40,900][100,1100]"/>' c2
d "$SCR"'<n text="Parcourir tout"/><n content-desc="Catégorie Pop" bounds="[1100,900][1500,1100]"/>' c3
d "$SCR"'<n text="Parcourir tout"/><n content-desc="Catégorie Pop" bounds="[40,900][40,1100]"/>' c4; d "$SCR"'<n text="Parcourir tout"/>' c5; d "$SCR" c6
expect OK nc_cats "$out/c1" 2.6; expect FAIL nc_cats "$out/c2" 2.6; expect FAIL nc_cats "$out/c3" 2.6; expect FAIL nc_cats "$out/c4" 2.6; expect NOT\ VERIFIED nc_cats "$out/c5" 2.6; expect NOT\ VERIFIED nc_cats "$out/c6" 2.6
d "$SCR"'<n content-desc="Aléatoire" bounds="[100,2000][220,2120]"/><n content-desc="Répéter" bounds="[860,2000][980,2120]"/>' t1
d "$SCR"'<n content-desc="Aléatoire" bounds="[100,2000][220,2120]"/><n content-desc="Répéter" bounds="[500,2000][620,2120]"/>' t2
d "$SCR"'<n content-desc="Aléatoire" bounds="[100,2000][220,2120]"/><n content-desc="Répéter" bounds="[900,2000][1200,2120]"/>' t3
d "$SCR"'<n content-desc="Aléatoire" bounds="[100,2000][220,2120]"/>' t4
expect OK nc_toggles "$out/t1"; expect FAIL nc_toggles "$out/t2"; expect FAIL nc_toggles "$out/t3"; expect NOT\ VERIFIED nc_toggles "$out/t4"
expect OK nc_restore 'cache restored details=2 library=5 unreadable=0'; expect FAIL nc_restore 'cache restored details=2 unreadable=3'; expect NOT\ VERIFIED nc_restore ''; expect NOT\ VERIFIED nc_restore 'cache restored details=2'
P='<map><boolean name="data_saver" value="true" /></map>'
expect OK nc_persist ds false true true "$(nc_pref "$P" data_saver)"; expect OK nc_persist ds false true true ""
expect FAIL nc_persist ds false true false ""; expect FAIL nc_persist ds false true true false; expect NOT\ VERIFIED nc_persist ds false true ""; expect NOT\ VERIFIED nc_persist ds false false false; expect NOT\ VERIFIED nc_persist ds "" "" ""
d '<node content-desc="Économiseur de données" checkable="true" checked="true"/>' g1; [ "$(nc_tog "$out/g1" 'Économiseur de données')" = true ] && echo "pass  nc_tog" || { echo "WRONG nc_tog"; fails=$((fails+1)); }
echo "failures: $fails"; exit "$fails"
