# Changelog

## 1.0.7

Windows :
- Barre des tâches : boutons précédent, lecture ou pause et suivant sous l’aperçu de la fenêtre.
- Au lancement, un message prévient qu’une nouvelle version est disponible, avec le lien pour la télécharger.
- Widget de jeu personnalisable (Paramètres) : carte ou une seule ligne, et au choix pochette, artiste, précédent et suivant, cœur, volume, barre de progression, temps, aléatoire et répétition, ligne de paroles.
- Widget : clic sur la barre pour avancer, molette pour le volume, double-clic pour rouvrir Melodix, position retenue, transparence quand la souris est ailleurs.

## 1.0.6

- Accueil : toucher l’image d’un raccourci lance sa liste ; le reste de la tuile l’ouvre.
- Correction : l’application ne reste plus bloquée sur « pas d’internet » après un changement de réseau.

Windows :
- Blocage des publicités Spotify pour les comptes gratuits (repris d’uSpot).
- La croix range Melodix à côté de l’horloge et la musique continue ; on quitte depuis l’icône.
- Widget de jeu, ouvert et fermé par Ctrl + Alt + M depuis n’importe où.
- Accueil : l’image d’une tuile lance la lecture, le reste l’ouvre ; une liste en pause reprend.
- Les fichiers locaux continuent de s’enchaîner quand la fenêtre est cachée.
- Fichiers `Melodix-1.0.6-Windows-Setup.exe` (installation) ou `Melodix-1.0.6-Windows.exe` (sans installation) ; Google Chrome ou Microsoft Edge est nécessaire.
- Les fichiers ne sont pas signés : Windows peut afficher un avertissement au premier lancement.

## 1.0.5

- 15 nouveaux thèmes : Melodix (Ocean, Forest, Sunset, Violet, Gold, AMOLED), Everforest, Kanagawa, Solarized, Ayu et One Dark.
- « Mon thème » : composez cinq couleurs avec un aperçu, appliqué seulement quand vous le demandez (Apparence → Thèmes).
- Couleur des boutons du lecteur au choix (Apparence → Thèmes).
- Écran de lancement aux couleurs du thème ; un toucher le fait disparaître.

Windows (première publication de cette version, écrite en Rust) :
- Fichiers `Melodix-1.0.5-Windows-Setup.exe` (installation) ou `Melodix-1.0.5-Windows.exe` (sans installation) ; Google Chrome ou Microsoft Edge est nécessaire.
- Mêmes thèmes, « Mon thème » avec aperçu, récap, paramètres Apparence, raccourcis clavier modifiables et écran de lancement.
- Les fichiers ne sont pas signés : Windows peut afficher un avertissement au premier lancement.
- Code source (GPL-3.0) : https://github.com/Souxch06/Melodix/tree/4b898a7f5749468182ec314a87e80b1a7ef440b1/rust

## 1.0.4

- Récap Immersive : nouveau design avec podium des artistes et titre n°1 mis en avant.
- Récap Classique : nouveau design (minutes en grand, artiste n°1 en carte, barres d’écoutes, bouton « Partager mon récap »).
- Nouvelle icône pour l’aléatoire avec recommandations, plus lisible.
- Boutons de répétition du lecteur : les mêmes dessins que dans la notification.
- Sélecteurs (statistiques, extensions, transitions) : les textes longs passent à la ligne au lieu d’être coupés ou de sortir de l’écran.

## 1.0.3

- Interface Immersive : les boutons aléatoire et répétition reprennent ceux du mode Classique.
- Mise à jour dans l’application : plus de blocage sur « Installation… », la confirmation Android peut être rouverte, et les réponses sont notées dans le diagnostic.
- À la désinstallation, Android propose de garder les données de l’application : réglages et connexion reviennent à la réinstallation.
- Lecteur Immersive : l’étoile « aimé » devient un rond plein de la couleur d’accent.

## 1.0.2

- « Exporter un rapport de diagnostic » est disponible en interface Immersive (Paramètres → Données et batterie).
- Menu « ⋮ » complet sur les fichiers locaux (ajouter à une playlist, lire ensuite, file d’attente, retirer).
- « Retirer d’une playlist » dans le menu des titres, depuis n’importe quel écran.
- Ajout aux playlists fiabilisé : nouvel essai automatique, bouton « Réessayer », plus de liste bloquée ni de titre ajouté en double par erreur.
- « Retirer de cette playlist » enlève uniquement la ligne touchée (et non toutes les copies du titre), aussi pour les fichiers venant d’un PC.
- La vérification « déjà dans la playlist » se rafraîchit au bout d’une minute et à la déconnexion.
- Un fichier local ne peut plus être ajouté deux fois à la même playlist.

## 1.0.1

- « Ajouter à la playlist » d'un fichier du téléphone ne reste plus bloqué sur « Chargement des playlists… ».
- Un fichier du téléphone peut être ajouté aux Titres likés ; il apparaît en haut de la liste, sur ce téléphone.
- Le lien « Melodix pour Windows » est retiré tant que cette version ne fonctionne pas.

## 1.0.0

Première version de Melodix.

- Nom, identifiant (`com.melodix.app`) et icône Melodix, avec 20 icônes au choix.
- Interface Immersive dès le premier lancement, sans tutoriel.
- Aléatoire et répétition à côté des boutons précédent / suivant dans le lecteur.
- Barre du bas : Accueil, Bibliothèque, Effets, Paramètres et Recherche.
- Boutons de la notification personnalisables, avec un dessin distinct pour chaque état.
- La pochette reste affichée dans la notification pendant le changement de titre.
- Traduction française complétée et corrigée.
