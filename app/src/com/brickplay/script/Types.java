package com.brickplay.script;

import com.brickplay.world.BrickColors;

import org.luaj.vm2.LuaError;
import org.luaj.vm2.LuaTable;
import org.luaj.vm2.LuaUserdata;
import org.luaj.vm2.LuaValue;
import org.luaj.vm2.Varargs;
import org.luaj.vm2.lib.OneArgFunction;
import org.luaj.vm2.lib.TwoArgFunction;
import org.luaj.vm2.lib.VarArgFunction;

import java.util.HashMap;
import java.util.Locale;
import java.util.Random;

/** Value types scripts use: Vector3, Vector2, CFrame, Color3, BrickColor, UDim, UDim2, Ray, Enum. */
final class Types {
    private Types() {}

    static final Random RND = new Random();

    // ================================================================== helpers

    interface Getter { LuaValue get(Object self, String key); }

    /** Metatable whose __index calls a Java getter and whose __tostring prints the value. */
    static LuaTable meta(final String typeName, final Getter g) {
        LuaTable m = new LuaTable();
        m.set("__index", new TwoArgFunction() {
            @Override public LuaValue call(LuaValue self, LuaValue key) {
                LuaValue v = g.get(self.touserdata(), key.tojstring());
                if (v == null) throw new LuaError(key.tojstring() + " is not a valid member of " + typeName);
                return v;
            }
        });
        m.set("__newindex", new VarArgFunction() {
            @Override public Varargs invoke(Varargs a) { throw new LuaError(typeName + " values can't be changed"); }
        });
        m.set("__tostring", new OneArgFunction() {
            @Override public LuaValue call(LuaValue self) { return LuaValue.valueOf(String.valueOf(self.touserdata())); }
        });
        m.set("__type", typeName);
        return m;
    }

    static abstract class Fn extends VarArgFunction {
        @Override public abstract Varargs invoke(Varargs a);
    }

    static LuaValue num(double d) { return LuaValue.valueOf(d); }

    static String fmt(double d) {
        if (d == Math.rint(d) && Math.abs(d) < 1e15) return String.valueOf((long) d);
        String s = String.format(Locale.US, "%.5f", d);
        s = s.replaceAll("0+$", "");
        return s.endsWith(".") ? s.substring(0, s.length() - 1) : s;
    }

    /** Lua-style type name, extended with the engine's types (typeof). */
    static String typeOf(LuaValue v) {
        if (v.isuserdata()) {
            LuaValue m = v.getmetatable();
            if (m != null && m.get("__type").isstring()) return m.get("__type").tojstring();
            return "userdata";
        }
        return v.typename();
    }

    // ================================================================== Vector3

    static final class V3 {
        final double x, y, z;
        V3(double x, double y, double z) { this.x = x; this.y = y; this.z = z; }
        double mag() { return Math.sqrt(x * x + y * y + z * z); }
        V3 unit() { double m = mag(); return m == 0 ? this : new V3(x / m, y / m, z / m); }
        V3 add(V3 o) { return new V3(x + o.x, y + o.y, z + o.z); }
        V3 sub(V3 o) { return new V3(x - o.x, y - o.y, z - o.z); }
        V3 mul(double k) { return new V3(x * k, y * k, z * k); }
        double dot(V3 o) { return x * o.x + y * o.y + z * o.z; }
        V3 cross(V3 o) { return new V3(y * o.z - z * o.y, z * o.x - x * o.z, x * o.y - y * o.x); }
        @Override public boolean equals(Object o) {
            if (!(o instanceof V3)) return false;
            V3 v = (V3) o;
            return v.x == x && v.y == y && v.z == z;
        }
        @Override public int hashCode() { return Double.valueOf(x).hashCode() * 31 + Double.valueOf(y).hashCode() * 17 + Double.valueOf(z).hashCode(); }
        @Override public String toString() { return fmt(x) + ", " + fmt(y) + ", " + fmt(z); }
    }

    static LuaTable V3_META;

    static LuaValue v3(double x, double y, double z) { return new LuaUserdata(new V3(x, y, z), V3_META); }
    static LuaValue v3(V3 v) { return new LuaUserdata(v, V3_META); }

    static V3 toV3(LuaValue v) {
        if (!v.isuserdata()) return null;
        Object o = v.touserdata();
        return o instanceof V3 ? (V3) o : null;
    }

    static V3 checkV3(LuaValue v, String what) {
        V3 r = toV3(v);
        if (r == null) throw new LuaError(what + ": Vector3 expected, got " + typeOf(v));
        return r;
    }

    private static LuaValue vecMethod(final String name) {
        return new Fn() {
            @Override public Varargs invoke(Varargs a) {
                V3 s = checkV3(a.arg1(), name);
                if (name.equals("Dot")) return num(s.dot(checkV3(a.arg(2), name)));
                if (name.equals("Cross")) return v3(s.cross(checkV3(a.arg(2), name)));
                if (name.equals("Lerp")) {
                    V3 o = checkV3(a.arg(2), name);
                    double t = a.checkdouble(3);
                    return v3(s.x + (o.x - s.x) * t, s.y + (o.y - s.y) * t, s.z + (o.z - s.z) * t);
                }
                if (name.equals("FuzzyEq") || name.equals("isClose")) {
                    V3 o = checkV3(a.arg(2), name);
                    return LuaValue.valueOf(s.sub(o).mag() <= a.optdouble(3, 1e-5));
                }
                if (name.equals("Abs")) return v3(Math.abs(s.x), Math.abs(s.y), Math.abs(s.z));
                if (name.equals("Min")) { V3 o = checkV3(a.arg(2), name); return v3(Math.min(s.x, o.x), Math.min(s.y, o.y), Math.min(s.z, o.z)); }
                if (name.equals("Max")) { V3 o = checkV3(a.arg(2), name); return v3(Math.max(s.x, o.x), Math.max(s.y, o.y), Math.max(s.z, o.z)); }
                return LuaValue.NIL;
            }
        };
    }

    private static final HashMap<String, LuaValue> V3_METHODS = new HashMap<String, LuaValue>();

