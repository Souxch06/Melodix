// Library reading bench (MOCK fixtures in this file, NOT a Spotify validation: the real library markup is only approximated).
// Runs LIBRARY_JS extracted from MelodixNativeUi.java, and the old LIBRARY_JS from git (OLD_REF) for comparison, on virtualised
// libraries (only rows near the screen exist in the DOM) of 30, 61, 150 and 500 mixed playlists / albums / artists:
// the "Your Library" sidebar (role=row aria-rowindex, listrow-title ids) and the /collection page (cards with links).
// Exit code 1 if the NEW code misses an item or breaks the order.
// Run: node library_read_test.js   (needs 'playwright' and a Chromium; no Spotify, no account, no network)
const fs = require('fs');
const path = require('path');
const { execFileSync } = require('child_process');
const { chromium } = require('playwright');

const JAVA = process.env.MELODIX_JAVA || path.join(__dirname, '..', '..', 'src', 'com', 'melodix', 'nativeui', 'MelodixNativeUi.java');
const OLD_REF = 'c5db475a'; // last commit with the old LIBRARY_JS (what is on screen only, 60 items max)
function javaConst(src, name) {
  const i = src.indexOf('String ' + name + ' =');
  if (i < 0) throw new Error('constant not found: ' + name);
  const j = src.indexOf(';\n', i);
  const pieces = [...src.slice(i, j).split('=').slice(1).join('=').matchAll(/"((?:[^"\\]|\\.)*)"/g)].map(m => m[1]);
  return pieces.join('').replace(/\\(.)/g, '$1');
}
const NEW = javaConst(fs.readFileSync(JAVA, 'utf8'), 'LIBRARY_JS');
let OLD = null;
try {
  const rel = path.relative(execFileSync('git', ['rev-parse', '--show-toplevel'], { cwd: __dirname }).toString().trim(), JAVA);
  OLD = javaConst(execFileSync('git', ['show', `${OLD_REF}:${rel}`], { cwd: __dirname, maxBuffer: 64 << 20 }).toString(), 'LIBRARY_JS');
} catch (e) { console.log('old LIBRARY_JS not available from git: comparison skipped'); }
const sleep = (ms) => new Promise(r => setTimeout(r, ms));

const KINDS = ['playlist', 'album', 'artist'];
const lib = (n) => Array.from({ length: n }, (_, k) => ({ kind: KINDS[k % 3], id: 'id' + k, t: `Élément ${k}`, s: `${KINDS[k % 3]} · Auteur ${k % 9}` }));

// Sidebar: a scrolling box, role=grid aria-rowcount=N, only the rows in view (+3) rendered, as Spotify's "Your Library".
const SIDEBAR = (n) => `<!doctype html><html><body style="margin:0"><nav><div id="sc" style="height:600px;overflow-y:auto">
<div role="grid" aria-rowcount="${n}" style="position:relative;height:${n * 64}px"><div id="w" style="position:absolute;left:0;right:0"></div></div></div></nav><main>home</main>
<script>var L=${JSON.stringify(lib(n))},R=64,sc=document.getElementById('sc'),w=document.getElementById('w');
function render(){var f=Math.max(0,Math.floor(sc.scrollTop/R)-3),l=Math.min(L.length,Math.ceil((sc.scrollTop+600)/R)+3);w.style.top=(f*R)+'px';w.innerHTML='';
for(var k=f;k<l;k++){var x=L[k],u='spotify:'+x.kind+':'+x.id,d=document.createElement('div');d.setAttribute('role','row');d.setAttribute('aria-rowindex',String(k+1));d.style.height=R+'px';
d.innerHTML='<div aria-labelledby="listrow-title-'+u+' listrow-subtitle-'+u+'"><img src="https://i.scdn.co/image/'+x.id+'"><p id="listrow-title-'+u+'">'+x.t+'</p><p id="listrow-subtitle-'+u+'">'+x.s+'</p></div>';w.appendChild(d);}}
sc.addEventListener('scroll',render);render();</script></body></html>`;

