package com.brickplay.render;

import android.opengl.GLES20;

import com.brickplay.world.Part;
import com.brickplay.world.Shapes;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;

/**
 * Stencil shadow volumes for a directional sun (z-fail / "Carmack's reverse").
 * For each closed part mesh: the triangles facing away from the sun form the near cap, and every silhouette edge
 * is extruded to infinity (w = 0) away from the sun. Volumes from a directional light meet at one point at
 * infinity, so no far cap is needed. Vertex format: x, y, z, w floats.
 */
public final class ShadowVolumes {
    private static final float CHUNK = 96f;
    private static final float OFFSET = 0.03f;      // push the near cap just behind the surface it comes from
    public static final int MAX_TRIS = 120000;      // budget for old phones; biggest parts first

    /** Shared-vertex topology of a unit shape. */
    static final class Topo {
        float[] v;      // unique vertices, xyz
        int[] tri;      // 3 indices per triangle
        int[] edge;     // v0, v1, triA, triB (triB -1 if open)
    }

    private static final Topo[] TOPO = new Topo[6];

    static synchronized Topo topo(int shape) {
        if (TOPO[shape] != null) return TOPO[shape];
        Shapes s = Shapes.get(shape, false); // same mesh as drawn, so curved parts don't self-shadow in blotches
        HashMap<String, Integer> index = new HashMap<String, Integer>();
        float[] verts = new float[s.triCount * 9];
        int nv = 0;
        int[] tri = new int[s.triCount * 3];
        for (int i = 0; i < s.triCount * 3; i++) {
            float x = s.pos[i * 3], y = s.pos[i * 3 + 1], z = s.pos[i * 3 + 2];
            String k = Math.round(x * 1e4) + "," + Math.round(y * 1e4) + "," + Math.round(z * 1e4);
            Integer id = index.get(k);
            if (id == null) {
                id = nv;
                index.put(k, id);
                verts[nv * 3] = x; verts[nv * 3 + 1] = y; verts[nv * 3 + 2] = z;
                nv++;
            }
            tri[i] = id;
        }
        HashMap<Long, int[]> edges = new HashMap<Long, int[]>();
        for (int t = 0; t < s.triCount; t++) {
            for (int k = 0; k < 3; k++) {
                int a = tri[t * 3 + k], b = tri[t * 3 + (k + 1) % 3];
                long key = Math.min(a, b) * 100000L + Math.max(a, b);
                int[] e = edges.get(key);
                if (e == null) edges.put(key, new int[] { a, b, t, -1 });
                else e[3] = t;
            }
        }
        Topo tp = new Topo();
        tp.v = Arrays.copyOf(verts, nv * 3);
        tp.tri = tri;
        tp.edge = new int[edges.size() * 4];
        int i = 0;
        for (int[] e : edges.values()) { System.arraycopy(e, 0, tp.edge, i, 4); i += 4; }
        TOPO[shape] = tp;
        return tp;
    }

    // ------------------------------------------------------------------ static world volumes

    public static final class Batch {
        FloatBuffer data;
        int verts, vbo;
        float minX = Float.MAX_VALUE, minY = Float.MAX_VALUE, minZ = Float.MAX_VALUE;
        float maxX = -Float.MAX_VALUE, maxY = -Float.MAX_VALUE, maxZ = -Float.MAX_VALUE;
    }

    public final List<Batch> batches = new ArrayList<Batch>();
    public int totalTris;

    /** Collects triangles into a growable float list. */
    static final class Sink {
        float[] d = new float[4096];
        int n; // floats
        void v(float x, float y, float z, float w) {
            if (n + 4 > d.length) d = Arrays.copyOf(d, d.length * 2);
            d[n++] = x; d[n++] = y; d[n++] = z; d[n++] = w;
        }
    }

