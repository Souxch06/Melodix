# Playlist API recon (26/51 question)

Labels: SEEN = read in repo, INFERRED, UNKNOWN.

## Platform objects referenced
- SEEN assets/spotify_bridge.js: `mod.Platform` captured into `window.Melodix.Platform` (webpack chunk hook `hookMelodixPlatform`); used only as `Melodix.Platform.PlayerAPI.previous/next/toggleRepeat/toggleShuffle` and `Spicetify.Platform.UserAPI.getUser()`.
- SEEN native (MelodixNativeUi.java, CAPS_JS / engineOp `P.` = Melodix.Platform): `LibraryAPI.add/remove/contains`, `PlaylistAPI.add(uri,[uris],{})`, `RootlistAPI.createPlaylist(name)`, `PlayerAPI.addToQueue/getQueue/removeFromQueue/reorderQueue/clearQueue/insertIntoQueue`. Edit candidates (`PlaylistAPI.remove/removeTracks/rename/updateDescription/setDescription`) are only presence-probed, shapes UNKNOWN.
- SEEN by grep: no `getContents`, `getPlaylist`, `getMetadata`, `totalLength` reference in the bridge or native code or mocks.
- Conclusion: NOTHING that reads playlist contents is referenced. An API reader would be invented, so none is built. Deliverable = runtime probe + diagnostics.

## Real-phone evidence (measured, logged-in page, app Diagnostic)
announced 51, read 26 (aria-rowindex 2-27, none missing), 12 steps, 5804 ms, scroll 3518/4058 client 540 (at bottom), lazy marker, `grid-row`, DIV; record last written by the repair step.

## Mock (NOT Spotify) test/audit/playlist_sentinel_test.js
Sentinel/IntersectionObserver after the last loaded row, spacer for all 51 rows, DIV 540 px, rows kept in DOM; also a variant needing 600 ms dwell. Result: the current reader (HEAD) reads 51/51 in both, so it is NOT shown to get stuck in this model; no reader change was made (a park-on-last-row change was tried, gave no gain, reverted). Most likely reading of the phone record: the read was dropped (user left at ~6 s) or still running. The new Diagnostic distinguishes this.

## Implemented
- PLAYLIST_API_PROBE_JS (once per session, on a playlist page): function-key names only (depth 2, cap 60) of Platform objects matching /playlist|library|content|rootlist|metadata/i; log `playlist-api probe {...}` and Diagnostic "Sonde API".
- Diagnostic "Lecture playlist": announced, read, rendered, reader=scroll, elapsed ms at each write, state/stop reason (en cours / fin de liste / bloqué / abandon / page quittée / jeton périmé).
- Visible muted line "Chargement des titres suivants… (N sur T)" while reading an incomplete list; hidden at end; the existing gap note + Recharger remains for abandoned reads.
