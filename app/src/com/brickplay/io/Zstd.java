package com.brickplay.io;

import java.io.IOException;

/**
 * Small, self-contained Zstandard (RFC 8878) frame decompressor.
 * Written for clarity rather than speed; place files are only a few MB.
 */
public final class Zstd {
    public static final int MAGIC = 0xFD2FB528;

    private Zstd() {}

    public static boolean isZstd(byte[] b, int off, int len) {
        return len >= 4 && readLE32(b, off) == MAGIC;
    }

    public static byte[] decompress(byte[] src, int off, int len, int outLen) throws IOException {
        try {
            return new Zstd.Decoder(src, off, len, outLen).run();
        } catch (ArrayIndexOutOfBoundsException e) {
            throw new IOException("zstd: corrupt data");
        }
    }

    static int readLE32(byte[] b, int p) {
        return (b[p] & 0xFF) | ((b[p + 1] & 0xFF) << 8) | ((b[p + 2] & 0xFF) << 16) | ((b[p + 3] & 0xFF) << 24);
    }

    static int highBit(int v) { return 31 - Integer.numberOfLeadingZeros(v); }

    // ------------------------------------------------------------------ bit readers

    /** Forward little-endian bit reader (used for FSE table headers). */
    static final class FwdBits {
        final byte[] b; final int start; long bitPos;
        FwdBits(byte[] b, int start) { this.b = b; this.start = start; }
        int read(int n) {
            int v = peek(n); bitPos += n; return v;
        }
        int peek(int n) {
            long v = 0;
            int byteIdx = start + (int) (bitPos >>> 3);
            for (int i = 0; i < 4; i++) {
                int idx = byteIdx + i;
                int bv = idx < b.length ? (b[idx] & 0xFF) : 0;
                v |= ((long) bv) << (8 * i);
            }
            return (int) ((v >>> (bitPos & 7)) & ((1L << n) - 1));
        }
        int bytesUsed() { return (int) ((bitPos + 7) >>> 3); }
    }

    /** Backward bit reader: reads from the end of the stream towards its start. */
    static final class BackBits {
        final byte[] b; final int start; long pos; // pos = number of unread bits
        BackBits(byte[] b, int start, int len) throws IOException {
            this.b = b; this.start = start;
            if (len <= 0) throw new IOException("zstd: empty bitstream");
            int last = b[start + len - 1] & 0xFF;
            if (last == 0) throw new IOException("zstd: bad bitstream end");
            pos = (long) (len - 1) * 8 + highBit(last);
        }
        private int bitsAt(long p, int n) {
            // n bits starting at absolute bit p (p >= 0)
            int byteIdx = start + (int) (p >>> 3);
            long v = 0;
            for (int i = 0; i < 8; i++) {
                int idx = byteIdx + i;
                if (idx >= b.length) break;
                v |= ((long) (b[idx] & 0xFF)) << (8 * i);
            }
            return (int) ((v >>> (p & 7)) & ((1L << n) - 1));
        }
        int peek(int n) {
            if (n == 0) return 0;
            if (pos >= n) return bitsAt(pos - n, n);
            if (pos <= 0) return 0;
            int have = (int) pos;
            return bitsAt(0, have) << (n - have);
        }
        int read(int n) { int v = peek(n); pos -= n; return v; }
        void skip(int n) { pos -= n; }
        boolean overflowed() { return pos < 0; }
    }

    // ------------------------------------------------------------------ FSE

    static final class FseTable {
        int log;
        int[] sym, nbBits, base;
    }

