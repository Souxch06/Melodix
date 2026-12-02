#!/usr/bin/env python3
"""Tests of apply_startup_trace.py.

Three layers:
  1. fixtures (always run): the patch functions on small smali texts: where a marker goes, what is refused, what is idempotent;
  2. the real inverted NativeCrashGuard is NOT in the repo (the repo holds the fixed one), so the refusal on the fixed one
     (a real file) is tested here, and the real inverted one is exercised when MELODIX_BASE_ROOT points to a tree that has it
     (a copy of the build tree before the patch);
  3. MELODIX_PREVIEW_ROOT, the build tree after the patch (the workflow sets it): every delegation, every marker, their order
     and their link to a method that exists in StartupTrace.java.
"""
import importlib.util
import os
import pathlib
import re
import shutil
import tempfile
import unittest

HERE = pathlib.Path(__file__).resolve().parent
ROOT = HERE.parent
spec = importlib.util.spec_from_file_location('apply_startup_trace', HERE / 'apply_startup_trace.py')
apply = importlib.util.module_from_spec(spec)
spec.loader.exec_module(apply)

JAVA = (ROOT / 'bridge/src/com/melodix/bridge/StartupTrace.java').read_text(encoding='utf-8')
REPO_GUARD = (ROOT / 'smali/com/melodix/music/NativeCrashGuard.smali').read_text(encoding='utf-8')

METHOD = '''.method public final onCreate(Landroid/os/Bundle;)V
    .locals 4

    .line 1
    invoke-static {}, Lx;->first()V

    :try_a
    invoke-static {v0}, Lm9;->g(Landroid/content/Context;)Landroid/webkit/WebView;

    move-result-object v1

    if-eqz v1, :cond_0

    invoke-static {v0}, Lm9;->g(Landroid/content/Context;)Landroid/webkit/WebView;

    move-result-object v2

    :cond_0
    return-void
.end method
'''

HEADER = 'public final onCreate(Landroid/os/Bundle;)V'


def insert(text, where, anchor, marker='viewsReady', occurrence=1, header=HEADER):
    return apply.insert_marker(text, header, where, anchor, marker, occurrence)


class Markers(unittest.TestCase):
    ANCHOR = 'invoke-static {v0}, Lm9;->g(Landroid/content/Context;)Landroid/webkit/WebView;'
    CALL = '    invoke-static {}, Lcom/melodix/bridge/StartupTrace;->viewsReady()V'

    def test_before_puts_the_call_on_the_line_before_the_anchor_and_nowhere_else(self):
        out = insert(METHOD, 'before', self.ANCHOR)
        lines = out.split('\n')
        at = lines.index(self.CALL)
        self.assertEqual(self.ANCHOR, lines[at + 2].strip())
        self.assertEqual(1, out.count(self.CALL.strip()))
        self.assertEqual(METHOD.count(self.ANCHOR), out.count(self.ANCHOR))

    def test_only_the_requested_occurrence_of_a_repeated_anchor_is_used(self):
        first = insert(METHOD, 'before', self.ANCHOR, occurrence=1).split('\n')
        second = insert(METHOD, 'before', self.ANCHOR, occurrence=2).split('\n')
        self.assertLess(first.index(self.CALL), second.index(self.CALL))
        anchors = [i for i, l in enumerate(second) if l.strip() == self.ANCHOR]
        self.assertEqual(anchors[1] - 2, second.index(self.CALL))

    def test_after_the_move_result_never_between_a_call_and_its_result(self):
        out = insert(METHOD, 'after-result', self.ANCHOR, marker='webViewCreated').split('\n')
        call = '    invoke-static {}, Lcom/melodix/bridge/StartupTrace;->webViewCreated()V'
        i = out.index(call)
        previous = [l.strip() for l in out[:i] if l.strip()][-1]
        self.assertTrue(previous.startswith('move-result-object'), previous)

    def test_after_locals_goes_before_the_first_instruction(self):
        out = insert(METHOD, 'after', apply.LOCALS, marker='activityCreateStart').split('\n')
        i = out.index('    invoke-static {}, Lcom/melodix/bridge/StartupTrace;->activityCreateStart()V')
        self.assertEqual('.locals 4', out[i - 2].strip())
        self.assertIn('.line 1', [l.strip() for l in out[i + 1:i + 4]])

    def test_a_marker_never_needs_a_register(self):
        out = insert(METHOD, 'before', self.ANCHOR)
        added = [l for l in out.split('\n') if 'StartupTrace' in l]
        self.assertEqual(1, len(added))
        self.assertRegex(added[0].strip(), r'^invoke-static \{\}, Lcom/melodix/bridge/StartupTrace;->\w+\(\)V$')
        self.assertEqual(METHOD.count('.locals'), out.count('.locals'))

    def test_an_anchor_that_is_missing_is_refused(self):
        with self.assertRaises(ValueError):
            insert(METHOD, 'before', 'invoke-static {v9}, Lnot/there;->x()V')

    def test_a_label_anchor_found_twice_is_refused(self):
        doubled = METHOD.replace('    :cond_0\n', '    :try_a\n    :cond_0\n')
        with self.assertRaises(ValueError):
            insert(doubled, 'before', ':try_a')

    def test_the_same_marker_twice_in_a_method_is_refused(self):
        once = insert(METHOD, 'before', self.ANCHOR)
        with self.assertRaises(ValueError) as caught:
            insert(once, 'before', self.ANCHOR)
        self.assertIn('already present', str(caught.exception))

    def test_a_missing_method_is_refused(self):
        with self.assertRaises(ValueError):
            insert(METHOD, 'before', self.ANCHOR, header='public final nothing()V')

    def test_after_result_refuses_when_something_else_follows_the_call(self):
        broken = METHOD.replace('    move-result-object v1\n', '    const/4 v3, 0x0\n    move-result-object v1\n', 1)
        with self.assertRaises(ValueError):
            insert(broken, 'after-result', self.ANCHOR)