    public static ShadowVolumes build(List<Part> parts, float[] sun) {
        ShadowVolumes sv = new ShadowVolumes();
        List<Part> casters = new ArrayList<Part>();
        for (Part p : parts) if (p.visible && p.alpha > 0.5f) casters.add(p);
        // biggest first so the budget is spent on what matters most
        Part[] arr = casters.toArray(new Part[0]);
        Arrays.sort(arr, new Comparator<Part>() {
            @Override
            public int compare(Part a, Part b) {
                float va = a.vsx * a.vsy * a.vsz, vb = b.vsx * b.vsy * b.vsz;
                return va > vb ? -1 : va < vb ? 1 : 0;
            }
        });
        HashMap<Long, Sink> chunks = new HashMap<Long, Sink>();
        List<Object[]> pending = new ArrayList<Object[]>();
        HashMap<Long, float[]> bounds = new HashMap<Long, float[]>();
        float[] world = new float[3 * 512];
        for (Part p : arr) {
            if (sv.totalTris >= MAX_TRIS) break;
            Topo tp = topo(p.visualShape);
            int nv = tp.v.length / 3;
            if (world.length < nv * 3) world = new float[nv * 3];
            for (int i = 0; i < nv; i++)
                p.toWorld(tp.v[i * 3] * p.vsx, tp.v[i * 3 + 1] * p.vsy, tp.v[i * 3 + 2] * p.vsz, world, i * 3);
            boolean big = p.vsx > 2 * CHUNK || p.vsy > 2 * CHUNK || p.vsz > 2 * CHUNK;
            long key = big ? Long.MIN_VALUE : ((long) Math.floor(p.px / CHUNK) << 32) ^ ((long) Math.floor(p.pz / CHUNK) & 0xFFFFFFFFL);
            Sink s = chunks.get(key);
            if (s == null) { s = new Sink(); chunks.put(key, s); bounds.put(key, new float[] { 1e30f, 1e30f, 1e30f, -1e30f, -1e30f, -1e30f }); }
            int before = s.n / 4;
            sv.totalTris += emit(tp, world, sun, s);
            pending.add(new Object[] { p, key, before, s.n / 4 - before });
            float[] bb = bounds.get(key);
            for (int i = 0; i < nv; i++) {
                for (int k = 0; k < 3; k++) {
                    bb[k] = Math.min(bb[k], world[i * 3 + k]);
                    bb[3 + k] = Math.max(bb[3 + k], world[i * 3 + k]);
                }
            }
        }
        HashMap<Long, Integer> batchOf = new HashMap<Long, Integer>();
        for (Long k : chunks.keySet()) {
            Sink s = chunks.get(k);
            if (s.n == 0) continue;
            Batch b = new Batch();
            b.data = ByteBuffer.allocateDirect(s.n * 4).order(ByteOrder.nativeOrder()).asFloatBuffer();
            b.data.put(s.d, 0, s.n).flip();
            b.verts = s.n / 4;
            float[] bb = bounds.get(k);
            // the volume runs away from the sun; cover a long stretch of it for culling
            float ext = 300f;
            b.minX = Math.min(bb[0], bb[0] - sun[0] * ext); b.maxX = Math.max(bb[3], bb[3] - sun[0] * ext);
            b.minY = Math.min(bb[1], bb[1] - sun[1] * ext); b.maxY = Math.max(bb[4], bb[4] - sun[1] * ext);
            b.minZ = Math.min(bb[2], bb[2] - sun[2] * ext); b.maxZ = Math.max(bb[5], bb[5] - sun[2] * ext);
            batchOf.put(k, sv.batches.size());
            sv.batches.add(b);
        }
        for (Object[] r : pending) {
            Integer bi = batchOf.get(r[1]);
            if (bi == null || (Integer) r[3] == 0) continue;
            sv.ranges.put((Part) r[0], new int[] { bi, (Integer) r[2], (Integer) r[3] });
        }
        return sv;
    }

