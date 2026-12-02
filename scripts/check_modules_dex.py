#!/usr/bin/env python3
"""Integration check for the Melodix Java modules (settings, events, library, bridge).

Usage: check_modules_dex.py --module-dex MODULES.dex --apk PREVIEW.apk --android-jar android.jar [--require-manifest]

Proves, from the real files:
  1. each module's entry classes are defined in the module DEX;
  2. no module class is already defined in the APK's DEX files (no duplicates);
  3. every type the module DEX references is defined in the module DEX, the APK, or the Android jar;
  4. every framework method the module DEX calls exists on that class (or a superclass) in the Android jar;
  5. the manifest declares AppearanceActivity (reported; fatal only with --require-manifest);
  6. the protected Preview assets in the APK match their pinned hashes.
"""
import argparse, hashlib, pathlib, re, struct, subprocess, sys, zipfile

ENTRIES = {
    'settings': [b'Lcom/melodix/settings/prefs/Preferences;', b'Lcom/melodix/settings/prefs/AndroidPrefStore;', b'Lcom/melodix/settings/ui/AppearanceActivity;', b'Lcom/melodix/settings/ui/SystemInfoActivity;', b'Lcom/melodix/settings/ui/BehaviourActivity;', b'Lcom/melodix/settings/ui/LibraryActivity;', b'Lcom/melodix/settings/ui/EventsActivity;', b'Lcom/melodix/settings/ui/SettingsHubActivity;', b'Lcom/melodix/settings/ui/PlaybackSettingsActivity;', b'Lcom/melodix/settings/ui/LibrarySettingsActivity;', b'Lcom/melodix/settings/ui/NotificationsSettingsActivity;', b'Lcom/melodix/settings/ui/SpotifyAccountActivity;'],
    'events': [b'Lcom/melodix/settings/events/EventLog;'],
    'library': [b'Lcom/melodix/library/Library;'],
    'bridge': [b'Lcom/melodix/bridge/BridgeRouter;', b'Lcom/melodix/bridge/NativeHooks;', b'Lcom/melodix/bridge/StartupTrace;', b'Lcom/melodix/bridge/StartupTraceProvider;'],
}
PRIMS = set(b'VZBSCIJFD')


def u32(d, o): return struct.unpack_from('<I', d, o)[0]
def u16(d, o): return struct.unpack_from('<H', d, o)[0]


def dex_tables(d):
    if d[:4] != b'dex\n': raise ValueError('not a DEX file')
    ns, so, nt, to = u32(d, 56), u32(d, 60), u32(d, 64), u32(d, 68)
    nm, mo, nc, co = u32(d, 88), u32(d, 92), u32(d, 96), u32(d, 100)
    def string(i):
        o = u32(d, so + i * 4)
        while d[o] & 0x80: o += 1
        o += 1
        return d[o:d.index(b'\0', o)]
    types = [string(u32(d, to + i * 4)) for i in range(nt)]
    defined = {types[u32(d, co + i * 32)] for i in range(nc)}
    methods = [(types[u16(d, mo + i * 8)], string(u32(d, mo + i * 8 + 4))) for i in range(nm)]
    po = u32(d, 76)
    def proto(i):
        ret = types[u32(d, po + i * 12 + 4)]
        off = u32(d, po + i * 12 + 8)
        params = [types[u16(d, off + 4 + k * 2)] for k in range(u32(d, off))] if off else []
        return b'(' + b''.join(params) + b')' + ret
    full = {(types[u16(d, mo + i * 8)], string(u32(d, mo + i * 8 + 4)), proto(u16(d, mo + i * 8 + 2))) for i in range(nm)}
    dex_tables.full = full
    return types, defined, methods


def apk_defined(apk):
    out = {}
    with zipfile.ZipFile(apk) as z:
        for n in z.namelist():
            if re.fullmatch(r'classes\d*\.dex', n):
                for c in dex_tables(z.read(n))[1]: out[c] = n
    return out


def jar_classes(jar):
    with zipfile.ZipFile(jar) as z:
        return {('L' + n[:-6] + ';').encode() for n in z.namelist() if n.endswith('.class')}


def jar_methods(jar, cls_descs):
    """Method names and superclass per framework class, read with javap."""
    info = {}
    names = sorted(c.decode()[1:-1].replace('/', '.') for c in cls_descs)
    if not names: return info
    out = subprocess.run(['javap', '-p', '-cp', jar] + names, capture_output=True, text=True).stdout
    cur = None
    for line in out.splitlines():
        m = re.match(r'.*?(?:class|interface) ([\w.$]+)(?: extends ([\w.$]+))?', line)
        if m and line.rstrip().endswith('{'):
            cur = ('L' + m.group(1).replace('.', '/') + ';').encode()
            sup = ('L' + m.group(2).replace('.', '/') + ';').encode() if m.group(2) else None
            info[cur] = {'super': sup, 'methods': set()}
        elif cur:
            mm = re.search(r'([\w$]+)\(', line)
            if mm: info[cur]['methods'].add(mm.group(1))
    return info


# Core classes come from Android's libcore, not from the android.jar on Maven; D8 adds dalvik.annotation types.
BOOT_PREFIXES = (b'Ljava/lang/', b'Ljava/util/', b'Ljava/text/', b'Ljava/io/', b'Ljava/nio/charset/', b'Ldalvik/annotation/')


def dex_sequence_problem(apk):
    """Android loads classes.dex, classes2.dex, classes3.dex... and stops at the first missing number."""
    with zipfile.ZipFile(apk) as z:
        names = {n for n in z.namelist() if re.fullmatch(r'classes\d*\.dex', n)}
    expected, i = ['classes.dex'], 2
    while len(expected) < len(names):
        expected.append(f'classes{i}.dex'); i += 1
    if sorted(names) != sorted(expected):
        return f'DEX files are not contiguous, later ones would never load: {sorted(names)}'
    return None


