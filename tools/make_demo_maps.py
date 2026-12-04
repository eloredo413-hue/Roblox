#!/usr/bin/env python3
"""Generates the built-in demo places (original layouts) in both file formats.

  starter_plaza.rbxlx  - XML format
  sky_obby.rbxl        - binary format (LZ4-compressed chunks)

Usage: python3 tools/make_demo_maps.py app/assets/maps
"""
import math, os, struct, sys
from xml.sax.saxutils import escape

PLASTIC, SMOOTH, NEON, WOOD, PLANKS, BRICK, CONCRETE, GRASS, METAL, GLASS = 256, 272, 288, 512, 528, 848, 816, 1280, 1088, 1568
SMOOTH_S, STUDS, INLET = 0, 3, 4
BALL, BLOCK, CYL = 0, 1, 2
IDENT = (1, 0, 0, 0, 1, 0, 0, 0, 1)

def rot_y(deg):
    a = math.radians(deg); c, s = math.cos(a), math.sin(a)
    return (c, 0, s, 0, 1, 0, -s, 0, c)

ROT_UPRIGHT = (0, -1, 0, 1, 0, 0, 0, 0, 1)  # cylinder axis (X) pointing up

class P:
    def __init__(self, name, pos, size, color, cls='Part', mat=PLASTIC, shape=BLOCK, rot=IDENT,
                 transparency=0.0, top=STUDS, bottom=INLET, collide=True, script=None):
        self.__dict__.update(locals()); del self.__dict__['self']

def hexcol(h):
    return ((h >> 16) & 255, (h >> 8) & 255, h & 255)

# ---------------------------------------------------------------- layouts

