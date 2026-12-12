#!/usr/bin/env python3
"""Pin and patch non-protected native shell after the 1022134 feedback fixes."""
import re
import hashlib,sys
from pathlib import Path
HERE=Path(__file__).resolve().parent
EXPECTED='ed18ae0b137951fc9b9f1d9fbc65a3f596fad94f38d6f31c8b22c7fa74462984'
HELPER_SHA='ac415cdc606dc464be42848efb1ffac530c0df0c03daa5b3c89a655a14a0b126'
LIKED_SHA='53d90e16a08c334d4b690f7972042c9d2ba728ce4a64023451f0bae95da70bd0'
SETTINGS_SHA='49153d14e4ea154ea26419ceee65453dac5fda0d9fbeda42d332edda05ccf71b'
PAGING_SHA='9029fa4720fe70a7d2e1a0bc71a0a4fc8e87783d1e85013a90219080129069c8'
PREWARM_SHA='6b1686ea88e7782a0cec91ab20254e4f94cce7c34aeedb12c87917920eadee8e'
LIBRARY_SHA='d693444b84b73dcd77b00d37dce50e0fcb44ad88c09aa64f2ea7063a054052dc'
PREFETCH_SHA='272a7608bd2e2b0c539a63bd778895aa87f1d2fdc7a3a86c2e13076e63c0fd6d'

def one(text, old, new):
    if text.count(old)!=1: raise ValueError('unexpected anchor: '+old[:90])
    return text.replace(old,new,1)

MELODIX_TRACE = r"""    window.__melodixOpenTrace = window.__melodixOpenTrace || {kind: '', phase: 'none', nav: 0, ready: 0, dom: 0, classified: 0, rendered: 0, tap: 0, first: -1, full: -1, updates: 0};
    function melodixTrace(step, n) {
        try {
            var t = window.__melodixOpenTrace, now = Date.now();
            if (step === 'open') { t.kind = n; t.phase = 'open'; t.nav = 1; t.ready = 0; t.dom = 0; t.classified = 0; t.rendered = 0; t.tap = now; t.first = -1; t.full = -1; t.updates = 0; return; }
            if (!t.tap) return;
            if (step === 'ready') { t.ready++; t.phase = 'ready'; }
            else if (step === 'dom') { t.dom = n; t.phase = n ? 'dom' : 'dom-empty'; }
            else if (step === 'classified') { t.classified = n; t.phase = n ? 'classified' : 'classified-empty'; }
            else if (step === 'rendered') { if (n > t.rendered) { t.rendered = n; t.updates++; if (t.first < 0) t.first = now - t.tap; t.full = now - t.tap; } t.phase = 'rendered'; }
            else if (step === 'unavailable') t.phase = 'unavailable';
        } catch (_) {}
    }
"""

LOADER_ICON = """
    # Settings icons: "mdx-icon:<drawable>" shows a drawable already in the APK (no network, no new resource:
    # resource ids must match the prior APK), tinted light and centred at its own size.
    if-eqz p0, :mdx_icon_done
    if-eqz p1, :mdx_icon_done
    const-string v0, "mdx-icon:"
    invoke-virtual {p1, v0}, Ljava/lang/String;->startsWith(Ljava/lang/String;)Z
    move-result v1
    if-eqz v1, :mdx_icon_done
    const/16 v0, 0x9
    invoke-virtual {p1, v0}, Ljava/lang/String;->substring(I)Ljava/lang/String;
    move-result-object v0
    invoke-static {p0, v0}, Lcom/melodix/music/NativeImageLoader;->drawableId(Landroid/widget/ImageView;Ljava/lang/String;)I
    move-result v1
    if-eqz v1, :mdx_icon_done
    invoke-static {}, Lcom/squareup/picasso/Picasso;->get()Lcom/squareup/picasso/Picasso;
    move-result-object v0
    invoke-virtual {v0, p0}, Lcom/squareup/picasso/Picasso;->cancelRequest(Landroid/widget/ImageView;)V
    sget-object v0, Landroid/widget/ImageView$ScaleType;->CENTER_INSIDE:Landroid/widget/ImageView$ScaleType;
    invoke-virtual {p0, v0}, Landroid/widget/ImageView;->setScaleType(Landroid/widget/ImageView$ScaleType;)V
    invoke-virtual {p0, v1}, Landroid/widget/ImageView;->setImageResource(I)V
    const v0, -0x171910
    invoke-virtual {p0, v0}, Landroid/widget/ImageView;->setColorFilter(I)V
    return-void
    :mdx_icon_done
"""


def settings_extras(root, settings_src, library_src):
    # 1. The settings code as its own asset, evaluated by the WebView right after the shell.
    asset = ('(function(){"use strict";if(window.__mdxSettingsStarted)return;var api=window.__sfSettingsApi;if(!api)return;'
             'window.__mdxSettingsStarted=true;(function(sendNativeUiData,buildSpotifySettingsRows){\n'
             + settings_src + '\n})(api.send,api.base);})();\n')
    # Saved albums and followed artists (preview-library-paging.js): its own block, after the settings.
    asset += ('(function(){"use strict";if(window.__mdxLibraryStarted)return;var api=window.__sfSettingsApi;if(!api||!api.open)return;'
              'window.__mdxLibraryStarted=true;(function(sendNativeUiData,safeSpotifyImage,openLibraryCategory,libraryCategory){\n'
              + library_src + '\n})(api.send,api.img,api.open,api.cat);})();\n')
    (root/'assets/melodix_settings.js').write_text(asset, encoding='utf8')
    client = root/'smali/c91.smali'; c = client.read_text(encoding='utf8')
    # The shell's load block (string, asset read, evaluate), whatever blank or .line lines it carries.
    blocks = re.findall(r'    const-string (v\d+), "native_ui_shell\.js"\n(?:\s*\.line \d+\n|\s*\n)*'
                        r'    invoke-static \{\1\}, Lm9;->d\(Ljava/lang/String;\)Ljava/lang/String;\n(?:\s*\.line \d+\n|\s*\n)*'
                        r'    move-result-object \1\n(?:\s*\.line \d+\n|\s*\n)*'
                        r'    invoke-virtual \{(v\d+), \1, (v\d+)\}, Landroid/webkit/WebView;->evaluateJavascript\(Ljava/lang/String;Landroid/webkit/ValueCallback;\)V\n', c)
    if len(blocks) != 1: raise ValueError('unexpected shell load block in c91: %d' % len(blocks))
    reg, view, cb = blocks[0]
    m = re.search(r'    const-string %s, "native_ui_shell\.js"\n[\s\S]*?evaluateJavascript\(Ljava/lang/String;Landroid/webkit/ValueCallback;\)V\n' % reg, c)
    add = ('\n    const-string %s, "melodix_settings.js"\n    invoke-static {%s}, Lm9;->d(Ljava/lang/String;)Ljava/lang/String;\n'
           '    move-result-object %s\n    invoke-virtual {%s, %s, %s}, Landroid/webkit/WebView;->evaluateJavascript(Ljava/lang/String;Landroid/webkit/ValueCallback;)V\n'
           % (reg, reg, reg, view, reg, cb))
    c = c[:m.end()] + add + c[m.end():]
    client.write_text(c, encoding='utf8')
    # 2. Icons: one branch at the top of NativeImageLoader.load.
    loader = root/'smali/com/melodix/music/NativeImageLoader.smali'; l = loader.read_text(encoding='utf8')
    head, n = re.subn(r'(\.method public static load\(Landroid/widget/ImageView;Ljava/lang/String;I\)V\n    \.locals ([2-9]|\d\d)\n)',
                      lambda m: m.group(1) + LOADER_ICON, l)
    if n != 1: raise ValueError('unexpected image loader; no icon hook')
    loader.write_text(head, encoding='utf8')

