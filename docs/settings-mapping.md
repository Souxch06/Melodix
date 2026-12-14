# Réglages Melodix : correspondance avec « Paramètres et confidentialité » de Spotify Android

Compile/JVM seulement : aucun appareil ni page Spotify réelle n'a été vu. Types : **pref** = préférence native réelle, **intent** = écran Android réel,
**lien** = page Spotify réelle, **pont web** = page `open.spotify.com/preferences` lue et pilotée par clic (best effort, sélecteurs non vérifiés ;
« Non lu » quand la page n'est pas lisible, ligne omise quand la page lue n'a pas le contrôle).

| Groupe / ligne Spotify | Réalisation |
|---|---|
| En-tête profil (avatar, nom, « Afficher le profil ») ; état inconnu = aucune ligne d'état (jamais de texte technique) | Nom et lien lus du widget utilisateur de la page (best effort) ; ouvre le profil dans le WebView ; connexion réelle si déconnecté |
| Compte > Plan Premium | lien `spotify.com/account/subscription/` (navigateur système) |
| Compte > Données personnelles | lien `spotify.com/account/privacy/` |
| Compte > Confidentialité | lien `spotify.com/legal/privacy-policy/` |
| Contenu > Langue de l'appli | intent `APP_LOCALE_SETTINGS` (repli `LOCALE_SETTINGS`), valeur = langue courante |
| Contenu > Contenu explicite | pont web (switch) |
| Contenu > Langue de Spotify | pont web (select, options lues sur la page) |
| Contenu > Canvas | pref moteur réelle (AndBridge.setCanvasDisabled / AppSingleton.S) |
| Contenu > Thème et accent | pref native `accent` (5 couleurs), animations (pref `animations`) |
| Accueil (sections, ordre) | prefs `home_order`, `home_hidden` |
| Bibliothèque (tri, affichage) | prefs `lib_sort`, `lib_layout`, pages radio |
| Lecture > Lecture automatique, Fondu enchaîné, Lecture sans blanc, Normalisation du volume, Audio mono | pont web (switchs) |
| Lecture > Pochette réduite en pause, Retour haptique | prefs `player_shrink`, `haptics` |
| Lecture > Préférences du moteur | ouvre `SettingsActivity` du moteur SpotiDuck (proxy, pubs, veille, langue) |
| Qualité audio > Qualité du flux | pont web (select affiché en radios) |
| Appareils | intent `BLUETOOTH_SETTINGS` |
| Notifications | intent `APP_NOTIFICATION_SETTINGS` (paquet Melodix) |
| Données et stockage > Cache d'images, historiques | taille réelle + actions de vidage (inchangées) |
| Données et stockage > Économiseur de données, Batterie, Stockage de l'appli | intents `IGNORE_BACKGROUND_DATA_RESTRICTIONS_SETTINGS`, `IGNORE_BATTERY_OPTIMIZATION_SETTINGS`, `APPLICATION_DETAILS_SETTINGS` |
| Données et stockage > Diagnostic temporaire, Réinitialiser | prefs `diagnostic`, effacement des prefs Melodix (inchangé) |
| À propos > Version, Application, Moteur | valeurs réelles |
| À propos > Conditions, Confidentialité | liens `spotify.com/legal/...` |
| Diagnostic | écran existant conservé (+ détection des fonctions du moteur, ex-page « Moteur ») |
| Se déconnecter | confirmation, puis clic réel sur le menu utilisateur de la page, entrée « Se déconnecter » (best effort) ; échec affiché tel quel |

## Omis (rien de réel derrière)
- Afficher les paroles : Melodix n'a pas de paroles ; ligne absente.
- Minuteur de sommeil : existe dans le lecteur (non modifié) et dans les préférences du moteur ; pas de ligne dupliquée.
- Appareils Spotify Connect, Médias locaux, Séance privée, activité d'amis, téléchargements, qualité de téléchargement : pas de contrôle fiable sur la page web ni en natif.
- Licences tierces : aucune URL Spotify vérifiée ; omise plutôt qu'inventée.
- Curseurs (sliders) : aucun réglage à valeur continue réelle.

## Écarts
- Les pages de compte sont sur `www.spotify.com` (autre origine que le moteur `open.spotify.com`) : les charger dans le WebView du moteur le décharge. Elles s'ouvrent donc dans le navigateur système.
- Le pont web navigue le WebView caché vers `/preferences`, lit/clique, puis revient à la page précédente (le lecteur continue : navigation SPA).

## À capturer sur appareil
Le balisage réel de `/preferences` (libellés, switchs, select), le widget utilisateur (`user-widget-link`, nom) et son menu de déconnexion ; l'effet de la navigation transitoire sur les lectures d'accueil/bibliothèque ; l'ouverture réelle des intents selon la version d'Android.

## Audit des réglages (réel / retiré)

