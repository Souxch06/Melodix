// Partial-retrieval scenarios of the playlist read (MOCK fixtures only, NOT a Spotify validation).
// Real TRACK_SCROLL_JS + the real stop rules: readStep, gapNote, repairStep, countLabel, mayRender are TRANSLATED FROM THE JAVA SOURCE at run time
// (javaFn below), so the bench cannot drift from MelodixNativeUi.java. collectTracks itself is mirrored step by step in read().
// Lists of 26, 51, 80, 81, 200, 2500 rows served in chunks of 25 by a virtualised page (rows exist only near the viewport, skeleton rows for chunks not yet delivered).
// Scenarios: ordered, OUT OF ORDER chunks, INCOMPLETE chunks (10 of 25 first), a chunk that FAILS ONCE, a chunk that FAILS FOR EVER, a SLOW chunk (40 s),
// page change during loading, back-and-forth. Time is scaled 1:10 (a 400 ms step runs in 40 ms).
// Run: node playlist_partial_test.js [N ...]    (needs 'playwright' + Chromium; no Spotify, no network)
const fs = require('fs'), path = require('path');
const { chromium } = require('playwright');
const JAVA = process.env.MELODIX_JAVA || path.join(__dirname, '..', '..', 'src', 'com', 'melodix', 'nativeui', 'MelodixNativeUi.java');
const SRC = fs.readFileSync(JAVA, 'utf8');
function javaConst(name) {
  const i = SRC.indexOf('String ' + name + ' = '), j = SRC.indexOf(';\n', i);
  return [...SRC.slice(i, j).split('=').slice(1).join('=').matchAll(/"((?:[^"\\]|\\.)*)"/g)].map(m => m[1]).join('').replace(/\\(.)/g, '$1');
}
// A static Java method with a simple body (ints, booleans, ternaries, string concatenation) turned into a JS function.
function javaFn(name, consts = {}) {
  const m = new RegExp('static\\s+[\\w\\[\\]]+\\s+' + name + '\\(([^)]*)\\)\\s*\\{').exec(SRC);
  if (!m) throw new Error('method not found: ' + name);
  let i = m.index + m[0].length, d = 1; const s = i;
  while (d > 0) { const ch = SRC[i++]; if (ch === '{') d++; else if (ch === '}') d--; }
  const body = SRC.slice(s, i - 1).replace(/\b(?:boolean|int|double|String)\s+(\w+)\s*=/g, 'let $1 =').replace(/\b(?:boolean|int|double|String)\s+(\w+)\s*;/g, 'let $1;').replace(/\(double\)\s*/g, '');
  const params = m[1].split(',').map(p => p.trim().split(/\s+/).pop()).filter(Boolean);
  return new Function(...Object.keys(consts), ...params, body).bind(null, ...Object.values(consts));
}
function javaNum(name) { return +new RegExp('static final int ' + name + ' = (\\d+)').exec(SRC)[1]; }
const TRACK = javaConst('TRACK_SCROLL_JS');
const readStep = javaFn('readStep', { GIVE_UP_IDLE: javaNum('GIVE_UP_IDLE') }), repairStep = javaFn('repairStep'), gapNote = javaFn('gapNote'), countLabel = javaFn('countLabel');
const mayRender = javaFn('mayRender');
const sleep = ms => new Promise(r => setTimeout(r, ms)), SC = 0.1, CH = 25;

