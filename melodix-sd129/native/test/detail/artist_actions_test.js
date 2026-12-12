// Artist follow button + discography chips (MOCK fixture only, NOT a Spotify validation).
// Runs ARTIST_JS and ARTIST_CLICK_JS extracted from MelodixNativeUi.java against a mock artist page.
const fs = require('fs');
const path = require('path');
const { chromium } = require('playwright');
const SRC = fs.readFileSync(path.join(__dirname, '..', '..', 'src', 'com', 'melodix', 'nativeui', 'MelodixNativeUi.java'), 'utf8');
function javaConst(name) {
  const i = SRC.indexOf('String ' + name + ' = ');
  const j = SRC.indexOf(';\n', i);
  return [...SRC.slice(i, j).split('=').slice(1).join('=').matchAll(/"((?:[^"\\]|\\.)*)"/g)].map(m => m[1]).join('').replace(/\\(.)/g, '$1');
}
const ARTIST_JS = javaConst('ARTIST_JS'), CLICK = javaConst('ARTIST_CLICK_JS');
const sleep = (ms) => new Promise(r => setTimeout(r, ms));

// refuse: the follow click does nothing (signed out). Chips swap the "Discographie" shelf; "Voir plus" always offers more (loop probe).
const page = (refuse) => `<!doctype html><html><body><main><h1>Artiste Un</h1><button id="f">Suivre</button>
<div><button id="c0" aria-pressed="true">Albums</button><button id="c1" aria-pressed="false">Singles et EP</button><button id="c2" aria-pressed="false">Compilations</button></div>
<section><h2>Populaires</h2><div id="rows"></div><button id="more">Voir plus</button></section>
<section><h2>Discographie</h2><div id="d"></div></section></main>
<script>var D={Albums:['a1','a2','a3'],'Singles et EP':['s1'],Compilations:['k1','k2']},cur='Albums',n=5,REF=${refuse};window.__clicks=0;
function rd(){var d=document.getElementById('d');d.innerHTML=D[cur].map(function(x){return '<div data-encore-id="card"><a href="/album/'+x+'">'+x+'</a><div>2020</div></div>'}).join('');
document.querySelectorAll('[aria-pressed]').forEach(function(b){b.setAttribute('aria-pressed',String(b.textContent===cur))});
var r=document.getElementById('rows');r.innerHTML='';for(var k=0;k<n;k++){var e=document.createElement('div');e.setAttribute('data-testid','tracklist-row');e.innerHTML='<div>'+(k+1)+'</div><a href="/track/p'+k+'">Pop '+k+'</a>';r.appendChild(e);}}
document.getElementById('more').onclick=function(){window.__clicks++;n+=5;setTimeout(rd,50);};
document.getElementById('f').onclick=function(){if(REF)return;var b=this;setTimeout(function(){b.textContent=b.textContent==='Suivre'?'Abonné':'Suivre'},200);};
['c0','c1','c2'].forEach(function(id){document.getElementById(id).onclick=function(){var t=this.textContent;setTimeout(function(){cur=t;rd();},150);};});rd();</script></body></html>`;

(async () => {
  const browser = await chromium.launch();
  let failed = 0;
  const check = (ok, label) => { if (!ok) failed++; console.log(`${ok ? 'PASS' : 'FAIL'} ${label}`); };
  const open = async (refuse) => { const p = await browser.newPage(); await p.route('http://fixture.test/**', r => r.fulfill({ status: 200, contentType: 'text/html; charset=utf-8', body: page(refuse) })); await p.goto('http://fixture.test/artist/a1'); return p; };
  const read = async (p) => JSON.parse(await p.evaluate(ARTIST_JS));
  const settle = async (p) => { let o; for (let i = 0; i < 12; i++) { o = await read(p); if (!o.pending) break; await sleep(250); } return o; };

  let p = await open(false);
  let o = await settle(p);
  check(o.follow === false, 'follow state read: Non suivi');
  check(JSON.stringify(o.chips) === '[{"t":"Albums","on":true},{"t":"Singles et EP","on":false},{"t":"Compilations","on":false}]', 'chips read with the active one: ' + JSON.stringify(o.chips));
  check(o.shelves.find(s => s.t === 'Discographie').items.length === 3, 'default discography row shown (Albums, 3)');
  check(o.items.length === 20 && (await p.evaluate(() => window.__clicks)) === 3, `Voir plus bounded to 3 clicks: ${o.items.length} rows, ${await p.evaluate(() => window.__clicks)} clicks, header count = rows`);
  await settle(p); await settle(p);
  check((await p.evaluate(() => window.__clicks)) === 3, 'no further Voir plus click on later reads (no loop)');
  // follow: no change right after the click, flips only when the page flips
  check((await p.evaluate(CLICK + '("f","")')) === 'ok', 'follow click found the page button');
  check((await read(p)).follow === false, 'read right after the click: still Non suivi (nothing optimistic)');
  await sleep(350);
  check((await read(p)).follow === true, 'after the page flipped: Abonné');
  // chips
  check((await p.evaluate(CLICK + '("c","Compilations")')) === 'ok', 'chip click found');
  await sleep(300); o = await read(p);
  check(o.shelves.find(s => s.t === 'Discographie').items.map(i => i.h).join() === '/album/k1,/album/k2' && o.chips.find(c => c.t === 'Compilations').on, 'Compilations re-read: its shelf and active chip');
  await p.evaluate(CLICK + '("c","Singles et EP")'); await sleep(300); o = await read(p);
  check(o.shelves.find(s => s.t === 'Discographie').items.map(i => i.h).join() === '/album/s1', 'Singles et EP re-read');
  check((await p.evaluate(CLICK + '("c","Absent")')) === 'no', 'unknown chip: not found');
  await p.close();

  // refused (signed out): the page does not flip, state reported unchanged
  p = await open(true); o = await settle(p);
  await p.evaluate(CLICK + '("f","")'); await sleep(900);
  check((await read(p)).follow === false, 'refused click: state unchanged (the app then toasts Connexion Spotify requise)');
  await p.close();
  // no follow button: click not found
  p = await open(false); await p.evaluate(() => document.getElementById('f').remove());
  check((await p.evaluate(CLICK + '("f","")')) === 'no' && (await read(p)).follow === undefined, 'no follow button: nothing clicked, no follow field');
  await p.close();
  await browser.close();
  console.log(failed === 0 ? 'ALL PASS (MOCK fixture; not a Spotify validation)' : `${failed} FAILED (MOCK fixture)`);
  process.exit(failed ? 1 : 0);
})().catch(e => { console.error(e); process.exit(2); });
