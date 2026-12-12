# Engine capabilities audit (SpotiDuck 1.2.x bridge, Melodix native layer)

Scope: what the native layer can really do through the frozen SpotiDuck engine and the Spotify web pages it hosts.
Source of this audit: `assets/spotify_bridge.js` (the engine's injected bridge) and the native layer's own JS.
Nothing here was run against a signed-in Spotify account: the CI emulators have none.

## 1. Commands the engine exposes (window.act*, verified present in the bridge)

| Command | Use in Melodix |
|---|---|
| `actPlayPause(play)`, `actSkipForward()`, `actSkipBack()` | mini and full player buttons, swipes |
| `actSeek(position)` | full-player progress drag |
| `actShuffle()`, `actRepeat()` | full-player toggles (use `Platform.PlayerAPI.toggleShuffle/toggleRepeat`) |
| `actAddToFav()` | like button (the engine verifies the change itself) |
| `openQueue()` | clicks Spotify's own queue control (`control-button-queue`) |

## 2. The Spotify Platform the engine captures

The bridge walks the web player's module table and keeps `window.Melodix.Platform` and `window.Melodix.CosmosAsync`.
The engine itself only calls `PlayerAPI.next/previous/toggleShuffle/toggleRepeat` and `UserAPI.getUser`.
The management calls below (library, playlists, rootlist, queue) are **not used by the engine**: their names and
signatures come from the public documentation of Spotify's web Platform and are **unverified in this build**.

## 3. What the native layer does with it, and how it stays honest

- A probe (`CAPS_JS`) only tests that each function exists (`typeof === 'function'`). Its result is shown in
  Réglages > Moteur SpotiDuck > Gestion de la musique, and logged by the smoke test.
- An action appears in an item's menu only when its function exists:
  - queue: `PlayerAPI.addToQueue([{uri}])`, tracks only;
  - library / follow: `LibraryAPI.contains(uri)` must answer with one boolean before a toggle is offered; then
    `LibraryAPI.add/remove({uris:[uri]})` (artists: Suivre / Ne plus suivre; tracks: J'aime; albums, playlists:
    bibliothèque). Removals ask for a confirmation;
  - add to a playlist: `PlaylistAPI.add(playlistUri, [trackUri], {})`, listing the playlists of the library;
  - create a playlist: `RootlistAPI.createPlaylist(name)`, button "+ Playlist" shown only when the function exists.
- Each call waits for Spotify's promise (8 s maximum) and shows its answer: success, or "Spotify a refusé : <message>".
  Nothing is reported as done before Spotify answers. Nothing is simulated when a function is absent.

## 4. Limitations

- Not verifiable without an account: whether these functions exist in the loaded web player build, and whether the
  signatures above match it. If they do not, the actions simply do not appear (probe) or Spotify's error is shown.
- Renaming or deleting a playlist, reordering tracks and removing a track from a playlist have no function in the
  engine and were not attempted.
- The queue list is read from Spotify's `/queue` page (native rows); acting on its entries is limited to what the
  page offers.

## 5. Validation status (what is really verified, and how)

Three classes are kept apart in the smoke test (`scripts/preview_side_by_side_smoke.sh`, section "Management actions"):

| Class | Meaning | Status |
|---|---|---|
| A. API absent | The real signed-out page has no `window.Melodix.Platform`: no management row may appear. | **Verified on API 34 and 36** (runs 48331459751 and 48333421624, both green): Réglages > Moteur SpotiDuck reports that Spotify's internal interface is not loaded and that no management action is offered. |
| B. Mock present | A test-only stand-in Platform is injected into the page to check Melodix's own wrapper: exact calls (`contains(uri)`, `add/remove({uris:[uri]})`), a refusal shown as a refusal, a confirmation before a removal, an 8 s timeout. **It proves nothing about Spotify's real API.** | **Verified on API 34 and 36** (run 48335893709, commit 103b1172; artifacts `m0-emulator-api34/36`, `result.txt` lines "management B1/B3"): `contains(uri)` then `add({uris:[uri]})` / `remove({uris:[uri]})` with the exact URI; success only after the answer (`toast Ajouté`); a rejected call shows "Spotify a refusé : <message>"; a removal waits for the confirmation dialog. (The API 34 job of that run failed on unrelated search steps after a "Pixel Launcher isn't responding" emulator dialog; the management steps themselves ran and passed.) |
| C. Real API | Existence of the functions in the loaded web player, their signatures, answers, errors and delays. | **NOT TESTABLE without a signed-in Spotify account.** Every signature in section 3 stays "unverified in this build". |

Signatures with the least certainty (public documentation, not this build): the last parameter of
`PlaylistAPI.add(playlistUri, [trackUri], {})` and any position parameter of `RootlistAPI.createPlaylist(name)`. If the real
API rejects the call, Spotify's own error message is shown to the user ("Spotify a refusé : ..."); nothing is reported as done.

No management action changes Melodix's own state ahead of Spotify: after a success the library is re-read from Spotify;
after a refusal or a timeout nothing changes.
