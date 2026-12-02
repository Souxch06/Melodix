#!/usr/bin/env bash
# Library module tests (pure Java, no Android SDK needed).
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
OUT="$(mktemp -d)"
trap 'rm -rf "$OUT"' EXIT
javac -encoding UTF-8 --release 8 -nowarn -d "$OUT" $(find "$ROOT/library/src" "$ROOT/library/test" -name '*.java') 2>/dev/null
java -cp "$OUT" com.melodix.library.LibraryTest
java -cp "$OUT" com.melodix.library.LibraryScreenTest
