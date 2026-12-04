package com.brickplay.world;

import com.brickplay.io.Instance;


/**
 * The 2012-2014 voxel terrain ("ClusterGridV3" on the Terrain object), turned into parts.
 *
 * Format (after the community file spec, Team Havemeat 2014): a list of chunks of 32 x 16 x 32 cells, each cell 4
 * studs. A chunk is three little-endian int16 chunk coordinates, then two run-length encoded sections over its
 * 0x4000 cells (index bits: x 0-4, z 5-9, y 10-13): first the d1 bytes (shape: block bits 3-5, orientation bits 6-7;
 * a cell with bits 3-5 = 5 is water), then the d2 bytes (the material, 1-16). A run is a value byte and a count byte;
 * a count of 0xFF is followed by the real count as a big-endian uint16. Empty runs use the value 0x28 in d1 and
 * 0x11 in d2. Cell (x, y, z) covers (4x, 4y, 4z) to (4x+4, 4y+4, 4z+4).
 *
 * Solid blocks of one material are merged into as few boxes as possible, chunk by chunk; wedges become wedge parts;
 * water becomes see-through, walk-through blue boxes.
 */
public final class LegacyTerrain {
    private LegacyTerrain() {}

    private static final int CELLS = 0x4000;
    /** The most parts terrain may add (the Lite build lowers it for small phones). */
    public static int maxParts = 60000;
    private static final int WATER = 17;

    // legacy terrain materials 1..16: colour and the part material used to draw it
    private static final float[][] COLOR = {
            null,
            { 0.33f, 0.55f, 0.20f }, { 0.86f, 0.78f, 0.55f }, { 0.60f, 0.30f, 0.22f }, { 0.55f, 0.54f, 0.52f },
            { 0.27f, 0.27f, 0.29f }, { 0.47f, 0.42f, 0.38f }, { 0.76f, 0.78f, 0.80f }, { 0.86f, 0.70f, 0.24f },
            { 0.66f, 0.48f, 0.28f }, { 0.50f, 0.35f, 0.20f }, { 0.52f, 0.50f, 0.47f }, { 0.64f, 0.64f, 0.62f },
            { 0.42f, 0.50f, 0.34f }, { 0.72f, 0.72f, 0.70f }, { 0.77f, 0.16f, 0.11f }, { 0.05f, 0.41f, 0.67f },
    };
    private static final int[] MATERIAL = {
            0, Materials.GRASS, Materials.SAND, Materials.BRICK, Materials.GRANITE, Materials.ASPHALT,
            Materials.CORRODED_METAL, Materials.DIAMOND_PLATE, Materials.FOIL, Materials.WOOD_PLANKS, Materials.WOOD,
            Materials.PEBBLE, Materials.CONCRETE, Materials.SLATE, Materials.CONCRETE, Materials.SMOOTH_PLASTIC,
            Materials.SMOOTH_PLASTIC,
    };

