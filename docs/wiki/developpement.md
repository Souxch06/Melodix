# Guide du développeur

## Compiler
Prérequis : JDK 17+ et le SDK Android (compileSdk 37). Indiquer le SDK dans `base/local.properties` (`sdk.dir=…`).

```bash
cd base
sh gradlew :app:assembleDebug
```

```bash
cd base
sh gradlew testDebugUnitTest test
```

La compilation demande beaucoup de mémoire. En cas d'erreur « OutOfMemoryError », ajouter :

```bash
sh gradlew "-Dorg.gradle.jvmargs=-Xmx8g" -Pkotlin.daemon.jvmargs=-Xmx6g :app:assembleDebug
```

## Modules
| Module | Rôle |
|---|---|
| `app` | Application Android (téléphone et TV) |
| `wear`, `desktop` | Montre et version Windows |
| `api`, `api-spotify`, `api-web`, `api-ytmusic` | Accès aux services |
| `host-android`, `host-cdp` | WebView Android (et service de lecture) ; Chrome pour le bureau et les tests |
| `engine`, `engine-android`, `automix` | Moteur audio et transitions |
| `extensions`, `extensions-cli`, `catalog`, `pass` | Extensions, métadonnées, transfert par QR code |

## Où modifier quoi
Chemins depuis `base/app/src/main/java/com/music/spotui/`, sauf indication.

| Je veux changer… | Fichier ou dossier |
|---|---|
| Le lecteur Immersive | `ui/immersive/player/` (`ImmersivePlayer.kt`, `PlayerControls.kt`) |
| Le lecteur Classique | `ui/screens/PlayerScreen.kt` |
| La barre du bas | `ui/immersive/shell/ImmersiveTabBar.kt` (`TabItems`), `ui/navigation/Routes.kt` |
| Les pages de paramètres | `ui/immersive/pages/ImmersiveSettingsScreen.kt` |
| La logique de lecture | `di/SongPlayer.kt`, `di/LocalPlayer.kt` |
| La notification | `base/host-android/.../PlaybackService.kt`, `NotificationLayout.kt` |
| Les icônes de l'application | `AndroidManifest.xml` (alias `Launcher…`), `data/api/SupportReminder.kt`, `ui/immersive/pages/AppIconPicker.kt` |
| Les textes | `res/values/` (anglais) et `res/values-fr/` (français) |
| Le point d'entrée | `base/app/src/main/java/app/myspoti/MainActivity.kt` |

Les noms de paquets `app.myspoti` et `com.music.spotui` sont hérités du projet d'origine : les renommer toucherait presque tous les fichiers sans rien changer pour l'utilisateur.

## Règles
- Un nouveau texte va dans `values/` **et** `values-fr/`.
- Ajouter un test quand on corrige un bug ou change une règle.
- Les nouveaux noms d'icône doivent avoir leur alias dans le manifeste (`AppIconTest` le vérifie).
