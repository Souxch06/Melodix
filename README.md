<div align="center">

<img src="assets/screenshots/banniere.png" alt="Melodix : Spotify et YouTube Music sur Android">

**Votre musique, à votre façon.**

[![Version](https://img.shields.io/github/v/release/Souxch06/Melodix?label=version&color=1ED760)](https://github.com/Souxch06/Melodix/releases/latest)
![Android 10+](https://img.shields.io/badge/Android-10%2B-3DDC84?logo=android&logoColor=white)
[![Licence GPL-3.0](https://img.shields.io/badge/licence-GPL--3.0-blue)](LICENSE)

### [⬇️ Télécharger la dernière version](https://github.com/Souxch06/Melodix/releases/latest)

[Installer](docs/wiki/installation.md) · [Wiki](docs/wiki/README.md) · [Signaler un bug](https://github.com/Souxch06/Melodix/issues/new/choose) · [Nouveautés](CHANGELOG.md)

</div>

---

## 📑 Sommaire

[Fonctionnalités](#-fonctionnalités) · [Classique ou Immersive](#-deux-interfaces--classique-ou-immersive) · [Personnalisation](#-personnalisation) · [Installation](#-installation) · [Questions fréquentes](#-questions-fréquentes) · [Développement](#️-développement) · [Licence](#-licence)

## ✨ Fonctionnalités

### 🎧 Écoute
- **Spotify** (comptes gratuits acceptés) ou **YouTube Music**
- File d'attente, lecture aléatoire et intelligente, répétition, boucle A-B
- Minuteur de veille, lecture automatique de titres similaires
- Spotify Connect, Google Cast et Jam
- Radio en direct, podcasts (avec saut des passages sponsorisés) et livres audio

### 🎤 Paroles
- Synchronisées, ligne par ligne ou mot par mot selon la source
- Traduction et romanisation
- Plein écran et partage en image

### 📚 Bibliothèque
- Playlists, albums, artistes, titres likés et fichiers du téléphone
- Statistiques d'écoute et récapitulatif
- Nouveautés des artistes et des podcasts suivis

### 📥 Hors connexion et audio
- Téléchargements au moyen d'une extension
- Égaliseur, vitesse, saut des silences et audio spatial
- Fondu enchaîné et AutoMix (transitions façon DJ)

> Les effets, l'égaliseur et AutoMix agissent sur les titres joués par Melodix (téléchargements, fichiers locaux, extensions), pas sur le flux Spotify.

### 🚗 Partout
- Android Auto, widget d'accueil et lecteur flottant
- Android TV ; montre Wear OS et version Windows à compiler vous-même

## 🌓 Deux interfaces : Classique ou Immersive

Melodix démarre en **Immersive**. On change à tout moment dans **Paramètres → Apparence**.

<div align="center">

| Classique | Immersive |
|:---:|:---:|
| Fond sombre, barre de 3 onglets en bas | Barre flottante : Accueil, Bibliothèque, Effets, Paramètres, Recherche |
| Bouton lecture rond, aléatoire et répétition aux extrémités | Pochette en grand, couleurs de l'album, mode actif signalé par un point |

**Accueil** (Classique à gauche, Immersive à droite)

<img src="assets/screenshots/modes-accueil.png" width="560" alt="Accueil en mode Classique et en mode Immersive">

**Lecteur** (Classique à gauche, Immersive à droite)

<img src="assets/screenshots/modes-lecteur.png" width="560" alt="Lecteur en mode Classique et en mode Immersive">

<sub>Images générées par les tests, avec des titres factices et sans pochettes.</sub>

</div>

## 🎨 Personnalisation

### Vingt icônes
<div align="center">
<img src="assets/screenshots/icones.png" width="360" alt="Les vingt icônes disponibles">
</div>

### Boutons de la notification
Quatre emplacements autour de Lecture : précédent, suivant, j'aime, aléatoire, répéter, −15 s et +15 s. Chaque état a sa propre forme.

<div align="center">
<img src="assets/screenshots/notification.png" width="420" alt="Les états des boutons aléatoire et répétition">
</div>

### Et aussi
Interface Immersive ou Classique, trois styles de lecteur, couleurs et palettes, thèmes, fond d'écran image ou vidéo, fond noir AMOLED.

## 📲 Installation

1. Ouvrez la [dernière version](https://github.com/Souxch06/Melodix/releases/latest).
2. Téléchargez le fichier qui convient :

| Fichier | Pour qui |
|---|---|
| `…-ARMv8.apk` | Presque tous les téléphones |
| `…-ARMv7.apk` | Anciens appareils 32 bits |
| `…-universal.apk` | En cas de doute |

3. Ouvrez-le et autorisez l'installation depuis cette source.
4. Lancez Melodix et connectez-vous sur la page officielle du service.

Il faut Android 10 ou plus récent. Plus de détails dans [Installation et connexion](docs/wiki/installation.md).

## ❓ Questions fréquentes

<details>
<summary><b>Faut-il un compte Premium ?</b></summary>

Non, les comptes gratuits fonctionnent. Spotify réserve toutefois certaines fonctions à Premium.
</details>

<details>
<summary><b>Melodix voit-il mon mot de passe ?</b></summary>

Non : la connexion se fait sur la page officielle du service.
</details>

<details>
<summary><b>La musique s'arrête écran éteint</b></summary>

Autorisez « Batterie sans restriction ». Sur Samsung, ajoutez Melodix aux applications jamais en veille.
</details>

<details>
<summary><b>L'égaliseur ne change rien</b></summary>

C'est normal sur le flux Spotify, que l'application ne peut pas modifier.
</details>

<details>
<summary><b>Comment mettre à jour ?</b></summary>

Melodix signale les nouvelles versions. Vous pouvez aussi installer le nouvel APK par-dessus l'ancien.
</details>

Autres problèmes : [Dépannage](docs/wiki/depannage.md).

## 🐞 Un bug, une idée ?

[Ouvrez un signalement](https://github.com/Souxch06/Melodix/issues/new/choose) avec ce que vous faisiez, votre téléphone et, si possible, une capture d'écran.

## 🛠️ Développement

Kotlin et Jetpack Compose. Il faut un JDK 17+ et le SDK Android (compileSdk 37).

```bash
cd base
./gradlew :app:assembleDebug
```

| Dossier | Contenu |
|---|---|
| `base/app` | L'application (téléphone et TV) |
| `base/…` | Modules : services, lecture, moteur audio, extensions |
| `docs/` | [Wiki](docs/wiki/README.md) et documentation technique |
| `tools/` | Scripts de test et utilitaires |

Voir le [guide du développeur](docs/wiki/developpement.md), [CONTRIBUTING](CONTRIBUTING.md) et la [politique de sécurité](SECURITY.md).

## 📄 Licence

Melodix est distribué sous [GPL-3.0](LICENSE). Mentions légales : [`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md).

Projet indépendant, non affilié à Spotify ni à Google. L'utilisation de ces services reste soumise à leurs conditions.
