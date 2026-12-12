// Queue reading test (MOCK page only, NOT a Spotify validation).
// Runs the real queue reader extracted from MelodixNativeUi.java (QUEUE_JS) against a mock /queue page: a now-playing row,
// 3 rows added by the user and 200 "Ensuite de" rows in a virtualised list (only rows near the viewport exist in the DOM).
// Exit code 1 on any failure. Run: node queue_read_test.js   (needs 'playwright' and a Chromium; no Spotify, no network)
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
const QUEUE_JS = javaConst('QUEUE_JS');
const sleep = (ms) => new Promise(r => setTimeout(r, ms));
const N = 200, ROW = 56;

// Mock of Spotify's /queue: three headed sections, each a role=grid of role=row rows (aria-rowindex per grid) wrapping a tracklist-row.
const PAGE = `<!doctype html><html><head><meta charset="utf-8"><style>
#s{height:700px;overflow-y:auto;width:360px}.row{height:${ROW}px}#sp{position:relative}#w{position:absolute;left:0;right:0}</style></head>
<body style="margin:0"><main><div id="s">
<h2>File d’attente</h2>
<h2>En cours de lecture</h2><div role="grid" id="g0"></div>
<h2>Ensuite dans la file d’attente</h2><div role="grid" id="g1"></div>
<h2>Ensuite de : Ma playlist</h2><div role="grid" id="g2"><div id="sp"><div id="w"></div></div></div>
</div></main><script>
function row(ri,t,a,d,href,img){return '<div class="row" role="row" aria-rowindex="'+ri+'"><div data-testid="tracklist-row"><img src="'+img+'">'
  +(href?'<a href="'+href+'"><div>'+t+'</div></a>':'<div>'+t+'</div>')+'<div>'+a+'</div><div>'+d+'</div></div></div>';}
window.setNow=function(t){document.getElementById('g0').innerHTML=row(1,t,'Artiste NP','3:33','','np.jpg');};
setNow('Titre en cours');
var q='';for(var k=0;k<3;k++)q+=row(k+1,'Ajouté '+k,'Artiste Q'+k,'2:0'+k,'/track/q'+k,'q'+k+'.jpg');document.getElementById('g1').innerHTML=q;
var s=document.getElementById('s'),sp=document.getElementById('sp'),w=document.getElementById('w'),g2=document.getElementById('g2');sp.style.height=(${N}*${ROW})+'px';
function render(){var top=s.scrollTop-g2.offsetTop;var first=Math.max(0,Math.floor(top/${ROW})-3),last=Math.min(${N},Math.ceil((top+s.clientHeight)/${ROW})+3);
 w.style.top=(first*${ROW})+'px';var h='';for(var k=first;k<last;k++)h+=row(k+1,'Suivant '+k,'Artiste '+(k%7),'3:'+(10+k%50),'','c'+k+'.jpg');w.innerHTML=h;}
s.addEventListener('scroll',render);render();
</script></body></html>`;

// Same stop rule as readQueue() in MelodixNativeUi.java: rows, the bottom, no move for 3 steps and no new row for 5; 3 minutes as the only safety.
async function read(page) {
  const t0 = Date.now(); let last = -1, still = 0, idle = 0, c;
  for (;;) {
    c = JSON.parse(await page.evaluate(QUEUE_JS));
    still = c.moved ? 0 : still + 1;
    idle = c.n === last ? idle + 1 : 0;
    last = c.n;
    if ((c.n > 0 && c.bottom && still >= 3 && idle >= 5) || Date.now() - t0 >= 180000) return c;
    await sleep(400);
  }
}

(async () => {
  const browser = await chromium.launch();
  const page = await browser.newPage({ viewport: { width: 360, height: 780 } });
  await page.route('http://fixture.test/**', r => r.fulfill({ status: 200, contentType: 'text/html; charset=utf-8', body: r.request().url().endsWith('/queue') ? PAGE : '<main><h2>Titres populaires</h2><div data-testid="tracklist-row"><div>Autre</div><div>X</div></div></main>' }));
  let failed = 0;
  const check = (ok, label) => { if (!ok) failed++; console.log(`${ok ? 'PASS' : 'FAIL'} ${label}`); };

  await page.goto('http://fixture.test/playlist/x');
  const off = JSON.parse(await page.evaluate(QUEUE_JS));
  check(off.n === 0 && off.path === '/playlist/x', 'not on /queue: nothing read');
  await page.evaluate(() => history.pushState({}, '', '/queue')); // the URL changed, the content is still the previous page
  const stale = JSON.parse(await page.evaluate(QUEUE_JS));
  check(stale.n === 0 && stale.wait === 1, 'URL /queue but no queue heading yet: the previous page\'s rows are not read');

  await page.goto('http://fixture.test/queue');
  const c = await read(page);
  const sec = c.sections;
  check(sec.length === 3, `3 sections (got ${sec.length}: ${sec.map(x => x.t).join(' | ')})`);
  check(sec[0] && sec[0].t === 'En cours de lecture' && sec[0].np && sec[0].items.length === 1 && sec[0].items[0].t === 'Titre en cours' && sec[0].items[0].s === 'Artiste NP' && /np\.jpg$/.test(sec[0].items[0].i), 'now playing: one row, flagged, title/artist/cover');
  check(sec[1] && sec[1].t === 'Ensuite dans la file d’attente' && !sec[1].np && sec[1].items.map(x => x.t + '|' + x.h).join(',') === 'Ajouté 0|/track/q0,Ajouté 1|/track/q1,Ajouté 2|/track/q2', 'user queue: 3 rows in order with their /track/ links');
  const nx = sec[2] ? sec[2].items : [];
  const okOrder = nx.length === N && nx.every((x, k) => x.t === 'Suivant ' + k && x.s === 'Artiste ' + (k % 7) && x.ri === k + 1 && x.i.endsWith('c' + k + '.jpg') && x.h === '');
  check(sec[2] && sec[2].t === 'Ensuite de : Ma playlist' && okOrder, `"Ensuite de": ${nx.length} of ${N} rows, every row in order (title, artist, cover, aria-rowindex)`);
  check(c.n === N + 4, `total ${c.n} rows (must be ${N + 4}, no cap)`);

  // A tap restores the scroll position the row was seen at: the virtualised row is back in the DOM to be played.
  const target = nx[150];
  const back = target && await page.evaluate(([y, t]) => { const s = window.__mqSc; s.scrollTop = y; s.dispatchEvent(new Event('scroll')); return [...document.querySelectorAll('[data-testid=tracklist-row]')].some(r => r.innerText.split('\n')[0] === t); }, [target.y, target.t]);
  check(!!back, 'row 151 is on the page again after restoring its scroll position (play path can reach it)');

  // The engine's track changes: the app clears the reader state (refreshQueue) and reads again from the top.
  await page.evaluate(() => { window.setNow('Nouveau titre'); window.__mq = null; });
  const c2 = await read(page);
  check(c2.sections[0] && c2.sections[0].items[0].t === 'Nouveau titre' && c2.n === N + 4 && c2.sections[0].t === 'En cours de lecture', 'refresh after a track change: new current track, all rows read again');

  await browser.close();
  console.log(failed === 0 ? 'ALL PASS (MOCK page; not a Spotify validation)' : `${failed} FAILED (MOCK page)`);
  process.exit(failed ? 1 : 0);
})().catch(e => { console.error(e); process.exit(2); });
