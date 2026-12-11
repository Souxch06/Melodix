// Playlist reading test (MOCK fixture only, NOT a Spotify validation).
// Runs the real track-collection script extracted from MelodixNativeUi.java (TRACK_SCROLL_JS) against a virtualised
// list (fixture.html: only rows near the viewport exist in the DOM). Covers 10, 25, 50, 100 and 250 tracks, a playlist
// change, a rapid change during a read, and a reopened playlist. Exit code 1 on any failure.
// Run: node playlist_read_test.js   (needs the 'playwright' package and a Chromium; no Spotify, no account, no network)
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
  // Java escapes (\\ \" \n) reduced to the character they stand for, as the Java compiler does
  return pieces.join('').replace(/\\(.)/g, '$1');
}
const TRACK_SCROLL_JS = javaConst('TRACK_SCROLL_JS');
const FIXTURE = fs.readFileSync(path.join(__dirname, 'fixture.html'), 'utf8');
const sleep = (ms) => new Promise(r => setTimeout(r, ms));

// A non-virtualised page: every row is in the DOM. withLinks: the rows link to /track/ (the first reader), else the fallback.
function trackPage(n, withLinks) {
  let rows = '';
  for (let i = 0; i < n; i++) {
    const t = `Titre ${i}`, a = `Artiste ${i % 7}`, d = `${(i % 5) + 2}:${String(10 + (i % 50)).padStart(2, '0')}`;
    const inner = `<div>${t}</div><div>${a}</div><div>${d}</div>`;
    rows += withLinks
      ? `<div data-testid="tracklist-row"><a href="/track/t${i}">${inner}</a></div>`
      : `<div data-testid="tracklist-row">${inner}</div>`;
  }
  return `<!doctype html><html><body><main>${rows}</main></body></html>`;
}
function make(n, tag) {
  const a = [];
  for (let i = 0; i < n; i++) a.push({ title: `${tag}Titre ${i}`, artist: `Artiste ${i % 7}`, dur: `${(i % 5) + 2}:${String(10 + (i % 50)).padStart(2, '0')}` });
  return a;
}
// Same stop rules as collectTracks() in MelodixNativeUi.java
// Same stop rule as collectTracks() in MelodixNativeUi.java: the bottom, with no new title for several steps.
// No count cap: the number of steps depends only on the list. The delay between steps is the app's (400 ms): the page renders the rows after a scroll.
async function collect(page) {
  let still = 0, idle = 0, last = -1;
  for (;;) {
    const c = JSON.parse(await page.evaluate(TRACK_SCROLL_JS));
    const nextStill = c.moved ? 0 : still + 1;
    const nextIdle = c.n === last ? idle + 1 : 0;
    const atEnd = c.bottom && nextStill >= 3 && nextIdle >= 6, stuck = nextStill >= 15 || nextIdle >= 120;
    still = nextStill; idle = nextIdle; last = c.n;
    if (atEnd || stuck) return { titles: c.items.map(x => x.t), atEnd, stuck };
    await sleep(400);
  }
}
const same = (got, want) => got.length === want.length && got.every((t, i) => t === want[i]);

