#!/usr/bin/env python3
"""M0: turn a pristine apktool decode of SpotiDuck 1.2.9 into the Melodix Preview base.

Usage: prepare_m0.py PROJECT REPO_ROOT CERT_SHA256 VERSION_CODE DELIVERY_SHA
       prepare_m0.py --roundtrip-only PROJECT

PROJECT is a disposable copy of `apktool d SpotiDuck-v1.2.9-b7e8143.apk`. The
playback engine (WebService, MediaSession callback, AndBridge, every JS asset
except adblock_hosts.txt) is left byte-identical apart from the class package
rename; verify_m0.py proves it. Every edit below must apply exactly as counted
or the script stops: a silent partial patch would ship an unknown app.
"""
import hashlib
import re
import shutil
import sys
from pathlib import Path

OLD_PKG, NEW_PKG, PREVIEW = "com.spotiduck.music", "com.melodix.music", "com.melodix.music.preview"
SOURCE_APK_SHA256 = "802600dca806dbd7ee7a473bec284a4d0a2955ca83a1e67a845813dc12458c60"
SPOTIDUCK_HOSTS_URL = "https://raw.githubusercontent.com/23fpsz/SpotiDuck-Releases/main/adblock_hosts.txt"
# Same remote hosts URL the current Melodix app uses (the bundled list stays the fallback).
MELODIX_HOSTS_URL = "https://raw.githubusercontent.com/Souxch06/Melodix/main/Melodix-v1.2.2-3d2c473/assets/adblock_hosts.txt"
SPOTIDUCK_REPO_URL = "https://github.com/23fpsz/SpotiDuck-Releases"
MELODIX_REPO_URL = "https://github.com/Souxch06/Melodix"
# The protected Melodix adblock list (header line says Melodix); content otherwise equals 1.2.9.
MELODIX_ADBLOCK_SHA256 = "87fbf348fcf2ba88a80f6c95820c1792cf93b1c1bb9734f88639bdd20be8114c"
# The official Melodix icon (android/branding/melodix-icon-master.png, built by android/branding/build_icons.py): the foreground
# of the repository and a dark green gradient taken from the master's own tile.
ICON_BACKGROUND = """<?xml version="1.0" encoding="utf-8"?>
<shape xmlns:android="http://schemas.android.com/apk/res/android">
    <gradient android:type="linear" android:angle="315" android:startColor="#1C3329" android:endColor="#0E1613" />
</shape>
"""
# Existing SpotiDuck drawables whose content becomes Melodix branding. Same resource names: no code change, no new id.
#   logo_duck: default cover of the widgets, header of the engine preferences  ->  the Melodix icon
#   sfnotif:   small icon of the playback notification (WebService)           ->  the Melodix glyph
BRANDED = {
    "res/drawable/logo_duck.xml": "melodix-sd129/branding/logo_duck.xml",
    "res/drawable/sfnotif.xml": "melodix-sd129/branding/sfnotif.xml",
}
ICON_FILES = [
    "drawable-nodpi/melodix_launcher_foreground.webp",
    "mipmap-anydpi-v26/ic_launcher.xml",
    "mipmap-anydpi-v26/ic_launcher_round.xml",
] + [f"mipmap-{d}/{n}.webp" for d in ("mdpi", "hdpi", "xhdpi", "xxhdpi", "xxxhdpi") for n in ("ic_launcher", "ic_launcher_round")]
REMOVED_PERMISSIONS = [
    "com.google.android.gms.permission.AD_ID",
    "android.permission.ACCESS_ADSERVICES_ATTRIBUTION",
    "android.permission.ACCESS_ADSERVICES_AD_ID",
]
DISABLED_COMPONENTS = [
    "com.google.android.gms.measurement.AppMeasurementReceiver",
    "com.google.android.gms.measurement.AppMeasurementService",
    "com.google.android.gms.measurement.AppMeasurementJobService",
    "com.google.android.datatransport.runtime.backends.TransportBackendDiscovery",
    "com.google.android.datatransport.runtime.scheduling.jobscheduling.JobInfoSchedulerService",
    "com.google.android.datatransport.runtime.scheduling.jobscheduling.AlarmManagerSchedulerBroadcastReceiver",
]
FIREBASE_FLAGS = [
    ("firebase_analytics_collection_deactivated", "true"),
    ("firebase_performance_collection_deactivated", "true"),
    ("firebase_sessions_enabled", "false"),
    ("google_analytics_adid_collection_enabled", "false"),
    ("google_analytics_default_allow_ad_personalization_signals", "false"),
]


