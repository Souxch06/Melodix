// NET_HOOK_JS search capture + NET_SEARCH_JS replay against a MOCK fetch. The REAL Spotify response is unknown here: the shapes below follow the public
// web-player structure (sections with items[].data, __typename) and the extractor is defensive. This checks mechanics and defensive reading only.
const fs = require('fs'), path = require('path'), vm = require('vm');
const src = fs.readFileSync(path.join(__dirname, '..', '..', 'src', 'com', 'melodix', 'nativeui', 'MelodixNativeUi.java'), 'utf8');
function lit(name) { const i = src.indexOf('static final String ' + name + ' = '), j = src.indexOf(';\n', i);
  return [...src.slice(i, j).split('=').slice(1).join('=').matchAll(/"((?:[^"\\]|\\.)*)"/g)].map(m => JSON.parse('"' + m[1] + '"')).join('\n'); }
const HOOK = lit('NET_HOOK_JS'), SEARCH = lit('NET_SEARCH_JS');
let failed = 0; const check = (ok, l) => { if (!ok) failed++; console.log(`${ok ? 'PASS' : 'FAIL'} ${l}`); };
const SECRET = 'BQDsearchTOKEN1234567890SECRETsecret';
const img = u => ({ sources: [{ url: u }] });
const response = {
  data: { searchV2: {
    topResultsV2: { featured: [], itemsV2: [{ item: { __typename: 'ArtistResponseWrapper', data: { __typename: 'Artist', uri: 'spotify:artist:AR1', profile: { name: 'Daft Punk' }, visuals: { avatarImage: img('https://i/ar1') } } } }] },
    tracksV2: { items: [{ item: { data: { __typename: 'Track', uri: 'spotify:track:T1', name: 'One More Time', artists: { items: [{ profile: { name: 'Daft Punk' } }] }, albumOfTrack: { coverArt: img('https://i/t1').sources && { sources: [{ url: 'https://i/t1' }] } }, contentRating: { label: 'EXPLICIT' } } } }] },
    artists: { items: [{ data: { __typename: 'Artist', uri: 'spotify:artist:AR1', profile: { name: 'Daft Punk' }, visuals: { avatarImage: img('https://i/ar1') } } }, { data: { uri: 'spotify:artist:AR2', profile: { name: 'Daft Club' } } }] },
    albumsV2: { items: [{ data: { __typename: 'Album', uri: 'spotify:album:AL1', name: 'Discovery', artists: { items: [{ profile: { name: 'Daft Punk' } }] }, coverArt: img('https://i/al1') } }] },
    playlists: { items: [{ data: { __typename: 'Playlist', uri: 'spotify:playlist:PL1', name: 'Daft Mix', ownerV2: { data: { name: 'Spotify' } }, images: { items: [img('https://i/pl1')] } } }] },
    podcasts: { items: [{ data: { __typename: 'Podcast', uri: 'spotify:show:SH1', name: 'Daft Cast', publisher: { name: 'Radio X' }, coverArt: img('https://i/sh1') } }] },
    episodes: { items: [{ data: { __typename: 'Episode', uri: 'spotify:episode:EP1', name: 'Ep 1', podcastV2: { data: { name: 'Daft Cast' } }, coverArt: img('https://i/ep1') } }] },
    users: { items: [{ data: { __typename: 'User', uri: 'spotify:user:daftfan', displayName: 'Daft Fan', avatar: img('https://i/u1') } }] },
    genres: { items: [{ data: { __typename: 'Genre', uri: 'spotify:genre:electronic', name: 'Electronic' } }] },
    noise: { items: [{ data: { uri: 'spotify:ad:xx', name: 'no' } }, { data: { uri: 'spotify:track:NOTITLE' } }] } } } };
