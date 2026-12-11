# Melodix native UI: écarts par rapport à Spotify Android

Analyse statique de `melodix-sd129/native/src/com/melodix/nativeui/MelodixNativeUi.java` (copie de travail, branche `claude/native-ui`, qui contient des modifications non commitées). Aucun écran n'a été vérifié visuellement ni sur émulateur. Aucune ligne de code n'a été modifiée.

## 1. Écarts par écran

### Accueil (`renderHome`, `homeSkeleton`)
- Pas de « tirer pour actualiser » : seul le bouton de relance apparaît après 25 s (`stallNotice`).
- En-tête sans avatar ni accès au profil (`renderHome`, `head`).
- `homeSkeleton()` lance l'animation de pulsation sans tenir compte de la préférence `animations` (`build()` la lit, mais `homeSkeleton` et `skeleton` ne la consultent pas).
- Variable `int at = 2;` inutilisée dans `renderHome` (code mort, sans effet).

### Recherche (`buildSearchPane`, `showSearchHome`, `runSearch`, `pollSearch`)
- **Aucun résultat** : `pollSearch` n'accepte que `a.length() > 0`. Une requête sans résultat reste sur le squelette, puis affiche « Nouvelle tentative… » (environ 20 s), puis « délai dépassé » (environ 20 s de plus). Le message ne distingue pas « aucun résultat » d'une panne.
- Pas de filtres de type (Titres, Artistes, Albums, Playlists) sur les résultats.
- Accueil de recherche vide : seul le texte d'aide s'affiche, sans parcourir par catégories.
- Les recherches récentes n'ont pas de menu au long appui ni de « tout effacer ».

### Bibliothèque (`buildLibraryPane`, `renderLibrary`, `pollLibrary`)
- **Bibliothèque vide** : `pollLibrary` ne traite comme chargé que `a.length() > 0`. Un compte sans élément reste sur le squelette environ 16 s, puis reçoit le message « vide ou pas encore chargée », qui mélange état vide et erreur.
- Pas de « tirer pour actualiser » (seule l'icône Actualiser existe).
- Les états vides par type (filtre Albums sans album, par exemple) n'ont pas d'action proposée, seulement une phrase.

### Menu contextuel (`showSheet`, `addManageRows`, `buildSheet`)
- Pas de glissement vers le bas pour fermer : seule la fermeture par le fond (`sheetScrim`) ou le bouton Retour fonctionne.
- « Ajouter à la file d'attente » n'existe que pour les titres (`"titre".equals(kind)`), pas pour les albums ni les playlists.
- Pas d'entrée « Aller à l'artiste » ou « Aller à l'album » depuis un titre.
- Pas d'entrée « Radio » ni « Masquer ».

### Plein écran (`buildFullPane`)
- Pas de sélecteur d'appareil (Connect), pas de paroles, pas de volume.
- Le cœur (`fullHeart`) a une description fixe « J'aime » ; l'état n'est pas annoncé à l'accessibilité (à confirmer dans `paintFav`).
- Balayage horizontal sur la pochette : OK (`onTouch`). Glisser vers le bas : OK.

### File d'attente (`/queue`, réutilise `renderDetail`)
- Affichage en liste seulement : pas de suppression, pas de réordonnancement, pas de séparation « En cours » / « Ensuite ».
- État vide non traité explicitement.

### Réglages (`renderSettings` et sous-pages)
- Non analysés en détail dans cette passe.

## 2. Cinq corrections prioritaires (diff décrit, non appliqué)

**C1. Distinguer « aucun résultat » d'une panne (Recherche).**
- Dans `pollSearch`, si la page répond avec le bon chemin et la bonne empreinte, mais `items` vide, alors `saveSearch` + `renderSearch(empty)` + message « Aucun résultat pour « q » ».
- Il faut un marqueur de « page de résultats chargée » fourni par `SEARCH_JS` (à confirmer dans le script JS) : sans ce marqueur, on garde le délai actuel.
- Risque de régression : moyen. Une page encore en transition peut être prise pour vide ; le contrôle par empreinte (`searchStaleKey`) existant doit rester avant ce cas.

**C2. Bibliothèque vide, état dédié (`pollLibrary`, `renderLibrary`).**
- Accepter un `items` vide comme réponse valide quand le marqueur « page /collection chargée » est présent ; poser `libItems = []` ; afficher « Votre bibliothèque est vide » avec un bouton vers Recherche.
- Ne jamais écrire `libItems` vide dans `saveCache` avant ce marqueur.
- Risque de régression : faible à moyen (un cache vide écraserait une vraie bibliothèque si le marqueur est faux).

**C3. Fermer le menu par glissement vers le bas (`buildSheet`, `showSheet`).**
- Reprendre le schéma déjà présent dans `buildFullPane` (`onTouch`, axe vertical) : `sheetPanel.setTranslationY(dy)` pendant le glissement, `hideSheet()` si `dy > dp(100)` au relâchement, retour sinon.
- Risque : faible. Le scrim et le bouton Retour restent inchangés ; attention à ne pas capter le défilement de la liste sous la feuille (la feuille n'a pas de défilement).

**C4. Menus complets pour albums et playlists (`showSheet`).**
- Étendre « Ajouter à la file d'attente » à `album` et `playlist` (URI via `uriOf(href)`, même `engineOp` que pour les titres) : uniquement si la capacité `queueAdd` est présente, comme aujourd'hui.
- Ajouter « Aller à l'artiste » seulement si le href de l'artiste est connu (`rememberHint` ne le stocke pas aujourd'hui : il faudrait le transmettre depuis `renderDetail`).
- Risque : moyen. Dépend d'API `P.PlayerAPI` déjà utilisée ; une entrée affichée sans capacité réelle serait un faux succès, donc la garde par `caps` doit rester.

**C5. Filtres par type dans les résultats de recherche (`renderSearch`, `buildSearchPane`).**
- Ajouter une rangée de puces (Tous, Titres, Artistes, Albums, Playlists) en réutilisant `toggleKind` et `filterLibraryItems`, déjà présents, sur les éléments déjà lus (pas de nouvelle requête vers Spotify).
- Risque : faible. Seul l'affichage change ; l'état de filtre doit être réinitialisé à chaque nouvelle recherche pour ne pas masquer des résultats.

## 3. Risques transverses
- Toute modification touchant `SEARCH_JS`, `LIBRARY_JS` ou la lecture de la page Spotify touche la couche d'ingestion : hors périmètre de cette tâche et à valider par les tests existants.
- Aucune correction ne touche le moteur SpotiDuck, l'authentification, les sessions ni la lecture audio.
- Les corrections C1 et C2 demandent une vérification sur appareil réel (compte vide, recherche sans résultat) avant toute conclusion visuelle.
