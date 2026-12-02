'use strict';
// The mirror of Spotify's own preferences page (assets/spotify_prefs_mirror.js), on a simulated page (jsdom):
// fixtures, not Spotify data. It checks what is read, which keys the native side receives, and what a tap operates.
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const test = require('node:test');
const { JSDOM } = require('jsdom');

const root = path.resolve(__dirname, '..');
const source = fs.readFileSync(path.join(root, 'assets/spotify_prefs_mirror.js'), 'utf8');
// The native bridge accepts spotify:settings: followed by lowercase letters and underscores only.
const SHELL_KEY = /^pref_[a-z]+_[a-z]{5}$/;

const PAGE = `<!doctype html><html><body>
<div id="sf-native-ui"><input type="checkbox" id="own"><label for="own">Melodix own switch</label></div>
<main>
  <h1>Réglages</h1>
  <h2>Lecture</h2>
  <div><input type="checkbox" id="autoplay" checked><label for="autoplay">Lecture automatique</label></div>
  <div><button role="switch" aria-checked="false" aria-label="Normaliser le volume"></button></div>
  <div><span id="xf">Fondu enchaîné</span><button role="switch" aria-checked="true" aria-labelledby="xf"></button></div>
  <div><button role="switch" aria-checked="true" aria-disabled="true" aria-label="Réglage verrouillé"></button></div>
  <h2>Qualité</h2>
  <label for="q">Qualité du streaming</label>
  <select id="q"><option value="auto">Automatique</option><option value="low">Basse</option><option value="high" selected>Haute</option></select>
  <fieldset><legend>Contenu explicite</legend>
    <label><input type="radio" name="expl" value="a" checked> Autoriser</label>
    <label><input type="radio" name="expl" value="b"> Bloquer</label>
  </fieldset>
  <h2>Compte</h2>
  <input type="text" id="mail" value="private.person@example.com" aria-label="Adresse e-mail">
  <input type="password" id="pw" value="hunter2" aria-label="Mot de passe">
</main></body></html>`;

function load(url, html) {
  const dom = new JSDOM(html || PAGE, { url, runScripts: 'outside-only', pretendToBeVisual: true });
  const w = dom.window;
  w.eval(source);
  return { w, mirror: w.__sfSpotifyPrefs, doc: w.document };
}

test('on the preferences page every switch, list and radio group is read, with its section', () => {
  const t = load('https://open.spotify.com/preferences');
  assert.equal(t.mirror.onPage(), true);
  const byTitle = Object.fromEntries(t.mirror.rows().map((r) => [r.title, r]));
  assert.equal(byTitle['Lecture automatique'].value, 'ON');
  assert.equal(byTitle['Lecture automatique'].section, 'Spotify · Lecture');
  assert.equal(byTitle['Lecture automatique'].kind, 'toggle');
  assert.equal(byTitle['Normaliser le volume'].value, 'OFF');
  assert.equal(byTitle['Fondu enchaîné'].value, 'ON', 'a label given by aria-labelledby is used');
  assert.equal(byTitle['Qualité du streaming'].value, 'Haute');
  assert.equal(byTitle['Qualité du streaming'].kind, 'choice');
  assert.equal(byTitle['Qualité du streaming'].section, 'Spotify · Qualité');
  assert.equal(byTitle['Contenu explicite'].value, 'Autoriser');
  assert.match(byTitle['Contenu explicite'].subtitle, /Bloquer/);
});

test('every key sent to the native side has the shell form (letters and underscores only) and is unique', () => {
  const t = load('https://open.spotify.com/preferences');
  const keys = t.mirror.rows().map((r) => r.key);
  assert.ok(keys.length >= 6);
  for (const key of keys) assert.match(key, SHELL_KEY, key);
  assert.equal(new Set(keys).size, keys.length);
  for (const key of keys) assert.match('spotify:settings:' + key, /^spotify:settings:[a-z_]+$/);
});

test('text fields, passwords and the shell\'s own interface are never read', () => {
  const t = load('https://open.spotify.com/preferences');
  const text = JSON.stringify(t.mirror.rows());
  assert.doesNotMatch(text, /private\.person|hunter2|Adresse e-mail|Mot de passe|Melodix own switch/);
});

test('a locked control is shown as locked and cannot be operated', () => {
  const t = load('https://open.spotify.com/preferences');
  const locked = t.mirror.rows().find((r) => r.title === 'Réglage verrouillé');
  assert.ok(locked);
  assert.equal(locked.locked, true);
  assert.equal(t.mirror.apply(locked.key), false);
});

test('a tap on a switch clicks the page\'s own control and the next rows show the new state', () => {
  const t = load('https://open.spotify.com/preferences');
  const sw = t.doc.querySelector('[aria-label="Normaliser le volume"]');
  sw.addEventListener('click', () => sw.setAttribute('aria-checked', sw.getAttribute('aria-checked') === 'true' ? 'false' : 'true'));
  const row = t.mirror.rows().find((r) => r.title === 'Normaliser le volume');
  assert.equal(t.mirror.apply(row.key), true);
  assert.equal(t.mirror.rows().find((r) => r.title === 'Normaliser le volume').value, 'ON');
});

