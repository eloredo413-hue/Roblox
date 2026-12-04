package com.brickplay.game;

import com.brickplay.io.Instance;
import com.brickplay.world.CollisionWorld;
import com.brickplay.world.Part;
import com.brickplay.world.World;

import java.util.Random;

/**
 * The player's blocky figure. Physics model: two body spheres keep it out of walls,
 * and a set of downward "hip" probes stand it on the ground and let it step up small ledges.
 *
 * Two eras of the old character physics are on top of that, after the project owner's scripts:
 * <ul>
 * <li>{@link #ERA_2013} ("2013 Physics", the normal app): the body turns round smoothly instead of snapping,
 * stands a tenth of a stud into the ground (a little higher for 1.5 s after each landing), sinks into the ground on
 * fast falls and comes back up, waits half a second after a landing before it can jump again, springs back up off a
 * very fast landing, and climbs the 2013 way: anything in front with a top edge within reach (a ladder's rungs, a
 * ledge) is climbed at 70% of the walk speed.</li>
 * <li>{@link #ERA_2006} ("2006 Physics", the lite app): a jump keeps the speed it left the ground with (no steering
 * in the air, it glides) and the facing; the first landing after a jump tips the body forward, dips it and bounces
 * it back up with 3/4 of the landing speed, and there is no jumping for 0.65 s; after a fall from high up the legs
 * go into the ground; walking into a small part climbs it ("fly bug" ladders), letting go of the stick drops off.</li>
 * </ul>
 * Both: trampolines (parts named "trampoline" or "bounce") launch you up.
 */
public final class Character {
    public static final float WALK_SPEED = 16f, JUMP_SPEED = 50f, HIP = 2.0f, BODY_R = 1.0f, STEP = 1.6f;
    public static final float RESPAWN_TIME = 5f;
    /** Limb numbers, as in GameRenderer's LIMBS table. */
    public static final int TORSO = 0, LEFT_ARM = 1, RIGHT_ARM = 2, LEFT_LEG = 3, RIGHT_LEG = 4, HEAD = 5;
    public static final int ERA_2013 = 0, ERA_2006 = 1;
    /** Sound events since the renderer last looked (bits). */
    public static final int EV_JUMP = 1, EV_LAND = 2, EV_DIE = 4, EV_FALL = 8, EV_BOUNCE = 16, EV_HARD_LAND = 32;
    /** Pose for the 2007 animation. */
    public static final int POSE_STAND = 0, POSE_RUN = 1, POSE_JUMP = 2, POSE_FALL = 3, POSE_CLIMB = 4;

    public int era = ERA_2013;

    /** Humanoid settings scripts can change. */
    public float walkSpeed = WALK_SPEED, jumpPower = JUMP_SPEED, maxHealth = 100f;
    public volatile boolean jumpRequest;
    /** Limb colours (torso, left arm, right arm, left leg, right leg, head): classic yellow / blue / green. */
    public final float[][] colors = {
            { 13 / 255f, 105 / 255f, 172 / 255f }, { 245 / 255f, 205 / 255f, 48 / 255f }, { 245 / 255f, 205 / 255f, 48 / 255f },
            { 164 / 255f, 189 / 255f, 71 / 255f }, { 164 / 255f, 189 / 255f, 71 / 255f }, { 245 / 255f, 205 / 255f, 48 / 255f },
    };
    public boolean climbing;
    /** Horizontal speed actually moved in the last step (studs/s). */
    public float moveSpeed;
    /** In the air only because of a landing bounce (not a jump or a fall). */
    public boolean bouncing;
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

    // ---- what the renderer reads
    /** Drawn body offset, studs (negative: into the ground). Collision is not affected. */
    public float sinkY;
    /** 2006: drawn forward tip after a landing, degrees. */
    public float tiltDeg;
    public int events;
    public int pose = POSE_STAND;
    /** Seconds in the air (for the fall pose: not on every little step down). */
    public float airTime;

    private final World world;
    private final CollisionWorld col;
    private final CollisionWorld.IntList cand = new CollisionWorld.IntList();
    private final float[] c = new float[3], pn = new float[3];
    private final int[] hit = new int[1];
    private final Random rnd = new Random();
    private float clock;

