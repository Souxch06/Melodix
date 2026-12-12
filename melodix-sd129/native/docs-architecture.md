# Melodix native UI : cartographie des dépendances

Périmètre : couche native `melodix-sd129/native/src/com/melodix/nativeui/MelodixNativeUi.java`, activité et WebView, moteur SpotiDuck `android/apk-extracted/assets/spotify_bridge.js`.
Source : lecture statique de la copie de travail de la branche `claude/native-ui` (le fichier Java a des modifications non commitées ; les numéros de ligne correspondent à cet état). Aucun code modifié, rien lancé.

Légende : **L** = lecture seule (la native lit le DOM ou l'état du moteur) ; **C** = commande (la native agit sur le moteur ou sur la page).

## 1. Lien (a) native vers la page et le moteur

| Lien | Fichier : fonction (ligne) | Sens | Type |
|---|---|---|---|
| `STATE_JS` : host, path, track, artist, cover, playing, pos, dur, shuffle, repeat, fav | MelodixNativeUi.java : `STATE_JS` (l.1746), lu par `tick()` (l.3352), `act()` (l.3324-3337) | page vers native | L |
| `HOME_JS` : user, login, shelves, quick | `HOME_JS` (l.1756), lu par `tick()` (l.3389) | page vers native | L |
| `LIBRARY_JS` : items h/t/s/i | `LIBRARY_JS` (l.3284), appelé l.2848 | page vers native | L |
| `SEARCH_JS` : items h/t/s/i | `SEARCH_JS` (l.3302), appelé l.1891, l.1920 | page vers native | L |
| `DETAIL_JS` : cnt, path, desc, ogimg, name, image, items, albums | `DETAIL_JS` (l.3261), appelé l.2928, l.2941 | page vers native | L |
| `CAPS_JS` : platform, libAdd, libRemove, libContains, plAdd, plCreate, queueAdd | l.2361, appelé l.1095, l.2415, l.2774 | page vers native | L |
| Mini-lecteur : `act()` | `act(String)` (l.3316) | native vers page | C |
| Commandes lecture (skip, play/pause, seek, shuffle, repeat, favori) | l.545, 568, 632, 639, 646, 653, 1493, 1586, 1612, 1622 | native vers page | C |
| Lecture de piste depuis une liste (clic DOM) | `ROW_PLAY_JS` (l.2548) appelé l.2595 ; `TRACK_PAGE_PLAY_JS` (l.2551) appelé l.2603 ; `[data-testid=play-button]` l.2963, l.3190 | native vers page | C (DOM) |
| Navigation Spotify | `navigate()` (l.1739) : clic sur `a[href]` ou `history.pushState` + `popstate` ; appelé l.809-812 | native vers page | C (DOM) |
| Connexion | clic `[data-testid="login-button"]` l.1055, l.3603 | native vers page | C (DOM) |
| Pagination bibliothèque | `TRACK_SCROLL_JS` (l.2535) ; écrit `window.__mlStarted`, `__mlPath`, `__mlOrder`, `__mlMap` | native vers page | C (état propre à la native) |
| Canvas | `window.AndBridge.setCanvasDisabled(...)` l.1083 | native vers pont Java | C |

## 2. Lien (b) WebView et activité

| Lien | Fichier : fonction (ligne) | Sens | Type |
|---|---|---|---|
| Point d'entrée | `MelodixNativeUi.attach(Activity)` (l.274), appelé par le hook smali dans `MainActivity.onCreate` (le hook n'est pas dans ce dépôt, non vérifié) | activité vers native | C |
| Accès à la WebView | `web()` (l.319) : réflexion sur le champ public **`G`** de l'activité, attendu `WebView` | native lit l'activité | L |
| Évaluation JS | `js(code, cb)` (l.326) : `WebView.evaluateJavascript` ; si pas de WebView, renvoie `null` au callback | native vers WebView | C |
| Conteneur | `webContainer()` (l.1734) : id `webViewContainer` via `getIdentifier` | native lit le layout | L |
| Affichage natif/web | `showWeb(boolean)` (l.1704) : masque ou affiche les enfants de `webViewContainer` (sauf `root`) et `btnSettings` ; `prerender` (l.1690) | native modifie la vue | C (vue) |
| Bouton SpotiDuck | `btnSettings` (id) masqué dans `attach` (l.274) et `tick` (l.3383) | native modifie la vue | C (vue) |
| Retour Android | `interceptBack()` (l.290) : proxy `Window.Callback` | window vers native | C |
| Chargement d'URL | `wv.loadUrl("https://open.spotify.com/")` dans `tick()` (l.3366) | native vers WebView | C |

