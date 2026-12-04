package com.brickplay.game;

import android.opengl.GLES20;
import android.opengl.GLSurfaceView;
import android.opengl.Matrix;
import android.os.SystemClock;

import com.brickplay.render.DynamicShadows;
import com.brickplay.render.Frustum;
import com.brickplay.render.Shader;
import com.brickplay.render.ShadowVolumes;
import com.brickplay.render.Textures;
import com.brickplay.render.WorldMesh;
import com.brickplay.script.ScriptEngine;
import com.brickplay.world.CollisionWorld;
import com.brickplay.world.Materials;
import com.brickplay.world.Part;
import com.brickplay.world.World;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.ArrayList;

import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.opengles.GL10;

/** Owns the GL state, runs the simulation (and scripts) each frame and draws it. */
public final class GameRenderer implements GLSurfaceView.Renderer {
    public interface Listener {
        void onStats(int fps, int batches, boolean dead);
        /** Every frame: the head's screen position in pixels (onScreen false if behind the camera) and health 0..100. */
        void onFrame(float headX, float headY, boolean onScreen, float health);
    }

    // Lighting: sun diffuse + sky ambient per vertex, plastic shine (Blinn-Phong) per pixel.
    private static final String WORLD_VS =
            "uniform mat4 u_vp; uniform mat4 u_model; uniform mediump vec3 u_sun; uniform vec3 u_eye;\n" +
            "uniform vec4 u_tint; uniform float u_unlit; uniform vec2 u_fog; uniform vec3 u_amb; uniform float u_day;\n" +
            "attribute vec3 a_pos; attribute vec3 a_nrm; attribute vec4 a_col; attribute vec2 a_uv;\n" +
            "varying vec4 v_col; varying vec2 v_uv; varying float v_fog; varying vec3 v_n; varying vec3 v_view; varying float v_lit;\n" +
            "void main() {\n" +
            "  vec4 wp = u_model * vec4(a_pos, 1.0);\n" +
            "  vec3 n = normalize((u_model * vec4(a_nrm, 0.0)).xyz);\n" +
            "  float diff = max(dot(n, u_sun), 0.0);\n" +
            "  float sky = 0.5 + 0.5 * n.y;\n" +
            "  vec3 light = (u_amb * (0.55 + 0.45 * sky) + vec3(0.62 * diff)) * u_day;\n" +
            "  light = mix(light, vec3(1.0), u_unlit);\n" +
            "  v_col = vec4(a_col.rgb * u_tint.rgb * light, a_col.a * u_tint.a);\n" +
            "  v_uv = a_uv;\n" +
            "  v_n = n;\n" +
            "  vec3 eye = u_eye - wp.xyz;\n" +
            // scaled down so the fragment shader can square it at low precision: |eye| up to 5000 studs stays
            // under 16384 when squared (a medium-precision float overflowed beyond ~250 studs: flashing pixels)
            "  v_view = eye * (1.0 / 48.0);\n" +
            "  v_lit = smoothstep(0.0, 0.15, diff) * u_day * (1.0 - u_unlit);\n" +
            "  float d = length(eye);\n" +
            "  v_fog = clamp((d - u_fog.x) / (u_fog.y - u_fog.x), 0.0, 1.0) * (1.0 - u_unlit * 0.5);\n" +
            "  gl_Position = u_vp * wp;\n" +
            "}\n";
    private static final String WORLD_FS =
            // full precision where the GPU has it (texture coordinates of big parts need it too)
            "#ifdef GL_FRAGMENT_PRECISION_HIGH\nprecision highp float;\n#else\nprecision mediump float;\n#endif\n" +
            "uniform sampler2D u_tex; uniform vec3 u_fogColor; uniform mediump vec3 u_sun; uniform float u_shine; uniform float u_shadowK;\n" +
            "varying vec4 v_col; varying vec2 v_uv; varying float v_fog; varying vec3 v_n; varying vec3 v_view; varying float v_lit;\n" +
            "void main() {\n" +
            "  vec3 c = texture2D(u_tex, v_uv).rgb * 1.25 * v_col.rgb;\n" +
            "  vec3 e = v_view * inversesqrt(max(dot(v_view, v_view), 1e-4));\n" +
            "  vec3 h = e + u_sun;\n" +
            "  h *= inversesqrt(max(dot(h, h), 1e-4));\n" +
            "  float s = clamp(dot(normalize(v_n), h), 0.0, 1.0);\n" +
            "  s *= s; s *= s; s *= s; s *= s; s *= s; s *= s;\n" + // ^64: a small highlight, not a glare
            "  c += vec3(0.16 * s * v_lit * u_shine);\n" +
            "  float a = u_shadowK < 0.0 ? v_col.a : 1.0 - u_shadowK * v_lit * (1.0 - v_fog);\n" +
            "  gl_FragColor = vec4(mix(c, u_fogColor, v_fog), a);\n" +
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
    private final DynamicShadows dynShadows = new DynamicShadows();
    private final boolean shadowsWanted;
    /** Framebuffer alpha holds each pixel's sunlight, so shadows only take away sunlight. */
    private boolean alphaShadows;
    private boolean stencilOk;
    private Shader volShader, quadShader;
    private int vVp, vColor, qColor, quadVbo;
    private final CollisionWorld col;
    private final Input input;
    private final Listener listener;
    private final ScriptEngine engine;
    private boolean scriptsStarted;
    private WorldMesh mesh;
    public final Character player;
    private final Textures textures = new Textures();
    private final Frustum frustum = new Frustum();

