# Audit des préférences SpotiDuck (Réglages natifs)

Source : `smali/` du dépôt, décodage de **SpotiDuck 1.2.2** (référence historique). SpotiDuck **1.2.9**, la version
réellement livrée dans l'APK Melodix, n'est pas accessible depuis l'environnement de développement (téléchargement
bloqué). Chaque statut ci-dessous doit donc être revérifié dans le décodage 1.2.9 avant toute modification.

Légende :
- **Confirmée (1.2.2)** : la clé est lue ou écrite dans du code hors de l'écran Réglages (moteur, réseau, lecture...).
- **À vérifier** : la clé n'apparaît que dans `AppSingleton` (lecture au démarrage) et `SettingsActivity` (écran) ; son effet réel n'est pas tracé.
- **Non vérifiable** : pas d'usage trouvé avec les sources disponibles.

| Clé | Fichiers qui la lisent ou l'écrivent | Statut |
|---|---|---|
| ProxyHost / ProxyPort / ProxyType | z51, e61, AppSingleton, SettingsActivity (+$a) | Confirmée (réseau) |
| AdBlockMode / AdBlockListUrl | e61, w51, AppSingleton, SettingsActivity | Confirmée (bloqueur) |
| AndAuto | s51, AppSingleton, SettingsActivity (+$a) | Confirmée (lecture auto Android) |
| DisableCanvas | AndBridge, AppSingleton, SettingsActivity | Confirmée (moteur) |
| AutoSleep | yi1, x3, AppSingleton, SettingsActivity | Confirmée (veille) |
| AaButtonOrder | d61, AppSingleton, SettingsActivity | Confirmée (ordre des boutons) |
| ServiceOn | x3, sk0, MainActivity, AppSingleton, SettingsActivity | Confirmée (service) |
| PrioritizeLocalAssets | AppSingleton, SettingsActivity (+$a) | À vérifier |
| GuiMode | AppSingleton, SettingsActivity | À vérifier (le shell Glass est retiré du build classique) |
| Amoled | AppSingleton, SettingsActivity | À vérifier (thème) |
| AutoShut | AppSingleton, SettingsActivity | À vérifier |
| APlayMode | AppSingleton, SettingsActivity | À vérifier (lecture automatique) |
| BTAS / BTAP | AppSingleton, SettingsActivity | À vérifier (Bluetooth) |
| CloseNowPlay | AppSingleton, SettingsActivity | À vérifier |
| DockLeftSidebar | AppSingleton, SettingsActivity | À vérifier (dock, Glass) |
| ExpandedFullScreen | AppSingleton, SettingsActivity | À vérifier |
| ForceEn | AppSingleton, SettingsActivity | À vérifier (langue) |
| ForcePortrait | AppSingleton, SettingsActivity | À vérifier |
| HideStatusBar | AppSingleton, SettingsActivity | À vérifier |
| HPAS / HPAP | AppSingleton, SettingsActivity | À vérifier (hôte/paramètre publicités, non tracé) |
| KeepScreenOn | AppSingleton, SettingsActivity | À vérifier |
| SwipeStop | AppSingleton, SettingsActivity | À vérifier |
| TakeControl | AppSingleton, SettingsActivity | À vérifier |

Valeurs de référence trouvées dans SettingsActivity : `none`, `legacy`, `disabled`, `csshack`, `0`, et la liste
`PLAY,PREV,NEXT,FAV,REPEAT,SHUFFLE` (boutons de la barre). Ces valeurs ne doivent être reprises que si la
version 1.2.9 les confirme.

## Règles d'implémentation (natif)
- N'exposer en natif que les clés **confirmées** dans 1.2.9.
- Lire et écrire la même clé, dans le même stockage (`MelodixPrefs` tel que renommé par `prepare_m0.py`).
- Une clé « à vérifier » reste dans l'écran SpotiDuck existant tant que son effet n'est pas tracé.
- Aucune option sans effet réel.

## Preuves 1.2.9 (décodage de l'APK Preview 1030083, apktool, smali)

- Clés lues/écrites par `SettingsActivity` 1.2.9 : `APlayMode`, `AaButtonOrder`, `AdBlockListUrl`, `AdBlockMode`, `Amoled`, `AndAuto`, `AutoShut`, `AutoSleep`, `AutoSleepPersistent`, `BTAP`, `BTAS`, `BlockServiceWorker`, `CloseNowPlay`, `DisableCanvas`, `DockLeftSidebar`, `ExpandedFullScreen`, `ForceEn`, `ForcePortrait`, `GuiMode`, `HPAP`, `HPAS`, `HideStatusBar`, `KeepScreenOn`, `PrioritizeLocalAssets`, `ProxyHost`, `ProxyPort`, `ProxyType`, `ServiceOn`, `SmoothMotion`, `SwipeStop`, `TakeControl`.
- Le pont natif 1.2.9 (`AndBridge`) n'expose que trois setters : `setCanvasDisabled(Z)`, `setExpanded(Z)`, `setSearchActive(Z)`.
- `setCanvasDisabled(Z)` met à jour le drapeau moteur `AppSingleton.S` (public static) **et** persiste `DisableCanvas` : c'est la seule préférence moteur avec un effet confirmé et réglable depuis le natif. Implémentée dans les Réglages natifs (commit `c393eac2`).
- Les autres clés n'ont pas de setter natif : leur effet reste à tracer dans 1.2.9 avant toute bascule. Elles restent dans l'écran SpotiDuck existant.
- `window.position` / `window.duration` (bridge 1.2.9) sont les valeurs brutes de la barre de progression, sans conversion : l'unité (ms ou s) n'est pas prouvée ; le temps écoulé et la durée ne sont donc pas affichés.
