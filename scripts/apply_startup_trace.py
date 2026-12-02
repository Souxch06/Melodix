#!/usr/bin/env python3
"""Start-up diagnostics in the built tree: a working crash guard, ordered start-up markers, an early provider.

Why. The NativeCrashGuard that the base APK carries has every condition inverted (install returns at once for a valid
context, record/excerpt/lastReport do nothing for a real value, ...), so in the test builds nothing was ever installed,
stored or shown: a crash left no trace. This script
  1. replaces the bodies of the seven NativeCrashGuard methods that the rest of the app calls (install, stage, record, write,
     excerpt, showLastReport, showLaunchMarker) by one-line delegations to com.melodix.bridge.StartupTrace (Java, tested);
     it refuses unless each method still has the known inverted body, so it can never be applied to another version;
  2. adds persistent markers at the start-up steps that really run, each a no-argument static call (no register is touched);
  3. declares StartupTraceProvider with the highest initOrder, so the trace starts before the other providers.

Usage: apply_startup_trace.py DECODED_DIR      Writes nothing unless every anchor is found exactly once.
"""
import hashlib
import pathlib
import re
import sys

TRACE = 'Lcom/melodix/bridge/StartupTrace;'
GUARD = 'smali/com/melodix/music/NativeCrashGuard.smali'

# method header (after ".method public static ") -> (sha-256 prefix of the normalised known body, replacement body)
GUARD_METHODS = {
    'install(Landroid/content/Context;)V': ('799b759220840b97', (
        '    .locals 0\n\n'
        '    invoke-static {p0}, %s->install(Landroid/content/Context;)V\n\n'
        '    return-void\n') % TRACE),
    'stage(Ljava/lang/String;)V': ('f1315e43ca2d70e2', (
        '    .locals 0\n\n'
        '    invoke-static {p0}, %s->stage(Ljava/lang/String;)V\n\n'
        '    return-void\n') % TRACE),
    'record(Ljava/lang/Throwable;)V': ('5f33a9434f8f915b', (
        '    .locals 0\n\n'
        '    invoke-static {p0}, %s->record(Ljava/lang/Throwable;)V\n\n'
        '    return-void\n') % TRACE),
    'write(Ljava/lang/String;)V': ('b36d38110a9baa97', (
        '    .locals 0\n\n'
        '    invoke-static {p0}, %s->write(Ljava/lang/String;)V\n\n'
        '    return-void\n') % TRACE),
    'excerpt(Ljava/lang/Throwable;)Ljava/lang/String;': ('c182d98368803fb2', (
        '    .locals 1\n\n'
        '    invoke-static {p0}, %s->excerpt(Ljava/lang/Throwable;)Ljava/lang/String;\n\n'
        '    move-result-object v0\n\n'
        '    return-object v0\n') % TRACE),
    'showLastReport(Landroid/app/Activity;)Z': ('c2b09806fc8450aa', (
        '    .locals 1\n\n'
        '    invoke-static {p0}, %s->showLastReport(Landroid/app/Activity;)Z\n\n'
        '    move-result v0\n\n'
        '    return v0\n') % TRACE),
    'showLaunchMarker(Landroid/app/Activity;)V': ('44815c368ed8ebad', (
        '    .locals 0\n\n'
        '    invoke-static {p0}, %s->showLaunchMarker(Landroid/app/Activity;)V\n\n'
        '    return-void\n') % TRACE),
}

LOCALS = '@locals'    # position: right after the .locals/.registers line of the method

