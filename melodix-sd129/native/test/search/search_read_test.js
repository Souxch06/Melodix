// Search results reading test (MOCK fixture only, NOT a Spotify validation).
// Runs the real SEARCH_JS extracted from MelodixNativeUi.java against mock search pages, next to the previous reader (OLD_SEARCH_JS,
// copied verbatim from commit 5b636e1a) to show what each one reads. Exit code 1 on any failure of the current reader.
// Run: node search_read_test.js   (needs the 'playwright' package and a Chromium; no Spotify, no account, no network)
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
const SEARCH_JS = javaConst('SEARCH_JS');
const OLD_SEARCH_JS = "(function(){function xt(e){var t=e.innerText,b=e.querySelector('[aria-label=\"Explicit\"],[aria-label=\"Explicite\"],[title=\"Explicit\"],[title=\"Explicite\"]');if(!b)return t;var x=(b.textContent||'').trim(),L=t.split('\\n');if(!x)return t;for(var i=1;i<L.length;i++){var y=L[i].trim();if(y.indexOf(x)===0&&y.length>x.length){L[i]=y.slice(x.length).trim();break;}}return L.join('\\n');}var seen={},out=[];document.querySelectorAll('main a[href]').forEach(function(a){var h=(a.getAttribute('href')||'').split('?')[0];if(!/^\\/(track|album|artist|playlist|show)\\//.test(h)||seen[h]||out.length>=30)return;seen[h]=1;var card=a.closest('[data-encore-id=card]')||a.closest('[role=row]')||a.parentElement;var lines=card?xt(card).split('\\n').map(function(x){return x.trim()}).filter(Boolean):[];var img=card&&card.querySelector('img');var k=(lines[0]||a.textContent.trim())+'|'+(lines[1]||'');if(seen[k])return;seen[k]=1;out.push({h:h,t:lines[0]||a.textContent.trim(),s:lines[1]||'',i:img?img.src:''});});return JSON.stringify({path:location.pathname,items:out});})()";

// Spotify-like markup: track rows are role=row/aria-rowindex wrappers around a tracklist-row; half of them have no /track/ link
// (title in a div, artist link, duration), as in Spotify's current markup. Cards carry a subtitle link to the artist.
function trackRow(i, idx, linked) {
  const title = linked ? `<a href="/track/t${i}">Song ${i}</a>` : `Song ${i}`;
  return `<div role="row" aria-rowindex="${idx}"><div data-testid="tracklist-row"><div>${i + 1}</div><img src="c${i}.jpg">`
    + `<div><div>${title}</div><div><a href="/artist/ar${i % 3}">Singer ${i % 3}</a></div></div><div>3:${String(10 + i).padStart(2, '0')}</div></div></div>`;
}
const HEADER = '<div role="row" aria-rowindex="1"><div role="columnheader">#</div><div role="columnheader">Titre</div></div>';
function card(href, t, sub) { return `<div data-encore-id="card"><img src="${href.replace(/\//g, '_')}.jpg"><a href="${href}"><div>${t}</div></a><div>${sub}</div></div>`; }

// The "Tout" page: top result, 20 tracks (10 without link), 13 artists, 13 albums, 13 playlists = 60 results.
function allPage() {
  const want = [{ h: '/artist/top', t: 'Top Artist', s: 'Artiste' }];
  let html = '<section><h2>Meilleur résultat</h2><div data-testid="top-result-card"><img src="top.jpg"><a href="/artist/top"><div>Top Artist</div></a><div>Artiste</div></div></section>';
  html += `<section><h2>Titres</h2><div role="grid">${HEADER}`;
  for (let i = 0; i < 20; i++) { const l = i % 2 === 0; html += trackRow(i, i + 2, l); want.push({ h: l ? `/track/t${i}` : '', t: `Song ${i}`, s: `Singer ${i % 3}` }); }
  html += '</div></section><section><h2>Artistes</h2>';
  for (let i = 0; i < 13; i++) { html += card(`/artist/x${i}`, `Artist X${i}`, 'Artiste'); want.push({ h: `/artist/x${i}`, t: `Artist X${i}`, s: 'Artiste' }); }
  html += '</section><section><h2>Albums</h2>';
  for (let i = 0; i < 13; i++) { html += card(`/album/al${i}`, `Album ${i}`, `20${10 + i} • <a href="/artist/ar0">Singer 0</a>`); want.push({ h: `/album/al${i}`, t: `Album ${i}`, s: `20${10 + i} • Singer 0` }); }
  html += '</section><section><h2>Playlists</h2>';
  for (let i = 0; i < 13; i++) { html += card(`/playlist/p${i}`, `Playlist ${i}`, 'Par Spotify'); want.push({ h: `/playlist/p${i}`, t: `Playlist ${i}`, s: 'Par Spotify' }); }
  html += '</section>';
  return { html: `<!doctype html><html><body><main>${html}</main></body></html>`, want };
}
// Spotify's /search/<q>/tracks page: 50 track rows, every other one without a link.
function tracksPage() {
  const want = [];
  let html = `<div role="grid">${HEADER}`;
  for (let i = 0; i < 50; i++) { const l = i % 2 === 1; html += trackRow(i, i + 2, l); want.push({ h: l ? `/track/t${i}` : '', t: `Song ${i}`, s: `Singer ${i % 3}` }); }
  return { html: `<!doctype html><html><body><main>${html}</div></main></body></html>`, want };
}

const key = (x) => `${x.h}|${x.t}|${x.s}`;
function score(items, want) {
  const got = new Set(items.map(key));
  const correct = want.filter(w => got.has(key(w))).length;
  const wrong = items.filter(x => !want.some(w => key(w) === key(x))).length;
  const inOrder = items.length === want.length && items.every((x, i) => key(x) === key(want[i]));
  return { n: items.length, correct, wrong, inOrder };
}

(async () => {
  const browser = await chromium.launch();
  let failed = 0;
  const check = (ok, label) => { if (!ok) failed++; console.log(`${ok ? 'PASS' : 'FAIL'} ${label}`); };
  for (const [label, url, page] of [['page "Tout" (60 résultats, tous types)', '/search/daft%20punk', allPage()],
                                     ['page "Titres" (50 lignes, 25 sans lien)', '/search/daft%20punk/tracks', tracksPage()]]) {
    const p = await browser.newPage({ viewport: { width: 360, height: 780 } });
    await p.route('http://fixture.test/**', r => r.fulfill({ status: 200, contentType: 'text/html; charset=utf-8', body: page.html }));
    await p.goto('http://fixture.test' + url);
    const oldR = JSON.parse(await p.evaluate(OLD_SEARCH_JS)), newR = JSON.parse(await p.evaluate(SEARCH_JS));
    const o = score(oldR.items, page.want), n = score(newR.items, page.want);
    console.log(`  ${label}: ancien lu ${o.n} (justes ${o.correct}/${page.want.length}, faux ${o.wrong}) | nouveau lu ${n.n} (justes ${n.correct}/${page.want.length}, faux ${n.wrong}, ordre ${n.inOrder ? 'ok' : 'KO'})`);
    check(n.correct === page.want.length && n.wrong === 0 && n.inOrder, `${label}: every result read, right link/title/artist, page order`);
    check(newR.path === url, `${label}: path ${newR.path}`);
    await p.close();
  }
  await browser.close();
  console.log(failed === 0 ? 'ALL PASS (MOCK fixture; not a Spotify validation)' : `${failed} FAILED (MOCK fixture)`);
  process.exit(failed ? 1 : 0);
})().catch(e => { console.error(e); process.exit(2); });