SETTINGS_BACK = """
    # Back on a Settings sub-page (category or list picker, whose first row is spotify:settings:back)
    # goes up one level inside Settings, like the official app, instead of leaving the screen.
    iget-object v0, p0, Lcom/melodix/music/MainActivity;->nativeCurrentScreen:Ljava/lang/String;
    const-string v1, "settings"
    invoke-virtual {v1, v0}, Ljava/lang/String;->equals(Ljava/lang/Object;)Z
    move-result v1
    if-eqz v1, :mdx_settings_back_done
    iget-object v0, p0, Lcom/melodix/music/MainActivity;->nativeCurrentJson:Ljava/lang/String;
    if-eqz v0, :mdx_settings_back_done
    const-string v1, "spotify:settings:back"
    invoke-virtual {v0, v1}, Ljava/lang/String;->contains(Ljava/lang/CharSequence;)Z
    move-result v0
    if-eqz v0, :mdx_settings_back_done
    const-string v0, "window.__sfToggleSpotifySetting"
    invoke-virtual {p0, v0, v1}, Lcom/melodix/music/MainActivity;->runNativeFunction(Ljava/lang/String;Ljava/lang/String;)V
    return-void
    :mdx_settings_back_done
"""

def settings_back(root):
    activity = root/'smali/com/melodix/music/MainActivity.smali'; a = activity.read_text(encoding='utf8')
    # Right after the player's own Back interception (an open player still closes first).
    pat = (r'(\.method public final onNativeBackClick\(Landroid/view/View;\)V\n[\s\S]*?'
           r'invoke-static \{p0\}, Lcom/melodix/music/PreviewPlayerChrome;->interceptBack\(Landroid/app/Activity;\)Z\n'
           r'\s*move-result (v\d+)\n\s*if-eqz \2, (:\w+)\n\s*return-void\n\s*\3\n)')
    a, n = re.subn(pat, lambda m: m.group(1) + SETTINGS_BACK, a, count=1)
    if n != 1: raise ValueError('unexpected onNativeBackClick; no settings back')
    activity.write_text(a, encoding='utf8')


# User request (after 1022498): Apple-style settings drawn by the page (melodix_settings.js) over Spotify's page.
# "web-settings" hides the native layer so the WebView under it shows; "web-close" brings it back and leaves
# Settings like Back does; while the page is shown, Back goes to the page (window.__mdxWebSettingsBack).
WEB_FIELD = '.field public static mdxWebSettings:Z\n\n'
WEB_ROUTE = """
    # Melodix's own settings screen (SettingsActivity: screen on, headset/Bluetooth, auto-stop, AMOLED...) was only
    # reachable through a hardware menu key; the web settings open it with the "melodix-prefs" route.
    const-string v0, "melodix-prefs"
    invoke-virtual {v0, p1}, Ljava/lang/String;->equals(Ljava/lang/Object;)Z
    move-result v0
    if-eqz v0, :mdx_prefs_done
    new-instance v0, Landroid/content/Intent;
    const-class v1, Lcom/melodix/music/SettingsActivity;
    invoke-direct {v0, p0, v1}, Landroid/content/Intent;-><init>(Landroid/content/Context;Ljava/lang/Class;)V
    invoke-virtual {p0, v0}, Landroid/app/Activity;->startActivity(Landroid/content/Intent;)V
    return-void
    :mdx_prefs_done
    const-string v0, "web-settings"
    invoke-virtual {v0, p1}, Ljava/lang/String;->equals(Ljava/lang/Object;)Z
    move-result v0
    if-eqz v0, :mdx_web_not_open
    const/4 v0, 0x1
    sput-boolean v0, Lcom/melodix/music/MainActivity;->mdxWebSettings:Z
    const v0, 0x7f09022f
    invoke-virtual {p0, v0}, Landroid/app/Activity;->findViewById(I)Landroid/view/View;
    move-result-object v0
    if-eqz v0, :mdx_web_shown
    const/16 v1, 0x8
    invoke-virtual {v0, v1}, Landroid/view/View;->setVisibility(I)V
    :mdx_web_shown
    return-void
    :mdx_web_not_open
    const-string v0, "web-close"
    invoke-virtual {v0, p1}, Ljava/lang/String;->equals(Ljava/lang/Object;)Z
    move-result v0
    if-eqz v0, :mdx_web_route_done
    const/4 v0, 0x0
    sput-boolean v0, Lcom/melodix/music/MainActivity;->mdxWebSettings:Z
    const v0, 0x7f09022f
    invoke-virtual {p0, v0}, Landroid/app/Activity;->findViewById(I)Landroid/view/View;
    move-result-object v0
    if-eqz v0, :mdx_web_closed
    const/4 v1, 0x0
    invoke-virtual {v0, v1}, Landroid/view/View;->setVisibility(I)V
    :mdx_web_closed
    const/4 v0, 0x0
    invoke-virtual {p0, v0}, Lcom/melodix/music/MainActivity;->onNativeBackClick(Landroid/view/View;)V
    return-void
    :mdx_web_route_done
"""
WEB_BACK = """
    sget-boolean v0, Lcom/melodix/music/MainActivity;->mdxWebSettings:Z
    if-eqz v0, :mdx_web_back_no
    const-string v0, "window.__mdxWebSettingsBack"
    const-string v1, "back"
    invoke-virtual {p0, v0, v1}, Lcom/melodix/music/MainActivity;->runNativeFunction(Ljava/lang/String;Ljava/lang/String;)V
    const/4 v0, 0x1
    return v0
    :mdx_web_back_no
"""
# A page reload (language change) brings the native layer back through showNativeUi: the page is gone then.
WEB_SHOW = """
    const/4 v0, 0x0
    sput-boolean v0, Lcom/melodix/music/MainActivity;->mdxWebSettings:Z
"""

def web_settings(root):
    activity = root/'smali/com/melodix/music/MainActivity.smali'; a = activity.read_text(encoding='utf8')
    a, n0 = re.subn(r'(^\.super [^\n]*\n)', lambda m: m.group(1) + '\n' + WEB_FIELD, a, count=1, flags=re.M)
    a, n1 = re.subn(r'(\.method public final setNativeScreen\(Ljava/lang/String;\)V\n\s*\.locals (\d+)\n)',
                    lambda m: m.group(1) + WEB_ROUTE if int(m.group(2)) >= 2 else m.group(0), a, count=1)
    a, n2 = re.subn(r'(\.method public final tryLot1NativeBack\(\)Z\n\s*\.locals (\d+)\n)',
                    lambda m: m.group(1) + WEB_BACK if int(m.group(2)) >= 2 else m.group(0), a, count=1)
    a, n3 = re.subn(r'(\.method public final showNativeUi\(\)V\n\s*\.locals (\d+)\n)',
                    lambda m: m.group(1) + WEB_SHOW, a, count=1)
    if (n0, n1, n2, n3) != (1, 1, 1, 1) or a.count(':mdx_web_route_done') != 2 or a.count(':mdx_web_back_no') != 2:
        raise ValueError('unexpected MainActivity; no web settings')
    activity.write_text(a, encoding='utf8')


# User report (1022525): opening Settings showed the old native list first, then the Glass page over it.
# openNativeSettings switched the native layer to "settings" and drew it, and only then asked the page for its
# panel. Now the Settings button only asks the page; the native switch to "settings" (same guard, return fields
# and back stack) runs when the page says its panel is drawn ("web-settings"), in the same main-thread task that
# hides the native layer, so no frame of the old list is drawn. When the Glass page is not there after the request
# (no page function yet, or it did not open), the old native Settings is asked for ("settings-classic") and drawn
# as before; try/finally, not catch, so a page error still surfaces.
SETTINGS_ASK = ('    const-string v0, "(function(){var ok=false;try{if(window.__sfNativeSettingsRequest){'
                "window.__sfNativeSettingsRequest();ok=!!document.getElementById(\\'mdx-ws\\');}}"
                "finally{if(!ok&&window.AndBridge)window.AndBridge.onNativeUiRoute(\\'settings-classic\\');}})();\"\n"
                '    invoke-virtual {p0, v0}, Lcom/melodix/music/MainActivity;->runNativeJavascript(Ljava/lang/String;)V\n')
