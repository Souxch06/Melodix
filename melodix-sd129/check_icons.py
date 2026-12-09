#!/usr/bin/env python3
"""The launcher icons must carry the official Melodix artwork (android/branding/melodix-icon-master.png): a GREEN wave in the shape of an M.
A pink variant of the logo was shipped by mistake once; this check refuses it. Reads the repository's icon files (the ones the APK takes).
Usage: check_icons.py  (from the repository root; needs Pillow and numpy)"""
import sys
import numpy as np
from PIL import Image

FILES = ["res/drawable-nodpi/melodix_launcher_foreground.webp"] + [
    f"res/mipmap-{d}/{n}.webp" for d in ("mdpi", "hdpi", "xhdpi", "xxhdpi", "xxxhdpi") for n in ("ic_launcher", "ic_launcher_round")]
bad = []
for f in FILES:
    a = np.asarray(Image.open(f).convert("RGBA")).astype(float)
    logo = a[(a[..., 3] > 200) & (a[..., 1] > 150)]                  # the bright pixels of the logo (the tile behind is dark)
    if len(logo) < 20:
        bad.append(f"{f}: no bright logo pixels"); continue
    r, g, b = logo[:, 0].mean(), logo[:, 1].mean(), logo[:, 2].mean()
    pink = float(((logo[:, 0] > logo[:, 1]) & (logo[:, 2] > logo[:, 1])).mean())
    print(f"{f}: logo mean rgb=({r:.0f},{g:.0f},{b:.0f}) pink pixels={pink:.1%}")
    if not (g > 1.5 * r and g > 1.1 * b) or pink > 0.02:
        bad.append(f"{f}: the logo is not the green Melodix master art")
if bad:
    sys.exit("ICON CHECK FAILED:\n- " + "\n- ".join(bad))
print("icons: all", len(FILES), "files carry the green Melodix art")
