"""Bit's wardrobe: overlay grids for every outfit item, on a 48x48 stage where the 32x32 Bit frame
sits at (8,16) so tall hats and balloons fit. Usage: python3 outfits.py [preview.png]
Writes ../../android/app/src/main/res/raw/outfits.json. Layers: back, Bit, body, face, head, held."""
import json, os, sys
os.chdir(os.path.dirname(os.path.abspath(__file__)))
from PIL import Image, ImageDraw
from gen import RAMPS, build
from bit import F, MP
N, OX, OY = 48, 8, 16
AL = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789'
PAL, KEY = {}, {}
def ch(ramp, t):
    k = (ramp, t)
    if k not in KEY:
        KEY[k] = AL[len(KEY)]; PAL[KEY[k]] = RAMPS[ramp][t]
    return KEY[k]
RAMPS = dict(RAMPS)
RAMPS['brown'] = ['#2A1220', '#5E2A1E', '#8C4726', '#C0733A', '#EDB06E']
RAMPS['navy'] = ['#0E1236', '#1D2B78', '#2F4BB8', '#5C83EA', '#BFD8FF']
RAMPS['ink'] = ['#0B0A1A', '#141026', '#2A2450', '#5F55A8', '#F0ECFF']

class Layer:
    def __init__(s): s.g = {}
    def put(s, x, y, r, t):
        if 0 <= x < N and 0 <= y < N: s.g[(x, y)] = (r, t)
    def rect(s, x, y, w, h, r, t):
        for b in range(h):
            for a in range(w): s.put(x + a, y + b, r, t)
    def shape(s, cells, r, cx=None, cy=None, soft=1.0, rim=True):
        """Fills cells with a form lit from the upper left, rim light on top-left edges, shade bottom-right."""
        cells = set(cells); xs = [c[0] for c in cells]; ys = [c[1] for c in cells]
        cx = (min(xs) + max(xs)) / 2 if cx is None else cx; cy = (min(ys) + max(ys)) / 2 if cy is None else cy
        rx = max(1, (max(xs) - min(xs) + 1) / 2); ry = max(1, (max(ys) - min(ys) + 1) / 2)
        for x, y in cells:
            u, v = (x - cx) / rx, (y - cy) / ry
            d = ((u + .4) ** 2 + (v + .4) ** 2) ** .5 * soft
            t = 3 if d < .42 else 1 if d > 1.12 else 2
            if .42 <= d < .5 and (x + y) % 2 == 0: t = 3
            if 1.03 < d <= 1.12 and (x + y) % 2 == 0: t = 1
            if rim:
                if (x, y - 1) not in cells and u < .5: t = 3
                if (x, y + 1) not in cells: t = 1
                if (x + 1, y) not in cells and v > -.3: t = 1
            s.put(x, y, r, t)
    def line(s, r, t=0, skip=()):
        for x, y in list(s.g):
            for a, b in ((1, 0), (-1, 0), (0, 1), (0, -1)):
                p = (x + a, y + b)
                if p not in s.g and p not in skip and 0 <= p[0] < N and 0 <= p[1] < N: s.g.setdefault(p, None) or s.g.__setitem__(p, ('_', r, t))
        for k, v in list(s.g.items()):
            if v and v[0] == '_': s.g[k] = (v[1], v[2])
        return s
    def over(s, o): s.g.update(o.g); return s
def ell(cx, cy, rx, ry, cond=lambda x, y: True):
    return [(x, y) for y in range(N) for x in range(N) if ((x - cx) / rx) ** 2 + ((y - cy) / ry) ** 2 <= 1 and cond(x, y)]

