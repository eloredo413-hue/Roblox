package com.brickplay.lite;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.opengl.GLSurfaceView;
import android.os.Bundle;
import android.util.Log;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.Window;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.TextView;

import com.brickplay.game.Character;
import com.brickplay.game.Input;
import com.brickplay.game.Sfx;
import com.brickplay.io.Instance;
import com.brickplay.io.PlaceLoader;
import com.brickplay.script.ScriptEngine;
import com.brickplay.world.CollisionWorld;
import com.brickplay.world.LegacyTerrain;
import com.brickplay.world.World;
import com.brickplay.world.WorldBuilder;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.util.Iterator;

/** Loads a place on a background thread, then shows it with the fixed-function renderer and one-finger controls. */
public final class LiteGame extends Activity implements ScriptEngine.Host, LiteRenderer.Listener, LiteControls.Buttons {
    static final String EXTRA_ASSET = "asset";
    private FrameLayout root;
    private TextView loading;
    private GLSurfaceView gl;
    private LiteRenderer renderer;
    private LiteControls controls;
    private ScriptEngine engine;
    private final Input input = new Input();
    private volatile boolean destroyed;
    private boolean keyJump;
    private Sfx sfx;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        getWindow().setFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
                WindowManager.LayoutParams.FLAG_FULLSCREEN | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        root = new FrameLayout(this);
        root.setBackgroundColor(0xFF1A4596);
        loading = new TextView(this);
        loading.setTextColor(0xFFFFFFFF);
        loading.setTextSize(16);
        loading.setGravity(Gravity.CENTER);
        loading.setText("Loading…");
        root.addView(loading, new FrameLayout.LayoutParams(-1, -1));
        setContentView(root);
        SharedPreferences prefs = getSharedPreferences(LiteMain.PREFS, MODE_PRIVATE);
        final boolean studs = prefs.getBoolean(LiteMain.PREF_STUDS, true);
        final boolean scripts = prefs.getBoolean(LiteMain.PREF_SCRIPTS, true);
        final boolean soundOn = prefs.getBoolean(LiteMain.PREF_SOUND, true);
        // sounds load on their own thread: on some phones the media server is slow to answer, and the place
        // shouldn't wait for it (the game starts silent and the sounds come in when they're ready)
        new Thread(new Runnable() {
            public void run() {
                final Sfx s = new Sfx(LiteGame.this);
                s.enabled = soundOn;
                runOnUiThread(new Runnable() {
                    public void run() {
                        if (destroyed) { s.release(); return; }
                        sfx = s;
                        if (renderer != null) renderer.sfx = s;
                        if (controls != null) controls.sfx = s;
                    }
                });
            }
        }, "sound-loader").start();
        final Intent intent = getIntent();
        new Thread(new Runnable() {
            public void run() { load(intent, studs, scripts); }
        }, "place-loader").start();
    }

    private long stageStart;

    private void status(final String s) {
        long now = android.os.SystemClock.uptimeMillis();
        if (stageStart != 0) Log.i("BrickPlayLite", "took " + (now - stageStart) + " ms");
        stageStart = now;
        Log.i("BrickPlayLite", s);
        runOnUiThread(new Runnable() { public void run() { loading.setText(s); } });
    }

    private void load(Intent intent, boolean studs, boolean scriptsOn) {
        try {
            status("Reading file…");
            InputStream in;
            String asset = intent.getStringExtra(EXTRA_ASSET);
            Uri uri = intent.getData();
            if (asset != null) in = getAssets().open(asset);
            else if (uri != null && "file".equals(uri.getScheme())) in = new FileInputStream(new File(uri.getPath()));
            else if (uri != null) in = getContentResolver().openInputStream(uri);
            else throw new IllegalArgumentException("No place file given");
            byte[] data;
            try { data = PlaceLoader.readAll(in); } finally { in.close(); }
            status("Decoding place (" + (data.length / 1024) + " KB)…");
            Instance tree = PlaceLoader.parse(data);
            data = null;
            dropSavedCharacters(tree);
            status("Building bricks…");
            LegacyTerrain.maxParts = 6000; // old voxel terrain: kept small enough for a 16 MB phone
            final World world = WorldBuilder.build(tree, studs, !scriptsOn);
            if (world.parts.isEmpty()) throw new IllegalStateException("This place has no parts in its Workspace.");
            status("Building collision (" + world.parts.size() + " parts)…");
            final CollisionWorld col = new CollisionWorld(world.parts);
            final Character player = new Character(world, col);
            player.era = Character.ERA_2006; // the 2006 physics
            ScriptEngine se = null;
            if (scriptsOn) {
                status("Starting scripts…");
                se = new ScriptEngine(tree, world, col, player, studs, this);
            }
            tree = null;
            final ScriptEngine scripts = se;
            status("Building meshes…");
            final LiteMesh mesh = LiteMesh.build(world, world.parts, false);
            System.gc();
            status("Starting…");
            runOnUiThread(new Runnable() { public void run() { start(world, col, mesh, player, scripts); } });
        } catch (final OutOfMemoryError e) {
            fail("This place is too big for this phone's memory.");
        } catch (final Throwable t) {
            Log.e("BrickPlayLite", "load failed", t);
            fail(t.getMessage() != null ? t.getMessage() : t.toString());
        }
    }

    private void fail(final String msg) {
        runOnUiThread(new Runnable() {
            public void run() {
                if (destroyed) return;
                new AlertDialog.Builder(LiteGame.this).setTitle("Couldn't open this place").setMessage(msg)
                        .setPositiveButton("OK", new DialogInterface.OnClickListener() {
                            public void onClick(DialogInterface d, int w) { finish(); }
                        }).setCancelable(false).show();
            }
        });
    }

    /** Leftover test-session characters ("Player1"...) saved in the place are dropped, as in the full app. */
    static void dropSavedCharacters(Instance root) {
        for (Instance ws : root.children) {
            if (!ws.className.equals("Workspace")) continue;
            Iterator<Instance> it = ws.children.iterator();
            while (it.hasNext()) {
                Instance m = it.next();
                if (!m.className.equals("Model") || !m.name().matches("Player\\d*")) continue;
                boolean humanoid = false, head = false;
                for (Instance c : m.children) {
                    if (c.className.equals("Humanoid")) humanoid = true;
                    if (c.name().equals("Head")) head = true;
                }
                if (humanoid && head) { it.remove(); m.parent = null; }
            }
        }
    }

    private void start(World world, CollisionWorld col, LiteMesh mesh, Character player, ScriptEngine scripts) {
        if (destroyed) return;
        engine = scripts;
        gl = new GLSurfaceView(this);
        renderer = new LiteRenderer(world, col, mesh, player, scripts, input, this);
        renderer.sfx = sfx;
        gl.setRenderer(renderer);
        controls = new LiteControls(this, input);
        controls.buttons = this;
        controls.sfx = sfx;
        root.removeAllViews();
        root.addView(gl, new FrameLayout.LayoutParams(-1, -1));
        root.addView(controls, new FrameLayout.LayoutParams(-1, -1));
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (gl != null) gl.onPause();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (gl != null) gl.onResume();
    }

    @Override
    protected void onDestroy() {
        destroyed = true;
        if (sfx != null) sfx.release();
        super.onDestroy();
        // the game runs in its own process: ending it gives all of the place's memory back at once
        if (isFinishing()) android.os.Process.killProcess(android.os.Process.myPid());
    }

    public void leave() { confirmLeave(); }

    public void help() {
        new AlertDialog.Builder(this).setTitle("Help").setMessage(
                "Walk: drag the stick (bottom left), or use the d-pad.\n"
                + "Jump: the button bottom right, or the d-pad centre, search or volume up.\n"
                + "Camera: drag anywhere else. Zoom: hold the + and - magnifier buttons (or volume down to zoom out).\n"
                + "Tap a brick to click it. Chat: Menu key or the bar at the bottom (/reset to respawn).")
                .setPositiveButton("OK", null).show();
    }

    // ------------------------------------------------------------------ keys: d-pad walks, centre/search/camera jumps

    @Override
    public boolean onKeyDown(int code, KeyEvent e) {
        switch (code) {
            case KeyEvent.KEYCODE_BACK: confirmLeave(); return true;
            case KeyEvent.KEYCODE_MENU: chat(); return true;
            case KeyEvent.KEYCODE_DPAD_UP: input.joyY = -1; return true;
            case KeyEvent.KEYCODE_DPAD_DOWN: input.joyY = 1; return true;
            case KeyEvent.KEYCODE_DPAD_LEFT: input.joyX = -1; return true;
            case KeyEvent.KEYCODE_DPAD_RIGHT: input.joyX = 1; return true;
            case KeyEvent.KEYCODE_DPAD_CENTER: case KeyEvent.KEYCODE_SEARCH: case KeyEvent.KEYCODE_CAMERA:
            case KeyEvent.KEYCODE_SPACE: case KeyEvent.KEYCODE_VOLUME_UP:
                keyJump = true; input.jump = true; return true;
            case KeyEvent.KEYCODE_VOLUME_DOWN: input.addZoom(1 / 1.25f); return true;
        }
        return super.onKeyDown(code, e);
    }

    @Override
    public boolean onKeyUp(int code, KeyEvent e) {
        switch (code) {
            case KeyEvent.KEYCODE_DPAD_UP: case KeyEvent.KEYCODE_DPAD_DOWN: input.joyY = 0; return true;
            case KeyEvent.KEYCODE_DPAD_LEFT: case KeyEvent.KEYCODE_DPAD_RIGHT: input.joyX = 0; return true;
            case KeyEvent.KEYCODE_DPAD_CENTER: case KeyEvent.KEYCODE_SEARCH: case KeyEvent.KEYCODE_CAMERA:
            case KeyEvent.KEYCODE_SPACE: case KeyEvent.KEYCODE_VOLUME_UP:
                if (keyJump) { keyJump = false; input.jump = false; }
                return true;
        }
        return super.onKeyUp(code, e);
    }

    private void confirmLeave() {
        new AlertDialog.Builder(this).setMessage("Are you sure you want to leave this place?")
                .setPositiveButton("Leave", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) { finish(); }
                }).setNegativeButton("Cancel", null).show();
    }

    public void chat() {
        final EditText box = new EditText(this);
        box.setSingleLine(true);
        new AlertDialog.Builder(this).setTitle("Chat (/reset to respawn)").setView(box)
                .setPositiveButton("Send", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) { send(box.getText().toString().trim()); }
                }).setNegativeButton("Cancel", null).show();
    }

    private void send(final String m) {
        if (m.length() == 0 || renderer == null) return;
        if (controls != null) controls.setSay(m);
        if (m.equalsIgnoreCase("/reset")) {
            gl.queueEvent(new Runnable() { public void run() { renderer.resetPlayer(); } });
            return;
        }
        if (engine != null) gl.queueEvent(new Runnable() { public void run() { engine.chatted(m); } });
    }

    // ------------------------------------------------------------------ callbacks from the GL thread

    public void onStats(int fps) {
        LiteControls c = controls;
        if (c != null) { c.fps = fps + " FPS"; c.postInvalidate(); }
    }

    public void onHealth(float health, boolean dead) {
        LiteControls c = controls;
        if (c != null && Math.abs(c.health - health) > 0.5f) { c.health = health; c.postInvalidate(); }
    }

    public void output(String text, int kind) {
        Log.println(kind == 2 ? Log.ERROR : Log.INFO, "BrickPlayLite-Lua", text);
    }

    public void messages(String message, String hint) {
        LiteControls c = controls;
        if (c == null) return;
        c.message = message != null ? message : "";
        c.hint = hint != null ? hint : "";
        c.postInvalidate();
    }

    public void say(String text) {
        LiteControls c = controls;
        if (c != null) c.setSay(text);
    }
}