def modules_dex_names(apk, defined):
    with zipfile.ZipFile(apk) as z:
        return {n for n in z.namelist() if re.fullmatch(r'classes\d*\.dex', n) and dex_tables(z.read(n))[1] & defined == defined}


def main():
    if len(sys.argv) == 3 and sys.argv[1] == '--dex-sequence':
        p = dex_sequence_problem(sys.argv[2])
        print('FAIL:', p) if p else print('ok: DEX files are contiguous')
        sys.exit(1 if p else 0)
    ap = argparse.ArgumentParser()
    ap.add_argument('--module-dex', required=True)
    ap.add_argument('--apk', required=True)
    ap.add_argument('--android-jar', required=True)
    ap.add_argument('--require-manifest', action='store_true')
    a = ap.parse_args()

    problems, notes = [], []
    types, defined, methods = dex_tables(pathlib.Path(a.module_dex).read_bytes())
    module_methods = set(dex_tables.full)  # captured now: later dex_tables() calls overwrite .full
    base = apk_defined(a.apk)
    framework = jar_classes(a.android_jar)

    for module, classes in ENTRIES.items():
        missing = [c.decode() for c in classes if c not in defined]
        if missing: problems.append(f'{module}: entry classes missing from module DEX: {missing}')
        else: notes.append(f'{module}: {len(classes)} entry class(es) present')

    dup = sorted(c.decode() for c in defined if c in base and not base[c] in modules_dex_names(a.apk, defined))
    if dup: problems.append(f'classes already defined in the APK ({len(dup)}): {dup[:5]}')
    else: notes.append(f'no duplicate with the {len(base)} classes of the APK')

    unresolved, boot = set(), set()
    for t in types:
        e = t.lstrip(b'[')
        if len(e) == 1 and e[0] in PRIMS: continue
        if e in defined or e in base or e in framework: continue
        if e.startswith(BOOT_PREFIXES): boot.add(e.decode()); continue
        unresolved.add(e.decode())
    if unresolved: problems.append(f'referenced classes found nowhere ({len(unresolved)}): {sorted(unresolved)[:8]}')
    else: notes.append(f'all {len(types)} referenced types resolve ({len(boot)} from the Android core library: java.lang/util/text, dalvik.annotation)')

    # Framework methods: the called name must exist on the class or a superclass in the Android jar.
    fw_calls = {(c, n) for c, n in methods if c in framework and c not in defined}
    info = jar_methods(a.android_jar, {c for c, _ in fw_calls})
    def has(c, n, depth=0):
        if depth > 12: return False
        if c not in info:
            if c not in framework: return False
            info.update(jar_methods(a.android_jar, {c}))
            if c not in info: return False
        if n == b'<init>' or n.decode() in info[c]['methods']: return True
        return info[c]['super'] is not None and has(info[c]['super'], n, depth + 1)
    absent = sorted(f'{c.decode()}->{n.decode()}' for c, n in fw_calls if not has(c, n))
    if absent: problems.append(f'framework methods not in this Android API ({len(absent)}): {absent[:8]}')
    else: notes.append(f'all {len(fw_calls)} framework method calls exist in {pathlib.Path(a.android_jar).name}')

    # App -> module calls: every method the APK calls on a module class must exist there with the same signature.
    calls = set()
    with zipfile.ZipFile(a.apk) as z:
        for n in z.namelist():
            if re.fullmatch(r'classes\d*\.dex', n):
                if dex_tables(z.read(n))[1] & defined: continue  # the module DEX itself, if already added
                calls |= {m for m in dex_tables.full if m[0] in defined}
    wrong = sorted(f'{c.decode()}->{n.decode()}{p.decode()}' for c, n, p in calls if (c, n, p) not in module_methods)
    if wrong: problems.append(f'app calls module methods that do not exist ({len(wrong)}): {wrong[:5]}')
    else: notes.append(f'{len(calls)} app->module call(s) match a module method signature' + (': ' + ', '.join(sorted(f'{c.decode().split("/")[-1][:-1]}.{n.decode()}{p.decode()}' for c, n, p in calls))[:400] if calls else ''))

    with zipfile.ZipFile(a.apk) as z:
        manifest = z.read('AndroidManifest.xml')
        needed = ['AppearanceActivity', 'SystemInfoActivity', 'BehaviourActivity']
        missing = [n for n in needed if ('com.melodix.settings.ui.' + n).encode('utf-16le') not in manifest]
        declared = not missing
        msg = 'manifest declares ' + ', '.join(needed) if declared else 'manifest does NOT declare ' + ', '.join(missing) + ' (needs the CI manifest step)'
        (problems if (not declared and a.require_manifest) else notes).append(msg)
        sys.path.insert(0, str(pathlib.Path(__file__).resolve().parents[1] / 'docs/audits/2026-11-04-preview-historique-glass/native-candidat'))
        from verify_9016_protected_assets import ASSET_SHA256
        bad = [n for n, h in ASSET_SHA256.items() if n not in z.namelist() or hashlib.sha256(z.read(n)).hexdigest() != h]
        if bad: problems.append(f'protected assets changed or missing: {bad}')
        else: notes.append(f'{len(ASSET_SHA256)} protected assets match their pinned hashes')

    for n in notes: print('ok:', n)
    for p in problems: print('FAIL:', p)
    if problems: sys.exit(1)
    print('modules DEX integration check: OK')


if __name__ == '__main__':
    main()