class Guard(unittest.TestCase):
    def test_the_fixed_guard_of_the_repo_is_refused_not_overwritten(self):
        with self.assertRaises(ValueError) as caught:
            apply.patch_guard(REPO_GUARD)
        self.assertIn('not the known inverted body', str(caught.exception))

    def test_every_delegation_targets_a_public_method_of_the_java_class_with_that_signature(self):
        params = {'(Landroid/content/Context;)V': 'Context', '(Ljava/lang/String;)V': 'String', '(Ljava/lang/Throwable;)V': 'Throwable',
                  '(Ljava/lang/Throwable;)Ljava/lang/String;': 'Throwable', '(Landroid/app/Activity;)Z': 'Activity',
                  '(Landroid/app/Activity;)V': 'Activity'}
        for header, (_known, body) in apply.GUARD_METHODS.items():
            name = header.split('(')[0]
            target = re.search(r'->(%s\([^)]*\)\S+)' % name, body).group(1)
            self.assertEqual(header, target)
            pattern = r'public static \w+ %s\((?:final )?%s \w+\)' % (name, params[header[len(name):]])
            self.assertTrue(re.search(pattern, JAVA), 'StartupTrace.java has no public static method matching %s' % pattern)

    def test_a_guard_method_already_delegating_is_refused(self):
        header = 'install(Landroid/content/Context;)V'
        text = '.method public static %s\n%s.end method\n' % (header, apply.GUARD_METHODS[header][1])
        with self.assertRaises(ValueError) as caught:
            apply.patch_guard(text)
        self.assertIn('already delegates', str(caught.exception))

    def test_a_method_with_a_different_body_is_refused(self):
        body = '    .locals 1\n\n    const/4 v0, 0x1\n\n    return-void\n'
        text = ''.join('.method public static %s\n%s.end method\n\n' % (h, body) for h in apply.GUARD_METHODS)
        with self.assertRaises(ValueError) as caught:
            apply.patch_guard(text)
        self.assertIn('not the known inverted body', str(caught.exception))

    def test_with_the_known_bodies_every_method_is_replaced_and_nothing_else_is_touched(self):
        saved = dict(apply.GUARD_METHODS)
        try:
            text = '.class public Lx;\n.super Ljava/lang/Object;\n\n'
            for i, (header, (_known, repl)) in enumerate(saved.items()):
                body = '    .locals 1\n\n    if-nez p0, :done\n\n    const/4 v0, 0x%x\n\n    :done\n    return-void\n' % i
                apply.GUARD_METHODS[header] = (apply.fingerprint(body), repl)
                text += '.method public static %s\n%s.end method\n\n' % (header, body)
            text += '.method public static keep()V\n    .locals 0\n\n    return-void\n.end method\n'
            out = apply.patch_guard(text)
        finally:
            apply.GUARD_METHODS.clear()
            apply.GUARD_METHODS.update(saved)
        self.assertEqual(len(saved), out.count('Lcom/melodix/bridge/StartupTrace;->'))
        self.assertNotIn('if-nez p0, :done', out)
        self.assertTrue(out.endswith('.method public static keep()V\n    .locals 0\n\n    return-void\n.end method\n'))

    def test_the_real_inverted_guard_is_patched_when_the_build_tree_is_available(self):
        base = os.environ.get('MELODIX_BASE_ROOT')
        if not base:
            self.skipTest('MELODIX_BASE_ROOT not set (a build tree before the patch)')
        text = (pathlib.Path(base) / apply.GUARD).read_text(encoding='utf-8')
        out = apply.patch_guard(text)
        self.assertEqual(len(apply.GUARD_METHODS), out.count('Lcom/melodix/bridge/StartupTrace;->'))
        with self.assertRaises(ValueError):
            apply.patch_guard(out)


