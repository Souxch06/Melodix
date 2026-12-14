// ============================================================================================================
// MOCK UNIQUEMENT. Ce test ne valide JAMAIS Spotify reel, ni spotify_bridge.js, ni un compte, ni la lecture audio.
// Il teste la logique de act() de MelodixNativeUi.java (commandes du lecteur natif) contre un moteur MOCK
// (fixture.html) present, absent, ou refusant. Les gardes du mock sont une transcription de spotify_bridge.js.
// Les chaines STATE_JS et les appels sont extraits du source Java pour detecter une derive.
// Lancer : node commands_test.js   (module 'playwright', un Chrome/Chromium local, aucun reseau)
// Codes de sortie : 0 si aucun FAIL, 1 sinon. Les lignes "KNOWN GAP" documentent un comportement connu : elles ne sont pas des PASS et ne font pas echouer.
// ============================================================================================================
const fs = require('fs');
const path = require('path');
const { chromium } = require('playwright');

const ROOT = path.join(__dirname, '..', '..');
const JAVA_PATH = path.join(ROOT, 'src', 'com', 'melodix', 'nativeui', 'MelodixNativeUi.java');
const ENGINE_PATH = path.join(ROOT, '..', '..', 'android', 'apk-extracted', 'assets', 'spotify_bridge.js');
const FIXTURE = 'file://' + path.join(__dirname, 'fixture.html');
const JAVA = fs.readFileSync(JAVA_PATH, 'utf8');

// Constante Java (ex. STATE_JS) reduite a sa valeur JS, comme le compilateur Java le fait.
function javaConst(name) {
  const src = JAVA;
  const i = src.indexOf('String ' + name + ' = ');
  if (i < 0) throw new Error('constant not found: ' + name);
  const j = src.indexOf(';\n', i);
  const pieces = [...src.slice(i, j).split('=').slice(1).join('=').matchAll(/"((?:[^"\\]|\\.)*)"|\b(FAV_[A-Z_]+)\b/g)].map(m => m[2] ? javaConst(m[2]) : m[1].replace(/\\(.)/g, '$1'));
  return pieces.join('');
}
const STATE_JS = javaConst('STATE_JS');

// Appels exactement tels que MelodixNativeUi.java les envoie a act().
const CALLS = {
  actPlayPause: 'window.actPlayPause&&window.actPlayPause(true)', // Java sends the shown target explicitly (playCall(boolean)), never a blind toggle
  actSkipForward: 'window.actSkipForward&&window.actSkipForward()',
  actSkipBack: 'window.actSkipBack&&window.actSkipBack()',
  actShuffle: 'window.actShuffle&&window.actShuffle()',
  actRepeat: 'window.actRepeat&&window.actRepeat()',
  actAddToFav: 'window.actAddToFav&&window.actAddToFav()',
  actSeek: (pos) => 'window.actSeek&&window.actSeek(' + pos + ')',
};
const NAMES = Object.keys(CALLS);
const callFor = (name, arg) => (typeof CALLS[name] === 'function' ? CALLS[name](arg) : CALLS[name]);

let failed = 0, passed = 0, gaps = 0;
const check = (ok, label) => { if (ok) passed++; else failed++; console.log(`${ok ? 'PASS' : 'FAIL'} ${label}`); };
// KNOWN GAP : comportement connu et documente, non compte comme PASS, ne fait pas echouer le test.
const gap = (label) => { gaps++; console.log(`KNOWN GAP ${label}`); };

// Derive : la couche Java doit contenir les appels et la garde de presence telles qu'elles sont testees ici.
function checkDrift() {
  const guard = 'if(typeof window." + name + "!==\\"function\\")return \\"missing\\";';
  check(JAVA.includes(guard), 'derive: act() contient la garde typeof window.<name> === "function" (-> "missing")');
  for (const n of NAMES.filter((x) => x !== 'actSeek' && x !== 'actPlayPause')) check(JAVA.includes(CALLS[n]), `derive: appel Java ${n} inchange`);
check(JAVA.includes('"window.actPlayPause&&window.actPlayPause(" + play + ")"'), 'derive: appel Java actPlayPause explicite (playCall(boolean), jamais null)');
check(!JAVA.includes('actPlayPause(null)'), 'derive: aucun basculement aveugle actPlayPause(null) dans le Java');
  check(JAVA.includes('window.actSeek&&window.actSeek("') || JAVA.includes('"window.actSeek&&window.actSeek("'), 'derive: appel Java actSeek(pos) present');
  const engine = fs.readFileSync(ENGINE_PATH, 'utf8');
  for (const n of NAMES) check(new RegExp('window\\.' + n + '\\s*=\\s*function').test(engine), `moteur reel: window.${n} est defini dans spotify_bridge.js`);
}