    // 2013
    private float jumpBlockedUntil, landedAt = -100, drag, lastFoundClimb = -100;
    private float liftX, liftY, liftZ;
    // 2006
    private boolean gliding;
    private float glideX, glideZ, lastGlideBounce = -100;
    private int landCount;
    private float canJumpAt, landTilt, landDip, shownTilt, shownDip, sink06, fallTop, landEaseUntil;
    private boolean fwmClimb, dropping;
    private float blockedFor, lastGrab = -100;
    // both
    private float fallSpeed, pushX, pushZ;
    private boolean jumpedThisAir;

    public Character(World world, CollisionWorld col) {
        this.world = world;
        this.col = col;
        respawn();
    }

    public void respawn() {
        x = world.spawnX; y = world.spawnY + 0.5f; z = world.spawnZ;
        vx = vy = vz = 0;
        bouncing = false;
        dead = false;
        deathTime = 0;
        grounded = false;
        health = maxHealth;
        groundPart = -1;
        climbing = false;
        gliding = false;
        landCount = 0;
        drag = sink06 = sinkY = 0;
        landTilt = landDip = shownTilt = shownDip = tiltDeg = 0;
        fwmClimb = dropping = false;
        fallTop = y;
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
        events |= EV_DIE;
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
        clock += dt;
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
        if (jumpRequest) { jump = true; jumpRequest = false; }
        boolean e06 = era == ERA_2006;

        // ---- walking, and the 2006 jump glide (the take-off speed is kept until landing)
        if (e06 && gliding && !grounded) { vx = glideX; vz = glideZ; }
        else { vx = moveX * walkSpeed; vz = moveZ * walkSpeed; }

        turn(dt, moveX, moveZ, len);

        // ---- climbing
        boolean wasClimbing = climbing;
        if (!e06) climbing0 = climbing0 && !dead;
        climbing = false;
        if (e06) {
            if (pushingTruss && len > 0.3f && !jump) { climbing = true; vy = walkSpeed * 0.7f; grounded = false; }
            else if (climbFwm(dt, moveX, moveZ, len, jump)) climbing = true;
        } else if (climb2013(dt, moveX, moveZ, len)) climbing = true;
        pushingTruss = false;

        // ---- jumping
        boolean canJump = e06 ? clock >= canJumpAt : clock >= jumpBlockedUntil;
        if (!climbing) {
            if (jump && (grounded || (wasClimbing && !e06)) && canJump) {
                vy = jumpPower;
                grounded = false;
                events |= EV_JUMP;
                bouncing = false;
                jumpedThisAir = true;
                pose = POSE_JUMP;
                if (e06) {
                    landCount = 0;
                    gliding = true;
                    glideX = vx; glideZ = vz;
                }
            } else vy -= world.gravity * dt;
        }
        if (vy < -400) vy = -400;

        // classic conveyors: anchored parts with a Velocity carry whoever stands on them
        float cvx = 0, cvz = 0;
        if (grounded && groundPart >= 0 && groundPart < world.parts.size()) {
            Part gp = world.parts.get(groundPart);
            cvx = gp.velX; cvz = gp.velZ;
        }
        float ox = x, oz = z;
        float fallingAt = -vy;
        float dx = (vx + cvx) * dt, dy = vy * dt, dz = (vz + cvz) * dt;
        float dist = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
        int steps = Math.max(1, (int) Math.ceil(dist / 0.5f));
        boolean wasGrounded = grounded;
        grounded = false;
        pushX = pushZ = 0;
        for (int s = 0; s < steps; s++) {
            x += dx / steps; y += dy / steps; z += dz / steps;
            collideBody();
            groundProbe(wasGrounded);
            if (grounded) { dy = 0; }
        }
        if (!grounded) groundPart = -1;
        // how fast it really moved (walls hold it back), for the 2006 climbing
        float realSpeed = (float) Math.sqrt((x - ox) * (x - ox) + (z - oz) * (z - oz)) / dt;
        moveSpeed = realSpeed;
        if (e06) {
            blockedFor = len > 0.05f && realSpeed < walkSpeed * 0.35f ? blockedFor + dt : 0;
            glideWall();
        }

        if (!grounded) {
            airTime += dt;
            if (vy < -2) fallSpeed = Math.max(fallSpeed, -vy);
            // (a landing bounce is not a fall: the arms go on coming down, as in the 2007 animation script)
            if (airTime > 0.15f && pose != POSE_JUMP && !climbing && vy < 0 && !bouncing) {
                if (pose != POSE_FALL) events |= EV_FALL;
                pose = POSE_FALL;
            }
        } else {
            if (!wasGrounded) { bouncing = false; landed(Math.max(fallSpeed, fallingAt)); }
            airTime = 0;
            fallSpeed = 0;
            jumpedThisAir = false;
            if (!climbing) pose = Math.sqrt(vx * vx + vz * vz) > 0.1f && len > 0.01f ? POSE_RUN : POSE_STAND;
        }
        if (climbing) pose = POSE_CLIMB;
        else if (wasClimbing && !grounded && pose == POSE_CLIMB) pose = POSE_FALL;

        float speed = (float) Math.sqrt(vx * vx + vz * vz);
        walkAmount += ((grounded && speed > 0.5f ? 1f : 0f) - walkAmount) * Math.min(1f, dt * 10f);
        walkPhase += dt * speed * 0.55f;

        visuals(dt);
        checkKill();
        if (y < -500) kill();
    }

