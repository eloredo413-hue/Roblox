package com.brickplay.io;

import java.io.IOException;
import java.io.UnsupportedEncodingException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

/**
 * Reader for the binary place/model format (files starting with "&lt;roblox!").
 * Only property types that matter for building a playable world are decoded; the rest are skipped.
 */
public final class BinaryPlaceReader {
    private static final byte[] MAGIC = { '<', 'r', 'o', 'b', 'l', 'o', 'x', '!' };

    private final byte[] file;
    private final HashMap<Integer, Instance> byRef = new HashMap<Integer, Instance>();
    private final HashMap<Integer, ClassInfo> classes = new HashMap<Integer, ClassInfo>();

    private static final class ClassInfo {
        String name;
        int[] refs;
        Instance[] inst;
    }

    public BinaryPlaceReader(byte[] data) { this.file = data; }

    public static boolean isBinary(byte[] d) {
        if (d.length < 32) return false;
        for (int i = 0; i < MAGIC.length; i++) if (d[i] != MAGIC[i]) return false;
        return true;
    }

    public Instance read() throws IOException {
        Instance root = new Instance("DataModel");
        int p = 32;
        List<Instance> order = new ArrayList<Instance>();
        boolean sawParents = false;
        while (p + 16 <= file.length) {
            String name = new String(file, p, 4, "ISO-8859-1");
            int clen = Zstd.readLE32(file, p + 4);
            int ulen = Zstd.readLE32(file, p + 8);
            p += 16;
            byte[] body;
            int bodyOff, bodyLen;
            if (clen == 0) {
                body = file; bodyOff = p; bodyLen = ulen; p += ulen;
            } else {
                if (Zstd.isZstd(file, p, clen)) body = Zstd.decompress(file, p, clen, ulen);
                else body = Lz4.decompress(file, p, clen, ulen);
                bodyOff = 0; bodyLen = ulen; p += clen;
            }
            Buf b = new Buf(body, bodyOff, bodyOff + bodyLen);
            if (name.startsWith("INST")) readInst(b, order);
            else if (name.startsWith("PROP")) readProp(b);
            else if (name.startsWith("PRNT")) { readParents(b, root); sawParents = true; }
            else if (name.startsWith("END")) break;
            // META, SSTR, SIGN and unknown chunks are ignored
        }
        if (!sawParents) for (Instance i : order) i.setParent(root);
        return root;
    }

    // ------------------------------------------------------------------ chunks

    private void readInst(Buf b, List<Instance> order) throws IOException {
        int classId = b.i32();
        String cname = b.string();
        int fmt = b.u8();
        int count = b.i32();
        int[] refs = b.refArray(count);
        ClassInfo ci = new ClassInfo();
        ci.name = cname;
        ci.refs = refs;
        ci.inst = new Instance[count];
        for (int i = 0; i < count; i++) {
            Instance in = new Instance(cname);
            ci.inst[i] = in;
            byRef.put(refs[i], in);
            order.add(in);
        }
        classes.put(classId, ci);
        if (fmt == 1) b.skip(count);
    }

    private void readParents(Buf b, Instance root) throws IOException {
        b.u8();
        int count = b.i32();
        int[] child = b.refArray(count);
        int[] parent = b.refArray(count);
        for (int i = 0; i < count; i++) {
            Instance c = byRef.get(child[i]);
            if (c == null) continue;
            Instance pa = parent[i] == -1 ? root : byRef.get(parent[i]);
            c.setParent(pa != null ? pa : root);
        }
    }

