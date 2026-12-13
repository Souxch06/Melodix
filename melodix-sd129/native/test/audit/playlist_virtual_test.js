// Virtualised playlist completeness (MOCK fixtures only, NOT a Spotify validation).
// Runs the real TRACK_SCROLL_JS with a model of collectTracks (same stop rules, up to 3 repair passes: rewind + smaller steps).
const fs = require('fs'), path = require('path');
const { chromium } = require('playwright');
const JAVA = process.env.MELODIX_JAVA || path.join(__dirname, '..', '..', 'src', 'com', 'melodix', 'nativeui', 'MelodixNativeUi.java');
function javaConst(name) {
  const src = fs.readFileSync(JAVA, 'utf8'), i = src.indexOf('String ' + name + ' = '), j = src.indexOf(';\n', i);
  return [...src.slice(i, j).split('=').slice(1).join('=').matchAll(/"((?:[^"\\]|\\.)*)"/g)].map(m => m[1]).join('').replace(/\\(.)/g, '$1');
}
const TRACK = javaConst('TRACK_SCROLL_JS'), sleep = ms => new Promise(r => setTimeout(r, ms));
const step = p => (p <= 0 ? 0.8 : p === 1 ? 0.5 : p === 2 ? 0.3 : 0.15);
async function collect(page, maxRepairs = 3) {
  let still = 0, idle = 0, last = -1, pass = 0, c;
  for (;;) {
    c = JSON.parse(await page.evaluate(TRACK));
    const ns = c.moved ? 0 : still + 1, ni = c.n === last ? idle + 1 : 0, complete = !(c.total > 0) || c.n >= c.total;
    const atEnd = c.bottom && ns >= 3 && ni >= (c.total > 0 ? 6 : 60) && complete, settled = c.bottom && ns >= 3 && ni >= 10 && !complete;
    let stuck = (ns >= 15 && c.total > 0 && complete && ni >= 6) || ni >= 120; if (settled && pass >= maxRepairs) stuck = true;
    const need = pass < maxRepairs && ((c.miss && c.miss.length) || (c.total > 0 && c.n < c.total));
    still = ns; idle = ni; last = c.n;
    if ((atEnd || stuck || settled) && need) { pass++; await page.evaluate(`window.__mlRewind=1;window.__mlStepF=${step(pass)}`); still = 0; idle = 0; await sleep(40); continue; }
    if (atEnd || stuck) return { c, pass, titles: c.items.map(x => x.t) };
    await sleep(40);
  }
}
// virtualised list: `win` rows rendered around the scroll position, `lazy` rows loaded per tranche when the bottom is reached
function page(N, win, lazy, lag = 0) {
  return `<!doctype html><html><body style="margin:0"><aside id="side" style="position:absolute;left:0;top:0;width:10px"><div>58 titres</div>${Array.from({ length: 30 }, (_, i) => `<div role="row" aria-rowindex="${i + 2}">Lib ${i}<br>Moi</div>`).join('')}</aside>
<main><div id="hd"><h1>Ma playlist</h1><span>${N} titres, 8 h 12 min</span></div>
<div id="sc" style="height:560px;overflow:auto;position:relative"><div role="grid" aria-rowcount="${N + 1}"><div role="row" aria-rowindex="1"><div role="columnheader">#</div></div><div id="sp" style="position:relative"><div id="w" style="position:absolute;left:0;right:0"></div></div></div></div></main>
<script>var N=${N},R=56,WIN=${win},loaded=${lazy || N},sc=document.getElementById('sc'),sp=document.getElementById('sp'),w=document.getElementById('w'),busy=false;
function render(){sp.style.height=(loaded*R)+'px';var first=Math.max(0,Math.floor(sc.scrollTop/R)),last=Math.min(loaded,first+WIN);w.style.top=(first*R)+'px';w.innerHTML='';
for(var k=first;k<last;k++){var d=document.createElement('div');d.setAttribute('role','row');d.setAttribute('aria-rowindex',String(k+2));d.style.height=R+'px';d.innerText=(k+1)+'\\nTitre '+k+'\\nArtiste '+(k%7)+'\\n3:'+(10+k%50);w.appendChild(d);}}
var tm=null;sc.addEventListener('scroll',function(){if(${lag}){if(!tm)tm=setTimeout(function(){tm=null;render();},${lag});}else render();if(${lazy ? 1 : 0}&&!busy&&loaded<N&&sc.scrollTop+sc.clientHeight>=sc.scrollHeight-60){busy=true;setTimeout(function(){loaded=Math.min(N,loaded+${lazy || 0});busy=false;render();},300);}});render();
</script></body></html>`;
}
(async () => {
  const b = await chromium.launch(); let failed = 0;
  const check = (ok, l) => { if (!ok) failed++; console.log(`${ok ? 'PASS' : 'FAIL'} ${l}`); };
  const run = async (html, N, label, expectRepair) => {
    const pg = await b.newPage({ viewport: { width: 360, height: 700 } });
    await pg.setContent(html); await pg.evaluate(() => { window.__mlStarted = 0; });
    const r = await collect(pg), want = Array.from({ length: N }, (_, i) => 'Titre ' + i);
    const ok = r.titles.length === N && r.titles.every((t, i) => t === want[i]) && new Set(r.titles).size === N && !r.titles.some(t => /^Lib/.test(t));
    check(ok && (!expectRepair || r.pass >= 1), `${label}: read ${r.titles.length}/${N} in order, no duplicate, no sidebar row, total parsed ${r.c.total}, repair passes ${r.pass}`);
    check(r.c.total === N && /^\d/.test(String(r.c.steps)) && r.c.miss.length === 0 && r.c.kind === 'row+rowindex', `${label}: report fields (miss=${JSON.stringify(r.c.miss)}, steps=${r.c.steps}, kind=${r.c.kind}, header total ${r.c.total} not the sidebar's 58)`);
    await pg.close();
  };
  await run(page(120, 12, 0), 120, 'virtualised 120 rows, window 12', false);
  await run(page(120, 12, 40), 120, 'lazy tranches of 40 (120 total)', false);
  await run(page(26, 12, 0), 26, 'playlist of 26 (Flex and chill size)', false);
  await run(page(60, 11, 0, 150), 60, 'render lags 150 ms behind fast scroll steps: skipped windows repaired by slower passes', true);
  await b.close();
  console.log(failed ? `${failed} FAILED (MOCK fixture)` : 'ALL PASS (MOCK fixture; not a Spotify validation)');
  process.exit(failed ? 1 : 0);
})().catch(e => { console.error(e); process.exit(2); });
