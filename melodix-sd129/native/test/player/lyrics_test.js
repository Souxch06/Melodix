// LYRICS_* read the web player's lyrics button and lines (MOCK DOM with the data-testid values the older bridge used; the real markup is not verified).
const fs = require('fs'), path = require('path');
const { chromium } = require('playwright');
const JAVA = path.join(__dirname, '..', '..', 'src', 'com', 'melodix', 'nativeui', 'MelodixNativeUi.java');
function javaConst(name) {
  const src = fs.readFileSync(JAVA, 'utf8'), i = src.indexOf('String ' + name + ' = '), j = src.indexOf(';\n', i);
  return [...src.slice(i, j).split('=').slice(1).join('=').matchAll(/"((?:[^"\\]|\\.)*)"/g)].map(m => m[1]).join('').replace(/\\(.)/g, '$1');
}
const BTN = javaConst('LYRICS_BTN_JS'), TOG = javaConst('LYRICS_TOGGLE_JS'), LY = javaConst('LYRICS_JS');
(async () => {
  const b = await chromium.launch(); let failed = 0;
  const check = (ok, l) => { if (!ok) failed++; console.log(`${ok ? 'PASS' : 'FAIL'} ${l}`); };
  const pg = await b.newPage();
  await pg.setContent('<main><p>nothing</p></main>');
  check(await pg.evaluate(BTN) === 'absent', 'no lyrics button: absent (the Paroles button stays hidden)');
  check(JSON.parse(await pg.evaluate(LY)).n === 0, 'no lines: n=0');
  await pg.setContent(`<main><button data-testid="lyrics-button" onclick="this.setAttribute('aria-pressed', this.getAttribute('aria-pressed')==='true'?'false':'true')">L</button>
  <div data-testid="fullscreen-lyric" style="color:white">Ligne un</div><div data-testid="fullscreen-lyric" aria-current="true" style="color:white">Ligne deux</div>
  <div data-testid="fullscreen-lyric" style="color:gray">Ligne trois</div></main>`);
  check(await pg.evaluate(BTN) === 'ok', 'button present: ok');
  check(await pg.evaluate(TOG) === 'ok' && await pg.evaluate(BTN) === 'open', 'toggle clicks it: open');
  const r = JSON.parse(await pg.evaluate(LY));
  check(r.n === 3 && r.cur === 1 && r.l[1] === 'Ligne deux', `lines read with aria-current as the current one (${JSON.stringify(r)})`);
  await pg.setContent(`<main><div data-testid="lyrics-line-0" style="color:white">A</div><div data-testid="lyrics-line-1" style="color:white">B</div><div data-testid="lyrics-line-2" style="color:gray">C</div><div data-testid="lyrics-line-3" style="color:gray">D</div></main>`);
  const r2 = JSON.parse(await pg.evaluate(LY));
  check(r2.n === 4 && r2.cur === 1, `without aria-current, the last line before the trailing same-looking ones is current (${r2.cur})`);
  await b.close(); console.log(failed ? failed + ' FAILED' : 'all ok (MOCK DOM, not Spotify)'); process.exit(failed ? 1 : 0);
})();
