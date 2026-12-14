// A row first seen before its cover (or its link) is rendered gets them on a later pass (MOCK DOM, real TRACK_SCROLL_JS; not Spotify).
const fs = require('fs'), path = require('path');
const { chromium } = require('playwright');
const JAVA = process.env.MELODIX_JAVA || path.join(__dirname, '..', '..', 'src', 'com', 'melodix', 'nativeui', 'MelodixNativeUi.java');
function javaConst(name) {
  const src = fs.readFileSync(JAVA, 'utf8'), i = src.indexOf('String ' + name + ' = '), j = src.indexOf(';\n', i);
  return [...src.slice(i, j).split('=').slice(1).join('=').matchAll(/"((?:[^"\\]|\\.)*)"/g)].map(m => m[1]).join('').replace(/\\(.)/g, '$1');
}
const TRACK = javaConst('TRACK_SCROLL_JS');
const N = 8;
const html = `<!doctype html><html><body><main><h1>L</h1><span>${N} titres</span><div>${Array.from({ length: N }, (_, i) =>
  `<div data-testid="tracklist-row"><span class="lk"></span><img class="cv"><div>T${i}</div><div>A${i}</div><div>3:0${i}</div></div>`).join('')}</div>
<script>setTimeout(function(){document.querySelectorAll('.cv').forEach(function(e,i){e.src='https://i.scdn.co/image/c'+i});
document.querySelectorAll('.lk').forEach(function(e,i){e.outerHTML='<a href="/track/t'+i+'"></a>'})},300)</script></main></body></html>`;
(async () => {
  const b = await chromium.launch(); let failed = 0;
  const check = (ok, l) => { if (!ok) failed++; console.log(`${ok ? 'PASS' : 'FAIL'} ${l}`); };
  const pg = await b.newPage(); await pg.route('https://i.scdn.co/**', r => r.fulfill({ status: 200, body: '' })); await pg.setContent(html);
  const first = JSON.parse(await pg.evaluate(TRACK));
  check(first.items.length === N && first.items.every(x => !x.i && !x.h), `first pass: ${first.items.length} rows, none with cover or link yet`);
  await pg.waitForTimeout(500);
  const later = JSON.parse(await pg.evaluate(TRACK));
  check(later.items.length === N, `second pass: still ${later.items.length} rows (no duplicate)`);
  check(later.items.every(x => x.i && x.h), `second pass: every row now has its cover and link (${later.items.filter(x => x.i && x.h).length}/${N})`);
  await b.close(); console.log(failed ? failed + ' FAILED' : 'all ok (MOCK DOM, not Spotify)'); process.exit(failed ? 1 : 0);
})();