test('a tap on a checkbox toggles it', () => {
  const t = load('https://open.spotify.com/preferences');
  const row = t.mirror.rows().find((r) => r.title === 'Lecture automatique');
  assert.equal(t.mirror.apply(row.key), true);
  assert.equal(t.doc.getElementById('autoplay').checked, false);
  assert.equal(t.mirror.rows().find((r) => r.title === 'Lecture automatique').value, 'OFF');
});

test('a tap on a list moves to the next option, tells the page with a change event, and wraps around', () => {
  const t = load('https://open.spotify.com/preferences');
  const q = t.doc.getElementById('q');
  let changes = 0;
  q.addEventListener('change', () => { changes += 1; });
  const row = t.mirror.rows().find((r) => r.title === 'Qualité du streaming');
  assert.equal(q.value, 'high');
  assert.equal(t.mirror.apply(row.key), true);
  assert.equal(q.value, 'auto', 'after the last option the list wraps to the first');
  assert.equal(changes, 1);
  assert.equal(t.mirror.rows().find((r) => r.title === 'Qualité du streaming').value, 'Automatique');
});

test('a tap on a radio group selects the next radio', () => {
  const t = load('https://open.spotify.com/preferences');
  const row = t.mirror.rows().find((r) => r.title === 'Contenu explicite');
  assert.equal(t.mirror.apply(row.key), true);
  assert.equal(t.doc.querySelector('input[value="b"]').checked, true);
  assert.equal(t.mirror.rows().find((r) => r.title === 'Contenu explicite').value, 'Bloquer');
});

test('a stale key is refused and nothing is operated', () => {
  const t = load('https://open.spotify.com/preferences');
  const row = t.mirror.rows().find((r) => r.title === 'Lecture automatique');
  // Spotify re-labels the control between the rows being read and the tap.
  t.doc.querySelector('label[for="autoplay"]').textContent = 'Autre réglage';
  assert.equal(t.mirror.apply(row.key), false);
  assert.equal(t.doc.getElementById('autoplay').checked, true);
});

test('keys that are not of the mirror\'s form are refused', () => {
  const t = load('https://open.spotify.com/preferences');
  for (const key of ['', 'logout', 'pref_a', 'pref_a_b', 'pref_a_bcdef1', '../x', null, undefined]) {
    assert.equal(t.mirror.apply(key), false, String(key));
  }
});

test('off the preferences page nothing is read and nothing is operated', () => {
  const t = load('https://open.spotify.com/');
  assert.equal(t.mirror.onPage(), false);
  assert.equal(t.mirror.rows().length, 0);
  assert.equal(t.mirror.apply('pref_a_abcde'), false);
  assert.equal(t.mirror.url, 'https://open.spotify.com/preferences');
});

test('a localized preferences path is recognised, and a look-alike is not', () => {
  assert.equal(load('https://open.spotify.com/intl-fr/preferences').mirror.onPage(), true);
  assert.equal(load('https://open.spotify.com/preferences/').mirror.onPage(), true);
  assert.equal(load('https://open.spotify.com/preferences/account').mirror.onPage(), false);
  assert.equal(load('https://open.spotify.com/playlist/preferences').mirror.onPage(), false);
});

test('an empty preferences page gives no rows', () => {
  const t = load('https://open.spotify.com/preferences', '<!doctype html><html><body><main><h1>Réglages</h1></main></body></html>');
  assert.equal(t.mirror.rows().length, 0);
});

test('the list is capped', () => {
  const boxes = Array.from({ length: 90 }, (_, i) => `<div><input type="checkbox" id="c${i}"><label for="c${i}">Réglage ${i}</label></div>`).join('');
  const t = load('https://open.spotify.com/preferences', `<!doctype html><html><body><main><h2>Tout</h2>${boxes}</main></body></html>`);
  assert.equal(t.mirror.rows().length, 60);
});

test('loading the script twice keeps the first instance', () => {
  const t = load('https://open.spotify.com/preferences');
  const first = t.w.__sfSpotifyPrefs;
  t.w.eval(source);
  assert.strictEqual(t.w.__sfSpotifyPrefs, first);
});

test('the script holds no token, request or hard-coded Spotify setting', () => {
  assert.doesNotMatch(source, /fetch\(|XMLHttpRequest|Authorization|access_token|get_access_token|localStorage|document\.cookie/);
  for (const key of ['audio_quality', 'normalize_volume', 'data_saver', 'gapless', 'explicit', 'crossfade']) {
    assert.doesNotMatch(source, new RegExp(key), key);
  }
});

test('the script is small and parses', () => {
  assert.ok(Buffer.byteLength(source) < 16 * 1024, 'one evaluation, far below the 108867-byte shell limit');
  assert.doesNotThrow(() => new Function(source));
});
