package com.brickplay.world;

import java.util.HashMap;
import java.util.List;

/** Static triangle soup of all collidable parts, bucketed in a 2D (x/z) grid. */
public final class CollisionWorld {
    private static final float CELL = 8f;
    private static final int MAX_CELLS_PER_TRI = 2048;

    private float[] tri = new float[9 * 1024];   // a, b, c
    private float[] tn = new float[3 * 1024];    // face normal
    private int[] tpart = new int[1024];
    private int count;
    private final HashMap<Long, int[]> grid = new HashMap<Long, int[]>();
    private int[] big = new int[0];
    private int[] stamp;
    private int stampId;
    public final List<Part> parts;

    public CollisionWorld(List<Part> parts) {
        this.parts = parts;
        float[] w = new float[9];
        for (int pi = 0; pi < parts.size(); pi++) {
            Part p = parts.get(pi);
            if (!p.canCollide) continue;
            Shapes s = Shapes.get(p.shape, true);
            for (int t = 0; t < s.triCount; t++) {
                for (int k = 0; k < 3; k++) {
                    int o = t * 9 + k * 3;
                    p.toWorld(s.pos[o] * p.sx, s.pos[o + 1] * p.sy, s.pos[o + 2] * p.sz, w, k * 3);
                }
                addTri(w, pi);
            }
        }
        buildGrid();
        staticCount = count;
        stamp = new int[count + 1024];
    }

    // ------------------------------------------------------------------ dynamic parts (moved by scripts)

    private final int staticCount;
    private boolean[] off = new boolean[0];          // static triangles of these parts are ignored
    private final IntList dynParts = new IntList();   // part index, first tri, end tri  (triplets)
    private final java.util.ArrayList<float[]> dynBox = new java.util.ArrayList<float[]>();

    /** Rebuild the triangles of all dynamic, collidable parts. Call when any of them moved or changed. */
    public void rebuildDynamic() {
        count = staticCount;
        dynParts.clear();
        dynBox.clear();
        if (off.length < parts.size()) { boolean[] n = new boolean[parts.size() + 64]; System.arraycopy(off, 0, n, 0, off.length); off = n; }
        float[] w = new float[9];
        for (int pi = 0; pi < parts.size(); pi++) {
            Part p = parts.get(pi);
            if (!p.dynamic) continue;
            off[pi] = true;
            if (!p.canCollide || p.removed) continue;
            int first = count;
            Shapes s = Shapes.get(p.shape, true);
            for (int t = 0; t < s.triCount; t++) {
                for (int k = 0; k < 3; k++) {
                    int o = t * 9 + k * 3;
                    p.toWorld(s.pos[o] * p.sx, s.pos[o + 1] * p.sy, s.pos[o + 2] * p.sz, w, k * 3);
                }
                addTri(w, pi);
            }
            float r = 0.5f * (float) Math.sqrt(p.sx * p.sx + p.sy * p.sy + p.sz * p.sz);
            dynParts.add(pi); dynParts.add(first); dynParts.add(count);
            dynBox.add(new float[] { p.px - r, p.pz - r, p.px + r, p.pz + r });
        }
        if (stamp.length < count) stamp = new int[count + 1024];
    }

    private void addTri(float[] w, int part) {
        float ux = w[3] - w[0], uy = w[4] - w[1], uz = w[5] - w[2];
        float vx = w[6] - w[0], vy = w[7] - w[1], vz = w[8] - w[2];
        float nx = uy * vz - uz * vy, ny = uz * vx - ux * vz, nz = ux * vy - uy * vx;
        float l = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
        if (l < 1e-8f) return;
        if (count == tpart.length) {
            int n = count * 2;
            float[] a = new float[n * 9]; System.arraycopy(tri, 0, a, 0, count * 9); tri = a;
            float[] b = new float[n * 3]; System.arraycopy(tn, 0, b, 0, count * 3); tn = b;
            int[] c = new int[n]; System.arraycopy(tpart, 0, c, 0, count); tpart = c;
        }
        System.arraycopy(w, 0, tri, count * 9, 9);
        tn[count * 3] = nx / l; tn[count * 3 + 1] = ny / l; tn[count * 3 + 2] = nz / l;
        tpart[count] = part;
        count++;
    }

    private static long key(int cx, int cz) { return (((long) cx) << 32) ^ (cz & 0xFFFFFFFFL); }

