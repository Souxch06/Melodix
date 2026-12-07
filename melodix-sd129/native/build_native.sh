#!/usr/bin/env bash
# Reproducible build of the Melodix native UI dex: javac (release 8) against Robolectric android-all 7.1 (API 25,
# compile-time API only), then d8 8.5.35 (min API 24). Usage: build_native.sh TOOLS_DIR OUT_DEX
# TOOLS_DIR receives android-all.jar and r8.jar (downloaded and checked by SHA-256 when missing).
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
tools=$1 out=$2
mkdir -p "$tools"
fetch() { # url file sha256
  [ -s "$tools/$2" ] || curl -sSfL -o "$tools/$2" "$1"
  echo "$3  $tools/$2" | sha256sum -c - >/dev/null
}
fetch https://repo1.maven.org/maven2/org/robolectric/android-all/7.1.0_r7-robolectric-r1/android-all-7.1.0_r7-robolectric-r1.jar android-all.jar 6eb4a8049ff343cace89469441215ee14a1ee90295059729ece51821c078248d
fetch https://dl.google.com/android/maven2/com/android/tools/r8/8.5.35/r8-8.5.35.jar r8.jar 4733945987ee0a840fafc34080b135259e01678412e07212b23f706334290294
work=$(mktemp -d)
javac --release 8 -Xlint:-options -encoding UTF-8 -cp "$tools/android-all.jar" -d "$work/classes" $(find "$here/src" -name '*.java' | sort)
mkdir -p "$work/dex"
java -cp "$tools/r8.jar" com.android.tools.r8.D8 --release --min-api 24 --lib "$tools/android-all.jar" --output "$work/dex" $(find "$work/classes" -name '*.class' | sort)
cp "$work/dex/classes.dex" "$out"
echo "native dex: $(sha256sum "$out" | cut -d' ' -f1)"