    static int readFseHeader(byte[] b, int p, int maxSym, int maxLog, short[] norm, int[] outMaxSym, int[] outLog) throws IOException {
        FwdBits bits = new FwdBits(b, p);
        int log = bits.read(4) + 5;
        if (log > maxLog) throw new IOException("zstd: FSE log too large");
        int remaining = (1 << log) + 1;
        int threshold = 1 << log;
        int nb = log + 1;
        int s = 0;
        boolean prev0 = false;
        while (remaining > 1 && s <= maxSym) {
            if (prev0) {
                int r;
                do {
                    r = bits.read(2);
                    for (int i = 0; i < r; i++) { if (s > maxSym) throw new IOException("zstd: fse sym"); norm[s++] = 0; }
                } while (r == 3);
                if (s > maxSym) break;
            }
            int max = (2 * threshold - 1) - remaining;
            int v = bits.peek(nb);
            int count;
            if ((v & (threshold - 1)) < max) {
                count = v & (threshold - 1);
                bits.bitPos += nb - 1;
            } else {
                count = v & (2 * threshold - 1);
                if (count >= threshold) count -= max;
                bits.bitPos += nb;
            }
            count--;
            remaining -= count < 0 ? -count : count;
            norm[s++] = (short) count;
            prev0 = count == 0;
            while (remaining < threshold) { nb--; threshold >>= 1; }
        }
        if (remaining != 1) throw new IOException("zstd: bad FSE header");
        outMaxSym[0] = s - 1;
        outLog[0] = log;
        return bits.bytesUsed();
    }

    static FseTable buildFse(short[] norm, int maxSym, int log) {
        int size = 1 << log;
        FseTable t = new FseTable();
        t.log = log;
        t.sym = new int[size]; t.nbBits = new int[size]; t.base = new int[size];
        int[] next = new int[maxSym + 1];
        int high = size - 1;
        for (int s = 0; s <= maxSym; s++) {
            if (norm[s] == -1) { t.sym[high--] = s; next[s] = 1; }
            else next[s] = norm[s];
        }
        int step = (size >>> 1) + (size >>> 3) + 3, mask = size - 1, pos = 0;
        for (int s = 0; s <= maxSym; s++) {
            for (int i = 0; i < norm[s]; i++) {
                t.sym[pos] = s;
                do { pos = (pos + step) & mask; } while (pos > high);
            }
        }
        for (int u = 0; u < size; u++) {
            int s = t.sym[u];
            int ns = next[s]++;
            int nb = log - highBit(ns);
            t.nbBits[u] = nb;
            t.base[u] = (ns << nb) - size;
        }
        return t;
    }

    static FseTable rleFse(int symbol) {
        FseTable t = new FseTable();
        t.log = 0;
        t.sym = new int[] { symbol }; t.nbBits = new int[] { 0 }; t.base = new int[] { 0 };
        return t;
    }

    // ------------------------------------------------------------------ constants

    static final int[] LL_BASE = { 0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 18, 20, 22, 24, 28, 32, 40,
            48, 64, 128, 256, 512, 1024, 2048, 4096, 8192, 16384, 32768, 65536 };
    static final int[] LL_BITS = { 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1, 1, 1, 1, 2, 2, 3, 3,
            4, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16 };
    static final int[] ML_BASE = { 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26,
            27, 28, 29, 30, 31, 32, 33, 34, 35, 37, 39, 41, 43, 47, 51, 59, 67, 83, 99, 131, 259, 515, 1027, 2051,
            4099, 8195, 16387, 32771, 65539 };
    static final int[] ML_BITS = { 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
            0, 0, 0, 0, 0, 0, 0, 0, 1, 1, 1, 1, 2, 2, 3, 3, 4, 4, 5, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16 };
    static final short[] LL_DEFAULT = { 4, 3, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 1, 1, 1, 2, 2, 2, 2, 2, 2, 2, 2, 2, 3, 2, 1, 1, 1, 1, 1,
            -1, -1, -1, -1 };
    static final short[] ML_DEFAULT = { 1, 4, 3, 2, 2, 2, 2, 2, 2, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1,
            1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, -1, -1, -1, -1, -1, -1, -1 };
    static final short[] OF_DEFAULT = { 1, 1, 1, 1, 1, 1, 2, 2, 2, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, -1, -1, -1, -1, -1 };

    // ------------------------------------------------------------------ decoder

