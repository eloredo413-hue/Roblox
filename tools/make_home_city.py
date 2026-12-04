#!/usr/bin/env python3
"""Builds the home screen backdrop: a made-up city of plain boxes, rendered with BrickPlay's own renderer
(tools/preview) and tinted blue.

  python3 tools/make_home_city.py <android.jar> <out.jpg>

Steps: write a random city place, render it with Preview (no character, depth saved), then shade it in
a single blue hue with distance haze and a flat sky. Everything is generated here; no outside images are used.
"""
import math, os, random, struct, subprocess, sys, tempfile

sys.path.insert(0, os.path.dirname(__file__))
from make_demo_maps import P as _P, write_xml, rot_y, SMOOTH_S, BLOCK, BALL, CYL, ROT_UPRIGHT, PLASTIC

SMOOTH_PLASTIC = 272


def P(*a, **k):
    k.setdefault('mat', SMOOTH_PLASTIC)
    return _P(*a, **k)

WHITE = (225, 225, 225)


def box(parts, x, y0, z, sx, sy, sz, rot=None):
    """Box standing on y0."""
    parts.append(P('B', (x, y0 + sy / 2.0, z), (sx, sy, sz), WHITE, top=SMOOTH_S, bottom=SMOOTH_S,
                   **({'rot': rot} if rot else {})))


def facade(parts, x, y0, z, sx, sy, sz, rnd):
    """Window bands or vertical ribs on the front (+z) face of a tower."""
    kind = rnd.random()
    if kind < 0.45:  # horizontal floor bands
        f = 3.2
        y = y0 + 4
        while y < y0 + sy - 3:
            box(parts, x, y, z + sz / 2.0 + 0.15, sx - 1.2, 0.7, 0.3)
            y += f
    elif kind < 0.8:  # vertical ribs
        n = max(2, int(sx / 3.5))
        for i in range(n):
            px = x - sx / 2.0 + (i + 0.5) * sx / n
            box(parts, px, y0 + 2, z + sz / 2.0 + 0.2, 0.6, sy - 4, 0.4)


def tower(parts, x, z, w, d, h, rnd):
    box(parts, x, 0, z, w, h, d)
    facade(parts, x, 0, z, w, h, d, rnd)
    r = rnd.random()
    if r < 0.35:  # stepped top
        y, ww, dd = h, w, d
        for _ in range(rnd.randint(1, 3)):
            ww *= 0.72; dd *= 0.72
            hh = rnd.uniform(4, 10)
            box(parts, x, y, z, ww, hh, dd)
            y += hh
    elif r < 0.45:  # dome
        parts.append(P('Dome', (x, h, z), (w * 0.8, w * 0.8, w * 0.8), WHITE, shape=BALL, top=SMOOTH_S, bottom=SMOOTH_S))
    elif r < 0.6:  # roof box
        box(parts, x + rnd.uniform(-w / 4, w / 4), h, z, w * 0.4, rnd.uniform(2, 5), d * 0.4)


def spire(parts, x, z, base, h):
    y = 0.0
    w = base
    seg = h / 10.0
    for i in range(10):
        box(parts, x, y, z, w, seg, w)
        y += seg
        w *= 0.8
    box(parts, x, y, z, 0.6, h * 0.25, 0.6)


def stadium(parts, cx, cz, r):
    for tier in range(6):
        rr = r - tier * 3.5
        y = tier * 4.0
        n = 40
        for k in range(n):
            a = 2 * math.pi * k / n
            x, z = cx + math.cos(a) * rr * 1.25, cz + math.sin(a) * rr
            seg = 2 * math.pi * rr * 1.15 / n + 1
            parts.append(P('Tier', (x, y + 2, z), (seg, 4, 6), WHITE, rot=rot_y(-math.degrees(a) + 90),
                           top=SMOOTH_S, bottom=SMOOTH_S))


