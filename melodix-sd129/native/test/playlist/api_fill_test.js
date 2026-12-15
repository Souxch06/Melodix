// NET_HOOK_JS + NET_FILL_JS against a MOCK page fetch: the hook keeps the page's own playlist request, the fill replays it with the playlist uri / offset / limit 100
// and reads tracks from any reply shape. The real Spotify reply is NOT known here: this checks the mechanics and the defensive reading only.
const fs = require('fs'), path = require('path'), vm = require('vm');
const src = fs.readFileSync(path.join(__dirname, '..', '..', 'src', 'com', 'melodix', 'nativeui', 'MelodixNativeUi.java'), 'utf8');
function lit(name) { const i = src.indexOf('static final String ' + name + ' = '), j = src.indexOf(';\n', i);
  return [...src.slice(i, j).split('=').slice(1).join('=').matchAll(/"((?:[^"\\]|\\.)*)"/g)].map(m => JSON.parse('"' + m[1] + '"')).join('\n'); }
const HOOK = lit('NET_HOOK_JS'), FILL = lit('NET_FILL_JS');
let failed = 0; const check = (ok, l) => { if (!ok) failed++; console.log(`${ok ? 'PASS' : 'FAIL'} ${l}`); };
const track = k => ({ uri: 'spotify:track:t' + k, name: 'Song ' + k, artists: { items: [{ profile: { name: 'A' + k } }, { profile: { name: 'B' } }] }, albumOfTrack: { coverArt: { sources: [{ url: 'https://i/' + k }] } }, trackDuration: { totalMilliseconds: 180000 + k }, contentRating: { label: k % 2 ? 'EXPLICIT' : 'NONE' }, playability: { playable: k !== 3 } });
(async () => {
  const calls = [];
  const win = { fetch: (u, o) => { calls.push([u, o]); const v = (o && o.body ? JSON.parse(o.body).variables : null) || {}; const off = v.offset || 0, lim = v.limit || 25;
    const items = []; for (let k = off; k < Math.min(51, off + Math.min(lim, 40)); k++) items.push({ itemV2: { data: track(k) } }); // the mock serves at most 40 per call
    return Promise.resolve({ ok: true, json: () => Promise.resolve({ data: { playlistV2: { content: { items, totalCount: 51 } } } }) }); } };
  const ctx = vm.createContext({ window: win, Promise, JSON, Array }); win.window = win;
  check(vm.runInContext(HOOK, ctx) === 'on' && vm.runInContext(HOOK, ctx) === 'on', 'hook installs once (second call is a no-op)');
  const none = await vm.runInContext(FILL.replace('__U__', '"spotify:playlist:abc"').replace('__T__', '51'), ctx);
  check(none.absent === 1, 'no page request seen yet: nothing replayed');
  const body = JSON.stringify({ operationName: 'fetchPlaylistContents', variables: { uri: 'spotify:playlist:other', offset: 0, limit: 25 }, extensions: { persistedQuery: { sha256Hash: 'H' } } });
  await win.fetch('https://api-partner.spotify.com/pathfinder/v2/query', { method: 'POST', headers: { authorization: 'Bearer T', 'client-token': 'C' }, body });
  await win.fetch('https://x/other', { method: 'POST', body: '{"a":1}' });
  const r = await vm.runInContext(FILL.replace('__U__', '"spotify:playlist:abc"').replace('__T__', '51'), ctx);
  const last = calls[calls.length - 1], v = JSON.parse(last[1].body).variables;
  check(r.n === 51 && r.tl === 51 && r.items.length === 51, 'replay pages (40 per call) until the announced 51 titles: ' + r.n);
  check(r.items[0].t === 'Song 0' && r.items[0].s === 'A0, B' && r.items[0].i === 'https://i/0' && r.items[0].ms === 180000 && r.items[1].x === true && r.items[0].x === false && r.items[3].p === 1 && r.items[50].t === 'Song 50', 'rows: title, artists, cover, duration, explicit, unplayable, order');
  check(JSON.parse(last[1].body).extensions.persistedQuery.sha256Hash === 'H' && last[1].headers.authorization === 'Bearer T' && last[1].credentials === 'include' && v.uri === 'spotify:playlist:abc' && v.limit === 100, 'the page\'s own hash and token are reused; uri, offset and limit replaced');
  const urisSeen = calls.filter(c => c[1] && c[1].body && c[1].body.includes('spotify:playlist:abc')).map(c => JSON.parse(c[1].body).variables.offset);
  check(JSON.stringify(urisSeen) === '[0,40]', 'offsets advance by what was returned: ' + urisSeen);
  // liked songs: no playlist uri in the page's own request, no announced total: read until the page runs dry
  const lkBody = JSON.stringify({ operationName: 'fetchLibraryTracks', variables: { offset: 0, limit: 50 }, extensions: { persistedQuery: { sha256Hash: 'L' } } });
  const noLk = await vm.runInContext(FILL.replace('__U__', '""').replace('__T__', '0'), ctx);
  check(noLk.absent === 1, 'liked: no request seen yet: nothing replayed');
  win.fetch = (u, o) => { calls.push([u, o]); const v = JSON.parse(o.body).variables, off = v.offset || 0, items = []; for (let k = off; k < Math.min(95, off + 40); k++) items.push({ track: { data: track(k) } });
    return Promise.resolve({ ok: true, json: () => Promise.resolve({ data: { me: { library: { tracks: { items } } } } }) }); };
  win.__mlNet.f = win.fetch; // the page's own fetch (kept by the hook) now serves the liked pages
  await vm.runInContext('window.fetch', ctx); // hook wrapper stays in place: capture through it
  vm.runInContext(HOOK, ctx); win.__mlNet.f = win.fetch;
  const wrapped = vm.runInContext('window.fetch', ctx); void wrapped;
  win.__mlNet.reqs.lk = { url: 'https://api-partner.spotify.com/pathfinder/v2/query', method: 'POST', headers: { authorization: 'Bearer T' }, body: lkBody };
  const lk = await vm.runInContext(FILL.replace('__U__', '""').replace('__T__', '0'), ctx);
  check(lk.n === 95 && lk.items[94].t === 'Song 94' && lk.items[0].t === 'Song 0', 'liked: replayed page after page until empty: ' + lk.n + ' titles');
  const lastLk = JSON.parse(calls[calls.length - 1][1].body).variables;
  check(lastLk.uri === undefined && lastLk.limit === 100, 'liked: no uri injected into the page\'s own request');
  const hk = vm.createContext({ window: { fetch: () => Promise.resolve({}) }, Promise, JSON, Array }); hk.window.window = hk.window; vm.runInContext(HOOK, hk);
  await hk.window.fetch('https://x/pathfinder/v2/query', { method: 'POST', body: lkBody }); await hk.window.fetch('https://x/pathfinder/v2/query', { method: 'POST', body: JSON.stringify({ operationName: 'queryArtistOverview', variables: { offset: 0 } }) });
  check(!!hk.window.__mlNet.reqs.lk && !hk.window.__mlNet.reqs.pl && Object.keys(hk.window.__mlNet.reqs).length === 1, 'hook: a library-tracks request is kept as the liked one; unrelated offset requests are ignored');
  win.__mlNet.f = () => Promise.resolve({ ok: false, status: 429 }); let rej = false; try { await vm.runInContext(FILL.replace('__U__', '"spotify:playlist:abc"').replace('__T__', '51'), ctx); } catch (e) { rej = /429/.test(String(e)); }
  check(rej, 'an HTTP error rejects (reported by the engine op, the scroll reader carries on)');
  console.log(failed ? failed + ' FAILED' : 'all ok (MOCK fetch, not Spotify)'); process.exit(failed ? 1 : 0);
})();
