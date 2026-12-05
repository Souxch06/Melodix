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
            window.setTimeout(function() { msSend(msRead()); done(); }, 700);
        });
    }
    window.setTimeout(function() {
        var origToggle = window.__sfToggleSpotifySetting;
        window.__sfNativeSettingsRequest = function() { msSet.want = true; msSet.pick = -1; msSet.cat = -1; return window.__sfRequestSpotifySettings(); };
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
                var mins = msSleep.steps[(k < 0 ? 0 : k + 1) % msSleep.steps.length];
                window.clearTimeout(msSleep.timer); msSleep.until = mins ? Date.now() + mins * 60000 : 0;
                if (mins) msSleep.timer = window.setTimeout(function() { msSleep.until = 0; try { if (typeof window.actPlayPause === 'function') window.actPlayPause(false); } catch (_) {} }, mins * 60000);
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
