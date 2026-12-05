    // User request (after 1022327): every real Spotify setting, read from Spotify's own preferences
    // page in the hidden WebView. A setting changes only when the user taps its row, never by itself.
    // User request (1022488): everything must be changeable from Melodix. Lists (language included) open a
    // picker; only a control that Spotify itself disables stays locked. Rows carry an "mdx-icon:" icon.
    var msSet = {list: null, busy: false, queue: [], pick: -1, cat: -1};
    try { var cached = JSON.parse(window.localStorage.getItem('melodix_spotify_prefs_v2') || 'null'); if (Array.isArray(cached)) msSet.list = cached; } catch (_) {}
    function msTxt(node) { return String(node && node.textContent || '').replace(/\s+/g, ' ').trim().slice(0, 90); }
    // One entry per setting: a radio group is represented by its first radio.
    function msCtl() {
        var root = document.querySelector('main') || document.body, seen = {};
        var all = root ? Array.prototype.slice.call(root.querySelectorAll('input[type="checkbox"], input[type="radio"], button[role="switch"], select')) : [];
        return all.filter(function(el) {
            if (el.type !== 'radio') return true;
            var g = 'r:' + (el.name || el.id);
            if (seen[g]) return false;
            seen[g] = true; return true;
        });
    }
    function msRadios(el) {
        var root = document.querySelector('main') || document.body;
        return Array.prototype.slice.call(root.querySelectorAll('input[type="radio"]')).filter(function(r) { return (r.name || r.id) === (el.name || el.id); });
    }
    function msOwnLab(el) {
        var t = '', by = el.getAttribute('aria-labelledby');
        if (el.id) try { t = msTxt(document.querySelector('label[for="' + window.CSS.escape(el.id) + '"]')); } catch (_) {}
        if (!t && by) t = msTxt(document.getElementById(by.split(' ')[0]));
        if (!t) t = String(el.getAttribute('aria-label') || '').trim();
        return t;
    }
    function msLab(el) {
        if (el.type === 'radio') {
            var g = typeof el.closest === 'function' ? el.closest('[role="radiogroup"], fieldset') : null;
            var gl = g ? (String(g.getAttribute('aria-label') || '').trim() || msTxt(g.querySelector('legend'))) : '';
            return gl || String(el.name || '').trim();
        }
        var t = msOwnLab(el);
        // Last resort: the row's own text (a select's options excluded).
        for (var p = el.parentNode, n = 0; !t && p && n < 4; p = p.parentNode, n++) {
            var own = msTxt(p), opts = el.tagName === 'SELECT' ? msTxt(el) : '';
            t = opts ? own.replace(opts, '').trim() : own;
        }
        return t;
    }
    function msSec(el, heads) {
        var s = '';
        heads.forEach(function(h) { if (h.compareDocumentPosition(el) & 4) s = msTxt(h); });
        return s;
    }
    function msRead(controls) {
        var root = document.querySelector('main') || document.body, heads = root ? Array.prototype.slice.call(root.querySelectorAll('h1, h2, h3')) : [];
        return (controls || msCtl()).map(function(el) {
            var kind = el.tagName === 'SELECT' ? 'select' : el.type === 'radio' ? 'radio' : 'switch', title = msLab(el), section = msSec(el, heads);
            var options = null, value;
            if (kind === 'select') {
                options = Array.prototype.slice.call(el.options).map(msTxt);
                value = options[el.selectedIndex] || '';
            } else if (kind === 'radio') {
                var group = msRadios(el);
                options = group.map(msOwnLab);
                value = options[group.findIndex(function(r) { return r.checked; })] || '';
            } else value = (el.tagName === 'INPUT' ? el.checked : el.getAttribute('aria-checked') === 'true') ? 'ON' : 'OFF';
            // A list labelled by a whole sentence (real page: "Choisissez une langue : les changements…"):
            // its section heading names it better, the sentence becomes the description.
            var note = '';
            if (kind !== 'switch' && section && title.length > 40) { note = title; title = section; }
            return {key: section + '|' + title, kind: kind, title: title, note: note, section: section, value: value, options: options, locked: !!el.disabled};
        }).filter(function(s) { return s.title; });
    }
    // Icons are drawables already in the APK (res/drawable), drawn by NativeImageLoader for "mdx-icon:<name>".
    var msIcons = [[/d[ée]connect|logout/, 'ic_account_switch'], [/compte|account/, 'ic_account_manage'], [/langue|language/, 'language'],
        [/minuteur|veille|sleep/, 'autosleep'], [/explicit/, 'mtrl_ic_error'], [/notif/, 'sfnotif'], [/vid[ée]o|canvas/, 'canvas'],
        [/qualit|audio|normalis|volume|[ée]galiseur|mono|son\b/, 'headphones'], [/biblioth|library/, 'native_nav_library'],
        [/affichage|panneau|apparence|th[èe]me|display/, 'design_ic_visibility'], [/profil|abonn|social|membres|ami/, 'ic_account_active'],
        [/confidenti|priv[ée]|analyse|activit|donn[ée]es/, 'design_ic_visibility_off'], [/lecture|fondu|automix|encha[îi]n|playback/, 'autoplay'],
        [/melodix|propos|about|version/, 'developer']];
    function msIcon(text) {
        var t = String(text || '').toLowerCase(), hit = msIcons.filter(function(p) { return p[0].test(t); })[0];
        return 'mdx-icon:' + (hit ? hit[1] : 'native_nav_settings');
    }
    var msSleep = {until: 0, timer: 0, steps: [0, 15, 30, 45, 60, 90]};
    function msSleepTxt() {
        var left = msSleep.until - Date.now();
        return left > 0 ? Math.ceil(left / 60000) + ' min' : 'OFF';
    }
    function msSleepSet(mins) {
        msSleep.mins = mins;
        window.clearTimeout(msSleep.timer); msSleep.until = mins ? Date.now() + mins * 60000 : 0;
        if (mins) msSleep.timer = window.setTimeout(function() { msSleep.until = 0; try { if (typeof window.actPlayPause === 'function') window.actPlayPause(false); } catch (_) {} }, mins * 60000);
    }
    function msLang(s) { return /langue|language/i.test(s.section + ' ' + s.title) || (s.options && s.options.length > 30); }
    // Picker page for one list setting: a back row, then every option (the current one checked).
    function msPickRows(s) {
        var rows = [{section: s.title, title: 'Retour', subtitle: '', image: 'mdx-icon:arrow_back', uri: 'spotify:settings:back'}];
        return rows.concat((s.options || []).map(function(o, j) {
            return {section: s.title, title: o, image: o === s.value ? 'mdx-icon:mtrl_ic_check_mark' : '', uri: o === s.value ? '' : 'spotify:settings:op' + j,
                subtitle: o !== s.value && msLang(s) ? 'Spotify se rechargera' : '', settingValue: o === s.value ? 'Actuel' : ''};
        }));
    }
    // Keep Melodix's own rows (about row opens the diagnostic), add the sleep timer and Spotify's real settings.
    // Layout of the official Spotify app: a list of categories, each opening its own page.
    var msCats = [['Compte', /compte|account|d[ée]connect|logout/, 'ic_account_manage'],
        ['Lecture', /lecture|fondu|automix|encha[îi]n|minuteur|veille|playback|mono|normalis/, 'autoplay'],
        ['Qualité des médias', /qualit|audio|streaming|t[ée]l[ée]charg|[ée]galiseur|volume/, 'headphones'],
        ['Stockage', /stockage|cache|synchroni|hors connexion|t[ée]l[ée]charg/, 'cleardata'],
        ['Contenu et affichage', /langue|language|biblioth|affichage|panneau|vid[ée]o|canvas|explicit|contenu/, 'design_ic_visibility'],
        ['Confidentialité et réseaux sociaux', /profil|abonn|social|membres|confidenti|priv[ée]|analyse|activit|donn[ée]es/, 'design_ic_visibility_off'],
        ['Notifications', /notif/, 'sfnotif'],
        ['À propos', /melodix|propos|about|version|diagnostic/, 'developer']];
    function msCatOf(r) {
        // Spotify's section heading first (checked on the real preferences page), then the setting's own name.
        var own = String(r.title + ' ' + r.uri).toLowerCase(), sec = String(r.section || '').toLowerCase(), k;
        for (k = 0; k < msCats.length; k++) if (msCats[k][1].test(sec)) return k;
        for (k = 0; k < msCats.length; k++) if (msCats[k][1].test(own)) return k;
        return msCats.length;
    }
    function msCatName(k) { return k < msCats.length ? msCats[k][0] : 'Autres réglages'; }
    function msRows() {
        var picked = msSet.list && msSet.list[msSet.pick];
        if (picked) return msPickRows(picked);
        var all = msAll(), loading = !(msSet.list && msSet.list.length);
        if (msSet.cat >= 0) {
            var name = msCatName(msSet.cat);
            return [{section: name, title: 'Retour aux paramètres', subtitle: '', image: 'mdx-icon:arrow_back', uri: 'spotify:settings:back'}]
                .concat(all.filter(function(r) { return msCatOf(r) === msSet.cat; }));
        }
        var out = [];
        if (loading) out.push({section: 'Paramètres', title: msSet.failed ? 'Réglages Spotify indisponibles' : 'Chargement des réglages Spotify…', subtitle: '', image: 'mdx-icon:native_nav_settings', uri: ''});
        for (var k = 0; k <= msCats.length; k++) {
            var inCat = all.filter(function(r) { return msCatOf(r) === k; });
            if (!inCat.length) continue;
            out.push({section: 'Paramètres', title: msCatName(k), image: 'mdx-icon:' + (k < msCats.length ? msCats[k][2] : 'native_nav_settings'),
                subtitle: inCat.slice(0, 3).map(function(r) { return r.title.length > 28 ? r.title.slice(0, 27).trim() + '…' : r.title; }).join(' • '), settingValue: '›', uri: 'spotify:settings:cat' + k});
        }
        return out;
    }
    function msAll() {
        // Base rows that only flip a value stored in Melodix (quality, normalisation, gapless, explicit) or show a guessed
        // player state (shuffle, repeat) are left out: the real Spotify settings and the player cover them.
        var fake = /^spotify:settings:(audio_quality|normalize_volume|gapless|explicit|shuffle|repeat)$/;
        var base = buildSpotifySettingsRows().filter(function(r) { return r.settingValue !== 'Indisponible' && !fake.test(r.uri); }).map(function(r) {
            if (!r.image) r.image = msIcon(r.section + ' ' + r.title + ' ' + r.uri);
            return r;
        });
        var sleep = {section: 'Lecture', title: 'Minuteur de veille', subtitle: '', image: msIcon('minuteur'), uri: 'spotify:settings:melodix-sleep', settingValue: msSleepTxt()};
        var mine = (msSet.list || []).map(function(s, i) {
            var list = s.kind === 'select' || s.kind === 'radio';
            return {section: s.section || 'Réglages Spotify', title: s.title, image: msIcon(s.section + ' ' + s.title), settingValue: s.value,
                subtitle: s.locked ? (s.value ? 'Verrouillé par Spotify' : '') : s.note || (list ? 'Toucher pour choisir' : ''), uri: s.locked ? '' : 'spotify:settings:sp' + i};
        });
        var end = base.length - 1;
        return base.slice(0, end).concat([sleep], mine, base.slice(end));
    }
    function msSend(list) {
        if (list) { msSet.list = list; try { window.localStorage.setItem('melodix_spotify_prefs_v2', JSON.stringify(list)); } catch (_) {} }
        if (mw.el) try { mwDraw(); } catch (_) {}
        return sendNativeUiData('settings', msRows());
    }
    // Opens Spotify's preferences page in the hidden WebView, runs work, then goes back where it was.
    function msVisit(work) {
        if (msSet.busy) { msSet.queue.push(work); return; }
        msSet.busy = true;
        var back = window.location.pathname !== '/preferences', tries = 0, seen = -1;
        if (back) try { window.history.pushState(window.history.state, '', '/preferences'); window.dispatchEvent(new window.PopStateEvent('popstate', {state: window.history.state})); } catch (_) {}
        function done() {
            if (back && window.location.pathname === '/preferences') try { window.history.back(); } catch (_) {}
            msSet.busy = false; var next = msSet.queue.shift(); if (next) msVisit(next);
        }
        (function wait() {
            var n = window.location.pathname === '/preferences' ? msCtl().length : 0;
            // Wait until the list stops growing (the page renders its sections in steps).
            if ((n < 2 || n !== seen) && ++tries < 40) { seen = n; window.setTimeout(wait, 250); return; }
            try { work(n >= 2, done); } catch (_) { done(); }
        })();
    }
    // Finds the exact setting again by its name (never a guess by position) and runs change on its control.
    function msChange(want, change) {
        msVisit(function(ok, done) {
            if (!ok) { done(); return; }
            var controls = msCtl().filter(function(c) { return msLab(c); }), now = msRead(controls), i = -1;
            now.forEach(function(s, k) { if (i < 0 && s.key === want.key && s.kind === want.kind && !s.locked) i = k; });
            if (i >= 0) change(controls[i]);
            window.setTimeout(function() {
                var after = msRead(), now2 = after.filter(function(x) { return x.key === want.key && x.kind === want.kind; })[0];
                msSend(after);
                if (typeof mwToast === 'function') mwToast(i < 0 || !now2 ? 'Réglage introuvable sur Spotify' : now2.value !== want.value ? 'Enregistré' : 'Spotify n’a pas appliqué le changement');
                done();
            }, 700);
        });
    }
    // User request (after 1022498): a real settings screen in the style of Apple's (grouped rounded lists,
    // switches, coloured icons). The native list cannot draw that, so the page draws it over Spotify's own page
    // in the WebView; Melodix hides its native layer for it ("web-settings" route) and Back comes here.
    var mwIco = {
        'Compte': ['#0a84ff', 'M12 12a4 4 0 1 0 0-8 4 4 0 0 0 0 8zm0 2c-3 0-8 1.5-8 4.5V20h16v-1.5c0-3-5-4.5-8-4.5z'],
        'Lecture': ['#34c759', 'M8 5v14l11-7z'],
        'Melodix': ['#ff2d55', 'M12 3v10.55A4 4 0 1 0 14 17V7h4V3z'],
        'Qualité des médias': ['#ff9f0a', 'M12 3a9 9 0 0 0-9 9v7a2 2 0 0 0 2 2h2v-8H5v-1a7 7 0 0 1 14 0v1h-2v8h2a2 2 0 0 0 2-2v-7a9 9 0 0 0-9-9z'],
        'Stockage': ['#8e8e93', 'M4 6h16v4H4zm0 6h16v6H4zm2-4h2v0zm0 7h2v1H6z'],
        'Contenu et affichage': ['#5e5ce6', 'M4 5h16v11H4zm6 13h4v2h-4z'],
        'Confidentialité et réseaux sociaux': ['#0a84ff', 'M12 2 4 5v6c0 5 3.4 9.7 8 11 4.6-1.3 8-6 8-11V5z'],
        'Notifications': ['#ff453a', 'M12 22a2 2 0 0 0 2-2h-4a2 2 0 0 0 2 2zm6-6V11a6 6 0 0 0-5-5.9V4h-2v1.1A6 6 0 0 0 6 11v5l-2 2v1h16v-1z'],
        'À propos': ['#64d2ff', 'M11 7h2v2h-2zm0 4h2v6h-2zm1-9a10 10 0 1 0 0 20 10 10 0 0 0 0-20z'],
        'Autres réglages': ['#8e8e93', 'M19.4 13a7 7 0 0 0 0-2l2.1-1.6-2-3.5-2.5 1a7 7 0 0 0-1.7-1L15 3h-4l-.4 2.9a7 7 0 0 0-1.7 1l-2.5-1-2 3.5L6.6 11a7 7 0 0 0 0 2l-2.1 1.6 2 3.5 2.5-1a7 7 0 0 0 1.7 1L11 21h4l.4-2.9a7 7 0 0 0 1.7-1l2.5 1 2-3.5zM13 15.5a3.5 3.5 0 1 1 0-7 3.5 3.5 0 0 1 0 7z']
    };
    var mw = {el: null, stack: [], q: '', scroll: {}};
    // Apple / iOS grouped settings: grey page, rounded cards, green switches, blue actions.
    // Colours are CSS variables: iOS light palette by default, iOS dark palette when the phone is in dark mode.
    var MW_CSS = '#mdx-ws{--bg:#f2f2f7;--card:#fff;--label:#000;--sec:#8a8a8e;--hd:#6d6d72;--ter:#c4c4c7;--sep:#c6c6c8;--fill:rgba(118,118,128,.12);' +
        '--press:#d1d1d6;--accent:#007aff;--green:#34c759;--red:#ff3b30;--bar:rgba(242,242,247,.84);--barsc:rgba(249,249,249,.92);--barln:rgba(60,60,67,.29);' +
        '--swoff:#e9e9eb;--sheet:rgba(249,249,249,.96);--warnbg:#fff4e0;--warnfg:#9a5b00;--spn:#d1d1d6;--av:#c7c7cc;--top:env(safe-area-inset-top,0px);--bot:env(safe-area-inset-bottom,0px);' +
        'position:fixed;inset:0;z-index:2147483647;background:var(--bg);color:var(--label);color-scheme:light dark;' +
        'font:17px/1.29 -apple-system,BlinkMacSystemFont,"SF Pro Text",system-ui,Roboto,"Segoe UI",sans-serif;letter-spacing:-.01em;' +
        'overflow:hidden;-webkit-font-smoothing:antialiased;-webkit-tap-highlight-color:transparent;-webkit-text-size-adjust:100%;transform-origin:0 0}' +
        '#mdx-ws *{box-sizing:border-box;-webkit-tap-highlight-color:transparent}#mdx-ws button{-webkit-appearance:none;appearance:none;cursor:pointer}' +
        '#mdx-ws .pg{position:absolute;inset:0;overflow-y:auto;overscroll-behavior:contain;padding:0 0 calc(40px + var(--bot));background:var(--bg);animation:mwIn .3s cubic-bezier(.2,.8,.2,1)}' +
        '@keyframes mwIn{from{transform:translateX(24%);opacity:.5}to{transform:none;opacity:1}}' +
        '#mdx-ws .bar{position:sticky;top:0;z-index:2;display:flex;align-items:center;height:calc(44px + var(--top));padding:var(--top) 8px 0;' +
        'background:var(--bar);-webkit-backdrop-filter:saturate(180%) blur(20px);backdrop-filter:saturate(180%) blur(20px);border-bottom:.5px solid transparent;transition:border-color .2s,background .2s}' +
        '#mdx-ws .bar.sc{border-bottom-color:var(--barln);background:var(--barsc)}' +
        '#mdx-ws .bk{position:relative;z-index:1;color:var(--accent);font:inherit;background:none;border:0;padding:8px 6px;display:flex;align-items:center;gap:5px;max-width:42%;white-space:nowrap}' +
        '#mdx-ws .bk svg{flex:none}#mdx-ws .bk span{overflow:hidden;text-overflow:ellipsis}' +
        '#mdx-ws h1{font-size:34px;font-weight:700;line-height:1.2;letter-spacing:.01em;margin:2px 16px 12px;overflow-wrap:break-word}' +
        '#mdx-ws .sr{margin:0 16px 22px;display:flex;align-items:center;gap:6px;height:36px;padding:0 8px;background:var(--fill);border-radius:10px;color:var(--sec)}' +
        '#mdx-ws .sr svg{flex:none}#mdx-ws .sr input{flex:1;min-width:0;padding:0;background:none;border:0;outline:0;color:var(--label);font:inherit}#mdx-ws .sr input::placeholder{color:var(--sec)}' +
        '#mdx-ws .hd{margin:24px 32px 7px;font-size:13px;line-height:1.3;color:var(--hd);text-transform:uppercase;letter-spacing:0}' +
        '#mdx-ws mark{background:none;color:var(--accent);font-weight:600}' +
        '#mdx-ws .sg{display:flex;flex-wrap:wrap;gap:8px;margin:8px 16px}#mdx-ws .chip{background:var(--card);color:var(--accent);border:0;border-radius:18px;padding:7px 14px;font:inherit;font-size:15px;margin:10px 16px 0}#mdx-ws .sg .chip{margin:0}' +
        '#mdx-ws div.off{margin:0 16px 14px;padding:11px 14px;border-radius:10px;background:var(--warnbg);color:var(--warnfg);font-size:15px}' +
        '#mdx-ws .ft{margin:8px 32px 0;font-size:13px;line-height:1.35;color:var(--sec)}' +
        '#mdx-ws .gr{margin:0 16px;background:var(--card);border-radius:10px;overflow:hidden}' +
        '#mdx-ws .rw{display:flex;align-items:center;min-height:46px;padding:0 0 0 16px;gap:12px;position:relative;width:100%;background:var(--card);border:0;color:inherit;font:inherit;text-align:left;transition:background .2s}' +
        '#mdx-ws .rw:active{background:var(--press);transition:none}#mdx-ws .rw.off{opacity:.45}' +
        '@media (prefers-reduced-motion: reduce){#mdx-ws *{animation:none!important;transition:none!important}}' +
        '#mdx-ws .ic{flex:none;width:29px;height:29px;border-radius:7px;display:flex;align-items:center;justify-content:center}#mdx-ws .ic svg{width:18px;height:18px;fill:#fff}' +
        '#mdx-ws .tx{flex:1;min-width:0;align-self:stretch;padding:11px 16px 11px 0;display:flex;align-items:center;gap:8px;border-bottom:.5px solid var(--sep)}' +
        '#mdx-ws .rw:last-child .tx{border-bottom:0}#mdx-ws .lb{flex:1;min-width:0;overflow-wrap:break-word}' +
        '#mdx-ws .st{display:block;font-size:13px;line-height:1.3;color:var(--sec);margin-top:2px}' +
        '#mdx-ws .vl{flex:none;max-width:46%;color:var(--sec);text-align:right;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}' +
        '#mdx-ws .cv{flex:none;position:relative;width:8px;height:14px;font-size:0;margin-left:2px}#mdx-ws .cv:after{content:"";position:absolute;left:-1px;top:3.5px;width:7px;height:7px;border:solid var(--ter);border-width:2px 2px 0 0;border-radius:1px;transform:rotate(45deg)}#mdx-ws .ck{flex:none;color:var(--accent);font-weight:600}' +
        '#mdx-ws .dg .lb{color:var(--red)}' +
        '#mdx-ws .bt{position:absolute;left:30%;right:30%;text-align:center;font-weight:600;white-space:nowrap;overflow:hidden;text-overflow:ellipsis;opacity:0;transition:opacity .15s;pointer-events:none}#mdx-ws .bt.vis{opacity:1}' +
        '#mdx-ws .cx{flex:none;background:#8e8e93;color:#fff;border:0;border-radius:50%;width:17px;height:17px;font-size:14px;line-height:17px;padding:0}#mdx-ws .lk{display:flex}' +
        '#mdx-ws .ld{display:flex;align-items:center;gap:10px;margin-top:18px}#mdx-ws .spn{width:18px;height:18px;border:2px solid var(--spn);border-top-color:#8e8e93;border-radius:50%;animation:mwSp .8s linear infinite}@keyframes mwSp{to{transform:rotate(360deg)}}' +
        '#mdx-ws .tt{position:absolute;left:50%;bottom:calc(36px + var(--bot));transform:translateX(-50%);z-index:6;max-width:90%;background:rgba(30,30,30,.92);color:#fff;font-size:15px;padding:10px 18px;border-radius:20px;white-space:nowrap;overflow:hidden;text-overflow:ellipsis;animation:mwPop .2s ease-out}' +
        '@keyframes mwPop{from{opacity:0;transform:translate(-50%,8px)}to{opacity:1;transform:translateX(-50%)}}' +
        '#mdx-ws .as{position:absolute;inset:0;z-index:5;background:rgba(0,0,0,.4);display:flex;align-items:flex-end;animation:mwFade .2s}@keyframes mwFade{from{opacity:0}}' +
        '#mdx-ws .asb{width:100%;padding:8px 8px calc(16px + var(--bot));animation:mwUp .25s cubic-bezier(.2,.8,.2,1)}@keyframes mwUp{from{transform:translateY(100%)}to{transform:none}}' +
        '#mdx-ws .as .gr{margin:0 0 8px;border-radius:14px;background:var(--sheet)}#mdx-ws .as .rw{justify-content:center;min-height:57px;padding:0;background:transparent}' +
        '#mdx-ws .as .rw:active{background:var(--press)}#mdx-ws .as .lb{flex:none;text-align:center;font-size:20px}' +
        '#mdx-ws .asc{background:var(--card);border-radius:14px;color:var(--accent);font-weight:600}' +
        '#mdx-ws .pf{min-height:78px}#mdx-ws .pf .lb{font-size:20px;font-weight:500}#mdx-ws .av{flex:none;width:58px;height:58px;border-radius:50%;overflow:hidden;background:var(--av);color:#fff;display:flex;align-items:center;justify-content:center;font-size:24px;font-weight:600}#mdx-ws .av img{width:100%;height:100%;object-fit:cover}' +
        '#mdx-ws .sw{flex:none;width:51px;height:31px;border-radius:16px;background:var(--swoff);position:relative;transition:background .25s}' +
        '#mdx-ws .sw:after{content:"";position:absolute;top:2px;left:2px;width:27px;height:27px;border-radius:50%;background:#fff;box-shadow:0 3px 8px rgba(0,0,0,.15),0 1px 1px rgba(0,0,0,.16);transition:transform .25s cubic-bezier(.3,.7,.4,1)}' +
        '#mdx-ws .sw.on{background:var(--green)}#mdx-ws .sw.on:after{transform:translateX(20px)}' +
        // iOS dark grouped palette when the phone is in dark mode: same layout, only the colours change.
        '@media (prefers-color-scheme: dark){#mdx-ws{--bg:#000;--card:#1c1c1e;--label:#fff;--sec:#8d8d93;--hd:#8d8d93;--ter:#5a5a5f;--sep:#38383a;--fill:rgba(118,118,128,.24);' +
        '--press:#3a3a3c;--accent:#0a84ff;--green:#30d158;--red:#ff453a;--bar:rgba(0,0,0,.8);--barsc:rgba(22,22,24,.9);--barln:rgba(84,84,88,.6);' +
        '--swoff:#39393d;--sheet:rgba(44,44,46,.96);--warnbg:#3a2a0a;--warnfg:#ffb340;--spn:#3a3a3c;--av:#636366}}';
    function mwH(tag, cls, text) { var e = document.createElement(tag); if (cls) e.className = cls; if (text != null) e.textContent = text; return e; }
    function mwIcon(cat) {
        var d = mwIco[cat] || mwIco['Autres réglages'], box = mwH('span', 'ic');
        box.style.background = d[0];
        box.innerHTML = '<svg viewBox="0 0 24 24"><path d="' + d[1] + '"/></svg>';
        return box;
    }
    function mwSetting(r) { var m = /^spotify:settings:sp(\d+)$/.exec(r.uri || ''); return m && msSet.list ? msSet.list[Number(m[1])] : null; }
    // One row: a switch, a list (opens a picker page), or an action. Everything goes through the same handlers as the native rows.
    function mwMark(el, text, q) {
        var i = q ? text.toLowerCase().indexOf(q.trim().toLowerCase()) : -1, n = q ? q.trim().length : 0;
        if (i < 0 || !n) { el.textContent = text; return; }
        el.appendChild(document.createTextNode(text.slice(0, i))); el.appendChild(mwH('mark', '', text.slice(i, i + n))); el.appendChild(document.createTextNode(text.slice(i + n)));
    }
    function mwRow(r, cat, withIcon) {
        var sleep = r.uri === 'spotify:settings:melodix-sleep', s = mwSetting(r), list = s && (s.kind === 'select' || s.kind === 'radio');
        var sw = !sleep && (r.settingValue === 'ON' || r.settingValue === 'OFF');
        var row = mwH('button', 'rw' + (r.uri ? '' : ' off') + (/d[ée]connect/i.test(r.title) ? ' dg' : '')), tx = mwH('span', 'tx'), lb = mwH('span', 'lb');
        mwMark(lb, r.title, withIcon ? mw.q : '');
        if (withIcon) row.appendChild(mwIcon(cat));
        if (r.subtitle && r.subtitle !== 'Toucher pour choisir' && r.subtitle.length <= 60) lb.appendChild(mwH('span', 'st', r.subtitle));
        tx.appendChild(lb);
        if (sw) { tx.appendChild(mwH('span', 'sw' + (r.settingValue === 'ON' ? ' on' : ''))); row.setAttribute('role', 'switch'); row.setAttribute('aria-checked', String(r.settingValue === 'ON')); }
        else if (r.settingValue) tx.appendChild(mwH('span', 'vl', sleep && r.settingValue === 'OFF' ? 'Désactivé' : r.settingValue));
        if (r.subtitle === 'Verrouillé par Spotify') { var lk = mwH('span', 'lk'); lk.innerHTML = '<svg viewBox="0 0 24 24" width="16" height="16"><path fill="#8e8e93" d="M17 9V7A5 5 0 0 0 7 7v2H5v12h14V9zM9 7a3 3 0 0 1 6 0v2H9z"/></svg>'; tx.appendChild(lk); }
        if (list || sleep) tx.appendChild(mwH('span', 'cv', '›'));
        row.appendChild(tx);
        if (r.uri) row.onclick = function() {
            if (list) { mw.stack.push({pick: s}); return mwDraw(); }
            if (sleep) { mw.stack.push({sleep: true}); return mwDraw(); }
            // Actions that cannot be undone ask first, with an iOS action sheet.
            if (!sw && /d[ée]connect|vider le cache/i.test(r.title)) return mwConfirm(r.title, function() { window.__sfToggleSpotifySetting(r.uri); });
            if (sw) { var k = row.querySelector('.sw'); k.classList.toggle('on'); row.setAttribute('aria-checked', String(k.classList.contains('on'))); mwHaptic(); }
            window.__sfToggleSpotifySetting(r.uri);
        };
        return row;
    }
    function mwToast(text) {
        if (!mw.el) return;
        var old = mw.el.querySelector('.tt'); if (old) old.remove();
        var t = mwH('div', 'tt', text); mw.el.appendChild(t);
        window.setTimeout(function() { t.remove(); }, 2200);
    }
    var MW_PREFS = [
        ['Casque et Bluetooth', [['HPAP', 'Jouer quand le casque est branché'], ['HPAS', 'Pause quand le casque est débranché'],
            ['BTAP', 'Jouer quand le Bluetooth se connecte'], ['BTAS', 'Pause quand le Bluetooth se déconnecte']]],
        ['Écran', [['KeepScreenOn', 'Garder l’écran allumé', 'Au prochain lancement'], ['ForcePortrait', 'Forcer le mode portrait', 'Au prochain lancement'],
            ['HideStatusBar', 'Masquer la barre d’état', 'Au prochain lancement']]],
        // TakeControl is not offered: spotify_bridge.js keeps it inert on purpose (it used to restart playback).
        ['Système', [['SwipeStop', 'Arrêter Melodix en le balayant des apps récentes']]]];
    var MW_CHOICES = [
        ['APlayMode', 'Lecture automatique au démarrage', [['disabled', 'Désactivée'], ['onetime', 'Une fois au démarrage'], ['permanent', 'Permanente']]],
        ['AutoShut', 'Arrêt auto après inactivité', [['0', 'Désactivé'], ['5', '5 min'], ['10', '10 min'], ['15', '15 min'], ['20', '20 min'], ['30', '30 min'],
            ['45', '45 min'], ['60', '1 heure'], ['90', '1 h 30'], ['120', '2 heures'], ['180', '3 heures']]]];
    function mwChoiceLabel(c, v) { var hit = c[2].filter(function(o) { return o[0] === String(v); })[0]; return hit ? hit[1] : String(v); }
    // A light tap through the app (View.performHapticFeedback): navigator.vibrate needs the VIBRATE
    // permission, which Melodix does not declare. Follows the system touch-feedback setting.
    function mwHaptic() { try { if (window.AndBridge && typeof window.AndBridge.mdxHaptic === 'function') window.AndBridge.mdxHaptic(); } catch (_) {} }
    function mwPrefs() {
        try { return window.AndBridge && typeof window.AndBridge.mdxGetPrefs === 'function' ? JSON.parse(window.AndBridge.mdxGetPrefs()) : null; } catch (_) { return null; }
    }
    function mwConfirm(title, ok) {
        var bg = mwH('div', 'as'), box = mwH('div', 'asb'), g = mwH('div', 'gr'), go = mwH('button', 'rw dg'), no = mwH('button', 'rw asc');
        go.appendChild(mwH('span', 'lb', title)); no.appendChild(mwH('span', 'lb', 'Annuler'));
        g.appendChild(go); box.appendChild(g); box.appendChild(no); bg.appendChild(box);
        var close = function() { bg.remove(); };
        bg.onclick = function(e) { if (e.target === bg) close(); };
        no.onclick = close; go.onclick = function() { close(); ok(); };
        mw.el.appendChild(bg);
    }
    function mwGroups(page, rows, header) {
        var by = {};
        rows.forEach(function(r) { var k = r.section || ''; (by[k] = by[k] || []).push(r); });
        Object.keys(by).forEach(function(k) {
            if (header !== false && k) page.appendChild(mwH('div', 'hd', k));
            var g = mwH('div', 'gr'); by[k].forEach(function(r) { g.appendChild(mwRow(r, header, false)); }); page.appendChild(g);
            // Long descriptions sit under their group, as in Apple's settings.
            by[k].forEach(function(r) { if (r.subtitle && r.subtitle.length > 60) page.appendChild(mwH('div', 'ft', r.subtitle)); });
        });
    }
    function mwDraw() {
        if (!mw.el) return;
        var top = mw.stack[mw.stack.length - 1], page = mwH('div', 'pg'), bar = mwH('div', 'bar'), back = mwH('button', 'bk'), all = msAll();
        back.innerHTML = '<svg width="13" height="21" viewBox="0 0 13 21"><path d="M11 2 3 10.5 11 19" stroke="currentColor" stroke-width="2.6" fill="none" stroke-linecap="round" stroke-linejoin="round"/></svg>';
        back.appendChild(mwH('span', '', !top ? 'Melodix' : (top.mxPick) ? 'Melodix' : (top.pick || top.sleep) && mw.stack.length > 1 && mw.stack[mw.stack.length - 2].cat != null ? msCatName(mw.stack[mw.stack.length - 2].cat) : 'Paramètres'));
        back.onclick = window.__mdxWebSettingsBack; back.setAttribute('aria-label', 'Retour');
        // iOS: the large title collapses into the bar on scroll; a tap on the bar scrolls back to the top.
        var small = mwH('span', 'bt', !top ? 'Paramètres' : top.mx ? 'Melodix' : top.mxPick ? top.mxPick[1] : top.sleep ? 'Minuteur de veille' : top.pick ? top.pick.title : msCatName(top.cat));
        bar.appendChild(small);
        page.addEventListener('scroll', function() { small.classList.toggle('vis', page.scrollTop > 50); bar.classList.toggle('sc', page.scrollTop > 4); }, {passive: true});
        bar.addEventListener('click', function(e) { if (e.target === bar || e.target === small) page.scrollTo({top: 0, behavior: 'smooth'}); });
        bar.appendChild(back); page.appendChild(bar);
        if (window.navigator.onLine === false) page.appendChild(mwH('div', 'off', 'Hors connexion : les réglages Spotify ne peuvent pas être modifiés.'));
        if (!top) {
            page.appendChild(mwH('h1', '', 'Paramètres'));
            var sr = mwH('label', 'sr'), inp = mwH('input');
            sr.innerHTML = '<svg width="16" height="16" viewBox="0 0 24 24"><path fill="#8e8e93" d="M10 3a7 7 0 1 0 4.2 12.6l5.1 5.1 1.4-1.4-5.1-5.1A7 7 0 0 0 10 3zm0 2a5 5 0 1 1 0 10 5 5 0 0 1 0-10z"/></svg>';
            var who = document.querySelector('[data-testid="user-widget-link"]');
            if (who) {
                var fig = who.querySelector('[data-testid="user-widget-name"], figure[title]'), img = who.querySelector('img');
                var nm = String(who.getAttribute('aria-label') || fig && (fig.getAttribute('title') || fig.textContent) || '').trim();
                if (nm) {
                    var card = mwH('div', 'gr'), cr = mwH('button', 'rw pf'), ct = mwH('span', 'tx'), av = mwH('span', 'av');
                    if (img && img.src) { var im = mwH('img'); im.src = img.src; im.alt = ''; av.appendChild(im); } else av.textContent = nm.charAt(0).toUpperCase();
                    cr.appendChild(av); var cl = mwH('span', 'lb', nm); cl.appendChild(mwH('span', 'st', 'Compte Spotify, abonnement et déconnexion'));
                    ct.appendChild(cl); ct.appendChild(mwH('span', 'cv', '›')); cr.appendChild(ct);
                    cr.onclick = function() { mw.stack.push({cat: 0}); mwDraw(); };
                    card.appendChild(cr); card.style.marginBottom = '4px'; page.appendChild(card);
                }
            }
            inp.placeholder = 'Rechercher'; inp.value = mw.q; sr.appendChild(inp); page.appendChild(sr);
            var body = mwH('div');
            var fill = function() {
                body.textContent = ''; var q = mw.q.trim().toLowerCase();
                if (q) {
                    var hits = all.filter(function(r) { var st = mwSetting(r); return (r.title + ' ' + (r.section || '') + ' ' + msCatName(msCatOf(r)) + ' ' + (st && st.options ? st.options.join(' ') : '')).toLowerCase().indexOf(q) >= 0; });
                    var mxp = mwPrefs(), mxHits = !mxp ? [] : MW_CHOICES.map(function(c) { return [c[0], c[1]]; })
                        .concat([].concat.apply([], MW_PREFS.map(function(sec) { return sec[1]; })))
                        .filter(function(it) { return it[0] in mxp && (it[1] + ' melodix ' + it[0]).toLowerCase().indexOf(q) >= 0; });
                    var total = hits.length + mxHits.length;
                    body.appendChild(mwH('div', 'hd', total ? total + (total > 1 ? ' résultats' : ' résultat') : 'Aucun résultat'));
                    if (mxHits.length) {
                        var gm = mwH('div', 'gr');
                        mxHits.forEach(function(it) {
                            var row = mwH('button', 'rw'), tx = mwH('span', 'tx'), lb = mwH('span', 'lb');
                            row.appendChild(mwIcon('Melodix')); mwMark(lb, it[1], mw.q); lb.appendChild(mwH('span', 'st', 'Melodix'));
                            tx.appendChild(lb); tx.appendChild(mwH('span', 'cv', '›')); row.appendChild(tx);
                            row.onclick = function() { mw.stack.push({mx: true}); mwDraw(); };
                            gm.appendChild(row);
                        });
                        body.appendChild(gm); if (hits.length) gm.style.marginBottom = '12px';
                    }
                    if (!total) {
                        var sug = mwH('div', 'sg');
                        ['langue', 'canvas', 'minuteur', 'cache', 'compte'].forEach(function(w) { var c = mwH('button', 'chip', w); c.onclick = function() { inp.value = w; inp.oninput(); }; sug.appendChild(c); });
                        body.appendChild(sug);
                    }
                    var g = mwH('div', 'gr'); hits.forEach(function(r) { var c = msCatName(msCatOf(r)); g.appendChild(mwRow(r.subtitle ? r : Object.assign({}, r, {subtitle: c}), c, true)); }); if (hits.length) body.appendChild(g);
                    return;
                }
                if (!(msSet.list && msSet.list.length)) { if (msSet.failed) { var rt = mwH('button', 'chip', 'Réessayer'); rt.onclick = function() { msSet.failed = false; msSet.want = true; window.__sfRequestSpotifySettings(); mwDraw(); }; body.appendChild(rt); } var ld = mwH('div', 'ft ld', msSet.failed ? 'Réglages Spotify indisponibles pour le moment.' : 'Chargement des réglages Spotify…'); if (!msSet.failed) ld.insertBefore(mwH('span', 'spn'), ld.firstChild); body.appendChild(ld); }
                var g2 = null;
                for (var k = 0; k <= msCats.length; k++) {
                    var inCat = all.filter(function(r) { return msCatOf(r) === k; });
                    if (!inCat.length) continue;
                    // Apple groups a few categories per card.
                    if (!g2 || k === 2 || k === 5 || k === msCats.length - 1) { g2 = mwH('div', 'gr'); g2.style.marginTop = '22px'; body.appendChild(g2); }
                    (function(k, n) {
                        var row = mwH('button', 'rw'), tx = mwH('span', 'tx');
                        row.appendChild(mwIcon(msCatName(k))); tx.appendChild(mwH('span', 'lb', msCatName(k)));
                        tx.appendChild(mwH('span', 'vl', String(n))); tx.appendChild(mwH('span', 'cv', '›')); row.appendChild(tx);
                        row.onclick = function() { mw.stack.push({cat: k}); mwDraw(); };
                        g2.appendChild(row);
                    })(k, inCat.length);
                }
            };
            var clr = mwH('button', 'cx', '×'); clr.setAttribute('aria-label', 'Effacer'); clr.style.visibility = mw.q ? 'visible' : 'hidden'; sr.appendChild(clr);
            inp.oninput = function() { mw.q = inp.value; clr.style.visibility = mw.q ? 'visible' : 'hidden'; fill(); };
            inp.onkeydown = function(e) { if (e.key === 'Enter') inp.blur(); };
            clr.onclick = function(e) { e.preventDefault(); inp.value = ''; inp.oninput(); };
            fill(); page.appendChild(body);
            // Melodix's own switches (AndBridge.mdxGetPrefs / mdxSetPref, a fixed list of keys on the native side).
            if (mwPrefs()) {
                var px = mwH('div', 'gr'), pr = mwH('button', 'rw'), pt = mwH('span', 'tx'), pl = mwH('span', 'lb', 'Melodix');
                px.style.marginTop = '22px'; pr.appendChild(mwIcon('Melodix'));
                var on = mwPrefs(), act = [];
                if (on.HPAS || on.BTAS) act.push('pause au débranchement');
                if (on.HPAP || on.BTAP) act.push('lecture au branchement');
                if (on.KeepScreenOn) act.push('écran allumé');
                if (on.AutoShut > 0) act.push('arrêt auto ' + on.AutoShut + ' min');
                pl.appendChild(mwH('span', 'st', act.length ? 'Activé : ' + act.join(', ') : 'Casque, Bluetooth, écran allumé…'));
                pt.appendChild(pl); pt.appendChild(mwH('span', 'cv', '›')); pr.appendChild(pt); px.appendChild(pr);
                pr.onclick = function() { mw.stack.push({mx: true}); mwDraw(); };
                page.appendChild(px);
            }
            // Melodix's own native settings (read by the app itself), opened in their native screen.
            var mx = mwH('div', 'gr'), mr = mwH('button', 'rw'), mt = mwH('span', 'tx'), ml = mwH('span', 'lb', 'Réglages avancés de Melodix');
            mx.style.marginTop = '22px'; mr.appendChild(mwIcon('Autres réglages'));
            ml.appendChild(mwH('span', 'st', 'Écran allumé, casque et Bluetooth, arrêt auto, AMOLED…'));
            mt.appendChild(ml); mt.appendChild(mwH('span', 'cv', '›')); mr.appendChild(mt); mx.appendChild(mr);
            mr.onclick = function() { try { window.AndBridge.onNativeUiRoute('melodix-prefs'); } catch (_) {} };
            page.appendChild(mx);
            page.appendChild(mwH('div', 'ft', 'Melodix • les réglages Spotify sont lus et modifiés sur Spotify lui-même.'));
        } else if (top.mx) {
            page.appendChild(mwH('h1', '', 'Melodix'));
            var cur = mwPrefs() || {};
            if (typeof window.AndBridge.mdxSetChoice === 'function') {
                page.appendChild(mwH('div', 'hd', 'Lecture'));
                var gc = mwH('div', 'gr');
                MW_CHOICES.forEach(function(c) {
                    if (!(c[0] in cur)) return;
                    var row = mwH('button', 'rw'), tx = mwH('span', 'tx');
                    tx.appendChild(mwH('span', 'lb', c[1])); tx.appendChild(mwH('span', 'vl', mwChoiceLabel(c, cur[c[0]]))); tx.appendChild(mwH('span', 'cv', '›'));
                    row.appendChild(tx); row.onclick = function() { mw.stack.push({mxPick: c}); mwDraw(); };
                    gc.appendChild(row);
                });
                page.appendChild(gc);
            }
            MW_PREFS.forEach(function(sec) {
                page.appendChild(mwH('div', 'hd', sec[0]));
                var gp = mwH('div', 'gr');
                sec[1].forEach(function(it) {
                    if (!(it[0] in cur)) return;
                    var on = !!cur[it[0]], row = mwH('button', 'rw'), tx = mwH('span', 'tx'), lb = mwH('span', 'lb', it[1]), k = mwH('span', 'sw' + (on ? ' on' : ''));
                    if (it[2]) lb.appendChild(mwH('span', 'st', it[2]));
                    tx.appendChild(lb); tx.appendChild(k); row.appendChild(tx);
                    row.setAttribute('role', 'switch'); row.setAttribute('aria-checked', String(on));
                    row.onclick = function() {
                        mwHaptic();
                        try { window.AndBridge.mdxSetPref(it[0], !on); } catch (_) {}
                        // Read back from the app: the switch shows what Melodix really holds.
                        var now = mwPrefs() || {};
                        mwToast(now[it[0]] === !on ? 'Enregistré' : 'Melodix n’a pas appliqué le changement');
                        mwDraw();
                    };
                    gp.appendChild(row);
                });
                page.appendChild(gp);
            });
            var ga = mwH('div', 'gr'), ar = mwH('button', 'rw'), at = mwH('span', 'tx');
            ga.style.marginTop = '22px'; at.appendChild(mwH('span', 'lb', 'Tous les réglages avancés')); at.appendChild(mwH('span', 'cv', '›'));
            ar.appendChild(at); ar.onclick = function() { try { window.AndBridge.onNativeUiRoute('melodix-prefs'); } catch (_) {} }; ga.appendChild(ar); page.appendChild(ga);
            page.appendChild(mwH('div', 'ft', 'Les réglages marqués « au prochain lancement » s’appliquent après un redémarrage de Melodix.'));
        } else if (top.mxPick) {
            var c = top.mxPick, now = (mwPrefs() || {})[c[0]], gq = mwH('div', 'gr');
            page.appendChild(mwH('h1', '', c[1]));
            c[2].forEach(function(o) {
                var row = mwH('button', 'rw'), tx = mwH('span', 'tx'); tx.appendChild(mwH('span', 'lb', o[1]));
                if (String(now) === o[0]) tx.appendChild(mwH('span', 'ck', '✓'));
                row.appendChild(tx);
                row.onclick = function() {
                    try { window.AndBridge.mdxSetChoice(c[0], o[0]); } catch (_) {}
                    var after = (mwPrefs() || {})[c[0]];
                    mwToast(String(after) === o[0] ? 'Enregistré' : 'Melodix n’a pas appliqué le changement');
                    mw.stack.pop(); mwDraw();
                };
                gq.appendChild(row);
            });
            page.appendChild(gq);
        } else if (top.sleep) {
            page.appendChild(mwH('h1', '', 'Minuteur de veille'));
            var gs = mwH('div', 'gr'), cur = msSleep.until > Date.now() ? msSleepTxt() : 'OFF';
            if (cur !== 'OFF') { var left = mwH('div', 'hd', 'Pause dans ' + cur); page.insertBefore(left, null); }
            page.appendChild(gs);
            [0, 5, 15, 30, 45, 60, 90, 120].forEach(function(m) {
                var row = mwH('button', 'rw'), tx = mwH('span', 'tx');
                tx.appendChild(mwH('span', 'lb', m === 120 ? '2 heures' : m ? m + ' minutes' : 'Désactivé'));
                if (m === (cur === 'OFF' ? 0 : msSleep.mins)) tx.appendChild(mwH('span', 'ck', '✓'));
                row.appendChild(tx);
                row.onclick = function() { msSleepSet(m); mw.stack.pop(); msSend(); mwToast(m ? 'Pause dans ' + (m === 120 ? '2 h' : m + ' min') : 'Minuteur désactivé'); };
                gs.appendChild(row);
            });
            var at = msSleep.until > Date.now() ? new Date(msSleep.until) : null;
            page.appendChild(mwH('div', 'ft', at ? 'La lecture se mettra en pause à ' + ('0' + at.getHours()).slice(-2) + ':' + ('0' + at.getMinutes()).slice(-2) + '.' : 'La lecture se met en pause à la fin du délai.'));
        } else if (top.pick) {
            var s = top.pick;
            page.appendChild(mwH('h1', '', s.title));
            var g = mwH('div', 'gr');
            if ((s.options || []).length > 12) {
                var fs = mwH('label', 'sr'), fi = mwH('input'); fi.placeholder = 'Rechercher'; fs.appendChild(fi); page.appendChild(fs);
                fi.oninput = function() {
                    var q = fi.value.trim().toLowerCase();
                    Array.prototype.forEach.call(g.children, function(r) { r.style.display = !q || r.textContent.toLowerCase().indexOf(q) >= 0 ? '' : 'none'; });
                };
            }
            (s.options || []).forEach(function(o, j) {
                var row = mwH('button', 'rw'), tx = mwH('span', 'tx'); tx.appendChild(mwH('span', 'lb', o));
                if (o === s.value) tx.appendChild(mwH('span', 'ck', '✓'));
                row.appendChild(tx);
                row.onclick = function() {
                    if (o === s.value) return;
                    if (msLang(s) && !row.__ok) return mwConfirm('Passer en ' + o + ' (Spotify se rechargera)', function() { row.__ok = true; row.onclick(); });
                    // Same path as the native picker: select the list, then its option.
                    msSet.pick = msSet.list.indexOf(s); mw.stack.pop(); mwDraw();
                    window.__sfToggleSpotifySetting('spotify:settings:op' + j);
                };
                g.appendChild(row);
            });
            page.appendChild(g);
            if (msLang(s)) page.appendChild(mwH('div', 'ft', 'Spotify se rechargera après le changement de langue.'));
        } else {
            var name = msCatName(top.cat);
            page.appendChild(mwH('h1', '', name));
            var mine = all.filter(function(r) { return msCatOf(r) === top.cat; });
            mwGroups(page, mine, name);
            page.appendChild(mwH('div', 'ft', mine.length + (mine.length > 1 ? ' réglages' : ' réglage')));
        }
        // A redraw of the same page (fresh values) keeps its scroll and does not slide in again.
        var old = mw.el.querySelector('.pg'), d = mw.stack.length, same = old && old.__mwKey === d;
        if (old) mw.scroll[old.__mwKey] = old.scrollTop;
        var y = same ? old.scrollTop : old && old.__mwKey > d ? mw.scroll[d] || 0 : 0;
        if (same) page.style.animation = 'none';
        if (old) old.remove();
        page.__mwKey = mw.stack.length; mw.el.appendChild(page); page.scrollTop = y;
    }
    // The WebView may lay the page out wider than the screen. Size the settings to the visible area (visualViewport),
    // at the phone's own CSS width: scaled up only when that area is a zoomed-out desktop-width layout.
    function mwFit() {
        var vv = window.visualViewport, vw = vv ? vv.width : window.innerWidth, vh = vv ? vv.height : window.innerHeight, st = mw.el.style;
        var z = vw / Math.max(1, window.screen.width);
        if (!(z > 1.15)) z = 1;
        st.transform = z > 1 ? 'scale(' + z + ')' : '';
        st.width = vw ? vw / z + 'px' : ''; st.height = vh ? vh / z + 'px' : '';
        st.left = vv ? vv.offsetLeft + 'px' : ''; st.top = vv ? vv.offsetTop + 'px' : '';
    }
    function mwOpen() {
        if (!window.AndBridge || typeof window.AndBridge.onNativeUiRoute !== 'function') return false;
        if (!document.getElementById('mdx-ws-css')) { var st = mwH('style'); st.id = 'mdx-ws-css'; st.textContent = MW_CSS; document.documentElement.appendChild(st); }
        if (mw.el) mw.el.remove();
        mw.el = mwH('div'); mw.el.id = 'mdx-ws'; mw.stack = []; mw.q = ''; mw.scroll = {};
        mwFit();
        if (!mw.fit) { mw.fit = true; var vv = window.visualViewport; (vv || window).addEventListener('resize', function() { if (mw.el) mwFit(); }); }
        // iOS gesture: a swipe from the left edge goes back one level; pulling the main page down re-reads Spotify.
        var sx = -1, sy = 0, top0 = false;
        mw.el.addEventListener('touchstart', function() { var pg = mw.el.querySelector('.pg'); top0 = !mw.stack.length && pg && pg.scrollTop <= 0; }, {passive: true});
        mw.el.addEventListener('touchend', function(e) {
            if (top0 && sx < 0 && e.changedTouches[0].clientY - sy > 90 && !msSet.busy) { msSet.want = true; window.__sfRequestSpotifySettings(); mwToast('Actualisation des réglages…'); }
        }, {passive: true});
        mw.el.addEventListener('touchstart', function(e) { var t = e.touches[0]; sx = t.clientX < 28 ? t.clientX : -1; sy = t.clientY; }, {passive: true});
        mw.el.addEventListener('touchmove', function(e) {
            var pg = mw.el.querySelector('.pg'), dx = e.touches[0].clientX - sx;
            if (sx >= 0 && mw.stack.length && pg && dx > 0) { pg.style.transition = 'none'; pg.style.transform = 'translateX(' + dx + 'px)'; }
        }, {passive: true});
        mw.el.addEventListener('touchend', function(e) {
            var t = e.changedTouches[0], pg = mw.el.querySelector('.pg');
            if (sx >= 0 && t.clientX - sx > 80 && Math.abs(t.clientY - sy) < 60) window.__mdxWebSettingsBack();
            else if (pg && pg.style.transform) { pg.style.transition = 'transform .2s'; pg.style.transform = ''; }
            sx = -1;
        }, {passive: true});
        document.documentElement.appendChild(mw.el);
        mwDraw();
        if (!mw.net) { mw.net = true; window.addEventListener('online', function() { if (mw.el) mwDraw(); }); window.addEventListener('offline', function() { if (mw.el) mwDraw(); }); }
        window.clearInterval(mw.tick);
        mw.tick = window.setInterval(function() {
            if (!mw.el) return window.clearInterval(mw.tick);
            var top = mw.stack[mw.stack.length - 1];
            if (msSleep.until && top && (top.sleep || top.cat === 1)) mwDraw();
        }, 30000);
        window.AndBridge.onNativeUiRoute('web-settings');
        return true;
    }
    window.__mdxWebSettingsBack = function() {
        if (mw.el && mw.stack.length) { mw.stack.pop(); return mwDraw(); }
        if (mw.el) { mw.el.remove(); mw.el = null; }
        msSet.pick = -1; msSet.cat = -1;
        try { window.AndBridge.onNativeUiRoute('web-close'); } catch (_) {}
    };
    window.setTimeout(function() {
        var origToggle = window.__sfToggleSpotifySetting;
        window.__sfNativeSettingsRequest = function() { msSet.want = true; msSet.pick = -1; msSet.cat = -1; var r = window.__sfRequestSpotifySettings(); mwOpen(); return r; };
        window.__sfRequestSpotifySettings = function() {
            var sent = msSend();
            // Only when the Settings screen opens: a refresh elsewhere must never move the page (playlist rows vanished).
            if (msSet.want) {
                msSet.want = false;
                msVisit(function(ok, done) { if (ok) msSend(msRead()); else { msSet.failed = true; msSend(); } done(); });
            }
            return sent;
        };
        window.__sfToggleSpotifySetting = function(uri) {
            var id = String(uri || '').trim(), m;
            if (id === 'spotify:settings:melodix-sleep') {
                var k = msSleep.steps.indexOf(Math.ceil(Math.max(0, msSleep.until - Date.now()) / 900000) * 15);
                msSleepSet(msSleep.steps[(k < 0 ? 0 : k + 1) % msSleep.steps.length]);
                return msSend();
            }
            if (id === 'spotify:settings:back') { if (msSet.pick >= 0) msSet.pick = -1; else msSet.cat = -1; return msSend(); }
            if ((m = /^spotify:settings:cat(\d+)$/.exec(id))) { msSet.cat = Number(m[1]); return msSend(); }
            if ((m = /^spotify:settings:op(\d+)$/.exec(id))) {
                var s = msSet.list && msSet.list[msSet.pick], label = s && s.options && s.options[Number(m[1])];
                msSet.pick = -1; msSend();
                if (!s || s.locked || label == null) return;
                msChange(s, function(el) {
                    if (el.tagName === 'SELECT') {
                        var opt = Array.prototype.slice.call(el.options).filter(function(o) { return msTxt(o) === label; })[0];
                        if (!opt) return;
                        Object.getOwnPropertyDescriptor(window.HTMLSelectElement.prototype, 'value').set.call(el, opt.value);
                        el.dispatchEvent(new window.Event('change', {bubbles: true}));
                    } else {
                        var r = msRadios(el).filter(function(x) { return msOwnLab(x) === label; })[0];
                        if (r && !r.checked) r.click();
                    }
                });
                return;
            }
            m = /^spotify:settings:sp(\d+)$/.exec(id);
            if (!m) return typeof origToggle === 'function' ? origToggle.apply(this, arguments) : undefined;
            var want = msSet.list && msSet.list[Number(m[1])];
            if (!want || want.locked) return;
            if (want.kind === 'select' || want.kind === 'radio') { msSet.pick = Number(m[1]); return msSend(); }
            msChange(want, function(el) { el.click(); });
        };
    }, 0);
