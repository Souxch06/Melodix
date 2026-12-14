// Like button finder test (MOCK pages only, NOT a Spotify validation: the real selector is read from the app's `fav probe`).
// Runs the real FAV_BTN_JS, STATE_JS and the act() like path extracted from MelodixNativeUi.java against 5 mock layouts.
// Run: node fav_test.js   (needs 'playwright' + Chromium; no network). Exit 1 on any failure.
const fs = require('fs');
const path = require('path');
const { chromium } = require('playwright');
const JAVA = process.env.MELODIX_JAVA || path.join(__dirname, '..', '..', 'src', 'com', 'melodix', 'nativeui', 'MelodixNativeUi.java');
const src = fs.readFileSync(JAVA, 'utf8');
function javaConst(name) {
  const i = src.indexOf('String ' + name + ' = ');
  if (i < 0) throw new Error('constant not found: ' + name);
  const j = src.indexOf(';\n', i);
  return [...src.slice(i, j).split('=').slice(1).join('=').matchAll(/"((?:[^"\\]|\\.)*)"|\b(FAV_[A-Z_]+)\b/g)].map(m => m[2] ? javaConst(m[2]) : m[1].replace(/\\(.)/g, '$1')).join('');
}
const FIND = javaConst('FAV_BTN_JS'), STATE_JS = javaConst('STATE_JS'), PROBE = javaConst('FAV_PROBE_JS');
const OTHERS = `<button data-testid="control-button-shuffle" aria-checked="true"></button><button data-testid="control-button-repeat" aria-checked="false"></button>`;
const W = (inner) => `<!doctype html><body>${OTHERS}<div data-testid="now-playing-widget"><a href="/track/T1">T</a>${inner}</div>
<script>window.clicks=0;window.engineCalls=0;window.track='T';document.addEventListener('click',e=>{if(e.target.closest('[data-fav]'))window.clicks++;});</script>`;
const LAYOUTS = {
  legacy: { html: W(`<div><button data-fav aria-checked="false"></button></div>`), el: 'legacy', liked: false, via: 'engine' },
  addCircle: { html: W(`<div><span></span></div><button data-fav data-testid="add-button" aria-label="Ajouter à Titres likés"></button>`), liked: false, via: 'scan' },
  savedCheck: { html: W(`<div><span></span></div><button data-fav data-testid="add-button" aria-label="Retirer de Titres likés"></button><button data-testid="control-button-queue" aria-label="File d'attente"></button>`), liked: true, via: 'scan' },
  ariaChecked: { html: W(`<div><span></span></div><button data-fav aria-checked="true"></button>`), liked: true, via: 'scan' },
  none: { html: W(`<div><span></span></div><button aria-label="Lecture"></button>`), el: null, liked: false, via: '' },
};
(async () => {
  const browser = await chromium.launch(); const p = await browser.newPage(); let failed = 0;
  const check = (ok, l) => { if (!ok) failed++; console.log(`${ok ? 'PASS' : 'FAIL'} MOCK ${l}`); };
  for (const [name, L] of Object.entries(LAYOUTS)) {
    await p.route('https://open.spotify.com/**', r => r.fulfill({ status: 200, contentType: 'text/html', body: L.html }));
    await p.goto('https://open.spotify.com/x');
    const r = await p.evaluate(`(function(){var f=(${FIND})();return {has:!!f.el,fav:f.el?f.el.hasAttribute('data-fav'):false,liked:f.liked,via:f.via};})()`);
    const found = name === 'none' ? !r.has : name === 'legacy' ? r.has : r.has && r.fav;
    check(found && r.liked === L.liked && r.via === L.via, `${name}: found=${r.has} liked=${r.liked} via=${r.via}`);
    const s = JSON.parse(await p.evaluate(STATE_JS));
    check(s.favRead === r.has && s.fav === L.liked && s.shuffle === true, `${name}: STATE_JS favRead=${s.favRead} fav=${s.fav}, shuffle unaffected`);
    // the like path of act(): engine selector present -> engine called; absent -> the found button is clicked; none -> noop
    const guard = `var T=document.querySelector('div[data-testid=now-playing-widget]>div:last-child>button');window.actAddToFav=function(){window.engineCalls++;};` +
      `if(!T){var f=(${FIND})();if(!f.el)return 'noop';f.el.click();return 'ok';}window.actAddToFav();return 'ok';`;
    const res = await p.evaluate(`(function(){${guard}})()`);
    const c = await p.evaluate('({clicks:window.clicks,engine:window.engineCalls})');
    const want = name === 'legacy' ? { res: 'ok', clicks: 0, engine: 1 } : name === 'none' ? { res: 'noop', clicks: 0, engine: 0 } : { res: 'ok', clicks: 1, engine: 0 };
    check(res === want.res && c.clicks === want.clicks && c.engine === want.engine, `${name}: act -> ${res}, direct clicks=${c.clicks}, engine calls=${c.engine}`);
    await p.unroute('https://open.spotify.com/**');
  }
  await p.route('https://open.spotify.com/**', r => r.fulfill({ status: 200, contentType: 'text/html', body: LAYOUTS.addCircle.html.replace('aria-label="Ajouter', 'aria-label="https://x.y/tok?a=1 Ajouter à Titres likés très long très long très long') }));
  await p.goto('https://open.spotify.com/x');
  const probe = JSON.parse(await p.evaluate(PROBE));
  check(probe.length >= 1 && probe.every(o => Object.values(o).every(v => typeof v === 'string' && v.length <= 40 && !/https?:/.test(v))) && probe.some(o => o.testid === 'add-button'), `probe: ${JSON.stringify(probe[0])}`);
  await browser.close(); process.exit(failed ? 1 : 0);
})();
