#!/usr/bin/env python3
"""Fail unless an M0 tree differs from SpotiDuck 1.2.9 only by the authorised M0 edits.

Usage:
  verify_m0.py project PRISTINE_DECODE CANDIDATE_PROJECT REPO_ROOT
  verify_m0.py apk REFERENCE_DECODE CANDIDATE_DECODE REPO_ROOT

project: PRISTINE is `apktool d` of the original 1.2.9 APK, CANDIDATE the prepared project.
apk:     REFERENCE is `apktool d` of the 1.2.9 project rebuilt with only the roundtrip fix,
         CANDIDATE is `apktool d` of the final M0 APK (same apktool, same framework).

Every file is compared after the class package rename (com.spotiduck.music ->
com.melodix.music) and after dropping explicit default values on static fields, which
the smali assembler does not keep. Anything not listed below must be byte-identical.
This file restates each edit on its own; it does not import prepare_m0.py.
"""
import collections
import hashlib
import os
import re
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

PREVIEW = "com.melodix.music.preview"
CERT = "E3:CE:B6:6F:4F:67:CC:BD:53:D9:22:72:F5:C6:42:2C:3B:10:66:4A:A5:7A:28:51:2B:BA:FD:B8:96:57:80:2F"
SD_HOSTS = "https://raw.githubusercontent.com/23fpsz/SpotiDuck-Releases/main/adblock_hosts.txt"
MX_HOSTS = "https://raw.githubusercontent.com/Souxch06/Melodix/main/Melodix-v1.2.2-3d2c473/assets/adblock_hosts.txt"
SD_REPO, MX_REPO = "https://github.com/23fpsz/SpotiDuck-Releases", "https://github.com/Souxch06/Melodix"

