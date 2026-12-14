# Player audit: native holds vs engine state (by reading)

File: `melodix-sd129/native/src/com/melodix/nativeui/MelodixNativeUi.java` (line numbers at the commit that adds this file).
Nothing here was run on a device or against Spotify. The CI smoke uses a MOCK engine (`window.__mp`): it checks the native reading and display, never the real engine.

## Accessible state (new)
`stateText(kind, state)` (about l.1240) feeds `setStateDescription` by reflection from API 30 (the dex compiles against API 25). Shuffle: Activé / Désactivé. Repeat: Désactivée / Tout / Un titre. Heart: Aimé / Non aimé. Content descriptions are unchanged (the smoke finds controls by them: Aléatoire, Répéter, Lecture/Pause, J’aime / Retirer des titres aimés). `setOn` (l.393) already exposes checkable + checked, which is what uiautomator dumps; uiautomator does not dump stateDescription, so the emulator checks assert `checked`, and the text itself is covered by the JVM test.

## Flow of a press
1. `tap(key)` (l.481, `tapOk` l.462): 150 ms per command key, so a double tap is one command.
2. `togglePlay` (l.1281) / `toggleShuffle` (l.1292) / `toggleRepeat` (l.1311) / `toggleFav` (l.1321): flip the shown value, set a 1.5 s hold, call `act()`.
3. `act()` (l.6681): runs the call in the page after `typeof window.X === "function"` and the `ACT_TARGET` guard (l.6669). On `noop`/`missing`/null result it clears that command's hold only, records the failure, toasts at most every 4 s and re-reads the state.
4. `updateMini` (l.1340+): `holdSettled` (l.439: hold expired or engine agrees) decides whether the engine's value replaces the shown one, and logs `settled X shown= engine= confirmed|reverted`.

## Findings (risk of showing a state the engine did not confirm)
- R1, bounded (<= 1.5 s): the heart sends a blind toggle (`actAddToFav()`, l.1326) while play and shuffle send an explicit target (`playCall` l.1280, `shuffleCall` l.453, which compares the button's real aria-checked first). If the shown heart differs from the engine's (read absent, `favRead` false), the toggle inverts the engine's real state and the optimistic heart shows the opposite for up to the hold, then the engine's value wins. Not fixed: the engine's real fav-button attribute is not testable here; a `favCall(target)` like `shuffleCall` is the fix if it is observed on a device.
- R2, bounded: repeat is a cycle the native side advances from its own shown value (l.1311). Two presses 150 ms+ apart advance both sides alike; a press while the shown value is stale (`repeatRead` false) can show a step the engine does not take; the hold expiry then restores the engine's value (log `reverted`).
- R3, bounded (1.5 s): an engine slower than the hold (buffering) makes the control flip back and then forward: the screen shows the engine's last read, never an invented state.
- R4: `clearPlayerState` (l.1331) clears holds, play and stall state but not `curShuffle/curRepeat/curFav`. When the page then has no shuffle/repeat button (`shuffleRead`/`repeatRead` false) the previous values stay shown, because `shuffleShown`/`repeatShown` treat "no button" as "no read". They are the last confirmed values, not an invention, but they are not re-confirmed either.
- R5: `togglePlay` restarts the progress ticker at once (l.1286) and a refused `actPlayPause` only clears `holdPlay`; the bar can run for about a second before the next read. `playStalled` (l.432, 10 s) and `interpFresh` (l.430, 15 s) then bound the guessed bar.
- R6: a refused `actSeek` does not clear `seekUntil` in `act()` (only play/fav/shuffle/repeat are cleared): the bar stays at the dragged point for at most the 2.5 s of `seekHeld` (l.460).
- R7: `toggleFav` drops the saved Titres likés page (`dropLikedPage` l.1320) before the engine answers; a refused command leaves a re-read of the list, not a wrong state.
- OK: `reloadPage` (l.5203) clears the four holds and the seek hold, so a press before a reload never holds a state after it. An empty title for under 2 s keeps the player (hideDue); after 2 s `clearPlayerState` runs. Shuffle has one retry at 900 ms guarded by the latest press id (`shuffleRetry` l.451), and its call never flips a button that already matches.

No defect was found that needs a failing JVM test first; R1, R2, R4 are documented risks, not changed.

## Emulator checks added (scripts/smoke_checks_player.sh)
All player ones are MOCK engine (never Spotify validation), `nc_nav_real` is the REAL anonymous web page. Each prints OK / FAIL / NOT VERIFIED as `smoke-check` lines; helpers are pure and covered by `melodix-sd129/native/test/smoke-sim/player.sh`.
- shuffle: `checked` flips, `press shuffle shown=` then `settled shuffle ... confirmed` (logcat).
- repeat x3: settled sequence shown=1, 2, 0 all confirmed; checked true, true, false.
- play/pause: label Pause -> Lecture -> Pause. Heart: J’aime false -> Retirer des titres aimés true, settled confirmed.
- next: the mock received `next`; a title change is NOT VERIFIED (the mock only records the call).
- seek: elapsed text near 100 s after a drag to 50 %; if not, NOT VERIFIED (the mock's range input may not be read back), never FAIL.
- tabs: back from the full player shows the previous screen with the mini-player; the mini-player is on Rechercher, Bibliothèque, Accueil.
- REAL page: Accueil top playlist card unchanged after open + Retour and after a tab round trip; Rechercher shows "Parcourir tout" again; `force-stop` + relaunch reopens the playlist (restoreNav, 6 h window). Real page content may change between loads, which would show as FAIL on the top-card comparison; check the dump before blaming the app.
