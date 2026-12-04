package com.brickplay.lite;

import com.brickplay.world.Materials;
import com.brickplay.world.Part;
import com.brickplay.world.Shapes;
import com.brickplay.world.World;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

/**
 * Static world geometry for fixed-function OpenGL ES 1.x. Lighting (sun + sky) is baked into the vertex colours
 * once, so drawing is just textured, coloured triangles. Grouped by texture and by 64-stud area so that areas
 * behind the camera or past the fog can be skipped.
 * Vertex layout (24 bytes): position 3f, colour 4ub, uv 2f.
 */
final class LiteMesh {
    static final int STRIDE = 24;
    private static final float CHUNK = 64f;
    private static final int MAX_VERTS = 12000;
    /** Light from the sun's direction (normalised), shared with the character and dynamic parts. */
    static final float[] SUN = norm(-0.45f, 0.8f, 0.4f);

    static final class Batch {
        int tex;
        boolean transparent;
        ByteBuffer data;
        Batch next;       // while building: the next batch of the same texture and area (this one is full)
        int verts;
        int vbo; // 0 = draw from client memory
        float cx, cy, cz, radius;
        float minX = Float.MAX_VALUE, minY = Float.MAX_VALUE, minZ = Float.MAX_VALUE;
        float maxX = -Float.MAX_VALUE, maxY = -Float.MAX_VALUE, maxZ = -Float.MAX_VALUE;
    }

    final List<Batch> opaque = new ArrayList<Batch>();
    final List<Batch> transparent = new ArrayList<Batch>();
    int totalVerts;

    private static float[] norm(float x, float y, float z) {
        float l = (float) Math.sqrt(x * x + y * y + z * z);
        return new float[] { x / l, y / l, z / l };
    }

    /** Brightness of a surface with world normal n (ambient from the sky plus direct sun). */
    static float light(World w, float nx, float ny, float nz) {
        float amb = 0.45f + 0.25f * (w.ambientR + w.ambientG + w.ambientB) / 3f;
        float diff = Math.max(0, nx * SUN[0] + ny * SUN[1] + nz * SUN[2]);
        float sky = 0.5f + 0.5f * ny;
        float l = (amb * (0.55f + 0.45f * sky) + 0.62f * diff) * (0.55f + 0.45f * w.daylight);
        return l;
    }

    /** Direction halfway between the sun and straight up: where a shiny face catches the sun's highlight. */
    private static final float[] HALF = norm(SUN[0], SUN[1] + 1f, SUN[2]);

    /**
     * The baked "glossy plastic" sheen added to a lit colour: a highlight on faces turned towards the sun and,
     * on the sides of parts, a soft gradient from a darker bottom edge to a brighter top edge, as plastic reflects
     * the sky above and the ground below. t is how high the vertex is on its face (0 bottom .. 1 top).
     */
    static float gloss(World w, float nx, float ny, float nz, float t) {
        float h = Math.max(0, nx * HALF[0] + ny * HALF[1] + nz * HALF[2]);
        h *= h; h *= h;                          // ^4: a broad highlight on faces turned up towards the sun
        float side = 1f - Math.abs(ny);
        // the sun's reflection on the sides: a bright stripe down the sun side of cylinders and balls
        float r = Math.max(0, nx * SIDE[0] + nz * SIDE[2]);
        r *= r; r *= r; r *= r;                  // ^8
        return (0.24f * h + side * (0.26f * t - 0.09f) + side * 0.22f * r) * (0.4f + 0.6f * w.daylight);
    }

    private static final float[] SIDE = norm(SUN[0], 0, SUN[2]);

    private static final boolean LITTLE = ByteOrder.nativeOrder() == ByteOrder.LITTLE_ENDIAN;

    private static void putInt(byte[] a, int o, int v) {
        if (LITTLE) { a[o] = (byte) v; a[o + 1] = (byte) (v >> 8); a[o + 2] = (byte) (v >> 16); a[o + 3] = (byte) (v >> 24); }
        else { a[o + 3] = (byte) v; a[o + 2] = (byte) (v >> 8); a[o + 1] = (byte) (v >> 16); a[o] = (byte) (v >> 24); }
    }

