package com.brickplay.ui;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.net.Uri;
import android.opengl.GLSurfaceView;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.TextView;

import com.brickplay.game.Character;
import com.brickplay.game.GameRenderer;
import com.brickplay.game.Input;
import com.brickplay.io.Instance;
import com.brickplay.io.PlaceLoader;
import com.brickplay.render.ShadowVolumes;
import com.brickplay.render.WorldMesh;
import com.brickplay.script.ScriptEngine;
import com.brickplay.world.CollisionWorld;
import com.brickplay.world.World;
import com.brickplay.world.WorldBuilder;

import java.io.InputStream;

/** Loads a place in the background, then runs it full screen. */
public final class GameActivity extends Activity implements GameRenderer.Listener, ControlsView.HudListener, ScriptEngine.Host {
    public static final String EXTRA_ASSET = "asset";
    public static final String EXTRA_TITLE = "title";

    private FrameLayout root;
    private TextView loading;
    private GLSurfaceView gl;
    private ControlsView controls;
    private GameRenderer renderer;
    private final Input input = new Input();
    private boolean showFps;
    private boolean shadowsOn;
    private boolean scriptsOn;
    private ScriptEngine engine;
    private com.brickplay.game.Sfx sfx;
    static final float[] SUN = sun();

    private static float[] sun() {
        float[] s = { -0.45f, 0.8f, 0.4f };
        float l = (float) Math.sqrt(s[0] * s[0] + s[1] * s[1] + s[2] * s[2]);
        return new float[] { s[0] / l, s[1] / l, s[2] / l };
    }
    private volatile boolean destroyed;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        getWindow().setFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN, WindowManager.LayoutParams.FLAG_FULLSCREEN);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        root = new FrameLayout(this);
        root.setBackgroundColor(Color.rgb(40, 44, 52));
        loading = new TextView(this);
        loading.setTextColor(Color.WHITE);
        loading.setTextSize(18);
        loading.setGravity(Gravity.CENTER);
        loading.setText("Loading…");
        root.addView(loading, new FrameLayout.LayoutParams(-1, -1));
        setContentView(root);
        hideSystemUi();

        SharedPreferences prefs = getSharedPreferences(MainActivity.PREFS, MODE_PRIVATE);
        final boolean studs = prefs.getBoolean(MainActivity.PREF_STUDS, true);
        shadowsOn = prefs.getBoolean(MainActivity.PREF_SHADOWS, true);
        showFps = prefs.getBoolean(MainActivity.PREF_FPS, false);
        scriptsOn = prefs.getBoolean(MainActivity.PREF_SCRIPTS, true);
        final Intent intent = getIntent();
        new Thread(new Runnable() {
            @Override
            public void run() { load(intent, studs); }
        }, "place-loader").start();
    }

    /** head/arms, torso, legs BrickColor numbers chosen on the Avatar screen. */
    private int[] avatarBrickColors() {
        SharedPreferences p = getSharedPreferences(MainActivity.PREFS, MODE_PRIVATE);
        return new int[] { p.getInt(MainActivity.PREF_HEAD, 24), p.getInt(MainActivity.PREF_TORSO, 23), p.getInt(MainActivity.PREF_LEGS, 119) };
    }

    /**
     * Places saved during a test session keep the test players' characters ("Player", "Player1"...) in the
     * Workspace, with their health and animation scripts. They would stand around as statues, clash with the
     * real player of the same name and run scripts meant for a live character, so they are left out.
     */
    static void dropSavedCharacters(Instance root) {
        java.util.List<Instance> spaces = new java.util.ArrayList<Instance>();
        if (root.className.equals("Workspace")) spaces.add(root);
        for (Instance c : root.children) if (c.className.equals("Workspace")) spaces.add(c);
        for (Instance ws : spaces) {
            java.util.Iterator<Instance> it = ws.children.iterator();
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

    private void load(Intent intent, boolean studs) {
        try {
            setLoading("Reading file…");
            InputStream in;
            String asset = intent.getStringExtra(EXTRA_ASSET);
            Uri uri = intent.getData();
            if (asset != null) in = getAssets().open(asset);
            else if (uri != null) in = getContentResolver().openInputStream(uri);
            else throw new IllegalArgumentException("No place file given");
            byte[] data;
            try { data = PlaceLoader.readAll(in); } finally { in.close(); }
            setLoading("Decoding place (" + (data.length / 1024) + " KB)…");
            Instance tree = PlaceLoader.parse(data);
            dropSavedCharacters(tree);
            data = null;
            setLoading("Building bricks…");
            final World world = WorldBuilder.build(tree, studs, !scriptsOn);
            if (world.parts.isEmpty()) throw new IllegalStateException("This place has no parts in its Workspace.");
            setLoading("Building collision (" + world.parts.size() + " parts)…");
            final CollisionWorld col = new CollisionWorld(world.parts);
            final Character player = new Character(world, col);
            int[] bc = avatarBrickColors();
            ScriptEngine.LIMB_COLORS = new int[] { bc[1], bc[0], bc[0], bc[2], bc[2], bc[0], 194 };
            for (int i = 0; i < 6; i++) {
                int rgb = com.brickplay.world.BrickColors.rgb(ScriptEngine.LIMB_COLORS[i]);
                player.colors[i][0] = ((rgb >> 16) & 255) / 255f;
                player.colors[i][1] = ((rgb >> 8) & 255) / 255f;
                player.colors[i][2] = (rgb & 255) / 255f;
            }
            ScriptEngine se = null;
            if (scriptsOn) {
                setLoading("Starting scripts…");
                se = new ScriptEngine(tree, world, col, player, studs, this);
            }
            final ScriptEngine scripts = se;
            tree = null;
            setLoading("Building meshes…");
            final WorldMesh mesh = WorldMesh.build(world.parts);
            ShadowVolumes sv = null;
            if (shadowsOn) {
                setLoading("Building shadows…");
                sv = ShadowVolumes.build(world.parts, SUN);
            }
            final ShadowVolumes shadows = sv;
            System.gc();
            runOnUiThread(new Runnable() {
                @Override
                public void run() { start(world, col, mesh, shadows, player, scripts); }
            });
        } catch (final Throwable t) {
            runOnUiThread(new Runnable() {
                @Override
                public void run() { fail(t); }
            });
        }
    }

    private void setLoading(final String s) {
        runOnUiThread(new Runnable() {
            @Override
            public void run() { loading.setText(s); }
        });
    }

    private void start(World world, CollisionWorld col, WorldMesh mesh, ShadowVolumes shadows, Character player, ScriptEngine scripts) {
        if (destroyed) return;
        engine = scripts;
        gl = new GLSurfaceView(this);
        gl.setEGLContextClientVersion(2);
        boolean alpha = shadows != null && StencilConfigChooser.hasAlphaStencilConfig();
        if (alpha) gl.getHolder().setFormat(android.graphics.PixelFormat.RGBA_8888);
        gl.setEGLConfigChooser(new StencilConfigChooser(shadows != null, alpha));
        if (Build.VERSION.SDK_INT >= 11) gl.setPreserveEGLContextOnPause(true);
        renderer = new GameRenderer(world, col, mesh, shadows, player, scripts, input, this);
        sfx = new com.brickplay.game.Sfx(this);
        sfx.enabled = getSharedPreferences(MainActivity.PREFS, MODE_PRIVATE).getBoolean(MainActivity.PREF_SOUND, true);
        renderer.setSfx(sfx);
        gl.setRenderer(renderer);
        controls = new ControlsView(this, input, this);
        controls.sfx = sfx;
        controls.engine = scripts;
        synchronized (pendingOutput) {
            for (String[] o : pendingOutput) controls.output(o[0], Integer.parseInt(o[1]));
            pendingOutput.clear();
        }
        root.removeAllViews();
        root.addView(gl, new FrameLayout.LayoutParams(-1, -1));
        root.addView(controls, new FrameLayout.LayoutParams(-1, -1));
        String note = "";
        if (world.skippedMeshes > 0) note = world.skippedMeshes + " custom meshes shown as blocks";
        if (world.skippedTerrain > 0) note += (note.length() > 0 ? " · " : "") + "smooth terrain not supported";
        controls.note = note;
        noteUntil = System.currentTimeMillis() + 8000;
    }

    private long noteUntil;

    private void fail(Throwable t) {
        if (destroyed) return;
        String msg = t.getMessage() != null ? t.getMessage() : t.toString();
        if (t instanceof OutOfMemoryError) msg = "This place is too big for this device's memory.";
        new AlertDialog.Builder(this)
                .setTitle("Couldn't open this place")
                .setMessage(msg)
                .setPositiveButton("OK", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) { finish(); }
                })
                .setCancelable(false)
                .show();
    }

    @Override
    public void onStats(final int fps, final int batches, final boolean dead) {
        if (controls == null) return;
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                if (controls == null) return;
                String s = dead ? "Respawning…" : "";
                if (showFps) s = (s.length() > 0 ? s + "  " : "") + fps + " FPS · " + batches + " batches";
                if (controls.note.length() > 0 && System.currentTimeMillis() > noteUntil) controls.note = "";
                controls.status = s;
                controls.invalidate();
            }
        });
    }

    @Override
    public void onFrame(float hx, float hy, boolean on, float health) {
        ControlsView c = controls;
        if (c != null) c.frame(hx, hy, on, health);
    }

    @Override
    public void onLeaveConfirmed() { finish(); }

    @Override
    public void onChatPressed() {
        final EditText field = new EditText(this);
        field.setSingleLine(true);
        field.setHint("Say something");
        field.setImeOptions(EditorInfo.IME_ACTION_SEND);
        final AlertDialog dlg = new AlertDialog.Builder(this)
                .setTitle("Chat")
                .setView(field)
                .setPositiveButton("Send", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) { sendChat(field.getText().toString()); }
                })
                .setNegativeButton("Cancel", null)
                .create();
        field.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override
            public boolean onEditorAction(TextView v, int actionId, KeyEvent event) {
                sendChat(field.getText().toString());
                dlg.dismiss();
                return true;
            }
        });
        dlg.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);
        dlg.show();
    }

    private void sendChat(String msg) {
        if (msg == null) return;
        final String m = msg.trim();
        if (m.equalsIgnoreCase("/output") || m.equalsIgnoreCase("/console")) {
            if (controls != null) controls.toggleOutput();
            return;
        }
        if (m.equalsIgnoreCase("/reset") || m.equalsIgnoreCase(";re")) {
            if (gl != null) gl.queueEvent(new Runnable() {
                @Override
                public void run() { renderer.resetCharacter(); }
            });
            return;
        }
        if (controls != null) controls.say(m);
        if (engine != null && gl != null && m.length() > 0) gl.queueEvent(new Runnable() {
            @Override
            public void run() { engine.chatted(m); }
        });
    }

    // ------------------------------------------------------------------ ScriptEngine.Host (called on the GL thread)

    private final java.util.ArrayList<String[]> pendingOutput = new java.util.ArrayList<String[]>();

    @Override
    public void output(final String text, final int kind) {
        android.util.Log.println(kind == 2 ? android.util.Log.ERROR : android.util.Log.INFO, "BrickPlay-Lua", text);
        ControlsView c = controls;
        if (c == null) {
            synchronized (pendingOutput) { pendingOutput.add(new String[] { text, String.valueOf(kind) }); }
            return;
        }
        c.output(text, kind);
    }

    @Override
    public void messages(String message, String hint) {
        ControlsView c = controls;
        if (c != null) c.setMessages(message, hint);
    }

    @Override
    public void say(final String text) {
        runOnUiThread(new Runnable() {
            @Override
            public void run() { if (controls != null) controls.say(text); }
        });
    }

    @Override
    public void onBackPressed() {
        if (controls == null) { finish(); return; }
        if (controls.isDialogOpen()) controls.closeLeaveDialog();
        else controls.openLeaveDialog();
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
        hideSystemUi();
    }

    @Override
    protected void onDestroy() {
        destroyed = true;
        if (sfx != null) sfx.release();
        super.onDestroy();
        // The game runs in its own process (":game" in the manifest): ending it hands every byte the place used
        // back to the phone, so opening one place after another never runs out of memory.
        if (isFinishing()) android.os.Process.killProcess(android.os.Process.myPid());
    }

    private void hideSystemUi() {
        if (Build.VERSION.SDK_INT >= 19) {
            getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                    | View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);
        } else if (Build.VERSION.SDK_INT >= 14) {
            getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LOW_PROFILE);
        }
    }
}
