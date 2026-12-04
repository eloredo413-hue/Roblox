#!/usr/bin/env python3
"""Generates gb/assets.h for BrickPlay GB: background tiles, a 5x7 font, the figure's animation frames (drawn by
rotating its limbs, like the 2007 animation's joints) and the two stages. Run: python3 gb/gen_assets.py"""
import math
import os

OUT = os.path.join(os.path.dirname(os.path.abspath(__file__)), 'assets.h')


def tile_bytes(rows):
    out = []
    for r in rows:
        lo = hi = 0
        for i, ch in enumerate(r):
            c = int(ch)
            lo |= (c & 1) << (7 - i)
            hi |= ((c >> 1) & 1) << (7 - i)
        out += [lo, hi]
    return out


# ---------------------------------------------------------------- background tiles (0 white .. 3 black)
BG = {}
BG['SKY'] = ['00000000'] * 8
BG['CLOUD_L'] = ['00000000', '00000111', '00011000', '00100000', '01000000', '01000000', '00111111', '00000000']
BG['CLOUD_M'] = ['00111100', '11000011', '00000000', '00000000', '00000000', '00000000', '11111111', '00000000']
BG['CLOUD_R'] = ['00000000', '11100000', '00011000', '00000100', '00000010', '00000010', '11111100', '00000000']
BG['BRICK_TOP'] = ['01100110', '12211221', '22222222', '21111111', '21111111', '21111111', '21111111', '22222222']
BG['BRICK'] = ['11112111', '11112111', '11112111', '22222222', '21111111', '21111111', '21111111', '22222222']
BG['LAVA_TOP'] = ['00000000', '00300030', '03330333', '33333333', '33233332', '33333333', '32333323', '33333333']
BG['LAVA'] = ['33333333', '33323333', '33333333', '32333333', '33333323', '33333333', '33332333', '33333333']
BG['TRUSS'] = ['20000002', '22000022', '20200202', '20022002', '20022002', '20200202', '22000022', '22222222']
BG['SPRING'] = ['33333333', '32222223', '03000030', '00333300', '03000030', '00333300', '03000030', '22222222']
BG['PAD'] = ['22222222', '21111112', '21133112', '21333312', '21333312', '21133112', '21111112', '22222222']
BG['PAD_ON'] = ['22222222', '23333332', '23311332', '23111132', '23111132', '23311332', '23333332', '22222222']
BG['POLE'] = ['00033000'] * 8
BG['FLAG'] = ['00033000', '00033333', '00033333', '00033322', '00033322', '00033300', '00033000', '00033000']
BG['LAVA_TOP2'] = ['00000000', '03000300', '33303330', '33333333', '23333233', '33333333', '33233332', '33333333']
BG_ORDER = ['SKY', 'CLOUD_L', 'CLOUD_M', 'CLOUD_R', 'BRICK_TOP', 'BRICK', 'LAVA_TOP', 'LAVA', 'TRUSS', 'SPRING',
            'PAD', 'PAD_ON', 'POLE', 'FLAG']
BG_ID = {k: i for i, k in enumerate(BG_ORDER)}

