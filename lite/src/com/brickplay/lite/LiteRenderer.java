package com.brickplay.lite;

import android.graphics.Bitmap;
import android.opengl.GLSurfaceView;
import android.opengl.GLU;
import android.opengl.GLUtils;
import android.os.SystemClock;

import com.brickplay.game.Character;
import com.brickplay.game.Input;
import com.brickplay.render.TexPixels;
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
import javax.microedition.khronos.opengles.GL11;

/**
 * Fixed-function (OpenGL ES 1.0/1.1) renderer for old phones: baked lighting, fog, textures, a blob shadow under
 * the player. Runs the same physics and scripts as the full game.
 */
final class LiteRenderer implements GLSurfaceView.Renderer {
    interface Listener {
        void onStats(int fps);
        void onHealth(float health, boolean dead);
    }

    private final World world;
    private final CollisionWorld col;
    private final Character player;
    private final ScriptEngine engine;
    private final Input input;
    private final Listener listener;
    private LiteMesh mesh;
    private boolean meshDirty;
    private long lastRebuild;

    private final int[] tex = new int[Materials.TEX_COUNT];
    private int faceTex, blobTex;
    private boolean vbos;
    private int width = 1, height = 1;
    private long lastTime;
    private float fpsTimer;
    private int fpsFrames;

    float camYaw = 0.0f, camPitch = 0.35f, camDist = 14f;
    private float camX, camY, camZ;
    private final float[] look = new float[5];
    private final CollisionWorld.IntList cand = new CollisionWorld.IntList();
    private final int[] hit = new int[1];
    private boolean scriptsStarted;
    private float airTime, airBlend, groundY;
    private long lastLook;
    private final float[] sky;

    LiteRenderer(World world, CollisionWorld col, LiteMesh mesh, Character player, ScriptEngine engine, Input input, Listener l) {
        this.world = world;
        this.col = col;
        this.mesh = mesh;
        this.player = player;
        this.engine = engine;
        this.input = input;
        this.listener = l;
        float d = world.daylight;
        sky = world.fogColor != null ? world.fogColor : new float[] { 0.62f * d + 0.05f, 0.78f * d + 0.06f, 0.96f * d + 0.1f };
        camYaw = 0f;
    }

    // ------------------------------------------------------------------ GL setup

    @Override
    public void onSurfaceCreated(GL10 gl, EGLConfig config) {
        String ver = gl.glGetString(GL10.GL_VERSION);
        vbos = gl instanceof GL11 && ver != null && ver.indexOf("1.0") < 0;
        gl.glGenTextures(tex.length, tex, 0);
        for (int i = 0; i < tex.length; i++) upload(gl, tex[i], TexPixels.pixels(i), true);
        int[] t = new int[2];
        gl.glGenTextures(2, t, 0);
        faceTex = t[0];
        blobTex = t[1];
        upload(gl, faceTex, TexPixels.pixels(-1), false);
        upload(gl, blobTex, blob(), false);
        for (LiteMesh.Batch b : mesh.opaque) b.vbo = 0;
        for (LiteMesh.Batch b : mesh.transparent) b.vbo = 0;
        for (Part p : world.parts) { p.gl = null; p.glLook = -1; }
        if (vbos) uploadVbos(gl, mesh);
        gl.glEnable(GL10.GL_DEPTH_TEST);
        gl.glDepthFunc(GL10.GL_LEQUAL);
        gl.glEnable(GL10.GL_CULL_FACE);
        gl.glFrontFace(GL10.GL_CCW);
        gl.glShadeModel(GL10.GL_SMOOTH);
        gl.glHint(GL10.GL_PERSPECTIVE_CORRECTION_HINT, GL10.GL_FASTEST);
        gl.glEnable(GL10.GL_TEXTURE_2D);
        gl.glTexEnvx(GL10.GL_TEXTURE_ENV, GL10.GL_TEXTURE_ENV_MODE, GL10.GL_MODULATE);
        gl.glEnable(GL10.GL_FOG);
        gl.glFogx(GL10.GL_FOG_MODE, GL10.GL_LINEAR);
        gl.glFogfv(GL10.GL_FOG_COLOR, new float[] { sky[0], sky[1], sky[2], 1f }, 0);
        gl.glFogf(GL10.GL_FOG_START, Math.min(world.fogStart, 220f));
        gl.glFogf(GL10.GL_FOG_END, Math.min(world.fogEnd, 320f));
        gl.glEnableClientState(GL10.GL_VERTEX_ARRAY);
        gl.glEnableClientState(GL10.GL_COLOR_ARRAY);
        gl.glEnableClientState(GL10.GL_TEXTURE_COORD_ARRAY);
        lastTime = SystemClock.uptimeMillis();
    }

