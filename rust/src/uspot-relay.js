// Melodix CDP relay for the GPL-3.0 uSpot page hook.
// The hook posts diagnostic and ad-file-ID messages to the page itself;
// this relay forwards only those messages to Chrome DevTools Protocol.
(() => {
  if (window.__melodixUSpotRelay) return;
  window.__melodixUSpotRelay = true;
  window.addEventListener("message", (event) => {
    if (event.source !== window) return;
    const message = event.data;
    if (!message || message.__uspot !== 1) return;
    try {
      if (typeof window.__mspHostPost === "function") {
        window.__mspHostPost(JSON.stringify(message));
      }
    } catch (_) {}
  });
})();
