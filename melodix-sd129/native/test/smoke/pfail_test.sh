#!/usr/bin/env bash
# Checks that the smoke script keeps an unreadable screen (NOT VERIFIED) apart from a real assertion failure.
# Extracts the real pfail() from scripts/preview_side_by_side_smoke.sh; no device needed (MOCK of the output dir only).
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
script="$here/../../../../scripts/preview_side_by_side_smoke.sh"
work=$(mktemp -d)
out="$work"
block=$(sed -n '/^player_failed=0$/,/^}$/p' "$script")
eval "$block"
pfail "a real check failed"
pfail "the mini-player: NOT VERIFIED, aucun relevé exploitable après 8 tentatives"
[ "$player_failed" = 1 ] || { echo "FAIL: a real assertion did not set player_failed"; exit 1; }
[ "$player_unreadable" = 1 ] || { echo "FAIL: an unreadable check was not counted apart"; exit 1; }
grep -q '^FAIL: player' "$out/result.txt" || { echo "FAIL: assertion label missing"; exit 1; }
grep -q '^UNREADABLE' "$out/result.txt" || { echo "FAIL: unreadable label missing"; exit 1; }
echo "ALL PASS (pfail labels; MOCK, no device)"