    /** Textures are stored around 80% grey; brighten to full so vertex colours come out as baked. */
    private static void upload(GL10 gl, int id, int[] px, boolean repeat) {
        int n = (int) Math.round(Math.sqrt(px.length));
        int[] q = new int[px.length];
        for (int i = 0; i < px.length; i++) {
            int c = px[i];
            int r = Math.min(255, ((c >> 16) & 255) * 5 / 4), g = Math.min(255, ((c >> 8) & 255) * 5 / 4), b = Math.min(255, (c & 255) * 5 / 4);
            q[i] = (c & 0xFF000000) | (r << 16) | (g << 8) | b;
        }
        Bitmap bmp = Bitmap.createBitmap(q, n, n, Bitmap.Config.ARGB_8888);
        gl.glBindTexture(GL10.GL_TEXTURE_2D, id);
        GLUtils.texImage2D(GL10.GL_TEXTURE_2D, 0, bmp, 0);
        if (repeat) {
            // ES 1.0 can't build mipmaps itself: halve the bitmap level by level
            int level = 1, size = n;
            Bitmap prev = bmp;
            while (size > 1) {
                size /= 2;
                Bitmap next = Bitmap.createScaledBitmap(prev, size, size, true);
                GLUtils.texImage2D(GL10.GL_TEXTURE_2D, level++, next, 0);
                if (prev != bmp) prev.recycle();
                prev = next;
            }
            if (prev != bmp) prev.recycle();
        }
        bmp.recycle();
        gl.glTexParameterx(GL10.GL_TEXTURE_2D, GL10.GL_TEXTURE_MIN_FILTER, repeat ? GL10.GL_LINEAR_MIPMAP_NEAREST : GL10.GL_LINEAR);
        gl.glTexParameterx(GL10.GL_TEXTURE_2D, GL10.GL_TEXTURE_MAG_FILTER, GL10.GL_LINEAR);
        int wrap = repeat ? GL10.GL_REPEAT : GL10.GL_CLAMP_TO_EDGE;
        gl.glTexParameterx(GL10.GL_TEXTURE_2D, GL10.GL_TEXTURE_WRAP_S, wrap);
        gl.glTexParameterx(GL10.GL_TEXTURE_2D, GL10.GL_TEXTURE_WRAP_T, wrap);
    }

    /** Soft round shadow: black, alpha fading out from the centre. */
    private static int[] blob() {
        int n = 32;
        int[] p = new int[n * n];
        for (int y = 0; y < n; y++)
            for (int x = 0; x < n; x++) {
                float dx = (x + 0.5f) / n * 2 - 1, dy = (y + 0.5f) / n * 2 - 1;
                float d = (float) Math.sqrt(dx * dx + dy * dy);
                int a = Math.round(Math.max(0, Math.min(1, (1 - d) * 1.6f)) * 110);
                p[y * n + x] = a << 24;
            }
        return p;
    }

    private static void uploadVbos(GL10 gl, LiteMesh m) {
        GL11 g = (GL11) gl;
        ArrayList<LiteMesh.Batch> all = new ArrayList<LiteMesh.Batch>(m.opaque);
        all.addAll(m.transparent);
        int[] ids = new int[all.size()];
        if (ids.length == 0) return;
        g.glGenBuffers(ids.length, ids, 0);
        for (int i = 0; i < ids.length; i++) {
            LiteMesh.Batch b = all.get(i);
            b.vbo = ids[i];
            g.glBindBuffer(GL11.GL_ARRAY_BUFFER, b.vbo);
            b.data.position(0);
            g.glBufferData(GL11.GL_ARRAY_BUFFER, b.verts * LiteMesh.STRIDE, b.data, GL11.GL_STATIC_DRAW);
        }
        g.glBindBuffer(GL11.GL_ARRAY_BUFFER, 0);
    }