    static void initVector3(LuaTable env) {
        for (String n : new String[] { "Dot", "Cross", "Lerp", "FuzzyEq", "isClose", "Abs", "Min", "Max" }) {
            LuaValue f = vecMethod(n);
            V3_METHODS.put(n, f);
            V3_METHODS.put(Character.toLowerCase(n.charAt(0)) + n.substring(1), f);
        }
        V3_META = meta("Vector3", new Getter() {
            @Override public LuaValue get(Object o, String k) {
                V3 v = (V3) o;
                if (k.equals("X") || k.equals("x")) return num(v.x);
                if (k.equals("Y") || k.equals("y")) return num(v.y);
                if (k.equals("Z") || k.equals("z")) return num(v.z);
                if (k.equals("Magnitude") || k.equals("magnitude")) return num(v.mag());
                if (k.equals("Unit") || k.equals("unit")) return v3(v.unit());
                return V3_METHODS.get(k);
            }
        });
        V3_META.set("__add", new TwoArgFunction() {
            @Override public LuaValue call(LuaValue a, LuaValue b) { return v3(checkV3(a, "+").add(checkV3(b, "+"))); }
        });
        V3_META.set("__sub", new TwoArgFunction() {
            @Override public LuaValue call(LuaValue a, LuaValue b) { return v3(checkV3(a, "-").sub(checkV3(b, "-"))); }
        });
        V3_META.set("__mul", new TwoArgFunction() {
            @Override public LuaValue call(LuaValue a, LuaValue b) {
                if (a.isnumber()) return v3(checkV3(b, "*").mul(a.todouble()));
                if (b.isnumber()) return v3(checkV3(a, "*").mul(b.todouble()));
                V3 x = checkV3(a, "*"), y = checkV3(b, "*");
                return v3(x.x * y.x, x.y * y.y, x.z * y.z);
            }
        });
        V3_META.set("__div", new TwoArgFunction() {
            @Override public LuaValue call(LuaValue a, LuaValue b) {
                if (b.isnumber()) return v3(checkV3(a, "/").mul(1.0 / b.todouble()));
                if (a.isnumber()) { V3 y = checkV3(b, "/"); double k = a.todouble(); return v3(k / y.x, k / y.y, k / y.z); }
                V3 x = checkV3(a, "/"), y = checkV3(b, "/");
                return v3(x.x / y.x, x.y / y.y, x.z / y.z);
            }
        });
        V3_META.set("__unm", new OneArgFunction() {
            @Override public LuaValue call(LuaValue a) { return v3(checkV3(a, "-").mul(-1)); }
        });
        LuaTable t = new LuaTable();
        t.set("new", new Fn() {
            @Override public Varargs invoke(Varargs a) { return v3(a.optdouble(1, 0), a.optdouble(2, 0), a.optdouble(3, 0)); }
        });
        t.set("zero", v3(0, 0, 0));
        t.set("one", v3(1, 1, 1));
        t.set("xAxis", v3(1, 0, 0));
        t.set("yAxis", v3(0, 1, 0));
        t.set("zAxis", v3(0, 0, 1));
        t.set("FromNormalId", new Fn() {
            @Override public Varargs invoke(Varargs a) {
                int n = a.arg1().isuserdata() ? ((EnumItem) a.arg1().touserdata()).value : a.optint(1, 0);
                switch (n) {
                    case 0: return v3(1, 0, 0); case 1: return v3(0, 1, 0); case 2: return v3(0, 0, 1);
                    case 3: return v3(-1, 0, 0); case 4: return v3(0, -1, 0); default: return v3(0, 0, -1);
                }
            }
        });
        env.set("Vector3", t);
    }

    // ================================================================== Vector2

    static final class V2 {
        final double x, y;
        V2(double x, double y) { this.x = x; this.y = y; }
        @Override public boolean equals(Object o) { return o instanceof V2 && ((V2) o).x == x && ((V2) o).y == y; }
        @Override public int hashCode() { return Double.valueOf(x).hashCode() * 31 + Double.valueOf(y).hashCode(); }
        @Override public String toString() { return fmt(x) + ", " + fmt(y); }
    }

    static LuaTable V2_META;

    static LuaValue v2(double x, double y) { return new LuaUserdata(new V2(x, y), V2_META); }

    static V2 checkV2(LuaValue v) {
        Object o = v.isuserdata() ? v.touserdata() : null;
        if (!(o instanceof V2)) throw new LuaError("Vector2 expected, got " + typeOf(v));
        return (V2) o;
    }

    static void initVector2(LuaTable env) {
        V2_META = meta("Vector2", new Getter() {
            @Override public LuaValue get(Object o, String k) {
                V2 v = (V2) o;
                if (k.equals("X") || k.equals("x")) return num(v.x);
                if (k.equals("Y") || k.equals("y")) return num(v.y);
                if (k.equals("Magnitude") || k.equals("magnitude")) return num(Math.hypot(v.x, v.y));
                if (k.equals("Unit") || k.equals("unit")) { double m = Math.hypot(v.x, v.y); return m == 0 ? v2(0, 0) : v2(v.x / m, v.y / m); }
                return null;
            }
        });
        V2_META.set("__add", new TwoArgFunction() {
            @Override public LuaValue call(LuaValue a, LuaValue b) { V2 x = checkV2(a), y = checkV2(b); return v2(x.x + y.x, x.y + y.y); }
        });
        V2_META.set("__sub", new TwoArgFunction() {
            @Override public LuaValue call(LuaValue a, LuaValue b) { V2 x = checkV2(a), y = checkV2(b); return v2(x.x - y.x, x.y - y.y); }
        });
        V2_META.set("__mul", new TwoArgFunction() {
            @Override public LuaValue call(LuaValue a, LuaValue b) {
                if (a.isnumber()) { V2 y = checkV2(b); return v2(y.x * a.todouble(), y.y * a.todouble()); }
                if (b.isnumber()) { V2 x = checkV2(a); return v2(x.x * b.todouble(), x.y * b.todouble()); }
                V2 x = checkV2(a), y = checkV2(b); return v2(x.x * y.x, x.y * y.y);
            }
        });
        LuaTable t = new LuaTable();
        t.set("new", new Fn() {
            @Override public Varargs invoke(Varargs a) { return v2(a.optdouble(1, 0), a.optdouble(2, 0)); }
        });
        env.set("Vector2", t);
    }

    // ================================================================== CFrame

    static final class CF {
        final double x, y, z;
        final double[] r; // row-major
        CF(double x, double y, double z, double[] r) { this.x = x; this.y = y; this.z = z; this.r = r; }
        static CF at(double x, double y, double z) { return new CF(x, y, z, new double[] { 1, 0, 0, 0, 1, 0, 0, 0, 1 }); }

        CF mul(CF o) {
            double[] a = r, b = o.r, m = new double[9];
            for (int i = 0; i < 3; i++)
                for (int j = 0; j < 3; j++)
                    m[i * 3 + j] = a[i * 3] * b[j] + a[i * 3 + 1] * b[3 + j] + a[i * 3 + 2] * b[6 + j];
            V3 p = point(new V3(o.x, o.y, o.z));
            return new CF(p.x, p.y, p.z, m);
        }