# ---------------------------------------------------------------- 5x7 font, tiles 32..95 = ASCII
F = {
    ' ': ['     '] * 7,
    '0': [' ### ', '#   #', '#  ##', '# # #', '##  #', '#   #', ' ### '],
    '1': ['  #  ', ' ##  ', '  #  ', '  #  ', '  #  ', '  #  ', ' ### '],
    '2': [' ### ', '#   #', '    #', '   # ', '  #  ', ' #   ', '#####'],
    '3': ['#####', '   # ', '  #  ', '   # ', '    #', '#   #', ' ### '],
    '4': ['   # ', '  ## ', ' # # ', '#  # ', '#####', '   # ', '   # '],
    '5': ['#####', '#    ', '#### ', '    #', '    #', '#   #', ' ### '],
    '6': ['  ## ', ' #   ', '#    ', '#### ', '#   #', '#   #', ' ### '],
    '7': ['#####', '    #', '   # ', '  #  ', ' #   ', ' #   ', ' #   '],
    '8': [' ### ', '#   #', '#   #', ' ### ', '#   #', '#   #', ' ### '],
    '9': [' ### ', '#   #', '#   #', ' ####', '    #', '   # ', ' ##  '],
    'A': [' ### ', '#   #', '#   #', '#####', '#   #', '#   #', '#   #'],
    'B': ['#### ', '#   #', '#   #', '#### ', '#   #', '#   #', '#### '],
    'C': [' ### ', '#   #', '#    ', '#    ', '#    ', '#   #', ' ### '],
    'D': ['#### ', '#   #', '#   #', '#   #', '#   #', '#   #', '#### '],
    'E': ['#####', '#    ', '#    ', '#### ', '#    ', '#    ', '#####'],
    'F': ['#####', '#    ', '#    ', '#### ', '#    ', '#    ', '#    '],
    'G': [' ### ', '#   #', '#    ', '# ###', '#   #', '#   #', ' ####'],
    'H': ['#   #', '#   #', '#   #', '#####', '#   #', '#   #', '#   #'],
    'I': [' ### ', '  #  ', '  #  ', '  #  ', '  #  ', '  #  ', ' ### '],
    'J': ['  ###', '   # ', '   # ', '   # ', '   # ', '#  # ', ' ##  '],
    'K': ['#   #', '#  # ', '# #  ', '##   ', '# #  ', '#  # ', '#   #'],
    'L': ['#    ', '#    ', '#    ', '#    ', '#    ', '#    ', '#####'],
    'M': ['#   #', '## ##', '# # #', '# # #', '#   #', '#   #', '#   #'],
    'N': ['#   #', '#   #', '##  #', '# # #', '#  ##', '#   #', '#   #'],
    'O': [' ### ', '#   #', '#   #', '#   #', '#   #', '#   #', ' ### '],
    'P': ['#### ', '#   #', '#   #', '#### ', '#    ', '#    ', '#    '],
    'Q': [' ### ', '#   #', '#   #', '#   #', '# # #', '#  # ', ' ## #'],
    'R': ['#### ', '#   #', '#   #', '#### ', '# #  ', '#  # ', '#   #'],
    'S': [' ####', '#    ', '#    ', ' ### ', '    #', '    #', '#### '],
    'T': ['#####', '  #  ', '  #  ', '  #  ', '  #  ', '  #  ', '  #  '],
    'U': ['#   #', '#   #', '#   #', '#   #', '#   #', '#   #', ' ### '],
    'V': ['#   #', '#   #', '#   #', '#   #', '#   #', ' # # ', '  #  '],
    'W': ['#   #', '#   #', '#   #', '# # #', '# # #', '# # #', ' # # '],
    'X': ['#   #', '#   #', ' # # ', '  #  ', ' # # ', '#   #', '#   #'],
    'Y': ['#   #', '#   #', ' # # ', '  #  ', '  #  ', '  #  ', '  #  '],
    'Z': ['#####', '    #', '   # ', '  #  ', ' #   ', '#    ', '#####'],
    '!': ['  #  ', '  #  ', '  #  ', '  #  ', '  #  ', '     ', '  #  '],
    ':': ['     ', '  #  ', '  #  ', '     ', '  #  ', '  #  ', '     '],
    '-': ['     ', '     ', '     ', ' ### ', '     ', '     ', '     '],
    '.': ['     ', '     ', '     ', '     ', '     ', ' ##  ', ' ##  '],
    '(': ['   # ', '  #  ', ' #   ', ' #   ', ' #   ', '  #  ', '   # '],
    ')': [' #   ', '  #  ', '   # ', '   # ', '   # ', '  #  ', ' #   '],
}


def font_tile(ch):
    g = F.get(ch)
    if g is None:
        return ['00000000'] * 8
    rows = []
    for r in g:
        rows.append('0' + ''.join('3' if c == '#' else '0' for c in r) + '00')
    rows.append('00000000')
    return rows


