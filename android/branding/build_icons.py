"""Rebuilds the Melodix launcher icon set from the official master icon (android/branding/melodix-icon-master.png, the image the README
names as the Melodix icon: a green wave in the shape of an M with a note).

Outputs (paths are the ones prepare_m0.py copies into the APK and verify_m0.py checks):
  res/drawable-nodpi/melodix_launcher_foreground.webp   adaptive foreground, logo inside the 61 % safe zone
  res/mipmap-*/ic_launcher.webp, ic_launcher_round.webp legacy icons (Android 7.x), same artwork, same colours
  melodix-sd129/branding/preview.png                     contact sheet for review (not part of the APK)
The logo is cut out of the master by its green (the dark tile behind it is replaced by the background gradient, which the APK
defines in ic_launcher_background.xml with the same two colours).
Run from the repository root: python3 android/branding/build_icons.py
"""
import numpy as np
from PIL import Image, ImageDraw

SRC = "android/branding/melodix-icon-master.png"
BG_TOP_LEFT, BG_BOTTOM_RIGHT = (0x1C, 0x33, 0x29), (0x0E, 0x16, 0x13)   # same colours as ic_launcher_background.xml
FG_SIZE = 648                                                            # 108 dp at 6x: sharp up to xxxhdpi
LOGO_WIDTH_FRACTION = 0.58                                               # tails stay inside the 61 % circular safe zone


def logo_art():
    """The logo of the master as an RGBA image cropped to its bounds: its own green, transparent around it."""
    a = np.asarray(Image.open(SRC).convert("RGB")).astype(float)
    r, g, b = a[..., 0], a[..., 1], a[..., 2]
    v = g - 0.5 * (r + b)                                   # greenness: ~15 on the dark tile, ~125 on the logo
    alpha = np.clip((v - 52.0) / (118.0 - 52.0), 0, 1)
    alpha = alpha * alpha * (3 - 2 * alpha)                 # smoothstep: crisp edge, no halo from the master's glow
    scale = 232.0 / np.maximum(g, 1.0)                      # edge pixels are blended with the tile: bring them back to the logo's green
    rgb = np.clip(a * scale[..., None], 0, 255)
    out = np.dstack([rgb, alpha * 255.0]).astype(np.uint8)
    img = Image.fromarray(out, "RGBA")
    return img.crop(img.split()[3].point(lambda x: 255 if x > 40 else 0).getbbox())


