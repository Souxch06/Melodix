// Home reading bench (MOCK fixtures in this file, NOT a Spotify validation: the real home markup is not known here).
// Runs HOME_JS extracted from MelodixNativeUi.java, and the old HOME_JS from git (commit OLD_REF) for comparison, on
// several plausible home structures. Checks the NEW code reads every shelf with its own cards. Exit code 1 on failure.
// Run: node home_read_test.js   (needs 'playwright' and a Chromium; no Spotify, no account, no network)
const fs = require('fs');
const path = require('path');
const { execFileSync } = require('child_process');
const { chromium } = require('playwright');

const JAVA = process.env.MELODIX_JAVA || path.join(__dirname, '..', '..', 'src', 'com', 'melodix', 'nativeui', 'MelodixNativeUi.java');
const OLD_REF = '5b636e1a'; // last commit with the old HOME_JS (main section only, merge by title, 12 shelves max)
function javaConst(src, name) {
  const i = src.indexOf('String ' + name + ' = ');
  if (i < 0) throw new Error('constant not found: ' + name);
  const j = src.indexOf(';\n', i);
  const pieces = [...src.slice(i, j).split('=').slice(1).join('=').matchAll(/"((?:[^"\\]|\\.)*)"/g)].map(m => m[1]);
  return pieces.join('').replace(/\\(.)/g, '$1');
}
const NEW = javaConst(fs.readFileSync(JAVA, 'utf8'), 'HOME_JS');
let OLD = null;
try {
  const rel = path.relative(execFileSync('git', ['rev-parse', '--show-toplevel'], { cwd: __dirname }).toString().trim(), JAVA);
  OLD = javaConst(execFileSync('git', ['show', `${OLD_REF}:${rel}`], { cwd: __dirname, maxBuffer: 64 << 20 }).toString(), 'HOME_JS');
} catch (e) { console.log('old HOME_JS not available from git: comparison skipped'); }

// A card as Spotify draws one: cover, title link, subtitle with an artist link (that link is not a separate item).
const card = (id, kind = 'playlist') =>
  `<div data-encore-id="card" aria-labelledby="ct-${id}"><img src="https://img.test/${id}.jpg">` +
  `<a href="/${kind}/${id}" id="ct-${id}"><p>Titre ${id}</p></a><div><a href="/artist/by${id}">Artiste ${id}</a></div></div>`;
const cards = (p, n) => Array.from({ length: n }, (_, i) => card(`${p}${i}`)).join('');
const page = (body) => `<!doctype html><html><body><nav><a href="/playlist/sidebar">Bibliothèque</a></nav><main>${body}</main></body></html>`;
const titles6 = ['Conçu pour vous', 'Écoutés récemment', 'Vos mix', 'Nouveautés', 'Podcasts', 'Artistes populaires'];

const F = {
  'a old markup (main section > h2 + cards)': {
    html: page([0, 1, 2].map(k => `<section><h2>${titles6[k]}</h2><div>${cards('a' + k, 5)}</div></section>`).join('')),
    want: [0, 1, 2].map(k => [titles6[k], 5]),
  },
  'b 6 section[data-testid=component-shelf] in div[data-testid=home-page]': {
    html: page(`<div data-testid="home-page">${titles6.map((t, k) => `<section data-testid="component-shelf" aria-label="${t}"><div><h2><a href="/section/${k}">${t}</a></h2></div><div data-testid="grid-container">${cards('b' + k, 6)}</div></section>`).join('')}</div>`),
    want: titles6.map(t => [t, 6]),
  },
  'b2 6 component-shelf blocks inside one section[data-testid=home-page]': {
    html: page(`<section data-testid="home-page">${titles6.map((t, k) => `<div data-testid="component-shelf"><h2>${t}</h2><div>${cards('c' + k, 6)}</div></div>`).join('')}</section>`),
    want: titles6.map(t => [t, 6]),
  },
  'c no data-testid: aria-labelledby / role=region aria-label / aria-label only': {
    html: page(`<div><div aria-labelledby="h1"><span id="h1">${titles6[0]}</span><div>${cards('d0', 4)}</div></div>` +
      `<div role="region" aria-label="${titles6[1]}"><div>${cards('d1', 4)}</div></div>` +
      `<div aria-label="${titles6[2]}"><div>${cards('d2', 4)}</div></div>` +
      `<div><div role="heading" aria-level="2">${titles6[3]}</div><div>${cards('d3', 4)}</div></div></div>`),
    want: titles6.slice(0, 4).map(t => [t, 4]),
  },
  'd two shelves with the same title, different cards': {
    html: page(`<section><h2>Pour vous</h2>${cards('e0', 5)}</section><section><h2>Pour vous</h2>${cards('e1', 5)}</section>`),
    want: [['Pour vous', 5], ['Pour vous', 5]],
  },
  'e untitled sections': {
    html: page(`<section>${cards('f0', 3)}</section><section>${cards('f1', 3)}</section><section>${cards('f2', 3)}</section>`),
    want: [['Sélections Spotify', 3], ['Sélections Spotify', 3], ['Sélections Spotify', 3]],
  },
  'f 15 shelves (no small cap on the number of shelves)': {
    html: page(Array.from({ length: 15 }, (_, k) => `<section><h2>Rayon ${k}</h2>${cards('g' + k, 3)}</section>`).join('')),
    want: Array.from({ length: 15 }, (_, k) => [`Rayon ${k}`, 3]),
  },
};

(async () => {
  const browser = await chromium.launch();
  const p = await browser.newPage();
  let failed = 0;
  for (const [name, f] of Object.entries(F)) {
    await p.route('http://home.test/**', r => r.fulfill({ status: 200, contentType: 'text/html; charset=utf-8', body: f.html }));
    await p.goto('http://home.test/');
    const run = async (js) => JSON.parse(await p.evaluate(js));
    const n = await run(NEW);
    const got = n.shelves.map(s => [s.t, s.items.length]);
    // each card read once, with its own title and cover, never the subtitle's artist link, never the sidebar
    const itemsOk = n.shelves.every(s => s.items.every(it => /^\/playlist\//.test(it.h) && it.h !== '/playlist/sidebar'
      && it.t === 'Titre ' + it.h.split('/')[2] && it.i === `https://img.test/${it.h.split('/')[2]}.jpg`));
    const ok = JSON.stringify(got) === JSON.stringify(f.want) && itemsOk && n.path === '/';
    if (!ok) failed++;
    const o = OLD ? (await run(OLD)).shelves : null;
    console.log(`${ok ? 'PASS' : 'FAIL'} ${name}: new=${got.length} shelves${OLD ? `, old=${o.length}` : ''}` +
      (ok ? '' : `\n  got ${JSON.stringify(got)}\n  want ${JSON.stringify(f.want)} itemsOk=${itemsOk}`) +
      (o ? `\n  old: ${JSON.stringify(o.map(s => [s.t, s.items.length]))}` : ''));
    await p.unroute('http://home.test/**');
  }
  await browser.close();
  console.log(failed ? `${failed} FAIL` : 'all PASS (MOCK fixtures only)');
  process.exit(failed ? 1 : 0);
})().catch(e => { console.error(e); process.exit(2); });
