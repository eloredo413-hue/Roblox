package com.brickplay.io;

import java.io.IOException;
import java.io.UnsupportedEncodingException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

/**
 * Streaming reader for the XML place format (.rbxlx, and old .rbxl files that are XML, as all 2006-2012 places are).
 * Uses a tiny built-in XML tokenizer that works on the file's bytes, so it behaves the same on every Android
 * version and stays light on old phones (Android 1.5 has a 16 MB heap and no JIT):
 * <ul>
 * <li>no copy of the whole file as a String or char array (that alone was 4x the file size);</li>
 * <li>text between tags is only made into a String when a property needs it; numbers are parsed from the bytes;</li>
 * <li>tag and property names are shared (one String per distinct name, not one per occurrence);</li>
 * <li>old physics properties nothing here reads (surface ParamA/ParamB/SurfaceInput, Elasticity, Friction,
 * RotVelocity, DraggingV1) are not kept: they were a third of an old place's memory.</li>
 * </ul>
 */
public final class XmlPlaceReader {
    private final byte[] s;
    private int p;

    private final HashMap<String, Instance> byRef = new HashMap<String, Instance>();
    private final List<Object[]> pendingRefs = new ArrayList<Object[]>(); // {Instance, propName, refString}

    public XmlPlaceReader(byte[] data) throws IOException {
        this.s = data;
    }

    // ------------------------------------------------------------------ the fields of a compound property (X, Y, Z, R00...)

    private static final int MAX_FIELDS = 16;
    private final String[] fieldNames = new String[MAX_FIELDS];
    private final int[] fieldStart = new int[MAX_FIELDS], fieldEnd = new int[MAX_FIELDS];
    private int fieldCount;

    private int field(String name) {
        for (int i = 0; i < fieldCount; i++) if (fieldNames[i] == name) return i; // names are interned
        return -1;
    }

    private float f(String name) {
        int i = field(name);
        if (i < 0) return 0;
        return parseFloat(fieldStart[i], fieldEnd[i]);
    }

    private boolean has(String name) { return field(name) >= 0; }

