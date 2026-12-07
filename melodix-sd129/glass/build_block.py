#!/usr/bin/env python3
"""Rebuild glass_block.css from the Glass theme and the SpotiDuck 1.2.9 corpus (reproducible).

Usage: build_block.py GLASS_CSS PRISTINE_DECODE [OUT_DIR]

Parts, in cascade order:
  1. tokens      : the theme's :root, copied unchanged, plus one token the blocks use.
  2. sections 1-9: only the Glass rules that (a) target identifiers SpotiDuck 1.2.9 produces (#id, .class,
                   data-testid), and (b) change looks only: no layout, no display/visibility/pointer-events,
                   no opacity 0. Dropped rules are listed in SECTIONS_1_9_REPORT.md.
  3. section 10  : the theme's SECTION 10 (MELODIX GLASS THEME), unchanged.
  4. section 11  : shell dock and mini-player (glass/section11.css, hand-written).
  5. section 12  : Home components (glass/section12.css, hand-written).
  6. section 13  : full-screen player finish (glass/section13.css, hand-written, looks only).
  7. section 14  : grey Glass palette of Melodix Preview 1022526 (glass/section14.css, last in the cascade).
"""
import re, sys
from pathlib import Path

LAYOUT = re.compile(r"^(flex|grid|align|justify|order|gap|column|width|height|min-|max-|margin|padding|top|right|"
                    r"bottom|left|inset|position|float|overflow|transform|translate|z-index|box-sizing|aspect-ratio|"
                    r"display|visibility|pointer-events|content|clip|mask|filter|backdrop-filter|row-|column-|touch-action)")
TOKEN_EXTRA = "    --mel-accent-wash-25: rgba(167, 139, 250, 0.25);"


def strip_comments(t):
    return re.sub(r"/\*.*?\*/", lambda m: " " * len(m[0]), t, flags=re.S)


def split_top(s, sep):
    out, depth, cur = [], 0, ""
    for ch in s:
        if ch == "(":
            depth += 1
        elif ch == ")":
            depth -= 1
        if ch == sep and depth == 0:
            out.append(cur)
            cur = ""
        else:
            cur += ch
    out.append(cur)
    return out


def parse(text):
    """Return nodes: ('rule', selector, body) or ('at', header, children). Brace-matched, one level of nesting."""
    nodes, i, n = [], 0, len(text)
    while i < n:
        j = text.find("{", i)
        if j < 0:
            break
        head = text[i:j].strip()
        depth, k = 1, j + 1
        while depth and k < n:
            depth += {"{": 1, "}": -1}.get(text[k], 0)
            k += 1
        body = text[j + 1:k - 1]
        if head.startswith("@media"):
            nodes.append(("at", head, parse(body)))
        elif head.startswith("@keyframes"):
            nodes.append(("keyframes", head, body))
        elif head:
            nodes.append(("rule", " ".join(head.split()), body))
        i = k
    return nodes


def corpus_text(pristine):
    parts = []
    for p in list((pristine / "smali").rglob("*.smali")) + list((pristine / "assets").rglob("*.js")) \
            + list((pristine / "assets").rglob("*.css")):
        parts.append(p.read_text(encoding="utf8", errors="ignore"))
    return "\n".join(parts)


def selector_ok(sel, corpus):
    ids = re.findall(r"#([A-Za-z][\w-]*)", sel)
    cls = re.findall(r"\.([A-Za-z][\w-]*)", sel)
    tid = re.findall(r"data-testid[*^$]?=\"?([\w-]+)", sel)
    return all(x in corpus for x in ids + cls + tid) and bool(ids or cls or tid)


def keep_decls(body):
    kept = []
    for d in split_top(body, ";"):
        if ":" not in d:
            continue
        prop, val = d.split(":", 1)
        prop = prop.strip().lower()
        if LAYOUT.match(prop):
            continue
        if prop == "opacity" and re.match(r"^\s*0(\.0+)?\s*(!important)?\s*$", val):
            continue
        kept.append(d.strip() + ";")
    return kept


def filter_nodes(nodes, corpus, dropped, kept_anims):
    out = []
    for node in nodes:
        if node[0] == "rule":
            sels = [s.strip() for s in split_top(node[1], ",") if s.strip()]
            good = [s for s in sels if selector_ok(s, corpus)]
            decls = keep_decls(node[2])
            if good and decls:
                out.append(("rule", ", ".join(good), decls))
                for d in decls:
                    m = re.search(r"animation(?:-name)?\s*:\s*([\w-]+)", d)
                    if m:
                        kept_anims.add(m.group(1))
            else:
                dropped.append(node[1][:120])
        elif node[0] == "at":
            inner = filter_nodes(node[2], corpus, dropped, kept_anims)
            if inner:
                out.append(("at", node[1], inner))
    return out


