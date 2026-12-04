package com.brickplay.render;

import android.opengl.GLES20;

import com.brickplay.world.Materials;
import com.brickplay.world.Part;
import com.brickplay.world.Shapes;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

/**
 * Bakes all parts into a few big static vertex buffers, grouped by texture and by area of the map
 * so that off-screen groups can be skipped.
 * Vertex layout (28 bytes): position 3f, normal 4b, colour 4ub, uv 2f.
 */
public final class WorldMesh {
    public static final int STRIDE = 28;
    private static final float CHUNK = 96f;
    private static final int MAX_VERTS = 30000;

    public static final class Batch {
        public int tex;
        public boolean transparent, unlit;
        public ByteBuffer data;
        public int verts;
        public int vbo;
        public float minX = Float.MAX_VALUE, minY = Float.MAX_VALUE, minZ = Float.MAX_VALUE;
        public float maxX = -Float.MAX_VALUE, maxY = -Float.MAX_VALUE, maxZ = -Float.MAX_VALUE;
        float cx, cy, cz; // centre, for sorting transparent batches
    }

    public final List<Batch> opaque = new ArrayList<Batch>();
    public final List<Batch> transparent = new ArrayList<Batch>();
    public int totalVerts;
    /** Per part: batch, first vertex, vertex count (repeated), so a part can be blanked out when it becomes dynamic. */
    public final HashMap<Part, ArrayList<Object>> ranges = new HashMap<Part, ArrayList<Object>>();
    private boolean recordRanges = true;

    /** CPU-side build; safe to call off the GL thread. */
    public static WorldMesh build(List<Part> parts) { return buildInto(new WorldMesh(), parts); }

