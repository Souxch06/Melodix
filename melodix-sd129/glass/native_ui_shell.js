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
  // Route links only: Spotify's search icon and library button open an inline field or a side panel (seen on
  // Android: the search icon focused a field, raised the keyboard and left the URL on /).
  var NAV = {
    home: { sel: 'a[href="/"]', path: '/' },
    search: { sel: 'a[href="/search"]', path: '/search' },
    library: { sel: 'a[href="/collection"]', path: '/collection' }
  };
  var OPEN = ['[data-testid="now-playing-widget"]', '[data-testid="cover-art-image"]', '[data-testid="now-playing-bar"]'];
  var BAR = '[data-testid="now-playing-bar"]';
  var LINKS = 'a[href*="/playlist/"],a[href*="/album/"],a[href*="/artist/"],a[href*="/show/"],a[href*="/episode/"]';
  var PLAY_ICON = 'M8 5v14l11-7z', PAUSE_ICON = 'M6 19h4V5H6zm8-14v14h4V5z';
  var miniOpen = null, miniPlay = null, miniBar = null, miniFill = null;
  var search = null, searchInput = null, lastSearchSig = null, results = null, lastResultsSig = null;
  var settingsView = null, settingsOpen = false, lastSettingsSig = null;
  var libView = null, libOpen = false, libTab = 'playlists', lastLibSig = null, detail = null, lastDetailSig = null;
  var dock = null, mini = null, home = null, queued = false, lastText = null, lastHomeSig = null;

  function visibleEl(el) { var r = el.getBoundingClientRect(); return r.width > 0 && r.height > 0; }
  function firstVisible(sels) {
    for (var i = 0; i < sels.length; i++) {
      var el = document.querySelector(sels[i]);
      if (el && visibleEl(el)) return el;
    }
    return null;
  }
  function svgIcon(d) {
    var svg = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
    svg.setAttribute('viewBox', '0 0 24 24');
    svg.setAttribute('aria-hidden', 'true');
    var path = document.createElementNS('http://www.w3.org/2000/svg', 'path');
    path.setAttribute('d', d);
    svg.appendChild(path);
    return svg;
  }
  // Spotify's progress slider: the same element SpotiDuck reads for window.position / window.duration.
  function range() { return document.querySelector('div[data-testid=playback-progressbar] input[type=range]'); }
  // Playing state as SpotiDuck sees it: its window.playing, else Spotify's play/pause button label.
  function isPlaying() {
    if (typeof window.playing === 'boolean') return window.playing;
    var pb = document.querySelector('button[data-testid="control-button-playpause"]');
    return !!pb && /pause/i.test(pb.getAttribute('aria-label') || '');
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
  function inShell(el) {
    return !!el.closest('#mel-home,#mel-search,#mel-results,#mel-library,#mel-detail,#mel-settings,#mel-dock,#mel-mini');
  }
  // Header shared by every Melodix page (Melodix Preview layout): optional back button, green logo, title.
  // The gear on the right is SpotiDuck's native Settings button, drawn above the WebView.
  function pageHeader(title, onBack) {
    var h = document.createElement('header');
    h.className = 'mel-page-head';
    if (onBack) {
      var b = document.createElement('button');
      b.type = 'button';
      b.className = 'mel-page-head__back';
      b.setAttribute('aria-label', 'Retour');
      b.appendChild(svgIcon('M20 11H7.83l5.59-5.59L12 4l-8 8 8 8 1.41-1.41L7.83 13H20z'));
      b.addEventListener('click', onBack);
      h.appendChild(b);
    }
    var logo = document.createElement('span');
    logo.className = 'mel-logo';
    logo.setAttribute('aria-hidden', 'true');
    var t = document.createElement('h1');
    t.className = 'mel-page-head__title';
    t.textContent = title;
    h.appendChild(logo);
    h.appendChild(t);
    return h;
  }
  function shelves(skipTrackLists) {
    var out = [], seen = {};
    var main = document.querySelector('main') || document.body;
    var secs = main.querySelectorAll('section');
    for (var s = 0; s < secs.length && out.length < 12; s++) {
      var sec = secs[s];
      if (inShell(sec)) continue;
      if (skipTrackLists && sec.querySelector('[data-testid="tracklist-row"]')) continue;
      var h = sec.querySelector('h2,[role="heading"]');
      // Untitled Spotify shelf: "Sélections Spotify", the label Melodix Preview gives it.
      var title = ((h && h.textContent) || sec.getAttribute('aria-label') || '').replace(/\s+/g, ' ').trim() || 'Sélections Spotify';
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
    root.appendChild(pageHeader('Accueil'));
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
      root.appendChild(UI.section({ title: g.title }, g.items.map(function (x) {
        return UI.card({ title: x.name, sub: (x.artists || []).join(', '), art: x.image,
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
  // Glass Search page on /search: a field that runs Spotify's own search (route /search/<query>, whose results
  // page Spotify renders, errors included) and Spotify's browse categories read from the page.
  var SEARCH_ICON = 'M15.5 14h-.79l-.28-.27A6.47 6.47 0 0 0 16 9.5 6.5 6.5 0 1 0 9.5 16c1.61 0 3.09-.59 4.23-1.57l.27.28v.79l5 4.99L20.49 19zm-6 0C7.01 14 5 11.99 5 9.5S7.01 5 9.5 5 14 7.01 14 9.5 11.99 14 9.5 14';
  function searchButton() {
    var b = document.createElement('button');
    b.type = 'submit';
    b.className = 'mel-search__go';
    b.setAttribute('aria-label', 'Lancer la recherche');
    b.appendChild(svgIcon(SEARCH_ICON));
    return b;
  }
  function onSearchHome() { return location.pathname === '/search' || location.pathname === '/search/'; }
  function buildSearch() {
    var root = document.createElement('div');
    root.id = 'mel-search';
    root.setAttribute('role', 'region');
    root.setAttribute('aria-label', 'Recherche Melodix');
    root.hidden = true;
    var head = pageHeader('Rechercher');
    var form = document.createElement('form');
    form.className = 'mel-search__form';
    form.setAttribute('aria-label', 'Recherche Spotify');  // no role=search: SpotiDuck's css shifts form[role=search] by 48px
    searchInput = document.createElement('input');
    searchInput.type = 'search';
    searchInput.className = 'mel-search__input';
    searchInput.placeholder = 'Que souhaitez-vous écouter ?';
    searchInput.setAttribute('aria-label', 'Rechercher sur Spotify');
    searchInput.setAttribute('enterkeyhint', 'search');
    form.appendChild(searchInput);
    form.appendChild(searchButton());
    form.addEventListener('submit', function (e) {
      e.preventDefault();
      var q = searchInput.value.trim();
      if (!q) return;
      searchInput.blur();
      navigate('/search/' + encodeURIComponent(q));
    });
    var grid = document.createElement('div');
    grid.className = 'mel-search__body';
    root.appendChild(head);
    root.appendChild(form);
    root.appendChild(grid);
    return root;
  }
  // The colour Spotify paints a browse card with: the first opaque background on the link, inside it, or on a
  // close ancestor below the page containers (main, section, anything taller than a card). Empty when none.
  function cardColor(a) {
    var cands = [a].concat(Array.prototype.slice.call(a.querySelectorAll('*'), 0, 12));
    for (var n = a.parentElement, k = 0; n && k < 5; n = n.parentElement, k++) {
      if (/^(MAIN|SECTION|BODY|HTML)$/.test(n.tagName) || n.getBoundingClientRect().height > 320) break;
      cands.push(n);
    }
    for (var i = 0; i < cands.length; i++) {
      var bg = getComputedStyle(cands[i]).backgroundColor;
      var m = /rgba?\(([\d.]+), ([\d.]+), ([\d.]+)(?:, ([\d.]+))?\)/.exec(bg || '');
      if (m && (m[4] === undefined || +m[4] > 0.5)) return 'rgb(' + m[1] + ', ' + m[2] + ', ' + m[3] + ')';
    }
    return '';
  }
  function categories() {
    var out = [], seen = {};
    var links = document.querySelectorAll('main a[href^="/genre/"], main a[href^="/section/"]');
    for (var i = 0; i < links.length && out.length < 40; i++) {
      var a = links[i], href = a.getAttribute('href');
      if (seen[href] || (search && search.contains(a))) continue;
      var name = (a.textContent || a.getAttribute('aria-label') || '').replace(/\s+/g, ' ').trim();
      if (!name) continue;
      seen[href] = 1;
      out.push({ name: name.slice(0, 40), href: href, link: a, color: cardColor(a) });
    }
    return out;
  }
  function renderSearch(cats) {
    var body = search.querySelector('.mel-search__body');
    var nodes = [];
    if (cats.length) {
      var h = document.createElement('h2');
      h.className = 'mel-search__heading';
      h.textContent = 'Parcourir tout';
      var grid = document.createElement('div');
      grid.className = 'mel-search__grid';
      cats.forEach(function (c) {
        var b = document.createElement('button');
        b.type = 'button';
        b.className = 'mel-search__cat';
        if (c.color) b.style.backgroundColor = c.color;
        b.textContent = c.name;
        b.addEventListener('click', function () { if (c.link.isConnected) c.link.click(); else navigate(c.href); });
        grid.appendChild(b);
      });
      nodes = [h, grid];
    } else {
      var e = document.createElement('p');
      e.className = 'mel-empty';
      e.textContent = 'Les catégories Spotify ne sont pas encore chargées.';
      nodes = [e];
    }
    body.replaceChildren.apply(body, nodes);
  }
  // Glass results page on /search/<query>: Spotify's own results (its song rows and result sections) shown in
  // Glass; taps use Spotify's links and play buttons. When Spotify shows nothing readable (no result, an error,
  // a sign-in wall) the overlay steps aside so Spotify's page and message stay visible.
  function resultsQuery() {
    var m = /^\/search\/([^/]+)\/?$/.exec(location.pathname);
    if (!m) return null;
    try { return decodeURIComponent(m[1]); } catch (e) { return m[1]; }
  }
  function trackRows(limit) {
    var out = [];
    limit = limit || 10;
    var rows = (document.querySelector('main') || document.body).querySelectorAll('[data-testid="tracklist-row"]');
    for (var i = 0; i < rows.length && out.length < limit; i++) {
      var row = rows[i];
      if (inShell(row)) continue;
      var t = row.querySelector('a[href*="/track/"]');
      var title = ((t && t.textContent) || '').replace(/\s+/g, ' ').trim();
      if (!title) continue;
      var artists = Array.prototype.map.call(row.querySelectorAll('a[href*="/artist/"]'), function (x) { return x.textContent.trim(); }).filter(Boolean);
      var img = row.querySelector('img');
      var play = row.querySelector('button[data-testid="play-button"]') || row.querySelector('button[aria-label]');
      out.push({ title: title, sub: artists.join(', '), art: img ? (img.currentSrc || img.src || '') : '', link: t, play: play, row: row });
    }
    return out;
  }
  function buildResults() {
    var root = document.createElement('div');
    root.id = 'mel-results';
    root.setAttribute('role', 'region');
    root.setAttribute('aria-label', 'Résultats Melodix');
    root.hidden = true;
    return root;
  }
  function renderResults(q, rows, sh) {
    var nodes = [];
    nodes.push(pageHeader('Rechercher', function () { navigate('/search'); }));
    var form = document.createElement('form');
    form.className = 'mel-search__form';
    form.setAttribute('aria-label', 'Recherche Spotify');
    var input = document.createElement('input');
    input.type = 'search';
    input.className = 'mel-search__input';
    input.value = q;
    input.setAttribute('aria-label', 'Rechercher sur Spotify');
    input.setAttribute('enterkeyhint', 'search');
    form.appendChild(input);
    form.appendChild(searchButton());
    form.addEventListener('submit', function (e) {
      e.preventDefault();
      var v = input.value.trim();
      if (v && v !== q) { input.blur(); navigate('/search/' + encodeURIComponent(v)); }
    });
    nodes.push(form);
    if (rows.length) {
      nodes.push(UI.section({ title: 'Titres', list: true }, rows.map(function (r) {
        return UI.row({ title: r.title, sub: r.sub, art: r.art, onClick: function () {
          // Spotify's own play button on its row when it has one, otherwise its track link.
          if (r.play && r.play.isConnected) r.play.click(); else if (r.link.isConnected) r.link.click();
        } });
      })));
    }
    sh.forEach(function (s) {
      nodes.push(UI.section({ title: s.title }, s.items.map(function (it) {
        return UI.card({ title: it.title || subtitleOf(it), sub: it.title ? subtitleOf(it) : '', art: it.art,
          onClick: function () { if (it.link.isConnected) it.link.click(); else navigate(it.href); } });
      })));
    });
    results.replaceChildren.apply(results, nodes);
  }
  // Glass Library: SpotiDuck's own library cache (window.mediaLib) by category, like Melodix Preview. Opened by
  // the dock; logged in, Spotify's /collection is opened underneath too. Logged out it says so (no invented data).
  var LIB_TABS = [['playlists', 'Playlists'], ['albums', 'Albums'], ['artists', 'Artistes'], ['podcasts', 'Podcasts']];
  function buildPage(id, label) {
    var root = document.createElement('div');
    root.id = id;
    root.className = 'mel-page';
    root.setAttribute('role', 'region');
    root.setAttribute('aria-label', label);
    root.hidden = true;
    return root;
  }
  function renderLibrary() {
    var user = document.querySelector('[data-testid="user-widget-link"],[data-testid="user-widget-avatar"]');
    var lib = window.mediaLib;
    var nodes = [pageHeader('Votre bibliothèque')];
    var chips = document.createElement('div');
    chips.className = 'mel-chips';
    LIB_TABS.forEach(function (t) {
      var c = document.createElement('button');
      c.type = 'button';
      c.className = 'mel-chip';
      c.textContent = t[1];
      if (t[0] === libTab) c.setAttribute('aria-pressed', 'true');
      c.addEventListener('click', function () { libTab = t[0]; lastLibSig = null; schedule(); });
      chips.appendChild(c);
    });
    nodes.push(chips);
    var list = lib && Array.isArray(lib[libTab]) ? lib[libTab].filter(function (x) { return x && x.name && uriToPath(x.id); }) : [];
    if (list.length) {
      var title = LIB_TABS.filter(function (t) { return t[0] === libTab; })[0][1];
      nodes.push(UI.section({ title: title, list: true }, list.slice(0, 80).map(function (x) {
        return UI.row({ title: x.name, sub: (x.artists || []).join(', '), art: x.image,
          onClick: function () { libOpen = false; navigate(uriToPath(x.id)); } });
      })));
    } else {
      var e = document.createElement('p');
      e.className = 'mel-empty';
      e.textContent = !user ? 'Connectez-vous à Spotify pour voir votre bibliothèque.'
        : !lib ? 'Votre bibliothèque Spotify n’est pas encore chargée.' : 'Rien dans cette catégorie pour l’instant.';
      nodes.push(e);
      var login = document.querySelector('[data-testid="login-button"]');
      if (!user && login) {
        var b = document.createElement('button');
        b.type = 'button';
        b.className = 'mel-login';
        b.textContent = 'Se connecter';
        b.addEventListener('click', function () { login.click(); });
        nodes.push(b);
      }
    }
    var scroll = libView.scrollTop;
    libView.replaceChildren.apply(libView, nodes);
    libView.scrollTop = scroll;
  }
  // Glass playlist / album page over Spotify's own page: its title, cover and track rows; play and shuffle are
  // Spotify's own action-bar buttons. Without readable rows the overlay steps aside (Spotify page, errors visible).
  function detailKind() { var m = /^\/(playlist|album)\/[A-Za-z0-9]+\/?$/.exec(location.pathname); return m ? m[1] : null; }
  function actionButton(re) {
    var bar = document.querySelector('main [data-testid="action-bar-row"]') || document.querySelector('main');
    if (!bar) return null;
    var bs = bar.querySelectorAll('button');
    for (var i = 0; i < bs.length; i++) if (!inShell(bs[i]) && re.test(bs[i].getAttribute('aria-label') || bs[i].getAttribute('data-testid') || '')) return bs[i];
    return null;
  }
  function renderDetail(kind, title, cover, rows) {
    var nodes = [pageHeader(title, function () { history.back(); })];
    var hero = document.createElement('div');
    hero.className = 'mel-detail__hero';
    var art = document.createElement('div');
    art.className = 'mel-detail__art';
    if (cover) art.style.backgroundImage = 'url("' + cover.replace(/"/g, '') + '")';
    else art.textContent = kind === 'album' ? 'ALBUM' : 'PLAYLIST';
    hero.appendChild(art);
    nodes.push(hero);
    var info = document.createElement('div');
    info.className = 'mel-detail__info';
    var h = document.createElement('h2');
    h.className = 'mel-detail__title';
    h.textContent = title;
    var meta = document.createElement('p');
    meta.className = 'mel-detail__meta';
    meta.textContent = rows.length + (rows.length > 1 ? ' titres' : ' titre');
    var actions = document.createElement('div');
    actions.className = 'mel-detail__actions';
    var shuffle = actionButton(/shuffle|aléatoire/i), play = actionButton(/^play-button$|^play|^lire/i);
    if (shuffle) {
      var sb = document.createElement('button');
      sb.type = 'button';
      sb.className = 'mel-detail__btn';
      sb.setAttribute('aria-label', 'Lecture aléatoire');
      sb.appendChild(svgIcon('M10.59 9.17 5.41 4 4 5.41l5.17 5.17zM14.5 4l2.04 2.04L4 18.59 5.41 20 17.96 7.46 20 9.5V4zm.33 9.41-1.41 1.41 3.13 3.13L14.5 20H20v-5.5l-2.04 2.04z'));
      sb.addEventListener('click', function () { if (shuffle.isConnected) shuffle.click(); });
      actions.appendChild(sb);
    }
    if (play) {
      var pb = document.createElement('button');
      pb.type = 'button';
      pb.className = 'mel-detail__btn mel-detail__btn--play';
      pb.setAttribute('aria-label', 'Lecture');
      pb.appendChild(svgIcon(PLAY_ICON));
      pb.addEventListener('click', function () { if (play.isConnected) play.click(); });
      actions.appendChild(pb);
    }
    info.appendChild(h);
    info.appendChild(meta);
    info.appendChild(actions);
    nodes.push(info);
    nodes.push(UI.section({ title: '', list: true }, rows.map(function (r, i) {
      var row = UI.row({ title: r.title, sub: r.sub, art: r.art, meta: String(i + 1), onClick: function () {
        if (r.play && r.play.isConnected) r.play.click(); else if (r.link.isConnected) r.link.click();
      } });
      row.classList.add('mel-row--numbered');
      return row;
    })));
    var scroll = detail.scrollTop;
    detail.replaceChildren.apply(detail, nodes);
    detail.scrollTop = scroll;
  }
  // Melodix Paramètres (Melodix Preview page): opened by the native gear on open.spotify.com. Every value is read
  // from Spotify's page or SpotiDuck's state; actions use Spotify's own buttons or SpotiDuck's existing commands.
  // The gear again (URL #mel-settings) opens SpotiDuck's native settings for the advanced options.
  function setSettingsHash(on) {
    var url = location.pathname + location.search + (on ? '#mel-settings' : '');
    if ((location.hash === '#mel-settings') !== on) history.replaceState(history.state, '', url);
  }
  function openSettings() { settingsOpen = true; libOpen = false; lastSettingsSig = null; setSettingsHash(true); schedule(); return true; }
  function closeSettings() { settingsOpen = false; setSettingsHash(false); schedule(); }
  // ---- Melodix Paramètres, ported from Melodix Preview 1022526 (assets/native_ui_shell.js buildSpotifySettingsRows,
  // getMelodixSettingsState, __sfToggleSpotifySetting; drawn like GlassScreenStyler.settings/styleSettingRow).
  // SD129 mapping: libraryV3 = SpotiDuck window.checkMediaLib / window.mediaLib; nativeLogout does not exist in
  // 1.2.9, so sign-out points to SpotiDuck's settings (the gear). Values are read, never invented.
  function userWidget() { return document.querySelector('[data-testid="user-widget-link"],[data-testid="user-widget-avatar"]'); }
  var SETTINGS_STORAGE_KEY = 'melodix_spotify_settings_v1';
  function getMelodixSettingsState() {
    var config = window.SF_CONFIG || {};
    var state = { autoplay: config.autoPlayMode !== 'disabled', canvas: config.isCanvasDisabled !== true, bg_audio: window.__sfBackgroundAudioEnabled !== false };
    try {
      var raw = window.localStorage ? window.localStorage.getItem(SETTINGS_STORAGE_KEY) : null, parsed = raw ? JSON.parse(raw) : null;
      if (parsed && typeof parsed === 'object') {
        if (typeof parsed.autoplay === 'boolean') state.autoplay = parsed.autoplay;
        if (typeof parsed.canvas === 'boolean') state.canvas = parsed.canvas;
        if (typeof parsed.bg_audio === 'boolean') state.bg_audio = parsed.bg_audio;
      }
    } catch (e) { /* storage unavailable: live SpotiDuck values are shown */ }
    return state;
  }
  function saveMelodixSettingsState(state) {
    try {
      if (window.localStorage) window.localStorage.setItem(SETTINGS_STORAGE_KEY, JSON.stringify({ autoplay: !!state.autoplay, canvas: !!state.canvas, bg_audio: !!state.bg_audio }));
    } catch (e) { /* not persisted; the change still applies to this session */ }
  }
  function applyCanvas(on) {
    if (window.SF_CONFIG) window.SF_CONFIG.isCanvasDisabled = !on;
    if (document.body) document.body.classList.toggle('sf-hide-canvas', !on);
    if (window.AndBridge && typeof window.AndBridge.setCanvasDisabled === 'function') window.AndBridge.setCanvasDisabled(!on);
  }
  function toggleLocalSetting(key) {
    var local = getMelodixSettingsState();
    if (key === 'autoplay') { local.autoplay = !local.autoplay; if (window.SF_CONFIG) window.SF_CONFIG.autoPlayMode = local.autoplay ? 'permanent' : 'disabled'; }
    else if (key === 'canvas') { local.canvas = !local.canvas; applyCanvas(local.canvas); }
    saveMelodixSettingsState(local);
  }
  function readSpotifyPlaybackControl(testId) {
    var button = document.querySelector('button[data-testid="' + testId + '"]');
    if (!button) return null;
    var value = button.getAttribute('aria-checked');
    if (value === 'true') return { button: button, enabled: true };
    if (value === 'false') return { button: button, enabled: false };
    if (testId === 'control-button-repeat' && value === 'mixed') return { button: button, enabled: true };
    return null;
  }
  function libraryProvesSession() { return !!(window.mediaLib && userWidget()); }
  function detectSpotifyProfile() {
    if (!libraryProvesSession()) return { name: '' };
    var w = document.querySelector('button[data-testid="user-widget-link"], a[data-testid="user-widget-link"]');
    var name = w ? (w.getAttribute('aria-label') || w.getAttribute('title') || '').trim() : '';
    if (!name && w) { var fig = w.querySelector('[data-testid="user-widget-name"], figure[title]'); if (fig) name = (fig.getAttribute('title') || fig.textContent || '').trim(); }
    return { name: name };
  }
  function settingsRows() {
    var local = getMelodixSettingsState(), sessionProven = libraryProvesSession(), user = userWidget();
    var shuffle = readSpotifyPlaybackControl('control-button-shuffle'), repeat = readSpotifyPlaybackControl('control-button-repeat');
    var status = window.mediaLib ? 'ready' : user ? 'loading' : 'pending';
    var refreshAvailable = !!user && typeof window.checkMediaLib === 'function';
    var profile = detectSpotifyProfile(), login = document.querySelector('[data-testid="login-button"]');
    var openLogin = login ? function () { closeSettings(); login.click(); } : null;
    var connectionSubtitle, connectionValue, connectionAction = null;
    if (sessionProven) { connectionSubtitle = 'Bibliothèque vérifiée ; identité du compte non vérifiée.'; connectionValue = 'Accès vérifié'; }
    else if (user) { connectionSubtitle = 'Vérification de la session en cours…'; connectionValue = 'Vérification…'; }
    else { connectionSubtitle = 'Session Spotify non vérifiée sur cet appareil.'; connectionValue = 'Se connecter'; connectionAction = openLogin; }
    var counts = window.mediaLib ? LIB_TABS.map(function (t) { return t[1] + ' ' + ((window.mediaLib[t[0]] || []).length); }).join(', ') : '';
    return [
      { section: 'Compte et connexion', title: 'État de la connexion Spotify', subtitle: connectionSubtitle, value: connectionValue, action: connectionAction },
      { section: 'Compte et connexion', title: profile.name || 'Compte non identifié', subtitle: profile.name ? 'Nom lu sur Spotify ; identité non vérifiée.' : 'Identité non vérifiée ; aucune donnée n’est inventée.', value: 'Non confirmé' },
      sessionProven
        ? { section: 'Compte et connexion', title: 'Se déconnecter de Spotify', subtitle: 'Dans cette version, la déconnexion et les profils se gèrent dans les réglages SpotiDuck : touchez l’engrenage en haut à droite.', value: 'Engrenage ⚙' }
        : { section: 'Compte et connexion', title: 'Se connecter à Spotify', subtitle: 'Ouvre la page de connexion officielle Spotify dans la WebView.', value: 'Se connecter', action: openLogin },
      { section: 'Compte et connexion', title: 'Autorisations', subtitle: sessionProven ? 'Accès bibliothèque vérifié par libraryV3 ; identité et autorisations non vérifiées.' : 'Accès bibliothèque, identité et autorisations non vérifiés.', value: sessionProven ? 'Bibliothèque vérifiée' : 'Aucune confirmée' },
      { section: 'Préférences de lecture', title: 'Lecture automatique après un titre', subtitle: 'Préférence locale Melodix; ce n’est pas un réglage du compte Spotify.', value: local.autoplay ? 'ON' : 'OFF', action: function () { toggleLocalSetting('autoplay'); } },
      { section: 'Préférences de lecture', title: 'Visuels Canvas', subtitle: 'Préférence locale d’affichage Melodix.', value: local.canvas ? 'ON' : 'OFF', action: function () { toggleLocalSetting('canvas'); } },
      // SD129: SpotiDuck itself keeps the device awake while playing (manageTSleep on every play state), so a
      // Melodix switch would be overridden at the next play/pause; the row states that instead of faking a toggle.
      { section: 'Préférences de lecture', title: 'Maintenir l’audio en arrière-plan', subtitle: 'Géré par le moteur SpotiDuck : la veille est maintenue pendant la lecture.', value: 'Géré par SpotiDuck' },
      { section: 'Apparence et thème', title: 'Thème actuel', subtitle: 'Identité sombre avec accent vert émeraude, définie par le thème en cours de l’application.', value: 'Sombre' },
      { section: 'Notifications', title: 'Notifications de Melodix', subtitle: 'L’autorisation se gère dans les réglages système Android de l’application (POST_NOTIFICATIONS déclaré).', value: 'Réglages système' },
      { section: 'Spotify', title: 'État de libraryV3', subtitle: status === 'ready' ? 'Bibliothèque reçue par SpotiDuck : ' + counts + '.' : status === 'loading' ? 'Chargement de la bibliothèque par SpotiDuck.' : 'Aucune session : bibliothèque non demandée.',
        value: status === 'ready' ? 'Résultat reçu' : status === 'loading' ? 'Chargement' : 'À vérifier', action: refreshAvailable ? function () { window.checkMediaLib(true); } : null },
      { section: 'Spotify', title: 'Rechercher sur Spotify', subtitle: 'Ouvre la recherche Spotify dans le lecteur — utilisable même si la bibliothèque n’est pas confirmée.', value: 'Ouvrir', action: function () { closeSettings(); navigate('/search'); } },
      { section: 'Spotify', title: 'Compte Spotify en ligne', subtitle: 'Ouvre la page compte Spotify dans le lecteur : réglages du compte, qualité audio et confidentialité gérés par Spotify.', value: 'Ouvrir', action: function () { closeSettings(); location.assign('https://www.spotify.com/account/overview/'); } },
      { section: 'Spotify', title: 'Actualiser la bibliothèque', subtitle: refreshAvailable ? 'Relancer libraryV3; le résultat ne sera confirmé qu’après sa réponse.' : 'Disponible après validation de la session Spotify.',
        value: refreshAvailable ? 'Actualiser' : 'Indisponible', action: refreshAvailable ? function () { window.checkMediaLib(true); } : null },
      { section: 'Spotify', title: 'Lecture aléatoire', subtitle: shuffle ? 'État lu depuis le contrôle Spotify du lecteur.' : 'Contrôle Spotify indisponible sur cette page.', value: shuffle ? (shuffle.enabled ? 'ON' : 'OFF') : 'Indisponible', action: shuffle ? function () { shuffle.button.click(); } : null },
      { section: 'Spotify', title: 'Répétition', subtitle: repeat ? 'État lu depuis le contrôle Spotify du lecteur.' : 'Contrôle Spotify indisponible sur cette page.', value: repeat ? (repeat.enabled ? 'ON' : 'OFF') : 'Indisponible', action: repeat ? function () { repeat.button.click(); } : null },
      { section: 'Spotify', title: 'Autres réglages Spotify', subtitle: 'Qualité audio, normalisation, économie de données, gapless et contrôle du contenu explicite ne sont pas exposés par cette intégration.', value: 'Non implémenté' },
      { section: 'Spotify', title: 'Diagnostic interne', subtitle: 'session=' + (user ? 'widget' : 'aucune') + ' statut=' + status + ' bibliothèque=' + (window.mediaLib ? 'chargée' : 'non chargée'), value: 'Interne' }
    ];
  }
  // GlassScreenStyler.glyph: the round icon of each row.
  function settingGlyph(label) {
    var s = label.toLowerCase();
    if (s.indexOf('compte') >= 0 || s.indexOf('profil') >= 0) return '◉';
    if (s.indexOf('qualité') >= 0 || s.indexOf('volume') >= 0 || s.indexOf('audio') >= 0) return '♫';
    if (s.indexOf('lecture') >= 0 || s.indexOf('shuffle') >= 0 || s.indexOf('aléatoire') >= 0 || s.indexOf('répét') >= 0) return '▶';
    if (s.indexOf('cache') >= 0 || s.indexOf('stockage') >= 0 || s.indexOf('bibliothèque') >= 0) return '▦';
    if (s.indexOf('déconnexion') >= 0) return '↗';
    if (s.indexOf('melodix') >= 0) return 'M';
    return '✦';
  }
  function renderSettings() {
    var nodes = [pageHeader('Paramètres', closeSettings)];
    var list = document.createElement('div');
    list.className = 'mel-settings';
    var hero = document.createElement('div');
    hero.className = 'mel-settings__hero';
    hero.innerHTML = '<p class="mel-settings__kicker">MELODIX  •  PARAMÈTRES</p><h2 class="mel-settings__claim">Votre musique,<br>à votre façon.</h2><p class="mel-settings__lead">Personnalisez votre expérience.</p>';
    list.appendChild(hero);
    var current = null;
    settingsRows().forEach(function (r) {
      if (r.section !== current) {
        current = r.section;
        var h = document.createElement('h3');
        h.className = 'mel-settings__section';
        h.textContent = r.section.toUpperCase();
        list.appendChild(h);
      }
      var row = document.createElement(r.action ? 'button' : 'div');
      row.className = 'mel-settings__row';
      if (r.action) {
        row.type = 'button';
        row.addEventListener('click', function (e) { r.action(e); lastSettingsSig = null; schedule(); });
      }
      var icon = document.createElement('span');
      icon.className = 'mel-settings__icon';
      icon.setAttribute('aria-hidden', 'true');
      icon.textContent = settingGlyph(r.title);
      var text = document.createElement('span');
      text.className = 'mel-settings__text';
      var t = document.createElement('span'); t.className = 'mel-settings__title'; t.textContent = r.title;
      var sub = document.createElement('span'); sub.className = 'mel-settings__sub'; sub.textContent = r.subtitle;
      text.appendChild(t); text.appendChild(sub);
      var v = document.createElement('span');
      v.className = 'mel-settings__value';
      v.setAttribute('data-state', /^on$/i.test(r.value) ? 'on' : /^indisponible$/i.test(r.value) ? 'unavailable' : 'neutral');
      v.textContent = r.value;
      row.appendChild(icon); row.appendChild(text); row.appendChild(v);
      list.appendChild(row);
    });
    nodes.push(list);
    var scroll = settingsView.scrollTop;
    settingsView.replaceChildren.apply(settingsView, nodes);
    settingsView.scrollTop = scroll;
  }
  function build() {
    if (dock) return;
    home = document.createElement('div');
    home.id = 'mel-home';
    home.setAttribute('role', 'region');
    home.setAttribute('aria-label', 'Accueil Melodix');
    search = buildSearch();
    results = buildResults();
    libView = buildPage('mel-library', 'Bibliothèque Melodix');
    detail = buildPage('mel-detail', 'Détail Melodix');
    settingsView = buildPage('mel-settings', 'Paramètres Melodix');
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
      b.addEventListener('click', function () {
        if (settingsOpen) closeSettings();
        if (n[0] === 'library') {
          libOpen = true; lastLibSig = null;
          // Logged in, Spotify's library page opens underneath; logged out Spotify would redirect it to the home.
          if (document.querySelector('[data-testid="user-widget-link"],[data-testid="user-widget-avatar"]')) navigate(NAV.library.path, NAV.library.sel);
          schedule();
          return;
        }
        libOpen = false;
        navigate(NAV[n[0]].path, NAV[n[0]].sel);
        schedule();
      });
      dock.appendChild(b);
    });
    mini = document.createElement('div');
    mini.id = 'mel-mini';
    mini.setAttribute('role', 'group');
    mini.setAttribute('aria-label', 'Lecture en cours');
    miniOpen = document.createElement('button');
    miniOpen.type = 'button';
    miniOpen.className = 'mel-mini__open';
    miniOpen.setAttribute('aria-label', 'Ouvrir le lecteur');
    miniOpen.addEventListener('click', function () { if (!mini.hasAttribute('data-idle')) openPlayer(); });
    var ctl = document.createElement('div');
    ctl.className = 'mel-mini__controls';
    // SpotiDuck's own playback commands (spotify_bridge.js); the shell never changes the playback state itself.
    [['prev', 'Précédent', 'M6 6h2v12H6zm3.5 6 8.5 6V6z', function (e) { if (window.actSkipBack) window.actSkipBack(e); }],
     ['play', 'Lecture', PLAY_ICON, function (e) { if (window.actPlayPause) window.actPlayPause(null, e); }],
     ['next', 'Suivant', 'M6 18l8.5-6L6 6zM16 6v12h2V6z', function (e) { if (window.actSkipForward) window.actSkipForward(e); }]
    ].forEach(function (c) {
      var b = document.createElement('button');
      b.type = 'button';
      b.className = 'mel-mini__btn mel-mini__btn--' + c[0];
      b.setAttribute('aria-label', c[1]);
      b.appendChild(svgIcon(c[2]));
      b.addEventListener('click', c[3]);
      ctl.appendChild(b);
      if (c[0] === 'play') miniPlay = b;
    });
    miniBar = document.createElement('div');
    miniBar.className = 'mel-mini__progress';
    miniBar.setAttribute('role', 'slider');
    miniBar.setAttribute('aria-label', 'Position de lecture');
    miniFill = document.createElement('div');
    miniFill.className = 'mel-mini__fill';
    miniBar.appendChild(miniFill);
    miniBar.addEventListener('click', function (e) {
      if (mini.hasAttribute('data-idle')) return;
      var r = range(), box = miniBar.getBoundingClientRect();
      if (!r || !window.actSeek || box.width <= 0) return;
      var max = +r.getAttribute('max') || 0;
      if (max > 0) window.actSeek(Math.round(Math.max(0, Math.min(1, (e.clientX - box.left) / box.width)) * max));
    });
    mini.appendChild(miniOpen);
    mini.appendChild(ctl);
    mini.appendChild(miniBar);
    document.body.appendChild(home);
    document.body.appendChild(search);
    document.body.appendChild(results);
    document.body.appendChild(libView);
    document.body.appendChild(detail);
    document.body.appendChild(settingsView);
    document.body.appendChild(mini);
    document.body.appendChild(dock);
    dock.addEventListener('pointerdown', releaseKeyboard, true);
    mini.addEventListener('pointerdown', releaseKeyboard, true);
  }
  function setAttr(el, name, value) {
    if (value === null) { if (el.hasAttribute(name)) el.removeAttribute(name); }
    else if (el.getAttribute(name) !== value) el.setAttribute(name, value);
  }
  function refresh() {
    queued = false;
    build();
    // Native Melodix UI present (it sets window.__melNativeUi): the web Glass layer steps aside entirely.
    if (window.__melNativeUi) {
      [home, search, results, libView, detail, settingsView, mini, dock].forEach(function (n) { if (n) setAttr(n, 'hidden', ''); });
      return;
    }
    // Only SpotiDuck's current track (window.track, the state it sends to MediaSession) shows the mini-player;
    // Spotify's logged-out bar is a promo and must not look like playback. Title, artist and cover come from the
    // same SpotiDuck state, falling back to Spotify's widget lines only while SpotiDuck has not filled them yet.
    var bar = document.querySelector(BAR), track = bar && bar.querySelector('[data-testid="now-playing-widget"]');
    var sdTitle = typeof window.track === 'string' ? window.track.trim() : '';
    var wl = track ? track.innerText.split('\n').map(function (s) { return s.trim(); }).filter(Boolean) : [];
    var lines = sdTitle ? [sdTitle, (typeof window.artist === 'string' && window.artist.trim()) || wl[1] || ''] : [];
    var img = track && track.querySelector('img');
    var cover = (typeof window.cover === 'string' && window.cover) || (img ? (img.currentSrc || img.src || '') : '');
    var idle = !lines.length;
    // No SpotiDuck track: an honest idle state (Melodix Preview shows the same card), never a pause icon.
    if (idle) { lines = ['Aucune lecture en cours', 'Choisissez un titre pour commencer']; cover = ''; }
    var text = (idle ? 'idle|' : '') + lines.join(' · ') + '|' + cover;
    if (text !== lastText) {
      lastText = text;
      var art = document.createElement('span');
      art.className = 'mel-mini__art' + (idle ? ' mel-logo' : '');
      if (cover) art.style.backgroundImage = 'url("' + cover.replace(/"/g, '') + '")';
      var t = document.createElement('span');
      t.className = 'mel-mini__text';
      var ti = document.createElement('span'); ti.className = 'mel-mini__title'; ti.textContent = lines[0] || '';
      var ar = document.createElement('span'); ar.className = 'mel-mini__artist'; ar.textContent = lines[1] || '';
      t.appendChild(ti); t.appendChild(ar);
      miniOpen.replaceChildren(art, t);
    }
    setAttr(mini, 'data-idle', idle ? 'true' : null);
    mini.querySelectorAll('.mel-mini__btn').forEach(function (b) { b.disabled = idle; });
    var playing = !idle && isPlaying();
    if (miniPlay.getAttribute('data-state') !== (playing ? 'playing' : 'paused')) {
      miniPlay.setAttribute('data-state', playing ? 'playing' : 'paused');
      miniPlay.setAttribute('aria-label', playing ? 'Pause' : 'Lecture');
      miniPlay.replaceChildren(svgIcon(playing ? PAUSE_ICON : PLAY_ICON));
    }
    var r = idle ? null : range(), max = r ? +r.getAttribute('max') || 0 : 0, pos = r ? +r.getAttribute('value') || 0 : 0;
    var pct = max > 0 ? Math.max(0, Math.min(100, pos / max * 100)) : 0;
    var w = Math.round(pct * 100) / 100 + '%';
    if (miniFill.style.width !== w) miniFill.style.width = w;
    setAttr(miniBar, 'aria-valuenow', String(pos));
    setAttr(miniBar, 'aria-valuemax', String(max));
    setAttr(mini, 'hidden', null);
    var path = location.pathname;
    if (settingsOpen && location.hash !== '#mel-settings') settingsOpen = false;  // left by a Spotify navigation
    setAttr(settingsView, 'hidden', settingsOpen ? null : '');
    if (settingsOpen) {
      var ssig = JSON.stringify(settingsRows().map(function (r) { return [r.title, r.subtitle, r.value]; }));
      if (ssig !== lastSettingsSig) { lastSettingsSig = ssig; renderSettings(); }
    }
    var showLib = !settingsOpen && (libOpen || path.indexOf('/collection') === 0);
    // Paramètres is reached from the Home's gear: the Accueil tab stays active there.
    var now = settingsOpen ? { home: true } : { home: onHome() && !showLib, search: path.indexOf('/search') === 0 && !showLib, library: showLib };
    dock.querySelectorAll('button').forEach(function (b) { setAttr(b, 'aria-current', now[b.getAttribute('data-nav')] ? 'page' : null); });
    setAttr(home, 'hidden', onHome() && !showLib ? null : '');
    setAttr(search, 'hidden', onSearchHome() && !showLib ? null : '');
    setAttr(libView, 'hidden', showLib ? null : '');
    if (showLib) {
      var lsig = JSON.stringify([libTab, !!document.querySelector('[data-testid="user-widget-link"],[data-testid="user-widget-avatar"]'),
        window.mediaLib ? LIB_TABS.map(function (t) { return (window.mediaLib[t[0]] || []).length; }) : null]);
      if (lsig !== lastLibSig) { lastLibSig = lsig; renderLibrary(); }
    }
    var kind = showLib ? null : detailKind(), showDetail = false;
    if (kind) {
      var dt = document.querySelector('main h1');
      var dtitle = dt && !inShell(dt) ? dt.textContent.replace(/\s+/g, ' ').trim() : '';
      var drows = trackRows(60);
      showDetail = !!dtitle && drows.length > 0;
      if (showDetail) {
        var cimg = document.querySelector('main [data-testid="entity-image"] img') || document.querySelector('main section img');
        var dcover = cimg && !inShell(cimg) ? (cimg.currentSrc || cimg.src || '') : '';
        var dsig = JSON.stringify([kind, dtitle, dcover, drows.map(function (r) { return [r.title, r.sub]; })]);
        if (dsig !== lastDetailSig) { lastDetailSig = dsig; renderDetail(kind, dtitle, dcover, drows); }
      }
    }
    setAttr(detail, 'hidden', showDetail ? null : '');
    var q = showLib ? null : resultsQuery(), showResults = false;
    if (q !== null) {
      var rows = trackRows(), rsh = shelves(true);
      showResults = rows.length > 0 || rsh.length > 0;
      if (showResults) {
        releaseKeyboard();
        var rsig = JSON.stringify([q, rows.map(function (r) { return [r.title, r.sub, r.art]; }),
          rsh.map(function (x) { return [x.title, x.items.map(function (i) { return i.href; })]; })]);
        if (rsig !== lastResultsSig) { lastResultsSig = rsig; renderResults(q, rows, rsh); }
      }
    }
    setAttr(results, 'hidden', showResults ? null : '');
    if (onSearchHome()) {
      releaseKeyboard();  // Spotify's own field under the overlay; the Glass field is excluded
      var cats = categories(), csig = JSON.stringify(cats.map(function (c) { return [c.href, c.name, c.color]; }));
      if (csig !== lastSearchSig) { lastSearchSig = csig; renderSearch(cats); }
    }
    placeAboveKeyboard();
    if (onHome()) {
      // A Spotify field focused under the Home overlay cannot be seen, but would raise the keyboard over the dock.
      releaseKeyboard();
      var sh = shelves(), lib = library(), sig = signature(sh, lib);
      if (sig !== lastHomeSig) { lastHomeSig = sig; renderHome(sh, lib); }
    }
  }
  function schedule() { if (!queued) { queued = true; requestAnimationFrame(refresh); } }
  new MutationObserver(function (records) {
    // Ignore changes made inside the shell's own nodes.
    for (var i = 0; i < records.length; i++) {
      var t = records[i].target;
      var el = t.nodeType === 1 ? t : t.parentElement;
      if (!el || !inShell(el)) { schedule(); return; }
    }
  }).observe(document.body, { childList: true, subtree: true, characterData: true, attributes: true,
    attributeFilter: ['value', 'max', 'aria-label', 'aria-checked', 'src'] });
  // Keyboard: keep the dock and mini-player above the on-screen keyboard (visual viewport), and close the
  // keyboard (blur the focused field) when a dock or mini-player control is touched.
  function placeAboveKeyboard() {
    var vv = window.visualViewport;
    var kb = vv ? Math.max(0, Math.round(window.innerHeight - vv.height - vv.offsetTop)) : 0;
    var tf = kb > 0 ? 'translateY(-' + kb + 'px)' : '';
    if (dock && dock.style.transform !== tf) dock.style.transform = tf;
    if (mini && mini.style.transform !== tf) mini.style.transform = tf;
  }
  if (window.visualViewport) {
    window.visualViewport.addEventListener('resize', placeAboveKeyboard);
    window.visualViewport.addEventListener('scroll', placeAboveKeyboard);
  }
  function releaseKeyboard() {
    var f = document.activeElement;
    if (!f || f === document.body || !/^(INPUT|TEXTAREA)$/.test(f.tagName) || inShell(f)) return;
    // Android WebView can keep the keyboard up after a plain blur; a field that is briefly read-only makes the
    // IME close. The field's own read-only state is restored on the next frame.
    var was = f.readOnly;
    f.readOnly = true;
    f.blur();
    requestAnimationFrame(function () { f.readOnly = was; });
  }
  window.addEventListener('popstate', schedule);
  window.addEventListener('resize', schedule);
  // Saved Melodix preferences are applied again when the page loads (as Melodix Preview does).
  try {
    if (window.localStorage && window.localStorage.getItem(SETTINGS_STORAGE_KEY)) {
      var saved = getMelodixSettingsState();
      if (window.SF_CONFIG) window.SF_CONFIG.autoPlayMode = saved.autoplay ? 'permanent' : 'disabled';
      if (!saved.canvas) applyCanvas(false);
    }
  } catch (e) { /* storage unavailable: SpotiDuck's own settings stay in force */ }
  window.__melShell = { version: 8, refresh: refresh, openPlayer: openPlayer, navigate: navigate, openSettings: openSettings };
  refresh();
})();
