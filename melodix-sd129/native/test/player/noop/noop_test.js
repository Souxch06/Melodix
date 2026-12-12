// ============================================================================================================
// MOCK UNIQUEMENT. Teste le risque de faux 'noop' de act-precondition.diff (cible DOM absente pendant un re-rendu).
// Ne valide JAMAIS Spotify reel, ni spotify_bridge.js, ni un compte. Moteur = ../fixture.html (mock).
// Cas : (a) cible presente => "ok" + effet ; (b) absence courte (re-rendu 100/300/600 ms) => comportement
// actuel du patch (mesure) et comportement avec le nouvel essai (150 ms, 300 ms) ; (c) absence durable => "noop".
// Le nouvel essai est simule cote noeud : 3 tentatives a 0, 150 et 300 ms, arret au premier "ok".
// Lancer : node noop_test.js   (module 'playwright' + Chrome local, aucun reseau). Code 0 si aucun FAIL.
// ============================================================================================================
const fs = require('fs');
const path = require('path');
const vm = require('vm');
const { chromium } = require('playwright');

const NATIVE = path.join(__dirname, '..', '..', '..');
// Default: the strict patch, which is the guard shipped in the source. act-precondition.diff is superseded (positional fallback on shuffle).
const PATCH = process.env.PATCH || path.join(NATIVE, 'patches', 'player', 'act-precondition-strict.diff');
const FIXTURE = 'file://' + path.join(__dirname, '..', 'fixture.html');

const TARGET = {};
for (const m of fs.readFileSync(PATCH, 'utf8').matchAll(/^\+\s*ACT_TARGET\.put\("(\w+)", "((?:[^"\\]|\\.)*)"\);/gm)) {
  TARGET[m[1]] = m[2].replace(/\\(.)/g, '$1');
}
const CALL = {
  actPlayPause: 'window.actPlayPause&&window.actPlayPause(null)',
  actShuffle: 'window.actShuffle&&window.actShuffle()',
  actRepeat: 'window.actRepeat&&window.actRepeat()',
  actAddToFav: 'window.actAddToFav&&window.actAddToFav()',
  actSeek: 'window.actSeek&&window.actSeek(120000)',
};
// Gabarit identique a act() patche.
function wrapper(name, call) {
  const guard = TARGET[name] ? `if(!(${TARGET[name]}))return "noop";` : '';
  const src = `(function(){if(typeof window.${name}!=="function")return "missing";${guard}${call};return "ok";})()`;
  new vm.Script(src);
  return src;
}

// Cibles de test et l'element a retirer/remettre pour simuler un re-rendu.
const REMOVE = { actRepeat: 'rep', actShuffle: 'shuffle', actPlayPause: 'pp', actAddToFav: 'fav' };
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const RETRY_DELAYS = [0, 150, 300]; // proposition : 3 tentatives, arret au premier "ok"

let failed = 0, passed = 0;
const log = [];
const check = (ok, label) => { ok ? passed++ : failed++; console.log(`${ok ? 'PASS' : 'FAIL'} ${label}`); };
const info = (label) => { log.push(label); console.log(`INFO ${label}`); };

const state = (page) => page.evaluate(() => { const at = (id) => { const el = document.getElementById(id); return el ? el.getAttribute('aria-checked') : 'ABSENT'; }; return JSON.stringify({ c: window.__c, rep: at('rep'), sh: at('shuffle'), fav: at('fav'), pp: (document.getElementById('pp') || {}).getAttribute ? document.getElementById('pp').getAttribute('aria-label') : 'ABSENT' }); });

async function fresh(browser) {
  const page = await browser.newPage({ viewport: { width: 360, height: 780 } });
  await page.goto(FIXTURE);
  return page;
}
// Retire le bouton cible, le remet apres `ms` (ms = 0 : absence durable, jamais remis).
const gap = (page, id, ms) => page.evaluate(({ id, ms }) => {
  const el = document.getElementById(id);
  const parent = el.parentNode, next = el.nextSibling;
  el.remove();
  if (ms > 0) setTimeout(() => (next ? parent.insertBefore(el, next) : parent.appendChild(el)), ms);
}, { id, ms });

// Essai avec nouvel essai : renvoie { result, attempts, waitedMs }.
async function actWithRetry(page, name) {
  const src = wrapper(name, CALL[name]);
  let t = 0, result = 'noop', attempts = 0;
  for (const d of RETRY_DELAYS) {
    await sleep(d - t); t = d;
    attempts++;
    result = await page.evaluate(src);
    if (result !== 'noop') break;
  }
  return { result, attempts, waitedMs: t };
}

