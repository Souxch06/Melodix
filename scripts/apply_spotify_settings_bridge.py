#!/usr/bin/env python3
"""Forwards the shell's settings rows to the native Spotify account page (smali hook in AndBridge).

AndBridge.onNativeUiData(screen, payload) keeps doing what it did (dispatchNativeUi). One call is added before it, which
hands the same screen and payload to SpotifySettingsBridge; that class ignores every screen except "settings" and does
nothing when no account page is listening. The original call is left untouched.

Refused when the hook is already present or when the anchor is not found exactly once.
Usage: apply_spotify_settings_bridge.py DECODED_DIR
"""
import pathlib
import sys

ACTIVITY = 'smali/com/melodix/music/AndBridge.smali'
HOOK = 'Lcom/melodix/bridge/SpotifySettingsBridge;->onNativeUiData(Ljava/lang/String;Ljava/lang/String;)V'
ANCHOR = '    invoke-direct {p0, p1, p2}, Lcom/melodix/music/AndBridge;->dispatchNativeUi(Ljava/lang/String;Ljava/lang/String;)V\n'
CALL = '    invoke-static {p1, p2}, ' + HOOK + '\n'


def patch(text):
    if HOOK in text:
        raise ValueError('Spotify settings bridge hook already applied; nothing written')
    if text.count(ANCHOR) != 1:
        raise ValueError(f'dispatchNativeUi call found {text.count(ANCHOR)} times, expected 1; nothing written')
    start = text.index('.method public final onNativeUiData(Ljava/lang/String;Ljava/lang/String;)V')
    if start > text.index(ANCHOR):
        raise ValueError('anchor is not inside onNativeUiData; nothing written')
    return text.replace(ANCHOR, CALL + ANCHOR, 1)


def main(root):
    path = root / ACTIVITY
    path.write_text(patch(path.read_text(encoding='utf-8')), encoding='utf-8')
    print('Spotify settings bridge hook applied: AndBridge.onNativeUiData forwards the settings rows')


if __name__ == '__main__':
    if len(sys.argv) != 2:
        raise SystemExit('usage: apply_spotify_settings_bridge.py DECODED_DIR')
    try:
        main(pathlib.Path(sys.argv[1]))
    except ValueError as e:
        raise SystemExit(str(e))
