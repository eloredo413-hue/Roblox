import com.brickplay.io.PlaceLoader;
import com.brickplay.render.ShadowVolumes;
import com.brickplay.render.Textures;
import com.brickplay.render.WorldMesh;
import com.brickplay.world.Materials;
import com.brickplay.world.World;
import com.brickplay.world.WorldBuilder;

import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import javax.imageio.ImageIO;

/**
 * Desktop preview: renders a place with a small software rasteriser using the same baked vertex data,
 * textures and lighting formula as the game's GLSL shader. Handy for checking maps without a phone.
 *
 * Usage: java Preview <place> <out.png> [yawDeg pitchDeg dist] [targetX targetY targetZ]
 */
public final class Preview {
    static int W = Integer.getInteger("w", 960), H = Integer.getInteger("h", 540);
    static float[] color = new float[W * H * 3];
    static float[] depth = new float[W * H];
    static float[] vp = new float[16];
    static float ex, ey, ez;
    static float[] sun;
    static float fogStart, fogEnd;
    static float[] fogColor;
    static float day = 1f;
    static int[][] tex = new int[Materials.TEX_COUNT][];
    static int[] texSize = new int[Materials.TEX_COUNT];

    public static void main(String[] a) throws Exception {
        World w = WorldBuilder.build(PlaceLoader.parse(Files.readAllBytes(Paths.get(a[0]))), true);
        WorldMesh mesh = WorldMesh.build(w.parts);
        for (int i = 0; i < Materials.TEX_COUNT; i++) { tex[i] = Textures.pixels(i); texSize[i] = (int) Math.round(Math.sqrt(tex[i].length)); }
        float yaw = a.length > 2 ? (float) Math.toRadians(Float.parseFloat(a[2])) : 0.6f;
        float pitch = a.length > 3 ? (float) Math.toRadians(Float.parseFloat(a[3])) : 0.35f;
        float dist = a.length > 4 ? Float.parseFloat(a[4]) : 18f;
        float tx = w.spawnX, ty = w.spawnY + 4.5f, tz = w.spawnZ;
        if (a.length > 7) { tx = Float.parseFloat(a[5]); ty = Float.parseFloat(a[6]); tz = Float.parseFloat(a[7]); }
        float cp = (float) Math.cos(pitch);
        ex = tx + (float) Math.sin(yaw) * cp * dist; ey = ty + (float) Math.sin(pitch) * dist; ez = tz + (float) Math.cos(yaw) * cp * dist;
        float[] proj = perspective(70f, (float) W / H, 0.5f, 3000f);
        proj[10] = -1f + 1e-6f; proj[14] = -1f;
        float[] view = lookAt(ex, ey, ez, tx, ty, tz);
        vp = mul(proj, view);
        float[] s = { -0.45f, 0.8f, 0.4f };
        float l = (float) Math.sqrt(s[0] * s[0] + s[1] * s[1] + s[2] * s[2]);
        sun = new float[] { s[0] / l, s[1] / l, s[2] / l };
        float d = w.daylight;
        float[] top = { 0.25f * d + 0.02f, 0.52f * d + 0.03f, 0.92f * d + 0.08f };
        float[] hor = { 0.72f * d + 0.05f, 0.84f * d + 0.06f, 0.96f * d + 0.12f };
        fogColor = w.fogColor != null ? w.fogColor : hor;
        fogStart = w.fogStart; fogEnd = w.fogEnd;
        day = 0.55f + 0.45f * w.daylight;
        // sky: vertical gradient by view ray elevation
        float[] inv = invertViewDirs(view, proj);
        for (int y = 0; y < H; y++)
            for (int x = 0; x < W; x++) {
                float ndx = (x + 0.5f) / W * 2 - 1, ndy = 1 - (y + 0.5f) / H * 2;
                float dy = inv[1] * ndx + inv[4] * ndy + inv[7];
                float dl = (float) Math.sqrt(sq(inv[0] * ndx + inv[3] * ndy + inv[6]) + dy * dy + sq(inv[2] * ndx + inv[5] * ndy + inv[8]));
                float t = Math.max(0, Math.min(1, dy / dl * 1.6f));
                int o = (y * W + x) * 3;
                for (int c = 0; c < 3; c++) color[o + c] = hor[c] + (top[c] - hor[c]) * t;
                depth[y * W + x] = Float.MAX_VALUE;
            }
        for (WorldMesh.Batch b : mesh.opaque) drawBatch(b, 1, null, false);
        if (System.getProperty("nochar") == null) drawCharacter(w.spawnX, w.spawnY, w.spawnZ);
        if (!"noshadow".equals(System.getProperty("shadows"))) {
            ShadowVolumes sv = ShadowVolumes.build(w.parts, sun);
            int[] stencil = new int[W * H];
            float[] fl = new float[4096];
            for (ShadowVolumes.Batch b : sv.batches) volume(b, stencil);
            for (float[] box : charBoxes) volumeBox(box, stencil);
            for (int i = 0; i < W * H; i++) if (stencil[i] != 0) {
                float k = 0.38f * w.daylight;
                color[i * 3] *= 1 - k; color[i * 3 + 1] *= 1 - k; color[i * 3 + 2] = color[i * 3 + 2] * (1 - k) + 0.02f * k;
            }
        }
        for (WorldMesh.Batch b : mesh.transparent) drawBatch(b, 1, null, true);
        BufferedImage img = new BufferedImage(W, H, BufferedImage.TYPE_INT_RGB);
        for (int i = 0; i < W * H; i++) {
            int r = clamp(color[i * 3]), g = clamp(color[i * 3 + 1]), bl = clamp(color[i * 3 + 2]);
            img.setRGB(i % W, i / W, (r << 16) | (g << 8) | bl);
        }
        ImageIO.write(img, "png", new File(a[1]));
        String dOut = System.getProperty("depthOut");
        if (dOut != null) { // raw little-endian floats, NDC depth per pixel (MAX_VALUE = sky)
            java.nio.ByteBuffer bb = java.nio.ByteBuffer.allocate(W * H * 4).order(java.nio.ByteOrder.LITTLE_ENDIAN);
            for (int i = 0; i < W * H; i++) bb.putFloat(depth[i]);
            Files.write(Paths.get(dOut), bb.array());
        }
        System.out.println("parts=" + w.parts.size() + " verts=" + mesh.totalVerts + " batches=" + (mesh.opaque.size() + mesh.transparent.size()));
    }