# The seven protected assets. Five are the SpotiDuck 1.2.9 versions (authorised by the
# owner for M0), facebook_consent.js is unchanged, adblock_hosts.txt stays the Melodix one.
PROTECTED = {
    "assets/spotify_bridge.js": "30c02458b31534810920ec895832011461eacecbe51a346fe8ac47e6c374f15f",
    "assets/playlist_sort.js": "7b25de89545c8bf7e02ff9820417619fff0542e397f325cfa4bd97cf8f7c995d",
    "assets/desktop_spoof.js": "c2fd72f7afa49d406cb19fe3a971d2c9937eeaee1280b5ead489e7651b7d99f3",
    "assets/classic_login.js": "236ebb58d9acfd32a1ea9f63a35e8eae2729f1d2b9f592f54f9cc7076c2169ed",
    "assets/google_spoof.js": "902a556537f7ccd394bbf930e6cc6078dc7244a8dbe67c05d626023d612b4d52",
    "assets/facebook_consent.js": "8e7aeffb78491c810932dffcbbb217ad4cee9bc0fd21a315d955550f1f3ec019",
    "assets/adblock_hosts.txt": "87fbf348fcf2ba88a80f6c95820c1792cf93b1c1bb9734f88639bdd20be8114c",
}
# Playback engine: must be identical to 1.2.9 (after the rename). Listed so the report
# names them; the generic rule below already forbids any unlisted change.
ENGINE = [
    "smali/com/melodix/music/WebService.smali",
    "smali/com/melodix/music/WebService$MediaActionReceiver.smali",
    "smali/com/melodix/music/AndBridge.smali",
    "smali/com/melodix/music/LoginCodeRelay.smali",
    "smali/com/melodix/music/LoginCodeRelay$Bridge.smali",
    "smali/gf1.smali",  # MediaSession callback (actPlayPause / actSkip* / actSeek)
    "assets/spotify_bridge.js",
    "assets/ad_state_hook.js",
]
CSS = "assets/css_hacks.css"
CSS_ORIGINAL_SHA256 = "80d17ad2aae0895f13eb17ac1b6ee6b061988c5ffa804b2e2242b1a9c4a27fd5"
PIP = [('"com.melodix.music.PIP_', f'"{PREVIEW}.PIP_')]
# smali file -> (literal substitutions with expected line count, removed lines, added lines)
SMALI = {
    "smali/c82.smali": (PIP + [], [], [], 3),
    "smali/com/melodix/music/MainActivity.smali": (PIP + [(f'"{SD_REPO}"', f'"{MX_REPO}"')], [
        "new-instance p1, Ljava/lang/Thread;",
        "new-instance v0, Lu4;",
        "const/16 v1, 0x17",
        "invoke-direct {v0, p0, v1}, Lu4;-><init>(Lcom/melodix/music/MainActivity;I)V",
        "invoke-direct {p1, v0}, Ljava/lang/Thread;-><init>(Ljava/lang/Runnable;)V",
        "invoke-virtual {p1}, Ljava/lang/Thread;->start()V",
        "if-eqz v3, :cond_6",
    ], ["const/4 v3, 0x1"], 7),
    "smali/com/melodix/music/AppSingleton.smali": ([(f'"{SD_HOSTS}"', f'"{MX_HOSTS}"')], [], ["const/4 v5, 0x0"], 2),
    "smali/com/melodix/music/SettingsActivity.smali": ([(f'"{SD_HOSTS}"', f'"{MX_HOSTS}"')], [], [], 1),
    "smali/h21.smali": ([(f'"{SD_HOSTS}"', f'"{MX_HOSTS}"')], [], [], 1),
    "smali/i21.smali": ([(f'"{SD_HOSTS}"', f'"{MX_HOSTS}"')], [], [], 1),
    "smali/fs.smali": ([(f'"{SD_REPO}"', f'"{MX_REPO}"')], [], [], 1),
    "smali/u4.smali": ([('"SpotiDuckPrefs"', '"MelodixPrefs"')], [], [], 1),
    "smali/ub1.smali": ([('"SpotiDuckPrefs"', '"MelodixPrefs"')], [], [], 1),
    "smali/e2.smali": ([('"SpotiDuckAccountSessionKey2026"', '"MelodixAccountSessionKey2026"')], [], [], 1),
}
ICON_BYTES = [f"res/mipmap-{d}/{n}.webp" for d in ("mdpi", "hdpi", "xhdpi", "xxhdpi", "xxxhdpi") for n in ("ic_launcher", "ic_launcher_round")] + ["res/drawable-nodpi/melodix_launcher_foreground.webp"]
ICON_XML = ["res/drawable/ic_launcher_background.xml", "res/mipmap-anydpi-v26/ic_launcher.xml", "res/mipmap-anydpi-v26/ic_launcher_round.xml"]
# SpotiDuck drawables rebranded as Melodix (same names): repository file, a marker the compiled APK must keep, and what must be gone.
BRANDED = {
    "res/drawable/logo_duck.xml": ("melodix-sd129/branding/logo_duck.xml", "melodix_launcher_foreground", ("ic_duck_foreground", "waves_black")),
    "res/drawable/sfnotif.xml": ("melodix-sd129/branding/sfnotif.xml", "melodix_glyph", ("m421.6",)),
}
ROUNDTRIP_ATTRS = ("state_dragged", "state_liftable", "state_lifted")
REMOVED_PERMISSIONS = {"com.google.android.gms.permission.AD_ID", "android.permission.ACCESS_ADSERVICES_ATTRIBUTION", "android.permission.ACCESS_ADSERVICES_AD_ID"}
DISABLED = {
    "com.google.android.gms.measurement.AppMeasurementReceiver",
    "com.google.android.gms.measurement.AppMeasurementService",
    "com.google.android.gms.measurement.AppMeasurementJobService",
    "com.google.android.datatransport.runtime.backends.TransportBackendDiscovery",
    "com.google.android.datatransport.runtime.scheduling.jobscheduling.JobInfoSchedulerService",
    "com.google.android.datatransport.runtime.scheduling.jobscheduling.AlarmManagerSchedulerBroadcastReceiver",
}
FLAGS = [("firebase_analytics_collection_deactivated", "true"), ("firebase_performance_collection_deactivated", "true"),
         ("firebase_sessions_enabled", "false"), ("google_analytics_adid_collection_enabled", "false"),
         ("google_analytics_default_allow_ad_personalization_signals", "false")]
A = "{http://schemas.android.com/apk/res/android}"
STATIC_DEFAULT = re.compile(r"^(\.field [^\n]*\bstatic\b[^\n=]*?) = (?:null|false|0x0|0)$", re.M)


def sha(data):
    return hashlib.sha256(data).hexdigest()