// /collection page: cards with links in <main>, the document scrolls, only the rows in view rendered (2 cards a row).
const COLLECTION = (n) => `<!doctype html><html><body style="margin:0"><main><div style="height:100px">Bibliothèque</div>
<div id="sp" style="position:relative;height:${Math.ceil(n / 2) * 220}px"><div id="w" style="position:absolute;left:0;right:0"></div></div></main>
<script>var L=${JSON.stringify(lib(n))},R=220,w=document.getElementById('w');
function render(){var top=scrollY-100,f=Math.max(0,Math.floor(top/R)-2),l=Math.min(Math.ceil(L.length/2),Math.ceil((top+innerHeight)/R)+2);w.style.top=(f*R)+'px';w.innerHTML='';
for(var r=f;r<l;r++){var row=document.createElement('div');row.setAttribute('role','row');row.setAttribute('aria-rowindex',String(r+1));row.style.height=R+'px';
for(var k=r*2;k<Math.min(L.length,r*2+2);k++){var x=L[k];row.innerHTML+='<div data-encore-id="card"><img src="https://i.scdn.co/image/'+x.id+'"><a href="/'+x.kind+'/'+x.id+'">'+x.t+'</a><div>'+x.s+'</div></div>';}
w.appendChild(row);}}addEventListener('scroll',render);render();</script></body></html>`;

// Old app: pollLibrary took the first non-empty answer. New app: same stop rule as pollLibrary() in MelodixNativeUi.java.
async function readOld(page) { return JSON.parse(await page.evaluate(OLD)).items; }
async function readNew(page, rid) {
  const js = NEW.replace('__ID__', String(rid));
  let still = 0, idle = 0, last = -1;
  const t0 = Date.now();
  for (;;) {
    const o = JSON.parse(await page.evaluate(js));
    if (!o.items) { await sleep(40); continue; } // first call of a read: back to the top, nothing read yet (the app retries)
    const n = o.items.length;
    still = o.moved ? 0 : still + 1;
    idle = n === last ? idle + 1 : 0;
    last = n;
    const atEnd = o.bottom && still >= 3 && idle >= (o.total > 0 && n >= o.total ? 6 : 25);
    if (atEnd || Date.now() - t0 > 300000) return { items: o.items, atEnd };
    await sleep(40); // the mock renders synchronously on scroll; the app waits 400 ms
  }
}

(async () => {
  const browser = await chromium.launch();
  let failed = 0, rid = 0;
  const check = (ok, label) => { if (!ok) failed++; console.log(`${ok ? 'PASS' : 'FAIL'} ${label}`); };
  for (const [layout, html, url] of [['sidebar', SIDEBAR, 'http://lib.test/'], ['/collection', COLLECTION, 'http://lib.test/collection'],
    ['sidebar, every row in the DOM (not virtualised)', (n) => SIDEBAR(n).replace('Math.ceil((sc.scrollTop+600)/R)+3', 'L.length'), 'http://lib.test/']]) {
    for (const n of [30, 61, 150, 500]) {
      const page = await browser.newPage({ viewport: { width: 360, height: 780 } });
      await page.route('http://lib.test/**', r => r.fulfill({ status: 200, contentType: 'text/html; charset=utf-8', body: html(n) }));
      await page.goto(url);
      const old = OLD ? (await readOld(page)).length : '-';
      const r = await readNew(page, ++rid);
      const want = lib(n).map(x => `/${x.kind}/${x.id}`);
      const okOrder = r.items.length === n && r.items.every((x, k) => x.h === want[k] && x.t === `Élément ${k}` && x.i);
      check(okOrder && r.atEnd, `${layout}, ${n} items: old ${old}, new ${r.items.length} (in order, covers, end reached)`);
      // a later refresh (new id) starts again from the top and reads the same full list
      const r2 = await readNew(page, ++rid);
      check(r2.items.length === n, `${layout}, ${n} items, refresh: new ${r2.items.length}`);
      await page.close();
    }
  }
  await browser.close();
  console.log(failed === 0 ? 'ALL PASS (MOCK fixture; not a Spotify validation)' : `${failed} FAILED (MOCK fixture)`);
  process.exit(failed ? 1 : 0);
})().catch(e => { console.error(e); process.exit(2); });
