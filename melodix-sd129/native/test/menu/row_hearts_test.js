// Row hearts test (MOCK only, NOT a Spotify validation). Real CAPS_JS / ENGINE_OP_JS from MelodixNativeUi.java against a stand-in
// LibraryAPI. The expressions are the ones queryChunks / heartButton build. Checks batching by 50, exact calls, refusal, absence.
// Run: node row_hearts_test.js (needs 'playwright' and a Chromium)
const fs = require('fs'), path = require('path');
const { chromium } = require('playwright');
const JAVA = process.env.MELODIX_JAVA || path.join(__dirname, '..', '..', 'src', 'com', 'melodix', 'nativeui', 'MelodixNativeUi.java');
function javaConst(name) {
  const src = fs.readFileSync(JAVA, 'utf8'), i = src.indexOf('String ' + name + ' = '), j = src.indexOf(';\n', i);
  return [...src.slice(i, j).split('=').slice(1).join('=').matchAll(/"((?:[^"\\]|\\.)*)"/g)].map(m => m[1]).join('').replace(/\\(.)/g, '$1');
}
const CAPS_JS = javaConst('CAPS_JS'), ENGINE_OP_JS = javaConst('ENGINE_OP_JS'), q = JSON.stringify;
let fails = 0;
function check(n, ok, d) { console.log((ok ? 'ok   ' : 'FAIL ') + n + (ok ? '' : '  ' + d)); if (!ok) fails++; }
async function op(page, expr) {
  await page.evaluate(ENGINE_OP_JS.replace('__E__', expr));
  for (let i = 0; i < 40; i++) { const r = await page.evaluate('window.__melRes'); if (r) return JSON.parse(r); await new Promise(s => setTimeout(s, 25)); }
  return null;
}
const containsExpr = us => 'P.LibraryAPI.contains(' + us.map(q).join(',') + ')';
(async () => {
  const browser = await chromium.launch(), page = await browser.newPage();
  await page.setContent('<html><body></body></html>');
  let caps = JSON.parse(await page.evaluate(CAPS_JS));
  check('absent: no libContains, so no hearts', !caps.libContains, q(caps));
  await page.evaluate(`window.__calls=[];window.Melodix={Platform:{LibraryAPI:{
    contains:function(){var a=[].slice.call(arguments);__calls.push(['contains',a]);return Promise.resolve(a.map(function(u){return /[02468]$/.test(u);}));},
    add:function(o){__calls.push(['add',o]);return Promise.reject(new Error('refused by test'));},
    remove:function(o){__calls.push(['remove',o]);return Promise.resolve();}}}};`);
  caps = JSON.parse(await page.evaluate(CAPS_JS));
  check('present: contains/add/remove detected', caps.libContains && caps.libAdd && caps.libRemove, q(caps));
  const uris = Array.from({ length: 120 }, (_, i) => 'spotify:track:T' + i);
  const chunks = [uris.slice(0, 50), uris.slice(50, 100), uris.slice(100)]; // what chunk(uris,50) yields
  const answers = [];
  for (const c of chunks) { const r = await op(page, containsExpr(c)); answers.push(r); }
  check('3 batched contains calls, one per chunk of <=50', answers.every(r => r && r.ok === 1) && answers.map(r => r.v.length).join() === '50,50,20', q(answers.map(r => r && r.v && r.v.length)));
  let calls = JSON.parse(await page.evaluate('JSON.stringify(__calls)'));
  check('exact calls: variadic uris in order', calls.length === 3 && q(calls[0][1]) === q(chunks[0]) && q(calls[2][1]) === q(chunks[2]), q(calls.map(c => c[1].length)));
  check('answer positions match uris', answers[0].v[0] === true && answers[0].v[1] === false, q(answers[0].v.slice(0, 2)));
  await page.evaluate('__calls.length=0');
  let r = await op(page, 'P.LibraryAPI.add({uris:[' + q(uris[1]) + ']})');
  check('add refused: refusal with engine message (state unchanged)', r && r.ok === 0 && r.e === 'refused by test', q(r));
  r = await op(page, 'P.LibraryAPI.remove({uris:[' + q(uris[0]) + ']})');
  check('remove: ok answer', r && r.ok === 1, q(r));
  calls = JSON.parse(await page.evaluate('JSON.stringify(__calls)'));
  check('toggle calls exact', q(calls) === q([['add', { uris: [uris[1]] }], ['remove', { uris: [uris[0]] }]]), q(calls));
  await browser.close();
  console.log(fails ? fails + ' failure(s)' : 'all passed'); process.exit(fails ? 1 : 0);
})().catch(e => { console.error(e); process.exit(1); });
