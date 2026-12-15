// Liked Songs and artist page reading test (MOCK fixtures only, NOT a Spotify validation).
// Runs the real scripts extracted from MelodixNativeUi.java (DETAIL_JS, TRACK_SCROLL_JS, ROW_AT_JS, ARTIST_JS) against:
//  - a virtualised /collection/tracks of 800 rows (role=row + aria-rowindex, /track/ links, header "800 titres");
//  - an artist page: 10 popular tracks (5 shown until "Voir plus"), with and without /track/ links, 3 discography shelves,
//    "Apparaît sur", related artists, and a follow button (or none).
// Run: node liked_artist_test.js            (new code)
//      MELODIX_JAVA=/path/to/old/MelodixNativeUi.java node liked_artist_test.js   (an older source, to compare)
const fs = require('fs');
const path = require('path');
const { chromium } = require('playwright');

const JAVA = process.env.MELODIX_JAVA || path.join(__dirname, '..', '..', 'src', 'com', 'melodix', 'nativeui', 'MelodixNativeUi.java');
const SRC = fs.readFileSync(JAVA, 'utf8');
function javaConst(name) {
  const i = SRC.indexOf('String ' + name + ' = ');
  if (i < 0) return null; // absent in an older source
  const j = SRC.indexOf(';\n', i);
  const pieces = [...SRC.slice(i, j).split('=').slice(1).join('=').matchAll(/"((?:[^"\\]|\\.)*)"/g)].map(m => m[1]);
  return pieces.join('').replace(/\\(.)/g, '$1');
}
const DETAIL_JS = javaConst('DETAIL_JS'), TRACK_SCROLL_JS = javaConst('TRACK_SCROLL_JS');
const ROW_AT_JS = javaConst('ROW_AT_JS'), ARTIST_JS = javaConst('ARTIST_JS');
const NEW = !!ARTIST_JS;
const sleep = (ms) => new Promise(r => setTimeout(r, ms));

// pollDetail's choice of a full scroll read, as in the Java source (old: inline condition; new: fullTrackRead()).
function fullRead(href, items) {
  const linkless = items.length > 0 && items[0].h === '';
  if (!NEW) return href.startsWith('/playlist/') || href.startsWith('/album/') || href.startsWith('/queue') || linkless;
  if (href.startsWith('/artist/')) return false;
  return href.startsWith('/playlist/') || href.startsWith('/album/') || href.startsWith('/queue') || href === '/collection/tracks' || linkless;
}
// Same stop rules as collectTracks() (and playlist_read_test.js).
async function collect(page) {
  let still = 0, idle = 0, last = -1;
  for (;;) {
    const c = JSON.parse(await page.evaluate(TRACK_SCROLL_JS));
    const nextStill = c.moved ? 0 : still + 1, nextIdle = c.n === last ? idle + 1 : 0;
    const complete = !(c.total > 0) || c.n >= c.total;
    const atEnd = c.bottom && nextStill >= 3 && nextIdle >= (c.total > 0 ? 6 : 60) && complete, stuck = (nextStill >= 15 && c.total > 0 && complete && nextIdle >= 6) || nextIdle >= 120;
    still = nextStill; idle = nextIdle; last = c.n;
    if (atEnd || stuck) return { items: c.items, total: c.total, atEnd };
    await sleep(400);
  }
}

const N = 800, R = 56;
const LIKED = `<!doctype html><html><head><meta charset="utf-8"></head><body style="margin:0"><main>
<h1>Titres likés</h1><div><span>${N} titres</span></div>
<div id="s" style="height:700px;overflow-y:auto;position:relative">
<div role="grid" aria-rowcount="${N + 1}"><div role="row" aria-rowindex="1"><div role="columnheader">Titre</div></div>
<div id="sp" style="position:relative;height:${N * R}px"><div id="w" style="position:absolute;left:0;right:0"></div></div></div></div></main>
<script>var N=${N},R=${R},s=document.getElementById('s'),w=document.getElementById('w');
function render(){var first=Math.max(0,Math.floor(s.scrollTop/R)-3),last=Math.min(N,Math.ceil((s.scrollTop+s.clientHeight)/R)+3);w.style.top=(first*R)+'px';w.innerHTML='';
for(var k=first;k<last;k++){var d=document.createElement('div');d.setAttribute('role','row');d.setAttribute('aria-rowindex',String(k+2));d.setAttribute('data-testid','tracklist-row');d.style.height=R+'px';
d.innerHTML='<img src="https://i.scdn.co/image/c'+k+'"><div><a href="/track/l'+k+'">Liked '+k+'</a></div><div>Artiste '+(k%9)+'</div><div>3:'+(10+k%50)+'</div>';w.appendChild(d);}}
s.addEventListener('scroll',render);render();
document.addEventListener('dblclick',function(e){var r=e.target.closest('[role=row]');window.__played=r?r.querySelector('a').textContent:'';});
</script></body></html>`;