    private void readProp(Buf b) throws IOException {
        int classId = b.i32();
        String prop = b.string();
        int type = b.u8();
        ClassInfo ci = classes.get(classId);
        if (ci == null) return;
        int n = ci.inst.length;
        Instance[] in = ci.inst;
        switch (type) {
            case 0x01: // String
                if (prop.equals("ClusterGridV3")) { for (int i = 0; i < n; i++) in[i].props.put(prop, b.bytes()); break; }
                for (int i = 0; i < n; i++) in[i].props.put(prop, b.string());
                break;
            case 0x1D: // ProtectedString
                for (int i = 0; i < n; i++) in[i].props.put(prop, b.string());
                break;
            case 0x02: // Bool
                for (int i = 0; i < n; i++) in[i].props.put(prop, b.u8() != 0);
                break;
            case 0x03: { // Int32
                int[] v = b.interleaved(n);
                for (int i = 0; i < n; i++) in[i].props.put(prop, unzig(v[i]));
                break;
            }
            case 0x04: { // Float
                int[] v = b.interleaved(n);
                for (int i = 0; i < n; i++) in[i].props.put(prop, rotFloat(v[i]));
                break;
            }
            case 0x05: // Double
                for (int i = 0; i < n; i++) in[i].props.put(prop, Double.longBitsToDouble(b.i64le()));
                break;
            case 0x0B: { // BrickColor
                int[] v = b.interleaved(n);
                for (int i = 0; i < n; i++) in[i].props.put(prop, new Values.BrickColor(v[i]));
                break;
            }
            case 0x0C: { // Color3
                int[] r = b.interleaved(n), g = b.interleaved(n), bl = b.interleaved(n);
                for (int i = 0; i < n; i++)
                    in[i].props.put(prop, new Values.Color3(rotFloat(r[i]), rotFloat(g[i]), rotFloat(bl[i])));
                break;
            }
            case 0x0E: { // Vector3
                int[] x = b.interleaved(n), y = b.interleaved(n), z = b.interleaved(n);
                for (int i = 0; i < n; i++)
                    in[i].props.put(prop, new Values.Vec3(rotFloat(x[i]), rotFloat(y[i]), rotFloat(z[i])));
                break;
            }
            case 0x10: { // CFrame
                Values.CFrame[] cf = readCFrames(b, n);
                for (int i = 0; i < n; i++) in[i].props.put(prop, cf[i]);
                break;
            }
            case 0x1E: { // OptionalCFrame
                if (b.u8() != 0x10) return;
                Values.CFrame[] cf = readCFrames(b, n);
                if (b.u8() != 0x02) return;
                for (int i = 0; i < n; i++) if (b.u8() != 0) in[i].props.put(prop, cf[i]);
                break;
            }
            case 0x12: { // Enum
                int[] v = b.interleaved(n);
                for (int i = 0; i < n; i++) in[i].props.put(prop, v[i]);
                break;
            }
            case 0x13: { // Referent
                int[] r = b.refArray(n);
                for (int i = 0; i < n; i++) {
                    Instance t = byRef.get(r[i]);
                    if (t != null) in[i].props.put(prop, new Values.Ref(t));
                }
                break;
            }
            case 0x1A: { // Color3uint8
                int base = b.p;
                for (int i = 0; i < n; i++) {
                    int rr = b.buf[base + i] & 0xFF, gg = b.buf[base + n + i] & 0xFF, bb = b.buf[base + 2 * n + i] & 0xFF;
                    in[i].props.put(prop, new Values.Color3(rr / 255f, gg / 255f, bb / 255f));
                }
                b.skip(3 * n);
                break;
            }
            case 0x1B: { // Int64 (interleaved, zigzag)
                long[] v = b.interleaved64(n);
                for (int i = 0; i < n; i++) in[i].props.put(prop, (v[i] >>> 1) ^ -(v[i] & 1));
                break;
            }
            default:
                // Unsupported type for our purposes; the chunk is self-contained so we just stop here.
                break;
        }
    }

    private Values.CFrame[] readCFrames(Buf b, int n) throws IOException {
        float[][] rot = new float[n][];
        for (int i = 0; i < n; i++) {
            int id = b.u8();
            if (id == 0) {
                float[] m = new float[9];
                for (int k = 0; k < 9; k++) m[k] = Float.intBitsToFloat(b.i32le());
                rot[i] = m;
            } else {
                rot[i] = specialRotation(id);
            }
        }
        int[] x = b.interleaved(n), y = b.interleaved(n), z = b.interleaved(n);
        Values.CFrame[] out = new Values.CFrame[n];
        for (int i = 0; i < n; i++)
            out[i] = new Values.CFrame(rotFloat(x[i]), rotFloat(y[i]), rotFloat(z[i]), rot[i]);
        return out;
    }