def norm(rel, data):
    """Reference bytes as they must look in M0 before any authorised edit."""
    if rel.endswith(".smali") or rel.endswith(".xml"):
        text = data.decode("utf-8").replace("com/spotiduck/music", "com/melodix/music").replace("com.spotiduck.music", "com.melodix.music")
        return strip_defaults(rel, text.encode("utf-8"))
    return data


def files(root):
    out = {}
    for p in root.rglob("*"):
        if p.is_file():
            rel = p.relative_to(root).as_posix()
            if rel.startswith(("original/", "build/")) or rel == "apktool.yml":
                continue
            out[rel.replace("com/spotiduck/music", "com/melodix/music")] = p
    return out


def strip_defaults(rel, data):
    if not rel.endswith(".smali"):
        return data
    return STATIC_DEFAULT.sub(r"\1", data.decode("utf-8")).encode("utf-8")


def lines(text):
    # .line is debug info; nop is the alignment padding smali re-inserts before switch payloads.
    return [l.strip() for l in text.splitlines() if l.strip() and not l.strip().startswith(".line ") and l.strip() != "nop"]


def check_smali(rel, ref, cand, errors):
    subs, removed, added, count = SMALI[rel]
    exp_removed, exp_added = collections.Counter(removed), collections.Counter(added)
    hits = 0
    for line in lines(ref):
        new = line
        for old, rep in subs:
            new = new.replace(old, rep)
        if new != line:
            hits += 1
            exp_removed[line] += 1
            exp_added[new] += 1
    if hits != count:
        errors.append(f"{rel}: expected {count} substituted lines in 1.2.9, found {hits}")
    r, c = collections.Counter(lines(ref)), collections.Counter(lines(cand))
    if rel.endswith("MainActivity.smali"):
        exp_added[NATIVE_HOOK.strip()] += 1  # native UI attach hook (checked positionally in check_native_smali)
    if rel.endswith("MainActivity.smali"):
        # The gear edit leaves :cond_6 unused; a rebuilt APK renumbers the later cond labels. Compare the
        # instructions with label names folded; the positional check below pins the edit itself.
        fold = lambda counter: collections.Counter(
            re.sub(r":cond_\w+", ":cond", k) for k in counter.elements() if not re.fullmatch(r":cond_\w+", k))
        r, c = fold(r), fold(c)
        exp_removed, exp_added = fold(exp_removed), fold(exp_added)
    if r - c != exp_removed or c - r != exp_added:
        errors.append(f"{rel}: unexpected change\n  removed {dict(r - c)}\n  added {dict(c - r)}")
    if rel.endswith("MainActivity.smali"):
        # Glass gear: the "bigwindow" test that centres btnSettings is replaced by a constant true, so SpotiDuck's right-aligned
        # placement always applies. Nothing else in that method changes (the counters above check the rest).
        seq = [l for l in lines(cand) if not l.startswith(".line")]
        i = seq.index('const-string v4, "bigwindow"')
        if seq[i + 1:i + 4] != ["invoke-static {v3, v4}, Lxc0;->a(Ljava/lang/Object;Ljava/lang/Object;)Z", "move-result v3", "const/4 v3, 0x1"]:
            errors.append("MainActivity: the Settings button placement edit is not the reviewed forced-true after the bigwindow test")
    if rel.endswith("AppSingleton.smali"):
        seq = lines(cand)
        i = seq.index("invoke-virtual {v5}, Lcom/melodix/music/AndBridge;->isSignatureValid()Z")
        if seq[i + 1:i + 3] != ["move-result v5", "const/4 v5, 0x0"]:
            errors.append("AppSingleton: Firebase gate is not forced off right after isSignatureValid()")


def canon(e):
    return (e.tag, tuple(sorted(e.attrib.items())), tuple(canon(c) for c in e))


def expected_manifest(ref):
    root = ET.fromstring(ref)
    root.set("package", PREVIEW)
    app = root.find("application")
    for e in list(root):
        if e.tag == "uses-permission" and e.get(A + "name") in REMOVED_PERMISSIONS:
            root.remove(e)
    for e in root.iter():
        for k, v in list(e.attrib.items()):
            if v == "com.melodix.music.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION":
                e.set(k, f"{PREVIEW}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION")
        if (e.get(A + "authorities") or "").startswith("com.melodix.music."):
            e.set(A + "authorities", PREVIEW + e.get(A + "authorities")[len("com.melodix.music"):])
        if e.get(A + "label") == "SpotiDuck":
            e.set(A + "label", "Melodix Preview")
        if e.tag in ("service", "receiver") and e.get(A + "name") in DISABLED:
            e.set(A + "enabled", "false")
    kids = list(app)
    anchor = next(i for i, e in enumerate(kids) if e.get(A + "name") == "firebase_performance_collection_enabled")
    for j, (k, v) in enumerate(FLAGS):
        app.insert(anchor + 1 + j, ET.Element("meta-data", {A + "name": k, A + "value": v}))
    return root