# --- how each frame moves -------------------------------------------------------------------
def fr(pose, head, face, dx, dy): return dict(pose=pose, head=head, face=face, dx=dx, dy=dy)
FRAMES = {
 'bit_idle_0': fr('n', 0, 0, 0, 0), 'bit_idle_1': fr('s', 2, 1, 1, 1),
 'bit_blink_0': fr('n', 0, 0, 0, 0), 'bit_blink_1': fr('n', 0, 0, 0, 0),
 'bit_sleep_0': fr('s', 2, 1, 1, 1), 'bit_sleep_1': fr('s', 2, 1, 1, 1),
 'bit_wave_0': fr('n', 0, 0, 1, -3), 'bit_wave_1': fr('n', 0, 0, 1, 0),
 'bit_panic_0': fr('t', -2, -2, 1, -5), 'bit_panic_1': fr('t', -2, -2, 1, -5),
}
POSE = {'n': 'bit_idle_0', 's': 'bit_idle_1', 't': 'bit_panic_0'}
SHIFT = {'n': 0, 's': 1, 't': -2}  # eyes
def body_mask(pose):
    hw = {'n': [4,6,8,9,10,10,11,11,11,12,12,12,12,12,12,12,11,10], 's': [5,8,9,10,11,11,12,12,12,13,13,13,13,13,12,11], 't': [3,5,7,8,9,9,10,10,10,10,11,11,11,11,11,11,11,11,10,9]}[pose]
    top = 28 - len(hw) + 1; rows = F[POSE[pose]]
    return {(x + OX, y + OY) for y in range(top, 29) for x in range(32) if abs(x - 15.5) < hw[y - top] and rows[y][x] not in 'abcde'}

# --- hats -----------------------------------------------------------------------------------
def cap():
    L = Layer()
    L.shape(ell(23.5, 25, 10.4, 12, lambda x, y: y <= 24), 'red', cy=22)
    for y in range(15, 24): L.put(23, y, 'red', 1) if y % 2 else None
    L.rect(22, 12, 4, 1, 'red', 4)
    B = Layer(); B.shape([(x, y) for x in range(12, 36) for y in range(24, 28) if abs(x - 23.5) < {24: 11, 25: 12, 26: 12, 27: 9}[y]], 'red')
    for x in range(13, 28): B.put(x, 24, 'red', 3)
    for x in range(12, 36):
        if (x, 25) in B.g: B.put(x, 25, 'red', 2)
        if (x, 26) in B.g: B.put(x, 26, 'red', 1)
    B.line('red')
    # badge: a white disc with a tiny handset
    D = Layer(); D.shape(ell(23.5, 18.5, 4.1, 4.1), 'bone'); D.line('red', 1)
    for x, y in ((21, 19), (21, 18), (22, 17), (23, 17), (24, 17), (25, 17), (26, 18), (26, 19)): D.put(x, y, 'green', 2)
    for x in (21, 26): D.put(x, 19, 'green', 1)
    return L.line('red').over(D).over(B)