    // ------------------------------------------------------------------ turning

    private void turn(float dt, float mx, float mz, float len) {
        if (len <= 0.05f) return;
        float target = (float) Math.atan2(-mx, -mz);
        float diff = wrap(target - yaw);
        float share;
        if (era == ERA_2006) {
            // the air lock: the facing from the jump (or the edge) is kept until landing
            if (!grounded && !climbing) return;
            if (clock < landEaseUntil) {
                // after a landing it eases round to where you walk, at most 5 radians a second
                float step = diff * (1f - (float) Math.exp(-10 * dt));
                step = Math.max(-5 * dt, Math.min(5 * dt, step));
                yaw = wrap(yaw + step);
                return;
            }
            share = Math.min(1f, dt * 18f);
        } else {
            // Rowind's HumanoidRotate: the facing moves a fifth of the way each 1/60 s, weaker in the air
            share = 1f - (float) Math.pow(grounded ? 0.8f : 0.93f, dt * 60f);
        }
        yaw = wrap(yaw + diff * share);
    }

    // ------------------------------------------------------------------ landing

    private void landed(float fall) {
        events |= fall > 80 ? EV_HARD_LAND : EV_LAND;
        if (isTrampoline(groundPart)) {
            float launch = Math.max(50, Math.min(300, Math.max(fall, 35) * 2.4f));
            vy = launch;
            grounded = false;
            gliding = false;
            landCount = 0;
            events |= EV_BOUNCE;
            pose = POSE_JUMP;
            return;
        }
        if (era == ERA_2006) {
            gliding = false;
            landEaseUntil = clock + 0.5f;
            if (landCount++ == 0 && fall > 0.5f && !climbing) {
                float horiz = (float) Math.sqrt(vx * vx + vz * vz);
                if (horiz > 4) {
                    landTilt = Math.min(14f, horiz / 16f * 12f);
                    vx = vz = 0; // the landing stops you for a moment
                }
                landDip = -0.4f;
                canJumpAt = clock + 0.65f;
                // the landing bounce: back up with 3/4 of the speed it landed with
                vy = fall * 0.75f;
                grounded = false;
                bouncing = true;
            }
        } else {
            jumpBlockedUntil = clock + 0.5f;
            if (fall > 200f) {
                vy = fall * 0.75f; // springs back up off a very fast landing
                grounded = false;
                bouncing = true;
            } else landedAt = clock;
        }
    }

    private boolean isTrampoline(int partIndex) {
        if (partIndex < 0 || partIndex >= world.parts.size()) return false;
        Part p = world.parts.get(partIndex);
        if (bouncy(p.name)) return true;
        if (p.src instanceof Instance) {
            Instance par = ((Instance) p.src).parent;
            if (par != null && bouncy(par.name())) return true;
        }
        return false;
    }

