package com.brickplay.ui;

import android.Manifest;
import android.app.Activity;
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
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/** Place picker: built-in demo places plus .rbxl / .rbxlx files found on the device. */
public final class MainActivity extends Activity {
    public static final String PREFS = "brickplay";
    public static final String PREF_STUDS = "classicStuds";
    public static final String PREF_FPS = "showFps";
    public static final String PREF_SHADOWS = "stencilShadows";
    private static final int PICK_FILE = 1, PERM = 2;

    private final List<Entry> entries = new ArrayList<Entry>();
    private ArrayAdapter<Entry> adapter;
    private TextView empty;

    private static final class Entry {
        final String label, asset; final File file;
        Entry(String label, String asset, File file) { this.label = label; this.asset = asset; this.file = file; }
        @Override public String toString() { return label; }
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        float dp = getResources().getDisplayMetrics().density;
        final SharedPreferences prefs = getSharedPreferences(PREFS, MODE_PRIVATE);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.rgb(34, 38, 46));
        int pad = (int) (16 * dp);
        root.setPadding(pad, pad, pad, pad);

        TextView title = new TextView(this);
        title.setText("BrickPlay");
        title.setTextColor(Color.WHITE);
        title.setTextSize(30);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(title);
        TextView sub = new TextView(this);
        sub.setText("Offline player for .rbxl and .rbxlx place files.\nPut your files in " + mapsDir().getAbsolutePath()
                + " or use Open file.");
        sub.setTextColor(Color.rgb(190, 196, 208));
        sub.setTextSize(13);
        sub.setPadding(0, (int) (4 * dp), 0, (int) (12 * dp));
        root.addView(sub);

        LinearLayout buttons = new LinearLayout(this);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        Button open = button("Open file…", Color.rgb(0, 150, 110), dp);
        open.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { pickFile(); }
        });
        Button refresh = button("Refresh", Color.rgb(70, 80, 100), dp);
        refresh.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { scan(); }
        });
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        blp.rightMargin = (int) (8 * dp);
        buttons.addView(open, blp);
        buttons.addView(refresh, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        root.addView(buttons);

        CheckBox studs = check("Classic studs on plain plastic parts", prefs.getBoolean(PREF_STUDS, true));
        studs.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton c, boolean on) { prefs.edit().putBoolean(PREF_STUDS, on).commit(); }
        });
        root.addView(studs);
        CheckBox sh = check("Stencil shadows", prefs.getBoolean(PREF_SHADOWS, true));
        sh.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton c, boolean on) { prefs.edit().putBoolean(PREF_SHADOWS, on).commit(); }
        });
        root.addView(sh);
        CheckBox fps = check("Show frame rate", prefs.getBoolean(PREF_FPS, false));
        fps.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton c, boolean on) { prefs.edit().putBoolean(PREF_FPS, on).commit(); }
        });
        root.addView(fps);

        ListView list = new ListView(this);
        adapter = new ArrayAdapter<Entry>(this, android.R.layout.simple_list_item_1, entries) {
            @Override
            public View getView(int pos, View convert, ViewGroup parent) {
                TextView tv = (TextView) super.getView(pos, convert, parent);
                tv.setTextColor(Color.WHITE);
                return tv;
            }
        };
        list.setAdapter(adapter);
        list.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView<?> p, View v, int pos, long id) { play(entries.get(pos)); }
        });
        empty = new TextView(this);
        empty.setTextColor(Color.rgb(150, 156, 168));
        empty.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(-1, 0, 1);
        llp.topMargin = (int) (8 * dp);
        root.addView(list, llp);
        setContentView(root);

        if (Build.VERSION.SDK_INT >= 23
                && checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[] { Manifest.permission.READ_EXTERNAL_STORAGE }, PERM);
        }
        scan();

        // opened from a file manager
        Intent in = getIntent();
        if (Intent.ACTION_VIEW.equals(in.getAction()) && in.getData() != null) playUri(in.getData());
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] results) { scan(); }

    private Button button(String text, int color, float dp) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextColor(Color.WHITE);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(color);
        bg.setCornerRadius(8 * dp);
        b.setBackgroundDrawable(bg);
        return b;
    }

    private CheckBox check(String text, boolean on) {
        CheckBox c = new CheckBox(this);
        c.setText(text);
        c.setTextColor(Color.rgb(220, 224, 232));
        c.setChecked(on);
        return c;
    }

    static File mapsDir() { return new File(Environment.getExternalStorageDirectory(), "BrickPlay"); }

    private void scan() {
        entries.clear();
        try {
            String[] demos = getAssets().list("maps");
            if (demos != null) {
                Arrays.sort(demos);
                for (String d : demos) entries.add(new Entry("★ " + pretty(d) + "  (built-in)", "maps/" + d, null));
            }
        } catch (Exception ignored) { }
        File dir = mapsDir();
        if (!dir.exists()) dir.mkdirs();
        List<File> found = new ArrayList<File>();
        collect(dir, found, 2);
        collect(new File(Environment.getExternalStorageDirectory(), "Download"), found, 1);
        Collections_sort(found);
        for (File f : found) entries.add(new Entry(f.getName() + "  —  " + f.getParentFile().getName() + "/ · " + (f.length() / 1024) + " KB", null, f));
        adapter.notifyDataSetChanged();
    }

    private static void Collections_sort(List<File> l) {
        File[] a = l.toArray(new File[0]);
        Arrays.sort(a, new Comparator<File>() {
            @Override public int compare(File x, File y) { return x.getName().compareToIgnoreCase(y.getName()); }
        });
        l.clear();
        l.addAll(Arrays.asList(a));
    }

    private static void collect(File dir, List<File> out, int depth) {
        File[] files = dir.listFiles();
        if (files == null) return;
        for (File f : files) {
            if (f.isDirectory()) { if (depth > 1) collect(f, out, depth - 1); continue; }
            String n = f.getName().toLowerCase(Locale.US);
            if (n.endsWith(".rbxl") || n.endsWith(".rbxlx") || n.endsWith(".rbxm") || n.endsWith(".rbxmx")) out.add(f);
        }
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

    private void pickFile() {
        Intent i = new Intent(Intent.ACTION_GET_CONTENT);
        i.setType("*/*");
        i.addCategory(Intent.CATEGORY_OPENABLE);
        try {
            startActivityForResult(Intent.createChooser(i, "Choose a .rbxl / .rbxlx file"), PICK_FILE);
        } catch (Exception e) {
            Toast.makeText(this, "No file picker on this device. Copy files to " + mapsDir().getAbsolutePath(), Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        if (req == PICK_FILE && res == RESULT_OK && data != null && data.getData() != null) playUri(data.getData());
    }
}
