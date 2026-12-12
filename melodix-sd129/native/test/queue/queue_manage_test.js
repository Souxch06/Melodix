// Queue management test (MOCK only, NOT a Spotify validation).
// Runs the real page scripts extracted from MelodixNativeUi.java (CAPS_JS, ENGINE_OP_JS, QUEUE_OP_JS) against a stand-in
// window.Melodix.Platform.PlayerAPI that records every call. Checks: what is offered with and without each API, the exact calls
// and arguments of remove / up / down / clear / play next (as queueOp and addClearQueueButton build them), and that a refusal or a
// track missing from Spotify's queue comes back as a refusal. The getQueue() shape here is an assumption, not Spotify's.
// Run: node queue_manage_test.js   (needs the 'playwright' package and a Chromium; no Spotify, no network)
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
const CAPS_JS = javaConst('CAPS_JS'), ENGINE_OP_JS = javaConst('ENGINE_OP_JS'), QUEUE_OP_JS = javaConst('QUEUE_OP_JS');
const q = JSON.stringify;
// queueOp(action, uri, occ) in MelodixNativeUi.java
const qop = (a, u, n) => QUEUE_OP_JS.replace('__U__', q(u)).replace('__N__', String(n)).replace('__A__', q(a));

let fails = 0;
function check(name, ok, detail) { console.log((ok ? 'ok   ' : 'FAIL ') + name + (ok ? '' : '  ' + detail)); if (!ok) fails++; }

// Queue: A, B, A (the same track twice). 'refuse' makes the edits reject like the engine does.
const STANDIN = (apis, refuse, queued) => `window.__calls=[];window.Melodix={Platform:{PlayerAPI:{}}};var PA=window.Melodix.Platform.PlayerAPI;
var Q=${q(queued || [{ contextTrack: { uri: 'spotify:track:A', uid: 'q0' } }, { contextTrack: { uri: 'spotify:track:B', uid: 'q1' } }, { contextTrack: { uri: 'spotify:track:A', uid: 'q2' } }])};
function rec(n,impl){PA[n]=function(){var a=[].slice.call(arguments);if(n!=='getQueue')window.__calls.push([n,a]);return impl.apply(null,a);};}
var want=${q(apis)},refuse=${q(!!refuse)};function ans(){return refuse?Promise.reject(new Error('refused by test')):Promise.resolve(undefined);}
if(want.indexOf('get')>=0)rec('getQueue',function(){return Promise.resolve({current:null,queued:Q,nextUp:[]});});
['addToQueue','removeFromQueue','reorderQueue','clearQueue','insertIntoQueue'].forEach(function(n){if(want.indexOf(n)>=0)rec(n,ans);});`;

async function op(page, expr) {
  await page.evaluate(ENGINE_OP_JS.replace('__E__', expr));
  for (let i = 0; i < 40; i++) { const r = await page.evaluate('window.__melRes'); if (r) return JSON.parse(r); await new Promise(s => setTimeout(s, 25)); }
  return null;
}
const calls = async (page) => JSON.parse(await page.evaluate('JSON.stringify(window.__calls)'));
const ALL = ['get', 'addToQueue', 'removeFromQueue', 'reorderQueue', 'clearQueue', 'insertIntoQueue'];
const QK = ['queueGet', 'queueRemove', 'queueReorder', 'queueClear', 'queueInsert'];

(async () => {
  const browser = await chromium.launch();
  const page = await browser.newPage();
  await page.setContent('<!doctype html><html><body><main></main></body></html>');

  // 1. No Platform, then a PlayerAPI with addToQueue only: no queue edit offered.
  let caps = JSON.parse(await page.evaluate(CAPS_JS));
  check('no Platform: no queue edit offered', QK.every(k => caps[k] === false), q(caps));
  await page.evaluate(STANDIN(['addToQueue']));
  caps = JSON.parse(await page.evaluate(CAPS_JS));
  check('addToQueue only: remove/reorder/clear/play next not offered', caps.queueAdd && QK.every(k => caps[k] === false), q(caps));

  // 2. Every API: offered, exact calls and arguments.
  await page.evaluate(STANDIN(ALL));
  caps = JSON.parse(await page.evaluate(CAPS_JS));
  check('all queue APIs offered', QK.every(k => caps[k] === true), q(caps));
  const A = { uri: 'spotify:track:A', uid: 'q0' }, B = { uri: 'spotify:track:B', uid: 'q1' }, A2 = { uri: 'spotify:track:A', uid: 'q2' };
  let r = await op(page, qop('remove', 'spotify:track:A', 1));
  check('remove: ok answer', r && r.ok === 1, q(r));
  r = await op(page, qop('up', 'spotify:track:B', 0));
  check('up: ok answer', r && r.ok === 1, q(r));
  r = await op(page, qop('down', 'spotify:track:A', 0));
  check('down: ok answer', r && r.ok === 1, q(r));
  r = await op(page, 'P.PlayerAPI.clearQueue()');
  check('clear: ok answer', r && r.ok === 1, q(r));
  r = await op(page, qop('next', 'spotify:track:N', 0));
  check('play next: ok answer', r && r.ok === 1, q(r));
  check('exact calls and arguments (second copy removed by its uid, neighbours from getQueue)', q(await calls(page)) === q([
    ['removeFromQueue', [[A2]]],
    ['reorderQueue', [[B], { before: A }]],
    ['reorderQueue', [[A], { after: B }]],
    ['clearQueue', []],
    ['insertIntoQueue', [[{ uri: 'spotify:track:N' }], { before: A }]],
  ]), q(await calls(page)));

  // 3. Edges: nothing is called and a refusal is reported.
  await page.evaluate(STANDIN(ALL));
  r = await op(page, qop('up', 'spotify:track:A', 0));
  check('up on the first item: refusal, no call', r && r.ok === 0 && r.e === 'déjà en tête', q(r));
  r = await op(page, qop('down', 'spotify:track:A', 1));
  check('down on the last item: refusal, no call', r && r.ok === 0 && r.e === 'déjà en dernier', q(r));
  r = await op(page, qop('remove', 'spotify:track:GONE', 0));
  check('track no longer in Spotify\'s queue: refusal, no call', r && r.ok === 0 && r.e === 'titre absent de la file', q(r));
  check('no edit call made for the refused edges', (await calls(page)).length === 0, q(await calls(page)));
  await page.evaluate(STANDIN(ALL, false, []));
  r = await op(page, qop('next', 'spotify:track:N', 0));
  check('play next on an empty queue: addToQueue', r && r.ok === 1 && q(await calls(page)) === q([['addToQueue', [[{ uri: 'spotify:track:N' }]]]]), q(await calls(page)));

  // 4. The engine refuses: a refusal with its message, never a success.
  await page.evaluate(STANDIN(ALL, true));
  for (const [name, expr] of [['remove', qop('remove', 'spotify:track:B', 0)], ['up', qop('up', 'spotify:track:B', 0)], ['clear', 'P.PlayerAPI.clearQueue()'], ['play next', qop('next', 'spotify:track:N', 0)]]) {
    r = await op(page, expr);
    check(name + ' refused: reported as refusal', r && r.ok === 0 && r.e === 'refused by test', q(r));
  }

  // 5. An absent function called anyway: refusal.
  await page.evaluate(STANDIN(['get']));
  r = await op(page, qop('remove', 'spotify:track:B', 0));
  check('removeFromQueue absent: refusal, not success', r && r.ok === 0, q(r));

  await browser.close();
  console.log(fails ? fails + ' failure(s)' : 'all passed');
  process.exit(fails ? 1 : 0);
})().catch(e => { console.error(e); process.exit(1); });
