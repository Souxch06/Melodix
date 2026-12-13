// Web preferences bridge bench (MOCK fixtures in this file, NOT a Spotify validation: the real open.spotify.com/preferences markup is not known here).
// Runs WEBPREFS_JS / LOGOUT_*_JS / PROFILE_JS extracted from MelodixNativeUi.java on several plausible pages: reads switches and a select by their
// label text, sets them, reports "absent" controls and an unreadable page. Exit code 1 on failure.
// Run: node web_prefs_test.js   (needs 'playwright' and a Chromium; no Spotify, no account, no network)
const fs = require('fs');
const path = require('path');
const { chromium } = require('playwright');

const JAVA = process.env.MELODIX_JAVA || path.join(__dirname, '..', '..', 'src', 'com', 'melodix', 'nativeui', 'MelodixNativeUi.java');
function javaConst(src, name) {
  const i = src.indexOf('String ' + name + ' = ');
  if (i < 0) throw new Error('constant not found: ' + name);
  const j = src.indexOf(';\n', i);
  const pieces = [...src.slice(i, j).split('=').slice(1).join('=').matchAll(/"((?:[^"\\]|\\.)*)"/g)].map(m => m[1]);
  return pieces.join('').replace(/\\(.)/g, '$1');
}
const src = fs.readFileSync(JAVA, 'utf8');
const WEB = javaConst(src, 'WEBPREFS_JS'), OPEN = javaConst(src, 'LOGOUT_OPEN_JS'), CLICK = javaConst(src, 'LOGOUT_CLICK_JS'), PROFILE = javaConst(src, 'PROFILE_JS');
const call = (op, key, val) => `(${WEB})(${JSON.stringify(op)},${JSON.stringify(key)},${JSON.stringify(val)})`;

const page = body => `<!doctype html><meta charset=utf-8><body><main>${body}</main></body>`;
// A: French page, <label for> + checkbox inputs, <select> with options
const A = page(`
  <div><label for="e">Contenu explicite</label><span>Autoriser la lecture de contenu explicite</span><input id="e" type="checkbox" checked></div>
  <div><label for="a">Lecture automatique</label><input id="a" type="checkbox"></div>
  <div><label for="n">Normaliser le volume</label><input id="n" type="checkbox"></div>
  <div><label for="q">Qualité du flux</label><select id="q"><option value="auto">Automatique</option><option value="normal" selected>Normale</option><option value="high">Élevée</option></select></div>
  <div><label for="l">Langue</label><select id="l"><option value="fr" selected>Français</option><option value="en">English</option></select></div>`);
// B: English page, role=switch buttons with aria-label and aria-checked toggled by click
const B = page(`
  <div><button id="e" role="switch" aria-checked="false" aria-label="Explicit content"></button></div>
  <div><button id="c" role="switch" aria-checked="true" aria-label="Crossfade songs"></button></div>
  <div><button id="g" role="switch" aria-checked="false"><span>Gapless playback</span></button></div>
  <script>document.querySelectorAll('[role=switch]').forEach(b=>b.addEventListener('click',()=>b.setAttribute('aria-checked',b.getAttribute('aria-checked')==='true'?'false':'true')));</script>`);
// C: preferences page without any control we know (only a heading)
const C = page('<h1>Préférences</h1><p>Rien ici</p>');
// D: not the preferences page at all (home)
const D = page('<input type="checkbox" aria-label="Contenu explicite">');
const MENU = page(`<a data-testid="user-widget-link" href="/user/abc?si=1" aria-label="Ana B">avatar</a>
  <script>document.querySelector('[data-testid=user-widget-link]').addEventListener('click',e=>{e.preventDefault();var m=document.createElement('ul');m.innerHTML='<li role=menuitem>Compte</li><li role=menuitem>Se déconnecter</li>';m.lastChild.addEventListener('click',()=>{window.__out=1});document.body.appendChild(m);});</script>`);
const MENU_ID = page(`<button data-testid="user-widget-link">x</button><button data-testid="user-widget-dropdown-logout" onclick="window.__out=1">Quitter</button>`);