        V3 point(V3 v) {
            return new V3(x + r[0] * v.x + r[1] * v.y + r[2] * v.z, y + r[3] * v.x + r[4] * v.y + r[5] * v.z,
                    z + r[6] * v.x + r[7] * v.y + r[8] * v.z);
        }

        V3 vector(V3 v) {
            return new V3(r[0] * v.x + r[1] * v.y + r[2] * v.z, r[3] * v.x + r[4] * v.y + r[5] * v.z, r[6] * v.x + r[7] * v.y + r[8] * v.z);
        }

        CF inverse() {
            double[] t = { r[0], r[3], r[6], r[1], r[4], r[7], r[2], r[5], r[8] };
            double ix = -(t[0] * x + t[1] * y + t[2] * z), iy = -(t[3] * x + t[4] * y + t[5] * z), iz = -(t[6] * x + t[7] * y + t[8] * z);
            return new CF(ix, iy, iz, t);
        }

        /** Rotation angles for R = Rx * Ry * Rz. */
        double[] eulerXYZ() {
            double ry = Math.asin(Math.max(-1, Math.min(1, r[2])));
            double rx, rz;
            if (Math.abs(r[2]) < 0.99999) { rx = Math.atan2(-r[5], r[8]); rz = Math.atan2(-r[1], r[0]); }
            else { rx = Math.atan2(r[7], r[4]); rz = 0; }
            return new double[] { rx, ry, rz };
        }

        @Override public boolean equals(Object o) {
            if (!(o instanceof CF)) return false;
            CF c = (CF) o;
            if (c.x != x || c.y != y || c.z != z) return false;
            for (int i = 0; i < 9; i++) if (c.r[i] != r[i]) return false;
            return true;
        }
        @Override public int hashCode() { return Double.valueOf(x + y * 31 + z * 17).hashCode(); }
        @Override public String toString() {
            StringBuilder b = new StringBuilder(fmt(x) + ", " + fmt(y) + ", " + fmt(z));
            for (double d : r) b.append(", ").append(fmt(d));
            return b.toString();
        }
    }

    static LuaTable CF_META;

    static LuaValue cf(CF c) { return new LuaUserdata(c, CF_META); }

    static CF toCF(LuaValue v) {
        if (!v.isuserdata()) return null;
        Object o = v.touserdata();
        return o instanceof CF ? (CF) o : null;
    }

    static CF checkCF(LuaValue v, String what) {
        CF c = toCF(v);
        if (c == null) throw new LuaError(what + ": CFrame expected, got " + typeOf(v));
        return c;
    }

    static CF angles(double ax, double ay, double az) {
        double cx = Math.cos(ax), sx = Math.sin(ax), cy = Math.cos(ay), sy = Math.sin(ay), cz = Math.cos(az), sz = Math.sin(az);
        CF rx = new CF(0, 0, 0, new double[] { 1, 0, 0, 0, cx, -sx, 0, sx, cx });
        CF ry = new CF(0, 0, 0, new double[] { cy, 0, sy, 0, 1, 0, -sy, 0, cy });
        CF rz = new CF(0, 0, 0, new double[] { cz, -sz, 0, sz, cz, 0, 0, 0, 1 });
        return rx.mul(ry).mul(rz);
    }

    static CF lookAt(V3 pos, V3 at, V3 up) {
        V3 f = at.sub(pos).unit();
        if (f.mag() == 0) return CF.at(pos.x, pos.y, pos.z);
        V3 right = f.cross(up).unit();
        if (right.mag() == 0) right = f.cross(new V3(0, 0, 1)).unit();
        V3 u = right.cross(f);
        return new CF(pos.x, pos.y, pos.z, new double[] { right.x, u.x, -f.x, right.y, u.y, -f.y, right.z, u.z, -f.z });
    }

    static CF axisAngle(V3 axis, double a) {
        V3 n = axis.unit();
        double c = Math.cos(a), s = Math.sin(a), t = 1 - c;
        return new CF(0, 0, 0, new double[] {
                t * n.x * n.x + c, t * n.x * n.y - s * n.z, t * n.x * n.z + s * n.y,
                t * n.x * n.y + s * n.z, t * n.y * n.y + c, t * n.y * n.z - s * n.x,
                t * n.x * n.z - s * n.y, t * n.y * n.z + s * n.x, t * n.z * n.z + c });
    }

    /** Spherical interpolation of rotation, linear of position. */
    static CF lerp(CF a, CF b, double t) {
        double[] qa = quat(a.r), qb = quat(b.r);
        double d = qa[0] * qb[0] + qa[1] * qb[1] + qa[2] * qb[2] + qa[3] * qb[3];
        if (d < 0) { for (int i = 0; i < 4; i++) qb[i] = -qb[i]; d = -d; }
        double[] q = new double[4];
        if (d > 0.9995) for (int i = 0; i < 4; i++) q[i] = qa[i] + (qb[i] - qa[i]) * t;
        else {
            double th = Math.acos(d), s = Math.sin(th);
            double wa = Math.sin((1 - t) * th) / s, wb = Math.sin(t * th) / s;
            for (int i = 0; i < 4; i++) q[i] = qa[i] * wa + qb[i] * wb;
        }
        double l = Math.sqrt(q[0] * q[0] + q[1] * q[1] + q[2] * q[2] + q[3] * q[3]);
        for (int i = 0; i < 4; i++) q[i] /= l;
        return new CF(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t, a.z + (b.z - a.z) * t, fromQuat(q));
    }

    static double[] quat(double[] m) {
        double tr = m[0] + m[4] + m[8], w, x, y, z;
        if (tr > 0) {
            double s = Math.sqrt(tr + 1) * 2;
            w = 0.25 * s; x = (m[7] - m[5]) / s; y = (m[2] - m[6]) / s; z = (m[3] - m[1]) / s;
        } else if (m[0] > m[4] && m[0] > m[8]) {
            double s = Math.sqrt(1 + m[0] - m[4] - m[8]) * 2;
            w = (m[7] - m[5]) / s; x = 0.25 * s; y = (m[1] + m[3]) / s; z = (m[2] + m[6]) / s;
        } else if (m[4] > m[8]) {
            double s = Math.sqrt(1 + m[4] - m[0] - m[8]) * 2;
            w = (m[2] - m[6]) / s; x = (m[1] + m[3]) / s; y = 0.25 * s; z = (m[5] + m[7]) / s;
        } else {
            double s = Math.sqrt(1 + m[8] - m[0] - m[4]) * 2;
            w = (m[3] - m[1]) / s; x = (m[2] + m[6]) / s; y = (m[5] + m[7]) / s; z = 0.25 * s;
        }
        return new double[] { w, x, y, z };
    }