Réels (lus et écrits sur leur vraie source) : Canvas (AppSingleton.S / AndBridge), `animations`, `player_shrink` (pochette du lecteur), `haptics` (buzz), `diagnostic` (visibilité de l'écran), `accent` (lu au démarrage), `home_order`/`home_hidden`, `lib_sort`, `lib_layout`, switchs/selects web (pont inchangé, sélecteurs non vérifiés : ligne absente ou « Non lu » si introuvable), intents Android. Rien de décoratif n'a été trouvé : rien retiré.

Icônes : racine = icônes de ligne 24 dp tracées (IconGeom.ROW_ICONS) ; engrenage = IconGeom.gearOutline (8 dents, trou central).

## Tableau d'audit (round 3)

Statuts : REAL = contrôle natif branché sur une vraie fonction ; SYSTEM-INTENT = raccourci vers un écran Android réel ; LINK = page de compte Spotify (lien, pas un réglage) ; IMPOSSIBLE = raison donnée. Non validé sur appareil.

| Réglage | Comportement Spotify | Câblage Melodix | Persistance | Statut |
|---|---|---|---|---|
| Compte : profil | nom, Afficher le profil | `addProfileHeader`, lecture du widget utilisateur | session du moteur | REAL (best effort) |
| Plan Premium, Données personnelles, Confidentialité | pages de compte | `linkClick` vers spotify.com, libellées « sur le site de Spotify » | n/a | LINK |
| Contenu explicite, Langue de Spotify | réglages du compte web | `WEBPREFS_JS` (`explicit`, `language`) | compte Spotify | REAL (sélecteurs non vérifiés ; « Non lu » ou absent sinon) |
| Canvas | Canvas | `AndBridge.setCanvasDisabled` / `DisableCanvas` | moteur | REAL |
| Langue de l'appli | langue de l'appli | intent `APP_LOCALE_SETTINGS` | Android | SYSTEM-INTENT |
| Lecture automatique, fondu, sans blanc, normalisation, mono | page Lecture | `WEBPREFS_JS` (`autoplay`, `crossfade`, `gapless`, `normalize`, `mono`) | compte Spotify | REAL (idem) |
| Pochette réduite, Retour haptique | n/a (Melodix) | prefs `player_shrink`, `haptics` (`buzz`) | prefs | REAL |
| Qualité du flux | qualité de streaming | `WEBPREFS_JS` `quality` (select) ; ligne absente si la page n'en a pas | compte Spotify | REAL, ou absent si la page n'a pas le select |
| Qualité de téléchargement | téléchargements hors ligne | aucun contrôle | n/a | IMPOSSIBLE : le lecteur web n'a ni téléchargements ni qualité de téléchargement |
| Économiseur de données (nouveau) | réduit la consommation de données | pref `data_saver` -> `dataSaver` ; `Look.imageSize` (60 %) dans `load(...)`, `Look.refreshMs` (x3) sur les relectures de la bibliothèque, `Look.homeReadGapMs` (5 s) sur la lecture de l'accueil | pref `data_saver` | REAL. Ne touche pas au flux audio du moteur (impossible depuis le natif). Melodix n'a aucun préchargement hors écran : rien à supprimer |
| Économiseur de données d'Android (renommé : l'ancienne ligne avait le même titre) | restrictions de données | intent `IGNORE_BACKGROUND_DATA_RESTRICTIONS_SETTINGS` | Android | SYSTEM-INTENT |
| Égaliseur | égaliseur intégré | intent `ACTION_DISPLAY_AUDIO_EFFECT_CONTROL_PANEL`, ligne affichée seulement si `resolveActivity` trouve un gestionnaire ; c'est l'égaliseur du système | Android | SYSTEM-INTENT. Le moteur n'expose aucun identifiant de session audio ni API d'égaliseur (aucune trace dans le pont) ; l'effet dépend de l'appareil ; sous Android 11+ le manifeste gelé n'a pas de `<queries>` : la ligne peut être absente |
| Notifications | notifications | intent `APP_NOTIFICATION_SETTINGS` ; la notification média appartient au moteur | Android | SYSTEM-INTENT |
| Appareils | Spotify Connect, Cast | Bluetooth Android seulement | Android | SYSTEM-INTENT ; Connect/Cast : IMPOSSIBLE (absents du pont) |
| Historiques de recherche, d'écoute, de consultation | confidentialité | vidage réel (`recents`, `played`, `viewed`) | cache UI | REAL |
| Réinitialiser les réglages | n/a | efface `melodix_native_settings`, remet les variables | prefs | REAL |
| Diagnostic temporaire | n/a | pref `diagnostic` : affiche ou masque l'écran ; lecture locale, rien n'est envoyé | prefs | REAL |
| Stockage : cache d'images, copies enregistrées | stockage | tailles lues hors du fil principal (`refreshSizes`) sur `cacheDir/melodix-img` et la pref `details` ; boutons Vider réels | cache | REAL |
| Thème et accent, Animations | thème | prefs `accent`, `animations` | prefs | REAL |
| Accessibilité : taille du texte | taille de police | textes en sp (`setTextSize`) : suit `fontScale` ; la ligne affiche le pourcentage réel et ouvre `ACCESSIBILITY_SETTINGS` | Android | SYSTEM-INTENT |
| Réduire les animations (nouveau) | réduire les animations | pref `animations` inversée | pref `animations` | REAL |
| Contraste élevé | contraste | aucune implémentation réelle | n/a | IMPOSSIBLE (omis) |
| À propos : version, paquet, certificat | version | `PackageManager` (`versionName`, SHA-256 du certificat via `certSha256`) ; moteur « SpotiDuck 1.2.9 » (constante) | n/a | REAL |
| Licences tierces | licences | aucune URL vérifiée | n/a | IMPOSSIBLE (omis) |

Smoke : « Économiseur de données » sur la page Données et stockage est maintenant le switch natif (titre conservé, checkable/checked) ; la ligne Android est renommée « Économiseur de données d'Android ».

## Round 4
Voir `docs/settings-fidelity.md` (matrice de fidélité, étude de mémoire non vérifiée). Ajouts : `start_tab`, `keep_screen_on`, `confirm_clear` (REAL), contrôles du smoke dans `scripts/smoke_checks_settings.sh`.
