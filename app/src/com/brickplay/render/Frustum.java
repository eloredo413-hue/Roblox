package com.brickplay.render;

/** View-frustum planes extracted from a column-major view-projection matrix. */
public final class Frustum {
    private final float[] pl = new float[24];

    public void set(float[] m) {
        // rows of the matrix
        for (int i = 0; i < 6; i++) {
            int row = i / 2;
            float sign = (i % 2 == 0) ? 1 : -1;
            float a = m[3] + sign * m[row];
            float b = m[7] + sign * m[4 + row];
            float c = m[11] + sign * m[8 + row];
            float d = m[15] + sign * m[12 + row];
            float l = (float) Math.sqrt(a * a + b * b + c * c);
            pl[i * 4] = a / l; pl[i * 4 + 1] = b / l; pl[i * 4 + 2] = c / l; pl[i * 4 + 3] = d / l;
        }
    }

    public boolean visible(float minX, float minY, float minZ, float maxX, float maxY, float maxZ) {
        for (int i = 0; i < 6; i++) {
            float a = pl[i * 4], b = pl[i * 4 + 1], c = pl[i * 4 + 2], d = pl[i * 4 + 3];
            float x = a >= 0 ? maxX : minX, y = b >= 0 ? maxY : minY, z = c >= 0 ? maxZ : minZ;
            if (a * x + b * y + c * z + d < 0) return false;
        }
        return true;
    }
}
