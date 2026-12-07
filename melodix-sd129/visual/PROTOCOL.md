# Validation visuelle connectée (M1b) : protocole

Statut : **préparé, non exécuté.** Aucun compte Spotify n'est disponible dans ce dépôt ni dans la CI. Rien ci-dessous ne prouve l'accueil connecté, le lecteur connecté ou la lecture audio.

## Principes
- Aucun compte, mot de passe, cookie ou jeton n'est écrit dans le dépôt, dans les logs CI ou dans un artefact publié. `scripts/devtools_login.js` (connexion automatisée par variables d'environnement) n'est **pas** utilisé.
- Le propriétaire saisit lui-même ses identifiants, sur un émulateur ou un appareil qu'il contrôle. Aucune session simulée, aucun état de connexion fabriqué.
- Les sondes sont en lecture seule : `layout_probe.js` ne clique, ne saisit et n'écrit rien.
- Les captures peuvent contenir le nom, l'avatar ou la bibliothèque du compte : elles restent locales ou dans un artefact privé, jamais publiées.

## Prérequis
1. Un émulateur (API 34 ou 36) avec deux paquets côte à côte : le SpotiDuck 1.2.9 d'origine (référence) et le candidat M0 + bloc Glass (`Melodix-Preview-SD129-M0-*.apk`). Les données sont séparées par paquet.
2. Le propriétaire connecte **chaque** paquet avec son propre compte de test, lui-même.
3. Le port DevTools de la WebView est redirigé avec `adb forward tcp:9222 localabstract:webview_devtools_remote_<pid>`.

## Parcours (même ordre sur les deux paquets)
| Étape | Écran | Sortie |
|---|---|---|
| 1 | Accueil | capture + `run_probe_devtools.cjs` |
| 2 | Bibliothèque | capture + sonde |
| 3 | Recherche (saisie non faite : on ouvre le champ seulement) | capture + sonde |
| 4 | Lecteur étendu (ouvert par le propriétaire, pas par un script) | capture + sonde |
| 5 | Menu d'une ligne de titre (ouvert par le propriétaire) | capture + sonde |
| 6 | Orientation paysage, petit écran (400 px de hauteur) | capture + sonde |

Un script n'appuie sur aucun bouton. Le propriétaire fait les gestes ; la sonde ne fait que lire.

## Critères de réussite (comparaison avec la référence 1.2.9)
- Chaque sélecteur de contrôle présent sur la référence reste **visible** sur le candidat (`visible` égal ou supérieur, `pointerNone` égal à zéro).
- Aucun contrôle de lecture n'est `covered` sur le candidat s'il ne l'était pas sur la référence.
- Les captures ont été lues une à une : une différence est soit une adaptation visuelle prévue (artwork, couleurs, typographie, barre de progression), soit un défaut à corriger.
- Le paysage court n'a plus de contrôle hors écran (le retrait de la règle `#sf-fs-player` doit rendre la disposition de référence).

## Ce qui n'est pas testé
- La lecture audio, les commandes (lecture, pause, suivant, précédent, seek), la notification, le Bluetooth.
- La persistance de la session après redémarrage.
- Les pages autres que celles listées.
- Les autres tailles d'écran et les langues.

## Ce qui est déjà prouvé sans compte
- `test_layout_probe.cjs` : la sonde distingue visible, masqué, sans entrée, recouvert et absent sur une page de test (`fixture.html`), exécuté avec le Chromium préinstallé.
- `run_probe_devtools.cjs` : lit la sonde sur une page exposée par DevTools (testé sur un Chromium local avec `--remote-debugging-port`).