    private Shader worldShader, skyShader;
    private int uVp, uModel, uSun, uEye, uTint, uUnlit, uFog, uFogColor, uAmb, uDay, uTex, uShine, uSunF, uShadowK;
    private int sVp, sTop, sHorizon;
    private int cubeVbo, headVbo, headVerts, skyVbo, skyVerts, torsoBevelVbo, limbBevelVbo, bevelVerts;
    private final Anim2007 anim = new Anim2007();
    private Sfx sfx;

    public void setSfx(Sfx s) { sfx = s; }

    private final float[] proj = new float[16], view = new float[16], vp = new float[16], model = new float[16];
    private final float[] tmp = new float[16], skyVp = new float[16], ident = new float[16], invVp = new float[16];
    private int width = 1, height = 1;

    /** Classic camera: drag to orbit, pinch to zoom from first person out to 400 studs. */
    public float camYaw = 0f, camPitch = 0.3f, camDist = 14f;
    private float camX, camY, camZ;
    private long lastTime;
    private float fpsTimer; private int fpsFrames, lastBatches;
    private final float[] look = new float[5];
    private final CollisionWorld.IntList cand = new CollisionWorld.IntList();
    private final int[] hit = new int[1];
    private final float[] sun;
    private final float[] skyTop = new float[3], skyHorizon = new float[3];
    private float[] fogColor;

    public GameRenderer(World world, CollisionWorld col, WorldMesh mesh, ShadowVolumes shadows, Character player,
                        ScriptEngine engine, Input input, Listener listener) {
        this.world = world; this.col = col; this.mesh = mesh; this.input = input; this.listener = listener;
        this.shadows = shadows;
        this.shadowsWanted = shadows != null;
        this.player = player;
        this.engine = engine;
        float[] s = { -0.45f, 0.8f, 0.4f };
        float l = (float) Math.sqrt(s[0] * s[0] + s[1] * s[1] + s[2] * s[2]);
        sun = new float[] { s[0] / l, s[1] / l, s[2] / l };
        skyColours();
        Matrix.setIdentityM(ident, 0);
    }

    private void skyColours() {
        float d = world.daylight;
        skyTop[0] = 0.25f * d + 0.02f; skyTop[1] = 0.52f * d + 0.03f; skyTop[2] = 0.92f * d + 0.08f;
        skyHorizon[0] = 0.72f * d + 0.05f; skyHorizon[1] = 0.84f * d + 0.06f; skyHorizon[2] = 0.96f * d + 0.12f;
        fogColor = world.fogColor != null ? world.fogColor : skyHorizon;
    }

