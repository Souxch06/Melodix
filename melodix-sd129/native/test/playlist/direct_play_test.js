// NET_HOOK_JS play capture + NET_PLAY_JS replay against a MOCK fetch. The REAL web player's request shape is unknown here: this checks the mechanics,
// that the redacted shape never carries a token / id, and that a failure is reported (the Java side then falls back to the row click).
const fs = require('fs'), path = require('path'), vm = require('vm');
const src = fs.readFileSync(path.join(__dirname, '..', '..', 'src', 'com', 'melodix', 'nativeui', 'MelodixNativeUi.java'), 'utf8');
function lit(name) { const i = src.indexOf('static final String ' + name + ' = '), j = src.indexOf(';\n', i);
  return [...src.slice(i, j).split('=').slice(1).join('=').matchAll(/"((?:[^"\\]|\\.)*)"/g)].map(m => JSON.parse('"' + m[1] + '"')).join('\n'); }
const HOOK = lit('NET_HOOK_JS'), PLAY = lit('NET_PLAY_JS');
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
  check(r.ok === true && r.st === 200 && !('token' in r) && Object.keys(r).sort().join() === 'ok,st', 'replay reports the HTTP status only');
  check(b.context.uri === 'spotify:playlist:NEW' && b.context.url === 'context://spotify:playlist:NEW' && b.options.skip_to.track_uri === 'spotify:track:TT' && b.options.skip_to.track_uid === undefined, 'context, URL and skip_to replaced (no stale uid / index)');
  check(b.options.player_options_override.shuffling_context === true && b.options.player_options_override.repeating_track === true && b.options.player_options_override.repeating_context === false, 'shuffle and repeat travel in the command');
  check(b.logging_params.command_id !== 'aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa' && /^[0-9a-f]{32}$/.test(b.logging_params.command_id) && b.play_origin.feature_identifier === 'playlist' && o.headers.authorization === 'Bearer ' + SECRET, 'new command id; the page\'s own origin and headers are reused');
  status = 403; const bad = await vm.runInContext(PLAY.replace('__C__', '"spotify:playlist:NEW"').replace('__T__', '"spotify:track:TT"').replace('__S__', 'false').replace('__R__', '0'), ctx);
  check(bad.ok === false && bad.st === 403, 'a refusal is reported (HTTP 403): the Java side falls back to the row click');
  console.log(failed ? failed + ' FAILED' : 'all ok (MOCK fetch, not Spotify)'); process.exit(failed ? 1 : 0);
})();
