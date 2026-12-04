package com.brickplay.render;

import android.graphics.Bitmap;
import android.opengl.GLES20;
import android.opengl.GLUtils;

import com.brickplay.world.Materials;

import java.util.Random;

/**
 * Procedurally drawn surface textures. All are greyscale around 204 (= 1.0 after the shader's 1.25 gain)
 * so the part colour multiplies them. Nothing here is copied from any other game.
 */
public final class Textures {
    public final int[] ids = new int[Materials.TEX_COUNT];
    public int face;

    public void create() {
        GLES20.glGenTextures(ids.length, ids, 0);
        upload(ids[Materials.TEX_SMOOTH], smooth(), 32, true);
        upload(ids[Materials.TEX_STUDS], studs(false), 64, true);
        upload(ids[Materials.TEX_INLET], studs(true), 64, true);
        upload(ids[Materials.TEX_WOOD], wood(), 128, true);
        upload(ids[Materials.TEX_BRICK], brick(), 128, true);
        upload(ids[Materials.TEX_ROCK], rock(), 128, true);
        upload(ids[Materials.TEX_GRASS], grass(), 128, true);
        upload(ids[Materials.TEX_METAL], metal(), 64, true);
        upload(ids[Materials.TEX_TRUSS], truss(), 64, true);
        upload(ids[Materials.TEX_PLANKS], planks(), 128, true);
        upload(ids[Materials.TEX_WELD], weld(), 64, true);
        upload(ids[Materials.TEX_GLUE], glue(), 64, true);
        int[] f = new int[1];
        GLES20.glGenTextures(1, f, 0);
        face = f[0];
        upload(face, face(), 128, false);
    }

    /** Raw pixels (ARGB) and size for a texture id, or for the face when tex == -1. Used by tools/tests too. */
    public static int[] pixels(int tex) {
        switch (tex) {
            case -1: return face();
            case Materials.TEX_STUDS: return studs(false);
            case Materials.TEX_INLET: return studs(true);
            case Materials.TEX_WOOD: return wood();
            case Materials.TEX_BRICK: return brick();
            case Materials.TEX_ROCK: return rock();
            case Materials.TEX_GRASS: return grass();
            case Materials.TEX_METAL: return metal();
            case Materials.TEX_TRUSS: return truss();
            case Materials.TEX_PLANKS: return planks();
            case Materials.TEX_WELD: return weld();
            case Materials.TEX_GLUE: return glue();
            default: return smooth();
        }
    }

