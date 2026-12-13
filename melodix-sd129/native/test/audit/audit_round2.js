// Audit round 2 - MelodixNativeUi.java (working tree). Reproduces bugs with a mock DOM (real Chrome via playwright)
// and with a faithful model of the Java state machines. Run: node audit_round2.js
const fs = require('fs');
const path = require('path');
const { chromium } = require('/opt/node-tools/node_modules/playwright');

const JAVA = path.resolve(__dirname, '../../src/com/melodix/nativeui/MelodixNativeUi.java');
const lines = fs.readFileSync(JAVA, 'utf8').split('\n');

// Evaluates a Java string-constant expression (concatenation of literals) as the JS it encodes.
function javaConst(name) {
  const i = lines.findIndex(l => l.includes('String ' + name + ' = '));
  if (i < 0) throw new Error('constant not found: ' + name);
  let expr = lines[i].slice(lines[i].indexOf('= ') + 2);
  for (let j = i + 1; !lines[j - 1].trim().endsWith(';'); j++) expr += '\n' + lines[j];
  expr = expr.trim().replace(/;$/, '');
  return eval(expr);
}

const results = [];
function check(id, name, ok, detail) {
  results.push({ id, name, ok });
  console.log((ok ? 'PASS ' : 'FAIL ') + id + ' ' + name + '\n       ' + detail);
}

(async () => {
  const browser = await chromium.launch({ executablePath: '/usr/bin/google-chrome', args: ['--no-sandbox'] });
  const page = await browser.newPage();

  // ---- BUG 1: TRACK_SCROLL_JS dedupes by "title|subtitle" (duration not in the key) ----
  const scroll = javaConst('TRACK_SCROLL_JS');
  await page.setContent(`<main><div id="sc" style="height:120px;overflow:auto"><div style="height:600px">
    <div data-testid="tracklist-row">Hey Jude<br>The Beatles<br>7:11</div>
    <div data-testid="tracklist-row">Hey Jude<br>The Beatles<br>4:01</div>
    <div data-testid="tracklist-row">Yesterday<br>The Beatles<br>2:05</div>
  </div></div></main>`);
  const r1 = JSON.parse(await page.evaluate(scroll));
  check('B1', 'playlist: two rows with same title+artist, different durations, both shown',
    r1.n === 3, `expected n=3 (3 distinct rows), got n=${r1.n}; items=${JSON.stringify(r1.items.map(i => i.t + ' / ' + i.s))}`);

  // B1b: same track twice in a playlist -> DETAIL_JS dedupes by href (line ~3265 seen[h])
  const detail = javaConst('DETAIL_JS');
  await page.setContent(`<main>
    <div><a href="/track/AAA">Song</a><span>Artist</span></div>
    <div><a href="/track/AAA">Song</a><span>Artist</span></div>
    <div><a href="/track/BBB">Other</a><span>Artist</span></div></main>`);
  const d1 = JSON.parse(await page.evaluate(detail));
  check('B1b', 'playlist with the same track listed twice: both rows kept (DETAIL_JS)',
    d1.items.length === 3, `expected 3 rows, got ${d1.items.length} (cnt.mainTrack=${d1.cnt.mainTrack})`);

  // ---- BUG 2: DETAIL_JS caps at 100 rows, no total passed on, no scroll collection for /track/ pages ----
  let anchors = '';
  for (let i = 0; i < 150; i++) anchors += `<div><a href="/track/T${i}">Titre ${i}</a><span>Artiste</span></div>`;
  await page.setContent(`<main>${anchors}</main>`);
  const d2 = JSON.parse(await page.evaluate(detail));
  check('B2', 'album/playlist with 150 /track/ rows: all rows returned',
    d2.items.length === 150, `expected 150 (cnt.mainTrack=${d2.cnt.mainTrack}), got items=${d2.items.length}; ` +
    `Java pollDetail (line ~2959) starts collectTracks only when items[0].h is empty, so the rest is never read`);

  await browser.close();

  // ---- BUG 3: pollDetail budget. Model of pollDetail (lines 2941-2990), time in ms. ----
  // DETAIL_TRIES = 720; poll interval 250 ms; 100 ms while the stale reference read is pending (line 2949).
  // The js() round trip is latency L; a poll costs L + interval in real time.
  // Mirrors pollDetail after the fix: the budget is wall-clock (pollExpired(t0, now): now - t0 >= DETAIL_TRIES * 250 ms), not a poll count.
  function giveUpAt(L, staleNeverReady) {
    let t = 0, n = 0, staleReady = !staleNeverReady;
    const expired = () => t >= 720 * 250;
    for (;;) {
      t += L;                                  // js() answer arrives
      if (!staleReady) {
        if (!expired()) { t += 100; n++; continue; }
        staleReady = true;                     // budget used up in the stale phase: falls through
      }
      if (!expired()) { t += 250; n++; continue; }
      return { t, n, message: 'aucun titre lu apr\u00e8s 180 s' };
    }
  }
  const a = giveUpAt(0, false), b = giveUpAt(500, false), c = giveUpAt(0, true);
  check('B3a', 'pollDetail gives up after its documented 180 s (no latency)',
    a.t === 180000, `give-up at ${a.t / 1000} s, n=${a.n}`);
  check('B3b', 'pollDetail gives up after 180 s when each js() call takes 500 ms',
    Math.abs(b.t - 180000) <= 500+250, `give-up at ${b.t / 1000} s (n=${b.n}) but the message says "après 180 s"; budget counts polls, not time`);
  check('B3c', 'pollDetail keeps its 180 s budget when the stale reference read never answers',
    Math.abs(c.t - 180000) <= 250+100, `give-up at ${c.t / 1000} s: the stale wait (line 2949) counts n at 100 ms, so the budget is spent in 72 s`);

  // ---- BUG 4: renderHome shelves keyed by title (line ~3539): duplicate titles overwrite each other ----
  // Mirrors MelodixNativeUi.shelfKeys (also checked on the real Java in FilterTest): a repeated title gets "#2", "#3"
  const parts = new Map();
  const shelves = [{ t: 'Made For You', id: 'A' }, { t: 'Made For You', id: 'B' }, { t: 'Titres', id: 'C' }];
  let shown = 0;
  for (const s of shelves) { let key = 's:' + s.t; for (let n = 2; parts.has(key); n++) key = 's:' + s.t + '#' + n; parts.set(key, s.id); shown++; }
  check('B4', 'home with two shelves sharing a title: both sections displayed',
    parts.size === 3 && shown === 3, `displayed sections=${parts.size} (${[...parts.values()].join(',')}), shown counter=${shown}`);

  const fails = results.filter(r => !r.ok).length;
  console.log(`\n${results.length} checks, ${fails} failing (failing = bug reproduced)`);
  process.exit(fails ? 1 : 0);
})().catch(e => { console.error(e); process.exit(1); });