// ---- mock page ----
// cfg: ri (rows carry aria-rowindex); data: d[c] = per-attempt delay of chunk c in virtual ms (-1 = the request fails), part[c] = [rowsFirst, restDelay]
function pageHtml(N, cfg) {
  return `<!doctype html><html><body style="margin:0"><aside><div>58 titres</div></aside>
<main><div id="hd"><h1 id="h1">Playlist</h1><span id="tot">${N} titres, 3 h</span></div>
<div id="sc" style="height:560px;overflow:auto;position:relative"><div ${cfg.ri ? 'role="grid"' : ''}><div id="sp" style="position:relative"><div id="w" style="position:absolute;left:0;right:0"></div></div></div></div></main>
<script>
var SC=${SC},R=56,WIN=12,CH=${CH},E=document.getElementById('sc'),sp=document.getElementById('sp'),w=document.getElementById('w');
var D={N:0,tag:'',ri:${!!cfg.ri},d:{},part:{},loaded:[],ch:[],failed:0};
function setData(N,tag,d,part){D.N=N;D.tag=tag;D.d=d||{};D.part=part||{};D.loaded=[];D.ch=[];for(var c=0;c*CH<N;c++)D.ch.push({inf:false,att:0});document.getElementById('tot').textContent=N+' titres, 3 h';document.getElementById('h1').textContent=tag+'Playlist';
 for(var k=0;k<Math.min(CH,N);k++)D.loaded[k]=1;E.scrollTop=0;render();}
function txt(k){return (k+1)+'\\n'+D.tag+'Titre '+k+'\\nArtiste '+(k%7)+'\\n3:'+(10+(k%50));}
function render(){var N=D.N;sp.style.height=(N*R)+'px';var first=Math.max(0,Math.floor(E.scrollTop/R)),last=Math.min(N,first+WIN);w.style.top=(first*R)+'px';w.innerHTML='';
 for(var k=first;k<last;k++){var x=document.createElement('div');if(D.ri){x.setAttribute('role','row');x.setAttribute('aria-rowindex',String(k+2));}else x.setAttribute('data-testid','tracklist-row');x.style.height=R+'px';
  if(D.loaded[k]){var l=txt(k).split('\\n');if(!D.ri)l.shift();x.innerText=l.join('\\n');}w.appendChild(x);}}
function deliver(c,from,to){for(var k=c*CH+from;k<Math.min(D.N,c*CH+to);k++)D.loaded[k]=1;render();}
function req(c){var s=D.ch[c];if(s.inf)return;var ds=D.d[c]||[800],dl=ds[Math.min(s.att,ds.length-1)];s.att++;s.inf=true;var tag=D.tag;
 if(dl<0){setTimeout(function(){if(D.tag===tag){s.inf=false;D.failed++;}},20);return;}
 var p=D.part[c];if(p&&s.att===1){setTimeout(function(){if(D.tag!==tag)return;deliver(c,0,p[0]);setTimeout(function(){if(D.tag!==tag)return;deliver(c,p[0],CH);s.inf=false;},Math.round(p[1]*SC));},Math.round(dl*SC));return;}
 setTimeout(function(){if(D.tag!==tag)return;deliver(c,0,CH);s.inf=false;},Math.round(dl*SC));}
function need(){var first=Math.max(0,Math.floor(E.scrollTop/R)),last=Math.min(D.N,first+WIN);for(var c=Math.floor(first/CH);c<=Math.floor((last-1)/CH);c++){var miss=false;for(var k=c*CH;k<Math.min(D.N,c*CH+CH);k++)if(!D.loaded[k])miss=true;if(miss)req(c);}}
E.addEventListener('scroll',function(){render();need();});
// a single-page navigation: the URL changes at once, the page shows the new list only after domDelay (virtual ms)
function go(p,N,tag,d,part,domDelay){history.pushState(0,'',p);setTimeout(function(){setData(N,tag,d,part);},Math.round(domDelay*SC));}
</script></body></html>`;
}
const src = (N, tag = '') => Array.from({ length: N }, (_, k) => tag + 'Titre ' + k);
async function open(b, p, N, cfg) {
  const pg = await b.newPage({ viewport: { width: 360, height: 700 } });
  await pg.route('**/*', r => r.fulfill({ status: 200, contentType: 'text/html', body: pageHtml(N, cfg) }));
  await pg.goto('http://mock.test' + p);
  await pg.evaluate(a => setData(a[0], a[1], a[2], a[3]), [N, cfg.tag || '', cfg.d || {}, cfg.part || {}]);
  return pg;
}

