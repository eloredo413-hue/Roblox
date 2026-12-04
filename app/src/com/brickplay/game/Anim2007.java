package com.brickplay.game;

/**
 * The 2007 avatar animation (the old Animate script's motion, as in the project owner's "2007 Animation" script):
 * four joints that each turn towards a wanted angle no faster than their MaxVelocity (radians per 1/60 s).
 * Standing: arms and legs sway a little (0.1 rad, once every 6 s); running: a big swing (1 rad at 9 rad/s);
 * jumping and falling: both arms straight up, legs straight; climbing: the arms reach up and swing.
 * After a jump the arms come back down at the jump's speed (or slowly with the 2006 physics).
 * Angles: positive turns a limb forward. Index 0 = left arm, 1 = right arm, 2 = left leg, 3 = right leg.
 */
public final class Anim2007 {
    public final float[] angle = new float[4];
    private final float[] maxVel = { 0.1f, 0.1f, 0.1f, 0.1f };
    private final float[] want = new float[4];
    private float time;

    /** era2006: the arms come down slowly after a jump, and climbing shows the jump pose (as climbing looked in 2007). */
    public void update(float dt, int pose, boolean era2006, boolean dead) {
        time += dt;
        if (dead) return;
        // the old joints work in Roblox shoulder angles: right positive = forward, left negative = forward
        float rS = cur(1), lS = -cur(0);
        float jumpVel = 0.75f, down = era2006 ? 0.09f : jumpVel;
        float wantRS, wantLS, wantRH, wantLH;
        float vRS = maxVel[1], vLS = maxVel[0], vRH = maxVel[3], vLH = maxVel[2];
        if (pose == Character.POSE_JUMP || pose == Character.POSE_FALL || (pose == Character.POSE_CLIMB && era2006)) {
            vRS = vLS = jumpVel;
            wantRS = 3.14f; wantLS = -3.14f; wantRH = 0; wantLH = 0;
        } else {
            float amp = 0.1f, freq = 1f, fudge = 0;
            if (pose == Character.POSE_RUN) {
                vRS = Math.abs(rS) > 1.05f ? down : 0.15f;
                vLS = Math.abs(lS) > 1.05f ? down : 0.15f;
                amp = 1; freq = 9;
            } else if (pose == Character.POSE_CLIMB) {
                vRS = vLS = 0.5f;
                amp = 1; freq = 9; fudge = 3.14f;
            } else {
                // standing: arms still up from a jump come down at the jump's speed (slowly with the 2006 physics)
                if (Math.abs(rS) > 1.05f) vRS = down;
                if (Math.abs(lS) > 1.05f) vLS = down;
            }
            float d = amp * (float) Math.sin(time * freq);
            wantRS = d + fudge; wantLS = d - fudge; wantRH = -d; wantLH = -d;
        }
        maxVel[1] = vRS; maxVel[0] = vLS; maxVel[3] = vRH; maxVel[2] = vLH;
        // into forward-positive angles per limb (the left joints are mirrored)
        want[1] = wantRS; want[0] = -wantLS; want[3] = wantRH; want[2] = -wantLH;
        float steps = dt * 60f;
        for (int i = 0; i < 4; i++) {
            float step = maxVel[i] * steps, d = want[i] - angle[i];
            angle[i] += Math.max(-step, Math.min(step, d));
        }
    }

    private float cur(int i) { return angle[i]; }
}