    /** Adds the terrain's parts to the world; returns how many cells it had (0: none, or not legacy terrain). */
    public static int build(Instance terrain, World world) {
        Object o = terrain.get("ClusterGridV3");
        if (!(o instanceof byte[])) return 0;
        byte[] d = (byte[]) o;
        int p = 0;
        // a leading length (as the binary file stores the string) is skipped when present
        if (d.length >= 4) {
            long len = (d[0] & 0xFFL) | ((d[1] & 0xFFL) << 8) | ((d[2] & 0xFFL) << 16) | ((d[3] & 0xFFL) << 24);
            if (len == d.length - 4) p = 4;
        }
        int[] mat = new int[CELLS];
        int[] shape = new int[CELLS];
        int cells = 0;
        try {
            while (p + 6 <= d.length) {
                int cx = (short) ((d[p] & 0xFF) | (d[p + 1] << 8));
                int cy = (short) ((d[p + 2] & 0xFF) | (d[p + 3] << 8));
                int cz = (short) ((d[p + 4] & 0xFF) | (d[p + 5] << 8));
                p += 6;
                java.util.Arrays.fill(mat, 0);
                java.util.Arrays.fill(shape, 0);
                // d1: shapes (and water)
                int i = 0;
                while (i < CELLS) {
                    int v = d[p++] & 0xFF, n = d[p++] & 0xFF;
                    if (n == 0xFF) { n = ((d[p] & 0xFF) << 8) | (d[p + 1] & 0xFF); p += 2; }
                    if (n <= 0) n = 1;
                    int end = Math.min(CELLS, i + n);
                    if (v != 0x28) {
                        boolean water = ((v >> 3) & 7) == 5;
                        for (int k = i; k < end; k++) { shape[k] = v; mat[k] = water ? WATER : -1; }
                    }
                    i = end;
                }
                // d2: materials
                i = 0;
                while (i < CELLS) {
                    int v = d[p++] & 0xFF, n = d[p++] & 0xFF;
                    if (n == 0xFF) { n = ((d[p] & 0xFF) << 8) | (d[p + 1] & 0xFF); p += 2; }
                    if (n <= 0) n = 1;
                    int end = Math.min(CELLS, i + n);
                    if (v != 0x11) for (int k = i; k < end; k++) if (mat[k] == -1) mat[k] = Math.max(1, Math.min(16, v));
                    i = end;
                }
                for (int k = 0; k < CELLS; k++) {
                    if (mat[k] == -1) mat[k] = 1; // a shape with no material: grass
                    if (mat[k] != 0) cells++;
                }
                emitChunk(world, terrain, cx, cy, cz, mat, shape);
                if (world.parts.size() > maxParts) break;
            }
        } catch (ArrayIndexOutOfBoundsException e) {
            // a cut-off grid: keep what was read
        }
        return cells;
    }

    private static int idx(int x, int y, int z) { return x | (z << 5) | (y << 10); }

    private static boolean mergeable(int[] mat, int[] shape, int k, int m) {
        if (mat[k] != m) return false;
        if (m == WATER) return true;
        int block = (shape[k] >> 3) & 7;
        return block == 0 || block == 3; // solid (an inverse corner is drawn as a solid block)
    }

    private static void emitChunk(World world, Instance src, int cx, int cy, int cz, int[] mat, int[] shape) {
        boolean[] used = new boolean[CELLS];
        float ox = cx * 32 * 4f, oy = cy * 16 * 4f, oz = cz * 32 * 4f;
        for (int y = 0; y < 16; y++)
            for (int z = 0; z < 32; z++)
                for (int x = 0; x < 32; x++) {
                    int k = idx(x, y, z);
                    int m = mat[k];
                    if (m == 0 || used[k]) continue;
                    if (!mergeable(mat, shape, k, m)) {
                        used[k] = true;
                        wedge(world, src, ox + x * 4, oy + y * 4, oz + z * 4, m, shape[k]);
                        continue;
                    }
                    // greedy box: along x, then z, then y
                    int x1 = x;
                    while (x1 + 1 < 32 && !used[idx(x1 + 1, y, z)] && mergeable(mat, shape, idx(x1 + 1, y, z), m)) x1++;
                    int z1 = z;
                    grow:
                    while (z1 + 1 < 32) {
                        for (int xx = x; xx <= x1; xx++) {
                            int q = idx(xx, y, z1 + 1);
                            if (used[q] || !mergeable(mat, shape, q, m)) break grow;
                        }
                        z1++;
                    }
                    int y1 = y;
                    up:
                    while (y1 + 1 < 16) {
                        for (int zz = z; zz <= z1; zz++)
                            for (int xx = x; xx <= x1; xx++) {
                                int q = idx(xx, y1 + 1, zz);
                                if (used[q] || !mergeable(mat, shape, q, m)) break up;
                            }
                        y1++;
                    }
                    for (int yy = y; yy <= y1; yy++)
                        for (int zz = z; zz <= z1; zz++)
                            for (int xx = x; xx <= x1; xx++) used[idx(xx, yy, zz)] = true;
                    float sx = (x1 - x + 1) * 4f, sy = (y1 - y + 1) * 4f, sz = (z1 - z + 1) * 4f;
                    Part part = part(src, m, ox + x * 4 + sx / 2, oy + y * 4 + sy / 2, oz + z * 4 + sz / 2, sx, sy, sz);
                    add(world, part);
                }
    }