    public Instance read() throws IOException {
        Instance root = new Instance("DataModel");
        List<Instance> stack = new ArrayList<Instance>();
        stack.add(root);
        boolean inProps = false;
        // property state
        String propType = null, propName = null;
        int propDepth = 0;
        int textA = -1, textB = -1;              // the property's text, when it is one piece
        StringBuilder propText = null;           // when it is several pieces (CDATA and text mixed)
        int fieldIdx = -1;
        String fieldName = null;

        while (true) {
            int t = next();
            if (t == EOF) break;
            if (t == START || t == EMPTY) {
                String name = tagName;
                if (propType != null) {
                    propDepth++;
                    if (propDepth == 1) {
                        fieldName = name;
                        fieldIdx = fieldCount < MAX_FIELDS ? fieldCount++ : -1;
                        if (fieldIdx >= 0) { fieldNames[fieldIdx] = name; fieldStart[fieldIdx] = fieldEnd[fieldIdx] = 0; }
                    }
                    if (t == EMPTY) propDepth--;
                    continue;
                }
                if (name == ITEM) {
                    Instance in = new Instance(intern(attr("class", "Instance")));
                    String ref = attrs.get("referent");
                    if (ref != null) byRef.put(ref, in);
                    in.setParent(stack.get(stack.size() - 1));
                    if (t == START) stack.add(in);
                } else if (name == PROPERTIES) {
                    inProps = t == START;
                } else if (inProps) {
                    propType = name;
                    propName = attr("name", "");
                    textA = textB = -1;
                    propText = null;
                    fieldCount = 0;
                    propDepth = 0;
                    if (t == EMPTY) {
                        storeProp(stack.get(stack.size() - 1), propType, propName, -1, -1, null);
                        propType = null;
                    }
                }
            } else if (t == TEXT) {
                if (propType != null) {
                    if (propDepth == 0) {
                        if (textA < 0 && propText == null) { textA = tokA; textB = tokB; }
                        else {
                            if (propText == null) { propText = new StringBuilder(); if (textA >= 0) propText.append(decode(textA, textB)); }
                            propText.append(tokenText());
                        }
                    } else if (propDepth == 1 && fieldIdx >= 0 && !cdata) {
                        fieldStart[fieldIdx] = tokA; fieldEnd[fieldIdx] = tokB;
                    }
                }
            } else if (t == END) {
                String name = tagName;
                if (propType != null) {
                    if (propDepth == 0) {
                        storeProp(stack.get(stack.size() - 1), propType, propName, textA, textB, propText);
                        propType = null;
                    } else {
                        propDepth--;
                    }
                    continue;
                }
                if (name == ITEM) {
                    if (stack.size() > 1) stack.remove(stack.size() - 1);
                } else if (name == PROPERTIES) {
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

    /** Properties nothing reads: not kept. */
    private final HashMap<String, Boolean> skipCache = new HashMap<String, Boolean>();

    private boolean skipped(String name) {
        Boolean b = skipCache.get(name);
        if (b == null) { b = Boolean.valueOf(skippedName(name)); skipCache.put(name, b); }
        return b.booleanValue();
    }

    private static boolean skippedName(String name) {
        return name.endsWith("ParamA") || name.endsWith("ParamB") || name.endsWith("SurfaceInput")
                || name.equals("Elasticity") || name.equals("Friction") || name.equals("RotVelocity") || name.equals("DraggingV1");
    }

    private void storeProp(Instance in, String type, String name, int a, int b, StringBuilder multi) throws IOException {
        if (skipped(name)) return;
        try {
            if (type == REF) {
                String r = text(a, b, multi).trim();
                if (r.length() > 0 && !r.equals("null")) pendingRefs.add(new Object[] { in, name, r });
                return;
            }
            if (name.equals("ClusterGridV3")) { in.props.put(name, com.brickplay.world.LegacyTerrain.base64(text(a, b, multi))); return; }
            Object v = convert(type, a, b, multi);
            if (v != null) in.props.put(name, v);
        } catch (NumberFormatException e) {
            // ignore malformed values
        }
    }

    private String text(int a, int b, StringBuilder multi) throws IOException {
        if (multi != null) return multi.toString();
        if (a < 0) return "";
        return decode(a, b);
    }

    private Object convert(String type, int a, int b, StringBuilder multi) throws IOException {
        boolean plain = multi == null; // the text is one piece of the file: numbers are read from the bytes
        if (type == STRING || type == PROTECTED_STRING || type == CONTENT) {
            String t = text(a, b, multi).trim();
            if (t.length() == 0) {
                int u = field(URL);
                if (u >= 0) return decode(fieldStart[u], fieldEnd[u]).trim();
            }
            return t;
        }
        if (type == BOOL) {
            String t = text(a, b, multi).trim();
            return t.equalsIgnoreCase("true") ? Boolean.TRUE : Boolean.FALSE;
        }
        if (type == INT || type == TOKEN) return Integer.valueOf((int) (plain ? parseLong(a, b) : Long.parseLong(text(a, b, multi).trim())));
        if (type == INT64) return Long.valueOf(plain ? parseLong(a, b) : Long.parseLong(text(a, b, multi).trim()));
        if (type == FLOAT) return Float.valueOf(plain ? parseFloat(a, b) : slowFloat(text(a, b, multi).trim()));
        if (type == DOUBLE) return Double.valueOf(plain ? parseFloat(a, b) : slowFloat(text(a, b, multi).trim()));
        if (type == BRICKCOLOR) return new Values.BrickColor((int) (plain ? parseLong(a, b) : Long.parseLong(text(a, b, multi).trim())));
        if (type == VECTOR3) return new Values.Vec3(f(X), f(Y), f(Z));
        if (type == COLOR3 || type == COLOR3UINT8) {
            if (has(R)) return new Values.Color3(f(R), f(G), f(B));
            long v = plain ? parseLong(a, b) : Long.parseLong(text(a, b, multi).trim());
            return new Values.Color3(((v >> 16) & 255) / 255f, ((v >> 8) & 255) / 255f, (v & 255) / 255f);
        }
        if (type == COORDINATE_FRAME || type == CFRAME) {
            if (!has(X) && has(CFRAME)) return null;
            float[] r = has(R00)
                    ? new float[] { f(R00), f(R01), f(R02), f(R10), f(R11), f(R12), f(R20), f(R21), f(R22) }
                    : new float[] { 1, 0, 0, 0, 1, 0, 0, 0, 1 };
            return new Values.CFrame(f(X), f(Y), f(Z), r);
        }
        return null;
    }

    // ------------------------------------------------------------------ numbers straight from the bytes

    private long parseLong(int a, int b) {
        while (a < b && s[a] <= ' ') a++;
        while (b > a && s[b - 1] <= ' ') b--;
        if (a >= b) throw new NumberFormatException();
        boolean neg = false;
        if (s[a] == '-' || s[a] == '+') { neg = s[a] == '-'; a++; }
        if (a >= b || b - a > 18) return Long.parseLong(asciiString(a, b).trim()) * (neg ? -1 : 1);
        long v = 0;
        for (int i = a; i < b; i++) {
            int d = s[i] - '0';
            if (d < 0 || d > 9) {
                // "1.0" in an int field, or anything else unusual: the slow way
                return (long) slowFloat(asciiString(neg ? a - 1 : a, b));
            }
            v = v * 10 + d;
        }
        return neg ? -v : v;
    }

    private static final double[] POW10 = { 1, 1e1, 1e2, 1e3, 1e4, 1e5, 1e6, 1e7, 1e8, 1e9, 1e10, 1e11, 1e12, 1e13,
            1e14, 1e15, 1e16, 1e17, 1e18 };

    /** Plain decimals ("-12.5", "1e-05", "3.4028235e+38") without going through Float.parseFloat. */
    private float parseFloat(int a, int b) {
        while (a < b && s[a] <= ' ') a++;
        while (b > a && s[b - 1] <= ' ') b--;
        if (a >= b) return 0;
        int i = a;
        boolean neg = false;
        if (s[i] == '-' || s[i] == '+') { neg = s[i] == '-'; i++; }
        long mant = 0;
        int digits = 0, scale = 0;
        boolean any = false;
        while (i < b && s[i] >= '0' && s[i] <= '9') {
            any = true;
            if (digits < 18) { mant = mant * 10 + (s[i] - '0'); if (mant != 0) digits++; } else scale++;
            i++;
        }
        if (i < b && s[i] == '.') {
            i++;
            while (i < b && s[i] >= '0' && s[i] <= '9') {
                any = true;
                if (digits < 18) { mant = mant * 10 + (s[i] - '0'); if (mant != 0) digits++; scale--; }
                i++;
            }
        }
        if (i < b && (s[i] == 'e' || s[i] == 'E') && any) {
            i++;
            boolean eneg = false;
            if (i < b && (s[i] == '-' || s[i] == '+')) { eneg = s[i] == '-'; i++; }
            int e = 0;
            boolean edig = false;
            while (i < b && s[i] >= '0' && s[i] <= '9') { e = Math.min(1000, e * 10 + (s[i] - '0')); i++; edig = true; }
            if (!edig) any = false;
            scale += eneg ? -e : e;
        }
        if (!any || i != b) return slowFloat(asciiString(a, b));
        double v = mant;
        if (scale > 0) {
            while (scale > 18) { v *= 1e18; scale -= 18; }
            v *= POW10[scale];
        } else if (scale < 0) {
            scale = -scale;
            while (scale > 18) { v /= 1e18; scale -= 18; }
            v /= POW10[scale];
        }
        return (float) (neg ? -v : v);
    }

    private static float slowFloat(String t) {
        t = t.trim();
        if (t.equalsIgnoreCase("INF") || t.equalsIgnoreCase("+INF")) return Float.POSITIVE_INFINITY;
        if (t.equalsIgnoreCase("-INF")) return Float.NEGATIVE_INFINITY;
        if (t.equalsIgnoreCase("NAN")) return 0;
        return Float.parseFloat(t);
    }

    // ------------------------------------------------------------------ shared names

    private final String[] internTab = new String[1024];
    private int internCount;

    private String intern(String str) {
        int h = str.hashCode() & 1023;
        while (internTab[h] != null) {
            if (internTab[h].equals(str)) return internTab[h];
            h = (h + 1) & 1023;
        }
        if (internCount < 700) { internTab[h] = str; internCount++; }
        return str;
    }

    /** The bytes a..b as a shared name, without making a new String when the name was seen before. */
    private String internBytes(int a, int b) {
        int h = 0;
        for (int i = a; i < b; i++) h = 31 * h + s[i];   // the same as String.hashCode for ASCII
        int k = h & 1023;
        while (internTab[k] != null) {
            String c = internTab[k];
            if (c.length() == b - a) {
                boolean same = true;
                for (int i = 0; i < c.length(); i++) if (c.charAt(i) != s[a + i]) { same = false; break; }
                if (same) return c;
            }
            k = (k + 1) & 1023;
        }
        String str = asciiString(a, b);
        if (internCount < 700) { internTab[k] = str; internCount++; }
        return str;
    }

    // the names the reader compares by identity
    private final String ITEM = intern("Item"), PROPERTIES = intern("Properties"), REF = intern("Ref"),
            STRING = intern("string"), PROTECTED_STRING = intern("ProtectedString"), CONTENT = intern("Content"),
            BOOL = intern("bool"), INT = intern("int"), INT64 = intern("int64"), TOKEN = intern("token"),
            FLOAT = intern("float"), DOUBLE = intern("double"), BRICKCOLOR = intern("BrickColor"),
            VECTOR3 = intern("Vector3"), COLOR3 = intern("Color3"), COLOR3UINT8 = intern("Color3uint8"),
            COORDINATE_FRAME = intern("CoordinateFrame"), CFRAME = intern("CFrame"), URL = intern("url"),
            X = intern("X"), Y = intern("Y"), Z = intern("Z"), R = intern("R"), G = intern("G"), B = intern("B"),
            R00 = intern("R00"), R01 = intern("R01"), R02 = intern("R02"), R10 = intern("R10"), R11 = intern("R11"),
            R12 = intern("R12"), R20 = intern("R20"), R21 = intern("R21"), R22 = intern("R22"), NAME = intern("name");

    // ------------------------------------------------------------------ tokenizer

    private static final int EOF = 0, START = 1, END = 2, EMPTY = 3, TEXT = 4;
    private String tagName;
    private int tokA, tokB;          // a TEXT token's bytes
    private boolean cdata;           // ... taken as they are (CDATA)
    private final HashMap<String, String> attrs = new HashMap<String, String>();

    private String tokenText() throws IOException {
        return cdata ? utf8(tokA, tokB) : decode(tokA, tokB);
    }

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
        final byte[] s = this.s;
        final int len = s.length;
        while (true) {
            int p = this.p;
            if (p >= len) return EOF;
            if (s[p] != '<') {
                int e = p;
                while (e < len && s[e] != '<') e++;
                tokA = p; tokB = e; cdata = false;
                this.p = e;
                return TEXT;
            }
            byte c1 = p + 1 < len ? s[p + 1] : 0;
            if (c1 == '!') {
                if (startsWith("<!--")) {
                    int e = indexOf("-->", p + 4);
                    this.p = e < 0 ? len : e + 3;
                    continue;
                }
                if (startsWith("<![CDATA[")) {
                    int e = indexOf("]]>", p + 9);
                    if (e < 0) e = len;
                    tokA = p + 9; tokB = e; cdata = true;
                    this.p = Math.min(len, e + 3);
                    return TEXT;
                }
            }
            if (c1 == '?' || c1 == '!') {
                int e = p;
                while (e < len && s[e] != '>') e++;
                this.p = e + 1;
                continue;
            }
            if (c1 == '/') {
                int e = p + 2;
                while (e < len && s[e] != '>') e++;
                if (e >= len) throw new IOException("xml: unterminated end tag");
                int a = p + 2, b = e;
                while (a < b && s[a] <= ' ') a++;
                while (b > a && s[b - 1] <= ' ') b--;
                tagName = internBytes(a, b);
                this.p = e + 1;
                return END;
            }
            // start tag
            p++;
            int ns = p;
            byte c;
            while (p < len && (c = s[p]) > ' ' && c != '>' && c != '/') p++;
            tagName = internBytes(ns, p);
            attrs.clear();
            while (true) {
                while (p < len && s[p] <= ' ') p++;
                if (p >= len) throw new IOException("xml: unterminated tag");
                c = s[p];
                if (c == '>') { this.p = p + 1; return START; }
                if (c == '/') { while (p < len && s[p] != '>') p++; this.p = p + 1; return EMPTY; }
                int ks = p;
                while (p < len && (c = s[p]) != '=' && c > ' ' && c != '>') p++;
                String key = internBytes(ks, p);
                while (p < len && s[p] <= ' ') p++;
                if (p < len && s[p] == '=') {
                    p++;
                    while (p < len && s[p] <= ' ') p++;
                    byte q = s[p];
                    int vs, ve;
                    if (q == '"' || q == '\'') {
                        vs = ++p;
                        while (p < len && s[p] != q) p++;
                        ve = p++;
                    } else {
                        vs = p;
                        while (p < len && s[p] > ' ' && s[p] != '>') p++;
                        ve = p;
                    }
                    // property names repeat thousands of times: shared, and made without a new String when seen before
                    attrs.put(key, key == NAME && !hasAmp(vs, ve) ? internBytes(vs, ve) : decode(vs, ve));
                } else attrs.put(key, "");
            }
        }
    }

    private boolean hasAmp(int a, int b) {
        for (int i = a; i < b; i++) if (s[i] == '&' || s[i] < 0) return true;
        return false;
    }


    // ------------------------------------------------------------------ text

    @SuppressWarnings("deprecation")
    private String asciiString(int a, int b) {
        return new String(s, 0, a, b - a);   // bytes as chars, no charset lookup (fast on old Android)
    }

    private String utf8(int a, int b) throws IOException {
        for (int i = a; i < b; i++) if (s[i] < 0) {
            try { return new String(s, a, b - a, "UTF-8"); } catch (UnsupportedEncodingException e) { throw new IOException(e.toString()); }
        }
        return asciiString(a, b);
    }

    /** Text with XML entities (&amp;lt; ...) resolved. */
    private String decode(int a, int b) throws IOException {
        int amp = -1;
        for (int i = a; i < b; i++) if (s[i] == '&') { amp = i; break; }
        if (amp < 0) return utf8(a, b);
        String raw = utf8(a, b);
        StringBuilder sb = new StringBuilder(raw.length());
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c != '&') { sb.append(c); continue; }
            int semi = raw.indexOf(';', i + 1);
            if (semi < 0 || semi > i + 12) { sb.append(c); continue; }
            String ent = raw.substring(i + 1, semi);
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
