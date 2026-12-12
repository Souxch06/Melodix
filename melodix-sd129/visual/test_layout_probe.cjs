// Tests of layout_probe.js on a fixture with known answers (no Spotify, no account).
// Run: node melodix-sd129/visual/test_layout_probe.cjs   (uses the pre-installed Playwright Chromium)
const { chromium } = require('playwright');
const fs = require('fs'), path = require('path'), assert = require('assert/strict');
const dir = __dirname;
const probe = fs.readFileSync(path.join(dir, 'layout_probe.js'), 'utf8');
(async () => {
  const browser = await chromium.launch({ executablePath: '/opt/pw-browsers/chromium', args: ['--no-sandbox'] });
  try {
    const page = await browser.newPage({ viewport: { width: 400, height: 300 } });
    await page.goto('file://' + path.join(dir, 'fixture.html'));
    const r = JSON.parse(await page.evaluate(probe)).controls;
    const pp = r['[data-testid="control-button-playpause"]'];
    const hidden = r['[data-testid="control-button-skip-forward"]'];
    const noinput = r['[data-testid="control-button-skip-back"]'];
    const under = r['[data-testid="control-button-shuffle"]'];
    assert.deepEqual([pp.count, pp.visible, pp.covered], [1, 1, 0], 'plain visible control');
    assert.deepEqual([hidden.count, hidden.visible], [1, 0], 'display:none control is not visible');
    assert.deepEqual([noinput.visible, noinput.pointerNone], [1, 1], 'pointer-events:none is reported');
    assert.deepEqual([under.visible, under.covered], [1, 1], 'control under an overlay is reported as covered');
    assert.equal(r['[data-testid="now-playing-bar"]'].count, 0, 'absent selector counts 0');
    console.log('ok   layout probe: visible, hidden, pointer-none, covered and absent cases');
    console.log('ALL LAYOUT PROBE TESTS PASS');
  } finally { await browser.close(); }
})().catch(e => { console.error('FAIL ' + e.message); process.exit(1); });
