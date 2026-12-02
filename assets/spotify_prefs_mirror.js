/* Mirror of the controls on Spotify's own preferences page.
 *
 * Loaded on demand by the native "Compte Spotify" screen (never injected into every page). It sends nothing, uses no
 * token and makes no request: it reads the page that Spotify serves and operates its own switches and lists the way
 * the user would. The list therefore follows what Spotify shows; nothing is hard-coded per setting.
 * Only switches, checkboxes, select lists and radio groups are read (never text fields), and only their labels.
 *
 *   window.__sfSpotifyPrefs.onPage()   whether the page shown is Spotify's preferences page
 *   window.__sfSpotifyPrefs.rows()     [{ section, title, subtitle, key, kind: 'toggle' | 'choice', value, locked }]
 *   window.__sfSpotifyPrefs.apply(key) operates the control with that key; false when it moved or changed
 *   window.__sfSpotifyPrefs.url        the page to open to read the settings
 *
 * The key has letters and underscores only (pref_<position>_<label hash>), the form the native side accepts.
 */
(function () {
    'use strict';
    if (window.__sfSpotifyPrefs) return;

    var PREFS_URL = 'https://open.spotify.com/preferences';
    var PREFS_PATH = /^\/(?:intl-[a-z]{2}(?:-[a-z]{2,4})?\/)?preferences\/?$/i;
    var MAX_CONTROLS = 60;

    function onPage() {
        try {
            return window.location.hostname === 'open.spotify.com' && PREFS_PATH.test(window.location.pathname);
        } catch (_) {
            return false;
        }
    }

    function clean(text, max) {
        var t = String(text || '').replace(/\s+/g, ' ').trim();
        return t.length > max ? t.slice(0, max - 1) + '…' : t;
    }

    // Bijective base 26, letters only: 0 = a, 25 = z, 26 = aa.
    function letters(n) {
        var s = '';
        n = Math.max(0, Math.floor(n));
        do {
            s = String.fromCharCode(97 + (n % 26)) + s;
            n = Math.floor(n / 26) - 1;
        } while (n >= 0);
        return s;
    }

    // Five letters from the label, so that a tap is refused when the control at that position is no longer the same one.
    function hash(text) {
        var h = 2166136261;
        var out = '';
        var i;
        for (i = 0; i < text.length; i++) {
            h ^= text.charCodeAt(i);
            h = Math.imul(h, 16777619) >>> 0;
        }
        for (i = 0; i < 5; i++) {
            out += String.fromCharCode(97 + (h % 26));
            h = Math.floor(h / 26);
        }
        return out;
    }

    function disabled(el) {
        return Boolean(el.disabled) || el.getAttribute('aria-disabled') === 'true';
    }

    function labelOf(el) {
        var text = el.getAttribute('aria-label') || '';
        var ids;
        var lab;
        var wrap;
        var node;
        var depth;
        var t;
        if (!text) {
            ids = el.getAttribute('aria-labelledby');
            if (ids) {
                text = ids.split(/\s+/).map(function (id) {
                    var n = document.getElementById(id);
                    return n ? n.textContent : '';
                }).join(' ');
            }
        }
        if (!text && el.id) {
            try {
                lab = document.querySelector('label[for="' + String(el.id).replace(/["\\]/g, '') + '"]');
            } catch (_) {
                lab = null;
            }
            if (lab) text = lab.textContent;
        }
        if (!text) {
            wrap = el.closest ? el.closest('label') : null;
            if (wrap) text = wrap.textContent;
        }
        if (!text) {
            node = el.parentElement;
            for (depth = 0; node && depth < 4 && !text; depth++, node = node.parentElement) {
                t = clean(node.textContent, 120);
                if (t.length > 1) text = t;
            }
        }
        return clean(text, 90);
    }

    function sectionOf(el, headings) {
        var last = '';
        var i;
        for (i = 0; i < headings.length; i++) {
            if (headings[i].compareDocumentPosition(el) & 4) last = clean(headings[i].textContent, 60);
            else break;
        }
        return last;
    }

    // One entry per control: { kind, label, section, on | options + index, disabled, key, apply(next) }.
    function scan() {
        var found = [];
        var groups = {};
        var root = document.querySelector('main') || document.body;
        var headings;
        var nodes;
        var i;
        if (!root) return found;
        headings = Array.prototype.slice.call(root.querySelectorAll('h1,h2,h3,[role="heading"]'));
        nodes = Array.prototype.slice.call(root.querySelectorAll(
            'input[type="checkbox"],[role="switch"],[role="checkbox"],select,input[type="radio"]'));

        nodes.forEach(function (el) {
            var tag = String(el.tagName || '').toLowerCase();
            var type = String(el.getAttribute('type') || '').toLowerCase();
            var section;
            var options;
            var name;
            var group;
            var holder;
            if (found.length >= MAX_CONTROLS) return;
            // The shell's own interface is not a Spotify setting.
            if (el.closest && el.closest('[id^="sf-"],[class*="sf-"],[data-sf-native]')) return;
            section = sectionOf(el, headings);

            if (tag === 'select') {
                options = Array.prototype.map.call(el.options || [], function (o) { return clean(o.textContent, 40); });
                if (options.length < 2) return;
                found.push({
                    kind: 'choice', label: labelOf(el), section: section, options: options,
                    index: Math.max(0, el.selectedIndex), disabled: disabled(el),
                    apply: function (next) {
                        var proto = window.HTMLSelectElement && window.HTMLSelectElement.prototype;
                        var desc = proto && Object.getOwnPropertyDescriptor(proto, 'value');
                        if (desc && desc.set) desc.set.call(el, el.options[next].value);
                        else el.selectedIndex = next;
                        el.dispatchEvent(new window.Event('input', { bubbles: true }));
                        el.dispatchEvent(new window.Event('change', { bubbles: true }));
                    }
                });
            } else if (type === 'radio') {
                name = el.getAttribute('name') || ('radio-' + found.length);
                group = groups[name];
                if (!group) {
                    group = groups[name] = {
                        kind: 'choice', label: '', section: section, options: [], index: 0, disabled: false, radios: [],
                        apply: function (next) { if (this.radios[next]) this.radios[next].click(); }
                    };
                    found.push(group);
                }
                if (!group.label) {
                    holder = el.closest ? el.closest('[role="radiogroup"],fieldset') : null;
                    group.label = holder
                        ? clean(holder.getAttribute('aria-label') || (holder.querySelector('legend') || {}).textContent || '', 90)
                        : '';
                }
                group.radios.push(el);
                group.options.push(labelOf(el) || ('Option ' + group.radios.length));
                if (el.checked) group.index = group.radios.length - 1;
                group.disabled = group.disabled || disabled(el);
            } else {
                found.push({
                    kind: 'toggle', label: labelOf(el), section: section,
                    on: tag === 'input' ? Boolean(el.checked) : el.getAttribute('aria-checked') === 'true',
                    disabled: disabled(el),
                    apply: function () { el.click(); }
                });
            }
        });

        found = found.filter(function (entry) { return entry.kind !== 'choice' || entry.options.length > 1; });
        for (i = 0; i < found.length; i++) {
            if (!found[i].label) found[i].label = found[i].kind === 'toggle' ? 'Réglage sans nom' : (found[i].options[0] || 'Choix');
            found[i].key = 'pref_' + letters(i) + '_' + hash(found[i].section + '|' + found[i].label + '|' + found[i].kind);
        }
        return found;
    }

    function rows() {
        if (!onPage()) return [];
        return scan().map(function (entry) {
            var row = {
                section: entry.section ? 'Spotify · ' + entry.section : 'Réglages Spotify',
                title: entry.label,
                key: entry.key,
                kind: entry.kind,
                locked: entry.disabled
            };
            if (entry.kind === 'toggle') {
                row.subtitle = 'Réglage Spotify lu sur sa page de réglages.';
                row.value = entry.on ? 'ON' : 'OFF';
            } else {
                row.subtitle = 'Réglage Spotify. Un appui passe à : ' + entry.options[(entry.index + 1) % entry.options.length];
                row.value = entry.options[entry.index] || '—';
            }
            return row;
        });
    }

    function apply(key) {
        var found;
        var i;
        if (!onPage() || !/^pref_[a-z]+_[a-z]{5}$/.test(String(key))) return false;
        found = scan();
        for (i = 0; i < found.length; i++) {
            if (found[i].key !== key) continue;
            // The control may have moved or changed since the rows were read: operate nothing rather than another one.
            if (found[i].disabled) return false;
            try {
                found[i].apply(found[i].kind === 'choice' ? (found[i].index + 1) % found[i].options.length : 0);
            } catch (_) {
                return false;
            }
            return true;
        }
        return false;
    }

    window.__sfSpotifyPrefs = { onPage: onPage, rows: rows, apply: apply, url: PREFS_URL };
})();
