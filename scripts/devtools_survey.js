// Read-only survey of the page shown in Melodix's WebView, through DevTools (Node 22 global WebSocket).
// Prints JSON: viewport, the visible boxes that paint a background or border (selector, rect, colours),
// form controls and links. `node devtools_survey.js rect '<css selector>'` prints the centre of one element
// in device pixels (for adb input tap), or "none".
const [mode, selector] = process.argv.slice(2);
const SURVEY = `(() => {
  const sel = e => e.tagName.toLowerCase() + (e.id ? '#' + e.id : '') +
    (e.getAttribute('data-testid') ? '[data-testid="' + e.getAttribute('data-testid') + '"]' : '') +
    (e.getAttribute('data-encore-id') ? '[data-encore-id="' + e.getAttribute('data-encore-id') + '"]' : '') +
    (typeof e.className === 'string' && e.className.trim() ? '.' + e.className.trim().split(/\\s+/).slice(0, 3).join('.') : '');
  const path = e => { const p = []; for (let n = e; n && n.nodeType === 1 && p.length < 5; n = n.parentElement) p.unshift(sel(n)); return p.join(' > '); };
  const box = e => { const r = e.getBoundingClientRect(); return [Math.round(r.x), Math.round(r.y), Math.round(r.width), Math.round(r.height)]; };
  const out = {url: location.host + location.pathname, dpr: devicePixelRatio, vw: innerWidth, vh: innerHeight,
    loginScope: !!document.getElementById('sf-login-fixed-style'),
    loginGlass: [...document.styleSheets].some(sh => { try { return [...sh.cssRules].some(r => (r.selectorText || '').startsWith('html:has(#sf-login-fixed-style)')); } catch (e) { return false; } }),
    painted: [], controls: []};
  for (const e of document.querySelectorAll('body *')) {
    const r = e.getBoundingClientRect(); if (r.width < 8 || r.height < 8 || r.bottom < 0 || r.top > innerHeight) continue;
    const s = getComputedStyle(e); if (s.visibility === 'hidden' || s.display === 'none' || +s.opacity === 0) continue;
    const bg = s.backgroundColor, img = s.backgroundImage, bw = s.borderTopWidth;
    if ((bg !== 'rgba(0, 0, 0, 0)' && bg !== 'transparent') || img !== 'none' || bw !== '0px')
      out.painted.push({path: path(e), rect: box(e), bg, img: img.slice(0, 90), border: bw + ' ' + s.borderTopColor, radius: s.borderTopLeftRadius, color: s.color});
    if (/^(INPUT|BUTTON|A|SELECT|TEXTAREA)$/.test(e.tagName))
      out.controls.push({path: path(e), rect: box(e), type: e.type || '', text: (e.innerText || e.value || '').trim().slice(0, 40), bg, color: s.color, font: s.fontSize + ' ' + s.fontWeight});
    if (out.painted.length > 120) break;
  }
  return JSON.stringify(out);
})()`;
const RECT = `(() => { const e = document.querySelector(${JSON.stringify(selector || '')}); if (!e) return 'none';
  const r = e.getBoundingClientRect(); return Math.round((r.x + r.width / 2) * devicePixelRatio) + ' ' + Math.round((r.y + r.height / 2) * devicePixelRatio); })()`;
(async () => {
  const pages = await (await fetch('http://127.0.0.1:9222/json')).json();
  const page = pages.find(p => p.type === 'page');
  const ws = new WebSocket(page.webSocketDebuggerUrl);
  ws.onopen = () => ws.send(JSON.stringify({id: 1, method: 'Runtime.evaluate', params: {expression: mode === 'rect' ? RECT : SURVEY, returnByValue: true}}));
  ws.onmessage = m => { const r = JSON.parse(m.data); if (r.id === 1) { console.log(r.result?.result?.value ?? JSON.stringify(r)); process.exit(0); } };
  setTimeout(() => { console.log('timeout'); process.exit(0); }, 8000);
})().catch(e => { console.log('error ' + e.message); });
