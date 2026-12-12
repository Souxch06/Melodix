// "Parcourir tout" and category page reading test (MOCK fixture only, NOT a Spotify validation).
// Runs the real CATEGORIES_JS and BROWSE_JS extracted from MelodixNativeUi.java against mock pages:
// a /search page with 40 category cards, and a /genre page with 5 shelves of cards (some without data-encore-id / data-testid).
// Run: node genre_read_test.js   (needs the 'playwright' package and a Chromium; no Spotify, no account, no network)
const fs = require('fs');
const path = require('path');
const { chromium } = require('playwright');

const JAVA = process.env.MELODIX_JAVA || path.join(__dirname, '..', '..', 'src', 'com', 'melodix', 'nativeui', 'MelodixNativeUi.java');
const SRC = fs.readFileSync(JAVA, 'utf8');
// A Java string constant: its literals joined, and any other constant it concatenates (BROWSE_JS uses HOME_JS) resolved.
function javaConst(name) {
  const i = SRC.indexOf('String ' + name + ' = ');
  if (i < 0) throw new Error('constant not found: ' + name);
  const body = SRC.slice(i, SRC.indexOf(';\n', i)).split('=').slice(1).join('=');
  return [...body.matchAll(/"((?:[^"\\]|\\.)*)"|\b([A-Z][A-Z_]+)\b/g)]
    .map(m => m[1] !== undefined ? m[1].replace(/\\(.)/g, (_, c) => c === 'n' ? '\n' : c).replace(/\\u([0-9a-f]{4})/gi, (_, h) => String.fromCharCode(parseInt(h, 16))) : javaConst(m[2]))
    .join('');
}
const CATEGORIES_JS = javaConst('CATEGORIES_JS');
const BROWSE_JS = javaConst('BROWSE_JS');

// /search home: 40 cards, Spotify-like: the link wraps a coloured div with the title and a tilted image; even ones are /genre/,
// odd ones /section/; every 5th has no image, every 7th has its colour on the parent instead of inside the link.
function searchPage() {
  const want = [];
  let html = '<section><h2>Parcourir tout</h2><div class="grid">';
  for (let i = 0; i < 40; i++) {
    const h = i % 2 ? `/section/s${i}` : `/genre/g${i}`, rgb = [10 + i, 100, 200 - i], col = `rgb(${rgb.join(',')})`;
    const img = i % 5 === 4 ? '' : `<img src="https://i.scdn.co/image/cat${i}">`;
    const inner = i % 7 === 6 ? `<span>Cat ${i}</span>${img}` : `<div style="background-color:${col}"><span>Cat ${i}</span>${img}</div>`;
    html += i % 7 === 6 ? `<div style="background-color:${col}"><a href="${h}?si=x">${inner}</a></div>` : `<div><a href="${h}">${inner}</a></div>`;
    want.push({ h, t: `Cat ${i}`, i: img ? `https://i.scdn.co/image/cat${i}` : '', c: rgb });
  }
  html += '</div></section>';
  return { html: `<!doctype html><html><body style="background:#121212"><main style="background:#121212">${html}</main></body></html>`, want };
}

// /genre page: h1 and 5 shelves of 6 cards (playlists, albums, artists); shelves 2 and 4 use plain divs without data-encore-id.
function genrePage() {
  const kinds = ['playlist', 'album', 'artist', 'playlist', 'album'];
  const want = [];
  let html = '<h1>Pop</h1>';
  kinds.forEach((k, s) => {
    const items = [];
    html += `<section aria-label="Shelf ${s}"><h2>Shelf ${s}</h2><div>`;
    for (let j = 0; j < 6; j++) {
      const h = `/${k}/${k[0]}${s}${j}`, t = `${k} ${s}.${j}`, sub = `Sub ${s}.${j}`;
      const attrs = s % 2 ? '' : ' data-encore-id="card"';
      html += `<div${attrs}><img src="https://i.scdn.co/image/${s}${j}"><a href="${h}">${t}</a><div>${sub}</div></div>`;
      items.push({ h, t, s: sub, i: `https://i.scdn.co/image/${s}${j}` });
    }
    html += '</div></section>';
    want.push({ t: `Shelf ${s}`, items });
  });
  return { html: `<!doctype html><html><body><main>${html}</main></body></html>`, want };
}

(async () => {
  const browser = await chromium.launch();
  let failed = 0;
  const check = (ok, label) => { if (!ok) failed++; console.log(`${ok ? 'PASS' : 'FAIL'} ${label}`); };
  const open = async (page, url) => {
    const p = await browser.newPage({ viewport: { width: 360, height: 780 } });
    await p.route('http://fixture.test/**', r => r.fulfill({ status: 200, contentType: 'text/html; charset=utf-8', body: page.html }));
    await p.goto('http://fixture.test' + url);
    return p;
  };

  const sp = searchPage();
  let p = await open(sp, '/search');
  const c = JSON.parse(await p.evaluate(CATEGORIES_JS));
  const ok = (x, w) => x.h === w.h && x.t === w.t && x.i === w.i && JSON.stringify(x.c) === JSON.stringify(w.c);
  const good = c.cats.filter((x, k) => sp.want[k] && ok(x, sp.want[k])).length;
  console.log(`  /search: ${c.cats.length} catégories lues, justes (lien, titre, image, couleur) ${good}/40`);
  check(c.path === '/search', `/search: path ${c.path}`);
  check(c.cats.length === 40 && good === 40, '/search: 40 categories in page order, right link/title/image/colour');
  check(c.cats.filter(x => x.i === '').length === 8, '/search: no image invented for the 8 cards without one');
  await p.close();

  const gp = genrePage();
  p = await open(gp, '/genre/g0');
  const g = JSON.parse(await p.evaluate(BROWSE_JS));
  const sk = s => s.items.map(x => `${x.h}|${x.t}|${x.s}|${x.i}`).join(',');
  const shelvesOk = g.shelves.length === 5 && g.shelves.every((s, k) => s.t === gp.want[k].t && sk(s) === sk(gp.want[k]));
  console.log(`  /genre/g0: nom "${g.name}", ${g.shelves.length} étagères, ${g.items.length} cartes`);
  check(g.path === '/genre/g0' && g.name === 'Pop', '/genre: path and h1 name');
  check(shelvesOk, '/genre: 5 shelves, titles and every card (link, title, subtitle, image), with and without data-encore-id');
  check(g.items.length === 30, '/genre: items = the 30 cards (what the detail poll waits for)');
  check(g.items.filter(x => x.round).every(x => x.h.startsWith('/artist/')) && g.items.filter(x => x.round).length === 6, '/genre: artist cards marked round');
  await p.close();

  // An empty page gives nothing, not placeholders.
  p = await open({ html: '<!doctype html><html><body><main><h1>Vide</h1></main></body></html>' }, '/section/empty');
  const e = JSON.parse(await p.evaluate(BROWSE_JS)), ec = JSON.parse(await p.evaluate(CATEGORIES_JS));
  check(e.items.length === 0 && e.shelves.length === 0 && ec.cats.length === 0, 'empty page: no shelves, no cards, no categories');
  await p.close();

  await browser.close();
  console.log(failed === 0 ? 'ALL PASS (MOCK fixture; not a Spotify validation)' : `${failed} FAILED (MOCK fixture)`);
  process.exit(failed ? 1 : 0);
})();