    private static void upload(int id, int[] px, int size, boolean repeat) {
        Bitmap bmp = Bitmap.createBitmap(px, size, size, Bitmap.Config.ARGB_8888);
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, id);
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bmp, 0);
        bmp.recycle();
        GLES20.glGenerateMipmap(GLES20.GL_TEXTURE_2D);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR_MIPMAP_NEAREST);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
        int wrap = repeat ? GLES20.GL_REPEAT : GLES20.GL_CLAMP_TO_EDGE;
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, wrap);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, wrap);
    }

    private static int grey(float v) {
        int g = Math.max(0, Math.min(255, Math.round(v * 204f)));
        return 0xFF000000 | (g << 16) | (g << 8) | g;
    }

    /** Smooth plastic: perfectly even, the shine comes from the shader. */
    private static int[] smooth() {
        int n = 32;
        int[] p = new int[n * n];
        for (int i = 0; i < p.length; i++) p[i] = grey(1f);
        return p;
    }

    /**
     * One stud per tile, in the plain classic style: a raised square with softly rounded corners, a thin bright
     * edge towards the light (upper left), a darker edge and a short cast shadow to the lower right.
     * The inlet is the same square pressed in, darker inside. Drawn 4x supersampled for clean edges.
     */
    private static int[] studs(boolean inlet) {
        int n = 64, ss = 4;
        int[] p = new int[n * n];
        float c = n / 2f, half = n * 0.31f, corner = n * 0.075f, bevel = n * 0.055f;
        float lx = -0.7071f, ly = -0.7071f;
        for (int y = 0; y < n; y++)
            for (int x = 0; x < n; x++) {
                float sum = 0;
                for (int sy = 0; sy < ss; sy++)
                    for (int sx = 0; sx < ss; sx++) {
                        float fx = x + (sx + 0.5f) / ss - c, fy = y + (sy + 0.5f) / ss - c;
                        float v = 1f;
                        float d = roundRect(fx, fy, half, corner);
                        float gx = roundRect(fx + 0.5f, fy, half, corner) - roundRect(fx - 0.5f, fy, half, corner);
                        float gy = roundRect(fx, fy + 0.5f, half, corner) - roundRect(fx, fy - 0.5f, half, corner);
                        float gl = (float) Math.sqrt(gx * gx + gy * gy) + 1e-4f;
                        float facing = (gx * lx + gy * ly) / gl;
                        if (!inlet) {
                            if (d < -bevel) v = 1.03f;
                            else if (d < 0) v = 1.0f + 0.30f * facing;
                            else {
                                float sd = roundRect(fx - 2.6f, fy - 2.6f, half, corner);
                                if (sd < 0) v -= 0.20f * Math.min(1f, -sd / 2.5f + 0.4f);
                            }
                        } else {
                            if (d < -bevel) {
                                v = 0.80f;
                                float sd = roundRect(fx - 2.2f, fy - 2.2f, half, corner);
                                if (sd > -bevel) v -= 0.10f; // shadow of the upper-left rim inside the hollow
                            } else if (d < 0) v = 0.94f - 0.26f * facing;
                        }
                        sum += v;
                    }
                p[y * n + x] = grey(sum / (ss * ss));
            }
        return p;
    }

    /** Weld surface: an X groove corner to corner, bright on one side, dark on the other. */
    private static int[] weld() {
        int n = 64, ss = 4;
        int[] p = new int[n * n];
        for (int y = 0; y < n; y++)
            for (int x = 0; x < n; x++) {
                float sum = 0;
                for (int sy = 0; sy < ss; sy++)
                    for (int sx = 0; sx < ss; sx++) {
                        float fx = x + (sx + 0.5f) / ss, fy = y + (sy + 0.5f) / ss;
                        float v = 1f;
                        for (int k = 0; k < 2; k++) {
                            // signed distance to the diagonals (wrapping so the lines meet across tiles)
                            float t = k == 0 ? fx - fy : fx + fy - n;
                            t = t - n * Math.round(t / n);
                            float dd = t / 1.4142f;
                            if (Math.abs(dd) < 1.0f) v = 0.74f;
                            else if (dd >= 1.0f && dd < 2.2f) v = Math.min(v, k == 0 ? 1.22f : 0.86f);
                            else if (dd <= -1.0f && dd > -2.2f) v = Math.min(v, k == 0 ? 0.86f : 1.22f);
                        }
                        sum += v;
                    }
                p[y * n + x] = grey(sum / (ss * ss));
            }
        return p;
    }

    /** Glue surface: a wobbly blob outline pressed into the face. */
    private static int[] glue() {
        int n = 64, ss = 4;
        int[] p = new int[n * n];
        float c = n / 2f;
        for (int y = 0; y < n; y++)
            for (int x = 0; x < n; x++) {
                float sum = 0;
                for (int sy = 0; sy < ss; sy++)
                    for (int sx = 0; sx < ss; sx++) {
                        float fx = x + (sx + 0.5f) / ss - c, fy = y + (sy + 0.5f) / ss - c;
                        float a = (float) Math.atan2(fy, fx), r = (float) Math.sqrt(fx * fx + fy * fy);
                        float edge = n * 0.36f + 2.6f * (float) Math.sin(a * 7) + 1.6f * (float) Math.sin(a * 3 + 1.3f);
                        float d = r - edge;
                        float v = 1f;
                        if (Math.abs(d) < 1.2f) v = 0.76f;
                        else if (d < 0 && d > -2.6f) v = 1.0f + 0.2f * (float) (-(fx + fy) / (r + 1e-3f) * 0.7071f); // lit rim
                        sum += v;
                    }
                p[y * n + x] = grey(sum / (ss * ss));
            }
        return p;
    }

    /** Signed distance to a rounded square centred on the origin. */
    private static float roundRect(float x, float y, float half, float r) {
        float qx = Math.abs(x) - (half - r), qy = Math.abs(y) - (half - r);
        float ox = Math.max(qx, 0), oy = Math.max(qy, 0);
        return (float) Math.sqrt(ox * ox + oy * oy) + Math.min(Math.max(qx, qy), 0) - r;
    }

    private static float noise(float x, float y, int seed, int period) {
        int x0 = (int) Math.floor(x), y0 = (int) Math.floor(y);
        float fx = x - x0, fy = y - y0;
        fx = fx * fx * (3 - 2 * fx); fy = fy * fy * (3 - 2 * fy);
        float a = hash(x0, y0, seed, period), b = hash(x0 + 1, y0, seed, period);
        float c = hash(x0, y0 + 1, seed, period), d = hash(x0 + 1, y0 + 1, seed, period);
        return (a + (b - a) * fx) + ((c + (d - c) * fx) - (a + (b - a) * fx)) * fy;
    }

    private static float hash(int x, int y, int seed, int period) {
        x = ((x % period) + period) % period; y = ((y % period) + period) % period;
        int h = x * 374761393 + y * 668265263 + seed * 982451653;
        h = (h ^ (h >>> 13)) * 1274126177;
        h ^= h >>> 16;
        return (h & 0xFFFF) / 65535f;
    }

    private static float fbm(float x, float y, int seed, int period) {
        float v = 0, a = 0.5f;
        for (int o = 0; o < 4; o++) {
            v += a * noise(x, y, seed + o, period);
            x *= 2; y *= 2; period *= 2; a *= 0.5f;
        }
        return v;
    }

    private static int[] wood() {
        int n = 128;
        int[] p = new int[n * n];
        for (int y = 0; y < n; y++)
            for (int x = 0; x < n; x++) {
                float w = fbm(x / 32f, y / 8f, 3, 4);
                float grain = (float) Math.sin((x / (float) n) * 2 * Math.PI * 6 + w * 6);
                p[y * n + x] = grey(0.88f + 0.12f * grain + 0.06f * (w - 0.5f));
            }
        return p;
    }

    private static int[] planks() {
        int n = 128;
        int[] p = new int[n * n];
        for (int y = 0; y < n; y++)
            for (int x = 0; x < n; x++) {
                int row = y / 32;
                int xo = (x + row * 45) % n;
                float w = fbm(xo / 16f, y / 4f, 5, 8);
                float v = 0.92f + 0.12f * (w - 0.5f) + (row % 2 == 0 ? 0.03f : -0.03f);
                if (y % 32 == 0) v = 0.6f;
                if (xo % 64 == 0) v = 0.7f;
                p[y * n + x] = grey(v);
            }
        return p;
    }

    private static int[] brick() {
        int n = 128;
        int[] p = new int[n * n];
        Random r = new Random(11);
        float[] shade = new float[64];
        for (int i = 0; i < shade.length; i++) shade[i] = 0.9f + r.nextFloat() * 0.15f;
        for (int y = 0; y < n; y++)
            for (int x = 0; x < n; x++) {
                int row = y / 16;
                int xo = x + (row % 2) * 16;
                int col = (xo / 32) % 4;
                boolean mortar = y % 16 < 2 || xo % 32 < 2;
                float v = mortar ? 1.12f : shade[(row * 4 + col) % 64] + 0.05f * (fbm(x / 8f, y / 8f, 2, 16) - 0.5f);
                p[y * n + x] = grey(v);
            }
        return p;
    }

    private static int[] rock() {
        int n = 128;
        int[] p = new int[n * n];
        for (int y = 0; y < n; y++)
            for (int x = 0; x < n; x++)
                p[y * n + x] = grey(0.82f + 0.32f * fbm(x / 16f, y / 16f, 9, 8));
        return p;
    }

    private static int[] grass() {
        int n = 128;
        int[] p = new int[n * n];
        Random r = new Random(5);
        for (int y = 0; y < n; y++)
            for (int x = 0; x < n; x++) {
                float v = 0.88f + 0.18f * fbm(x / 8f, y / 8f, 4, 16) + (r.nextFloat() - 0.5f) * 0.12f;
                p[y * n + x] = grey(v);
            }
        return p;
    }

    private static int[] metal() {
        int n = 64;
        int[] p = new int[n * n];
        for (int y = 0; y < n; y++)
            for (int x = 0; x < n; x++) {
                // diagonal raised bars in a diamond-plate style
                int cx = (x / 16) * 16 + 8, cy = (y / 16) * 16 + 8;
                float dx = x - cx, dy = y - cy;
                boolean alt = ((x / 16) + (y / 16)) % 2 == 0;
                float along = alt ? (dx + dy) : (dx - dy);
                float across = alt ? (dx - dy) : (dx + dy);
                float v = 0.95f;
                if (Math.abs(across) < 2.2f && Math.abs(along) < 9f) v = across < 0 ? 1.15f : 0.8f;
                p[y * n + x] = grey(v);
            }
        return p;
    }

    private static int[] truss() {
        int n = 64;
        int[] p = new int[n * n];
        for (int y = 0; y < n; y++)
            for (int x = 0; x < n; x++) {
                boolean frame = x < 7 || y < 7 || x > n - 8 || y > n - 8;
                boolean diag = Math.abs(x - y) < 5;
                float v = frame || diag ? 1.05f : 0.45f;
                if (frame && (x == 6 || y == 6)) v = 0.85f;
                p[y * n + x] = grey(v);
            }
        return p;
    }

    /**
     * Head texture: the classic simple smile, stretched tall. Two upright oval eyes and one thick curved
     * mouth that thins toward rounded ends; everything else is plain skin (tinted by the head colour).
     */
    private static int[] face() {
        int n = 128, ss = 4;
        int[] p = new int[n * n];
        final float cx = 64, ux = 40f, uy = 54f, y0 = 62;     // face units: x half-width 36 px, taller in y
        final float R = 1.0f, ccy = -0.62f, th0 = (float) Math.acos(0.72);
        for (int y = 0; y < n; y++)
            for (int x = 0; x < n; x++) {
                int ink = 0;
                for (int sy = 0; sy < ss; sy++)
                    for (int sx = 0; sx < ss; sx++) {
                        float u = (x + (sx + 0.5f) / ss - cx) / ux, v = (y + (sy + 0.5f) / ss - y0) / uy;
                        boolean on = false;
                        // eyes: left one a touch larger, like a hand-drawn face
                        for (int k = -1; k <= 1; k += 2) {
                            float ex = k * 0.52f, ey = -0.56f, rx = k < 0 ? 0.21f : 0.19f, ry = k < 0 ? 0.25f : 0.23f;
                            float dx = (u - ex) / rx, dy = (v - ey) / ry;
                            if (dx * dx + dy * dy < 1f) on = true;
                        }
                        // mouth: arc of a circle, nearest point clamped to the arc's ends
                        float dx = u, dy = v - ccy;
                        float th = (float) Math.atan2(dy, dx);
                        if (th < th0) th = th0;
                        if (th > (float) Math.PI - th0) th = (float) Math.PI - th0;
                        float qx = R * (float) Math.cos(th), qy = ccy + R * (float) Math.sin(th);
                        float dist = (float) Math.hypot(u - qx, v - qy);
                        float end = Math.abs((float) Math.cos(th)) / 0.72f;
                        float half = 0.15f - 0.06f * end * end;
                        if (dist < half) on = true;
                        if (on) ink++;
                    }
                float k = ink / (float) (ss * ss);
                int skin = grey(1f) & 0xFF, g = Math.round(skin + (0x10 - skin) * k);
                p[y * n + x] = 0xFF000000 | (g << 16) | (g << 8) | g;
            }
        return p;
    }
}