## 3. Lien (c) native et moteur SpotiDuck (`spotify_bridge.js`)

### 3.1 Commandes `window.act*` (contrat explicite)

| Fonction native | Appel dans la native | Fonction définie dans le moteur (ligne) | Ce qu'elle fait dans le moteur |
|---|---|---|---|
| `actPlayPause` | l.632 (+ `window.actPlayPause&&window.actPlayPause(null)`) | l.1588 | clic `control-button-playpause` ou `window.pBtn` (l.1491) |
| `actSkipBack` | l.568, 1493, 1612 | l.1605 | `Melodix.Platform.PlayerAPI.previous()` |
| `actSkipForward` | l.545, 568, 1493, 1622 | l.1622 | `Melodix.Platform.PlayerAPI.next()` |
| `actRepeat` | l.646 | l.1639 | `PlayerAPI.toggleRepeat()` |
| `actShuffle` | l.639 | l.1674 | `PlayerAPI.toggleShuffle()` |
| `actAddToFav` | l.653 | l.1697 | clic sur le bouton favori du widget now-playing, puis `addAndAuto` |
| `actSeek(pos)` | l.1586 | l.1710 | écrit la valeur de `input[type=range]` de la barre de progression, puis `change` |

Comportement côté native (`act`, l.3316) : vérifie `typeof window.<nom> === "function"` ; sinon renvoie `"missing"` et affiche un toast « Commande non exécutée ». Ce contrôle est le seul filet : la native ne crashe pas si une fonction disparaît.

Toutes les fonctions `act*` listées dans la native existent dans le moteur (7/7, vérifié par grep). Aucune fonction `act*` n'est définie par la native.

### 3.2 Globales lues par `STATE_JS`

| Globale | Écrite dans le moteur | Lecture native |
|---|---|---|
| `window.track` | l.1908-1910 (`addAndAuto`) | `STATE_JS`, champ `track` (string sinon `''`) |
| `window.artist` | l.1915-1917 | champ `artist` |
| `window.cover` | l.1979-1981 | champ `cover` |
| `window.playing` | l.16 (initial `false`), l.1540 (`manageAll`) | champ `playing` (`=== true`) |

Si ces globales changent de type, `STATE_JS` les ramène à des valeurs par défaut sans erreur visible.

### 3.3 `window.Melodix.Platform` (moteur vers native, via API Spotify)

- Capturé par `hookMelodixPlatform` (l.31-55) : parcours de `require.m` (webpack) ; expose `window.Melodix.Platform` et `window.Melodix.CosmosAsync`.
- Lu par `CAPS_JS` (l.2361) : `platform`, `LibraryAPI.add/remove/contains`, `PlaylistAPI.add`, `RootlistAPI.createPlaylist`, `PlayerAPI.addToQueue`.
- Écrit par la native via `engineOp(expr, cb)` (l.2370) : `P.PlayerAPI.addToQueue` (l.2422), `P.LibraryAPI.contains` (l.2429), `P.LibraryAPI.add|remove` (l.2440), `P.PlaylistAPI.add` (l.2464), `P.RootlistAPI.createPlaylist` (l.2789).
- `engineOp` attend le résultat via `window.__melRes` (sondage toutes les 250 ms, 32 essais max, puis erreur « pas de réponse »).

### 3.4 `window.mediaLib` (moteur vers native)

- Écrit par le moteur (l.2328) ; lu par `HOME_JS` pour la liste `quick` (`mediaLib.playlists`, champs `name`, `id`, `image`).
- Absent = `quick` vide. Pas de crash.

### 3.5 Pont Java `AndBridge`

- Le moteur appelle 33 fois `AndBridge.*` (ex. `recMediaStatus`, `wakeUp`, `manageTShut`, `manageTSleep`, `nativeFetch`, `deferMessage`).
- `AndBridge` est exposé par l'app hôte (SpotiDuck), **pas dans ce dépôt** (seuls des tests le référencent : `tests/android/LocalBridgeInstrumentation.java`).
- La native appelle `AndBridge.setCanvasDisabled` (l.1083) via la page.