class Manifest(unittest.TestCase):
    MANIFEST = '<manifest xmlns:android="x" package="com.example.app">\n    <application android:name="a.B">\n    </application>\n</manifest>\n'

    def test_the_provider_is_first_in_line_private_and_uses_the_manifest_package(self):
        out = apply.patch_manifest(self.MANIFEST)
        self.assertIn('android:authorities="com.example.app.startuptrace"', out)
        self.assertIn('android:exported="false"', out)
        self.assertIn('android:initOrder="2147483647"', out)
        self.assertIn('android:name="com.melodix.bridge.StartupTraceProvider"', out)

    def test_a_second_declaration_is_refused(self):
        with self.assertRaises(ValueError):
            apply.patch_manifest(apply.patch_manifest(self.MANIFEST))

    def test_a_manifest_without_package_or_application_is_refused(self):
        with self.assertRaises(ValueError):
            apply.patch_manifest('<manifest>\n<application></application></manifest>')
        with self.assertRaises(ValueError):
            apply.patch_manifest('<manifest package="a.b"></manifest>')


def copy_inputs(base, work):
    for rel in {apply.GUARD, apply.MANIFEST} | {m[0] for m in apply.MARKERS}:
        (work / rel).parent.mkdir(parents=True, exist_ok=True)
        shutil.copy2(pathlib.Path(base) / rel, work / rel)


def snapshot(work):
    return {p: p.read_bytes() for p in work.rglob('*') if p.is_file()}


class Whole(unittest.TestCase):
    def setUp(self):
        self.base = os.environ.get('MELODIX_BASE_ROOT')
        if not self.base:
            self.skipTest('MELODIX_BASE_ROOT not set (a build tree before the patch)')

    def test_nothing_is_written_when_one_anchor_is_wrong(self):
        with tempfile.TemporaryDirectory() as tmp:
            work = pathlib.Path(tmp)
            copy_inputs(self.base, work)
            damaged = work / 'smali/c91.smali'
            damaged.write_text(damaged.read_text(encoding='utf-8').replace('"native_ui_shell.js"', '"other.js"'), encoding='utf-8')
            before = snapshot(work)
            with self.assertRaises(ValueError):
                apply.main(work)
            self.assertEqual(before, snapshot(work))

    def test_applied_on_the_real_tree_then_refused_a_second_time(self):
        with tempfile.TemporaryDirectory() as tmp:
            work = pathlib.Path(tmp)
            copy_inputs(self.base, work)
            apply.main(work)
            after = snapshot(work)
            with self.assertRaises(ValueError):
                apply.main(work)
            self.assertEqual(after, snapshot(work))


