package com.brickplay.lite;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * BrickPlay Lite start screen for old phones, styled like a 2006-2007 games website: a blue banner, a dark blue
 * link bar, a white page with a grey-headed "Games" box listing the built-in and found places as blue links, and
 * a built-in file browser. Long-press a file to delete it. Plain widgets only, so it runs on Android 1.5.
 */
public final class LiteMain extends Activity {
    static final String PREFS = "brickplay_lite", PREF_STUDS = "studs", PREF_SCRIPTS = "scripts", PREF_SOUND = "sound";
    private SharedPreferences prefs;
    private ListView list;
    private TextView title;
    private File dir; // null = places list
    private final List<Object> items = new ArrayList<Object>();
    private final List<String> labels = new ArrayList<String>();
    private ArrayAdapter<String> adapter;

    private static final int LINK = 0xFF0033CC, PAGE = 0xFFFFFFFF, NAV = 0xFF0B3A8C;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        float dp = getResources().getDisplayMetrics().density;
        int pad = (int) (6 * dp);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setBackgroundColor(PAGE);
        // banner
        LinearLayout banner = new LinearLayout(this);
        banner.setOrientation(LinearLayout.VERTICAL);
        banner.setBackgroundDrawable(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[] { 0xFF8DB4E2, 0xFF3D6FB8 }));
        banner.setPadding(pad * 2, pad, pad, pad);
        TextView logo = new TextView(this);
        logo.setText("BrickPlay");
        logo.setTextSize(26);
        logo.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD_ITALIC));
        logo.setTextColor(0xFFFFFFFF);
        logo.setShadowLayer(1.5f, 2, 2, 0xFF102A5C);
        banner.addView(logo);
        TextView tag = new TextView(this);
        tag.setText("Lite  -  play your places, offline");
        tag.setTextSize(11);
        tag.setTextColor(0xFFE8F0FF);
        banner.addView(tag);
        col.addView(banner, new LinearLayout.LayoutParams(-1, -2));
        // link bar
        LinearLayout nav = new LinearLayout(this);
        nav.setOrientation(LinearLayout.HORIZONTAL);
        nav.setBackgroundColor(NAV);
        nav.addView(navLink("Places", new View.OnClickListener() { public void onClick(View v) { showPlaces(); } }));
        nav.addView(navLink("Browse", new View.OnClickListener() {
            public void onClick(View v) { showDir(Environment.getExternalStorageDirectory()); }
        }));
        nav.addView(navLink("Help", new View.OnClickListener() { public void onClick(View v) { about(LiteMain.this); } }));
        col.addView(nav, new LinearLayout.LayoutParams(-1, -2));
        // settings
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(pad, 0, pad, 0);
        row.addView(check("Scripts", PREF_SCRIPTS), new LinearLayout.LayoutParams(0, -2, 1));
        row.addView(check("Studs", PREF_STUDS), new LinearLayout.LayoutParams(0, -2, 1));
        row.addView(check("Sounds", PREF_SOUND), new LinearLayout.LayoutParams(0, -2, 1));
        col.addView(row);
        // the "Games" box: grey header strip, thin grey border
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundColor(0xFF999999);
        box.setPadding(1, 1, 1, 1);
        title = new TextView(this);
        title.setTextSize(14);
        title.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
        title.setTextColor(0xFF000000);
        title.setPadding(pad, pad / 2, pad, pad / 2);
        title.setBackgroundDrawable(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[] { 0xFFEEEEEE, 0xFFC9C9C9 }));
        box.addView(title, new LinearLayout.LayoutParams(-1, -2));
        list = new ListView(this);
        list.setBackgroundColor(PAGE);
        list.setCacheColorHint(PAGE);
        list.setDivider(new android.graphics.drawable.ColorDrawable(0xFFDDDDDD));
        list.setDividerHeight(1);
        adapter = new ArrayAdapter<String>(this, android.R.layout.simple_list_item_1, labels) {
            @Override
            public View getView(int pos, View convert, ViewGroup parent) {
                TextView tv = (TextView) super.getView(pos, convert, parent);
                tv.setTextSize(15);
                tv.setTextColor(LINK);
                tv.setPaintFlags(tv.getPaintFlags() | android.graphics.Paint.UNDERLINE_TEXT_FLAG);
                tv.setBackgroundColor(pos % 2 == 0 ? PAGE : 0xFFEEF3FB);
                return tv;
            }
        };
        list.setAdapter(adapter);
        list.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            public void onItemClick(AdapterView<?> p, View v, int pos, long id) { pick(items.get(pos)); }
        });
        list.setOnItemLongClickListener(new AdapterView.OnItemLongClickListener() {
            public boolean onItemLongClick(AdapterView<?> p, View v, int pos, long id) { return delete(items.get(pos)); }
        });
        box.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(-1, 0, 1);
        bl.setMargins(pad, 0, pad, 0);
        col.addView(box, bl);
        TextView foot = new TextView(this);
        foot.setText("Tip: hold a place file to delete it.");
        foot.setTextSize(11);
        foot.setTextColor(0xFF666666);
        foot.setGravity(android.view.Gravity.CENTER);
        foot.setPadding(pad, pad / 2, pad, pad / 2);
        col.addView(foot, new LinearLayout.LayoutParams(-1, -2));
        setContentView(col);
        showPlaces();
    }

    private TextView navLink(String label, View.OnClickListener l) {
        TextView t = new TextView(this);
        float dp = getResources().getDisplayMetrics().density;
        t.setText(label);
        t.setTextSize(14);
        t.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
        t.setTextColor(0xFFFFFFFF);
        t.setPadding((int) (10 * dp), (int) (5 * dp), (int) (10 * dp), (int) (5 * dp));
        t.setClickable(true);
        t.setOnClickListener(l);
        return t;
    }

    /** Long-press: delete a place file (after asking). Built-in places and folders can't be deleted. */
    private boolean delete(Object o) {
        if (o instanceof String) {
            new AlertDialog.Builder(this).setMessage("Built-in places can't be deleted.").setPositiveButton("OK", null).show();
            return true;
        }
        final File f = (File) o;
        if (f.isDirectory()) return false;
        new AlertDialog.Builder(this).setTitle("Delete file?").setMessage(f.getName() + "\n\nThis removes it from the SD card.")
                .setPositiveButton("Delete", new android.content.DialogInterface.OnClickListener() {
                    public void onClick(android.content.DialogInterface d, int w) {
                        if (!f.delete()) {
                            new AlertDialog.Builder(LiteMain.this).setMessage("Couldn't delete " + f.getName() + ".")
                                    .setPositiveButton("OK", null).show();
                        }
                        if (dir != null) showDir(dir); else showPlaces();
                    }
                }).setNegativeButton("Cancel", null).show();
        return true;
    }

    private CheckBox check(String label, final String key) {
        CheckBox c = new CheckBox(this);
        c.setText(label);
        c.setTextColor(0xFF000000);
        c.setChecked(prefs.getBoolean(key, true));
        c.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            public void onCheckedChanged(CompoundButton b, boolean on) { prefs.edit().putBoolean(key, on).commit(); }
        });
        return c;
    }

    @Override
    public boolean onCreateOptionsMenu(android.view.Menu m) {
        m.add("About");
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(android.view.MenuItem i) {
        about(this);
        return true;
    }

    @Override
    public boolean onKeyDown(int code, android.view.KeyEvent e) {
        if (code == android.view.KeyEvent.KEYCODE_BACK && dir != null) {
            File up = dir.getParentFile();
            if (up != null && up.canRead() && !dir.equals(Environment.getExternalStorageDirectory())) showDir(up);
            else showPlaces();
            return true;
        }
        return super.onKeyDown(code, e);
    }

    private void showPlaces() {
        dir = null;
        title.setText("Games");
        items.clear();
        labels.clear();
        try {
            String[] demos = getAssets().list("maps");
            if (demos != null) {
                Arrays.sort(demos);
                for (String d : demos) { items.add("maps/" + d); labels.add(d + "  (built-in)"); }
            }
        } catch (Exception ignored) { }
        adapter.notifyDataSetChanged();
        // the whole SD card is searched on a background thread (old cards are slow), then the list fills in
        final int scan = ++scanId;
        final File ext = Environment.getExternalStorageDirectory();
        items.add(ext);
        labels.add("Searching the SD card for places…");
        adapter.notifyDataSetChanged();
        new Thread(new Runnable() {
            public void run() {
                final List<File> found = new ArrayList<File>();
                int[] budget = { 40000 };
                collect(ext, found, 10, budget);
                java.util.Collections.sort(found, new Comparator<File>() {
                    public int compare(File a, File b) { return a.getName().compareToIgnoreCase(b.getName()); }
                });
                runOnUiThread(new Runnable() {
                    public void run() {
                        if (scan != scanId || dir != null) return; // left the list meanwhile
                        int last = items.size() - 1;
                        items.remove(last);
                        labels.remove(last);
                        for (File f : found) {
                            File parent = f.getParentFile();
                            items.add(f);
                            labels.add(f.getName() + "  —  " + (parent != null ? parent.getName() : "") + "/");
                        }
                        if (found.isEmpty()) { items.add(ext); labels.add("No place files found. Tap to browse the SD card…"); }
                        adapter.notifyDataSetChanged();
                    }
                });
            }
        }, "place-search").start();
    }

    private int scanId;

    @Override
    protected void onResume() {
        super.onResume();
        // files copied or downloaded while the app was in the background show up when coming back
        if (adapter == null || !started) { started = true; return; }
        if (dir != null) showDir(dir); else showPlaces();
    }

    private boolean started;

    private static void collect(File d, List<File> out, int depth, int[] budget) {
        File[] fs = d.listFiles();
        if (fs == null) return;
        for (File f : fs) {
            if (--budget[0] < 0) return;
            String n = f.getName();
            if (n.startsWith(".") || n.equals("LOST.DIR")) continue;
            if (f.isDirectory()) { if (depth > 1) collect(f, out, depth - 1, budget); }
            else if (isPlace(f)) out.add(f);
        }
    }

    /**
     * A place or model file: by name (also when a download added to it, as in "game.rbxl.txt" or "game.rbxl(1)"),
     * or, for files saved with a generic name (.bin, .txt, .xml, .dat, no extension), by what the file starts with.
     */
    static boolean isPlace(File f) {
        String n = f.getName().toLowerCase(Locale.US);
        if (n.indexOf(".rbxl") >= 0 || n.indexOf(".rbxm") >= 0) return true;
        int dot = n.lastIndexOf('.');
        String ext = dot < 0 ? "" : n.substring(dot + 1);
        if (!(ext.equals("") || ext.equals("bin") || ext.equals("txt") || ext.equals("xml") || ext.equals("dat")
                || ext.equals("tmp") || ext.equals("download") || ext.equals("htm"))) return false;
        long len = f.length();
        if (len < 32 || len > 64L << 20) return false;
        java.io.InputStream in = null;
        try {
            in = new java.io.FileInputStream(f);
            byte[] head = new byte[128];
            int got = 0, r;
            while (got < head.length && (r = in.read(head, got, head.length - got)) > 0) got += r;
            String h = new String(head, 0, got, "ISO-8859-1");
            return h.indexOf("<roblox") >= 0;
        } catch (Exception e) {
            return false;
        } finally {
            if (in != null) try { in.close(); } catch (Exception ignored) { }
        }
    }

    private void showDir(File d) {
        dir = d;
        title.setText(d.getAbsolutePath());
        items.clear();
        labels.clear();
        items.add(d.getParentFile() != null ? d.getParentFile() : d);
        labels.add("[ Up ]");
        File[] fs = d.listFiles();
        if (fs == null) fs = new File[0];
        Arrays.sort(fs, new Comparator<File>() {
            public int compare(File a, File b) {
                if (a.isDirectory() != b.isDirectory()) return a.isDirectory() ? -1 : 1;
                return a.getName().compareToIgnoreCase(b.getName());
            }
        });
        for (File f : fs) {
            if (f.getName().startsWith(".")) continue;
            if (f.isDirectory()) { items.add(f); labels.add("[" + f.getName() + "]"); }
            else if (isPlace(f)) { items.add(f); labels.add(f.getName() + "  (" + (f.length() / 1024) + " KB)"); }
        }
        adapter.notifyDataSetChanged();
        list.setSelection(0);
    }

    private void pick(Object o) {
        if (o instanceof String) {
            Intent i = new Intent(this, LiteGame.class);
            i.putExtra(LiteGame.EXTRA_ASSET, (String) o);
            startActivity(i);
        } else {
            File f = (File) o;
            if (f.isDirectory()) { showDir(f); return; }
            Intent i = new Intent(this, LiteGame.class);
            i.setData(Uri.fromFile(f));
            startActivity(i);
        }
    }

    static void about(Activity a) {
        new AlertDialog.Builder(a).setTitle("BrickPlay Lite").setMessage(
                "An offline player for brick-building place files, for Android 1.5 and up.\n\n"
                + "Tap a place to play it. Browse finds .rbxl / .rbxlx files on the SD card. Hold a file to delete it.\n\n"
                + "In a game: drag the stick to walk, tap the jump button, drag elsewhere to look around.\n\n"
                + "Uses LuaJ 3.0.1 (MIT licence).")
                .setPositiveButton("OK", null).show();
    }
}