    static float sq(float v) { return v * v; }
    static int clamp(float v) { return Math.max(0, Math.min(255, Math.round(v * 255))); }

    // ---------------------------------------------------------------- rasteriser

    static final class V { float x, y, z, w, wx, wy, wz, r, g, b, a, u, v, fog; }

    static void drawBatch(WorldMesh.Batch bt, float unused, float[] model, boolean blend) {
        ByteBuffer bb = bt.data.duplicate().order(bt.data.order());
        bb.position(0);
        V[] tri = new V[3];
        for (int i = 0; i < bt.verts; i++) {
            float px = bb.getFloat(), py = bb.getFloat(), pz = bb.getFloat();
            float nx = bb.get() / 127f, ny = bb.get() / 127f, nz = bb.get() / 127f; bb.get();
            float cr = (bb.get() & 255) / 255f, cg = (bb.get() & 255) / 255f, cb = (bb.get() & 255) / 255f, ca = (bb.get() & 255) / 255f;
            float u = bb.getFloat(), v = bb.getFloat();
            tri[i % 3] = vertex(px, py, pz, nx, ny, nz, cr, cg, cb, ca, u, v, bt.unlit);
            if (i % 3 == 2) raster(tri, bt.tex, blend);
        }
    }

    static V vertex(float px, float py, float pz, float nx, float ny, float nz, float cr, float cg, float cb, float ca,
                    float u, float v, boolean unlit) {
        float nl = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
        nx /= nl; ny /= nl; nz /= nl;
        float diff = Math.max(nx * sun[0] + ny * sun[1] + nz * sun[2], 0);
        float sky = 0.5f + 0.5f * ny;
        float amb = 0.45f + 0.125f;
        float light = (amb * (0.55f + 0.45f * sky) + 0.62f * diff) * day;
        if (unlit) light = 1f;
        V o = new V();
        o.r = cr * light; o.g = cg * light; o.b = cb * light; o.a = ca;
        o.u = u; o.v = v;
        o.wx = px; o.wy = py; o.wz = pz;
        o.x = vp[0] * px + vp[4] * py + vp[8] * pz + vp[12];
        o.y = vp[1] * px + vp[5] * py + vp[9] * pz + vp[13];
        o.z = vp[2] * px + vp[6] * py + vp[10] * pz + vp[14];
        o.w = vp[3] * px + vp[7] * py + vp[11] * pz + vp[15];
        float d = (float) Math.sqrt(sq(px - ex) + sq(py - ey) + sq(pz - ez));
        o.fog = Math.max(0, Math.min(1, (d - fogStart) / (fogEnd - fogStart))) * (unlit ? 0.5f : 1f);
        return o;
    }