def sha(path):
    return hashlib.sha256(Path(path).read_bytes()).hexdigest()


def sub_once(text, old, new, what, count=1):
    """Literal replace that must hit exactly `count` times."""
    found = text.count(old)
    if found != count:
        raise SystemExit(f"{what}: expected {count} occurrence(s), found {found}")
    return text.replace(old, new)


def edit(path, fn):
    p = Path(path)
    p.write_text(fn(p.read_text(encoding="utf-8")), encoding="utf-8")


def rename_package(root):
    old_dir, new_dir = root / "smali/com/spotiduck/music", root / "smali/com/melodix/music"
    if not old_dir.is_dir() or (root / "smali/com/melodix").exists():
        raise SystemExit("Unexpected smali layout for package rename")
    new_dir.parent.mkdir(parents=True)
    old_dir.rename(new_dir)
    if any((root / "smali/com/spotiduck").iterdir()):
        raise SystemExit("Unexpected extra classes under com/spotiduck")
    (root / "smali/com/spotiduck").rmdir()
    files = list((root / "smali").rglob("*.smali")) + [root / "AndroidManifest.xml"] + list((root / "res").rglob("*.xml"))
    for f in files:
        text = f.read_text(encoding="utf-8")
        new = text.replace("com/spotiduck/music", "com/melodix/music").replace(OLD_PKG, NEW_PKG)
        if new != text:
            f.write_text(new, encoding="utf-8")


def preview_identity(root, cert, code, delivery):
    def manifest(t):
        t = sub_once(t, f'package="{NEW_PKG}"', f'package="{PREVIEW}"', "manifest package")
        t = sub_once(t, f'{NEW_PKG}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION', f'{PREVIEW}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION', "receiver permission", 2)
        for auth in ("fileprovider", "androidx-startup", "com.squareup.picasso"):
            t = sub_once(t, f'android:authorities="{NEW_PKG}.{auth}"', f'android:authorities="{PREVIEW}.{auth}"', "authority " + auth)
        t = sub_once(t, 'android:label="SpotiDuck"', 'android:label="Melodix Preview"', "labels", 2)
        if "android:debuggable" in t:
            raise SystemExit("Unexpected debuggable manifest")
        return t
    edit(root / "AndroidManifest.xml", manifest)

    colon = ":".join(cert[i:i + 2] for i in range(0, 64, 2))
    def strings(t):
        t = sub_once(t, '<string name="app_name">SpotiDuck</string>', '<string name="app_name">Melodix Preview</string>', "app_name")
        t, n = re.subn(r'(<string name="expected_signature_sha256">)[^<]*(</string>)', lambda m: m[1] + colon + m[2], t)
        if n != 1 or t.count("</resources>") != 1:
            raise SystemExit("expected_signature_sha256 / strings.xml")
        return t.replace("</resources>",
                         f'    <string name="melodix_base_apk_sha256">{SOURCE_APK_SHA256}</string>\n'
                         f'    <string name="preview_delivery_commit">{delivery}</string>\n</resources>')
    edit(root / "res/values/strings.xml", strings)

    def yml(t):
        for pattern, value in [(r"^apkFileName:.*$", "apkFileName: Melodix-Preview-SD129-M0.apk"),
                               (r"^  versionCode:.*$", f"  versionCode: {code}"),
                               (r"^  versionName:.*$", "  versionName: 1.2.9-m0")]:
            t, n = re.subn(pattern, value, t, flags=re.M)
            if n != 1:
                raise SystemExit("apktool.yml " + pattern)
        return t
    edit(root / "apktool.yml", yml)

    # PiP broadcast actions are device-wide strings: keep them distinct from the normal app.
    for f, n in (("c82.smali", 3), ("com/melodix/music/MainActivity.smali", 6)):
        edit(root / "smali" / f, lambda t, f=f, n=n: sub_once(t, '"com.melodix.music.PIP_', '"com.melodix.music.preview.PIP_', "PiP " + f, n))


