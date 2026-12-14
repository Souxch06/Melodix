#!/usr/bin/env python3
"""Contact sheet of the player glyphs, replicating ToolIcon/NextIcon/PlayIcon drawing from the constants in IconGeom.
usage: render_icons.py <MelodixNativeUi.java> <out.png> [zoom]   (zoom 3 = 3x density, 12 = 4x zoom of that)
This is a render of the geometry (PIL, 8x supersampling), not a screenshot of the app."""
import re, sys, math
from PIL import Image, ImageDraw, ImageFont

SS = 8
def load(path):
    src = open(path, encoding='utf-8').read()
    blk = src[src.index('static final class IconGeom'):src.index('static final class MiniGlyph')]
    C = {'ICON_STROKE': 0.085, 'CELL_DP': 48, 'SIDE_GLYPH_DP': 24}
    for m in re.finditer(r'float\[\] ([A-Z_0-9]+) = \{([^}]*)\};', blk):
        C[m.group(1)] = [float(x.replace('f', '')) for x in m.group(2).split(',')]
    for _ in range(4):  # names that refer to earlier names
        for m in re.finditer(r'\b([A-Z][A-Z_0-9]+) = ([^,;{]+)[,;]', blk):
            e = re.sub(r'(?<=[0-9.])f\b', '', m.group(2).strip())
            try: C[m.group(1)] = float(eval(e, {}, C))
            except Exception: pass
    return C

class Cv:
    def __init__(s, dp, ppd):
        s.k = ppd; s.n = int(dp * ppd); s.im = Image.new('L', (s.n, s.n), 0); s.d = ImageDraw.Draw(s.im)
    def P(s, p): return (s.n / 2 + p[0] * s.k, s.n / 2 + p[1] * s.k)
    def stroke(s, pts, w, closed=False):
        if closed: pts = pts + [pts[0]]
        r = w * s.k / 2
        for a, b in zip(pts, pts[1:]): s.d.line([s.P(a), s.P(b)], fill=255, width=max(1, round(w * s.k)))
        for a in pts:
            x, y = s.P(a); s.d.ellipse([x - r, y - r, x + r, y + r], fill=255)
    def fill(s, pts): s.d.polygon([s.P(p) for p in pts], fill=255)
    def disc(s, c, r): x, y = s.P(c); s.d.ellipse([x - r * s.k, y - r * s.k, x + r * s.k, y + r * s.k], fill=255)

def cubic(a, b, c, d, n=60):
    o = []
    for i in range(n + 1):
        t = i / n; u = 1 - t
        o.append((u**3*a[0]+3*u*u*t*b[0]+3*u*t*t*c[0]+t**3*d[0], u**3*a[1]+3*u*u*t*b[1]+3*u*t*t*c[1]+t**3*d[1]))
    return o
def arc(cx, cy, r, a0, sw, n=60):  # Android angles: degrees clockwise from +x in y-down space
    return [(cx + r*math.cos(math.radians(a0 + sw*i/n)), cy + r*math.sin(math.radians(a0 + sw*i/n))) for i in range(n + 1)]
def rounded(poly, r, n=12):  # CornerPathEffect on a closed polygon
    out = []; m = len(poly)
    for i in range(m):
        p0, p1, p2 = poly[i-1], poly[i], poly[(i+1) % m]
        def toward(a, b):
            L = math.hypot(b[0]-a[0], b[1]-a[1]); t = min(r, L/2)/L
            return (a[0]+(b[0]-a[0])*t, a[1]+(b[1]-a[1])*t)
        a, b = toward(p1, p0), toward(p1, p2)
        for j in range(n + 1):
            t = j/n; out.append(((1-t)**2*a[0]+2*(1-t)*t*p1[0]+t*t*b[0], (1-t)**2*a[1]+2*(1-t)*t*p1[1]+t*t*b[1]))
    return out
def rrect(c, x0, y0, x1, y1, r):
    pts = []
    for (cx, cy, a) in ((x1-r, y0+r, 270), (x1-r, y1-r, 0), (x0+r, y1-r, 90), (x0+r, y0+r, 180)): pts += arc(cx, cy, r, a, 90, 10)
    c.fill(pts)

def heart(c, C, s, filled):
    sw = s * C['ICON_STROKE'] * 2
    if 'HEART_TIP' in C: 
        tipy, ex, ey, c1x, c1y, c2x, c2y, lx, lr, ly, shift = [C[k] for k in ('HEART_TIP', 'HEART_EX', 'HEART_EY', 'HEART_C1X', 'HEART_C1Y', 'HEART_C2X', 'HEART_C2Y', 'HEART_LX', 'HEART_LR', 'HEART_LY', 'HEART_SHIFT')]
        out = []
        for sg in (-1, 1):  # left then right: tip -> side tangent point -> lobe arc -> cusp
            side = cubic((0, tipy), (sg*c1x, c1y), (sg*c2x, c2y), (sg*ex, ey))
            ang = math.degrees(math.acos(lx / lr))
            lob = arc(sg*lx, ly, lr, 180 if sg < 0 else 0, (180 - ang) * (1 if sg < 0 else -1))
            out.append((side, lob))
        L = out[0][0] + out[0][1]; R = out[1][0][::-1] + out[1][1][::-1]
        poly = L + R[::-1]
        poly = out[0][0] + out[0][1] + out[1][1][::-1] + out[1][0][::-1]
        poly = [(x * s, (y - shift) * s) for x, y in poly]
    else:  # legacy two cubics
        sh = 0.09
        a = cubic((0, .72), (-1.25, -.1), (-.7, -.95), (0, -.32)); b = cubic((0, -.32), (.7, -.95), (1.25, -.1), (0, .72))
        poly = [(x * s, (y - sh) * s) for x, y in a + b]
    if filled: c.fill(poly)
    c.stroke(poly, sw, True)

