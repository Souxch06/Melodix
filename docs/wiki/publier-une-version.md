# Publier une version

## La clé de signature
Toutes les versions publiées doivent être signées avec **la même clé**, sinon elles ne s'installent pas par-dessus les précédentes.

- Placer `release.keystore` et `keystore.properties` dans `base/keystore/` (dossier ignoré par git).
- En garder **deux sauvegardes hors du dépôt**. Une clé perdue ne se recrée pas.
- Ne jamais la publier ni la partager.

## Étapes
1. Ajouter la section de la version dans `CHANGELOG.md`.
2. Lancer les tests.
3. Compiler (le code de version doit toujours augmenter) :

```bash
cd base
sh gradlew :app:assembleRelease :app:collectApks -PappVersionName=1.1.0 -PappVersionCode=10100
```

4. Les APK sont dans `base/app/build/release-apks/`.
5. Sur GitHub : Releases → « Draft a new release », tag `v1.1.0`, joindre les APK ARMv8, ARMv7 et universal.

## Publication automatique (facultative)
`.github/workflows/android.yml` compile à chaque envoi sur `main`. La publication à chaque tag `v*` est désactivée par défaut : pour l'activer, créer la variable de dépôt `PUBLISH_RELEASES` à `true` et ajouter dans les secrets du dépôt `MELODIX_RELEASE_KEYSTORE_BASE64`, `MELODIX_RELEASE_KEYSTORE_PASSWORD`, `MELODIX_RELEASE_KEY_ALIAS` et `MELODIX_RELEASE_KEY_PASSWORD`.

## Obligations de la licence
Melodix est sous GPL-3.0 : toute distribution doit s'accompagner du code source correspondant et des mentions de `THIRD_PARTY_NOTICES.md`.
