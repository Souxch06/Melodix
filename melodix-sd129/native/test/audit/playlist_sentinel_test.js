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

// MOCK of the REAL measured page (user's phone Diagnostic): 51 announced, 26 served, DIV scroller clientHeight 540, grid-row rows with
// aria-rowindex 2.., spacer reserves ALL rows (~4058 px), rows virtualised, next chunk requested ONLY by an IntersectionObserver sentinel
// placed after the last loaded row; variant DW: the sentinel must stay inside the viewport DW virtual ms (ASSUMPTION, not measured).
function sent(N, D, DW) {
  return `<!doctype html><html><body style="margin:0"><main><div id="hd"><h1>Flex and chill</h1><span>${N} titres, 3 h</span></div>
<div id="sc" style="height:540px;overflow:auto;position:relative"><div role="grid" aria-rowcount="${N + 1}"><div id="sp" style="position:relative"><div id="w" style="position:absolute;left:0;right:0"></div><div id="se" style="position:absolute;left:0;height:2px;width:10px"></div></div></div></div></main>
<script>var N=${N},R=64,H=254,loaded=26,E=document.getElementById('sc'),sp=document.getElementById('sp'),w=document.getElementById('w'),se=document.getElementById('se'),busy=false,t0=0,tm=null;
function render(){sp.style.height=(H+(N+1)*R-254+0)+'px';se.style.top=(loaded*R+H)+'px';var first=Math.min(Math.max(0,loaded-12),Math.max(0,Math.floor((E.scrollTop-H)/R))),last=Math.min(loaded,first+12);w.style.top=(H+first*R)+'px';w.innerHTML='';
for(var k=first;k<last;k++){var d=document.createElement('div');d.setAttribute('role','row');d.setAttribute('aria-rowindex',String(k+2));d.style.height=R+'px';d.innerText='Titre '+(k+1)+'\\nArtiste '+(k%5)+'\\n3:1'+(k%10);w.appendChild(d);}}
function req(){if(busy||loaded>=N)return;busy=true;setTimeout(function(){loaded=Math.min(N,loaded+26);busy=false;render();},${Math.round(D * SC)});}
new IntersectionObserver(function(es){var v=es[0].isIntersecting;if(v&&loaded<N){if(${DW}===0)req();else{clearTimeout(tm);tm=setTimeout(req,${Math.round(DW * SC)});}}else clearTimeout(tm);},{root:E}).observe(se);
E.addEventListener('scroll',render);render();
</script></body></html>`;
}
(async () => {
  const b = await chromium.launch(); let failed = 0;
  const check = (ok, l) => { if (!ok) failed++; console.log(`${ok ? 'PASS' : 'FAIL'} ${l}`); };
  for (const [lab, DW, mustPass] of [['sentinel loads at once when seen', 0, true], ['sentinel must stay in view 600 ms (assumption)', 600, true]]) {
    const pg = await b.newPage({ viewport: { width: 360, height: 700 } });
    await pg.setContent(sent(51, 1000, DW)); await pg.evaluate(() => { window.__mlStarted = 0; });
    const r = await collect(pg, newStep, false); await pg.close();
    console.log(`  [${lab}] read ${r.titles.length}/51 end ${r.end} kind ${r.c.kind} sc ${r.c.sc} st ${r.c.st}/${r.c.sh} ch ${r.c.ch}`);
    check(!mustPass || (r.titles.length === 51 && r.end === 'atEnd'), `${lab}: all 51 read`);
  }
  await b.close();
  console.log(failed ? `${failed} FAILED (MOCK fixture)` : 'ALL PASS (MOCK fixture; not a Spotify validation)');
  process.exit(failed ? 1 : 0);
})().catch(e => { console.error(e); process.exit(2); });
