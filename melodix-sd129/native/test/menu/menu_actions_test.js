// Context-menu actions test (MOCK only, NOT a Spotify validation).
// Runs the real page scripts of the context menu, extracted from MelodixNativeUi.java (CAPS_JS, ENGINE_OP_JS, TRACK_LINKS_JS),
// against a local page with a stand-in window.Melodix.Platform that records every call. Checks: what is offered with and
// without each API, the exact calls and arguments, that an engine refusal comes back as a refusal, and the album/artist links
// read from a track row. The engine expressions below are the ones addManageRows/addToPlaylistRow build. Exit code 1 on failure.
// Run: node menu_actions_test.js   (needs the 'playwright' package and a Chromium; no Spotify, no network)
const fs = require('fs');
const path = require('path');
const { chromium } = require('playwright');

const JAVA = process.env.MELODIX_JAVA || path.join(__dirname, '..', '..', 'src', 'com', 'melodix', 'nativeui', 'MelodixNativeUi.java');
function javaConst(name) {
  const src = fs.readFileSync(JAVA, 'utf8');
  const i = src.indexOf('String ' + name + ' = ');
  if (i < 0) throw new Error('constant not found: ' + name);
  const j = src.indexOf(';\n', i);
  const pieces = [...src.slice(i, j).split('=').slice(1).join('=').matchAll(/"((?:[^"\\]|\\.)*)"/g)].map(m => m[1]);
  return pieces.join('').replace(/\\(.)/g, '$1');
}
const CAPS_JS = javaConst('CAPS_JS'), ENGINE_OP_JS = javaConst('ENGINE_OP_JS'), TRACK_LINKS_JS = javaConst('TRACK_LINKS_JS');
const q = JSON.stringify; // JSONObject.quote for these plain strings

let fails = 0;
function check(name, ok, detail) { console.log((ok ? 'ok   ' : 'FAIL ') + name + (ok ? '' : '  ' + detail)); if (!ok) fails++; }

const PAGE = `<!doctype html><html><body><main>
<div data-testid="tracklist-row"><a href="/track/T1">Titre 1</a><a href="/artist/A1?si=x">Artiste Un</a><a href="/artist/A2">Artiste Deux</a><a href="/album/B1">Album Un</a></div>
<div role="row"><a href="/track/T2">Titre 2</a></div>
</main></body></html>`;

// Stand-in Platform: every function records [api, name, args]; 'refuse' makes add reject like the engine does.
const STANDIN = (apis) => `window.__calls=[];window.Melodix={Platform:{}};var saved={'spotify:track:T1':true};
function rec(api,n,impl){window.Melodix.Platform[api]=window.Melodix.Platform[api]||{};window.Melodix.Platform[api][n]=function(){var a=[].slice.call(arguments);window.__calls.push([api,n,a]);return impl.apply(null,a);};}
var want=${q(apis)};
if(want.indexOf('lib')>=0){rec('LibraryAPI','contains',function(u){return Promise.resolve([!!saved[u]]);});
 rec('LibraryAPI','add',function(o){return Promise.reject(new Error('refused by test'));});
 rec('LibraryAPI','remove',function(o){return Promise.resolve(undefined);});}
if(want.indexOf('queue')>=0)rec('PlayerAPI','addToQueue',function(){return Promise.resolve(undefined);});
if(want.indexOf('pl')>=0){rec('PlaylistAPI','add',function(){return Promise.resolve(undefined);});rec('RootlistAPI','createPlaylist',function(){return Promise.resolve('spotify:playlist:NEW');});}`;

async function op(page, expr) {
  await page.evaluate(ENGINE_OP_JS.replace('__E__', expr));
  for (let i = 0; i < 40; i++) { const r = await page.evaluate('window.__melRes'); if (r) return JSON.parse(r); await new Promise(s => setTimeout(s, 25)); }
  return null;
}

