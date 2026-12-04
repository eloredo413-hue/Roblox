package com.brickplay.script;

import org.luaj.vm2.LuaTable;
import org.luaj.vm2.LuaUserdata;
import org.luaj.vm2.LuaValue;
import org.luaj.vm2.Varargs;

import java.util.ArrayList;

/** An event (Touched, Changed, Heartbeat...): scripts Connect functions to it or Wait on it. */
final class Signal {
    final ScriptEngine engine;
    final String name;
    /** Run handlers on the calling thread instead of as new coroutines (per-frame events). */
    final boolean direct;
    final ArrayList<LuaValue> handlers = new ArrayList<LuaValue>();
    final ArrayList<ScriptEngine.Task> waiters = new ArrayList<ScriptEngine.Task>();
    LuaValue lua;
    /** The instance this event belongs to (for Touched bookkeeping). */
    com.brickplay.io.Instance owner;
    /** For GetPropertyChangedSignal: already relaying from Changed. */
    boolean relayed;

    Signal(ScriptEngine engine, String name, boolean direct) {
        this.engine = engine;
        this.name = name;
        this.direct = direct;
    }

    boolean hasListeners() { return !handlers.isEmpty() || !waiters.isEmpty(); }

    void fire(LuaValue... args) {
        Varargs va = LuaValue.varargsOf(args);
        if (!handlers.isEmpty()) {
            Object[] copy = handlers.toArray();
            for (Object f : copy) {
                if (direct) engine.callProtected((LuaValue) f, va, name);
                else engine.spawn((LuaValue) f, va, null, name);
            }
        }
        if (!waiters.isEmpty()) {
            Object[] w = waiters.toArray();
            waiters.clear();
            for (Object t : w) engine.resumeTask((ScriptEngine.Task) t, va);
        }
    }

    LuaValue connect(final LuaValue fn) {
        handlers.add(fn);
        LuaTable con = new LuaTable();
        Types.Fn disc = new Types.Fn() {
            @Override public Varargs invoke(Varargs a) {
                handlers.remove(fn);
                return LuaValue.NONE;
            }
        };
        con.set("disconnect", disc);
        con.set("Disconnect", disc);
        con.set("connected", LuaValue.TRUE);
        con.set("Connected", LuaValue.TRUE);
        return con;
    }

    static LuaTable META;

    static LuaValue wrap(Signal s) {
        if (s.lua == null) s.lua = new LuaUserdata(s, META);
        return s.lua;
    }

    static void init() {
        final Types.Fn connect = new Types.Fn() {
            @Override public Varargs invoke(Varargs a) {
                Signal s = (Signal) a.arg1().checkuserdata(Signal.class);
                LuaValue f = a.arg(2);
                if (!f.isfunction()) throw new org.luaj.vm2.LuaError("Attempt to connect failed: Passed value is not a function");
                s.engine.onConnect(s);
                return s.connect(f);
            }
        };
        final Types.Fn waitFn = new Types.Fn() {
            @Override public Varargs invoke(Varargs a) {
                Signal s = (Signal) a.arg1().checkuserdata(Signal.class);
                return s.engine.waitSignal(s);
            }
        };
        META = Types.meta("RBXScriptSignal", new Types.Getter() {
            @Override public LuaValue get(Object o, String k) {
                if (k.equals("connect") || k.equals("Connect") || k.equals("ConnectParallel")) return connect;
                if (k.equals("wait") || k.equals("Wait")) return waitFn;
                if (k.equals("Once") || k.equals("once")) return connect;
                return null;
            }
        });
    }
}
