// Glass Search page: Spotify's categories read from the page (names, links, colours), the Glass field runs
// Spotify's own search route, and the overlay steps aside on the results page. Local page under
// open.spotify.com, test data only. Run: node melodix-sd129/glass/test_search.cjs
const { chromium } = require('playwright');
const fs = require('fs'), path = require('path'), assert = require('assert/strict');
const dir = __dirname;
const shell = ['components.js', 'native_ui_shell.js'].map((f) => fs.readFileSync(path.join(dir, f), 'utf8')).join('\n');
const css = fs.readFileSync(path.join(dir, 'glass_block.css'), 'utf8');
const cat = (id, name, c) => `<div style="background-color:${c}"><a href="/genre/${id}" onclick="event.preventDefault();window.hit='${id}'">${name}</a></div>`;
// Third card: the colour sits on an element inside the link (another Spotify card shape).
const html = `<!doctype html><meta charset="utf-8"><body><input id="sp" autofocus><main>
  ${cat('music', 'Musique', 'rgb(220, 20, 140)')}${cat('podcasts', 'Podcasts', 'rgb(0, 100, 80)')}
  <div><a href="/genre/live" onclick="event.preventDefault()"><div style="background-color: rgb(132, 0, 231)"><span>Événements</span></div></a></div>
  </main></body>`;
const resultsHtml = `<!doctype html><meta charset="utf-8"><body><main>
  <section><h2>Titres</h2>
    <div data-testid="tracklist-row"><img src="data:,"><a href="/track/T1" onclick="event.preventDefault();window.nav='T1'">Around the World</a>
      <a href="/artist/A1">Daft Punk</a><button data-testid="play-button" aria-label="Play" onclick="window.played='T1'"></button></div>
    <div data-testid="tracklist-row"><a href="/track/T2" onclick="event.preventDefault();window.nav='T2'">One More Time</a><a href="/artist/A1">Daft Punk</a></div>
  </section>
  <section><h2>Artistes</h2><div data-encore-id="card"><img src="data:,"><a href="/artist/A1" onclick="event.preventDefault();window.nav='A1'">Daft Punk</a></div></section>
  </main></body>`;
