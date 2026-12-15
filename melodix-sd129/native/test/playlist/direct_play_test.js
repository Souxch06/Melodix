// NET_HOOK_JS play capture + NET_PLAY_JS replay against a MOCK fetch. The REAL web player's request shape is unknown here: this checks the mechanics,
// that the redacted shape never carries a token / id, and that a failure is reported (the Java side then falls back to the row click).
const fs = require('fs'), path = require('path'), vm = require('vm');
const src = fs.readFileSync(path.join(__dirname, '..', '..', 'src', 'com', 'melodix', 'nativeui', 'MelodixNativeUi.java'), 'utf8');
function lit(name) { const i = src.indexOf('static final String ' + name + ' = '), j = src.indexOf(';\n', i);
  return [...src.slice(i, j).split('=').slice(1).join('=').matchAll(/"((?:[^"\\]|\\.)*)"/g)].map(m => JSON.parse('"' + m[1] + '"')).join('\n'); }
const HOOK = lit('NET_HOOK_JS'), PLAY = lit('NET_PLAY_JS'), CMD = lit('NET_CMD_JS'), ADD = lit('NET_ADD_JS'), RM = lit('NET_RM_JS'), LIKE = lit('NET_LIKE_JS'), MEM = lit('NET_PLMEM_JS');
let failed = 0; const check = (ok, l) => { if (!ok) failed++; console.log(`${ok ? 'PASS' : 'FAIL'} ${l}`); };
const SECRET = 'BQDsecretTOKEN1234567890abcdefSECRET', DEV = 'a1b2c3d4e5f60718293a4b5c6d7e8f9012345678';
(async () => {
  const sent = []; let status = 200;
  const win = { fetch: (u, o) => { sent.push([u, o]); return Promise.resolve({ status, ok: status < 300 }); }, location: { href: 'https://open.spotify.com/playlist/x' }, URL };
  win.window = win; const ctx = vm.createContext(win); ctx.Math = Math; ctx.JSON = JSON; ctx.Promise = Promise; ctx.Object = Object; ctx.Array = Array; ctx.RegExp = RegExp; ctx.String = String;
  vm.runInContext(HOOK, ctx);
  const none = await vm.runInContext(PLAY.replace('__C__', '"spotify:playlist:P"').replace('__T__', '"spotify:track:T"').replace('__S__', 'false').replace('__R__', '0'), ctx);
  check(none.absent === 1, 'no play command seen yet: nothing sent (the click path is used)');
  const body = { command: { context: { uri: 'spotify:playlist:OLD', url: 'context://spotify:playlist:OLD', metadata: {} }, play_origin: { feature_identifier: 'playlist', feature_version: 'web-player_2026', referrer_identifier: 'your_library' }, options: { license: 'on-demand', skip_to: { track_uid: 'uid123', track_index: 4 }, player_options_override: {} }, logging_params: { command_id: 'aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa', page_instance_ids: ['0f8fad5b-d9cb-469f-a165-70867728950e'] }, endpoint: 'play' } };
  await win.fetch('https://gue1-spclient.spotify.com/connect-state/v1/player/command/from/' + DEV + '/to/' + DEV, { method: 'POST', headers: { authorization: 'Bearer ' + SECRET, 'content-type': 'application/json' }, body: JSON.stringify(body) });
  await win.fetch('https://x/pause', { method: 'POST', body: JSON.stringify({ command: { endpoint: 'pause' } }) });
  const shape = win.__mlNet.shape;
  check(!!shape && shape.includes('gue1-spclient.spotify.com/connect-state/v1/player/command/from/*/to/*') && shape.includes('endpoint:"play"') && shape.includes('skip_to:{track_uid:str,track_index:4}') && shape.includes('uri(playlist)'), 'shape recorded: ' + shape);
  check(!shape.includes(SECRET) && !shape.includes(DEV) && !shape.includes('0f8fad5b') && !shape.includes('aaaaaaaa') && !/bearer/i.test(shape), 'the shape holds no token, device id, uuid or command id');
  const r = await vm.runInContext(PLAY.replace('__C__', '"spotify:playlist:NEW"').replace('__T__', '"spotify:track:TT"').replace('__S__', 'true').replace('__R__', '2'), ctx);
  const o = sent[sent.length - 1][1], b = JSON.parse(o.body).command;
  check(r.ok === true && r.st === 200 && !('token' in r) && Object.keys(r).sort().join() === 'ok,st,synth', 'replay reports the HTTP status only');
  check(b.context.uri === 'spotify:playlist:NEW' && b.context.url === 'context://spotify:playlist:NEW' && b.options.skip_to.track_uri === 'spotify:track:TT' && b.options.skip_to.track_uid === undefined, 'context, URL and skip_to replaced (no stale uid / index)');
  check(b.options.player_options_override.shuffling_context === true && b.options.player_options_override.repeating_track === true && b.options.player_options_override.repeating_context === false, 'shuffle and repeat travel in the command');
  check(b.logging_params.command_id !== 'aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa' && /^[0-9a-f]{32}$/.test(b.logging_params.command_id) && b.play_origin.feature_identifier === 'playlist' && o.headers.authorization === 'Bearer ' + SECRET, 'new command id; the page\'s own origin and headers are reused');
  // ---- audit additions
  check(!Object.keys(win).includes('__mlNet') && !!win.__mlNet, 'the capture object is not an enumerable property of window');
  const run = (c, t, sh, rp) => vm.runInContext(PLAY.replace('__C__', JSON.stringify(c)).replace('__T__', JSON.stringify(t)).replace('__S__', String(sh)).replace('__R__', String(rp)), ctx);
  const cap = (url, body) => win.fetch(url, { method: 'POST', headers: { authorization: 'Bearer ' + SECRET }, body: JSON.stringify(body) });
  const base = () => ({ command: { context: { uri: 'spotify:playlist:OLD', url: 'context://spotify:playlist:OLD', metadata: { zelda: '1' }, pages: [{ tracks: [{ uri: 'spotify:track:stale' }] }], restrictions: { x: 1 } }, play_origin: { feature_identifier: 'playlist' }, options: { license: 'on-demand', seek_to: 90000, initially_paused: true, skip_to: { track_index: 9 } }, endpoint: 'play' } });
  status = 200; const U = 'https://gue1-spclient.spotify.com/connect-state/v1/player/command/from/D1/to/D1';
  await cap(U, base()); await run('spotify:album:AL', 'spotify:track:T2', false, 0);
  const c2 = JSON.parse(sent[sent.length - 1][1].body).command;
  check(c2.options.seek_to === undefined && c2.options.initially_paused === undefined && JSON.stringify(c2.context) === JSON.stringify({ uri: 'spotify:album:AL', url: 'context://spotify:album:AL', metadata: {} }) && c2.options.skip_to.track_index === undefined, 'stale parts of the captured command are dropped: seek position, paused start, explicit track pages, restrictions, old metadata, old index');
  check(c2.play_origin.feature_identifier === 'album', 'the play origin follows the replayed context type (album, not the captured playlist)');
  await cap('https://gue1-spclient.spotify.com/connect-state/v1/player/command/from/D1/to/OTHER', base());
  const toOther = await run('spotify:playlist:P', 'spotify:track:T', false, 0);
  check(toOther.absent === 4, 'a command captured while playing on ANOTHER device is never replayed (absent 4): ' + JSON.stringify(toOther));
  await cap(U, base()); const CD = vm.runInContext('Date', ctx), realNow = CD.now; CD.now = () => realNow.call(CD) + 7 * 3600000;
  const old = await run('spotify:playlist:P', 'spotify:track:T', false, 0), again = await run('spotify:playlist:P', 'spotify:track:T', false, 0); CD.now = realNow;
  check(old.absent === 5 && again.absent === 1, 'a command (and its URL) older than 6 h is refused and forgotten (absent 5, then nothing usable)');
  await cap(U, base()); status = 401; const exp = await run('spotify:playlist:P', 'spotify:track:T', false, 0); status = 200;
  check(exp.st === 401 && exp.ok === false && (await run('spotify:playlist:P', 'spotify:track:T', false, 0)).absent === 1, 'HTTP 401 forgets the captured command (stale token): the next replay waits for a fresh capture instead of repeating a dead one');
  await cap(U, { command: { endpoint: 'pause' } });
  const synth = await run('spotify:playlist:P', 'spotify:track:T', true, 1), sc = JSON.parse(sent[sent.length - 1][1].body).command;
  check(synth.synth === 1 && sc.endpoint === 'play' && sc.context.uri === 'spotify:playlist:P' && sc.options.skip_to.track_uri === 'spotify:track:T' && sc.options.player_options_override.shuffling_context === true && sc.options.player_options_override.repeating_context === true && /^[0-9a-f]{32}$/.test(sc.logging_params.command_id), 'with only a pause/resume command seen, the play body is built from the observed shape (marked synth) on that command\'s URL and headers: no capture of a play is needed first');
  await cap(U, base()); await cap(U, { command: { context: { uri: 'spotify:playlist:X' }, endpoint: 'play', play_origin: { feature_version: 'web-player_abc' }, options: { license: 'tft' } } });
  win.__mlNet.play = null; await run('spotify:playlist:P', 'spotify:track:T', false, 0); const sc2 = JSON.parse(sent[sent.length - 1][1].body).command;
  check(sc2.options.license === 'tft' && sc2.play_origin.feature_version === 'web-player_abc', 'the synthesised play reuses the license and feature version the page was seen to send');
  // a fresher token seen on any later request is used for the replay
  await cap(U, base()); await win.fetch('https://api-partner.spotify.com/pathfinder/v2/query', { method: 'POST', headers: { Authorization: 'Bearer FRESH', 'client-token': 'CT2' }, body: '{}' });
  await run('spotify:playlist:P', 'spotify:track:T', false, 0); const hh = sent[sent.length - 1][1].headers;
  check(hh.authorization === 'Bearer FRESH' && hh['client-token'] === 'CT2' && !('Authorization' in hh), 'the replay uses the freshest token the page was seen to send (any request), so an old capture does not go stale');
  await cap(U, { command: { context: { uri: 'spotify:playlist:OLD' }, endpoint: 'play', options: { seek_to: 1234567890123 }, logging_params: { 'weird key 123 abc': 'AbCdEf0123456789secretsecret' } }, session: 1234567890123 });
  check(win.__mlNet.shape.includes('seek_to:num') && win.__mlNet.shape.includes('key:str') && !win.__mlNet.shape.includes('AbCdEf') && !win.__mlNet.shape.includes('1234567890123'), 'shape: long numbers, unusual keys and mixed-case strings are masked');
  // ---- shuffle / repeat as the player's own command endpoint (body shape NOT observed on a device: mechanics only)
  const cmd = (e, v) => vm.runInContext(CMD.replace('__E__', JSON.stringify(e)).replace('__V__', String(v)), ctx);
  status = 200; await cap(U, base());
  const c1 = await cmd('set_shuffling_context', true), sb = JSON.parse(sent[sent.length - 1][1].body);
  check(c1.ok === true && c1.st === 200 && sb.command.endpoint === 'set_shuffling_context' && sb.command.value === true && /^[0-9a-f]{32}$/.test(sb.command.logging_params.command_id) && sent[sent.length - 1][1].headers.authorization === 'Bearer ' + SECRET, 'shuffle command: endpoint, value, fresh command id, the page\'s own URL and headers; status only reported');
  await cap('https://gue1-spclient.spotify.com/connect-state/v1/player/command/from/D1/to/OTHER', base());
  check((await cmd('set_shuffling_context', true)).absent === 4, 'shuffle command: never sent to another device');
  await cap(U, base()); status = 401; const cx = await cmd('set_shuffling_context', false); status = 200;
  check(cx.st === 401 && (await cmd('set_shuffling_context', false)).absent === 1, 'shuffle command: a 401 forgets the stale capture');
  check((await cmd('set_shuffling_context', true)).absent === 1, 'shuffle command: with nothing captured nothing is sent (absent 1), the Java side says so');
  // add to a playlist: the public Web API with the page's own token
  const addRun = (pl, tr) => vm.runInContext(ADD.replace('__P__', JSON.stringify(pl)).replace('__T__', JSON.stringify(tr)), ctx);
  win.__mlNet.auth = null; check((await addRun('PL1', 'spotify:track:T1')).absent === 1, 'add to a playlist: no token seen yet: nothing is sent');
  await win.fetch('https://api-partner.spotify.com/pathfinder/v1/query', { method: 'POST', headers: { authorization: 'Bearer ' + SECRET }, body: '{}' });
  status = 201; const ar = await addRun('PL1', 'spotify:track:T1'), ao = sent[sent.length - 1];
  check(ar.ok === true && ar.st === 201 && Object.keys(ar).sort().join() === 'ok,st' && ao[0] === 'https://api.spotify.com/v1/playlists/PL1/tracks' && ao[1].method === 'POST' && ao[1].headers.authorization === 'Bearer ' + SECRET && JSON.parse(ao[1].body).uris[0] === 'spotify:track:T1' && ao[1].credentials === 'omit', 'add to a playlist: POST /v1/playlists/{id}/tracks with the page\'s token and the track uri; only the status comes back');
  status = 403; check((await addRun('PL1', 'spotify:track:T1')).st === 403, 'add to a playlist: a refusal is reported with its status'); status = 200;
  // remove from a playlist / like toggle / membership scan of the panel (public Web API, the page's token)
  status = 200; win.__mlNet.auth = { a: 'Bearer ' + SECRET, c: '', t: Date.now() };
  const rmRun = (pl, tr) => vm.runInContext(RM.replace('__P__', JSON.stringify(pl)).replace('__T__', JSON.stringify(tr)), ctx);
  const rr = await rmRun('PL9', 'spotify:track:T9'), ro = sent[sent.length - 1];
  check(rr.ok === true && ro[0] === 'https://api.spotify.com/v1/playlists/PL9/tracks' && ro[1].method === 'DELETE' && JSON.parse(ro[1].body).tracks[0].uri === 'spotify:track:T9' && ro[1].headers.authorization === 'Bearer ' + SECRET, 'remove from a playlist: DELETE /v1/playlists/{id}/tracks with the track uri and the page\'s token');
  const lkRun = on => vm.runInContext(LIKE.replace('__T__', JSON.stringify('spotify:track:T7')).replace('__O__', String(on)), ctx);
  await lkRun(true); const l1 = sent[sent.length - 1]; await lkRun(false); const l2 = sent[sent.length - 1];
  check(l1[1].method === 'PUT' && l2[1].method === 'DELETE' && l1[0] === 'https://api.spotify.com/v1/me/tracks?ids=T7', 'liked songs: PUT saves, DELETE removes, on /v1/me/tracks?ids=');
  // membership scan: owner, collaborative flag, the track in the first page / a later page / absent, a refused playlist, the liked state
  const origF = win.__mlNet.f; const ME = 'me1', T = 'spotify:track:TT', other = [];
  const page = (uris, next) => ({ items: uris.map(u => ({ track: { uri: u } })), next: next || null });
  win.__mlNet.f = (u) => { other.push(u); const ok = (b, st = 200) => Promise.resolve({ ok: st < 300, status: st, json: () => Promise.resolve(b) });
    if (u.endsWith('/v1/me')) return ok({ id: ME });
    if (u.includes('/me/tracks/contains')) return ok([true]);
    if (u.includes('/playlists/A?')) return ok({ owner: { id: ME }, collaborative: false, tracks: Object.assign(page(['spotify:track:x']), { total: 250, next: 'https://api.spotify.com/v1/playlists/A/tracks?offset=100' }) });
    if (u.includes('/playlists/A/tracks?offset=100')) return ok(page(['spotify:track:y', T]));
    if (u.includes('/playlists/B?')) return ok({ owner: { id: ME }, collaborative: false, tracks: Object.assign(page(['spotify:track:z']), { total: 1, next: null }) });
    if (u.includes('/playlists/C?')) return ok({ owner: { id: 'someone' }, collaborative: false, tracks: Object.assign(page([T]), { total: 1 }) });
    if (u.includes('/playlists/D?')) return ok({}, 404);
    return ok({}, 404); };
  const started = vm.runInContext(MEM.replace('__I__', JSON.stringify(['A', 'B', 'C', 'D'])).replace('__T__', JSON.stringify(T)), ctx);
  for (let k = 0; k < 40 && !win.__mlMem.done; k++) await new Promise(r => setTimeout(r, 5));
  const mm = win.__mlMem;
  check(started === 'started' && mm.done === true && mm.me === ME && mm.likes === true && mm.res.A.has === true && mm.res.B.has === false && mm.res.B.partial !== true && mm.res.C.o === 'someone' && mm.res.C.c === false && /404/.test(mm.res.D.e), 'add panel scan: the track found on a later page, absent from a short playlist, the owner reported (someone else\'s: not editable), a refused playlist reported, the liked state read');
  win.__mlNet.f = origF; delete win.__mlNet.auth; vm.runInContext(MEM.replace('__I__', '[]').replace('__T__', JSON.stringify(T)), ctx); check(win.__mlMem.absent === 1 && win.__mlMem.done === true, 'add panel scan: no token seen: reported at once (the circles stay unknown)');
  { // no token: the page's own list request answers (playlists and liked songs), as proven for the fill
    const keep = JSON.stringify({ reqs: win.__mlNet.reqs, byPath: win.__mlNet.byPath });
    win.__mlNet.reqs = { pl: { url: 'https://x/pl', method: 'POST', headers: {}, body: JSON.stringify({ variables: { uri: 'u', offset: 0, limit: 50 } }) } };
    win.__mlNet.byPath = { '/collection/tracks': { url: 'https://x/lk', method: 'POST', headers: {}, body: JSON.stringify({ variables: { offset: 0, limit: 50 } }) } };
    const tr = (u) => ({ uri: u, name: 'n' + u });
    win.__mlNet.f = (u, o) => { const b = JSON.parse(o.body); const v = b.variables; const list = u.endsWith('/lk') ? [tr('spotify:track:a')].concat(v.offset >= 100 ? [tr('spotify:track:TT')] : Array.from({ length: 100 }, (_, i) => tr('spotify:track:q' + i))) : (v.uri.endsWith(':P1') ? [tr('spotify:track:TT')] : [tr('spotify:track:b')]);
      return Promise.resolve({ ok: true, status: 200, json: () => Promise.resolve({ data: { items: list } }) }); };
    vm.runInContext(MEM.replace('__I__', JSON.stringify(['P1', 'P2'])).replace('__T__', JSON.stringify('spotify:track:TT')), ctx);
    for (let k = 0; k < 60 && !win.__mlMem.done; k++) await new Promise(r => setTimeout(r, 5));
    const m2 = win.__mlMem;
    check(m2.done && m2.res.P1.has === true && m2.res.P2.has === false && m2.likes === true, 'add panel scan without a token: playlists and liked songs read through the page\'s own request');
    win.__mlNet.f = origF; const k0 = JSON.parse(keep); win.__mlNet.reqs = k0.reqs; win.__mlNet.byPath = k0.byPath;
  }
  await cap(U, base()); status = 403; const bad = await vm.runInContext(PLAY.replace('__C__', '"spotify:playlist:NEW"').replace('__T__', '"spotify:track:TT"').replace('__S__', 'false').replace('__R__', '0'), ctx);
  check(bad.ok === false && bad.st === 403, 'a refusal is reported (HTTP 403): the Java side falls back to the row click');
  console.log(failed ? failed + ' FAILED' : 'all ok (MOCK fetch, not Spotify)'); process.exit(failed ? 1 : 0);
})();