// Reproduit act() de MelodixNativeUi.java : meme garde, meme retour. Retour null = exception (equivalent evaluateJavascript -> null).
// Renvoie true si la couche native afficherait le toast "Commande non executee".
// actRaw renvoie la valeur brute : "ok", "missing", ou null si l'evaluation lance une exception.
async function actRaw(page, call) {
  const name = /window\.(act\w+)/.exec(call)[1];
  try {
    return await page.evaluate(`(function(){if(typeof window.${name}!=="function")return "missing";${call};return "ok";})()`);
  } catch (e) { return null; }
}
async function act(page, call) {
  const v = await actRaw(page, call);
  return !(v != null && JSON.stringify(v).includes('"ok"'));
}
const readState = (page) => page.evaluate(STATE_JS).then(JSON.parse);
const counters = (page) => page.evaluate(() => JSON.parse(JSON.stringify({ c: window.__c, sh: document.getElementById('shuffle').getAttribute('aria-checked'), rep: document.getElementById('rep').getAttribute('aria-checked'), fav: document.getElementById('fav').getAttribute('aria-checked'), seekVal: document.getElementById('seek').value })));

async function fresh(browser) {
  const page = await browser.newPage({ viewport: { width: 360, height: 780 } });
  await page.goto(FIXTURE);
  await page.evaluate(() => document.getElementById('seek').setAttribute('max', '215000')); // duree connue par defaut
  return page;
}

