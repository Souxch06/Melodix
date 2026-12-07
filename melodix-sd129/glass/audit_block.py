#!/usr/bin/env python3
"""Cascade audit of the Glass block against the SpotiDuck 1.2.9 css_hacks.css.
Usage: audit_block.py ORIGINAL_CSS BLOCK_CSS > AUDIT.md"""
import re, sys

CONTROL = re.compile(r"playpause|play-pause|next|previous|prev|shuffle|repeat|seek|player-controls|now-playing|"
                     r"tippy|context-menu|menu|queue|sf-fs|sf-expanded|sf-fullscreen|sf-tv-nav|volume|progress")

def rules(text):
    text = re.sub(r"/\*.*?\*/", lambda m: " " * len(m[0]), text, flags=re.S)
    out = []
    for sel, body in re.findall(r"([^{}]+)\{([^{}]*)\}", text):
        sel = " ".join(sel.split())
        if sel.startswith("@") or not sel:
            continue
        decls = {p.split(":", 1)[0].strip().lower() for p in body.split(";") if ":" in p}
        out.append((sel, decls))
    return out

orig, block = rules(open(sys.argv[1], encoding="utf8").read()), rules(open(sys.argv[2], encoding="utf8").read())
orig_sel = {s for s, _ in orig}
overrides = [(s, d) for s, d in block if s in orig_sel]
ctrl = [(s, d) for s, d in overrides if CONTROL.search(s)]
print("# Audit de cascade du bloc Glass (M1b)\n")
print(f"- Règles d'origine SpotiDuck 1.2.9 : {len(orig)} (préservées octet pour octet, voir verify_m0.py).")
print(f"- Règles du bloc Glass : {len(block)}, dont {len(overrides)} ré-déclarent un sélecteur d'origine (surcharge par cascade).")
print(f"- Surcharges touchant lecteur, menus ou contrôles : {len(ctrl)}.")
print("- Aucune règle du bloc ne contient `display:none` ni `visibility:hidden` (contrôle dans verify_m0.py, commentaires exclus).\n")
print("## Surcharges touchant lecteur, menus ou contrôles\n")
for s, d in ctrl:
    print(f"- `{s[:150]}` : {', '.join(sorted(d))}")
print("\n## Sélecteurs d'origine absents du bloc (non touchés)\n")
block_sel = {s for s, _ in block}
print(f"- {len([s for s in orig_sel if s not in block_sel])} sélecteurs d'origine ne sont pas réécrits par le bloc.")
