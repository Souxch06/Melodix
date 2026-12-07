// Melodix Glass shell, injected by i51.onPageFinished after playlist_sort.js.
// Read-only towards playback: it never clicks play, pause, skip or seek, and never writes window.playing
// or any SpotiDuck state. It only forwards a tap on its own navigation to SpotiDuck's navigation element,
// and shows the current title and artist read from the existing now-playing bar.
(function () {
  if (window.__melShell) return;
  if (!/(^|\.)spotify\.com$/.test(location.host)) return;
  var USER = '[data-testid="user-widget-link"],[data-testid="user-widget-avatar"]';
  var NAV = {
    home: '[data-testid="home-button"]',
    search: '[data-testid="search-icon"],[data-testid="search-input"]',
    library: 'a[href="/collection"],button[aria-label*="Your Library" i]'
  };
  var BAR = '[data-testid="now-playing-bar"]';
  var dock, mini;
  function logged() { return !!document.querySelector(USER); }
  function go(sel) { var el = document.querySelector(sel); if (el) el.click(); }
  function build() {
    if (dock) return;
    dock = document.createElement('nav');
    dock.id = 'mel-dock';
    dock.setAttribute('aria-label', 'Navigation Melodix');
    [['home', 'Accueil'], ['search', 'Recherche'], ['library', 'Bibliothèque']].forEach(function (n) {
      var b = document.createElement('button');
      b.type = 'button';
      b.textContent = n[1];
      b.addEventListener('click', function () { go(NAV[n[0]]); });
      dock.appendChild(b);
    });
    mini = document.createElement('button');
    mini.id = 'mel-mini';
    mini.type = 'button';
    mini.setAttribute('aria-label', 'Ouvrir le lecteur');
    mini.addEventListener('click', function () { go(BAR); });
    document.body.appendChild(mini);
    document.body.appendChild(dock);
  }
  function refresh() {
    if (!logged()) { if (dock) { dock.remove(); mini.remove(); dock = mini = null; } return; }
    build();
    var bar = document.querySelector(BAR);
    var lines = bar ? bar.innerText.split('\n').map(function (s) { return s.trim(); }).filter(Boolean) : [];
    mini.textContent = lines.length ? lines.slice(0, 2).join(' · ') : '';
    var path = location.pathname;
    var now = { home: path === '/' || path === '/home', search: path.indexOf('/search') === 0, library: path.indexOf('/collection') === 0 };
    dock.querySelectorAll('button').forEach(function (b, i) {
      var key = ['home', 'search', 'library'][i];
      if (now[key]) b.setAttribute('aria-current', 'page'); else b.removeAttribute('aria-current');
    });
    mini.hidden = !lines.length;
  }
  window.__melShell = { version: 1, refresh: refresh };
  setInterval(refresh, 1000);
  refresh();
})();
