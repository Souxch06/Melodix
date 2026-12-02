#!/usr/bin/env python3
"""Tests for apply_modules_hooks.py on a synthetic decoded tree (a small AndBridge.smali and manifest).

The real anchors are exact Smali strings; these fixtures reproduce them, so a drift in the patch fails here and
not in CI on a full decode. Static: nothing here runs Android.
"""
import importlib.util
import pathlib
import tempfile
import unittest

HERE = pathlib.Path(__file__).resolve().parent
spec = importlib.util.spec_from_file_location('hooks', HERE / 'apply_modules_hooks.py')
hooks = importlib.util.module_from_spec(spec)
spec.loader.exec_module(hooks)

BRIDGE = '''.class public final Lcom/melodix/music/AndBridge;
.super Ljava/lang/Object;

.field public final a:Landroid/content/Context;

.method public constructor <init>(Landroid/content/Context;)V
    .locals 0

    invoke-direct {p0}, Ljava/lang/Object;-><init>()V

    iput-object p1, p0, Lcom/melodix/music/AndBridge;->a:Landroid/content/Context;
    return-void
.end method

.method public final onMediaItemsLoaded(Ljava/lang/String;Ljava/lang/String;)V
    .locals 18
    .annotation runtime Landroid/webkit/JavascriptInterface;
    .end annotation

    return-void
.end method
'''
MANIFEST = '<manifest><application></application></manifest>'


def tree(bridge=BRIDGE, manifest=MANIFEST):
    d = pathlib.Path(tempfile.mkdtemp())
    (d / 'smali/com/melodix/music').mkdir(parents=True)
    (d / 'smali/com/melodix/music/AndBridge.smali').write_text(bridge, encoding='utf-8')
    (d / 'AndroidManifest.xml').write_text(manifest, encoding='utf-8')
    return d


def read(d):
    return ((d / 'smali/com/melodix/music/AndBridge.smali').read_text(encoding='utf-8'),
            (d / 'AndroidManifest.xml').read_text(encoding='utf-8'))


class Hooks(unittest.TestCase):
    def test_fresh_tree_gets_all_four_changes(self):
        d = tree()
        hooks.main(d)
        b, m = read(d)
        self.assertIn('NativeHooks;->init(Landroid/content/Context;)V', b)
        self.assertIn('NativeHooks;->onMediaItemsLoaded(', b)
        self.assertIn('.method public final openAppearance()V', b)
        self.assertIn('AppearanceActivity', m)

    def test_open_appearance_is_a_javascript_interface_calling_the_module(self):
        d = tree()
        hooks.main(d)
        b, _ = read(d)
        method = b[b.index('.method public final openAppearance()V'):]
        method = method[:method.index('.end method')]
        self.assertIn('Landroid/webkit/JavascriptInterface;', method)   # callable from the page
        self.assertIn('iget-object v0, p0, Lcom/melodix/music/AndBridge;->a:Landroid/content/Context;', method)
        self.assertIn('NativeHooks;->openAppearance(Landroid/content/Context;)V', method)
        self.assertEqual(b.count('.method public final openAppearance()V'), 1)

    def test_second_run_is_refused_and_changes_nothing(self):
        d = tree()
        hooks.main(d)
        before = read(d)
        with self.assertRaises(SystemExit):
            hooks.main(d)
        self.assertEqual(read(d), before)

    def test_tree_from_the_earlier_script_is_upgraded_with_only_the_new_method(self):
        d = tree()
        hooks.main(d)
        b, m = read(d)
        old = b[:b.index('\n.method public final openAppearance()V')].rstrip() + '\n'   # what the earlier script produced
        (d / 'smali/com/melodix/music/AndBridge.smali').write_text(old, encoding='utf-8')
        hooks.main(d)
        b2, m2 = read(d)
        self.assertEqual(b2.count('NativeHooks;->init('), 1)           # existing hooks are not duplicated
        self.assertEqual(b2.count('.method public final openAppearance()V'), 1)
        self.assertEqual(m2, m)

    def test_open_settings_page_is_a_javascript_interface_calling_the_module(self):
        d = tree()
        hooks.main(d)
        b, _ = read(d)
        method = b[b.index('.method public final openSettingsPage(Ljava/lang/String;)V'):]
        method = method[:method.index('.end method')]
        self.assertIn('Landroid/webkit/JavascriptInterface;', method)   # callable from the page
        self.assertIn('NativeHooks;->openSettingsPage(Landroid/content/Context;Ljava/lang/String;)V', method)
        self.assertIn('{v0, p1}', method)                               # the page name is passed through
        self.assertEqual(b.count('.method public final openSettingsPage(Ljava/lang/String;)V'), 1)

    def test_settings_pages_returns_the_native_list_to_the_page(self):
        d = tree()
        hooks.main(d)
        b, _ = read(d)
        method = b[b.index('.method public final settingsPages()Ljava/lang/String;'):]
        method = method[:method.index('.end method')]
        self.assertIn('Landroid/webkit/JavascriptInterface;', method)
        self.assertIn('NativeHooks;->settingsPages()Ljava/lang/String;', method)
        self.assertIn('return-object v0', method)
        self.assertEqual(b.count('.method public final settingsPages()Ljava/lang/String;'), 1)

    def test_tree_with_the_hub_but_without_the_category_entry_point_is_upgraded_once(self):
        d = tree()
        hooks.main(d)
        b, m = read(d)
        old = b[:b.index('\n.method public final openSettingsPage(Ljava/lang/String;)V')].rstrip() + '\n'
        (d / 'smali/com/melodix/music/AndBridge.smali').write_text(old, encoding='utf-8')
        hooks.main(d)
        b2, m2 = read(d)
        self.assertEqual(b2.count('.method public final openSettingsPage(Ljava/lang/String;)V'), 1)
        self.assertEqual(b2.count('.method public final settingsPages()Ljava/lang/String;'), 1)
        self.assertEqual(b2.count('NativeHooks;->init('), 1)                    # nothing else is duplicated
        self.assertEqual(b2.count('.method public final openSettingsHub()V'), 1)
        self.assertEqual(m2, m)
        before = read(d)
        with self.assertRaises(SystemExit):                                       # a second run is refused
            hooks.main(d)
        self.assertEqual(read(d), before)

    def test_missing_field_anchor_writes_nothing(self):
        d = tree(bridge=BRIDGE.replace('.field public final a:Landroid/content/Context;\n', ''))
        before = read(d)
        with self.assertRaises(SystemExit):
            hooks.main(d)
        self.assertEqual(read(d), before)

    def test_manifest_hook_without_smali_hook_is_refused(self):
        d = tree(manifest='<manifest><application><activity android:name="com.melodix.settings.ui.AppearanceActivity"/></application></manifest>')
        before = read(d)
        with self.assertRaises(SystemExit):
            hooks.main(d)
        self.assertEqual(read(d), before)


if __name__ == '__main__':
    unittest.main(verbosity=2)