def _chev(tx, ty, dx, C): return [(tx + dx, ty - C['CH_DY']), (tx, ty), (tx + dx, ty + C['CH_DY'])]
def shuffle_strokes(C):  # port of IconGeom.shuffleStrokes (dp, y down)
    X, ROW, ST, CL = C['SH_X'], C['SH_ROW'], C['SH_START'], C['SH_CLEAR']
    cur = [(((1-t)**3)*-8.5 + 3*(1-t)**2*t*-6.2 + 3*(1-t)*t*t*1.2 + t**3*3.5, ((1-t)**3 + 3*(1-t)**2*t)*ST + (3*(1-t)*t*t + t**3)*-ROW) for t in [i/80 for i in range(81)]]
    b = [(-X, ST)] + cur + [(X, -ROW)]; a = [(-X, -ST)] + [(x, -y) for x, y in cur] + [(X, ROW)]
    def dist(q):
        best = 1e9
        for p0, p1 in zip(b, b[1:]):
            vx, vy = p1[0]-p0[0], p1[1]-p0[1]; t = max(0, min(1, ((q[0]-p0[0])*vx + (q[1]-p0[1])*vy) / (vx*vx + vy*vy)))
            best = min(best, math.hypot(q[0]-p0[0]-t*vx, q[1]-p0[1]-t*vy))
        return best
    a1, a2, st = [], [], 0
    for q in a:
        d = dist(q)
        if st == 0 and d < CL: st = 1
        elif st == 1 and d >= CL: st = 2
        if st == 0: a1.append(q)
        elif st == 2: a2.append(q)
    return [b, a1, a2, _chev(X, -ROW, -C['CH_DX'], C), _chev(X, ROW, -C['CH_DX'], C)]
def repeat_strokes(C, one):  # port of IconGeom.repeatStrokes
    X, T, B, R, G, TIP, TAIL = [C[k] for k in ('REP_X', 'REP_T', 'REP_B', 'REP_R', 'REP_GAPX', 'REP_TIP', 'REP_TAIL')]
    s2 = [(TAIL, B), (-X + R, B)] + arc(-X + R, B - R, R, 90, 90, 12) + [(-X, T + R)] + arc(-X + R, T + R, R, 180, 90, 12) + [(-G, T)]
    s1 = [(G, T), (X - R, T)] + arc(X - R, T + R, R, 270, 90, 12) + [(X, B - R)] + arc(X - R, B - R, R, 0, 90, 12) + [(TIP, B)]
    ch = _chev(TIP, B, C['CH_DX'] + 1, C)
    if not one: return [s2 + s1, ch]
    ox, top, bot = C['ONE_X'], C['ONE_TOP'], C['ONE_BOT']
    return [s1, s2, ch, [(ox, top), (ox, bot)], [(ox, top), (ox - 3.4, top + 2)]]
def draw_strokes(c, strokes, s):  # dp coords at 24 dp ink -> cv units
    for st in strokes: c.stroke([(x * s / 24, y * s / 24) for x, y in st], 2.0)

def skip(c, C):
    S = 24.0 * 32 / 24 if False else C['SKIP_BOX_DP'] * 0 + 32.0 * 1  # SKIP_GLYPH_DP 32 in the 48 dp cell
    w, h = S * C['SKIP_W'], S * C['SKIP_H']; x, y = -w / 2, -h / 2
    tri = [(x, y), (x + S * C['SKIP_TRI_W'], y + h / 2), (x, y + h)]
    c.fill(rounded(tri, S * C['SKIP_CORNER']))
    bx = x + S * (C['SKIP_TRI_W'] + C['SKIP_GAP']); bw = S * C['SKIP_BAR']; rrect(c, bx, y, bx + bw, y + h, bw / 2)
def play(c, C, s, playing):
    if playing:
        bw, bh, g = s * C['PAUSE_BAR'], s * C['PAUSE_H'], s * C['PAUSE_GAP']
        rrect(c, -g/2 - bw, -bh/2, -g/2, bh/2, bw/2); rrect(c, g/2, -bh/2, g/2 + bw, bh/2, bw/2)
    else:
        x0 = -s * C['PLAY_W'] / 2 + s * C['PLAY_SHIFT']; hh = s * C['PLAY_H'] / 2
        c.fill(rounded([(x0, -hh), (x0 + s * C['PLAY_W'], 0), (x0, hh)], s * C['PLAY_CORNER']))

