package com.brickplay.world;

import java.util.ArrayList;

/**
 * Unit-size (-0.5..0.5) triangle meshes for each part shape.
 * Every triangle is wound counter-clockwise when seen from outside.
 */
public final class Shapes {
    /** 9 floats per triangle: positions. */
    public final float[] pos;
    /** 9 floats per triangle: per-vertex normals (unit space). */
    public final float[] nrm;
    /** Per-triangle surface face id (Part.RIGHT..Part.FRONT) or -1 for curved surfaces. */
    public final int[] face;
    public final int triCount;

    private Shapes(Builder b) {
        triCount = b.face.size();
        pos = toArray(b.pos);
        nrm = toArray(b.nrm);
        face = new int[triCount];
        for (int i = 0; i < triCount; i++) face[i] = b.face.get(i);
    }

    private static float[] toArray(ArrayList<Float> l) {
        float[] a = new float[l.size()];
        for (int i = 0; i < a.length; i++) a[i] = l.get(i);
        return a;
    }

    private static final Shapes[] VISUAL = new Shapes[6];
    private static final Shapes[] COLLISION = new Shapes[6];

    public static synchronized Shapes get(int shape, boolean collision) {
        Shapes[] cache = collision ? COLLISION : VISUAL;
        if (cache[shape] == null) cache[shape] = make(shape, collision ? 10 : 18);
        return cache[shape];
    }

    private static Shapes make(int shape, int seg) {
        Builder b = new Builder();
        switch (shape) {
            case Part.WEDGE: wedge(b); break;
            case Part.CORNER_WEDGE: cornerWedge(b); break;
            case Part.CYLINDER: cylinder(b, seg, 0); break;
            case Part.CYLINDER_Y: cylinder(b, seg, 1); break;
            case Part.BALL: ball(b, seg); break;
            default: box(b); break;
        }
        return new Shapes(b);
    }

    private static final class Builder {
        final ArrayList<Float> pos = new ArrayList<Float>(), nrm = new ArrayList<Float>();
        final ArrayList<Integer> face = new ArrayList<Integer>();
        float cx, cy, cz; // interior point used to fix winding

        /** Flat triangle; winding fixed to face away from the interior point. */
        void tri(float[] a, float[] b2, float[] c, int f) {
            float[] n = cross(sub(b2, a), sub(c, a));
            float[] out = { a[0] - cx, a[1] - cy, a[2] - cz };
            if (dot(n, out) < 0) { float[] t = b2; b2 = c; c = t; n = new float[] { -n[0], -n[1], -n[2] }; }
            norm(n);
            add(a, n); add(b2, n); add(c, n);
            face.add(f);
        }

        void quad(float[] a, float[] b2, float[] c, float[] d, int f) { tri(a, b2, c, f); tri(a, c, d, f); }

        /** Smooth triangle with explicit normals, winding fixed using the normals. */
        void smoothTri(float[] a, float[] na, float[] b2, float[] nb, float[] c, float[] nc) {
            float[] n = cross(sub(b2, a), sub(c, a));
            float[] avg = { na[0] + nb[0] + nc[0], na[1] + nb[1] + nc[1], na[2] + nb[2] + nc[2] };
            if (dot(n, avg) < 0) { float[] t = b2; b2 = c; c = t; t = nb; nb = nc; nc = t; }
            add(a, na); add(b2, nb); add(c, nc);
            face.add(-1);
        }

        void add(float[] p, float[] n) {
            pos.add(p[0]); pos.add(p[1]); pos.add(p[2]);
            nrm.add(n[0]); nrm.add(n[1]); nrm.add(n[2]);
        }
    }

