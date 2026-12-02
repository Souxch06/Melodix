#!/usr/bin/env python3
"""Structural check of the smali edits for the notification metadata (not a behaviour test).

Asserts that recMediaStatus (a) stores the page artist directly, with no call into
PreviewPlayerController (that class is compiled only for some tags: a call to it dangles on the others),
and (b) republishes the native MediaSession metadata only when title or artist changed.
Behaviour on a device is NOT covered here.
"""
import os, re, sys
from pathlib import Path

ROOT = Path(os.environ.get('MELODIX_ROOT', Path(__file__).resolve().parents[4]))
bridge = (ROOT / 'smali/com/melodix/music/AndBridge.smali').read_text(encoding='utf8')
m = re.search(r'\.method public final recMediaStatus\(Ljava/lang/String;\)V.*?\.end method', bridge, re.S)
assert m, 'recMediaStatus not found'
body = m.group(0)
assert '.locals 8' in body, 'registers for the new code must be declared'
assert 'PreviewPlayerController' not in bridge, 'AndBridge must not reference a class that is not compiled for every tag'
assert 'sput-object p1, Lcom/melodix/music/WebService;->u:Ljava/lang/String;' in body, 'artist must be stored from the payload'
assert body.index('sput-object p1, Lcom/melodix/music/WebService;->u:Ljava/lang/String;') < body.index('# Republish'), 'artist must be set before the republish check'
assert 'Lzi1;->b(Z)V' in body and body.rindex(':skip_meta') > body.index('Lzi1;->b(Z)V'), 'republish guard missing'
assert 'const/4 v4, 0x0' in body and 'and-int/2addr v4, v5' in body and 'if-nez v4, :skip_meta' in body, 'unchanged-metadata skip missing'
print('notification metadata smali structure: OK')