# ---------------------------------------------------------------- the figure, 16x24, drawn with rotated limbs
W, H = 16, 24


def draw_figure(arm, leg, arm_far=None, leg_far=None, arms_behind_head=False):
    """Side view facing right. Angles in radians, positive = forward (toward +x), 0 = straight down.
    Parts are filled in back-to-front order, then the whole figure and its near arm get a black outline."""
    if arm_far is None:
        arm_far = -arm
    if leg_far is None:
        leg_far = -leg
    px = [[0] * W for _ in range(H)]
    part = [[0] * W for _ in range(H)]

    def rect(x0, y0, x1, y1, c, pid):
        for y in range(H):
            for x in range(W):
                if x0 <= x + 0.5 <= x1 and y0 <= y + 0.5 <= y1:
                    px[y][x] = c
                    part[y][x] = pid

    def limb(pivx, pivy, ang, length, width, c, pid):
        s_, co = math.sin(ang), math.cos(ang)
        for y in range(H):
            for x in range(W):
                dx, dy = x + 0.5 - pivx, y + 0.5 - pivy
                along = dx * s_ + dy * co
                across = dx * co - dy * s_
                if -1.2 <= along <= length and abs(across) <= width / 2:
                    px[y][x] = c
                    part[y][x] = pid

    limb(8.0, 15.0, leg_far, 7.5, 3.4, 3, 1)       # far leg
    limb(8.0, 9.0, arm_far, 8.5, 3.0, 1, 2)        # far arm
    rect(5, 8, 11, 15.5, 2, 3)                     # torso
    limb(8.0, 15.0, leg, 7.5, 3.4, 3, 4)           # near leg
    if arms_behind_head:
        limb(8.0, 9.0, arm, 8.5, 3.6, 1, 6)        # near arm, raised: only its hand shows above the head
    rect(5, 3, 11, 8.5, 1, 5)                      # head
    for (x, y) in ((5, 3), (10, 3), (5, 8), (10, 8)):
        if part[y][x] == 5:
            px[y][x] = 0
            part[y][x] = 0
    px[5][9] = 3                                   # eye
    px[7][8] = 3; px[7][9] = 3                     # smile
    if not arms_behind_head:
        limb(8.0, 9.0, arm, 7.5, 3.6, 1, 6)        # near arm
    out = [row[:] for row in px]
    for y in range(H):
        for x in range(W):
            nb = [(x + dx, y + dy) for dx, dy in ((1, 0), (-1, 0), (0, 1), (0, -1))]
            nb = [(a, b) for a, b in nb if 0 <= a < W and 0 <= b < H]
            if part[y][x] == 0:
                if any(part[b][a] != 0 for a, b in nb):
                    out[y][x] = 3
            elif part[y][x] == 6 and not arms_behind_head:
                if any(part[b][a] not in (6, 0) for a, b in nb):
                    out[y][x] = 3
    return out


def figure_tiles(px):
    tiles = []
    for ty in range(3):
        for tx in range(2):
            rows = []
            for y in range(8):
                rows.append(''.join(str(px[ty * 8 + y][tx * 8 + x]) for x in range(8)))
            tiles.append(rows)
    return tiles


FRAMES = [
    draw_figure(0.0, 0.0),                    # 0 stand
    draw_figure(0.9, -0.8),                   # 1 run: near arm forward, near leg back
    draw_figure(0.45, -0.4),                  # 2
    draw_figure(-0.45, 0.4),                  # 3
    draw_figure(-0.9, 0.8),                   # 4
    draw_figure(3.14, 0.0, 3.14, 0.0, True),  # 5 jump / fall / climb: both arms straight up
    draw_figure(2.3, 0.0, 2.3, 0.0, True),    # 6 arms coming down
    draw_figure(1.5, 0.0, 1.5, 0.0),          # 7 arms level
]
DEBRIS = [
    ['00000000', '01111110', '11111111', '11111131', '11111111', '11111311', '11113311', '01111110'],  # head
    ['22222222', '22222222', '22222222', '22222222', '22222222', '22222222', '22222222', '22222222'],  # torso
    ['00011000', '00111000', '00111000', '00111000', '00111000', '00111000', '00111000', '00011000'],  # arm
    ['00333300', '00333300', '00333300', '00333300', '00333300', '00333300', '00333300', '00333300'],  # leg
]