    private static boolean bouncy(String n) {
        if (n == null) return false;
        n = n.toLowerCase();
        return n.contains("trampoline") || n.contains("bounce");
    }

    // ------------------------------------------------------------------ drawn offsets (sink, tilt, dip)

    private void visuals(float dt) {
        if (era == ERA_2013) {
            // the sink (falling or rising fast moves the body down or up, then it settles back)
            if (climbing) drag = 0;
            else if (Math.abs(vy) > 8 && !grounded) {
                float goal = Math.signum(vy), rate = (20f / 3f) * dt;
                drag = drag < goal ? Math.min(goal, drag + rate) : Math.max(goal, drag - rate);
            } else {
                drag *= (float) Math.pow(0.925f, dt * 60f);
                if (Math.abs(drag) < 0.001f) drag = 0;
            }
            // Rowind's stance: a tenth of a stud into the ground, higher for 1.5 s after a landing
            float stance = -0.1f, t = clock - landedAt;
            if (t < 1.5f) stance = 0.025f;
            else if (t < 1.75f) {
                float a = (t - 1.5f) / 0.25f;
                a = 1 - (1 - a) * (1 - a);
                stance = 0.025f + (-0.1f - 0.025f) * a;
            }
            sinkY = stance + drag;
            tiltDeg = 0;
        } else {
            // the sink only after a fall from high up (more than an ordinary jump falls)
            if (vy >= 0 || grounded || climbing) fallTop = y; // a fall starts from here
            if (!grounded && !climbing && vy < -8 && fallTop - y > 8) sink06 = Math.max(-1f, sink06 - (20f / 3f) * dt);
            else if (grounded) {
                sink06 *= (float) Math.pow(0.925f, dt * 60f);
                if (Math.abs(sink06) < 0.001f) sink06 = 0;
            }
            landTilt *= (float) Math.exp(-7 * dt);
            landDip *= (float) Math.exp(-9 * dt);
            if (Math.abs(landTilt) < 0.05f) landTilt = 0;
            if (Math.abs(landDip) < 0.005f) landDip = 0;
            shownTilt += (landTilt - shownTilt) * (1 - (float) Math.exp(-18 * dt));
            shownDip += (landDip - shownDip) * (1 - (float) Math.exp(-30 * dt));
            sinkY = sink06 + shownDip;
            tiltDeg = shownTilt;
        }
    }

    // ------------------------------------------------------------------ 2013 climbing (Retro Studio's rays)

    private boolean climb2013(float dt, float mx, float mz, float len) {
        boolean found = false;
        if (len > 0.05f) found = retroClimbable();
        if (found) lastFoundClimb = clock;
        else if (climbing0 && clock - lastFoundClimb < 0.2f) found = true; // a gap between two rungs
        if (!found) { climbing0 = false; return false; }
        float ws = walkSpeed;
        float wx = mx * ws, wy = ws * 0.7f, wz = mz * ws;
        if (!climbing0) { liftX = vx; liftY = Math.max(0, vy); liftZ = vz; }
        float k = 1 - (float) Math.exp(-14 * Math.min(dt, 0.1f));
        liftX += (wx - liftX) * k; liftY += (wy - liftY) * k; liftZ += (wz - liftZ) * k;
        vx = liftX; vy = liftY; vz = liftZ;
        grounded = false;
        climbing0 = true;
        return true;
    }

    private boolean climbing0;

    /** Rays one stud long straight ahead, from 1.2 to 4.35 studs above the feet: a top edge in reach, or a truss. */
    private boolean retroClimbable() {
        float lx = -(float) Math.sin(yaw), lz = -(float) Math.cos(yaw);
        col.query(x - 2, z - 2, x + 2, z + 2, cand);
        int edges = 0;
        boolean inside = false, truss = false;
        for (int i = 2; i <= 16; i++) {
            float ry = y + 3f + i * 0.225f - 2.25f;
            float t = col.raycast(x, ry, z, lx, 0, lz, 1.5f, cand, hit);
            if (t >= 0) {
                if (!inside) { edges++; inside = true; }
                if (col.parts.get(col.partOf(hit[0])).truss) truss = true;
            } else if (inside) { edges++; inside = false; }
        }
        return edges > 1 || truss;
    }