def share(c, C, s):
    u = s / 12; sw = s * C['ICON_STROKE'] * 2
    c.stroke([(-8.4*u, 0), (8.4*u, -8*u)], sw); c.stroke([(-8.4*u, 0), (8.4*u, 8*u)], sw)
    for p in ((-8.4*u, 0), (8.4*u, -8*u), (8.4*u, 8*u)): c.disc(p, 2.6*u + sw/2 - sw/2)
def queue(c, C, s):
    u = s / 12; sw = s * C['ICON_STROKE'] * 2
    for y, x1 in ((-8, 9), (-1, 9), (6, 0)): c.stroke([(-9*u, y*u), (x1*u, y*u)], sw)
    t = [(3.5*u, 3*u), (10*u, 6*u), (3.5*u, 9*u)]; c.fill(t); c.stroke(t, sw, True)
def close(c, C, s):
    sw = s * C['ICON_STROKE'] * 2; k = .45 * s
    c.stroke([(-k, -k), (k, k)], sw); c.stroke([(-k, k), (k, -k)], sw)
def dots(c, C, s):
    for i in (-1, 0, 1): c.disc((i * s * .36, 0), s * .085)
def gear(c, C, s):
    u = s / 12; sw = s * C['ICON_STROKE'] * 2
    pts = []
    for i in range(int(C['GEAR_TEETH'])):
        for da, rad in ((-13, C['GEAR_ROOT']), (-9, C['GEAR_OUT']), (9, C['GEAR_OUT']), (13, C['GEAR_ROOT'])):
            a = math.radians(-90 + i * 360 / C['GEAR_TEETH'] + da); pts.append((math.cos(a)*rad*u, math.sin(a)*rad*u))
    c.stroke(pts, sw, True); c.stroke(arc(0, 0, C['GEAR_HOLE']*u, 0, 360), sw, True)

def glyph(name, C, ppd):
    c = Cv(48, ppd); s = 24.0
    if name == 'heart': heart(c, C, s * .5 * 1.15, False)
    elif name == 'heart_on': heart(c, C, s * .5 * 1.15, True)
    elif name == 'play': play(c, C, 32.0, False)
    elif name == 'pause': play(c, C, 32.0, True)
    elif name == 'prev': skip(c, C); c.im = c.im.rotate(180); 
    elif name == 'next': skip(c, C)
    elif name in ('shuffle', 'shuffle_on'): draw_strokes(c, shuffle_strokes(C), 24.0)
    elif name in ('repeat', 'repeat_on', 'repeat_one'): draw_strokes(c, repeat_strokes(C, name == 'repeat_one'), 24.0)
    elif name == 'share': share(c, C, 12.0)
    elif name == 'queue': queue(c, C, 12.0)
    elif name == 'close': close(c, C, 24.0 * .6)
    elif name == 'dots': dots(c, C, 24.0)
    elif name == 'gear': gear(c, C, 24.0 * .6)
    if name in ('shuffle_on', 'repeat_on', 'repeat_one'): c.disc((0, 48 * C['DOT_CY_CELL']), 48 * C['DOT_R_CELL'])
    return c.im

NAMES = ['heart', 'heart_on', 'shuffle', 'shuffle_on', 'prev', 'play', 'pause', 'next', 'repeat', 'repeat_on', 'repeat_one', 'share', 'queue', 'close', 'dots', 'gear']
def main():
    C = load(sys.argv[1]); out = sys.argv[2]; ppd = float(sys.argv[3]) if len(sys.argv) > 3 else 3.0
    cell = int(48 * ppd); cols = 4 if ppd > 4 else 8; rows = (len(NAMES) + cols - 1) // cols
    sheet = Image.new('RGB', (cols * cell, rows * (cell + 14)), (0x12, 0x12, 0x12)); d = ImageDraw.Draw(sheet)
    for i, n in enumerate(NAMES):
        m = glyph(n, C, ppd * SS).resize((cell, cell), Image.LANCZOS)
        green = n.endswith('_on') or n == 'repeat_one'
        col = (0x1E, 0xD7, 0x60) if green else (255, 255, 255)
        x, y = (i % cols) * cell, (i // cols) * (cell + 14)
        if n in ('play', 'pause'):  # glyph is black on the white 64 dp disc
            disc = Cv(48, ppd * SS); disc.disc((0, 0), 23); dm = disc.im.resize((cell, cell), Image.LANCZOS)
            sheet.paste((255, 255, 255), (x, y), dm); sheet.paste((0, 0, 0), (x, y), m)
        else: sheet.paste(col, (x, y), m)
        d.rectangle([x, y, x + cell - 1, y + cell - 1], outline=(0x33, 0x33, 0x33)); d.text((x + 2, y + cell), n, fill=(150, 150, 150))
    sheet.save(out); print(out, sheet.size)
if __name__ == '__main__': main()