    static void raster(V[] t, int texId, boolean blend) {
        // near-plane clip (w > 0.5)
        List<V> poly = new ArrayList<V>();
        for (int i = 0; i < 3; i++) {
            V a = t[i], b = t[(i + 1) % 3];
            boolean ina = a.w > 0.5f, inb = b.w > 0.5f;
            if (ina) poly.add(a);
            if (ina != inb) poly.add(lerp(a, b, (0.5f - a.w) / (b.w - a.w)));
        }
        if (poly.size() < 3) return;
        for (int i = 1; i + 1 < poly.size(); i++) tri(poly.get(0), poly.get(i), poly.get(i + 1), texId, blend);
    }

    static V lerp(V a, V b, float f) {
        V o = new V();
        o.x = a.x + (b.x - a.x) * f; o.y = a.y + (b.y - a.y) * f; o.z = a.z + (b.z - a.z) * f; o.w = a.w + (b.w - a.w) * f;
        o.r = a.r + (b.r - a.r) * f; o.g = a.g + (b.g - a.g) * f; o.b = a.b + (b.b - a.b) * f; o.a = a.a + (b.a - a.a) * f;
        o.u = a.u + (b.u - a.u) * f; o.v = a.v + (b.v - a.v) * f; o.fog = a.fog + (b.fog - a.fog) * f;
        return o;
    }