def check_manifest(ref, cand, errors):
    want, got = expected_manifest(ref), ET.fromstring(cand)
    if canon(want) != canon(got):
        errors.append("AndroidManifest.xml: differs from 1.2.9 + authorised M0 edits")
    if got.get("package") != PREVIEW:
        errors.append("AndroidManifest.xml: wrong package")


def check_strings(ref, cand, errors):
    r, c = collections.Counter(lines(ref)), collections.Counter(lines(cand))
    removed, added = r - c, c - r
    want_removed = {'<string name="app_name">SpotiDuck</string>'}
    sig_old = [l for l in removed if "expected_signature_sha256" in l]
    rest_removed = set(removed) - set(sig_old)
    ok_added = {'<string name="app_name">Melodix Preview</string>', f'<string name="expected_signature_sha256">{CERT}</string>',
                '<string name="melodix_base_apk_sha256">802600dca806dbd7ee7a473bec284a4d0a2955ca83a1e67a845813dc12458c60</string>'}
    delivery = [l for l in added if re.fullmatch(r'<string name="preview_delivery_commit">[0-9a-f]{40}</string>', l)]
    if rest_removed != want_removed or len(sig_old) != 1 or set(added) - set(delivery) != ok_added or len(delivery) != 1:
        errors.append(f"res/values/strings.xml: unexpected change removed={dict(removed)} added={dict(added)}")


def check_attrs(ref, cand, mode, errors):
    r, c = collections.Counter(lines(ref)), collections.Counter(lines(cand))
    want = collections.Counter() if mode == "apk" else collections.Counter(f'<attr name="{n}" format="boolean" />' for n in ROUNDTRIP_ATTRS)
    if r - c or c - r != want:
        errors.append(f"res/values/attrs.xml: unexpected change {dict(c - r)} / {dict(r - c)}")


def public_ids(text):
    return {(m[1], m[2]): m[3] for m in re.finditer(r'<public type="([^"]+)" name="([^"]+)" id="(0x[0-9a-f]+)"', text)}


def check_public(ref, cand, errors):
    r, c = public_ids(ref), public_ids(cand)
    moved = [k for k, v in r.items() if c.get(k) != v]
    extra = set(c) - set(r) - {("drawable", "melodix_launcher_foreground"), ("string", "melodix_base_apk_sha256"), ("string", "preview_delivery_commit")}
    if moved or extra:
        errors.append(f"res/values/public.xml: resource IDs moved {moved[:10]} or unexpected new {sorted(extra)[:10]}")


# Files the native build must leave byte-identical to SpotiDuck 1.2.9 (after the package rename): there is no Glass layer.
CSS = "assets/css_hacks.css"
I51 = "smali/i51.smali"
AI0 = "smali/ai0.smali"
COLORS = "res/values/colors.xml"
SETTINGS_LAYOUT = "res/layout/activity_main.xml"
SETTINGS_BUTTON = "res/drawable/waves_white_bg.xml"
CLASSIC_PRISTINE = {CSS, I51, AI0, COLORS, SETTINGS_LAYOUT, SETTINGS_BUTTON, "res/values/styles.xml"}


# Native UI (claude/native-ui): an independent dex (melodix-sd129/native, original Melodix code) added as classes2.dex,
# attached by one call at the end of MainActivity.onCreate. SpotiDuck's classes.dex and the 8 engine files are unchanged.
NATIVE_DEX = "melodix-sd129/native/classes2.dex"  # rebuilt from source in CI (build_native.sh); local runs use the committed build
NATIVE_HOOK = "invoke-static {p0}, Lcom/melodix/nativeui/MelodixNativeUi;->attach(Landroid/app/Activity;)V"
NATIVE_SMALI_PREFIX = "smali_classes2/com/melodix/nativeui/"
ONCREATE = ".method public final onCreate(Landroid/os/Bundle;)V"