    static double[] fromQuat(double[] q) {
        double w = q[0], x = q[1], y = q[2], z = q[3];
        return new double[] {
                1 - 2 * (y * y + z * z), 2 * (x * y - z * w), 2 * (x * z + y * w),
                2 * (x * y + z * w), 1 - 2 * (x * x + z * z), 2 * (y * z - x * w),
                2 * (x * z - y * w), 2 * (y * z + x * w), 1 - 2 * (x * x + y * y) };
    }

    private static final HashMap<String, LuaValue> CF_METHODS = new HashMap<String, LuaValue>();

    private static void cfMethod(String name, Fn f) {
        CF_METHODS.put(name, f);
        CF_METHODS.put(Character.toLowerCase(name.charAt(0)) + name.substring(1), f);
    }

    static void initCFrame(LuaTable env) {
        cfMethod("Inverse", new Fn() {
            @Override public Varargs invoke(Varargs a) { return cf(checkCF(a.arg1(), "Inverse").inverse()); }
        });
        cfMethod("ToWorldSpace", new Fn() {
            @Override public Varargs invoke(Varargs a) { return cf(checkCF(a.arg1(), "ToWorldSpace").mul(checkCF(a.arg(2), "ToWorldSpace"))); }
        });
        cfMethod("ToObjectSpace", new Fn() {
            @Override public Varargs invoke(Varargs a) { return cf(checkCF(a.arg1(), "ToObjectSpace").inverse().mul(checkCF(a.arg(2), "ToObjectSpace"))); }
        });
        cfMethod("PointToWorldSpace", new Fn() {
            @Override public Varargs invoke(Varargs a) { return v3(checkCF(a.arg1(), "PointToWorldSpace").point(checkV3(a.arg(2), "PointToWorldSpace"))); }
        });
        cfMethod("PointToObjectSpace", new Fn() {
            @Override public Varargs invoke(Varargs a) { return v3(checkCF(a.arg1(), "PointToObjectSpace").inverse().point(checkV3(a.arg(2), "PointToObjectSpace"))); }
        });
        cfMethod("VectorToWorldSpace", new Fn() {
            @Override public Varargs invoke(Varargs a) { return v3(checkCF(a.arg1(), "VectorToWorldSpace").vector(checkV3(a.arg(2), "VectorToWorldSpace"))); }
        });
        cfMethod("VectorToObjectSpace", new Fn() {
            @Override public Varargs invoke(Varargs a) { return v3(checkCF(a.arg1(), "VectorToObjectSpace").inverse().vector(checkV3(a.arg(2), "VectorToObjectSpace"))); }
        });
        Fn comps = new Fn() {
            @Override public Varargs invoke(Varargs a) {
                CF c = checkCF(a.arg1(), "GetComponents");
                LuaValue[] v = new LuaValue[12];
                v[0] = num(c.x); v[1] = num(c.y); v[2] = num(c.z);
                for (int i = 0; i < 9; i++) v[3 + i] = num(c.r[i]);
                return LuaValue.varargsOf(v);
            }
        };
        cfMethod("GetComponents", comps);
        cfMethod("Components", comps);
        Fn euler = new Fn() {
            @Override public Varargs invoke(Varargs a) {
                double[] e = checkCF(a.arg1(), "ToEulerAnglesXYZ").eulerXYZ();
                return LuaValue.varargsOf(num(e[0]), num(e[1]), num(e[2]));
            }
        };
        cfMethod("ToEulerAnglesXYZ", euler);
        cfMethod("ToOrientation", euler);
        cfMethod("Lerp", new Fn() {
            @Override public Varargs invoke(Varargs a) { return cf(lerp(checkCF(a.arg1(), "Lerp"), checkCF(a.arg(2), "Lerp"), a.checkdouble(3))); }
        });
        CF_META = meta("CFrame", new Getter() {
            @Override public LuaValue get(Object o, String k) {
                CF c = (CF) o;
                if (k.equals("p") || k.equals("Position") || k.equals("position")) return v3(c.x, c.y, c.z);
                if (k.equals("X") || k.equals("x")) return num(c.x);
                if (k.equals("Y") || k.equals("y")) return num(c.y);
                if (k.equals("Z") || k.equals("z")) return num(c.z);
                if (k.equals("lookVector") || k.equals("LookVector")) return v3(-c.r[2], -c.r[5], -c.r[8]);
                if (k.equals("rightVector") || k.equals("RightVector")) return v3(c.r[0], c.r[3], c.r[6]);
                if (k.equals("upVector") || k.equals("UpVector")) return v3(c.r[1], c.r[4], c.r[7]);
                if (k.equals("Rotation")) return cf(new CF(0, 0, 0, c.r.clone()));
                return CF_METHODS.get(k);
            }
        });
        CF_META.set("__mul", new TwoArgFunction() {
            @Override public LuaValue call(LuaValue a, LuaValue b) {
                CF c = checkCF(a, "*");
                V3 v = toV3(b);
                if (v != null) return v3(c.point(v));
                return cf(c.mul(checkCF(b, "*")));
            }
        });
        CF_META.set("__add", new TwoArgFunction() {
            @Override public LuaValue call(LuaValue a, LuaValue b) {
                CF c = checkCF(a, "+"); V3 v = checkV3(b, "+");
                return cf(new CF(c.x + v.x, c.y + v.y, c.z + v.z, c.r));
            }
        });
        CF_META.set("__sub", new TwoArgFunction() {
            @Override public LuaValue call(LuaValue a, LuaValue b) {
                CF c = checkCF(a, "-"); V3 v = checkV3(b, "-");
                return cf(new CF(c.x - v.x, c.y - v.y, c.z - v.z, c.r));
            }
        });
        LuaTable t = new LuaTable();
        t.set("new", new Fn() {
            @Override public Varargs invoke(Varargs a) {
                int n = a.narg();
                if (n == 0) return cf(CF.at(0, 0, 0));
                V3 p = toV3(a.arg1());
                if (p != null) {
                    V3 look = toV3(a.arg(2));
                    if (look != null) return cf(lookAt(p, look, new V3(0, 1, 0)));
                    return cf(CF.at(p.x, p.y, p.z));
                }
                if (n >= 12) {
                    double[] r = new double[9];
                    for (int i = 0; i < 9; i++) r[i] = a.checkdouble(4 + i);
                    return cf(new CF(a.checkdouble(1), a.checkdouble(2), a.checkdouble(3), r));
                }
                if (n >= 7) {
                    // position + quaternion (qx, qy, qz, qw)
                    double[] q = { a.checkdouble(7), a.checkdouble(4), a.checkdouble(5), a.checkdouble(6) };
                    double l = Math.sqrt(q[0] * q[0] + q[1] * q[1] + q[2] * q[2] + q[3] * q[3]);
                    if (l > 0) for (int i = 0; i < 4; i++) q[i] /= l;
                    return cf(new CF(a.checkdouble(1), a.checkdouble(2), a.checkdouble(3), fromQuat(q)));
                }
                return cf(CF.at(a.optdouble(1, 0), a.optdouble(2, 0), a.optdouble(3, 0)));
            }
        });
        Fn ang = new Fn() {
            @Override public Varargs invoke(Varargs a) { return cf(angles(a.optdouble(1, 0), a.optdouble(2, 0), a.optdouble(3, 0))); }
        };
        t.set("Angles", ang);
        t.set("fromEulerAnglesXYZ", ang);
        Fn yxz = new Fn() {
            @Override public Varargs invoke(Varargs a) {
                CF ry = angles(0, a.optdouble(2, 0), 0), rx = angles(a.optdouble(1, 0), 0, 0), rz = angles(0, 0, a.optdouble(3, 0));
                return cf(ry.mul(rx).mul(rz));
            }
        };
        t.set("fromOrientation", yxz);
        t.set("fromEulerAnglesYXZ", yxz);
        t.set("fromAxisAngle", new Fn() {
            @Override public Varargs invoke(Varargs a) { return cf(axisAngle(checkV3(a.arg1(), "fromAxisAngle"), a.checkdouble(2))); }
        });
        t.set("lookAt", new Fn() {
            @Override public Varargs invoke(Varargs a) {
                V3 up = toV3(a.arg(3));
                return cf(lookAt(checkV3(a.arg1(), "lookAt"), checkV3(a.arg(2), "lookAt"), up != null ? up : new V3(0, 1, 0)));
            }
        });
        t.set("identity", cf(CF.at(0, 0, 0)));
        env.set("CFrame", t);
    }