    static void tri(V a, V b, V c, int texId, boolean blend) {
        float ax = (a.x / a.w * 0.5f + 0.5f) * W, ay = (0.5f - a.y / a.w * 0.5f) * H;
        float bx = (b.x / b.w * 0.5f + 0.5f) * W, by = (0.5f - b.y / b.w * 0.5f) * H;
        float cx = (c.x / c.w * 0.5f + 0.5f) * W, cy = (0.5f - c.y / c.w * 0.5f) * H;
        float area = (bx - ax) * (cy - ay) - (by - ay) * (cx - ax);
        if (area >= 0) return; // back-face (screen y is flipped, so CCW front faces have negative area)
        int x0 = Math.max(0, (int) Math.floor(Math.min(ax, Math.min(bx, cx))));
        int x1 = Math.min(W - 1, (int) Math.ceil(Math.max(ax, Math.max(bx, cx))));
        int y0 = Math.max(0, (int) Math.floor(Math.min(ay, Math.min(by, cy))));
        int y1 = Math.min(H - 1, (int) Math.ceil(Math.max(ay, Math.max(by, cy))));
        float iwa = 1 / a.w, iwb = 1 / b.w, iwc = 1 / c.w;
        int[] tp = texId >= 0 ? tex[texId] : faceTex;
        int ts = texId >= 0 ? texSize[texId] : 128;
        for (int y = y0; y <= y1; y++)
            for (int x = x0; x <= x1; x++) {
                float px = x + 0.5f, py = y + 0.5f;
                float w0 = ((bx - px) * (cy - py) - (by - py) * (cx - px)) / area;
                float w1 = ((cx - px) * (ay - py) - (cy - py) * (ax - px)) / area;
                float w2 = 1 - w0 - w1;
                if (w0 < 0 || w1 < 0 || w2 < 0) continue;
                float z = w0 * a.z * iwa + w1 * b.z * iwb + w2 * c.z * iwc;
                int idx = y * W + x;
                if (z >= depth[idx]) continue;
                float iw = w0 * iwa + w1 * iwb + w2 * iwc;
                float k0 = w0 * iwa / iw, k1 = w1 * iwb / iw, k2 = w2 * iwc / iw;
                float u = k0 * a.u + k1 * b.u + k2 * c.u, v = k0 * a.v + k1 * b.v + k2 * c.v;
                int tx = Math.floorMod((int) Math.floor(u * ts), ts), ty = Math.floorMod((int) Math.floor(v * ts), ts);
                if (texId < 0) { tx = Math.min(ts - 1, Math.max(0, (int) (u * ts))); ty = Math.min(ts - 1, Math.max(0, (int) (v * ts))); }
                int p = tp[ty * ts + tx];
                float tr = ((p >> 16) & 255) / 255f * 1.25f, tg = ((p >> 8) & 255) / 255f * 1.25f, tb = (p & 255) / 255f * 1.25f;
                float fog = k0 * a.fog + k1 * b.fog + k2 * c.fog;
                float r = tr * (k0 * a.r + k1 * b.r + k2 * c.r), g = tg * (k0 * a.g + k1 * b.g + k2 * c.g), bl = tb * (k0 * a.b + k1 * b.b + k2 * c.b);
                r += (fogColor[0] - r) * fog; g += (fogColor[1] - g) * fog; bl += (fogColor[2] - bl) * fog;
                float al = k0 * a.a + k1 * b.a + k2 * c.a;
                int o = idx * 3;
                if (blend) {
                    color[o] += (r - color[o]) * al; color[o + 1] += (g - color[o + 1]) * al; color[o + 2] += (bl - color[o + 2]) * al;
                } else {
                    color[o] = r; color[o + 1] = g; color[o + 2] = bl; depth[idx] = z;
                }
            }
    }

    // ---------------------------------------------------------------- stencil (z-fail) emulation

    static java.util.List<float[]> charBoxes = new java.util.ArrayList<float[]>();

    static void volume(ShadowVolumes.Batch b, int[] stencil) throws Exception {
        java.lang.reflect.Field f = ShadowVolumes.Batch.class.getDeclaredField("data"); f.setAccessible(true);
        java.lang.reflect.Field fv = ShadowVolumes.Batch.class.getDeclaredField("verts"); fv.setAccessible(true);
        java.nio.FloatBuffer d = (java.nio.FloatBuffer) f.get(b);
        int n = fv.getInt(b);
        float[] t = new float[12];
        for (int i = 0; i < n / 3; i++) { for (int k = 0; k < 12; k++) t[k] = d.get(i * 12 + k); volTri(t, stencil); }
    }

