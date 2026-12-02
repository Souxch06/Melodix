#!/usr/bin/env python3
"""Adds the Melodix modules' entry points to a decoded Preview (apktool output). Usage: apply_modules_hooks.py DECODED_DIR

One line in each of two AndBridge methods, one new JavaScript-callable method, plus one manifest entry. Nothing else changes:
  - AndBridge.<init>(Context): NativeHooks.init(context), after the Object constructor
  - AndBridge.onMediaItemsLoaded(uri, json): NativeHooks.onMediaItemsLoaded(uri, json), before the original body
  - AndBridge.openAppearance(): new @JavascriptInterface method, called by the Settings "Apparence" row, that calls
    NativeHooks.openAppearance(context)
  - AndroidManifest.xml: AppearanceActivity, not exported, with the existing settings theme
Every anchor must appear exactly once, otherwise nothing is written. Running it twice is refused. A tree that already
has the first three changes (an earlier version of this script) gets only the new method.
"""
import pathlib, sys

HOOK_INIT = '    invoke-static {p1}, Lcom/melodix/bridge/NativeHooks;->init(Landroid/content/Context;)V\n'
HOOK_ITEMS = '    invoke-static/range {p1 .. p2}, Lcom/melodix/bridge/NativeHooks;->onMediaItemsLoaded(Ljava/lang/String;Ljava/lang/String;)V\n'
OPEN_APPEARANCE = (
    '\n.method public final openAppearance()V\n    .locals 1\n'
    '    .annotation runtime Landroid/webkit/JavascriptInterface;\n    .end annotation\n\n'
    '    iget-object v0, p0, Lcom/melodix/music/AndBridge;->a:Landroid/content/Context;\n'
    '    invoke-static {v0}, Lcom/melodix/bridge/NativeHooks;->openAppearance(Landroid/content/Context;)V\n'
    '    return-void\n.end method\n')
OPEN_SETTINGS_HUB = (
    '\n.method public final openSettingsHub()V\n    .locals 1\n'
    '    .annotation runtime Landroid/webkit/JavascriptInterface;\n    .end annotation\n\n'
    '    iget-object v0, p0, Lcom/melodix/music/AndBridge;->a:Landroid/content/Context;\n'
    '    invoke-static {v0}, Lcom/melodix/bridge/NativeHooks;->openSettingsHub(Landroid/content/Context;)V\n'
    '    return-void\n.end method\n')
OPEN_SETTINGS_PAGE = (
    '\n.method public final openSettingsPage(Ljava/lang/String;)V\n    .locals 1\n'
    '    .annotation runtime Landroid/webkit/JavascriptInterface;\n    .end annotation\n\n'
    '    iget-object v0, p0, Lcom/melodix/music/AndBridge;->a:Landroid/content/Context;\n'
    '    invoke-static {v0, p1}, Lcom/melodix/bridge/NativeHooks;->openSettingsPage(Landroid/content/Context;Ljava/lang/String;)V\n'
    '    return-void\n.end method\n')
SETTINGS_PAGES = (
    '\n.method public final settingsPages()Ljava/lang/String;\n    .locals 1\n'
    '    .annotation runtime Landroid/webkit/JavascriptInterface;\n    .end annotation\n\n'
    '    invoke-static {}, Lcom/melodix/bridge/NativeHooks;->settingsPages()Ljava/lang/String;\n'
    '    move-result-object v0\n'
    '    return-object v0\n.end method\n')
HUB_ACTIVITY = ('<activity android:exported="false" android:name="com.melodix.settings.ui.SettingsHubActivity" '
                'android:theme="@style/Theme.Spotifuck.Settings"/>')
ACTIVITY = ('<activity android:exported="false" android:name="com.melodix.settings.ui.AppearanceActivity" '
            'android:theme="@style/Theme.Spotifuck.Settings"/>'
            '<activity android:exported="false" android:name="com.melodix.settings.ui.SystemInfoActivity" '
            'android:theme="@style/Theme.Spotifuck.Settings"/>'
            '<activity android:exported="false" android:name="com.melodix.settings.ui.BehaviourActivity" '
            'android:theme="@style/Theme.Spotifuck.Settings"/>')
# Settings pages reached from the Paramètres list, and the event journal opened from "Stockage et diagnostic".
PAGE_ACTIVITIES = ('PlaybackSettingsActivity', 'LibrarySettingsActivity', 'NotificationsSettingsActivity', 'SpotifyAccountActivity', 'EventsActivity')
PAGES = ''.join('<activity android:exported="false" android:name="com.melodix.settings.ui.%s" '
                'android:theme="@style/Theme.Spotifuck.Settings"/>' % name for name in PAGE_ACTIVITIES)


