# Audit of commit 179f60f7 / APK 1030299 (direct play)

Scope: `NET_HOOK_JS`, `NET_PLAY_JS`, `directPlay`, `startTapWatch`, the Diagnostic line. Evidence: code reading + automated tests (mock `fetch`, JVM). **Nothing here proves that Spotify accepts a replayed command: no real play request has been captured yet.**

| # | Finding in 179f60f7 | Risk | Status |
|---|---|---|---|
| 1 | The capture object `window.__mlNet` (holds the page's own Authorization header in memory) was an enumerable global | Any script of the page could list it | Fixed: non-enumerable property. (The page's scripts can still read the page's own fetches; nothing leaves the page.) Test: direct_play_test.js |
| 2 | Redacted shape showed any number and any key name | A long numeric id or an odd key could leak | Fixed: numbers >= 100000 -> `num`, keys not identifier-like -> `key`. Tests |
| 3 | A captured command was replayed with its old `seek_to`, `initially_paused`, `skip_to.track_index`, explicit `pages`/`restrictions`, old `metadata` | Wrong start position, no sound, wrong or stale track list, wrong context | Fixed: context rebuilt as `{uri,url,metadata:{}}`, those options removed. Test |
| 4 | `play_origin.feature_identifier` kept the captured type | Album replayed as "playlist" | Fixed: follows the replayed context type. Test |
| 5 | A command captured while playing on another device (`from/D1/to/D2`) could be replayed | Would drive another device | Fixed: refused (absent 4). Test |
| 6 | No age limit; HTTP 401/403 counted as a failure | A dead token tripped the breaker for the whole session | Fixed: > 45 min is refused and forgotten; 401/403 forgets the command and does not count as a failure. JVM + JS tests |
| 7 | Only `endpoint:"play"` + `context` were checked | pause/resume kept as play | Fixed (`endpoint === "play"` re-checked at replay). Test |
| 8 | Direct send marked as sent only when the engine op answered (up to 8 s) | The watch could click the row on top of a command still travelling (double start) | Fixed: pending counts as sent; the escalation grace is 5 s for a direct send (3 s otherwise); a new tap clears the previous state |
| 9 | "Started" = `title equals` OR link matches, with the UI `playing` flag | A same-named track, or a play button that flips before audio, counted as started | Fixed: the player's link decides when read; audio start also needs the position to advance 400 ms (or 3 s of matching when the position is unreadable). JVM tests. Limit: the position is the web player's progress bar, not an audio-output measurement |
| 10 | A track listed twice was sent by `track_uri` | Plays the first copy: wrong "next" | Fixed: such tracks never use the direct path (the row click knows the row). JVM tests |
| 11 | After the automatic switch-off | The path must stay off and the row click must work alone | Verified by JVM tests (`DirectPlay`): off stays off, a late confirmation cannot re-enable; `directPlay` calls the fallback at once. The state is per app session (restarting the app retries) |
| 12 | The re-press after "another track started first" used the row click only | Skipped the direct path | Changed: resends the direct command once, row click as fallback |

## Still unknown (needs a phone)
- Whether this engine's page sends its play command with `fetch` (the Diagnostic line "Commande de lecture" says "aucune commande de lecture capturée" otherwise).
- The real request shape, and whether a replay is accepted. Private endpoints may change or refuse replays; the design assumes neither.
- Shuffle: the command carries the current shuffle/repeat from Melodix's state, which can lag the engine's by a poll.

## Kept
The row-click path (buttons, mouse sequence, last-resort track page with a warning) is unchanged and still the fallback and the check. SpotiDuck (auth, sessions, audio engine, MediaSession) is untouched.

## First real evidence (user's phone, APK 1030299, Diagnostic lines pasted by the user, 2026-12-15)
- The web player of this engine **does** send its play command with `fetch`: it was captured. Shape (redacted by the app, no token or id): `gew1-spclient.spotify.com/connect-state/v1/player/command/from/*/to/* {command:{context:{uri:uri(track),url:ctxurl,metadata:{}},play_origin:{feature_identifier:"auto_play_on_load",feature_version:str,referrer_identifier:"deeplink"},options:{license:"tft",skip_to:{},player_options_override:{}},logging_params:{page_instance_ids:[],interaction_ids:[],command_id:str},endpoint:"play"}}`.
- The captured command was the page's own autoplay of a track opened by deep link, not a playlist tap. It was replayed with the playlist as context and `skip_to.track_uri`: **HTTP 200, two confirmed starts, zero failures** (link of the player = tapped track, position advancing). So the replay was accepted at least for these two taps, on this account.
- Latency: "joue après 3219 ms" for a direct start (includes the watch's 0.7 s first poll and the 400 ms position proof): the split is now logged (HTTP time, title read time, audio proof time).
- `license:"tft"` and `feature_version` are the page's own values and are kept as captured.
- Not yet shown: that the track that follows is the playlist's next one. Since this commit the Diagnostic line logs, after a confirmed start, what the player moved on to against the list ("suite : attendue X, obtenue Y").
- The playlist line showed 20131 ms in that run (1742 ms earlier): the read itself replayed at 558 ms, so the rest is the page becoming ready; not investigated.