    // ================================================================== Color3

    static final class C3 {
        final double r, g, b;
        C3(double r, double g, double b) { this.r = r; this.g = g; this.b = b; }
        @Override public boolean equals(Object o) { return o instanceof C3 && ((C3) o).r == r && ((C3) o).g == g && ((C3) o).b == b; }
        @Override public int hashCode() { return Double.valueOf(r * 3 + g * 5 + b * 7).hashCode(); }
        @Override public String toString() { return fmt(r) + ", " + fmt(g) + ", " + fmt(b); }
    }

    static LuaTable C3_META;

    static LuaValue c3(double r, double g, double b) { return new LuaUserdata(new C3(r, g, b), C3_META); }

    static C3 toC3(LuaValue v) {
        if (!v.isuserdata()) return null;
        Object o = v.touserdata();
        return o instanceof C3 ? (C3) o : null;
    }

    static void initColor3(LuaTable env) {
        final LuaValue lerpFn = new Fn() {
            @Override public Varargs invoke(Varargs a) {
                C3 x = toC3(a.arg1()), y = toC3(a.arg(2));
                if (x == null || y == null) throw new LuaError("Color3 expected");
                double t = a.checkdouble(3);
                return c3(x.r + (y.r - x.r) * t, x.g + (y.g - x.g) * t, x.b + (y.b - x.b) * t);
            }
        };
        final LuaValue toHsv = new Fn() {
            @Override public Varargs invoke(Varargs a) {
                C3 c = toC3(a.arg1());
                if (c == null) throw new LuaError("Color3 expected");
                double max = Math.max(c.r, Math.max(c.g, c.b)), min = Math.min(c.r, Math.min(c.g, c.b)), d = max - min, h = 0;
                if (d > 0) {
                    if (max == c.r) h = ((c.g - c.b) / d) % 6;
                    else if (max == c.g) h = (c.b - c.r) / d + 2;
                    else h = (c.r - c.g) / d + 4;
                    h /= 6; if (h < 0) h += 1;
                }
                return LuaValue.varargsOf(num(h), num(max == 0 ? 0 : d / max), num(max));
            }
        };
        C3_META = meta("Color3", new Getter() {
            @Override public LuaValue get(Object o, String k) {
                C3 c = (C3) o;
                if (k.equals("r") || k.equals("R")) return num(c.r);
                if (k.equals("g") || k.equals("G")) return num(c.g);
                if (k.equals("b") || k.equals("B")) return num(c.b);
                if (k.equals("lerp") || k.equals("Lerp")) return lerpFn;
                if (k.equals("ToHSV")) return toHsv;
                return null;
            }
        });
        LuaTable t = new LuaTable();
        t.set("new", new Fn() {
            @Override public Varargs invoke(Varargs a) { return c3(a.optdouble(1, 0), a.optdouble(2, 0), a.optdouble(3, 0)); }
        });
        t.set("fromRGB", new Fn() {
            @Override public Varargs invoke(Varargs a) { return c3(a.optdouble(1, 0) / 255, a.optdouble(2, 0) / 255, a.optdouble(3, 0) / 255); }
        });
        t.set("fromHSV", new Fn() {
            @Override public Varargs invoke(Varargs a) {
                double h = a.checkdouble(1) * 6, s = a.checkdouble(2), v = a.checkdouble(3);
                int i = (int) Math.floor(h) % 6; if (i < 0) i += 6;
                double f = h - Math.floor(h), p = v * (1 - s), q = v * (1 - s * f), u = v * (1 - s * (1 - f));
                switch (i) {
                    case 0: return c3(v, u, p); case 1: return c3(q, v, p); case 2: return c3(p, v, u);
                    case 3: return c3(p, q, v); case 4: return c3(u, p, v); default: return c3(v, p, q);
                }
            }
        });
        t.set("toHSV", toHsv);
        env.set("Color3", t);
    }

    // ================================================================== BrickColor

    static final class BC {
        final int number;
        BC(int n) { number = n; }
        @Override public boolean equals(Object o) { return o instanceof BC && ((BC) o).number == number; }
        @Override public int hashCode() { return number; }
        @Override public String toString() { return bcName(number); }
    }

