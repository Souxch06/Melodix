// WEBPREFS_JS reads and sets the crossfade length (a range input) and the volume level (a select) on a MOCK preferences page.
// The real open.spotify.com/preferences markup is NOT verified: on the real page these rows stay hidden when the controls are not found.
const fs = require('fs'), path = require('path');
const { chromium } = require('playwright');
const JAVA = path.join(__dirname, '..', '..', 'src', 'com', 'melodix', 'nativeui', 'MelodixNativeUi.java');
function javaConst(name) {
  const src = fs.readFileSync(JAVA, 'utf8'), i = src.indexOf('String ' + name + ' = '), j = src.indexOf(';\n', i);
  return [...src.slice(i, j).split('=').slice(1).join('=').matchAll(/"((?:[^"\\]|\\.)*)"/g)].map(m => m[1]).join('').replace(/\\(.)/g, '$1');
}
const WEB = javaConst('WEBPREFS_JS');
const html = `<!doctype html><html><body><main>
<div><label for="cf">Fondu enchaîné</label><input id="cf" type="checkbox" checked></div>
<div><span>Fondu enchaîné</span><input id="xr" type="range" min="0" max="12" value="5" aria-label="Fondu enchaîné"></div>
<div><label for="vl">Niveau du volume</label><select id="vl"><option value="quiet">Silencieux</option><option value="normal" selected>Normal</option><option value="loud">Fort</option></select></div>
<div><label for="nz">Normalisation du volume</label><input id="nz" type="checkbox"></div></main>
<script>window.__ev=[];document.getElementById('xr').addEventListener('change',function(e){__ev.push('xr:'+e.target.value)});</script></body></html>`;
(async () => {
  const b = await chromium.launch(); let failed = 0;
  const check = (ok, l) => { if (!ok) failed++; console.log(`${ok ? 'PASS' : 'FAIL'} ${l}`); };
  const pg = await b.newPage();
  await pg.route('https://open.spotify.com/**', r => r.fulfill({ status: 200, contentType: 'text/html', body: html }));
  await pg.goto('https://open.spotify.com/preferences'); // the reader only reports ready on a /preferences path
  const call = (op, key, val) => pg.evaluate(`(${WEB})(${JSON.stringify(op)},${JSON.stringify(key)},${JSON.stringify(val)})`).then(JSON.parse);
  const r = await call('read', '', '');
  check(r.ready, 'page read as ready');
  check(r.v.xfade && r.v.xfade.t === 'range' && r.v.xfade.cur === 5 && r.v.xfade.max === 12, `crossfade length read as a range 5 s of 0..12 (${JSON.stringify(r.v.xfade)})`);
  check(r.v.crossfade && r.v.crossfade.t === 'switch' && r.v.crossfade.on === true, 'the crossfade switch is still read as a switch');
  check(r.v.volume && r.v.volume.t === 'select' && r.v.volume.cur === 'normal' && r.v.volume.o.length === 3, 'volume level read as a select (Normal of 3)');
  check(r.v.normalize && r.v.normalize.t === 'switch', 'normalisation is not mistaken for the volume level');
  const s1 = await call('set', 'xfade', '8'); const ev = await pg.evaluate('__ev');
  check(s1.ok === 1 && (await pg.evaluate("document.getElementById('xr').value")) === '8' && ev.includes('xr:8'), 'set crossfade to 8 s: value changed and the page got its change event');
  const s2 = await call('set', 'volume', 'loud');
  check(s2.ok === 1 && (await pg.evaluate("document.getElementById('vl').value")) === 'loud', 'set volume level to loud');
  await pg.setContent('<main><div><label for="a">Contenu explicite</label><input id="a" type="checkbox"></div></main>');
  const r2 = await call('read', '', '');
  check(!r2.v.xfade && !r2.v.volume, 'a page without these controls reports them absent (no row shown)');
  await b.close(); console.log(failed ? failed + ' FAILED' : 'all ok (MOCK page, not Spotify)'); process.exit(failed ? 1 : 0);
})();
