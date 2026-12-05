#!/usr/bin/env python3
"""Synthetic Smali tests for the web settings bridge (auto stop re-arm, haptic tick). Not an Android test:
statics, Handlers and Android views are explicit mocks driven by a small fail-closed interpreter.
With MELODIX_PREVIEW_ROOT (a decoded app tree), the app's own m9.m(IZ)V is run by the same interpreter and
compared with the bridge on every timer state."""
import importlib.util
import itertools
import json
import os
import re
import tempfile
import unittest
from pathlib import Path

here = Path(__file__).resolve().parent
spec = importlib.util.spec_from_file_location('patch', here/'apply_preview_library_followup.py')
patch = importlib.util.module_from_spec(spec); spec.loader.exec_module(patch)
MINUTE = 60000


def method(src, name):
    sig = re.escape(name) if '(' in name else re.escape(name) + r'\('
    m = re.search(r'^\.method [^\n]* ' + sig + r'[^\n]*\n([\s\S]*?)^\.end method', src, re.M)
    if not m: raise AssertionError('missing ' + name)
    return m.group(1)


class Handler:
    def __init__(self): self.posted = []
    def remove(self, r): self.posted = [p for p in self.posted if p[0] is not r]
    def post(self, r, delay): self.posted.append((r, delay))


class Prefs:
    def __init__(self, log): self.log = log
    def putString(self, k, v): self.log.append(('put', k, v)); return self
    def apply(self): self.log.append(('apply',))


def field(ref):
    cls, name = ref.split('->')[0].rsplit('/', 1)[-1].rstrip(';'), ref.split('->')[1].split(':')[0]
    return cls + '.' + name


def run(body, app, args):
    """Run one method body. app holds statics as 'Class.field'; app['log'] records side effects in order."""
    lines = []; labels = {}
    for raw in body.splitlines():
        line = raw.strip()
        if not line or line.startswith('.'): continue
        if line.startswith(':'): labels[line] = len(lines); continue
        lines.append(line)
    regs = dict(args); pc = 0; result = None; log = app['log']
    for _ in range(5000):
        if pc >= len(lines): raise AssertionError('fell off the method')
        line = lines[pc]; pc += 1; op, _, rest = line.partition(' '); a = [x.strip() for x in rest.split(',')]
        if op in ('const/4', 'const/16', 'const', 'const-wide/32'): regs[a[0]] = int(a[1], 0)
        elif op == 'const-string': regs[a[0]] = json.loads(rest.split(',', 1)[1].strip())
        elif op in ('move-result', 'move-result-object'): regs[a[0]] = result
        elif op in ('move', 'move-object'): regs[a[0]] = regs[a[1]]
        elif op == 'check-cast': pass
        elif op == 'and-int/lit8': regs[a[0]] = regs[a[1]] & int(a[2], 0)
        elif op in ('mul-int/2addr', 'mul-long/2addr'): regs[a[0]] = regs[a[0]] * regs[a[1]]
        elif op == 'int-to-long': regs[a[0]] = regs[a[1]]
        elif op == 'goto': pc = labels[a[0]]
        elif op in ('if-eqz', 'if-nez', 'if-lez', 'if-gtz'):
            v = regs[a[0]]
            if (not v) if op == 'if-eqz' else bool(v) if op == 'if-nez' else v <= 0 if op == 'if-lez' else v > 0: pc = labels[a[1]]
        elif op in ('sget', 'sget-boolean', 'sget-object'): regs[a[0]] = app[field(a[1])]
        elif op in ('sput', 'sput-boolean'): app[field(a[1])] = regs[a[0]]
        elif op == 'sput-object': app[field(a[1])] = regs[a[0]] if regs[a[0]] != 0 else None  # const 0 is null
        elif op == 'iput-object': regs[a[1]][a[2].split('->')[1].split(':')[0]] = regs[a[0]]
        elif op == 'iget-object': regs[a[0]] = regs[a[1]][a[2].split('->')[1].split(':')[0]]
        elif op == 'new-instance': regs[a[0]] = {'class': a[1]}
        elif op == 'return-void': return
        elif op.startswith('invoke-'):
            m = re.match(r'\{([^}]*)\},\s*(\S+)', rest); v = [regs.get(x.strip()) for x in m.group(1).split(',') if x.strip()]; t = m.group(2)
            if t == 'Ljava/lang/String;->equals(Ljava/lang/Object;)Z': result = v[0] == v[1]
            elif t == 'Ljava/lang/Integer;->parseInt(Ljava/lang/String;)I': result = int(v[0])
            elif t == 'Lm9;->f()Landroid/content/SharedPreferences$Editor;': result = Prefs(log)
            elif t.startswith('Landroid/content/SharedPreferences$Editor;->putString'): result = v[0].putString(v[1], v[2])
            elif t == 'Landroid/content/SharedPreferences$Editor;->apply()V': v[0].apply()
            elif t == 'Lx3;-><init>(I)V': v[0]['kind'] = v[1]
            elif t == 'Ljava/lang/Object;->getClass()Ljava/lang/Class;': result = None
            elif t == 'Landroid/os/Handler;->removeCallbacks(Ljava/lang/Runnable;)V': v[0].remove(v[1])
            elif t == 'Landroid/os/Handler;->postDelayed(Ljava/lang/Runnable;J)Z': v[0].post(v[1], v[2]); result = True
            elif t == 'Lm9;->m(IZ)V': raise AssertionError('the bridge must not call m9.m (it touches the AutoSleep timer)')
            elif t == 'Ljava/lang/ref/Reference;->get()Ljava/lang/Object;': result = v[0]['ref']
            elif t == 'Lcom/melodix/music/MdxHaptic;-><init>(Landroid/app/Activity;)V':
                run(method(patch.MDX_HAPTIC_CLASS, '<init>'), app, {'p0': v[0], 'p1': v[1]})
            elif t == 'Ljava/lang/Object;-><init>()V': pass
            elif t == 'Landroid/app/Activity;->runOnUiThread(Ljava/lang/Runnable;)V': log.append(('ui', v[1]))
            elif t == 'Landroid/app/Activity;->getWindow()Landroid/view/Window;': result = v[0]['window']
            elif t == 'Landroid/view/Window;->getDecorView()Landroid/view/View;': result = v[0]['decor']
            elif t == 'Landroid/view/View;->performHapticFeedback(I)Z': log.append(('haptic', v[0]['name'], v[1])); result = True
            else: raise AssertionError('unmocked call ' + t)
        else: raise AssertionError('unsupported ' + line)
    raise AssertionError('step limit')