def plaza():
    parts = []
    add = parts.append
    add(P('Baseplate', (0, -0.5, 0), (400, 1, 400), hexcol(0x4E8A45), top=STUDS))
    add(P('SpawnLocation', (0, 0.5, 0), (12, 1, 12), hexcol(0xE8E4DA), cls='SpawnLocation'))
    # path tiles
    for i in range(-9, 10):
        if abs(i) < 2: continue
        add(P('Path', (0, 0.1, i * 8), (8, 0.2, 7.6), hexcol(0xB9B4A8), mat=CONCRETE, top=SMOOTH_S, bottom=SMOOTH_S))
        add(P('Path', (i * 8, 0.1, 0), (7.6, 0.2, 8), hexcol(0xB9B4A8), mat=CONCRETE, top=SMOOTH_S, bottom=SMOOTH_S))
    # ring of pillars
    cols = [0xE5533D, 0xF2B035, 0x3DA35D, 0x2E86DE, 0x8E5BD6, 0xEC6FA9]
    for k in range(12):
        a = k * math.pi / 6
        x, z = math.cos(a) * 24, math.sin(a) * 24
        add(P('Pillar', (x, 4, z), (8, 2.5, 2.5), hexcol(cols[k % 6]), shape=CYL, rot=ROT_UPRIGHT, top=SMOOTH_S, bottom=SMOOTH_S))
        add(P('PillarCap', (x, 8.6, z), (3, 3, 3), hexcol(0xF5F2EA), shape=BALL, top=SMOOTH_S, bottom=SMOOTH_S))
    # staircase to a lookout tower (north-east)
    for s in range(12):
        add(P('Step', (40 + s * 2, (s + 1) / 2.0, 40), (2, s + 1, 8), hexcol(0x9C9A94), top=STUDS))
    tx, tz = 72, 40
    add(P('TowerBase', (tx, 6, tz), (16, 12, 16), hexcol(0x7C7A75), mat=BRICK, top=SMOOTH_S, bottom=SMOOTH_S))
    add(P('TowerDeck', (tx, 12.5, tz), (18, 1, 18), hexcol(0xA0703F), mat=PLANKS, top=SMOOTH_S, bottom=SMOOTH_S))
    for dx in (-8.5, 8.5):
        add(P('Rail', (tx + dx, 14, tz), (1, 2, 18), hexcol(0xF5F2EA)))
    add(P('Rail', (tx, 14, tz + 8.5), (16, 2, 1), hexcol(0xF5F2EA)))
    add(P('Beacon', (tx, 17, tz), (2, 6, 2), hexcol(0x29D3FF), mat=NEON, shape=CYL, rot=ROT_UPRIGHT, top=SMOOTH_S, bottom=SMOOTH_S))
    # ramp (wedges) to a platform (south-west)
    add(P('Ramp', (-40, 3, -30), (10, 6, 16), hexcol(0xD9A441), cls='WedgePart', rot=rot_y(180), top=SMOOTH_S, bottom=SMOOTH_S))
    add(P('RampTop', (-40, 3, -46), (10, 6, 16), hexcol(0xD9A441)))
    add(P('Slide', (-40, 3, -62), (10, 6, 16), hexcol(0x45B3E0), cls='WedgePart', top=SMOOTH_S, bottom=SMOOTH_S))
    # little house (north-west)
    hx, hz = -48, 42
    add(P('Floor', (hx, 0.25, hz), (20, 0.5, 16), hexcol(0x8F5E34), mat=WOOD, top=SMOOTH_S, bottom=SMOOTH_S))
    wall = hexcol(0xEDE3CF)
    add(P('Wall', (hx, 5, hz + 7.5), (20, 10, 1), wall, top=SMOOTH_S, bottom=SMOOTH_S))
    add(P('Wall', (hx - 9.5, 5, hz), (1, 10, 14), wall, top=SMOOTH_S, bottom=SMOOTH_S))
    add(P('Wall', (hx + 9.5, 5, hz), (1, 10, 14), wall, top=SMOOTH_S, bottom=SMOOTH_S))
    add(P('Wall', (hx - 6.5, 5, hz - 7.5), (7, 10, 1), wall, top=SMOOTH_S, bottom=SMOOTH_S))
    add(P('Wall', (hx + 6.5, 5, hz - 7.5), (7, 10, 1), wall, top=SMOOTH_S, bottom=SMOOTH_S))
    add(P('Wall', (hx, 8.5, hz - 7.5), (6, 3, 1), wall, top=SMOOTH_S, bottom=SMOOTH_S))
    add(P('Window', (hx + 9.5, 5.5, hz), (0.4, 4, 6), hexcol(0xA9D8F0), mat=GLASS, transparency=0.55, top=SMOOTH_S, bottom=SMOOTH_S))
    roof = hexcol(0xB5452F)
    add(P('Roof', (hx, 12.5, hz + 4.5), (22, 5, 9), roof, cls='WedgePart', top=SMOOTH_S, bottom=SMOOTH_S))
    add(P('Roof', (hx, 12.5, hz - 4.5), (22, 5, 9), roof, cls='WedgePart', rot=rot_y(180), top=SMOOTH_S, bottom=SMOOTH_S))
    add(P('Ceiling', (hx, 10, hz), (22, 0.2, 18), roof, top=SMOOTH_S, bottom=SMOOTH_S))
    # trees
    for (x, z) in [(30, -40), (44, -52), (18, -60), (-70, -10), (-80, 10), (60, -20)]:
        add(P('Trunk', (x, 4, z), (8, 2, 2), hexcol(0x6B4428), mat=WOOD, shape=CYL, rot=ROT_UPRIGHT, top=SMOOTH_S, bottom=SMOOTH_S))
        add(P('Leaves', (x, 10, z), (8, 8, 8), hexcol(0x3F9B3A), mat=GRASS, shape=BALL, top=SMOOTH_S, bottom=SMOOTH_S))
    # lava pit with stepping stones (east)
    add(P('Lava', (60, 0.3, -2), (24, 0.6, 14), hexcol(0xFF5A1F), mat=NEON, top=SMOOTH_S, bottom=SMOOTH_S, collide=False))
    for k in range(5):
        add(P('Stone', (50 + k * 5, 1.0, -2 + (2 if k % 2 else -2)), (3, 1, 3), hexcol(0x8C8C8C)))
    # stacked crates
    for i in range(3):
        for j in range(3 - i):
            add(P('Crate', (-20 + j * 4.2 + i * 2.1, 2 + i * 4, -70), (4, 4, 4), hexcol(0xB8863B), mat=WOOD, top=SMOOTH_S, bottom=SMOOTH_S))
    return parts