    /** Extrudes a box the way DynamicShadows' vertex shader does: corners of sun-facing faces go to infinity. */
    static void volumeBox(float[] m, int[] stencil) throws Exception {
        java.lang.reflect.Method tm = ShadowVolumes.class.getDeclaredMethod("topo", int.class);
        tm.setAccessible(true);
        Object topo = tm.invoke(null, 0);
        Class<?> tc = Class.forName("com.brickplay.render.ShadowVolumes$Topo");
        java.lang.reflect.Method fm = com.brickplay.render.DynamicShadows.class.getMethod("fins", tc);
        float[] f = (float[]) fm.invoke(null, topo);
        // normal matrix: cofactors of the upper 3x3 (inverse transpose up to a positive scale)
        float a = m[0], b = m[4], c = m[8], d = m[1], e = m[5], g = m[9], h = m[2], i = m[6], j = m[10];
        float[] nm = { e * j - g * i, -(d * j - g * h), d * i - e * h, -(b * j - c * i), a * j - c * h, -(a * i - b * h),
                b * g - c * e, -(a * g - c * d), a * e - b * d };
        float[] t = new float[12];
        for (int v = 0; v < f.length / 6; v++) {
            float x = f[v * 6], y = f[v * 6 + 1], z = f[v * 6 + 2], nx = f[v * 6 + 3], ny = f[v * 6 + 4], nz = f[v * 6 + 5];
            float wx = m[0] * x + m[4] * y + m[8] * z + m[12], wy = m[1] * x + m[5] * y + m[9] * z + m[13], wz = m[2] * x + m[6] * y + m[10] * z + m[14];
            float qx = nm[0] * nx + nm[3] * ny + nm[6] * nz, qy = nm[1] * nx + nm[4] * ny + nm[7] * nz, qz = nm[2] * nx + nm[5] * ny + nm[8] * nz;
            boolean lit = qx * sun[0] + qy * sun[1] + qz * sun[2] >= 0;
            int k = (v % 3) * 4;
            if (lit) { t[k] = -sun[0]; t[k + 1] = -sun[1]; t[k + 2] = -sun[2]; t[k + 3] = 0; }
            else { t[k] = wx - sun[0] * 0.03f; t[k + 1] = wy - sun[1] * 0.03f; t[k + 2] = wz - sun[2] * 0.03f; t[k + 3] = 1; }
            if (v % 3 == 2) volTri(t, stencil);
        }
    }

    /** Clip-space triangle, clipped against the near plane (z >= -w), z-fail counted into the stencil. */
    static void volTri(float[] t, int[] stencil) {
        float[][] c = new float[3][];
        for (int k = 0; k < 3; k++) {
            float x = t[k * 4], y = t[k * 4 + 1], z = t[k * 4 + 2], w0 = t[k * 4 + 3];
            c[k] = new float[] { vp[0] * x + vp[4] * y + vp[8] * z + vp[12] * w0, vp[1] * x + vp[5] * y + vp[9] * z + vp[13] * w0,
                    vp[2] * x + vp[6] * y + vp[10] * z + vp[14] * w0, vp[3] * x + vp[7] * y + vp[11] * z + vp[15] * w0 };
        }
        List<float[]> poly = new ArrayList<float[]>();
        for (int i = 0; i < 3; i++) {
            float[] a = c[i], b = c[(i + 1) % 3];
            float da = a[2] + a[3], db = b[2] + b[3];
            if (da >= 0) poly.add(a);
            if ((da >= 0) != (db >= 0)) {
                float f = da / (da - db);
                poly.add(new float[] { a[0] + (b[0] - a[0]) * f, a[1] + (b[1] - a[1]) * f, a[2] + (b[2] - a[2]) * f, a[3] + (b[3] - a[3]) * f });
            }
        }
        for (int i = 1; i + 1 < poly.size(); i++) volRaster(poly.get(0), poly.get(i), poly.get(i + 1), stencil);
    }

    static void volRaster(float[] a, float[] b, float[] c, int[] stencil) {
        if (a[3] <= 1e-6f || b[3] <= 1e-6f || c[3] <= 1e-6f) return;
        float ax = (a[0] / a[3] * 0.5f + 0.5f) * W, ay = (0.5f - a[1] / a[3] * 0.5f) * H, az = a[2] / a[3];
        float bx = (b[0] / b[3] * 0.5f + 0.5f) * W, by = (0.5f - b[1] / b[3] * 0.5f) * H, bz = b[2] / b[3];
        float cx = (c[0] / c[3] * 0.5f + 0.5f) * W, cy = (0.5f - c[1] / c[3] * 0.5f) * H, cz = c[2] / c[3];
        float area = (bx - ax) * (cy - ay) - (by - ay) * (cx - ax);
        if (area == 0) return;
        boolean front = area < 0;
        int x0 = Math.max(0, (int) Math.floor(Math.min(ax, Math.min(bx, cx)))), x1 = Math.min(W - 1, (int) Math.ceil(Math.max(ax, Math.max(bx, cx))));
        int y0 = Math.max(0, (int) Math.floor(Math.min(ay, Math.min(by, cy)))), y1 = Math.min(H - 1, (int) Math.ceil(Math.max(ay, Math.max(by, cy))));
        for (int y = y0; y <= y1; y++) for (int x = x0; x <= x1; x++) {
            float px = x + 0.5f, py = y + 0.5f;
            float w0 = ((bx - px) * (cy - py) - (by - py) * (cx - px)) / area;
            float w1 = ((cx - px) * (ay - py) - (cy - py) * (ax - px)) / area;
            float w2 = 1 - w0 - w1;
            if (w0 < 0 || w1 < 0 || w2 < 0) continue;
            float z = w0 * az + w1 * bz + w2 * cz;
            if (z >= depth[y * W + x]) stencil[y * W + x] += front ? -1 : 1; // depth test failed
        }
    }