    private static int texOf(Part p, int matTex, int f) {
        if (p.truss) return Materials.TEX_TRUSS;
        if (matTex >= 0) return matTex;
        if (f >= 0) {
            int sf = p.surfaces[f];
            if (sf == Part.SURF_STUDS) return Materials.TEX_STUDS;
            if (sf == Part.SURF_INLET) return Materials.TEX_INLET;
            if (sf == Part.SURF_WELD) return Materials.TEX_WELD;
            if (sf == Part.SURF_GLUE) return Materials.TEX_GLUE;
        }
        return Materials.TEX_SMOOTH;
    }

    private static boolean skip(Part p, boolean local) { return !p.visible || p.removed || (!local && p.dynamic); }

    private static float alphaOf(Part p) {
        return p.material == Materials.FORCE_FIELD ? Math.min(p.alpha, 0.5f) : p.alpha;
    }

    private static long areaKey(Part p, boolean local) {
        boolean big = p.vsx > 2 * CHUNK || p.vsy > 2 * CHUNK || p.vsz > 2 * CHUNK;
        int ckx = big || local ? 0x7FFFF : (int) Math.floor(p.px / CHUNK);
        int ckz = big || local ? 0x7FFFF : (int) Math.floor(p.pz / CHUNK);
        return (((long) ckx & 0xFFFFF) << 44) | (((long) ckz & 0xFFFFF) << 24) | (alphaOf(p) < 0.99f ? 1 : 0);
    }

