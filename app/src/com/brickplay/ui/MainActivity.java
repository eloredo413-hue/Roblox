package com.brickplay.ui;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.TextView;

import com.brickplay.world.BrickColors;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * Home screen in the style of a 2014 phone app: profile header, search box and a grid of tiles.
 * Places come built in or from the device; "Open File" is a built-in file browser, so .rbxl files can be picked
 * even on phones without a file manager app.
 */
public final class MainActivity extends Activity {
    public static final String PREFS = "brickplay";
    public static final String PREF_STUDS = "classicStuds";
    public static final String PREF_FPS = "showFps";
    public static final String PREF_SHADOWS = "stencilShadows";
    public static final String PREF_SCRIPTS = "runScripts";
    public static final String PREF_HEAD = "avatarHead", PREF_TORSO = "avatarTorso", PREF_LEGS = "avatarLegs";
    public static final String PREF_SOUND = "sound";
    public static final String VERSION = "2.3";
    private static final int PERM = 2;

    private SharedPreferences prefs;
    private float dp;
    private FrameLayout content;
    private int screen; // 0 home, 1 places, 2 browser
    private final List<Entry> entries = new ArrayList<Entry>();
    private String filter = "";
    private File browseDir;
    private HomeArt.AvatarView avatar;

    private static final class Entry {
        final String label, asset; final File file;
        Entry(String label, String asset, File file) { this.label = label; this.asset = asset; this.file = file; }
        @Override public String toString() { return label; }
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        dp = getResources().getDisplayMetrics().density;
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        FrameLayout root = new FrameLayout(this);
        root.addView(new HomeArt.Backdrop(this), new FrameLayout.LayoutParams(-1, -1));
        content = new FrameLayout(this);
        root.addView(content, new FrameLayout.LayoutParams(-1, -1));
        setContentView(root);

        if (Build.VERSION.SDK_INT >= 23
                && checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[] { Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE }, PERM);
        }
        showHome();

