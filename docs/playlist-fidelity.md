# Playlist page: fidelity to Spotify Android

Reference: **from memory of the official app, NOT verified**. No copy of the official Spotify Android app is available here (all APKs on disk are Melodix/SpotiDuck builds), so no element below was compared with the real screen. Status is read from the code (`renderDetail`, `addRows`, `attachMenu`) and from the CI screenshot `native-playlist.png` (mock-fed page).

| Element (Spotify Android) | Melodix | Status |
|---|---|---|
| Back arrow, centred elevated cover, gradient from the cover colour | yes (average cover colour, 4 dp corners) | present, look unverified |
| Title (bold, left), description, owner row with round avatar | yes (avatar only when the page shows one) | present |
| Meta line (saves, duration) | kind, announced count, duration when every row reports it; **no saves count** | partial: the page value is not read |
| Heart: save the playlist/album to the library | **added in this change** (`pageSaveHeart`, LibraryAPI contains/add/remove, confirm before removing) | new, untested on a real page |
| Download | none: needs Premium offline storage that the engine does not expose | not possible, not faked |
| Share, ⋯ sheet (queue, add to playlist, remove, like, go to album/artist, share) | yes | present |
| Shuffle toggle, big Play / Pause | yes; Pause shown for the page that started playback | present (previous commit) |
| Search in playlist, sort chip | yes (from 8 rows; Ordre / Titre A-Z / Artiste A-Z) | present; Spotify's own sort names unverified |
| Row: cover, title (green + equaliser when playing), artist, E badge, ⋯ | yes; unavailable rows greyed | present |
| Row heart | a heart on every row; Spotify shows a green check only on saved rows | differs, kept on purpose (like/unlike in one tap) |
| Swipe a row to queue it | no | missing |
| Sticky bar with title and play on scroll | yes | present |
| "Add songs" / recommendations for the user's own playlists | no | missing |
| Collaborators, invite | no | missing, needs engine support |

Needs from the user to go further: screenshots of the real Spotify playlist page (own playlist, followed playlist, album) on the same phone, top and bottom, so each row can be compared instead of guessed.

## Update (batch 2, from the user's screenshots of the real app and the 9.2.4 APK strings)
- Done: vertical ⋮ menu button (rows and page); back and ⋮ on dark translucent discs at the top corners; menu row "Accéder à la file d'attente" ("Go to Queue" in the APK).
- Still different: the action row (Spotify: small cover, download, share; ⋮ moved to the top), "+" owner chip, own-playlist chips (Ajouter, Modifier, Nom et informations), the 5-tab bar, saves count, "Exclure du profil d'écoute", "Afficher les crédits", "Afficher le code Spotify". No emulator or phone check of this batch.
