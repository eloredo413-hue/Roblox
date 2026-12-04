package com.brickplay.io;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

/**
 * Streaming reader for the XML place format (.rbxlx, and old .rbxl files that are XML).
 * Uses a tiny built-in XML tokenizer so it behaves the same on every Android version.
 */
public final class XmlPlaceReader {
    private final char[] s;
    private int p;

    private final HashMap<String, Instance> byRef = new HashMap<String, Instance>();
    private final List<Object[]> pendingRefs = new ArrayList<Object[]>(); // {Instance, propName, refString}

    public XmlPlaceReader(byte[] data) throws IOException {
        this.s = new String(data, "UTF-8").toCharArray();
    }

    public Instance read() throws IOException {
        Instance root = new Instance("DataModel");
        List<Instance> stack = new ArrayList<Instance>();
        stack.add(root);
        boolean inProps = false;
        // property state
        String propType = null, propName = null;
        int propDepth = 0;
        StringBuilder propText = new StringBuilder();
        HashMap<String, String> propFields = new HashMap<String, String>();
        String fieldName = null;
        StringBuilder fieldText = new StringBuilder();

        while (true) {
            int t = next();
            if (t == EOF) break;
            if (t == START || t == EMPTY) {
                String name = tagName;
                if (propType != null) {
                    propDepth++;
                    if (propDepth == 1) { fieldName = name; fieldText.setLength(0); }
                    if (t == EMPTY) {
                        if (propDepth == 1) propFields.put(fieldName, "");
                        propDepth--;
                    }
                    continue;
                }
                if (name.equals("Item")) {
                    Instance in = new Instance(attr("class", "Instance"));
                    String ref = attrs.get("referent");
                    if (ref != null) byRef.put(ref, in);
                    in.setParent(stack.get(stack.size() - 1));
                    if (t == START) stack.add(in);
                } else if (name.equals("Properties")) {
                    inProps = t == START;
                } else if (inProps) {
                    propType = name;
                    propName = attr("name", "");
                    propText.setLength(0);
                    propFields.clear();
                    propDepth = 0;
                    if (t == EMPTY) {
                        storeProp(stack.get(stack.size() - 1), propType, propName, "", propFields);
                        propType = null;
                    }
                }
            } else if (t == TEXT) {
                if (propType != null) {
                    if (propDepth == 0) propText.append(text);
                    else if (propDepth == 1) fieldText.append(text);
                }
            } else if (t == END) {
                String name = tagName;
                if (propType != null) {
                    if (propDepth == 0) {
                        storeProp(stack.get(stack.size() - 1), propType, propName, propText.toString(), propFields);
                        propType = null;
                    } else {
                        if (propDepth == 1) propFields.put(fieldName, fieldText.toString());
                        propDepth--;
                    }
                    continue;
                }
                if (name.equals("Item")) {
                    if (stack.size() > 1) stack.remove(stack.size() - 1);
                } else if (name.equals("Properties")) {
                    inProps = false;
                }
            }
        }
        for (Object[] pr : pendingRefs) {
            Instance target = byRef.get((String) pr[2]);
            if (target != null) ((Instance) pr[0]).props.put((String) pr[1], new Values.Ref(target));
        }
        return root;
    }

    private void storeProp(Instance in, String type, String name, String text, HashMap<String, String> f) {
        try {
            if (name.equals("ClusterGridV3")) { in.props.put(name, com.brickplay.world.LegacyTerrain.base64(text)); return; }
            Object v = convert(type, text.trim(), f);
            if (type.equals("Ref")) {
                String r = text.trim();
                if (r.length() > 0 && !r.equals("null")) pendingRefs.add(new Object[] { in, name, r });
                return;
            }
            if (v != null) in.props.put(name, v);
        } catch (NumberFormatException e) {
            // ignore malformed values
        }
    }

    private static float f(HashMap<String, String> m, String k) {
        String v = m.get(k);
        if (v == null) return 0;
        v = v.trim();
        if (v.equalsIgnoreCase("INF")) return Float.POSITIVE_INFINITY;
        if (v.equalsIgnoreCase("-INF")) return Float.NEGATIVE_INFINITY;
        if (v.equalsIgnoreCase("NAN")) return 0;
        return Float.parseFloat(v);
    }

    private static Object convert(String type, String t, HashMap<String, String> f) {
        if (type.equals("string") || type.equals("ProtectedString") || type.equals("Content")) return t.length() == 0 && !f.isEmpty() ? f.get("url") : t;
        if (type.equals("bool")) return t.equalsIgnoreCase("true");
        if (type.equals("int")) return (int) Long.parseLong(t);
        if (type.equals("int64")) return Long.parseLong(t);
        if (type.equals("token")) return (int) Long.parseLong(t);
        if (type.equals("float")) return parseFloat(t);
        if (type.equals("double")) return Double.parseDouble(fixInf(t));
        if (type.equals("BrickColor")) return new Values.BrickColor((int) Long.parseLong(t));
        if (type.equals("Vector3")) return new Values.Vec3(f(f, "X"), f(f, "Y"), f(f, "Z"));
        if (type.equals("Color3") || type.equals("Color3uint8")) {
            if (f.containsKey("R")) return new Values.Color3(f(f, "R"), f(f, "G"), f(f, "B"));
            long v = Long.parseLong(t);
            return new Values.Color3(((v >> 16) & 255) / 255f, ((v >> 8) & 255) / 255f, (v & 255) / 255f);
        }
        if (type.equals("CoordinateFrame") || type.equals("CFrame")) {
            if (!f.containsKey("X") && f.containsKey("CFrame")) return null;
            float[] r = { f(f, "R00"), f(f, "R01"), f(f, "R02"), f(f, "R10"), f(f, "R11"), f(f, "R12"), f(f, "R20"), f(f, "R21"), f(f, "R22") };
            if (!f.containsKey("R00")) r = new float[] { 1, 0, 0, 0, 1, 0, 0, 0, 1 };
            return new Values.CFrame(f(f, "X"), f(f, "Y"), f(f, "Z"), r);
        }
        return null;
    }