# file, method header, where, anchor (exact trimmed line, or LOCALS), marker, which occurrence of the anchor (1 = first)
MARKERS = (
    ('smali/com/melodix/music/AppSingleton.smali', 'public final onCreate()V', 'before',
     'new-instance v0, Lcom/melodix/music/AndBridge;', 'andBridgeInit', 1),
    ('smali/com/melodix/music/AppSingleton.smali', 'public final onCreate()V', 'before',
     'invoke-static {p0, v1}, Lu30;->f(Landroid/content/Context;Lj40;)Lu30;', 'firebaseInit', 1),
    ('smali/com/melodix/music/AppSingleton.smali', 'public final onCreate()V', 'before',
     'invoke-static {}, Landroid/webkit/CookieManager;->getInstance()Landroid/webkit/CookieManager;', 'cookieManagerInit', 1),
    ('smali/com/melodix/music/MainActivity.smali', 'public final onCreate(Landroid/os/Bundle;)V', 'after',
     LOCALS, 'activityCreateStart', 1),
    ('smali/com/melodix/music/MainActivity.smali', 'public final onCreate(Landroid/os/Bundle;)V', 'after',
     'invoke-virtual {v1}, Lcom/melodix/music/PreviewPlayerController;->activityCreated()V', 'activityCreated', 1),
    ('smali/com/melodix/music/MainActivity.smali', 'public final onCreate(Landroid/os/Bundle;)V', 'before',
     ':native_content_try_start', 'contentViewStart', 1),
    ('smali/com/melodix/music/MainActivity.smali', 'public final onCreate(Landroid/os/Bundle;)V', 'after',
     'invoke-virtual {v1}, Lcom/melodix/music/PreviewPlayerController;->layoutReady()V', 'layoutReady', 1),
    ('smali/com/melodix/music/MainActivity.smali', 'public final onCreate(Landroid/os/Bundle;)V', 'before',
     'invoke-static {v0}, Lm9;->g(Landroid/content/Context;)Landroid/webkit/WebView;', 'viewsReady', 1),
    ('smali/com/melodix/music/MainActivity.smali', 'public final onCreate(Landroid/os/Bundle;)V', 'after-result',
     'invoke-static {v0}, Lm9;->g(Landroid/content/Context;)Landroid/webkit/WebView;', 'webViewCreated', 1),
    ('smali/c91.smali', 'public onPageStarted(Landroid/webkit/WebView;Ljava/lang/String;Landroid/graphics/Bitmap;)V', 'after',
     LOCALS, 'pageStarted', 1),
    ('smali/c91.smali', 'public final onPageFinished(Landroid/webkit/WebView;Ljava/lang/String;)V', 'after',
     LOCALS, 'pageFinished', 1),
    ('smali/c91.smali', 'public final onPageFinished(Landroid/webkit/WebView;Ljava/lang/String;)V', 'before',
     'const-string v5, "native_ui_shell.js"', 'shellInject', 1),
)

PROVIDER_CLASS = 'com.melodix.bridge.StartupTraceProvider'
MANIFEST = 'AndroidManifest.xml'


def normalise(body):
    keep = []
    for line in body.split('\n'):
        s = line.strip()
        if not s or s.startswith('#') or s.startswith(('.line', '.prologue', '.local', '.end local', '.locals', '.registers')):
            continue
        keep.append(s)
    return '\n'.join(keep)


def fingerprint(body):
    return hashlib.sha256(normalise(body).encode()).hexdigest()[:16]


def method_span(text, header):
    """(start, end) of the text of one method, header line included, '.end method' line excluded; exactly one must exist."""
    pattern = re.compile(r'^\.method ' + re.escape(header) + r'\n(.*?)^\.end method', re.S | re.M)
    found = list(pattern.finditer(text))
    if len(found) != 1:
        raise ValueError('method %r found %d times, expected 1; nothing written' % (header, len(found)))
    return found[0].start(), found[0].end() - len('.end method')


def patch_guard(text):
    for header, (known, body) in GUARD_METHODS.items():
        full = 'public static ' + header
        start, end = method_span(text, full)
        old = text[start:end]
        if TRACE in old:
            raise ValueError('NativeCrashGuard.%s already delegates to StartupTrace; nothing written' % header)
        inner = old.split('\n', 1)[1]
        if fingerprint(inner) != known:
            raise ValueError('NativeCrashGuard.%s is not the known inverted body (%s, expected %s); nothing written'
                             % (header, fingerprint(inner), known))
        text = text[:start] + '.method ' + full + '\n' + body + text[end:]
    return text


