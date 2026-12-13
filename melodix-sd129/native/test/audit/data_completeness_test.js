// Data completeness regressions (MOCK fixtures only, NOT a Spotify validation).
// Runs the real TRACK_SCROLL_JS and LIBRARY_JS extracted from MelodixNativeUi.java on small static pages.
const fs = require('fs'), path = require('path');
const { chromium } = require('playwright');
const JAVA = process.env.MELODIX_JAVA || path.join(__dirname, '..', '..', 'src', 'com', 'melodix', 'nativeui', 'MelodixNativeUi.java');
function javaConst(name) {
  const src = fs.readFileSync(JAVA, 'utf8'), i = src.indexOf('String ' + name + ' ='), j = src.indexOf(';\n', i);
  return [...src.slice(i, j).split('=').slice(1).join('=').matchAll(/"((?:[^"\\]|\\.)*)"/g)].map(m => m[1]).join('').replace(/\\(.)/g, '$1');
}
const TRACK = javaConst('TRACK_SCROLL_JS'), LIB = javaConst('LIBRARY_JS');
let failed = 0;
const check = (ok, l) => { if (!ok) failed++; console.log(`${ok ? 'PASS' : 'FAIL'} ${l}`); };
(async () => {
  const b = await chromium.launch(), pg = await b.newPage({ viewport: { width: 360, height: 780 } });
  const read = async html => { await pg.setContent(html); await pg.evaluate(() => { window.__mlStarted = 0; }); return JSON.parse(await pg.evaluate(TRACK)); };
  const row = (inner, attrs = '') => `<div role="row" ${attrs}>${inner}</div>`;
  const cells = (t, a, d, ix) => (ix ? `<div>${ix}</div>` : '') + `<div>${t}</div><div>${a}</div><div>${d}</div>`;
  // 1. grid rows with only role=row (no data-testid, no aria-rowindex): sibling of the 'Flex and chill' failure
  let h = '<main><div role="grid"><div role="row"><div role="columnheader">Titre</div></div>';
  for (let i = 0; i < 30; i++) h += row(cells('T' + i, 'A' + i, '3:1' + (i % 10)));
  let r = await read(h + '</div></main>');
  check(r.n === 30, `role=row grid without aria-rowindex: read ${r.n} of 30`);
  // 2. identical rows without aria-rowindex: each is its own track
  h = '<main>'; for (let i = 0; i < 5; i++) h += `<div data-testid="tracklist-row">${cells('Same', 'Art', '3:30')}</div>`;
  r = await read(h + '</main>');
  check(r.n === 5, `5 identical rows without aria-rowindex: read ${r.n} (must be 5)`);
  // 3. a title made only of digits ('22', '1999') is a title, not the index cell
  h = '<main>' + [['22', 'Taylor'], ['1999', 'Prince'], ['Plain', 'Z']].map(([t, a], i) => row(cells(t, a, '3:00', i + 1), `aria-rowindex="${i + 2}"`)).join('') + '</main>';
  r = await read(h);
  check(r.items.map(x => x.t).join('|') === '22|1999|Plain', `digit-only titles kept: ${r.items.map(x => x.t).join('|')}`);
  // 4. library fallback cards: two playlists with the same name and subtitle, different links
  const libHtml = '<main>' + ['a', 'b', 'c'].map(k => `<div data-encore-id="card"><a href="/playlist/${k}">Mix</a><div>Playlist \u2022 Moi</div></div>`).join('') + '</main>';
  await pg.route('http://lib.test/**', rt => rt.fulfill({ status: 200, contentType: 'text/html; charset=utf-8', body: libHtml }));
  await pg.goto('http://lib.test/collection');
  await pg.evaluate(LIB.replace('__ID__', '1')); // first call resets
  const lib = JSON.parse(await pg.evaluate(LIB.replace('__ID__', '1')));
  check(lib.items.length === 3, `3 playlists sharing title and subtitle: read ${lib.items.length} (must be 3)`);
  // 5. DETAIL_JS: local files / unavailable tracks (no /track/ link) stay in the list, flagged u; a track listed twice stays twice
  const DET = javaConst('DETAIL_JS');
  await pg.setContent('<main>' + ['A', 'B', 'A'].map((k, i) => `<div role="row" aria-rowindex="${i + 2}"><a href="/track/${k}">T${k}</a><span>Art</span></div>`).join('') + '<div role="row" aria-rowindex="5"><span>Local file</span><span>Me</span></div></main>');
  const dj = JSON.parse(await pg.evaluate(DET));
  check(dj.items.length === 4 && dj.items[3].h === '' && dj.items[3].u === 1 && !dj.items[0].u, `detail: 4 rows (dup link + linkless local file flagged u): ${JSON.stringify(dj.items.map(x => x.t + (x.u ? '*' : '')))}`);
  await b.close();
  console.log(failed ? `${failed} FAILED (MOCK fixture)` : 'ALL PASS (MOCK fixture; not a Spotify validation)');
  process.exit(failed ? 1 : 0);
})().catch(e => { console.error(e); process.exit(2); });