# ---------------------------------------------------------------- stages: 128 x 17
MW, MH = 128, 17


class Stage:
    def __init__(self, name):
        self.name = name
        self.g = [['.'] * MW for _ in range(MH)]
        self.start = (2, 13)

    def put(self, x, y, c):
        if 0 <= x < MW and 0 <= y < MH:
            self.g[y][x] = c

    def plat(self, x, y, w, h=1):
        for yy in range(y, min(MH, y + h)):
            for xx in range(x, x + w):
                self.put(xx, yy, '#')

    def ground(self, x0, x1, top=14):
        self.plat(x0, top, x1 - x0 + 1, MH - top)

    def lava(self, x0, x1, top=15):
        for y in range(top, MH):
            for x in range(x0, x1 + 1):
                self.put(x, y, 'L')

    def truss(self, x, y0, y1):
        for y in range(y0, y1 + 1):
            self.put(x, y, 'H')

    def cloud(self, x, y, w=3):
        self.put(x, y, 'c')
        for i in range(1, w - 1):
            self.put(x + i, y, 'm')
        self.put(x + w - 1, y, 'C')

    def flag(self, x, ytop, ybase):
        self.put(x, ytop, 'F')
        for y in range(ytop + 1, ybase + 1):
            self.put(x, y, 'P')

    def tiles(self):
        out = []
        for y in range(MH):
            for x in range(MW):
                c = self.g[y][x]
                above = self.g[y - 1][x] if y > 0 else '.'
                if c == '#':
                    t = 'BRICK' if above in '#S' else 'BRICK_TOP'
                elif c == 'L':
                    t = 'LAVA' if above == 'L' else 'LAVA_TOP'
                else:
                    t = {'.': 'SKY', 'c': 'CLOUD_L', 'm': 'CLOUD_M', 'C': 'CLOUD_R', 'H': 'TRUSS', 'S': 'SPRING',
                         'K': 'PAD', 'F': 'FLAG', 'P': 'POLE'}[c]
                out.append(BG_ID[t])
        return out


def stage1():
    s = Stage('BRICK PLAZA')
    for (x, y, w) in ((3, 2, 4), (17, 1, 3), (33, 3, 5), (52, 1, 4), (70, 2, 3), (88, 1, 4), (108, 3, 3), (120, 1, 3)):
        s.cloud(x, y, w)
    s.ground(0, 20)
    s.put(2, 14, 'K')
    s.plat(7, 12, 3)
    s.plat(11, 10, 4)
    s.lava(21, 24)
    s.ground(25, 50)
    s.plat(30, 6, 8)                # truss tower top
    s.truss(29, 5, 13)
    s.plat(40, 9, 5)
    s.put(45, 13, 'S')              # spring on the ground
    s.plat(48, 4, 8)                # high ledge reached with the spring
    s.ground(51, 70)
    s.put(58, 14, 'K')              # checkpoint
    s.plat(60, 11, 3)
    s.lava(71, 95)
    for (x, y, w) in ((73, 13, 2), (77, 11, 2), (81, 12, 2), (85, 10, 2), (89, 12, 2), (93, 13, 2)):
        s.plat(x, y, w)
    s.ground(96, 127)
    s.plat(104, 12, 2, 2)
    s.plat(110, 10, 3, 4)
    s.flag(121, 6, 13)
    s.start = (2, 13)
    return s


