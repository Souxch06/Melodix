# Playback logic: Melodix vs the official Spotify 9.2.4 APK

Method: strings read (bounded, `strings | grep`) in the 14 dex files of the official APK the user uploaded (Spotify 9.2.4.2659). **Class and field names only; no logic was decompiled, the app was not run.** Everything about Melodix comes from `MelodixNativeUi.java` at commit c7c8641e.

## What the official app does (observed names)
- A play is one command object: `PlayCommand` / `PreparePlayCommand` (`com.spotify.player.model.command`), with `context` (`CONTEXT_URI`, paged: `PAGE_INDEX`, `PAGE_URL`, `NEXT_PAGE_URL`), `playOrigin` (`PlayOrigin`, `FEATURE_IDENTIFIER`), `options` (`PreparePlayOptions`), `skipTo` (`skipToUri`, `skipToUid`, plus `skip_to_index_in_queue`), `seekTo`, player-option overrides (`SHUFFLING_CONTEXT`, `REPEATING_CONTEXT`, `REPEATING_TRACK`), `SESSION_ID`.
- `PreparePlay` exists next to `Play`: the player is told what is about to be played before the user presses.
- Context enhancement / smart shuffle (`CONTEXT_ENHANCEMENT`, `smart_shuffle_element_state_*`) is part of the context handling.

## What Melodix does
- A row tap does not send a command: it presses the hidden web page's own row (its play button, then mouse clicks), and the web player builds the command. Fallback: the track's own page (album context).
- Play/pause: `actPlayPause(true|false)` explicit target, repeated up to 4 times while the engine still says paused.
- Next/previous, shuffle, repeat: the engine's `act*` functions, i.e. clicks on the web player's buttons. `Melodix.Platform` is absent on the phone (Diagnostic "Sonde API": platform:false), so no `PlayerAPI` calls.

## Differences that explain the bugs seen
1. Official: explicit `context + skipTo(uid/uri)`, independent of any screen. Melodix: depends on a DOM row being mounted, hydrated and the page being the active device → wrong first track, late start, needing several taps.
2. Official: `PreparePlay` warms up. Melodix: nothing before the tap.
3. Official: the playlist is the context whatever the path. Melodix: the track-page fallback played in the album context, so "next" differed (fallback now last resort, with a warning).
4. Official: shuffle/repeat travel inside the play command. Melodix: set afterwards by button clicks.

## Not done (idea, unverified)
Capture the web player's own play request (same fetch hook as the playlist replay) and replay it with another `skip_to`. Would remove the DOM dependency; needs a first play to be captured and the request shape is not known on this device.
