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