    private static String fixInf(String t) {
        if (t.equalsIgnoreCase("INF")) return "Infinity";
        if (t.equalsIgnoreCase("-INF")) return "-Infinity";
        if (t.equalsIgnoreCase("NAN")) return "NaN";
        return t;
    }

    private static float parseFloat(String t) { return Float.parseFloat(fixInf(t)); }

    // ------------------------------------------------------------------ tokenizer

    private static final int EOF = 0, START = 1, END = 2, EMPTY = 3, TEXT = 4;
    private String tagName;
    private String text;
    private final HashMap<String, String> attrs = new HashMap<String, String>();

    private String attr(String k, String def) {
        String v = attrs.get(k);
        return v == null ? def : v;
    }

    private boolean startsWith(String str) {
        if (p + str.length() > s.length) return false;
        for (int i = 0; i < str.length(); i++) if (s[p + i] != str.charAt(i)) return false;
        return true;
    }

    private int indexOf(String str, int from) {
        outer:
        for (int i = from; i <= s.length - str.length(); i++) {
            for (int k = 0; k < str.length(); k++) if (s[i + k] != str.charAt(k)) continue outer;
            return i;
        }
        return -1;
    }

    private int next() throws IOException {
        while (true) {
            if (p >= s.length) return EOF;
            if (s[p] != '<') {
                int e = p;
                while (e < s.length && s[e] != '<') e++;
                text = decode(p, e);
                p = e;
                return TEXT;
            }
            if (startsWith("<!--")) {
                int e = indexOf("-->", p + 4);
                p = e < 0 ? s.length : e + 3;
                continue;
            }
            if (startsWith("<![CDATA[")) {
                int e = indexOf("]]>", p + 9);
                if (e < 0) e = s.length;
                text = new String(s, p + 9, e - p - 9);
                p = Math.min(s.length, e + 3);
                return TEXT;
            }
            if (startsWith("<?") || startsWith("<!")) {
                int e = indexOf(">", p);
                p = e < 0 ? s.length : e + 1;
                continue;
            }
            if (startsWith("</")) {
                int e = indexOf(">", p);
                if (e < 0) throw new IOException("xml: unterminated end tag");
                tagName = new String(s, p + 2, e - p - 2).trim();
                p = e + 1;
                return END;
            }
            // start tag
            p++;
            int ns = p;
            while (p < s.length && !isSpace(s[p]) && s[p] != '>' && s[p] != '/') p++;
            tagName = new String(s, ns, p - ns);
            attrs.clear();
            while (true) {
                while (p < s.length && isSpace(s[p])) p++;
                if (p >= s.length) throw new IOException("xml: unterminated tag");
                if (s[p] == '>') { p++; return START; }
                if (s[p] == '/' ) { p++; while (p < s.length && s[p] != '>') p++; p++; return EMPTY; }
                int ks = p;
                while (p < s.length && s[p] != '=' && !isSpace(s[p]) && s[p] != '>') p++;
                String key = new String(s, ks, p - ks);
                while (p < s.length && isSpace(s[p])) p++;
                if (p < s.length && s[p] == '=') {
                    p++;
                    while (p < s.length && isSpace(s[p])) p++;
                    char q = s[p];
                    if (q == '"' || q == '\'') {
                        int vs = ++p;
                        while (p < s.length && s[p] != q) p++;
                        attrs.put(key, decode(vs, p));
                        p++;
                    } else {
                        int vs = p;
                        while (p < s.length && !isSpace(s[p]) && s[p] != '>') p++;
                        attrs.put(key, decode(vs, p));
                    }
                } else attrs.put(key, "");
            }
        }
    }

    private static boolean isSpace(char c) { return c == ' ' || c == '\t' || c == '\n' || c == '\r'; }

    private String decode(int a, int b) {
        int amp = -1;
        for (int i = a; i < b; i++) if (s[i] == '&') { amp = i; break; }
        if (amp < 0) return new String(s, a, b - a);
        StringBuilder sb = new StringBuilder(b - a);
        for (int i = a; i < b; i++) {
            char c = s[i];
            if (c != '&') { sb.append(c); continue; }
            int semi = -1;
            for (int k = i + 1; k < b && k < i + 12; k++) if (s[k] == ';') { semi = k; break; }
            if (semi < 0) { sb.append(c); continue; }
            String ent = new String(s, i + 1, semi - i - 1);
            if (ent.equals("lt")) sb.append('<');
            else if (ent.equals("gt")) sb.append('>');
            else if (ent.equals("amp")) sb.append('&');
            else if (ent.equals("quot")) sb.append('"');
            else if (ent.equals("apos")) sb.append('\'');
            else if (ent.startsWith("#")) {
                try {
                    int cp = ent.startsWith("#x") || ent.startsWith("#X") ? Integer.parseInt(ent.substring(2), 16) : Integer.parseInt(ent.substring(1));
                    sb.append(Character.toChars(cp));
                } catch (Exception e) { sb.append('&').append(ent).append(';'); }
            } else { sb.append('&').append(ent).append(';'); }
            i = semi;
        }
        return sb.toString();
    }
}
