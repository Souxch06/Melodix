#!/usr/bin/env python3
"""Puts the Melodix settings categories in the main Paramètres list and gives its rows the settings icons.

Usage: apply_settings_categories.py DECODED_DIR   (a decoded Preview that already has the modules hooks:
scripts/apply_modules_hooks.py adds AndBridge.settingsPages and AndBridge.openSettingsPage)

Two files change, each at exact anchors; if an anchor is missing or found twice nothing is written, and a tree that
already has the change is refused.

  assets/native_ui_shell.js
      msRows() builds the Paramètres list. The single "Réglages Melodix" row and the "Apparence" row give way to the
      category rows that the native side returns (AndBridge.settingsPages, a JSON array); a tap on one calls
      AndBridge.openSettingsPage(name). Without the native list (older native code) the single hub row stays.
      The rows are defined in Java, not here, because this asset has a size ceiling: it is executed in one evaluation
      and 108867 bytes is the largest size known to run on a device. The script refuses a result above it.

  smali/com/melodix/music/GlassScreenStyler.smali
      lineIcon (the icon of a settings row) asks SettingsIcons.forLabel first, so the hub and this screen share one set
      of icons; the original drawing stays as the fallback if the settings module is absent or throws.
"""
import pathlib
import sys

SHELL = 'assets/native_ui_shell.js'
STYLER = 'smali/com/melodix/music/GlassScreenStyler.smali'
SHELL_CEILING = 108867

LINE_ICON_HEAD = ('.method private static lineIcon(Landroid/content/Context;Ljava/lang/String;)Landroid/graphics/drawable/Drawable;\n'
                  '    .locals 14\n')
LINE_ICON_DELEGATION = '''
    # The settings module draws the icon for this row title (one set of icons for the hub and for this screen).
    # If it is not there or fails, the original drawing below is used.
    :try_start_settings_icon
    const v0, -0x50506

    invoke-static {p0, p1, v0}, Lcom/melodix/settings/ui/SettingsIcons;->forLabel(Landroid/content/Context;Ljava/lang/String;I)Landroid/graphics/drawable/Drawable;

    move-result-object v0
    :try_end_settings_icon
    .catch Ljava/lang/Throwable; {:try_start_settings_icon .. :try_end_settings_icon} :catch_settings_icon

    if-eqz v0, :continue_settings_icon

    return-object v0

    :catch_settings_icon
    :continue_settings_icon
'''

CATEGORIES_VAR = 'var cats=[];try{cats=JSON.parse(window.AndBridge.settingsPages())}catch(_){}'
TAP_HANDLER = ('var pg=/^spotify:settings:melodix-page-([a-z]+)$/.exec(own);'
               'if(pg){try{window.AndBridge.openSettingsPage(pg[1])}catch(_){}return}')
OLD_APPEARANCE_TAP = 'if(own===__msc17){try{window.AndBridge.openAppearance()}catch(_){}return}'


def once(text, anchor, what):
    n = text.count(anchor)
    if n != 1:
        raise SystemExit(f'{what}: anchor found {n} times, expected 1; nothing written')


def patch_shell(s):
    if 'settingsPages()' in s:
        raise SystemExit('the settings categories are already in the shell; nothing written')
    # every anchor is checked before anything is cut
    for anchor, what in (('var appearance=window.AndBridge', 'the Apparence row'), ('var mine=(msSet.list', 'the Spotify settings rows'),
                         ('concat(hub.length?hub:appearance,[sleep]', 'the list assembly'), ('if(own===__msc16){', 'the tap handler'),
                         (OLD_APPEARANCE_TAP, 'the old Apparence tap'), ('function msRows()', 'msRows'), ('function msSend', 'msSend')):
        once(s, anchor, what)
    # 1. the old Apparence row is superseded by the category rows (cut before 'cats' is inserted)
    i = s.index('var appearance=window.AndBridge')
    j = s.index('var mine=', i) if 'var mine=' in s[i:] else -1
    if j < 0:
        raise SystemExit('the Apparence row is not followed by the Spotify settings rows; nothing written')
    cut = s[i:j]
    if not cut.endswith(':[];') or cut.count('openAppearance') != 1:
        raise SystemExit('the Apparence row does not have the expected form; nothing written')
    s = s[:i] + s[j:]
    # 2. the category rows come from the native side
    once(s, 'var mine=(msSet.list', 'the Spotify settings rows')
    s = s.replace('var mine=(msSet.list', CATEGORIES_VAR + 'var mine=(msSet.list', 1)
    # 3. they replace the single hub / appearance row; without them the hub row stays
    once(s, 'concat(hub.length?hub:appearance,[sleep]', 'the list assembly')
    s = s.replace('concat(hub.length?hub:appearance,[sleep]', 'concat(cats.length?cats:hub,[sleep]', 1)
    # 4. a tap on a category opens its page; the old Apparence tap goes with its row
    once(s, 'if(own===__msc16){', 'the tap handler')
    s = s.replace('if(own===__msc16){', TAP_HANDLER + 'if(own===__msc16){', 1)
    once(s, OLD_APPEARANCE_TAP, 'the old Apparence tap')
    s = s.replace(OLD_APPEARANCE_TAP, '', 1)
    if 'appearance' in s[s.index('function msRows()'):s.index('function msSend')]:
        raise SystemExit('a reference to the old Apparence row is left; nothing written')
    size = len(s.encode('utf-8'))
    if size > SHELL_CEILING:
        raise SystemExit(f'the shell would be {size} bytes, above the {SHELL_CEILING}-byte single-evaluation limit; nothing written')
    return s


def patch_styler(s):
    if 'SettingsIcons;->forLabel' in s:
        raise SystemExit('lineIcon already asks SettingsIcons; nothing written')
    once(s, LINE_ICON_HEAD, 'GlassScreenStyler.lineIcon')
    return s.replace(LINE_ICON_HEAD, LINE_ICON_HEAD + LINE_ICON_DELEGATION, 1)


def main(root):
    shell = root / SHELL
    styler = root / STYLER
    s = shell.read_text(encoding='utf-8')
    t = styler.read_text(encoding='utf-8')
    new_s = patch_shell(s)
    new_t = patch_styler(t)
    shell.write_text(new_s, encoding='utf-8')
    styler.write_text(new_t, encoding='utf-8')
    print(f'settings categories applied: {SHELL} ({len(new_s.encode("utf-8"))} bytes), {STYLER} lineIcon')


if __name__ == '__main__':
    if len(sys.argv) != 2:
        raise SystemExit('usage: apply_settings_categories.py DECODED_DIR')
    main(pathlib.Path(sys.argv[1]))