    private static void freeVbos(GL10 gl, LiteMesh m) {
        if (!(gl instanceof GL11)) return;
        ArrayList<LiteMesh.Batch> all = new ArrayList<LiteMesh.Batch>(m.opaque);
        all.addAll(m.transparent);
        int[] ids = new int[all.size()];
        int n = 0;
        for (LiteMesh.Batch b : all) if (b.vbo != 0) ids[n++] = b.vbo;
        if (n > 0) ((GL11) gl).glDeleteBuffers(n, ids, 0);
    }

    @Override
    public void onSurfaceChanged(GL10 gl, int w, int h) {
        width = Math.max(1, w);
        height = Math.max(1, h);
        gl.glViewport(0, 0, width, height);
    }

    // ------------------------------------------------------------------ frame

    @Override
    public void onDrawFrame(GL10 gl) {
        long now = SystemClock.uptimeMillis();
        float dt = Math.min(0.1f, (now - lastTime) / 1000f);
        lastTime = now;
        update(dt);
        render(gl);
        fpsFrames++;
        fpsTimer += dt;
        if (fpsTimer >= 1f) {
            listener.onStats(Math.round(fpsFrames / fpsTimer));
            fpsFrames = 0;
            fpsTimer = 0;
        }
        listener.onHealth(player.dead ? 0 : player.health / player.maxHealth * 100f, player.dead);
    }

    private void update(float dt) {
        input.take(look);
        if (look[0] != 0 || look[1] != 0) lastLook = SystemClock.uptimeMillis();
        camYaw += look[0];
        camPitch = Math.max(-1.4f, Math.min(1.4f, camPitch + look[1]));
        camDist = Math.max(0.5f, Math.min(200f, camDist / look[2]));
        if (look[3] >= 0) click(look[3], look[4]);
        float jx = input.joyX, jy = input.joyY;
        float fx = -(float) Math.sin(camYaw), fz = -(float) Math.cos(camYaw);
        float rx = (float) Math.cos(camYaw), rz = -(float) Math.sin(camYaw);
        float mx = rx * jx + fx * (-jy), mz = rz * jx + fz * (-jy);

        for (int i = 0; i < world.parts.size(); i++) { Part p = world.parts.get(i); if (p.dynamic) p.savePrev(); }
        if (engine != null) {
            if (!scriptsStarted) { scriptsStarted = true; engine.start(); }
            engine.step(dt);
            if (engine.collisionDirty) { engine.collisionDirty = false; col.rebuildDynamic(); }
            if (!engine.newlyDynamic.isEmpty()) { engine.newlyDynamic.clear(); meshDirty = true; }
        }
        player.carry();
        player.beginFrame();
        int n = Math.max(1, (int) Math.ceil(dt / (1f / 45f)));
        for (int i = 0; i < n; i++) player.update(dt / n, mx, mz, input.jump);
        if (engine != null) {
            engine.touches(player.touching);
            if (engine.collisionDirty) { engine.collisionDirty = false; col.rebuildDynamic(); }
        }
        // one finger can't steer and turn the camera at once: the camera swings behind a walking player
        if (player.walkAmount > 0.3f && SystemClock.uptimeMillis() - lastLook > 1200 && camDist > 1f) {
            float diff = wrap(player.yaw - camYaw);
            camYaw += diff * Math.min(1f, dt * 1.4f * player.walkAmount) * (Math.abs(jy) > Math.abs(jx) * 0.6f ? 1f : 0.35f);
        }
        if (camDist < 1.0f && !player.dead) player.yaw = camYaw;
        boolean airNow = !player.grounded && !player.dead && !player.climbing;
        airTime = airNow ? airTime + dt : 0;
        float target = airNow && (airTime > 0.15f || player.vy > 4f) ? 1f : 0f;
        airBlend += (target - airBlend) * Math.min(1f, dt * (target > airBlend ? 12f : 16f));
    }

    private static float wrap(float a) {
        while (a > Math.PI) a -= 2 * Math.PI;
        while (a < -Math.PI) a += 2 * Math.PI;
        return a;
    }