    @Override
    public void onSurfaceCreated(GL10 unused, EGLConfig config) {
        worldShader = new Shader(WORLD_VS, WORLD_FS, "a_pos", "a_nrm", "a_col", "a_uv");
        uVp = worldShader.u("u_vp"); uModel = worldShader.u("u_model"); uSun = worldShader.u("u_sun");
        uEye = worldShader.u("u_eye"); uTint = worldShader.u("u_tint"); uUnlit = worldShader.u("u_unlit");
        uFog = worldShader.u("u_fog"); uFogColor = worldShader.u("u_fogColor"); uAmb = worldShader.u("u_amb");
        uDay = worldShader.u("u_day"); uTex = worldShader.u("u_tex"); uShine = worldShader.u("u_shine");
        uShadowK = worldShader.u("u_shadowK");
        skyShader = new Shader(SKY_VS, SKY_FS, "a_pos");
        sVp = skyShader.u("u_vp"); sTop = skyShader.u("u_top"); sHorizon = skyShader.u("u_horizon");
        textures.create();
        if (!mesh.hasCpuCopies()) mesh = WorldMesh.build(world.parts); // context lost after the CPU copies were dropped
        mesh.upload();
        // per-part meshes of dynamic parts belonged to the old context
        for (Part p : world.parts) { p.gl = null; p.glLook = -1; }
        int[] st = new int[1];
        GLES20.glGetIntegerv(GLES20.GL_STENCIL_BITS, st, 0);
        stencilOk = shadowsWanted && st[0] >= 8;
        int[] ab = new int[1];
        GLES20.glGetIntegerv(GLES20.GL_ALPHA_BITS, ab, 0);
        alphaShadows = ab[0] >= 8;
        if (stencilOk) {
            if (!shadows.hasCpuCopies()) shadows = ShadowVolumes.build(world.parts, sun);
            shadows.upload();
            for (Part p : world.parts) if (p.dynamic) shadows.hide(p);
            dynShadows.create();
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
        cubeVbo = makeCube();
        torsoBevelVbo = makeBevelBox(2f, 2f, 1f);
        limbBevelVbo = makeBevelBox(1f, 2f, 1f);
        makeHead();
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
        Matrix.perspectiveM(proj, 0, 65f, (float) width / height, 0.5f, Math.min(far, 5000f));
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
        camPitch = Math.max(-1.4f, Math.min(1.4f, camPitch + look[1]));
        camDist = Math.max(0.5f, Math.min(400f, camDist / look[2]));
        if (look[3] >= 0) click(look[3], look[4]);
        float jx = input.joyX, jy = input.joyY;
        float fx = -(float) Math.sin(camYaw), fz = -(float) Math.cos(camYaw);
        float rx = (float) Math.cos(camYaw), rz = -(float) Math.sin(camYaw);
        float mx = rx * jx + fx * (-jy), mz = rz * jx + fz * (-jy);

        for (Part p : world.parts) if (p.dynamic) p.savePrev();
        if (engine != null) {
            if (!scriptsStarted) { scriptsStarted = true; engine.start(); }
            engine.step(dt);
            if (engine.collisionDirty) { engine.collisionDirty = false; col.rebuildDynamic(); }
            if (engine.lightingDirty) { engine.lightingDirty = false; skyColours(); }
        }
        player.carry();
        player.beginFrame();
        // fixed sub-steps keep the physics stable on slow devices
        int n = Math.max(1, (int) Math.ceil(dt / (1f / 60f)));
        for (int i = 0; i < n; i++) player.update(dt / n, mx, mz, input.jump);
        if (engine != null) {
            engine.touches(player.touching);
            if (engine.collisionDirty) { engine.collisionDirty = false; col.rebuildDynamic(); }
        }
        if (camDist < 1.0f && !player.dead) player.yaw = camYaw;
        anim.update(dt, player.pose, player.era == Character.ERA_2006, player.dead);
        if (sfx != null) sfx.character(player); else player.events = 0;
    }

    /** Tap on the 3D view: find the part under the finger for click detectors. */
    private void click(float sx, float sy) {
        if (engine == null) return;
        float nx = sx / width * 2 - 1, ny = 1 - sy / height * 2;
        if (!Matrix.invertM(invVp, 0, vp, 0)) return;
        float[] a = { nx, ny, -1, 1 }, b = { nx, ny, 0.5f, 1 }, wa = new float[4], wb = new float[4];
        Matrix.multiplyMV(wa, 0, invVp, 0, a, 0);
        Matrix.multiplyMV(wb, 0, invVp, 0, b, 0);
        float ox = wa[0] / wa[3], oy = wa[1] / wa[3], oz = wa[2] / wa[3];
        float dx = wb[0] / wb[3] - ox, dy = wb[1] / wb[3] - oy, dz = wb[2] / wb[3] - oz;
        float l = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
        dx /= l; dy /= l; dz /= l;
        float range = 32f + camDist;
        col.query(Math.min(ox, ox + dx * range) - 1, Math.min(oz, oz + dz * range) - 1,
                Math.max(ox, ox + dx * range) + 1, Math.max(oz, oz + dz * range) + 1, cand);
        float t = col.raycast(ox, oy, oz, dx, dy, dz, range, cand, hit);
        if (t >= 0) engine.clicked(world.parts.get(col.partOf(hit[0])));
    }

    private void render() {
        // camera: follows the head, pulled in front of walls
        float tx = player.x, ty = player.y + 4.5f, tz = player.z;
        if (player.dead) { tx += player.debris[0][0]; ty += Math.max(-2f, player.debris[0][1]) * 0.3f; tz += player.debris[0][2]; }
        float cp = (float) Math.cos(camPitch), sp = (float) Math.sin(camPitch);
        float dx = (float) Math.sin(camYaw) * cp, dy = sp, dz = (float) Math.cos(camYaw) * cp;
        float dist = camDist;
        col.query(Math.min(tx, tx + dx * dist) - 1, Math.min(tz, tz + dz * dist) - 1,
                Math.max(tx, tx + dx * dist) + 1, Math.max(tz, tz + dz * dist) + 1, cand);
        float t = col.raycast(tx, ty, tz, dx, dy, dz, dist, cand, hit);
        if (t >= 0) dist = Math.max(0.4f, t - 0.6f);
        camX = tx + dx * dist; camY = ty + dy * dist; camZ = tz + dz * dist;
        if (engine != null) {
            engine.camera[0] = camX; engine.camera[1] = camY; engine.camera[2] = camZ;
            engine.camera[3] = -dx; engine.camera[4] = -dy; engine.camera[5] = -dz;
        }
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
            listener.onFrame(sx, sy, on, player.dead ? 0 : player.health / player.maxHealth * 100f);
        }

        // parts that just became dynamic leave the baked meshes
        if (engine != null && !engine.newlyDynamic.isEmpty()) {
            for (Part p : engine.newlyDynamic) {
                mesh.hide(p);
                if (stencilOk) shadows.hide(p);
            }
            engine.newlyDynamic.clear();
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
        GLES20.glUniform1f(uShadowK, alphaShadows && stencilOk ? SHADOW_K * world.daylight : -1f);
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
        int drawn = mesh.draw(mesh.opaque, frustum, textures.ids, uUnlit, uShine, camX, camY, camZ);
        drawn += drawDynamicParts(false);

        boolean showChar = camDist >= 1.0f || player.dead;
        if (showChar) drawCharacter();
        if (stencilOk) drawShadows(showChar);
        worldShader.use();
        GLES20.glUniform1f(uShadowK, -1f);

        GLES20.glEnable(GLES20.GL_BLEND);
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA);
        GLES20.glDepthMask(false);
        GLES20.glUniformMatrix4fv(uModel, 1, false, ident, 0);
        GLES20.glUniform4f(uTint, 1, 1, 1, 1);
        GLES20.glUniform1f(uUnlit, 0);
        drawn += mesh.draw(mesh.transparent, frustum, textures.ids, uUnlit, uShine, camX, camY, camZ);
        drawn += drawDynamicParts(true);
        GLES20.glDepthMask(true);
        GLES20.glDisable(GLES20.GL_BLEND);
        if (alphaShadows) {
            GLES20.glColorMask(false, false, false, true);
            GLES20.glClearColor(0, 0, 0, 1);
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);
            GLES20.glColorMask(true, true, true, true);
        }
        lastBatches = drawn;
    }

    // ------------------------------------------------------------------ parts moved / made by scripts

    private final ArrayList<Part> dynList = new ArrayList<Part>();

    private void partMatrix(Part p, float[] m) {
        // column-major from the row-major rotation
        m[0] = p.rot[0]; m[1] = p.rot[3]; m[2] = p.rot[6]; m[3] = 0;
        m[4] = p.rot[1]; m[5] = p.rot[4]; m[6] = p.rot[7]; m[7] = 0;
        m[8] = p.rot[2]; m[9] = p.rot[5]; m[10] = p.rot[8]; m[11] = 0;
        m[12] = p.px; m[13] = p.py; m[14] = p.pz; m[15] = 1;
    }

    private int drawDynamicParts(boolean transparentPass) {
        if (engine == null) return 0;
        int drawn = 0;
        dynList.clear();
        for (Part p : world.parts) if (p.dynamic && !p.removed && p.visible) dynList.add(p);
        if (dynList.isEmpty()) return 0;
        for (Part p : dynList) {
            if (p.glLook != p.look || p.gl == null) {
                if (p.gl != null) ((WorldMesh) p.gl).release();
                WorldMesh m = WorldMesh.buildLocal(p);
                m.upload();
                m.dropCpuCopies();
                p.gl = m;
                p.glLook = p.look;
            }
            float r = p.radius();
            if (!frustum.visible(p.px - r, p.py - r, p.pz - r, p.px + r, p.py + r, p.pz + r)) continue;
            partMatrix(p, model);
            GLES20.glUniformMatrix4fv(uModel, 1, false, model, 0);
            WorldMesh m = (WorldMesh) p.gl;
            drawn += m.draw(transparentPass ? m.transparent : m.opaque, null, textures.ids, uUnlit, uShine, camX, camY, camZ);
        }
        GLES20.glUniformMatrix4fv(uModel, 1, false, ident, 0);
        GLES20.glUniform1f(uUnlit, 0);
        return drawn;
    }

    // ------------------------------------------------------------------ stencil shadows

    private static final float SHADOW_K = 0.38f;

    private void drawShadows(boolean showChar) {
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
        // volumes pushed a little deeper, so their caps never flicker against the surfaces they start from
        // (the occasional flashing on phones with a shallow depth buffer)
        GLES20.glEnable(GLES20.GL_POLYGON_OFFSET_FILL);
        GLES20.glPolygonOffset(1.5f, 6f);
        shadows.draw(frustum);
        // moving things: extruded on the GPU, one matrix each
        dynShadows.begin(vp, sun);
        if (showChar && !player.dead) {
            for (int i = 0; i < 6; i++) {
                limbMatrix(i, model, true);
                float[] L = LIMBS[i];
                dynShadows.draw(i == Character.HEAD ? Part.CYLINDER_Y : Part.BLOCK, model, L[0], L[1], L[2]);
            }
        }
        for (Part p : dynList) {
            if (p.alpha < 0.5f) continue;
            partMatrix(p, model);
            Matrix.scaleM(model, 0, p.vsx, p.vsy, p.vsz);
            dynShadows.draw(p.visualShape, model, p.vsx, p.vsy, p.vsz);
        }
        dynShadows.end();
        GLES20.glDisable(GLES20.GL_POLYGON_OFFSET_FILL);
        // 2) darken every pixel whose count is not zero
        GLES20.glColorMask(true, true, true, true);
        GLES20.glStencilFunc(GLES20.GL_NOTEQUAL, 0, 0xFF);
        GLES20.glStencilOp(GLES20.GL_KEEP, GLES20.GL_KEEP, GLES20.GL_KEEP);
        GLES20.glDisable(GLES20.GL_DEPTH_TEST);
        GLES20.glEnable(GLES20.GL_BLEND);
        quadShader.use();
        if (alphaShadows) {
            // colour *= destination alpha (1 - k * sunlight): faces turned from the sun are left alone
            GLES20.glBlendFunc(GLES20.GL_ZERO, GLES20.GL_DST_ALPHA);
            GLES20.glUniform4f(qColor, 0f, 0f, 0f, 1f);
        } else {
            GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA);
            GLES20.glUniform4f(qColor, 0f, 0f, 0.02f, SHADOW_K * world.daylight);
        }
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

    // limb: size xyz, centre xyz (relative to feet, facing -Z), pivot y
    private static final float[][] LIMBS = {
            { 2.0f, 2.0f, 1.0f, 0f, 3.0f, 0f, 3.0f },     // torso
            { 1.0f, 2.0f, 1.0f, -1.5f, 3.0f, 0f, 3.8f },  // left arm
            { 1.0f, 2.0f, 1.0f, 1.5f, 3.0f, 0f, 3.8f },   // right arm
            { 1.0f, 2.0f, 1.0f, -0.5f, 1.0f, 0f, 2.0f },  // left leg
            { 1.0f, 2.0f, 1.0f, 0.5f, 1.0f, 0f, 2.0f },   // right leg
            { 1.25f, 1.25f, 1.25f, 0f, 4.63f, 0f, 4.0f }, // head
    };

    /** The 2007 animation (Anim2007) on the classic figure, with the physics' sink into the ground and landing tip. */
    private void limbMatrix(int i, float[] m, boolean scale) {
        Character c = player;
        float[] L = LIMBS[i];
        Matrix.setIdentityM(m, 0);
        Matrix.translateM(m, 0, c.x, c.y + (c.dead ? 0 : c.sinkY), c.z);
        if (c.dead) {
            float[] d = c.debris[i];
            Matrix.translateM(m, 0, d[0], d[1], d[2]);
        }
        Matrix.rotateM(m, 0, (float) Math.toDegrees(c.yaw), 0, 1, 0);
        if (!c.dead && c.tiltDeg != 0) Matrix.rotateM(m, 0, -c.tiltDeg, 1, 0, 0);
        float angle = 0;
        if (i >= 1 && i <= 4) angle = (float) Math.toDegrees(anim.angle[i - 1]);
        Matrix.translateM(m, 0, L[3], L[6], L[5]);
        if (c.dead) {
            float tt = c.deathTime;
            float[] d = c.debris[i];
            Matrix.rotateM(m, 0, (float) Math.toDegrees(d[6] * tt), 1, 0, 0);
            Matrix.rotateM(m, 0, (float) Math.toDegrees(d[7] * tt), 0, 1, 0);
        }
        if (angle != 0) Matrix.rotateM(m, 0, angle, 1, 0, 0);
        Matrix.translateM(m, 0, 0, L[4] - L[6], 0);
        if (scale) Matrix.scaleM(m, 0, L[0], L[1], L[2]);
    }

    private void drawCharacter() {
        Character c = player;
        GLES20.glUniform1f(uShine, 0.8f);
        for (int i = 0; i < 6; i++) {
            boolean head = i == Character.HEAD;
            // the body and limbs are bevelled boxes in their real size; the head is scaled from a unit mesh
            limbMatrix(i, model, head);
            GLES20.glUniformMatrix4fv(uModel, 1, false, model, 0);
            float[] col = c.colors[i];
            GLES20.glUniform4f(uTint, col[0], col[1], col[2], 1f);
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, head ? textures.face : textures.ids[Materials.TEX_SMOOTH]);
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, head ? headVbo : i == Character.TORSO ? torsoBevelVbo : limbBevelVbo);
            WorldMesh.bindAttribs();
            GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, head ? headVerts : bevelVerts);
        }
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0);
        GLES20.glUniformMatrix4fv(uModel, 1, false, ident, 0);
        GLES20.glUniform4f(uTint, 1, 1, 1, 1);
    }

    /** Unit cube in the world vertex format. */
    private static int makeCube() {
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
            for (int k : order) {
                bb.putFloat(F[3 + k * 3]).putFloat(F[4 + k * 3]).putFloat(F[5 + k * 3]);
                bb.put((byte) (F[0] * 127)).put((byte) (F[1] * 127)).put((byte) (F[2] * 127)).put((byte) 0);
                bb.put((byte) 255).put((byte) 255).put((byte) 255).put((byte) 255);
                bb.putFloat(uv[k][0]).putFloat(uv[k][1]);
            }
        }
        bb.flip();
        return upload(bb, 36);
    }

    /**
     * A box of the given size with its edges and corners cut off (a 0.08-stud chamfer), as the old figures'
     * limbs looked: flat faces, slanted edge strips and corner triangles, each flat-shaded.
     */
    private int makeBevelBox(float sx, float sy, float sz) {
        float b = 0.08f;
        float[] h = { sx / 2, sy / 2, sz / 2 };
        ArrayList<float[]> tris = new ArrayList<float[]>(); // 3 points + normal = 12 floats
        // faces
        for (int a = 0; a < 3; a++)
            for (int sg = -1; sg <= 1; sg += 2) {
                int u = (a + 1) % 3, v = (a + 2) % 3;
                float[][] q = new float[4][];
                int[][] su = { { -1, -1 }, { 1, -1 }, { 1, 1 }, { -1, 1 } };
                for (int k = 0; k < 4; k++) {
                    float[] p = new float[3];
                    p[a] = sg * h[a]; p[u] = su[k][0] * (h[u] - b); p[v] = su[k][1] * (h[v] - b);
                    q[k] = p;
                }
                float[] nrm = new float[3]; nrm[a] = sg;
                quad(tris, q, nrm);
            }
        // edges: between face (a, sa) and face (c, sc), running along the third axis
        for (int a = 0; a < 3; a++)
            for (int c2 = a + 1; c2 < 3; c2++) {
                int r = 3 - a - c2;
                for (int sa = -1; sa <= 1; sa += 2)
                    for (int sc = -1; sc <= 1; sc += 2) {
                        float[][] q = new float[4][];
                        for (int k = 0; k < 4; k++) {
                            float[] p = new float[3];
                            boolean onA = k < 2;
                            float along = (k == 0 || k == 3) ? -(h[r] - b) : (h[r] - b);
                            p[r] = along;
                            p[a] = onA ? sa * h[a] : sa * (h[a] - b);
                            p[c2] = onA ? sc * (h[c2] - b) : sc * h[c2];
                            q[k] = p;
                        }
                        float[] nrm = new float[3]; nrm[a] = sa * 0.7071f; nrm[c2] = sc * 0.7071f;
                        quad(tris, q, nrm);
                    }
            }
        // corners
        for (int sx2 = -1; sx2 <= 1; sx2 += 2)
            for (int sy2 = -1; sy2 <= 1; sy2 += 2)
                for (int sz2 = -1; sz2 <= 1; sz2 += 2) {
                    float[] sgn = { sx2, sy2, sz2 };
                    float[][] t = new float[3][];
                    for (int a = 0; a < 3; a++) {
                        float[] p = new float[3];
                        for (int k = 0; k < 3; k++) p[k] = sgn[k] * (k == a ? h[k] : h[k] - b);
                        t[a] = p;
                    }
                    float[] nrm = { sx2 * 0.57735f, sy2 * 0.57735f, sz2 * 0.57735f };
                    tri(tris, t[0], t[1], t[2], nrm);
                }
        bevelVerts = tris.size() * 3;
        ByteBuffer bb = ByteBuffer.allocateDirect(bevelVerts * WorldMesh.STRIDE).order(ByteOrder.nativeOrder());
        for (float[] t : tris) {
            for (int k = 0; k < 3; k++) {
                bb.putFloat(t[k * 3]).putFloat(t[k * 3 + 1]).putFloat(t[k * 3 + 2]);
                bb.put((byte) Math.round(t[9] * 127)).put((byte) Math.round(t[10] * 127)).put((byte) Math.round(t[11] * 127)).put((byte) 0);
                bb.put((byte) 255).put((byte) 255).put((byte) 255).put((byte) 255);
                bb.putFloat(0.5f).putFloat(0.5f);
            }
        }
        bb.flip();
        return upload(bb, bevelVerts);
    }

    private static void quad(ArrayList<float[]> out, float[][] q, float[] n) {
        tri(out, q[0], q[1], q[2], n);
        tri(out, q[0], q[2], q[3], n);
    }

    /** Adds a triangle wound counter-clockwise when seen from the side its normal points to. */
    private static void tri(ArrayList<float[]> out, float[] a, float[] b, float[] c, float[] n) {
        float ux = b[0] - a[0], uy = b[1] - a[1], uz = b[2] - a[2], vx = c[0] - a[0], vy = c[1] - a[1], vz = c[2] - a[2];
        float cx = uy * vz - uz * vy, cy = uz * vx - ux * vz, cz = ux * vy - uy * vx;
        if (cx * n[0] + cy * n[1] + cz * n[2] < 0) { float[] t = b; b = c; c = t; }
        out.add(new float[] { a[0], a[1], a[2], b[0], b[1], b[2], c[0], c[1], c[2], n[0], n[1], n[2] });
    }

    /**
     * The classic rounded head: an upright cylinder with softly rounded top and bottom rims, in a unit box.
     * The face is projected flat onto the front (-Z) half; elsewhere it samples the texture's plain-skin corner.
     */
    private void makeHead() {
        int seg = 28;
        // profile (radius, height, normal r, normal y), bottom to top
        ArrayList<float[]> prof = new ArrayList<float[]>();
        prof.add(new float[] { 0f, -0.5f, 0, -1 });
        float rr = 0.16f;
        for (int k = 0; k <= 4; k++) {
            double a = -Math.PI / 2 + (Math.PI / 2) * k / 4;
            prof.add(new float[] { 0.5f - rr + rr * (float) Math.cos(a), -0.5f + rr + rr * (float) Math.sin(a), (float) Math.cos(a), (float) Math.sin(a) });
        }
        for (int k = 0; k <= 4; k++) {
            double a = (Math.PI / 2) * k / 4;
            prof.add(new float[] { 0.5f - rr + rr * (float) Math.cos(a), 0.5f - rr + rr * (float) Math.sin(a), (float) Math.cos(a), (float) Math.sin(a) });
        }
        prof.add(new float[] { 0f, 0.5f, 0, 1 });
        int rings = prof.size() - 1;
        headVerts = seg * rings * 6;
        ByteBuffer bb = ByteBuffer.allocateDirect(headVerts * WorldMesh.STRIDE).order(ByteOrder.nativeOrder());
        for (int r = 0; r < rings; r++) {
            float[] p0 = prof.get(r), p1 = prof.get(r + 1);
            for (int s = 0; s < seg; s++) {
                double a0 = 2 * Math.PI * s / seg, a1 = 2 * Math.PI * (s + 1) / seg;
                // the front half (z < 0) gets the face projected flat onto it, the back half plain skin: decided per
                // quad, so no triangle mixes the two (that smeared a squashed copy of the face onto the sides)
                boolean front = Math.sin((a0 + a1) / 2) < 0;
                float[][] q = { headVert(p0, a0, front), headVert(p0, a1, front), headVert(p1, a1, front), headVert(p1, a0, front) };
                int[] ord = { 0, 2, 1, 0, 3, 2 };
                for (int k : ord) {
                    float[] v = q[k];
                    bb.putFloat(v[0]).putFloat(v[1]).putFloat(v[2]);
                    bb.put((byte) Math.round(v[3] * 127)).put((byte) Math.round(v[4] * 127)).put((byte) Math.round(v[5] * 127)).put((byte) 0);
                    bb.put((byte) 255).put((byte) 255).put((byte) 255).put((byte) 255);
                    bb.putFloat(v[6]).putFloat(v[7]);
                }
            }
        }
        bb.flip();
        headVbo = upload(bb, headVerts);
    }

    private static float[] headVert(float[] p, double a, boolean front) {
        float c = (float) Math.cos(a), s = (float) Math.sin(a);
        float x = p[0] * c, z = p[0] * s, y = p[1];
        float nx = p[2] * c, nz = p[2] * s, ny = p[3];
        float u, v;
        if (front) {
            // flat projection of the face onto the front, stretched a little so it wraps the curve
            u = Math.max(0.01f, Math.min(0.99f, 0.5f - x * 1.05f));
            v = Math.max(0.01f, Math.min(0.99f, 0.5f - y * 1.05f));
        } else { u = 0.004f; v = 0.004f; }
        return new float[] { x, y, z, nx, ny, nz, u, v };
    }

    private static int upload(ByteBuffer bb, int verts) {
        int[] id = new int[1];
        GLES20.glGenBuffers(1, id, 0);
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, id[0]);
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, verts * WorldMesh.STRIDE, bb, GLES20.GL_STATIC_DRAW);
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
