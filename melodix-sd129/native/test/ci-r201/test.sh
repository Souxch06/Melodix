#!/usr/bin/env bash
# Test for patches/ci/r2-01-smoke-uiautomator-stderr.diff. Works only in its own directory; the repo is read, never written.
set -u
here=$(cd "$(dirname "$0")" && pwd)
repo=$(cd "$here/../../../.." && pwd)
patch_file=$repo/melodix-sd129/native/patches/ci/r2-01-smoke-uiautomator-stderr.diff
src=$repo/scripts/preview_side_by_side_smoke.sh
rel=scripts/preview_side_by_side_smoke.sh
T=$here/run
rm -rf "$T"; mkdir -p "$T/orig/scripts" "$T/patched" "$T/bin"
cp "$src" "$T/orig/$rel"
mkdir -p "$T/patched/scripts" && cp "$src" "$T/patched/$rel"
patch -s -p1 -d "$T/patched" < "$patch_file" || { echo "FAIL: patch does not apply to the copy"; exit 1; }
P=$T/patched/$rel; O=$T/orig/$rel
fails=0
check() { if [ "$1" = 0 ]; then echo "PASS: $2"; else echo "FAIL: $2"; fails=$((fails+1)); fi; }

# (1a) Undoing only the stderr redirect on the patched copy gives back the original byte for byte.
sed 's#2>>"\$out/uiautomator-stderr\.txt"#2>/dev/null#g' "$P" > "$T/norm.sh"
diff "$O" "$T/norm.sh" > "$T/norm.diff"; check $? "patched copy equals original once the redirect is undone"
# (1b) Every changed line is a uiautomator dump line.
diff "$O" "$P" | grep '^>' | grep -vc 'uiautomator dump' > "$T/nondump.count"
check "$(cat "$T/nondump.count")" "every changed line is a uiautomator dump line (0 others)"
# (1c) Every hunk line of the patch is applied (count of changed lines equals the patch's + lines).
exp=$(grep -c '^+[^+]' "$patch_file"); got=$(diff "$O" "$P" | grep -c '^>')
[ "$exp" = "$got" ]; check $? "changed line count equals patch + lines ($got = $exp)"
# (1d) Verdict-bearing lines (fail, NOT VERIFIED, exit, grep -q gates) are identical after the redirect is undone.
for pat in 'fail' 'NOT VERIFIED' 'exit' 'grep -q' 'if \[' 'pfail'; do
  a=$(grep -c "$pat" "$O"); b=$(grep -c "$pat" "$P")
  [ "$a" = "$b" ]; check $? "count of '$pat' lines unchanged ($a = $b)"
done
# (3) bash -n on the patched copy.
bash -n "$P"; check $? "bash -n on the patched copy"

# (2) Fake adb: every uiautomator dump fails (stderr message, empty stdout, exit 1). Same fake env for both runs.
cat > "$T/bin/adb" <<'EOF'
#!/usr/bin/env bash
case "$*" in
  *uiautomator*) echo "ERROR: fake dump failure (device offline)" >&2; exit 1 ;;
  *"pm list packages"*) printf 'package:com.melodix.music\npackage:com.melodix.music.preview\n'; exit 0 ;;
  *pidof*) echo 1234; exit 0 ;;
  *"dumpsys package"*) f="$(dirname "$0")/vc-state"; if [ -e "$f" ]; then echo "versionCode=2"; else touch "$f"; echo "versionCode=1"; fi; exit 0 ;;
  *"dumpsys activity"*) echo "com.melodix.music.preview/com.melodix.music.MainActivity"; exit 0 ;;
  *) exit 0 ;;
esac
EOF
for c in node tour devtools sleep logcat; do printf '#!/usr/bin/env bash\nexit 0\n' > "$T/bin/$c"; done
chmod +x "$T/bin/"*
for v in orig patched; do
  rm -f "$T/bin/vc-state"
  ( cd "$T/$v" && PATH="$T/bin:$PATH" timeout 300 bash "scripts/preview_side_by_side_smoke.sh" a.apk b.apk c.apk > "$T/$v.log" 2>&1; echo "rc=$?" > "$T/$v.rc" )
done
echo "orig:    $(cat "$T/orig.rc")  patched: $(cat "$T/patched.rc")"
diff "$T/orig/smoke-evidence/result.txt" "$T/patched/smoke-evidence/result.txt" > /dev/null
check $? "result.txt identical between original and patched runs under a failing adb"
[ "$(cat "$T/orig.rc")" = "$(cat "$T/patched.rc")" ]; check $? "exit status identical"
grep -q 'NOT VERIFIED' "$T/patched/smoke-evidence/result.txt"; check $? "patched run writes NOT VERIFIED to result.txt when dumps fail"
grep -q '^OK: ' "$T/patched/smoke-evidence/result.txt" && ok_lines=1 || ok_lines=0
echo "OK lines in patched result.txt: $(grep -c '^OK: ' "$T/patched/smoke-evidence/result.txt")"
grep -q 'fake dump failure' "$T/patched/smoke-evidence/uiautomator-stderr.txt" 2>/dev/null; check $? "dump stderr is captured in uiautomator-stderr.txt"
if [ -e "$T/orig/smoke-evidence/uiautomator-stderr.txt" ]; then check 1 "original run writes a stderr file (unexpected)"; else check 0 "original run writes no stderr file (redirect to /dev/null)"; fi

echo "failed checks: $fails"
[ "$fails" = 0 ]