    private static float[] v(float x, float y, float z) { return new float[] { x, y, z }; }
    private static float[] sub(float[] a, float[] b) { return v(a[0] - b[0], a[1] - b[1], a[2] - b[2]); }
    private static float[] cross(float[] a, float[] b) {
        return v(a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]);
    }
    private static float dot(float[] a, float[] b) { return a[0] * b[0] + a[1] * b[1] + a[2] * b[2]; }
    private static void norm(float[] n) {
        float l = (float) Math.sqrt(dot(n, n));
        if (l > 0) { n[0] /= l; n[1] /= l; n[2] /= l; }
    }

    private static void box(Builder b) {
        float h = 0.5f;
        float[] p000 = v(-h, -h, -h), p100 = v(h, -h, -h), p010 = v(-h, h, -h), p110 = v(h, h, -h);
        float[] p001 = v(-h, -h, h), p101 = v(h, -h, h), p011 = v(-h, h, h), p111 = v(h, h, h);
        b.quad(p100, p110, p111, p101, Part.RIGHT);
        b.quad(p000, p001, p011, p010, Part.LEFT);
        b.quad(p010, p011, p111, p110, Part.TOP);
        b.quad(p000, p100, p101, p001, Part.BOTTOM);
        b.quad(p001, p101, p111, p011, Part.BACK);
        b.quad(p000, p010, p110, p100, Part.FRONT);
    }

    private static void wedge(Builder b) {
        float h = 0.5f;
        b.cx = 0; b.cy = -1f / 6f; b.cz = 1f / 6f;
        float[] bfl = v(-h, -h, -h), bfr = v(h, -h, -h), bbl = v(-h, -h, h), bbr = v(h, -h, h);
        float[] tbl = v(-h, h, h), tbr = v(h, h, h);
        b.quad(bfl, bfr, bbr, bbl, Part.BOTTOM);
        b.quad(bbl, bbr, tbr, tbl, Part.BACK);
        b.quad(bfl, bfr, tbr, tbl, Part.TOP); // the slope
        b.tri(bfl, bbl, tbl, Part.LEFT);
        b.tri(bfr, bbr, tbr, Part.RIGHT);
    }

    private static void cornerWedge(Builder b) {
        float h = 0.5f;
        float[] apex = v(h, h, -h);
        float[] bfl = v(-h, -h, -h), bfr = v(h, -h, -h), bbl = v(-h, -h, h), bbr = v(h, -h, h);
        b.cx = (4 * 0 + h) / 5f; b.cy = (-4 * h + h) / 5f; b.cz = (-h) / 5f;
        b.quad(bfl, bfr, bbr, bbl, Part.BOTTOM);
        b.tri(bfr, bbr, apex, Part.RIGHT);
        b.tri(bfl, bfr, apex, Part.FRONT);
        b.tri(bfl, bbl, apex, Part.TOP);
        b.tri(bbl, bbr, apex, Part.TOP);
    }

    /** axis 0 = X (Roblox cylinder shape), 1 = Y (cylinder meshes). */
    private static void cylinder(Builder b, int seg, int axis) {
        float h = 0.5f;
        for (int i = 0; i < seg; i++) {
            double a0 = 2 * Math.PI * i / seg, a1 = 2 * Math.PI * (i + 1) / seg;
            float c0 = (float) Math.cos(a0) * h, s0 = (float) Math.sin(a0) * h;
            float c1 = (float) Math.cos(a1) * h, s1 = (float) Math.sin(a1) * h;
            float[] p0a, p1a, p0b, p1b, n0, n1, capA, capB;
            int fa, fb;
            if (axis == 0) {
                p0a = v(-h, c0, s0); p1a = v(-h, c1, s1); p0b = v(h, c0, s0); p1b = v(h, c1, s1);
                n0 = v(0, c0 * 2, s0 * 2); n1 = v(0, c1 * 2, s1 * 2);
                capA = v(-h, 0, 0); capB = v(h, 0, 0); fa = Part.LEFT; fb = Part.RIGHT;
            } else {
                p0a = v(c0, -h, s0); p1a = v(c1, -h, s1); p0b = v(c0, h, s0); p1b = v(c1, h, s1);
                n0 = v(c0 * 2, 0, s0 * 2); n1 = v(c1 * 2, 0, s1 * 2);
                capA = v(0, -h, 0); capB = v(0, h, 0); fa = Part.BOTTOM; fb = Part.TOP;
            }
            b.smoothTri(p0a, n0, p1a, n1, p1b, n1);
            b.smoothTri(p0a, n0, p1b, n1, p0b, n0);
            b.tri(capA, p0a, p1a, fa);
            b.tri(capB, p0b, p1b, fb);
        }
    }

    private static void ball(Builder b, int seg) {
        int rings = Math.max(4, seg / 2);
        for (int r = 0; r < rings; r++) {
            double t0 = Math.PI * r / rings, t1 = Math.PI * (r + 1) / rings;
            for (int i = 0; i < seg; i++) {
                double a0 = 2 * Math.PI * i / seg, a1 = 2 * Math.PI * (i + 1) / seg;
                float[] n00 = sph(t0, a0), n01 = sph(t0, a1), n10 = sph(t1, a0), n11 = sph(t1, a1);
                float[] p00 = half(n00), p01 = half(n01), p10 = half(n10), p11 = half(n11);
                if (r != 0) b.smoothTri(p00, n00, p01, n01, p11, n11);
                if (r != rings - 1) b.smoothTri(p00, n00, p11, n11, p10, n10);
            }
        }
    }

    private static float[] sph(double t, double a) {
        return v((float) (Math.sin(t) * Math.cos(a)), (float) Math.cos(t), (float) (Math.sin(t) * Math.sin(a)));
    }

    private static float[] half(float[] n) { return v(n[0] * 0.5f, n[1] * 0.5f, n[2] * 0.5f); }
}
