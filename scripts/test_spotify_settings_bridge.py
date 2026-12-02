#!/usr/bin/env python3
"""Tests for the Spotify settings bridge: the smali hook, and the identifiers it calls.

The identifier test needs the shell itself: set MELODIX_SHELL_JS to the built native_ui_shell.js (the chain's asset).
Without it that test is reported as skipped, never as passed.
"""
import importlib.util
import os
import pathlib
import re
import tempfile
import unittest

HERE = pathlib.Path(__file__).resolve().parent
spec = importlib.util.spec_from_file_location('bridge_hook', HERE / 'apply_spotify_settings_bridge.py')
hook = importlib.util.module_from_spec(spec)
spec.loader.exec_module(hook)
REPO = HERE.parent
BRIDGE = (REPO / 'bridge/src/com/melodix/bridge/SpotifySettingsBridge.java').read_text(encoding='utf-8')

ANDBRIDGE = ('.class public Lcom/melodix/music/AndBridge;\n'
             '.super Ljava/lang/Object;\n\n'
             '.method public final onNativeUiData(Ljava/lang/String;Ljava/lang/String;)V\n'
             '    .locals 0\n\n'
             '    invoke-direct {p0, p1, p2}, Lcom/melodix/music/AndBridge;->dispatchNativeUi(Ljava/lang/String;Ljava/lang/String;)V\n'
             '    return-void\n.end method\n')


class BridgeHook(unittest.TestCase):
    def test_forwards_before_the_original_call_once(self):
        out = hook.patch(ANDBRIDGE)
        forward = out.index('SpotifySettingsBridge;->onNativeUiData')
        original = out.index('dispatchNativeUi')
        self.assertLess(forward, original)
        self.assertEqual(1, out.count('SpotifySettingsBridge;->onNativeUiData'))
        self.assertIn('invoke-static {p1, p2}', out)

    def test_second_application_is_refused(self):
        with self.assertRaises(ValueError):
            hook.patch(hook.patch(ANDBRIDGE))

    def test_missing_anchor_is_refused(self):
        with self.assertRaises(ValueError):
            hook.patch(ANDBRIDGE.replace('dispatchNativeUi', 'otherCall'))

    def test_writes_the_file_only_when_valid(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = pathlib.Path(tmp)
            path = root / hook.ACTIVITY
            path.parent.mkdir(parents=True)
            path.write_text(ANDBRIDGE, encoding='utf-8')
            hook.main(root)
            self.assertIn('SpotifySettingsBridge', path.read_text(encoding='utf-8'))
            with self.assertRaises(ValueError):
                hook.main(root)


class BridgeIdentifiers(unittest.TestCase):
    def test_only_declared_shell_entry_points_are_called(self):
        self.assertIn('window.__sfToggleSpotifySetting', BRIDGE)
        self.assertIn('window.__sfRequestSpotifySettings', BRIDGE)
        self.assertIn('matches("[a-z_]+")', BRIDGE)

    def test_every_identifier_the_native_page_uses_exists_in_the_shell(self):
        shell = os.environ.get('MELODIX_SHELL_JS')
        if not shell:
            self.skipTest('MELODIX_SHELL_JS not set: the shell asset is needed for this check')
        text = pathlib.Path(shell).read_text(encoding='utf-8')
        page = (REPO / 'settings/src/com/melodix/settings/ui/SpotifyAccountPage.java').read_text(encoding='utf-8')
        used = sorted(set(re.findall(r'"(spotify:settings:[a-z_]+)"', page)))
        self.assertTrue(used, 'the native page uses no shell identifier')
        for uri in used:
            self.assertIn(uri, text, f'{uri} is not an identifier of the shell')


if __name__ == '__main__':
    unittest.main(verbosity=2)
