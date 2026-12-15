#!/usr/bin/env bash
# Exercises scripts/smoke_checks.sh on synthetic dumps (no adb, no emulator). Usage: bash run.sh   (wired into nothing)
here=$(cd "$(dirname "$0")" && pwd); root=$(cd "$here/../../../.." && pwd)
out=$(mktemp -d); export out; trap 'find "$out" -delete 2>/dev/null' EXIT; . "$root/scripts/smoke_checks.sh"; . "$root/scripts/smoke_checks_settings.sh"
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
# ---- smoke_checks_settings.sh
sw() { printf '<n content-desc="%s" checkable="true" checked="%s"/>' "$1" "$2"; }
d "$(sw 'Animations' true)$(sw 'Afficher Reprendre la lecture' true)$(sw 'Afficher Trending songs' true)$(sw 'Afficher New releases' false)" w1
[ "$(nc_sw_list "$out/w1" | wc -l | tr -d ' ')" = 4 ] && [ "$(nc_sw_get "$out/w1" 'Afficher New releases')" = false ] && [ "$(nc_first_shelf "$out/w1")" = "Trending songs" ] && echo "pass  nc_sw_list/get/first_shelf" || { echo "WRONG nc_sw_list/get/first_shelf"; fails=$((fails+1)); }
[ "$(nc_flip true)" = false ] && [ "$(nc_flip false)" = true ] && [ -z "$(nc_flip '')" ] && echo "pass  nc_flip" || { echo "WRONG nc_flip"; fails=$((fails+1)); }
d '<n text="Trending songs"/><n text="Autre"/>' h1; d '<n text="Autre"/>' h2; : > "$out/h3"
expect OK nc_shelf_effect "Trending songs" "$out/h1" "$out/h2" false; expect FAIL nc_shelf_effect "Trending songs" "$out/h1" "$out/h1" false
expect NOT\ VERIFIED nc_shelf_effect "Trending songs" "$out/h2" "$out/h2" false; expect NOT\ VERIFIED nc_shelf_effect "Trending songs" "$out/h1" "$out/h2" true
expect NOT\ VERIFIED nc_shelf_effect "" "$out/h1" "$out/h2" false; expect NOT\ VERIFIED nc_shelf_effect "Trending songs" "$out/h1" "$out/h3" false
CARD() { printf '<n clickable="true" bounds="[%s,%s][%s,%s]"/>' "$1" "$2" "$3" "$4"; }
d "$SCR$(CARD 0 300 1080 500)$(CARD 0 500 1080 700)" ly; d "$SCR$(CARD 20 300 520 700)$(CARD 560 300 1060 700)" gr; d "$SCR" em
expect OK nc_layout_effect "$out/ly" "$out/gr"; expect NOT\ VERIFIED nc_layout_effect "$out/ly" "$out/ly"; expect NOT\ VERIFIED nc_layout_effect "$out/em" "$out/em"
d "$SCR"'<n text="Paramètres et confidentialité" bounds="[0,100][900,200]"/>'"$(printf '<n content-desc="Row %s" bounds="[0,%s][1000,%s]"/>' 1 300 400 2 400 500 3 500 600 4 600 700 5 700 800 6 800 900)" f1
d "$SCR"'<n text="Paramètres et confidentialité" bounds="[0,100][900,200]"/>'"$(printf '<n content-desc="Row %s" bounds="[0,%s][1000,%s]"/>' 1 300 400 2 400 500 3 500 600 4 600 700 5 700 800)"'<n text="Lecture" bounds="[10,900][10,900]"/>' f2
d "$SCR"'<n content-desc="Row 1" bounds="[0,300][1000,400]"/>' f3
expect OK nc_rows_sane "$out/f1"; expect FAIL nc_rows_sane "$out/f2"; expect NOT\ VERIFIED nc_rows_sane "$out/f3"
expect OK nc_defaults_back ds false false true false; expect FAIL nc_defaults_back ds false false true true; expect NOT\ VERIFIED nc_defaults_back ds false true true false
expect NOT\ VERIFIED nc_defaults_back ds false false true ""; expect NOT\ VERIFIED nc_defaults_back ds false false false false
expect OK nc_focus intent "mCurrentFocus=Window{1 u0 com.android.settings/.Settings}" com.melodix.music.preview; expect OK nc_focus intent "mCurrentFocus=Window{1 u0 com.melodix.music.preview/.Main}" com.melodix.music.preview
expect FAIL nc_focus intent "mCurrentFocus=Window{1 u0 Application Error: com.melodix.music.preview}" com.melodix.music.preview; expect NOT\ VERIFIED nc_focus intent "" com.melodix.music.preview
expect NOT\ VERIFIED nc_focus intent "mCurrentFocus=Window{1 u0 com.google.android.apps.nexuslauncher/.Launcher}" com.melodix.music.preview
# three-way data saver readers (dump value, stored string pref) and the fixed boolean pref reader
eq() { if [ "$2" = "$3" ]; then echo "pass  $1"; else echo "WRONG $1: want=[$3] got=[$2]"; fails=$((fails+1)); fi; }
d '<n content-desc="Économiseur de données, Toujours activé" clickable="true"/>' ds1; d '<n text="Économiseur de données"/>' ds2
eq "nc_saver reads the shown mode" "$(nc_saver "$out/ds1")" "Toujours activé"; eq "nc_saver: no row -> empty" "$(nc_saver "$out/ds2")" ""
PX='<map><string name="data_saver_mode">off</string><boolean name="animations" value="false" /></map>'
eq "nc_prefstr reads a stored string" "$(nc_prefstr "$PX" data_saver_mode)" off; eq "nc_saver_label maps it" "$(nc_saver_label off)" "Toujours désactivé"
eq "nc_pref reads a stored boolean (it always returned empty before)" "$(nc_pref "$PX" animations)" false
expect FAIL nc_persist "data saver" Automatique "Toujours activé" "Toujours activé" "Toujours désactivé"; expect OK nc_persist "data saver" Automatique "Toujours activé" "Toujours activé" "Toujours activé"
expect OK nc_defaults_back 'data saver' Automatique Automatique "Toujours activé" Automatique; expect FAIL nc_defaults_back 'data saver' Automatique Automatique "Toujours activé" "Toujours activé"
d '<n content-desc="Affichage en grille"/>' lt1; d '<n content-desc="Affichage en liste"/>' lt2; d '<n text="x"/>' lt3
expect OK nc_layout_toggle "$out/lt1" "$out/lt2"; expect FAIL nc_layout_toggle "$out/lt1" "$out/lt1"; expect NOT\ VERIFIED nc_layout_toggle "$out/lt3" "$out/lt2"
echo "failures: $fails"; exit "$fails"