(async () => {
  const browser = await chromium.launch();
  const page = await browser.newPage();
  await page.setContent(PAGE);

  // 1. No Platform at all: nothing is offered.
  let caps = JSON.parse(await page.evaluate(CAPS_JS));
  check('no Platform: nothing offered', !caps.platform && !caps.libAdd && !caps.queueAdd && !caps.plAdd && !caps.plCreate && !caps.libContains, q(caps));

  // 2. Platform with only the library API: queue and playlist rows are not offered.
  await page.evaluate(STANDIN(['lib']));
  caps = JSON.parse(await page.evaluate(CAPS_JS));
  check('library only: library offered, queue/playlist not', caps.libAdd && caps.libRemove && caps.libContains && !caps.queueAdd && !caps.plAdd && !caps.plCreate, q(caps));

  // 3. Every API: exact calls and answers.
  await page.evaluate(STANDIN(['lib', 'queue', 'pl']));
  caps = JSON.parse(await page.evaluate(CAPS_JS));
  check('all APIs offered', caps.libAdd && caps.queueAdd && caps.plAdd && caps.plCreate, q(caps));
  const u = 'spotify:track:T1';
  let r = await op(page, 'P.PlayerAPI.addToQueue([{uri:' + q(u) + '}])');
  check('queue: ok answer', r && r.ok === 1, q(r));
  r = await op(page, 'P.LibraryAPI.contains(' + q(u) + ')');
  check('contains: engine answer passed back', r && r.ok === 1 && q(r.v) === '[true]', q(r));
  r = await op(page, 'P.LibraryAPI.remove({uris:[' + q(u) + ']})');
  check('remove: ok answer', r && r.ok === 1, q(r));
  r = await op(page, 'P.LibraryAPI.add({uris:[' + q(u) + ']})');
  check('add refused: reported as refusal with the engine message', r && r.ok === 0 && r.e === 'refused by test', q(r));
  r = await op(page, 'P.PlaylistAPI.add(' + q('spotify:playlist:P1') + ',[' + q(u) + '],{})');
  check('playlist add: ok answer', r && r.ok === 1, q(r));
  r = await op(page, 'P.RootlistAPI.createPlaylist(' + q('Ma liste') + ')');
  check('create playlist: value passed back', r && r.ok === 1 && r.v === 'spotify:playlist:NEW', q(r));
  const calls = JSON.parse(await page.evaluate('JSON.stringify(window.__calls)'));
  const want = [
    ['PlayerAPI', 'addToQueue', [[{ uri: u }]]],
    ['LibraryAPI', 'contains', [u]],
    ['LibraryAPI', 'remove', [{ uris: [u] }]],
    ['LibraryAPI', 'add', [{ uris: [u] }]],
    ['PlaylistAPI', 'add', ['spotify:playlist:P1', [u], {}]],
    ['RootlistAPI', 'createPlaylist', ['Ma liste']],
  ];
  check('exact calls and arguments', q(calls) === q(want), q(calls));

  // 4. A missing function throws inside the engine call: a refusal, never a success.
  await page.evaluate(STANDIN([]));
  r = await op(page, 'P.PlayerAPI.addToQueue([{uri:' + q(u) + '}])');
  check('absent API called anyway: refusal, not success', r && r.ok === 0, q(r));

  // 5. Album / artist links of a track row.
  let l = JSON.parse(await page.evaluate(TRACK_LINKS_JS.replace('__H__', q('/track/T1'))));
  check('track row: album link', l.album && l.album.h === '/album/B1' && l.album.t === 'Album Un', q(l));
  check('track row: artist links (query stripped)', q(l.artists) === q([{ h: '/artist/A1', t: 'Artiste Un' }, { h: '/artist/A2', t: 'Artiste Deux' }]), q(l));
  l = JSON.parse(await page.evaluate(TRACK_LINKS_JS.replace('__H__', q('/track/T2'))));
  check('row without links: nothing offered', l.album === null && l.artists.length === 0, q(l));
  l = JSON.parse(await page.evaluate(TRACK_LINKS_JS.replace('__H__', q('/track/NOPE'))));
  check('track not on the page: nothing offered', !l.album && !l.artists, q(l));

  await browser.close();
  console.log(fails ? fails + ' failure(s)' : 'all passed');
  process.exit(fails ? 1 : 0);
})().catch(e => { console.error(e); process.exit(1); });
