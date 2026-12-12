// Render test of the Home components with the Glass block, on a local page with TEST DATA ONLY (labelled
// "donnée de test"). No Spotify content, no account. Checks: no horizontal overflow at 360/390/412 px, text
// clipped with an ellipsis, touch targets >= 44px, and writes one screenshot per width.
// Run: node melodix-sd129/glass/test_home_render.cjs [screenshot-dir]
const { chromium } = require('playwright');
const fs = require('fs'), path = require('path'), assert = require('assert/strict');
const dir = __dirname, outDir = process.argv[2] || dir;
const css = fs.readFileSync(path.join(dir, 'glass_block.css'), 'utf8');
const comp = fs.readFileSync(path.join(dir, 'components.js'), 'utf8');
const BUILD = `
  var h = MelodixUi.header({ title: 'Bonjour', sub: 'donnée de test', initial: 'T' });
  var cards = [1,2,3,4,5].map(function (i) { return MelodixUi.card({ title: 'Titre de test très long numéro ' + i, sub: 'donnée de test', art: null }); });
  var rows = [1,2,3].map(function (i) { return MelodixUi.row({ title: 'Ligne de test ' + i + ' avec un titre long qui doit être tronqué', sub: 'donnée de test', meta: '3:4' + i }); });
  var root = document.getElementById('home');
  root.appendChild(h);
  root.appendChild(MelodixUi.section({ title: 'Section de test', action: { label: 'Tout' } }, cards));
  root.appendChild(MelodixUi.section({ title: 'Liste de test', list: true }, rows));`;
(async () => {
  const browser = await chromium.launch({ executablePath: '/opt/pw-browsers/chromium', args: ['--no-sandbox'] });
  try {
    for (const w of [360, 390, 412]) {
      const ctx = await browser.newContext({ viewport: { width: w, height: 800 }, deviceScaleFactor: 2 });
      const page = await ctx.newPage();
      await page.setContent('<!doctype html><meta name="viewport" content="width=device-width,initial-scale=1"><body style="margin:0;background:#0b0b14;min-height:100vh"><main id="home"></main></body>');
      await page.addStyleTag({ content: css });
      await page.addScriptTag({ content: comp });
      await page.evaluate(BUILD);
      const m = await page.evaluate(() => {
        const clipped = [...document.querySelectorAll('.mel-row__title,.mel-card__title')].filter(e => e.scrollWidth > e.clientWidth + 1).length;
        const small = [...document.querySelectorAll('.mel-row,.mel-card,.mel-section__action')].filter(e => e.getBoundingClientRect().height < 43.5).length;
        return { overflowX: document.documentElement.scrollWidth - innerWidth, clipped, small,
                 cards: document.querySelectorAll('.mel-card').length, rows: document.querySelectorAll('.mel-row').length,
                 headerTitle: getComputedStyle(document.querySelector('.mel-header__title')).fontSize };
      });
      assert.ok(m.overflowX <= 0, `horizontal overflow at ${w}px: ${m.overflowX}`);
      assert.equal(m.cards, 5); assert.equal(m.rows, 3);
      assert.ok(m.clipped >= 1, 'long titles are clipped with an ellipsis');
      assert.equal(m.small, 0, 'every row, card and action is at least 44px tall');
      console.log(`ok   ${w}px: no horizontal overflow, ${m.cards} cards, ${m.rows} rows, ${m.clipped} clipped titles, targets >= 44px`);
      await page.screenshot({ path: path.join(outDir, `home-components-${w}.png`) });
      await ctx.close();
    }
    console.log('ALL HOME COMPONENT RENDER TESTS PASS (test data only, not Spotify)');
  } finally { await browser.close(); }
})().catch(e => { console.error('FAIL ' + e.message); process.exit(1); });
