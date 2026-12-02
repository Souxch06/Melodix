'use strict';
// Replays the scripts that the native side really builds (SpotifyPrefsMirror, in Java) on a simulated preferences page.
// Needs a JDK and an Android framework jar (for org.json): set MELODIX_ANDROID_JAR, otherwise the test is skipped.
const assert = require('node:assert/strict');
const { execFileSync } = require('node:child_process');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const test = require('node:test');
const { JSDOM } = require('jsdom');

const root = path.resolve(__dirname, '..');
const androidJar = process.env.MELODIX_ANDROID_JAR || '';
const skip = !androidJar || !fs.existsSync(androidJar) ? 'MELODIX_ANDROID_JAR is not set: the Java side is not built here' : false;
const mirrorPath = path.join(root, 'assets/spotify_prefs_mirror.js');

const PAGE = `<!doctype html><html><body><main>
  <h2>Lecture</h2>
  <div><input type="checkbox" id="autoplay" checked><label for="autoplay">Lecture automatique</label></div>
  <label for="q">Qualité du streaming</label>
  <select id="q"><option value="auto">Automatique</option><option value="high" selected>Haute</option></select>
</main></body></html>`;

let classes;
function build() {
  if (classes) return classes;
  classes = fs.mkdtempSync(path.join(os.tmpdir(), 'mirror-java-'));
  execFileSync('javac', ['-encoding', 'UTF-8', '--release', '8', '-nowarn', '-cp', androidJar, '-d', classes,
    path.join(root, 'bridge/src/com/melodix/bridge/SpotifyPrefsMirror.java'),
    path.join(root, 'bridge/test/com/melodix/bridge/SpotifyPrefsMirrorTest.java')], { stdio: 'pipe' });
  return classes;
}
const java = (args) => execFileSync('java', ['-cp', `${build()}${path.delimiter}${androidJar}`,
  'com.melodix.bridge.SpotifyPrefsMirrorTest', ...args], { encoding: 'utf8', stdio: ['ignore', 'pipe', 'pipe'] });

function page(url) {
  const dom = new JSDOM(PAGE, { url, runScripts: 'outside-only' });
  return dom.window;
}

test('the Java unit checks pass', { skip }, () => {
  assert.match(java([]), /all passed/);
});

test('the reading script built by Java, run on the page, answers in the form Java reads', { skip }, () => {
  const out = fs.mkdtempSync(path.join(os.tmpdir(), 'mirror-emit-'));
  java(['--emit', out, mirrorPath]);
  const w = page('https://open.spotify.com/preferences');
  const raw = JSON.stringify(w.eval(fs.readFileSync(path.join(out, 'rows.js'), 'utf8'))); // evaluateJavascript hands back JSON
  const answer = JSON.parse(JSON.parse(raw));
  assert.equal(answer.page, true);
  assert.deepEqual(answer.rows.map((r) => r.title), ['Lecture automatique', 'Qualité du streaming']);
  for (const r of answer.rows) assert.match(r.key, /^pref_[a-z]+_[a-z]{5}$/);
});

test('the apply script built by Java operates the control, and refuses a key that is not one', { skip }, () => {
  const out = fs.mkdtempSync(path.join(os.tmpdir(), 'mirror-emit-'));
  java(['--emit', out, mirrorPath]);
  const w = page('https://open.spotify.com/preferences');
  const answer = JSON.parse(w.eval(fs.readFileSync(path.join(out, 'rows.js'), 'utf8')));
  const key = answer.rows.find((r) => r.title === 'Lecture automatique').key;
  const script = java(['--apply-script', mirrorPath, key]);
  assert.equal(w.eval(script), 'ok');
  assert.equal(w.document.getElementById('autoplay').checked, false);
  assert.throws(() => java(['--apply-script', mirrorPath, "x');alert(1);('"]), /not a mirror key/);
});

test('the open script built by Java asks the native loader for the preferences page and nothing else', { skip }, () => {
  const out = fs.mkdtempSync(path.join(os.tmpdir(), 'mirror-emit-'));
  java(['--emit', out, mirrorPath]);
  const w = page('https://open.spotify.com/');
  const loaded = [];
  w.AndBridge = { loadWebPlayerUrl: (u) => loaded.push(u) };
  assert.equal(w.eval(fs.readFileSync(path.join(out, 'open.js'), 'utf8')), 'ok');
  assert.deepEqual(loaded, ['https://open.spotify.com/preferences']);
  const bare = page('https://open.spotify.com/');
  assert.equal(bare.eval(fs.readFileSync(path.join(out, 'open.js'), 'utf8')), 'missing');
});
