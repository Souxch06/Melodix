// ============================================================================================================
// MOCK UNIQUEMENT. Teste la precondition DOM ajoutee a act() par patches/player/act-precondition.diff.
// Ne valide JAMAIS Spotify reel, ni spotify_bridge.js, ni un compte. Le moteur est fixture.html (mock).
// Les expressions de cible sont lues dans le .diff (ACT_TARGET), donc pas de copie a la main qui deriverait.
// Lancer : node precond_test.js   (module 'playwright' + Chrome local, aucun reseau). Code de sortie 0 si aucun FAIL.
// ============================================================================================================
const fs = require('fs');
const path = require('path');
const vm = require('vm');
const { chromium } = require('playwright');

const NATIVE = path.join(__dirname, '..', '..');
const PATCH = path.join(NATIVE, 'patches', 'player', 'act-precondition.diff');
const FIXTURE = 'file://' + path.join(__dirname, 'fixture.html');

// Lit les ACT_TARGET.put("nom", "expr") ajoutes par le patch (lignes '+'), et reduit la chaine Java a sa valeur JS.
const patchText = fs.readFileSync(PATCH, 'utf8');
const TARGET = {};
for (const m of patchText.matchAll(/^\+\s*ACT_TARGET\.put\("(\w+)", "((?:[^"\\]|\\.)*)"\);/gm)) {
  TARGET[m[1]] = m[2].replace(/\\(.)/g, '$1');
}
const NAMES = ['actPlayPause', 'actShuffle', 'actRepeat', 'actAddToFav', 'actSeek', 'actSkipForward', 'actSkipBack'];
const CALL = {
  actPlayPause: 'window.actPlayPause&&window.actPlayPause(null)',
  actShuffle: 'window.actShuffle&&window.actShuffle()',
  actRepeat: 'window.actRepeat&&window.actRepeat()',
  actAddToFav: 'window.actAddToFav&&window.actAddToFav()',
  actSeek: 'window.actSeek&&window.actSeek(120000)',
  actSkipForward: 'window.actSkipForward&&window.actSkipForward()',
  actSkipBack: 'window.actSkipBack&&window.actSkipBack()',
};

// Reproduit le JS que act() envoie (meme gabarit que la version patchee). Verifie la syntaxe avec vm.Script.
function wrapper(name, call) {
  const guard = TARGET[name] ? `if(!(${TARGET[name]}))return "noop";` : '';
  const src = `(function(){if(typeof window.${name}!=="function")return "missing";${guard}${call};return "ok";})()`;
  new vm.Script(src); // SyntaxError si le patch produit du JS invalide
  return src;
}
// Gabarit d'avant le patch, pour montrer le changement de resultat.
const oldWrapper = (name, call) => `(function(){if(typeof window.${name}!=="function")return "missing";${call};return "ok";})()`;

let failed = 0, passed = 0;
const check = (ok, label) => { if (ok) passed++; else failed++; console.log(`${ok ? 'PASS' : 'FAIL'} ${label}`); };

async function run(page, src) {
  try { return await page.evaluate(src); } catch (e) { return null; }
}
const counters = (page) => page.evaluate(() => { const at = (id, a) => { const el = document.getElementById(id); return el ? el.getAttribute(a) : null; }; return JSON.stringify({ c: window.__c, sh: at('shuffle', 'aria-checked'), rep: at('rep', 'aria-checked'), fav: at('fav', 'aria-checked'), seek: (document.getElementById('seek') || {}).value }); });

async function fresh(browser) {
  const page = await browser.newPage({ viewport: { width: 360, height: 780 } });
  await page.goto(FIXTURE);
  await page.evaluate(() => document.getElementById('seek').setAttribute('max', '215000'));
  return page;
}

