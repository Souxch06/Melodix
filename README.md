# Melodix

<p align="center"><img src="android/branding/melodix-icon-master.png" alt="Icône Melodix — onde musicale en forme de M" width="176"></p>

Application Android personnalisée à partir d'un APK. Le dépôt contient l'archive originale, son extraction et le projet Apktool décompilé qui sert aux modifications.

[![OctoCounts](https://api.octocounts.com/badge/Souxch06/Melodix/branch/main)](https://octocounts.com/github/Souxch06/Melodix/tree/main)

## Versions Preview de test

La dernière release est la **Preview test.3** : [`v1.2.2-test.3-preview`](https://github.com/Souxch06/Melodix/releases/tag/v1.2.2-test.3-preview), construite depuis le commit `576d9fade2d71c75b795a6bdb67300388a26fe2e`. Elle applique le dock mobile Accueil / Recherche / Bibliothèque et le mini-lecteur même lorsque le lecteur Spotify est déplié; le seuil portrait couvre maintenant jusqu'à 820 px CSS. Les titres et pochettes restent ceux du compte Spotify; aucun contenu fictif des maquettes n'est embarqué. L'APK s'appelle `Melodix-Preview-v1.2.2-test3.apk` et son fichier SHA-256 est joint à la release.

La Preview est une application d'essai séparée, d'identifiant `com.melodix.music.preview`, avec des données séparées. Elle s'installe à côté de l'application normale `com.melodix.music`, sans désinstaller celle-ci. Son `versionCode` Android (`1020231`) permet aussi de mettre à jour la Preview test.2 avec la même clé de signature. Les releases précédentes restent disponibles : test.2 [`v1.2.2-test.2-preview`](https://github.com/Souxch06/Melodix/releases/tag/v1.2.2-test.2-preview) et V1 [`v1.2.2-test.1-preview`](https://github.com/Souxch06/Melodix/releases/tag/v1.2.2-test.1-preview), build exact du commit V18 `81ef774fcb2208d4c4e999943411040aa1bfa33f`.

La compilation et la vérification de signature/package ont réussi pour la test.3; aucun appareil ni émulateur n'a été testé pour cette version. Sur Android, ouvre la release test.3, télécharge l'APK puis touche le fichier téléchargé pour l'installer.

## Refonte visuelle « liquid glass » (v1.3.1)

Le thème de l'application est défini en fin de `assets/css_hacks.css`, dans la
**SECTION 10: MELODIX GLASS THEME** : elle arrive après toutes les autres
règles, donc la cascade la fait gagner sans réécrire l'existant, et elle ne
supprime aucune règle de masquage, de safe-area ou de mode `sf-*`.

- violet/magenta (`#7C3AED` → `#DB2777`) en dégradé, accent lisible `#A78BFA` ;
- fond `#0B0B14` avec deux lueurs radiales, verre dépoli sur la barre du haut,
  le mini-lecteur, la barre d'onglets, le tiroir bibliothèque et le lecteur
  plein écran — et nulle part ailleurs ;
- la pile tactile du bas est calculée à partir de quatre tokens
  (`--sf-dock-h`, `--sf-mini-gap`, `--sf-mini-h`, `--sf-stack-gap`) ;
- côté natif, `colors.xml` et `MelColors.smali` portent la même palette, les
  barres système utilisent `mel_background`, et l'icône adaptative est dérivée
  de `android/branding/melodix-icon-master.png`.

Les tokens, la recette du verre, la table composant → sélecteurs et la
fragilité de chaque sélecteur sont documentés dans
[`docs/ui-design-system.md`](docs/ui-design-system.md). Les tests
`tests/mel_glass_theme.test.js`, `tests/css_theme_integrity.test.js`,
`tests/smali_sanity.test.js` et `tests/mel_design_system.test.js` verrouillent
la palette unique, la parité CSS ↔ natif, les contrastes AA et le fait que le
flou reste confiné aux surfaces autorisées.

## Arborescence

- `source/SpotiDuck-v1.2.2-3d2c473.zip` : archive originale, **inchangée**.
- `source/SpotiDuck-v1.2.2-3d2c473/` : contenu extrait de cette archive.
- À la racine (`AndroidManifest.xml`, `apktool.yml`, `assets/`, `smali/`, `res/`, `lib/`, `kotlin/`, `META-INF/`, `original/`, `unknown/`) : projet Apktool décompilé et modifiable, remis à la base V18.
- `android/apk-extracted/` : extraction brute historique de l'APK d'origine.
- `android/branding/melodix-icon-master.png` : image maître de la nouvelle icône.
- `android/apktool-framework/1.apk` : framework requis par Apktool pour reconstruire les ressources.

Les APK archivés des anciennes versions ont été retirés du répertoire `releases/apk/`. Le projet Apktool est **décompilé** depuis un APK; ce n'est pas le projet Kotlin/Java/Gradle original, qui n'était pas fourni dans l'archive.

## Releases depuis GitHub

Les workflows de publication sont disponibles dans l'onglet **Actions**.

- `Build APK and attach to GitHub Release` sert aux versions normales du package `com.melodix.music`; elle nécessite la clé de signature de l'application normale.
- `Build Melodix Preview APK` construit l'application d'essai séparée `com.melodix.music.preview`, signée avec la clé Preview.

Pour reconstruire la V1, ajoute les secrets Actions `MELODIX_PREVIEW_KEYSTORE_B64` et `MELODIX_PREVIEW_KEYSTORE_PASSWORD` (et `MELODIX_PREVIEW_KEY_PASSWORD` uniquement si le mot de passe de la clé est différent), puis lance **Actions → Build Melodix Preview APK → Run workflow** sur la branche de travail. Le tag par défaut est `v1.2.2-test.1-preview`; le commit source par défaut est le commit V18 `81ef774fcb2208d4c4e999943411040aa1bfa33f`. Le workflow ajuste le `versionCode` Android pour permettre la mise à jour de la Preview précédente.

Le guide détaillé est dans [`docs/preview-apk.md`](docs/preview-apk.md). **Ne mets jamais un fichier de signature ni ses mots de passe dans le dépôt.**