    /**
     * Builds the static parts (or, with local = true, one part centred at the origin without rotation).
     * Two passes: the first counts each batch's vertices, the second writes them straight into buffers of exactly
     * that size, one triangle at a time with a single bulk copy (on Android 1.5, with no JIT and a 16 MB heap,
     * per-value putFloat calls were slow and growing buffers needed several times the memory).
     */
    static LiteMesh build(World world, List<Part> parts, boolean local) {
        LiteMesh m = new LiteMesh();
        HashMap<Long, Batch> first = new HashMap<Long, Batch>();
        Batch[] cache = new Batch[Materials.TEX_COUNT];   // the current part's area's batches, by texture
        long cacheArea = -1;
        // ---- pass 1: count
        for (int pi = 0; pi < parts.size(); pi++) {
            Part p = parts.get(pi);
            if (skip(p, local)) continue;
            Shapes s = Shapes.get(p.visualShape, false);
            int matTex = Materials.texture(p.material);
            long area = areaKey(p, local);
            if (area != cacheArea) { java.util.Arrays.fill(cache, null); cacheArea = area; }
            boolean transp = (area & 1) != 0;
            for (int t = 0; t < s.triCount; t++) {
                int tex = texOf(p, matTex, s.face[t]);
                Batch b = cache[tex];
                if (b == null) {
                    Long key = Long.valueOf(area | ((long) tex << 4));
                    b = first.get(key);
                    if (b == null) { b = newBatch(m, tex, transp); first.put(key, b); }
                    while (b.next != null) b = b.next;
                    cache[tex] = b;
                }
                int n = splits(s.pos, t * 9, p.vsx, p.vsy, p.vsz);
                int add = 3 * n * n;
                if (b.verts + add > MAX_VERTS) {
                    Batch nb = newBatch(m, tex, transp);
                    b.next = nb;
                    b = cache[tex] = nb;
                }
                b.verts += add;
            }
        }
        for (Batch b : m.opaque) alloc(b);
        for (Batch b : m.transparent) alloc(b);
        // ---- pass 2: write
        java.util.Arrays.fill(cache, null);
        cacheArea = -1;
        float[] w = new float[3];
        byte[] tri = new byte[3 * STRIDE];
        int[] sub = new int[6];
        for (int pi = 0; pi < parts.size(); pi++) {
            Part p = parts.get(pi);
            if (skip(p, local)) continue;
            Shapes s = Shapes.get(p.visualShape, false);
            int matTex = Materials.texture(p.material);
            boolean unlit = p.material == Materials.NEON;
            // plastic is the shiny one; textured materials only get a little of it
            float shine = unlit ? 0 : matTex < 0 ? 1f : 0.35f;
            long area = areaKey(p, local);
            if (area != cacheArea) { java.util.Arrays.fill(cache, null); cacheArea = area; }
            float sx = p.vsx, sy = p.vsy, sz = p.vsz;
            int ca = Math.max(0, Math.min(255, Math.round(alphaOf(p) * 255)));
            float[] rot = p.rot, pos = s.pos, nrm = s.nrm;
            for (int t = 0; t < s.triCount; t++) {
                int tex = texOf(p, matTex, s.face[t]);
                Batch b = cache[tex];
                if (b == null) { b = first.get(Long.valueOf(area | ((long) tex << 4))); cache[tex] = b; }
                int o = t * 9;
                float ax = pos[o] * sx, ay = pos[o + 1] * sy, az = pos[o + 2] * sz;
                float bx = pos[o + 3] * sx, by = pos[o + 4] * sy, bz = pos[o + 5] * sz;
                float qx = pos[o + 6] * sx, qy = pos[o + 7] * sy, qz = pos[o + 8] * sz;
                float ux = bx - ax, uy = by - ay, uz = bz - az, vx = qx - ax, vy = qy - ay, vz = qz - az;
                float fnx = Math.abs(uy * vz - uz * vy), fny = Math.abs(uz * vx - ux * vz), fnz = Math.abs(ux * vy - uy * vx);
                int axis = fny >= fnx && fny >= fnz ? 1 : (fnx >= fnz ? 0 : 2);
                float tile = Materials.tile(tex);
                // big faces are cut into tiles: old GPUs work out fog and our lighting only at the corners, so a
                // huge floor made of two triangles took the colour of its far, fogged corners everywhere
                int n = splits(pos, o, sx, sy, sz);
                float inv = 1f / n;
                for (int si = 0; si < n; si++)
                    for (int sj = 0; sj < n - si; sj++)
                        for (int half = 0; half < 2; half++) {
                            if (half == 1 && sj >= n - 1 - si) break;
                            // the sub-triangle's corners as steps along A->B (i) and A->C (j)
                            if (half == 0) { sub[0] = si; sub[1] = sj; sub[2] = si + 1; sub[3] = sj; sub[4] = si; sub[5] = sj + 1; }
                            else { sub[0] = si + 1; sub[1] = sj; sub[2] = si + 1; sub[3] = sj + 1; sub[4] = si; sub[5] = sj + 1; }
                            while (b.data.remaining() < 3 * STRIDE) b = cache[tex] = b.next;
                            int bo = 0;
                            for (int k = 0; k < 3; k++) {
                                float fa = sub[k * 2] * inv, fb = sub[k * 2 + 1] * inv;
                                float lx = ax + ux * fa + vx * fb, ly = ay + uy * fa + vy * fb, lz = az + uz * fa + vz * fb;
                                float rnx = nrm[o] + (nrm[o + 3] - nrm[o]) * fa + (nrm[o + 6] - nrm[o]) * fb;
                                float rny = nrm[o + 1] + (nrm[o + 4] - nrm[o + 1]) * fa + (nrm[o + 7] - nrm[o + 1]) * fb;
                                float rnz = nrm[o + 2] + (nrm[o + 5] - nrm[o + 2]) * fa + (nrm[o + 8] - nrm[o + 2]) * fb;
                                float nx = rnx / sx, ny = rny / sy, nz = rnz / sz;
                                float nl = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
                                if (nl > 0) { nx /= nl; ny /= nl; nz /= nl; }
                                float wx, wy, wz, wnx, wny, wnz;
                                if (local) {
                                    wx = lx; wy = ly; wz = lz;
                                    wnx = nx; wny = ny; wnz = nz;
                                } else {
                                    p.toWorld(lx, ly, lz, w, 0);
                                    wx = w[0]; wy = w[1]; wz = w[2];
                                    wnx = rot[0] * nx + rot[1] * ny + rot[2] * nz;
                                    wny = rot[3] * nx + rot[4] * ny + rot[5] * nz;
                                    wnz = rot[6] * nx + rot[7] * ny + rot[8] * nz;
                                }
                                int cr, cg, cb;
                                if (unlit) { cr = clamp(p.r); cg = clamp(p.g); cb = clamp(p.b); }
                                else {
                                    float l = light(world, wnx, wny, wnz);
                                    // the sheen, by how high up the part the vertex is (0 at its bottom, 1 at its top)
                                    float g = shine > 0 ? shine * gloss(world, wnx, wny, wnz, sy > 0 ? ly / sy + 0.5f : 1f) : 0;
                                    cr = clamp(p.r * l + g); cg = clamp(p.g * l + g); cb = clamp(p.b * l + g);
                                }
                                float u, v;
                                if (axis == 1) { u = lx + sx / 2; v = lz + sz / 2; }
                                else if (axis == 0) { u = lz + sz / 2; v = ly + sy / 2; }
                                else { u = lx + sx / 2; v = ly + sy / 2; }
                                putInt(tri, bo, Float.floatToRawIntBits(wx));
                                putInt(tri, bo + 4, Float.floatToRawIntBits(wy));
                                putInt(tri, bo + 8, Float.floatToRawIntBits(wz));
                                tri[bo + 12] = (byte) cr; tri[bo + 13] = (byte) cg; tri[bo + 14] = (byte) cb; tri[bo + 15] = (byte) ca;
                                putInt(tri, bo + 16, Float.floatToRawIntBits(u / tile));
                                putInt(tri, bo + 20, Float.floatToRawIntBits(v / tile));
                                bo += STRIDE;
                                if (wx < b.minX) b.minX = wx; if (wx > b.maxX) b.maxX = wx;
                                if (wy < b.minY) b.minY = wy; if (wy > b.maxY) b.maxY = wy;
                                if (wz < b.minZ) b.minZ = wz; if (wz > b.maxZ) b.maxZ = wz;
                            }
                            b.data.put(tri);
                            m.totalVerts += 3;
                        }
            }
        }
        for (Batch b : m.opaque) finish(b);
        for (Batch b : m.transparent) finish(b);
        return m;
    }