(async () => {
  // 0) Le patch fournit une cible pour les 5 commandes du moteur, et rien pour skip (inchange).
  for (const n of ['actPlayPause', 'actShuffle', 'actRepeat', 'actAddToFav', 'actSeek']) check(!!TARGET[n], `patch: cible DOM definie pour ${n}`);
  check(!TARGET.actSkipForward && !TARGET.actSkipBack, 'patch: skip non touche (pas de cible)');
  for (const n of NAMES) new vm.Script(wrapper(n, CALL[n])); // syntaxe JS de chaque gabarit
  check(true, 'syntaxe: les 7 gabarits patches sont du JS valide (vm.Script)');

  const exe = process.env.MELODIX_CHROME || (fs.existsSync('/usr/bin/google-chrome') ? '/usr/bin/google-chrome' : undefined);
  const browser = await chromium.launch(exe ? { executablePath: exe } : {});

  // 1) Fixture present : "ok" et effet attendu pour chaque commande (pas de faux noop).
  {
    const page = await fresh(browser);
    for (const n of NAMES) {
      const before = await counters(page);
      const r = await run(page, wrapper(n, CALL[n]));
      const after = await counters(page);
      check(r === 'ok' && before !== after, `present ${n}: "ok" et effet`);
    }
    await page.close();
  }

  // 2) Controles retires (precondition absente) : "noop" et aucun effet DOM. L'ancien gabarit renvoyait "ok" (silencieux).
  {
    const page = await fresh(browser);
    await page.evaluate(() => window.removeControls());
    for (const n of ['actPlayPause', 'actShuffle', 'actRepeat', 'actAddToFav', 'actSeek']) {
      const before = await counters(page);
      const r = await run(page, wrapper(n, CALL[n]));
      const old = await run(page, oldWrapper(n, CALL[n]));
      const after = await counters(page);
      check(r === 'noop' && old === 'ok' && before === after, `absent ${n}: "noop" (ancien: "ok"), aucun effet`);
    }
    // Skip : pas de garde, comportement inchange ("ok" car la fonction existe).
    check((await run(page, wrapper('actSkipForward', CALL.actSkipForward))) === 'ok', 'absent actSkipForward: inchange ("ok")');
    await page.close();
  }

  // 3) Moteur absent : "missing" inchange, et "missing" prime sur la garde.
  {
    const page = await fresh(browser);
    await page.evaluate(() => window.setEngine('absent'));
    for (const n of NAMES) check((await run(page, wrapper(n, CALL[n]))) === 'missing', `absent-moteur ${n}: "missing" inchange`);
    await page.close();
  }

  // 4) Fallback du moteur : bouton shuffle sans data-testid mais avec aria-label -> la cible existe -> "ok" (pas de faux noop).
  {
    const page = await fresh(browser);
    await page.evaluate(() => { const b = document.getElementById('shuffle'); b.removeAttribute('data-testid'); b.setAttribute('aria-label', 'Shuffle'); });
    check((await run(page, wrapper('actShuffle', CALL.actShuffle))) === 'ok', 'repli shuffle par aria-label: "ok"');
    await page.close();
  }

  // 5) pBtn : bouton play/pause hors selecteur, expose par window.pBtn -> "ok" (le moteur s'en sert aussi).
  {
    const page = await fresh(browser);
    await page.evaluate(() => { const pp = document.getElementById('pp'); pp.removeAttribute('data-testid'); window.pBtn = pp; });
    check((await run(page, wrapper('actPlayPause', CALL.actPlayPause))) === 'ok', 'repli pBtn: "ok"');
    await page.close();
  }

  // 6) Transition DOM (faux noop possible) : le bouton est re-rendu. Un appel pendant le trou donne "noop", apres le rendu "ok".
  {
    const page = await fresh(browser);
    await page.evaluate(() => { window.__hold = document.getElementById('rep'); window.__hold.remove(); });
    const during = await run(page, wrapper('actRepeat', CALL.actRepeat));
    await page.evaluate(() => document.getElementById('controls').appendChild(window.__hold));
    const after = await run(page, wrapper('actRepeat', CALL.actRepeat));
    check(during === 'noop' && after === 'ok', `transition: "noop" pendant le re-rendu (${during}), "ok" apres (${after}). Risque documente`);
    await page.close();
  }

  await browser.close();
  console.log(`\nRESULTAT : ${failed === 0 ? 'OK' : failed + ' echec(s)'} | PASS ${passed} | FAIL ${failed}. MOCK uniquement, aucun Spotify reel.`);
  process.exit(failed === 0 ? 0 : 1);
})().catch((e) => { console.error('ERREUR', e); process.exit(1); });
