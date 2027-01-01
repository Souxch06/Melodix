// Melodix CDP relay for the GPL-3.0 uSpot page hook.
// Forward only the three message types Melodix consumes, with strict size limits.
(() => {
  if (window.__melodixUSpotRelay) return;
  window.__melodixUSpotRelay = true;
  const ID_RE = /^[a-zA-Z0-9_-]{8,128}$/;
  window.addEventListener("message", (event) => {
    if (event.source !== window) return;
    const message = event.data;
    if (!message || message.__uspot !== 1) return;
    const forwarded = { __uspot: 1, kind: message.kind };
    if (message.kind === "ids" && Array.isArray(message.ids)) {
      forwarded.ids = message.ids.slice(0, 32).filter(id => typeof id === "string" && ID_RE.test(id));
    } else if (message.kind === "log") {
      forwarded.level = String(message.level || "").slice(0, 16);
      forwarded.msg = String(message.msg || "").slice(0, 180);
    } else if (message.kind === "break") {
      forwarded.active = message.active === true;
      forwarded.reason = String(message.reason || "").slice(0, 60);
    } else {
      return;
    }
    try {
      if (typeof window.__mspHostPost === "function") {
        window.__mspHostPost(JSON.stringify(forwarded));
      }
    } catch (_) {}
  });
})();
