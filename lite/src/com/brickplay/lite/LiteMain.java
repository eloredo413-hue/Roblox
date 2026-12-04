package com.brickplay.lite;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Typeface;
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
 * BrickPlay Lite start screen for old phones: built-in and found places in one list, a built-in file browser,
 * and two settings. Plain widgets only, so it runs on Android 1.5.
 */
public final class LiteMain extends Activity {
    static final String PREFS = "brickplay_lite", PREF_STUDS = "studs", PREF_SCRIPTS = "scripts";
    private SharedPreferences prefs;
    private ListView list;
    private TextView title;
    private File dir; // null = places list
    private final List<Object> items = new ArrayList<Object>();
    private final List<String> labels = new ArrayList<String>();
    private ArrayAdapter<String> adapter;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setBackgroundColor(0xFF1A4596);
        title = new TextView(this);
        title.setTextSize(20);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(0xFFFFFFFF);
        title.setPadding(10, 8, 10, 8);
        title.setBackgroundColor(0xFF0E2A63);
        col.addView(title);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.addView(check("Lua scripts", PREF_SCRIPTS), new LinearLayout.LayoutParams(0, -2, 1));
        row.addView(check("Studs", PREF_STUDS), new LinearLayout.LayoutParams(0, -2, 1));
        Button browse = new Button(this);
        browse.setText("Browse…");
        browse.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { showDir(Environment.getExternalStorageDirectory()); }
        });
        row.addView(browse);
        col.addView(row);
        list = new ListView(this);
        list.setCacheColorHint(0);
        adapter = new ArrayAdapter<String>(this, android.R.layout.simple_list_item_1, labels) {
            @Override
            public View getView(int pos, View convert, ViewGroup parent) {
                TextView tv = (TextView) super.getView(pos, convert, parent);
                tv.setTextColor(0xFFFFFFFF);
                return tv;
            }
        };
        list.setAdapter(adapter);
        list.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            public void onItemClick(AdapterView<?> p, View v, int pos, long id) { pick(items.get(pos)); }
        });
        col.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(col);
        showPlaces();
    }

    private CheckBox check(String label, final String key) {
        CheckBox c = new CheckBox(this);
        c.setText(label);
        c.setTextColor(0xFFFFFFFF);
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
        title.setText("BrickPlay Lite · Places");
        items.clear();
        labels.clear();
        try {
            String[] demos = getAssets().list("maps");
            if (demos != null) {
                Arrays.sort(demos);
                for (String d : demos) { items.add("maps/" + d); labels.add(d + "  (built-in)"); }
            }
        } catch (Exception ignored) { }
        File ext = Environment.getExternalStorageDirectory();
        List<File> found = new ArrayList<File>();
        for (String sub : new String[] { "BrickPlay", "Download", "download", "Downloads", "bluetooth", "Bluetooth" }) collect(new File(ext, sub), found, 2);
        collect(ext, found, 1);
        for (File f : found) { items.add(f); labels.add(f.getName() + "  —  " + f.getParentFile().getName() + "/"); }
        if (found.isEmpty()) { items.add(ext); labels.add("No place files found. Tap to browse the SD card…"); }
        adapter.notifyDataSetChanged();
    }

    private static void collect(File d, List<File> out, int depth) {
        File[] fs = d.listFiles();
        if (fs == null) return;
        for (File f : fs) {
            if (f.isDirectory()) { if (depth > 1) collect(f, out, depth - 1); }
            else if (isPlace(f) && !out.contains(f)) out.add(f);
        }
    }

    static boolean isPlace(File f) {
        String n = f.getName().toLowerCase(Locale.US);
        return n.endsWith(".rbxl") || n.endsWith(".rbxlx") || n.endsWith(".rbxm") || n.endsWith(".rbxmx");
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
                "An offline player for brick-building place files, for Android 1.5 and up. Uses LuaJ 3.0.1 (MIT licence).")
                .setPositiveButton("OK", null).show();
    }
}
