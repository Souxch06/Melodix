// PAGE_ERR_JS bench on MOCK pages (not a Spotify validation). Run: node page_err_test.js (playwright + Chromium, no network)
const fs = require('fs'), path = require('path');
const { chromium } = require('playwright');
const JAVA = process.env.MELODIX_JAVA || path.join(__dirname, '..', '..', 'src', 'com', 'melodix', 'nativeui', 'MelodixNativeUi.java');
const src = fs.readFileSync(JAVA, 'utf8');
const i = src.indexOf('String PAGE_ERR_JS = '), j = src.indexOf(';\n', i);
const JS = [...src.slice(i, j).split('=').slice(1).join('=').matchAll(/"((?:[^"\\]|\\.)*)"/g)].map(m => m[1]).join('').replace(/\\(.)/g, '$1');
const P = b => `<!doctype html><html><body>${b}</body></html>`;
const C = [ // [name, html, expected substring or '' ]
  ['EN not found', P('<main><h1>Page not found</h1><p>We couldn\'t find that page.</p></main>'), 'Page not found'],
  ['FR introuvable', P('<main><h1>Page introuvable</h1></main>'), 'introuvable'],
  ['FR indisponible', P('<div data-testid="error-page">Ce contenu n\'est pas disponible dans votre pays</div><main></main>'), "n'est pas disponible"],
  ['role alert forbidden', P('<div role="alert">Access denied</div><main><a href="/track/1">t</a></main>'), 'Access denied'],
  ['normal playlist', P('<main><h1>My list</h1><a href="/track/1">t</a><div role="row">r</div></main>'), ''],
  ['blank', P(''), ''],
  ['long text cut to 300', P('<main><p>' + 'x'.repeat(900) + '</p></main>'), 'x'.repeat(300)],
];
(async () => {
  const b = await chromium.launch(); let fail = 0;
  for (const [n, html, want] of C) {
    const pg = await b.newPage(); await pg.setContent(html);
    const r = await pg.evaluate(JS); const ok = want === '' ? r === '' : (r.includes(want) && r.length <= 300);
    console.log(ok ? 'ok  ' : 'FAIL', n, ok ? '' : JSON.stringify(r)); if (!ok) fail++; await pg.close();
  }
  await b.close(); process.exit(fail ? 1 : 0);
})().catch(e => { console.error(e); process.exit(1); });