def party():
    L = Layer(); cone = [(x, y) for y in range(7, 25) for x in range(N) if abs(x - 23.5) <= .6 + (y - 7) * .42]
    for x, y in cone:
        k = ((x + y * 1) // 4) % 3; r = ('pink', 'cyan', 'gold')[k]
        e = (x - 23.5) / (.6 + (y - 7) * .42)
        L.put(x, y, r, 3 if e < -.35 else 1 if e > .55 else 2)
    L.line('pink')
    for i, x in enumerate(range(15, 33)): L.rect(x, 23 + (i % 2), 1, 2, 'bone', 3 if i < 10 else 2)
    P = Layer(); P.shape(ell(23.5, 5.5, 3.2, 3.2), 'gold'); P.put(22, 4, 'gold', 4)
    for x, y in ((23, 1), (20, 3), (27, 3), (19, 6), (28, 6)): P.put(x, y, 'gold', 3)
    L.over(P)
    return L.line('gold')
def headset():
    L = Layer()
    for x in range(16, 32):
        L.put(x, 23, 'cyan', 3 if x < 27 else 2); L.put(x, 24, 'cyan', 2); L.put(x, 25, 'cyan', 1)
    for x in range(18, 30): L.put(x, 26, 'ink', 1)
    L.put(18, 23, 'cyan', 4); L.put(19, 23, 'cyan', 4)
    for x0 in (10, 31):
        L.shape([(x, y) for x in range(x0, x0 + 7) for y in range(23, 33) if not ((x in (x0, x0 + 6)) and y in (23, 32))], 'steel')
        L.shape(ell(x0 + 3, 27.5, 2.4, 3.4), 'cyan'); L.rect(x0 + 3, 26, 1, 3, 'cyan', 4)
    L.line('ink', 1)
    M = Layer()
    for x, y in ((12, 33), (12, 34), (12, 35), (12, 36), (12, 37), (12, 38), (13, 39), (14, 40), (15, 41), (16, 41), (17, 42)): M.put(x, y, 'steel', 3 if y < 38 else 2)
    M.rect(18, 41, 3, 2, 'ink', 2); M.put(18, 41, 'ink', 3); M.put(20, 42, 'red', 3)
    M.line('ink', 1)
    return M.over(L)
def beanie():
    L = Layer(); dome = ell(23.5, 24, 10.6, 12.2, lambda x, y: y <= 23)
    L.shape(dome, 'cyan', cy=21)
    for x, y in dome:
        if 17 <= y <= 19:
            z = (x + (1 if y == 18 else 0)) % 4
            t = L.g[(x, y)][1]
            L.put(x, y, 'bone', max(1, t)) if y == 18 or z == 0 else None
    L.line('cyan')
    C = Layer()
    for x in range(12, 36):
        for y in range(23, 28):
            if x in (12, 35) and y in (23, 27): continue
            t = 1 if x % 3 == 2 else 3 if x < 22 else 2
            if y == 27: t = 1
            if y == 23 and x % 3 != 2: t = min(4, t + 1) if x < 22 else 3
            C.put(x, y, 'cyan', t)
    C.line('cyan')
    P = Layer(); P.shape(ell(23.5, 9, 4, 3.6), 'bone')
    for x, y in ((21, 11), (24, 12), (26, 9), (23, 8), (22, 6)): P.put(x, y, 'bone', 1 if y > 8 else 3)
    P.line('bone', 0)
    return L.over(P).over(C)
def wizard():
    L = Layer(); mid = {}
    pts = [(24, 7.5), (20, 6.2), (16, 5), (12, 3.7), (9, 2.6), (6, 1.4), (4, .7)]
    bend = {4: 5, 5: 4.4, 6: 3.7, 7: 3, 8: 2.4, 9: 1.9, 10: 1.4, 11: 1, 12: .7, 13: .4}
    def half(y):
        for (y1, h1), (y0, h0) in zip(pts, pts[1:]):
            if y0 <= y <= y1: return h0 + (h1 - h0) * (y - y0) / (y1 - y0)
        return 0
    for y in range(4, 25):
        c = 23.5 + bend.get(y, 0); h = half(y)
        for x in range(N):
            if abs(x - c) <= h:
                e = (x - c) / max(h, .8); L.put(x, y, 'navy', 3 if e < -.45 else 1 if e > .45 else 2)
    for x, y in ((29, 5), (30, 6), (30, 7)): L.put(x, y, 'navy', 1)
    for y, (a, b) in {15: (19, 24), 16: (23, 28)}.items():  # fold
        for x in range(a, b): L.put(x, y, 'navy', 1)
    L.line('navy')
    for y in (21, 22):
        for x in range(16, 32): L.put(x, y, 'gold', (3 if x < 23 else 2) if y == 21 else 1)
    for x, y in ((21, 18), (20, 18), (22, 18), (21, 17), (21, 19), (26, 12), (27, 19), (25, 9)): L.put(x, y, 'gold', 3)
    L.put(21, 18, 'gold', 4)
    B = Layer(); br = ell(23.5, 25, 15.4, 2.9)
    for x, y in br: B.put(x, y, 'navy', 3 if y <= 23 and x < 26 else 2 if y <= 25 else 1)
    B.line('navy')
    for k in list(B.g):
        if k[1] <= 22 and 16 <= k[0] <= 31: del B.g[k]
    B.rect(22, 21, 4, 3, 'gold', 3); B.rect(23, 22, 2, 1, 'navy', 0); B.put(25, 23, 'gold', 1); B.put(22, 21, 'gold', 4)
    return L.over(B)
def crown():
    L = Layer()
    tops = {15: 14, 19.3: 13, 23.5: 10, 27.7: 13, 32: 14}
    cells = set()
    for x in range(15, 33):
        h = max(max(0, 20 - top - abs(x - c) * 2.6) for c, top in tops.items())
        for y in range(int(round(20 - h)), 26): cells.add((x, y))
    L.shape(cells, 'gold', cy=20)
    for x in range(15, 33): L.put(x, 21, 'gold', 4 if x < 20 else 3); L.put(x, 25, 'gold', 1); L.put(x, 22, 'gold', 1)
    for x in range(16, 32): L.put(x, 23, 'gold', 3 if x < 25 else 2); L.put(x, 24, 'gold', 2)
    L.line('gold')
    for c, r in ((23, 'red'), (17, 'cyan'), (29, 'green')):
        L.rect(c, 22, 2, 3, r, 2); L.put(c, 22, r, 4); L.put(c + 1, 24, r, 1); L.put(c - 1, 23, 'gold', 0); L.put(c + 2, 23, 'gold', 0)
    for c, top in ((15, 14), (19, 13), (28, 13), (32, 14)): L.put(c, top, 'gold', 4)
    P = Layer(); P.shape(ell(23.5, 8.5, 1.9, 1.9), 'red'); P.put(23, 8, 'red', 4); P.line('red')
    return L.over(P)
# --- faces ---------------------------------------------------------------------------------
def glasses():
    L = Layer()
    for x0 in (16, 25):
        for x in range(7):
            for y in range(7):
                e = x in (0, 6) or y in (0, 6); c = x in (0, 6) and y in (0, 6)
                if e and not c: L.put(x0 + x, 34 + y, 'gold', 3 if y == 0 or (x == 0 and y < 4) else 1 if y == 6 else 2)
        L.put(x0 + 5, 35, 'cyan', 4); L.put(x0 + 4, 35, 'cyan', 4); L.put(x0 + 5, 36, 'cyan', 4)
        L.put(x0 + 1, 34, 'gold', 4)
    L.put(23, 36, 'gold', 2); L.put(24, 36, 'gold', 3); L.put(23, 37, 'gold', 0); L.put(24, 37, 'gold', 0)
    for x in (13, 14, 15): L.put(x, 35, 'gold', 2)
    for x in (32, 33, 34): L.put(x, 35, 'gold', 1)
    return L
def shades():
    L = Layer()
    for x0, f in ((15, 0), (25, 1)):
        for y, (a, b) in enumerate(((0, 8), (0, 8), (0, 8), (0, 8), (1, 7), (2, 6))):
            for x in range(a, b): L.put(x0 + x, 34 + y, 'ink', 1 if y < 4 else 2)
        for x in range(8): L.put(x0 + x, 34, 'ink', 3)
        for i in range(3): L.put(x0 + 2 + i, 38 - i, 'cyan', 3); L.put(x0 + 3 + i, 38 - i, 'cyan', 3)
        L.put(x0 + 5, 35, 'cyan', 4)
    L.rect(23, 34, 2, 2, 'ink', 2); L.put(23, 34, 'ink', 3); L.put(24, 34, 'ink', 3)
    for x in (13, 14, 33, 34): L.put(x, 35, 'ink', 2)
    return L.line('ink', 0)
def moustache():
    L = Layer()
    half = ((23, 38), (22, 38), (21, 38), (23, 39), (22, 39), (21, 39), (20, 39), (19, 39), (23, 40), (22, 40), (21, 40), (20, 40), (19, 40), (18, 40), (17, 40), (21, 41), (20, 41), (19, 41), (18, 41), (17, 41), (16, 41), (16, 40), (15, 40), (15, 39), (14, 38))
    for x, y in half:
        L.put(x, y, 'brown', 3 if y <= 39 and x < 22 else 2 if y < 41 else 1); L.put(47 - x, y, 'brown', 2 if y <= 39 else 1)
    L.put(21, 38, 'brown', 4); L.put(26, 38, 'brown', 3); L.put(15, 39, 'brown', 3)
    return L.line('brown')
# --- clothes, cut to fit each pose -----------------------------------------------------------
def scarf(p):
    L = Layer(); m = body_mask(p)
    lo, hi = min(x for x, y in m if y == 42), max(x for x, y in m if y == 42)
    c = (lo + hi) / 2; w = (hi - lo) / 2 + 1.5
    for x in range(lo - 1, hi + 2):
        sag = round(2.2 * (1 - ((x - c) / w) ** 2))
        for i in range(4):
            r = 'bone' if (x + i) // 3 % 3 == 0 else 'red'
            L.put(x, 40 + sag + i, r, 3 if i == 0 and x < 28 else 1 if i == 3 else 2)
    T = Layer()
    for y in range(41, 47):
        for x in range(30, 35):
            r = 'bone' if y in (43, 44) else 'red'; T.put(x, y, r, 3 if x == 30 else 1 if x == 34 else 2)
    K = Layer(); K.shape(ell(32, 41, 3, 2.3), 'red'); K.line('red')
    T.line('red')
    for x in (30, 32, 34): T.put(x, 47, 'bone', 2)
    return None, L.line('red').over(T).over(K)
def face_hole(p, rx=9.7, ry=6.0):
    s = SHIFT[p]; return set(ell(23.5, 36.7 + s, rx + (.6 if p == 's' else -.6 if p == 't' else 0), ry - (.6 if p == 's' else 0) + (1 if p == 't' else 0)))
def suit(p, ramp):
    L = Layer(); m = body_mask(p); hole = face_hole(p); cl = m - hole
    ys = [y for _, y in m]; top, bot = min(ys), max(ys)
    for x, y in cl:
        u = (x - 23.5) / 12; v = (y - top) / (bot - top)
        d = ((u + .38) ** 2 * .8 + (v - .1) ** 2 * 1.2) ** .5
        t = 3 if d < .5 else 1 if d > .98 else 2
        if .5 <= d < .57 and (x + y) % 2 == 0: t = 3
        if .9 < d <= .98 and (x + y) % 2 == 0: t = 1
        L.put(x, y, ramp, t)
    rim = {(x, y) for x, y in cl if any((x + a, y + b) in hole and (x + a, y + b) in m for a, b in ((1, 0), (-1, 0), (0, 1), (0, -1)))}
    o = {(x + a, y + b) for x, y in cl for a, b in ((1, 0), (-1, 0), (0, 1))} - m
    fr0 = F[POSE[p]]
    for x, y in o:
        if 0 <= x - OX < 32 and 0 <= y - OY < 32 and fr0[y - OY][x - OX] in '0.1234' and y < 45: L.put(x, y, ramp, 0)
    return L, rim, m
def hoodie(p):
    L, rim, m = suit(p, 'gold')
    for x, y in rim: L.put(x, y, 'gold', 1 if y > 36 else 0 if y < 33 else 1)
    for x in (20, 27):
        for y in (43, 44, 45): L.put(x, y, 'bone', 3 if y < 45 else 1)
    for x in range(22, 26): L.put(x, 44, 'gold', 1)
    for x0 in (17, 26):  # feet get cuffs
        for x in range(x0, x0 + 5): L.put(x, 45, 'gold', 2 if x < x0 + 3 else 1)
    for x in (20, 27): L.put(x, 45, 'bone', 1)
    return None, L
def spacesuit(p):
    L, rim, m = suit(p, 'bone')
    for x, y in rim: L.put(x, y, 'cyan', 3 if x < 23 and y < 40 else 1 if y > 41 else 2)
    s = SHIFT[p]
    for x, y in ((15, 34), (16, 33), (15, 35)): L.put(x, y + s, 'cyan', 4)
    L.rect(19, 43, 10, 3, 'steel', 1); L.rect(19, 43, 9, 1, 'steel', 2); L.rect(20, 44, 2, 1, 'red', 3); L.rect(23, 44, 2, 1, 'gold', 3); L.rect(26, 44, 2, 1, 'green', 3)
    for x in (13, 14): L.put(x, 41, 'red', 2); L.put(x, 42, 'red', 1)
    return None, L
def cape(p):
    B = Layer(); s = SHIFT[p]
    for y in range(30 + s, 47):
        h = 11 + (y - 30 - s) * .47
        for x in range(N):
            if abs(x - 23.5) <= h + (1 if (y // 3) % 2 else 0) * .5:
                k = (x + (y // 5)) % 7
                B.put(x, y, 'red', 1 if k in (0, 1) or x > 36 else 3 if k == 4 and x < 24 else 2)
    for x in range(5, 43):
        if x % 7 in (0, 1): B.g.pop((x, 46), None)
    B.line('red')
    L = Layer(); m = body_mask(p); lo, hi = min(x for x, y in m if y == 42), max(x for x, y in m if y == 42); c = (lo + hi) / 2; w = (hi - lo) / 2 + 1
    for x in range(lo, hi + 1):
        sag = round(1.7 * (1 - ((x - c) / w) ** 2))
        L.put(x, 41 + sag, 'red', 3 if x < 26 else 2); L.put(x, 42 + sag, 'red', 1)
    L.line('red')
    G = Layer(); G.shape(ell(23.5, 43.5, 2.6, 2.6), 'gold'); G.put(22, 42, 'gold', 4); G.rect(23, 43, 2, 2, 'red', 2); G.put(23, 43, 'red', 4); G.line('gold')
    return B, L.over(G)
# --- things to hold ------------------------------------------------------------------------
def paw(L):
    P = Layer(); P.rect(36, 39, 3, 3, 'violet', 2); P.put(36, 39, 'violet', 3); P.put(37, 39, 'violet', 3); P.put(38, 41, 'violet', 1); P.line('violet')
    return L.over(P)
def flower():
    S = Layer()
    for y in range(31, 45): S.put(38 + (1 if y < 36 else 0), y, 'green', 2 if y % 3 else 3)
    for x, y, t in ((40, 37, 3), (41, 36, 3), (41, 37, 2), (42, 36, 2), (42, 35, 3), (37, 34, 3), (36, 33, 3), (37, 33, 2)): S.put(x, y, 'green', t)
    S.line('green')
    H = Layer()
    for a, b in ((0, -4), (4, -1), (2, 3), (-2, 3), (-4, -1)): H.shape(ell(40 + a, 27 + b, 2.3, 2.3), 'pink')
    H.line('pink')
    C = Layer(); C.shape(ell(40, 27, 2.2, 2.2), 'gold'); C.put(39, 26, 'gold', 4)
    return paw(S.over(H).over(C))
def balloon():
    S = Layer()
    for y in range(24, 45): S.put(40 + [0, 0, 0, 1, 1, 1, 0, 0, 0, -1, -1, -1][(y - 20) % 12] - (1 if y > 34 else 0) - (1 if y > 38 else 0), y, 'bone', 2)
    B = Layer(); B.shape(ell(40, 14, 6.2, 7.4), 'red'); B.shape([(39, 22), (40, 22), (41, 22), (40, 21)], 'red'); B.line('red')
    for x, y in ((37, 10), (36, 11), (36, 12), (36, 13), (37, 11)): B.put(x, y, 'red', 4)
    B.put(43, 18, 'red', 3)
    return paw(S.over(B))
def cans():
    W = Layer()
    for x, y in ((44, 37), (45, 38), (46, 38), (47, 37), (44, 36)): W.put(x, y, 'bone', 3)
    W.line('steel')
    C = Layer()
    for y in range(32, 43):
        for x in range(37, 44):
            t = 3 if x < 39 else 1 if x > 41 else 2
            C.put(x, y, 'red' if 35 <= y <= 39 else 'steel', t)
    for y in (33, 41): C.rect(37, y, 7, 1, 'steel', 1)
    C.rect(37, 32, 7, 1, 'steel', 4)
    for x, y in ((39, 36), (40, 36), (41, 36), (39, 37), (41, 37), (39, 38)): C.put(x, y, 'bone', 3)
    C.put(38, 34, 'steel', 4); C.line('steel')
    return W.over(paw(C))
def sword():
    B = Layer()
    for i, y in enumerate(range(15, 35)):
        for x, t in ((38, 4), (39, 3), (40, 2)) if i else ((39, 4),): B.put(x, y, 'cyan', t)
    for y in range(18, 33, 1): B.put(39, y, 'cyan', 2 if y % 4 else 3); B.put(40, y, 'cyan', 1)
    B.line('cyan')
    G = Layer(); G.rect(35, 34, 9, 2, 'gold', 2); G.rect(35, 34, 6, 1, 'gold', 3); G.put(35, 34, 'gold', 4); G.put(43, 35, 'gold', 1); G.rect(39, 34, 1, 2, 'red', 2)
    G.rect(38, 36, 3, 6, 'brown', 2); G.rect(38, 37, 3, 1, 'brown', 1); G.rect(38, 43, 3, 2, 'gold', 2); G.put(38, 43, 'gold', 4)
    G.line('gold')
    return paw(B.over(G))

ITEMS = {
 'head_cap': ('head', cap), 'head_party': ('head', party), 'head_headset': ('head', headset), 'head_beanie': ('head', beanie), 'head_wizard': ('head', wizard), 'head_crown': ('head', crown),
 'face_glasses': ('face', glasses), 'face_shades': ('face', shades), 'face_moustache': ('face', moustache),
 'body_scarf': ('body', scarf), 'body_hoodie': ('body', hoodie), 'body_cape': ('body', cape), 'body_space': ('body', spacesuit),
 'held_flower': ('held', flower), 'held_balloon': ('held', balloon), 'held_cans': ('held', cans), 'held_sword': ('held', sword),
}
def grid(L):
    if L is None or not L.g: return None
    xs = [x for x, y in L.g]; ys = [y for x, y in L.g]; x0, y0 = min(xs), min(ys)
    rows = [''.join(ch(*L.g[(x, y)]) if (x, y) in L.g else '.' for x in range(x0, max(xs) + 1)) for y in range(y0, max(ys) + 1)]
    return dict(x=x0, y=y0, rows=rows)
OUT = {}
for n, (slot, f) in ITEMS.items():
    if slot == 'body': OUT[n] = dict(slot=slot, poses={p: {k: v for k, v in zip(('back', 'front'), map(grid, f(p))) if v} for p in POSE})
    else: OUT[n] = dict(slot=slot, poses={'n': dict(front=grid(f()))})
# --- small room sprites: '#' and '@' are auto-shaded in the first and second ramp (see gen.build) ---
ICONS = {
 'house': ('red', 'bone', '''
......##......
.....####..11.
....######.11.
...##########.
..############
.##############
###############
.@@@@@@@@@@@@@.
.@@YYY@@@bb@@@.
.@@YYY@@@bb@@@.
.@@@@@@@@bb@@@.
.@@@@@@@@bb@@@.'''),
 'shirt': ('cyan', 'gold', '''
..###....###..
.#####..#####.
##############
##############
###########.##
.#.########.#.
...##@@@@##...
...##@@@@##...
...########...
...########...
...########...
...########...'''),
 'chest': ('gold', 'red', '''
..##########..
.############.
##############
##############
11111@@@@11111
######@@######
######@@######
##############
##############
##############'''),
 'chest_open': ('gold', 'red', '''
.############.
##############
11111111111111
.Y.Y.WYY.Y.Y..
YYWYYYYWYYYWYY
11111@@@@11111
######@@######
##############
##############
##############'''),
}
def coin(w):  # one turn of a spinning coin, 12 tall
    L = Layer(); c = ell(7.5, 7.5, w, 6.2); L.shape(c, 'gold')
    if w > 3:
        for x, y in ell(7.5, 7.5, w * .62, 4): L.put(x, y, 'gold', 2)
        for y in range(5, 11): L.put(7, y, 'gold', 4); L.put(8, y, 'gold', 1)
        L.put(6, 5, 'gold', 4); L.put(6, 10, 'gold', 4); L.put(9, 10, 'gold', 1)
    return L.line('gold')
def full(L): return [''.join(ch(*L.g[(x, y)]) if (x, y) in L.g else '.' for x in range(16)) for y in range(16)]
FIXED = {'Y': ('gold', 3), 'W': ('bone', 4)}
def icon(p, s, src):
    rows = build(dict(r=src.strip('\n').split('\n')))
    m = {**{str(i): (p, i) for i in range(5)}, **{'abcde'[i]: (s, i) for i in range(5)}, **FIXED}
    return [''.join('.' if c == '.' else ch(*m[c]) for c in r) for r in rows]
SMALL = {n: icon(*v) for n, v in ICONS.items()}
SMALL.update({f'coin_{i}': full(coin(w)) for i, w in enumerate((6.2, 4.4, 1.6, 4.4))})
def stage(frame, wear, sc=1, bg=(0, 0, 0, 0)):
    im = Image.new('RGBA', (N, N), bg); fr = FRAMES[frame]; px = im.load()
    def blit(g, dx, dy, pal):
        if g:
            for y, r in enumerate(g['rows']):
                for x, c in enumerate(r):
                    X, Y = g['x'] + x + dx, g['y'] + y + dy
                    if c != '.' and 0 <= X < N and 0 <= Y < N: px[X, Y] = tuple(int(pal[c][i:i + 2], 16) for i in (1, 3, 5)) + (255,)
    def item(slot, layer):
        n = next((w for w in wear if OUT[w]['slot'] == slot), None)
        if n:
            po = OUT[n]['poses']; g = po.get(fr['pose'], po['n']).get(layer)
            d = {'head': (0, fr['head']), 'face': (0, fr['face']), 'body': (0, 0), 'held': (fr['dx'], fr['dy'])}[slot]; blit(g, *d, PAL)
    item('body', 'back'); blit(dict(x=OX, y=OY, rows=F[frame]), 0, 0, MP)
    for s in ('body', 'face', 'head', 'held'): item(s, 'front')
    return im.resize((N * sc, N * sc), 0)
if __name__ == '__main__':
    json.dump(dict(size=N, bitX=OX, bitY=OY, palette=PAL, frames=FRAMES, items=OUT, icons=SMALL), open('../../android/app/src/main/res/raw/outfits.json', 'w'), separators=(',', ':'))
    if len(sys.argv) > 1:
        S = 4; W = N * S + 8
        combos = [[n] for n in ITEMS] + [['head_wizard', 'face_moustache', 'body_cape', 'held_sword'], ['head_crown', 'face_shades', 'body_space', 'held_balloon'], ['head_beanie', 'face_glasses', 'body_scarf', 'held_flower'], ['head_party', 'face_glasses', 'body_hoodie', 'held_cans']]
        fs = ['bit_idle_0', 'bit_idle_1', 'bit_wave_0', 'bit_panic_0']
        mode = sys.argv[2] if len(sys.argv) > 2 else 'idle'
        if mode == 'idle': cells = [(c, 'bit_idle_0') for c in combos]; cols = 7
        else: cells = [(c, f) for c in combos for f in fs]; cols = 8
        im = Image.new('RGBA', (cols * W, -(-len(cells) // cols) * (W + 10)), '#33407a'); d = ImageDraw.Draw(im)
        for i, (c, f) in enumerate(cells):
            x, y = i % cols * W + 4, i // cols * (W + 10) + 4; s = stage(f, c, S); im.paste(s, (x, y), s); d.text((x, y + N * S - 2), c[0] if len(c) == 1 else 'combo', fill='#fff')
        im.save(sys.argv[1])
        im = Image.new('RGBA', (len(SMALL) * 136, 136), '#33407a'); d = ImageDraw.Draw(im)
        for i, r in enumerate(SMALL.values()):
            for y, q in enumerate(r):
                for x, c in enumerate(q):
                    if c != '.': d.rectangle((i * 136 + x * 8, y * 8, i * 136 + x * 8 + 7, y * 8 + 7), fill=PAL[c])
        im.save(sys.argv[1].replace('.png', '_icons.png'))
