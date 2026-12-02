#!/usr/bin/env python3
"""Tests for apply_settings_categories.py on small files that reproduce its anchors (a shell snippet and a lineIcon head).

The real anchors are exact strings of the shell and of the compiled GlassScreenStyler; these fixtures reproduce them, so a
drift in either fails here and not in CI on a full decode. Static: nothing here runs a browser or Android.
"""
import importlib.util
import pathlib
import tempfile
import unittest

HERE = pathlib.Path(__file__).resolve().parent
spec = importlib.util.spec_from_file_location('cats', HERE / 'apply_settings_categories.py')
cats = importlib.util.module_from_spec(spec)
spec.loader.exec_module(cats)

SHELL = ('(function(){var __msc16="spotify:settings:melodix-hub";function msRows(){var base=[];'
         'var hub=window.AndBridge&&typeof window.AndBridge.openSettingsHub==="function"?[{title:"Réglages Melodix",uri:__msc16}]:[];'
         'var appearance=window.AndBridge&&typeof window.AndBridge.openAppearance==="function"?[{title:"Apparence",uri:__msc17}]:[];'
         'var mine=(msSet.list&&msSet.list.length?msSet.list:[]).map(function(s,i){return s});var end=base.length-1;'
         'return base.slice(0,end).concat(hub.length?hub:appearance,[sleep],mine,base.slice(end))}function msSend(){}'
         'window.__sfToggleSpotifySetting=function(uri){var own=String(uri||"").trim();'
         'if(own===__msc16){try{window.AndBridge.openSettingsHub()}catch(_){}return}'
         'if(own===__msc17){try{window.AndBridge.openAppearance()}catch(_){}return}return 1}})();')

STYLER = ('.class public final Lcom/melodix/music/GlassScreenStyler;\n\n'
          + cats.LINE_ICON_HEAD + '\n    .line 548\n    new-instance v7, Landroid/graphics/Path;\n.end method\n')


def tree(shell=SHELL, styler=STYLER):
    d = pathlib.Path(tempfile.mkdtemp())
    (d / 'assets').mkdir()
    (d / 'smali/com/melodix/music').mkdir(parents=True)
    (d / cats.SHELL).write_text(shell, encoding='utf-8')
    (d / cats.STYLER).write_text(styler, encoding='utf-8')
    return d


def read(d):
    return (d / cats.SHELL).read_text(encoding='utf-8'), (d / cats.STYLER).read_text(encoding='utf-8')


class Categories(unittest.TestCase):
    def test_the_category_rows_replace_the_single_hub_and_appearance_rows(self):
        d = tree()
        cats.main(d)
        s, _ = read(d)
        self.assertIn('settingsPages()', s)
        self.assertIn('concat(cats.length?cats:hub,[sleep]', s)                # the hub row stays as the fallback
        self.assertNotIn('var appearance=', s)
        self.assertNotIn('openAppearance', s)
        self.assertNotIn('__msc17', s)

    def test_a_tap_on_a_category_calls_the_native_page_opener_before_the_hub_tap(self):
        d = tree()
        cats.main(d)
        s, _ = read(d)
        tap = s.index('openSettingsPage(pg[1])')
        self.assertLess(tap, s.index('if(own===__msc16)'))
        self.assertIn('melodix-page-([a-z]+)', s)                              # letters only: the page name is whitelisted natively

    def test_a_broken_category_list_is_caught_in_the_page(self):
        d = tree()
        cats.main(d)
        s, _ = read(d)
        self.assertIn('try{cats=JSON.parse(window.AndBridge.settingsPages())}catch(_){}', s)

    def test_line_icon_asks_the_settings_module_first_and_keeps_the_original_drawing(self):
        d = tree()
        cats.main(d)
        _, t = read(d)
        self.assertIn('Lcom/melodix/settings/ui/SettingsIcons;->forLabel(Landroid/content/Context;Ljava/lang/String;I)', t)
        self.assertIn('.catch Ljava/lang/Throwable; {:try_start_settings_icon .. :try_end_settings_icon} :catch_settings_icon', t)
        self.assertIn('new-instance v7, Landroid/graphics/Path;', t)           # the original drawing is still there
        self.assertLess(t.index('SettingsIcons;->forLabel'), t.index('new-instance v7'))

    def test_second_run_is_refused_and_changes_nothing(self):
        d = tree()
        cats.main(d)
        before = read(d)
        with self.assertRaises(SystemExit):
            cats.main(d)
        self.assertEqual(read(d), before)

    def test_a_missing_anchor_writes_nothing(self):
        for broken in (SHELL.replace('var mine=(msSet.list', 'var other=(msSet.list'),
                       SHELL.replace('if(own===__msc16){', 'if(own===__zzz){'),
                       SHELL.replace('concat(hub.length?hub:appearance,[sleep]', 'concat(hub,[sleep]'),
                       SHELL.replace('if(own===__msc17){try{window.AndBridge.openAppearance()}catch(_){}return}', '')):
            d = tree(shell=broken)
            before = read(d)
            with self.assertRaises(SystemExit):
                cats.main(d)
            self.assertEqual(read(d), before)

    def test_a_styler_without_the_anchor_leaves_the_shell_untouched_too(self):
        d = tree(styler=STYLER.replace('lineIcon', 'otherIcon'))
        before = read(d)
        with self.assertRaises(SystemExit):
            cats.main(d)
        self.assertEqual(read(d), before)

    def test_a_result_above_the_shell_size_ceiling_is_refused(self):
        # The single evaluation of the shell is limited: 108867 bytes is the largest size known to run on a device.
        padding = 'x' * (cats.SHELL_CEILING - len(SHELL.encode('utf-8')) + 10)
        d = tree(shell=SHELL.replace('function msSend(){}', 'function msSend(){}/*' + padding + '*/'))
        before = read(d)
        with self.assertRaises(SystemExit) as why:
            cats.main(d)
        self.assertIn('108867', str(why.exception))
        self.assertEqual(read(d), before)

    def test_the_change_keeps_the_shell_about_the_same_size(self):
        d = tree()
        before = len(read(d)[0].encode('utf-8'))
        cats.main(d)
        # the rows are defined natively: the shell only asks for them, and the old Apparence row goes
        self.assertLess(len(read(d)[0].encode('utf-8')) - before, 120)


if __name__ == '__main__':
    unittest.main(verbosity=2)