    // ---------------------------------------------------------------- character (same layout as GameRenderer)

    static int[] faceTex = Textures.pixels(-1);
    static final float[][] LIMBS = {
            { 2.0f, 2.0f, 1.0f, 0f, 3.0f, 0f }, { 1.0f, 2.0f, 1.0f, -1.5f, 3.0f, 0f }, { 1.0f, 2.0f, 1.0f, 1.5f, 3.0f, 0f },
            { 1.0f, 2.0f, 1.0f, -0.5f, 1.0f, 0f }, { 1.0f, 2.0f, 1.0f, 0.5f, 1.0f, 0f }, { 1.25f, 1.25f, 1.25f, 0f, 4.63f, 0f } };
    static final float[][] COLORS = {
            { 13 / 255f, 105 / 255f, 172 / 255f }, { 245 / 255f, 205 / 255f, 48 / 255f }, { 245 / 255f, 205 / 255f, 48 / 255f },
            { 164 / 255f, 189 / 255f, 71 / 255f }, { 164 / 255f, 189 / 255f, 71 / 255f }, { 245 / 255f, 205 / 255f, 48 / 255f } };

    static void drawCharacter(float fx, float fy, float fz) {
        float[][] F = {
                { 1, 0, 0, 0.5f, -0.5f, 0.5f, 0.5f, -0.5f, -0.5f, 0.5f, 0.5f, -0.5f, 0.5f, 0.5f, 0.5f },
                { -1, 0, 0, -0.5f, -0.5f, -0.5f, -0.5f, -0.5f, 0.5f, -0.5f, 0.5f, 0.5f, -0.5f, 0.5f, -0.5f },
                { 0, 1, 0, -0.5f, 0.5f, 0.5f, 0.5f, 0.5f, 0.5f, 0.5f, 0.5f, -0.5f, -0.5f, 0.5f, -0.5f },
                { 0, -1, 0, -0.5f, -0.5f, -0.5f, 0.5f, -0.5f, -0.5f, 0.5f, -0.5f, 0.5f, -0.5f, -0.5f, 0.5f },
                { 0, 0, 1, -0.5f, -0.5f, 0.5f, 0.5f, -0.5f, 0.5f, 0.5f, 0.5f, 0.5f, -0.5f, 0.5f, 0.5f },
                { 0, 0, -1, 0.5f, -0.5f, -0.5f, -0.5f, -0.5f, -0.5f, -0.5f, 0.5f, -0.5f, 0.5f, 0.5f, -0.5f } };
        float[][] uv = { { 0, 1 }, { 1, 1 }, { 1, 0 }, { 0, 0 } };
        int[] ord = { 0, 1, 2, 0, 2, 3 };
        // face the camera a little so the face is visible in previews
        float yaw = (float) Math.atan2(ex - fx, ez - fz) + (float) Math.PI;
        float cy = (float) Math.cos(yaw), sy = (float) Math.sin(yaw);
        for (int li = 0; li < 6; li++) {
            float[] L = LIMBS[li];
            boolean head = li == 5;
            // column-major model matrix: rotY(yaw) * translate(centre) * scale(size)
            float[] m = new float[16];
            float lx0 = L[3], ly0 = L[4], lz0 = L[5];
            m[0] = cy * L[0]; m[2] = -sy * L[0];
            m[5] = L[1];
            m[8] = sy * L[2]; m[10] = cy * L[2];
            m[12] = fx + cy * lx0 + sy * lz0; m[13] = fy + ly0; m[14] = fz - sy * lx0 + cy * lz0; m[15] = 1;
            charBoxes.add(m);
            for (int f = 0; f < 6; f++) {
                V[] t = new V[3];
                for (int k = 0; k < 6; k++) {
                    int c = ord[k];
                    float lx = F[f][3 + c * 3] * L[0] + L[3], ly = F[f][4 + c * 3] * L[1] + L[4], lz = F[f][5 + c * 3] * L[2] + L[5];
                    // rotate about Y by yaw (same convention as Matrix.rotateM)
                    float wx = cy * lx + sy * lz, wz = -sy * lx + cy * lz;
                    float nx = cy * F[f][0] + sy * F[f][2], nz = -sy * F[f][0] + cy * F[f][2];
                    float u = head ? (f == 5 ? uv[c][0] : 0.004f) : uv[c][0], v = head ? (f == 5 ? uv[c][1] : 0.004f) : uv[c][1];
                    float[] col = COLORS[li];
                    t[k % 3] = vertex(fx + wx, fy + ly, fz + wz, nx, F[f][1], nz, col[0], col[1], col[2], 1, u, v, false);
                    if (k % 3 == 2) raster(t, head ? -1 : Materials.TEX_SMOOTH, false);
                }
            }
        }
    }

