#!/usr/bin/env python3
"""Lists, from SpotiDuck's own bridge asset, what the engine really defines and calls: the window.act* commands (with the start of
each body), the Spotify Platform functions it uses, the AndBridge methods, and the page selectors it relies on.
Usage: engine_audit.py PATH/assets/spotify_bridge.js   (CI runs it on the pristine 1.2.9 decode and keeps the output as evidence)."""
import re
import sys

src = open(sys.argv[1], encoding="utf-8").read()
print(f"file: {sys.argv[1]} ({len(src)} bytes)")
print("\n== window.act* commands (definition, first 240 characters of the body)")
for m in sorted(set(re.finditer(r"window\.(act[A-Za-z]+)\s*=\s*function\s*\(([^)]*)\)\s*\{", src)), key=lambda m: m.start()):
    print(f"- {m.group(1)}({m.group(2)}): {src[m.end():m.end() + 240]!r}")
print("\n== Spotify Platform functions called")
for api, fn in sorted(set(re.findall(r"Platform\.([A-Za-z]+API)\.([A-Za-z]+)", src))):
    print(f"- Platform.{api}.{fn}")
print("\n== AndBridge methods called")
for fn in sorted(set(re.findall(r"AndBridge\.([A-Za-z]+)", src))):
    print(f"- AndBridge.{fn}")
print("\n== data-testid selectors")
for t in sorted(set(re.findall(r"data-testid[=\"'\]\[ ]*=?\\?[\"']?([A-Za-z0-9_-]+)", src))):
    print(f"- {t}")
print("\n== words searched for and not found")
for w in ("follow", "addToPlaylist", "add-to-playlist", "LibraryAPI", "PlaylistAPI", "RootlistAPI", "addToQueue"):
    print(f"- {w}: {'present' if w in src else 'absent'} ({src.count(w)} occurrences)")
