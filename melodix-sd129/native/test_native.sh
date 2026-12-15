#!/usr/bin/env bash
# JVM tests of the native UI's pure logic. Usage: test_native.sh TOOLS_DIR (holding android-all.jar, see build_native.sh)
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
tools=$1
work=$(mktemp -d)
trap 'find "$work" -delete 2>/dev/null' EXIT # every run left its compiled classes in /tmp (1166 directories, 2.4 GB in one night)
javac --release 8 -Xlint:-options -encoding UTF-8 -cp "$tools/android-all.jar" -d "$work" $(find "$here/src" -name '*.java' | sort) $(find "$here/test" -maxdepth 1 -name '*.java' | sort)
java -cp "$work:$tools/android-all.jar" com.melodix.nativeui.FilterTest
java -cp "$work:$tools/android-all.jar" com.melodix.nativeui.DetailDataTest
java -cp "$work:$tools/android-all.jar" com.melodix.nativeui.PersistenceTest
bash "$here/test/mutation/panes_mutation.sh" "$tools"