    /** Tap on the 3D view: casts a ray through the tapped pixel and clicks the first part. */
    private void click(float sx, float sy) {
        if (engine == null) return;
        float tx = player.x, ty = player.y + 4.5f, tz = player.z;
        // camera basis
        float fx = tx - camX, fy = ty - camY, fz = tz - camZ;
        float fl = (float) Math.sqrt(fx * fx + fy * fy + fz * fz);
        if (fl < 1e-4f) return;
        fx /= fl; fy /= fl; fz /= fl;
        float rx = -fz, rz = fx;
        float rl = (float) Math.sqrt(rx * rx + rz * rz);
        if (rl < 1e-4f) return;
        rx /= rl; rz /= rl;
        float ux = -rz * fy, uy = rz * fx - rx * fz, uz = rx * fy;
        float th = (float) Math.tan(Math.toRadians(70) / 2);
        float nx = (sx / width * 2 - 1) * th * width / height, ny = (1 - sy / height * 2) * th;
        float dx = fx + rx * nx + ux * ny, dy = fy + uy * ny, dz = fz + rz * nx + uz * ny;
        float l = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
        dx /= l; dy /= l; dz /= l;
        float range = 32f + camDist;
        col.query(Math.min(camX, camX + dx * range) - 1, Math.min(camZ, camZ + dz * range) - 1,
                Math.max(camX, camX + dx * range) + 1, Math.max(camZ, camZ + dz * range) + 1, cand);
        float t = col.raycast(camX, camY, camZ, dx, dy, dz, range, cand, hit);
        if (t >= 0) engine.clicked(world.parts.get(col.partOf(hit[0])));
    }

    private void render(GL10 gl) {
        if (meshDirty && SystemClock.uptimeMillis() - lastRebuild > 1500) {
            meshDirty = false;
            lastRebuild = SystemClock.uptimeMillis();
            freeVbos(gl, mesh);
            mesh = LiteMesh.build(world, world.parts, false);
            if (vbos) uploadVbos(gl, mesh);
        }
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

        gl.glClearColor(sky[0], sky[1], sky[2], 1f);
        gl.glClear(GL10.GL_COLOR_BUFFER_BIT | GL10.GL_DEPTH_BUFFER_BIT);
        gl.glMatrixMode(GL10.GL_PROJECTION);
        gl.glLoadIdentity();
        float far = Math.min(world.fogEnd, 320f) + 20f;
        GLU.gluPerspective(gl, 70f, (float) width / height, 0.5f, far);
        gl.glMatrixMode(GL10.GL_MODELVIEW);
        gl.glLoadIdentity();
        GLU.gluLookAt(gl, camX, camY, camZ, tx, ty, tz, 0, 1, 0);

        gl.glDisable(GL10.GL_BLEND);
        drawBatches(gl, mesh.opaque, -dx, -dy, -dz, far);
        drawDynamic(gl, false);
        boolean showChar = camDist >= 1.0f || player.dead;
        if (showChar) drawCharacter(gl);
        gl.glEnable(GL10.GL_BLEND);
        gl.glBlendFunc(GL10.GL_SRC_ALPHA, GL10.GL_ONE_MINUS_SRC_ALPHA);
        gl.glDepthMask(false);
        if (showChar && !player.dead) drawBlob(gl);
        drawBatches(gl, mesh.transparent, -dx, -dy, -dz, far);
        drawDynamic(gl, true);
        gl.glDepthMask(true);
        gl.glDisable(GL10.GL_BLEND);
    }

    private void drawBatches(GL10 gl, java.util.List<LiteMesh.Batch> list, float fx, float fy, float fz, float far) {
        for (int i = 0; i < list.size(); i++) {
            LiteMesh.Batch b = list.get(i);
            float ox = b.cx - camX, oy = b.cy - camY, oz = b.cz - camZ;
            float along = ox * fx + oy * fy + oz * fz;
            if (along < -b.radius) continue; // behind the camera
            float d2 = ox * ox + oy * oy + oz * oz;
            if (d2 > (far + b.radius) * (far + b.radius)) continue; // past the fog
            gl.glBindTexture(GL10.GL_TEXTURE_2D, tex[b.tex]);
            if (b.vbo != 0) {
                GL11 g = (GL11) gl;
                g.glBindBuffer(GL11.GL_ARRAY_BUFFER, b.vbo);
                g.glVertexPointer(3, GL10.GL_FLOAT, LiteMesh.STRIDE, 0);
                g.glColorPointer(4, GL10.GL_UNSIGNED_BYTE, LiteMesh.STRIDE, 12);
                g.glTexCoordPointer(2, GL10.GL_FLOAT, LiteMesh.STRIDE, 16);
                gl.glDrawArrays(GL10.GL_TRIANGLES, 0, b.verts);
                g.glBindBuffer(GL11.GL_ARRAY_BUFFER, 0);
            } else {
                pointers(gl, b.data);
                gl.glDrawArrays(GL10.GL_TRIANGLES, 0, b.verts);
            }
        }
    }