(async () => {
  const browser = await chromium.launch();
  const p = await browser.newPage();
  let failed = 0;
  const check = (ok, what, extra) => { if (!ok) failed++; console.log(`${ok ? 'PASS' : 'FAIL'} ${what}${ok ? '' : ' ' + (extra || '')}`); };
  const open = async (url, html) => { await p.route('http://sp.test/**', r => r.fulfill({ status: 200, contentType: 'text/html; charset=utf-8', body: html })); await p.goto(url); await p.unroute('http://sp.test/**'); };
  const run = async js => JSON.parse(await p.evaluate(js));

  await open('http://sp.test/preferences', A);
  let r = await run(call('read', '', ''));
  check(r.ready && r.v.explicit.on === true && r.v.autoplay.on === false && r.v.normalize.on === false, 'A reads switches by label text (fr)', JSON.stringify(r));
  check(r.v.quality && r.v.quality.t === 'select' && r.v.quality.cur === 'normal' && r.v.quality.o.length === 3 && r.v.quality.o[2].t === 'Élevée' && r.v.language.cur === 'fr', 'A reads selects with their options', JSON.stringify(r));
  check(!r.v.mono && !r.v.crossfade && !r.v.gapless, 'A omits controls the page does not have');
  let s = await run(call('set', 'autoplay', 'on'));
  check(s.ok === 1 && await p.evaluate(() => document.getElementById('a').checked) === true, 'A set autoplay on clicks the checkbox');
  s = await run(call('set', 'explicit', 'on'));
  check(s.ok === 1 && await p.evaluate(() => document.getElementById('e').checked) === true, 'A set to the state already held does not toggle');
  s = await run(call('set', 'quality', 'high'));
  check(s.ok === 1 && await p.evaluate(() => document.getElementById('q').value) === 'high', 'A set quality selects the option');
  s = await run(call('set', 'mono', 'on'));
  check(s.ok === 0 && s.e === 'absent', 'A set on an absent control fails honestly', JSON.stringify(s));
  s = await run(call('set', 'bogus', 'on'));
  check(s.ok === 0, 'unknown key refused');

  await open('http://sp.test/preferences', B);
  r = await run(call('read', '', ''));
  check(r.ready && r.v.explicit.on === false && r.v.crossfade.on === true && r.v.gapless.on === false, 'B reads role=switch by aria-label and inner text (en)', JSON.stringify(r));
  await run(call('set', 'crossfade', 'off')); await run(call('set', 'gapless', 'on'));
  r = await run(call('read', '', ''));
  check(r.v.crossfade.on === false && r.v.gapless.on === true, 'B toggles by click and re-reads the new state', JSON.stringify(r));

  await open('http://sp.test/preferences', C);
  r = await run(call('read', '', ''));
  check(r.ready === false && Object.keys(r.v).length === 0, 'C page without controls is not ready (Non lu)', JSON.stringify(r));
  await open('http://sp.test/', D);
  r = await run(call('read', '', ''));
  check(r.ready === false, 'D controls outside /preferences are never read', JSON.stringify(r));

  await open('http://sp.test/', MENU);
  const pr = await run(PROFILE);
  check(pr.n === 'Ana B' && pr.h === '/user/abc', 'profile name and link from the user widget', JSON.stringify(pr));
  check(await p.evaluate(OPEN) === 'opened', 'logout step 1 opens the user menu');
  check(await p.evaluate(CLICK) === 'ok' && await p.evaluate(() => window.__out) === 1, 'logout step 2 clicks the entry by its text (menu)');
  await open('http://sp.test/', MENU_ID);
  await p.evaluate(OPEN);
  check(await p.evaluate(CLICK) === 'ok' && await p.evaluate(() => window.__out) === 1, 'logout step 2 clicks the entry by test id');
  await open('http://sp.test/', page('<p>rien</p>'));
  check(await p.evaluate(OPEN) === 'nouser' && await p.evaluate(CLICK) === 'nomenu', 'logout reports a missing widget / entry, never fakes');

  await browser.close();
  console.log(failed ? `${failed} FAIL` : 'all PASS (MOCK fixtures only)');
  process.exit(failed ? 1 : 0);
})();