// ---- mirror of collectTracks (MelodixNativeUi.java): saved copy `base`, rows `shown`, lease, stop rules ----
function newState() { return { base: { items: [], total: 0, complete: false }, shown: [], lease: false, reading: false, ended: '', gap: '', tok: 0 }; }
async function read(pg, S, tok) {
  let still = 0, idle = 0, last = -1, pass = 0, steps = 0;
  S.tok = tok; S.reading = true; S.gap = '';
  for (;;) {
    if (S.tok !== tok) return { end: 'dropped', steps }; // libToken changed: the read is dropped
    S.lease = true;
    const c = JSON.parse(await pg.evaluate(TRACK)); steps++;
    if (S.tok !== tok) return { end: 'dropped', steps };
    const items = c.items, n = c.n, base = S.base, savedLen = base.items.length;
    const mayShow = mayRender(items.length, savedLen, false);
    if (mayShow && n > 0 && n !== last) S.shown = items;
    if (items.length > savedLen) base.items = items;
    const nStill = c.moved ? 0 : still + 1, nIdle = n === last ? idle + 1 : 0, total = c.total;
    if (total > 0 && base.total !== total) base.total = total;
    const act = readStep(c.bottom, nStill, nIdle, n, total, !!(c.miss && c.miss.length), pass);
    if (act === 1) { pass++; await pg.evaluate(`window.__mlRewind=1;window.__mlStepF=${repairStep(pass)}`); last = n; still = 0; idle = nIdle; await sleep(40); continue; }
    if (act >= 2) {
      const atEnd = act === 2; base.complete = atEnd; if (total > 0) base.total = total; S.reading = false; S.lease = false;
      if (n > 0 && n >= base.items.length && gapNote(n, total) === '') base.items = items;
      if (atEnd && n > 0 && !mayShow && mayRender(items.length, savedLen, true)) { S.shown = items; base.items = items; }
      S.gap = gapNote(Math.max(n, base.items.length), total);
      if (n > 0) S.shown = S.shown.length >= base.items.length ? S.shown : base.items;
      S.ended = atEnd ? 'atEnd' : 'stuck'; return { end: S.ended, steps, pass };
    }
    if (steps > 6000) { S.reading = false; S.lease = false; return { end: 'cap', steps }; }
    last = n; still = nStill; idle = nIdle; await sleep(40);
  }
}
const header = S => countLabel(S.base.total, S.base.items.length, S.base.complete, S.reading, false);

