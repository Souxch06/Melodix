// An own playlist page also shows a "Recommandés" track grid under the list. Its rows (aria-rowindex 2..11) must not be read as the playlist's
// own rows (MOCK DOM, real TRACK_SCROLL_JS; the real Spotify markup of that section is not verified).
const fs = require('fs'), path = require('path');
const { chromium } = require('playwright');
const JAVA = process.env.MELODIX_JAVA || path.join(__dirname, '..', '..', 'src', 'com', 'melodix', 'nativeui', 'MelodixNativeUi.java');
function javaConst(name) {
  const src = fs.readFileSync(JAVA, 'utf8'), i = src.indexOf('String ' + name + ' = '), j = src.indexOf(';\n', i);
  return [...src.slice(i, j).split('=').slice(1).join('=').matchAll(/"((?:[^"\\]|\\.)*)"/g)].map(m => m[1]).join('').replace(/\\(.)/g, '$1');
}
const TRACK = javaConst('TRACK_SCROLL_JS');
const grid = (n, p, label) => `<div role="grid" aria-label="${label}" aria-rowcount="${n + 1}"><div role="row" aria-rowindex="1"><div role="columnheader">#</div></div>${Array.from({ length: n }, (_, i) =>
  `<div role="row" aria-rowindex="${i + 2}"><a href="/track/${p}${i}"></a><div>${p.toUpperCase()}${i}</div><div>Artist ${i}</div><div>3:0${i % 10}</div></div>`).join('')}</div>`;
const html = `<!doctype html><html><body><main><h1>Flex</h1><span>51 titres, 2 h 24 min</span>${grid(51, 'p', 'Flex')}<h2>Recommandés</h2>${grid(10, 'r', 'Recommandés')}</main></body></html>`;
(async () => {
  const b = await chromium.launch(); let failed = 0;
  const check = (ok, l) => { if (!ok) failed++; console.log(`${ok ? 'PASS' : 'FAIL'} ${l}`); };
  const pg = await b.newPage(); await pg.setContent(html);
  let c; for (let k = 0; k < 6; k++) { c = JSON.parse(await pg.evaluate(TRACK)); await pg.waitForTimeout(30); }
  const rec = c.items.filter(x => /^R\d/.test(x.t)).length, own = c.items.filter(x => /^P\d/.test(x.t)).length;
  check(rec === 0, `no row of the Recommandés grid read as a playlist row (${rec} found)`);
  check(own === 51 && c.items.length === 51, `the 51 playlist rows read, nothing else (${own} own, ${c.items.length} total)`);
  check(c.total === 51, `announced total 51 (got ${c.total})`);
  await b.close(); console.log(failed ? failed + ' FAILED' : 'all ok (MOCK DOM, not Spotify)'); process.exit(failed ? 1 : 0);
})();
