# Melodix — interface Android native : audit Spotify / SpotiDuck et architecture cible

Branche : `claude/native-ui` (partie de `claude/glass-parity`, base SD129 validée). `main` n'est pas touché.

## 1. Sources auditées

| Source | Version | Contenu examiné |
|---|---|---|
| Spotify Android (APK de référence, non versionné) | 9.2.4.2659, minSdk 24, targetSdk 37 | manifeste, 14 DEX (111 924 classes), 1 367 layouts, valeurs (dimens, couleurs, styles), polices |
| SpotiDuck 1.2.9 | APK `802600dc…` | manifeste, smali, layouts, `assets/*.js` (moteur) |

Outils : apktool 2.12.1 (ressources), lecture directe des tables de classes DEX (script Python), pas de décompilation Java.

## 2. Comment Spotify construit son interface Android

**Application native à activité principale unique.** `com.spotify.music.SpotifyMainActivity` (82 activités au total : connexion, paiement, WebViews d'aide, lecteur dédié `NowPlayingActivity`, paroles plein écran…). Les écrans de navigation sont des fragments dans un conteneur unique.

**Squelette d'écran (`res/layout/vertical_main.xml`, téléphone)** — un `MainLayout` (ConstraintLayout) :

```
MainLayout
├─ CoordinatorLayout ─ MainLayoutFragmentContainerView ─ FragmentContainerView   ← pages (Accueil, Recherche…)
├─ MainLayoutGradientView bottom_gradient / bottom_gradient_black_fade (48 dp)   ← fondu noir sous le contenu
├─ MainLayoutContentContainerView now_playing_view_container                     ← mini-lecteur
├─ MainLayoutContentContainerView navigation_bar                                 ← barre inférieure
├─ insets : status_bar_placeholder, navigation_bar_window_insets_space, ime_window_insets_space
├─ EncoreViewStub fragment_overlay_container, snackbarContainer, tooltip_container, bannerContainer
```

Variantes `horizontal_main.xml` (paysage) et `large_main.xml` (tablette).

**Système de design « Encore ».** Les layouts utilisent massivement des composants maison : `EncoreTextView` (183 usages), `EncoreViewStub` (152), `EncoreButton` (145), `ArtworkView` (78), `PlayButtonView`, `ContextMenuButton`, `EncoreListRow`, `EncoreCard`, `EntityActionView`, `AddToButtonView`, `FacePileView`, `BehaviorRetainingAppBarLayout`, `EncoreThemeInstaller`. Une partie récente passe par Jetpack Compose (50 layouts hébergent des `ComposeView`).

**Mini-lecteur (`nowplayingmini_default.xml`)** : `FadingSeekBarView` (progression fine), `TrackCarouselNowPlaying` (pochette ≤ 54 dp, glisser pour changer de titre), `TrackInfoView` (titre / artiste), bouton favori 56 dp, entrée Connect, lecture/pause 40 dp, suivant 24 dp. Variantes : vide, podcast, publicités, gratuit.

**Jetons de design (dimens)** : contrôles 32 / 48 / 56 dp, espacements 12 / 16 / 20 dp, rayons 4 / 6 dp, lignes de liste 32–56 dp, en-tête du mini-lecteur 48 dp, mini-lecteur large 96 dp. Texte de base blanc 90 %.

**Obfuscation** : 96 731 classes sur 111 924 sont renommées par R8 (noms d'une lettre). Seuls des noms de composants Encore, de vues et de paquets fonctionnels (`com.spotify.playlist` 464 classes, `player` 277, `mobius` 183 — architecture MVI Mobius, `connectivity` 123, `search` 95, `home` 88, `esperanto` 46 — IPC vers le cœur natif) restent lisibles.

**Cœur natif** : lecture, cache, DRM et protocole sont dans des bibliothèques natives et le service `esperanto`, liés au compte et à l'infrastructure Spotify.

## 3. Comment SpotiDuck 1.2.9 fonctionne

Application WebView : `MainActivity` (4 activités au total) affiche `open.spotify.com` dans une WebView (`MainActivity.G`). Le lecteur web de Spotify joue l'audio ; SpotiDuck injecte `spotify_bridge.js` (pilotage : `actPlayPause`, `actSkipBack/Forward`, `actSeek`, `actShuffle`, `actRepeat`, état `window.track/artist/cover/playing/position/duration`, bibliothèque `checkMediaLib` → `window.mediaLib`), `css_hacks.css`, et relaie l'état au natif via `AndBridge` → `WebService` (service de premier plan, MediaSession, notification, widgets, Android Auto).

Les 8 fichiers du moteur (inchangés) : `WebService`, `WebService$MediaActionReceiver`, `AndBridge`, `LoginCodeRelay`, `LoginCodeRelay$Bridge`, `gf1` (callbacks MediaSession), `assets/spotify_bridge.js`, `assets/ad_state_hook.js`.

## 4. Comparaison

| Aspect | Spotify Android | SpotiDuck 1.2.9 | Conséquence pour Melodix |
|---|---|---|---|
| Rendu | Vues natives Encore + Compose | Pages web de open.spotify.com | Reconstruire les écrans en vues Android natives |
| Données | Services internes (esperanto, GraphQL authentifié) | DOM de la page web + `pathfinder` GraphQL via le jeton web (`fetchAllLibrary`) | Lire les données dans la WebView (DOM, `mediaLib`) et les envoyer au natif |
| Lecture | Cœur natif propriétaire | Lecteur web + WebService/MediaSession | Garder le moteur SD129 ; l'UI native n'envoie que des commandes existantes |
| Navigation | Fragments + barre inférieure | Routes web (`/`, `/search`, `/collection`…) | Pile de pages native ; la WebView suit la route pour charger les données |
| Connexion | Activités natives | Page web accounts.spotify.com | Garder la page web officielle (aucune fausse connexion) |

## 5. Réutilisation : ce qu'on peut reprendre et ce qu'il faut reconstruire

**Non réutilisable (propriétaire Spotify)** : code DEX, layouts, composants Encore, polices Spotify Mix, police d'icônes `spoticon.ttf`, images et animations. Melodix ne copie aucun de ces fichiers.

**Réutilisable en tant qu'information** : l'organisation des écrans (squelette `MainLayout`, empilement mini-lecteur + barre inférieure, dégradé bas), la composition des écrans et les ordres de grandeur d'ergonomie mobile (cibles tactiles 48 dp, espacements 16 dp, pochette mini 54 dp). Ce sont des faits d'interface, réimplémentés avec du code Melodix original.

**Reconstruit dans Melodix** : tout le code UI (Java, vues Android standard), polices système (Roboto), icônes Material (Apache 2.0) dessinées en tracés vectoriels.

## 6. Architecture cible

```
MainActivity (SpotiDuck 1.2.9, inchangée hormis un appel d'attache en fin d'onCreate)
├─ WebView G : open.spotify.com + moteur SD129 (lecture, MediaSession, notification) — reste vivante, sous l'UI
└─ MelodixNativeUi (nouveau, smali_classes2, Java compilé)
   ├─ MainLayout Melodix : FrameLayout plein écran au-dessus de la WebView
   │  ├─ conteneur de pages (Accueil natif ; autres écrans migrés un par un)
   │  ├─ dégradé bas, mini-lecteur natif, barre inférieure native
   ├─ Bridge : evaluateJavascript (lecture d'état JSON, commandes act*), sans nouveau pont dans le moteur
   └─ ImageLoader : chargement des pochettes (HTTP + cache mémoire)
```

Règles : le natif ne touche jamais l'état du moteur ; les commandes passent par les fonctions SD129 existantes ; les données viennent de la page Spotify ou de `window.mediaLib` ; un écran non encore migré affiche la page web (migration progressive) ; la connexion reste la page officielle Spotify.

## 7. Plan de migration écran par écran (réalisé, sauf mention dans FEATURES.md)

1. Socle : attache native, barre inférieure, mini-lecteur, Accueil (**première livraison**).
2. Recherche (champ, catégories, résultats).
3. Bibliothèque (filtres, liste).
4. Playlist / album (en-tête, actions, liste de titres).
5. Artiste.
6. Lecteur plein écran.
7. Menus contextuels, Paramètres, connexion et compte.
8. ~~Réintroduction de l'identité Glass Melodix~~ : **écartée**. L'interface finale est native ; le code Glass est retiré de `prepare_m0.py` et `verify_m0.py`.

État réel de chaque étape : `FEATURES.md`.

## 8. Difficultés identifiées

- Les données de l'Accueil, de la Recherche et des pages viennent du DOM de open.spotify.com : la structure peut changer côté Spotify ; chaque lecteur de données doit dégrader proprement (état vide, pas de contenu inventé).
- La WebView doit rester active sous l'UI native (lecture) tout en étant masquée ; les gestes et le clavier ne doivent pas la traverser.
- Retour Android : la pile native et l'historique web doivent rester cohérents.
- Pas de lecture réelle sans compte connecté sur l'émulateur : lecteur et mini-lecteur ne sont vérifiables qu'avec un compte.
- Ajout de classes : DEX secondaire (`smali_classes2`) et contrôle strict du vérificateur (aucun fichier moteur modifié).