def city(seed=7):
    rnd = random.Random(seed)
    parts = []
    parts.append(P('Ground', (0, -0.5, -200), (2000, 1, 1200), (150, 150, 150), top=SMOOTH_S, bottom=SMOOTH_S))
    parts.append(P('SpawnLocation', (0, 0.5, 300), (4, 1, 4), (150, 150, 150), cls='SpawnLocation', top=SMOOTH_S))
    # far skyline: tall towers, taller toward the middle
    for row, (z0, hmin, hmax) in enumerate([(-460, 110, 200), (-380, 90, 180), (-300, 70, 150)]):
        x = -520.0
        while x < 520:
            w = rnd.uniform(18, 36)
            mid = 1.0 - min(1.0, abs(x) / 520.0) * 0.35
            h = rnd.uniform(hmin, hmax) * mid
            tower(parts, x + w / 2, z0 + rnd.uniform(-20, 20), w, rnd.uniform(16, 30), h, rnd)
            x += w + rnd.uniform(2, 9)
    spire(parts, 25, -250, 16, 190)
    spire(parts, 470, -420, 12, 230)
    # middle: two rows of mid-height towers
    for zr, hmin, hmax in ((-215, 50, 130), (-150, 35, 95)):
        x = -300.0
        while x < 300:
            w = rnd.uniform(14, 28)
            if not (zr == -150 and 60 < x < 260):
                tower(parts, x + w / 2, zr + rnd.uniform(-18, 18), w, rnd.uniform(14, 24), rnd.uniform(hmin, hmax), rnd)
            x += w + rnd.uniform(2, 8)
    stadium(parts, 150, -115, 46)
    # foreground clutter: low blocks right in front of the camera
    for _ in range(420):
        z = rnd.uniform(-95, 48)
        x = rnd.uniform(-190, 190) * (0.55 if z > 0 else 1.0)
        if abs(x - 150) < 80 and z < -55:
            continue
        box(parts, x, 0, z, rnd.uniform(5, 16), rnd.uniform(2, 14), rnd.uniform(5, 14))
    return parts


def main():
    android_jar, out = sys.argv[1], sys.argv[2]
    root = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
    tmp = tempfile.mkdtemp()
    place = os.path.join(tmp, 'city.rbxlx')
    write_xml(place, city(), clock=10.0)
    cls = os.path.join(tmp, 'cls')
    os.makedirs(cls)
    srcs = [os.path.join(d, f) for sub in ('io', 'world', 'render')
            for d, _, fs in os.walk(os.path.join(root, 'app/src/com/brickplay', sub)) for f in fs if f.endswith('.java')]
    subprocess.check_call(['javac', '-nowarn', '-encoding', 'UTF-8', '--release', '8', '-d', cls, '-cp', android_jar]
                          + srcs + [os.path.join(root, 'tools/preview/Preview.java')])
    W, H = 1024, 768
    png, dep = os.path.join(tmp, 'city.png'), os.path.join(tmp, 'city.depth')
    subprocess.check_call(['java', '-Dnochar=1', '-Dw=%d' % W, '-Dh=%d' % H, '-DdepthOut=' + dep,
                           '-cp', cls + os.pathsep + android_jar, 'Preview', place, png,
                           '0', '-2.5', '300', '0', '52', '-230'])
    from PIL import Image
    img = Image.open(png).convert('L')
    lum = img.load()
    raw = open(dep, 'rb').read()
    depth = struct.unpack('<%df' % (W * H), raw)
    sky_top, sky_hor = (24, 68, 150), (36, 88, 170)
    dark, light = (16, 52, 112), (78, 140, 205)
    haze = (40, 92, 172)
    out_img = Image.new('RGB', (W, H))
    px = out_img.load()
    for y in range(H):
        for x in range(W):
            z = depth[y * W + x]
            if z > 1e30:
                t = y / (H * 0.45)
                t = min(1.0, t)
                px[x, y] = tuple(int(sky_top[c] + (sky_hor[c] - sky_top[c]) * t) for c in range(3))
                continue
            d = 1.0 / max(1e-4, 1.0 - z)  # distance from the camera
            l = lum[x, y] / 255.0
            l = max(0.0, min(1.0, (l - 0.3) / 0.6)) ** 1.15
            col = [dark[c] + (light[c] - dark[c]) * l for c in range(3)]
            f = max(0.0, min(0.7, (d - 150) / 650))
            px[x, y] = tuple(int(col[c] + (haze[c] - col[c]) * f) for c in range(3))
    out_img.save(out, quality=88)
    print('wrote', out)


if __name__ == '__main__':
    main()