def obby():
    parts = []
    add = parts.append
    add(P('SpawnLocation', (0, 50, 0), (12, 1, 12), hexcol(0xF2F2F2), cls='SpawnLocation'))
    add(P('KillFloor', (0, -40, 150), (800, 2, 800), hexcol(0x8E2A22), mat=SMOOTH, top=SMOOTH_S, bottom=SMOOTH_S))
    rainbow = [0xFF4D4D, 0xFF9F1C, 0xFFD23F, 0x3BCEAC, 0x0EAD69, 0x3A86FF, 0x8338EC]
    z = 12.0; y = 50.0; x = 0.0
    for i in range(28):
        c = hexcol(rainbow[i % len(rainbow)])
        kind = i % 4
        if kind == 0:
            add(P('Platform', (x, y, z), (6, 1, 6), c))
        elif kind == 1:
            add(P('Beam', (x, y, z), (2, 1, 10), c))
        elif kind == 2:
            add(P('Disc', (x, y - 0.0, z), (1, 7, 7), c, shape=CYL, rot=ROT_UPRIGHT, top=SMOOTH_S, bottom=SMOOTH_S))
        else:
            add(P('Platform', (x, y, z), (6, 1, 6), c))
            add(P('KillBrick', (x, y + 1.0, z), (6, 1, 1), hexcol(0xFF2020), mat=NEON, top=SMOOTH_S, bottom=SMOOTH_S))
        z += 11 if kind != 1 else 12
        y += 1.5 if i % 3 == 0 else 0.5
        x = 6 * math.sin(i * 0.7)
    add(P('Finish', (x, y, z + 4), (16, 1, 16), hexcol(0xFFD700), mat=NEON, top=SMOOTH_S, bottom=SMOOTH_S))
    add(P('Trophy', (x, y + 4, z + 4), (3, 3, 3), hexcol(0xFFE680), shape=BALL, top=SMOOTH_S, bottom=SMOOTH_S))
    return parts

# ---------------------------------------------------------------- XML writer

def fmt(v):
    s = repr(float(v))
    return s[:-2] if s.endswith('.0') else s

