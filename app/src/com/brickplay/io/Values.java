package com.brickplay.io;

/** Value wrappers that need a distinct type. Plain values use Float, Integer, Boolean, String, Double, Long. */
public final class Values {
    private Values() {}

    /** x, y, z */
    public static final class Vec3 {
        public final float x, y, z;
        public Vec3(float x, float y, float z) { this.x = x; this.y = y; this.z = z; }
    }

    /** RGB in 0..1 */
    public static final class Color3 {
        public final float r, g, b;
        public Color3(float r, float g, float b) { this.r = r; this.g = g; this.b = b; }
    }

    /** Position plus a row-major 3x3 rotation matrix (columns are the right/up/back vectors). */
    public static final class CFrame {
        public final float x, y, z;
        public final float[] r; // r00 r01 r02 r10 r11 r12 r20 r21 r22
        public CFrame(float x, float y, float z, float[] r) { this.x = x; this.y = y; this.z = z; this.r = r; }
        public static CFrame identity(float x, float y, float z) {
            return new CFrame(x, y, z, new float[] { 1, 0, 0, 0, 1, 0, 0, 0, 1 });
        }
    }

    /** BrickColor palette number. */
    public static final class BrickColor {
        public final int number;
        public BrickColor(int n) { number = n; }
    }

    /** A reference to another instance (resolved after load). */
    public static final class Ref {
        public final Instance target;
        public Ref(Instance t) { target = t; }
    }
}
