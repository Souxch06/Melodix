# Features absent from Melodix: can the engine really provide them?

Engine = SpotiDuck 1.2.9: a hidden WebView on open.spotify.com (the desktop web player). Evidence below comes from the public web player bundle
fetched on 2026-12-15 (`open.spotifycdn.com/cdn/build/web-player/web-player.a7dfa184.js`, 5.3 MB, read with grep only) and from the official
Android APK 9.2.4 strings. Nothing was run against a signed-in account.

| Feature | What the web player has (seen) | Real integration path | Status |
|---|---|---|---|
| Spotify Connect / Appareils | A device picker with states PREMIUM_REQUIRED, NOT_INSTALLED, UNSUPPORTED_URI, INCOMPATIBLE, NOT_AUTHORIZED, UNAVAILABLE, AD_PLAYING, WAKING_UP; a Platform service registered as `ConnectAPI` (also `ConnectDevicesAPI`, `ConnectDeviceManagementAPI`); methods `getDevices` (12 hits) and `transferPlayback(deviceId, loggingParams)` | A native device list from `Melodix.Platform.ConnectAPI` (the engine already exposes `Platform`, used for library, queue, playlists): list devices, transfer playback. Exact method signatures must be read on a signed-in phone first | Probe widened: the Diagnostic "Sonde API" now lists Connect/device methods on the phone. Not built until those names are seen |
| Jam (session d'écoute partagée) | Menu actions `start-jam`, `listen-along`; a social-session event model (update, session_ended, joined, left) | Same Platform route (social session API); Spotify requires Premium to start a Jam | Probe widened (social/session); not built |
| Paroles | Route chunk `xpui-routes-lyrics`, `lyrics-line` test id, lyrics colour variables | Done in Melodix (Paroles panel reading the web lyrics view; hidden when the page has no lyrics button) | Built, MOCK-tested only |
| Télécharger (hors ligne) | Only a "download the desktop app" page (`download-page.download-button`, Microsoft Store image): the web player has no offline storage | None: the engine cannot store tracks offline | Impossible, not faked |
| Onglet Premium | Marketing / account pages on www.spotify.com | Only a link: the rules forbid a setting or tab that just opens a web page | Not added |
| Radio du titre | Menu action `go-to-radio` in the web player; APK string "Go to song radio" | Possible later through the page's own menu action or route; needs the real route seen on a signed-in page | Not built |

Next step that needs the phone: open Paramètres > Diagnostic after a signed-in session and copy the "Sonde API" line; it names the Connect,
social-session, lyrics and offline methods the engine exposes. Devices and Jam are built only on those real names.
