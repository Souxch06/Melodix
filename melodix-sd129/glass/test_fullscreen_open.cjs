// Full-screen player: tapping the mini-player opens SpotiDuck's #sf-fs-player (the engine builds it on that click).
// Here the page stands in for SpotiDuck with a recording handler; this proves the wiring, not playback.
// Run: node melodix-sd129/glass/test_fullscreen_open.cjs
const { chromium } = require('playwright');
const fs = require('fs'), path = require('path'), assert = require('assert/strict');
const dir = __dirname;
const shell = ['components.js', 'native_ui_shell.js'].map((f) => fs.readFileSync(path.join(dir, f), 'utf8')).join('\n');
const css = fs.readFileSync(path.join(dir, 'glass_block.css'), 'utf8');
const html = `<!doctype html><meta charset="utf-8"><body><main></main>
  <div data-testid="now-playing-bar" style="height:56px"><div data-testid="now-playing-widget" style="height:56px;width:300px"><img src="data:,"><div>Titre test</div><div>Artiste test</div></div></div>
  <script>window.track = "Titre test"; window.artist = "Artiste test"; window.opened = 0;
    document.querySelector('[data-testid="now-playing-widget"]').addEventListener('click', function () {
      window.opened++;
      var o = document.createElement('div'); o.id = 'sf-fs-player'; o.style.cssText = 'position:fixed;inset:0;background:#000'; document.body.appendChild(o);
    });</script></body>`;
(async () => {
  const browser = await chromium.launch({ executablePath: '/opt/pw-browsers/chromium', args: ['--no-sandbox'] });
  try {
    const page = await browser.newPage({ viewport: { width: 412, height: 915 } });
    await page.route('https://open.spotify.com/**', r => r.fulfill({ contentType: 'text/html', body: html }));
    await page.goto('https://open.spotify.com/album/x');
    await page.addStyleTag({ content: css });
    await page.evaluate(shell);
    await page.waitForTimeout(200);
    assert.equal(await page.evaluate(() => document.getElementById('sf-fs-player')), null, 'no player before the tap');
    await page.click('#mel-mini .mel-mini__open');
    await page.waitForSelector('#sf-fs-player', { timeout: 2000 });
    assert.equal(await page.evaluate(() => window.opened), 1, 'exactly one open request reached SpotiDuck');
    console.log('ok   tap on the mini-player opens SpotiDuck full-screen player (#sf-fs-player), once');
    console.log('ALL FULLSCREEN OPEN TESTS PASS (recording stand-in for SpotiDuck)');
  } finally { await browser.close(); }
})().catch(e => { console.error('FAIL ' + e.message); process.exit(1); });
