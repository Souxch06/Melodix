// Melodix Glass shell, injected by i51.onPageFinished after playlist_sort.js (bundled after components.js).
// Read-only towards playback: it never clicks play, pause, skip or seek, and never writes window.playing or
// any SpotiDuck state. It reads the page (shelves, now-playing bar) and SpotiDuck's library cache
// (window.mediaLib), renders the Melodix Glass Home and navigation, and forwards user taps to Spotify's own
// links and buttons. Updates are event-driven (MutationObserver, one refresh per animation frame).
(function () {
  if (window.__melShell) return;
  if (location.host !== 'open.spotify.com') return;
  var UI = window.MelodixUi;
  if (!UI) return;
  var NAV = {
    home: { sel: '[data-testid="home-button"],a[href="/"]', path: '/' },
    search: { sel: 'a[href="/search"],[data-testid="search-icon"]', path: '/search' },
    library: { sel: 'a[href="/collection"],button[aria-label*="Your Library" i]', path: '/collection' }
  };
  var OPEN = ['[data-testid="now-playing-widget"]', '[data-testid="cover-art-image"]', '[data-testid="now-playing-bar"]'];
  var BAR = '[data-testid="now-playing-bar"]';
  var LINKS = 'a[href*="/playlist/"],a[href*="/album/"],a[href*="/artist/"],a[href*="/show/"],a[href*="/episode/"]';
  var dock = null, mini = null, home = null, queued = false, lastText = null, lastHomeSig = null;

  function visibleEl(el) { var r = el.getBoundingClientRect(); return r.width > 0 && r.height > 0; }
  function firstVisible(sels) {
    for (var i = 0; i < sels.length; i++) {
      var el = document.querySelector(sels[i]);
      if (el && visibleEl(el)) return el;
    }
    return null;
  }
  function onHome() { return location.pathname === '/' || location.pathname === '/home'; }
  // Navigation through Spotify's own router: click a matching link or button if the page has one,
  // otherwise push the path and notify the router with popstate (same as a back/forward navigation).
  function navigate(path, sel) {
    var el = sel ? firstVisible(sel.split(',')) : null;
    if (!el) el = document.querySelector('a[href="' + path + '"]');
    if (el) { el.click(); return; }
    if (location.pathname === path) return;
    history.pushState(history.state, '', path);
    window.dispatchEvent(new PopStateEvent('popstate', { state: history.state }));
  }
  function uriToPath(uri) {
    if (uri === 'spotify:collection:tracks') return '/collection/tracks';
    var m = /^spotify:(playlist|album|artist|show|episode):([A-Za-z0-9]+)$/.exec(uri || '');
    return m ? '/' + m[1] + '/' + m[2] : null;
  }
  function openPlayer() { var el = firstVisible(OPEN); if (el) el.click(); return !!el; }

  // Shelves as Spotify renders them on the home page: each <section> with a heading and media links.
  function shelves() {
    var out = [], seen = {};
    var main = document.querySelector('main') || document.body;
    var secs = main.querySelectorAll('section');
    for (var s = 0; s < secs.length && out.length < 12; s++) {
      var sec = secs[s];
      if (home && home.contains(sec)) continue;
      var h = sec.querySelector('h2,[role="heading"]');
      var title = ((h && h.textContent) || sec.getAttribute('aria-label') || '').replace(/\s+/g, ' ').trim();
      if (!title) continue;
      var items = [], links = sec.querySelectorAll(LINKS);
      for (var i = 0; i < links.length && items.length < 20; i++) {
        var a = links[i], href = a.getAttribute('href');
        if (!href || seen[href]) continue;
        seen[href] = 1;
        var card = a.closest('[data-encore-id="card"]') || a.closest('[role="group"]') || a.parentElement;
        var img = card && card.querySelector('img');
        var name = (a.textContent || a.getAttribute('aria-label') || '').replace(/\s+/g, ' ').trim();
        items.push({ title: name, href: href, link: a, card: card, art: img ? (img.currentSrc || img.src || '') : '' });
      }
      if (items.length) out.push({ title: title.slice(0, 80), items: items });
    }
    return out;
  }
  function library() {
    var lib = window.mediaLib, groups = [];
    if (!lib) return groups;
    [['playlists', 'Vos playlists'], ['albums', 'Albums'], ['artists', 'Artistes'], ['podcasts', 'Podcasts']].forEach(function (g) {
      var list = Array.isArray(lib[g[0]]) ? lib[g[0]] : [];
      var items = list.filter(function (x) { return x && x.name && uriToPath(x.id); }).slice(0, 20);
      if (items.length) groups.push({ title: g[1], items: items });
    });
    return groups;
  }
  function signature(sh, lib) {
    return JSON.stringify([sh.map(function (s) { return [s.title, s.items.map(function (i) { return i.href; })]; }),
      lib.map(function (g) { return [g.title, g.items.map(function (i) { return i.id; })]; })]);
  }
  function subtitleOf(item) {
    if (!item.card) return '';
    var lines = item.card.innerText.split('\n').map(function (x) { return x.trim(); }).filter(Boolean);
    for (var i = 0; i < lines.length; i++) if (lines[i] !== item.title) return lines[i].slice(0, 100);
    return '';
  }
  function renderHome(sh, lib) {
    var user = document.querySelector('[data-testid="user-widget-link"],[data-testid="user-widget-avatar"]');
    var name = user ? (user.getAttribute('aria-label') || '').trim() : '';
    var root = document.createElement('div');
    var head = UI.header({ title: 'Accueil', sub: null, initial: 'M' });
    var avatar = head.querySelector('.mel-header__avatar');
    if (avatar) { avatar.textContent = ''; avatar.classList.add('mel-logo'); avatar.setAttribute('aria-label', 'Melodix'); }
    root.appendChild(head);
    var hour = new Date().getHours(), greet = document.createElement('h2');
    greet.className = 'mel-greeting';
    greet.textContent = hour >= 5 && hour < 12 ? 'Bonjour' : hour >= 12 && hour < 18 ? 'Bon après-midi' : 'Bonsoir';
    root.appendChild(greet);
    var login = document.querySelector('[data-testid="login-button"]');
    if (login && !user) {
      var b = document.createElement('button');
      b.type = 'button';
      b.className = 'mel-login';
      b.textContent = 'Se connecter';
      b.addEventListener('click', function () { login.click(); });
      root.appendChild(b);
    }
    // Quick tiles: Liked Songs and the first playlists SpotiDuck already loaded (window.mediaLib); none when logged out.
    var pls = (lib[0] && lib[0].title === 'Vos playlists') ? lib[0].items : [];
    if (user || pls.length) {
      var quick = document.createElement('div');
      quick.className = 'mel-quick';
      var tiles = (user ? [{ name: 'Titres likés', liked: true, path: '/collection/tracks' }] : [])
        .concat(pls.slice(0, user ? 5 : 6).map(function (x) { return { name: x.name, image: x.image, path: uriToPath(x.id) }; }));
      tiles.forEach(function (t) {
        var q = document.createElement('button');
        q.type = 'button';
        q.className = 'mel-quick__tile';
        var art = document.createElement('span');
        art.className = 'mel-quick__art' + (t.liked ? ' mel-quick__art--liked' : '');
        if (t.image) art.style.backgroundImage = 'url("' + String(t.image).replace(/"/g, '') + '")';
        var label = document.createElement('span');
        label.className = 'mel-quick__name';
        label.textContent = t.name;
        q.appendChild(art); q.appendChild(label);
        q.addEventListener('click', function () { navigate(t.path); });
        quick.appendChild(q);
      });
      root.appendChild(quick);
    }
    if (sh.length) {
      var over = document.createElement('p');
      over.className = 'mel-overline';
      over.textContent = 'À découvrir sur Spotify';
      root.appendChild(over);
    }
    sh.forEach(function (s) {
      root.appendChild(UI.section({ title: s.title }, s.items.map(function (it) {
        return UI.card({ title: it.title || subtitleOf(it), sub: it.title ? subtitleOf(it) : '', art: it.art,
          onClick: function () { if (it.link.isConnected) it.link.click(); else navigate(it.href); } });
      })));
    });
    lib.forEach(function (g) {
      if (g.title === 'Vos playlists') g = { title: g.title, items: g.items.slice(user ? 5 : 6) };
      if (!g.items.length) return;
      root.appendChild(UI.section({ title: g.title, list: g.title === 'Vos playlists' }, g.items.map(function (x) {
        var make = g.title === 'Vos playlists' ? UI.row : UI.card;
        return make({ title: x.name, sub: (x.artists || []).join(', '), art: x.image,
          onClick: function () { navigate(uriToPath(x.id)); } });
      })));
    });
    if (!sh.length && !lib.length) {
      var e = document.createElement('p');
      e.className = 'mel-empty';
      e.textContent = 'Le contenu Spotify de l’accueil n’est pas encore chargé.';
      root.appendChild(e);
    }
    var scroll = home.scrollTop;
    home.replaceChildren.apply(home, Array.prototype.slice.call(root.childNodes));
    home.scrollTop = scroll;
  }
  function build() {
    if (dock) return;
    home = document.createElement('div');
    home.id = 'mel-home';
    home.setAttribute('role', 'region');
    home.setAttribute('aria-label', 'Accueil Melodix');
    dock = document.createElement('nav');
    dock.id = 'mel-dock';
    dock.setAttribute('aria-label', 'Navigation Melodix');
    var ICONS = {  // Material icons (Apache 2.0): home, search, library
      home: 'M10 20v-6h4v6h5v-8h3L12 3 2 12h3v8z',
      search: 'M15.5 14h-.79l-.28-.27A6.47 6.47 0 0 0 16 9.5 6.5 6.5 0 1 0 9.5 16c1.61 0 3.09-.59 4.23-1.57l.27.28v.79l5 4.99L20.49 19zm-6 0C7.01 14 5 11.99 5 9.5S7.01 5 9.5 5 14 7.01 14 9.5 11.99 14 9.5 14',
      library: 'M4 6H2v14c0 1.1.9 2 2 2h14v-2H4zm16-4H8c-1.1 0-2 .9-2 2v12c0 1.1.9 2 2 2h12c1.1 0 2-.9 2-2V4c0-1.1-.9-2-2-2m0 14H8V4h12z'
    };
    [['home', 'Accueil'], ['search', 'Rechercher'], ['library', 'Bibliothèque']].forEach(function (n) {
      var b = document.createElement('button');
      b.type = 'button';
      var svg = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
      svg.setAttribute('viewBox', '0 0 24 24');
      svg.setAttribute('aria-hidden', 'true');
      var path = document.createElementNS('http://www.w3.org/2000/svg', 'path');
      path.setAttribute('d', ICONS[n[0]]);
      svg.appendChild(path);
      var label = document.createElement('span');
      label.textContent = n[1];
      b.appendChild(svg);
      b.appendChild(label);
      b.setAttribute('data-nav', n[0]);
      b.addEventListener('click', function () { navigate(NAV[n[0]].path, NAV[n[0]].sel); });
      dock.appendChild(b);
    });
    mini = document.createElement('button');
    mini.id = 'mel-mini';
    mini.type = 'button';
    mini.setAttribute('aria-label', 'Ouvrir le lecteur');
    mini.addEventListener('click', openPlayer);
    document.body.appendChild(home);
    document.body.appendChild(mini);
    document.body.appendChild(dock);
  }
  function setAttr(el, name, value) {
    if (value === null) { if (el.hasAttribute(name)) el.removeAttribute(name); }
    else if (el.getAttribute(name) !== value) el.setAttribute(name, value);
  }
  function refresh() {
    queued = false;
    build();
    // Only a real current track (Spotify's now-playing widget) feeds the mini-player; the logged-out bar is a promo.
    var bar = document.querySelector(BAR), track = bar && bar.querySelector('[data-testid="now-playing-widget"]');
    var lines = track ? track.innerText.split('\n').map(function (s) { return s.trim(); }).filter(Boolean) : [];
    var img = track && track.querySelector('img');
    var cover = img ? (img.currentSrc || img.src || '') : '';
    var text = lines.length ? lines.slice(0, 2).join(' · ') + '|' + cover : '';
    if (text !== lastText) {
      lastText = text;
      var art = document.createElement('span');
      art.className = 'mel-mini__art';
      if (cover) art.style.backgroundImage = 'url("' + cover.replace(/"/g, '') + '")';
      var t = document.createElement('span');
      t.className = 'mel-mini__text';
      var ti = document.createElement('span'); ti.className = 'mel-mini__title'; ti.textContent = lines[0] || '';
      var ar = document.createElement('span'); ar.className = 'mel-mini__artist'; ar.textContent = lines[1] || '';
      t.appendChild(ti); t.appendChild(ar);
      mini.replaceChildren(art, t);
    }
    setAttr(mini, 'hidden', lines.length ? null : '');
    var path = location.pathname;
    var now = { home: onHome(), search: path.indexOf('/search') === 0, library: path.indexOf('/collection') === 0 };
    dock.querySelectorAll('button').forEach(function (b) { setAttr(b, 'aria-current', now[b.getAttribute('data-nav')] ? 'page' : null); });
    setAttr(home, 'hidden', onHome() ? null : '');
    if (onHome()) {
      // A Spotify field focused under the Home overlay cannot be seen, but would raise the keyboard over the dock.
      var f = document.activeElement;
      if (f && f !== document.body && /^(INPUT|TEXTAREA)$/.test(f.tagName) && !home.contains(f)) f.blur();
      var sh = shelves(), lib = library(), sig = signature(sh, lib);
      if (sig !== lastHomeSig) { lastHomeSig = sig; renderHome(sh, lib); }
    }
  }
  function schedule() { if (!queued) { queued = true; requestAnimationFrame(refresh); } }
  new MutationObserver(function (records) {
    // Ignore changes made inside the shell's own nodes.
    for (var i = 0; i < records.length; i++) {
      var t = records[i].target;
      if (!(home && home.contains(t)) && !(dock && dock.contains(t)) && !(mini && mini.contains(t))) { schedule(); return; }
    }
  }).observe(document.body, { childList: true, subtree: true, characterData: true });
  window.addEventListener('popstate', schedule);
  window.addEventListener('resize', schedule);
  window.__melShell = { version: 3, refresh: refresh, openPlayer: openPlayer, navigate: navigate };
  refresh();
})();