        // opened from a file manager
        Intent in = getIntent();
        if (Intent.ACTION_VIEW.equals(in.getAction()) && in.getData() != null) playUri(in.getData());
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        if (screen == 1) showPlaces();
        if (screen == 2) showBrowser(browseDir);
    }

    @Override
    public void onBackPressed() {
        if (screen == 2 && browseDir != null && browseDir.getParentFile() != null && !isRoot(browseDir)) { showBrowser(browseDir.getParentFile()); return; }
        if (screen != 0) { showHome(); return; }
        super.onBackPressed();
    }

    // ------------------------------------------------------------------ home

    private void showHome() {
        screen = 0;
        content.removeAllViews();
        ScrollView sv = new ScrollView(this);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (10 * dp);
        col.setPadding(pad, pad, pad, pad);
        col.setFocusableInTouchMode(true); // keep the search box from opening the keyboard at launch
        sv.addView(col);

        // profile header
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setPadding(pad, pad, pad, pad);
        GradientDrawable hb = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[] { 0x60102A55, 0x80081A38 });
        hb.setCornerRadius(4 * dp);
        hb.setStroke(Math.max(1, (int) dp), 0x40FFFFFF);
        header.setBackgroundDrawable(hb);
        avatar = new HomeArt.AvatarView(this, avatarColors());
        header.addView(avatar, new LinearLayout.LayoutParams((int) (84 * dp), (int) (84 * dp)));
        LinearLayout info = new LinearLayout(this);
        info.setOrientation(LinearLayout.VERTICAL);
        info.setPadding((int) (12 * dp), 0, 0, 0);
        TextView name = text("BrickPlay", 26, Color.WHITE, true);
        name.setShadowLayer(2 * dp, 0, dp, 0xFF000000);
        info.addView(name);
        LinearLayout stats = new LinearLayout(this);
        stats.setOrientation(LinearLayout.HORIZONTAL);
        TextView a = text("▣ " + countPlaces() + " places", 14, 0xFF8CF08C, true);
        TextView s = text("   ｜   ◆ offline", 14, 0xFFF5D76E, true);
        stats.addView(a);
        stats.addView(s);
        info.addView(stats);
        TextView hint = text("Plays .rbxl and .rbxlx place files with their Lua scripts", 12, 0xFFC8D6F0, false);
        hint.setPadding(0, (int) (4 * dp), 0, 0);
        info.addView(hint);
        header.addView(info, new LinearLayout.LayoutParams(0, -2, 1));
        col.addView(header);

        // thin divider like the original's under-header rule
        View rule = new View(this);
        rule.setBackgroundColor(0x50FFFFFF);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, Math.max(1, (int) dp));
        rlp.topMargin = pad;
        col.addView(rule, rlp);

        // search box: filters the places list
        final EditText search = new EditText(this);
        search.setHint("Search places");
        search.setSingleLine(true);
        search.setTextColor(0xFF202020);
        search.setHintTextColor(0xFF9A9A9A);
        search.setTextSize(16);
        search.setPadding((int) (10 * dp), (int) (6 * dp), (int) (10 * dp), (int) (6 * dp));
        GradientDrawable sb = new GradientDrawable();
        sb.setColor(Color.WHITE);
        sb.setCornerRadius(6 * dp);
        sb.setStroke(Math.max(1, (int) dp), 0xFF8EA6CC);
        search.setBackgroundDrawable(sb);
        search.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        search.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override
            public boolean onEditorAction(TextView v, int id, android.view.KeyEvent e) {
                filter = search.getText().toString().trim();
                showPlaces();
                return true;
            }
        });
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-1, -2);
        slp.topMargin = pad;
        slp.bottomMargin = pad;
        col.addView(search, slp);

        // tiles
        String[] labels = { "Places", "Open File", "Settings", "Avatar", "Help", "About" };
        int[] icons = { HomeArt.ICON_PLACES, HomeArt.ICON_FOLDER, HomeArt.ICON_GEAR, HomeArt.ICON_AVATAR, HomeArt.ICON_HELP, HomeArt.ICON_ABOUT };
        boolean wide = getResources().getDisplayMetrics().widthPixels > getResources().getDisplayMetrics().heightPixels;
        int perRow = wide ? 6 : 3;
        LinearLayout row = null;
        for (int i = 0; i < labels.length; i++) {
            if (i % perRow == 0) {
                row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                col.addView(row);
            }
            HomeArt.Tile t = new HomeArt.Tile(this, labels[i], icons[i]);
            final int which = i;
            t.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { tile(which); }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1);
            int m = (int) (4 * dp);
            lp.setMargins(m, m, m, m);
            row.addView(t, lp);
        }
        TextView ver = text(VERSION, 12, 0xFFD8E2F4, false);
        ver.setPadding((int) (4 * dp), (int) (14 * dp), 0, 0);
        col.addView(ver);
        content.addView(sv, new FrameLayout.LayoutParams(-1, -1));
    }

    private void tile(int i) {
        switch (i) {
            case 0: filter = ""; showPlaces(); break;
            case 1: showBrowser(null); break;
            case 2: showSettings(); break;
            case 3: showAvatar(); break;
            case 4: showText("Help",
                    "Places\nPut .rbxl or .rbxlx files in " + mapsDir().getAbsolutePath() + " or Download, then open Places. "
                            + "Or use Open File to find a place anywhere on the phone.\n\n"
                            + "Controls\nLeft thumbstick walks, the round button jumps. Drag anywhere else to turn the camera, "
                            + "pinch to zoom (all the way in for first person). Tap a part with a ClickDetector to click it. "
                            + "Back opens the leave box.\n\n"
                            + "Chat\n/reset respawns. /output shows script output and errors.\n\n"
                            + "Scripts\nScripts in the Workspace run offline with a built-in Lua engine: parts, events (Touched, "
                            + "Changed, Died, Heartbeat...), wait/spawn/delay, Vector3, CFrame, BrickColor, Instance.new, "
                            + "leaderstats, Messages and Hints, tweens and more. Anything that needs the internet "
                            + "(asset ids, data stores, other players) isn't available.");
                break;
            case 5: showText("About",
                    "BrickPlay " + VERSION + "\nAn offline player for classic brick-building place files, for Android 4.0.3 and up. "
                            + "Its renderer, physics, interface and artwork are its own and are drawn in code.\n\n"
                            + "Uses LuaJ 3.0.1 (Lua for Java), Copyright (c) 2007-2014 LuaJ.org, MIT licence: "
                            + "Permission is hereby granted, free of charge, to any person obtaining a copy of this software and "
                            + "associated documentation files, to deal in the Software without restriction, subject to including "
                            + "the copyright notice and this permission notice in all copies. THE SOFTWARE IS PROVIDED \"AS IS\", "
                            + "WITHOUT WARRANTY OF ANY KIND.\n\nNot affiliated with or endorsed by any game company.");
                break;
        }
    }

    // ------------------------------------------------------------------ places list

    private void showPlaces() {
        screen = 1;
        content.removeAllViews();
        LinearLayout col = page(filter.length() > 0 ? "Places matching “" + filter + "”" : "Places");
        scan();
        final List<Entry> shown = new ArrayList<Entry>();
        String f = filter.toLowerCase(Locale.US);
        for (Entry e : entries) if (f.length() == 0 || e.label.toLowerCase(Locale.US).contains(f)) shown.add(e);
        ListView list = list(shown);
        list.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView<?> p, View v, int pos, long id) { play(shown.get(pos)); }
        });
        list.setOnItemLongClickListener(new AdapterView.OnItemLongClickListener() {
            @Override
            public boolean onItemLongClick(AdapterView<?> p, View v, int pos, long id) {
                File f = shown.get(pos).file;
                if (f == null) { showText("Built-in place", "Built-in places are part of the app and can't be deleted."); return true; }
                confirmDelete(f, new Runnable() { public void run() { showPlaces(); } });
                return true;
            }
        });
        col.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        if (!shown.isEmpty()) col.addView(text("Press and hold a place to delete its file.", 12, 0xFFD8E2F4, false));
        if (shown.isEmpty()) col.addView(text("No places found. Use Open File, or copy files to " + mapsDir().getAbsolutePath(), 14, Color.WHITE, false));
        Button open = button("Open File…");
        open.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showBrowser(null); }
        });
        col.addView(open, new LinearLayout.LayoutParams(-1, -2));
    }

    private int countPlaces() {
        scan();
        return entries.size();
    }

    static File mapsDir() { return new File(Environment.getExternalStorageDirectory(), "BrickPlay"); }

    private void scan() {
        entries.clear();
        try {
            String[] demos = getAssets().list("maps");
            if (demos != null) {
                Arrays.sort(demos);
                for (String d : demos) entries.add(new Entry(pretty(d) + "  (built-in)", "maps/" + d, null));
            }
        } catch (Exception ignored) { }
        File ext = Environment.getExternalStorageDirectory();
        File dir = mapsDir();
        if (!dir.exists()) dir.mkdirs();
        List<File> found = new ArrayList<File>();
        collect(dir, found, 3);
        for (String sub : new String[] { "Download", "Downloads", "Documents", "bluetooth", "Bluetooth" }) collect(new File(ext, sub), found, 2);
        sortFiles(found);
        for (File f : found) entries.add(new Entry(f.getName() + "  —  " + f.getParentFile().getName() + "/ · " + (f.length() / 1024) + " KB", null, f));
    }

    private static void sortFiles(List<File> l) {
        File[] a = l.toArray(new File[0]);
        Arrays.sort(a, new Comparator<File>() {
            @Override public int compare(File x, File y) { return x.getName().compareToIgnoreCase(y.getName()); }
        });
        l.clear();
        for (File f : a) if (!l.contains(f)) l.add(f);
    }

    private static void collect(File dir, List<File> out, int depth) {
        File[] files = dir.listFiles();
        if (files == null) return;
        for (File f : files) {
            if (f.isDirectory()) { if (depth > 1) collect(f, out, depth - 1); continue; }
            if (isPlace(f)) out.add(f);
        }
    }

    static boolean isPlace(File f) {
        String n = f.getName().toLowerCase(Locale.US);
        return n.endsWith(".rbxl") || n.endsWith(".rbxlx") || n.endsWith(".rbxm") || n.endsWith(".rbxmx");
    }

    private static String pretty(String file) {
        String s = file.replaceAll("\\.[^.]*$", "").replace('_', ' ');
        StringBuilder b = new StringBuilder();
        for (String w : s.split(" ")) {
            if (w.length() == 0) continue;
            b.append(Character.toUpperCase(w.charAt(0))).append(w.substring(1)).append(' ');
        }
        return b.toString().trim();
    }

    // ------------------------------------------------------------------ built-in file browser

    private static List<File> roots() {
        List<File> r = new ArrayList<File>();
        r.add(Environment.getExternalStorageDirectory());
        for (String p : new String[] { "/storage/extSdCard", "/storage/sdcard1", "/storage/external_SD", "/mnt/extSdCard", "/mnt/external_sd", "/mnt/sdcard/external_sd", "/storage/usbdisk" }) {
            File f = new File(p);
            if (f.isDirectory() && f.canRead() && !r.contains(f)) r.add(f);
        }
        File storage = new File("/storage");
        File[] more = storage.listFiles();
        if (more != null) for (File f : more) if (f.isDirectory() && f.canRead() && !f.getName().equals("emulated") && !f.getName().equals("self") && !r.contains(f)) r.add(f);
        return r;
    }

    private static boolean isRoot(File f) {
        for (File r : roots()) if (r.getAbsolutePath().equals(f.getAbsolutePath())) return true;
        return false;
    }

    /** dir null = list the storage roots. */
    private void showBrowser(final File dir) {
        screen = 2;
        browseDir = dir;
        content.removeAllViews();
        LinearLayout col = page(dir == null ? "Open File" : dir.getAbsolutePath());
        final List<File> items = new ArrayList<File>();
        final List<String> labels = new ArrayList<String>();
        if (dir == null) {
            List<File> rs = roots();
            for (int i = 0; i < rs.size(); i++) {
                items.add(rs.get(i));
                labels.add((i == 0 ? "\u0001Phone storage" : "\u0001" + rs.get(i).getName()) + "   " + rs.get(i).getAbsolutePath());
            }
        } else {
            File parent = isRoot(dir) ? null : dir.getParentFile();
            items.add(parent);
            labels.add("\u0002Up");
            File[] files = dir.listFiles();
            if (files == null) files = new File[0];
            Arrays.sort(files, new Comparator<File>() {
                @Override public int compare(File x, File y) {
                    if (x.isDirectory() != y.isDirectory()) return x.isDirectory() ? -1 : 1;
                    return x.getName().compareToIgnoreCase(y.getName());
                }
            });
            int places = 0;
            for (File f : files) {
                if (f.getName().startsWith(".")) continue;
                if (f.isDirectory()) { items.add(f); labels.add("\u0003" + f.getName()); }
                else if (isPlace(f)) { items.add(f); labels.add("\u0004" + f.getName() + "   (" + (f.length() / 1024) + " KB)"); places++; }
            }
            if (files.length > 0 && places == 0 && items.size() == 1)
                labels.set(0, "\u0002Up        (no folders or place files here)");
        }
        ListView list = new ListView(this);
        list.setCacheColorHint(0);
        list.setAdapter(new ArrayAdapter<String>(this, android.R.layout.simple_list_item_1, labels) {
            @Override
            public View getView(int pos, View convert, ViewGroup parent) {
                TextView tv = (TextView) super.getView(pos, convert, parent);
                String l = getItem(pos);
                int kind = l.length() > 0 && l.charAt(0) < 8 ? l.charAt(0) : 0;
                tv.setText(kind != 0 ? l.substring(1) : l);
                tv.setTextColor(Color.WHITE);
                tv.setTextSize(16);
                int sz = (int) (28 * dp);
                RowIcon ic = new RowIcon(kind);
                ic.setBounds(0, 0, sz, sz);
                tv.setCompoundDrawables(kind != 0 ? ic : null, null, null, null);
                tv.setCompoundDrawablePadding((int) (12 * dp));
                return tv;
            }
        });
        list.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView<?> p, View v, int pos, long id) {
                File f = items.get(pos);
                if (f == null) { showBrowser(null); return; }
                if (f.isDirectory()) showBrowser(f);
                else play(new Entry(f.getName(), null, f));
            }
        });
        list.setOnItemLongClickListener(new AdapterView.OnItemLongClickListener() {
            @Override
            public boolean onItemLongClick(AdapterView<?> p, View v, int pos, long id) {
                File f = items.get(pos);
                if (f == null || f.isDirectory()) return false;
                confirmDelete(f, new Runnable() { public void run() { showBrowser(dir); } });
                return true;
            }
        });
        col.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        Button other = button("Use another app's file picker…");
        other.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { systemPicker(); }
        });
        col.addView(other, new LinearLayout.LayoutParams(-1, -2));
    }

    private static final int PICK_FILE = 1;

    private void systemPicker() {
        Intent i = new Intent(Intent.ACTION_GET_CONTENT);
        i.setType("*/*");
        i.addCategory(Intent.CATEGORY_OPENABLE);
        try {
            startActivityForResult(Intent.createChooser(i, "Choose a .rbxl / .rbxlx file"), PICK_FILE);
        } catch (Exception e) {
            showText("No file picker", "This phone has no other file picker app. Use the built-in browser above.");
        }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        if (req == PICK_FILE && res == RESULT_OK && data != null && data.getData() != null) playUri(data.getData());
    }

    // ------------------------------------------------------------------ settings and avatar

    private void showSettings() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (16 * dp);
        box.setPadding(pad, pad / 2, pad, 0);
        box.addView(setting("Run Lua scripts", PREF_SCRIPTS, true));
        box.addView(setting("Stencil shadows", PREF_SHADOWS, true));
        box.addView(setting("Classic studs on plain plastic parts", PREF_STUDS, true));
        box.addView(setting("Sounds", PREF_SOUND, true));
        box.addView(setting("Show frame rate", PREF_FPS, false));
        new AlertDialog.Builder(this).setTitle("Settings").setView(box).setPositiveButton("Done", null).show();
    }

    private CheckBox setting(String label, final String key, boolean def) {
        CheckBox c = new CheckBox(this);
        c.setTextColor(Color.WHITE);
        c.setText(label);
        c.setChecked(prefs.getBoolean(key, def));
        c.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton b, boolean on) { prefs.edit().putBoolean(key, on).commit(); }
        });
        return c;
    }

    /** Palette for the avatar picker: classic body colours. */
    private static final int[] PALETTE = { 24, 23, 119, 21, 28, 1, 26, 194, 199, 106, 141, 1003, 1010, 1004, 1009, 18, 5, 192, 125, 222, 1016, 37, 102, 45 };

    private int[] avatarColors() {
        return new int[] { argb(prefs.getInt(PREF_HEAD, 24)), argb(prefs.getInt(PREF_TORSO, 23)), argb(prefs.getInt(PREF_LEGS, 119)) };
    }

    private static int argb(int brickColor) { return 0xFF000000 | BrickColors.rgb(brickColor); }

    private void showAvatar() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (12 * dp);
        box.setPadding(pad, pad, pad, pad);
        final HomeArt.AvatarView preview = new HomeArt.AvatarView(this, avatarColors());
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams((int) (110 * dp), (int) (110 * dp));
        plp.gravity = Gravity.CENTER_HORIZONTAL;
        box.addView(preview, plp);
        String[] parts = { "Head and arms", "Torso", "Legs" };
        final String[] keys = { PREF_HEAD, PREF_TORSO, PREF_LEGS };
        for (int k = 0; k < 3; k++) {
            box.addView(text(parts[k], 14, Color.WHITE, true));
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            android.widget.HorizontalScrollView hs = new android.widget.HorizontalScrollView(this);
            hs.addView(row);
            final String key = keys[k];
            for (final int bc : PALETTE) {
                View sw = new View(this);
                GradientDrawable d = new GradientDrawable();
                d.setColor(argb(bc));
                d.setStroke(Math.max(1, (int) dp), 0xFF505050);
                d.setCornerRadius(3 * dp);
                sw.setBackgroundDrawable(d);
                sw.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        prefs.edit().putInt(key, bc).commit();
                        preview.colors = avatarColors();
                        preview.invalidate();
                    }
                });
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams((int) (30 * dp), (int) (30 * dp));
                lp.setMargins((int) (2 * dp), (int) (2 * dp), (int) (2 * dp), (int) (6 * dp));
                row.addView(sw, lp);
            }
            box.addView(hs);
        }
        new AlertDialog.Builder(this).setTitle("Avatar").setView(box)
                .setNeutralButton("Classic colours", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        prefs.edit().remove(PREF_HEAD).remove(PREF_TORSO).remove(PREF_LEGS).commit();
                        refreshAvatar();
                    }
                })
                .setPositiveButton("Done", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) { refreshAvatar(); }
                }).show();
    }

    private void refreshAvatar() {
        if (avatar != null) { avatar.colors = avatarColors(); avatar.invalidate(); }
    }

    // ------------------------------------------------------------------ helpers

    private void showText(String title, String body) {
        TextView tv = text(body, 15, Color.WHITE, false);
        int pad = (int) (16 * dp);
        tv.setPadding(pad, pad, pad, pad);
        ScrollView sv = new ScrollView(this);
        sv.addView(tv);
        new AlertDialog.Builder(this).setTitle(title).setView(sv).setPositiveButton("OK", null).show();
    }

    /** A page with a dark header bar and a back button; returns the column to fill. */
    private LinearLayout page(String title) {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(0xC0081A38);
        int pad = (int) (8 * dp);
        bar.setPadding(pad, pad, pad, pad);
        Button back = button("‹ Back");
        back.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { onBackPressed(); }
        });
        bar.addView(back, new LinearLayout.LayoutParams((int) (86 * dp), (int) (38 * dp)));
        TextView t = text(title, 17, Color.WHITE, true);
        t.setPadding(pad, 0, 0, 0);
        t.setSingleLine(true);
        t.setEllipsize(android.text.TextUtils.TruncateAt.START);
        bar.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
        col.addView(bar);
        content.addView(col, new FrameLayout.LayoutParams(-1, -1));
        return col;
    }

    private ListView list(List<Entry> items) {
        ListView list = new ListView(this);
        list.setCacheColorHint(0);
        list.setAdapter(new ArrayAdapter<Entry>(this, android.R.layout.simple_list_item_1, items) {
            @Override
            public View getView(int pos, View convert, ViewGroup parent) {
                TextView tv = (TextView) super.getView(pos, convert, parent);
                tv.setTextColor(Color.WHITE);
                tv.setTextSize(16);
                int sz = (int) (28 * dp);
                RowIcon ic = new RowIcon(4);
                ic.setBounds(0, 0, sz, sz);
                tv.setCompoundDrawables(ic, null, null, null);
                tv.setCompoundDrawablePadding((int) (12 * dp));
                return tv;
            }
        });
        return list;
    }

    private TextView text(String s, float size, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, size);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    /** Blue glossy button like the era's login button. */
    private Button button(String label) {
        Button b = new Button(this);
        b.setText(label);
        b.setTextColor(Color.WHITE);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[] { 0xFF3D78D8, 0xFF1D4FA6 });
        bg.setCornerRadius(4 * dp);
        bg.setStroke(Math.max(1, (int) dp), 0xFF0E2D66);
        b.setBackgroundDrawable(bg);
        return b;
    }

    /** Asks, then deletes a place file from the phone; refresh runs afterwards to redraw the list. */
    private void confirmDelete(final File f, final Runnable refresh) {
        new AlertDialog.Builder(this)
                .setTitle("Delete this file?")
                .setMessage(f.getName() + "\n" + (f.length() / 1024) + " KB · " + f.getParent()
                        + "\n\nIt is removed from the phone for good.")
                .setPositiveButton("Delete", new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface d, int w) {
                        if (!f.delete() && f.exists()) {
                            showText("Couldn't delete", "The phone didn't allow deleting " + f.getName()
                                    + ". Give BrickPlay storage access in the phone's app settings, or delete it with a file manager.");
                        }
                        refresh.run();
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void play(Entry e) {
        Intent i = new Intent(this, GameActivity.class);
        if (e.asset != null) i.putExtra(GameActivity.EXTRA_ASSET, e.asset);
        else i.setData(Uri.fromFile(e.file));
        startActivity(i);
    }

    private void playUri(Uri u) {
        Intent i = new Intent(this, GameActivity.class);
        i.setData(u);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        startActivity(i);
    }

    /** Small list icons drawn in code (emoji are missing from Android 4 fonts). 1 storage, 2 up, 3 folder, 4 place file. */
    private static final class RowIcon extends android.graphics.drawable.Drawable {
        private final int kind;
        private final android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        RowIcon(int kind) { this.kind = kind; }

        @Override
        public void draw(android.graphics.Canvas c) {
            android.graphics.Rect b = getBounds();
            float w = b.width(), h = b.height(), x = b.left, y = b.top;
            android.graphics.RectF r = new android.graphics.RectF();
            switch (kind) {
                case 1: // storage card
                    p.setColor(0xFF3A3F47);
                    r.set(x + w * 0.2f, y + h * 0.1f, x + w * 0.8f, y + h * 0.9f);
                    c.drawRoundRect(r, w * 0.08f, w * 0.08f, p);
                    p.setColor(0xFFE8C34A);
                    for (int i = 0; i < 4; i++) c.drawRect(x + w * (0.28f + i * 0.12f), y + h * 0.16f, x + w * (0.35f + i * 0.12f), y + h * 0.34f, p);
                    p.setColor(0xFFDDE4EE);
                    c.drawRect(x + w * 0.28f, y + h * 0.5f, x + w * 0.72f, y + h * 0.8f, p);
                    break;
                case 2: { // up arrow
                    p.setColor(0xFFE6EEF9);
                    android.graphics.Path a = new android.graphics.Path();
                    a.moveTo(x + w * 0.5f, y + h * 0.12f);
                    a.lineTo(x + w * 0.88f, y + h * 0.52f);
                    a.lineTo(x + w * 0.64f, y + h * 0.52f);
                    a.lineTo(x + w * 0.64f, y + h * 0.88f);
                    a.lineTo(x + w * 0.36f, y + h * 0.88f);
                    a.lineTo(x + w * 0.36f, y + h * 0.52f);
                    a.lineTo(x + w * 0.12f, y + h * 0.52f);
                    a.close();
                    c.drawPath(a, p);
                    break;
                }
                case 3: // folder
                    p.setColor(0xFFC99A2E);
                    r.set(x + w * 0.06f, y + h * 0.18f, x + w * 0.46f, y + h * 0.4f);
                    c.drawRoundRect(r, w * 0.05f, w * 0.05f, p);
                    p.setColor(0xFFF2C14E);
                    r.set(x + w * 0.06f, y + h * 0.3f, x + w * 0.94f, y + h * 0.84f);
                    c.drawRoundRect(r, w * 0.06f, w * 0.06f, p);
                    break;
                case 4: // red brick with studs
                    p.setColor(0xFFC4281C);
                    r.set(x + w * 0.06f, y + h * 0.38f, x + w * 0.94f, y + h * 0.86f);
                    c.drawRoundRect(r, w * 0.05f, w * 0.05f, p);
                    p.setColor(0xFFE0493B);
                    r.set(x + w * 0.18f, y + h * 0.2f, x + w * 0.42f, y + h * 0.4f);
                    c.drawRoundRect(r, w * 0.04f, w * 0.04f, p);
                    r.set(x + w * 0.58f, y + h * 0.2f, x + w * 0.82f, y + h * 0.4f);
                    c.drawRoundRect(r, w * 0.04f, w * 0.04f, p);
                    p.setColor(0x40000000);
                    c.drawRect(x + w * 0.06f, y + h * 0.74f, x + w * 0.94f, y + h * 0.86f, p);
                    break;
            }
        }

        @Override public void setAlpha(int a) { }
        @Override public void setColorFilter(android.graphics.ColorFilter f) { }
        @Override public int getOpacity() { return android.graphics.PixelFormat.TRANSLUCENT; }
    }
}
