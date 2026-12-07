// Send layout_probe.js to the first page exposed by DevTools (WebView forwarded with adb, or a local Chromium)
// and print its JSON. Read-only: the probe never clicks, types or writes. Node 22 (global WebSocket, fetch).
// Usage: node run_probe_devtools.cjs [port=9222]
const fs = require('fs'), path = require('path');
const port = process.argv[2] || '9222';
const expr = fs.readFileSync(path.join(__dirname, 'layout_probe.js'), 'utf8');
(async () => {
  const pages = await (await fetch(`http://127.0.0.1:${port}/json`)).json();
  const page = pages.find(p => p.type === 'page');
  if (!page) throw new Error('no page exposed on port ' + port);
  const ws = new WebSocket(page.webSocketDebuggerUrl);
  ws.onopen = () => ws.send(JSON.stringify({ id: 1, method: 'Runtime.evaluate', params: { expression: expr, returnByValue: true } }));
  ws.onmessage = m => {
    const r = JSON.parse(m.data);
    if (r.id !== 1) return;
    if (r.result && r.result.exceptionDetails) { console.error('probe error'); process.exit(1); }
    console.log(r.result.result.value);
    process.exit(0);
  };
  setTimeout(() => { console.error('timeout'); process.exit(1); }, 8000);
})().catch(e => { console.error('error ' + e.message); process.exit(1); });