    /** Emits the volume of one closed mesh (world-space vertices). Returns the triangle count. */
    static int emit(Topo tp, float[] w, float[] sun, Sink out) {
        int nt = tp.tri.length / 3;
        boolean[] back = new boolean[nt];
        int tris = 0;
        float ox = -sun[0] * OFFSET, oy = -sun[1] * OFFSET, oz = -sun[2] * OFFSET;
        for (int t = 0; t < nt; t++) {
            int a = tp.tri[t * 3] * 3, b = tp.tri[t * 3 + 1] * 3, c = tp.tri[t * 3 + 2] * 3;
            float ux = w[b] - w[a], uy = w[b + 1] - w[a + 1], uz = w[b + 2] - w[a + 2];
            float vx = w[c] - w[a], vy = w[c + 1] - w[a + 1], vz = w[c + 2] - w[a + 2];
            float nx = uy * vz - uz * vy, ny = uz * vx - ux * vz, nz = ux * vy - uy * vx;
            back[t] = nx * sun[0] + ny * sun[1] + nz * sun[2] < 0;
            if (!back[t]) continue;
            // near cap, reversed winding (its outside faces the sun)
            out.v(w[a] + ox, w[a + 1] + oy, w[a + 2] + oz, 1);
            out.v(w[c] + ox, w[c + 1] + oy, w[c + 2] + oz, 1);
            out.v(w[b] + ox, w[b + 1] + oy, w[b + 2] + oz, 1);
            tris++;
        }
        for (int e = 0; e < tp.edge.length; e += 4) {
            int ta = tp.edge[e + 2], tb = tp.edge[e + 3];
            boolean ba = back[ta], bb = tb >= 0 && back[tb];
            if (ba == bb) continue;
            int t = ba ? ta : tb; // the back-facing triangle owning this silhouette edge
            // the edge in that triangle's winding order
            int v0 = tp.edge[e], v1 = tp.edge[e + 1];
            int i0 = -1;
            for (int k = 0; k < 3; k++) if (tp.tri[t * 3 + k] == v0) i0 = k;
            if (tp.tri[t * 3 + (i0 + 1) % 3] != v1) { int tmp = v0; v0 = v1; v1 = tmp; }
            int a = v0 * 3, b = v1 * 3;
            out.v(w[a] + ox, w[a + 1] + oy, w[a + 2] + oz, 1);
            out.v(w[b] + ox, w[b + 1] + oy, w[b + 2] + oz, 1);
            out.v(-sun[0], -sun[1], -sun[2], 0);
            tris++;
        }
        return tris;
    }

    // ------------------------------------------------------------------ hiding parts that became dynamic

    /** Vertex ranges each part occupies, so a part moved by a script can be blanked out of the static volumes. */
    public final HashMap<Part, int[]> ranges = new HashMap<Part, int[]>(); // batch index, first vertex, count (repeated)

    /** GL thread: overwrite a part's static volume with degenerate triangles. */
    public void hide(Part p) {
        int[] r = ranges.remove(p);
        if (r == null) return;
        for (int i = 0; i < r.length; i += 3) {
            Batch b = batches.get(r[i]);
            if (b.vbo == 0) continue;
            java.nio.ByteBuffer zero = ByteBuffer.allocateDirect(r[i + 2] * 16).order(ByteOrder.nativeOrder());
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, b.vbo);
            GLES20.glBufferSubData(GLES20.GL_ARRAY_BUFFER, r[i + 1] * 16, r[i + 2] * 16, zero);
            if (b.data != null) for (int k = r[i + 1] * 4; k < (r[i + 1] + r[i + 2]) * 4; k++) b.data.put(k, 0f);
        }
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0);
    }

    // ------------------------------------------------------------------ GL

    public void upload() {
        int[] id = new int[1];
        for (Batch b : batches) {
            GLES20.glGenBuffers(1, id, 0);
            b.vbo = id[0];
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, b.vbo);
            b.data.position(0);
            GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, b.verts * 16, b.data, GLES20.GL_STATIC_DRAW);
        }
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0);
    }

    public void dropCpuCopies() { for (Batch b : batches) b.data = null; }

    public boolean hasCpuCopies() { return batches.isEmpty() || batches.get(0).data != null; }

    /** Draws all volumes into the stencil buffer (state is set up by the caller). */
    public void draw(Frustum fr) {
        GLES20.glEnableVertexAttribArray(0);
        for (Batch b : batches) {
            if (!fr.visible(b.minX, b.minY, b.minZ, b.maxX, b.maxY, b.maxZ)) continue;
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, b.vbo);
            GLES20.glVertexAttribPointer(0, 4, GLES20.GL_FLOAT, false, 16, 0);
            GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, b.verts);
        }
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0);
    }
}