def state(P=0, k=0, j=0, running=True, playing=False, shut_armed=None, sleep_armed=None):
    """App timer state. shut_armed / sleep_armed: minutes the armed AutoShut (q) / AutoSleep (r) runnable was posted for."""
    o, p = Handler(), Handler(); app = {'log': [], 'AppSingleton.P': P, 'AppSingleton.k': k, 'AppSingleton.j': j,
        'AppSingleton.y': 'disabled', 'AppSingleton.o': o, 'AppSingleton.p': p, 'AppSingleton.q': None,
        'AppSingleton.r': None, 'WebService.r': running, 'WebService.s': playing}
    if shut_armed: app['AppSingleton.q'] = {'kind': 4}; o.post(app['AppSingleton.q'], shut_armed * MINUTE)
    if sleep_armed: app['AppSingleton.r'] = {'kind': 5}; p.post(app['AppSingleton.r'], sleep_armed * MINUTE)
    return app


def timers(app):
    """What the user would get: the pending AutoShut delay (minutes, or None) and the AutoSleep runnable/delay."""
    o, p, q, r = app['AppSingleton.o'], app['AppSingleton.p'], app['AppSingleton.q'], app['AppSingleton.r']
    shut = [d // MINUTE for x, d in o.posted]
    assert (q is None) == (not shut) and all(x is q and x['kind'] == 4 for x, _ in o.posted), 'q and Handler o disagree'
    return {'shut': shut[0] if shut else None, 'sleep_runnable': r, 'sleep': [(id(x), d) for x, d in p.posted],
            'k': app['AppSingleton.k'], 'j': app['AppSingleton.j']}


CHOICE = method(patch.mdx_choice_method(), 'mdxSetChoice')


def choose(app, key, value):
    run(CHOICE, app, {'p0': {}, 'p1': key, 'p2': value}); return app


class AutoShutTakesEffectNow(unittest.TestCase):
    def test_new_duration_replaces_the_armed_timer(self):
        app = choose(state(P=10, shut_armed=10), 'AutoShut', '30')
        self.assertEqual(app['AppSingleton.P'], 30)
        self.assertEqual(app['log'], [('put', 'AutoShut', '30'), ('apply',)])
        self.assertEqual(timers(app)['shut'], 30)

    def test_disabled_with_k_0_leaves_no_auto_stop(self):
        for armed in (45, None):
            app = choose(state(P=45, k=0, shut_armed=armed), 'AutoShut', '0')
            self.assertEqual((app['AppSingleton.P'], timers(app)['shut']), (0, None), armed)

    def test_disabled_with_k_5_keeps_the_stop_that_follows_an_ended_sleep_timer(self):
        # x3(5) sets AppSingleton.k = 5 when AutoSleep ends with AutoShut off: that 5 min stop is the sleep timer's.
        for before in (0, 30):
            app = choose(state(P=before, k=5, shut_armed=5 if before == 0 else 30), 'AutoShut', '0')
            self.assertEqual((timers(app)['shut'], app['AppSingleton.k']), (5, 5), before)

    def test_a_configured_duration_wins_over_k(self):
        for k in (0, 5):
            self.assertEqual(timers(choose(state(P=0, k=k, shut_armed=k or None), 'AutoShut', '45'))['shut'], 45, k)

    def test_nothing_armed_while_playing_or_with_the_service_stopped(self):
        for kw in ({'playing': True}, {'running': False}):
            app = choose(state(P=10, shut_armed=10, **kw), 'AutoShut', '20')
            self.assertEqual((app['AppSingleton.P'], timers(app)['shut']), (20, None), kw)

    def test_from_disabled_a_duration_arms_a_timer(self):
        self.assertEqual(timers(choose(state(P=0), 'AutoShut', '180'))['shut'], 180)

    def test_the_autosleep_timer_is_never_touched(self):
        for playing, k, value in itertools.product((False, True), (0, 5), ('0', '20')):
            before = state(P=10, k=k, j=30, playing=playing, shut_armed=None if playing else 10, sleep_armed=12)
            sleep = timers(before)
            after = timers(choose(before, 'AutoShut', value))
            self.assertEqual((after['sleep_runnable'], after['sleep'], after['j'], after['k']),
                             (sleep['sleep_runnable'], sleep['sleep'], 30, k), (playing, k, value))

    def test_unknown_duration_changes_nothing(self):
        app = choose(state(P=15, shut_armed=15), 'AutoShut', '7')
        self.assertEqual((app['AppSingleton.P'], app['log'], timers(app)['shut']), (15, [], 15))

    def test_autoplay_mode_does_not_touch_the_timer(self):
        app = choose(state(P=15, shut_armed=15), 'APlayMode', 'permanent')
        self.assertEqual((app['AppSingleton.y'], timers(app)['shut']), ('permanent', 15))


ROOT = os.environ.get('MELODIX_PREVIEW_ROOT')


@unittest.skipUnless(ROOT, 'MELODIX_PREVIEW_ROOT not set: the app\'s own m9.m is not available')
class SameAsTheAppsOwnTimerCode(unittest.TestCase):
    """The app's m9.m(1, false), as SettingsActivity calls it after an AutoShut change, run on the same states."""
    M9 = method((Path(ROOT)/'smali/m9.smali').read_text(encoding='utf8'), 'm(IZ)V') if ROOT else ''

    def app_m9(self, app):
        run(self.M9, app, {'p0': 1, 'p1': 0}); return app

    def grid(self):
        for P, k, running, playing, armed in itertools.product((0, 5, 30), (0, 5), (True, False), (False, True), (None, 10)):
            yield dict(P=P, k=k, running=running, playing=playing, shut_armed=armed)

    def test_bridge_gives_the_same_auto_stop_as_the_app_on_every_state(self):
        for kw in self.grid():
            native, bridge = state(**kw), state(**kw)
            self.app_m9(native)
            choose(bridge, 'AutoShut', str(kw['P']))
            self.assertEqual(timers(bridge)['shut'], timers(native)['shut'], kw)

    def test_disabled_stays_disabled_through_the_apps_own_pause_calls(self):
        # spotify_bridge.js manageAll(false) -> manageTShut / manageTSleep -> m9.m(2, false), run on a paused app.
        for k, expected in ((0, None), (5, 5)):
            app = choose(state(P=30, k=k, shut_armed=30), 'AutoShut', '0')
            for _ in range(3): run(self.M9, app, {'p0': 2, 'p1': 0})
            self.assertEqual(timers(app)['shut'], expected, k)
        # Playback resumes (m9.m(2, true)): k goes back to 0 and the next pause arms nothing.
        app = choose(state(P=0, k=5, shut_armed=5), 'AutoShut', '0')
        app['WebService.s'] = True; run(self.M9, app, {'p0': 2, 'p1': 1})
        app['WebService.s'] = False; run(self.M9, app, {'p0': 2, 'p1': 0})
        self.assertEqual((app['AppSingleton.k'], timers(app)['shut']), (0, None))

    def test_the_apps_call_would_restart_a_running_sleep_timer_while_playing(self):
        native = self.app_m9(state(P=10, j=30, playing=True, sleep_armed=12))
        self.assertIsNot(timers(native)['sleep_runnable'], None)
        self.assertEqual([d for _, d in timers(native)['sleep']], [30 * MINUTE], 'restarted at full length')
        bridge = choose(state(P=10, j=30, playing=True, sleep_armed=12), 'AutoShut', '10')
        self.assertEqual([d for _, d in timers(bridge)['sleep']], [12 * MINUTE], 'bridge leaves it running')


class Haptic(unittest.TestCase):
    BODY = method(patch.MDX_HAPTIC_METHOD, 'mdxHaptic')

    def test_tick_runs_on_the_ui_thread_on_the_decor_view(self):
        activity = {'window': {'decor': {'name': 'decor'}}}
        app = {'AppSingleton.t': {'ref': activity}, 'log': []}
        run(self.BODY, app, {'p0': {}})
        (kind, runnable), = app['log']
        self.assertEqual(kind, 'ui')
        self.assertIs(runnable['a'], activity)
        run(method(patch.MDX_HAPTIC_CLASS, 'run'), app, {'p0': runnable})
        self.assertEqual(app['log'][-1], ('haptic', 'decor', 3))  # HapticFeedbackConstants.KEYBOARD_TAP

    def test_no_activity_no_call(self):
        for t in (None, {'ref': None}):
            app = {'AppSingleton.t': t, 'log': []}
            run(self.BODY, app, {'p0': {}})
            self.assertEqual(app['log'], [])

    def test_activity_without_window_does_nothing(self):
        app = {'log': []}
        run(method(patch.MDX_HAPTIC_CLASS, 'run'), app, {'p0': {'a': {'window': None}}})
        self.assertEqual(app['log'], [])

    def test_javascript_interface(self):
        self.assertIn('.annotation runtime Landroid/webkit/JavascriptInterface;', patch.MDX_HAPTIC_METHOD)


class FailClosed(unittest.TestCase):
    def test_patch_refuses_a_tree_whose_auto_stop_arming_differs(self):
        with tempfile.TemporaryDirectory() as d:
            root = Path(d); music = root/'smali/com/melodix/music'; music.mkdir(parents=True)
            single = ''.join('.field public static %s:Z\n    const-string v3, "%s"\n' % (f, k) for k, f in patch.MDX_PREFS)
            single += ('.field public static y:Ljava/lang/String;\n.field public static P:I\n'
                       'sput v0, Lcom/melodix/music/AppSingleton;->P:I\n.field public static t:Ljava/lang/ref/WeakReference;\n'
                       '.field public static q:Lx3;\n.field public static final o:Landroid/os/Handler;\n.field public static k:I = 0x0\n')
            (music/'AppSingleton.smali').write_text(single)
            (music/'MainActivity.smali').write_text('sput-object v1, Lcom/melodix/music/AppSingleton;->t:Ljava/lang/ref/WeakReference;\n')
            (music/'WebService.smali').write_text('.field public static r:Z = false\n.field public static s:Z = false\n')
            (music/'AndBridge.smali').write_text('setCanvasDisabled(Z)V\n')
            (root/'smali/m9.smali').write_text('    new-instance v0, Lx3;\n    const/4 v2, 0x5\n    invoke-direct {v0, v2}, Lx3;-><init>(I)V\n'
                                              '    sput-object v0, Lcom/melodix/music/AppSingleton;->q:Lx3;\n')
            with self.assertRaises(ValueError): patch.mdx_prefs(root)
            self.assertEqual((music/'AndBridge.smali').read_text(), 'setCanvasDisabled(Z)V\n')
            self.assertFalse((music/'MdxHaptic.smali').exists())
            (root/'smali/m9.smali').write_text('    new-instance v0, Lx3;\n\n    .line 4\n    const/4 v2, 0x4\n    invoke-direct {v0, v2}, Lx3;-><init>(I)V\n'
                                              '    sput-object v0, Lcom/melodix/music/AppSingleton;->q:Lx3;\n')
            patch.mdx_prefs(root)
            self.assertTrue((music/'MdxHaptic.smali').exists())
            self.assertIn('mdxHaptic()V', (music/'AndBridge.smali').read_text())


if __name__ == '__main__':
    unittest.main()
