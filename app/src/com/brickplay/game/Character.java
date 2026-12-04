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
    public static final float RESPAWN_TIME = 5f;
    /** Limb numbers, as in GameRenderer's LIMBS table. */
    public static final int TORSO = 0, LEFT_ARM = 1, RIGHT_ARM = 2, LEFT_LEG = 3, RIGHT_LEG = 4, HEAD = 5;

    /** Humanoid settings scripts can change. */
    public float walkSpeed = WALK_SPEED, jumpPower = JUMP_SPEED, maxHealth = 100f;
    public volatile boolean jumpRequest;
    /** Limb colours (torso, left arm, right arm, left leg, right leg, head): classic yellow / blue / green. */
    public final float[][] colors = {
            { 13 / 255f, 105 / 255f, 172 / 255f }, { 245 / 255f, 205 / 255f, 48 / 255f }, { 245 / 255f, 205 / 255f, 48 / 255f },
            { 164 / 255f, 189 / 255f, 71 / 255f }, { 164 / 255f, 189 / 255f, 71 / 255f }, { 245 / 255f, 205 / 255f, 48 / 255f },
    };
    public boolean climbing;
    /** Part indices touched this frame and the limb that touched each one. */
    public final java.util.HashMap<Integer, Integer> touching = new java.util.HashMap<Integer, Integer>();
    /** Part stood on (index), or -1. */
    public int groundPart = -1;
    private boolean pushingTruss;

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
        health = maxHealth;
        groundPart = -1;
        climbing = false;
    }

    /** Clears the per-frame touch list; call once per rendered frame before the physics sub-steps. */
    public void beginFrame() { touching.clear(); }

    /** If standing on a part that a script moved this frame, move with it (position and turning). */
    public void carry() {
        if (dead || !grounded || groundPart < 0 || groundPart >= world.parts.size()) return;
        Part p = world.parts.get(groundPart);
        if (!p.dynamic || p.removed || !p.movedSincePrev()) return;
        float[] l = c;
        p.prevToLocal(x, y, z, l);
        float lx = l[0], ly = l[1], lz = l[2];
        x = p.px + p.rot[0] * lx + p.rot[1] * ly + p.rot[2] * lz;
        y = p.py + p.rot[3] * lx + p.rot[4] * ly + p.rot[5] * lz;
        z = p.pz + p.rot[6] * lx + p.rot[7] * ly + p.rot[8] * lz;
        // turn with the part around the vertical axis
        float a0 = (float) Math.atan2(p.prev[5], p.prev[3]), a1 = (float) Math.atan2(p.rot[2], p.rot[0]);
        yaw = wrap(yaw - (a1 - a0));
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
            if (deathTime > RESPAWN_TIME) respawn();
            return;
        }
        if (health < maxHealth) health = Math.min(maxHealth, health + maxHealth * 0.01f * dt);
        float len = (float) Math.sqrt(moveX * moveX + moveZ * moveZ);
        if (len > 1) { moveX /= len; moveZ /= len; len = 1; }
        vx = moveX * walkSpeed;
        vz = moveZ * walkSpeed;
        if (len > 0.05f) {
            float target = (float) Math.atan2(-moveX, -moveZ);
            float diff = wrap(target - yaw);
            yaw = wrap(yaw + diff * Math.min(1f, dt * 18f));
        }
        if (jumpRequest) { jump = true; jumpRequest = false; }
        // climb trusses: walking into one lifts the character up it
        climbing = pushingTruss && len > 0.3f && !jump;
        if (climbing) { vy = walkSpeed * 0.7f; grounded = false; }
        else if (jump && (grounded || pushingTruss)) { vy = jumpPower; grounded = false; }
        else vy -= world.gravity * dt;
        if (vy < -400) vy = -400;
        pushingTruss = false;

        // classic conveyors: anchored parts with a Velocity carry whoever stands on them
        float cvx = 0, cvz = 0;
        if (grounded && groundPart >= 0 && groundPart < world.parts.size()) {
            Part gp = world.parts.get(groundPart);
            cvx = gp.velX; cvz = gp.velZ;
        }
        float dx = (vx + cvx) * dt, dy = vy * dt, dz = (vz + cvz) * dt;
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
        if (!grounded) groundPart = -1;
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
                        Part tp = col.parts.get(col.partOf(t));
                        if (tp.truss && Math.abs(pn[1]) < 0.5f) pushingTruss = true;
                        touched(col.partOf(t), k == 0 ? TORSO : HEAD);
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
            groundPart = col.partOf(bestT);
            touched(groundPart, LEFT_LEG);
        }
    }

    private void touched(int partIndex, int limb) {
        Part p = col.parts.get(partIndex);
        if (!touching.containsKey(partIndex)) touching.put(partIndex, limb);
        if (p.kill) kill();
    }

    private void checkKill() {
        // non-collidable kill parts (lava, beams) are tested by volume
        for (int i = 0; i < world.watched.size(); i++) {
            Part p = world.watched.get(i);
            if (p.removed || p.canCollide) continue;
            if (p.contains(x, y + 0.5f, z, 0.5f)) touched(p.index, LEFT_LEG);
            else if (p.contains(x, y + 3f, z, 1f)) touched(p.index, TORSO);
            else if (p.contains(x, y + 4.6f, z, 0.6f)) touched(p.index, HEAD);
            if (dead) return;
        }
        for (int i = 0; i < world.parts.size(); i++) {
            Part p = world.parts.get(i);
            if (!p.kill || p.canCollide || p.removed) continue;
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
