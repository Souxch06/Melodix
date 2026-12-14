// Now-playing links test (MOCK page only, NOT a Spotify validation).
// Runs the real STATE_JS extracted from MelodixNativeUi.java against a mock now-playing widget served as open.spotify.com,
// and checks the added link fields (albumHref, artistHrefs, trackHref) and that the earlier fields are unchanged.
// Run: node state_links_test.js   (needs the 'playwright' package and a Chromium; no network). Exit code 1 on any failure.
const fs = require('fs');
const path = require('path');
const { chromium } = require('playwright');

const JAVA = process.env.MELODIX_JAVA || path.join(__dirname, '..', '..', 'src', 'com', 'melodix', 'nativeui', 'MelodixNativeUi.java');
function javaConst(name) {
  const src = fs.readFileSync(JAVA, 'utf8');
  const i = src.indexOf('String ' + name + ' = ');
  if (i < 0) throw new Error('constant not found: ' + name);
  const j = src.indexOf(';\n', i);
  const pieces = [...src.slice(i, j).split('=').slice(1).join('=').matchAll(/"((?:[^"\\]|\\.)*)"|\b(FAV_[A-Z_]+)\b/g)].map(m => m[2] ? javaConst(m[2]) : m[1].replace(/\\(.)/g, '$1'));
  return pieces.join('');
}
const STATE_JS = javaConst('STATE_JS');

const page = (widget) => `<!doctype html><html><body>
<div data-testid="playback-progressbar"><input type="range" value="61000" max="200000"></div>
<button data-testid="control-button-shuffle" aria-checked="true"></button>
<button data-testid="control-button-repeat" aria-checked="mixed"></button>
${widget}
<script>window.track='Titre A';window.artist='Artiste 1, Artiste 2';window.cover='https://i.scdn.co/image/x';window.playing=true;</script>
</body></html>`;
const WIDGET = `<div data-testid="now-playing-widget">
  <a data-testid="cover-art-link" href="/album/AL1"></a>
  <div><a data-testid="context-item-link" href="/album/AL1?highlight=spotify:track:TR1">Titre A</a>
  <a href="/artist/AR1">Artiste 1</a>, <a href="/intl-fr/artist/AR2">Artiste 2</a> <a href="/artist/AR1">Artiste 1</a></div>
  <div><button aria-checked="true"></button></div></div>`;
const WIDGET_TRACK = `<div data-testid="now-playing-widget"><a href="/track/TR9">T</a><a href="/album/AL9">A</a><div><button aria-checked="false"></button></div></div>`;
const OLD = { track: 'Titre A', artist: 'Artiste 1, Artiste 2', cover: 'https://i.scdn.co/image/x', playing: true, pos: 61000, dur: 200000, shuffle: true, repeat: 2 };

(async () => {
  const browser = await chromium.launch();
  const p = await browser.newPage();
  let body = '';
  await p.route('**/*', r => r.fulfill({ status: 200, contentType: 'text/html; charset=utf-8', body }));
  const run = async (url, html) => { body = html; await p.goto(url); return JSON.parse(await p.evaluate(STATE_JS)); };
  let failed = 0;
  const check = (ok, label) => { if (!ok) failed++; console.log(`${ok ? 'PASS' : 'FAIL'} ${label}`); };
  const eq = (a, b) => JSON.stringify(a) === JSON.stringify(b);

  let s = await run('https://open.spotify.com/playlist/P1', page(WIDGET));
  check(s.albumHref === '/album/AL1', `album link read: ${s.albumHref}`);
  check(eq(s.artistHrefs, ['/artist/AR1', '/artist/AR2']), `artist links read, deduplicated, locale prefix dropped: ${JSON.stringify(s.artistHrefs)}`);
  check(s.trackHref === '/track/TR1', `track link from highlight=: ${s.trackHref}`);
  check(Object.keys(OLD).every(k => s[k] === OLD[k]) && s.fav === true && s.host === 'open.spotify.com' && s.path === '/playlist/P1', 'earlier fields unchanged');
  check(eq(Object.keys(s), ['broken', 'host', 'path', 'track', 'artist', 'cover', 'playing', 'pos', 'dur', 'shuffle', 'shuffleRead', 'repeatRead', 'favRead', 'posRead', 'repeat', 'fav', 'albumHref', 'artistHrefs', 'trackHref']), 'fields: the earlier ones in order, the page-health flag (broken) first, then the earlier ones in order, then the three link fields');

  s = await run('https://open.spotify.com/', page(WIDGET_TRACK));
  check(s.trackHref === '/track/TR9' && s.albumHref === '/album/AL9' && eq(s.artistHrefs, []) && s.fav === false, 'direct /track/ link; no artist link gives []');

  s = await run('https://open.spotify.com/', page(''));
  check(s.albumHref === '' && eq(s.artistHrefs, []) && s.trackHref === '' && s.track === 'Titre A', 'no widget: empty links, the rest still read');

  s = await run('https://accounts.spotify.com/login', page(WIDGET));
  check(s.albumHref === '' && eq(s.artistHrefs, []) && s.trackHref === '', 'off open.spotify.com: no links read');

  await browser.close();
  console.log(failed ? `${failed} FAIL` : 'ALL PASS');
  process.exit(failed ? 1 : 0);
})();