    private static void pointers(GL10 gl, ByteBuffer data) {
        data.position(0);
        gl.glVertexPointer(3, GL10.GL_FLOAT, LiteMesh.STRIDE, data);
        data.position(12);
        gl.glColorPointer(4, GL10.GL_UNSIGNED_BYTE, LiteMesh.STRIDE, data);
        data.position(16);
        gl.glTexCoordPointer(2, GL10.GL_FLOAT, LiteMesh.STRIDE, data);
        data.position(0);
    }

    // ------------------------------------------------------------------ parts moved by scripts

    private final ArrayList<Part> one = new ArrayList<Part>(1);
    private final float[] mat = new float[16];
    private final float[] blobQuad = new float[12];

    private void drawDynamic(GL10 gl, boolean transparentPass) {
        if (engine == null) return;
        for (int i = 0; i < world.parts.size(); i++) {
            Part p = world.parts.get(i);
            if (!p.dynamic || p.removed || !p.visible) continue;
            if (p.glLook != p.look || !(p.gl instanceof LiteMesh)) {
                Part c = new Part();
                c.copyLook(p);
                c.px = c.py = c.pz = 0;
                one.clear();
                one.add(c);
                p.gl = LiteMesh.build(world, one, true);
                p.glLook = p.look;
            }
            LiteMesh m = (LiteMesh) p.gl;
            java.util.List<LiteMesh.Batch> list = transparentPass ? m.transparent : m.opaque;
            if (list.isEmpty()) continue;
            mat[0] = p.rot[0]; mat[1] = p.rot[3]; mat[2] = p.rot[6]; mat[3] = 0;
            mat[4] = p.rot[1]; mat[5] = p.rot[4]; mat[6] = p.rot[7]; mat[7] = 0;
            mat[8] = p.rot[2]; mat[9] = p.rot[5]; mat[10] = p.rot[8]; mat[11] = 0;
            mat[12] = p.px; mat[13] = p.py; mat[14] = p.pz; mat[15] = 1;
            gl.glPushMatrix();
            gl.glMultMatrixf(mat, 0);
            for (int k = 0; k < list.size(); k++) {
                LiteMesh.Batch b = list.get(k);
                gl.glBindTexture(GL10.GL_TEXTURE_2D, tex[b.tex]);
                pointers(gl, b.data);
                gl.glDrawArrays(GL10.GL_TRIANGLES, 0, b.verts);
            }
            gl.glPopMatrix();
        }
    }

    // ------------------------------------------------------------------ character

    /** Limb boxes: size xyz, centre xyz, pivot height (same layout as the full game). */
    private static final float[][] LIMBS = {
            { 2.0f, 2.0f, 1.0f, 0f, 3.0f, 0f, 3.0f },
            { 1.0f, 2.0f, 1.0f, -1.5f, 3.0f, 0f, 3.8f },
            { 1.0f, 2.0f, 1.0f, 1.5f, 3.0f, 0f, 3.8f },
            { 1.0f, 2.0f, 1.0f, -0.5f, 1.0f, 0f, 2.0f },
            { 1.0f, 2.0f, 1.0f, 0.5f, 1.0f, 0f, 2.0f },
            { 1.25f, 1.25f, 1.25f, 0f, 4.63f, 0f, 4.0f },
    };
    // unit cube: 6 faces x 2 triangles, outward normals; face order +x -x +y -y +z -z
    private static final float[][] FACES = {
            { 1, 0, 0, 0.5f, -0.5f, 0.5f, 0.5f, -0.5f, -0.5f, 0.5f, 0.5f, -0.5f, 0.5f, 0.5f, 0.5f },
            { -1, 0, 0, -0.5f, -0.5f, -0.5f, -0.5f, -0.5f, 0.5f, -0.5f, 0.5f, 0.5f, -0.5f, 0.5f, -0.5f },
            { 0, 1, 0, -0.5f, 0.5f, 0.5f, 0.5f, 0.5f, 0.5f, 0.5f, 0.5f, -0.5f, -0.5f, 0.5f, -0.5f },
            { 0, -1, 0, -0.5f, -0.5f, -0.5f, 0.5f, -0.5f, -0.5f, 0.5f, -0.5f, 0.5f, -0.5f, -0.5f, 0.5f },
            { 0, 0, 1, -0.5f, -0.5f, 0.5f, 0.5f, -0.5f, 0.5f, 0.5f, 0.5f, 0.5f, -0.5f, 0.5f, 0.5f },
            { 0, 0, -1, 0.5f, -0.5f, -0.5f, -0.5f, -0.5f, -0.5f, -0.5f, 0.5f, -0.5f, 0.5f, 0.5f, -0.5f } };
    private FloatBuffer cubePos, cubeUv, faceUv;
    private ByteBuffer cubeCol;
    private final byte[] colBytes = new byte[36 * 4];