    static final class Decoder {
        final byte[] src; int p; final int end;
        final byte[] out; int op;
        // persistent state within a frame
        int[] hufSym, hufBits; int hufMaxBits; boolean hasHuf;
        FseTable llT, ofT, mlT;
        final int[] rep = new int[3];
        byte[] lits = new byte[1 << 17];

        Decoder(byte[] src, int off, int len, int outLen) {
            this.src = src; this.p = off; this.end = off + len; this.out = new byte[outLen];
        }

        byte[] run() throws IOException {
            while (p < end) {
                int magic = readLE32(src, p);
                if ((magic & 0xFFFFFFF0) == 0x184D2A50) { // skippable frame
                    int sz = readLE32(src, p + 4);
                    p += 8 + sz;
                    continue;
                }
                if (magic != MAGIC) throw new IOException("zstd: bad magic");
                p += 4;
                frame();
            }
            if (op != out.length) throw new IOException("zstd: size mismatch " + op + " != " + out.length);
            return out;
        }

        void frame() throws IOException {
            int fhd = src[p++] & 0xFF;
            int fcsFlag = fhd >>> 6;
            boolean single = (fhd & 0x20) != 0;
            boolean checksum = (fhd & 0x04) != 0;
            int dictFlag = fhd & 3;
            if (!single) p++; // window descriptor
            int[] dictSizes = { 0, 1, 2, 4 };
            if (dictFlag != 0) throw new IOException("zstd: dictionaries unsupported");
            p += dictSizes[dictFlag];
            int fcsSize = fcsFlag == 0 ? (single ? 1 : 0) : (fcsFlag == 1 ? 2 : fcsFlag == 2 ? 4 : 8);
            p += fcsSize;
            rep[0] = 1; rep[1] = 4; rep[2] = 8;
            hasHuf = false; llT = ofT = mlT = null;
            boolean last;
            do {
                int h = (src[p] & 0xFF) | ((src[p + 1] & 0xFF) << 8) | ((src[p + 2] & 0xFF) << 16);
                p += 3;
                last = (h & 1) != 0;
                int type = (h >>> 1) & 3;
                int size = h >>> 3;
                if (type == 0) {
                    System.arraycopy(src, p, out, op, size);
                    p += size; op += size;
                } else if (type == 1) {
                    byte v = src[p++];
                    for (int i = 0; i < size; i++) out[op++] = v;
                } else if (type == 2) {
                    compressedBlock(p, size);
                    p += size;
                } else throw new IOException("zstd: reserved block type");
            } while (!last);
            if (checksum) p += 4;
        }

