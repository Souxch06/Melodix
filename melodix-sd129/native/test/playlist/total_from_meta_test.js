// The announced total comes from the page's meta line, not from a description that happens to hold "N titres" (MOCK DOM, real TRACK_SCROLL_JS).
const fs = require('fs'), path = require('path');
const { chromium } = require('playwright');
const JAVA = process.env.MELODIX_JAVA || path.join(__dirname, '..', '..', 'src', 'com', 'melodix', 'nativeui', 'MelodixNativeUi.java');
function javaConst(name) {
  const src = fs.readFileSync(JAVA, 'utf8'), i = src.indexOf('String ' + name + ' = '), j = src.indexOf(';\n', i);
  return [...src.slice(i, j).split('=').slice(1).join('=').matchAll(/"((?:[^"\\]|\\.)*)"/g)].map(m => m[1]).join('').replace(/\\(.)/g, '$1');
}
const TRACK = javaConst('TRACK_SCROLL_JS');
const page = (desc, meta, n) => `<!doctype html><html><body><main><div><h1>Mix</h1><p>${desc}</p><div><span>Spotify</span><span>${meta}</span></div></div>
<div>${Array.from({ length: n }, (_, i) => `<div data-testid="tracklist-row"><a href="/track/t${i}"></a><div>T${i}</div><div>A${i}</div><div>3:0${i % 10}</div></div>`).join('')}</div></main></body></html>`;
(async () => {
  const b = await chromium.launch(); let failed = 0;
  const check = (ok, l) => { if (!ok) failed++; console.log(`${ok ? 'PASS' : 'FAIL'} ${l}`); };
  for (const [name, desc, meta, want] of [
    ['description names 50 titres, meta says 120', 'Les 50 titres les plus écoutés du moment, mis à jour chaque semaine', '120 titres, environ 7 h', 120],
    ['English description "Top 50 songs", meta 75 songs', 'The top 50 songs of the week', '75 songs, about 4 hr', 75],
    ['no number in the description', 'Chill vibes', '51 titres, 2 h 24 min', 51]]) {
    const pg = await b.newPage(); await pg.setContent(page(desc, meta, 12));
    const c = JSON.parse(await pg.evaluate(TRACK));
    check(c.total === want, `${name}: total ${c.total} (want ${want})`); await pg.close();
  }
  await b.close(); console.log(failed ? failed + ' FAILED' : 'all ok (MOCK DOM, not Spotify)'); process.exit(failed ? 1 : 0);
})();
