package com.brickplay.io;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

/** One object in a place file's tree (a part, model, script, service...). */
public final class Instance {
    public final String className;
    public Instance parent;
    public final List<Instance> children = new ArrayList<Instance>();
    public final HashMap<String, Object> props = new HashMap<String, Object>();

    /** Script runtime bookkeeping (Lua signals by event name, destroyed flag). */
    public HashMap<String, Object> signals;
    public boolean locked;
    public boolean started;

    public Instance(String className) { this.className = className; }

    public String name() {
        Object n = props.get("Name");
        return n instanceof String ? (String) n : className;
    }

    public void setParent(Instance p) {
        if (parent != null) parent.children.remove(this);
        parent = p;
        if (p != null) p.children.add(this);
    }

    public Object get(String key) { return props.get(key); }

    public float getFloat(String key, float def) {
        Object o = props.get(key);
        if (o instanceof Number) return ((Number) o).floatValue();
        return def;
    }

    public int getInt(String key, int def) {
        Object o = props.get(key);
        if (o instanceof Number) return ((Number) o).intValue();
        return def;
    }

    public boolean getBool(String key, boolean def) {
        Object o = props.get(key);
        if (o instanceof Boolean) return (Boolean) o;
        return def;
    }

    public String getString(String key) {
        Object o = props.get(key);
        return o instanceof String ? (String) o : null;
    }

    /** Case-insensitive lookup of a property among several candidate names. */
    public Object getAny(String... keys) {
        for (String k : keys) {
            Object o = props.get(k);
            if (o != null) return o;
        }
        return null;
    }

    public boolean isA(String... names) {
        for (String n : names) if (className.equals(n)) return true;
        return false;
    }

    public Instance findChild(String cls) {
        for (Instance c : children) if (c.className.equals(cls)) return c;
        return null;
    }
}
