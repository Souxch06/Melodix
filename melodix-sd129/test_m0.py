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
    # M1b: css_hacks.css may only gain the reviewed Glass block at its end.
    "original SpotiDuck css rule changed": lambda r: edit(r / "assets/css_hacks.css", "display: none !important;", "display: block !important;"),
    "Glass block altered": lambda r: append(r / "assets/css_hacks.css", b"/* extra */\n"),
    "Glass block hides an element": lambda r: append(r / "assets/css_hacks.css", b".mel-x{display:none}\n"),
    # M1-integration: the i51 injection and the shell asset, nothing else.
    "shell injection asset name changed": lambda r: edit(r / "smali/i51.smali", '"native_ui_shell.js"', '"native_ui_shel.js"'),
    "extra instruction in i51": lambda r: edit(r / "smali/i51.smali", "sput-boolean v8, Lcom/melodix/music/AppSingleton;->D:Z", "sput-boolean v7, Lcom/melodix/music/AppSingleton;->D:Z"),
    "shell writes the playback state": lambda r: append(r / "assets/native_ui_shell.js", b"\nwindow.playing = true;\n"),
    "shell reaches the native bridge": lambda r: append(r / "assets/native_ui_shell.js", b"\nAndBridge.recMediaStatus('{}');\n"),
    "Settings style changed beyond the Glass colours": lambda r: edit(r / "res/values/styles.xml", '<item name="android:windowLightStatusBar">false</item>', '<item name="android:windowLightStatusBar">true</item>'),
    "Settings button drawable changed": lambda r: edit(r / "res/drawable/waves_white_bg.xml", "#ff434347", "#ff434348"),
    "main layout changed beyond the Settings button": lambda r: edit(r / "res/layout/activity_main.xml", 'android:layout_marginEnd="16.0dip"', 'android:layout_marginEnd="17.0dip"'),
    "gear placement edit altered": lambda r: gear_mutant(r),
    "another colour changed": lambda r: edit(r / "res/values/colors.xml", '<color name="teal_200">#ffd9d9de</color>', '<color name="teal_200">#ff00ff00</color>'),
    "gear routing altered": lambda r: edit(r / "smali/ai0.smali", '"#mel-settings"', '"#mel-other"'),
    "native dex with a class outside nativeui": lambda r: (r / "classes2.dex").write_bytes((r / "classes2.dex").read_bytes().replace(b"Lcom/melodix/nativeui/MelodixNativeUi;", b"Lcom/melodix/music/MelodixNativeUiX;", 1)),
    "native dex unreadable": lambda r: (r / "classes2.dex").write_bytes(b"not a dex"),
    "native attach moved": lambda r: edit(r / "smali/com/melodix/music/MainActivity.smali", "    invoke-static {p0}, Lcom/melodix/nativeui/MelodixNativeUi;->attach(Landroid/app/Activity;)V\n", ""),
    "player layout rule re-added": lambda r: append(r / "assets/css_hacks.css", b"\n#sf-fs-player{display:flex !important;flex-direction:column !important}\n"),
}
SKIPPED_STEPS = {
    "Firebase left on": "firebase_off",
    "SpotiDuck updater left on": "updater_off",
    "SpotiDuck prefs/session names": "melodix_data_names",
    "Glass Settings colours missing": "settings_glass",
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
