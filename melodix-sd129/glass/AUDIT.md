# Audit de cascade du bloc Glass (M1b)

Portée : seuls les sélecteurs dont le texte est identique à un sélecteur d'origine SpotiDuck 1.2.9 sont comparés.
Non couvert : conflits entre sélecteurs différents qui touchent le même élément, spécificité, interactions
entre requêtes média. Ces points demandent un rendu comparé, non fait ici.

- Règles d'origine 1.2.9 : 144 (préservées octet pour octet, vérifié par verify_m0.py).
- Règles du bloc : 76 ; sélecteurs identiques à un sélecteur d'origine : 13.
- Déclarations surchargées par type : visuelles 26, disposition 16, interaction/visibilité 2.
- Aucune règle du bloc ne contient `display:none` ni `visibility:hidden` (verify_m0.py).

## Surcharges de disposition ou d'interaction (à relire)

- `[data-testid="tracklist-row"]` : min-height
- `#sf-fs-bg` : display, inset, overflow, pointer-events, position, z-index
- `from` : transform
- `to` : transform
- `#sf-fs-art` : max-height, max-width
- `#sf-fs-bar-rail` : height, overflow
- `#sf-fs-bar-fill` : height
- `#sf-fs-art` : max-height, max-width
- `#sf-fs-art` : max-height, max-width

## Surcharges visuelles seules

4 sélecteurs ne modifient que des propriétés visuelles (couleurs, typographie, fonds, ombres, transitions, animations).
