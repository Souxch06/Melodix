// MOCK (fixture in this file, no Spotify). Checks the home scroll STEP of MelodixNativeUi.java (HOME_SCROLL_JS, read from the
// source): each step moves the page down, the step reports the bottom, and the loop used by scanHome stops (bounded).
// The merge of sections by title is Java code: it is compiled and checked by the JVM checks, not by this test.
const fs = require('fs'); const path = require('path'); const { chromium } = require('playwright');
const JAVA = process.env.MELODIX_JAVA || path.join(__dirname, '..', '..', 'src', 'com', 'melodix', 'nativeui', 'MelodixNativeUi.java');
const src = fs.readFileSync(JAVA, 'utf8');
const i = src.indexOf('String HOME_SCROLL_JS = '); const j = src.indexOf(';\n', i);
const js = [...src.slice(i, j).split('=').slice(1).join('=').matchAll(/"((?:[^"\\]|\\.)*)"/g)].map(m => m[1]).join('').replace(/\\(.)/g, '$1');
const PAGE = `<!doctype html><html><body><main><div id="s" style="height:600px;overflow-y:auto"><div id="c" style="height:4000px">sections</div></div></main></body></html>`;
(async () => {
  const b = await chromium.launch(); const p = await b.newPage();
  await p.route('http://home.test/**', r => r.fulfill({ status: 200, contentType: 'text/html', body: PAGE }));
  await p.goto('http://home.test/');
  let still = 0, steps = 0, bottom = false, ok = true;
  for (; steps < 60; steps++) {
    const c = JSON.parse(await p.evaluate(js));
    still = c.moved ? 0 : still + 1; bottom = c.bottom;
    if (bottom && still >= 3) break;
    if (still >= 15) break;
  }
  const at = await p.evaluate(() => document.getElementById('s').scrollTop);
  ok = bottom && steps < 60 && at > 3000;
  console.log(`${ok ? 'PASS' : 'FAIL'} home scroll: steps=${steps} bottom=${bottom} scrollTop=${at}`);
  await b.close(); process.exit(ok ? 0 : 1);
})().catch(e => { console.error(e); process.exit(2); });
