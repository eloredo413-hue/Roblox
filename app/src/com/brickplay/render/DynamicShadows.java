package com.brickplay.render;

import android.opengl.GLES20;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Shadow volumes for moving things (the player, parts moved by scripts), extruded on the GPU.
 * Each shape is uploaded once as a "fin" mesh: every triangle gets its own copy of its corners carrying the
 * face normal, and every edge gets a zero-area quad joining the two faces that share it. The vertex shader
 * leaves corners of faces turned away from the sun in place (the near cap) and sends corners of sun-facing
 * faces to infinity, which stretches the edge quads on the silhouette into the volume's sides.
 * Per frame this costs one matrix upload per object; nothing is rebuilt on the CPU.
 */
public final class DynamicShadows {
    private static final String VS =
            "uniform mat4 u_vp; uniform mat4 u_model; uniform vec3 u_sun; uniform vec3 u_inv2;\n" +
            "attribute vec3 a_pos; attribute vec3 a_nrm;\n" +
            "void main() {\n" +
            "  vec3 wp = (u_model * vec4(a_pos, 1.0)).xyz;\n" +
            "  vec3 n = (u_model * vec4(a_nrm * u_inv2, 0.0)).xyz;\n" +
            "  float lit = step(0.0, dot(n, u_sun));\n" +
            "  vec4 p = mix(vec4(wp - u_sun * 0.03, 1.0), vec4(-u_sun, 0.0), lit);\n" +
            "  gl_Position = u_vp * p;\n" +
            "}\n";
    private static final String FS = "precision mediump float; void main() { gl_FragColor = vec4(0.0); }\n";

    private Shader shader;
    private int uVp, uModel, uSun, uInv2;
    private final int[] vbo = new int[6], verts = new int[6];

    /** GL thread. */
    public void create() {
        shader = new Shader(VS, FS, "a_pos", "a_nrm");
        uVp = shader.u("u_vp"); uModel = shader.u("u_model"); uSun = shader.u("u_sun"); uInv2 = shader.u("u_inv2");
        GLES20.glGenBuffers(6, vbo, 0);
        for (int s = 0; s < 6; s++) {
            float[] d = fins(ShadowVolumes.topo(s));
            ByteBuffer bb = ByteBuffer.allocateDirect(d.length * 4).order(ByteOrder.nativeOrder());
            bb.asFloatBuffer().put(d);
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, vbo[s]);
            GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, d.length * 4, bb, GLES20.GL_STATIC_DRAW);
            verts[s] = d.length / 6;
        }
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0);
    }

    /** Builds the fin mesh (x y z nx ny nz per vertex). Public static so desktop tests can check it. */
    public static float[] fins(ShadowVolumes.Topo tp) {
        int nt = tp.tri.length / 3;
        float[] fn = new float[nt * 3];
        for (int t = 0; t < nt; t++) {
            int a = tp.tri[t * 3] * 3, b = tp.tri[t * 3 + 1] * 3, c = tp.tri[t * 3 + 2] * 3;
            float[] v = tp.v;
            float ux = v[b] - v[a], uy = v[b + 1] - v[a + 1], uz = v[b + 2] - v[a + 2];
            float wx = v[c] - v[a], wy = v[c + 1] - v[a + 1], wz = v[c + 2] - v[a + 2];
            float nx = uy * wz - uz * wy, ny = uz * wx - ux * wz, nz = ux * wy - uy * wx;
            float l = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
            if (l > 0) { nx /= l; ny /= l; nz /= l; }
            fn[t * 3] = nx; fn[t * 3 + 1] = ny; fn[t * 3 + 2] = nz;
        }
        int edges = tp.edge.length / 4;
        float[] out = new float[(nt * 3 + edges * 6) * 6];
        int o = 0;
        // faces, reversed winding so the near cap faces the sun (same orientation as the static volumes)
        for (int t = 0; t < nt; t++) {
            int[] order = { 0, 2, 1 };
            for (int k : order) o = put(out, o, tp.v, tp.tri[t * 3 + k], fn, t);
        }
        for (int e = 0; e < tp.edge.length; e += 4) {
            int ta = tp.edge[e + 2], tb = tp.edge[e + 3];
            if (tb < 0) continue;
            // the edge as reversed triangle A walks it: u0 -> u1
            int v0 = tp.edge[e], v1 = tp.edge[e + 1];
            int i0 = -1;
            for (int k = 0; k < 3; k++) if (tp.tri[ta * 3 + k] == v0) i0 = k;
            boolean forwardInA = tp.tri[ta * 3 + (i0 + 1) % 3] == v1; // original winding of A goes v0 -> v1
            int u0 = forwardInA ? v1 : v0, u1 = forwardInA ? v0 : v1;
            o = put(out, o, tp.v, u1, fn, ta); o = put(out, o, tp.v, u0, fn, ta); o = put(out, o, tp.v, u0, fn, tb);
            o = put(out, o, tp.v, u1, fn, ta); o = put(out, o, tp.v, u0, fn, tb); o = put(out, o, tp.v, u1, fn, tb);
        }
        return o == out.length ? out : java.util.Arrays.copyOf(out, o);
    }

    private static int put(float[] out, int o, float[] v, int vi, float[] fn, int t) {
        out[o++] = v[vi * 3]; out[o++] = v[vi * 3 + 1]; out[o++] = v[vi * 3 + 2];
        out[o++] = fn[t * 3]; out[o++] = fn[t * 3 + 1]; out[o++] = fn[t * 3 + 2];
        return o;
    }

    /** Stencil state must already be set by the caller. */
    public void begin(float[] vp, float[] sun) {
        shader.use();
        GLES20.glUniformMatrix4fv(uVp, 1, false, vp, 0);
        GLES20.glUniform3fv(uSun, 1, sun, 0);
        GLES20.glEnableVertexAttribArray(0);
        GLES20.glEnableVertexAttribArray(1);
        GLES20.glDisableVertexAttribArray(2);
        GLES20.glDisableVertexAttribArray(3);
    }

    /** model: column-major unit-shape-to-world matrix including scale sx, sy, sz. */
    public void draw(int shape, float[] model, float sx, float sy, float sz) {
        GLES20.glUniformMatrix4fv(uModel, 1, false, model, 0);
        GLES20.glUniform3f(uInv2, 1f / (sx * sx), 1f / (sy * sy), 1f / (sz * sz));
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, vbo[shape]);
        GLES20.glVertexAttribPointer(0, 3, GLES20.GL_FLOAT, false, 24, 0);
        GLES20.glVertexAttribPointer(1, 3, GLES20.GL_FLOAT, false, 24, 12);
        GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, verts[shape]);
    }

    public void end() {
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0);
        GLES20.glDisableVertexAttribArray(1);
    }
}