def dex_classes(data):
    """Class descriptors defined in a dex file (header type_ids / class_defs); raises on a malformed file."""
    import struct
    if data[:4] != b"dex\n":
        raise ValueError("not a dex file")
    sid_off = struct.unpack_from("<I", data, 0x3C)[0]
    tid_off = struct.unpack_from("<I", data, 0x44)[0]
    cdef_size, cdef_off = struct.unpack_from("<2I", data, 0x60)
    out = []
    for k in range(cdef_size):
        t = struct.unpack_from("<I", data, cdef_off + 32 * k)[0]
        sid = struct.unpack_from("<I", data, tid_off + 4 * t)[0]
        off = struct.unpack_from("<I", data, sid_off + 4 * sid)[0]
        while data[off] & 0x80:
            off += 1
        off += 1
        out.append(data[off:data.index(b"\0", off)].decode("utf-8"))
    return out


def native_dex_ok(data):
    try:
        names = dex_classes(data)
    except Exception:
        return False
    return bool(names) and all(n.startswith("Lcom/melodix/nativeui/") for n in names)


def check_native_smali(mode, cand, errors):
    """The native dex is in the build (project: MELODIX_NATIVE_DEX; apk: decoded smali_classes2) and MainActivity.onCreate
    calls the hook as its last call before return."""
    if mode == "project":
        dex = os.environ.get("MELODIX_NATIVE_DEX", "")
        if not dex or not native_dex_ok(Path(dex).read_bytes()):
            errors.append("MELODIX_NATIVE_DEX: native dex missing or not only com/melodix/nativeui classes")
    elif not any(k.startswith(NATIVE_SMALI_PREFIX) for k in cand):
        errors.append(f"{NATIVE_SMALI_PREFIX}: native dex classes missing from the APK (classes2.dex)")
    main_rel = "smali/com/melodix/music/MainActivity.smali"
    if main_rel not in cand:
        errors.append(f"{main_rel}: missing")
        return
    text = cand[main_rel].read_text(encoding="utf-8")
    start = text.find(ONCREATE)
    end = text.find(".end method", start) if start >= 0 else -1
    if start < 0 or text.count(ONCREATE) != 1 or end < 0:
        errors.append("MainActivity.onCreate not found exactly once")
        return
    body = text[start:end]
    if body.count(NATIVE_HOOK) != 1 or body.rindex(NATIVE_HOOK) > body.rindex("return-void"):
        errors.append("MainActivity.onCreate: native attach hook missing or not the last call before return")


def check_native_apk(apk, errors):
    """classes2.dex of the signed APK defines only com/melodix/nativeui classes; classes.dex has none of them."""
    import zipfile
    with zipfile.ZipFile(apk) as z:
        names = z.namelist()
        if "classes2.dex" not in names:
            errors.append("APK: classes2.dex missing")
            return
        if not native_dex_ok(z.read("classes2.dex")):
            errors.append("APK: classes2.dex does not contain only com/melodix/nativeui classes")
        for n in names:
            if n.startswith("classes") and n.endswith(".dex") and n != "classes2.dex":
                if any(c.startswith("Lcom/melodix/nativeui/") for c in dex_classes(z.read(n))):  # defined, not referenced (the hook references it)
                    errors.append(f"APK: {n} also defines native UI classes")