    /** Tile size for big faces (studs). */
    private static final float TILE = 48f;

    /** How many pieces each edge of triangle o (scaled by sx, sy, sz) is cut into. */
    private static int splits(float[] pos, int o, float sx, float sy, float sz) {
        float m = 0;
        for (int e = 0; e < 3; e++) {
            int a = o + e * 3, b = o + ((e + 1) % 3) * 3;
            float dx = (pos[b] - pos[a]) * sx, dy = (pos[b + 1] - pos[a + 1]) * sy, dz = (pos[b + 2] - pos[a + 2]) * sz;
            float l = dx * dx + dy * dy + dz * dz;
            if (l > m) m = l;
        }
        if (m <= TILE * TILE) return 1;
        return Math.min(16, (int) Math.ceil(Math.sqrt(m) / TILE));
    }

    private static Batch newBatch(LiteMesh m, int tex, boolean transp) {
        Batch b = new Batch();
        b.tex = tex;
        b.transparent = transp;
        (transp ? m.transparent : m.opaque).add(b);
        return b;
    }

    private static void alloc(Batch b) {
        b.data = ByteBuffer.allocateDirect(b.verts * STRIDE).order(ByteOrder.nativeOrder());
    }

    private static int clamp(float v) { return Math.max(0, Math.min(255, Math.round(v * 255))); }

    /** Rewinds the buffer and works out the bounding sphere. */
    private static void finish(Batch b) {
        b.verts = b.data.position() / STRIDE;
        b.data.position(0);
        b.next = null;
        b.cx = (b.minX + b.maxX) / 2; b.cy = (b.minY + b.maxY) / 2; b.cz = (b.minZ + b.maxZ) / 2;
        float dx = b.maxX - b.minX, dy = b.maxY - b.minY, dz = b.maxZ - b.minZ;
        b.radius = (float) Math.sqrt(dx * dx + dy * dy + dz * dz) / 2;
    }
}
