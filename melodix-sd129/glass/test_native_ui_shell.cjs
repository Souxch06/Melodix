// Tests of native_ui_shell.js on local pages served under a spotify.com host (page.route). No account,
// no session: the "logged in" page only contains structural test elements, and is labelled as such.
// Run: node melodix-sd129/glass/test_native_ui_shell.cjs   (pre-installed Playwright Chromium)
const { chromium } = require('playwright');
const fs = require('fs'), path = require('path'), assert = require('assert/strict');
const shell = ['components.js', 'native_ui_shell.js'].map((f) => fs.readFileSync(path.join(__dirname, f), 'utf8')).join('\n');
const BASE = 'https://open.spotify.com/test';
const LOGGED_OUT = '<!doctype html><title>login</title><body><input type="password"></body>';
const LOGGED_IN = `<!doctype html><title>test</title><body>
  <div data-testid="user-widget-link" id="u"></div>
  <a href="/" id="home"></a>
  <button data-testid="search-icon" id="icon"></button>
  <a href="/search" id="search"></a>
  <a href="/collection" id="lib"></a>
  <button data-testid="control-button-playpause" id="pp"></button>
  <div data-testid="now-playing-bar" id="bar"><div data-testid="now-playing-widget"><div>Titre de test</div><div>Artiste de test</div></div></div>
  <script>window.track = 'Titre de test'; window.artist = 'Artiste de test'; window.clicks = {home:0,search:0,lib:0,bar:0,pp:0};
    home.onclick=e=>{e.preventDefault();clicks.home++}; search.onclick=e=>{e.preventDefault();clicks.search++}; icon.onclick=()=>clicks.icon=(clicks.icon||0)+1; lib.onclick=e=>{e.preventDefault();clicks.lib++};
    pp.onclick=()=>clicks.pp++; bar.onclick=()=>clicks.bar++;</script></body>`;
const HOME = `<!doctype html><meta charset="utf-8"><body><button data-testid="login-button" onclick="window.login=1">Log in</button><input id="q" autofocus><main>
  <section><h2>Écoutés récemment</h2>
    <div data-encore-id="card"><img src="data:,"><a id="a1" href="/album/A1" onclick="event.preventDefault();window.hits='a1'">Album un</a><div>Artiste</div></div>
    <div data-encore-id="card"><a href="/playlist/P2" onclick="event.preventDefault()">Mix</a></div></section>
  <section><h2>Sans liens</h2></section></main>
  <script>window.mediaLib={playlists:[{id:'spotify:playlist:P1',name:'Ma playlist'},{id:'bad',name:'x'}],albums:[],artists:[],podcasts:[]}</script></body>`;
(async () => {
  const browser = await chromium.launch({ executablePath: '/opt/pw-browsers/chromium', args: ['--no-sandbox'] });
  async function open(html, url = BASE) {
    const page = await browser.newPage({ viewport: { width: 400, height: 800 } });
    await page.route(url, r => r.fulfill({ contentType: 'text/html', body: html }));
    await page.goto(url);
    await page.evaluate(shell);                     // what i51 does with the asset, after playlist_sort.js
    await page.waitForTimeout(150);
    return page;
  }
  try {
    const out = await open(LOGGED_OUT, 'https://accounts.spotify.com/login');
    assert.equal(await out.evaluate(() => !!document.getElementById('mel-dock') || !!window.__melShell), false, 'nothing on the login host');
    console.log('ok   accounts.spotify.com login page: nothing is added');

    const page = await open(LOGGED_IN);
    assert.equal(await page.evaluate(() => document.querySelectorAll('#mel-dock button').length), 3, 'three nav buttons');
    assert.deepEqual(await page.evaluate(() => [document.querySelector('#mel-mini .mel-mini__title').textContent, document.querySelector('#mel-mini .mel-mini__artist').textContent]), ['Titre de test', 'Artiste de test']);
    console.log('ok   logged-in test page: dock with 3 buttons, mini-player shows title and artist');

    await page.click('#mel-dock button:nth-child(1)');
    await page.click('#mel-dock button:nth-child(2)');
    await page.click('#mel-dock button:nth-child(3)');
    await page.click('#mel-mini .mel-mini__open');
    const c = await page.evaluate(() => window.clicks);
    assert.deepEqual([c.home, c.search, c.lib, c.bar], [1, 1, 1, 1], 'taps forward to SpotiDuck navigation');
    assert.equal(c.pp, 0, 'no play/pause click');
    assert.equal(c.icon || 0, 0, 'the inline search icon is never used for navigation');
    assert.equal(await page.evaluate(() => 'playing' in window), false, 'window.playing is never written');
    console.log('ok   taps forward once to navigation and mini-player; play/pause never clicked; no window.playing');

    const home = await open(HOME, 'https://open.spotify.com/');
    const h = await home.evaluate(() => ({
      visible: !document.getElementById('mel-home').hidden,
      sections: [...document.querySelectorAll('#mel-home .mel-section h2')].map(e => e.textContent),
      cards: document.querySelectorAll('#mel-home .mel-card').length,
      rows: document.querySelectorAll('#mel-home .mel-row').length,
      tiles: [...document.querySelectorAll('#mel-home .mel-quick__tile')].map(e => e.textContent),
      overline: !!document.querySelector('#mel-home .mel-overline'),
      logo: !!document.querySelector('#mel-home .mel-logo'),
      login: !!document.querySelector('#mel-home .mel-login') }));
    assert.equal(h.visible, true, 'Home visible on /');
    assert.deepEqual(h.sections, ['Écoutés récemment'], 'section from the page');
    assert.deepEqual(h.tiles, ['Ma playlist'], 'mediaLib playlist as a quick tile (no Liked Songs tile when logged out)');
    assert.ok(h.overline && h.logo, 'overline and Melodix logo');
    assert.equal(h.cards, 2, 'two page cards');
    assert.equal(h.rows, 0, 'no list rows (the invalid id is skipped, the valid one is a tile)');
    assert.equal(h.login, true, 'login shortcut forwards to the page button');
    assert.notEqual(await home.evaluate(() => document.activeElement && document.activeElement.id), 'q', 'hidden Spotify field is not left focused under the Home');
    await home.click('#mel-home .mel-card');
    assert.equal(await home.evaluate(() => window.hits), 'a1', 'card tap clicks the Spotify link');
    await home.click('#mel-home .mel-quick__tile');
    assert.equal(await home.evaluate(() => location.pathname), '/playlist/P1', 'tile tap navigates to the playlist');
    await home.waitForFunction(() => document.getElementById('mel-home').hidden, null, { timeout: 2000 });
    console.log('ok   Home on /: page shelf and mediaLib playlists rendered, taps forward, hidden on other paths');
    const empty = await open('<!doctype html><body><main></main></body>', 'https://open.spotify.com/');
    assert.match(await empty.evaluate(() => document.getElementById('mel-home').textContent), /pas encore chargé/);
    console.log('ok   empty Home shows the empty state, no invented content');
    console.log('ALL NATIVE SHELL TESTS PASS');
  } finally { await browser.close(); }
})().catch(e => { console.error('FAIL ' + e.message); process.exit(1); });
