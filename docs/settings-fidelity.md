# Fidélité des réglages : « Paramètres et confidentialité » de Spotify Android contre Melodix

**Honnêteté de l'étude.** L'application Android officielle de Spotify n'est pas disponible ici et aucun outil REA ne peut l'inspecter. Toute colonne « Spotify Android » ci-dessous vient **de la mémoire de l'agent, non vérifiée** : ce n'est pas une mesure, les libellés et la structure ont pu changer selon la version et le pays. Seule la colonne Melodix est lue dans le code (compilation et tests JVM ; non validée sur appareil sauf par le smoke CI).

Statuts : REAL = contrôle natif branché sur un effet réel ; INTENT = écran Android réel ; LINK = page de compte Spotify ; WEB = lu/piloté sur la page web du lecteur (sélecteurs non vérifiés, ligne absente ou « Non lu » sinon) ; IMPOSSIBLE = raison donnée.

| Catégorie | Spotify Android (mémoire, non vérifié) | Melodix | Statut / câblage | Impossible, pourquoi |
|---|---|---|---|---|
| Compte | Plan, e-mail, mot de passe, données personnelles | Profil lu de la page, Plan Premium, Données personnelles, Confidentialité | LINK (navigateur système) ; profil REAL best effort | Modifier l'e-mail ou le mot de passe : pages de compte du site seulement |
| Contenu et affichage | Contenu explicite, Canvas, langue, thème | Contenu explicite (WEB), Canvas (moteur), langue de Spotify (WEB), langue de l'appli (INTENT), accent + animations ; **Onglet au lancement** (nouveau) | REAL / WEB / INTENT | Thème clair : Melodix n'a qu'un thème sombre |
| Lecture | Lecture automatique, fondu enchaîné, lecture sans blanc, normalisation, mono, « jouer/pauser avec balayage ou casque » | Les cinq premiers en WEB ; pochette réduite, retour haptique, **Écran allumé dans le lecteur** (nouveau) en REAL | WEB / REAL | Balayage ou casque : gestes absents du lecteur web ; les boutons du casque sont gérés par le moteur |
| Qualité audio | Streaming, téléchargement, mode économiseur | Qualité du flux (WEB, radios) ; économiseur de données Melodix (images et fréquence de lecture) | WEB / REAL | Qualité de téléchargement, normalisation par réseau : le lecteur web n'a pas de téléchargements ; le flux audio n'est pas pilotable en natif |
| Économiseur de données | Automatique / Toujours activé / Toujours désactivé (APK 9.2.4) | `data_saver` : pochettes à 60 %, relectures 3 à 5 fois moins fréquentes | REAL | Réduire le flux audio : moteur gelé |
| Égaliseur | Égaliseur intégré | Égaliseur du système si un gestionnaire existe | INTENT | Égaliseur propre : le moteur n'expose aucune session audio |
| Notifications | Catégories de notifications | Réglages Android de Melodix | INTENT | Choix par catégorie : la notification média appartient au moteur |
| Appareils | Spotify Connect, Cast, appareils locaux | Bluetooth Android | INTENT | Connect et Cast : absents du lecteur web |
| Confidentialité | Séance privée, activité d'écoute, profil public, fonctions sociales | Effacement réel des historiques (**avec confirmation réglable**, nouveau) | REAL | Séance privée, activité, social : réglages du compte sans contrôle fiable sur la page web |
| Stockage | Téléchargements, cache, emplacement | Tailles réelles du cache d'images et des copies enregistrées, boutons Vider, réinitialisation | REAL | Téléchargements hors ligne et emplacement : absents du lecteur web |
| Accessibilité | Suit Android ; réduire les animations | Taille du texte (suit `fontScale`, ouvre l'accessibilité d'Android), Réduire les animations, retour haptique | INTENT / REAL | Contraste élevé : aucune implémentation réelle |
| À propos | Version, licences, conditions, confidentialité | Version, paquet, certificat, moteur, conditions, confidentialité | REAL / LINK | Licences tierces : aucune URL vérifiée |

## Réglages ajoutés (tous persistés, effet observable)

| Réglage | Page | Préférence | Effet réel |
|---|---|---|---|
| Onglet au lancement (Dernier utilisé, Accueil, Recherche, Bibliothèque) | Accueil | `start_tab` (radio, défaut `last`) | `restoreNav` : un onglet fixe remplace l'état restauré et n'ouvre aucune page ; `last` garde le comportement précédent |
| Écran allumé dans le lecteur | Lecture | `keep_screen_on` (défaut désactivé) | `FLAG_KEEP_SCREEN_ON` posé sur la fenêtre seulement tant que le lecteur plein écran est ouvert, retiré à la fermeture, au changement du réglage et à la réinitialisation |
| Confirmer avant d'effacer | Données et stockage | `confirm_clear` (défaut activé) | boîte de confirmation avant d'effacer l'historique de recherche et les historiques d'écoute ; désactivée, l'effacement est immédiat |

Évalués et écartés : minuteur de veille par défaut (la feuille du lecteur le règle déjà ; une valeur par défaut ajouterait un état sans gain), densité des listes (touche de nombreux écrans, risque de mise en page), qualité d'image indépendante de l'économiseur (doublon du réglage), force haptique (`performHapticFeedback` n'a pas d'intensité), paroles (aucune page de paroles).

## Vérification émulateur (`scripts/smoke_checks_settings.sh`)

Chaque contrôle écrit `OK`, `FAIL` (seulement avec des données qui contredisent) ou `NOT VERIFIED` (`smoke-check`). Chacun est exécuté dans son sous-shell : une surprise donne NOT VERIFIED.

| Contrôle | Affirme | OK / FAIL / NOT VERIFIED |
|---|---|---|
| Persistance générique | chaque switch natif exposé (content-desc + checkable) de six pages, basculé puis relu après un arrêt forcé et un relancement, garde sa valeur ; valeurs d'origine restaurées | OK : valeur gardée ; FAIL : une autre valeur après le relancement ; NV : le switch ne bascule pas ou n'est plus lisible. Limites : 30 switchs, 3 sections de l'accueil, « Réduire les animations » exclu (même préférence qu'Animations) |
| Masquer une section | la première étagère Spotify listée dans Accueil disparaît de l'accueil réel une fois masquée, puis est restaurée | OK : disparue ; FAIL : toujours là alors que le switch est éteint ; NV : étagère absente avant, switch qui ne bascule pas |
| Disposition de la bibliothèque | Grille donne plus de colonnes de cartes que Liste | OK : plus de colonnes ; NV sinon (bibliothèque vide ou déconnectée). Jamais FAIL |
| Réinitialiser | deux switchs écartés de leur défaut reviennent à ce défaut (économiseur : désactivé, confirmation : activée) | OK / FAIL (autre valeur) / NV |
| Taille de police 1,3 | la racine garde ses lignes, aucun libellé n'a de cadre vide ; `font_scale` restauré | OK / FAIL (cadre vide) / NV (moins de 5 lignes) |
| Intents système | Notifications, Bluetooth, Accessibilité n'affichent pas de dialogue de plantage ; Retour ramène à Melodix | OK / FAIL (dialogue d'erreur) / NV (autre fenêtre, Melodix relancé) |
