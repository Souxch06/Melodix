# Audit CI : melodix-sd129-m0.yml (branche claude/native-ui)

Périmètre : lecture seule des 15 derniers runs (aucun run relancé, aucun commit, aucun fichier modifié hors ce document). Run 48815482507 (#219, commit 5beb8855) est encore en cours au moment de l'audit et n'est pas compté.

## 1. Résultats des 14 runs terminés (#205 à #218)

| Job | Résultat |
|---|---|
| Build and verify M0 | 14/14 succès |
| Emulator API 34 | 14/14 échecs |
| Emulator API 36 | 14/14 échecs |

Le build est stable. Toute l'instabilité est dans le job émulateur, à l'étape `reactivecircus/android-emulator-runner@v2`.

Causes relevées dans les logs et dans les artefacts `m0-emulator-api*` (dossier `result.txt`, `liveness.txt`) :

| Run (job) | Cause observée | Preuve | Classement |
|---|---|---|---|
| 48808648810 (job 150067107355, API 34) | Processus Preview tué par le système | `liveness.txt` : `cold-10s` absent ; log `ActivityManager: Killing 3548 ... depends on provider com.google.android.gms/.fonts.provider.FontsProvider in dying proc com.google.android.gms.persistent (adj -10000)` ; `Process 3548 exited due to signal 9 (Killed)` | Infrastructure (arrêt système), à déclarer comme tel. Le script l'a bien détecté (`alive`, ligne 45-60). |
| 48808648810 (job 150067107479, API 36) | Relevés uiautomator sans XML pendant le mini-lecteur | `result.txt` : `FAIL: player (MOCK engine): ... NOT VERIFIED, aucun relevé exploitable après 8 tentatives (erreur ADB ou sortie non XML)` ; l'activité est pourtant au premier plan (`mCurrentFocus=...MainActivity`) | Flaky outil (dump non XML). Échec à conserver. Cause précise non établie : la sortie d'erreur du dump est jetée (`2>/dev/null`, `pdump_until`). |
| 48723448064 (API 34 et 36) | Liste : `queue screen stayed on its loading placeholders for 60 s` ; `stalled home: the stalled message is not shown after 25 s` ; `no Réessayer button` ; `native player wiring ... failed` | `result.txt` des artefacts 16493001280 et 16492868882 | Échec fonctionnel répété sur deux API. À traiter comme défaut réel jusqu'à preuve du contraire. |
| 48631532554 (API 34 et 36, 10 déc.) | `FAIL: stalled home (Réessayer) check failed` | log, lignes 704 et 693 | Défaut réel répété (accueil bloqué sans message ni bouton Réessayer). |
| 48773698784, 48723448064, 48808648810 | `FAIL: native player wiring against the mock engine failed` | log `##[error]` juste après `OK: no unexpected end` | Échec agrégé ; cause détaillée dans les lignes `FAIL: player (MOCK engine)` de `result.txt`. |

Les runs #205 à #209 et #211 à #215 ont été vus uniquement au niveau des jobs (échec à l'étape émulateur). Leur cause précise n'a pas été relue ligne à ligne.

## 2. Ce qui est flaky sans être un vrai défaut

- `adb ... failed with exit code 1` répété au démarrage (une vingtaine de lignes par job) : normal pendant le boot, sans effet sur le verdict.
- `INFO: data marker not readable (run-as: )` : voir section 4 (c'est une vraie lacune, pas du bruit).
- `ERROR | bad color buffer handle` dans logcat (run 2026-12-10) : bruit SwiftShader, à ne pas compter comme défaut.
- Dépendance à la mise en cache de l'image système (`sysimg-android-N-...-v1`) : un cache manqué ajoute plusieurs minutes, sans changer le verdict.

## 3. Propositions de fiabilité (non appliquées)

Chacune garde l'échec visible. Aucune ne transforme un échec en succès.

1. **Classer les arrêts système explicitement.** Dans `alive()` (scripts/preview_side_by_side_smoke.sh), ajouter une catégorie `INFRA-SYSTEM-KILL` quand le log contient `exited due to signal 9` ou `Killing ... depends on provider` sans `stop ... due to` attendu. Écrire cette catégorie en tête du `result.txt` et dans le résumé du job (`$GITHUB_STEP_SUMMARY`), avec la ligne de log comme preuve. Le job reste rouge. Un rejeu manuel ou planifié peut être tenté seulement sur décision humaine, et son résultat doit être signalé comme second essai.
2. **Capturer stderr des dumps.** Remplacer `2>/dev/null` par une redirection vers `$out/uiautomator-errors.txt` dans `pdump_until` et `wait_resumed`, pour que `wait_reason` affiche la vraie cause (timeout ADB, `could not get idle state`, sortie vide).
3. **Lever la lacune de données.** Le contrôle « données conservées à la mise à jour » n'est jamais exécuté (`data marker not readable`, dans les 14 runs). Soit un build de test débogable qui permet `run-as`, soit un lancement de test (extra) qui écrit et relit un marqueur dans les préférences. Tant que ce n'est pas fait, le résumé doit afficher `NOT VERIFIED` pour ce point et non une ligne `INFO`.
4. **Annuler les runs dépassés.** Ajouter `concurrency: { group: melodix-sd129-m0-${{ github.ref }}, cancel-in-progress: true }`. Cela réduit le bruit de dix pushes successifs. À ne pas appliquer pendant le run #219 en cours.
5. **Bornes de temps.** Le job émulateur a 60 min et le boot 1200 s. Le run API 36 a duré environ 33 min (15:03 à 15:36). Marge suffisante ; pas de changement nécessaire.
6. **Dépendance à un ancien run.** `PREVIOUS_RUN: '47693229482'` : l'APK 1022526 vient d'un run dont l'artefact peut expirer (rétention GitHub). Recommander d'épingler l'APK par SHA-256 dans l'environnement, comme pour le SpotiDuck.
7. **Vérifier les versions d'actions** (`actions/checkout@v7.0.1`, `setup-java@v6.1.0`, `setup-android@v4.0.4`) : non vérifiées dans cet audit, à confirmer avant toute modification.

## 4. Scénarios critiques absents ou seulement en MOCK

Automatisables sur émulateur (sans compte) :
- Données conservées lors de la mise à jour depuis 1022526 (lacune actuelle, voir 3.3).
- Mini-lecteur : titre, pause, titre long, suivi du moteur pendant que la WebView est masquée (déjà en MOCK, fiabilité à corriger).
- Accueil bloqué : message et bouton Réessayer (défaut observé, section 1).
- Recherche, historique, playlist (déjà couverts par le script).
- Rotation et cycle de vie (déjà couverts).

Non automatisables ici (aucun compte, pas d'audio) :
- Lecture réelle (titre, durée, audio, état moteur).
- Bibliothèque et titres likés avec un compte connecté.
- Gestion réelle des playlists et albums (appels Spotify réels).
- Notifications et session média, lecture en arrière-plan, reprise après kill système.

Constat : tout ce qui est en MOCK est affiché comme réussi alors que la partie réelle est NOT TESTABLE. Le résumé doit garder cette distinction.

## 5. Vérifications à faire par l'équipe (non faites ici)

- Cause du signal 9 : regarder le `meminfo` ou la mémoire libre dans le log du job API 34 pour confirmer la pression mémoire due aux deux émulateurs en parallèle (hypothèse, non vérifiée).
- Cause du défaut « accueil bloqué » : reproduire localement avec le script et le mode `melodix_test_home=stall`.
