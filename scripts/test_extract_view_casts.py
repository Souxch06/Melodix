#!/usr/bin/env python3
"""Tests of extract_view_casts.py on small smali fixtures, so that its rules cannot be loosened by accident.

The rules that matter: a cast is reported only when it applies to the view that findViewById returned. A cast after
findViewWithTag (another lookup, other result) must never be attributed to the id: an early version did exactly that and
reported nativePlayerPanel (a ScrollView) as cast to TextView.
"""
import importlib.util
import os
import pathlib
import tempfile
import unittest

HERE = pathlib.Path(__file__).resolve().parent
spec = importlib.util.spec_from_file_location('extract_view_casts', HERE / 'extract_view_casts.py')
extract = importlib.util.module_from_spec(spec)
spec.loader.exec_module(extract)

PUBLIC = '''<resources>
    <public type="id" name="titleView" id="0x7f090001" />
    <public type="id" name="panel" id="0x7f090002" />
    <public type="id" name="plain" id="0x7f090003" />
    <public type="id" name="other" id="0x7f090004" />
</resources>
'''

SMALI = '''.class public Lcom/melodix/music/Fixture;
.super Ljava/lang/Object;

.method direct(Landroid/app/Activity;)V
    .locals 3

    const v0, 0x7f090001

    invoke-virtual {p1, v0}, Landroid/app/Activity;->findViewById(I)Landroid/view/View;

    move-result-object v0

    if-eqz v0, :cond_0

    check-cast v0, Landroid/widget/TextView;

    :cond_0
    return-void
.end method

.method viaTag(Landroid/app/Activity;)V
    .locals 3

    const v0, 0x7f090002

    invoke-virtual {p1, v0}, Landroid/app/Activity;->findViewById(I)Landroid/view/View;

    move-result-object v0

    const-string v1, "tag"

    invoke-virtual {v0, v1}, Landroid/view/View;->findViewWithTag(Ljava/lang/Object;)Landroid/view/View;

    move-result-object v0

    check-cast v0, Landroid/widget/TextView;

    return-void
.end method

.method noCast(Landroid/app/Activity;)V
    .locals 3

    const v0, 0x7f090003

    invoke-virtual {p1, v0}, Landroid/app/Activity;->findViewById(I)Landroid/view/View;

    move-result-object v0

    invoke-virtual {v0}, Landroid/view/View;->getId()I

    return-void
.end method

.method otherRegister(Landroid/app/Activity;)V
    .locals 3

    const v0, 0x7f090004

    invoke-virtual {p1, v0}, Landroid/app/Activity;->findViewById(I)Landroid/view/View;

    move-result-object v1

    check-cast v1, Landroid/widget/ImageView;

    return-void
.end method
'''


def run_on(smali):
    with tempfile.TemporaryDirectory() as tmp:
        root = pathlib.Path(tmp)
        (root / 'res/values').mkdir(parents=True)
        (root / 'res/values/public.xml').write_text(PUBLIC, encoding='utf-8')
        (root / 'smali/com/melodix/music').mkdir(parents=True)
        (root / 'smali/com/melodix/music/Fixture.smali').write_text(smali, encoding='utf-8')
        out = root / 'casts.tsv'
        extract.main(str(root), str(out))
        return [tuple(line.split('\t')) for line in out.read_text(encoding='utf-8').splitlines()]


class ExtractViewCasts(unittest.TestCase):
    def test_a_cast_of_the_looked_up_view_is_reported(self):
        self.assertIn(('titleView', 'android.widget.TextView', 'Fixture.smali'), run_on(SMALI))

    def test_a_cast_after_another_lookup_is_not_attributed_to_the_id(self):
        names = [r[0] for r in run_on(SMALI)]
        self.assertNotIn('panel', names, 'findViewWithTag returned the cast view, not findViewById')

    def test_a_lookup_without_cast_is_not_reported(self):
        self.assertNotIn('plain', [r[0] for r in run_on(SMALI)])

    def test_the_cast_may_be_of_another_register_than_the_id_register(self):
        # the id sits in v0, the result goes to v1 and v1 is cast
        self.assertIn(('other', 'android.widget.ImageView', 'Fixture.smali'), run_on(SMALI))

    def test_exactly_the_expected_rows(self):
        self.assertEqual(
            [('other', 'android.widget.ImageView', 'Fixture.smali'), ('titleView', 'android.widget.TextView', 'Fixture.smali')],
            run_on(SMALI))

    def test_the_real_tree_gives_the_player_casts_when_available(self):
        root = os.environ.get('MELODIX_DECODED_APK')
        if not root:
            self.skipTest('MELODIX_DECODED_APK not set: the fixture tests above cover the rules')
        with tempfile.TemporaryDirectory() as tmp:
            out = pathlib.Path(tmp) / 'casts.tsv'
            self.assertGreater(extract.main(root, str(out)), 20)
            rows = out.read_text(encoding='utf-8')
            self.assertIn('nativePlayerProgress\tandroid.widget.SeekBar', rows)
            self.assertNotIn('nativePlayerPanel\tandroid.widget.TextView', rows)


if __name__ == '__main__':
    unittest.main()
