// Lazy playlist, slow chunks (MOCK fixtures only, NOT a Spotify validation).
// 51 titles announced, 26 served first, the next chunk only D ms (virtual, 1 loop step = 400 ms) after the bottom is reached.
// Runs the real TRACK_SCROLL_JS with a model of collectTracks' stop rules: OLD (HEAD 4891c152) and NEW (readStep in the Java source).
// Time is scaled 1:10 (a 400 ms step runs in 40 ms; a lazy delay of 8 s is 800 ms of real time).
const fs = require('fs'), path = require('path');
const { chromium } = require('playwright');
const JAVA = process.env.MELODIX_JAVA || path.join(__dirname, '..', '..', 'src', 'com', 'melodix', 'nativeui', 'MelodixNativeUi.java');
function javaConst(name) {
  const src = fs.readFileSync(JAVA, 'utf8'), i = src.indexOf('String ' + name + ' = '), j = src.indexOf(';\n', i);
  return [...src.slice(i, j).split('=').slice(1).join('=').matchAll(/"((?:[^"\\]|\\.)*)"/g)].map(m => m[1]).join('').replace(/\\(.)/g, '$1');
}
const TRACK = javaConst('TRACK_SCROLL_JS'), sleep = ms => new Promise(r => setTimeout(r, ms)), SC = 0.1;
const step = p => (p <= 0 ? 0.8 : p === 1 ? 0.5 : p === 2 ? 0.3 : p === 3 ? 0.15 : 0.5);
// the same table as MelodixNativeUi.readStep: 0 continue, 1 repair (rewind), 2 end complete, 3 end abandoned
function newStep(c, ns, ni, pass) {
  const inc = c.total > 0 && c.n < c.total, miss = c.miss && c.miss.length > 0;
  if (inc && ni >= 140) return 3;
  const atEnd = c.bottom && ns >= 3 && ni >= (c.total > 0 ? 6 : 60) && !inc;
  const stuck = (ns >= 15 && c.total > 0 && !inc && ni >= 6) || (!inc && ni >= 120);
  const short = c.bottom && ns >= 3 && ni >= 10 && inc;
  if ((atEnd || stuck || short) && ((miss && pass < 3) || inc)) return 1;
  return atEnd ? 2 : stuck ? 3 : 0;
}
function oldStep(c, ns, ni, pass) {
  const complete = !(c.total > 0) || c.n >= c.total;
  const atEnd = c.bottom && ns >= 3 && ni >= (c.total > 0 ? 6 : 60) && complete, settled = c.bottom && ns >= 3 && ni >= 10 && !complete;
  let stuck = (ns >= 15 && c.total > 0 && complete && ni >= 6) || ni >= 120; if (settled && pass >= 3) stuck = true;
  const need = pass < 3 && ((c.miss && c.miss.length) || (c.total > 0 && c.n < c.total));
  if ((atEnd || stuck || settled) && need) return 1;
  return atEnd ? 2 : stuck ? 3 : 0;
}
async function collect(page, model, resetIdle) {
  let still = 0, idle = 0, last = -1, pass = 0, c, steps = 0;
  for (;;) {
    c = JSON.parse(await page.evaluate(TRACK)); steps++;
    const ns = c.moved ? 0 : still + 1, ni = c.n === last ? idle + 1 : 0;
    still = ns; idle = ni; last = c.n;
    const d = model(c, ns, ni, pass);
    if (d === 1) { pass++; await page.evaluate(`window.__mlRewind=1;window.__mlStepF=${step(pass)}`); still = 0; if (resetIdle) idle = 0; await sleep(40); continue; }
    if (d >= 2 || steps > 4000) return { c, pass, end: d === 2 ? 'atEnd' : d === 3 ? 'stuck' : 'cap', secs: steps * 0.4, titles: c.items.map(x => x.t) };
    await sleep(40);
  }
}
// opt: ri = rows carry aria-rowindex; dup = titles repeat every 3 rows (identical title+artist+duration); win = 'window' scrolls the document
function page(N, first, chunk, delay, o = {}) {
  const ri = o.ri !== false;
  return `<!doctype html><html><body style="margin:0"><aside><div>58 titres</div></aside>
<main><div id="hd"><h1>Flex and chill</h1><span>${N} titres, 3 h</span></div>
<div id="sc" style="${o.win ? '' : 'height:560px;overflow:auto;'}position:relative"><div ${ri ? 'role="grid" aria-rowcount="' + (N + 1) + '"' : ''}><div id="sp" style="position:relative"><div id="w" style="position:absolute;left:0;right:0"></div></div></div></div></main>
<script>var N=${N},R=56,WIN=12,loaded=${first},E=${o.win ? 'document.scrollingElement' : "document.getElementById('sc')"},sp=document.getElementById('sp'),w=document.getElementById('w'),busy=false;
function render(){sp.style.height=(loaded*R+(loaded<N?R:0))+'px';var first=Math.max(0,Math.floor(E.scrollTop/R)),last=Math.min(loaded,first+WIN);w.style.top=(first*R)+'px';w.innerHTML='';
for(var k=first;k<last;k++){var d=document.createElement('div');${ri ? "d.setAttribute('role','row');d.setAttribute('aria-rowindex',String(k+2));" : "d.setAttribute('data-testid','tracklist-row');"}d.style.height=R+'px';var j=${o.dup ? 'k%3' : 'k'};d.innerText=(k+1)+'\\n'+(${o.dup ? "'Titre '+j" : "'Titre '+k"})+'\\nArtiste '+(${o.dup ? 'j' : 'k%7'})+'\\n3:'+(10+(${o.dup ? 'j' : 'k%50'}));w.appendChild(d);}}
(${o.win ? 'window' : 'E'}).addEventListener('scroll',function(){render();if(!busy&&loaded<N&&E.scrollTop+E.clientHeight>=E.scrollHeight-67){busy=true;setTimeout(function(){loaded=Math.min(N,loaded+${chunk});busy=false;render();},${Math.round(delay * SC)});}});render();
</script></body></html>`;
}
(async () => {
  const b = await chromium.launch(); let failed = 0;
  const check = (ok, l) => { if (!ok) failed++; console.log(`${ok ? 'PASS' : 'FAIL'} ${l}`); };
  const run = async (name, html, N, model, resetIdle) => {
    const pg = await b.newPage({ viewport: { width: 360, height: 700 } });
    await pg.setContent(html); await pg.evaluate(() => { window.__mlStarted = 0; });
    const r = await collect(pg, model, resetIdle); await pg.close(); return r;
  };
  const N = 51; let oldFails = 0;
  const grid = [['indexed rows', {}], ['identical title/artist rows (indexed)', { dup: 1 }], ['no aria-rowindex, identical rows', { ri: false, dup: 1 }], ['document scroll (window)', { win: 1 }]];
  for (const [lab, o] of grid) for (const D of [1000, 4000, 8000, 15000, 40000]) {
    const html = page(N, 26, 26, D, o);
    const ro = await run('old', html, N, oldStep, true), rn = await run('new', html, N, newStep, false);
    const okOld = ro.titles.length === N, okNew = rn.titles.length === N && rn.end === 'atEnd';
    if (!okOld) oldFails++;
    console.log(`  [${lab}, chunk after ${D / 1000}s] OLD read ${ro.titles.length}/${N} ends ${ro.end} after ~${Math.round(ro.secs)}s | NEW read ${rn.titles.length}/${N} ends ${rn.end} after ~${Math.round(rn.secs)}s`);
    check(okNew, `NEW ${lab}, chunk after ${D / 1000}s: all ${N} read, true end`);
  }
  // a chunk that never comes: ends honestly, abandoned (not 'atEnd'), 26 rows kept, within ~56-60 s since the last new row
  { const rn = await run('new', page(N, 26, 26, 1e7), N, newStep, false);
    check(rn.titles.length === 26 && rn.end === 'stuck' && rn.secs > 50 && rn.secs < 90, `NEW chunk never arrives: ${rn.titles.length} rows, ends ${rn.end} after ~${Math.round(rn.secs)}s (abandon is stated, not complete)`); }
  console.log(`OLD code fails ${oldFails} of ${grid.length * 5} scenarios`);
  await b.close();
  console.log(failed ? `${failed} FAILED (MOCK fixture)` : 'ALL PASS (MOCK fixture; not a Spotify validation)');
  process.exit(failed ? 1 : 0);
})().catch(e => { console.error(e); process.exit(2); });
