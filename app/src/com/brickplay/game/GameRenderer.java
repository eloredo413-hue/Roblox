package com.brickplay.game;

import android.opengl.GLES20;
import android.opengl.GLSurfaceView;
import android.opengl.Matrix;
import android.os.SystemClock;

import com.brickplay.render.Frustum;
import com.brickplay.render.Shader;
import com.brickplay.render.ShadowVolumes;
import com.brickplay.render.Textures;
import com.brickplay.render.WorldMesh;
import com.brickplay.world.CollisionWorld;
import com.brickplay.world.Materials;
import com.brickplay.world.World;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;

import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.opengles.GL10;

/** Owns the GL state, runs the simulation each frame and draws it. */
public final class GameRenderer implements GLSurfaceView.Renderer {
    public interface Listener {
        void onStats(int fps, int batches, boolean dead);
        /** Every frame: the head's screen position in pixels (onScreen false if behind the camera) and health 0..100. */
        void onFrame(float headX, float headY, boolean onScreen, float health);
    }

    private static final String WORLD_VS =
            "uniform mat4 u_vp; uniform mat4 u_model; uniform vec3 u_sun; uniform vec3 u_eye;\n" +
            "uniform vec4 u_tint; uniform float u_unlit; uniform vec2 u_fog; uniform vec3 u_amb; uniform float u_day;\n" +
            "attribute vec3 a_pos; attribute vec3 a_nrm; attribute vec4 a_col; attribute vec2 a_uv;\n" +
            "varying vec4 v_col; varying vec2 v_uv; varying float v_fog;\n" +
            "void main() {\n" +
            "  vec4 wp = u_model * vec4(a_pos, 1.0);\n" +
            "  vec3 n = normalize((u_model * vec4(a_nrm, 0.0)).xyz);\n" +
            "  float diff = max(dot(n, u_sun), 0.0);\n" +
            "  float sky = 0.5 + 0.5 * n.y;\n" +
            "  vec3 light = (u_amb * (0.55 + 0.45 * sky) + vec3(0.62 * diff)) * u_day;\n" +
            "  light = mix(light, vec3(1.0), u_unlit);\n" +
            "  v_col = vec4(a_col.rgb * u_tint.rgb * light, a_col.a * u_tint.a);\n" +
            "  v_uv = a_uv;\n" +
            "  float d = length(wp.xyz - u_eye);\n" +
            "  v_fog = clamp((d - u_fog.x) / (u_fog.y - u_fog.x), 0.0, 1.0) * (1.0 - u_unlit * 0.5);\n" +
            "  gl_Position = u_vp * wp;\n" +
            "}\n";
    private static final String WORLD_FS =
            "precision mediump float;\n" +
            "uniform sampler2D u_tex; uniform vec3 u_fogColor;\n" +
            "varying vec4 v_col; varying vec2 v_uv; varying float v_fog;\n" +
            "void main() {\n" +
            "  vec3 c = texture2D(u_tex, v_uv).rgb * 1.25 * v_col.rgb;\n" +
            "  gl_FragColor = vec4(mix(c, u_fogColor, v_fog), v_col.a);\n" +
            "}\n";
    private static final String SKY_VS =
            "uniform mat4 u_vp; attribute vec3 a_pos; varying float v_h;\n" +
            "void main() { v_h = a_pos.y * 0.1; gl_Position = (u_vp * vec4(a_pos, 1.0)).xyww; }\n";
    private static final String SKY_FS =
            "precision mediump float; uniform vec3 u_top; uniform vec3 u_horizon; varying float v_h;\n" +
            "void main() { float t = clamp(v_h * 1.6, 0.0, 1.0); gl_FragColor = vec4(mix(u_horizon, u_top, t), 1.0); }\n";