    // ---------------------------------------------------------------- matrices (column-major, like android.opengl.Matrix)

    static float[] perspective(float fovy, float aspect, float n, float f) {
        float t = (float) (1.0 / Math.tan(Math.toRadians(fovy) / 2));
        float[] m = new float[16];
        m[0] = t / aspect; m[5] = t; m[10] = (f + n) / (n - f); m[11] = -1; m[14] = 2 * f * n / (n - f);
        return m;
    }

    static float[] lookAt(float ex, float ey, float ez, float cx, float cy, float cz) {
        float fx = cx - ex, fy = cy - ey, fz = cz - ez;
        float fl = (float) Math.sqrt(fx * fx + fy * fy + fz * fz); fx /= fl; fy /= fl; fz /= fl;
        float sx = fy * 0 - fz * 1, sy = fz * 0 - fx * 0, sz = fx * 1 - fy * 0;
        float sl = (float) Math.sqrt(sx * sx + sy * sy + sz * sz); sx /= sl; sy /= sl; sz /= sl;
        float ux = sy * fz - sz * fy, uy = sz * fx - sx * fz, uz = sx * fy - sy * fx;
        float[] m = { sx, ux, -fx, 0, sy, uy, -fy, 0, sz, uz, -fz, 0, 0, 0, 0, 1 };
        m[12] = -(sx * ex + sy * ey + sz * ez); m[13] = -(ux * ex + uy * ey + uz * ez); m[14] = fx * ex + fy * ey + fz * ez;
        return m;
    }

    static float[] mul(float[] a, float[] b) {
        float[] r = new float[16];
        for (int c = 0; c < 4; c++) for (int rr = 0; rr < 4; rr++) {
            float s = 0;
            for (int k = 0; k < 4; k++) s += a[k * 4 + rr] * b[c * 4 + k];
            r[c * 4 + rr] = s;
        }
        return r;
    }

    /** World-space ray direction basis for NDC x/y: dir = col0*ndx + col1*ndy + col2. */
    static float[] invertViewDirs(float[] view, float[] proj) {
        float tx = 1 / proj[0], ty = 1 / proj[5];
        // camera axes are the rows of the view rotation
        float[] r = new float[9];
        for (int i = 0; i < 3; i++) {
            r[i] = view[i * 4] * tx;          // right * tan
            r[3 + i] = view[i * 4 + 1] * ty;  // up * tan
            r[6 + i] = -view[i * 4 + 2];      // forward
        }
        return r;
    }
}
