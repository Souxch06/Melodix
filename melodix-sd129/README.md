# Melodix sur base SpotiDuck 1.2.9 — M0

Melodix Preview = le moteur SpotiDuck 1.2.9 **inchangé** (authentification, sessions, audio, MediaSession, commandes), sous l'identité Melodix,
surmonté d'une interface Android **native** (`melodix-sd129/native`, un DEX secondaire `classes2.dex`). Pas de couche Glass :
SpotiDuck garde son propre CSS, ses scripts et son écran de préférences octet pour octet. État fonctionnel : `docs/native-ui/FEATURES.md`.
L'ancienne chaîne 1.2.2 (`docs/audits/2026-11-04-preview-historique-glass/`, `preview-apk.yml`) n'est pas touchée.

## Source

- APK `SpotiDuck-v1.2.9-b7e8143.apk`, SHA-256 `802600dca806dbd7ee7a473bec284a4d0a2955ca83a1e67a845813dc12458c60`,
  téléchargé par la CI depuis la release amont `23fpsz/SpotiDuck-Releases` (jamais commité).
- Décodage par apktool 2.9.3 épinglé (SHA-256 dans le workflow) et le framework `android/apktool-framework/1.apk`.

## Modifications (toutes dans `prepare_m0.py`, chacune vérifiée par `verify_m0.py`)

| Domaine | Changement |
|---|---|
| Package des classes | `com.spotiduck.music` → `com.melodix.music` (smali, manifeste, XML) |
| Identité Preview | application `com.melodix.music.preview`, autorités, permission de récepteur, actions PiP, libellé « Melodix Preview », icône Melodix |
| Signature | `expected_signature_sha256` = certificat Preview `E3:CE:…:80:2F` (sinon l'app se ferme au démarrage) |
| Firebase | l'initialisation (projet `spotiduck-889fb`) est coupée dans `AppSingleton` ; drapeaux de désactivation Analytics/Performance/Sessions/Ad-ID ; services Measurement et DataTransport désactivés ; permissions `AD_ID` et `ACCESS_ADSERVICES_*` retirées |
| Mises à jour | vérification des releases SpotiDuck au démarrage supprimée ; liste adblock distante et lien GitHub pointés vers Melodix |
| Données | noms `MelodixPrefs` et `MelodixAccountSessionKey2026` (ceux de la Preview 1022526) |
| Assets protégés | les 5 JS SpotiDuck 1.2.9 autorisés, `facebook_consent.js` identique, `adblock_hosts.txt` = version Melodix |
| Reconstruction | 3 attributs Material (`state_dragged`, `state_liftable`, `state_lifted`) déclarés : sans eux aapt2 refuse de reconstruire même la 1.2.9 non modifiée |

| Branding | icône adaptative Melodix (avant-plan, fond dégradé, couche monochrome), libellé, logo de démarrage et icône de notification (`BRANDED`) |
| Interface native | `classes2.dex` (compilé depuis `melodix-sd129/native` par `build_native.sh`) et un appel `MelodixNativeUi.attach(this)` en fin de `MainActivity.onCreate` |

Rien d'autre ne change : le vérificateur exige que tous les autres fichiers soient identiques à la 1.2.9 (CSS, `i51`, `ai0`, couleurs,
layout principal, styles : aucun reste du Glass).

## Vérifications

- `test_m0.py` : le vrai projet est accepté, 26 mutations interdites sont rejetées (23 modifications de fichiers + 3 étapes de préparation sautées).
- `verify_m0.py project` avant construction, `verify_m0.py apk` sur l'APK signé décodé, comparé à une reconstruction de référence de la 1.2.9.
- Badging aapt (package, versionCode, permissions), signataire, puis émulateur (API 34 et 36) avec `scripts/preview_side_by_side_smoke.sh` :
  installation à côté de l'app normale, mise à jour par-dessus la Preview 1022526, démarrage à froid, absence de crash/ANR.
- Aucune lecture Spotify n'est testée : la CI n'a pas de compte Spotify.
