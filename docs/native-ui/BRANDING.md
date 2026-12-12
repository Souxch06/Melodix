# Identité visuelle Android de Melodix : audit, changements, preuves

Source des icônes : `android/branding/melodix-icon-master.png`, l'image maître officielle nommée par le README (onde verte en forme de M avec une note). Un premier jeu d'icônes avait été tiré par erreur de `melodix-logo-source.webp` (variante rose) : corrigé, la variante rose n'est plus utilisée par les icônes. Générateur reproductible :
`python3 android/branding/build_icons.py`. Aperçu de contrôle (rendu local, pas une capture d'appareil) :
`melodix-sd129/branding/preview.png`.

## Audit de départ (constats lus sur les images et les ressources)

| Élément | Avant | Problème |
|---|---|---|
| Icône adaptative (Android 8+) | logo rose sur fond plat `#171B1F` | le logo occupait 74 % du calque : au-delà de la zone sûre de 61 %, ses pointes étaient coupées par un masque circulaire |
| Icônes classiques (Android 7.x, API 24-25) | logo **vert** (autre identité) | deux couleurs de marque différentes selon la version d'Android |
| Icône monochrome (Android 13+) | absente | pas d'icône thématique |
| Notification de lecture | trois vagues de SpotiDuck (`sfnotif`, utilisée par `WebService`) | logo du moteur dans la barre d'état |
| Widgets, en-tête des préférences du moteur, aperçus | canard SpotiDuck (`logo_duck`) | logo du moteur |
| Écran de démarrage interne | cercle de 140 dp sur noir avec `logo_duck` | cohérent avec le thème (même noir `spotify_black`), mais affichait le canard |
| Raccourcis d'application | aucun dans l'application d'origine | rien à corriger ; en créer demanderait une modification du manifeste et de l'activité du moteur (gelés) |
| Nom affiché | « Melodix Preview » | déjà correct |

## Changements

1. **Icône adaptative** : logo ramené à 58 % de la largeur du calque (ses pointes restent dans le cercle de 66 dp), 648 px (108 dp à 6x),
   fond en dégradé violet très sombre (`#241230` vers `#0B0810`).
2. **Icônes classiques** : les 10 fichiers `ic_launcher` / `ic_launcher_round` sont regénérés depuis la même source, mêmes couleurs.
3. **Icône monochrome** : `<monochrome>` ajouté aux deux icônes adaptatives (le calque d'alpha du logo est teinté par Android 13+).
4. **Notification** : `sfnotif` devient le glyphe « M » à pointes de pouls de Melodix (un seul trait blanc, lisible dès 24 px).
5. **Canard remplacé** : `logo_duck` devient l'icône Melodix complète (dégradé + logo). Widgets, préférences du moteur et écran de démarrage
   interne affichent donc le même rond que le démarrage système d'Android 12+. La mise en page `activity_main.xml` n'est plus modifiée.
6. **Aucun code du moteur modifié** : seuls le contenu de ressources existantes (mêmes noms, mêmes identifiants) et les fichiers d'icônes changent.

## Contrôles automatiques

- `verify_m0.py` exige : fichiers d'icônes identiques à ceux du dépôt, `<monochrome>` dans les deux icônes adaptatives, fond en dégradé,
  `logo_duck` et `sfnotif` conformes au dépôt (octet pour octet en mode projet, marqueurs et absence des anciens tracés en mode APK).
- `test_m0.py` : 4 mutants ajoutés (canard rétabli, vagues rétablies, icône altérée, monochrome retiré) qui doivent être refusés.
- Workflow : étape « Branding in the signed APK » (étiquette, calque monochrome de l'icône compilée, empreintes des fichiers d'icônes
  retrouvées dans l'APK signée). Preuve : `branding.txt` dans l'artefact `m0-evidence`.
- Test d'émulateur : capture de la page d'informations de l'application (le système y dessine la vraie icône adaptative et le nom) et huit
  images prises pendant le démarrage à froid.

## Limites

- Le glyphe de notification et l'icône monochrome thématique ne sont vérifiés que dans l'APK (ressources) et par rendu local : ils ne peuvent pas
  être capturés sur émulateur sans lecture en cours (notification) ni thème dynamique du lanceur.
- Les textes « SpotiDuck » propres à l'écran de préférences du moteur ne sont pas du branding de l'application et restent ceux du moteur gelé.
- Pas de raccourcis d'application (voir l'audit).

## Correction après test sur un Samsung réel

Les captures du téléphone montraient le logo rose au lancement : ce n'était pas l'icône officielle du projet (verte). Les icônes (adaptative,
monochrome, classiques), le fond en dégradé (`#1C3329` vers `#0E1613`, pris sur la tuile de l'image maître) et le logo de démarrage
(`logo_duck`, agrandi pour remplir son disque) sont désormais tirés de l'image maître. Le glyphe de notification (trait blanc du même M) est inchangé.
Preuve visuelle de la génération : `melodix-sd129/branding/preview.png` (rendu local sous trois masques de lanceur, thème monochrome, icônes classiques).
La capture d'émulateur (page d'infos de l'application, images de démarrage) est reprise par la CI à chaque exécution.
