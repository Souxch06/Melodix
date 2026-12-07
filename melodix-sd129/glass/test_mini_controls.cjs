// Mini-player controls: they call SpotiDuck's own commands (window.actSkipBack / actPlayPause / actSkipForward /
// actSeek), and follow SpotiDuck's state (window.playing, Spotify's play/pause label, the progressbar range).
// The commands here are recording stand-ins, not SpotiDuck: this proves the wiring, not audio playback.
// Run: node melodix-sd129/glass/test_mini_controls.cjs
const { chromium } = require('playwright');
const fs = require('fs'), path = require('path'), assert = require('assert/strict');
const dir = __dirname;
const shell = ['components.js', 'native_ui_shell.js'].map((f) => fs.readFileSync(path.join(dir, f), 'utf8')).join('\n');
const css = fs.readFileSync(path.join(dir, 'glass_block.css'), 'utf8');
const html = `<!doctype html><meta charset="utf-8"><body><main></main>
  <div data-testid="now-playing-bar">
    <div data-testid="now-playing-widget"><img src="data:,"><div>Titre test</div><div>Artiste test</div></div>
    <button data-testid="control-button-playpause" aria-label="Play"></button>
    <div data-testid="playback-progressbar"><input type="range" min="0" max="200000" value="50000"></div>
  </div>
  <script>window.calls = []; window.playing = false; window.track = 'Titre test'; window.artist = 'Artiste test';
    window.actSkipBack = () => calls.push('back');
    window.actSkipForward = () => calls.push('next');
    window.actPlayPause = (p, e) => calls.push('playpause:' + p);
    window.actSeek = (ms) => calls.push('seek:' + ms);</script></body>`;
(async () => {
  const browser = await chromium.launch({ executablePath: '/opt/pw-browsers/chromium', args: ['--no-sandbox'] });
  try {
    const page = await browser.newPage({ viewport: { width: 412, height: 915 } });
    await page.route('https://open.spotify.com/**', r => r.fulfill({ contentType: 'text/html', body: html }));
    await page.goto('https://open.spotify.com/album/x');
    await page.addStyleTag({ content: css });
    await page.evaluate(() => { window.__timers = 0; const st = setTimeout, si = setInterval;
      window.setTimeout = function () { __timers++; return st.apply(this, arguments); };
      window.setInterval = function () { __timers++; return si.apply(this, arguments); }; });
    await page.evaluate(shell);
    await page.waitForTimeout(100);
    const m = () => page.evaluate(() => ({
      play: document.querySelector('.mel-mini__btn--play').getAttribute('data-state'),
      label: document.querySelector('.mel-mini__btn--play').getAttribute('aria-label'),
      fill: document.querySelector('.mel-mini__fill').style.width,
      calls: window.calls.slice() }));
    let s = await m();
    assert.equal(s.play, 'paused'); assert.equal(s.fill, '25%');
    console.log('ok   initial state from SpotiDuck: paused, progress 25% (50000 / 200000 ms)');

    await page.click('.mel-mini__btn--prev'); await page.click('.mel-mini__btn--play'); await page.click('.mel-mini__btn--next');
    s = await m();
    assert.deepEqual(s.calls, ['back', 'playpause:null', 'next'], 'each button calls the matching SpotiDuck command once');
    console.log('ok   ⏮ ▶ ⏭ call actSkipBack, actPlayPause(null), actSkipForward once each');

    // SpotiDuck changes its state (as its observers do) and Spotify relabels its button: the mini follows.
    await page.evaluate(() => { window.playing = true; document.querySelector('[data-testid=control-button-playpause]').setAttribute('aria-label', 'Pause'); });
    await page.waitForFunction(() => document.querySelector('.mel-mini__btn--play').getAttribute('data-state') === 'playing', null, { timeout: 1000 });
    await page.evaluate(() => document.querySelector('[data-testid=playback-progressbar] input').setAttribute('value', '150000'));
    await page.waitForFunction(() => document.querySelector('.mel-mini__fill').style.width === '75%', null, { timeout: 1000 });
    s = await m();
    assert.equal(s.label, 'Pause');
    console.log('ok   state sync: play → pause icon and 75% progress follow SpotiDuck and the range, event-driven');

    const box = await page.locator('.mel-mini__progress').boundingBox();
    await page.mouse.click(box.x + box.width * 0.5, box.y + box.height / 2);
    s = await m();
    assert.match(s.calls[s.calls.length - 1], /^seek:(9\d{4}|10\d{4})$/, 'tap at the middle seeks near 100000 ms: ' + s.calls[s.calls.length - 1]);
    console.log('ok   tap on the progress line seeks through actSeek (' + s.calls[s.calls.length - 1] + ')');

    const sizes = await page.evaluate(() => [...document.querySelectorAll('.mel-mini__btn')].map(b => Math.round(b.getBoundingClientRect().height)));
    assert.ok(sizes.every(h => h >= 44), 'touch targets ' + sizes);
    await page.screenshot({ path: path.join(dir, 'mini-controls.png') });
    // Logged-out case seen on Android: Spotify's bar and widget exist but SpotiDuck has no current track.
    await page.evaluate(() => { window.track = null; window.artist = null; window.playing = true;
      document.querySelector('[data-testid=now-playing-widget]').setAttribute('data-x', '1');
      document.querySelector('[data-testid=control-button-playpause]').setAttribute('aria-label', 'Play'); });
    await page.waitForFunction(() => document.getElementById('mel-mini').getAttribute('data-idle') === 'true', null, { timeout: 1000 });
    const idle = await page.evaluate(() => ({
      text: document.querySelector('#mel-mini .mel-mini__title').textContent,
      play: document.querySelector('.mel-mini__btn--play').getAttribute('aria-label'),
      disabled: [...document.querySelectorAll('.mel-mini__btn')].every(b => b.disabled),
      fill: document.querySelector('.mel-mini__fill').style.width }));
    assert.deepEqual(idle, { text: 'Aucune lecture en cours', play: 'Lecture', disabled: true, fill: '0%' });
    const before = await page.evaluate(() => window.calls.length);
    await page.click('#mel-mini .mel-mini__open', { force: true });
    await page.click('.mel-mini__btn--play', { force: true });
    assert.equal(await page.evaluate(() => window.calls.length), before, 'idle controls call nothing');
    console.log('ok   no SpotiDuck track: honest idle card (Aucune lecture en cours), Lecture icon, controls disabled, nothing called');
    assert.equal(await page.evaluate(() => window.__timers), 0, 'no timer created');
    assert.equal(await page.evaluate(() => window.playing), true, 'the shell never wrote window.playing');
    console.log('ok   no timer, window.playing untouched, targets ' + sizes.join('/') + 'px');
    console.log('ALL MINI CONTROL TESTS PASS (recording stand-ins for SpotiDuck commands)');
  } finally { await browser.close(); }
})().catch(e => { console.error('FAIL ' + e.message); process.exit(1); });
