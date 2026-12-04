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

    private static int[] smooth() {
        int n = 32;
        int[] p = new int[n * n];
        Random r = new Random(7);
        for (int i = 0; i < p.length; i++) p[i] = grey(0.985f + r.nextFloat() * 0.03f);
        return p;
    }

    /** One stud (or inlet socket) per tile, lit from the upper left. */
    private static int[] studs(boolean inlet) {
        int n = 64;
        int[] p = new int[n * n];
        float c = (n - 1) / 2f, rad = n * 0.30f;
        for (int y = 0; y < n; y++)
            for (int x = 0; x < n; x++) {
                float dx = x - c, dy = y - c;
                float d = (float) Math.sqrt(dx * dx + dy * dy);
                float v = 1f;
                // faint tile seam
                if (x == 0 || y == 0) v = 0.93f;
                if (x == n - 1 || y == n - 1) v = 1.04f;
                if (d < rad + 2.5f) {
                    float light = -(dx + dy) / (d + 0.001f) * 0.7071f; // +1 towards the light
                    if (!inlet) {
                        if (d > rad - 1.5f) v = 1f + 0.22f * light;           // rim
                        else v = 1.06f - 0.05f * (d / rad);                    // cap
                        if (d >= rad && light < 0) v = 1f + 0.35f * light * (1f - (d - rad) / 2.5f); // cast shadow
                    } else {
                        if (d > rad - 1.5f && d < rad + 1.5f) v = 1f - 0.22f * light; // rim
                        else if (d <= rad - 1.5f) v = 0.86f + 0.08f * (dy / rad);     // hollow
                    }
                }
                p[y * n + x] = grey(v);
            }
        return p;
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

    /** Head texture: the front face is the whole image; the very corner pixels are plain skin. */
    private static int[] face() {
        int n = 128;
        int[] p = new int[n * n];
        for (int y = 0; y < n; y++)
            for (int x = 0; x < n; x++) {
                int col = grey(1f);
                // eyes: tall rounded ovals with a highlight
                for (int s = -1; s <= 1; s += 2) {
                    float ex = 64 + s * 22, ey = 54;
                    float dx = (x - ex) / 9f, dy = (y - ey) / 14f;
                    if (dx * dx + dy * dy < 1f) {
                        col = 0xFF2A1F1A;
                        float hx = (x - (ex - 3)) / 3.2f, hy = (y - (ey - 6)) / 3.2f;
                        if (hx * hx + hy * hy < 1f) col = 0xFFF4F4F4;
                    }
                }
                // eyebrows
                if (y >= 31 && y <= 34 && ((x >= 34 && x <= 52) || (x >= 76 && x <= 94))) col = 0xFF4A3426;
                // small open grin
                float mx = (x - 64) / 20f, my = (y - 86) / 12f;
                if (mx * mx + my * my < 1f && y >= 86) {
                    col = 0xFF5B1E1E;
                    if (y > 92 && Math.abs(x - 64) < 9) col = 0xFFD9706E;
                }
                // cheeks
                for (int s = -1; s <= 1; s += 2) {
                    float cx = (x - (64 + s * 38)) / 9f, cy = (y - 82) / 6f;
                    if (cx * cx + cy * cy < 1f && col == grey(1f)) col = 0xFFD9A9A0;
                }
                p[y * n + x] = col;
            }
        return p;
    }
}
