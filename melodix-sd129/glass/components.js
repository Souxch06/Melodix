// Melodix Home components: plain DOM builders. They render only the data the caller passes (no Spotify data
// is read or invented here). Styles: section12.css in the Glass block. Names use the mel- prefix.
(function (global) {
  function el(tag, cls, text) {
    var n = document.createElement(tag);
    if (cls) n.className = cls;
    if (text !== undefined && text !== null) n.textContent = text;
    return n;
  }
  function art(url) {
    var a = el('div', 'mel-card__art');
    if (url) a.style.backgroundImage = 'url("' + String(url).replace(/"/g, '%22') + '")';
    return a;
  }
  var MelodixUi = {
    header: function (o) {
      var h = el('header', 'mel-header');
      h.appendChild(el('div', 'mel-header__avatar', (o.initial || '?').slice(0, 1).toUpperCase()));
      var t = el('div', 'mel-header__text');
      t.appendChild(el('h1', 'mel-header__title', o.title));
      if (o.sub) t.appendChild(el('p', 'mel-header__sub', o.sub));
      h.appendChild(t);
      return h;
    },
    section: function (o, children) {
      var s = el('section', 'mel-section');
      var head = el('div', 'mel-section__head');
      head.appendChild(el('h2', null, o.title));
      if (o.action) {
        var b = el('button', 'mel-section__action', o.action.label);
        b.type = 'button';
        b.addEventListener('click', o.action.onClick || function () {});
        head.appendChild(b);
      }
      s.appendChild(head);
      var body = el('div', o.list ? 'mel-list' : 'mel-section__scroll');
      (children || []).forEach(function (c) { body.appendChild(c); });
      s.appendChild(body);
      return s;
    },
    card: function (o) {
      var b = el('button', 'mel-card');
      b.type = 'button';
      b.appendChild(art(o.art));
      b.appendChild(el('div', 'mel-card__title', o.title));
      if (o.sub) b.appendChild(el('div', 'mel-card__sub', o.sub));
      if (o.onClick) b.addEventListener('click', o.onClick);
      return b;
    },
    row: function (o) {
      var b = el('button', 'mel-row');
      b.type = 'button';
      var a = el('div', 'mel-row__art');
      if (o.art) a.style.backgroundImage = 'url("' + String(o.art).replace(/"/g, '%22') + '")';
      b.appendChild(a);
      var t = el('div', 'mel-row__text');
      t.appendChild(el('div', 'mel-row__title', o.title));
      if (o.sub) t.appendChild(el('div', 'mel-row__sub', o.sub));
      b.appendChild(t);
      if (o.meta) b.appendChild(el('span', 'mel-row__meta', o.meta));
      if (o.onClick) b.addEventListener('click', o.onClick);
      return b;
    }
  };
  global.MelodixUi = MelodixUi;
})(window);
