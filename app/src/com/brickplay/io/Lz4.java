package com.brickplay.io;

import java.io.IOException;

/** Minimal LZ4 block-format decompressor. */
public final class Lz4 {
    private Lz4() {}

    public static byte[] decompress(byte[] src, int off, int len, int outLen) throws IOException {
        byte[] dst = new byte[outLen];
        int sp = off, end = off + len, dp = 0;
        try {
            while (sp < end) {
                int token = src[sp++] & 0xFF;
                int lit = token >>> 4;
                if (lit == 15) {
                    int b;
                    do { b = src[sp++] & 0xFF; lit += b; } while (b == 255);
                }
                System.arraycopy(src, sp, dst, dp, lit);
                sp += lit; dp += lit;
                if (sp >= end) break;
                int offset = (src[sp] & 0xFF) | ((src[sp + 1] & 0xFF) << 8);
                sp += 2;
                if (offset == 0) throw new IOException("lz4: zero offset");
                int ml = token & 15;
                if (ml == 15) {
                    int b;
                    do { b = src[sp++] & 0xFF; ml += b; } while (b == 255);
                }
                ml += 4;
                int mp = dp - offset;
                if (mp < 0) throw new IOException("lz4: bad offset");
                for (int i = 0; i < ml; i++) dst[dp++] = dst[mp++];
            }
        } catch (ArrayIndexOutOfBoundsException e) {
            throw new IOException("lz4: corrupt data");
        }
        if (dp != outLen) throw new IOException("lz4: size mismatch " + dp + " != " + outLen);
        return dst;
    }
}
