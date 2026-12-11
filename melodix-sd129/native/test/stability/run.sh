#!/usr/bin/env bash
# Static poller checks of MelodixNativeUi.java (JDK only, reads the real source). Exit 1 if (a) or (b) fails.
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
src="${1:-$here/../../src/com/melodix/nativeui/MelodixNativeUi.java}"
out="${STABILITY_OUT:-$(mktemp -d)}"
javac -encoding UTF-8 -d "$out" "$here/PollerStabilityTest.java"
java -cp "$out" PollerStabilityTest "$src"
