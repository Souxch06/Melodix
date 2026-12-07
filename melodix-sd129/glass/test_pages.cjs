// Library and playlist/album pages. Local pages under open.spotify.com, test data only (not Spotify).
// Run: node melodix-sd129/glass/test_pages.cjs
const { chromium } = require('playwright');
const fs = require('fs'), path = require('path'), assert = require('assert/strict');
const dir = __dirname;
const shell = ['components.js', 'native_ui_shell.js'].map((f) => fs.readFileSync(path.join(dir, f), 'utf8')).join('\n');
const css = fs.readFileSync(path.join(dir, 'glass_block.css'), 'utf8');
const loggedOut = '<!doctype html><meta charset="utf-8"><body><button data-testid="login-button" onclick="window.login=1">Log in</button><main></main></body>';
const loggedIn = `<!doctype html><meta charset="utf-8"><body><div data-testid="user-widget-link" aria-label="Test"></div>
  <a href="/collection" id="col" onclick="event.preventDefault();window.col=1"></a><main></main>
  <script>window.mediaLib={playlists:[{id:'spotify:playlist:P1',name:'Playlist test'}],albums:[{id:'spotify:album:A1',name:'Album test',artists:['Artiste test']}],artists:[],podcasts:[]}</script></body>`;
const playlist = `<!doctype html><meta charset="utf-8"><body><main><section><div data-testid="entity-image"><img src="data:,"></div><h1>Playlist test</h1>
  <div data-testid="action-bar-row"><button data-testid="play-button" aria-label="Play" onclick="window.act='play'"></button>
    <button aria-label="Enable shuffle for Playlist test" onclick="window.act='shuffle'"></button></div>
  <div data-testid="tracklist-row"><a href="/track/T1">Titre un</a><a href="/artist/X">Artiste test</a><button data-testid="play-button" aria-label="Play Titre un" onclick="window.row='T1'"></button></div>
  <div data-testid="tracklist-row"><a href="/track/T2">Titre deux</a><a href="/artist/X">Artiste test</a></div></section></main></body>`;