    private void buildCube() {
        float[] pos = new float[36 * 3], uv = new float[36 * 2], fuv = new float[36 * 2];
        int[] quad = { 0, 1, 2, 0, 2, 3 };
        float[][] corner = { { 0, 1 }, { 1, 1 }, { 1, 0 }, { 0, 0 } };
        for (int f = 0; f < 6; f++)
            for (int k = 0; k < 6; k++) {
                int v = f * 6 + k, c = quad[k];
                pos[v * 3] = FACES[f][3 + c * 3]; pos[v * 3 + 1] = FACES[f][4 + c * 3]; pos[v * 3 + 2] = FACES[f][5 + c * 3];
                uv[v * 2] = 0.5f; uv[v * 2 + 1] = 0.5f;
                // face texture only on the front (-z is the way the character looks); elsewhere a skin-coloured corner
                boolean front = f == 5;
                fuv[v * 2] = front ? corner[c][0] : 0.01f;
                fuv[v * 2 + 1] = front ? corner[c][1] : 0.01f;
            }
        cubePos = floats(pos);
        cubeUv = floats(uv);
        faceUv = floats(fuv);
        cubeCol = ByteBuffer.allocateDirect(36 * 4).order(ByteOrder.nativeOrder());
    }

    private static FloatBuffer floats(float[] a) {
        FloatBuffer f = ByteBuffer.allocateDirect(a.length * 4).order(ByteOrder.nativeOrder()).asFloatBuffer();
        f.put(a).position(0);
        return f;
    }