def verify(mode, ref_root, cand_root, repo):
    errors, identical = [], 0
    ref, cand = files(ref_root), files(cand_root)
    # apk mode: apktool decodes classes2.dex of the signed APK into smali_classes2 (the native dex).
    expected_new = {"res/drawable-nodpi/melodix_launcher_foreground.webp"} | (
        {k for k in cand if k.startswith(NATIVE_SMALI_PREFIX)} if mode == "apk" else set())
    if set(cand) - set(ref) != expected_new or set(ref) - set(cand):
        errors.append(f"file set: unexpected new {sorted(set(cand) - set(ref) - expected_new)[:10]} missing {sorted(set(ref) - set(cand))[:10]}")
    for rel in sorted(set(ref) & set(cand)):
        r, c = norm(rel, ref[rel].read_bytes()), strip_defaults(rel, cand[rel].read_bytes())
        if rel in CLASSIC_PRISTINE:
            if r != c:
                errors.append(f"{rel}: must be SpotiDuck 1.2.9 unchanged in the classic build")
            else:
                identical += 1
        elif rel in SMALI:
            check_smali(rel, r.decode(), c.decode(), errors)
        elif rel == "AndroidManifest.xml":
            check_manifest(r, c, errors)
        elif rel == "res/values/strings.xml":
            check_strings(r.decode(), c.decode(), errors)
        elif rel == "res/values/attrs.xml":
            check_attrs(r.decode(), c.decode(), mode, errors)
        elif rel == "res/values/public.xml" and mode == "apk":
            check_public(r.decode(), c.decode(), errors)
        elif rel in ICON_BYTES or rel in ICON_XML or rel in BRANDED or rel == "assets/adblock_hosts.txt":
            pass  # checked below against the repository / protected digests
        elif r != c:
            errors.append(f"{rel}: differs from SpotiDuck 1.2.9 (not an authorised M0 edit)")
        else:
            identical += 1
    for rel in ICON_BYTES:
        if rel in cand and cand[rel].read_bytes() != (repo / rel).read_bytes():
            errors.append(f"{rel}: not the Melodix icon from the repository")
    for rel in ICON_XML[1:]:
        if rel in cand and "melodix_launcher_foreground" not in cand[rel].read_text(encoding="utf-8"):
            errors.append(f"{rel}: launcher icon does not use the Melodix foreground")
        elif rel in cand and "monochrome" not in cand[rel].read_text(encoding="utf-8"):
            errors.append(f"{rel}: launcher icon has no monochrome layer (Android 13 themed icon)")
    if ICON_XML[0] in cand and "gradient" not in cand[ICON_XML[0]].read_text(encoding="utf-8"):
        errors.append(f"{ICON_XML[0]}: launcher background is not the Melodix gradient")
    for rel, (src, marker, forbidden) in BRANDED.items():
        if rel not in cand:
            errors.append(f"{rel}: missing (rebranded SpotiDuck drawable)")
            continue
        if mode == "project":
            if cand[rel].read_bytes() != (repo / src).read_bytes():
                errors.append(f"{rel}: not the Melodix branding file {src}")
        else:  # the compiled APK is decoded by apktool: its text is not byte-identical, so check what it must and must not hold
            text = cand[rel].read_text(encoding="utf-8")
            if marker not in text or any(f in text for f in forbidden):
                errors.append(f"{rel}: still SpotiDuck branding (marker {marker!r} missing or {forbidden} present)")
    for rel, digest in PROTECTED.items():
        got = sha(cand[rel].read_bytes()) if rel in cand else "missing"
        if got != digest:
            errors.append(f"{rel}: protected asset digest {got} != {digest}")
    for rel in ENGINE:
        if rel not in cand or norm(rel, ref[rel].read_bytes()) != strip_defaults(rel, cand[rel].read_bytes()):
            errors.append(f"ENGINE {rel}: not identical to SpotiDuck 1.2.9")
    check_native_smali(mode, cand, errors)
    if mode == "apk" and os.environ.get("MELODIX_APK"):
        check_native_apk(Path(os.environ["MELODIX_APK"]), errors)
    if b'"actPlayPause(true);"' not in cand.get("smali/gf1.smali", Path("/dev/null")).read_bytes():
        errors.append("smali/gf1.smali is not the MediaSession callback any more")
    yml = (cand_root / "apktool.yml").read_text(encoding="utf-8")
    code = re.search(r"^  versionCode: '?(\d+)'?$", yml, re.M)
    if not code or int(code[1]) <= 1022526 or not re.search(r"^  versionName: 1\.2\.9-m0$", yml, re.M):
        errors.append("apktool.yml: versionCode must be > 1022526 and versionName 1.2.9-m0")
    return errors, identical


def main():
    if len(sys.argv) != 5 or sys.argv[1] not in ("project", "apk"):
        raise SystemExit(__doc__)
    errors, identical = verify(sys.argv[1], Path(sys.argv[2]), Path(sys.argv[3]), Path(sys.argv[4]))
    if errors:
        print("M0 VERIFY FAILED:\n- " + "\n- ".join(errors))
        raise SystemExit(1)
    print(f"M0 verify ({sys.argv[1]}): {identical} files identical to SpotiDuck 1.2.9 after rename; "
          f"engine {len(ENGINE)} files identical; {len(SMALI)} smali files with authorised edits only; "
          f"7 protected assets at expected digests")


if __name__ == "__main__":
    main()