    static final String[] BC_NAMES = {
            "1", "White", "2", "Grey", "3", "Light yellow", "5", "Brick yellow", "6", "Light green (Mint)",
            "9", "Light reddish violet", "11", "Pastel Blue", "12", "Light orange brown", "18", "Nougat", "21", "Bright red",
            "22", "Med. reddish violet", "23", "Bright blue", "24", "Bright yellow", "25", "Earth orange", "26", "Black",
            "27", "Dark grey", "28", "Dark green", "29", "Medium green", "36", "Lig. Yellowich orange", "37", "Bright green",
            "38", "Dark orange", "39", "Light bluish violet", "40", "Transparent", "41", "Tr. Red", "42", "Tr. Lg blue",
            "43", "Tr. Blue", "44", "Tr. Yellow", "45", "Light blue", "47", "Tr. Flu. Reddish orange", "48", "Tr. Green",
            "49", "Tr. Flu. Green", "50", "Phosph. White", "100", "Light red", "101", "Medium red", "102", "Medium blue",
            "103", "Light grey", "104", "Bright violet", "105", "Br. yellowish orange", "106", "Bright orange",
            "107", "Bright bluish green", "108", "Earth yellow", "110", "Bright bluish violet", "111", "Tr. Brown",
            "112", "Medium bluish violet", "115", "Med. yellowish green", "116", "Med. bluish green", "118", "Light bluish green",
            "119", "Br. yellowish green", "120", "Lig. yellowish green", "121", "Med. yellowish orange",
            "123", "Br. reddish orange", "124", "Bright reddish violet", "125", "Light orange", "126", "Tr. Bright bluish violet",
            "127", "Gold", "128", "Dark nougat", "131", "Silver", "133", "Neon orange", "134", "Neon green", "135", "Sand blue",
            "136", "Sand violet", "137", "Medium orange", "138", "Sand yellow", "140", "Earth blue", "141", "Earth green",
            "143", "Tr. Flu. Blue", "145", "Sand blue metallic", "146", "Sand violet metallic", "147", "Sand yellow metallic",
            "148", "Dark grey metallic", "149", "Black metallic", "150", "Light grey metallic", "151", "Sand green",
            "153", "Sand red", "154", "Dark red", "157", "Tr. Flu. Yellow", "158", "Tr. Flu. Red", "168", "Gun metallic",
            "176", "Red flip/flop", "178", "Yellow flip/flop", "179", "Silver flip/flop", "180", "Curry", "190", "Fire Yellow",
            "191", "Flame yellowish orange", "192", "Reddish brown", "193", "Flame reddish orange", "194", "Medium stone grey",
            "195", "Royal blue", "196", "Dark Royal blue", "198", "Bright reddish lilac", "199", "Dark stone grey",
            "200", "Lemon metalic", "208", "Light stone grey", "209", "Dark Curry", "210", "Faded green", "211", "Turquoise",
            "212", "Light Royal blue", "213", "Medium Royal blue", "216", "Rust", "217", "Brown", "218", "Reddish lilac",
            "219", "Lilac", "220", "Light lilac", "221", "Bright purple", "222", "Light purple", "223", "Light pink",
            "224", "Light brick yellow", "225", "Warm yellowish orange", "226", "Cool yellow", "232", "Dove blue",
            "268", "Medium lilac", "1001", "Institutional white", "1002", "Mid gray", "1003", "Really black",
            "1004", "Really red", "1005", "Deep orange", "1006", "Alder", "1007", "Dusty Rose", "1008", "Olive",
            "1009", "New Yeller", "1010", "Really blue", "1011", "Navy blue", "1012", "Deep blue", "1013", "Cyan",
            "1014", "CGA brown", "1015", "Magenta", "1016", "Pink", "1017", "Deep orange", "1018", "Teal",
            "1019", "Toothpaste", "1020", "Lime green", "1021", "Camo", "1022", "Grime", "1023", "Lavender",
            "1024", "Pastel light blue", "1025", "Pastel orange", "1026", "Pastel violet", "1027", "Pastel blue-green",
            "1028", "Pastel green", "1029", "Pastel yellow", "1030", "Pastel brown", "1031", "Royal purple", "1032", "Hot pink",
    };
    private static final HashMap<Integer, String> NUM_TO_NAME = new HashMap<Integer, String>();
    private static final HashMap<String, Integer> NAME_TO_NUM = new HashMap<String, Integer>();

    static {
        for (int i = 0; i < BC_NAMES.length; i += 2) {
            int n = Integer.parseInt(BC_NAMES[i]);
            NUM_TO_NAME.put(n, BC_NAMES[i + 1]);
            String key = BC_NAMES[i + 1].toLowerCase(Locale.US);
            if (!NAME_TO_NUM.containsKey(key)) NAME_TO_NUM.put(key, n);
        }
    }

    static String bcName(int n) { String s = NUM_TO_NAME.get(n); return s != null ? s : "Medium stone grey"; }

    static int bcByName(String name) {
        Integer n = NAME_TO_NUM.get(name.toLowerCase(Locale.US));
        return n != null ? n : 194;
    }

    /** Nearest palette colour to an RGB value (0..1). */
    static int bcNearest(double r, double g, double b) {
        int best = 194;
        double bd = Double.MAX_VALUE;
        for (int i = 0; i < BC_NAMES.length; i += 2) {
            int n = Integer.parseInt(BC_NAMES[i]);
            int rgb = BrickColors.rgb(n);
            double dr = ((rgb >> 16) & 255) / 255.0 - r, dg = ((rgb >> 8) & 255) / 255.0 - g, db = (rgb & 255) / 255.0 - b;
            double d = dr * dr + dg * dg + db * db;
            if (d < bd) { bd = d; best = n; }
        }
        return best;
    }

    static LuaTable BC_META;

    static LuaValue bc(int n) { return new LuaUserdata(new BC(n), BC_META); }

    static BC toBC(LuaValue v) {
        if (!v.isuserdata()) return null;
        Object o = v.touserdata();
        return o instanceof BC ? (BC) o : null;
    }

