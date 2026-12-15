// The scroll reader of playlists returns null (a retry, nothing reset) while the hidden page is not the page being read.
// MOCK: a bare window/location, no DOM; it checks only the guard at the top of TRACK_SCROLL_JS.
const fs = require('fs'), path = require('path');
const src = fs.readFileSync(path.join(__dirname, '../../src/com/melodix/nativeui/MelodixNativeUi.java'), 'utf8');
const lines = src.split('\n');
function javaConst(name) {
  const i = lines.findIndex(l => l.includes('String ' + name + ' = '));
  if (i < 0) throw new Error('constant not found: ' + name);
  let expr = lines[i].slice(lines[i].indexOf('= ') + 2);
  for (let j = i + 1; !lines[j - 1].trim().endsWith(';'); j++) expr += '\n' + lines[j];
  return eval(expr.trim().replace(/;$/, ''));
}
const JS = javaConst('TRACK_SCROLL_JS');
let fails = 0;
function check(ok, what) { console.log((ok ? 'PASS ' : 'FAIL ') + what); if (!ok) fails++; }
check(JS.split("''/*P*/").length === 2, 'the reader holds exactly one path placeholder');
function run(expected, at) {
  const code = JS.replace("''/*P*/", JSON.stringify(expected));
  global.window = { __mlStarted: 1, __mlOrder: ['kept'] }; global.location = { pathname: at };
  try { return { v: eval(code), order: global.window.__mlOrder }; } catch (e) { return { err: String(e), order: global.window.__mlOrder }; }
}
const away = run('/playlist/abc', '/track/xyz');
check(away.v === null && away.order[0] === 'kept', 'on another page: null, gathered rows untouched');
const intl = run('/playlist/abc', '/intl-fr/track/xyz');
check(intl.v === null, 'locale prefix ignored, still another page: null');
const here = run('/playlist/abc', '/intl-fr/playlist/abc');
check(run('/playlist/abc', '/playlist/abc/').v !== null, 'a trailing slash is still the same page'); check(here.v !== null, 'on the expected page (with a locale prefix): the reader runs (here it fails later for want of a DOM: ' + (here.err || 'ran') + ')');
console.log(fails ? fails + ' FAIL' : 'all PASS (MOCK, guard only)');
process.exit(fails ? 1 : 0);
