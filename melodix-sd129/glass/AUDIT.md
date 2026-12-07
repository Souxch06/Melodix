# Audit de cascade du bloc Glass (M1b)

- Règles d'origine SpotiDuck 1.2.9 : 144 (préservées octet pour octet, voir verify_m0.py).
- Règles du bloc Glass : 77, dont 14 ré-déclarent un sélecteur d'origine (surcharge par cascade).
- Surcharges touchant lecteur, menus ou contrôles : 10.
- Aucune règle du bloc ne contient `display:none` ni `visibility:hidden` (contrôle dans verify_m0.py, commentaires exclus).

## Surcharges touchant lecteur, menus ou contrôles

- `#sf-fs-bg` : background, display, inset, overflow, pointer-events, position, z-index
- `#sf-fs-player` : animation, font-family
- `#sf-fs-art` : border-radius, box-shadow, max-height, max-width, transition
- `#sf-fs-title` : color, font-size, font-weight, letter-spacing
- `#sf-fs-artist` : color, font-size
- `#sf-fs-bar-rail` : background, border-radius, height, overflow
- `#sf-fs-bar-fill` : background-image, border-radius, box-shadow, height
- `#sf-fs-art` : border-radius, max-height, max-width
- `#sf-fs-player` : align-items, display, flex-direction, justify-content
- `#sf-fs-art` : max-height, max-width

## Sélecteurs d'origine absents du bloc (non touchés)

- 96 sélecteurs d'origine ne sont pas réécrits par le bloc.
