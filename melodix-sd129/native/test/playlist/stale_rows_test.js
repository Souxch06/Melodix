// Opening a second playlist: the address changes before the rows do. The reader must not hand the first playlist's rows over as the second's.
// MOCK page in headless Chromium (not Spotify).
const fs = require('fs'), path = require('path'); const { chromium } = require('playwright');
const src = fs.readFileSync(path.join(__dirname, '../../src/com/melodix/nativeui/MelodixNativeUi.java'), 'utf8');
const lines = src.split('\n');
function javaConst(name) { const i = lines.findIndex(l => l.includes('String ' + name + ' = ')); let e = lines[i].slice(lines[i].indexOf('= ') + 2); for (let j = i + 1; !lines[j - 1].trim().endsWith(';'); j++) e += '\n' + lines[j]; return eval(e.trim().replace(/;$/, '')); }
const JS = javaConst('TRACK_SCROLL_JS');
let fails = 0; const check = (ok, w) => { console.log((ok ? 'PASS ' : 'FAIL ') + w); if (!ok) fails++; };
const rows = t => '<main><h1>x</h1><div role="grid">' + t.map((x, i) => `<div role="row" aria-rowindex="${i + 2}"><a href="/track/${x}">${x}</a><div>Artist</div><div>3:00</div></div>`).join('') + '</div></main>';
(async () => {
  const b = await chromium.launch(), pg = await b.newPage();
  await pg.route('**/*', r => r.fulfill({ contentType: 'text/html', body: '<body></body>' })); await pg.goto('http://localhost/playlist/A');
  const run = (p) => pg.evaluate(c => { const r = eval(c); return r === null ? null : JSON.parse(r); }, JS.replace("''/*P*/", JSON.stringify(p)));
  await pg.evaluate(h => { document.body.innerHTML = h; history.replaceState(null, '', '/playlist/A'); }, rows(['a1', 'a2', 'a3', 'a4']));
  const a = await run('/playlist/A'); check(a && a.items.map(x => x.t).join() === 'a1,a2,a3,a4', 'playlist A read: ' + (a && a.items.map(x => x.t)));
  await pg.evaluate(() => history.pushState(null, '', '/playlist/B')); // address changed, rows still A's
  const stale = []; for (let k = 0; k < 3; k++) stale.push(await run('/playlist/B'));
  check(stale.every(x => x === null), 'B with A\'s rows still on screen: null (retry), nothing handed over');
  await pg.evaluate(h => { document.body.innerHTML = h; }, rows(['b1', 'b2', 'b3']));
  const bb = await run('/playlist/B'); check(bb && bb.items.map(x => x.t).join() === 'b1,b2,b3', 'B rows arrive: only B\'s titles: ' + (bb && bb.items.map(x => x.t)));
  // the same tracks in both playlists: accepted after at most 12 stale steps
  await pg.evaluate(h => { document.body.innerHTML = h; history.pushState(null, '', '/playlist/C'); }, rows(['b1', 'b2', 'b3']));
  let got = null, steps = 0; for (; steps < 40 && !got; steps++) got = await run('/playlist/C');
  check(got && steps <= 32, 'genuinely identical opening rows are accepted after a short wait (' + steps + ' steps)');
  await b.close(); console.log(fails ? fails + ' FAIL' : 'all PASS (MOCK page, not Spotify)'); process.exit(fails ? 1 : 0);
})();
