#!/usr/bin/env python3
"""Verify the settings module DEX in a built Preview APK.

Checks that the APK carries exactly one DEX file defining the settings module entry point,
that no class is defined twice across the DEX files, and that the zip itself is intact.
Usage: check_settings_dex.py APK
"""
import importlib.util
import pathlib
import re
import sys
import zipfile

HERE = pathlib.Path(__file__).resolve().parent
spec = importlib.util.spec_from_file_location('check_preview_dex', HERE / 'check_preview_dex.py')
preview = importlib.util.module_from_spec(spec)
spec.loader.exec_module(preview)

ENTRY = b'Lcom/melodix/settings/SettingsModule;'


def check(apk):
    seen = {}
    with zipfile.ZipFile(apk) as archive:
        if archive.testzip() is not None:
            raise ValueError('APK zip entry is corrupt')
        names = [n for n in archive.namelist() if re.fullmatch(r'classes(?:[2-9]|[1-9][0-9]+)?\.dex', n)]
        if 'classes.dex' not in names or len(set(names)) != len(names):
            raise ValueError('missing DEX or duplicate DEX zip entry')
        for name in names:
            for cls in preview.defined_classes(archive.read(name)):
                if cls in seen:
                    raise ValueError(f'duplicate DEX class {cls!r}: {seen[cls]} and {name}')
                seen[cls] = name
    owner = seen.get(ENTRY)
    if owner is None:
        raise ValueError('settings module entry point is not defined in any DEX')
    if owner == 'classes.dex':
        raise ValueError('settings module must live in its own DEX, not classes.dex')
    print(f'settings DEX check: {len(seen)} unique definitions in {len(names)} DEX files; '
          f'{ENTRY.decode()} in {owner}')


if __name__ == '__main__':
    if len(sys.argv) != 2:
        raise SystemExit('usage: check_settings_dex.py APK')
    check(sys.argv[1])
