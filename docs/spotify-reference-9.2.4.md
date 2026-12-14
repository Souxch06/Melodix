# Spotify Android 9.2.4.2659: what the official APK shows (REA, read-only)

Method: `ecc:leanrea` (local CLI, bounded slices). Target: the APK the user uploaded in five parts (concatenated, then three nested zips). Decoded with apktool 2.9.3 (`-s`: resources only, no code) in a scratch directory. Nothing was run, nothing was copied into Melodix: only labels and structure are noted here.

## Provenance (observed)
- Package `com.spotify.music`, versionName `9.2.4.2659`, versionCode `148916405`, 14 dex files, 4043 entries, 101,669,884 bytes.
- No v1 (JAR) signature. The v2 and v3 blocks carry the same signer certificate, SHA-256 `6505b181933344f93893d586e399b94616183f04349cb572a9e81a3335e28ffd`. (An earlier version of this note gave two other values: they came from a parser that read the wrong slice of the signing block; the fixed parser gives, on Melodix's own APK, exactly the certificate apksigner reports, e3ceb66f…802f.) The value is NOT checked against a published Spotify certificate (none available here): the file's authenticity rests on the user saying it is the official app.
- It is a base APK: `res/values` (English, 11,674 strings) only, **no French** (`values-fr` absent). French wording needs the language split (`split_config.fr.apk`).

## Settings structure (strings seen; the item-to-section mapping is inferred, the code is not decoded)
Page title `Playback` (`settings_page_playback_title`). Section titles that exist: Offline, Track transitions, Listening controls, Audio streaming quality, Download quality, Downloads and streaming, Videos and Canvas, Video streaming quality, Storage, Library layout, Display preferences, Content preferences, Social features, Listening visibility.

Items with their exact English title / description:
- Crossfade: "Adjust the length of fading and overlap in between tracks." (slider, seconds: `%1$d s`)
- Gapless playback: "Removes any gaps or pauses that may occur in between tracks."
- Automix: "Allows seamless transitions between songs on certain playlists."
- Autoplay: "Similar content will play when what you're listening to ends."
- Mono audio: "Left and right speakers play the same audio."
- Equalizer: "Adjust different frequencies to enhance your audio experience." (presets: Acoustic, Bass booster, Bass reducer, Classical, Dance, Deep, Electronic, Flat, HipHop, Jazz, Latin, Loudness, Lounge, Piano, Pop, RnB, Rock, Small speakers, Spoken word, Treble booster, Treble reducer, Vocal booster; bands 60 Hz, 150 Hz, 400 Hz, 1 kHz, 2.4 kHz, 15 kHz)
- Volume normalization: "Sets the same loudness level for all tracks."; Volume level: Quiet / Normal / Loud, "Adjust the volume for your environment.", note "A loud volume level may diminish audio quality."
- Wi-Fi streaming quality / Cellular streaming quality (Low 24 kbps, Normal 96 kbps, High 160 kbps, Very high 320 kbps, Lossless); Auto-adjust: "Your Wi-Fi and cellular streaming quality adjust based on your network bandwidth."; Audio download quality; Data saver mode (Automatic / Always on / Always off); Offline mode.
- Allow explicit content, Canvas, Show unplayable songs, Device broadcast status, Spotify Connect control, Private session.

## Track context menu (strings seen)
Share, Add to playlist, Add to Queue, Go to Queue, Play next, Go to song radio / artist radio / album radio, Hide this song, Sleep timer, Download. The French menu in the user's screenshot also shows "Exclure du profil d'écoute", "Afficher les crédits du titre", "Afficher le code Spotify", "Lancer un Jam" (Premium): their keys were not searched yet.

## Limits
Strings give labels, descriptions and the set of options, not the layout, the order within a section, the defaults, or which options are server-driven or Premium-only. That needs the decoded code (smali/Compose), not done here.
