#!/usr/bin/env python3
"""Mutation tests for M0: the verifier must accept the real M0 project and reject each
forbidden change. Usage: test_m0.py PRISTINE_DECODE REPO_ROOT"""
import importlib.util
import shutil
import sys
import tempfile
from pathlib import Path

HERE = Path(__file__).resolve().parent
CERT = "E3CEB66F4F67CCBD53D92272F5C6422C3B10664AA57A28512BBAFDB89657802F"


def load(name):
    spec = importlib.util.spec_from_file_location(name, HERE / f"{name}.py")
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    return mod


prepare, verify = load("prepare_m0"), load("verify_m0")


def build(pristine, repo, tmp, skip=()):
    root = Path(tempfile.mkdtemp(dir=tmp))
    shutil.copytree(pristine, root, dirs_exist_ok=True)
    saved = {n: getattr(prepare, n) for n in skip}
    for n in skip:
        setattr(prepare, n, lambda *a: None)
    try:
        sys.argv = ["prepare_m0.py", str(root), str(repo), CERT, "1030001", "0" * 40]
        prepare.main()
    finally:
        for n, f in saved.items():
            setattr(prepare, n, f)
    return root


def edit(path, old, new):
    t = path.read_text(encoding="utf-8")
    assert old in t, (path, old)
    path.write_text(t.replace(old, new, 1), encoding="utf-8")


def append(path, data):
    path.write_bytes(path.read_bytes() + data)


def gear_mutant(root):
    p = root / "smali/com/melodix/music/MainActivity.smali"
    t = p.read_text(encoding="utf-8")
    i = t.index('const-string v4, "bigwindow"')
    j = t.index("    const/4 v3, 0x1\n", i)
    p.write_text(t[:j] + "    const/4 v3, 0x0\n" + t[j + len("    const/4 v3, 0x1\n"):], encoding="utf-8")


