// Whole-shelf reading bench (MOCK fixtures in this file, NOT a Spotify validation: the real markup is not known here).
// Runs HOME_JS / BROWSE_JS / BROWSE_SCROLL_JS extracted from MelodixNativeUi.java, and the old ones from git (OLD_REF):
// 1. a home shelf with 35 cards and a "Tout afficher" link to its /section/ page (the old HOME_JS kept 20 cards, no link);
// 2. a virtualised /section/ page of 300 cards (only the rows on screen exist), read step by step as collectBrowse does.
// Run: node shelf_all_test.js   (needs 'playwright' and a Chromium; no Spotify, no account, no network)
const fs = require('fs');
const path = require('path');
const { execFileSync } = require('child_process');
const { chromium } = require('playwright');

const JAVA = process.env.MELODIX_JAVA || path.join(__dirname, '..', '..', 'src', 'com', 'melodix', 'nativeui', 'MelodixNativeUi.java');
const OLD_REF = 'c3806dc8'; // last commit with the 20-card cap and no whole-section read
// A Java string constant: its literals joined, and any other constant it concatenates resolved.
function javaConst(src, name) {
  const i = src.indexOf('String ' + name + ' = ');
  if (i < 0) return null;
  const body = src.slice(i, src.indexOf(';\n', i)).split('=').slice(1).join('=');
  return [...body.matchAll(/"((?:[^"\\]|\\.)*)"|\b([A-Z][A-Z_]+)\b/g)]
    .map(m => m[1] !== undefined ? m[1].replace(/\\(.)/g, (_, c) => c === 'n' ? '\n' : c).replace(/\\u([0-9a-f]{4})/gi, (_, h) => String.fromCharCode(parseInt(h, 16))) : javaConst(src, m[2]))
    .join('');
}
const SRC = fs.readFileSync(JAVA, 'utf8');
let OLDSRC = '';
try {
  const rel = path.relative(execFileSync('git', ['rev-parse', '--show-toplevel'], { cwd: __dirname }).toString().trim(), JAVA);
  OLDSRC = execFileSync('git', ['show', `${OLD_REF}:${rel}`], { cwd: __dirname, maxBuffer: 64 << 20 }).toString();
} catch (e) { console.log('old code not available from git: comparison skipped'); }

const card = (id) => `<div data-encore-id="card"><img src="https://img.test/${id}.jpg"><a href="/playlist/${id}"><p>Titre ${id}</p></a><div><a href="/artist/by${id}">Artiste ${id}</a></div></div>`;
const homeHtml = '<!doctype html><html><body><main>'
  + '<section aria-label="Vos mix"><div><h2>Vos mix</h2><a href="/section/mix35">Tout afficher</a></div><div>'
  + Array.from({ length: 35 }, (_, i) => card('m' + i)).join('') + '</div></section>'
  + '<section aria-label="Nouveautés"><div><h2>Nouveautés</h2></div><div>' + Array.from({ length: 4 }, (_, i) => card('n' + i)).join('') + '</div></section>'
  + '</main></body></html>';

// /section page: 300 cards, 2 per row, 220 px rows, in a 700 px scroll box; only the rows on screen (plus one) are in the DOM.
const sectionHtml = `<!doctype html><html><body style="margin:0"><main><h1>Vos mix</h1>
<section aria-label="Vos mix"><h2>Vos mix</h2><div id="sc" style="height:700px;overflow-y:auto"><div id="sp" style="position:relative"></div></div></section></main>
<script>
const N = 300, H = 220, sc = document.getElementById('sc'), sp = document.getElementById('sp');
sp.style.height = Math.ceil(N / 2) * H + 'px';
function draw() {
  const r0 = Math.max(0, Math.floor(sc.scrollTop / H) - 1), r1 = Math.ceil((sc.scrollTop + sc.clientHeight) / H) + 1;
  let h = '';
  for (let r = r0; r < r1; r++) for (let c = 0; c < 2; c++) { const k = r * 2 + c; if (k >= N) break;
    h += '<div style="position:absolute;top:' + r * H + 'px;left:' + c * 180 + 'px;width:170px">' + ${JSON.stringify(card('IDX'))}.replace(/IDX/g, 's' + k) + '</div>'; }
  sp.innerHTML = h;
}
sc.addEventListener('scroll', () => setTimeout(draw, 30)); draw();
</script></body></html>`;