    /** Axis-aligned rotations are stored as an id: (id-1) = 6 * rightNormal + upNormal. */
    static float[] specialRotation(int id) {
        int v = id - 1;
        float[] rx = normal(v / 6), ry = normal(v % 6);
        float[] rz = { rx[1] * ry[2] - rx[2] * ry[1], rx[2] * ry[0] - rx[0] * ry[2], rx[0] * ry[1] - rx[1] * ry[0] };
        return new float[] { rx[0], ry[0], rz[0], rx[1], ry[1], rz[1], rx[2], ry[2], rz[2] };
    }

    private static float[] normal(int id) {
        switch (id) {
            case 0: return new float[] { 1, 0, 0 };
            case 1: return new float[] { 0, 1, 0 };
            case 2: return new float[] { 0, 0, 1 };
            case 3: return new float[] { -1, 0, 0 };
            case 4: return new float[] { 0, -1, 0 };
            default: return new float[] { 0, 0, -1 };
        }
    }

    static int unzig(int v) { return (v >>> 1) ^ -(v & 1); }

    static float rotFloat(int v) { return Float.intBitsToFloat((v >>> 1) | (v << 31)); }

    // ------------------------------------------------------------------ buffer

    static final class Buf {
        final byte[] buf; int p; final int end;
        Buf(byte[] b, int p, int end) { this.buf = b; this.p = p; this.end = end; }
        void need(int n) throws IOException { if (p + n > end || n < 0) throw new IOException("binary place: truncated chunk"); }
        int u8() throws IOException { need(1); return buf[p++] & 0xFF; }
        int i32() throws IOException { need(4); int v = Zstd.readLE32(buf, p); p += 4; return v; }
        int i32le() throws IOException { return i32(); }
        long i64le() throws IOException {
            need(8);
            long lo = Zstd.readLE32(buf, p) & 0xFFFFFFFFL, hi = Zstd.readLE32(buf, p + 4) & 0xFFFFFFFFL;
            p += 8;
            return lo | (hi << 32);
        }
        void skip(int n) throws IOException { need(n); p += n; }
        /** A string's raw bytes (binary data such as the legacy terrain grid). */
        byte[] bytes() throws IOException {
            int len = i32();
            need(len);
            byte[] r = new byte[len];
            System.arraycopy(buf, p, r, 0, len);
            p += len;
            return r;
        }
        String string() throws IOException {
            int len = i32();
            need(len);
            String s;
            try { s = new String(buf, p, len, "UTF-8"); } catch (UnsupportedEncodingException e) { throw new IOException(e.toString()); }
            p += len;
            return s;
        }
        /** n big-endian 32-bit values with their bytes interleaved. */
        int[] interleaved(int n) throws IOException {
            need(4 * n);
            int[] v = new int[n];
            for (int i = 0; i < n; i++)
                v[i] = ((buf[p + i] & 0xFF) << 24) | ((buf[p + n + i] & 0xFF) << 16)
                        | ((buf[p + 2 * n + i] & 0xFF) << 8) | (buf[p + 3 * n + i] & 0xFF);
            p += 4 * n;
            return v;
        }
        long[] interleaved64(int n) throws IOException {
            need(8 * n);
            long[] v = new long[n];
            for (int i = 0; i < n; i++) {
                long x = 0;
                for (int k = 0; k < 8; k++) x = (x << 8) | (buf[p + k * n + i] & 0xFF);
                v[i] = x;
            }
            p += 8 * n;
            return v;
        }
        int[] refArray(int n) throws IOException {
            int[] v = interleaved(n);
            int acc = 0;
            for (int i = 0; i < n; i++) { acc += unzig(v[i]); v[i] = acc; }
            return v;
        }
    }
}
