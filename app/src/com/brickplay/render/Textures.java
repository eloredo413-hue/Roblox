package com.brickplay.render;

import android.graphics.Bitmap;
import android.opengl.GLES20;
import android.opengl.GLUtils;

import com.brickplay.world.Materials;


/**
 * Procedurally drawn surface textures. All are greyscale around 204 (= 1.0 after the shader's 1.25 gain)
 * so the part colour multiplies them. Nothing here is copied from any other game.
 */
public final class Textures {
    public final int[] ids = new int[Materials.TEX_COUNT];
    public int face;

    public void create() {
        GLES20.glGenTextures(ids.length, ids, 0);
        upload(ids[Materials.TEX_SMOOTH], TexPixels.pixels(Materials.TEX_SMOOTH), 32, true);
        upload(ids[Materials.TEX_STUDS], TexPixels.pixels(Materials.TEX_STUDS), 64, true);
        upload(ids[Materials.TEX_INLET], TexPixels.pixels(Materials.TEX_INLET), 64, true);
        upload(ids[Materials.TEX_WOOD], TexPixels.pixels(Materials.TEX_WOOD), 128, true);
        upload(ids[Materials.TEX_BRICK], TexPixels.pixels(Materials.TEX_BRICK), 128, true);
        upload(ids[Materials.TEX_ROCK], TexPixels.pixels(Materials.TEX_ROCK), 128, true);
        upload(ids[Materials.TEX_GRASS], TexPixels.pixels(Materials.TEX_GRASS), 128, true);
        upload(ids[Materials.TEX_METAL], TexPixels.pixels(Materials.TEX_METAL), 64, true);
        upload(ids[Materials.TEX_TRUSS], TexPixels.pixels(Materials.TEX_TRUSS), 64, true);
        upload(ids[Materials.TEX_PLANKS], TexPixels.pixels(Materials.TEX_PLANKS), 128, true);
        upload(ids[Materials.TEX_WELD], TexPixels.pixels(Materials.TEX_WELD), 64, true);
        upload(ids[Materials.TEX_GLUE], TexPixels.pixels(Materials.TEX_GLUE), 64, true);
        int[] f = new int[1];
        GLES20.glGenTextures(1, f, 0);
        face = f[0];
        upload(face, TexPixels.pixels(-1), 128, false);
    }

    /** Raw pixels (ARGB) for a texture id, or for the face when tex == -1. */
    public static int[] pixels(int tex) { return TexPixels.pixels(tex); }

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

}