(async () => {
  const sent = []; let status = 200;
  const win = { fetch: (u, o) => { sent.push([u, o]); return Promise.resolve({ status, ok: status < 300, json: () => Promise.resolve(response) }); }, location: { href: 'https://open.spotify.com/search' }, URL, Date, Math, JSON, Object, Array, Promise, RegExp, String };
  win.window = win; const ctx = vm.createContext(win);
  vm.runInContext(HOOK, ctx);
  const run = (k, q, l = 0) => vm.runInContext(SEARCH.replace('__K__', JSON.stringify(k)).replace('__Q__', JSON.stringify(q)).replace('__L__', String(l)), ctx);
  check((await run('search', 'daft')).absent === 1, 'no search request seen yet: nothing sent (the page\'s own search box is used)');
  const body = { operationName: 'searchDesktop', variables: { searchTerm: 'first', offset: 0, limit: 10, numberOfTopResults: 5 }, extensions: { persistedQuery: { sha256Hash: 'H' } } };
  await win.fetch('https://api-partner.spotify.com/pathfinder/v1/query', { method: 'POST', headers: { authorization: 'Bearer ' + SECRET, 'client-token': 'CT' }, body: JSON.stringify(body) });
  await win.fetch('https://api-partner.spotify.com/pathfinder/v1/query', { method: 'POST', headers: { authorization: 'Bearer ' + SECRET }, body: JSON.stringify({ operationName: 'fetchPlaylist', variables: {} }) });
  check(Object.keys(win.__mlNet.srch).join() === 'searchDesktop' && !Object.keys(win).includes('__mlNet'), 'only search operations are kept, in a non-enumerable store');
  const r = await run('search', 'daft punk'), sb = JSON.parse(sent[sent.length - 1][1].body);
  check(r.ok === true && r.st === 200 && r.op === 'searchDesktop' && sb.variables.searchTerm === 'daft punk' && sb.variables.limit === 10 && sb.extensions.persistedQuery.sha256Hash === 'H' && sent[sent.length - 1][1].headers.authorization === 'Bearer ' + SECRET, 'replay: the page\'s own persisted query with the new text, its own headers; status only');
  const ks = r.secs.map(s => s.k).join();
  check(ks === 'top,track,artist,album,playlist,show,episode,user,genre', 'sections in the server\'s order, mapped to types: ' + ks);
  const ent = k => r.secs.find(s => s.k === k).items;
  check(ent('top')[0].y === 'artist' && ent('top')[0].t === 'Daft Punk' && ent('top')[0].i === 'https://i/ar1', 'top result: type, name, picture');
  check(ent('track')[0].s === 'Daft Punk' && ent('track')[0].x === true && ent('track')[0].i === 'https://i/t1' && ent('album')[0].s === 'Daft Punk' && ent('playlist')[0].s === 'Spotify' && ent('show')[0].s === 'Radio X' && ent('episode')[0].s === 'Daft Cast' && ent('user')[0].t === 'Daft Fan', 'subtitles: artists, owner, publisher, podcast; explicit flag; profile display name');
  check(ent('artist').length === 2 && !JSON.stringify(r.secs).includes('NOTITLE') && !JSON.stringify(r.secs).includes('spotify:ad'), 'entities without a name or of an unknown type are dropped');
  const shape = win.__mlNet.rshape.search;
  check(shape.startsWith('searchDesktop ') && shape.includes('__typename:"Track"') && !shape.includes('Daft') && !shape.includes('https') && !shape.includes(SECRET), 'response shape for the Diagnostic: keys and type names only, no value');
  check((await run('sugg', 'da')).op === 'searchDesktop', 'suggestions: no operation of their own seen yet: the main search operation is used as a prefix request');
  await win.fetch('https://api-partner.spotify.com/pathfinder/v1/query', { method: 'POST', headers: { authorization: 'Bearer ' + SECRET }, body: JSON.stringify({ operationName: 'searchSuggestions', variables: { query: 'x', limit: 4 }, extensions: {} }) });
  const sg = await run('sugg', 'dap'), sgb = JSON.parse(sent[sent.length - 1][1].body);
  check(sg.op === 'searchSuggestions' && sgb.variables.query === 'dap' && sgb.variables.limit === 4 && !('searchTerm' in sgb.variables) && (await run('search', 'z')).op === 'searchDesktop', 'suggestions: its own operation, the text goes into the key that operation uses; the main search keeps its own operation');
  const g = new URL('https://api-partner.spotify.com/pathfinder/v1/query?operationName=searchDesktop&variables=' + encodeURIComponent(JSON.stringify({ searchTerm: 'old', limit: 5 })) + '&extensions=%7B%7D');
  win.__mlNet.srch = {}; await win.fetch(g.toString(), { headers: { authorization: 'Bearer ' + SECRET } });
  const gr = await run('search', 'new term'), gu = new URL(sent[sent.length - 1][0]);
  check(gr.ok === true && JSON.parse(gu.searchParams.get('variables')).searchTerm === 'new term' && sent[sent.length - 1][1].method === 'GET' && sent[sent.length - 1][1].body === undefined, 'GET persisted queries: the variables parameter carries the new text');
  await win.fetch('https://api-partner.spotify.com/pathfinder/v1/query', { method: 'POST', headers: { authorization: 'Bearer OLD' }, body: JSON.stringify(body) });
  await win.fetch('https://api-partner.spotify.com/pathfinder/v1/query', { method: 'POST', headers: { authorization: 'Bearer NEW' }, body: JSON.stringify({ operationName: 'fetchPlaylist', variables: {} }) });
  await run('search', 'fresh'); check(sent[sent.length - 1][1].headers.authorization === 'Bearer NEW', 'the freshest token the page sent is used');
  status = 401; const bad = await run('search', 'x'); status = 200;
  check(bad.ok === false && bad.st === 401 && (await run('search', 'x')).absent === 1, 'HTTP 401: reported, and the dead capture is forgotten');
  // the page's own request came from a filtered view (Playlists only): "Tout" asks without the filter, then with it if that gives nothing
  win.__mlNet.srch = {}; const fb = { operationName: 'searchTopResultsList', variables: { query: 'old', limit: 50, offset: 0, numberOfTopResults: 50, isPrefix: null, sectionFilters: ['playlists'] }, extensions: {} };
  await win.fetch('https://api-partner.spotify.com/pathfinder/v1/query', { method: 'POST', headers: { authorization: 'Bearer ' + SECRET }, body: JSON.stringify(fb) });
  const n0 = sent.length, tf = await run('search', 'daft'), tfb = JSON.parse(sent[n0][1].body);
  check(tf.ok === true && tf.op === 'searchTopResultsList' && tfb.variables.query === 'daft' && Array.isArray(tfb.variables.sectionFilters) && tfb.variables.sectionFilters.length === 0 && sent.length === n0 + 1, 'the real operation seen on the phone (searchTopResultsList, query, sectionFilters): "Tout" is asked with no section filter');
  const realFetch = win.__mlNet.f; let calls = 0;
  win.__mlNet.f = (u, o) => { calls++; const vv = JSON.parse(o.body).variables; return Promise.resolve({ status: 200, ok: true, json: () => Promise.resolve(vv.sectionFilters.length ? response : { data: {} }) }); };
  const rt = await run('search', 'daft');
  check(calls === 2 && rt.ok && rt.retried === 1 && rt.secs.length > 0, 'when the unfiltered answer holds no result, the page\'s own filter is used (one more request)');
  win.__mlNet.f = realFetch;
  const sg2 = await run('sugg', 'dap'), sgv = JSON.parse(sent[sent.length - 1][1].body).variables;
  check(sg2.op === 'searchTopResultsList' && sgv.query === 'dap' && sgv.isPrefix === true && sgv.limit === 8 && sgv.numberOfTopResults === 8 && sgv.sectionFilters.length === 1, 'suggestions with no operation of their own: the same operation as a prefix request, 8 results');
  console.log(failed ? failed + ' FAILED' : 'all ok (MOCK fetch, not Spotify)'); process.exit(failed ? 1 : 0);
})();