(async () => {
  const browser = await chromium.launch({ executablePath: '/opt/pw-browsers/chromium', args: ['--no-sandbox'] });
  async function open(html, url) {
    const page = await browser.newPage({ viewport: { width: 412, height: 915 } });
    await page.route('https://open.spotify.com/**', r => r.fulfill({ contentType: 'text/html', body: html }));
    await page.goto(url);
    await page.addStyleTag({ content: css });
    await page.evaluate(shell);
    await page.waitForTimeout(200);
    return page;
  }
  const shown = (p, id) => p.evaluate((i) => document.getElementById(i).getBoundingClientRect().height > 0, id);
  try {
    const a = await open(loggedOut, 'https://open.spotify.com/');
    await a.click('#mel-dock [data-nav=library]');
    await a.waitForTimeout(150);
    assert.equal(await shown(a, 'mel-library'), true);
    assert.equal(await shown(a, 'mel-home'), false);
    assert.equal(await a.evaluate(() => location.pathname), '/', 'logged out: no /collection navigation (Spotify would redirect)');
    assert.match(await a.evaluate(() => document.getElementById('mel-library').textContent), /Connectez-vous à Spotify/);
    assert.deepEqual(await a.evaluate(() => [...document.querySelectorAll('.mel-chip')].map(c => c.textContent)), ['Playlists', 'Albums', 'Artistes', 'Podcasts']);
    await a.screenshot({ path: path.join(dir, 'library-glass.png') });
    await a.click('#mel-dock [data-nav=home]');
    await a.waitForTimeout(150);
    assert.equal(await shown(a, 'mel-library'), false); assert.equal(await shown(a, 'mel-home'), true);
    console.log('ok   Library logged out: Glass page, chips, honest sign-in message; Accueil goes back to the Home');

    const b = await open(loggedIn, 'https://open.spotify.com/');
    await b.click('#mel-dock [data-nav=library]');
    await b.waitForTimeout(150);
    assert.equal(await b.evaluate(() => window.col), 1, 'logged in: Spotify library link followed');
    assert.deepEqual(await b.evaluate(() => [...document.querySelectorAll('#mel-library .mel-row__title')].map(e => e.textContent)), ['Playlist test']);
    await b.click('.mel-chip >> nth=1');
    await b.waitForTimeout(150);
    assert.deepEqual(await b.evaluate(() => [...document.querySelectorAll('#mel-library .mel-row__title')].map(e => e.textContent)), ['Album test']);
    console.log('ok   Library logged in: SpotiDuck mediaLib by category, chips switch Playlists → Albums');

    const c = await open(playlist, 'https://open.spotify.com/playlist/P1');
    assert.equal(await shown(c, 'mel-detail'), true);
    const d = await c.evaluate(() => ({ title: document.querySelector('.mel-detail__title').textContent,
      meta: document.querySelector('.mel-detail__meta').textContent,
      rows: [...document.querySelectorAll('#mel-detail .mel-row__title')].map(e => e.textContent),
      nums: [...document.querySelectorAll('#mel-detail .mel-row__meta')].map(e => e.textContent) }));
    assert.deepEqual(d, { title: 'Playlist test', meta: '2 titres', rows: ['Titre un', 'Titre deux'], nums: ['1', '2'] });
    await c.screenshot({ path: path.join(dir, 'playlist-glass.png') });
    await c.click('.mel-detail__btn--play'); assert.equal(await c.evaluate(() => window.act), 'play');
    await c.click('.mel-detail__btn >> nth=0'); assert.equal(await c.evaluate(() => window.act), 'shuffle');
    await c.click('#mel-detail .mel-row >> nth=0'); assert.equal(await c.evaluate(() => window.row), 'T1');
    console.log('ok   Playlist page: Spotify title, rows numbered, play / shuffle / row use Spotify own buttons');

    const e = await open('<!doctype html><meta charset="utf-8"><body><main><h1 id="err">Couldn’t load</h1></main></body>', 'https://open.spotify.com/album/X');
    assert.equal(await shown(e, 'mel-detail'), false);
    console.log('ok   no readable tracks (error / loading): the page steps aside, Spotify message visible');
    const st = await open(`<!doctype html><meta charset="utf-8"><body><button data-testid="login-button" onclick="window.login=1">Log in</button><main></main>
      <button data-testid="control-button-shuffle" aria-checked="true" onclick="calls.push('shuffle')"></button>
      <button data-testid="control-button-repeat" aria-checked="false" onclick="calls.push('repeat')"></button>
      <script>window.calls=[];window.SF_CONFIG={autoPlayMode:'permanent',isCanvasDisabled:false};
        window.AndBridge={setCanvasDisabled:function(v){calls.push('canvas:'+v)}};</script></body>`, 'https://open.spotify.com/');
    assert.equal(await st.evaluate(() => window.__melShell.openSettings()), true);
    await st.waitForTimeout(200);
    const so = await st.evaluate(() => ({ shown: document.getElementById('mel-settings').getBoundingClientRect().height > 0, hash: location.hash,
      dock: document.querySelector('#mel-dock [aria-current=page]').dataset.nav,
      kicker: document.querySelector('.mel-settings__kicker').textContent,
      sections: [...document.querySelectorAll('.mel-settings__section')].map(e => e.textContent),
      rows: [...document.querySelectorAll('.mel-settings__row')].map(r => [r.querySelector('.mel-settings__icon').textContent, r.querySelector('.mel-settings__title').textContent, r.querySelector('.mel-settings__value').textContent, r.querySelector('.mel-settings__value').dataset.state]) }));
    assert.equal(so.shown, true); assert.equal(so.hash, '#mel-settings'); assert.equal(so.dock, 'home', 'Accueil stays active in Paramètres');
    assert.equal(so.kicker, 'MELODIX  •  PARAMÈTRES');
    assert.deepEqual(so.sections, ['COMPTE ET CONNEXION', 'PRÉFÉRENCES DE LECTURE', 'APPARENCE ET THÈME', 'NOTIFICATIONS', 'SPOTIFY'], 'the five sections of buildSpotifySettingsRows, in order');
    const row = t => so.rows.find(r => r[1] === t);
    assert.deepEqual(row('État de la connexion Spotify').slice(2), ['Se connecter', 'neutral']);
    assert.deepEqual(row('Visuels Canvas'), ['✦', 'Visuels Canvas', 'ON', 'on']);
    assert.deepEqual(row('Lecture aléatoire'), ['▶', 'Lecture aléatoire', 'ON', 'on']);
    assert.deepEqual(row('Actualiser la bibliothèque').slice(2), ['Indisponible', 'unavailable']);
    assert.equal(row('Compte non identifié')[0], '◉');
    assert.equal(so.rows.length, 17);
    await st.screenshot({ path: path.join(dir, 'settings-glass.png') });
    const tap = async t => { await st.click(`.mel-settings__row:has(.mel-settings__title:text-is("${t}"))`); await st.waitForTimeout(120); };
    await tap('Visuels Canvas');
    assert.deepEqual(await st.evaluate(() => [SF_CONFIG.isCanvasDisabled, document.body.classList.contains('sf-hide-canvas'), JSON.parse(localStorage.getItem('melodix_spotify_settings_v1')).canvas]), [true, true, false]);
    await tap('Lecture automatique après un titre');
    assert.equal(await st.evaluate(() => SF_CONFIG.autoPlayMode), 'disabled');
    await tap('Lecture aléatoire'); await tap('Répétition');
    assert.deepEqual(await st.evaluate(() => window.calls), ['canvas:true', 'shuffle', 'repeat'], 'Canvas via AndBridge.setCanvasDisabled; shuffle/repeat via Spotify buttons');
    assert.equal(await st.evaluate(() => [...document.querySelectorAll('.mel-settings__row')].find(r => r.textContent.includes('Visuels Canvas')).querySelector('.mel-settings__value').textContent), 'OFF', 'badge follows the real state');
    await tap('État de la connexion Spotify');
    assert.equal(await st.evaluate(() => window.login), 1, 'Se connecter uses Spotify login button');
    await st.evaluate(() => window.__melShell.openSettings()); await st.waitForTimeout(150);
    await st.click('.mel-page-head__back'); await st.waitForTimeout(150);
    assert.equal(await st.evaluate(() => [document.getElementById('mel-settings').getBoundingClientRect().height, location.hash].join('|')), '0|');
    await st.evaluate(() => window.__melShell.openSettings()); await st.waitForTimeout(150);
    await st.click('#mel-dock [data-nav=search]'); await st.waitForTimeout(150);
    assert.equal(await st.evaluate(() => document.getElementById('mel-settings').getBoundingClientRect().height), 0, 'dock closes Paramètres');
    console.log('ok   Paramètres (Preview port): 5 original sections, 17 rows, glyphs and badge states; Canvas/autoplay change SF_CONFIG (+AndBridge.setCanvasDisabled), saved; shuffle/repeat/login via Spotify buttons; Accueil active; back/dock close');
    console.log('ALL PAGE TESTS PASS (test data only, not Spotify)');
  } finally { await browser.close(); }
})().catch(e => { console.error('FAIL ' + e.message); process.exit(1); });