def stage2():
    s = Stage('SKY OBBY')
    for (x, y, w) in ((5, 2, 3), (25, 1, 4), (44, 3, 3), (66, 1, 5), (90, 2, 3), (115, 1, 4)):
        s.cloud(x, y, w)
    s.lava(0, 127, 15)
    s.plat(0, 13, 7, 2)
    s.put(2, 13, 'K')
    for (x, y, w) in ((9, 12, 2), (13, 10, 2), (17, 9, 3)):
        s.plat(x, y, w)
    s.plat(21, 13, 3, 2)
    s.truss(22, 5, 12)
    s.plat(23, 5, 5)
    for (x, y, w) in ((30, 7, 2), (34, 9, 1), (37, 11, 1)):
        s.plat(x, y, w)
    s.plat(40, 12, 6, 3)
    s.put(42, 12, 'K')
    s.plat(47, 13, 3, 2)
    s.put(48, 12, 'S')
    s.plat(50, 3, 6)
    for (x, y, w) in ((58, 6, 2), (62, 9, 2), (66, 12, 2)):
        s.plat(x, y, w)
    s.plat(69, 12, 6, 3)
    for y in (9, 10, 11):           # a kill brick wall to jump over
        s.put(72, y, 'L')
    s.plat(77, 12, 6, 3)
    s.put(79, 12, 'K')
    s.plat(84, 13, 3, 2)
    s.truss(85, 3, 12)
    s.plat(86, 3, 7)
    for (x, y, w) in ((96, 6, 2), (100, 8, 2), (104, 10, 2)):
        s.plat(x, y, w)
    s.plat(108, 12, 20, 3)
    s.flag(122, 5, 11)
    s.start = (2, 12)
    return s


def c_array(name, data, per_line=16):
    lines = []
    for i in range(0, len(data), per_line):
        lines.append('    ' + ', '.join('0x%02X' % b for b in data[i:i + per_line]) + ',')
    return 'const uint8_t %s[%d] = {\n%s\n};\n' % (name, len(data), '\n'.join(lines))


def main():
    out = ['// Generated by gen_assets.py. Do not edit.', '#include <stdint.h>', '']
    for k in BG_ORDER:
        out.append('#define T_%s %d' % (k, BG_ID[k]))
    out.append('#define BG_TILE_COUNT %d' % len(BG_ORDER))
    bg = []
    for k in BG_ORDER:
        bg += tile_bytes(BG[k])
    out.append(c_array('bg_tiles', bg))
    out.append(c_array('lava_top_frames', tile_bytes(BG['LAVA_TOP']) + tile_bytes(BG['LAVA_TOP2'])))
    font = []
    for c in range(32, 96):
        font += tile_bytes(font_tile(chr(c)))
    out.append(c_array('font_tiles', font))
    spr = []
    for f in FRAMES:
        for t in figure_tiles(f):
            spr += tile_bytes(t)
    for t in DEBRIS:
        spr += tile_bytes(t)
    out.append('#define SPR_DEBRIS %d' % (len(FRAMES) * 6))
    out.append(c_array('sprite_tiles', spr))
    out.append('#define SPRITE_TILE_COUNT %d' % (len(spr) // 16))
    out.append('#define MAP_W %d' % MW)
    out.append('#define MAP_H %d' % MH)
    stages = [stage1(), stage2()]
    for i, s in enumerate(stages):
        out.append(c_array('stage%d_map' % i, s.tiles()))
    out.append('const uint8_t * const stage_maps[%d] = { %s };' % (len(stages), ', '.join('stage%d_map' % i for i in range(len(stages)))))
    out.append('const char * const stage_names[%d] = { %s };' % (len(stages), ', '.join('"%s"' % s.name for s in stages)))
    out.append('const uint8_t stage_start[%d] = { %s };' % (len(stages) * 2, ', '.join('%d, %d' % s.start for s in stages)))
    out.append('#define STAGE_COUNT %d' % len(stages))
    open(OUT, 'w').write('\n'.join(out) + '\n')
    # a text preview of the figure frames, for checking by eye
    for i, f in enumerate(FRAMES[5:8]):
        print('frame', i)
        for row in f:
            print(''.join(' .o#'[c] for c in row))


if __name__ == '__main__':
    main()
