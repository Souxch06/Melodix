#!/usr/bin/env bash
# Tests of the Preview liveness helpers (alive, classify) from scripts/preview_side_by_side_smoke.sh. No emulator.
# Fixtures are real logcat lines from run 47697751488 (api34-provider-kill, api36-forcestop-*) plus minimal synthetic
# ones. api36-forcestop-marked adds one synthetic "EXPECTED_STOP" line, which the device run now writes itself.
set -u
root=$(cd "$(dirname "$0")/.." && pwd)
smoke="$root/scripts/preview_side_by_side_smoke.sh"
fx="$root/tests/fixtures/preview-liveness"
pkg=com.melodix.music.preview
tmp=$(mktemp -d); fails=0
trap 'rm -rf "$tmp"' EXIT
sed -n '/# --- liveness:begin ---/,/# --- liveness:end ---/p' "$smoke" > "$tmp/helpers.sh"
. "$tmp/helpers.sh"
ok()   { echo "ok   $1"; }
bad()  { echo "FAIL $1"; fails=$((fails+1)); }

# expect NAME WANT_EXIT LOG [GREP]: classify must exit WANT_EXIT; GREP, if given, must match its output.
expect() {
  classify "$pkg" "$3" > "$tmp/out.txt"; got=$?
  if [ "$got" != "$2" ]; then bad "$1 (exit $got, want $2)"; cat "$tmp/out.txt"; return; fi
  if [ -n "${4:-}" ] && ! grep -q -- "$4" "$tmp/out.txt"; then bad "$1 (output lacks '$4')"; cat "$tmp/out.txt"; return; fi
  ok "$1"
}
expect "api34 real: ActivityManager kill via FontsProvider is reported, not ignored" 1 "$fx/api34-provider-kill.log" "Killing\|killed Preview pid 3560"
expect "api34 real: pid 3560 is the one reported" 1 "$fx/api34-provider-kill.log" "pid 3560"
expect "api36 real, no marker: force-stop not requested by the script is reported" 1 "$fx/api36-forcestop-unmarked.log" "without an expected stop"
expect "api36 real, with the script's marker: requested force-stop accepted" 0 "$fx/api36-forcestop-marked.log"
expect "clean start, no end: accepted" 0 "$fx/clean.log"
expect "process exits by signal 9 with no kill line: reported" 1 "$fx/silent-signal9.log" "ended without an expected stop"
expect "force-stop without marker: reported" 1 "$fx/unmarked-stop.log" "without an expected stop"
expect "crash of the Preview: reported" 1 "$fx/crash.log" "crash or ANR"
expect "no Preview process started: reported" 1 "$fx/no-start.log" "no com.melodix.music.preview process started"

# alive: presence of the process AND of its MainActivity, with a fake adb.
mkdir -p "$tmp/bin"; cat > "$tmp/bin/adb" <<'FAKE'
#!/usr/bin/env bash
case "$*" in
  *pidof*) [ -n "${FAKE_PID:-}" ] && echo "$FAKE_PID" ;;
  *dumpsys*) [ "${FAKE_ACT:-0}" = 1 ] && echo "ActivityRecord{1 u0 com.melodix.music.preview/com.melodix.music.MainActivity t8}" ;;
esac
FAKE
chmod +x "$tmp/bin/adb"
PATH="$tmp/bin:$PATH"
FAKE_PID=123 FAKE_ACT=1 alive "$pkg" cold-3s > /dev/null && ok "alive: process and activity present" || bad "alive: process and activity present"
FAKE_PID= FAKE_ACT=1 alive "$pkg" cold-45s > /dev/null && bad "alive: no process must fail" || ok "alive: no process fails (api34 45 s case)"
FAKE_PID=123 FAKE_ACT=0 alive "$pkg" cold-10s > /dev/null && bad "alive: no activity must fail" || ok "alive: process without activity fails"

# Wiring: every stop the script requests is preceded by its marker, and every checkpoint runs check_alive.
req=$(grep -cE 'am force-stop "?\$pkg"?' "$smoke"); mk=$(grep -c 'EXPECTED_STOP \$pkg' "$smoke")
[ "$req" = "$mk" ] && ok "every script force-stop has its EXPECTED_STOP marker ($req)" || bad "force-stop $req vs markers $mk"
grep -q 'check_alive "\$1"' "$smoke" && ok "each probe checkpoint checks liveness" || bad "probe does not check liveness"
bash -n "$smoke" && ok "smoke script syntax" || bad "smoke script syntax"

[ "$fails" = 0 ] && echo "ALL LIVENESS TESTS PASS" || { echo "$fails FAILED"; exit 1; }
