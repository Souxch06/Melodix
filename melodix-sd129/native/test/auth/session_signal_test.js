// Session-signal bench (MOCK pages, NOT a Spotify validation: real test ids are the ones the engine already uses).
// Checks what HOME_JS reports as user/login and what STATE_JS reports as broken, for logged in / out / loading / error pages.
// Run: node session_signal_test.js (needs 'playwright' and a Chromium; no Spotify, no network)
const fs = require('fs'), path = require('path');
const { chromium } = require('playwright');
const JAVA = process.env.MELODIX_JAVA || path.join(__dirname, '..', '..', 'src', 'com', 'melodix', 'nativeui', 'MelodixNativeUi.java');
function javaConst(src, name) {
  const i = src.indexOf('String ' + name + ' = '); if (i < 0) throw new Error('constant not found: ' + name);
  const j = src.indexOf(';\n', i);
  // STATE_JS is built from other constants (FAV_*): resolve them recursively, as the other benches do.
  return [...src.slice(i, j).split('=').slice(1).join('=').matchAll(/"((?:[^"\\]|\\.)*)"|\b(FAV_[A-Z_]+)\b/g)].map(m => m[2] ? javaConst(src, m[2]) : m[1].replace(/\\(.)/g, '$1')).join('');
}
const src = fs.readFileSync(JAVA, 'utf8'), HOME = javaConst(src, 'HOME_JS'), STATE = javaConst(src, 'STATE_JS');
const P = b => `<!doctype html><html><body>${b}</body></html>`;
// [name, html, want user, want login, want broken]. host is not open.spotify.com in a setContent page, so broken is read via a routed URL.
const C = [
  ['logged in', P('<a data-testid="user-widget-link" href="/user/x">x</a><main>ok</main>'), true, false, false],
  ['logged out (login button)', P('<button data-testid="login-button">Se connecter</button><main>ok</main>'), false, true, false],
  ['loading (blank)', P(''), false, false, false],
  ['error page, no widget', P('<h1>Something went wrong</h1><p>Try reloading the page.</p>'), false, false, true],
  ['404 text with user widget: not an error page, account kept', P('<a data-testid="user-widget-link" href="/u">x</a><h1>Page not found</h1>'), true, false, false],
  ['error text but login button: login wins, not broken', P('<button data-testid="login-button">x</button><p>something went wrong</p>'), false, true, false],
];
(async () => {
  const b = await chromium.launch(); let fail = 0;
  for (const [name, html, wu, wl, wb] of C) {
    const pg = await b.newPage();
    await pg.route('https://open.spotify.com/**', r => r.fulfill({ contentType: 'text/html', body: html }));
    await pg.goto('https://open.spotify.com/');
    const h = JSON.parse(await pg.evaluate(HOME)), s = JSON.parse(await pg.evaluate(STATE));
    const ok = !!h.user === wu && !!h.login === wl && !!s.broken === wb;
    if (!ok) { fail++; console.log('FAIL', name, JSON.stringify({ u: h.user, l: h.login, b: s.broken })); } else console.log('ok  ', name);
    await pg.close();
  }
  await b.close(); process.exit(fail ? 1 : 0);
})().catch(e => { console.error(e); process.exit(1); });
