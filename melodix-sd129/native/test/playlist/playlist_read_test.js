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
    const complete = !(c.total > 0) || c.n >= c.total; // every title the header announces is read
    const atEnd = c.bottom && nextStill >= 3 && nextIdle >= (c.total > 0 ? 6 : 60) && complete, stuck = (nextStill >= 15 && c.total > 0 && complete && nextIdle >= 6) || nextIdle >= 120;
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

  // Virtualised list in a page that scrolls at the document level (no list scroller): the reader must scroll the window and read all 150.
  {
    const WIN = `<!doctype html><html><body style="margin:0"><div style="height:200px">header 150 titres</div><div id="sp" style="position:relative"><div id="w" style="position:absolute;left:0;right:0"></div></div>
<script>var N=150,R=56,list=[];for(var i=0;i<N;i++)list.push('Titre '+i);var sp=document.getElementById('sp'),w=document.getElementById('w');
sp.style.height=(N*R)+'px';
function render(){var first=Math.max(0,Math.floor((scrollY-200)/R)-3),last=Math.min(N,Math.ceil((scrollY-200+innerHeight)/R)+3);w.style.top=(first*R)+'px';w.innerHTML='';
for(var k=first;k<last;k++){var d=document.createElement('div');d.setAttribute('data-testid','tracklist-row');d.style.height=R+'px';d.innerText=list[k]+'\\\\nArtiste '+(k%7)+'\\\\n3:'+(10+k%50);w.appendChild(d);}}
addEventListener('scroll',render);render();
</script></body></html>`;
    const wp = await browser.newPage({ viewport: { width: 360, height: 780 } });
    await wp.setContent(WIN);
    await sleep(200);
    const r = await collect(wp);
    check(r.titles.length === 150 && r.atEnd, `virtualised list, window scroller (no list scroller): read ${r.titles.length} (must be 150, end reached)`);
    await wp.close();
  }

  // Virtualised grid (the failing markup): every row of the window has role=row and aria-rowindex, only half carry the test id,
  // the header has no count. The old reader took only the test-id rows (75 of 150, every other title); the reader must take all 150, in order.
  {
    const N = 150, R = 56;
    const GRID = `<!doctype html><html><body style="margin:0"><div style="height:120px">header</div>
<div id="g" role="grid" aria-rowcount="${N+1}" style="position:relative;height:${N*R}px"><div id="hdr" role="row" aria-rowindex="1"><div role="columnheader">Titre</div></div><div id="w" style="position:absolute;left:0;right:0"></div></div>
<script>var N=${N},R=${R};function t(k){return 'Titre '+k;}
function render(){var top=scrollY-120;var first=Math.max(0,Math.floor(top/R)-2),last=Math.min(N,first+14);var w=document.getElementById('w');w.style.top=(first*R)+'px';w.innerHTML='';
for(var k=first;k<last;k++){var d=document.createElement('div');d.setAttribute('role','row');d.setAttribute('aria-rowindex',String(k+2));d.style.height=R+'px';
 if(k%2===0)d.setAttribute('data-testid','tracklist-row');d.innerText=t(k)+'\\nArtiste '+(k%7)+'\\n3:'+(10+k%50);w.appendChild(d);}}
addEventListener('scroll',render);render();
</script></body></html>`;
    const gp = await browser.newPage({ viewport: { width: 360, height: 400 } });
    await gp.setContent(GRID);
    await sleep(200);
    const r = await collect(gp);
    const want = Array.from({ length: N }, (_, k) => 'Titre ' + k);
    check(same(r.titles.map(x => x.split('\n')[0]), want) && r.titles.length === N, `grid with role=row rows: read ${r.titles.length} of ${N}, in order and complete (test-id rows only gave every other title before)`);
    await gp.close();
  }

  // Identical rows (same title, artist and duration) that are different tracks: each row has its own aria-rowindex, so all 60 are read.
  {
    let rows = '';
    for (let i = 1; i <= 60; i++) rows += `<div data-testid="tracklist-row" aria-rowindex="${i}"><div>Same</div><div>Same artist</div><div>3:30</div></div>`;
    const dp = await browser.newPage({ viewport: { width: 360, height: 780 } });
    await dp.route('http://dup.test/**', r => r.fulfill({ status: 200, contentType: 'text/html; charset=utf-8', body: `<!doctype html><html><body><main>${rows}<div style="height:3000px"></div></main></body></html>` }));
    await dp.goto('http://dup.test/page.html');
    const r = await collect(dp);
    check(r.titles.length === 60, `identical rows with aria-rowindex (different tracks): read ${r.titles.length} (must be 60)`);
    await dp.close();
  }

  // Lazy loading: the page shows 26 rows, the next rows arrive ~3 s after the bottom is reached, and the header announces 150.
  // The read must not end at 26: it waits for the announced count.
  const LAZY = `<!doctype html><html><body style="margin:0"><main><div style="height:300px">150 titres, 10 h</div><div id="l"></div><div id="f" style="height:800px"></div></main>
<script>var all=[],N=150,n=0,busy=false;for(var i=0;i<N;i++)all.push('Lazy '+i);
function add(k){for(var j=0;j<k&&n<N;j++,n++){var d=document.createElement('div');d.setAttribute('data-testid','tracklist-row');d.style.height='56px';d.innerText='Lazy '+n+'\\nArtiste '+(n%7)+'\\n3:'+String(10+n%50);document.getElementById('l').appendChild(d);}}
add(26);
setInterval(function(){if(busy||n>=N)return;if(innerHeight+scrollY>=document.documentElement.scrollHeight-10){busy=true;setTimeout(function(){add(26);busy=false;},3000);}},300);
</script></body></html>`;
  {
    const lp = await browser.newPage({ viewport: { width: 360, height: 780 } });
    await lp.route('http://lazy.test/**', r => r.fulfill({ status: 200, contentType: 'text/html; charset=utf-8', body: LAZY }));
    await lp.goto('http://lazy.test/page.html');
    const r = await collect(lp);
    check(r.titles.length === 150 && r.atEnd, `lazy list, header announces 150: read ${r.titles.length} (must be 150, not stopped at 26)`);
    await lp.close();
  }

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