def logo_layer(canvas, width_fraction, art):
    """RGBA canvas x canvas with the logo centred, at width_fraction of the canvas width."""
    w = round(canvas * width_fraction)
    h = round(w * art.size[1] / art.size[0])
    pic = art.resize((w, h), Image.LANCZOS)
    layer = Image.new("RGBA", (canvas, canvas), (0, 0, 0, 0))
    layer.alpha_composite(pic, ((canvas - w) // 2, (canvas - h) // 2))
    return layer


def background(size):
    d = Image.new("RGB", (size, size))
    px = d.load()
    for y in range(size):
        for x in range(size):
            t = (x + y) / (2 * (size - 1))
            px[x, y] = tuple(round(BG_TOP_LEFT[i] + (BG_BOTTOM_RIGHT[i] - BG_TOP_LEFT[i]) * t) for i in range(3))
    return d.convert("RGBA")


def legacy(size, round_shape, art):
    ss = 4
    big = size * ss
    icon = background(big)
    icon.alpha_composite(logo_layer(big, 0.72 if not round_shape else 0.66, art))
    m = Image.new("L", (big, big), 0)
    d = ImageDraw.Draw(m)
    if round_shape:
        d.ellipse((0, 0, big - 1, big - 1), fill=255)
    else:
        d.rounded_rectangle((0, 0, big - 1, big - 1), radius=round(big * 0.22), fill=255)
    icon.putalpha(m)
    return icon.resize((size, size), Image.LANCZOS)


def main():
    art = logo_art()
    fg = logo_layer(FG_SIZE, LOGO_WIDTH_FRACTION, art)
    fg.save("res/drawable-nodpi/melodix_launcher_foreground.webp", "WEBP", quality=95, method=6)
    sizes = {"mdpi": 48, "hdpi": 72, "xhdpi": 96, "xxhdpi": 144, "xxxhdpi": 192}
    for d, px in sizes.items():
        legacy(px, False, art).save(f"res/mipmap-{d}/ic_launcher.webp", "WEBP", quality=95, method=6)
        legacy(px, True, art).save(f"res/mipmap-{d}/ic_launcher_round.webp", "WEBP", quality=95, method=6)
    # contact sheet: adaptive icon under three launcher masks, themed (monochrome) rendering, legacy icons
    cell = 216
    sheet = Image.new("RGB", (cell * 6, cell * 2), (38, 38, 42))
    def masked(shape):
        base = background(FG_SIZE)
        base.alpha_composite(fg)
        m = Image.new("L", (FG_SIZE, FG_SIZE), 0)
        dd = ImageDraw.Draw(m)
        inset = round(FG_SIZE * 9 / 108)                      # the visible window of an adaptive icon is 72/108
        box = (inset, inset, FG_SIZE - inset, FG_SIZE - inset)
        if shape == "circle": dd.ellipse(box, fill=255)
        elif shape == "squircle": dd.rounded_rectangle(box, radius=round(FG_SIZE * 0.17), fill=255)
        else: dd.rounded_rectangle(box, radius=round(FG_SIZE * 0.07), fill=255)
        base.putalpha(m)
        return base.crop((inset, inset, FG_SIZE - inset, FG_SIZE - inset)).resize((cell - 24, cell - 24), Image.LANCZOS)
    for i, shape in enumerate(("circle", "squircle", "square")):
        icon = masked(shape)
        sheet.paste(icon, (i * cell + 12, 12), icon)
    themed = Image.new("RGBA", (cell - 24, cell - 24), (190, 255, 215, 255))      # a Material You tone, as Android 13 tints it
    tm = Image.new("L", (FG_SIZE, FG_SIZE), 0)
    ImageDraw.Draw(tm).ellipse((round(FG_SIZE * 9 / 108),) * 2 + (FG_SIZE - round(FG_SIZE * 9 / 108),) * 2, fill=255)
    tint = Image.new("RGBA", (FG_SIZE, FG_SIZE), (30, 62, 48, 255))
    tint.alpha_composite(Image.merge("RGBA", (Image.new("L", (FG_SIZE,) * 2, 190), Image.new("L", (FG_SIZE,) * 2, 255), Image.new("L", (FG_SIZE,) * 2, 215), fg.split()[3])))
    tint.putalpha(tm)
    t = tint.crop((round(FG_SIZE * 9 / 108),) * 2 + (FG_SIZE - round(FG_SIZE * 9 / 108),) * 2).resize((cell - 24, cell - 24), Image.LANCZOS)
    sheet.paste(t, (3 * cell + 12, 12), t)
    for i, (px, rnd) in enumerate(((192, False), (192, True))):
        ic = legacy(px, rnd, art).resize((cell - 24, cell - 24), Image.LANCZOS)
        sheet.paste(ic, ((4 + i) * cell + 12, 12), ic)
    # second row: the foreground alone on a checkerboard (safe zone marked), sizes of the legacy icons
    chk = Image.new("RGB", (cell * 2, cell), (60, 60, 64))
    shown = fg.resize((cell, cell), Image.LANCZOS)
    chk.paste(shown, (0, 0), shown)
    dr = ImageDraw.Draw(chk)
    c = cell / 2
    r = cell * 66 / 108 / 2
    dr.ellipse((c - r, c - r, c + r, c + r), outline=(0, 220, 120), width=2)           # the 66 dp safe circle
    sheet.paste(chk, (0, cell))
    x = cell * 2 + 12
    for px in (48, 72, 96, 144):
        ic = legacy(px, False, art)
        sheet.paste(ic, (x, cell + 12), ic)
        x += px + 12
    sheet.save("melodix-sd129/branding/preview.png")
    print("foreground", FG_SIZE, "logo", art.size)


if __name__ == "__main__":
    main()
