#!/usr/bin/env python3
"""Rebuilds the Melodix launcher icon set from the logo art (android/branding/melodix-logo-source.webp).

Outputs (paths are the ones prepare_m0.py copies into the APK and verify_m0.py checks):
  res/drawable-nodpi/melodix_launcher_foreground.webp   adaptive foreground, logo inside the 61 % safe zone
  res/mipmap-*/ic_launcher.webp, ic_launcher_round.webp legacy icons (Android 7.x), same artwork, same colours
  melodix-sd129/branding/preview.png                     contact sheet for review (not part of the APK)
Run from the repository root: python3 android/branding/build_icons.py
"""
import math
from PIL import Image, ImageChops, ImageDraw, ImageFilter

SRC = "android/branding/melodix-logo-source.webp"
BG_TOP_LEFT, BG_BOTTOM_RIGHT = (0x24, 0x12, 0x30), (0x0B, 0x08, 0x10)   # same colours as ic_launcher_background.xml
FG_SIZE = 648                                                            # 108 dp at 6x: sharp up to xxxhdpi
LOGO_WIDTH_FRACTION = 0.58                                               # tails stay inside the 61 % circular safe zone


def logo_mask_and_colours():
    src = Image.open(SRC).convert("RGBA")
    alpha = src.split()[3]
    box = alpha.getbbox()
    mask = alpha.crop(box)
    px = src.crop(box)
    w, h = px.size
    def mean(y0, y1):
        r = g = b = n = 0
        for y in range(int(y0), int(y1)):
            for x in range(w):
                pr, pg, pb, pa = px.getpixel((x, y))
                if pa > 200:
                    r += pr; g += pg; b += pb; n += 1
        return (r // n, g // n, b // n)
    return mask, mean(0, h * 0.2), mean(h * 0.8, h)


def smooth_mask(mask, out_w):
    """Supersampled, softened copy of the logo mask at a width of out_w pixels (edges stay crisp, no stair steps)."""
    ss = 4
    w, h = mask.size
    out_h = round(out_w * h / w)
    big = mask.resize((out_w * ss, out_h * ss), Image.BICUBIC).filter(ImageFilter.GaussianBlur(ss * 0.55))
    big = big.point(lambda v: 0 if v < 100 else 255 if v > 156 else int((v - 100) * 255 / 56))
    return big.resize((out_w, out_h), Image.LANCZOS)


def gradient(size, top, bottom):
    g = Image.new("RGB", (1, 256))
    for y in range(256):
        t = y / 255
        g.putpixel((0, y), tuple(round(top[i] + (bottom[i] - top[i]) * t) for i in range(3)))
    return g.resize(size, Image.BILINEAR)


def logo_layer(canvas, width_fraction, mask, top, bottom):
    """RGBA canvas x canvas with the logo centred, filled with the brand gradient."""
    m = smooth_mask(mask, round(canvas * width_fraction))
    layer = Image.new("RGBA", (canvas, canvas), (0, 0, 0, 0))
    fill = gradient(m.size, top, bottom).convert("RGBA")
    fill.putalpha(m)
    layer.alpha_composite(fill, ((canvas - m.size[0]) // 2, (canvas - m.size[1]) // 2))
    return layer


def background(size):
    d = Image.new("RGB", (size, size))
    px = d.load()
    for y in range(size):
        for x in range(size):
            t = (x + y) / (2 * (size - 1))
            px[x, y] = tuple(round(BG_TOP_LEFT[i] + (BG_BOTTOM_RIGHT[i] - BG_TOP_LEFT[i]) * t) for i in range(3))
    return d.convert("RGBA")


def legacy(size, round_shape, mask, top, bottom):
    ss = 4
    big = size * ss
    icon = background(big)
    icon.alpha_composite(logo_layer(big, 0.72 if not round_shape else 0.66, mask, top, bottom))
    m = Image.new("L", (big, big), 0)
    d = ImageDraw.Draw(m)
    if round_shape:
        d.ellipse((0, 0, big - 1, big - 1), fill=255)
    else:
        d.rounded_rectangle((0, 0, big - 1, big - 1), radius=round(big * 0.22), fill=255)
    icon.putalpha(m)
    return icon.resize((size, size), Image.LANCZOS)


def main():
    mask, top, bottom = logo_mask_and_colours()
    fg = logo_layer(FG_SIZE, LOGO_WIDTH_FRACTION, mask, top, bottom)
    fg.save("res/drawable-nodpi/melodix_launcher_foreground.webp", "WEBP", quality=95, method=6)
    sizes = {"mdpi": 48, "hdpi": 72, "xhdpi": 96, "xxhdpi": 144, "xxxhdpi": 192}
    for d, px in sizes.items():
        legacy(px, False, mask, top, bottom).save(f"res/mipmap-{d}/ic_launcher.webp", "WEBP", quality=95, method=6)
        legacy(px, True, mask, top, bottom).save(f"res/mipmap-{d}/ic_launcher_round.webp", "WEBP", quality=95, method=6)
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
    themed = Image.new("RGBA", (cell - 24, cell - 24), (206, 190, 255, 255))      # a Material You tone, as Android 13 tints it
    tm = Image.new("L", (FG_SIZE, FG_SIZE), 0)
    ImageDraw.Draw(tm).ellipse((round(FG_SIZE * 9 / 108),) * 2 + (FG_SIZE - round(FG_SIZE * 9 / 108),) * 2, fill=255)
    tint = Image.new("RGBA", (FG_SIZE, FG_SIZE), (50, 42, 78, 255))
    tint.alpha_composite(Image.merge("RGBA", (Image.new("L", (FG_SIZE,) * 2, 206), Image.new("L", (FG_SIZE,) * 2, 190), Image.new("L", (FG_SIZE,) * 2, 255), fg.split()[3])))
    tint.putalpha(tm)
    t = tint.crop((round(FG_SIZE * 9 / 108),) * 2 + (FG_SIZE - round(FG_SIZE * 9 / 108),) * 2).resize((cell - 24, cell - 24), Image.LANCZOS)
    sheet.paste(t, (3 * cell + 12, 12), t)
    for i, (px, rnd) in enumerate(((192, False), (192, True))):
        ic = legacy(px, rnd, mask, top, bottom).resize((cell - 24, cell - 24), Image.LANCZOS)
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
        ic = legacy(px, False, mask, top, bottom)
        sheet.paste(ic, (x, cell + 12), ic)
        x += px + 12
    sheet.save("melodix-sd129/branding/preview.png")
    print("foreground", FG_SIZE, "logo colours", top, bottom)


if __name__ == "__main__":
    main()
