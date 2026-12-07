// With the native Melodix UI present (window.__melNativeUi set by it), the web Glass layer renders nothing.
// Run: node melodix-sd129/glass/test_native_mode.cjs
const { chromium } = require('playwright');
const fs = require('fs'), path = require('path'), assert = require('assert/strict');
const dir = __dirname;
const shell = ['components.js', 'native_ui_shell.js'].map((f) => fs.readFileSync(path.join(dir, f), 'utf8')).join('\n');
const css = fs.readFileSync(path.join(dir, 'glass_block.css'), 'utf8');
(async () => {
  const browser = await chromium.launch({ executablePath: '/opt/pw-browsers/chromium', args: ['--no-sandbox'] });
  try {
    const page = await browser.newPage({ viewport: { width: 412, height: 915 } });
    await page.route('https://open.spotify.com/**', r => r.fulfill({ contentType: 'text/html', body: '<!doctype html><meta charset="utf-8"><body><main></main><script>window.track="T";</script></body>' }));
    await page.goto('https://open.spotify.com/');
    await page.addStyleTag({ content: css });
    await page.evaluate(shell);
    await page.waitForTimeout(150);
    const rendered = () => page.evaluate(() => ['mel-home', 'mel-dock', 'mel-mini'].map(id => Math.round(document.getElementById(id).getBoundingClientRect().height)));
    assert.ok((await rendered()).every(h => h > 0), 'web layer shown without the native UI');
    await page.evaluate(() => { window.__melNativeUi = 1; window.__melShell.refresh(); });
    assert.deepEqual(await rendered(), [0, 0, 0], 'native UI present: home, dock and mini-player of the web layer not rendered');
    console.log('ok   native UI flag: the web Glass layer steps aside (nothing rendered)');
    console.log('ALL NATIVE MODE TESTS PASS');
  } finally { await browser.close(); }
})().catch(e => { console.error('FAIL ' + e.message); process.exit(1); });
