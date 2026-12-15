#!/usr/bin/env bash
# Mutation test of panes() and hideDetailBar(): each mutant (a deliberate bug) is compiled with the JVM suite, which MUST fail.
# A mutant that survives means the tests do not guard that line. Usage: panes_mutation.sh TOOLS_DIR
set -uo pipefail
here=$(cd "$(dirname "$0")/../.." && pwd); tools=$1
declare -a M=(
 's/boolean lib = TAB_LIBRARY.equals\(tab\) \|\| detailOpen;/boolean lib = TAB_LIBRARY.equals(tab);/'
 's/return new boolean\[\] \{ TAB_HOME.equals\(tab\) \&\& !detailOpen, lib,/return new boolean[] { TAB_HOME.equals(tab), lib,/'
 's/TAB_SEARCH.equals\(tab\) \&\& !detailOpen \};/TAB_SEARCH.equals(tab) };/'
 's/if \(web\) return new boolean\[\] \{ false, false, false \};/if (web) return new boolean[] { false, true, false };/'
 's/return web \|\| \(!TAB_LIBRARY.equals\(tab\) \&\& !detailOpen\);/return web || !TAB_LIBRARY.equals(tab);/'
 's/return web \|\| \(!TAB_LIBRARY.equals\(tab\) \&\& !detailOpen\);/return !TAB_LIBRARY.equals(tab) \&\& !detailOpen;/'
)
killed=0; survived=0; skipped=0
for i in "${!M[@]}"; do
  w=$(mktemp -d); trap 'find "$w" -delete 2>/dev/null' EXIT; mkdir -p "$w/native"; cp -r "$here/src" "$here/test" "$w/native/"
  f="$w/native/src/com/melodix/nativeui/MelodixNativeUi.java"; before=$(md5sum < "$f")
  sed -i -E "${M[$i]}" "$f"
  if [ "$(md5sum < "$f")" = "$before" ]; then echo "mutant $i: pattern did not match (the code changed: update this script)"; skipped=$((skipped+1)); continue; fi
  out="$w/classes"; mkdir -p "$out"
  if ! javac --release 8 -Xlint:-options -encoding UTF-8 -cp "$tools/android-all.jar" -d "$out" $(find "$w/native/src" -name '*.java' | sort) $(find "$w/native/test" -maxdepth 1 -name '*.java' | sort) >/dev/null 2>&1; then
    echo "mutant $i: does not compile (not counted)"; skipped=$((skipped+1)); continue; fi
  if java -cp "$out:$tools/android-all.jar" com.melodix.nativeui.FilterTest >/dev/null 2>&1; then echo "mutant $i: SURVIVED (tests did not notice)"; survived=$((survived+1))
  else echo "mutant $i: killed"; killed=$((killed+1)); fi
  find "$w" -delete 2>/dev/null
done
echo "mutation: killed=$killed survived=$survived skipped=$skipped"
[ "$survived" -eq 0 ] && [ "$skipped" -eq 0 ]
