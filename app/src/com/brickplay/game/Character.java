package com.brickplay.game;

import com.brickplay.world.CollisionWorld;
import com.brickplay.world.Part;
import com.brickplay.world.World;

import java.util.Random;

/**
 * The player's blocky figure. Physics model: two body spheres keep it out of walls,
 * and a set of downward "hip" probes stand it on the ground and let it step up small ledges.
 */
public final class Character {
    public static final float WALK_SPEED = 16f, JUMP_SPEED = 50f, HIP = 2.0f, BODY_R = 1.0f, STEP = 1.6f;

    public float x, y, z;          // feet position
    public float vx, vy, vz;
    public float yaw;              // facing, radians (0 = looking towards -Z)
    public boolean grounded;
    public boolean dead;
    public float health = 100f;
    public float deathTime;
    public float walkPhase, walkAmount;
    public final float[][] debris = new float[6][9]; // per limb: offset xyz, velocity xyz, spin xyz

    private final World world;
    private final CollisionWorld col;
    private final CollisionWorld.IntList cand = new CollisionWorld.IntList();
    private final float[] c = new float[3], pn = new float[3];
    private final int[] hit = new int[1];
    private final Random rnd = new Random();
    private int lastKillCheckPart = -1;

    public Character(World world, CollisionWorld col) {
        this.world = world;
        this.col = col;
        respawn();
    }

    public void respawn() {
        x = world.spawnX; y = world.spawnY + 0.5f; z = world.spawnZ;
        vx = vy = vz = 0;
        dead = false;
        deathTime = 0;
        grounded = false;
        health = 100f;
    }

    public void kill() {
        if (dead) return;
        dead = true;
        deathTime = 0;
        health = 0f;
        for (int i = 0; i < 6; i++) {
            float[] d = debris[i];
            d[0] = d[1] = d[2] = 0;
            d[3] = vx * 0.3f + (rnd.nextFloat() - 0.5f) * 18f;
            d[4] = 12f + rnd.nextFloat() * 18f;
            d[5] = vz * 0.3f + (rnd.nextFloat() - 0.5f) * 18f;
            d[6] = (rnd.nextFloat() - 0.5f) * 8f;
            d[7] = (rnd.nextFloat() - 0.5f) * 8f;
            d[8] = (rnd.nextFloat() - 0.5f) * 8f;
        }
    }

    /** moveX/moveZ: desired world-space direction (length 0..1). */
    public void update(float dt, float moveX, float moveZ, boolean jump) {
        if (dt > 0.05f) dt = 0.05f;
        if (dead) {
            deathTime += dt;
            for (float[] d : debris) {
                d[4] -= world.gravity * 0.35f * dt;
                d[0] += d[3] * dt; d[1] += d[4] * dt; d[2] += d[5] * dt;
            }
            if (deathTime > 3f) respawn();
            return;
        }
        float len = (float) Math.sqrt(moveX * moveX + moveZ * moveZ);
        if (len > 1) { moveX /= len; moveZ /= len; len = 1; }
        vx = moveX * WALK_SPEED;
        vz = moveZ * WALK_SPEED;
        if (len > 0.05f) {
            float target = (float) Math.atan2(-moveX, -moveZ);
            float diff = wrap(target - yaw);
            yaw = wrap(yaw + diff * Math.min(1f, dt * 14f));
        }
        if (jump && grounded) { vy = JUMP_SPEED; grounded = false; }
        vy -= world.gravity * dt;
        if (vy < -400) vy = -400;

        float dx = vx * dt, dy = vy * dt, dz = vz * dt;
        float dist = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
        int steps = Math.max(1, (int) Math.ceil(dist / 0.5f));
        boolean wasGrounded = grounded;
        grounded = false;
        for (int s = 0; s < steps; s++) {
            x += dx / steps; y += dy / steps; z += dz / steps;
            collideBody();
            groundProbe(wasGrounded);
            if (grounded) { dy = 0; }
        }
        float speed = (float) Math.sqrt(vx * vx + vz * vz);
        walkAmount += ((grounded && speed > 0.5f ? 1f : 0f) - walkAmount) * Math.min(1f, dt * 10f);
        walkPhase += dt * speed * 0.55f;

        checkKill();
        if (y < -500) kill();
    }

    private void collideBody() {
        col.query(x - 2, z - 2, x + 2, z + 2, cand);
        for (int iter = 0; iter < 3; iter++) {
            boolean any = false;
            for (int k = 0; k < 2; k++) {
                float off = k == 0 ? HIP + BODY_R * 0.6f : HIP + BODY_R * 2.2f;
                c[0] = x; c[1] = y + off; c[2] = z;
                for (int i = 0; i < cand.size; i++) {
                    int t = cand.data[i];
                    if (col.pushSphere(t, c, BODY_R, pn)) {
                        any = true;
                        touched(col.partOf(t));
                        if (pn[1] < -0.5f && vy > 0) vy = 0;
                    }
                }
                // only horizontal pushes move the character, unless hitting a ceiling
                float px = c[0] - x, py = c[1] - (y + off), pz = c[2] - z;
                x += px; z += pz;
                if (py < 0) y += py;
            }
            if (!any) break;
        }
    }

    private void groundProbe(boolean wasGrounded) {
        if (vy > 0.01f) return;
        float best = Float.NEGATIVE_INFINITY;
        int bestT = -1;
        float r = 0.7f;
        float[][] offs = { { 0, 0 }, { r, r }, { -r, r }, { r, -r }, { -r, -r } };
        float top = y + STEP;
        float snap = wasGrounded ? 0.6f : 0f;
        float maxDown = STEP + snap + Math.max(0, -vy) * 0.02f;
        col.query(x - 1.5f, z - 1.5f, x + 1.5f, z + 1.5f, cand);
        for (float[] o : offs) {
            float t = col.raycast(x + o[0], top, z + o[1], 0, -1, 0, maxDown, cand, hit);
            if (t >= 0 && col.normalY(hit[0]) > 0.55f) {
                float gy = top - t;
                if (gy > best) { best = gy; bestT = hit[0]; }
            }
        }
        if (bestT >= 0 && best >= y - snap - 0.001f) {
            y = best;
            if (vy < 0) vy = 0;
            grounded = true;
            touched(col.partOf(bestT));
        }
    }

    private void touched(int partIndex) {
        Part p = col.parts.get(partIndex);
        if (p.kill) kill();
    }

    private void checkKill() {
        // non-collidable kill parts (lava, beams) are tested by volume
        for (int i = 0; i < world.parts.size(); i++) {
            Part p = world.parts.get(i);
            if (!p.kill || p.canCollide) continue;
            if (p.contains(x, y + 0.5f, z, 0.5f) || p.contains(x, y + 2.5f, z, 0.5f) || p.contains(x, y + 4.5f, z, 0.3f)) {
                lastKillCheckPart = i;
                kill();
                return;
            }
        }
    }

    static float wrap(float a) {
        while (a > Math.PI) a -= 2 * Math.PI;
        while (a < -Math.PI) a += 2 * Math.PI;
        return a;
    }
}