(async () => {
  const browser = await chromium.launch();
  const page = await browser.newPage({ viewport: { width: 360, height: 780 } });
  await page.route('http://fixture.test/**', r => r.fulfill({ status: 200, contentType: 'text/html; charset=utf-8', body: FIXTURE }));
  await page.goto('http://fixture.test/fixture.html');
  const setList = (list, path) => page.evaluate(([l, p]) => window.setPlaylist(l, p), [list, path]);
  const resetLikeOpenDetail = () => page.evaluate(() => { window.__mlStarted = 0; }); // what openDetail() does in the app
  let failed = 0;
  const check = (ok, label) => { if (!ok) failed++; console.log(`${ok ? 'PASS' : 'FAIL'} ${label}`); };

  for (const n of [10, 25, 50, 100, 150, 250, 500, 2000, 2500]) {
    await setList(make(n, 'A'), '/playlist/size' + n); await sleep(100);
    const r = await collect(page);
    check(same(r.titles, make(n, 'A').map(x => x.title)) && r.atEnd, `single playlist of ${n} tracks: read ${r.titles.length}, end reached`);
  }
  await setList(make(25, 'A'), '/playlist/A25'); await sleep(100); await collect(page);
  await setList(make(6, 'B'), '/playlist/B6'); await sleep(100);
  const r2 = await collect(page);
  check(same(r2.titles, make(6, 'B').map(x => x.title)), `playlist of 6 opened after one of 25: read ${r2.titles.length} (must be 6, no leftovers)`);

  await setList(make(25, 'A'), '/playlist/A25'); await sleep(100);
  await resetLikeOpenDetail();
  const r3 = await collect(page);
  check(same(r3.titles, make(25, 'A').map(x => x.title)), `same playlist reopened after a reset: read ${r3.titles.length}`);

  // rapid change: A is still being read when the user opens B (openDetail resets, then B is read)
  await setList(make(100, 'A'), '/playlist/A100'); await sleep(100);
  for (let i = 0; i < 3; i++) { await page.evaluate(TRACK_SCROLL_JS); await sleep(400); }
  await setList(make(10, 'B'), '/playlist/B10'); await resetLikeOpenDetail(); await sleep(100);
  const r4 = await collect(page);
  check(same(r4.titles, make(10, 'B').map(x => x.title)), `change during a read (A 100 -> B 10): read ${r4.titles.length}`);

  // fast succession A -> B -> C without waiting for each read to end
  await setList(make(50, 'A'), '/playlist/A50'); await resetLikeOpenDetail(); await sleep(100);
  await setList(make(25, 'B'), '/playlist/B25'); await resetLikeOpenDetail(); await sleep(100);
  await setList(make(6, 'C'), '/playlist/C6'); await resetLikeOpenDetail(); await sleep(100);
  const r5 = await collect(page);
  check(same(r5.titles, make(6, 'C').map(x => x.title)), `fast succession 50 -> 25 -> 6: read ${r5.titles.length}`);

  // same title and artist, different durations (two versions of one song): both must be read
  const dupList = [];
  for (let i = 0; i < 60; i++) dupList.push({ title: 'Hey Jude', artist: 'The Beatles', dur: `${3 + (i % 4)}:${String(10 + i).padStart(2, '0')}` });
  await setList(dupList, '/playlist/dup60'); await resetLikeOpenDetail(); await sleep(100);
  const r6 = await collect(page);
  check(r6.titles.length === 60, `same title and artist, other durations: read ${r6.titles.length} (must be 60)`);

  // Detail reader (DETAIL_JS, extracted from the source): every row of a page is read, whatever the count.
  const DETAIL_JS = javaConst('DETAIL_JS');
  for (const [label, pageHtml, want] of [
    ['liens /track/ (150 lignes sur la page)', trackPage(150, true), 150],
    ['repli sans lien (150 lignes sur la page)', trackPage(150, false), 150],
    ['liens /track/ (2500 lignes sur la page)', trackPage(2500, true), 2500],
  ]) {
    const dp = await browser.newPage();
    await dp.route('http://detail.test/**', r => r.fulfill({ status: 200, contentType: 'text/html; charset=utf-8', body: pageHtml }));
    await dp.goto('http://detail.test/page.html');
    const d = JSON.parse(await dp.evaluate(DETAIL_JS)); // DETAIL_JS already returns a JSON string
    const got = d.items.length;
    check(got === want, `detail reader, ${label}: lu ${got} (attendu ${want}, sans plafond)`);
    await dp.close();
  }
  await browser.close();
  console.log(failed === 0 ? 'ALL PASS (MOCK fixture; not a Spotify validation)' : `${failed} FAILED (MOCK fixture)`);
  process.exit(failed ? 1 : 0);
})().catch(e => { console.error(e); process.exit(2); });
