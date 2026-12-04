package com.brickplay.ui;

import android.opengl.GLSurfaceView;

import javax.microedition.khronos.egl.EGL10;
import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.egl.EGLDisplay;

/**
 * Picks a GLES2 framebuffer, preferring one with an 8-bit stencil buffer (for shadows) and a deep depth buffer.
 * Falls back step by step so old GPUs (16-bit depth, no stencil) still get a working config.
 */
final class StencilConfigChooser implements GLSurfaceView.EGLConfigChooser {
    private static final int EGL_OPENGL_ES2_BIT = 4;
    private final boolean wantStencil, wantAlpha;

    StencilConfigChooser(boolean wantStencil, boolean wantAlpha) { this.wantStencil = wantStencil; this.wantAlpha = wantAlpha; }

    /**
     * True if the device offers RGBA8888 with depth and an 8-bit stencil. Checked before the GL view is made,
     * because the window surface's pixel format has to match (an alpha channel lets shadows remove only sunlight).
     */
    static boolean hasAlphaStencilConfig() {
        try {
            EGL10 egl = (EGL10) javax.microedition.khronos.egl.EGLContext.getEGL();
            EGLDisplay d = egl.eglGetDisplay(EGL10.EGL_DEFAULT_DISPLAY);
            if (!egl.eglInitialize(d, new int[2])) return false;
            return find(egl, d, 8, 16, 8, 8) != null;
        } catch (Throwable t) {
            return false;
        }
    }

    @Override
    public EGLConfig chooseConfig(EGL10 egl, EGLDisplay display) {
        if (wantStencil && wantAlpha) {
            EGLConfig c = find(egl, display, 8, 24, 8, 8);
            if (c == null) c = find(egl, display, 8, 16, 8, 8);
            if (c != null) return c;
        }
        int[][] tries = wantStencil
                ? new int[][] { { 8, 24, 8 }, { 5, 24, 8 }, { 8, 16, 8 }, { 5, 16, 8 }, { 8, 16, 0 }, { 5, 16, 0 } }
                : new int[][] { { 8, 24, 0 }, { 8, 16, 0 }, { 5, 16, 0 } };
        for (int[] t : tries) {
            EGLConfig c = find(egl, display, t[0], t[1], t[2], 0);
            if (c != null) return c;
        }
        throw new IllegalArgumentException("No OpenGL ES 2.0 display mode found on this device");
    }

    private static EGLConfig find(EGL10 egl, EGLDisplay d, int color, int depth, int stencil, int alpha) {
        int[] attrs = {
                EGL10.EGL_RED_SIZE, color, EGL10.EGL_GREEN_SIZE, color == 5 ? 6 : color, EGL10.EGL_BLUE_SIZE, color,
                EGL10.EGL_ALPHA_SIZE, alpha, EGL10.EGL_DEPTH_SIZE, depth, EGL10.EGL_STENCIL_SIZE, stencil,
                EGL10.EGL_RENDERABLE_TYPE, EGL_OPENGL_ES2_BIT, EGL10.EGL_NONE };
        int[] n = new int[1];
        if (!egl.eglChooseConfig(d, attrs, null, 0, n) || n[0] <= 0) return null;
        EGLConfig[] cs = new EGLConfig[n[0]];
        egl.eglChooseConfig(d, attrs, cs, n[0], n);
        // choose the closest match (eglChooseConfig sorts deeper buffers first, which can be slow)
        EGLConfig best = null;
        int bestScore = Integer.MAX_VALUE;
        int[] v = new int[1];
        for (EGLConfig c : cs) {
            int score = 0;
            egl.eglGetConfigAttrib(d, c, EGL10.EGL_RED_SIZE, v); score += Math.abs(v[0] - color) * 4;
            egl.eglGetConfigAttrib(d, c, EGL10.EGL_DEPTH_SIZE, v); if (v[0] < depth) continue; score += (v[0] - depth);
            egl.eglGetConfigAttrib(d, c, EGL10.EGL_STENCIL_SIZE, v); if (v[0] < stencil) continue; score += (v[0] - stencil) * 2;
            egl.eglGetConfigAttrib(d, c, EGL10.EGL_ALPHA_SIZE, v); if (v[0] < alpha) continue; score += v[0] - alpha;
            if (score < bestScore) { bestScore = score; best = c; }
        }
        return best;
    }
}