    private static WorldMesh buildInto(WorldMesh m, List<Part> parts) {
        HashMap<Long, Batch> open = new HashMap<Long, Batch>();
        float[] w = new float[3];
        for (Part p : parts) {
            if (!p.visible || p.dynamic || p.removed) continue;
            Shapes s = Shapes.get(p.visualShape, false);
            ArrayList<Object> rl = m.recordRanges ? new ArrayList<Object>() : null;
            int matTex = Materials.texture(p.material);
            boolean unlit = p.material == Materials.NEON;
            float alpha = p.alpha;
            if (p.material == Materials.FORCE_FIELD) alpha = Math.min(alpha, 0.5f);
            boolean transp = alpha < 0.99f;
            boolean big = p.vsx > 2 * CHUNK || p.vsy > 2 * CHUNK || p.vsz > 2 * CHUNK;
            int ckx = big ? 0x7FFFF : (int) Math.floor(p.px / CHUNK);
            int ckz = big ? 0x7FFFF : (int) Math.floor(p.pz / CHUNK);
            long partKey = (((long) ckx & 0xFFFFF) << 44) | (((long) ckz & 0xFFFFF) << 24) | (transp ? 2 : 0) | (unlit ? 1 : 0);
            int cr = clamp255(p.r), cg = clamp255(p.g), cb = clamp255(p.b), ca = clamp255(alpha);
            float sx = p.vsx, sy = p.vsy, sz = p.vsz;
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
                Long key = partKey | ((long) tex << 4);
                Batch b = open.get(key);
                if (b == null || b.verts + 3 > MAX_VERTS) {
                    b = new Batch();
                    b.tex = tex; b.transparent = transp; b.unlit = unlit;
                    b.data = ByteBuffer.allocateDirect((m.recordRanges ? MAX_VERTS : s.triCount * 3) * STRIDE).order(ByteOrder.nativeOrder());
                    open.put(key, b);
                    (transp ? m.transparent : m.opaque).add(b);
                }
                // flat face normal in scaled local space, for picking the texture projection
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
                    p.toWorld(lx, ly, lz, w, 0);
                    // normal: inverse-transpose of the scale, then rotate
                    float nx = s.nrm[vo] / sx, ny = s.nrm[vo + 1] / sy, nz = s.nrm[vo + 2] / sz;
                    float nl = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
                    if (nl > 0) { nx /= nl; ny /= nl; nz /= nl; }
                    float wx = p.rot[0] * nx + p.rot[1] * ny + p.rot[2] * nz;
                    float wy = p.rot[3] * nx + p.rot[4] * ny + p.rot[5] * nz;
                    float wz = p.rot[6] * nx + p.rot[7] * ny + p.rot[8] * nz;
                    float u, v;
                    if (axis == 1) { u = lx + sx / 2; v = lz + sz / 2; }
                    else if (axis == 0) { u = lz + sz / 2; v = ly + sy / 2; }
                    else { u = lx + sx / 2; v = ly + sy / 2; }
                    ByteBuffer bb = b.data;
                    bb.putFloat(w[0]).putFloat(w[1]).putFloat(w[2]);
                    bb.put((byte) Math.round(wx * 127)).put((byte) Math.round(wy * 127)).put((byte) Math.round(wz * 127)).put((byte) 0);
                    bb.put((byte) cr).put((byte) cg).put((byte) cb).put((byte) ca);
                    bb.putFloat(u / tile).putFloat(v / tile);
                    if (w[0] < b.minX) b.minX = w[0]; if (w[0] > b.maxX) b.maxX = w[0];
                    if (w[1] < b.minY) b.minY = w[1]; if (w[1] > b.maxY) b.maxY = w[1];
                    if (w[2] < b.minZ) b.minZ = w[2]; if (w[2] > b.maxZ) b.maxZ = w[2];
                }
                if (rl != null) {
                    int n = rl.size();
                    if (n >= 3 && rl.get(n - 3) == b && (Integer) rl.get(n - 2) + (Integer) rl.get(n - 1) == b.verts) rl.set(n - 1, (Integer) rl.get(n - 1) + 3);
                    else { rl.add(b); rl.add(b.verts); rl.add(3); }
                }
                b.verts += 3;
                m.totalVerts += 3;
            }
            if (rl != null && !rl.isEmpty()) m.ranges.put(p, rl);
        }
        for (Batch b : m.opaque) finish(b);
        for (Batch b : m.transparent) finish(b);
        return m;
    }

    /**
     * A small mesh of one part in its own local space (centre at the origin, no rotation), drawn with a model matrix.
     * Used for parts that scripts move or change.
     */
    public static WorldMesh buildLocal(Part src) {
        Part p = new Part();
        p.copyLook(src);
        p.px = p.py = p.pz = 0;
        ArrayList<Part> one = new ArrayList<Part>(1);
        one.add(p);
        WorldMesh m = new WorldMesh();
        m.recordRanges = false;
        return buildInto(m, one);
    }

    /** GL thread: overwrite a static part's vertices with degenerate triangles so it disappears from the baked mesh. */
    public void hide(Part p) {
        ArrayList<Object> rl = ranges.remove(p);
        if (rl == null) return;
        for (int i = 0; i < rl.size(); i += 3) {
            Batch b = (Batch) rl.get(i);
            int first = (Integer) rl.get(i + 1), n = (Integer) rl.get(i + 2);
            if (b.data != null) for (int k = first * STRIDE; k < (first + n) * STRIDE; k++) b.data.put(k, (byte) 0);
            if (b.vbo == 0) continue;
            ByteBuffer zero = ByteBuffer.allocateDirect(n * STRIDE).order(ByteOrder.nativeOrder());
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, b.vbo);
            GLES20.glBufferSubData(GLES20.GL_ARRAY_BUFFER, first * STRIDE, n * STRIDE, zero);
        }
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0);
    }

    /** GL thread: free the buffers of a per-part mesh. */
    public void release() {
        int[] id = new int[1];
        for (Batch b : opaque) if (b.vbo != 0) { id[0] = b.vbo; GLES20.glDeleteBuffers(1, id, 0); b.vbo = 0; }
        for (Batch b : transparent) if (b.vbo != 0) { id[0] = b.vbo; GLES20.glDeleteBuffers(1, id, 0); b.vbo = 0; }
    }

    private static void finish(Batch b) {
        b.data.flip();
        b.cx = (b.minX + b.maxX) / 2; b.cy = (b.minY + b.maxY) / 2; b.cz = (b.minZ + b.maxZ) / 2;
    }

    private static int clamp255(float v) { return Math.max(0, Math.min(255, Math.round(v * 255))); }

    /** Upload to the GPU; must run on the GL thread. Keeps CPU copies so a lost context can re-upload. */
    public void upload() {
        upload(opaque);
        upload(transparent);
    }

    private static void upload(List<Batch> list) {
        int[] ids = new int[1];
        for (Batch b : list) {
            GLES20.glGenBuffers(1, ids, 0);
            b.vbo = ids[0];
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, b.vbo);
            b.data.position(0);
            GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, b.verts * STRIDE, b.data, GLES20.GL_STATIC_DRAW);
        }
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0);
    }

    /** Release CPU copies once uploaded, to save memory on small devices. */
    public void dropCpuCopies() {
        for (Batch b : opaque) b.data = null;
        for (Batch b : transparent) b.data = null;
    }

    public boolean hasCpuCopies() { return opaque.isEmpty() || opaque.get(0).data != null; }

    public static void bindAttribs() {
        GLES20.glEnableVertexAttribArray(0);
        GLES20.glEnableVertexAttribArray(1);
        GLES20.glEnableVertexAttribArray(2);
        GLES20.glEnableVertexAttribArray(3);
        GLES20.glVertexAttribPointer(0, 3, GLES20.GL_FLOAT, false, STRIDE, 0);
        GLES20.glVertexAttribPointer(1, 3, GLES20.GL_BYTE, true, STRIDE, 12);
        GLES20.glVertexAttribPointer(2, 4, GLES20.GL_UNSIGNED_BYTE, true, STRIDE, 16);
        GLES20.glVertexAttribPointer(3, 2, GLES20.GL_FLOAT, false, STRIDE, 20);
    }

    /** Plastic shine per texture: smooth plastic is glossy, rough materials barely shine. */
    public static final float[] SHINE = { 1.0f, 0.9f, 0.6f, 0.3f, 0.12f, 0.12f, 0.08f, 1.3f, 0.7f, 0.3f, 0.9f, 0.9f };

    public int draw(List<Batch> list, Frustum fr, int[] texIds, int uUnlit, int uShine, float camX, float camY, float camZ) {
        int drawn = 0;
        int lastTex = -1;
        int lastUnlit = -1;
        if (list == transparent) sortBackToFront(list, camX, camY, camZ);
        for (Batch b : list) {
            if (fr != null && !fr.visible(b.minX, b.minY, b.minZ, b.maxX, b.maxY, b.maxZ)) continue;
            if (b.tex != lastTex) {
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texIds[b.tex]);
                GLES20.glUniform1f(uShine, SHINE[b.tex]);
                lastTex = b.tex;
            }
            int ul = b.unlit ? 1 : 0;
            if (ul != lastUnlit) { GLES20.glUniform1f(uUnlit, ul); lastUnlit = ul; }
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, b.vbo);
            bindAttribs();
            GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, b.verts);
            drawn++;
        }
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0);
        return drawn;
    }

    private static void sortBackToFront(List<Batch> list, final float x, final float y, final float z) {
        // insertion sort: the list is small and nearly sorted from frame to frame
        for (int i = 1; i < list.size(); i++) {
            Batch b = list.get(i);
            float db = d2(b, x, y, z);
            int j = i - 1;
            while (j >= 0 && d2(list.get(j), x, y, z) < db) { list.set(j + 1, list.get(j)); j--; }
            list.set(j + 1, b);
        }
    }

    private static float d2(Batch b, float x, float y, float z) {
        float dx = b.cx - x, dy = b.cy - y, dz = b.cz - z;
        return dx * dx + dy * dy + dz * dz;
    }
}
