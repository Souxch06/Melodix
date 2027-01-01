// uSpot's DOM ad-break fallback, adapted from content_script.js for Chromium CDP.
// Selectors and the panel-scoped detection are retained from uSpot/Blockify.
(() => {
  if (window.__melodixUSpotAdBreak) return;
  window.__melodixUSpotAdBreak = true;
  const PANEL_ID = "Desktop_PanelContainer_Id";
  const FALLBACK = "Your music will continue after the break";
  const DEBOUNCE_MS = 500;
  let last = false;
  let timer = null;
  function detect(panel) {
    if (!panel) return null;
    let el = panel.querySelector('[data-testid="ad-companion-card"]');
    if (el) return { reason: "ad-companion-card" };
    el = panel.querySelector('[data-testid="ad-companion-card-tagline"]');
    if (el) return { reason: "ad-companion-card-tagline" };
    el = panel.querySelector('a[data-context-item-type="ad"]');
    if (el) return { reason: "ad-context-item" };
    if ((panel.textContent || "").includes(FALLBACK)) return { reason: "text-fallback" };
    return null;
  }
  function check() {
    const panel = document.getElementById(PANEL_ID);
    const card = panel && panel.querySelector('[data-testid="ad-companion-card"]');
    if (card && card.style.display !== "none") card.style.setProperty("display", "none", "important");
    const found = detect(panel);
    const active = Boolean(found);
    if (active === last) return;
    last = active;
    try { window.postMessage({ __uspot: 1, kind: "break", active, reason: found ? found.reason : "ended" }, location.origin); } catch (_) {}
  }
  function start() {
    const target = document.documentElement || document;
    const observer = new MutationObserver(() => {
      if (timer) clearTimeout(timer);
      timer = setTimeout(check, DEBOUNCE_MS);
    });
    observer.observe(target, { childList: true, subtree: true, characterData: true, attributes: true });
    check();
  }
  if (document.readyState === "loading") document.addEventListener("DOMContentLoaded", start, { once: true });
  else start();
})();