// Artist page: popular section (5 rows, 10 after "Voir plus"), shelves of cards, a follow button.
function artistPage(withLinks, follow) {
  const pop = Array.from({ length: 10 }, (_, k) => ({ t: 'Pop ' + k, plays: (1000000 - k * 1000).toLocaleString('fr-FR') }));
  const card = (h, t, s, sh) => `<div data-encore-id="card"><img src="https://i.scdn.co/image/${h.split('/')[2]}"><div><a href="${h}">${t}</a></div><div>${s}${sh ? ' · <a href="/artist/a1">Artiste Un</a>' : ''}</div></div>`;
  const shelfHtml = (title, cards) => `<section><h2>${title}</h2><div>${cards.join('')}</div></section>`;
  const disco = [
    shelfHtml('Discographie', [card('/album/d1', 'Disque 1', '2024', 1), card('/album/d2', 'Disque 2', '2022', 1)]),
    shelfHtml('Albums', [card('/album/b1', 'Album 1', '2020 · Album', 1), card('/album/b2', 'Album 2', '2018 · Album', 1), card('/album/b3', 'Album 3', '2016 · Album', 1)]),
    shelfHtml('Singles et EP', [card('/album/s1', 'Single 1', '2023 · Single', 1)]),
  ];
  const appears = shelfHtml('Apparaît sur', [card('/album/x1', 'Compilation', 'Divers', 0), card('/playlist/p1', 'This Is Artiste Un', 'Spotify', 0)]);
  const fans = shelfHtml('Les fans aiment aussi', [card('/artist/r1', 'Voisin 1', 'Artiste', 0), card('/artist/r2', 'Voisin 2', 'Artiste', 0), card('/artist/r3', 'Voisin 3', 'Artiste', 0)]);
  return `<!doctype html><html><head><meta charset="utf-8"><meta property="og:description" content="Artiste Un · 1 M d'auditeurs"><meta property="og:image" content="https://i.scdn.co/image/hero"></head><body><main>
<h1>Artiste Un</h1>${follow ? `<button>${follow}</button>` : ''}
<section><h2>Populaires</h2><div id="rows"></div><button id="more">Voir plus</button></section>
${disco.join('')}${appears}${fans}</main>
<script>var POP=${JSON.stringify(pop)},LINKS=${withLinks},open=false;
function render(){var b=document.getElementById('rows');b.innerHTML='';POP.slice(0,open?10:5).forEach(function(p,k){var d=document.createElement('div');d.setAttribute('data-testid','tracklist-row');
d.innerHTML='<div>'+(k+1)+'</div><img src="https://i.scdn.co/image/p'+k+'"><div>'+(LINKS?'<a href="/track/p'+k+'">'+p.t+'</a>':p.t)+'</div><div>'+p.plays+'</div><div>3:3'+k+'</div>';b.appendChild(d);});
document.getElementById('more').textContent=open?'Voir moins':'Voir plus';}
document.getElementById('more').onclick=function(){setTimeout(function(){open=!open;render();},150);};render();
document.addEventListener('dblclick',function(e){var r=e.target.closest('[data-testid=tracklist-row]');window.__played=r?r.innerText.split('\\n')[1]:'';});
</script></body></html>`;
}