(async () => {
  // Syntaxe et cibles du patch.
  for (const n of Object.keys(CALL)) check(!!TARGET[n], `patch: cible definie pour ${n}`);
  for (const n of Object.keys(CALL)) new vm.Script(wrapper(n, CALL[n]));
  check(true, 'syntaxe: gabarits patches valides (vm.Script)');

  const exe = process.env.MELODIX_CHROME || (fs.existsSync('/usr/bin/google-chrome') ? '/usr/bin/google-chrome' : undefined);
  const browser = await chromium.launch(exe ? { executablePath: exe } : {});

  // (a) Cible presente : "ok" et effet, pour chaque commande.
  {
    const page = await fresh(browser);
    for (const n of Object.keys(CALL)) {
      const before = await state(page);
      const r = await page.evaluate(wrapper(n, CALL[n]));
      const after = await state(page);
      check(r === 'ok' && before !== after, `(a) present ${n}: "ok" et effet`);
    }
    await page.close();
  }

  // (b) Absence courte. Deux pages neuves par cas : (1) appel immediat = patch actuel ; (2) nouvel essai demarre au meme instant.
  for (const n of ['actRepeat', 'actShuffle', 'actPlayPause', 'actAddToFav']) {
    for (const ms of [100, 300, 600]) {
      const p1 = await fresh(browser);
      await gap(p1, REMOVE[n], ms);
      const b1 = await state(p1);
      const now = await p1.evaluate(wrapper(n, CALL[n]));
      check(now === 'noop' && b1 === await state(p1), `(b) ${n} gap ${ms}ms, patch actuel: "${now}" sans effet`);
      await p1.close();

      const p2 = await fresh(browser);
      await gap(p2, REMOVE[n], ms);
      const b2 = await state(p2);
      const r = await actWithRetry(p2, n);
      const a2 = await state(p2);
      if (ms === 300) info(`(b) ${n} gap 300ms, nouvel essai (limite): "${r.result}" en ${r.attempts} essai(s), effet=${a2 !== b2}`);
      else check(ms === 100 ? (r.result === 'ok' && a2 !== b2) : r.result === 'noop' && a2 === b2,
        `(b) ${n} gap ${ms}ms, nouvel essai: "${r.result}" en ${r.attempts} essai(s), effet=${a2 !== b2}`);
      await p2.close();
    }
  }

  // (c) Absence durable : "noop" sans effet, avec et sans nouvel essai (le nouvel essai attend 300 ms).
  for (const n of ['actRepeat', 'actShuffle', 'actPlayPause', 'actAddToFav']) {
    const page = await fresh(browser);
    await gap(page, REMOVE[n], 0);
    const before = await state(page);
    const now = await page.evaluate(wrapper(n, CALL[n]));
    const r = await actWithRetry(page, n);
    const after = await state(page);
    check(now === 'noop' && r.result === 'noop' && before === after, `(c) ${n} absent durablement: "${now}" puis "${r.result}" apres ${r.attempts} essais, sans effet`);
    await page.close();
  }

  // (d) Cause du repli shuffle : le repli positionnel (b[0] parmi >= 4 boutons) reste vrai quand shuffle est retire.
  // Variante sans ce repli : doit renvoyer "noop" sans effet. Ne modifie pas le patch, c'est une mesure.
  {
    const full = TARGET.actShuffle;
    const cut = full.indexOf('||(function(){');
    const noPositional = cut < 0 ? full : full.slice(0, cut); // strict patch: nothing to cut
    const src = `(function(){if(typeof window.actShuffle!=="function")return "missing";if(!(${noPositional}))return "noop";window.actShuffle();return "ok";})()`;
    const page = await fresh(browser);
    await gap(page, 'shuffle', 0);
    const b = await state(page);
    const rv = await page.evaluate(src);
    check(rv === 'noop' && b === await state(page), `(d) shuffle absent, variante sans repli positionnel: "${rv}" sans effet`);
    const rp = await page.evaluate(wrapper('actShuffle', CALL.actShuffle));
    check(rp === 'noop', `(d) shuffle absent, patch actuel (repli positionnel): "${rp}" attendu noop`);
    await page.close();
  }

  // (e) Regression guard: the engine's shuffle uses Melodix.Platform.PlayerAPI when it exists, WITHOUT the DOM button.
  // A guard that requires the button would block a working command. With PlayerAPI present and the button gone: "ok".
  {
    const page = await fresh(browser);
    await gap(page, 'shuffle', 0);
    await page.evaluate(() => { window.__toggled = 0; window.Melodix = { Platform: { PlayerAPI: { toggleShuffle() { window.__toggled++; } } } }; });
    const r = await page.evaluate(wrapper('actShuffle', CALL.actShuffle));
    const t = await page.evaluate(() => window.__toggled);
    // The guard must let the command through ("ok"); the fixture's own actShuffle does not call PlayerAPI, so only the guard result is asserted.
    check(r === 'ok', `(e) shuffle absent mais Platform.PlayerAPI present: la garde laisse passer ("${r}", attendu ok)`);
    await page.close();
  }

  // Cout du nouvel essai sur l'absence durable : le noop arrive 300 ms plus tard (mesure brute).
  info('cout: absence durable => noop retarde de 300 ms (3 essais a 0/150/300 ms), pas de boucle infinie');

  await browser.close();
  console.log(`\nRESULTAT : ${failed === 0 ? 'OK' : failed + ' echec(s)'} | PASS ${passed} | FAIL ${failed}. MOCK uniquement, aucun Spotify reel.`);
  process.exit(failed === 0 ? 0 : 1);
})().catch((e) => { console.error('ERREUR', e); process.exit(1); });
