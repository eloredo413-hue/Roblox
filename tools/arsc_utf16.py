#!/usr/bin/env python3
"""Rewrites an APK's resources.arsc so that every string pool is UTF-16.

aapt2 writes UTF-8 string pools, which Android only reads from 2.2 (API 8) on. On Android 1.5-2.1 the resource
table then can't be read at all and, among other things, the launcher shows the default icon instead of the app's.
Usage: arsc_utf16.py in.arsc out.arsc
"""
import struct
import sys

RES_STRING_POOL = 0x0001
RES_TABLE = 0x0002
RES_TABLE_PACKAGE = 0x0200
UTF8_FLAG = 1 << 8


def read_utf8_len(d, p):
    n = d[p]
    if n & 0x80:
        return ((n & 0x7F) << 8) | d[p + 1], p + 2
    return n, p + 1


def utf16_pool(chunk):
    typ, hsize, size, count, scount, flags, sstart, ystart = struct.unpack_from('<HHIIIIII', chunk, 0)
    if not flags & UTF8_FLAG:
        return chunk
    offs = struct.unpack_from('<%dI' % count, chunk, hsize)
    soffs = struct.unpack_from('<%dI' % scount, chunk, hsize + 4 * count)
    strings = []
    for o in offs:
        p = sstart + o
        _, p = read_utf8_len(chunk, p)        # length in characters
        blen, p = read_utf8_len(chunk, p)     # length in bytes
        strings.append(chunk[p:p + blen].decode('utf-8'))
    styles = chunk[ystart:size] if scount else b''
    data = bytearray()
    new_offs = []
    for s in strings:
        new_offs.append(len(data))
        u = s.encode('utf-16-le')
        n = len(u) // 2
        if n > 0x7FFF:
            data += struct.pack('<HH', 0x8000 | (n >> 16), n & 0xFFFF)
        else:
            data += struct.pack('<H', n)
        data += u + b'\0\0'
    while len(data) % 4:
        data += b'\0'
    header_and_offsets = 28 + 4 * count + 4 * scount
    new_sstart = header_and_offsets
    new_ystart = new_sstart + len(data) if scount else 0
    total = header_and_offsets + len(data) + len(styles)
    out = bytearray(struct.pack('<HHIIIIII', RES_STRING_POOL, 28, total, count, scount, flags & ~UTF8_FLAG,
                                new_sstart, new_ystart))
    out += struct.pack('<%dI' % count, *new_offs)
    out += struct.pack('<%dI' % scount, *soffs)
    out += data + styles
    return bytes(out)


def chunks(d, p, end):
    while p < end:
        typ, hsize, size = struct.unpack_from('<HHI', d, p)
        yield p, typ, hsize, size
        p += size


def convert_package(pkg):
    typ, hsize, size = struct.unpack_from('<HHI', pkg, 0)
    type_off, key_off = struct.unpack_from('<I', pkg, 268)[0], struct.unpack_from('<I', pkg, 276)[0]
    header = bytearray(pkg[:hsize])
    body = bytearray()
    for p, ctyp, _, csize in chunks(pkg, hsize, size):
        c = pkg[p:p + csize]
        if ctyp == RES_STRING_POOL:
            if p == type_off:
                struct.pack_into('<I', header, 268, hsize + len(body))
            elif p == key_off:
                struct.pack_into('<I', header, 276, hsize + len(body))
            c = utf16_pool(c)
        body += c
    struct.pack_into('<I', header, 4, hsize + len(body))
    return bytes(header + body)


def convert(d):
    typ, hsize, size = struct.unpack_from('<HHI', d, 0)
    assert typ == RES_TABLE
    out = bytearray(d[:hsize])
    for p, ctyp, _, csize in chunks(d, hsize, size):
        c = d[p:p + csize]
        if ctyp == RES_STRING_POOL:
            c = utf16_pool(c)
        elif ctyp == RES_TABLE_PACKAGE:
            c = convert_package(c)
        out += c
    struct.pack_into('<I', out, 4, len(out))
    return bytes(out)


if __name__ == '__main__':
    src = open(sys.argv[1], 'rb').read()
    open(sys.argv[2], 'wb').write(convert(src))