    private void drawCharacter(GL10 gl) {
        if (cubePos == null) buildCube();
        Character c = player;
        float t = SystemClock.uptimeMillis() / 1000f;
        float swing = (float) Math.sin(c.walkPhase) * 0.75f * c.walkAmount;
        float idle = (float) Math.sin(t * 1.6f) * 0.05f * (1f - c.walkAmount);
        float climb = c.climbing ? (float) Math.sin(t * 9f) : 0;
        gl.glVertexPointer(3, GL10.GL_FLOAT, 0, cubePos);
        for (int i = 0; i < 6; i++) {
            float[] L = LIMBS[i];
            // colour per face from a fixed light (limbs turn with the player; close enough for small boxes)
            float cy = (float) Math.cos(c.yaw), sy = (float) Math.sin(c.yaw);
            for (int f = 0; f < 6; f++) {
                float nx = FACES[f][0], ny = FACES[f][1], nz = FACES[f][2];
                float wx = nx * cy + nz * sy, wz = -nx * sy + nz * cy;
                float l = LiteMesh.light(world, wx, ny, wz);
                float[] cc = c.colors[i];
                byte r = (byte) Math.min(255, Math.round(cc[0] * l * 255)), g = (byte) Math.min(255, Math.round(cc[1] * l * 255)),
                        b = (byte) Math.min(255, Math.round(cc[2] * l * 255));
                for (int k = 0; k < 6; k++) {
                    int o = (f * 6 + k) * 4;
                    colBytes[o] = r; colBytes[o + 1] = g; colBytes[o + 2] = b; colBytes[o + 3] = (byte) 255;
                }
            }
            cubeCol.position(0);
            cubeCol.put(colBytes).position(0);
            gl.glColorPointer(4, GL10.GL_UNSIGNED_BYTE, 0, cubeCol);
            boolean head = i == Character.HEAD;
            gl.glTexCoordPointer(2, GL10.GL_FLOAT, 0, head ? faceUv : cubeUv);
            gl.glBindTexture(GL10.GL_TEXTURE_2D, head ? faceTex : tex[Materials.TEX_SMOOTH]);

            gl.glPushMatrix();
            gl.glTranslatef(c.x, c.y, c.z);
            if (c.dead) { float[] d = c.debris[i]; gl.glTranslatef(d[0], d[1], d[2]); }
            gl.glRotatef((float) Math.toDegrees(c.yaw), 0, 1, 0);
            float angle = 0;
            if (c.climbing) {
                if (i == 1) angle = 140f + 30f * climb;
                if (i == 2) angle = 140f - 30f * climb;
                if (i == 3) angle = -20f * climb;
                if (i == 4) angle = 20f * climb;
            } else {
                float k = c.dead ? 0 : airBlend, w = 1f - k;
                if (i == 1) angle = 180f * k + w * (float) Math.toDegrees(swing + idle);
                if (i == 2) angle = 180f * k + w * (float) Math.toDegrees(-swing - idle);
                if (i == 3) angle = w * (float) Math.toDegrees(-swing);
                if (i == 4) angle = w * (float) Math.toDegrees(swing);
            }
            gl.glTranslatef(L[3], L[6], L[5]);
            if (c.dead) {
                float[] d = c.debris[i];
                gl.glRotatef((float) Math.toDegrees(d[6] * c.deathTime), 1, 0, 0);
                gl.glRotatef((float) Math.toDegrees(d[7] * c.deathTime), 0, 1, 0);
            }
            if (angle != 0) gl.glRotatef(angle, 1, 0, 0);
            gl.glTranslatef(0, L[4] - L[6], 0);
            gl.glScalef(L[0], L[1], L[2]);
            gl.glDrawArrays(GL10.GL_TRIANGLES, 0, 36);
            gl.glPopMatrix();
        }
    }

    private FloatBuffer blobPos, blobUv;
    private ByteBuffer blobCol;

    /** Round soft shadow on whatever is below the player. */
    private void drawBlob(GL10 gl) {
        if (player.grounded) groundY = player.y;
        else {
            col.query(player.x - 1, player.z - 1, player.x + 1, player.z + 1, cand);
            float t = col.raycast(player.x, player.y + 0.5f, player.z, 0, -1, 0, 200f, cand, hit);
            groundY = t >= 0 ? player.y + 0.5f - t : -1e9f;
        }
        if (groundY < -1e8f) return;
        float h = player.y - groundY;
        float r = 1.8f * Math.max(0.4f, 1f - h / 40f);
        if (blobPos == null) {
            blobPos = floats(new float[12]);
            blobUv = floats(new float[] { 0, 0, 1, 0, 1, 1, 0, 1 });
            blobCol = ByteBuffer.allocateDirect(16).order(ByteOrder.nativeOrder());
            for (int i = 0; i < 16; i++) blobCol.put((byte) 255);
            blobCol.position(0);
        }
        float y = groundY + 0.06f;
        blobPos.position(0);
        float[] q = blobQuad;
        q[0] = player.x - r; q[1] = y; q[2] = player.z - r; q[3] = player.x + r; q[4] = y; q[5] = player.z - r;
        q[6] = player.x + r; q[7] = y; q[8] = player.z + r; q[9] = player.x - r; q[10] = y; q[11] = player.z + r;
        blobPos.put(q);
        blobPos.position(0);
        gl.glDisable(GL10.GL_CULL_FACE);
        gl.glBindTexture(GL10.GL_TEXTURE_2D, blobTex);
        gl.glVertexPointer(3, GL10.GL_FLOAT, 0, blobPos);
        gl.glColorPointer(4, GL10.GL_UNSIGNED_BYTE, 0, blobCol);
        gl.glTexCoordPointer(2, GL10.GL_FLOAT, 0, blobUv);
        gl.glDrawArrays(GL10.GL_TRIANGLE_FAN, 0, 4);
        gl.glEnable(GL10.GL_CULL_FACE);
    }

    /** Chat "/reset": break apart and respawn. Called on the GL thread. */
    void resetPlayer() { player.kill(); }
}