def firebase_off(root):
    # AppSingleton initialises Firebase (project spotiduck-889fb: Crashlytics forced on,
    # Remote Config JS "hotfixes", Installations, Analytics) only when the signature check
    # passes. Force that one branch off; isSignatureValid() itself is untouched.
    gate = re.compile(r"(    invoke-virtual \{v5\}, Lcom/melodix/music/AndBridge;->isSignatureValid\(\)Z\n(?:\n|    \.line \d+\n)*    move-result v5\n)")
    def app(t):
        t, n = gate.subn(lambda m: m[1] + "\n    const/4 v5, 0x0\n", t)
        if n != 1:
            raise SystemExit(f"Firebase gate: {n} matches")
        return t
    edit(root / "smali/com/melodix/music/AppSingleton.smali", app)

    def manifest(t):
        for perm in REMOVED_PERMISSIONS:
            t = sub_once(t, f'    <uses-permission android:name="{perm}"/>\n', "", "permission " + perm)
        for comp in DISABLED_COMPONENTS:
            line = re.compile(rf'^( *<(?:service|receiver) )([^\n]*android:name="{re.escape(comp)}"[^\n]*)$', re.M)
            def off(m):
                attrs = m[2].replace('android:enabled="true" ', "")
                return m[1] + 'android:enabled="false" ' + attrs
            t, n = line.subn(off, t)
            if n != 1:
                raise SystemExit("component " + comp)
        anchor = '        <meta-data android:name="firebase_performance_collection_enabled" android:value="false"/>\n'
        flags = "".join(f'        <meta-data android:name="{k}" android:value="{v}"/>\n' for k, v in FIREBASE_FLAGS)
        return sub_once(t, anchor, anchor + flags, "firebase meta anchor")
    edit(root / "AndroidManifest.xml", manifest)


def updater_off(root):
    # MainActivity.onCreate starts Thread(u4 #0x17), which polls the SpotiDuck GitHub releases
    # and offers to install their APK. Drop the thread start; both branches reach :goto_4.
    block = re.compile(r"    new-instance p1, Ljava/lang/Thread;\n(?:(?!    :).*\n)*?    const/16 v1, 0x17\n(?:(?!    :).*\n)*?    invoke-virtual \{p1\}, Ljava/lang/Thread;->start\(\)V\n")
    def main(t):
        t, n = block.subn("", t)
        if n != 1:
            raise SystemExit(f"updater thread: {n} matches")
        return sub_once(t, f'"{SPOTIDUCK_REPO_URL}"', f'"{MELODIX_REPO_URL}"', "MainActivity repo URL")
    edit(root / "smali/com/melodix/music/MainActivity.smali", main)
    # Glass gear: SpotiDuck right-aligns btnSettings only in its "bigwindow" mode and centres it otherwise; the
    # branch test is replaced by a constant (v3 is overwritten right after) so the right-aligned placement always applies (Melodix Preview gear position).
    def gear(t):
        anchor = '    const-string v4, "bigwindow"\n'
        i = t.index(anchor)
        j = t.index("    if-eqz v3, :cond_6\n", i)
        if t.count(anchor) != 1 or j - i > 400:
            raise SystemExit("MainActivity: bigwindow gear branch is not the SpotiDuck 1.2.9 code")
        return t[:j] + "    const/4 v3, 0x1\n" + t[j + len("    if-eqz v3, :cond_6\n"):]
    edit(root / "smali/com/melodix/music/MainActivity.smali", gear)
    edit(root / "smali/fs.smali", lambda t: sub_once(t, f'"{SPOTIDUCK_REPO_URL}"', f'"{MELODIX_REPO_URL}"', "fs repo URL"))
    # Remote adblock list refresh pointed at the SpotiDuck repository.
    for f, n in (("com/melodix/music/AppSingleton.smali", 2), ("com/melodix/music/SettingsActivity.smali", 1), ("h21.smali", 1), ("i21.smali", 1)):
        edit(root / "smali" / f, lambda t, f=f, n=n: sub_once(t, f'"{SPOTIDUCK_HOSTS_URL}"', f'"{MELODIX_HOSTS_URL}"', "hosts URL " + f, n))


def melodix_data_names(root):
    # Same names as Melodix Preview 1022526, so an update keeps settings and saved accounts.
    for f in ("u4.smali", "ub1.smali"):
        edit(root / "smali" / f, lambda t, f=f: sub_once(t, '"SpotiDuckPrefs"', '"MelodixPrefs"', "prefs " + f))
    edit(root / "smali/e2.smali", lambda t: sub_once(t, '"SpotiDuckAccountSessionKey2026"', '"MelodixAccountSessionKey2026"', "session key"))