## 4. Globales écrites par la native sur la page

| Globale | Écrite | Lue par | Lue par le moteur ? |
|---|---|---|---|
| `window.__melNativeUi` | `STATE_JS` (l.1747) | non | non (0 occurrence) |
| `window.__melRes` | `engineOp` (l.2378) | `pollOp` (l.2385) | non |
| `window.__mlStarted`, `__mlPath`, `__mlOrder`, `__mlMap` | `TRACK_SCROLL_JS` (l.2539), reset l.2902 | `TRACK_SCROLL_JS` | non |

Aucune de ces globales n'est lue par le moteur : elles n'ont pas de dépendance dans ce sens.

## 5. Points de rupture (changement d'interface vs moteur)

Une modification de la couche native **ne peut pas casser le moteur** tant qu'elle ne fait que lire le DOM et appeler `act*` : le moteur n'a aucune connaissance de la native (0 référence à `__melNativeUi`, `__melRes`, `__mlStarted` dans `spotify_bridge.js`).

En revanche, ces points cassent la chaîne native-moteur :

1. **Renommage ou suppression d'un `window.act*`** : pas de crash, mais toast « Commande non exécutée » à chaque appel.
2. **Changement de forme de `window.Melodix.Platform`** (méthodes `PlayerAPI`, `LibraryAPI`, `PlaylistAPI`, `RootlistAPI`) : `CAPS_JS` passe à `false`, les actions de bibliothèque sont désactivées ; `engineOp` renvoie une erreur capturée (`ok:0`).
3. **Changement du nom ou des types de `track`, `artist`, `cover`, `playing`** : valeurs par défaut silencieuses dans `STATE_JS`.
4. **Changement des noms `AndBridge.*`** côté hôte : erreurs JS dans le moteur, qui ne concernent pas directement la native.
5. **Sélecteurs DOM de Spotify** (`control-button-*`, `play-button`, `login-button`, `tracklist-row`, `main a[href^="/track/"]`, `input[type=range]`, `now-playing-widget`) : les commandes DOM et les lectures `*_JS` échouent sans erreur visible. Ce risque vient du site Spotify, pas du moteur SpotiDuck.
6. **Champ `G` de l'activité** : si renommé, `web()` renvoie `null`, tous les `js()` deviennent muets (callbacks à `null`).

## 6. Contrats implicites (noms attendus côté native)

- **Champs JSON de `STATE_JS`** : `host` (valeur attendue `"open.spotify.com"`), `path` (`"/"`, `"/search…"`, `"/collection/tracks"`), `track`, `artist`, `cover`, `playing`, `pos`, `dur`, `shuffle`, `repeat` (0 aucun, 1 un, 2 mixed), `fav`.
- **Champs de `HOME_JS`** : `shelves[].t`, `shelves[].items[].{t,s,i,h,round}`, `quick[].{t,i,h}`, `user`, `login`.
- **Champs de `LIBRARY_JS` / `SEARCH_JS`** : `items[].{h,t,s,i}`, `path`.
- **Champs de `DETAIL_JS`** : `items`, `albums`, `cnt.{mainTrack,testidRow,roleRow,allTrack}`, `name`, `image`, `desc`, `ogimg`, `path`.
- **Formes de retour** : `act` renvoie les chaînes `"ok"` ou `"missing"` (test `contains("\"ok\"")`) ; `engineOp` attend `{ok:1,v}` ou `{ok:0,e}` dans `window.__melRes`.
- **Routes Spotify** codées en dur dans la native : `/playlist/`, `/album/`, `/artist/`, `/show/`, `/track/`, `/collection/tracks`, `/search`, `/`.
- **Identifiants Android** : `btnSettings`, `webViewContainer` (`getIdentifier`), package de l'application (`activity.getPackageName()`).
- **Accès réflexif** : champ `G` de `MainActivity`.

## 7. Limites de cette analyse

- Aucun test d'exécution : les liens ci-dessus viennent de la lecture du code et de `grep`.
- Le hook smali de `attach` et la classe `AndBridge` ne sont pas dans ce dépôt.
- Les lignes peuvent décaler si `MelodixNativeUi.java` change (modifications non commitées présentes).
