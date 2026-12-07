// Glass Search page: Spotify's categories read from the page (names, links, colours), the Glass field runs
// Spotify's own search route, and the overlay steps aside on the results page. Local page under
// open.spotify.com, test data only. Run: node melodix-sd129/glass/test_search.cjs
const { chromium } = require('playwright');
const fs = require('fs'), path = require('path'), assert = require('assert/strict');
const dir = __dirname;
const shell = ['components.js', 'native_ui_shell.js'].map((f) => fs.readFileSync(path.join(dir, f), 'utf8')).join('\n');
const css = fs.readFileSync(path.join(dir, 'glass_block.css'), 'utf8');
const cat = (id, name, c) => `<div style="background-color:${c}"><a href="/genre/${id}" onclick="event.preventDefault();window.hit='${id}'">${name}</a></div>`;
const html = `<!doctype html><meta charset="utf-8"><body><input id="sp" autofocus><main>
  ${cat('music', 'Musique', 'rgb(220, 20, 140)')}${cat('podcasts', 'Podcasts', 'rgb(0, 100, 80)')}${cat('live', 'Événements', 'rgb(132, 0, 231)')}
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
      active: document.querySelector('#mel-dock [aria-current=page]').dataset.nav }));
    assert.equal(s.shown, true); assert.equal(s.home, 0);
    assert.deepEqual(s.cats, [['Musique', 'rgb(220, 20, 140)'], ['Podcasts', 'rgb(0, 100, 80)'], ['Événements', 'rgb(132, 0, 231)']]);
    assert.notEqual(s.focused, 'sp', 'Spotify field under the overlay is released');
    assert.equal(s.active, 'search');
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
