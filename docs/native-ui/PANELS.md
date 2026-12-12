# Panneaux natifs Melodix : structure, validation et défauts ouverts

Source de vérité : `melodix-sd129/native/src/com/melodix/nativeui/MelodixNativeUi.java`. Preuves : CI du commit
`00f6b47c` (run 48294955518), artefacts `m0-emulator-api34` et `m0-emulator-api36` (captures, dumps, `result.txt`,
`panel-times.txt`). Aucune valeur ci-dessous n'est estimée : les temps sont ceux que l'application écrit elle-même dans son journal.

## Panneaux

| Panneau | Structure | Interactions réelles | Validation CI (API 34 et 36) |
|---|---|---|---|
| Accueil | salutation, roue dentée, filtres Tout / Musique / Podcasts, rayons de cartes, raccourcis si playlists, squelette si pas de cache | ouverture d'une carte, appui long (menu), filtres, connexion | capture, contenu réel de Spotify, retour |
| Recherche | titre, champ blanc avec loupe et croix, historique réel, résultats avec pochettes, tuile d'initiale sans pochette | frappe (recherche après 450 ms), Entrée, historique (ouvrir, retirer, effacer), croix | capture, résultats « Daft Punk » et « Queen », historique, réouverture depuis le cache |
| Bibliothèque | titre, bascule liste / grille, actualiser, filtres Playlists / Albums / Artistes, message de connexion hors compte | filtres, grille, actualisation, appui long | capture, message sans compte, aucune ligne fausse ; **lignes réelles non testées (pas de compte en CI)** |
| Album / playlist | pochette teintée, titre, type et nombre de titres, bouton lecture vert, pistes numérotées ou avec pochette | lecture, toucher d'un titre, appui long, retour | capture, pistes réelles, bouton « Lire », retour Android |
| Paramètres | carte de compte (état réel) puis 7 catégories ouvrant de vraies sous-pages natives (Moteur SpotiDuck : Canvas et préférences du moteur ; Accueil ; Bibliothèque ; Apparence ; Lecteur ; Données et stockage ; À propos), aucun réglage fictif | Canvas, connexion, ouverture des préférences du moteur | capture, Canvas conservé après redémarrage, défilement |
| Menu contextuel | feuille depuis le bas : pochette, titre, Ouvrir, Lire, Copier le lien, Partager | chaque action, fermeture par Retour ou par le fond | capture, ouverture et fermeture ; **copie et partage non exécutés** |
| Mini-lecteur | carte teintée, pochette 48 dp, titre, lecture, suivant, progression fine | lecture, suivant, glisser la carte (suivant / précédent), ouverture du plein écran | **non validé visuellement** (pas de morceau en CI) |
| Lecteur plein écran | en-tête, pochette ombrée, titre, barre avec curseur, temps, précédent / lecture / suivant | curseur de progression, commandes, glisser vers le bas | **non validé visuellement** (pas de morceau en CI) ; seule la présence des commandes du moteur est vérifiée |

## Temps mesurés par l'application (ms)

| Mesure | API 34 | API 36 |
|---|---|---|
| Ouverture onglet Rechercher / Bibliothèque / Accueil (toucher → image) | 9 / 12 / 13 | 11 / 14 / 15 |
| Ouverture du menu contextuel / des Paramètres | 16 / 6 | 16 / 11 |
| Accueil depuis le cache après redémarrage (attache → image) | 635 | 847 |
| Accueil en direct après redémarrage (attache → premier contenu Spotify) | 15 512 | 19 404 |
| Recherche rouverte depuis l'historique (cache) | 4 | 10 |
| Recherche, première fois | 4 203 / 4 641 | 8 163 / 6 010 |
| Page album, première fois | 3 919 | 3 195 |

Lecture honnête : les ouvertures de panneau sont instantanées parce qu'elles ne dessinent que des données locales. Les temps « première
fois » et « en direct » sont ceux de la page Spotify cachée sur un émulateur au réseau limité ; ils ne dépendent pas du dessin natif.

## Défauts et limites ouverts

1. Lecteur plein écran et mini-lecteur : aucun rendu réel prouvé (il faut un morceau en lecture, donc un compte Spotify). À tester sur téléphone.
2. Bibliothèque connectée : la lecture des lignes « Votre bibliothèque » est écrite mais non prouvée sans compte.
3. Lecture d'un titre par toucher : écrite, non prouvée sans compte (la CI ne peut pas lancer d'audio).
4. Copie du lien et partage : exécutés par la CI (lien collé dans le champ, feuille de partage système ouverte).
5. Premier affichage d'une recherche, d'une page album ou de l'accueil en direct : limité par Spotify (3 à 19 s sur émulateur), seul le cache est instantané.
6. Réglages : seuls les réglages ayant une fonction réelle sont affichés (les anciennes lignes « Indisponible » sont supprimées).
7. Polices Spotify propriétaires non copiées (police système utilisée).

See also: [ENGINE_CAPABILITIES.md](ENGINE_CAPABILITIES.md) (what the engine and the Spotify Platform really expose, and the guarded management actions).