(async () => {
  console.log(`source: ${NEW ? 'new' : 'old'} (${JAVA})`);
  const browser = await chromium.launch();
  let failed = 0;
  const check = (ok, label) => { if (!ok) failed++; console.log(`${ok ? 'PASS' : 'FAIL'} ${label}`); };
  const pageAt = async (url, html, vp) => {
    const p = await browser.newPage({ viewport: vp || { width: 360, height: 780 } });
    await p.route('http://fixture.test/**', r => r.fulfill({ status: 200, contentType: 'text/html; charset=utf-8', body: html }));
    await p.goto('http://fixture.test' + url);
    return p;
  };

  // ---- (A) Liked Songs: the first read, then the full read pollDetail starts (or not)
  {
    const p = await pageAt('/collection/tracks', LIKED);
    const d = JSON.parse(await p.evaluate(DETAIL_JS));
    let items = d.items;
    const full = fullRead(d.path, items);
    if (full) items = (await collect(p)).items;
    const want = Array.from({ length: N }, (_, k) => 'Liked ' + k);
    const inOrder = items.length === N && items.every((x, k) => x.t === want[k]);
    check(d.name === 'Titres likés', `Liked Songs header title read: "${d.name}"`);
    check(inOrder, `Liked Songs: ${items.length} of ${N} tracks shown, in order (full read started: ${full})`);
    check(items.length > 0 && items.every((x, k) => x.h === '/track/l' + k), `Liked Songs rows keep their /track/ link (first row h="${items[0] && items[0].h}")`);
    // Play the first and the 500th row after the read ended at the bottom of the list (those rows are no longer in the DOM).
    for (const k of [0, 499]) {
      await p.evaluate(() => { window.__played = null; });
      let how = 'none';
      if (ROW_AT_JS && items[k] && items[k].r > 1) {
        for (let n = 0; n < 9; n++) { how = await p.evaluate(ROW_AT_JS.replace('__R__', String(items[k].r)).replace('__T__', JSON.stringify(items[k].t)).replace('__D__', '0')); if (how !== 'seek') break; await sleep(250); }
      } else if (items[k]) { // old path: a linkless row is matched by title among the rendered rows (playRowByTitle); a linked one by its link (ROW_PLAY_JS)
        how = await p.evaluate(([t, h]) => { const r = h ? (document.querySelector('main a[href^="' + h + '"]') || {}).closest && document.querySelector('main a[href^="' + h + '"]').closest('[role=row]')
          : [...document.querySelectorAll('[role=row][aria-rowindex]')].find(r => r.innerText.split('\n')[0].trim() === t);
          if (!r) return 'norow'; r.dispatchEvent(new MouseEvent('dblclick', { bubbles: true })); return 'ok'; }, [items[k].t, items[k].h]);
      }
      const played = await p.evaluate(() => window.__played);
      check(played === 'Liked ' + k, `tap on row ${k + 1} after the full read plays it in the list: ${how}, played "${played}"`);
    }
    await p.close();
  }

  // ---- (B) Artist pages: read as pollDetail does (again while "pending", at most 40 reads)
  for (const [withLinks, follow] of [[true, 'Suivre'], [false, 'Abonné'], [false, null]]) {
    const tag = `artist (${withLinks ? 'with' : 'without'} /track/ links, ${follow ? 'button "' + follow + '"' : 'no follow button'})`;
    const p = await pageAt('/artist/a1', artistPage(withLinks, follow));
    let o;
    if (ARTIST_JS) { for (let n = 0; n < 40; n++) { o = JSON.parse(await p.evaluate(ARTIST_JS)); if (!o.pending) break; await sleep(250); } }
    else o = JSON.parse(await p.evaluate(DETAIL_JS));
    const pop = Array.from({ length: 10 }, (_, k) => 'Pop ' + k);
    check(o.items.length === 10 && o.items.every((x, k) => x.t === pop[k]), `${tag}: popular tracks ${o.items.length}/10 in order (${o.items.map(x => x.t).join(', ')})`);
    check(o.items.every((x, k) => x.h === (withLinks ? '/track/p' + k : '')), `${tag}: popular rows ${withLinks ? 'keep /track/ links' : 'linkless (played by title)'}`);
    check(!fullRead('/artist/a1', o.items), `${tag}: no playlist scroll read on the artist page (it would replace the popular list)`);
    const sh = o.shelves || [];
    const names = sh.map(s => s.t);
    check(['Discographie', 'Albums', 'Singles et EP'].every(t => names.includes(t)), `${tag}: discography shelves ${JSON.stringify(names)}`);
    const albums = sh.filter(s => ['Discographie', 'Albums', 'Singles et EP'].includes(s.t)).map(s => s.items.map(i => i.h).join(',')).join(' | ');
    check(albums === '/album/d1,/album/d2 | /album/b1,/album/b2,/album/b3 | /album/s1', `${tag}: discography cards open albums, subtitle artist links not taken as cards: ${albums}`);
    const fans = sh.find(s => s.t === 'Les fans aiment aussi');
    check(!!fans && fans.items.map(i => i.h).join(',') === '/artist/r1,/artist/r2,/artist/r3' && fans.items.every(i => i.round), `related artists open artists (round): ${fans ? fans.items.map(i => i.h + '=' + i.t).join(',') : 'none'}`);
    const app = sh.find(s => s.t === 'Apparaît sur');
    check(!!app && app.items.map(i => i.h).join(',') === '/album/x1,/playlist/p1', `"Apparaît sur" shelf: ${app ? app.items.map(i => i.h).join(',') : 'none'}`);
    const wantFollow = follow === 'Suivre' ? false : follow ? true : undefined;
    check(o.follow === wantFollow, `${tag}: follow state ${JSON.stringify(o.follow)} (expected ${JSON.stringify(wantFollow)}, absent when the page shows no button)`);
    check(o.name === 'Artiste Un' && o.path === '/artist/a1', `${tag}: header "${o.name}", path ${o.path}`);
    if (!withLinks && ARTIST_JS) { // a linkless popular row plays through the page's own row (same line filter as playRowByTitle)
      await p.evaluate(() => { window.__played = null; });
      const r = await p.evaluate(([t, u]) => { const rows = [...document.querySelectorAll('[data-testid=tracklist-row]')];
        for (const row of rows) { const L = row.innerText.split('\n').map(x => x.trim()).filter(x => x && x !== 'E' && !/^\d+$/.test(x) && !/^\d+:\d\d$/.test(x));
          if (L[0] === t && (L[1] || '') === u) { row.dispatchEvent(new MouseEvent('dblclick', { bubbles: true })); return 'ok'; } } return 'norow'; }, [o.items[7].t, o.items[7].s]);
      check(r === 'ok' && (await p.evaluate(() => window.__played)) === 'Pop 7', `${tag}: tap on popular track 8 (linkless) plays it: ${r}`);
    }
    await p.close();
  }
  await browser.close();
  console.log(failed === 0 ? 'ALL PASS (MOCK fixture; not a Spotify validation)' : `${failed} FAILED (MOCK fixture)`);
  process.exit(failed ? 1 : 0);
})().catch(e => { console.error(e); process.exit(2); });