    static void initBrickColor(LuaTable env) {
        BC_META = meta("BrickColor", new Getter() {
            @Override public LuaValue get(Object o, String k) {
                BC c = (BC) o;
                int rgb = BrickColors.rgb(c.number);
                if (k.equals("Name") || k.equals("name")) return LuaValue.valueOf(bcName(c.number));
                if (k.equals("Number") || k.equals("number")) return LuaValue.valueOf(c.number);
                if (k.equals("Color") || k.equals("color")) return c3(((rgb >> 16) & 255) / 255.0, ((rgb >> 8) & 255) / 255.0, (rgb & 255) / 255.0);
                if (k.equals("r")) return num(((rgb >> 16) & 255) / 255.0);
                if (k.equals("g")) return num(((rgb >> 8) & 255) / 255.0);
                if (k.equals("b")) return num((rgb & 255) / 255.0);
                return null;
            }
        });
        LuaTable t = new LuaTable();
        t.set("new", new Fn() {
            @Override public Varargs invoke(Varargs a) {
                LuaValue v = a.arg1();
                if (v.isnumber() && a.narg() >= 3) return bc(bcNearest(a.todouble(1), a.todouble(2), a.todouble(3)));
                if (v.isnumber()) return bc(NUM_TO_NAME.containsKey(v.toint()) ? v.toint() : 194);
                if (v.isstring()) return bc(bcByName(v.tojstring()));
                C3 c = toC3(v);
                if (c != null) return bc(bcNearest(c.r, c.g, c.b));
                return bc(194);
            }
        });
        Fn random = new Fn() {
            @Override public Varargs invoke(Varargs a) {
                int i = RND.nextInt(BC_NAMES.length / 2);
                return bc(Integer.parseInt(BC_NAMES[i * 2]));
            }
        };
        t.set("Random", random);
        t.set("random", random);
        t.set("palette", new Fn() {
            @Override public Varargs invoke(Varargs a) {
                int i = Math.max(0, Math.min(BC_NAMES.length / 2 - 1, a.checkint(1)));
                return bc(Integer.parseInt(BC_NAMES[i * 2]));
            }
        });
        String[][] named = { { "White", "1" }, { "Gray", "194" }, { "DarkGray", "199" }, { "Black", "26" }, { "Red", "21" },
                { "Yellow", "24" }, { "Green", "28" }, { "Blue", "23" } };
        for (final String[] nm : named) {
            t.set(nm[0], new Fn() {
                @Override public Varargs invoke(Varargs a) { return bc(Integer.parseInt(nm[1])); }
            });
        }
        env.set("BrickColor", t);
    }

    // ================================================================== UDim / UDim2 (stored, used by GUI-making scripts)

    static final class UD {
        final double scale, offset;
        UD(double s, double o) { scale = s; offset = o; }
        @Override public boolean equals(Object o) { return o instanceof UD && ((UD) o).scale == scale && ((UD) o).offset == offset; }
        @Override public int hashCode() { return Double.valueOf(scale * 7 + offset).hashCode(); }
        @Override public String toString() { return fmt(scale) + ", " + fmt(offset); }
    }

    static final class UD2 {
        final UD x, y;
        UD2(UD x, UD y) { this.x = x; this.y = y; }
        @Override public boolean equals(Object o) { return o instanceof UD2 && ((UD2) o).x.equals(x) && ((UD2) o).y.equals(y); }
        @Override public int hashCode() { return x.hashCode() * 31 + y.hashCode(); }
        @Override public String toString() { return "{" + x + "}, {" + y + "}"; }
    }

    static LuaTable UD_META, UD2_META;

    static void initUDim(LuaTable env) {
        UD_META = meta("UDim", new Getter() {
            @Override public LuaValue get(Object o, String k) {
                UD u = (UD) o;
                if (k.equals("Scale")) return num(u.scale);
                if (k.equals("Offset")) return num(u.offset);
                return null;
            }
        });
        UD2_META = meta("UDim2", new Getter() {
            @Override public LuaValue get(Object o, String k) {
                UD2 u = (UD2) o;
                if (k.equals("X") || k.equals("Width")) return new LuaUserdata(u.x, UD_META);
                if (k.equals("Y") || k.equals("Height")) return new LuaUserdata(u.y, UD_META);
                return null;
            }
        });
        LuaTable u = new LuaTable();
        u.set("new", new Fn() {
            @Override public Varargs invoke(Varargs a) { return new LuaUserdata(new UD(a.optdouble(1, 0), a.optdouble(2, 0)), UD_META); }
        });
        env.set("UDim", u);
        LuaTable u2 = new LuaTable();
        u2.set("new", new Fn() {
            @Override public Varargs invoke(Varargs a) {
                if (a.arg1().isuserdata() && a.arg1().touserdata() instanceof UD)
                    return new LuaUserdata(new UD2((UD) a.arg1().touserdata(), (UD) a.arg(2).checkuserdata(UD.class)), UD2_META);
                return new LuaUserdata(new UD2(new UD(a.optdouble(1, 0), a.optdouble(2, 0)), new UD(a.optdouble(3, 0), a.optdouble(4, 0))), UD2_META);
            }
        });
        u2.set("fromScale", new Fn() {
            @Override public Varargs invoke(Varargs a) { return new LuaUserdata(new UD2(new UD(a.optdouble(1, 0), 0), new UD(a.optdouble(2, 0), 0)), UD2_META); }
        });
        u2.set("fromOffset", new Fn() {
            @Override public Varargs invoke(Varargs a) { return new LuaUserdata(new UD2(new UD(0, a.optdouble(1, 0)), new UD(0, a.optdouble(2, 0))), UD2_META); }
        });
        env.set("UDim2", u2);
    }

    // ================================================================== Ray

    static final class RayV {
        final V3 origin, dir;
        RayV(V3 o, V3 d) { origin = o; dir = d; }
        @Override public String toString() { return "{" + origin + "}, {" + dir + "}"; }
    }

    static LuaTable RAY_META;

    static void initRay(LuaTable env) {
        RAY_META = meta("Ray", new Getter() {
            @Override public LuaValue get(Object o, String k) {
                RayV r = (RayV) o;
                if (k.equals("Origin")) return v3(r.origin);
                if (k.equals("Direction")) return v3(r.dir);
                if (k.equals("Unit") || k.equals("unit")) return new LuaUserdata(new RayV(r.origin, r.dir.unit()), RAY_META);
                return null;
            }
        });
        LuaTable t = new LuaTable();
        t.set("new", new Fn() {
            @Override public Varargs invoke(Varargs a) {
                V3 o = toV3(a.arg1()), d = toV3(a.arg(2));
                return new LuaUserdata(new RayV(o != null ? o : new V3(0, 0, 0), d != null ? d : new V3(0, 0, 0)), RAY_META);
            }
        });
        env.set("Ray", t);
    }

    // ================================================================== Enum

