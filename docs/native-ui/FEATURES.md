# Melodix native UI — état réel des fonctionnalités

Quatre niveaux, jamais mélangés :

- **I** Implémentée dans `MelodixNativeUi.java`.
- **T** Testée automatiquement : smoke sur émulateur Android API 34 et 36 (`scripts/preview_side_by_side_smoke.sh`) et/ou tests JVM
  (`melodix-sd129/native/test/FilterTest.java`). Ces émulateurs n'ont **pas de compte Spotify**.
- **R** Validée sur un vrai compte Spotify : **aucune fonctionnalité** à ce jour. Aucun test sur téléphone Samsung non plus.
- **N** Non vérifiable dans l'environnement actuel (exige un compte connecté, de l'audio ou un téléphone).

Le moteur SpotiDuck 1.2.9 (authentification, sessions, audio, MediaSession, commandes `act*`) n'est pas modifié : `verify_m0.py` exige
l'identité octet pour octet des fichiers moteur et de tous les fichiers non listés (aucune couche Glass).

| Fonctionnalité | I | T | R | N / précisions |
|---|---|---|---|---|
| Attache native (`MelodixNativeUi.attach`) + WebView vivante dessous | oui | oui (démarrage, pas de crash/ANR) | non | |
| Accueil : sections Spotify lues dans la page, filtres, cache, squelette | oui | oui (rendu, redémarrage, temps) | non | contenu connecté : N |
| Accueil : Reprendre la lecture / Écoutés récemment / Artistes écoutés | oui | partiel (tests JVM de l'historique) | non | **N** : enregistrés pendant une lecture réelle |
| Accueil : Consultés récemment | oui | oui (apparaît après l'ouverture d'une page) | non | |
| Accueil : ordre et masquage des sections | oui | JVM (`orderKeys`), page Réglages | non | |
| Recherche : champ, historique, résultats, cache | oui | oui (API 34 : flake d'environnement possible) | non | |
| Bibliothèque : message hors compte, filtres combinables, tri mémorisé, recherche locale | oui | oui (contrôles, feuille de tri) + JVM | non | lignes connectées : **N** |
| Bibliothèque : « Titres likés », actualisation | oui | non | non | **N** |
| Pages album / playlist / artiste : en-tête, pistes, discographie, actions Partager et Copier le lien, recherche dans la page | oui | oui (playlist publique réelle, pistes avec pochettes) | non | artiste : N |
| Menus contextuels : Ouvrir, Lire, Copier (exécuté), Partager (feuille système ouverte) | oui | oui | non | « Lire » : N (audio) |
| Réglages : 7 catégories, sous-pages, Canvas (persistance après redémarrage), vidage de cache, historiques | oui | oui | non | |
| Apparence : accent, animations | oui | page testée ; l'effet visuel de l'accent n'est pas mesuré | non | |
| Mini-lecteur et lecteur plein écran : géométrie, boutons, bouton file d'attente | oui | oui (géométrie sur deux tailles d'écran, état vide) | non | rendu avec un vrai titre : **N** |
| Lecture/pause, suivant, précédent, progression, mélange, répétition, favori (commandes du moteur) | oui | non | non | **N** : exigent un titre en lecture |
| Synchro de l'état du lecteur après commande (relecture à 350 ms) | oui | non | non | **N** |
| File d'attente (page `/queue` lue en liste native) | oui | non | non | **N** |
| Gestion : suivre / J'aime / bibliothèque / file / ajout à une playlist / création de playlist | oui | **classe A** (API absente, vérifiée) ; **classe B** : code de Melodix vérifié avec une API **simulée en test** | non | **classe C (vraie API Spotify) : N**, voir `ENGINE_CAPABILITIES.md` |
| Branding (icône adaptative + monochrome, libellé, logo de démarrage, notification) | oui | oui (APK décodé, captures d'écran d'infos de l'app, 8 images de démarrage) | non | icône monochrome sur appareil : N |
| Cohabitation avec l'app normale (package `com.melodix.music.preview`, signature Preview) | oui | oui (installation côte à côte, mise à jour par-dessus 1022526) | non | |

Ce qu'aucun test ne couvre : un compte connecté, l'audio, MediaSession en conditions réelles, un téléphone physique.

## Corrections après test sur un Samsung réel (captures de l'utilisateur)

| Constat sur le téléphone | Cause établie | Correction | Preuve automatique | Reste non vérifié |
|---|---|---|---|---|
| Temps du lecteur « 1463:01 / -983:59 » pour un titre de 2:27 | le moteur donne position et durée en **millisecondes**, l'interface les lisait comme des secondes | toutes les valeurs du lecteur en ms ; affichage m:ss | tests JVM (2:27 ; la valeur vue sur le téléphone) ; smoke avec fausse API : « 500:00 » pour 30 000 000 ms, déplacement dans la barre | audio réel |
| Logo / icône de lancement incorrects | les icônes avaient été tirées d'une **variante rose** du logo ; l'icône officielle du projet (README : `melodix-icon-master.png`) est **verte** | icônes adaptative, monochrome, classiques, fond et logo de démarrage regénérés depuis l'image maître | `check_icons.py` en CI (logo vert, aucun pixel rose) ; captures d'émulateur (page d'infos, images de démarrage) | rendu sur le lanceur Samsung (One UI) |
| Lecteur plein écran peu abouti | pochette étroite (77 % de la largeur), grands vides, bouton lecture à 64 dp | pochette pleine largeur calée vers le haut, titre 24 sp, fond à trois niveaux, lecture 72 dp, fondu au changement de titre, pastilles « actif » | contrôle de la largeur de la pochette (≥ 80 %) sur la taille d’écran par défaut (la petite taille est seulement mesurée) | jugement visuel final sur téléphone |
| Commandes qui semblent inertes | l'état n'était relu qu'à la seconde suivante | changement affiché **au toucher** (rebond), puis l'état du moteur confirme ou **annule** | smoke : moteur lent (confirmé), moteur qui refuse (le bouton revient), journaux « press » / « settled » | comportement du vrai moteur |
| Attentes à l'ouverture des pages | page vide ou squelette jusqu'à la lecture Spotify | en-tête affiché **aussitôt** depuis la carte, titres ensuite ; copie enregistrée ; bouton « Réessayer » au lieu de lignes fantômes | smoke : en-tête ≤ 500 ms, page déjà vue ≤ 400 ms, panneaux locaux ≤ 250 ms | pages jamais vues : dépend de la réponse de Spotify |
