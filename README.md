<div align="center">

<img src="assets/melodix_logo.png" width="128" height="128" alt="Logo Melodix">

# Melodix

**Lecteur de musique pour Android, basé sur Spotify ou YouTube Music.**

Android 10+ · Kotlin / Jetpack Compose · GPL-3.0

</div>

## Fonctionnalités

- Interface Immersive (ou Classique) avec paroles synchronisées
- Spotify, ou YouTube Music au choix
- Boutons de la notification personnalisables
- 20 icônes d'application
- Égaliseur et effets pour les titres téléchargés, locaux ou fournis par des extensions (pas pour le flux Spotify)
- Extensions, téléchargements hors connexion, Android TV, Wear OS et version Windows

## Documentation

Tout est dans le [wiki](docs/wiki/README.md) : installation, réglages, dépannage, développement et publication.

## Installation

Installez l'APK sur un téléphone Android 10 ou plus récent, en autorisant l'installation depuis cette source si Android le demande.

## Compilation

Prérequis : JDK 17+ et le SDK Android (compileSdk 37).

```bash
cd base
sh gradlew :app:assembleDebug
```

```bash
cd base
sh gradlew testDebugUnitTest test
```

Une version signée demande votre clé dans `base/keystore/` (non fournie) : voir `base/app/build.gradle.kts`.

## Organisation

| Dossier | Contenu |
|---|---|
| `base/` | Code de l'application (`app`) et de ses modules |
| `docs/` | Documentation technique |
| `tools/` | Scripts de test et utilitaires |

## Licence

Melodix est distribué sous [GPL-3.0](LICENSE). Mentions légales : [`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md).

Projet non affilié à Spotify ni à Google. L'utilisation de ces services reste soumise à leurs conditions.
