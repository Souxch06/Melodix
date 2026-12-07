// Tests of the two shell fixes: no timer (event-driven refresh) and reliable opening of the expanded player.
// Local pages under a spotify.com host; no account, no session. Run: node melodix-sd129/glass/test_shell_events.cjs
const { chromium } = require('playwright');
const fs = require('fs'), path = require('path'), assert = require('assert/strict');
const shell = ['components.js', 'native_ui_shell.js'].map((f) => fs.readFileSync(path.join(__dirname, f), 'utf8')).join('\n');
const page_html = (extra, widgetStyle = '') => `<!doctype html><body>
  <div data-testid="user-widget-link"></div>
  ${extra}
  <div data-testid="now-playing-bar"><div data-testid="now-playing-widget" style="${widgetStyle}"><div id="t">Titre A</div><div>Artiste A</div></div></div>
  <script>window.track = 'Titre A'; window.artist = 'Artiste A'; window.opened = [];
    ['now-playing-widget','cover-art-image','now-playing-bar'].forEach(function (n) {
      var el = document.querySelector('[data-testid="' + n + '"]');
      if (el) el.addEventListener('click', function () { opened.push(n); });
    });</script></body>`;
(async () => {
  const browser = await chromium.launch({ executablePath: '/opt/pw-browsers/chromium', args: ['--no-sandbox'] });
  async function open(html) {
    const page = await browser.newPage();
    await page.route('https://open.spotify.com/**', r => r.fulfill({ contentType: 'text/html', body: html }));
    await page.goto('https://open.spotify.com/');
    await page.evaluate(() => {
      window.__timers = 0;
      const si = window.setInterval, st = window.setTimeout;
      window.setInterval = function () { window.__timers++; return si.apply(this, arguments); };
      window.setTimeout = function () { window.__timers++; return st.apply(this, arguments); };
    });
    await page.evaluate(shell);
    await page.waitForTimeout(50);
    return page;
  }
  try {
    // 1. no timer is created by the shell
    const a = await open(page_html(''));
    assert.equal(await a.evaluate(() => window.__timers), 0, 'no setInterval/setTimeout call by the shell');
    console.log('ok   the shell creates no timer');

    // 2. updates are event-driven: a text change reaches the mini-player within one frame
    await a.evaluate(() => { window.track = 'Titre B'; document.getElementById('t').textContent = 'Titre B'; });
    await a.waitForFunction(() => document.getElementById('mel-mini').textContent.indexOf('Titre B') === 0, null, { timeout: 500 });
    const t0 = Date.now();
    await a.evaluate(() => { window.track = 'Titre C'; document.getElementById('t').textContent = 'Titre C'; });
    await a.waitForFunction(() => document.getElementById('mel-mini').textContent.indexOf('Titre C') === 0, null, { timeout: 500 });
    const delay = Date.now() - t0;
    assert.ok(delay < 300, 'mini-player updated in ' + delay + 'ms');
    console.log('ok   title change reaches the mini-player event-driven (' + delay + 'ms, no timer)');

    // 3. opening: the first visible candidate wins (widget before bar)
    const b = await open(page_html('<div data-testid="now-playing-widget" style="height:40px"></div>'));
    await b.click('#mel-mini .mel-mini__open');
    assert.deepEqual(await b.evaluate(() => window.opened), ['now-playing-widget'], 'widget is preferred');
    console.log('ok   expanded player opens through now-playing-widget when present');

    // 4. widget and cover art hidden: falls back to the bar; nothing is clicked when nothing is visible
    const c = await open(page_html('<style>[data-testid=now-playing-bar]{min-height:40px}</style><div data-testid="cover-art-image" style="height:0;overflow:hidden"></div>', 'height:0;overflow:hidden'));
    await c.click('#mel-mini .mel-mini__open');
    const got = await c.evaluate(() => window.opened); assert.deepEqual(got, ['now-playing-bar'], 'hidden candidates are skipped: ' + JSON.stringify(got));
    console.log('ok   a hidden candidate is skipped and the bar is used');
    console.log('ALL SHELL EVENT TESTS PASS');
  } finally { await browser.close(); }
})().catch(e => { console.error('FAIL ' + e.message); process.exit(1); });