(async () => {
  const browser = await chromium.launch({ executablePath: '/opt/pw-browsers/chromium', args: ['--no-sandbox'] });
  try {
    const page = await browser.newPage({ viewport: { width: 412, height: 915 } });
    await page.route('https://open.spotify.com/**', r => r.fulfill({ contentType: 'text/html', body: html }));
    await page.goto('https://open.spotify.com/search');
    await page.addStyleTag({ content: css });
    await page.evaluate(shell);
    await page.waitForTimeout(400);
    const s = await page.evaluate(() => ({
      shown: document.getElementById('mel-search').getBoundingClientRect().height > 0,
      home: document.getElementById('mel-home').getBoundingClientRect().height,
      cats: [...document.querySelectorAll('.mel-search__cat')].map(b => [b.textContent, getComputedStyle(b).backgroundColor]),
      focused: document.activeElement && document.activeElement.id,
      formLeft: Math.round(document.querySelector('#mel-search .mel-search__form').getBoundingClientRect().left),
      active: document.querySelector('#mel-dock [aria-current=page]').dataset.nav }));
    assert.equal(s.shown, true); assert.equal(s.home, 0);
    assert.deepEqual(s.cats, [['Musique', 'rgb(220, 20, 140)'], ['Podcasts', 'rgb(0, 100, 80)'], ['Événements', 'rgb(132, 0, 231)']]);
    assert.notEqual(s.focused, 'sp', 'Spotify field under the overlay is released');
    assert.equal(s.active, 'search');
    assert.equal(s.formLeft, 16, 'field aligned on the 16px gutter');
    await page.screenshot({ path: path.join(dir, 'search-glass.png') });
    console.log('ok   /search: Glass page with the page categories in their colours, Rechercher tab active, hidden field released');

    await page.click('.mel-search__cat');
    assert.equal(await page.evaluate(() => window.hit), 'music');
    console.log('ok   a category tap follows the Spotify link');

    await page.fill('.mel-search__input', 'daft punk');
    await page.press('.mel-search__input', 'Enter');
    await page.waitForFunction(() => location.pathname === '/search/daft%20punk', null, { timeout: 1000 });
    await page.waitForFunction(() => document.getElementById('mel-search').hidden, null, { timeout: 1000 });
    console.log('ok   the Glass field runs Spotify search (/search/daft%20punk) and the overlay steps aside for the results');

    const res = await browser.newPage({ viewport: { width: 412, height: 915 } });
    await res.route('https://open.spotify.com/**', r => r.fulfill({ contentType: 'text/html', body: resultsHtml }));
    await res.goto('https://open.spotify.com/search/daft%20punk');
    await res.addStyleTag({ content: css });
    await res.evaluate(shell);
    await res.waitForTimeout(400);
    const rr = await res.evaluate(() => ({
      shown: document.getElementById('mel-results').getBoundingClientRect().height > 0,
      query: document.querySelector('#mel-results .mel-search__input').value,
      rows: [...document.querySelectorAll('#mel-results .mel-row')].map(r => r.textContent),
      cards: [...document.querySelectorAll('#mel-results .mel-card')].map(c => c.textContent),
      sections: [...document.querySelectorAll('#mel-results .mel-section h2')].map(h => h.textContent),
      formLeft: Math.round(document.querySelector('#mel-results .mel-search__form').getBoundingClientRect().left) }));
    assert.equal(rr.shown, true); assert.equal(rr.query, 'daft punk');
    assert.deepEqual(rr.sections, ['Titres', 'Artistes']);
    assert.ok(rr.rows[0].includes('Around the World') && rr.rows[0].includes('Daft Punk'));
    assert.equal(rr.cards.length, 1);
    await res.screenshot({ path: path.join(dir, 'search-results-glass.png') });
    await res.click('#mel-results .mel-row >> nth=0');
    await res.click('#mel-results .mel-row >> nth=1');
    assert.deepEqual(await res.evaluate(() => [window.played, window.nav]), ['T1', 'T2'], 'row taps use Spotify play button, else its track link');
    console.log('ok   /search/<q>: Glass results from Spotify rows and sections; taps use Spotify play button or link');

    const none = await browser.newPage({ viewport: { width: 412, height: 915 } });
    await none.route('https://open.spotify.com/**', r => r.fulfill({ contentType: 'text/html', body: '<!doctype html><meta charset="utf-8"><body><main><h1 id="err">No results found for "zzqx"</h1></main></body>' }));
    await none.goto('https://open.spotify.com/search/zzqx');
    await none.addStyleTag({ content: css });
    await none.evaluate(shell);
    await none.waitForTimeout(300);
    assert.equal(await none.evaluate(() => document.getElementById('mel-results').getBoundingClientRect().height), 0);
    assert.equal(await none.evaluate(() => { const r = document.getElementById('err').getBoundingClientRect(); return document.elementFromPoint(r.x + 5, r.y + 5).id; }), 'err');
    console.log('ok   nothing readable (no result / error): overlay steps aside, Spotify message visible');

    const empty = await browser.newPage();
    await empty.route('https://open.spotify.com/**', r => r.fulfill({ contentType: 'text/html', body: '<!doctype html><meta charset="utf-8"><body><main></main></body>' }));
    await empty.goto('https://open.spotify.com/search');
    await empty.evaluate(shell);
    await empty.waitForTimeout(200);
    assert.match(await empty.evaluate(() => document.getElementById('mel-search').textContent), /pas encore chargées/);
    console.log('ok   no categories on the page: empty state, nothing invented');
    console.log('ALL SEARCH TESTS PASS (test data only, not Spotify)');
  } finally { await browser.close(); }
})().catch(e => { console.error('FAIL ' + e.message); process.exit(1); });