SETTINGS_CLASSIC = """
    const-string v0, "settings-classic"
    invoke-virtual {v0, p1}, Ljava/lang/String;->equals(Ljava/lang/Object;)Z
    move-result v0
    if-eqz v0, :mdx_classic_route_done
    iget-object v0, p0, Lcom/melodix/music/MainActivity;->nativeCurrentScreen:Ljava/lang/String;
    const-string v1, "settings"
    invoke-virtual {v1, v0}, Ljava/lang/String;->equals(Ljava/lang/Object;)Z
    move-result v2
    invoke-virtual {p0}, Lcom/melodix/music/MainActivity;->openNativeSettings()V
    if-nez v2, :mdx_classic_shown
    const-string v1, "Param\\u00e8tres"
    const-string v2, "[]"
    invoke-virtual {p0, v1, v2}, Lcom/melodix/music/MainActivity;->renderNativeRows(Ljava/lang/String;Ljava/lang/String;)V
    const-string v1, "window.__sfRequestSpotifySettings && window.__sfRequestSpotifySettings();"
    invoke-virtual {p0, v1}, Lcom/melodix/music/MainActivity;->runNativeJavascript(Ljava/lang/String;)V
    :mdx_classic_shown
    return-void
    :mdx_classic_route_done
"""

def settings_open_once(root):
    activity = root/'smali/com/melodix/music/MainActivity.smali'; a = activity.read_text(encoding='utf8')
    # 1. openNativeSettings keeps its guard, return fields, back stack push and switch to "settings"; the old
    #    list draw and the page request move out (to "settings-classic" and to the Settings button).
    a, n1 = re.subn(r'(\.method public final openNativeSettings\(\)V\n[\s\S]*?'
                    r'invoke-virtual \{p0, v0\}, Lcom/melodix/music/MainActivity;->setNativeScreen\(Ljava/lang/String;\)V\n)'
                    r'\s*const-string v1, "Param(?:\\u00e8|è)tres"\n\s*const-string v2, "\[\]"\n'
                    r'\s*invoke-virtual \{p0, v1, v2\}, Lcom/melodix/music/MainActivity;->renderNativeRows\(Ljava/lang/String;Ljava/lang/String;\)V\n'
                    r'\s*const-string v1, "window\.__sfNativeSettingsRequest \? [^"\n]*"\n'
                    r'\s*invoke-virtual \{p0, v1\}, Lcom/melodix/music/MainActivity;->runNativeJavascript\(Ljava/lang/String;\)V\n'
                    r'(\s*(?::native_settings_done\n\s*)?return-void\n\.end method)', lambda m: m.group(1) + m.group(2), a, count=1)
    # 2. The Settings button asks the page only.
    a, n2 = re.subn(r'(\.method public final onNativeSettingsClick\(Landroid/view/View;\)V\n)\s*\.locals 0\n'
                    r'\s*invoke-virtual \{p0\}, Lcom/melodix/music/MainActivity;->openNativeSettings\(\)V\n',
                    lambda m: m.group(1) + '    .locals 1\n\n' + SETTINGS_ASK, a, count=1)
    # 3. "web-settings": switch to "settings" first, then hide the native layer (one main-thread task).
    old = ('    const/4 v0, 0x1\n    sput-boolean v0, Lcom/melodix/music/MainActivity;->mdxWebSettings:Z\n'
           '    const v0, 0x7f09022f\n')
    n3 = a.count(old)
    a = a.replace(old, '    invoke-virtual {p0}, Lcom/melodix/music/MainActivity;->openNativeSettings()V\n' + old)
    # 4. "settings-classic": the old native Settings, drawn and filled as before.
    a, n4 = re.subn(r'(^    :mdx_web_route_done\n)', lambda m: m.group(1) + SETTINGS_CLASSIC, a, count=1, flags=re.M)
    if (n1, n2, n3, n4) != (1, 1, 1, 1) or a.count(':mdx_classic_route_done') != 2:
        raise ValueError('unexpected MainActivity; no single Settings opening')
    activity.write_text(a, encoding='utf8')


# User request (after 1022511): Melodix's own switches in the Apple-style page. Only these keys (each loaded at
# start into its AppSingleton field, see AppSingleton's preference load) can be read or written by the page.
MDX_PREFS = [('KeepScreenOn', 'J'), ('HPAP', 'L'), ('HPAS', 'M'), ('BTAP', 'N'), ('BTAS', 'O'),
             ('SwipeStop', 'H'), ('ForcePortrait', 'I'), ('HideStatusBar', 'T')]

# Choice settings: only these exact values are accepted (AutoShut is parsed as a number by the app).
MDX_CHOICES = [('APlayMode', 'y', 'str', ['disabled', 'onetime', 'permanent']),
               ('AutoShut', 'P', 'int', ['0', '5', '10', '15', '20', '30', '45', '60', '90', '120', '180'])]

# AutoShut takes effect now: the armed auto stop (AppSingleton.q, x3(4) on AppSingleton.o, as m9.m arms it) is
# removed, then re-armed only while the service runs and nothing plays, for m9.m's own duration: AutoShut, else
# AppSingleton.k (5 min, set by x3(5) when AutoSleep ends with AutoShut off; 0 again once playback resumes).
# Not m9.m itself (what SettingsActivity calls): while playing it restarts the AutoSleep timer (AppSingleton.r).
MDX_AUTOSHUT_REARM = [
    '    sget-object v0, Lcom/melodix/music/AppSingleton;->q:Lx3;', '    if-eqz v0, :mdx_shut_cleared',
    '    sget-object v1, Lcom/melodix/music/AppSingleton;->o:Landroid/os/Handler;',
    '    invoke-virtual {v1, v0}, Landroid/os/Handler;->removeCallbacks(Ljava/lang/Runnable;)V',
    '    const/4 v0, 0x0', '    sput-object v0, Lcom/melodix/music/AppSingleton;->q:Lx3;', '    :mdx_shut_cleared',
    '    sget v0, Lcom/melodix/music/AppSingleton;->P:I', '    if-gtz v0, :mdx_shut_duration',
    '    sget v0, Lcom/melodix/music/AppSingleton;->k:I', '    :mdx_shut_duration', '    if-lez v0, :mdx_shut_done',
    '    sget-boolean v1, Lcom/melodix/music/WebService;->r:Z', '    if-eqz v1, :mdx_shut_done',
    '    sget-boolean v1, Lcom/melodix/music/WebService;->s:Z', '    if-nez v1, :mdx_shut_done',
    '    new-instance v1, Lx3;', '    const/4 v2, 0x4', '    invoke-direct {v1, v2}, Lx3;-><init>(I)V',
    '    sput-object v1, Lcom/melodix/music/AppSingleton;->q:Lx3;',
    '    const v2, 0xea60', '    mul-int/2addr v0, v2', '    int-to-long v2, v0',
    '    sget-object v0, Lcom/melodix/music/AppSingleton;->o:Landroid/os/Handler;',
    '    invoke-virtual {v0, v1, v2, v3}, Landroid/os/Handler;->postDelayed(Ljava/lang/Runnable;J)Z',
    '    :mdx_shut_done']

def mdx_choice_method():
    m = ['.method public final mdxSetChoice(Ljava/lang/String;Ljava/lang/String;)V', '    .locals 4',
         '    .annotation runtime Landroid/webkit/JavascriptInterface;', '    .end annotation']
    for i, (key, field, kind, values) in enumerate(MDX_CHOICES):
        m += ['    const-string v0, "%s"' % key, '    invoke-virtual {v0, p1}, Ljava/lang/String;->equals(Ljava/lang/Object;)Z',
              '    move-result v0', '    if-eqz v0, :mdx_choice_next_%d' % i]
        for v in values:
            m += ['    const-string v0, "%s"' % v, '    invoke-virtual {v0, p2}, Ljava/lang/String;->equals(Ljava/lang/Object;)Z',
                  '    move-result v0', '    if-nez v0, :mdx_choice_ok_%d' % i]
        m += ['    return-void', '    :mdx_choice_ok_%d' % i]
        if kind == 'str': m += ['    sput-object p2, Lcom/melodix/music/AppSingleton;->%s:Ljava/lang/String;' % field]
        else: m += ['    invoke-static {p2}, Ljava/lang/Integer;->parseInt(Ljava/lang/String;)I', '    move-result v0',
                    '    sput v0, Lcom/melodix/music/AppSingleton;->%s:I' % field]
        m += ['    invoke-static {}, Lm9;->f()Landroid/content/SharedPreferences$Editor;', '    move-result-object v0',
              '    const-string v1, "%s"' % key,
              '    invoke-interface {v0, v1, p2}, Landroid/content/SharedPreferences$Editor;->putString(Ljava/lang/String;Ljava/lang/String;)Landroid/content/SharedPreferences$Editor;',
              '    move-result-object v0', '    invoke-interface {v0}, Landroid/content/SharedPreferences$Editor;->apply()V']
        if key == 'AutoShut': m += MDX_AUTOSHUT_REARM
        m += ['    return-void', '    :mdx_choice_next_%d' % i]
    return '\n'.join(m + ['    return-void', '.end method']) + '\n'

