// Melodix WebView tour through DevTools (Node 22 global WebSocket). No account, nothing typed or submitted.
//   node devtools_tour.js navigate URL   -> Page.navigate (the app's own WebViewClient still runs onPageFinished)
//   node devtools_tour.js state          -> JSON: url, shell status, Home sections, dock, mini-player
const [mode, arg] = process.argv.slice(2);
const STATE = `(() => JSON.stringify({
  url: location.host + location.pathname,
  shell: window.__melShell ? window.__melShell.version : null,
  components: !!window.MelodixUi,
  mediaLib: window.mediaLib ? Object.fromEntries(Object.entries(window.mediaLib).map(([k, v]) => [k, Array.isArray(v) ? v.length : 0])) : null,
  homeVisible: !!document.getElementById('mel-home') && !document.getElementById('mel-home').hidden,
  sections: [...document.querySelectorAll('#mel-home .mel-section h2')].map(h => h.textContent.slice(0, 40)),
  cards: document.querySelectorAll('#mel-home .mel-card').length,
  rows: document.querySelectorAll('#mel-home .mel-row').length,
  empty: !!document.querySelector('#mel-home .mel-empty'),
  dock: [...document.querySelectorAll('#mel-dock button')].map(b => b.dataset.nav + (b.getAttribute('aria-current') ? '*' : '')),
  mini: document.getElementById('mel-mini') ? (document.getElementById('mel-mini').hidden ? 'hidden' : 'shown') : null,
  glassCss: [...document.styleSheets].some(s => { try { return [...s.cssRules].some(r => (r.selectorText || '') === '#mel-dock'); } catch (e) { return false; } })
}))()`;
(async () => {
  const pages = await (await fetch('http://127.0.0.1:9222/json')).json();
  const page = pages.find(p => p.type === 'page');
  const ws = new WebSocket(page.webSocketDebuggerUrl);
  const msg = mode === 'navigate'
    ? { id: 1, method: 'Page.navigate', params: { url: arg } }
    : { id: 1, method: 'Runtime.evaluate', params: { expression: STATE, returnByValue: true } };
  ws.onopen = () => ws.send(JSON.stringify(msg));
  ws.onmessage = m => { const r = JSON.parse(m.data); if (r.id === 1) { console.log(r.result?.result?.value ?? JSON.stringify(r.result ?? r)); process.exit(0); } };
  setTimeout(() => { console.log('timeout'); process.exit(0); }, 8000);
})().catch(e => { console.log('error ' + e.message); });