// ---- scenarios ----
let failed = 0;
const check = (ok, l) => { if (!ok) failed++; console.log(`${ok ? 'PASS' : 'FAIL'} ${l}`); };
const eq = (a, b) => a.length === b.length && a.every((x, i) => x === b[i]);
const titles = S => S.base.items.map(x => x.t);
const nodup = a => new Set(a).size === a.length;
function chunkDelays(N, f) { const d = {}; for (let c = 1; c * CH < N; c++) d[c] = f(c); return d; }
const kinds = {
  ordered: N => ({ d: chunkDelays(N, () => [800]) }),
  outOfOrder: N => ({ d: chunkDelays(N, c => [c % 2 ? 9000 : 1000]) }), // each odd chunk arrives after the even one that follows it
  incomplete: N => ({ d: chunkDelays(N, () => [1000]), part: Object.fromEntries(Object.keys(chunkDelays(N, () => 0)).map(c => [c, [10, 8000]])) }), // 10 of 25 rows first, the rest 8 s later
  failOnce: N => ({ d: chunkDelays(N, c => (c === 1 || c % 10 === 0 ? [-1, 1000] : [800])) }), // chunk 1 (and every 10th) fails once: the next scroll nudge retries
  slow40: N => ({ d: chunkDelays(N, c => [c === 1 ? 40000 : 800]) }),
};
async function expectFull(b, N, kind, ri) {
  const cfg = { ri, ...kinds[kind](N) }, pg = await open(b, '/playlist/A', N, cfg), S = newState();
  const r = await read(pg, S, 1); await pg.close();
  const want = src(N), got = titles(S), lab = `${kind} ${ri ? '' : 'no-rowindex '}${N} rows`;
  check(eq(got, want) && nodup(got) && r.end === 'atEnd' && S.base.complete && S.gap === '' && eq(S.shown.map(x => x.t), want) && header(S) === N + ' titres' && !S.lease && !S.reading,
    `${lab}: list == source (${got.length}/${N}, ${nodup(got) ? 'no dup' : 'DUP'}), ends ${r.end} in ${r.steps} steps, complete=${S.base.complete}, header '${header(S)}'${eq(got, want) ? '' : ' first diff at ' + got.findIndex((x, i) => x !== want[i]) + ' (' + got.slice(0, 3) + '...)'}`);
}
async function expectPermanent(b, N, ri) {
  const cfg = { ri, d: chunkDelays(N, c => [c === 1 ? -1 : 800]) }, pg = await open(b, '/playlist/A', N, cfg), S = newState();
  const r = await read(pg, S, 1); await pg.close();
  const lost = new Set(Array.from({ length: Math.min(CH, N - CH) }, (_, k) => 'Titre ' + (CH + k))), want = src(N).filter(t => !lost.has(t)), got = titles(S);
  const hd = header(S);
  check(eq(got, want) && r.end === 'stuck' && !S.base.complete && S.gap !== '' && hd === want.length + ' sur ' + N + ' titres' && !S.lease && !S.reading && r.steps < 4000,
    `chunk fails for ever ${ri ? '' : 'no-rowindex '}${N} rows: ${got.length}/${N} read (${want.length} reachable), ends ${r.end}, complete=${S.base.complete}, header '${hd}', gap '${S.gap}', lease ${S.lease ? 'HELD' : 'released'}`);
}
async function pageChange(b, N) {
  // A is read for a while, the user opens B (URL changes at once, the page keeps A's rows 4 s, then shows B's), B is read: nothing of A may be in B
  const pg = await open(b, '/playlist/A', N, { ri: true, d: chunkDelays(N, () => [800]) }), SA = newState(), SB = newState();
  const ra = read(pg, SA, 1);
  for (let i = 0; i < 400 && SA.base.items.length === 0; i++) await sleep(10); // drop A as soon as it has read something and before it can finish (a fixed wait raced with a fast machine)
  SA.tok = 2; // libToken++: A's read is dropped, its in-flight step is ignored
  const rA = await ra; SA.lease = false; // leaving releases the lease
  const aRows = SA.base.items.length;
  await pg.evaluate(a => go('/playlist/B', a[0], 'B ', {}, {}, 4000), [N]);
  // pollDetail's guard: B's read starts when the path changed AND the content changed
  for (let i = 0; i < 300; i++) { const t = await pg.evaluate(() => document.querySelector('#w div') && document.querySelector('#w div').innerText); if (t && t.includes('B Titre')) break; await sleep(40); }
  const rB = await read(pg, SB, 2); await pg.close();
  const gotB = titles(SB), wantB = src(N, 'B ');
  check(rA.end === 'dropped' && eq(gotB, wantB) && !SB.shown.some(x => !x.t.startsWith('B ')) && !SA.base.items.some(x => x.t.startsWith('B ')) && !SA.lease && !SB.lease && SB.base.complete && rB.end === 'atEnd',
    `page change during loading ${N} rows: A dropped after ${aRows} rows (${rA.end}), B ${gotB.length}/${N} (${gotB.filter(t => !t.startsWith('B ')).length} foreign rows), saved A untouched (${SA.base.items.length}), lease ${SA.lease || SB.lease ? 'HELD' : 'released'}`);
}
async function backAndForth(b, N, reload) {
  // open A, leave mid-read, reopen A (same hidden page: the script keeps its state; reload: the page was reloaded, its state is gone)
  const cfg = { ri: true, d: chunkDelays(N, () => [3000]) }, pg = await open(b, '/playlist/A', N, cfg), S = newState();
  const r1 = read(pg, S, 1); await sleep(1000); S.tok = 2; await r1; S.lease = false;
  const mid = S.base.items.length;
  if (reload) await pg.evaluate(() => { window.__mlStarted = 0; });
  const r2 = await read(pg, S, 3), got = titles(S), want = src(N);
  const ok = eq(got, want) && nodup(got) && r2.end === 'atEnd' && S.base.complete && S.gap === '' && !S.lease; await pg.close();
  check(ok, `back-and-forth ${reload ? '(page state reset)' : '(page state kept)'} ${N} rows: left at ${mid}, reopened -> ${got.length}/${N}, ${nodup(got) ? 'no dup' : 'DUP'}, ends ${r2.end}`);
}
(async () => {
  const b = await chromium.launch(), Ns = process.argv.length > 2 ? process.argv.slice(2).map(Number) : [26, 51, 80, 81, 200, 2500];
  for (const N of Ns) {
    for (const k of ['ordered', 'outOfOrder', 'incomplete', 'failOnce', 'slow40']) { if (N <= CH + 1 && k === 'outOfOrder') continue; await expectFull(b, N, k, true); }
    await expectPermanent(b, N, true);
  }
  for (const N of Ns.filter(n => n === 51 || n === 200)) { for (const k of ['outOfOrder', 'incomplete', 'failOnce']) await expectFull(b, N, k, false); await expectPermanent(b, N, false); }
  for (const N of Ns.filter(n => n === 51 || n === 200)) { await pageChange(b, N); await backAndForth(b, N, false); await backAndForth(b, N, true); }
  await b.close();
  console.log(failed ? `${failed} FAILED (MOCK fixture)` : 'ALL PASS (MOCK fixture; not a Spotify validation)');
  process.exit(failed ? 1 : 0);
})().catch(e => { console.error(e); process.exit(2); });