    static final class EnumItem {
        final String type, name;
        final int value;
        EnumItem(String type, String name, int value) { this.type = type; this.name = name; this.value = value; }
        @Override public boolean equals(Object o) { return o instanceof EnumItem && ((EnumItem) o).type.equals(type) && ((EnumItem) o).value == value; }
        @Override public int hashCode() { return type.hashCode() * 31 + value; }
        @Override public String toString() { return "Enum." + type + "." + name; }
    }

    /** Known enum values; any other Enum.X.Y gets a stable made-up value so comparisons still work. */
    private static final String[][] ENUMS = {
            { "Material", "Plastic", "256", "SmoothPlastic", "272", "Neon", "288", "Wood", "512", "WoodPlanks", "528",
                    "Marble", "784", "Slate", "800", "Concrete", "816", "Granite", "832", "Brick", "848", "Pebble", "864",
                    "Cobblestone", "880", "CorrodedMetal", "1040", "DiamondPlate", "1056", "Foil", "1072", "Metal", "1088",
                    "Grass", "1280", "Sand", "1296", "Fabric", "1312", "Ice", "1536", "Glass", "1568", "ForceField", "1584" },
            { "PartType", "Ball", "0", "Block", "1", "Cylinder", "2" },
            { "SurfaceType", "Smooth", "0", "Glue", "1", "Weld", "2", "Studs", "3", "Inlet", "4", "Universal", "5",
                    "Hinge", "6", "Motor", "7", "SteppingMotor", "8", "SmoothNoOutlines", "10" },
            { "FormFactor", "Symmetric", "0", "Brick", "1", "Plate", "2", "Custom", "3" },
            { "NormalId", "Right", "0", "Top", "1", "Back", "2", "Left", "3", "Bottom", "4", "Front", "5" },
            { "HumanoidStateType", "FallingDown", "0", "Running", "8", "RunningNoPhysics", "10", "Climbing", "12",
                    "StrafingNoPhysics", "11", "Ragdoll", "1", "GettingUp", "2", "Jumping", "3", "Landed", "7", "Flying", "6",
                    "Freefall", "5", "Seated", "13", "PlatformStanding", "14", "Dead", "15", "Swimming", "4", "Physics", "16", "None", "18" },
            { "EasingStyle", "Linear", "0", "Sine", "1", "Back", "2", "Quad", "3", "Quart", "4", "Quint", "5", "Bounce", "6",
                    "Elastic", "7", "Exponential", "8", "Circular", "9", "Cubic", "10" },
            { "EasingDirection", "In", "0", "Out", "1", "InOut", "2" },
            { "CameraType", "Fixed", "0", "Attach", "1", "Watch", "2", "Track", "3", "Follow", "4", "Custom", "5", "Scriptable", "6" },
            { "KeyCode", "Unknown", "0", "Space", "32", "E", "101", "F", "102", "Q", "113", "R", "114", "W", "119", "A", "97", "S", "115", "D", "100" },
            { "UserInputType", "MouseButton1", "0", "MouseButton2", "1", "Touch", "7", "Keyboard", "8" },
    };
    private static final HashMap<String, HashMap<String, EnumItem>> ENUM_BY_NAME = new HashMap<String, HashMap<String, EnumItem>>();
    private static final HashMap<String, HashMap<Integer, EnumItem>> ENUM_BY_VALUE = new HashMap<String, HashMap<Integer, EnumItem>>();

    static {
        for (String[] e : ENUMS)
            for (int i = 1; i < e.length; i += 2) enumItem(e[0], e[i], Integer.parseInt(e[i + 1]));
    }

    private static EnumItem enumItem(String type, String name, int value) {
        HashMap<String, EnumItem> byName = ENUM_BY_NAME.get(type);
        if (byName == null) { byName = new HashMap<String, EnumItem>(); ENUM_BY_NAME.put(type, byName); ENUM_BY_VALUE.put(type, new HashMap<Integer, EnumItem>()); }
        EnumItem it = byName.get(name);
        if (it != null) return it;
        it = new EnumItem(type, name, value);
        byName.put(name, it);
        if (!ENUM_BY_VALUE.get(type).containsKey(value)) ENUM_BY_VALUE.get(type).put(value, it);
        return it;
    }

    static synchronized EnumItem enumGet(String type, String name) {
        HashMap<String, EnumItem> byName = ENUM_BY_NAME.get(type);
        EnumItem it = byName != null ? byName.get(name) : null;
        if (it != null) return it;
        int v = 1000 + (byName != null ? byName.size() : 0);
        return enumItem(type, name, v);
    }

    static synchronized EnumItem enumOf(String type, int value) {
        HashMap<Integer, EnumItem> m = ENUM_BY_VALUE.get(type);
        EnumItem it = m != null ? m.get(value) : null;
        return it != null ? it : enumItem(type, "Value" + value, value);
    }

    static LuaTable ENUM_META;

    static LuaValue enumValue(EnumItem e) { return new LuaUserdata(e, ENUM_META); }

    static void initEnum(LuaTable env) {
        ENUM_META = meta("EnumItem", new Getter() {
            @Override public LuaValue get(Object o, String k) {
                EnumItem e = (EnumItem) o;
                if (k.equals("Name")) return LuaValue.valueOf(e.name);
                if (k.equals("Value")) return LuaValue.valueOf(e.value);
                if (k.equals("EnumType")) return LuaValue.valueOf(e.type);
                return null;
            }
        });
        LuaTable root = new LuaTable();
        LuaTable rm = new LuaTable();
        rm.set("__index", new TwoArgFunction() {
            @Override public LuaValue call(LuaValue self, LuaValue key) {
                final String type = key.tojstring();
                LuaTable t = new LuaTable();
                LuaTable tm = new LuaTable();
                tm.set("__index", new TwoArgFunction() {
                    @Override public LuaValue call(LuaValue s, LuaValue k) {
                        return enumValue(enumGet(type, k.tojstring()));
                    }
                });
                t.set("GetEnumItems", new Fn() {
                    @Override public Varargs invoke(Varargs a) {
                        LuaTable out = new LuaTable();
                        HashMap<String, EnumItem> m = ENUM_BY_NAME.get(type);
                        if (m != null) for (EnumItem it : m.values()) out.insert(out.length() + 1, enumValue(it));
                        return out;
                    }
                });
                t.setmetatable(tm);
                ((LuaTable) self).rawset(key, t);
                return t;
            }
        });
        root.setmetatable(rm);
        env.set("Enum", root);
    }

    static void initAll(LuaTable env) {
        initVector3(env);
        initVector2(env);
        initCFrame(env);
        initColor3(env);
        initBrickColor(env);
        initUDim(env);
        initRay(env);
        initEnum(env);
    }
}