    /** A wedge-shaped cell. block 1 vertical wedge, 2 corner wedge, 4 horizontal wedge; orientation -Z, X, Z, -X. */
    private static void wedge(World world, Instance src, float x0, float y0, float z0, int m, int sh) {
        int block = (sh >> 3) & 7, orient = (sh >> 6) & 3;
        Part p = part(src, m, x0 + 2, y0 + 2, z0 + 2, 4, 4, 4);
        double yaw = orient == 0 ? 0 : orient == 1 ? -Math.PI / 2 : orient == 2 ? Math.PI : Math.PI / 2;
        float c = (float) Math.cos(yaw), s = (float) Math.sin(yaw);
        // rotation about Y (row-major)
        float[] ry = { c, 0, s, 0, 1, 0, -s, 0, c };
        if (block == 4) {
            // a wedge laid on its side, so its slope stands upright: a quarter turn about Z first
            float[] rz = { 0, -1, 0, 1, 0, 0, 0, 0, 1 };
            mul(ry, rz, p.rot);
            p.shape = p.visualShape = Part.WEDGE;
        } else {
            System.arraycopy(ry, 0, p.rot, 0, 9);
            p.shape = p.visualShape = block == 2 ? Part.CORNER_WEDGE : block == 1 ? Part.WEDGE : Part.BLOCK;
        }
        add(world, p);
    }

    private static void mul(float[] a, float[] b, float[] out) {
        for (int r = 0; r < 3; r++)
            for (int col = 0; col < 3; col++)
                out[r * 3 + col] = a[r * 3] * b[col] + a[r * 3 + 1] * b[3 + col] + a[r * 3 + 2] * b[6 + col];
    }

    private static Part part(Instance src, int m, float x, float y, float z, float sx, float sy, float sz) {
        Part p = new Part();
        p.src = src;
        p.name = "Terrain";
        p.px = x; p.py = y; p.pz = z;
        p.sx = p.vsx = sx; p.sy = p.vsy = sy; p.sz = p.vsz = sz;
        if (m == WATER) {
            p.r = 0.13f; p.g = 0.42f; p.b = 0.75f;
            p.alpha = 0.45f;
            p.canCollide = false;
            p.material = Materials.SMOOTH_PLASTIC;
        } else {
            float[] col = COLOR[m];
            p.r = col[0]; p.g = col[1]; p.b = col[2];
            p.material = MATERIAL[m];
        }
        return p;
    }

    private static void add(World world, Part p) {
        p.index = world.parts.size();
        world.parts.add(p);
    }

    /** Base64 (the XML format's BinaryString), without android.util.Base64 (missing on Android 1.5). */
    public static byte[] base64(String s) {
        int[] map = new int[128];
        java.util.Arrays.fill(map, -1);
        String a = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
        for (int i = 0; i < 64; i++) map[a.charAt(i)] = i;
        byte[] out = new byte[s.length() * 3 / 4 + 3];
        int n = 0, acc = 0, bits = 0;
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch >= 128 || map[ch] < 0) continue; // whitespace, padding
            acc = (acc << 6) | map[ch];
            bits += 6;
            if (bits >= 8) { bits -= 8; out[n++] = (byte) (acc >> bits); }
        }
        byte[] r = new byte[n];
        System.arraycopy(out, 0, r, 0, n);
        return r;
    }

}