def branding(root, repo):
    for rel in ICON_FILES:
        src = repo / "res" / rel
        if not src.is_file():
            raise SystemExit("missing Melodix icon " + rel)
        dst = root / "res" / rel
        dst.parent.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(src, dst)
    (root / "res/drawable/ic_launcher_background.xml").write_text(ICON_BACKGROUND, encoding="utf-8")
    for rel, src in BRANDED.items():
        if not (root / rel).is_file() or not (repo / src).is_file():
            raise SystemExit("branded drawable missing: " + rel)
        shutil.copyfile(repo / src, root / rel)
    hosts = repo / "assets/adblock_hosts.txt"
    if sha(hosts) != MELODIX_ADBLOCK_SHA256:
        raise SystemExit("Melodix adblock_hosts.txt is not the protected version")
    shutil.copyfile(hosts, root / "assets/adblock_hosts.txt")


# R8 removed these Material attrs from resources.arsc but kept four selector XMLs that
# name them, so aapt2 refuses to relink even the unmodified 1.2.9 decode. Declaring them
# gives them new IDs; no view of the app sets these states, as in the original.
ROUNDTRIP_ATTRS = ("state_dragged", "state_liftable", "state_lifted")


def roundtrip_fix(root):
    def attrs(t):
        if any(f'name="{n}"' in t for n in ROUNDTRIP_ATTRS):
            raise SystemExit("roundtrip attrs already declared")
        add = "".join(f'    <attr name="{n}" format="boolean" />\n' for n in ROUNDTRIP_ATTRS)
        return sub_once(t, "</resources>", add + "</resources>", "attrs.xml end")
    edit(root / "res/values/attrs.xml", attrs)


NATIVE_HOOK = "    invoke-static {p0}, Lcom/melodix/nativeui/MelodixNativeUi;->attach(Landroid/app/Activity;)V\n"


def inject_native(root):
    """Native UI: the hook MelodixNativeUi.attach(this) as the last call of MainActivity.onCreate. The native dex
    (MELODIX_NATIVE_DEX, built from source in CI) is added as classes2.dex after apktool's build (see the workflow)."""
    import os
    dex = Path(os.environ.get("MELODIX_NATIVE_DEX", ""))
    if not dex.is_file() or dex.read_bytes()[:4] != b"dex\n":
        raise SystemExit("MELODIX_NATIVE_DEX missing or not a dex: the native dex must be built before preparation")
    if (root / "smali_classes2").exists():
        raise SystemExit("smali_classes2 already exists: the native dex would collide with SpotiDuck's")
    path = root / "smali/com/melodix/music/MainActivity.smali"
    text = path.read_text(encoding="utf-8")
    head = ".method public final onCreate(Landroid/os/Bundle;)V"
    if text.count(head) != 1:
        raise SystemExit("MainActivity.onCreate not found exactly once")
    start = text.index(head)
    end = text.index(".end method", start)
    body = text[start:end]
    ret = body.rindex("    return-void\n")
    body = body[:ret] + NATIVE_HOOK + body[ret:]
    path.write_text(text[:start] + body + text[end:], encoding="utf-8")


def main():
    if len(sys.argv) == 3 and sys.argv[1] == "--roundtrip-only":
        # Reference build of the unmodified engine, used by verify_m0.py in apk mode.
        roundtrip_fix(Path(sys.argv[2]))
        return
    if len(sys.argv) != 6:
        raise SystemExit(__doc__)
    root, repo = Path(sys.argv[1]), Path(sys.argv[2])
    cert, code, delivery = sys.argv[3:]
    if not re.fullmatch(r"[0-9A-F]{64}", cert) or not code.isdigit() or int(code) <= 1022526 or not re.fullmatch(r"[0-9a-f]{40}", delivery):
        raise SystemExit("Invalid certificate, version code (must be > 1022526) or delivery SHA")
    yml = (root / "apktool.yml").read_text(encoding="utf-8")
    if "versionName: 1.2.9" not in yml or f'package="{OLD_PKG}"' not in (root / "AndroidManifest.xml").read_text(encoding="utf-8"):
        raise SystemExit("PROJECT is not a pristine SpotiDuck 1.2.9 decode")
    roundtrip_fix(root)
    rename_package(root)
    preview_identity(root, cert, code, delivery)
    firebase_off(root)
    updater_off(root)
    melodix_data_names(root)
    branding(root, repo)
    inject_native(root)
    # No Glass layer: SpotiDuck's own css, scripts, settings activity and smali stay byte-identical; the interface is native.
    print(f"M0 prepared: {PREVIEW} versionCode {code} from SpotiDuck 1.2.9 ({SOURCE_APK_SHA256[:12]})")


if __name__ == "__main__":
    main()