def write_xml(path, parts, clock=14.0):
    out = ['<roblox xmlns:xmime="http://www.w3.org/2005/05/xmlmime" version="4">']
    ref = [0]
    def nref():
        ref[0] += 1; return 'RBX%d' % ref[0]
    out.append('<Item class="Workspace" referent="%s"><Properties><string name="Name">Workspace</string>'
               '<float name="Gravity">196.2</float></Properties>' % nref())
    for p in parts:
        r = p.rot
        out.append('<Item class="%s" referent="%s"><Properties>' % (p.cls, nref()))
        out.append('<string name="Name">%s</string>' % escape(p.name))
        out.append('<bool name="Anchored">true</bool>')
        out.append('<bool name="CanCollide">%s</bool>' % ('true' if p.collide else 'false'))
        out.append('<CoordinateFrame name="CFrame"><X>%s</X><Y>%s</Y><Z>%s</Z>' % tuple(fmt(v) for v in p.pos)
                   + ''.join('<R%d%d>%s</R%d%d>' % (i // 3, i % 3, fmt(r[i]), i // 3, i % 3) for i in range(9))
                   + '</CoordinateFrame>')
        out.append('<Vector3 name="size"><X>%s</X><Y>%s</Y><Z>%s</Z></Vector3>' % tuple(fmt(v) for v in p.size))
        rr, gg, bb = p.color
        out.append('<Color3uint8 name="Color3uint8">%d</Color3uint8>' % (0xFF000000 | rr << 16 | gg << 8 | bb))
        if p.cls == 'Part':
            out.append('<token name="shape">%d</token>' % p.shape)
        out.append('<token name="Material">%d</token>' % p.mat)
        out.append('<token name="TopSurface">%d</token><token name="BottomSurface">%d</token>' % (p.top, p.bottom))
        out.append('<float name="Transparency">%s</float>' % fmt(p.transparency))
        out.append('</Properties></Item>')
    out.append('</Item>')
    out.append('<Item class="Lighting" referent="%s"><Properties><string name="Name">Lighting</string>'
               '<float name="ClockTime">%s</float></Properties></Item>' % (nref(), fmt(clock)))
    out.append('</roblox>')
    with open(path, 'w', encoding='utf-8') as f:
        f.write('\n'.join(out) + '\n')

# ---------------------------------------------------------------- binary writer

def interleave(words):
    """words: list of 4-byte big-endian bytes -> byte-interleaved"""
    n = len(words)
    return bytes(words[i][k] for k in range(4) for i in range(n))

def rot_float(f):
    u = struct.unpack('>I', struct.pack('>f', f))[0]
    return struct.pack('>I', ((u << 1) | (u >> 31)) & 0xFFFFFFFF)

def zig(v):
    return struct.pack('>I', ((v << 1) ^ (v >> 31)) & 0xFFFFFFFF)

def refs(ids):
    prev = 0; out = []
    for r in ids:
        out.append(zig(r - prev)); prev = r
    return interleave(out)

def bstr(s):
    b = s.encode('utf-8'); return struct.pack('<I', len(b)) + b

def chunk(name, data, compress=True):
    import lz4.block
    if compress:
        c = lz4.block.compress(data, store_size=False)
        return name + struct.pack('<III', len(c), len(data), 0) + c
    return name + struct.pack('<III', 0, len(data), 0) + data

def write_binary(path, parts, clock=14.0):
    classes = {}
    insts = []  # (classname, props dict)
    insts.append(('Workspace', {'Name': ('s', 'Workspace'), 'Gravity': ('f', 196.2)}))
    for p in parts:
        props = {
            'Name': ('s', p.name), 'Anchored': ('b', True), 'CanCollide': ('b', p.collide),
            'CFrame': ('cf', (p.pos, p.rot)), 'size': ('v3', p.size), 'Color3uint8': ('c3u8', p.color),
            'Material': ('e', p.mat), 'TopSurface': ('e', p.top), 'BottomSurface': ('e', p.bottom),
            'Transparency': ('f', p.transparency),
        }
        if p.cls == 'Part':
            props['shape'] = ('e', p.shape)
        insts.append((p.cls, props))
    insts.append(('Lighting', {'Name': ('s', 'Lighting'), 'ClockTime': ('f', clock)}))
    for i, (cls, _) in enumerate(insts):
        classes.setdefault(cls, []).append(i)
    names = sorted(classes)
    body = b''
    for cid, cls in enumerate(names):
        ids = classes[cls]
        data = struct.pack('<i', cid) + bstr(cls) + b'\x00' + struct.pack('<i', len(ids)) + refs(ids)
        body += chunk(b'INST', data)
    for cid, cls in enumerate(names):
        ids = classes[cls]
        pnames = sorted(insts[ids[0]][1])
        for pn in pnames:
            typ = insts[ids[0]][1][pn][0]
            vals = [insts[i][1][pn][1] for i in ids]
            if typ == 's':
                t, payload = 0x01, b''.join(bstr(v) for v in vals)
            elif typ == 'b':
                t, payload = 0x02, bytes(1 if v else 0 for v in vals)
            elif typ == 'f':
                t, payload = 0x04, interleave([rot_float(v) for v in vals])
            elif typ == 'e':
                t, payload = 0x12, interleave([struct.pack('>I', v) for v in vals])
            elif typ == 'v3':
                t = 0x0E
                payload = b''.join(interleave([rot_float(v[k]) for v in vals]) for k in range(3))
            elif typ == 'c3u8':
                t = 0x1A
                payload = b''.join(bytes(v[k] for v in vals) for k in range(3))
            elif typ == 'cf':
                t = 0x10; payload = b''
                for (pos, rot) in vals:
                    if tuple(rot) == IDENT:
                        payload += b'\x02'
                    else:
                        payload += b'\x00' + b''.join(struct.pack('<f', r) for r in rot)
                for k in range(3):
                    payload += interleave([rot_float(v[0][k]) for v in vals])
            data = struct.pack('<i', cid) + bstr(pn) + bytes([t]) + payload
            body += chunk(b'PROP', data)
    n = len(insts)
    ws = 0
    parents = [-1 if insts[i][0] in ('Workspace', 'Lighting') else ws for i in range(n)]
    body += chunk(b'PRNT', b'\x00' + struct.pack('<i', n) + refs(list(range(n))) + refs(parents))
    body += chunk(b'END\x00', b'</roblox>', compress=False)
    header = b'<roblox!' + bytes([0x89, 0xFF, 0x0D, 0x0A, 0x1A, 0x0A]) + struct.pack('<Hii', 0, len(names), n) + b'\x00' * 8
    with open(path, 'wb') as f:
        f.write(header + body)

if __name__ == '__main__':
    out = sys.argv[1] if len(sys.argv) > 1 else 'app/assets/maps'
    os.makedirs(out, exist_ok=True)
    write_xml(os.path.join(out, 'starter_plaza.rbxlx'), plaza())
    write_binary(os.path.join(out, 'sky_obby.rbxl'), obby(), clock=16.5)
    print('wrote demo places to', out)