def insert_marker(text, header, where, anchor, marker, occurrence):
    start, end = method_span(text, header)
    method = text[start:end]
    call = '    invoke-static {}, %s->%s()V' % (TRACE, marker)
    if call in method:
        raise ValueError('marker %s already present in %s; nothing written' % (marker, header))
    lines = method.split('\n')
    if anchor == LOCALS:
        hits = [i for i, l in enumerate(lines) if re.match(r'\s*\.(locals|registers) \d+\s*$', l)]
        if len(hits) != 1:
            raise ValueError('%s: %d .locals lines, expected 1; nothing written' % (header, len(hits)))
        at = hits[0] + 1
        lines[at:at] = ['', call]
    else:
        hits = [i for i, l in enumerate(lines) if l.strip() == anchor]
        if occurrence == 1 and where != 'after-result' and len(hits) != 1 and anchor.startswith(':'):
            raise ValueError('%s: label %r found %d times, expected 1; nothing written' % (header, anchor, len(hits)))
        if len(hits) < occurrence:
            raise ValueError('%s: anchor %r found %d times (occurrence %d wanted); nothing written'
                             % (header, anchor, len(hits), occurrence))
        i = hits[occurrence - 1]
        if where == 'before':
            lines[i:i] = [call, '']
        elif where == 'after':
            lines[i + 1:i + 1] = ['', call]
        elif where == 'after-result':
            j = i + 1
            while j < len(lines) and not lines[j].strip().startswith('move-result'):
                if lines[j].strip() and not lines[j].strip().startswith('.line'):
                    raise ValueError('%s: no move-result right after %r; nothing written' % (header, anchor))
                j += 1
            if j >= len(lines):
                raise ValueError('%s: no move-result after %r; nothing written' % (header, anchor))
            lines[j + 1:j + 1] = ['', call]
        else:
            raise ValueError('unknown position %r' % where)
    return text[:start] + '\n'.join(lines) + text[end:]


def patch_manifest(text):
    if PROVIDER_CLASS in text:
        raise ValueError('the manifest already declares StartupTraceProvider; nothing written')
    package = re.search(r'<manifest[^>]*\spackage="([^"]+)"', text)
    if not package:
        raise ValueError('manifest has no package attribute; nothing written')
    if text.count('</application>') != 1:
        raise ValueError('manifest has %d </application>, expected 1; nothing written' % text.count('</application>'))
    provider = ('    <provider android:authorities="%s.startuptrace" android:exported="false" '
                'android:initOrder="2147483647" android:name="%s"/>\n' % (package.group(1), PROVIDER_CLASS))
    return text.replace('</application>', provider + '</application>', 1)


def main(root):
    edited = {}

    def source(rel):
        path = root / rel
        if not path.is_file():
            raise ValueError('%s missing; nothing written' % rel)
        return edited.get(path, path.read_text(encoding='utf-8')), path

    text, path = source(GUARD)
    edited[path] = patch_guard(text)
    for rel, header, where, anchor, marker, occurrence in MARKERS:
        text, path = source(rel)
        edited[path] = insert_marker(text, header, where, anchor, marker, occurrence)
    text, path = source(MANIFEST)
    edited[path] = patch_manifest(text)
    for path, text in edited.items():
        path.write_text(text, encoding='utf-8')
    print('start-up diagnostics applied: %d guard methods, %d markers, 1 provider' % (len(GUARD_METHODS), len(MARKERS)))


if __name__ == '__main__':
    if len(sys.argv) != 2:
        raise SystemExit('usage: apply_startup_trace.py DECODED_DIR')
    try:
        main(pathlib.Path(sys.argv[1]))
    except ValueError as e:
        raise SystemExit(str(e))
