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

    /** Builds the static parts (or, with local = true, one part centred at the origin without rotation). */
    static LiteMesh build(World world, List<Part> parts, boolean local) {
        LiteMesh m = new LiteMesh();
        HashMap<Long, Batch> open = new HashMap<Long, Batch>();
        float[] w = new float[3];
        for (int pi = 0; pi < parts.size(); pi++) {
            Part p = parts.get(pi);
            if (!p.visible || p.removed || (!local && p.dynamic)) continue;
            Shapes s = Shapes.get(p.visualShape, false);
            int matTex = Materials.texture(p.material);
            boolean unlit = p.material == Materials.NEON;
            float alpha = p.alpha;
            if (p.material == Materials.FORCE_FIELD) alpha = Math.min(alpha, 0.5f);
            boolean transp = alpha < 0.99f;
            boolean big = p.vsx > 2 * CHUNK || p.vsy > 2 * CHUNK || p.vsz > 2 * CHUNK;
            int ckx = big || local ? 0x7FFFF : (int) Math.floor(p.px / CHUNK);
            int ckz = big || local ? 0x7FFFF : (int) Math.floor(p.pz / CHUNK);
            long areaKey = (((long) ckx & 0xFFFFF) << 44) | (((long) ckz & 0xFFFFF) << 24) | (transp ? 1 : 0);
            float sx = p.vsx, sy = p.vsy, sz = p.vsz;
            int ca = Math.max(0, Math.min(255, Math.round(alpha * 255)));
            for (int t = 0; t < s.triCount; t++) {
                int f = s.face[t];
                int tex;
                if (p.truss) tex = Materials.TEX_TRUSS;
                else if (matTex >= 0) tex = matTex;
                else if (f >= 0 && p.surfaces[f] == Part.SURF_STUDS) tex = Materials.TEX_STUDS;
                else if (f >= 0 && p.surfaces[f] == Part.SURF_INLET) tex = Materials.TEX_INLET;
                else if (f >= 0 && p.surfaces[f] == Part.SURF_WELD) tex = Materials.TEX_WELD;
                else if (f >= 0 && p.surfaces[f] == Part.SURF_GLUE) tex = Materials.TEX_GLUE;
                else tex = Materials.TEX_SMOOTH;
                Long key = areaKey | ((long) tex << 4);
                Batch b = open.get(key);
                if (b == null || b.verts + 3 > MAX_VERTS) {
                    b = new Batch();
                    b.tex = tex;
                    b.transparent = transp;
                    b.data = ByteBuffer.allocateDirect(256 * STRIDE).order(ByteOrder.nativeOrder());
                    open.put(key, b);
                    (transp ? m.transparent : m.opaque).add(b);
                }
                if (b.data.remaining() < 3 * STRIDE) b.data = grow(b.data);
                int o = t * 9;
                float ax = s.pos[o] * sx, ay = s.pos[o + 1] * sy, az = s.pos[o + 2] * sz;
                float bx = s.pos[o + 3] * sx, by = s.pos[o + 4] * sy, bz = s.pos[o + 5] * sz;
                float qx = s.pos[o + 6] * sx, qy = s.pos[o + 7] * sy, qz = s.pos[o + 8] * sz;
                float ux = bx - ax, uy = by - ay, uz = bz - az, vx = qx - ax, vy = qy - ay, vz = qz - az;
                float fnx = Math.abs(uy * vz - uz * vy), fny = Math.abs(uz * vx - ux * vz), fnz = Math.abs(ux * vy - uy * vx);
                int axis = fny >= fnx && fny >= fnz ? 1 : (fnx >= fnz ? 0 : 2);
                float tile = Materials.tile(tex);
                for (int k = 0; k < 3; k++) {
                    int vo = o + k * 3;
                    float lx = s.pos[vo] * sx, ly = s.pos[vo + 1] * sy, lz = s.pos[vo + 2] * sz;
                    float nx = s.nrm[vo] / sx, ny = s.nrm[vo + 1] / sy, nz = s.nrm[vo + 2] / sz;
                    float nl = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
                    if (nl > 0) { nx /= nl; ny /= nl; nz /= nl; }
                    float wnx, wny, wnz;
                    if (local) {
                        w[0] = lx; w[1] = ly; w[2] = lz;
                        wnx = nx; wny = ny; wnz = nz;
                    } else {
                        p.toWorld(lx, ly, lz, w, 0);
                        wnx = p.rot[0] * nx + p.rot[1] * ny + p.rot[2] * nz;
                        wny = p.rot[3] * nx + p.rot[4] * ny + p.rot[5] * nz;
                        wnz = p.rot[6] * nx + p.rot[7] * ny + p.rot[8] * nz;
                    }
                    float l = unlit ? 1f : light(world, wnx, wny, wnz);
                    int cr = clamp(p.r * l), cg = clamp(p.g * l), cb = clamp(p.b * l);
                    float u, v;
                    if (axis == 1) { u = lx + sx / 2; v = lz + sz / 2; }
                    else if (axis == 0) { u = lz + sz / 2; v = ly + sy / 2; }
                    else { u = lx + sx / 2; v = ly + sy / 2; }
                    ByteBuffer bb = b.data;
                    bb.putFloat(w[0]).putFloat(w[1]).putFloat(w[2]);
                    bb.put((byte) cr).put((byte) cg).put((byte) cb).put((byte) ca);
                    bb.putFloat(u / tile).putFloat(v / tile);
                    if (w[0] < b.minX) b.minX = w[0]; if (w[0] > b.maxX) b.maxX = w[0];
                    if (w[1] < b.minY) b.minY = w[1]; if (w[1] > b.maxY) b.maxY = w[1];
                    if (w[2] < b.minZ) b.minZ = w[2]; if (w[2] > b.maxZ) b.maxZ = w[2];
                }
                b.verts += 3;
                m.totalVerts += 3;
            }
        }
        for (Batch b : m.opaque) finish(b);
        for (Batch b : m.transparent) finish(b);
        return m;
    }

    /** Doubles a batch buffer (up to MAX_VERTS) so small places never hold big empty buffers: the heap is tiny on old phones. */
    private static ByteBuffer grow(ByteBuffer old) {
        int cap = Math.min(MAX_VERTS * STRIDE, old.capacity() * 2);
        ByteBuffer n = ByteBuffer.allocateDirect(cap).order(ByteOrder.nativeOrder());
        old.flip();
        n.put(old);
        return n;
    }

    private static int clamp(float v) { return Math.max(0, Math.min(255, Math.round(v * 255))); }

    /** Shrinks the buffer to its contents and works out the bounding sphere. */
    private static void finish(Batch b) {
        ByteBuffer exact = ByteBuffer.allocateDirect(b.verts * STRIDE).order(ByteOrder.nativeOrder());
        b.data.flip();
        exact.put(b.data);
        exact.position(0);
        b.data = exact;
        b.cx = (b.minX + b.maxX) / 2; b.cy = (b.minY + b.maxY) / 2; b.cz = (b.minZ + b.maxZ) / 2;
        float dx = b.maxX - b.minX, dy = b.maxY - b.minY, dz = b.maxZ - b.minZ;
        b.radius = (float) Math.sqrt(dx * dx + dy * dy + dz * dz) / 2;
    }
}
