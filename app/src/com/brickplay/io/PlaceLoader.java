package com.brickplay.io;

import java.io.IOException;
import java.io.InputStream;

/** Detects the place format and parses it into an Instance tree (the returned root is a virtual "DataModel"). */
public final class PlaceLoader {
    private PlaceLoader() {}

    public static Instance load(InputStream in) throws IOException {
        return parse(readAll(in));
    }

    public static Instance parse(byte[] data) throws IOException {
        if (BinaryPlaceReader.isBinary(data)) return new BinaryPlaceReader(data).read();
        int i = 0;
        // skip UTF-8 BOM and whitespace
        if (data.length >= 3 && (data[0] & 0xFF) == 0xEF && (data[1] & 0xFF) == 0xBB && (data[2] & 0xFF) == 0xBF) i = 3;
        while (i < data.length && data[i] <= ' ') i++;
        if (i < data.length && data[i] == '<') return new XmlPlaceReader(data).read();
        throw new IOException("This file is not a place file (.rbxl / .rbxlx)");
    }

    public static byte[] readAll(InputStream in) throws IOException {
        // files and assets report their full size: read straight into an array of that size (no growing copies,
        // which on a 16 MB heap could need three times the file)
        int cap = Math.max(in.available(), 1 << 12);
        byte[] b = new byte[cap];
        int n = 0, r;
        while (true) {
            if (n == b.length) {
                int c = in.read();
                if (c < 0) break;
                byte[] nb = new byte[b.length + (b.length >> 1) + 4096];
                System.arraycopy(b, 0, nb, 0, n);
                b = nb;
                b[n++] = (byte) c;
            }
            r = in.read(b, n, b.length - n);
            if (r < 0) break;
            n += r;
        }
        if (n == b.length) return b;
        byte[] out = new byte[n];
        System.arraycopy(b, 0, out, 0, n);
        return out;
    }
}
