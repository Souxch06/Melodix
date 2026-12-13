// The announced total of a playlist (MOCK fixtures only, NOT a Spotify validation).
// The header counter must show the page's own total, never the number of rows read so far: TRACK_SCROLL_JS has to return the same
// `total` from its FIRST poll to its last, whatever number of rows is rendered, and follow the page when the page announces another one.
const fs = require('fs'), path = require('path');
const { chromium } = require('playwright');
const JAVA = process.env.MELODIX_JAVA || path.join(__dirname, '..', '..', 'src', 'com', 'melodix', 'nativeui', 'MelodixNativeUi.java');
function javaConst(name) {
  const src = fs.readFileSync(JAVA, 'utf8'), i = src.indexOf('String ' + name + ' = '), j = src.indexOf(';\n', i);
  return [...src.slice(i, j).split('=').slice(1).join('=').matchAll(/"((?:[^"\\]|\\.)*)"/g)].map(m => m[1]).join('').replace(/\\(.)/g, '$1');
}
const TRACK = javaConst('TRACK_SCROLL_JS');
const sleep = ms => new Promise(r => setTimeout(r, ms));
// rendered = how many rows are in the DOM (a virtualised list renders only a window of a much longer list)
function html({ header, rowcount, rendered, sidebar = '<div>58 titres</div>' }) {
  const rows = Array.from({ length: rendered }, (_, i) => `<div role="row" aria-rowindex="${i + 2}" style="height:56px">${i + 1}\nTitre ${i}\nArtiste ${i % 5}</div>`).join('');
  return `<!doctype html><html><body style="margin:0"><aside>${sidebar}</aside><main><div id="hd"><h1>Ma playlist</h1>${header ? `<span id="cnt">${header}</span>` : ''}</div>
<div id="sc" style="height:400px;overflow:auto"><div role="grid"${rowcount ? ` aria-rowcount="${rowcount}"` : ''}><div role="row" aria-rowindex="1"><div role="columnheader">#</div></div>${rows}</div></div></main></body></html>`;
}
(async () => {
  const b = await chromium.launch(); let failed = 0;
  const check = (ok, l) => { if (!ok) failed++; console.log(`${ok ? 'PASS' : 'FAIL'} ${l}`); };
  const series = async (pg, polls) => { const out = []; for (let i = 0; i < polls; i++) { out.push(JSON.parse(await pg.evaluate(TRACK))); await sleep(30); } return out; };
  const fresh = async h => { const pg = await b.newPage({ viewport: { width: 360, height: 700 } }); await pg.setContent(h); await pg.evaluate(() => { window.__mlStarted = 0; }); return pg; };
  const same = (r, want) => r.every(c => c.total === want);

  let pg = await fresh(html({ header: '120 titres, 8 h 12 min', rowcount: 121, rendered: 12 }));
  let r = await series(pg, 6);
  check(same(r, 120) && r[0].n < 120, `virtualised list (12 rows in the DOM): total is 120 from the first poll (rows read at first poll: ${r[0].n}), same on all ${r.length} polls`); await pg.close();

  pg = await fresh(html({ header: '1 234 titres, 82 h', rendered: 10 })); r = await series(pg, 3);
  check(same(r, 1234), `thousands separator (no-break space): total ${r[0].total} (1234)`); await pg.close();

  for (const [txt, want] of [['26 songs', 26], ['26 canciones', 26], ['26 Titel', 26], ['26 morceaux', 26], ['1 titre', 1]]) {
    pg = await fresh(html({ header: txt, rendered: 8 })); r = await series(pg, 2);
    check(same(r, want), `header in another language "${txt}": total ${r[0].total} (${want})`); await pg.close();
  }

  pg = await fresh(html({ rowcount: 51, rendered: 10 })); r = await series(pg, 3);
  check(same(r, 50), `no header: the grid's aria-rowcount minus the header row is used: total ${r[0].total} (50)`); await pg.close();

  pg = await fresh(html({ rendered: 10 })); r = await series(pg, 3);
  check(same(r, 0), `no header and no rowcount: total is 0 (unknown), never the sidebar's "58 titres" nor the rows read: total ${r[0].total}`); await pg.close();

  pg = await fresh(html({ header: '30 titres', rendered: 10 })); const a = await series(pg, 2);
  await pg.evaluate(() => { document.getElementById('cnt').textContent = '28 titres'; });
  const bb = await series(pg, 2);
  check(same(a, 30) && same(bb, 28), `modified playlist: the header says 30 then 28 -> total follows the page (${a[0].total} then ${bb[0].total})`); await pg.close();

  pg = await fresh(html({ header: '12 songs', rendered: 10, sidebar: '<div>58 titres</div><div role="grid" aria-rowcount="400"><div role="row">x</div></div>' })); r = await series(pg, 2);
  check(same(r, 12), `a sidebar grid with its own rowcount and a "58 titres" decoy do not override the playlist header: total ${r[0].total} (12)`); await pg.close();

  await b.close();
  console.log(failed ? `${failed} FAILED (MOCK fixture)` : 'ALL PASS (MOCK fixture; not a Spotify validation)');
  process.exit(failed ? 1 : 0);
})().catch(e => { console.error(e); process.exit(2); });