# Haptic tick for the web settings page: navigator.vibrate needs the VIBRATE permission the app lacks.
# The page asks the app; the decor view plays the same KEYBOARD_TAP the native player uses, on the UI thread.
MDX_HAPTIC_METHOD = '''.method public final mdxHaptic()V
    .locals 2
    .annotation runtime Landroid/webkit/JavascriptInterface;
    .end annotation
    sget-object v0, Lcom/melodix/music/AppSingleton;->t:Ljava/lang/ref/WeakReference;
    if-eqz v0, :mdx_haptic_none
    invoke-virtual {v0}, Ljava/lang/ref/Reference;->get()Ljava/lang/Object;
    move-result-object v0
    check-cast v0, Lcom/melodix/music/MainActivity;
    if-eqz v0, :mdx_haptic_none
    new-instance v1, Lcom/melodix/music/MdxHaptic;
    invoke-direct {v1, v0}, Lcom/melodix/music/MdxHaptic;-><init>(Landroid/app/Activity;)V
    invoke-virtual {v0, v1}, Landroid/app/Activity;->runOnUiThread(Ljava/lang/Runnable;)V
    :mdx_haptic_none
    return-void
.end method
'''
MDX_HAPTIC_CLASS = '''.class public final Lcom/melodix/music/MdxHaptic;
.super Ljava/lang/Object;
.implements Ljava/lang/Runnable;

.field private final a:Landroid/app/Activity;

.method public constructor <init>(Landroid/app/Activity;)V
    .locals 0
    invoke-direct {p0}, Ljava/lang/Object;-><init>()V
    iput-object p1, p0, Lcom/melodix/music/MdxHaptic;->a:Landroid/app/Activity;
    return-void
.end method

.method public final run()V
    .locals 2
    iget-object v0, p0, Lcom/melodix/music/MdxHaptic;->a:Landroid/app/Activity;
    invoke-virtual {v0}, Landroid/app/Activity;->getWindow()Landroid/view/Window;
    move-result-object v0
    if-eqz v0, :mdx_haptic_no_window
    invoke-virtual {v0}, Landroid/view/Window;->getDecorView()Landroid/view/View;
    move-result-object v0
    const/4 v1, 0x3
    invoke-virtual {v0, v1}, Landroid/view/View;->performHapticFeedback(I)Z
    :mdx_haptic_no_window
    return-void
.end method
'''

def mdx_pref_methods():
    get = ['.method public final mdxGetPrefs()Ljava/lang/String;', '    .locals 2',
           '    .annotation runtime Landroid/webkit/JavascriptInterface;', '    .end annotation',
           '    new-instance v0, Ljava/lang/StringBuilder;', '    const-string v1, "{"',
           '    invoke-direct {v0, v1}, Ljava/lang/StringBuilder;-><init>(Ljava/lang/String;)V']
    put = ['.method public final mdxSetPref(Ljava/lang/String;Z)V', '    .locals 2',
           '    .annotation runtime Landroid/webkit/JavascriptInterface;', '    .end annotation']
    for i, (key, field) in enumerate(MDX_PREFS):
        get += ['    const-string v1, "%s\\"%s\\":"' % (',' if i else '', key),
                '    invoke-virtual {v0, v1}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;',
                '    sget-boolean v1, Lcom/melodix/music/AppSingleton;->%s:Z' % field,
                '    invoke-virtual {v0, v1}, Ljava/lang/StringBuilder;->append(Z)Ljava/lang/StringBuilder;']
        put += ['    const-string v0, "%s"' % key,
                '    invoke-virtual {v0, p1}, Ljava/lang/String;->equals(Ljava/lang/Object;)Z', '    move-result v0',
                '    if-eqz v0, :mdx_pref_next_%d' % i,
                '    sput-boolean p2, Lcom/melodix/music/AppSingleton;->%s:Z' % field,
                '    invoke-static {}, Lm9;->f()Landroid/content/SharedPreferences$Editor;', '    move-result-object v0',
                '    const-string v1, "%s"' % key,
                '    invoke-interface {v0, v1, p2}, Landroid/content/SharedPreferences$Editor;->putBoolean(Ljava/lang/String;Z)Landroid/content/SharedPreferences$Editor;',
                '    move-result-object v0', '    invoke-interface {v0}, Landroid/content/SharedPreferences$Editor;->apply()V',
                '    return-void', '    :mdx_pref_next_%d' % i]
    get += ['    const-string v1, ",\\"APlayMode\\":\\""',
            '    invoke-virtual {v0, v1}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;',
            '    sget-object v1, Lcom/melodix/music/AppSingleton;->y:Ljava/lang/String;',
            '    invoke-virtual {v0, v1}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;',
            '    const-string v1, "\\",\\"AutoShut\\":"',
            '    invoke-virtual {v0, v1}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;',
            '    sget v1, Lcom/melodix/music/AppSingleton;->P:I',
            '    invoke-virtual {v0, v1}, Ljava/lang/StringBuilder;->append(I)Ljava/lang/StringBuilder;']
    get += ['    const-string v1, "}"', '    invoke-virtual {v0, v1}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;',
            '    invoke-virtual {v0}, Ljava/lang/StringBuilder;->toString()Ljava/lang/String;', '    move-result-object v0',
            '    return-object v0', '.end method']
    put += ['    return-void', '.end method']
    return '\n' + '\n'.join(get) + '\n\n' + '\n'.join(put) + '\n\n' + mdx_choice_method()

def mdx_prefs(root):
    bridge = root/'smali/com/melodix/music/AndBridge.smali'; b = bridge.read_text(encoding='utf8')
    single = (root/'smali/com/melodix/music/AppSingleton.smali').read_text(encoding='utf8')
    for key, field in MDX_PREFS:
        if ('.field public static %s:Z' % field) not in single or ('const-string v3, "%s"' % key) not in single:
            raise ValueError('unexpected AppSingleton; no Melodix prefs bridge')
    if '.field public static y:Ljava/lang/String;' not in single or '.field public static P:I' not in single or 'sput v0, Lcom/melodix/music/AppSingleton;->P:I' not in single:
        raise ValueError('unexpected AppSingleton; no Melodix choices bridge')
    if '.field public static t:Ljava/lang/ref/WeakReference;' not in single or 'sput-object v1, Lcom/melodix/music/AppSingleton;->t:Ljava/lang/ref/WeakReference;' not in (root/'smali/com/melodix/music/MainActivity.smali').read_text(encoding='utf8'):
        raise ValueError('unexpected MainActivity; no haptic bridge')
    # The re-arm repeats m9.m's own auto stop arming: refuse any app where that arming is not there as expected.
    m9 = (root/'smali/m9.smali').read_text(encoding='utf8')
    service = (root/'smali/com/melodix/music/WebService.smali').read_text(encoding='utf8')
    ops = '\n'.join(l.strip() for l in m9.splitlines() if l.strip() and not l.strip().startswith('.line'))
    arm = ('new-instance v0, Lx3;\nconst/4 v2, 0x4\ninvoke-direct {v0, v2}, Lx3;-><init>(I)V\n'
           'sput-object v0, Lcom/melodix/music/AppSingleton;->q:Lx3;')
    if (ops.count(arm) != 1 or '.field public static q:Lx3;' not in single or '.field public static k:I' not in single
            or '.field public static final o:Landroid/os/Handler;' not in single
            or '.field public static r:Z' not in service or '.field public static s:Z' not in service):
        raise ValueError('unexpected m9/AppSingleton/WebService; no auto stop re-arm')
    haptic = root/'smali/com/melodix/music/MdxHaptic.smali'
    if 'mdxGetPrefs' in b or 'mdxHaptic' in b or haptic.exists() or 'setCanvasDisabled(Z)V' not in b: raise ValueError('unexpected AndBridge; no Melodix prefs bridge')
    haptic.write_text(MDX_HAPTIC_CLASS, encoding='utf8')
    bridge.write_text(b.rstrip('\n') + '\n' + mdx_pref_methods() + '\n' + MDX_HAPTIC_METHOD, encoding='utf8')