    private void buildGrid() {
        HashMap<Long, IntList> tmp = new HashMap<Long, IntList>();
        IntList bigL = new IntList();
        for (int t = 0; t < count; t++) {
            int o = t * 9;
            float minX = Math.min(tri[o], Math.min(tri[o + 3], tri[o + 6]));
            float maxX = Math.max(tri[o], Math.max(tri[o + 3], tri[o + 6]));
            float minZ = Math.min(tri[o + 2], Math.min(tri[o + 5], tri[o + 8]));
            float maxZ = Math.max(tri[o + 2], Math.max(tri[o + 5], tri[o + 8]));
            int x0 = cell(minX), x1 = cell(maxX), z0 = cell(minZ), z1 = cell(maxZ);
            if ((long) (x1 - x0 + 1) * (z1 - z0 + 1) > MAX_CELLS_PER_TRI) { bigL.add(t); continue; }
            for (int x = x0; x <= x1; x++)
                for (int z = z0; z <= z1; z++) {
                    Long k = key(x, z);
                    IntList l = tmp.get(k);
                    if (l == null) { l = new IntList(); tmp.put(k, l); }
                    l.add(t);
                }
        }
        for (java.util.Map.Entry<Long, IntList> e : tmp.entrySet()) grid.put(e.getKey(), e.getValue().toArray());
        big = bigL.toArray();
    }

    private static int cell(float v) { return (int) Math.floor(v / CELL); }

    public int triangleCount() { return count; }

    /** Collect candidate triangles overlapping an x/z box into out (deduplicated). */
    public void query(float minX, float minZ, float maxX, float maxZ, IntList out) {
        out.clear();
        if (++stampId == Integer.MAX_VALUE) { java.util.Arrays.fill(stamp, 0); stampId = 1; }
        boolean anyOff = dynParts.size > 0 || off.length > 0;
        for (int t : big) { if (anyOff && isOff(t)) continue; stamp[t] = stampId; out.add(t); }
        for (int i = 0; i < dynParts.size; i += 3) {
            float[] bx = dynBox.get(i / 3);
            if (bx[0] > maxX || bx[2] < minX || bx[1] > maxZ || bx[3] < minZ) continue;
            for (int t = dynParts.data[i + 1]; t < dynParts.data[i + 2]; t++) out.add(t);
        }
        int x0 = cell(minX), x1 = cell(maxX), z0 = cell(minZ), z1 = cell(maxZ);
        if ((long) (x1 - x0 + 1) * (z1 - z0 + 1) > 4096) return;
        for (int x = x0; x <= x1; x++)
            for (int z = z0; z <= z1; z++) {
                int[] l = grid.get(key(x, z));
                if (l == null) continue;
                for (int t : l) if (stamp[t] != stampId) { stamp[t] = stampId; if (!anyOff || !isOff(t)) out.add(t); }
            }
    }

    private boolean isOff(int t) {
        if (t >= staticCount) return false;
        int p = tpart[t];
        return p < off.length && off[p];
    }

    public int partOf(int t) { return tpart[t]; }

    public float normalY(int t) { return tn[t * 3 + 1]; }

    /**
     * Push a sphere out of triangle t. Returns true if they overlapped; c is updated in place,
     * pushNormal receives the push direction.
     */
    public boolean pushSphere(int t, float[] c, float r, float[] pushNormal) {
        int o = t * 9;
        closest(c[0], c[1], c[2], o, tmpP);
        float dx = c[0] - tmpP[0], dy = c[1] - tmpP[1], dz = c[2] - tmpP[2];
        float d2 = dx * dx + dy * dy + dz * dz;
        if (d2 >= r * r) return false;
        float d = (float) Math.sqrt(d2);
        float nx, ny, nz;
        if (d < 1e-5f) { nx = tn[t * 3]; ny = tn[t * 3 + 1]; nz = tn[t * 3 + 2]; }
        else { nx = dx / d; ny = dy / d; nz = dz / d; }
        // Only push from the front side of a face (prevents being sucked through thin parts)
        float side = (c[0] - tri[o]) * tn[t * 3] + (c[1] - tri[o + 1]) * tn[t * 3 + 1] + (c[2] - tri[o + 2]) * tn[t * 3 + 2];
        if (side < 0) return false;
        float pen = r - d;
        c[0] += nx * pen; c[1] += ny * pen; c[2] += nz * pen;
        pushNormal[0] = nx; pushNormal[1] = ny; pushNormal[2] = nz;
        return true;
    }

    private final float[] tmpP = new float[3];