def once(text, anchor, what):
    n = text.count(anchor)
    if n != 1:
        raise SystemExit(f'{what}: anchor found {n} times, expected 1; nothing written')


def main(root):
    bridge = root / 'smali/com/melodix/music/AndBridge.smali'
    manifest = root / 'AndroidManifest.xml'
    b = bridge.read_text(encoding='utf-8')
    m = manifest.read_text(encoding='utf-8')
    core = ('Lcom/melodix/bridge/NativeHooks;->init' in b, 'AppearanceActivity' in m)
    has_open = '.method public final openAppearance()V' in b
    if core[0] != core[1]:
        raise SystemExit('modules hooks partly applied; nothing written')
    has_page = '.method public final openSettingsPage(Ljava/lang/String;)V' in b
    has_list = '.method public final settingsPages()Ljava/lang/String;' in b
    if core[0] and has_open and '.method public final openSettingsHub()V' in b and not (has_page and has_list):
        if not b.rstrip().endswith('.end method'):
            raise SystemExit('AndBridge.smali does not end with a method; nothing written')
        add = ('' if has_page else OPEN_SETTINGS_PAGE) + ('' if has_list else SETTINGS_PAGES)
        bridge.write_text(b.rstrip() + '\n' + add, encoding='utf-8')
        print('modules hooks upgraded: ' + ('' if has_page else 'AndBridge.openSettingsPage ') + ('' if has_list else 'AndBridge.settingsPages'))
        return
    if core[0] and has_open:
        raise SystemExit('hooks already applied; nothing written')
    if has_open:
        raise SystemExit('openAppearance present without the other hooks; nothing written')
    has_hub = '.method public final openSettingsHub()V' in b

    field = '.field public final a:Landroid/content/Context;\n'
    once(b, field, 'AndBridge context field')
    if not b.rstrip().endswith('.end method'):
        raise SystemExit('AndBridge.smali does not end with a method; nothing written')
    b = b.rstrip() + '\n' + OPEN_APPEARANCE
    if core[0]:  # upgrade: only the methods and manifest entries that are missing
        if has_hub: raise SystemExit('settings hub already applied; nothing written')
        b = b.rstrip() + '\n' + OPEN_SETTINGS_HUB + '\n' + OPEN_SETTINGS_PAGE + '\n' + SETTINGS_PAGES
        bridge.write_text(b, encoding='utf-8')
        if 'SettingsHubActivity' not in m:
            once(m, '</application>', 'manifest </application>')
            manifest.write_text(m.replace('</application>', HUB_ACTIVITY + '</application>', 1), encoding='utf-8')
        print('modules hooks upgraded: AndBridge.openSettingsHub, manifest SettingsHubActivity')
        return

    init_head = ('.method public constructor <init>(Landroid/content/Context;)V\n    .locals 0\n')
    once(b, init_head, 'AndBridge.<init>')
    start = b.index(init_head)
    end = b.index('.end method', start)
    body = b[start:end]
    obj_init = '    invoke-direct {p0}, Ljava/lang/Object;-><init>()V\n'
    once(body, obj_init, 'Object constructor call in AndBridge.<init>')
    body = body.replace(obj_init, obj_init + HOOK_INIT, 1)
    b = b[:start] + body + b[end:]

    items_head = ('.method public final onMediaItemsLoaded(Ljava/lang/String;Ljava/lang/String;)V\n    .locals 18\n'
                  '    .annotation runtime Landroid/webkit/JavascriptInterface;\n    .end annotation\n')
    once(b, items_head, 'AndBridge.onMediaItemsLoaded')
    b = b.replace(items_head, items_head + '\n' + HOOK_ITEMS, 1)

    b = b.rstrip() + '\n' + OPEN_SETTINGS_HUB + '\n' + OPEN_SETTINGS_PAGE + '\n' + SETTINGS_PAGES
    once(m, '</application>', 'manifest </application>')
    m = m.replace('</application>', ACTIVITY + HUB_ACTIVITY + PAGES + '</application>', 1)

    bridge.write_text(b, encoding='utf-8')
    manifest.write_text(m, encoding='utf-8')
    print('modules hooks applied: AndBridge.<init>, AndBridge.onMediaItemsLoaded, AndBridge.openAppearance, manifest AppearanceActivity')


if __name__ == '__main__':
    if len(sys.argv) != 2:
        raise SystemExit('usage: apply_modules_hooks.py DECODED_DIR')
    main(pathlib.Path(sys.argv[1]))