MUTANTS = {
    "engine WebService.smali": lambda r: edit(r / "smali/com/melodix/music/WebService.smali", "const/4 v0, 0x0", "const/4 v0, 0x1"),
    "engine MediaSession gf1.smali": lambda r: edit(r / "smali/gf1.smali", '"actPlayPause(true);"', '"actPlayPause(false);"'),
    "engine spotify_bridge.js": lambda r: append(r / "assets/spotify_bridge.js", b"\n"),
    "engine ad_state_hook.js": lambda r: append(r / "assets/ad_state_hook.js", b"\n"),
    "AndBridge method": lambda r: edit(r / "smali/com/melodix/music/AndBridge.smali", ".method public final recMediaStatus", ".method public recMediaStatus"),
    "adblock_hosts.txt back to 1.2.9": lambda r: edit(r / "assets/adblock_hosts.txt", "# Melodix Compiled", "# SpotiDuck Compiled"),
    "facebook_consent.js": lambda r: append(r / "assets/facebook_consent.js", b"//"),
    "extra permission": lambda r: edit(r / "AndroidManifest.xml", '<uses-permission android:name="android.permission.INTERNET"/>',
                                        '<uses-permission android:name="android.permission.INTERNET"/><uses-permission android:name="android.permission.READ_CONTACTS"/>'),
    "AD_ID permission kept": lambda r: edit(r / "AndroidManifest.xml", '<uses-permission android:name="android.permission.INTERNET"/>',
                                             '<uses-permission android:name="android.permission.INTERNET"/><uses-permission android:name="com.google.android.gms.permission.AD_ID"/>'),
    "extra asset": lambda r: (r / "assets/extra.js").write_text("x"),
    "versionCode not above 1022526": lambda r: edit(r / "apktool.yml", "versionCode: 1030001", "versionCode: 1022526"),
    "wrong signature pin": lambda r: edit(r / "res/values/strings.xml", "E3:CE:B6", "E2:CE:B6"),
    # No Glass layer: css_hacks.css stays byte-identical to SpotiDuck 1.2.9.
    "original SpotiDuck css rule changed": lambda r: edit(r / "assets/css_hacks.css", "display: none !important;", "display: block !important;"),
    "css_hacks.css gains any text": lambda r: append(r / "assets/css_hacks.css", b"/* extra */\n"),
    "css_hacks.css gains a hiding rule": lambda r: append(r / "assets/css_hacks.css", b".mel-x{display:none}\n"),
    # i51, ai0 and the shell asset must stay SpotiDuck's own.
    "extra instruction in i51": lambda r: edit(r / "smali/i51.smali", "sput-boolean v8, Lcom/melodix/music/AppSingleton;->D:Z", "sput-boolean v7, Lcom/melodix/music/AppSingleton;->D:Z"),
    "Glass shell asset added": lambda r: (r / "assets/native_ui_shell.js").write_text("window.__melShell={};"),
    "Glass teal accent restored": lambda r: edit(r / "res/values/colors.xml", "#ff00c8f0", "#ffd9d9de"),
    # Branding: SpotiDuck's duck, waves and an altered launcher icon must be refused.
    "SpotiDuck duck logo restored": lambda r: (r / "res/drawable/logo_duck.xml").write_text(
        '<layer-list xmlns:android="http://schemas.android.com/apk/res/android"><item android:drawable="@drawable/ic_launcher_background"/>'
        '<item android:drawable="@drawable/ic_duck_foreground"/></layer-list>'),
    "SpotiDuck notification waves restored": lambda r: (r / "res/drawable/sfnotif.xml").write_text(
        '<vector xmlns:android="http://schemas.android.com/apk/res/android" android:width="24dp" android:height="24dp" android:viewportWidth="526" android:viewportHeight="526">'
        '<path android:fillColor="#ffffffff" android:pathData="m421.6,238.1c-5.2,0 -8.4,-1.3 -12.9,-3.9"/></vector>'),
    "launcher foreground changed": lambda r: append(r / "res/drawable-nodpi/melodix_launcher_foreground.webp", b"\x00"),
    "launcher icon without monochrome layer": lambda r: edit(r / "res/mipmap-anydpi-v26/ic_launcher.xml", '    <monochrome android:drawable="@drawable/melodix_launcher_foreground" />\n', ""),
    "player layout rule re-added": lambda r: append(r / "assets/css_hacks.css", b"\n#sf-fs-player{display:flex !important;flex-direction:column !important}\n"),
}
SKIPPED_STEPS = {
    "Firebase left on": "firebase_off",
    "SpotiDuck updater left on": "updater_off",
    "SpotiDuck prefs/session names": "melodix_data_names",
}


def main():
    pristine, repo = Path(sys.argv[1]), Path(sys.argv[2])
    failures = []
    with tempfile.TemporaryDirectory() as tmp:
        good = build(pristine, repo, tmp)
        errors, identical = verify.verify("project", pristine, good, repo)
        print(("ok  " if not errors else "FAIL") + f" real M0 project accepted ({identical} identical files)")
        if errors:
            failures.append("real M0 project rejected: " + "; ".join(errors[:5]))
        for name, mutate in MUTANTS.items():
            root = Path(tempfile.mkdtemp(dir=tmp))
            shutil.copytree(good, root, dirs_exist_ok=True)
            mutate(root)
            errors, _ = verify.verify("project", pristine, root, repo)
            print(("ok  " if errors else "FAIL") + f" mutant rejected: {name}")
            if not errors:
                failures.append("mutant accepted: " + name)
            shutil.rmtree(root)
        for name, step in SKIPPED_STEPS.items():
            root = build(pristine, repo, tmp, skip=(step,))
            errors, _ = verify.verify("project", pristine, root, repo)
            print(("ok  " if errors else "FAIL") + f" mutant rejected: {name}")
            if not errors:
                failures.append("mutant accepted: " + name)
            shutil.rmtree(root)
    if failures:
        raise SystemExit("\n".join(failures))
    print(f"M0 mutation tests: real project accepted, {len(MUTANTS) + len(SKIPPED_STEPS)} mutants rejected")


if __name__ == "__main__":
    main()
