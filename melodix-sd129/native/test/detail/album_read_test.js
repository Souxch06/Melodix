// Album page reading test (MOCK fixture only, NOT a Spotify validation).
// Runs the real DETAIL_JS and TRACK_SCROLL_JS extracted from MelodixNativeUi.java against a two-disc album page:
// release date, copyright lines, artist links, disc headings with their first aria-rowindex, "more by" shelf.
// Run: node album_read_test.js   (needs 'playwright' and a Chromium; no Spotify, no network)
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
const DETAIL_JS = javaConst('DETAIL_JS');
const TRACK_SCROLL_JS = javaConst('TRACK_SCROLL_JS');

// Disc 1: rows 2-4 (heading is row 1+), disc 2 starts at row 6 (its heading takes row 5).
let rows = '', idx = 2;
const row = (t, a) => `<div role="row" aria-rowindex="${idx++}" data-testid="tracklist-row"><div>${t}</div><div>${a}</div><div>3:1${idx % 10}</div></div>`;
rows += `<div role="row" aria-rowindex="${idx++}"><span>Disque 1</span></div>`;
for (const t of ['Un', 'Deux', 'Trois']) rows += row(t, 'Artiste A');
rows += `<div role="row" aria-rowindex="${idx++}"><span>CD 2</span></div>`;
for (const t of ['Quatre', 'Cinq']) rows += row(t, 'Artiste A');
const PAGE = `<!doctype html><html><body><main>
<h1>Double Album</h1><a href="/artist/a1">Artiste A</a><a href="/artist/a2">Invité B</a>
<div role="grid" aria-rowcount="8"><div role="row" aria-rowindex="1"><div role="columnheader">#</div></div>${rows}</div>
<span>12 mai 2023</span><p>© 2023 Label Un</p><p>℗ 2023 Label Deux</p>
<section><h2>Plus de Artiste A</h2>
<div data-encore-id="card"><a href="/album/m1">Autre album</a><div>2021</div></div>
<div data-encore-id="card"><a href="/album/m2">Encore un</a><div>2019</div><a href="/artist/zz">Carte artiste</a></div></section>
</main></body></html>`;

(async () => {
  const browser = await chromium.launch();
  const page = await browser.newPage();
  await page.route('http://fixture.test/**', r => r.fulfill({ status: 200, contentType: 'text/html; charset=utf-8', body: PAGE }));
  await page.goto('http://fixture.test/album/x1');
  let failed = 0;
  const check = (ok, label) => { if (!ok) failed++; console.log(`${ok ? 'PASS' : 'FAIL'} ${label}`); };
  const d = JSON.parse(await page.evaluate(DETAIL_JS));
  check(d.rel === '12 mai 2023', `release date read: ${d.rel}`);
  check(d.cp.length === 2 && d.cp[0].startsWith('©') && d.cp[1].startsWith('℗'), `copyright lines read: ${JSON.stringify(d.cp)}`);
  check(d.ar.length === 2 && d.ar[0].h === '/artist/a1' && d.ar[1].t === 'Invité B', `artist links (card artist excluded): ${JSON.stringify(d.ar)}`);
  check(JSON.stringify(d.dc) === JSON.stringify([{ t: 'Disque 1', r: 3 }, { t: 'CD 2', r: 7 }]), `disc headings with first row index: ${JSON.stringify(d.dc)}`);
  check(d.albums.length === 2 && d.albums[0].h === '/album/m1', `"more by" shelf cards: ${d.albums.map(a => a.h)}`);
  const c = JSON.parse(await page.evaluate(TRACK_SCROLL_JS));
  check(c.items.length === 5 && c.items.map(x => x.r).join() === '3,4,5,7,8', `scroll read keeps the row index: ${c.items.map(x => x.r)}`);
  // a page with no extra data shows nothing
  await page.setContent('<!doctype html><main><h1>Simple</h1><div data-testid="tracklist-row">A<br>B</div></main>');
  const e = JSON.parse(await page.evaluate(DETAIL_JS));
  check(e.rel === '' && e.cp.length === 0 && e.ar.length === 0 && e.dc.length === 0, 'non-album page: no release/copyright/artists/discs');
  // playlist owner: avatar present, avatar absent, and not read on non-playlist pages
  const own = (img) => `<!doctype html><main><h1>Liste</h1><a href="/user/u1?si=1">${img ? '<img src="https://i.scdn.co/image/avatar">' : ''}</a><a href="/user/u1">Alice</a></main>`;
  await page.route('http://fixture.test/playlist/**', r => r.fulfill({ status: 200, contentType: 'text/html; charset=utf-8', body: own(true) }));
  await page.goto('http://fixture.test/playlist/p1');
  let w = JSON.parse(await page.evaluate(DETAIL_JS));
  check(w.ownerName === 'Alice' && w.ownerImg === 'https://i.scdn.co/image/avatar', `owner with avatar: ${w.ownerName} ${w.ownerImg}`);
  await page.route('http://fixture.test/playlist/q/**', r => r.fulfill({ status: 200, contentType: 'text/html; charset=utf-8', body: own(false) }));
  await page.goto('http://fixture.test/playlist/q/1');
  w = JSON.parse(await page.evaluate(DETAIL_JS));
  check(w.ownerName === 'Alice' && w.ownerImg === '', 'owner without avatar: name only, no invented image');
  check(e.ownerName === '' && e.ownerImg === '', 'non-playlist page: no owner');
  await browser.close();
  console.log(failed ? `FAILED ${failed}` : 'ALL PASS');
  process.exit(failed ? 1 : 0);
})();