class BuiltTree(unittest.TestCase):
    """The tree after the patch (MELODIX_PREVIEW_ROOT): what ends up in the APK."""

    @classmethod
    def setUpClass(cls):
        root = os.environ.get('MELODIX_PREVIEW_ROOT')
        guard = pathlib.Path(root or '.') / apply.GUARD
        if not root or not guard.is_file() or 'StartupTrace' not in guard.read_text(encoding='utf-8'):
            raise unittest.SkipTest('MELODIX_PREVIEW_ROOT is not a patched build tree')
        cls.root = pathlib.Path(root)

    def read(self, rel):
        return (self.root / rel).read_text(encoding='utf-8')

    def test_the_guard_delegates_all_seven_methods(self):
        text = self.read(apply.GUARD)
        self.assertEqual(len(apply.GUARD_METHODS), text.count('invoke-static {p0}, Lcom/melodix/bridge/StartupTrace;->'))
        for header in apply.GUARD_METHODS:
            start, end = apply.method_span(text, 'public static ' + header)
            self.assertIn('StartupTrace', text[start:end], header)

    def test_every_marker_is_present_once_in_its_method_and_names_a_real_java_method(self):
        for rel, header, _where, _anchor, marker, _occ in apply.MARKERS:
            text = self.read(rel)
            start, end = apply.method_span(text, header)
            call = 'invoke-static {}, Lcom/melodix/bridge/StartupTrace;->%s()V' % marker
            self.assertEqual(1, text[start:end].count(call), '%s in %s' % (marker, header))
            self.assertTrue(re.search(r'public static void %s\(\)' % marker, JAVA), 'StartupTrace.java has no method %s()' % marker)

    def test_the_markers_follow_the_real_execution_order(self):
        def order(rel, header, names):
            text = self.read(rel)
            start, end = apply.method_span(text, header)
            body = text[start:end]
            positions = [body.index('StartupTrace;->%s()V' % n) for n in names]
            self.assertEqual(sorted(positions), positions, names)
        order('smali/com/melodix/music/AppSingleton.smali', 'public final onCreate()V',
              ['andBridgeInit', 'firebaseInit', 'cookieManagerInit'])
        order('smali/com/melodix/music/MainActivity.smali', 'public final onCreate(Landroid/os/Bundle;)V',
              ['activityCreateStart', 'activityCreated', 'contentViewStart', 'layoutReady', 'viewsReady', 'webViewCreated'])
        order('smali/c91.smali', 'public final onPageFinished(Landroid/webkit/WebView;Ljava/lang/String;)V', ['pageFinished', 'shellInject'])

    def test_the_markers_sit_next_to_the_calls_they_describe(self):
        main = self.read('smali/com/melodix/music/MainActivity.smali')
        start, end = apply.method_span(main, HEADER)
        lines = [l.strip() for l in main[start:end].split('\n') if l.strip()]

        def at(marker):
            return lines.index('invoke-static {}, Lcom/melodix/bridge/StartupTrace;->%s()V' % marker)

        self.assertEqual('.line 1', lines[at('activityCreateStart') + 1])
        self.assertTrue(lines[at('activityCreated') - 1].endswith('->activityCreated()V'))
        self.assertTrue(lines[at('layoutReady') - 1].endswith('->layoutReady()V'))
        self.assertEqual(':native_content_try_start', lines[at('contentViewStart') + 1])
        self.assertTrue(lines[at('viewsReady') + 1].endswith('Lm9;->g(Landroid/content/Context;)Landroid/webkit/WebView;'))
        self.assertTrue(lines[at('webViewCreated') - 1].startswith('move-result-object'))

    def test_the_stage_calls_the_app_already_makes_are_untouched(self):
        main = self.read('smali/com/melodix/music/MainActivity.smali')
        for name in ('activity-create', 'signature-ok', 'content-view', 'ready'):
            self.assertIn('const-string v1, "%s"' % name if name != 'ready' else '"ready"', main)
        self.assertEqual(9, sum(t.count('NativeCrashGuard;->stage(') for t in (
            self.read('smali/com/melodix/music/MainActivity.smali'), self.read('smali/com/melodix/music/AppSingleton.smali'),
            self.read('smali/com/melodix/music/NativeHomeFeed.smali'))))

    def test_the_manifest_declares_the_early_provider_exactly_once(self):
        manifest = self.read(apply.MANIFEST)
        self.assertEqual(1, manifest.count(apply.PROVIDER_CLASS))
        self.assertRegex(manifest, r'<provider [^>]*android:initOrder="2147483647"')

    def test_the_provider_class_and_the_module_class_are_required_by_the_dex_check(self):
        check = (ROOT / 'scripts/check_modules_dex.py').read_text(encoding='utf-8')
        self.assertIn("b'Lcom/melodix/bridge/StartupTrace;'", check)
        self.assertIn("b'Lcom/melodix/bridge/StartupTraceProvider;'", check)


if __name__ == '__main__':
    unittest.main()