def render(nodes, indent=""):
    lines = []
    for node in nodes:
        if node[0] == "rule":
            lines.append(f"{indent}{node[1]} {{")
            lines += [f"{indent}    {d}" for d in node[2]]
            lines.append(f"{indent}}}")
        elif node[0] == "at":
            lines.append(f"{node[1]} {{")
            lines.append(render(node[2], indent + "    "))
            lines.append("}")
        elif node[0] == "keyframes":
            lines.append(f"{node[1]} {{{node[2]}}}")
    return "\n".join(l for l in lines if l != "")


def main():
    glass, pristine = Path(sys.argv[1]), Path(sys.argv[2])
    out = Path(sys.argv[3]) if len(sys.argv) > 3 else Path(__file__).parent
    full = glass.read_text(encoding="utf8")
    clean = strip_comments(full)
    root = re.search(r"^:root \{\n.*?^\}", clean, re.S | re.M).group(0)
    tokens = ("/* MELODIX GLASS TOKENS: copied unchanged from the theme's :root, plus one token the blocks use that\n"
              "   the theme never defined. Custom properties only. */\n"
              + root[:-1].rstrip() + "\n" + TOKEN_EXTRA + "\n}\n\n")
    sec10 = full.index("SECTION 10: MELODIX GLASS THEME")
    s10 = full[full.rfind("/* ===", 0, sec10):]
    # Landscape short-phone layout of the player: removed on purpose (see the M1b commit); keep the artwork cap.
    dropped_rule = ("    #sf-fs-player {\n        display: flex !important;\n        flex-direction: column !important;\n"
                    "        align-items: center !important;\n        justify-content: flex-start !important;\n    }\n\n")
    assert s10.count(dropped_rule) == 1, "landscape player rule not found exactly once"
    s10 = s10.replace(dropped_rule, "")
    orig_comment = ("/* A short phone in landscape (a 360x640 handset rotated) has ~300px of height:\n"
                    "   the full-screen player's two-column grid would clip the metadata. It falls\n"
                    "   back to the stacked phone layout, artwork capped, nothing cut off. */")
    assert s10.count(orig_comment) == 1
    s10 = s10.replace(orig_comment, "/* Short landscape phone: cap the artwork size only. The player layout (display,\n"
                    "   flex direction, alignment) stays as SpotiDuck 1.2.9 defines it. */")
    sec1 = full.index("SECTION 1: GLOBAL LAYOUT")
    s1_9_src = full[full.rfind("/* ===", 0, sec1):full.rfind("/* ===", 0, sec10)]
    corpus = corpus_text(pristine)
    dropped, anims = [], set()
    nodes = filter_nodes(parse(strip_comments(s1_9_src)), corpus, dropped, anims)
    # keyframes used by kept animations
    kf = []
    for m in re.finditer(r"@keyframes\s+([\w-]+)\s*\{", clean):
        name = m.group(1)
        if name in anims:
            depth, k = 1, m.end()
            while depth and k < len(clean):
                depth += {"{": 1, "}": -1}.get(clean[k], 0)
                k += 1
            kf.append(f"@keyframes {name} {{{clean[m.end():k - 1]}}}")
    s1_9 = ("/* SECTIONS 1-9 (Glass theme), filtered: visual-only rules whose selectors SpotiDuck 1.2.9 produces. */\n"
            + render(nodes) + ("\n" + "\n".join(kf) if kf else "") + "\n\n")
    s11 = (Path(__file__).parent / "section11.css").read_text(encoding="utf8")
    s12 = (Path(__file__).parent / "section12.css").read_text(encoding="utf8")
    s13 = (Path(__file__).parent / "section13.css").read_text(encoding="utf8")
    s14 = (Path(__file__).parent / "section14.css").read_text(encoding="utf8")
    block = (tokens + s1_9 + s10.rstrip() + "\n\n" + s11.rstrip() + "\n\n" + s12.rstrip() + "\n\n" + s13.rstrip()
             + "\n\n" + s14.rstrip() + "\n")
    (out / "glass_block.css").write_text(block, encoding="utf8")
    rep = ["# Sections 1-9 : filtrage (généré par build_block.py)", "",
           f"- Règles retenues : {sum(1 for _ in nodes)} niveaux, keyframes retenus : {len(kf)}.",
           f"- Règles écartées : {len(dropped)} (sélecteur absent de SpotiDuck 1.2.9, ou seulement disposition/interaction).", ""]
    rep += [f"- `{d}`" for d in dropped]
    (out / "SECTIONS_1_9_REPORT.md").write_text("\n".join(rep) + "\n", encoding="utf8")
    print(f"block {len(block.splitlines())} lines; sections 1-9 dropped {len(dropped)} rules; keyframes {len(kf)}")


if __name__ == "__main__":
    main()