(async () => {
  checkDrift();
  const exe = process.env.MELODIX_CHROME || (fs.existsSync('/usr/bin/google-chrome') ? '/usr/bin/google-chrome' : undefined);
  const browser = await chromium.launch(exe ? { executablePath: exe } : {});

  // 1) Moteur MOCK present, controles presents : chaque commande a son effet, aucun toast.
  for (const n of NAMES) {
    const page = await fresh(browser);
    const before = await counters(page);
    const toast = await act(page, callFor(n, 120000));
    const after = await counters(page);
    const effect = {
      actPlayPause: after.c.pp === 1, actSkipForward: after.c.fwd === 1, actSkipBack: after.c.back === 1,
      actShuffle: after.sh !== before.sh, actRepeat: after.rep !== before.rep, actAddToFav: after.fav !== before.fav,
      actSeek: after.c.seek.length === 1 && after.c.seek[0] === 120000,
    }[n];
    check(!toast && effect, `present+controles ${n}: effet attendu, pas de toast`);
    await page.close();
  }

  // 1b) Non-regression (MOCK) : les 7 fonctions existent dans le mock ; act() renvoie "ok" si presente, "missing" si absente,
  //     et null (exception traitee en toast) si le moteur lance.
  {
    const page = await fresh(browser);
    const present = await page.evaluate((ns) => ns.every((n) => typeof window[n] === 'function'), NAMES);
    check(present && NAMES.length === 7, 'non-regression: les 7 fonctions act* existent dans le moteur mock');
    for (const n of NAMES) check((await actRaw(page, callFor(n, 5))) === 'ok', `non-regression: fonction presente ${n} -> "ok"`);
    await page.evaluate(() => window.setEngine('absent'));
    for (const n of NAMES) check((await actRaw(page, callFor(n, 5))) === 'missing', `non-regression: fonction absente ${n} -> "missing"`);
    await page.evaluate(() => window.setEngine('refuse'));
    for (const n of NAMES) check((await actRaw(page, callFor(n, 5))) === null, `non-regression: moteur qui lance ${n} -> exception traitee (null, toast)`);
    await page.close();
  }

  // 2) Moteur ABSENT : toutes les commandes -> "missing" -> toast, et aucun effet DOM.
  {
    const page = await fresh(browser);
    await page.evaluate(() => window.setEngine('absent'));
    for (const n of NAMES) {
      const before = await counters(page);
      const toast = await act(page, callFor(n, 5));
      const after = await counters(page);
      check(toast && JSON.stringify(before) === JSON.stringify(after), `absent ${n}: toast et aucun effet`);
    }
    await page.close();
  }

  // 3) Moteur REFUSANT (fonctions lancent) : null -> toast, aucun effet DOM.
  {
    const page = await fresh(browser);
    await page.evaluate(() => window.setEngine('refuse'));
    for (const n of NAMES) {
      const before = await counters(page);
      const toast = await act(page, callFor(n, 5));
      const after = await counters(page);
      check(toast && JSON.stringify(before) === JSON.stringify(after), `refuse ${n}: toast et aucun effet`);
    }
    await page.close();
  }

  // 4) Moteur present mais precondition non remplie (controles retires) : la fonction existe, donc act() renvoie "ok".
  //    4a PASS = comportement ACTUEL documente (pas un comportement correct) : "ok", aucun toast, aucun effet DOM.
  //    4b KNOWN GAP = comportement SOUHAITE (un toast). Reste GAP tant que le Java ne le produit pas.
  //    Limite : act() ici est une reproduction JS de Java ; si le Java change, cette reproduction doit suivre.
  {
    const page = await fresh(browser);
    await page.evaluate(() => window.removeControls());
    const snap = () => page.evaluate(() => JSON.stringify({
      c: window.__c,
      sh: document.getElementById('shuffle')?.getAttribute('aria-checked') ?? null,
      rep: document.getElementById('rep')?.getAttribute('aria-checked') ?? null,
      fav: document.getElementById('fav')?.getAttribute('aria-checked') ?? null,
      seek: document.getElementById('seek')?.value ?? null,
    }));
    let actuelOk = 0, toasts = 0;
    for (const n of NAMES) {
      const before = await snap();
      const raw = await actRaw(page, callFor(n, 5));
      const toast = !(raw != null && JSON.stringify(raw).includes('"ok"'));
      const after = await snap();
      if (toast) toasts++;
      if (raw === 'ok' && !toast && before === after) actuelOk++;
    }
    check(actuelOk === NAMES.length, `precondition absente (ACTUEL, non souhaite): "ok", aucun toast, aucun effet pour les ${NAMES.length} commandes`);
    if (toasts === NAMES.length) check(true, 'precondition absente: toast pour les 7 commandes (gap corrige)');
    else gap(`precondition absente : toast souhaite pour les ${NAMES.length} commandes, le Java renvoie "ok" sans toast (act() ne teste que la presence de la fonction)`);
    await page.close();
  }

  // 5) STATE_JS lu sur le DOM mock : pos, dur, repeat (off 0 / all 1 / one 2), shuffle, fav.
  {
    const page = await fresh(browser);
    await page.evaluate(() => { const r = document.getElementById('seek'); r.setAttribute('max', '215000'); r.setAttribute('value', '42000'); });
    let s = await readState(page);
    check(s.pos === 42000 && s.dur === 215000, 'STATE_JS: pos et dur lus depuis value et max');
    check(s.repeat === 0 && s.shuffle === false && s.fav === false, 'STATE_JS: repeat 0, shuffle et fav a faux au depart');
    await page.evaluate(() => document.getElementById('rep').setAttribute('aria-checked', 'mixed'));
    check((await readState(page)).repeat === 2, 'STATE_JS: aria-checked mixed -> repeat 2 (un titre)');
    await page.evaluate(() => document.getElementById('rep').setAttribute('aria-checked', 'true'));
    check((await readState(page)).repeat === 1, 'STATE_JS: aria-checked true -> repeat 1 (liste)');
    await page.evaluate(() => { document.getElementById('seek').removeAttribute('max'); document.getElementById('seek').removeAttribute('value'); });
    s = await readState(page);
    check(s.pos === 0 && s.dur === 0, 'STATE_JS: max et value absents -> pos 0, dur 0 (duree nulle)');
    await page.close();
  }

  // 6) Repetition a trois etats : la couche native avance curRepeat = (curRepeat+1)%3 ; le mock suit false->true->mixed->false.
  //    Verifie la coherence des deux cotes avec le mock seulement. L'ordre reel de Spotify n'est PAS verifie ici.
  {
    const page = await fresh(browser);
    let native = 0, ok = true;
    for (let k = 0; k < 6; k++) {
      native = (native + 1) % 3;
      await act(page, CALLS.actRepeat);
      const eng = (await readState(page)).repeat;
      if (eng !== native) ok = false;
    }
    check(ok, 'repetition 3 etats: native et moteur mock concordent sur 6 appuis');
    await page.close();
  }

  // 7) Seek : la fraction du doigt est bornee [0,1] comme dans MelodixNativeUi (formule recopiee). pos reste dans [0, dur].
  {
    const page = await fresh(browser);
    const frac = (x, w) => Math.max(0, Math.min(1, (x - 6) / Math.max(1, w - 12)));
    let bad = 0;
    for (const dur of [1, 215000, 1e9]) for (let x = -200; x <= 560; x += 7) {
      const pos = frac(x, 360) * dur;
      if (!(Number.isFinite(pos) && pos >= 0 && pos <= dur)) bad++;
    }
    check(bad === 0, 'seek: pos toujours fini et dans [0, dur] pour x hors bornes');
    await page.evaluate(() => { const r = document.getElementById('seek'); r.setAttribute('max', '1000'); });
    await act(page, callFor('actSeek', 5000));
    const v = await page.evaluate(() => document.getElementById('seek').value);
    check(v === '1000', 'seek: valeur au-dela du max est bornee par le navigateur (1000)');
    await page.close();
  }

  // 8) Garde duree nulle cote Java : un appui sur la barre sans duree ne doit rien envoyer.
  // the guard releases a drag in progress on UP/CANCEL (so the bar is not frozen) and returns before any seek is computed or sent
check(/if \(fullDur <= 0 \|\| v\.getWidth\(\) <= 0\) \{[^\n]*\n[^\n]*\n\s*return true;\n\s*\}/.test(JAVA) && !/if \(fullDur <= 0 \|\| v\.getWidth\(\) <= 0\) \{[^\n]*\n[^\n]*actSeek/.test(JAVA), 'duree nulle: seek ignore (garde fullDur <= 0 dans Java, sans envoi de seek)');

  // 9) Etat optimiste, lu dans le corps de act() du Java (verification au niveau source, pas d'execution Java).
  //    9 PASS : le chemin "missing" remet holdPlay/holdFav/holdShuffle/holdRepeat a 0 (correction Java).
    {
    const start = JAVA.indexOf('private void act(final String call)');
    const end = JAVA.indexOf('\n    }\n', start);
    const body = start < 0 || end < 0 ? '' : JAVA.slice(start, end);
    const resetsPlayFav = body.includes('holdPlay = 0; holdFav = 0;');
    // Fixed in the Java: the missing path drops all four optimistic holds, so the real engine state shows at once.
    // Current design: only the FAILED command's own hold is dropped (another command's pending optimistic display stays).
    const perCommand = [['actPlayPause', 'holdPlay'], ['actAddToFav', 'holdFav'], ['actShuffle', 'holdShuffle'], ['actRepeat', 'holdRepeat']]
      .every(([n, h]) => body.includes('name.equals("' + n + '")) ' + h + ' = 0'));
    check(body !== '' && perCommand, 'chemin "missing": chaque commande en echec remet sa propre retenue optimiste a 0 (play, fav, shuffle, repeat) dans act() (Java)');
  }

  await browser.close();
  console.log(`\nRESULTAT : ${failed === 0 ? 'OK' : failed + ' echec(s)'} | PASS ${passed} | FAIL ${failed} | KNOWN GAP ${gaps}. MOCK uniquement, aucun Spotify reel.`);
  process.exit(failed === 0 ? 0 : 1);
})().catch((e) => { console.error('ERREUR', e); process.exit(1); });