def apply(root):
    p=root/'assets/native_ui_shell.js';raw=p.read_bytes()
    if hashlib.sha256(raw).hexdigest()!=EXPECTED: raise ValueError('unexpected shell input; no changes made')
    helper_bytes=(HERE/'preview-collection-retry.js').read_bytes()
    if hashlib.sha256(helper_bytes).hexdigest()!=HELPER_SHA: raise ValueError('unexpected helper; no changes made')
    liked_bytes=(HERE/'preview-liked-paging.js').read_bytes()
    if hashlib.sha256(liked_bytes).hexdigest()!=LIKED_SHA: raise ValueError('unexpected liked helper; no changes made')
    prefetch_bytes=(HERE/'preview-playlist-prefetch.js').read_bytes()
    if hashlib.sha256(prefetch_bytes).hexdigest()!=PREFETCH_SHA: raise ValueError('unexpected prefetch helper; no changes made')
    prefetch=prefetch_bytes.decode('utf8')
    paging_bytes=(HERE/'preview-playlist-paging.js').read_bytes()
    if hashlib.sha256(paging_bytes).hexdigest()!=PAGING_SHA: raise ValueError('unexpected paging helper; no changes made')
    prefetch=prefetch+'\n'+paging_bytes.decode('utf8')
    settings_bytes=(HERE/'preview-settings.js').read_bytes()
    if hashlib.sha256(settings_bytes).hexdigest()!=SETTINGS_SHA: raise ValueError('unexpected settings helper; no changes made')
    # The settings code lives in its own asset (melodix_settings.js, see settings_extras): the shell is at its
    # single-evaluation ceiling. The shell only exposes what the settings code and the albums/artists reader
    # (preview-library-paging.js, same asset) need.
    prefetch=prefetch+'\nwindow.__sfSettingsApi = {send: sendNativeUiData, base: buildSpotifySettingsRows, img: safeSpotifyImage, open: openLibraryCategory, cat: function() { return requestedLibraryCategory; }};'
    library_bytes=(HERE/'preview-library-paging.js').read_bytes()
    if hashlib.sha256(library_bytes).hexdigest()!=LIBRARY_SHA: raise ValueError('unexpected library helper; no changes made')
    s=raw.decode('utf8'); helper=liked_bytes.decode('utf8')+'\n'+prefetch+'\n'+helper_bytes.decode('utf8')
    # Saved albums and followed artists: one category at a time with Spotify's libraryV3 filter. The reader itself
    # (preview-library-paging.js) is evaluated from melodix_settings.js; the shell only hands the category over.
    s=one(s, "    function openLibraryCategory(category) {\n", """    var previewLibraryFallback = {};
    // While the reader owns a category, the bridge's capped list and the page scrape must not overwrite its rows.
    function previewLibraryOwns(key) {
        return (key === 'albums' || key === 'artists') && !previewLibraryFallback[key] && typeof window.__sfLoadLibrary === 'function';
    }
    function openLibraryCategory(category) {
""")
    s=one(s, "        shown = showAvailableLibraryCategory(key);\n", """        shown = showAvailableLibraryCategory(key);
        if (previewLibraryOwns(key)) {
            if (!shown) sendNativeUiData('media:' + key, [{title:'Chargement de la bibliothèque', subtitle:'Spotify envoie la liste…', settingValue:'Info', uri:''}]);
            window.__sfLoadLibrary(key).then(function(done) {
                // Filter not accepted: the bridge's whole-library read, as before this reader existed.
                if (!done) { previewLibraryFallback[key] = true; if (requestEpoch === libraryRequestEpoch) openLibraryCategory(key); }
            });
            return true;
        }
""")
    s=one(s, "        if (window.__sfNativeMediaHasLibraryData) return;", "        if (window.__sfNativeMediaHasLibraryData || previewLibraryOwns(category)) return;")
    s=one(s, "                if (requestedLibraryCategory) {\n", "                if (requestedLibraryCategory && !previewLibraryOwns(requestedLibraryCategory)) {\n")
    # The upstream recovery loop used to leave a definitively failed script
    # node in place forever. Retry only an explicit resource-load failure;
    # never replace a pending node or re-execute a bridge that has entered.
    # Reset the stage before injection so the new pending node is not mistaken
    # for the old failure on the following bounded retry.
    s=one(s, """        node.onerror = function() {
            recordBridgeFailure('script-error', 'load-failed');""", """        node.onerror = function() {
            node.__sfBridgeResourceFailed = true;
            recordBridgeFailure('script-error', 'load-failed');""")
    s=one(s, """            if (!node.onload) attachBridgeScriptEvents(node, src);
            if (!window.__sfBridgeLoadStage""", """            if (!node.onload) attachBridgeScriptEvents(node, src);
            else if (!node.__sfBridgeErrorObserved) {
                node.__sfBridgeErrorObserved = true;
                node.addEventListener('error', function() { node.__sfBridgeResourceFailed = true; }, {once:true});
            }
            if (!window.__sfBridgeLoadStage""")
    s=one(s, """            if (!document.querySelector('script[data-sf-melodix-bridge=\"1\"]')) {
                loadBundledBridge('spotify_bridge.js');
            }
            snapshotWatchdog();""", """            var tag = document.querySelector('script[data-sf-melodix-bridge=\"1\"]');
            if (tag && tag.__sfBridgeResourceFailed === true && window.__sfBridgeEntered !== true) {
                tag.remove();
                tag = null;
                window.__sfBridgeLoadStage = 'start';
            }
            if (!tag) loadBundledBridge('spotify_bridge.js');
            snapshotWatchdog();""")
    # Loading is done by the same-origin script response below, not by this
    # diagnostic getter. Avoid synchronously marshalling the entire 200+ KB
    # protected bridge through the JavaScript interface just to count chars.
    # The existing served-byte diagnostic is populated by NativeBridgeAsset;
    # unknown source-character counts remain unknown rather than fabricated.
    s=one(s, """        try {
            if (window.AndBridge && typeof window.AndBridge.readBundledAsset === 'function' &&
                !Number.isInteger(window.__sfBridgeSourceChars)) {
                window.__sfBridgeSourceChars = String(window.AndBridge.readBundledAsset(name) || '').length;
                window.__sfBridgeBytes = window.__sfBridgeSourceChars;
            }
        } catch (error) {
            recordBridgeFailure('read-asset', error);
        }
""", """        window.__sfPreviewBridgeCopyAvoided = true;
""")
    # The liked tracks page is a detail view, not the library's category
    # index. The 9016 page fallback otherwise cannot publish its track rows.
    s=one(s, "        if (path === '/collection' || path.indexOf('/collection/') === 0 || path.indexOf('/your-library') === 0) return 'library';",
          "        if (path === '/collection/tracks') return 'detail';\n        if (path === '/collection' || path.indexOf('/collection/') === 0 || path.indexOf('/your-library') === 0) return 'library';")
    s=one(s, "        rows = /^\\/(playlist|album|show)\\//i.test(path)\n            ? collectDetailRows(mainView) : collectHomeRows(mainView);",
          "        rows = (path === '/collection/tracks' || /^\\/(playlist|album|show)\\//i.test(path))\n            ? collectDetailRows(mainView) : collectHomeRows(mainView);")
    s=one(s, "        if (rows.length && /^\\/(playlist|album|show)\\//i.test(path)) {",
          "        if (rows.length && (path === '/collection/tracks' || /^\\/(playlist|album|show)\\//i.test(path))) {")
    # Only the liked URL needs special canonicalization; preserve every other
    # collection's existing ownership guard, including stale playlist pages.
    s=one(s, """        if (window.__sfNativeCollectionUri &&
            nativeSpotifyUri(window.location.href) !== window.__sfNativeCollectionUri) return;""", """        if (window.__sfNativeCollectionUri &&
            (window.__sfNativeCollectionUri === 'spotify:collection:tracks'
                ? spotifyResourceUri(window.location.href) : nativeSpotifyUri(window.location.href)) !== window.__sfNativeCollectionUri) {
            if (window.__sfNativeCollectionUri === 'spotify:collection:tracks') previewPhase('liked-route-other');
            return;
        }""")
    s=one(s, """        signature = JSON.stringify(rows);
        window.__sfNativeUiDetailRowsCount = rows.length;""", """        signature = JSON.stringify(rows);
        if (path === '/collection/tracks') previewPhase(rows.length ? 'liked-dom-rows' : 'liked-dom-empty');
        window.__sfNativeUiDetailRowsCount = rows.length;""")
    s=one(s, """        var displayedRows = rows;
        if (rows.length && (path === '/collection/tracks'""", """        // On a ready, freshly navigated liked page, empty DOM is not proof of
        // an empty library. Show a manual retry; a later real row replaces it.
        if (path === '/collection/tracks' && !window.__sfNativeCollectionUri && window.__sfNativeUiReadyNotified && !rows.length && !previewLikedUnavailableShown) {
            previewLikedUnavailableShown = true;
            melodixTrace('unavailable', 0);
            previewLoadState('unavailable');
            sendNativeUiData('detail', [
                {title:'Titres likés indisponibles', subtitle:'Spotify n’affiche pas encore de titres.', settingValue:'Info', uri:''},
                {title:'Réessayer', subtitle:'Une nouvelle tentative', uri:'melodix:retry-collection'}
            ]);
        }
        if (rows.length || path !== '/collection/tracks') previewLikedUnavailableShown = false;
        var displayedRows = rows;
        if (rows.length && (path === '/collection/tracks'""")
    s=one(s, '    function updateDetailRows(mainView) {', '    var previewLikedUnavailableShown = false;\n' + MELODIX_TRACE + '    function updateDetailRows(mainView) {')
    # Counts and timings only (no title, artist or identifier): which step of
    # an opened collection fails, and how long the first and full lists take.
    s=one(s, """        if (rows.length > 0 && signature !== lastInitialDetailSignature && sendNativeUiData('detail', displayedRows)) {""",
             """        if (path === '/collection/tracks' || /^\\/(playlist|album)\\//i.test(path)) {
            melodixTrace('dom', mainView ? mainView.querySelectorAll('[data-testid="tracklist-row"]').length : 0);
            melodixTrace('classified', rows.length);
        }
        if (rows.length > 0 && signature !== lastInitialDetailSignature && sendNativeUiData('detail', displayedRows)) {
            melodixTrace('rendered', displayedRows.length);""")
    # Only an anonymous timing event; retain the previous collection route,
    # readiness guard, navigation policy and one-call retrieval flow unchanged.
    s=one(s, """        if (rows.length > 0 && signature !== lastInitialDetailSignature && sendNativeUiData('detail', displayedRows)) {""", """        if (rows.length > 0 && signature !== lastInitialDetailSignature) previewPhase('rows-received');
        if (rows.length > 0 && signature !== lastInitialDetailSignature && sendNativeUiData('detail', displayedRows)) {""")
    # Start only a small, bounded, account-scoped background preview after
    # visible Home rows exist. A foreground collection always has priority.
    s=one(s, '        rows = stabilizeHomeRows(rows);\n        signature = JSON.stringify(rows);',
          '        rows = stabilizeHomeRows(rows);\n        previewSchedulePrefetch();\n        signature = JSON.stringify(rows);')
    # Non-Home rows used to overwrite the Home-only text cache and send two
    # unnecessary native text callbacks on every library/detail refresh.
    s=one(s, "            if (lines.length) {\n                var listText = lines.join('\\n');",
             "            if (screen === 'home' && lines.length) {\n                var listText = lines.join('\\n');")
    # Only now-playing-specific anchors are allowed as a fallback when Spotify
    # renders the widget without its usual enclosing bar.
    s=one(s, "        var trackUri = trackLink ? spotifyResourceUri(trackLink.getAttribute('href') || '') : '';",
          """        if (!trackLink && !bar) trackLink = document.querySelector('a[data-testid=\"context-item-link\"], a[data-testid=\"nowplaying-track-link\"]');
        var trackUri = trackLink ? spotifyResourceUri(trackLink.getAttribute('href') || '') : '';""")
    s=one(s, '    var previewLastObservation = 0;\n    function playerPayload()',
          '    var previewLastObservation = 0;\n    var previewLastMovementAt = -1;\n    function playerPayload()')
    s=one(s, """        var advancing = valid && playing && !!info.previewTrackUri && info.previewTrackUri === previewLastTrack && info.previewProgressSource === previewLastSource &&
            previewLastPosition >= 0 && info.previewPositionMs > previewLastPosition &&
            at >= previewLastObservation && at - previewLastObservation <= 5000;
        previewLastTrack = valid ? info.previewTrackUri : '';""", """        var same = valid && playing && !!info.previewTrackUri && info.previewTrackUri === previewLastTrack &&
            info.previewProgressSource === previewLastSource && previewLastPosition >= 0 &&
            at >= previewLastObservation && at - previewLastObservation <= 5000;
        var increased = same && info.previewPositionMs > previewLastPosition;
        if (increased) previewLastMovementAt = at;
        else if (!same || info.previewPositionMs < previewLastPosition) previewLastMovementAt = -1;
        // A duplicate callback within two seconds of observed movement must not
        // freeze the native clock. Extended buffering and pause still stop it.
        var advancing = !!(same && (increased || (info.previewPositionMs === previewLastPosition &&
            previewLastMovementAt >= 0 && at >= previewLastMovementAt && at - previewLastMovementAt <= 2000)));
        previewLastTrack = valid ? info.previewTrackUri : '';""")
    tuple_bytes=(HERE/'preview-player-tuple.js').read_bytes()
    if hashlib.sha256(tuple_bytes).hexdigest() != 'de502cc1a0626f1ddb0854c080d5a52eb12ec41e46589aff0371b9660d375935': raise ValueError('unexpected tuple helper')
    prewarm_bytes=(HERE/'preview-prewarm.js').read_bytes()
    if hashlib.sha256(prewarm_bytes).hexdigest() != PREWARM_SHA: raise ValueError('unexpected prewarm helper')
    start=s.index('    // Preview-only progress samples.')
    end=s.index('    function publishPlayerState(force)', start)
    s=s[:start]+tuple_bytes.decode('utf8')+'\n'+prewarm_bytes.decode('utf8')+'\n'+s[end:]
    # Skips poll the new title quickly (previewZap, preview-prewarm.js).
    for d in ('Back','Forward'): s=one(s, "window.actSkip"+d+"();\n                publishPlayerState(true);", "window.actSkip"+d+"();\n                previewZap();")
    s=one(s, "            payload.playing ? '1' : '0',\n            payload.duration,", "            payload.playing ? '1' : '0',\n            payload.previewPlaybackState,\n            payload.previewConfirmPositionMs,\n            payload.duration,")
    # Artwork can arrive after metadata; include its URL in the update signature.
    # It is passed only to the native player, never included in diagnostics.
    s=one(s, "            payload.artist,\n            payload.playing ? '1' : '0',", "            payload.artist,\n            payload.cover,\n            payload.playing ? '1' : '0',")
    # Recognise the new widget only as an explicit current-player container.
    s=one(s, "bar = document.querySelector('[data-testid=\"now-playing-bar\"], [data-testid=\"now-playing-widget\"]');", "bar = document.querySelector('[data-testid=\"now-playing-bar\"], [data-testid=\"now-playing-widget\"], [data-testid=\"now-playing-widget-v2\"]');")
    # Native timing spans survive a WebView reload; include only the already
    # visible route to reject a stale ready event from a different collection.
    s=one(s, "        try {\n            bridge.onNativeUiReady();", "        try {\n            previewPhase('page-ready|' + spotifyResourceUri(window.location.href));\n            melodixTrace('ready', 0);\n            bridge.onNativeUiReady();")
    # Replace the entire previous auto-retry/token-aware flow with one bridge
    # attempt and the historical paused-only navigation fallback.
    start=s.index('    var openCollectionTimer = null;')
    end=s.index('    // Search normally goes through the bridge.', start)
    s=s[:start]+helper+'\n'+s[end:]
    s=one(s, "        if (!uri) return false;\n        previewPausePrefetch();\n        cancelPendingCollectionNavigation();",
             "        if (!uri) return false;\n        melodixTrace('open', uri === 'spotify:collection:tracks' ? 'liked' : 'playlist');\n        previewPausePrefetch();\n        cancelPendingCollectionNavigation();")
    activity=root/'smali/com/melodix/music/MainActivity.smali'
    a=activity.read_text(encoding='utf8')
    anchor = ".method public final openNativeRow(Ljava/lang/String;Ljava/lang/String;)V"
    prefix, rest = a.split(anchor, 1)
    rest=one(rest, """    const-string v2, "spotify:settings:"
""", """    # Dedicated retry action, never treat it as a Spotify URI or push Back.
    const-string v2, "melodix:retry-collection"
    invoke-virtual {v2, p1}, Ljava/lang/String;->equals(Ljava/lang/Object;)Z
    move-result v3
    if-eqz v3, :preview_not_retry_collection
    const-string v2, "window.__sfRetryCollection"
    invoke-virtual {p0, v2, p1}, Lcom/melodix/music/MainActivity;->runNativeFunction(Ljava/lang/String;Ljava/lang/String;)V
    return-void
    :preview_not_retry_collection

    const-string v2, "spotify:settings:"
""")
    a=prefix+anchor+rest
    a=one(a, """    :preview_not_load
    if-eqz p2, :apply_done
""", """    :preview_not_load
    const-string v0, "preview-phase"
    invoke-virtual {v0, p1}, Ljava/lang/String;->equals(Ljava/lang/Object;)Z
    move-result v1
    if-eqz v1, :preview_not_phase
    invoke-virtual {p0}, Lcom/melodix/music/MainActivity;->previewPlayer()Lcom/melodix/music/PreviewPlayerController;
    move-result-object v0
    invoke-virtual {v0, p2}, Lcom/melodix/music/PreviewPlayerController;->phase(Ljava/lang/String;)V
    return-void
    :preview_not_phase
    if-eqz p2, :apply_done
""")
    # The existing image loader cancels every outstanding Picasso request. The
    # player is refreshed each second, so an unchanged cover used to be
    # cancelled and restarted repeatedly. Reuse it for 15 seconds; retry even
    # after failure, and reload immediately on URL changes. No player command.
    a=one(a, '.field private nativeBackStack:Ljava/util/ArrayDeque;\n',
          '.field private nativePreviewArtworkUrl:Ljava/lang/String;\n.field private nativePreviewArtworkAt:J\n.field private nativeBackStack:Ljava/util/ArrayDeque;\n')
    anchor_player='.method public final updateNativePlayer(Ljava/lang/String;)V'
    prefix, method = a.split(anchor_player, 1)
    method=one(method, """    const-string v1, "cover"
    const-string v2, ""
    invoke-virtual {v0, v1, v2}, Lorg/json/JSONObject;->optString(Ljava/lang/String;Ljava/lang/String;)Ljava/lang/String;
    move-result-object v2

    const v8, 0x7f090244""", """    const-string v1, "cover"
    const-string v2, ""
    invoke-virtual {v0, v1, v2}, Lorg/json/JSONObject;->optString(Ljava/lang/String;Ljava/lang/String;)Ljava/lang/String;
    move-result-object v2

    # User report (1022332): an empty cover replaced the cached launch artwork with a placeholder.
    invoke-virtual {v2}, Ljava/lang/String;->isEmpty()Z
    move-result v3
    if-nez v3, :native_player_progress
    invoke-static {}, Landroid/os/SystemClock;->elapsedRealtime()J
    move-result-wide v4
    iget-object v3, p0, Lcom/melodix/music/MainActivity;->nativePreviewArtworkUrl:Ljava/lang/String;
    invoke-virtual {v2, v3}, Ljava/lang/String;->equals(Ljava/lang/Object;)Z
    move-result v3
    if-eqz v3, :preview_artwork_reload
    iget-wide v6, p0, Lcom/melodix/music/MainActivity;->nativePreviewArtworkAt:J
    sub-long v6, v4, v6
    const-wide/16 v8, 0x0
    cmp-long v3, v6, v8
    if-ltz v3, :preview_artwork_reload
    const-wide/16 v8, 0x3a98
    cmp-long v3, v6, v8
    if-ltz v3, :native_player_progress
    :preview_artwork_reload
    iput-object v2, p0, Lcom/melodix/music/MainActivity;->nativePreviewArtworkUrl:Ljava/lang/String;
    iput-wide v4, p0, Lcom/melodix/music/MainActivity;->nativePreviewArtworkAt:J
    const v8, 0x7f090244""")
    # Keep the image on screen until the new one is loaded: no grey placeholder flash at launch.
    if method.count("invoke-static {v9, v2, v8}, Lcom/melodix/music/NativeImageLoader;->load(") != 2: raise ValueError('player cover calls changed')
    method=method.replace("invoke-static {v9, v2, v8}, Lcom/melodix/music/NativeImageLoader;->load(", "invoke-static {v9, v2, v8}, Lcom/melodix/music/PreviewPlayerController;->cover(")
    method=one(method, """    move-result-object v3

    const v1, 0x7f090236""", """    move-result-object v3

    const-string v1, "No Track"
    invoke-virtual {v1, v2}, Ljava/lang/String;->equalsIgnoreCase(Ljava/lang/String;)Z
    move-result v1
    if-nez v1, :preview_empty_title
    const-string v1, "Aucune lecture en cours"
    invoke-virtual {v1, v2}, Ljava/lang/String;->equalsIgnoreCase(Ljava/lang/String;)Z
    move-result v1
    if-nez v1, :preview_empty_title
    invoke-virtual {v2}, Ljava/lang/String;->isEmpty()Z
    move-result v1
    if-eqz v1, :preview_title_localized
    :preview_empty_title
    const-string v2, "Aucun titre"
    :preview_title_localized
    const-string v1, "No Artist"
    invoke-virtual {v1, v3}, Ljava/lang/String;->equalsIgnoreCase(Ljava/lang/String;)Z
    move-result v1
    if-nez v1, :preview_empty_artist
    invoke-virtual {v3}, Ljava/lang/String;->isEmpty()Z
    move-result v1
    if-eqz v1, :preview_artist_localized
    :preview_empty_artist
    const-string v3, "Lecture arrêtée"
    :preview_artist_localized

    const v1, 0x7f090236""")
    a=prefix+anchor_player+method
    # Playlist-only placeholders are inert, local presentation. The original
    # image/title rendering call already occurs here; no image or list fetch is
    # added. rowsPainted ignores these entries because they have no track URI.
    a=one(a, """    const-string v2, "[]"
    if-eqz p2, :native_collection_default_title""", """    const-string v2, "[]"
    const-string v3, ":playlist:"
    invoke-virtual {p1, v3}, Ljava/lang/String;->contains(Ljava/lang/CharSequence;)Z
    move-result v3
    if-nez v3, :preview_playlist_loading_rows
    const-string v3, "/playlist/"
    invoke-virtual {p1, v3}, Ljava/lang/String;->contains(Ljava/lang/CharSequence;)Z
    move-result v3
    if-nez v3, :preview_playlist_loading_rows
    const-string v3, "collection:tracks"
    invoke-virtual {p1, v3}, Ljava/lang/String;->contains(Ljava/lang/CharSequence;)Z
    move-result v3
    if-nez v3, :preview_playlist_loading_rows
    const-string v3, "/collection/tracks"
    invoke-virtual {p1, v3}, Ljava/lang/String;->contains(Ljava/lang/CharSequence;)Z
    move-result v3
    if-eqz v3, :preview_playlist_loading_done
    :preview_playlist_loading_rows
    const-string v2, "[{\\\"title\\\":\\\"Chargement…\\\",\\\"settingValue\\\":\\\"Info\\\"},{\\\"title\\\":\\\"────────────\\\",\\\"settingValue\\\":\\\"Info\\\"},{\\\"title\\\":\\\"──────────\\\",\\\"settingValue\\\":\\\"Info\\\"}]"
    invoke-static {p0, p1, v2}, Lcom/melodix/music/PreviewPlayerController;->cachedRows(Landroid/content/Context;Ljava/lang/String;Ljava/lang/String;)Ljava/lang/String;
    move-result-object v2
    :preview_playlist_loading_done
    if-eqz p2, :native_collection_default_title""")
    # Native rows guard: a cut or empty reply right after opening never replaces the kept rows.
    a,n=re.subn(r'(\.method public final renderNativeRows\(Ljava/lang/String;Ljava/lang/String;\)V\n    \.locals (?:[4-9]|\d\d)\n)', r'\1\n    invoke-virtual {p0}, Lcom/melodix/music/MainActivity;->previewPlayer()Lcom/melodix/music/PreviewPlayerController;\n    move-result-object v0\n    iget-object v1, p0, Lcom/melodix/music/MainActivity;->nativeCurrentScreen:Ljava/lang/String;\n    iget-object v2, p0, Lcom/melodix/music/MainActivity;->nativeExpectedId:Ljava/lang/String;\n    invoke-virtual {v0, v1, v2, p2}, Lcom/melodix/music/PreviewPlayerController;->keepRows(Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;)Ljava/lang/String;\n    move-result-object p2\n', a)
    if n!=1: raise ValueError('renderNativeRows anchor changed')
    # User request (1022402, free account): a tapped playlist track starts Melodix's playlist order, and
    # next/previous follow it (PreviewPlayerControllerQueue); Spotify's own skip stays the fallback.
    a=one(a, """    const-string v1, "window.__sfNativeOpenUri"
""", """    invoke-virtual {p0}, Lcom/melodix/music/MainActivity;->previewPlayer()Lcom/melodix/music/PreviewPlayerController;
    move-result-object v1
    invoke-virtual {v1, p1}, Lcom/melodix/music/PreviewPlayerController;->queueStart(Ljava/lang/String;)Z
    move-result v1
    if-eqz v1, :preview_queue_open_uri
    return-void
    :preview_queue_open_uri
    const-string v1, "window.__sfNativeOpenUri"
""")
    for name, flag in (('onNativePlayerNextClick', '0x1'), ('onNativePlayerPreviousClick', '0x0')):
        head, body = a.split('.method public final ' + name + '(Landroid/view/View;)V\n', 1)
        end = body.index('.end method')
        label = ':preview_queue_' + name
        body = one(body[:end], '    invoke-virtual {v0, v1}, Lcom/melodix/music/PreviewPlayerController;->begin(I)V\n',
            '    invoke-virtual {v0, v1}, Lcom/melodix/music/PreviewPlayerController;->begin(I)V\n    const/4 v1, ' + flag + '\n'
            '    invoke-virtual {v0, v1}, Lcom/melodix/music/PreviewPlayerController;->queueSkip(Z)Z\n    move-result v1\n'
            '    if-eqz v1, ' + label + '\n    return-void\n    ' + label + '\n') + body[end:]
        a = head + '.method public final ' + name + '(Landroid/view/View;)V\n' + body
    # Opening Settings must call the wrapper that reads the real Spotify preferences.
    a=one(a, 'const-string v1, "window.__sfRequestSpotifySettings && window.__sfRequestSpotifySettings();"',
             'const-string v1, "window.__sfNativeSettingsRequest ? window.__sfNativeSettingsRequest() : (window.__sfRequestSpotifySettings && window.__sfRequestSpotifySettings());"')
    activity.write_text(a,encoding='utf8')
    rows=root/'smali/com/melodix/music/NativeUiRowFactory.smali'
    r=rows.read_text(encoding='utf8')
    anchor='.method public static create(Lcom/melodix/music/MainActivity;Lorg/json/JSONObject;)Landroid/widget/LinearLayout;\n    .locals 12\n'
    r=one(r, anchor, anchor+"""
    const-string v0, "uri"
    const-string v1, ""
    invoke-virtual {p1, v0, v1}, Lorg/json/JSONObject;->optString(Ljava/lang/String;Ljava/lang/String;)Ljava/lang/String;
    move-result-object v2
    const-string v3, "melodix:retry-collection"
    invoke-virtual {v3, v2}, Ljava/lang/String;->equals(Ljava/lang/Object;)Z
    move-result v4
    if-eqz v4, :preview_normal_row
    new-instance v0, Landroid/widget/LinearLayout;
    invoke-direct {v0, p0}, Landroid/widget/LinearLayout;-><init>(Landroid/content/Context;)V
    new-instance v1, Landroid/widget/Button;
    invoke-direct {v1, p0}, Landroid/widget/Button;-><init>(Landroid/content/Context;)V
    const-string v4, "Réessayer"
    invoke-virtual {v1, v4}, Landroid/widget/TextView;->setText(Ljava/lang/CharSequence;)V
    const/4 v5, 0x0
    invoke-virtual {v1, v5}, Landroid/widget/TextView;->setAllCaps(Z)V
    new-instance v5, Lcom/melodix/music/NativeRowClickListener;
    invoke-direct {v5, p0, v2, v4}, Lcom/melodix/music/NativeRowClickListener;-><init>(Lcom/melodix/music/MainActivity;Ljava/lang/String;Ljava/lang/String;)V
    invoke-virtual {v1, v5}, Landroid/view/View;->setOnClickListener(Landroid/view/View$OnClickListener;)V
    new-instance v5, Landroid/widget/LinearLayout$LayoutParams;
    const/4 v6, -0x1
    const/4 v7, -0x2
    invoke-direct {v5, v6, v7}, Landroid/widget/LinearLayout$LayoutParams;-><init>(II)V
    invoke-virtual {v0, v1, v5}, Landroid/view/ViewGroup;->addView(Landroid/view/View;Landroid/view/ViewGroup$LayoutParams;)V
    return-object v0
    :preview_normal_row
""")
    # Decode row covers at least at their actual 48dp pixel size. The previous
    # fixed 176px target could upscale high-density displays; cap memory use.
    r=one(r, """    const/16 v10, 0xb0
    invoke-static {v1, v9, v10}, Lcom/melodix/music/NativeImageLoader;->load(Landroid/widget/ImageView;Ljava/lang/String;I)V""", """    const/16 v10, 0x30
    invoke-static {p0, v10}, Lcom/melodix/music/NativeUiRowFactory;->dp(Landroid/content/Context;I)I
    move-result v10
    const/16 v11, 0xb0
    if-ge v10, v11, :preview_cover_min_done
    move v10, v11
    :preview_cover_min_done
    const/16 v11, 0x180
    if-le v10, v11, :preview_cover_max_done
    move v10, v11
    :preview_cover_max_done
    invoke-static {v1, v9, v10}, Lcom/melodix/music/NativeImageLoader;->load(Landroid/widget/ImageView;Ljava/lang/String;I)V""")
    # User-specific next-button policy: in positively identified repeat-one,
    # do not move to the next item. No seek, pause, play or retry is issued.
    s=one(s, """        var back = String(direction || '') === 'back' || String(direction || '') === 'previous';
        previewCommandDispatched();
        window.__sfUserRequestedPause = false;""", """        var back = String(direction || '') === 'back' || String(direction || '') === 'previous';
        if (!back) {
            var repeatButtons = document.querySelectorAll('button[data-testid=\"control-button-repeat\"], [role=\"button\"][data-testid=\"control-button-repeat\"]');
            if (repeatButtons.length === 1) {
                var checked = repeatButtons[0].getAttribute('aria-checked');
                var pressed = repeatButtons[0].getAttribute('aria-pressed');
                if ((checked === 'mixed' && (pressed === null || pressed === 'mixed')) ||
                    (pressed === 'mixed' && checked === null)) {
                    previewCommandDispatched();
                    return false; // keep the current item; never invent a restart
                }
            }
        }
        previewCommandDispatched();
        window.__sfUserRequestedPause = false;""")
    rows.write_text(r,encoding='utf8')
    p.write_text(s,encoding='utf8')
    settings_extras(root, settings_bytes.decode('utf8'), library_bytes.decode('utf8'))
    # Separate player presentation, with pinned inputs and no playback changes.
    import importlib.util
    visual=HERE/'apply_preview_player_visual.py'
    spec=importlib.util.spec_from_file_location('preview_player_visual',visual)
    module=importlib.util.module_from_spec(spec);spec.loader.exec_module(module);module.apply(root)
    settings_back(root)
    web_settings(root)
    settings_open_once(root)
    mdx_prefs(root)
if __name__=='__main__':
    if len(sys.argv)!=2: raise SystemExit('usage: apply_preview_library_followup.py PROJECT')
    apply(Path(sys.argv[1]))