    // ------------------------------------------------------------------ 2006 climbing (FWM's "fly bug" ladders)

    private boolean climbFwm(float dt, float mx, float mz, float len, boolean jump) {
        if (dropping) {
            if (grounded) dropping = false;
            fwmClimb = false;
            return false;
        }
        float lx = -(float) Math.sin(yaw), lz = -(float) Math.cos(yaw);
        boolean partAhead = len > 0.01f && smallPartAt(lx, lz, 1.5f) != null;
        if (!fwmClimb) {
            boolean toward = len > 0.01f && (mx * lx + mz * lz) / len >= 0.6f;
            if (partAhead && toward && !gliding && blockedFor >= 0.15f && !wallAbove(lx, lz)) {
                fwmClimb = true;
                lastGrab = clock;
            } else return false;
        }
        if (jump || len < 0.1f) { // jumping, or letting go of the stick: you drop off
            fwmClimb = false;
            dropping = true;
            return false;
        }
        if (partAhead) {
            lastGrab = clock;
            vy += (13f - vy) * (1 - (float) Math.exp(-9 * dt));
        } else if (clock - lastGrab > 0.25f) {
            fwmClimb = false;
            return false;
        } else vy += (13f - vy) * (1 - (float) Math.exp(-8 * dt));
        // the stick moves you any way while on it (the wobbly old feel), a little slower
        vx = mx * walkSpeed * 0.8f;
        vz = mz * walkSpeed * 0.8f;
        grounded = false;
        return true;
    }

    /** A collidable part (not big: under 3.5 studs on average and in height) in the 1-stud box ahead, up studs above the feet. */
    private Part smallPartAt(float lx, float lz, float up) {
        float cx = x + lx * (BODY_R + 0.5f), cy = y + up, cz = z + lz * (BODY_R + 0.5f);
        col.query(cx - 1, cz - 1, cx + 1, cz + 1, cand);
        Part found = null;
        for (int i = 0; i < cand.size; i++) {
            Part p = col.parts.get(col.partOf(cand.data[i]));
            if (p == found || !p.canCollide || !p.contains(cx, cy, cz, 0.5f)) continue;
            if (small(p)) return p;
        }
        return null;
    }

    private boolean wallAbove(float lx, float lz) {
        float cx = x + lx * (BODY_R + 0.5f), cy = y + 3.5f, cz = z + lz * (BODY_R + 0.5f);
        col.query(cx - 1, cz - 1, cx + 1, cz + 1, cand);
        boolean big = false;
        for (int i = 0; i < cand.size; i++) {
            Part p = col.parts.get(col.partOf(cand.data[i]));
            if (!p.canCollide || !p.contains(cx, cy, cz, 0.5f)) continue;
            if (small(p)) return false;
            big = true;
        }
        return big;
    }

    private static boolean small(Part p) {
        float wy = Math.abs(p.rot[3] * p.sx) + Math.abs(p.rot[4] * p.sy) + Math.abs(p.rot[5] * p.sz);
        return !((p.sx + p.sy + p.sz) / 3 > 3.5f || wy >= 3.5f);
    }

    /** 2006: a glide that runs straight into a wall (within about 37 degrees) is turned back off it, once. */
    private void glideWall() {
        if (!gliding || grounded) return;
        float pl = (float) Math.sqrt(pushX * pushX + pushZ * pushZ);
        float sp = (float) Math.sqrt(glideX * glideX + glideZ * glideZ);
        if (pl < 1e-4f || sp < 2 || clock - lastGlideBounce < 0.3f) return;
        float nx = pushX / pl, nz = pushZ / pl;
        if ((glideX * nx + glideZ * nz) / sp > -0.8f) {
            // a glancing touch: the part of the glide into the wall is dropped
            float into = glideX * nx + glideZ * nz;
            if (into < 0) { glideX -= nx * into; glideZ -= nz * into; }
            return;
        }
        lastGlideBounce = clock;
        glideX = nx * sp;
        glideZ = nz * sp;
    }

    // ------------------------------------------------------------------ collision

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
                pushX += px; pushZ += pz;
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
