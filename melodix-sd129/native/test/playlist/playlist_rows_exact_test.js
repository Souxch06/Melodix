// Rows read == source rows (MOCK DOM, not a Spotify validation): the real TRACK_SCROLL_JS reads a virtualised list (12 rows in the DOM)
// with repeated identical rows and forced rewinds; the final item list must equal the source list exactly (order, length, no duplicate, none missing).
const fs = require('fs'), path = require('path');
const { chromium } = require('playwright');
const JAVA = process.env.MELODIX_JAVA || path.join(__dirname, '..', '..', 'src', 'com', 'melodix', 'nativeui', 'MelodixNativeUi.java');
function javaConst(name) {
  const src = fs.readFileSync(JAVA, 'utf8'), i = src.indexOf('String ' + name + ' = '), j = src.indexOf(';\n', i);
  return [...src.slice(i, j).split('=').slice(1).join('=').matchAll(/"((?:[^"\\]|\\.)*)"/g)].map(m => m[1]).join('').replace(/\\(.)/g, '$1');
}
const TRACK = javaConst('TRACK_SCROLL_JS');
function html(src, ri) {
  return `<!doctype html><html><body style="margin:0"><main><h1>L</h1><span>${src.length} titres</span>
<div id="sc" style="height:560px;overflow:auto;position:relative"><div ${ri ? 'role="grid" aria-rowcount="' + (src.length + 1) + '"' : ''}><div id="sp" style="position:relative"><div id="w" style="position:absolute;left:0;right:0"></div></div></div></div></main>
<script>var S=${JSON.stringify(src)},R=56,WIN=12,E=document.getElementById('sc'),sp=document.getElementById('sp'),w=document.getElementById('w');
function render(){sp.style.height=(S.length*R)+'px';var f=Math.max(0,Math.floor(E.scrollTop/R)),l=Math.min(S.length,f+WIN);w.style.top=(f*R)+'px';w.innerHTML='';
for(var k=f;k<l;k++){var d=document.createElement('div');${ri ? "d.setAttribute('role','row');d.setAttribute('aria-rowindex',String(k+2));" : "d.setAttribute('data-testid','tracklist-row');"}d.style.height=R+'px';
d.innerHTML='<a href="/track/'+S[k].h+'"></a><div>'+S[k].t+'</div><div>'+S[k].s+'</div><div>'+S[k].d+'</div>';w.appendChild(d);}}
E.addEventListener('scroll',render);render();</script></body></html>`;
}
const mk = (n, dupAt) => Array.from({ length: n }, (_, i) => dupAt.includes(i) ? { t: 'Same song', s: 'Same artist', d: '3:21', h: 'dup' } : { t: 'T' + i, s: 'A' + (i % 7), d: (2 + i % 3) + ':' + String(10 + i % 50), h: 'id' + i });
(async () => {
  const b = await chromium.launch(); let failed = 0;
  const check = (ok, l) => { if (!ok) failed++; console.log(`${ok ? 'PASS' : 'FAIL'} ${l}`); };
  const cases = [['51 unique', mk(51, [])], ['51, 5 identical scattered', mk(51, [3, 14, 15, 30, 44])], ['51, 5 identical adjacent', mk(51, [20, 21, 22, 23, 24])], ['120 unique', mk(120, [])]];
  for (const [name, src] of cases) for (const ri of [true, false]) for (const rw of [[], [20], [10, 25, 40], [6, 7, 8]]) {
    const pg = await b.newPage({ viewport: { width: 360, height: 700 } });
    await pg.setContent(html(src, ri));
    let c, last = -1, still = 0, steps = 0;
    for (; steps < 600; steps++) {
      if (rw.includes(steps)) await pg.evaluate('window.__mlRewind=1'); // a repair pass / lazy nudge: back to the top, re-reading earlier rows
      c = JSON.parse(await pg.evaluate(TRACK)); await pg.waitForTimeout(40); // the page renders on its scroll event, as the 400 ms loop allows
      still = !c.moved && c.n === last ? still + 1 : 0; last = c.n;
      if (c.bottom && still >= 4) break;
    }
    const got = c.items.map(x => x.t + '|' + x.s), want = src.map(x => x.t + '|' + x.s);
    check(JSON.stringify(got) === JSON.stringify(want), `${name} ri=${ri} rewinds@${JSON.stringify(rw)}: read ${got.length} of ${want.length}`);
    await pg.close();
  }
  await b.close(); console.log(failed ? failed + ' FAILED' : 'all ok'); process.exit(failed ? 1 : 0);
})();
