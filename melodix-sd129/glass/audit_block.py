#!/usr/bin/env python3
"""Cascade audit of the Glass block against the SpotiDuck 1.2.9 css_hacks.css.

Usage: audit_block.py ORIGINAL_CSS BLOCK_CSS > AUDIT.md

Scope (stated in the output): only selectors whose text is identical to a selector of the original file.
It does not detect conflicts between different selectors that match the same element, nor specificity or
media-query interactions. Those need a rendered comparison, which this script does not do.
"""
import re
import sys

# Declarations that change where an element is or how large it is.
LAYOUT = re.compile(r"^(flex|grid|align|justify|order|gap|column|width|height|min-|max-|margin|padding|top|right|"
                    r"bottom|left|inset|position|float|overflow|transform|translate|z-index|box-sizing|aspect-ratio)")
# Declarations that decide whether an element is shown or receives input.
INTERACTION = re.compile(r"^(display|visibility|pointer-events)$")


def decls(body):
    return [p.split(":", 1)[0].strip().lower() for p in body.split(";") if ":" in p]


def rules(text):
    text = re.sub(r"/\*.*?\*/", lambda m: " " * len(m[0]), text, flags=re.S)
    out = []
    for sel, body in re.findall(r"([^{}]+)\{([^{}]*)\}", text):
        sel = " ".join(sel.split())
        if sel and not sel.startswith("@"):
            out.append((sel, decls(body)))
    return out


def kind(prop):
    if INTERACTION.match(prop):
        return "interaction"
    if LAYOUT.match(prop):
        return "layout"
    return "visual"


def main():
    orig = rules(open(sys.argv[1], encoding="utf8").read())
    block = rules(open(sys.argv[2], encoding="utf8").read())
    orig_sel = {s for s, _ in orig}
    overrides = [(s, d) for s, d in block if s in orig_sel]
    counts = {"visual": 0, "layout": 0, "interaction": 0}
    flagged = []
    for s, props in overrides:
        kinds = {p: kind(p) for p in props}
        for k in kinds.values():
            counts[k] += 1
        bad = sorted(p for p, k in kinds.items() if k != "visual")
        if bad:
            flagged.append((s, bad))
    print("# Audit de cascade du bloc Glass (M1b)\n")
    print("Portée : seuls les sélecteurs dont le texte est identique à un sélecteur d'origine SpotiDuck 1.2.9 sont comparés.")
    print("Non couvert : conflits entre sélecteurs différents qui touchent le même élément, spécificité, interactions")
    print("entre requêtes média. Ces points demandent un rendu comparé, non fait ici.\n")
    print(f"- Règles d'origine 1.2.9 : {len(orig)} (préservées octet pour octet, vérifié par verify_m0.py).")
    print(f"- Règles du bloc : {len(block)} ; sélecteurs identiques à un sélecteur d'origine : {len(overrides)}.")
    print(f"- Déclarations surchargées par type : visuelles {counts['visual']}, disposition {counts['layout']}, "
          f"interaction/visibilité {counts['interaction']}.")
    print("- Aucune règle du bloc ne contient `display:none` ni `visibility:hidden` (verify_m0.py).\n")
    print("## Surcharges de disposition ou d'interaction (à relire)\n")
    if not flagged:
        print("Aucune.\n")
    for s, bad in flagged:
        print(f"- `{s[:150]}` : {', '.join(bad)}")
    print("\n## Surcharges visuelles seules\n")
    visual_only = [s for s, d in overrides if all(kind(p) == "visual" for p in d)]
    print(f"{len(visual_only)} sélecteurs ne modifient que des propriétés visuelles (couleurs, typographie, fonds, ombres, transitions, animations).")


main()