        void compressedBlock(int bp, int size) throws IOException {
            int bend = bp + size;
            // ---- literals
            int b0 = src[bp] & 0xFF;
            int ltype = b0 & 3;
            int sf = (b0 >>> 2) & 3;
            int regen, csize = 0, hdr;
            if (ltype == 0 || ltype == 1) {
                if (sf == 0 || sf == 2) { regen = b0 >>> 3; hdr = 1; }
                else if (sf == 1) { regen = (b0 >>> 4) + ((src[bp + 1] & 0xFF) << 4); hdr = 2; }
                else { regen = (b0 >>> 4) + ((src[bp + 1] & 0xFF) << 4) + ((src[bp + 2] & 0xFF) << 12); hdr = 3; }
            } else {
                long hv = 0;
                int hb = sf < 2 ? 3 : sf == 2 ? 4 : 5;
                for (int i = 0; i < hb; i++) hv |= ((long) (src[bp + i] & 0xFF)) << (8 * i);
                if (sf < 2) { regen = (int) ((hv >>> 4) & 0x3FF); csize = (int) ((hv >>> 14) & 0x3FF); }
                else if (sf == 2) { regen = (int) ((hv >>> 4) & 0x3FFF); csize = (int) ((hv >>> 18) & 0x3FFF); }
                else { regen = (int) ((hv >>> 4) & 0x3FFFF); csize = (int) ((hv >>> 22) & 0x3FFFF); }
                hdr = hb;
            }
            if (lits.length < regen) lits = new byte[regen];
            int q = bp + hdr;
            if (ltype == 0) {
                System.arraycopy(src, q, lits, 0, regen);
                q += regen;
            } else if (ltype == 1) {
                byte v = src[q++];
                for (int i = 0; i < regen; i++) lits[i] = v;
            } else {
                int cend = q + csize;
                if (ltype == 2) q = readHuffTree(q);
                else if (!hasHuf) throw new IOException("zstd: treeless without tree");
                boolean four = !(ltype == 2 && sf == 0) && !(ltype == 3 && sf == 0);
                if (!four) {
                    decodeHuffStream(q, cend - q, 0, regen);
                } else {
                    int s1 = (src[q] & 0xFF) | ((src[q + 1] & 0xFF) << 8);
                    int s2 = (src[q + 2] & 0xFF) | ((src[q + 3] & 0xFF) << 8);
                    int s3 = (src[q + 4] & 0xFF) | ((src[q + 5] & 0xFF) << 8);
                    int sp = q + 6;
                    int s4 = cend - sp - s1 - s2 - s3;
                    int seg = (regen + 3) / 4;
                    decodeHuffStream(sp, s1, 0, seg); sp += s1;
                    decodeHuffStream(sp, s2, seg, seg); sp += s2;
                    decodeHuffStream(sp, s3, 2 * seg, seg); sp += s3;
                    decodeHuffStream(sp, s4, 3 * seg, regen - 3 * seg);
                }
                q = cend;
            }
            // ---- sequences
            int nbSeq = src[q++] & 0xFF;
            if (nbSeq >= 128) {
                if (nbSeq < 255) nbSeq = ((nbSeq - 128) << 8) + (src[q++] & 0xFF);
                else { nbSeq = (src[q] & 0xFF) + ((src[q + 1] & 0xFF) << 8) + 0x7F00; q += 2; }
            }
            if (nbSeq == 0) {
                System.arraycopy(lits, 0, out, op, regen);
                op += regen;
                return;
            }
            int modes = src[q++] & 0xFF;
            int[] qq = { q };
            llT = seqTable((modes >>> 6) & 3, qq, 35, 9, LL_DEFAULT, 6, llT);
            ofT = seqTable((modes >>> 4) & 3, qq, 31, 8, OF_DEFAULT, 5, ofT);
            mlT = seqTable((modes >>> 2) & 3, qq, 52, 9, ML_DEFAULT, 6, mlT);
            q = qq[0];
            BackBits bits = new BackBits(src, q, bend - q);
            int llS = bits.read(llT.log), ofS = bits.read(ofT.log), mlS = bits.read(mlT.log);
            int lp = 0;
            for (int i = 0; i < nbSeq; i++) {
                int ofCode = ofT.sym[ofS], mlCode = mlT.sym[mlS], llCode = llT.sym[llS];
                int ofv = (1 << ofCode) + bits.read(ofCode);
                int ml = ML_BASE[mlCode] + bits.read(ML_BITS[mlCode]);
                int ll = LL_BASE[llCode] + bits.read(LL_BITS[llCode]);
                int off;
                if (ofv > 3) {
                    off = ofv - 3;
                    rep[2] = rep[1]; rep[1] = rep[0]; rep[0] = off;
                } else {
                    int idx = ofv - 1 + (ll == 0 ? 1 : 0);
                    if (idx == 0) off = rep[0];
                    else {
                        off = idx == 1 ? rep[1] : idx == 2 ? rep[2] : rep[0] - 1;
                        if (idx != 1) rep[2] = rep[1];
                        rep[1] = rep[0]; rep[0] = off;
                    }
                }
                System.arraycopy(lits, lp, out, op, ll);
                lp += ll; op += ll;
                int mp = op - off;
                if (mp < 0 || off <= 0) throw new IOException("zstd: bad offset");
                for (int k = 0; k < ml; k++) out[op++] = out[mp++];
                if (i != nbSeq - 1) {
                    llS = llT.base[llS] + bits.read(llT.nbBits[llS]);
                    mlS = mlT.base[mlS] + bits.read(mlT.nbBits[mlS]);
                    ofS = ofT.base[ofS] + bits.read(ofT.nbBits[ofS]);
                }
            }
            int rest = regen - lp;
            System.arraycopy(lits, lp, out, op, rest);
            op += rest;
        }

