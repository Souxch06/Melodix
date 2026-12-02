#!/usr/bin/env python3
"""Tests for apply_player_seek_fix.py on a synthetic player layout, and on the decoded chain tree when MELODIX_PREVIEW_ROOT is set."""
import importlib.util
import os
import pathlib
import tempfile
import unittest

HERE = pathlib.Path(__file__).resolve().parent
spec = importlib.util.spec_from_file_location('seek_fix', HERE.parent / 'docs/audits/2026-11-04-preview-historique-glass/native-candidat/apply_player_seek_fix.py')
fix = importlib.util.module_from_spec(spec)
spec.loader.exec_module(fix)

LAYOUT = (
    '<LinearLayout>\n'
    '            <SeekBar\n'
    '                android:id="@id/nativePlayerProgress"\n'
    '                style="?android:attr/seekBarStyle"\n'
    '                android:layout_width="fill_parent" android:layout_marginLeft="-12.0dip" android:layout_marginRight="-12.0dip"\n'
    '                android:layout_height="32.0dip"\n'
    '                android:maxHeight="5.0dip"\n'
    '                android:thumbTint="#ffffffff" />\n'
    '            <SeekBar\n'
    '                android:id="@id/nativeMiniProgress"\n'
    '                android:layout_width="fill_parent" android:layout_marginLeft="-12.0dip"\n'
    '                android:layout_height="32.0dip" />\n'
    '</LinearLayout>\n'
)


class SeekFix(unittest.TestCase):
    def test_only_the_player_bar_changes(self):
        out = fix.patch(LAYOUT)
        self.assertIn('android:background="@null"', out)
        self.assertIn('android:paddingLeft="9.0dip"', out)
        self.assertIn('android:layout_height="48.0dip"', out)
        self.assertNotIn('-12.0dip" android:layout_marginRight="-12.0dip"\n                android:layout_height="32.0dip"\n                android:maxHeight', out)
        # the mini-player progress bar and everything outside the player block are untouched
        mini = LAYOUT[LAYOUT.index('            <SeekBar\n                android:id="@id/nativeMiniProgress"'):]
        self.assertTrue(out.endswith(mini))
        self.assertEqual(LAYOUT[:LAYOUT.index('            <SeekBar\n                android:id="@id/nativePlayerProgress"')],
                         out[:out.index('            <SeekBar\n                android:id="@id/nativePlayerProgress"')])

    def test_second_application_is_refused(self):
        with self.assertRaises(ValueError):
            fix.patch(fix.patch(LAYOUT))

    def test_a_different_geometry_is_refused(self):
        with self.assertRaises(ValueError):
            fix.patch(LAYOUT.replace('-12.0dip', '-8.0dip', 1))

    def test_a_missing_block_is_refused(self):
        with self.assertRaises(ValueError):
            fix.patch(LAYOUT.replace('nativePlayerProgress', 'other'))

    def test_all_four_layouts_are_written_together_or_not_at_all(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = pathlib.Path(tmp)
            for rel in fix.LAYOUTS[:3]:
                (root / rel).parent.mkdir(parents=True, exist_ok=True)
                (root / rel).write_text(LAYOUT, encoding='utf-8')
            with self.assertRaises(ValueError):
                fix.main(root)   # the fourth layout is missing: nothing is written
            for rel in fix.LAYOUTS[:3]:
                self.assertEqual(LAYOUT, (root / rel).read_text(encoding='utf-8'))


class ChainTree(unittest.TestCase):
    def test_the_built_tree_has_the_fix_in_every_player_layout(self):
        root = os.environ.get('MELODIX_PREVIEW_ROOT')
        if not root:
            self.skipTest('MELODIX_PREVIEW_ROOT not set: the decoded tree is needed for this check')
        for rel in fix.LAYOUTS:
            text = (pathlib.Path(root) / rel).read_text(encoding='utf-8')
            start = text.index(fix.START)
            self.assertIn('android:background="@null"', text[start:text.index(fix.END, start)], rel)
            self.assertNotIn('android:layout_marginLeft="-12.0dip" android:layout_marginRight="-12.0dip"\n                android:layout_height="48.0dip"', text, rel)


if __name__ == '__main__':
    unittest.main(verbosity=2)
