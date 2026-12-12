# Spécification déduite des ressources Spotify 9.2.4.2659 — et écarts avec Melodix

**Statut :** les colonnes « Valeur Melodix actuelle » et les écarts ci-dessous datent de l'audit initial ; l'état actuel des écrans est dans `PANELS.md` et `FEATURES.md`. Ce document ne contient que des valeurs lues dans `res/values` et `res/layout` de l'APK décodé.
Rien n'a été comparé visuellement à l'appli Spotify officielle : aucune capture de référence n'a été produite.
Chaque valeur est marquée **[res]** (lue dans les ressources) ou **[à confirmer]** (non déductible, ou issue d'un thème non décodé).

## 1. Jetons de dimension (Encore, `dimens.xml`) — [res]
| Usage | Valeur Spotify | Valeur Melodix actuelle | Écart |
|---|---|---|---|
| Espacement base | 16 dp | 16 dp (padding Home) | aucun |
| Espacement serré / large | 12 / 20 dp | 8 / 16 dp | à corriger |
| Contrôle de base / grand / petit | 48 / 56 / 32 dp | 48 / 56 / 26 dp (icône nav) | icône nav à 26 → 32 dp |
| Rayon base / grand / petit | 4 / 6 / 2 dp | 4 / 6 dp | aucun |
| Mini-lecteur : pochette | 54 dp (max) | 40 dp | à corriger |
| Mini-lecteur : bouton lecture | 40 dp | 48 dp | à corriger |
| Mini-lecteur : bouton suivant | 24 dp | absent | à ajouter (commande réelle) |
| Mini-lecteur : hauteur d'en-tête | 48 dp | — | à reproduire |
| Lecteur large : hauteur | 96 dp | — | pour le lecteur plein écran |
| Marge horizontale écran large | 16 dp | 16 dp | aucun |
| Hauteur de la barre de bas (fond) | 150 dp (fondu) | 150 dp | aucun |
| Texte : base / petit / petit 2 | 16 / 13 / 11 sp | 13–15 / 10 sp | à corriger |
| Texte : titres 20 / 24 / 32 sp | — | 22 / 26 / 28 sp | à aligner |

## 2. Couleurs — [res] partiel, [à confirmer] pour le fond
- Texte blanc à 90 % (`opacity_white_90`), 70 %, 60 %, 50 %, 30 %, 10 % : confirmé.
- Fond sombre, surfaces et accent : **non déclarés dans `values/`** (fournis par le thème Encore) → **[à confirmer]**.
- Melodix utilise `#121212` / `#1f1f1f` / `#2a2a2a` : ce sont des choix de Melodix, pas des valeurs Spotify déduites.

## 3. Typographie — [res] partiel
- Famille : Spotify Mix (UI, titres, extra-gras) : fichiers présents, **propriétaires, non copiés**. Melodix utilise `sans-serif` (système).
- Écart à assumer : la police ne sera pas identique tant qu'aucune police libre équivalente n'est choisie. Décision à prendre (phase identité).

## 4. Structure d'écran — [res]
- `MainLayout` : contenu de page plein écran, fondu noir de 48 dp sous le contenu, mini-lecteur **au-dessus** de la barre de navigation, barre de navigation en bas, placeholders d'insets (statut, navigation, clavier).
- Melodix : pile équivalente, mais le mini-lecteur est une `LinearLayout` avec ses boutons ; le fondu est un dégradé de 150 dp.
- Écart : Melodix n'a pas de bouton « suivant » ni de barre de progression fine en bas (`FadingSeekBarView`) → à ajouter.

## 5. Mini-lecteur — [res]
- Composants : `TrackCarouselNowPlaying` (pochette ≤ 54 dp), `TrackInfoView`, bouton favori 56 dp, entrée Connect, lecture/pause 40 dp, suivant 24 dp, `FadingSeekBarView`.
- Melodix : pochette 40 dp, titre/artiste, lecture 48 dp, progression. Manquent : suivant, favori, Connect, carrousel de pochettes.

## 6. Navigation inférieure — [à confirmer]
- Les layouts `vertical_main.xml` ne contiennent pas l'élément de barre lui-même (ajouté dynamiquement ou en Compose). Hauteur, icônes et libellés **non déductibles** des seuls layouts. Melodix : 56 dp, icônes 26 dp, libellés 10 sp — **à confirmer visuellement**.

## 7. Ce qui reste à confirmer visuellement (sans capture Spotify officielle)
- Couleur de fond et de surface exacte, couleur d'accent, états actif/inactif de la barre.
- Hauteur et positionnement réels de la barre et du mini-lecteur.
- Typographie et graisses des titres de section.
- Animations et transitions.
