// Podcast page reading test (MOCK fixture only, NOT a Spotify validation: the real page structure is assumed).
// Runs the real SHOW_JS from MelodixNativeUi.java on a /show page with 120 virtualised episodes and on an /episode page.
// Run: node show_read_test.js   (needs 'playwright' and a Chromium; no network)
const fs = require('fs');
const path = require('path');
const { chromium } = require('playwright');
const JAVA = process.env.MELODIX_JAVA || path.join(__dirname, '..', '..', 'src', 'com', 'melodix', 'nativeui', 'MelodixNativeUi.java');
const SRC = fs.readFileSync(JAVA, 'utf8');
function javaConst(name) {
  const i = SRC.indexOf('String ' + name + ' = ');
  if (i < 0) throw new Error('constant not found: ' + name);
  const body = SRC.slice(i, SRC.indexOf(';\n', i)).split('=').slice(1).join('=');
  return [...body.matchAll(/"((?:[^"\\]|\\.)*)"|\b([A-Z][A-Z_]+)\b/g)]
    .map(m => m[1] !== undefined ? m[1].replace(/\\(.)/g, (_, c) => c === 'n' ? '\n' : c).replace(/\\u([0-9a-f]{4})/gi, (_, h) => String.fromCharCode(parseInt(h, 16))) : javaConst(m[2]))
    .join('');
}
const SHOW_JS = javaConst('SHOW_JS');
const N = 120, H = 100;
const showPage = `<!doctype html><html><body style="margin:0"><main>
<img src="https://i.scdn.co/image/cover"><h1>Mon Podcast</h1><div>Les Ondes</div><button>Suivre</button>
<p>Un podcast de test avec une description assez longue pour être lue comme description du programme entier, bien au-delà de soixante signes.</p>
<span>${N} épisodes</span>
<div id="sc" style="height:600px;overflow-y:auto;position:relative"><div id="in" style="height:${N * H}px;position:relative"></div></div></main>
<script>
const sc=document.getElementById('sc'),inn=document.getElementById('in');
function draw(){const f=Math.floor(sc.scrollTop/${H});let h='';for(let i=Math.max(0,f-2);i<Math.min(${N},f+9);i++)
h+='<div role="row" aria-rowindex="'+(i+2)+'" style="position:absolute;top:'+i*${H}+'px;height:${H - 4}px"><img src="https://i.scdn.co/image/e'+i+'"><a href="/episode/e'+i+'">Episode '+i+'</a><div>'+(i%2?'12 mars 2024':'3 jan. 2025')+'</div><div>'+(10+i%50)+' min</div><div>Résumé de l\\u2019épisode numéro '+i+' qui parle de choses.</div></div>';
inn.innerHTML=h;}
sc.addEventListener('scroll',draw);draw();
</script></body></html>`;
const episodePage = `<!doctype html><html><body><main><img src="https://i.scdn.co/image/ec"><h1>Titre épisode</h1><a href="/show/s1">Mon Podcast</a>
<span>5 févr. 2025</span><span>42 min</span><p>Une longue description de l'épisode qui dépasse largement soixante caractères pour être retenue.</p></main></body></html>`;

(async () => {
  const browser = await chromium.launch();
  let failed = 0;
  const check = (ok, label) => { if (!ok) failed++; console.log(`${ok ? 'PASS' : 'FAIL'} ${label}`); };
  const open = async (html, url) => {
    const p = await browser.newPage({ viewport: { width: 360, height: 780 } });
    await p.route('http://fixture.test/**', r => r.fulfill({ status: 200, contentType: 'text/html; charset=utf-8', body: html }));
    await p.goto('http://fixture.test' + url);
    return p;
  };
  let p = await open(showPage, '/show/s1');
  let o = null;
  for (let k = 0; k < 400; k++) {
    o = JSON.parse(await p.evaluate(SHOW_JS));
    await p.waitForTimeout(15);
    if (o.n >= N || (o.bottom && !o.moved)) { if (o.n >= N) break; }
  }
  console.log(`  /show/s1: "${o.name}" / "${o.pub}", ${o.n} episodes, total ${o.total}`);
  check(o.name === 'Mon Podcast' && o.pub === 'Les Ondes' && o.follow === 'Suivre' && o.total === N, 'show header: name, publisher, follow text, declared count');
  check(o.desc.startsWith('Un podcast de test') && o.image.endsWith('/cover'), 'show description and cover');
  check(o.n === N && o.items.every((e, i) => e.h === '/episode/e' + i && e.t === 'Episode ' + i), `all ${N} episodes read, in order, by link, no cap`);
  const e5 = o.items[5];
  check(e5.d === '12 mars 2024' && e5.l === '15 min' && e5.x.includes('numéro 5') && e5.i.endsWith('/e5'), 'episode row: date, duration, description snippet, cover');
  await p.close();

  p = await open(episodePage, '/episode/x9');
  o = JSON.parse(await p.evaluate(SHOW_JS));
  check(o.name === 'Titre épisode' && o.show === 'Mon Podcast' && o.showH === '/show/s1' && o.date === '5 févr. 2025' && o.dur === '42 min' && o.desc.startsWith('Une longue') && o.image.endsWith('/ec') && o.items.length === 1, '/episode: title, show link, date, duration, description, cover');
  await p.close();

  p = await open('<!doctype html><html><body><main><h1>Vide</h1></main></body></html>', '/show/empty');
  o = JSON.parse(await p.evaluate(SHOW_JS));
  check(o.items.length === 0, 'empty show: no episodes invented');
  await p.close();
  p = await open(showPage, '/playlist/p1');
  o = JSON.parse(await p.evaluate(SHOW_JS));
  check(o.items.length === 0, 'other page: nothing read');
  await p.close();
  await browser.close();
  console.log(failed === 0 ? 'ALL PASS (MOCK fixture; not a Spotify validation)' : `${failed} FAILED (MOCK fixture)`);
  process.exit(failed ? 1 : 0);
})();
