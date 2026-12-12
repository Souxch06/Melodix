// Playlist-edit test (MOCK only, NOT a Spotify validation). Runs the real CAPS_JS and OWNER_JS from MelodixNativeUi.java against a
// stand-in window.Melodix.Platform: which edit APIs are detected, nothing offered when absent, ownership gate, exact calls
// (the expressions addEditRows builds) and a refusal reported as refusal. Run: node playlist_edit_test.js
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
const CAPS_JS = javaConst('CAPS_JS'), ENGINE_OP_JS = javaConst('ENGINE_OP_JS'), OWNER_JS = javaConst('OWNER_JS');
const q = JSON.stringify;
let fails = 0;
function check(n, ok, d) { console.log((ok ? 'ok   ' : 'FAIL ') + n + (ok ? '' : '  ' + d)); if (!ok) fails++; }
const PAGE = (owner) => `<!doctype html><html><body><a data-testid="user-widget-link" href="/user/me">Moi</a><main><a href="/user/${owner}?si=1">Owner</a></main></body></html>`;
const STANDIN = (list) => `window.__calls=[];window.Melodix={Platform:{}};
${q(list)}.forEach(function(s){var p=s.split('.');var P=window.Melodix.Platform;P[p[0]]=P[p[0]]||{};
P[p[0]][p[1]]=function(){var a=[].slice.call(arguments);window.__calls.push([s,a]);return a[1]==='refuse'?Promise.reject(new Error('refused by test')):Promise.resolve(undefined);};});`;
async function op(page, expr) {
  await page.evaluate(ENGINE_OP_JS.replace('__E__', expr));
  for (let i = 0; i < 40; i++) { const r = await page.evaluate('window.__melRes'); if (r) return JSON.parse(r); await new Promise(s => setTimeout(s, 25)); }
  return null;
}
(async () => {
  const browser = await chromium.launch();
  const page = await browser.newPage();
  await page.setContent(PAGE('me'));
  let c = JSON.parse(await page.evaluate(CAPS_JS));
  check('no Platform: no edit API', !c.plRemove && !c.plRename && !c.plDesc && !c.plDelete, q(c));
  await page.evaluate(STANDIN(['PlaylistAPI.add']));
  c = JSON.parse(await page.evaluate(CAPS_JS));
  check('add only: no edit API offered', !c.plRemove && !c.plRename && !c.plDelete && c.plAdd, q(c));
  await page.evaluate(STANDIN(['PlaylistAPI.removeTracks', 'RootlistAPI.rename', 'PlaylistAPI.setDescription', 'LibraryAPI.remove']));
  c = JSON.parse(await page.evaluate(CAPS_JS));
  check('alternative names detected', c.plRemove === 'PlaylistAPI.removeTracks' && c.plRename === 'RootlistAPI.rename' && c.plDesc === 'PlaylistAPI.setDescription' && c.plDelete === 'LibraryAPI.remove', q(c));
  await page.evaluate(STANDIN(['PlaylistAPI.remove', 'PlaylistAPI.rename', 'RootlistAPI.removePlaylist', 'RootlistAPI.remove']));
  c = JSON.parse(await page.evaluate(CAPS_JS));
  check('first candidate wins', c.plRemove === 'PlaylistAPI.remove' && c.plRename === 'PlaylistAPI.rename' && c.plDelete === 'RootlistAPI.removePlaylist', q(c));

  check('owner page: gate open', (await page.evaluate(OWNER_JS)) === 1, '');
  await page.setContent(PAGE('someoneelse'));
  check('foreign playlist: gate closed', (await page.evaluate(OWNER_JS)) === 0, '');
  await page.setContent('<main></main>');
  check('no owner link: gate closed', (await page.evaluate(OWNER_JS)) === 0, '');

  await page.evaluate(STANDIN(['PlaylistAPI.remove', 'PlaylistAPI.rename', 'RootlistAPI.removePlaylist']));
  const pl = 'spotify:playlist:P1', t = 'spotify:track:T1';
  let r = await op(page, 'P.PlaylistAPI.remove(' + q(pl) + ',[{uri:' + q(t) + '}])');
  check('remove ok', r && r.ok === 1, q(r));
  r = await op(page, 'P.PlaylistAPI.rename(' + q(pl) + ',' + q('Nouveau') + ')');
  check('rename ok', r && r.ok === 1, q(r));
  r = await op(page, 'P.RootlistAPI.removePlaylist(' + q(pl) + ')');
  check('delete ok', r && r.ok === 1, q(r));
  r = await op(page, 'P.PlaylistAPI.rename(' + q(pl) + ',' + q('refuse') + ')');
  check('refusal shown as refusal', r && r.ok === 0 && r.e === 'refused by test', q(r));
  const calls = JSON.parse(await page.evaluate('JSON.stringify(window.__calls)'));
  const want = [['PlaylistAPI.remove', [pl, [{ uri: t }]]], ['PlaylistAPI.rename', [pl, 'Nouveau']], ['RootlistAPI.removePlaylist', [pl]], ['PlaylistAPI.rename', [pl, 'refuse']]];
  check('exact calls and arguments', q(calls) === q(want), q(calls));
  await browser.close();
  console.log(fails ? fails + ' failure(s)' : 'all passed');
  process.exit(fails ? 1 : 0);
})().catch(e => { console.error(e); process.exit(1); });
