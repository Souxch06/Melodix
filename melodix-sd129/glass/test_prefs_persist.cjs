// Preferences persist across a page reload (stands in for an app restart): toggle via the shell's own handler,
// reload, check SpotiDuck's config and the Paramètres value. No taps on coordinates.
// Run: node melodix-sd129/glass/test_prefs_persist.cjs
const { chromium } = require('playwright');
const fs = require('fs'), path = require('path'), assert = require('assert/strict');
const dir = __dirname;
const shell = ['components.js', 'native_ui_shell.js'].map((f) => fs.readFileSync(path.join(dir, f), 'utf8')).join('\n');
const css = fs.readFileSync(path.join(dir, 'glass_block.css'), 'utf8');
const html = `<!doctype html><meta charset="utf-8"><body><main></main>
  <button data-testid="control-button-shuffle" aria-checked="false"></button><button data-testid="control-button-repeat" aria-checked="false"></button>
  <script>window.SF_CONFIG={autoPlayMode:'permanent',isCanvasDisabled:false};window.AndBridge={setCanvasDisabled:function(){}};</script></body>`;
(async () => {
  const browser = await chromium.launch({ executablePath: '/opt/pw-browsers/chromium', args: ['--no-sandbox'] });
  try {
    const ctx = await browser.newContext({ viewport: { width: 412, height: 915 } });
    const page = await ctx.newPage();
    await page.route('https://open.spotify.com/**', r => r.fulfill({ contentType: 'text/html', body: html }));
    await page.goto('https://open.spotify.com/'); await page.addStyleTag({ content: css }); await page.evaluate(shell); await page.waitForTimeout(150);
    // Turn Canvas OFF and autoplay OFF through the shell's own toggle handler.
    await page.evaluate(() => { window.__melShell.openSettings(); });
    await page.waitForTimeout(150);
    await page.evaluate(() => { var rows = [...document.querySelectorAll('.mel-settings__row')]; rows.find(r => r.textContent.includes('Visuels Canvas')).click(); rows.find(r => r.textContent.includes('Lecture automatique')).click(); });
    await page.waitForTimeout(150);
    const saved = await page.evaluate(() => JSON.parse(localStorage.getItem('melodix_spotify_settings_v1')));
    assert.deepEqual(saved, { autoplay: false, canvas: false, bg_audio: true }, 'preferences saved');
    // Reload = restart: the saved values must be applied again.
    await page.reload(); await page.addStyleTag({ content: css }); await page.evaluate(shell); await page.waitForTimeout(200);
    assert.equal(await page.evaluate(() => SF_CONFIG.autoPlayMode), 'disabled', 'autoplay reapplied to SpotiDuck config');
    assert.equal(await page.evaluate(() => SF_CONFIG.isCanvasDisabled), true, 'canvas reapplied to SpotiDuck config');
    await page.evaluate(() => window.__melShell.openSettings()); await page.waitForTimeout(150);
    const vals = await page.evaluate(() => Object.fromEntries([...document.querySelectorAll('.mel-settings__row')].map(r => [r.querySelector('.mel-settings__title').textContent, r.querySelector('.mel-settings__value').textContent])));
    assert.equal(vals['Visuels Canvas'], 'OFF'); assert.equal(vals['Lecture automatique après un titre'], 'OFF');
    console.log('ok   Canvas and autoplay saved, then reapplied to SpotiDuck config and shown OFF after a reload');
    console.log('ALL PREFS PERSIST TESTS PASS');
  } finally { await browser.close(); }
})().catch(e => { console.error('FAIL ' + e.message); process.exit(1); });
