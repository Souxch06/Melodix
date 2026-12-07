// Read-only layout probe for a connected Spotify page. Performs no click, no input, no write.
// Evaluate as one expression; it returns a JSON string: for each control selector, how many nodes exist,
// how many are really visible (box, display, visibility, opacity), how many ignore pointer input,
// and how many visible ones are covered by another element at their centre point.
(function () {
  var SELECTORS = [
    '[data-testid="control-button-playpause"]',
    '[data-testid="control-button-skip-forward"]',
    '[data-testid="control-button-skip-back"]',
    '[data-testid="control-button-shuffle"]',
    '[data-testid="control-button-repeat"]',
    '[data-testid="control-button-seek-back-15"]',
    '[data-testid="control-button-seek-forward-15"]',
    '[data-testid="playback-progressbar"]',
    '[data-testid="now-playing-bar"]',
    '[data-testid="now-playing-view"]',
    '#sf-fs-player',
    '#sf-fs-art',
    '#sf-fs-bar-rail'
  ];
  function visible(el) {
    var r = el.getBoundingClientRect(), s = getComputedStyle(el);
    return r.width > 0 && r.height > 0 && s.display !== 'none' && s.visibility !== 'hidden' && parseFloat(s.opacity) > 0;
  }
  function covered(el) {
    var r = el.getBoundingClientRect();
    var x = r.left + r.width / 2, y = r.top + r.height / 2;
    if (x < 0 || y < 0 || x > innerWidth || y > innerHeight) return false; // off-screen: not judged
    var top = document.elementFromPoint(x, y);
    return !!top && top !== el && !el.contains(top) && !top.contains(el);
  }
  var out = {url: location.host + location.pathname, viewport: innerWidth + 'x' + innerHeight, controls: {}};
  SELECTORS.forEach(function (sel) {
    var nodes = Array.prototype.slice.call(document.querySelectorAll(sel));
    var vis = nodes.filter(visible);
    out.controls[sel] = {
      count: nodes.length,
      visible: vis.length,
      pointerNone: vis.filter(function (el) { return getComputedStyle(el).pointerEvents === 'none'; }).length,
      covered: vis.filter(covered).length
    };
  });
  return JSON.stringify(out);
})()