    private static final String VOL_VS =
            "uniform mat4 u_vp; attribute vec4 a_pos; void main() { gl_Position = u_vp * a_pos; }\n";
    private static final String VOL_FS =
            "precision mediump float; uniform vec4 u_color; void main() { gl_FragColor = u_color; }\n";
    private static final String QUAD_VS =
            "attribute vec4 a_pos; void main() { gl_Position = a_pos; }\n";

    private final World world;
    private ShadowVolumes shadows;
    private final boolean shadowsWanted;
    private boolean stencilOk;
    private Shader volShader, quadShader;
    private int vVp, vColor, qColor, quadVbo;
    private final CollisionWorld col;
    private final Input input;
    private final Listener listener;
    private WorldMesh mesh;
    public final Character player;
    private final Textures textures = new Textures();
    private final Frustum frustum = new Frustum();

    private Shader worldShader, skyShader;
    private int uVp, uModel, uSun, uEye, uTint, uUnlit, uFog, uFogColor, uAmb, uDay, uTex;
    private int sVp, sTop, sHorizon;
    private int cubeVbo, headVbo, skyVbo, skyVerts;

    private final float[] proj = new float[16], view = new float[16], vp = new float[16], model = new float[16];
    private final float[] tmp = new float[16], skyVp = new float[16], ident = new float[16];
    private int width = 1, height = 1;

    public float camYaw = 0f, camPitch = 0.35f, camDist = 16f;
    private float camX, camY, camZ;
    private long lastTime;
    private float fpsTimer; private int fpsFrames, lastBatches;
    private final float[] look = new float[3];
    private final CollisionWorld.IntList cand = new CollisionWorld.IntList();
    private final int[] hit = new int[1];
    private final float[] sun;
    private final float[] skyTop, skyHorizon, fogColor;

    public GameRenderer(World world, CollisionWorld col, WorldMesh mesh, ShadowVolumes shadows, Input input, Listener listener) {
        this.world = world; this.col = col; this.mesh = mesh; this.input = input; this.listener = listener;
        this.shadows = shadows;
        this.shadowsWanted = shadows != null;
        this.player = new Character(world, col);
        float[] s = { -0.45f, 0.8f, 0.4f };
        float l = (float) Math.sqrt(s[0] * s[0] + s[1] * s[1] + s[2] * s[2]);
        sun = new float[] { s[0] / l, s[1] / l, s[2] / l };
        float d = world.daylight;
        skyTop = new float[] { 0.25f * d + 0.02f, 0.52f * d + 0.03f, 0.92f * d + 0.08f };
        skyHorizon = new float[] { 0.72f * d + 0.05f, 0.84f * d + 0.06f, 0.96f * d + 0.12f };
        fogColor = world.fogColor != null ? world.fogColor : skyHorizon;
        Matrix.setIdentityM(ident, 0);
        camYaw = 0f;
    }

