package com.brickplay.world;

/** A renderable/collidable brick extracted from the place file. */
public final class Part {
    public static final int BLOCK = 0, WEDGE = 1, CORNER_WEDGE = 2, CYLINDER = 3, BALL = 4, CYLINDER_Y = 5;

    // surface types
    public static final int SURF_SMOOTH = 0, SURF_STUDS = 1, SURF_INLET = 2, SURF_WELD = 3, SURF_GLUE = 4;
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

    // ---- live state, used when scripts run
    /** The place-file object this part was made from (for scripts). */
    public Object src;
    /** Index in World.parts. */
    public int index;
    /** Moved or changed at run time: drawn and collided on its own instead of from the baked static meshes. */
    public boolean dynamic;
    /** Destroyed or taken out of the Workspace. */
    public boolean removed;
    /** Bumped when anything other than the position/rotation changes, so the GPU copy is rebuilt. */
    public int look;
    /** GL thread bookkeeping for dynamic parts. */
    public int glLook = -1;
    public Object gl;
    /** Has Touched listeners (non-collidable parts are then tested by volume). */
    public boolean touchWatch;
    /** Velocity: moves the character standing on it (classic conveyors) and moves unanchored script parts. */
    public float velX, velY, velZ;
    public boolean resting;
    /** Transform at the start of the frame, for carrying the character on moving parts. */
    public final float[] prev = new float[12];

    public void savePrev() {
        prev[0] = px; prev[1] = py; prev[2] = pz;
        System.arraycopy(rot, 0, prev, 3, 9);
    }

    /** World point -> local (unscaled) coordinates using the saved previous transform. */
    public void prevToLocal(float x, float y, float z, float[] out) {
        float dx = x - prev[0], dy = y - prev[1], dz = z - prev[2];
        out[0] = prev[3] * dx + prev[6] * dy + prev[9] * dz;
        out[1] = prev[4] * dx + prev[7] * dy + prev[10] * dz;
        out[2] = prev[5] * dx + prev[8] * dy + prev[11] * dz;
    }

    public boolean movedSincePrev() {
        if (prev[0] != px || prev[1] != py || prev[2] != pz) return true;
        for (int i = 0; i < 9; i++) if (prev[3 + i] != rot[i]) return true;
        return false;
    }

    /** Copy everything that describes the part's look and shape from another (freshly built) part. */
    public void copyLook(Part o) {
        name = o.name; shape = o.shape; visualShape = o.visualShape;
        sx = o.sx; sy = o.sy; sz = o.sz; vsx = o.vsx; vsy = o.vsy; vsz = o.vsz;
        r = o.r; g = o.g; b = o.b; alpha = o.alpha; material = o.material;
        System.arraycopy(o.surfaces, 0, surfaces, 0, 6);
        canCollide = o.canCollide; anchored = o.anchored; visible = o.visible; kill = o.kill; spawn = o.spawn; truss = o.truss;
        look++;
    }

    public float radius() { return 0.5f * (float) Math.sqrt(vsx * vsx + vsy * vsy + vsz * vsz); }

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
