// Melodix WebView tour through DevTools (Node 22 global WebSocket). No account, nothing typed or submitted.
//   node devtools_tour.js navigate URL      -> Page.navigate (the app's own WebViewClient still runs onPageFinished)
//   node devtools_tour.js state             -> JSON: url, shell status, Home sections, dock, mini-player
//   node devtools_tour.js stack SELECTOR    -> JSON: every element painted at the centre of SELECTOR, top first,
//                                              with position, z-index and the stacking context it belongs to
//   node devtools_tour.js eval EXPRESSION   -> the value of the expression in the page (promises awaited); TEST USE ONLY
//   node devtools_tour.js watch SECS [URL]  -> JSON: console messages, exceptions, failed or >=400 requests and
//                                              navigations seen during SECS seconds (navigating to URL first if given)
const [mode, arg, arg2] = process.argv.slice(2);
const STATE = `(() => JSON.stringify({
  url: location.host + location.pathname,
  shell: window.__melShell ? window.__melShell.version : null,
  components: !!window.MelodixUi,
  mediaLib: window.mediaLib ? Object.fromEntries(Object.entries(window.mediaLib).map(([k, v]) => [k, Array.isArray(v) ? v.length : 0])) : null,
  homeVisible: !!document.getElementById('mel-home') && !document.getElementById('mel-home').hidden,
  sections: [...document.querySelectorAll('#mel-home .mel-section h2')].map(h => h.textContent.slice(0, 40)),
  pageSections: document.querySelectorAll('main section').length,
  cards: document.querySelectorAll('#mel-home .mel-card').length,
  cardW: [...document.querySelectorAll('#mel-home .mel-card')].slice(0, 3).map(c => Math.round(c.getBoundingClientRect().width)),
  focused: document.activeElement ? document.activeElement.tagName : null,
  rows: document.querySelectorAll('#mel-home .mel-row').length,
  empty: !!document.querySelector('#mel-home .mel-empty'),
  dock: [...document.querySelectorAll('#mel-dock button')].map(b => b.dataset.nav + (b.getAttribute('aria-current') ? '*' : '')),
  mini: document.getElementById('mel-mini') ? ((document.getElementById('mel-mini').getBoundingClientRect().height > 0 ? 'rendered' : 'not rendered') + (document.getElementById('mel-mini').hidden ? ' (hidden attr)' : '')) : null,
  miniControls: document.querySelectorAll('#mel-mini .mel-mini__btn').length,
  quickTiles: document.querySelectorAll('#mel-home .mel-quick__tile').length,
  logo: !!document.querySelector('#mel-home .mel-logo'),
  searchPage: !!document.getElementById('mel-search') && document.getElementById('mel-search').getBoundingClientRect().height > 0,
  searchCats: document.querySelectorAll('#mel-search .mel-search__cat').length,
  searchEmpty: !!document.querySelector('#mel-search .mel-empty'),
  catColors: [...document.querySelectorAll('#mel-search .mel-search__cat')].slice(0, 6).map(b => getComputedStyle(b).backgroundColor),
  fieldLeft: document.querySelector('#mel-search .mel-search__form') ? Math.round(document.querySelector('#mel-search .mel-search__form').getBoundingClientRect().left) : null,
  library: !!document.getElementById('mel-library') && document.getElementById('mel-library').getBoundingClientRect().height > 0,
  libraryText: document.getElementById('mel-library') ? document.getElementById('mel-library').textContent.slice(0, 120) : null,
  detail: !!document.getElementById('mel-detail') && document.getElementById('mel-detail').getBoundingClientRect().height > 0,
  detailTitle: document.querySelector('#mel-detail .mel-detail__title') ? document.querySelector('#mel-detail .mel-detail__title').textContent : null,
  detailRows: document.querySelectorAll('#mel-detail .mel-row').length,
  detailButtons: document.querySelectorAll('#mel-detail .mel-detail__btn').length,
  settings: !!document.getElementById('mel-settings') && document.getElementById('mel-settings').getBoundingClientRect().height > 0,
  hash: location.hash,
  dockActive: (document.querySelector('#mel-dock [aria-current=page]') || {}).dataset ? document.querySelector('#mel-dock [aria-current=page]').dataset.nav : null,
  settingsSections: [...document.querySelectorAll('.mel-settings__section')].map(e => e.textContent),
  miniIdle: document.getElementById('mel-mini') ? document.getElementById('mel-mini').getAttribute('data-idle') : null,
  results: !!document.getElementById('mel-results') && document.getElementById('mel-results').getBoundingClientRect().height > 0,
  resultRows: document.querySelectorAll('#mel-results .mel-row').length,
  resultSections: [...document.querySelectorAll('#mel-results .mel-section h2')].map(h => h.textContent.slice(0, 30)),
  spotifyRows: document.querySelectorAll('main [data-testid="tracklist-row"]').length,
  navPadRight: document.getElementById('global-nav-bar') ? getComputedStyle(document.getElementById('global-nav-bar')).paddingRight : null,
  fsPlayer: !!document.getElementById('sf-fs-player'),
  glassCss: [...document.styleSheets].some(s => { try { return [...s.cssRules].some(r => (r.selectorText || '') === '#mel-dock'); } catch (e) { return false; } })
}))()`;
const STACK = `((sel) => {
  const t = document.querySelector(sel); if (!t) return JSON.stringify({error: 'no ' + sel});
  const r = t.getBoundingClientRect(), x = r.x + r.width / 2, y = r.y + r.height / 2;
  const name = e => e.tagName.toLowerCase() + (e.id ? '#' + e.id : '') + (e.getAttribute('data-testid') ? '[data-testid=' + e.getAttribute('data-testid') + ']' : '') +
    (typeof e.className === 'string' && e.className.trim() ? '.' + e.className.trim().split(/\\s+/).slice(0, 2).join('.') : '');
  const ctx = e => { for (let n = e.parentElement; n && n !== document.documentElement; n = n.parentElement) {
      const s = getComputedStyle(n);
      if ((s.position !== 'static' && s.zIndex !== 'auto') || s.position === 'fixed' || +s.opacity < 1 || s.transform !== 'none' || s.isolation === 'isolate' || s.filter !== 'none' || s.willChange.includes('transform'))
        return name(n) + ' z=' + s.zIndex + ' pos=' + s.position; } return 'root'; };
  return JSON.stringify({point: [Math.round(x), Math.round(y)], stack: document.elementsFromPoint(x, y).slice(0, 12).map(e => {
    const s = getComputedStyle(e), b = e.getBoundingClientRect();
    return {el: name(e), pos: s.position, z: s.zIndex, rect: [b.x, b.y, b.width, b.height].map(Math.round), ctx: ctx(e), inShell: !!e.closest('#mel-home,#mel-dock,#mel-mini')}; })});
})(${JSON.stringify(arg || '')})`;
(async () => {
  const pages = await (await fetch('http://127.0.0.1:9222/json')).json();
  const page = pages.find(p => p.type === 'page');
  const ws = new WebSocket(page.webSocketDebuggerUrl);
  let id = 0; const send = (method, params = {}) => ws.send(JSON.stringify({ id: ++id, method, params }));
  if (mode === 'watch') {
    const out = { console: [], exceptions: [], requests: [], navigations: [] }, urls = {};
    ws.onopen = () => { send('Runtime.enable'); send('Log.enable'); send('Network.enable'); send('Page.enable'); if (arg2) send('Page.navigate', { url: arg2 }); };
    ws.onmessage = m => { const r = JSON.parse(m.data), p = r.params || {};
      if (r.method === 'Runtime.consoleAPICalled' && /error|warn/.test(p.type)) out.console.push(p.type + ': ' + (p.args || []).map(a => a.value ?? a.description ?? '').join(' ').slice(0, 300));
      if (r.method === 'Log.entryAdded' && /error|warning/.test(p.entry.level)) out.console.push('log ' + p.entry.level + ': ' + (p.entry.text || '').slice(0, 300) + ' ' + (p.entry.url || ''));
      if (r.method === 'Runtime.exceptionThrown') out.exceptions.push(((p.exceptionDetails.exception || {}).description || p.exceptionDetails.text || '').slice(0, 400));
      if (r.method === 'Network.requestWillBeSent') urls[p.requestId] = p.request.method + ' ' + p.request.url.slice(0, 160);
      if (r.method === 'Network.responseReceived' && p.response.status >= 400) out.requests.push(p.response.status + ' ' + (urls[p.requestId] || p.response.url.slice(0, 160)));
      if (r.method === 'Network.loadingFailed') out.requests.push('failed ' + p.errorText + (p.blockedReason ? ' (' + p.blockedReason + ')' : '') + ' ' + (urls[p.requestId] || ''));
      if (r.method === 'Page.frameNavigated' && !p.frame.parentId) out.navigations.push('frame ' + p.frame.url);
      if (r.method === 'Page.navigatedWithinDocument') out.navigations.push('within ' + p.url); };
    setTimeout(() => { console.log(JSON.stringify(out)); process.exit(0); }, (+arg || 10) * 1000);
    return;
  }
  const msg = mode === 'navigate' ? ['Page.navigate', { url: arg }]
    : mode === 'eval' ? ['Runtime.evaluate', { expression: arg, returnByValue: true, awaitPromise: true }]
    : ['Runtime.evaluate', { expression: mode === 'stack' ? STACK : STATE, returnByValue: true }];
  ws.onopen = () => send(...msg);
  ws.onmessage = m => { const r = JSON.parse(m.data); if (r.id === 1) { console.log(r.result?.result?.value ?? JSON.stringify(r.result ?? r)); process.exit(0); } };
  setTimeout(() => { console.log('timeout'); process.exit(0); }, 8000);
})().catch(e => { console.log('error ' + e.message); });