(async () => {
  const browser = await chromium.launch();
  let failed = 0;
  const check = (ok, label) => { if (!ok) failed++; console.log(`${ok ? 'PASS' : 'FAIL'} ${label}`); };
  const open = async (html, url) => {
    const p = await browser.newPage({ viewport: { width: 360, height: 780 } });
    await p.route('http://fixture.test/**', r => r.fulfill({ status: 200, contentType: 'text/html; charset=utf-8', body: html }));
    await p.goto('http://fixture.test' + url);
    return p;
  };

  // 1. Home shelf of 35 cards.
  let p = await open(homeHtml, '/');
  const home = JSON.parse(await p.evaluate(javaConst(SRC, 'HOME_JS')));
  const mix = home.shelves[0], neu = home.shelves[1];
  if (OLDSRC) {
    const old = JSON.parse(await p.evaluate(javaConst(OLDSRC, 'HOME_JS')));
    console.log(`  OLD home: "${old.shelves[0].t}" ${old.shelves[0].items.length} cards, show-all link: ${old.shelves[0].more || 'none'}`);
  }
  console.log(`  NEW home: "${mix.t}" ${mix.items.length} cards, show-all link: ${mix.more || 'none'}`);
  check(mix.t === 'Vos mix' && mix.items.length === 35 && mix.items.every((x, i) => x.h === '/playlist/m' + i), 'home: all 35 cards of the shelf, in page order');
  check(mix.more === '/section/mix35', 'home: the shelf\'s "Tout afficher" link is returned');
  check(neu && neu.items.length === 4 && neu.more === '', 'home: a shelf without a show-all link has none (nothing invented)');
  await p.close();

  // 2. Virtualised /section page of 300 cards.
  p = await open(sectionHtml, '/section/mix35');
  const want = Array.from({ length: 300 }, (_, k) => '/playlist/s' + k);
  if (OLDSRC) {
    const old = JSON.parse(await p.evaluate(javaConst(OLDSRC, 'BROWSE_JS')));
    console.log(`  OLD /section: ${old.items.length}/300 cards (one read of the cards on screen, no scroll)`);
  }
  const STEP = javaConst(SRC, 'BROWSE_SCROLL_JS');
  let last = 0, still = 0, idle = 0, steps = 0, d = null;
  const t0 = Date.now();
  for (;;) { // collectBrowse's loop and stop rule (bottom, page no longer moves, 10 steps with no new card), with a time limit only
    d = JSON.parse(await p.evaluate(STEP));
    steps++;
    const n = Math.max(last, d.n);
    still = d.moved ? 0 : still + 1;
    idle = n > last ? 0 : idle + 1;
    last = n;
    if ((d.bottom && still >= 3 && idle >= 10) || Date.now() - t0 > 120000) break;
    await p.waitForTimeout(60);
  }
  console.log(`  NEW /section: ${d.n}/300 cards in ${steps} steps, ${d.shelves.length} shelf "${d.shelves[0] && d.shelves[0].t}", name "${d.name}"`);
  check(d.path === '/section/mix35' && d.name === 'Vos mix', '/section: path and h1 name');
  check(d.n === 300 && d.items.length === 300 && d.items.every((x, i) => x.h === want[i]), '/section: all 300 cards, each once, in page order');
  check(d.items.every(x => x.t === 'Titre ' + x.h.split('/').pop() && x.i === `https://img.test/${x.h.split('/').pop()}.jpg`), '/section: each card\'s own title and image');
  check(Date.now() - t0 < 120000, '/section: stopped at the real end, not by the time limit');
  await p.close();

  await browser.close();
  console.log(failed === 0 ? 'ALL PASS (MOCK fixture; not a Spotify validation)' : `${failed} FAILED (MOCK fixture)`);
  process.exit(failed ? 1 : 0);
})();
