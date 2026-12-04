package com.brickplay.world;

/** A renderable/collidable brick extracted from the place file. */
public final class Part {
    public static final int BLOCK = 0, WEDGE = 1, CORNER_WEDGE = 2, CYLINDER = 3, BALL = 4, CYLINDER_Y = 5;

    // surface types
    public static final int SURF_SMOOTH = 0, SURF_STUDS = 1, SURF_INLET = 2;
    // face order: +X(Right) -X(Left) +Y(Top) -Y(Bottom) +Z(Back) -Z(Front)
    public static final int RIGHT = 0, LEFT = 1, TOP = 2, BOTTOM = 3, BACK = 4, FRONT = 5;

    public String name;
    public int shape = BLOCK;
    /** Visual shape may differ from collision shape (e.g. a SpecialMesh). */
    public int visualShape = BLOCK;
    public float px, py, pz;
    public final float[] rot = { 1, 0, 0, 0, 1, 0, 0, 0, 1 }; // row-major
    public float sx = 4, sy = 1, sz = 2;           // collision size
    public float vsx = 4, vsy = 1, vsz = 2;        // visual size
    public float r = 0.64f, g = 0.64f, b = 0.65f, alpha = 1f;
    public int material = Materials.PLASTIC;
    public final int[] surfaces = new int[6];
    public boolean canCollide = true;
    public boolean anchored = true;
    public boolean visible = true;
    public boolean kill;
    public boolean spawn;
    public boolean truss;

    /** Transform a local point (in studs, relative to the part centre) to world space. */
    public void toWorld(float lx, float ly, float lz, float[] out, int o) {
        out[o] = px + rot[0] * lx + rot[1] * ly + rot[2] * lz;
        out[o + 1] = py + rot[3] * lx + rot[4] * ly + rot[5] * lz;
        out[o + 2] = pz + rot[6] * lx + rot[7] * ly + rot[8] * lz;
    }

    /** Is a world point inside this part's box, expanded by margin? */
    public boolean contains(float x, float y, float z, float margin) {
        float dx = x - px, dy = y - py, dz = z - pz;
        float lx = rot[0] * dx + rot[3] * dy + rot[6] * dz;
        float ly = rot[1] * dx + rot[4] * dy + rot[7] * dz;
        float lz = rot[2] * dx + rot[5] * dy + rot[8] * dz;
        return Math.abs(lx) <= sx / 2 + margin && Math.abs(ly) <= sy / 2 + margin && Math.abs(lz) <= sz / 2 + margin;
    }

    /** World-space height of the top of the box (for spawn locations). */
    public float topY() {
        return py + 0.5f * (Math.abs(rot[3]) * sx + Math.abs(rot[4]) * sy + Math.abs(rot[5]) * sz);
    }
}