    @Override
    public void onSurfaceCreated(GL10 unused, EGLConfig config) {
        worldShader = new Shader(WORLD_VS, WORLD_FS, "a_pos", "a_nrm", "a_col", "a_uv");
        uVp = worldShader.u("u_vp"); uModel = worldShader.u("u_model"); uSun = worldShader.u("u_sun");
        uEye = worldShader.u("u_eye"); uTint = worldShader.u("u_tint"); uUnlit = worldShader.u("u_unlit");
        uFog = worldShader.u("u_fog"); uFogColor = worldShader.u("u_fogColor"); uAmb = worldShader.u("u_amb");
        uDay = worldShader.u("u_day"); uTex = worldShader.u("u_tex");
        skyShader = new Shader(SKY_VS, SKY_FS, "a_pos");
        sVp = skyShader.u("u_vp"); sTop = skyShader.u("u_top"); sHorizon = skyShader.u("u_horizon");
        textures.create();
        if (!mesh.hasCpuCopies()) {
            // context was lost after we dropped the CPU copies: rebuild them
            mesh = WorldMesh.build(world.parts);
        }
        mesh.upload();
        int[] st = new int[1];
        GLES20.glGetIntegerv(GLES20.GL_STENCIL_BITS, st, 0);
        stencilOk = shadowsWanted && st[0] >= 8;
        if (stencilOk) {
            if (!shadows.hasCpuCopies()) shadows = ShadowVolumes.build(world.parts, sun);
            shadows.upload();
            volShader = new Shader(VOL_VS, VOL_FS, "a_pos");
            vVp = volShader.u("u_vp"); vColor = volShader.u("u_color");
            quadShader = new Shader(QUAD_VS, VOL_FS, "a_pos");
            qColor = quadShader.u("u_color");
            float[] q = { -1, -1, 0, 1, 1, -1, 0, 1, 1, 1, 0, 1, -1, -1, 0, 1, 1, 1, 0, 1, -1, 1, 0, 1 };
            FloatBuffer qb = ByteBuffer.allocateDirect(q.length * 4).order(ByteOrder.nativeOrder()).asFloatBuffer();
            qb.put(q).flip();
            int[] id = new int[1];
            GLES20.glGenBuffers(1, id, 0);
            quadVbo = id[0];
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, quadVbo);
            GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, q.length * 4, qb, GLES20.GL_STATIC_DRAW);
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0);
        }
        cubeVbo = makeCube(false);
        headVbo = makeCube(true);
        makeSky();
        GLES20.glEnable(GLES20.GL_DEPTH_TEST);
        GLES20.glEnable(GLES20.GL_CULL_FACE);
        GLES20.glCullFace(GLES20.GL_BACK);
        GLES20.glFrontFace(GLES20.GL_CCW);
        lastTime = SystemClock.uptimeMillis();
    }

    public void releaseCpuMemory() { mesh.dropCpuCopies(); if (shadows != null) shadows.dropCpuCopies(); }

    public boolean shadowsActive() { return stencilOk; }

    @Override
    public void onSurfaceChanged(GL10 unused, int w, int h) {
        width = Math.max(1, w); height = Math.max(1, h);
        GLES20.glViewport(0, 0, width, height);
        float far = Math.max(2000f, world.fogEnd + 100f);
        Matrix.perspectiveM(proj, 0, 70f, (float) width / height, 0.5f, Math.min(far, 5000f));
        // infinite far plane: shadow volumes are extruded to infinity (w = 0) and must not be clipped
        proj[10] = -1f + 1e-6f;
        proj[14] = -2f * 0.5f;
    }

    @Override
    public void onDrawFrame(GL10 unused) {
        long now = SystemClock.uptimeMillis();
        float dt = Math.min(0.1f, (now - lastTime) / 1000f);
        lastTime = now;
        update(dt);
        render();
        fpsFrames++;
        fpsTimer += dt;
        if (fpsTimer >= 0.5f) {
            if (listener != null) listener.onStats(Math.round(fpsFrames / fpsTimer), lastBatches, player.dead);
            fpsFrames = 0; fpsTimer = 0;
        }
    }

    private void update(float dt) {
        input.take(look);
        camYaw += look[0];
        camPitch = Math.max(-1.2f, Math.min(1.35f, camPitch + look[1]));
        camDist = Math.max(0.5f, Math.min(80f, camDist / look[2]));
        float jx = input.joyX, jy = input.joyY;
        float fx = -(float) Math.sin(camYaw), fz = -(float) Math.cos(camYaw);
        float rx = (float) Math.cos(camYaw), rz = -(float) Math.sin(camYaw);
        float mx = rx * jx + fx * (-jy), mz = rz * jx + fz * (-jy);
        // fixed sub-steps keep the physics stable on slow devices
        int n = Math.max(1, (int) Math.ceil(dt / (1f / 60f)));
        for (int i = 0; i < n; i++) player.update(dt / n, mx, mz, input.jump);
        if (camDist < 1.0f && !player.dead) player.yaw = camYaw;
    }

    private void render() {
        // camera
        float tx = player.x, ty = player.y + 4.5f, tz = player.z;
        if (player.dead) { tx += player.debris[1][0]; ty += Math.max(-2f, player.debris[1][1]) * 0.3f; tz += player.debris[1][2]; }
        float cp = (float) Math.cos(camPitch), sp = (float) Math.sin(camPitch);
        float dx = (float) Math.sin(camYaw) * cp, dy = sp, dz = (float) Math.cos(camYaw) * cp;
        float dist = camDist;
        col.query(Math.min(tx, tx + dx * dist) - 1, Math.min(tz, tz + dz * dist) - 1,
                Math.max(tx, tx + dx * dist) + 1, Math.max(tz, tz + dz * dist) + 1, cand);
        float t = col.raycast(tx, ty, tz, dx, dy, dz, dist, cand, hit);
        if (t >= 0) dist = Math.max(0.4f, t - 0.6f);
        camX = tx + dx * dist; camY = ty + dy * dist; camZ = tz + dz * dist;
        Matrix.setLookAtM(view, 0, camX, camY, camZ, tx, ty, tz, 0, 1, 0);
        Matrix.multiplyMM(vp, 0, proj, 0, view, 0);
        frustum.set(vp);
        if (listener != null) {
            float hx = player.x, hy = player.y + 6.2f, hz = player.z;
            float cx = vp[0] * hx + vp[4] * hy + vp[8] * hz + vp[12];
            float cyy = vp[1] * hx + vp[5] * hy + vp[9] * hz + vp[13];
            float cw = vp[3] * hx + vp[7] * hy + vp[11] * hz + vp[15];
            boolean on = cw > 0.1f && !player.dead;
            float sx = on ? (cx / cw * 0.5f + 0.5f) * width : 0, sy = on ? (0.5f - cyy / cw * 0.5f) * height : 0;
            listener.onFrame(sx, sy, on, player.health);
        }

        GLES20.glClearColor(fogColor[0], fogColor[1], fogColor[2], 1f);
        GLES20.glClearStencil(0);
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT | GLES20.GL_DEPTH_BUFFER_BIT | GLES20.GL_STENCIL_BUFFER_BIT);

        // sky dome (rotation only)
        System.arraycopy(view, 0, tmp, 0, 16);
        tmp[12] = tmp[13] = tmp[14] = 0;
        Matrix.multiplyMM(skyVp, 0, proj, 0, tmp, 0);
        skyShader.use();
        GLES20.glUniformMatrix4fv(sVp, 1, false, skyVp, 0);
        GLES20.glUniform3fv(sTop, 1, skyTop, 0);
        GLES20.glUniform3fv(sHorizon, 1, skyHorizon, 0);
        GLES20.glDepthMask(false);
        GLES20.glDisable(GLES20.GL_DEPTH_TEST);
        GLES20.glDisable(GLES20.GL_CULL_FACE);
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, skyVbo);
        GLES20.glEnableVertexAttribArray(0);
        GLES20.glDisableVertexAttribArray(1);
        GLES20.glDisableVertexAttribArray(2);
        GLES20.glDisableVertexAttribArray(3);
        GLES20.glVertexAttribPointer(0, 3, GLES20.GL_FLOAT, false, 12, 0);
        GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, skyVerts);
        GLES20.glDepthMask(true);
        GLES20.glEnable(GLES20.GL_DEPTH_TEST);
        GLES20.glEnable(GLES20.GL_CULL_FACE);

        // world
        worldShader.use();
        GLES20.glUniformMatrix4fv(uVp, 1, false, vp, 0);
        GLES20.glUniformMatrix4fv(uModel, 1, false, ident, 0);
        GLES20.glUniform3fv(uSun, 1, sun, 0);
        GLES20.glUniform3f(uEye, camX, camY, camZ);
        GLES20.glUniform4f(uTint, 1, 1, 1, 1);
        GLES20.glUniform1f(uUnlit, 0);
        GLES20.glUniform2f(uFog, world.fogStart, world.fogEnd);
        GLES20.glUniform3fv(uFogColor, 1, fogColor, 0);
        float a = 0.45f;
        GLES20.glUniform3f(uAmb, a + 0.25f * world.ambientR, a + 0.25f * world.ambientG, a + 0.25f * world.ambientB);
        GLES20.glUniform1f(uDay, 0.55f + 0.45f * world.daylight);
        GLES20.glUniform1i(uTex, 0);
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
        int drawn = mesh.draw(mesh.opaque, frustum, textures.ids, uUnlit, camX, camY, camZ);

        boolean showChar = camDist >= 1.0f || player.dead;
        if (stencilOk) shadows.beginDynamic();
        if (showChar) drawCharacter();
        if (stencilOk) drawShadows();
        worldShader.use();

        GLES20.glEnable(GLES20.GL_BLEND);
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA);
        GLES20.glDepthMask(false);
        GLES20.glUniformMatrix4fv(uModel, 1, false, ident, 0);
        GLES20.glUniform4f(uTint, 1, 1, 1, 1);
        GLES20.glUniform1f(uUnlit, 0);
        drawn += mesh.draw(mesh.transparent, frustum, textures.ids, uUnlit, camX, camY, camZ);
        GLES20.glDepthMask(true);
        GLES20.glDisable(GLES20.GL_BLEND);
        lastBatches = drawn;
    }

    // ------------------------------------------------------------------ stencil shadows

    private void drawShadows() {
        // 1) volumes into the stencil only (z-fail: count where the volume is behind the scene)
        volShader.use();
        GLES20.glUniformMatrix4fv(vVp, 1, false, vp, 0);
        GLES20.glUniform4f(vColor, 0, 0, 0, 0);
        GLES20.glDisableVertexAttribArray(1);
        GLES20.glDisableVertexAttribArray(2);
        GLES20.glDisableVertexAttribArray(3);
        GLES20.glColorMask(false, false, false, false);
        GLES20.glDepthMask(false);
        GLES20.glDisable(GLES20.GL_CULL_FACE);
        GLES20.glEnable(GLES20.GL_STENCIL_TEST);
        GLES20.glStencilFunc(GLES20.GL_ALWAYS, 0, 0xFF);
        GLES20.glStencilOpSeparate(GLES20.GL_BACK, GLES20.GL_KEEP, GLES20.GL_INCR_WRAP, GLES20.GL_KEEP);
        GLES20.glStencilOpSeparate(GLES20.GL_FRONT, GLES20.GL_KEEP, GLES20.GL_DECR_WRAP, GLES20.GL_KEEP);
        shadows.draw(frustum);
        // 2) darken every pixel whose count is not zero
        GLES20.glColorMask(true, true, true, true);
        GLES20.glStencilFunc(GLES20.GL_NOTEQUAL, 0, 0xFF);
        GLES20.glStencilOp(GLES20.GL_KEEP, GLES20.GL_KEEP, GLES20.GL_KEEP);
        GLES20.glDisable(GLES20.GL_DEPTH_TEST);
        GLES20.glEnable(GLES20.GL_BLEND);
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA);
        quadShader.use();
        GLES20.glUniform4f(qColor, 0f, 0f, 0.02f, 0.38f * world.daylight);
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, quadVbo);
        GLES20.glEnableVertexAttribArray(0);
        GLES20.glVertexAttribPointer(0, 4, GLES20.GL_FLOAT, false, 16, 0);
        GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, 6);
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0);
        GLES20.glDisable(GLES20.GL_BLEND);
        GLES20.glDisable(GLES20.GL_STENCIL_TEST);
        GLES20.glEnable(GLES20.GL_DEPTH_TEST);
        GLES20.glDepthMask(true);
        GLES20.glEnable(GLES20.GL_CULL_FACE);
    }

    // ------------------------------------------------------------------ character

    // limb: size xyz, centre xyz (relative to feet, facing -Z), pivot y, colour
    private static final float[][] LIMBS = {
            { 2.0f, 2.0f, 1.0f, 0f, 3.0f, 0f, 3.0f },     // torso
            { 1.0f, 2.0f, 1.0f, -1.5f, 3.0f, 0f, 3.8f },  // left arm
            { 1.0f, 2.0f, 1.0f, 1.5f, 3.0f, 0f, 3.8f },   // right arm
            { 1.0f, 2.0f, 1.0f, -0.5f, 1.0f, 0f, 2.0f },  // left leg
            { 1.0f, 2.0f, 1.0f, 0.5f, 1.0f, 0f, 2.0f },   // right leg
            { 1.25f, 1.25f, 1.25f, 0f, 4.63f, 0f, 4.0f }, // head
    };
    private static final float[][] COLORS = {
            { 0.95f, 0.55f, 0.20f }, { 0.80f, 0.40f, 0.12f }, { 0.80f, 0.40f, 0.12f },
            { 0.22f, 0.28f, 0.45f }, { 0.22f, 0.28f, 0.45f }, { 0.97f, 0.80f, 0.64f },
    };

    private void drawCharacter() {
        Character c = player;
        float swing = (float) Math.sin(c.walkPhase) * 0.8f * c.walkAmount;
        float t = SystemClock.uptimeMillis() / 1000f;
        float idle = (float) Math.sin(t * 1.8f) * 0.06f * (1f - c.walkAmount);
        boolean air = !c.grounded && !c.dead;
        for (int i = 0; i < 6; i++) {
            float[] L = LIMBS[i];
            Matrix.setIdentityM(model, 0);
            Matrix.translateM(model, 0, c.x, c.y, c.z);
            if (c.dead) {
                float[] d = c.debris[i];
                Matrix.translateM(model, 0, d[0], d[1], d[2]);
            }
            Matrix.rotateM(model, 0, (float) Math.toDegrees(c.yaw), 0, 1, 0);
            // pivot rotation for limbs
            float angle = 0;
            if (i == 1) angle = air ? 165f : (float) Math.toDegrees(swing + idle);
            if (i == 2) angle = air ? 165f : (float) Math.toDegrees(-swing - idle);
            if (i == 3) angle = (float) Math.toDegrees(-swing);
            if (i == 4) angle = (float) Math.toDegrees(swing);
            Matrix.translateM(model, 0, L[3], L[6], L[5]);
            if (c.dead) {
                float tt = c.deathTime;
                float[] d = c.debris[i];
                Matrix.rotateM(model, 0, (float) Math.toDegrees(d[6] * tt), 1, 0, 0);
                Matrix.rotateM(model, 0, (float) Math.toDegrees(d[7] * tt), 0, 1, 0);
            }
            if (angle != 0) Matrix.rotateM(model, 0, angle, 1, 0, 0);
            if ((i == 1 || i == 2) && !c.dead) Matrix.rotateM(model, 0, (i == 1 ? 1 : -1) * (4f + 3f * c.walkAmount), 0, 0, 1);
            Matrix.translateM(model, 0, 0, L[4] - L[6], 0);
            Matrix.scaleM(model, 0, L[0], L[1], L[2]);
            if (stencilOk && !c.dead) shadows.addBox(model, sun);
            GLES20.glUniformMatrix4fv(uModel, 1, false, model, 0);
            float[] col = COLORS[i];
            GLES20.glUniform4f(uTint, col[0], col[1], col[2], 1f);
            boolean head = i == 5;
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, head ? textures.face : textures.ids[Materials.TEX_SMOOTH]);
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, head ? headVbo : cubeVbo);
            WorldMesh.bindAttribs();
            GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, 36);
        }
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0);
    }

    /** Unit cube in the world vertex format. For the head, the -Z (front) face shows the face texture. */
    private static int makeCube(boolean head) {
        float[][] faces = {
                // normal, then 4 corners (CCW from outside)
                { 1, 0, 0, 0.5f, -0.5f, 0.5f, 0.5f, -0.5f, -0.5f, 0.5f, 0.5f, -0.5f, 0.5f, 0.5f, 0.5f },
                { -1, 0, 0, -0.5f, -0.5f, -0.5f, -0.5f, -0.5f, 0.5f, -0.5f, 0.5f, 0.5f, -0.5f, 0.5f, -0.5f },
                { 0, 1, 0, -0.5f, 0.5f, 0.5f, 0.5f, 0.5f, 0.5f, 0.5f, 0.5f, -0.5f, -0.5f, 0.5f, -0.5f },
                { 0, -1, 0, -0.5f, -0.5f, -0.5f, 0.5f, -0.5f, -0.5f, 0.5f, -0.5f, 0.5f, -0.5f, -0.5f, 0.5f },
                { 0, 0, 1, -0.5f, -0.5f, 0.5f, 0.5f, -0.5f, 0.5f, 0.5f, 0.5f, 0.5f, -0.5f, 0.5f, 0.5f },
                { 0, 0, -1, 0.5f, -0.5f, -0.5f, -0.5f, -0.5f, -0.5f, -0.5f, 0.5f, -0.5f, 0.5f, 0.5f, -0.5f },
        };
        float[][] uv = { { 0, 1 }, { 1, 1 }, { 1, 0 }, { 0, 0 } };
        int[] order = { 0, 1, 2, 0, 2, 3 };
        ByteBuffer bb = ByteBuffer.allocateDirect(36 * WorldMesh.STRIDE).order(ByteOrder.nativeOrder());
        for (int f = 0; f < 6; f++) {
            float[] F = faces[f];
            boolean front = f == 5;
            for (int k : order) {
                bb.putFloat(F[3 + k * 3]).putFloat(F[4 + k * 3]).putFloat(F[5 + k * 3]);
                bb.put((byte) (F[0] * 127)).put((byte) (F[1] * 127)).put((byte) (F[2] * 127)).put((byte) 0);
                bb.put((byte) 255).put((byte) 255).put((byte) 255).put((byte) 255);
                if (head) {
                    if (front) bb.putFloat(uv[k][0]).putFloat(uv[k][1]);
                    else bb.putFloat(0.004f).putFloat(0.004f);
                } else {
                    bb.putFloat(uv[k][0]).putFloat(uv[k][1]);
                }
            }
        }
        bb.flip();
        int[] id = new int[1];
        GLES20.glGenBuffers(1, id, 0);
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, id[0]);
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, 36 * WorldMesh.STRIDE, bb, GLES20.GL_STATIC_DRAW);
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0);
        return id[0];
    }

    private void makeSky() {
        int seg = 16, rings = 8;
        FloatBuffer fb = ByteBuffer.allocateDirect(seg * rings * 6 * 12).order(ByteOrder.nativeOrder()).asFloatBuffer();
        int n = 0;
        for (int r = 0; r < rings; r++) {
            double t0 = Math.PI * r / rings, t1 = Math.PI * (r + 1) / rings;
            for (int i = 0; i < seg; i++) {
                double a0 = 2 * Math.PI * i / seg, a1 = 2 * Math.PI * (i + 1) / seg;
                float[][] q = { sph(t0, a0), sph(t0, a1), sph(t1, a1), sph(t1, a0) };
                int[] ord = { 0, 1, 2, 0, 2, 3 };
                for (int k : ord) { fb.put(q[k]); n++; }
            }
        }
        fb.flip();
        int[] id = new int[1];
        GLES20.glGenBuffers(1, id, 0);
        skyVbo = id[0];
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, skyVbo);
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, n * 12, fb, GLES20.GL_STATIC_DRAW);
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0);
        skyVerts = n;
    }

    private static float[] sph(double t, double a) {
        return new float[] { (float) (Math.sin(t) * Math.cos(a)) * 10f, (float) Math.cos(t) * 10f, (float) (Math.sin(t) * Math.sin(a)) * 10f };
    }

    public void resetCharacter() { player.kill(); }
}
