// PLAYLIST_API_JS against a MOCK Platform.PlaylistAPI (shapes guessed from Spotify's web player: items with name/artists/album.images/duration; a variant with
// duration_ms and a nested track). The real reply of the engine is NOT known: the Java side uses nothing unless it holds more rows than the scroll read.
const fs = require('fs'), path = require('path'), vm = require('vm');
const src = fs.readFileSync(path.join(__dirname, '..', '..', 'src', 'com', 'melodix', 'nativeui', 'MelodixNativeUi.java'), 'utf8');
const i = src.indexOf('String PLAYLIST_API_JS = '), j = src.indexOf(';\n', i);
const JS = [...src.slice(i, j).split('=').slice(1).join('=').matchAll(/"((?:[^"\\]|\\.)*)"/g)].map(m => m[1]).join('').replace(/\\(.)/g, '$1');
let failed = 0; const check = (ok, l) => { if (!ok) failed++; console.log(`${ok ? 'PASS' : 'FAIL'} ${l}`); };
async function run(P, n) {
  const code = JS.replace('__U__', JSON.stringify('spotify:playlist:abc')).replace('__N__', String(n));
  return vm.runInNewContext(code, { window: { Melodix: { Platform: P } }, Promise });
}
(async () => {
  const mk = k => ({ uri: 'spotify:track:t' + k, name: 'Song ' + k, artists: [{ name: 'A' + k }, { name: 'B' }], album: { images: [{ url: 'https://i/' + k }] }, duration: { milliseconds: 180000 + k }, isExplicit: k % 2 === 0 });
  let args;
  const a = await run({ PlaylistAPI: { getContents: (u, o) => { args = [u, o]; return Promise.resolve({ items: Array.from({ length: 51 }, (_, k) => mk(k)), totalLength: 51 }); } } }, 60);
  check(a.n === 51 && a.tl === 51 && a.items[0].t === 'Song 0' && a.items[0].s === 'A0, B' && a.items[0].i === 'https://i/0' && a.items[0].ms === 180000 && a.items[0].x === true && a.items[1].x === false, 'standard shape reduced to 51 rows with artists, cover, duration, explicit');
  check(args[0] === 'spotify:playlist:abc' && args[1].offset === 0 && args[1].limit === 60, 'called with the playlist uri and offset 0 / limit');
  const b = await run({ PlaylistAPI: { getContents: () => ({ items: [{ track: { uri: 'spotify:track:z', name: 'Nested', artists: [{ profile: { name: 'P' } }], duration_ms: 1000 } }], total: 1 }) } }, 60);
  check(b.n === 1 && b.items[0].t === 'Nested' && b.items[0].s === 'P' && b.items[0].ms === 1000, 'nested track / duration_ms / profile.name variants');
  check((await run({}, 60)).absent === 1 && (await run({ PlaylistAPI: {} }, 60)).absent === 1, 'no PlaylistAPI.getContents: reported absent (nothing called)');
  let rejected = false; try { await run({ PlaylistAPI: { getContents: () => Promise.reject(new Error('nope')) } }, 60); } catch (e) { rejected = true; }
  check(rejected, 'a rejected call rejects (the engine op reports ok:0 and the Java side carries on without it)');
  console.log(failed ? failed + ' FAILED' : 'all ok (MOCK Platform, not Spotify)'); process.exit(failed ? 1 : 0);
})();