    private void closest(float px, float py, float pz, int o, float[] out) {
        float ax = tri[o], ay = tri[o + 1], az = tri[o + 2];
        float bx = tri[o + 3], by = tri[o + 4], bz = tri[o + 5];
        float cx = tri[o + 6], cy = tri[o + 7], cz = tri[o + 8];
        float abx = bx - ax, aby = by - ay, abz = bz - az;
        float acx = cx - ax, acy = cy - ay, acz = cz - az;
        float apx = px - ax, apy = py - ay, apz = pz - az;
        float d1 = abx * apx + aby * apy + abz * apz, d2 = acx * apx + acy * apy + acz * apz;
        if (d1 <= 0 && d2 <= 0) { set(out, ax, ay, az); return; }
        float bpx = px - bx, bpy = py - by, bpz = pz - bz;
        float d3 = abx * bpx + aby * bpy + abz * bpz, d4 = acx * bpx + acy * bpy + acz * bpz;
        if (d3 >= 0 && d4 <= d3) { set(out, bx, by, bz); return; }
        float vc = d1 * d4 - d3 * d2;
        if (vc <= 0 && d1 >= 0 && d3 <= 0) {
            float v = d1 / (d1 - d3);
            set(out, ax + v * abx, ay + v * aby, az + v * abz); return;
        }
        float cpx = px - cx, cpy = py - cy, cpz = pz - cz;
        float d5 = abx * cpx + aby * cpy + abz * cpz, d6 = acx * cpx + acy * cpy + acz * cpz;
        if (d6 >= 0 && d5 <= d6) { set(out, cx, cy, cz); return; }
        float vb = d5 * d2 - d1 * d6;
        if (vb <= 0 && d2 >= 0 && d6 <= 0) {
            float w = d2 / (d2 - d6);
            set(out, ax + w * acx, ay + w * acy, az + w * acz); return;
        }
        float va = d3 * d6 - d5 * d4;
        if (va <= 0 && (d4 - d3) >= 0 && (d5 - d6) >= 0) {
            float w = (d4 - d3) / ((d4 - d3) + (d5 - d6));
            set(out, bx + w * (cx - bx), by + w * (cy - by), bz + w * (cz - bz)); return;
        }
        float denom = 1f / (va + vb + vc);
        float v = vb * denom, w = vc * denom;
        set(out, ax + abx * v + acx * w, ay + aby * v + acy * w, az + abz * v + acz * w);
    }

    private static void set(float[] o, float x, float y, float z) { o[0] = x; o[1] = y; o[2] = z; }

    /**
     * Ray cast against candidate triangles (two-sided). Returns distance or -1.
     * hit[0] = triangle index of the hit.
     */
    public float raycast(float ox, float oy, float oz, float dx, float dy, float dz, float maxT, IntList cand, int[] hit) {
        float best = -1;
        for (int i = 0; i < cand.size; i++) {
            int t = cand.data[i];
            int o = t * 9;
            float e1x = tri[o + 3] - tri[o], e1y = tri[o + 4] - tri[o + 1], e1z = tri[o + 5] - tri[o + 2];
            float e2x = tri[o + 6] - tri[o], e2y = tri[o + 7] - tri[o + 1], e2z = tri[o + 8] - tri[o + 2];
            float px = dy * e2z - dz * e2y, py = dz * e2x - dx * e2z, pz = dx * e2y - dy * e2x;
            float det = e1x * px + e1y * py + e1z * pz;
            if (Math.abs(det) < 1e-9f) continue;
            float inv = 1f / det;
            float sx = ox - tri[o], sy = oy - tri[o + 1], sz = oz - tri[o + 2];
            float u = (sx * px + sy * py + sz * pz) * inv;
            if (u < 0 || u > 1) continue;
            float qx = sy * e1z - sz * e1y, qy = sz * e1x - sx * e1z, qz = sx * e1y - sy * e1x;
            float v = (dx * qx + dy * qy + dz * qz) * inv;
            if (v < 0 || u + v > 1) continue;
            float tt = (e2x * qx + e2y * qy + e2z * qz) * inv;
            if (tt >= 0 && tt <= maxT && (best < 0 || tt < best)) { best = tt; hit[0] = t; }
        }
        return best;
    }

    /** Growable int list. */
    public static final class IntList {
        public int[] data = new int[64];
        public int size;
        public void add(int v) {
            if (size == data.length) { int[] n = new int[size * 2]; System.arraycopy(data, 0, n, 0, size); data = n; }
            data[size++] = v;
        }
        public void clear() { size = 0; }
        public int[] toArray() { int[] a = new int[size]; System.arraycopy(data, 0, a, 0, size); return a; }
    }
}
