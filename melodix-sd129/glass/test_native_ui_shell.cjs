// Tests of native_ui_shell.js on local pages served under a spotify.com host (page.route). No account,
// no session: the "logged in" page only contains structural test elements, and is labelled as such.
// Run: node melodix-sd129/glass/test_native_ui_shell.cjs   (pre-installed Playwright Chromium)
const { chromium } = require('playwright');
const fs = require('fs'), path = require('path'), assert = require('assert/strict');
const shell = fs.readFileSync(path.join(__dirname, 'native_ui_shell.js'), 'utf8');
const BASE = 'https://open.spotify.com/test';
const LOGGED_OUT = '<!doctype html><title>login</title><body><input type="password"></body>';
const LOGGED_IN = `<!doctype html><title>test</title><body>
  <div data-testid="user-widget-link" id="u"></div>
  <button data-testid="home-button" id="home"></button>
  <button data-testid="search-icon" id="search"></button>
  <a href="/collection" id="lib"></a>
  <button data-testid="control-button-playpause" id="pp"></button>
  <div data-testid="now-playing-bar" id="bar"><div>Titre de test</div><div>Artiste de test</div></div>
  <script>window.clicks = {home:0,search:0,lib:0,bar:0,pp:0};
    home.onclick=()=>clicks.home++; search.onclick=()=>clicks.search++; lib.onclick=e=>{e.preventDefault();clicks.lib++};
    pp.onclick=()=>clicks.pp++; bar.onclick=()=>clicks.bar++;</script></body>`;
(async () => {
  const browser = await chromium.launch({ executablePath: '/opt/pw-browsers/chromium', args: ['--no-sandbox'] });
  async function open(html) {
    const page = await browser.newPage({ viewport: { width: 400, height: 800 } });
    await page.route(BASE, r => r.fulfill({ contentType: 'text/html', body: html }));
    await page.goto(BASE);
    await page.evaluate(shell);                     // what i51 does with the asset, after playlist_sort.js
    await page.waitForTimeout(150);
    return page;
  }
  try {
    const out = await open(LOGGED_OUT);
    assert.equal(await out.evaluate(() => !!document.getElementById('mel-dock')), false, 'no dock when logged out');
    assert.equal(await out.evaluate(() => !!document.getElementById('mel-mini')), false, 'no mini-player when logged out');
    console.log('ok   logged-out page: nothing is added');

    const page = await open(LOGGED_IN);
    assert.equal(await page.evaluate(() => document.querySelectorAll('#mel-dock button').length), 3, 'three nav buttons');
    assert.equal(await page.evaluate(() => document.getElementById('mel-mini').textContent), 'Titre de test · Artiste de test');
    console.log('ok   logged-in test page: dock with 3 buttons, mini-player shows title and artist');

    await page.click('#mel-dock button:nth-child(1)');
    await page.click('#mel-dock button:nth-child(2)');
    await page.click('#mel-dock button:nth-child(3)');
    await page.click('#mel-mini');
    const c = await page.evaluate(() => window.clicks);
    assert.deepEqual([c.home, c.search, c.lib, c.bar], [1, 1, 1, 1], 'taps forward to SpotiDuck navigation');
    assert.equal(c.pp, 0, 'no play/pause click');
    assert.equal(await page.evaluate(() => 'playing' in window), false, 'window.playing is never written');
    console.log('ok   taps forward once to navigation and mini-player; play/pause never clicked; no window.playing');

    await page.evaluate(() => document.getElementById('u').remove());
    await page.waitForTimeout(1300);
    assert.equal(await page.evaluate(() => !!document.getElementById('mel-dock')), false, 'dock removed when logged out');
    console.log('ok   dock disappears when the user widget disappears');
    console.log('ALL NATIVE SHELL TESTS PASS');
  } finally { await browser.close(); }
})().catch(e => { console.error('FAIL ' + e.message); process.exit(1); });