        FseTable seqTable(int mode, int[] q, int maxSym, int maxLog, short[] def, int defLog, FseTable prev) throws IOException {
            switch (mode) {
                case 0: return buildFse(def, def.length - 1, defLog);
                case 1: return rleFse(src[q[0]++] & 0xFF);
                case 2: {
                    short[] norm = new short[maxSym + 1];
                    int[] ms = new int[1], lg = new int[1];
                    q[0] += readFseHeader(src, q[0], maxSym, maxLog, norm, ms, lg);
                    return buildFse(norm, ms[0], lg[0]);
                }
                default:
                    if (prev == null) throw new IOException("zstd: repeat without table");
                    return prev;
            }
        }

        int readHuffTree(int q) throws IOException {
            int hb = src[q++] & 0xFF;
            int[] w = new int[256];
            int n;
            if (hb >= 128) {
                n = hb - 127;
                for (int i = 0; i < n; i++) {
                    int byt = src[q + i / 2] & 0xFF;
                    w[i] = (i & 1) == 0 ? byt >>> 4 : byt & 15;
                }
                q += (n + 1) / 2;
            } else {
                short[] norm = new short[256];
                int[] ms = new int[1], lg = new int[1];
                int used = readFseHeader(src, q, 255, 6, norm, ms, lg);
                FseTable t = buildFse(norm, ms[0], lg[0]);
                BackBits bits = new BackBits(src, q + used, hb - used);
                int s1 = bits.read(t.log), s2 = bits.read(t.log);
                n = 0;
                while (true) {
                    w[n++] = t.sym[s1];
                    s1 = t.base[s1] + bits.read(t.nbBits[s1]);
                    if (bits.overflowed()) { w[n++] = t.sym[s2]; break; }
                    w[n++] = t.sym[s2];
                    s2 = t.base[s2] + bits.read(t.nbBits[s2]);
                    if (bits.overflowed()) { w[n++] = t.sym[s1]; break; }
                    if (n > 254) throw new IOException("zstd: too many huffman weights");
                }
                q += hb;
            }
            int total = 0;
            for (int i = 0; i < n; i++) if (w[i] > 0) total += 1 << (w[i] - 1);
            if (total == 0) throw new IOException("zstd: empty huffman");
            int maxBits = highBit(total) + 1;
            int restw = (1 << maxBits) - total;
            if (Integer.bitCount(restw) != 1) throw new IOException("zstd: bad huffman weights");
            w[n] = highBit(restw) + 1;
            int numSym = n + 1;
            int size = 1 << maxBits;
            hufSym = new int[size];
            hufBits = new int[size];
            int pos = 0;
            for (int weight = 1; weight <= maxBits; weight++) {
                int span = 1 << (weight - 1);
                int nb = maxBits + 1 - weight;
                for (int s = 0; s < numSym; s++) {
                    if (w[s] != weight) continue;
                    for (int k = 0; k < span; k++) { hufSym[pos] = s; hufBits[pos] = nb; pos++; }
                }
            }
            if (pos != size) throw new IOException("zstd: huffman table fill");
            hufMaxBits = maxBits;
            hasHuf = true;
            return q;
        }

        void decodeHuffStream(int q, int len, int outOff, int count) throws IOException {
            BackBits bits = new BackBits(src, q, len);
            int mb = hufMaxBits;
            for (int i = 0; i < count; i++) {
                int idx = bits.peek(mb);
                lits[outOff + i] = (byte) hufSym[idx];
                bits.skip(hufBits[idx]);
            }
            if (bits.pos != 0) throw new IOException("zstd: huffman stream not fully consumed");
        }
    }
}
