# Settings parity: Spotify Android 9.2.4.2659 (from its APK strings) against Melodix

Source: the 128 `settings_item_*_title` strings and the 17 `settings_page_*_title` strings of the official APK (see `docs/spotify-reference-9.2.4.md`). Strings give the list of items, not their order or defaults. Status: REAL = native control with a real effect; WEB = read/set on Spotify's web preferences page (selectors unverified, row hidden when absent); INTENT = real Android screen; LINK = Spotify web page; NO = absent, with the reason. A NO is never replaced by a decorative control.

| Spotify page | Items in the APK | Melodix | Status |
|---|---|---|---|
| Account | account overview, username, email, login methods, cancel plan, close account, free plan | Profile read from the page, Plan Premium, Données personnelles | LINK / REAL (profile best effort) |
| Content and display | Allow explicit content, Canvas, App language, Languages for music, App icon, Reduce animations, Show unplayable songs, Music videos, Larger video in Now Playing Bar, Actions next to play button, Keep Spotify open, Local audio files | explicit (WEB), Canvas (engine), app language (INTENT), animations (REAL), keep screen on in the player (REAL) | partial |
| | Show unplayable songs | "Afficher les titres indisponibles" (default on, as before): off hides the greyed rows in track lists; they are still counted, so the header keeps the real total | REAL |
| | Music language, App icon, music videos, larger video, play-button actions, local audio files | no equivalent in the hidden-web-page engine | NO |
| Playback | Crossfade (slider, seconds), Gapless playback, Automix, Autoplay, Mono audio, Equalizer, Volume normalization, Volume level (Quiet/Normal/Loud), Shuffle algorithm (Standard / Fewer repeats), Smart Shuffle, Volume control for podcasts | crossfade, gapless, automix, autoplay, mono, normalization (WEB switches), equalizer (INTENT when a handler exists) | partial |
| | Crossfade seconds, Volume level, Shuffle algorithm, Smart Shuffle | need the real web controls (not seen): NOT built rather than guessed | NO until verified |
| Media quality | Wi-Fi / Cellular streaming quality, Auto-adjust, audio download quality, Audio-only podcasts | stream quality (WEB select) | partial |
| | download quality, downloads over cellular | no offline storage in the engine | NO |
| Data-saving and offline | Data saver mode (Automatic / Always on / Always off), Offline mode, Offline access, Cache limit, Clear cache, Remove all downloads, Storage breakdown | data saver switch (REAL: smaller covers, slower reads), cache sizes and Vider (REAL) | partial |
| | Data saver mode Automatique / Toujours activé / Toujours désactivé | Automatique follows Android's Data Saver (getRestrictBackgroundStatus); the two CI checks were rewritten for the three-way control | REAL |
| | Offline mode, offline access, cache limit, downloads | engine has no offline store / cache size control | NO |
| Privacy and social | Private session, listening activity, followers, public playlists, recently played artists, blocked users, ad partners, personalized recommendations, Account Privacy | local history clear (REAL) | NO for the account-side items (need Spotify account APIs the engine does not expose) |
| Apps and devices | Spotify Connect control, Device broadcast status, Local device visibility, Alexa, Waze, Google Maps, Samsung, All connected apps | Bluetooth (INTENT) | NO (Connect and partner integrations are not in the web player) |
| Advertising | ad preferences, tailored ads | none | NO |
| Library layout | list / grid, sort | REAL (persisted) | REAL |
| Save locations | where saved playlists/albums go | none | NO |
| About and support | Version, Third-party licenses, Terms, Privacy, Cookies, Report a problem, Support | version, package, certificate, terms, privacy, Diagnostic | REAL / LINK; licenses NO |

Next steps that need a decision or a real-page check, not guesses: the Playback NO rows (read the real web preferences page on a signed-in session), the data saver "Automatic" change with its two smoke checks, and a French wording source (the base APK has no French).
