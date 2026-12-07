// Melodix Glass shell, injected by i51.onPageFinished after playlist_sort.js.
// Read-only towards playback: it never clicks play, pause, skip or seek, and never writes window.playing
// or any SpotiDuck state. It forwards a user tap on its own controls to SpotiDuck's own navigation or
// now-playing elements, and it shows the title and artist read from the existing now-playing bar.
// Updates are event-driven (MutationObserver, coalesced to one animation frame): there is no timer.
(function () {
  if (window.__melShell) return;
  if (!/(^|\.)spotify\.com$/.test(location.host)) return;
  var USER = '[data-testid="user-widget-link"],[data-testid="user-widget-avatar"]';
  var NAV = {
    home: '[data-testid="home-button"]',
    search: '[data-testid="search-icon"],[data-testid="search-input"]',
    library: 'a[href="/collection"],button[aria-label*="Your Library" i]'
  };
  // Candidates for opening the expanded player, most specific first. The first visible one wins; if none
  // is visible nothing happens, so no fake state is created.
  var OPEN = ['[data-testid="now-playing-widget"]', '[data-testid="cover-art-image"]', '[data-testid="now-playing-bar"]'];
  var BAR = '[data-testid="now-playing-bar"]';
  var dock = null, mini = null, queued = false, lastText = null;

  function logged() { return !!document.querySelector(USER); }
  function visibleEl(el) { var r = el.getBoundingClientRect(); return r.width > 0 && r.height > 0; }
  function firstVisible(sels) {
    for (var i = 0; i < sels.length; i++) {
      var el = document.querySelector(sels[i]);
      if (el && visibleEl(el)) return el;
    }
    return null;
  }
  function go(sel) { var el = document.querySelector(sel); if (el) el.click(); }
  function openPlayer() { var el = firstVisible(OPEN); if (el) el.click(); return !!el; }

  function build() {
    if (dock) return;
    dock = document.createElement('nav');
    dock.id = 'mel-dock';
    dock.setAttribute('aria-label', 'Navigation Melodix');
    [['home', 'Accueil'], ['search', 'Recherche'], ['library', 'Bibliothèque']].forEach(function (n) {
      var b = document.createElement('button');
      b.type = 'button';
      b.textContent = n[1];
      b.setAttribute('data-nav', n[0]);
      b.addEventListener('click', function () { go(NAV[n[0]]); });
      dock.appendChild(b);
    });
    mini = document.createElement('button');
    mini.id = 'mel-mini';
    mini.type = 'button';
    mini.setAttribute('aria-label', 'Ouvrir le lecteur');
    mini.addEventListener('click', openPlayer);
    document.body.appendChild(mini);
    document.body.appendChild(dock);
  }
  function setIfChanged(el, name, value) {
    if (value === null) { if (el.hasAttribute(name)) el.removeAttribute(name); }
    else if (el.getAttribute(name) !== value) el.setAttribute(name, value);
  }
  function refresh() {
    queued = false;
    if (!logged()) { if (dock) { dock.remove(); mini.remove(); dock = mini = null; lastText = null; } return; }
    build();
    var bar = document.querySelector(BAR);
    var lines = bar ? bar.innerText.split('\n').map(function (s) { return s.trim(); }).filter(Boolean) : [];
    var text = lines.length ? lines.slice(0, 2).join(' · ') : '';
    if (text !== lastText) { mini.textContent = text; lastText = text; }
    setIfChanged(mini, 'hidden', lines.length ? null : '');
    var path = location.pathname;
    var now = { home: path === '/' || path === '/home', search: path.indexOf('/search') === 0, library: path.indexOf('/collection') === 0 };
    dock.querySelectorAll('button').forEach(function (b) {
      setIfChanged(b, 'aria-current', now[b.getAttribute('data-nav')] ? 'page' : null);
    });
  }
  function schedule() {
    if (queued) return;
    queued = true;
    requestAnimationFrame(refresh);
  }
  new MutationObserver(schedule).observe(document.body, { childList: true, subtree: true, characterData: true });
  window.addEventListener('popstate', schedule);
  window.addEventListener('resize', schedule);
  window.__melShell = { version: 2, refresh: refresh, openPlayer: openPlayer };
  refresh();
})();
