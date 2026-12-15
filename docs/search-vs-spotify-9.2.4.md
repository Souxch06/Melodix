# Search: Melodix vs the official Spotify 9.2.4 APK

Method: resource strings of the official APK (apktool `-s`, 11,674 strings) and class names in its 14 dex files. **Strings and names only: no layout, no ordering logic, no network behaviour was seen, the app was not run.** Melodix side: `MelodixNativeUi.java` at the commit that adds this file.

## What the official APK shows (observed strings)
- Field hint "What do you want to listen to?"; "Cancel" beside the field while typing; "Clear".
- Start / empty field: "Recent searches", "Clear recent searches" (confirmation "Are you sure you want to clear your recent searches?"), "Remove recent search"; "Suggestions"; "View all results for “%1$s”"; suggestion row accessibility "Add suggestion “%1$s”"; browse area "Browse all".
- Filter chips (`filter_chip_title_*`): All, Songs, Artists, Albums, Playlists, Podcasts, Profiles, Episodes, Audiobooks.
- Result type labels (`search_main_entity_subtitle_*`): Album, Compilation, EP, Single, Artist, Episode, Podcast, Audiobook, Author, Event, Genre, Music video, Playlist, Chapter, Profile, Song, Venue, Work; "Verified"; "Lyrics match" / "Lyrics:"; "New release"; "Releases on %1$s" / "Coming soon"; "Show all" / "Hide all" for alternate versions of a track.
- No result: `Couldn't find "%1$s"` + "Try searching again using a different spelling or keyword."; error: "Something went wrong." / "Have another go?" / "Try again".
- Classes: `com.spotify.searchview.proto` (MainViewResponse, genre tags), search history clean-up, autocomplete (feature flag `autocomplete_improvement_two_lines`). Suggestions therefore come from a server autocomplete: not reproducible locally.

## Melodix before this change vs the official
| Point | Melodix | Official | Action |
|---|---|---|---|
| Field hint, Cancel, Clear | present (« Que voulez-vous écouter ? », Annuler, ✕) | same | none |
| Chips | Tout, Titres, Artistes, Albums, Playlists | + Podcasts, Profiles, Episodes, Audiobooks | added Podcasts, Profils, Épisodes, Livres audio: they filter what the "Tout" page returned (no own type page is read for them) |
| Result type labels / group headings | Titre, Artiste, Album, Playlist, Podcast | + Episode, Profile, Audiobook | added Épisode, Profil, Livre audio (labels, headings, order) |
| While typing | the full search after 450 ms, skeleton meanwhile | suggestion rows at once, "View all results for ..." | added at once: « Voir tous les résultats pour « q » » + the recent searches that contain the text. **Local only** (no server autocomplete) |
| Recent searches | list, ✕ per row, « Effacer l'historique » with no question | "Clear recent searches" after a confirmation | label « Effacer les recherches récentes » + confirmation (respects the "Confirmer avant d'effacer" setting) |
| Loading text | « Recherche « q »… », « Nouvelle tentative… » | skeleton only | text removed |
| No result / error | « Aucun résultat pour « q » » + advice; error block with Réessayer | same texts | none |
| Not done | | verified badge, lyrics match, new release / release date, alternate track versions, genres in results, "Premium only" rows | need markup the hidden page does not give or cannot be read from strings |

## Unknown without a phone
Real result ordering of the "Tout" page, the chips' real order, what the real suggestions contain, and how the web page renders Podcasts, Profiles and Episodes sections in this engine (the new chips only show what the page returned).
