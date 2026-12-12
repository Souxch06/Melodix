// Rendering test of the dock and mini-player with the real Glass block, on a local test page (no Spotify,
// no account). Checks computed styles and writes a phone-size screenshot. Run:
//   node melodix-sd129/glass/test_visual_shell.cjs [screenshot-dir]
const { chromium } = require('playwright');
const fs = require('fs'), path = require('path'), assert = require('assert/strict');
const dir = __dirname;
const shell = ['components.js', 'native_ui_shell.js'].map((f) => fs.readFileSync(path.join(dir, f), 'utf8')).join('\n');
const css = fs.readFileSync(path.join(dir, 'glass_block.css'), 'utf8');
const outDir = process.argv[2] || dir;
const PAGE = '<!doctype html><meta name="viewport" content="width=device-width,initial-scale=1"><body style="margin:0;background:#0b0b14;color:#F5F5FA;font:16px system-ui;min-height:100vh">'
  + '<div data-testid="user-widget-link" style="position:absolute;top:8px;right:8px;width:32px;height:32px;border-radius:50%;background:#444"></div>'
  + '<p style="padding:24px">Page de test locale : aucun contenu Spotify.</p>'
  + '<button data-testid="home-button" style="position:absolute;top:80px;left:8px">h</button>'
  + '<div data-testid="now-playing-bar" style="position:absolute;top:120px;left:0;right:0;height:40px"><div data-testid="now-playing-widget"><div>Titre de test</div><div>Artiste de test</div></div></div>'
  + "<script>window.track = 'Titre de test'; window.artist = 'Artiste de test';</script></body>";
(async () => {
  const browser = await chromium.launch({ executablePath: '/opt/pw-browsers/chromium', args: ['--no-sandbox'] });
  try {
    const ctx = await browser.newContext({ viewport: { width: 390, height: 844 }, deviceScaleFactor: 2 });
    const page = await ctx.newPage();
    await page.route('https://open.spotify.com/**', r => r.fulfill({ contentType: 'text/html', body: PAGE }));
    await page.goto('https://open.spotify.com/');
    await page.addStyleTag({ content: css });   // the block as it is appended to css_hacks.css
    await page.evaluate(shell);
    await page.waitForTimeout(200);
    const s = await page.evaluate(() => {
      const d = document.getElementById('mel-dock'), m = document.getElementById('mel-mini');
      const cs = getComputedStyle(d), r = d.getBoundingClientRect();
      return {
        position: cs.position, radius: cs.borderRadius, backdrop: cs.backdropFilter,
        bottomGap: Math.round(innerHeight - r.bottom), width: Math.round(r.width),
        buttonHeights: [...d.querySelectorAll('button')].map(b => Math.round(b.getBoundingClientRect().height)),
        active: [...d.querySelectorAll('button')].map(b => b.getAttribute('aria-current')),
        miniText: m.textContent, miniH: Math.round(m.getBoundingClientRect().height),
        miniRight: Math.round(innerWidth - m.getBoundingClientRect().right)
      };
    });
    assert.equal(s.position, 'fixed', 'dock is fixed');
    assert.equal(s.radius, '34px', 'dock is the rounded grey Glass bar of Preview 1022526');
    assert.notEqual(s.backdrop, 'none', 'dock uses backdrop blur');
    assert.ok(s.bottomGap >= 10, 'dock clears the bottom edge by at least 10px: ' + s.bottomGap);
    assert.ok(s.buttonHeights.every(h => h >= 44), '44px touch targets: ' + s.buttonHeights);
    assert.deepEqual(s.active, ['page', null, null], 'Accueil is the active item on /');
    assert.equal(s.miniText, 'Titre de testArtiste de test', 'title and artist lines from the widget');
    assert.equal(s.miniH, 84);
    console.log('ok   dock: fixed rounded bar, backdrop blur, bottom gap ' + s.bottomGap + 'px, touch targets ' + s.buttonHeights.join('/') + 'px');
    console.log('ok   mini-player: 84px, title and artist from the bar, Accueil active on /');
    await page.screenshot({ path: path.join(outDir, 'shell-fixture-390x844.png') });
    console.log('ok   screenshot written (fixture only, not Spotify)');
    console.log('ALL VISUAL SHELL TESTS PASS');
  } finally { await browser.close(); }
})().catch(e => { console.error('FAIL ' + e.message); process.exit(1); });
