package com.brickplay.script;

import com.brickplay.game.Character;
import com.brickplay.io.Instance;
import com.brickplay.io.Values;
import com.brickplay.world.BrickColors;
import com.brickplay.world.CollisionWorld;
import com.brickplay.world.Part;
import com.brickplay.world.World;
import com.brickplay.world.WorldBuilder;

import org.luaj.vm2.Globals;
import org.luaj.vm2.LoadState;
import org.luaj.vm2.LuaError;
import org.luaj.vm2.LuaTable;
import org.luaj.vm2.LuaThread;
import org.luaj.vm2.LuaUserdata;
import org.luaj.vm2.LuaValue;
import org.luaj.vm2.Varargs;
import org.luaj.vm2.compiler.LuaC;
import org.luaj.vm2.lib.BaseLib;
import org.luaj.vm2.lib.Bit32Lib;
import org.luaj.vm2.lib.CoroutineLib;
import org.luaj.vm2.lib.StringLib;
import org.luaj.vm2.lib.TableLib;
import org.luaj.vm2.lib.TwoArgFunction;
import org.luaj.vm2.lib.ThreeArgFunction;
import org.luaj.vm2.lib.OneArgFunction;
import org.luaj.vm2.lib.jse.JseMathLib;

import java.io.StringReader;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;

/**
 * Runs a place's Lua scripts offline: a single-player stand-in for the game engine's scripting API.
 * Everything runs on the game (GL) thread: step() is called once per frame before the physics.
 * Scripts are LuaJ coroutines; wait() suspends one until its time comes round.
 */
public final class ScriptEngine {
    /** What the engine needs from the app. */
    public interface Host {
        /** kind: 0 print, 1 warning, 2 error. */
        void output(String text, int kind);
        /** Text of the current Message (full screen) and Hint (top bar); null when none. */
        void messages(String message, String hint);
        /** Speech bubble over the player's head. */
        void say(String text);
    }

    final Globals g;
    final Host host;
    final World world;
    final CollisionWorld col;
    final Character player;
    final boolean classicStuds;
    final Instance game, workspace, lighting, players, localPlayer;
    Instance character, humanoid;
    final Instance[] limbs = new Instance[7]; // the six limbs (Character.TORSO..HEAD) + HumanoidRootPart
    private final IdentityHashMap<Instance, Integer> limbIndex = new IdentityHashMap<Instance, Integer>();
    private final IdentityHashMap<Instance, Part> partOf = new IdentityHashMap<Instance, Part>();
    private final IdentityHashMap<Instance, LuaValue> moduleResults = new IdentityHashMap<Instance, LuaValue>();

    double time;
    private final ArrayList<Task> sleeping = new ArrayList<Task>();
    private final ArrayList<Task> stack = new ArrayList<Task>();
    private final ArrayList<Object[]> debris = new ArrayList<Object[]>(); // instance, time
    private final ArrayList<Tween> tweens = new ArrayList<Tween>();
    private final HashSet<Instance> messages = new HashSet<Instance>();

    /** Parts that need GL work (hide from the static mesh) — drained by the renderer. */
    public final ArrayList<Part> newlyDynamic = new ArrayList<Part>();
    public boolean collisionDirty;
    /** Lighting changed: the renderer recomputes sky colours. */
    public boolean lightingDirty;
    /** Leaderboard rows: player name then "stat=value" pairs; null when the place has no leaderstats. */
    public volatile String[] leaderboard;
    /** Camera position and look, written by the renderer for workspace.CurrentCamera. */
    public final float[] camera = new float[6];

    private boolean wasDead;
    private float lastHealth = 100f;
    private HashMap<Integer, Integer> lastTouch = new HashMap<Integer, Integer>();
    private double nextBoard;
    private boolean playerAddedFired;

    static final class Task {
        LuaThread co;
        String name;
        double wakeAt = -1;
        boolean signalWait;
        double waitStart;
    }

    static final class Tween {
        Instance target;
        String[] keys;
        LuaValue[] from, to;
        double start, length;
        int style, direction;
        Signal completed;
        boolean playing;
    }

    // ================================================================== setup

    public ScriptEngine(Instance root, World world, CollisionWorld col, Character player, boolean classicStuds, Host host) {
        this.host = host;
        this.world = world;
        this.col = col;
        this.player = player;
        this.classicStuds = classicStuds;
        this.game = root;
        game.props.put("Name", "Game");
        workspace = service("Workspace");
        lighting = service("Lighting");
        players = service("Players");
        localPlayer = new Instance("Player");
        localPlayer.props.put("Name", "Player1");
        localPlayer.props.put("UserId", 1);
        rawParent(localPlayer, players);
        Instance bp = new Instance("Backpack"); bp.props.put("Name", "Backpack"); rawParent(bp, localPlayer);
        Instance pg = new Instance("PlayerGui"); pg.props.put("Name", "PlayerGui"); rawParent(pg, localPlayer);
        for (Part p : world.parts) if (p.src instanceof Instance) partOf.put((Instance) p.src, p);

        g = new Globals();
        g.load(new BaseLib());
        g.load(new org.luaj.vm2.lib.PackageLib());
        g.load(new Bit32Lib());
        g.load(new TableLib());
        g.load(new StringLib());
        g.load(new CoroutineLib());
        g.load(new JseMathLib());
        LoadState.install(g);
        LuaC.install(g);
        // no file access from place files
        g.set("package", LuaValue.NIL);
        g.set("dofile", LuaValue.NIL);
        g.set("loadfile", LuaValue.NIL);
        g.set("collectgarbage", new Types.Fn() {
            @Override public Varargs invoke(Varargs a) { return LuaValue.valueOf(Runtime.getRuntime().totalMemory() / 1024.0); }
        });
        Signal.init();
        Types.initAll(g);
        installGlobals();
        makeCharacter();
    }

    private Instance service(String cls) {
        for (Instance c : game.children) if (c.className.equals(cls)) return c;
        Instance s = new Instance(cls);
        s.props.put("Name", cls);
        rawParent(s, game);
        return s;
    }

    private static void rawParent(Instance c, Instance p) { c.setParent(p); }

    private void installGlobals() {
        installInstanceNew();
        LuaValue gameV = wrap(game);
        g.set("game", gameV);
        g.set("Game", gameV);
        g.set("workspace", wrap(workspace));
        g.set("Workspace", wrap(workspace));
        g.set("shared", new LuaTable());
        g.set("_VERSION", "Lua 5.1");
        Types.Fn print = new Types.Fn() {
            @Override public Varargs invoke(Varargs a) { host.output(join(a), 0); return LuaValue.NONE; }
        };
        g.set("print", print);
        g.set("warn", new Types.Fn() {
            @Override public Varargs invoke(Varargs a) { host.output(join(a), 1); return LuaValue.NONE; }
        });
        Types.Fn waitFn = new Types.Fn() {
            @Override public Varargs invoke(Varargs a) { return sleep(a.optdouble(1, 0)); }
        };
        g.set("wait", waitFn);
        g.set("Wait", waitFn);
        Types.Fn spawnFn = new Types.Fn() {
            @Override public Varargs invoke(Varargs a) { defer(a.checkfunction(1), 0, a.subargs(2)); return LuaValue.NONE; }
        };
        g.set("spawn", spawnFn);
        g.set("Spawn", spawnFn);
        Types.Fn delayFn = new Types.Fn() {
            @Override public Varargs invoke(Varargs a) { defer(a.checkfunction(2), a.optdouble(1, 0), a.subargs(3)); return LuaValue.NONE; }
        };
        g.set("delay", delayFn);
        g.set("Delay", delayFn);
        Types.Fn tick = new Types.Fn() {
            @Override public Varargs invoke(Varargs a) { return LuaValue.valueOf(System.currentTimeMillis() / 1000.0); }
        };
        g.set("tick", tick);
        Types.Fn timeFn = new Types.Fn() {
            @Override public Varargs invoke(Varargs a) { return LuaValue.valueOf(time); }
        };
        g.set("time", timeFn);
        g.set("elapsedTime", timeFn);
        g.set("ElapsedTime", timeFn);
        g.set("typeof", new Types.Fn() {
            @Override public Varargs invoke(Varargs a) { return LuaValue.valueOf(Types.typeOf(a.arg1())); }
        });
        g.set("version", new Types.Fn() {
            @Override public Varargs invoke(Varargs a) { return LuaValue.valueOf("0.123.0.0"); }
        });
        g.set("printidentity", new Types.Fn() {
            @Override public Varargs invoke(Varargs a) { host.output("Current identity is 2", 0); return LuaValue.NONE; }
        });
        g.set("settings", new Types.Fn() {
            @Override public Varargs invoke(Varargs a) { return wrap(service("Settings")); }
        });
        g.set("UserSettings", new Types.Fn() {
            @Override public Varargs invoke(Varargs a) { return wrap(service("UserSettings")); }
        });
        g.set("LoadLibrary", new Types.Fn() {
            @Override public Varargs invoke(Varargs a) { return new LuaTable(); }
        });
        g.set("getfenv", new Types.Fn() {
            @Override public Varargs invoke(Varargs a) { return g; }
        });
        g.set("setfenv", new Types.Fn() {
            @Override public Varargs invoke(Varargs a) { return a.arg(2); }
        });
        g.set("require", new Types.Fn() {
            @Override public Varargs invoke(Varargs a) { return require(a.arg1()); }
        });
        // Lua 5.1 names that Lua 5.2 dropped
        g.set("unpack", g.get("table").get("unpack"));
        g.set("loadstring", g.get("load"));
        g.get("table").set("getn", new OneArgFunction() {
            @Override public LuaValue call(LuaValue t) { return LuaValue.valueOf(t.length()); }
        });
        g.get("table").set("foreach", new TwoArgFunction() {
            @Override public LuaValue call(LuaValue t, LuaValue f) {
                LuaValue k = LuaValue.NIL;
                while (true) {
                    Varargs n = t.next(k);
                    if ((k = n.arg1()).isnil()) break;
                    LuaValue r = f.call(k, n.arg(2));
                    if (!r.isnil()) return r;
                }
                return LuaValue.NIL;
            }
        });
        LuaValue math = g.get("math");
        math.set("mod", math.get("fmod"));
        math.set("clamp", new ThreeArgFunction() {
            @Override public LuaValue call(LuaValue x, LuaValue lo, LuaValue hi) {
                return LuaValue.valueOf(Math.max(lo.checkdouble(), Math.min(hi.checkdouble(), x.checkdouble())));
            }
        });
        math.set("sign", new OneArgFunction() {
            @Override public LuaValue call(LuaValue x) { return LuaValue.valueOf(Math.signum(x.checkdouble())); }
        });
        math.set("round", new OneArgFunction() {
            @Override public LuaValue call(LuaValue x) { return LuaValue.valueOf(Math.floor(x.checkdouble() + 0.5)); }
        });
        math.set("noise", new Types.Fn() {
            @Override public Varargs invoke(Varargs a) {
                double x = a.optdouble(1, 0), y = a.optdouble(2, 0), z = a.optdouble(3, 0);
                return LuaValue.valueOf(Math.sin(x * 1.7 + y * 3.1 + z * 2.3) * Math.cos(x * 0.9 - y * 1.3 + z * 0.7) * 0.5);
            }
        });
        g.get("string").set("gfind", g.get("string").get("gmatch"));
        LuaTable task = new LuaTable();
        task.set("wait", waitFn);
        task.set("spawn", new Types.Fn() {
            @Override public Varargs invoke(Varargs a) { spawn(a.checkfunction(1), a.subargs(2), null, "task.spawn"); return LuaValue.NONE; }
        });
        task.set("defer", spawnFn);
        task.set("delay", delayFn);
        g.set("task", task);
        // TweenInfo
        LuaTable ti = new LuaTable();
        ti.set("new", new Types.Fn() {
            @Override public Varargs invoke(Varargs a) {
                LuaTable t = new LuaTable();
                t.set("Time", LuaValue.valueOf(a.optdouble(1, 1)));
                t.set("EasingStyle", a.arg(2).isnil() ? Types.enumValue(Types.enumGet("EasingStyle", "Quad")) : a.arg(2));
                t.set("EasingDirection", a.arg(3).isnil() ? Types.enumValue(Types.enumGet("EasingDirection", "Out")) : a.arg(3));
                return t;
            }
        });
        g.set("TweenInfo", ti);
        // Region3 stub
        LuaTable r3 = new LuaTable();
        r3.set("new", new Types.Fn() {
            @Override public Varargs invoke(Varargs a) { LuaTable t = new LuaTable(); t.set("min", a.arg1()); t.set("max", a.arg(2)); return t; }
        });
        g.set("Region3", r3);
    }

    static String join(Varargs a) {
        StringBuilder b = new StringBuilder();
        for (int i = 1; i <= a.narg(); i++) {
            if (i > 1) b.append(' ');
            LuaValue v = a.arg(i);
            LuaValue ts = v.metatag(LuaValue.TOSTRING);
            b.append(ts.isnil() ? v.tojstring() : ts.call(v).tojstring());
        }
        return b.toString();
    }

    // ================================================================== starting scripts

    /** Run every enabled Script in the Workspace and ServerScriptService, in tree order. */
    public void start() {
        List<Instance> found = new ArrayList<Instance>();
        collectScripts(workspace, found);
        for (Instance c : game.children)
            if (c.className.equals("ServerScriptService")) collectScripts(c, found);
        for (Instance s : found) runScript(s);
    }

    private void collectScripts(Instance in, List<Instance> out) {
        for (Instance c : in.children) {
            if (c.className.equals("Script") && !c.getBool("Disabled", false)) out.add(c);
            collectScripts(c, out);
        }
    }

    private LuaTable envFor(Instance script) {
        LuaTable env = new LuaTable();
        LuaTable m = new LuaTable();
        m.set("__index", g);
        env.setmetatable(m);
        env.set("script", wrap(script));
        env.set("Script", wrap(script));
        return env;
    }

    void runScript(Instance s) {
        if (s.started) return;
        s.started = true;
        String src = s.getString("Source");
        if (src == null || src.trim().length() == 0) return;
        String name = fullName(s);
        LuaValue fn;
        try {
            fn = g.load(new StringReader(src), name, envFor(s));
        } catch (LuaError e) {
            host.output(clean(e.getMessage()), 2);
            return;
        }
        spawn(fn, LuaValue.NONE, s, name);
    }

    private Varargs require(LuaValue v) {
        Instance m = toInstance(v);
        if (m == null) throw new LuaError("require: module script expected (asset ids need the internet)");
        LuaValue cached = moduleResults.get(m);
        if (cached != null) return cached;
        String src = m.getString("Source");
        if (src == null) throw new LuaError("require: " + m.name() + " has no source");
        LuaValue fn = g.load(new StringReader(src), fullName(m), envFor(m));
        LuaValue r = fn.call();
        moduleResults.put(m, r);
        return r;
    }

    // ================================================================== scheduler

    /** Start fn as a new script thread now; it runs until it first waits. */
    void spawn(LuaValue fn, Varargs args, Instance script, String name) {
        Task t = new Task();
        t.co = new LuaThread(g, fn);
        t.name = name;
        resumeTask(t, args);
    }

    private void defer(final LuaValue fn, double delay, final Varargs args) {
        Task t = new Task();
        t.co = new LuaThread(g, fn);
        t.name = "spawned function";
        t.wakeAt = time + Math.max(delay, 0.0);
        t.waitStart = time;
        t.signalWait = false;
        pendingArgs.put(t, args);
        sleeping.add(t);
    }

    private final IdentityHashMap<Task, Varargs> pendingArgs = new IdentityHashMap<Task, Varargs>();

    void resumeTask(Task t, Varargs args) {
        t.wakeAt = -1;
        t.signalWait = false;
        stack.add(t);
        Varargs r;
        try {
            r = t.co.resume(args);
        } finally {
            stack.remove(stack.size() - 1);
        }
        if (!r.arg1().toboolean()) {
            host.output(clean(r.arg(2).tojstring()), 2);
            return;
        }
        if (t.co.getStatus().equals("dead")) return;
        if (t.wakeAt >= 0) sleeping.add(t);
        // else: waiting on a signal (registered there) or suspended by coroutine.yield: left alone
    }

    private Task current() {
        if (stack.isEmpty() || g.running == null || g.running.isMainThread()) return null;
        return stack.get(stack.size() - 1);
    }

    /** wait(n): suspend the running script thread. Returns elapsed time and game time. */
    Varargs sleep(double secs) {
        Task t = current();
        if (t == null) throw new LuaError("wait() can't be used here (not inside a script thread)");
        t.waitStart = time;
        t.wakeAt = time + Math.max(secs, 1.0 / 30);
        return g.yield(LuaValue.NONE);
    }

    Varargs waitSignal(Signal s) {
        Task t = current();
        if (t == null) throw new LuaError("Wait() can't be used here (not inside a script thread)");
        t.signalWait = true;
        s.waiters.add(t);
        return g.yield(LuaValue.NONE);
    }

    void callProtected(LuaValue fn, Varargs args, String what) {
        try {
            fn.invoke(args);
        } catch (LuaError e) {
            host.output(clean(e.getMessage()), 2);
        } catch (RuntimeException e) {
            host.output(what + ": " + e, 2);
        }
    }

    static String clean(String msg) {
        if (msg == null) return "error";
        return msg.replace("org.luaj.vm2.LuaError: ", "");
    }

    // ================================================================== per frame

    /** Called once per frame on the game thread, before the character's physics. */
    public void step(float dt) {
        time += dt;
        if (!playerAddedFired) {
            playerAddedFired = true;
            fire(players, "PlayerAdded", wrap(localPlayer));
            fire(players, "ChildAdded", wrap(localPlayer));
            fire(localPlayer, "CharacterAdded", wrap(character));
        }
        // wake sleeping threads
        if (!sleeping.isEmpty()) {
            ArrayList<Task> due = null;
            for (int i = sleeping.size() - 1; i >= 0; i--) {
                Task t = sleeping.get(i);
                if (t.wakeAt <= time) {
                    if (due == null) due = new ArrayList<Task>();
                    due.add(t);
                    sleeping.remove(i);
                }
            }
            if (due != null) {
                for (int i = due.size() - 1; i >= 0; i--) {
                    Task t = due.get(i);
                    Varargs args = pendingArgs.remove(t);
                    if (args == null) args = LuaValue.varargsOf(LuaValue.valueOf(time - t.waitStart), LuaValue.valueOf(time));
                    resumeTask(t, args);
                }
            }
        }
        // RunService events
        Instance rs = findService("RunService");
        if (rs != null && rs.signals != null) {
            fire(rs, "Stepped", LuaValue.valueOf(time), LuaValue.valueOf(dt));
            fire(rs, "Heartbeat", LuaValue.valueOf(dt));
            fire(rs, "RenderStepped", LuaValue.valueOf(dt));
        }
        stepTweens();
        stepDebris();
        stepUnanchored(dt);
        // character life cycle
        if (player.dead && !wasDead) {
            wasDead = true;
            humanoid.props.put("Health", 0f);
            fire(humanoid, "HealthChanged", LuaValue.valueOf(0));
            fire(humanoid, "Died");
        } else if (!player.dead && wasDead) {
            wasDead = false;
            fire(localPlayer, "CharacterRemoving", wrap(character));
            setParent(character, null);
            makeCharacter();
            fire(localPlayer, "CharacterAdded", wrap(character));
        }
        if (Math.abs(player.health - lastHealth) > 0.01f) {
            lastHealth = player.health;
            if (!player.dead) fire(humanoid, "HealthChanged", LuaValue.valueOf(player.health));
        }
        if (time >= nextBoard) { nextBoard = time + 0.5; updateLeaderboard(); }
    }

    /** After the physics: fire Touched / TouchEnded for parts the character started or stopped touching. */
    public void touches(HashMap<Integer, Integer> now) {
        for (java.util.Map.Entry<Integer, Integer> e : now.entrySet()) {
            if (lastTouch.containsKey(e.getKey())) continue;
            Part p = world.parts.get(e.getKey());
            if (!(p.src instanceof Instance)) continue;
            Instance in = (Instance) p.src;
            Instance limb = limbs[e.getValue()];
            fire(in, "Touched", wrap(limb));
            if (limb != null) fire(limb, "Touched", wrap(in));
        }
        for (Integer k : lastTouch.keySet()) {
            if (now.containsKey(k)) continue;
            Part p = world.parts.get(k);
            if (p.src instanceof Instance) fire((Instance) p.src, "TouchEnded", wrap(limbs[lastTouch.get(k)]));
        }
        lastTouch = new HashMap<Integer, Integer>(now);
    }

    /** A tap on a part (ClickDetector). */
    public void clicked(Part p) {
        if (p == null || !(p.src instanceof Instance)) return;
        for (Instance in = (Instance) p.src; in != null; in = in.parent) {
            for (Instance c : in.children) {
                if (c.className.equals("ClickDetector")) {
                    fire(c, "MouseClick", wrap(localPlayer));
                    fire(c, "mouseClick", wrap(localPlayer));
                    return;
                }
            }
            if (in == workspace) return;
        }
    }

    /** The player typed in chat. */
    public void chatted(String msg) {
        fire(localPlayer, "Chatted", LuaValue.valueOf(msg));
    }

    private void fire(Instance in, String event, LuaValue... args) {
        if (in == null || in.signals == null) return;
        Object s = in.signals.get(event);
        if (s != null) ((Signal) s).fire(args);
    }

    private Instance findService(String cls) {
        for (Instance c : game.children) if (c.className.equals(cls)) return c;
        return null;
    }

    private void stepDebris() {
        for (int i = debris.size() - 1; i >= 0; i--) {
            Object[] d = debris.get(i);
            if ((Double) d[1] <= time) {
                debris.remove(i);
                destroy((Instance) d[0]);
            }
        }
    }

    /** Unanchored parts made or changed by scripts fall and land; no tumbling or stacking. */
    private final CollisionWorld.IntList cand = new CollisionWorld.IntList();
    private final int[] hit = new int[1];

    private void stepUnanchored(float dt) {
        for (Part p : world.parts) {
            if (!p.dynamic || p.removed || p.anchored || p.resting) continue;
            p.velY -= world.gravity * dt;
            float nx = p.px + p.velX * dt, ny = p.py + p.velY * dt, nz = p.pz + p.velZ * dt;
            float half = 0.5f * (Math.abs(p.rot[3]) * p.sx + Math.abs(p.rot[4]) * p.sy + Math.abs(p.rot[5]) * p.sz);
            float down = Math.max(0, p.py - ny) + half;
            col.query(nx - 0.5f, nz - 0.5f, nx + 0.5f, nz + 0.5f, cand);
            // ignore its own triangles
            int k = 0;
            for (int i = 0; i < cand.size; i++) if (col.partOf(cand.data[i]) != p.index) cand.data[k++] = cand.data[i];
            cand.size = k;
            float t = col.raycast(nx, p.py, nz, 0, -1, 0, down + 0.01f, cand, hit);
            if (t >= 0 && p.velY <= 0) {
                ny = p.py - t + half;
                p.velX = p.velY = p.velZ = 0;
                p.resting = true;
            }
            p.px = nx; p.py = ny; p.pz = nz;
            syncCFrameProp(p);
            collisionDirty = true;
            if (ny < -500) destroy((Instance) p.src);
        }
    }

    private void updateLeaderboard() {
        Instance ls = null;
        for (Instance c : localPlayer.children) if (c.name().equals("leaderstats")) ls = c;
        if (ls == null) { leaderboard = null; return; }
        ArrayList<String> rows = new ArrayList<String>();
        rows.add(localPlayer.name());
        for (Instance c : ls.children) {
            Object v = c.get("Value");
            String s = v == null ? "0" : v instanceof Float || v instanceof Double ? Types.fmt(((Number) v).doubleValue()) : String.valueOf(v);
            rows.add(c.name() + "=" + s);
        }
        leaderboard = rows.toArray(new String[0]);
    }

    // ================================================================== character

    private static final String[] LIMB_NAMES = { "Torso", "Left Arm", "Right Arm", "Left Leg", "Right Leg", "Head", "HumanoidRootPart" };
    /** Classic default colours: yellow head and arms, blue torso, green legs. */
    public static int[] LIMB_COLORS = { 23, 24, 24, 119, 119, 24, 194 };

    private void makeCharacter() {
        character = new Instance("Model");
        character.props.put("Name", localPlayer.name());
        humanoid = new Instance("Humanoid");
        humanoid.props.put("Name", "Humanoid");
        limbIndex.clear();
        for (int i = 0; i < 7; i++) {
            Instance l = new Instance("Part");
            l.props.put("Name", LIMB_NAMES[i]);
            l.props.put("BrickColor", new Values.BrickColor(LIMB_COLORS[i]));
            l.props.put("Transparency", i == 6 ? 1f : 0f);
            rawParent(l, character);
            limbs[i] = l;
            limbIndex.put(l, i);
            if (i < 6) setLimbColor(i, LIMB_COLORS[i]);
        }
        Instance face = new Instance("Decal");
        face.props.put("Name", "face");
        rawParent(face, limbs[Character.HEAD]);
        rawParent(humanoid, character);
        character.props.put("PrimaryPart", new Values.Ref(limbs[Character.HEAD]));
        rawParent(character, workspace);
        localPlayer.props.put("Character", new Values.Ref(character));
        player.walkSpeed = Character.WALK_SPEED;
        player.jumpPower = Character.JUMP_SPEED;
        player.maxHealth = 100f;
        player.health = 100f;
        lastHealth = 100f;
    }

    private void setLimbColor(int limb, int brickColor) {
        int rgb = BrickColors.rgb(brickColor);
        player.colors[limb][0] = ((rgb >> 16) & 255) / 255f;
        player.colors[limb][1] = ((rgb >> 8) & 255) / 255f;
        player.colors[limb][2] = (rgb & 255) / 255f;
    }

    private Types.CF limbCFrame(int i) {
        double c = Math.cos(player.yaw), s = Math.sin(player.yaw);
        double[] r = { c, 0, s, 0, 1, 0, -s, 0, c };
        double[][] off = { { 0, 3, 0 }, { -1.5, 3, 0 }, { 1.5, 3, 0 }, { -0.5, 1, 0 }, { 0.5, 1, 0 }, { 0, 4.5, 0 }, { 0, 3, 0 } };
        double ox = off[i][0], oy = off[i][1];
        return new Types.CF(player.x + c * ox, player.y + oy, player.z - s * ox, r);
    }

    private void teleport(Types.CF cf, int limb) {
        double[][] off = { { 0, 3, 0 }, { -1.5, 3, 0 }, { 1.5, 3, 0 }, { -0.5, 1, 0 }, { 0.5, 1, 0 }, { 0, 4.5, 0 }, { 0, 3, 0 } };
        player.x = (float) cf.x;
        player.y = (float) (cf.y - off[limb][1]);
        player.z = (float) cf.z;
        player.vy = 0;
        double lx = -cf.r[2], lz = -cf.r[8];
        if (lx * lx + lz * lz > 1e-6) player.yaw = (float) Math.atan2(-lx, -lz);
    }

    // ================================================================== instances

    static LuaTable INST_META;

    LuaValue wrap(Instance in) {
        if (in == null) return LuaValue.NIL;
        return new LuaUserdata(in, INST_META);
    }

    static Instance toInstance(LuaValue v) {
        if (!v.isuserdata()) return null;
        Object o = v.touserdata();
        return o instanceof Instance ? (Instance) o : null;
    }

    private Instance checkInst(Varargs a, String method) {
        Instance in = toInstance(a.arg1());
        if (in == null) throw new LuaError("Expected ':' not '.' calling member function " + method);
        return in;
    }

    String fullName(Instance in) {
        StringBuilder b = new StringBuilder(in.name());
        for (Instance p = in.parent; p != null && p != game; p = p.parent) b.insert(0, p.name() + ".");
        return b.toString();
    }

    static boolean isPartClass(String cls) {
        return cls.equals("Part") || cls.equals("WedgePart") || cls.equals("CornerWedgePart") || cls.equals("TrussPart")
                || cls.equals("SpawnLocation") || cls.equals("Seat") || cls.equals("VehicleSeat") || cls.equals("MeshPart")
                || cls.equals("UnionOperation") || cls.equals("SkateboardPlatform") || cls.equals("FlagStand")
                || cls.equals("Platform") || cls.equals("BasePart") || cls.equals("FormFactorPart");
    }

    static final String[][] IS_A = {
            { "BasePart", "Part", "WedgePart", "CornerWedgePart", "TrussPart", "SpawnLocation", "Seat", "VehicleSeat", "MeshPart",
                    "UnionOperation", "SkateboardPlatform", "FlagStand", "Platform", "FormFactorPart" },
            { "Part", "SpawnLocation", "Seat", "Platform", "SkateboardPlatform", "FlagStand" },
            { "PVInstance", "Model", "Part", "WedgePart", "CornerWedgePart", "TrussPart", "SpawnLocation", "Seat", "VehicleSeat",
                    "MeshPart", "UnionOperation", "Workspace" },
            { "Model", "Workspace", "Model", "Tool", "HopperBin" },
            { "ValueBase", "IntValue", "NumberValue", "StringValue", "BoolValue", "ObjectValue", "Vector3Value", "CFrameValue",
                    "Color3Value", "BrickColorValue", "RayValue" },
            { "BaseScript", "Script", "LocalScript" },
            { "LuaSourceContainer", "Script", "LocalScript", "ModuleScript" },
            { "GuiObject", "Frame", "TextLabel", "TextButton", "TextBox", "ImageLabel", "ImageButton", "ScrollingFrame" },
            { "GuiBase2d", "ScreenGui", "Frame", "TextLabel", "TextButton", "TextBox", "ImageLabel", "ImageButton", "ScrollingFrame", "BillboardGui", "SurfaceGui" },
            { "LayerCollector", "ScreenGui", "BillboardGui", "SurfaceGui" },
            { "BackpackItem", "Tool", "HopperBin" },
            { "Light", "PointLight", "SpotLight", "SurfaceLight" },
            { "DataModelMesh", "SpecialMesh", "BlockMesh", "CylinderMesh" },
            { "Message", "Message", "Hint" },
    };

    static boolean isA(Instance in, String cls) {
        if (in.className.equals(cls) || cls.equals("Instance")) return true;
        for (String[] row : IS_A) {
            if (!row[0].equals(cls)) continue;
            for (int i = 1; i < row.length; i++) if (row[i].equals(in.className)) return true;
        }
        return false;
    }

    private static final HashSet<String> EVENTS = new HashSet<String>(java.util.Arrays.asList(
            "Changed", "ChildAdded", "ChildRemoved", "DescendantAdded", "DescendantRemoving", "AncestryChanged",
            "Touched", "TouchEnded", "Died", "HealthChanged", "CharacterAdded", "CharacterRemoving", "PlayerAdded",
            "PlayerRemoving", "Heartbeat", "Stepped", "RenderStepped", "Chatted", "MouseClick", "mouseClick", "Completed",
            "Running", "Jumping", "FreeFalling", "Climbing", "StateChanged", "Activated", "Deactivated", "Equipped",
            "Unequipped", "MouseButton1Click", "MouseButton1Down", "MouseButton1Up", "MouseEnter", "MouseLeave",
            "InputBegan", "InputEnded", "InputChanged", "TouchTap", "JumpRequest", "Idled", "Loaded", "Event",
            "OnServerEvent", "OnClientEvent", "Button1Down", "Button1Up", "Move", "KeyDown", "KeyUp", "Triggered",
            "PromptTriggered", "MouseHoverEnter", "MouseHoverLeave", "RightMouseClick", "Selected", "FocusLost",
            "Seated", "MoveToFinished", "AnimationPlayed", "touched", "childAdded", "childRemoved", "changed", "died"));

    Signal signal(Instance in, String name) {
        if (in.signals == null) in.signals = new HashMap<String, Object>();
        String key = name;
        // old lower-case spellings share the same event
        if (java.lang.Character.isLowerCase(name.charAt(0)) && !name.equals("mouseClick")) key = java.lang.Character.toUpperCase(name.charAt(0)) + name.substring(1);
        Object s = in.signals.get(key);
        if (s == null) {
            boolean direct = in.className.equals("RunService");
            s = new Signal(this, key, direct);
            ((Signal) s).owner = in;
            in.signals.put(key, s);
        }
        return (Signal) s;
    }

    /** A handler was connected: parts start reporting touches. */
    void onConnect(Signal s) {
        if (!s.name.equals("Touched") || s.owner == null) return;
        Part p = partOf.get(s.owner);
        if (p != null && !p.touchWatch) {
            p.touchWatch = true;
            if (!p.canCollide) world.watched.add(p);
        }
    }

    // ---------------------------------------------------------------- property get

    LuaValue index(Instance in, String key) {
        // members common to every instance
        if (key.equals("Name") || key.equals("name")) return LuaValue.valueOf(in.name());
        if (key.equals("Parent") || key.equals("parent")) return wrap(in.parent);
        if (key.equals("ClassName") || key.equals("className")) return LuaValue.valueOf(in.className);
        if (key.equals("Archivable")) return LuaValue.TRUE;
        LuaValue m = METHODS.get(key);
        if (m != null) return m;
        if (EVENTS.contains(key)) return Signal.wrap(signal(in, key));

        LuaValue special = specialGet(in, key);
        if (special != null) return special;

        Object v = in.props.get(key);
        if (v != null) return toLua(in, key, v);
        for (Instance c : in.children) if (c.name().equals(key)) return wrap(c);
        LuaValue def = defaultProp(in, key);
        if (def != null) return def;
        if (in.parent == game) {
            // unknown member of a service we don't emulate: a harmless no-op so the rest of the script runs
            return NOOP;
        }
        return LuaValue.NIL;
    }

    private static final LuaValue NOOP = new Types.Fn() {
        @Override public Varargs invoke(Varargs a) { return LuaValue.NONE; }
    };

    private LuaValue specialGet(Instance in, String key) {
        String cls = in.className;
        Integer limb = limbIndex.get(in);
        if (limb != null) return limbGet(limb, key);
        if (isPartClass(cls)) return partGet(in, key);
        if (in == humanoid) {
            if (key.equals("Health") || key.equals("health")) return LuaValue.valueOf(player.dead ? 0 : player.health);
            if (key.equals("MaxHealth") || key.equals("maxHealth")) return LuaValue.valueOf(player.maxHealth);
            if (key.equals("WalkSpeed") || key.equals("walkSpeed")) return LuaValue.valueOf(player.walkSpeed);
            if (key.equals("JumpPower")) return LuaValue.valueOf(player.jumpPower);
            if (key.equals("Jump")) return LuaValue.valueOf(!player.grounded);
            if (key.equals("Torso") || key.equals("RootPart")) return wrap(limbs[key.equals("Torso") ? Character.TORSO : 6]);
            if (key.equals("FloorMaterial")) return Types.enumValue(Types.enumGet("Material", player.grounded ? "Plastic" : "Air"));
            if (key.equals("MoveDirection")) return Types.v3(0, 0, 0);
            if (key.equals("RigType")) return Types.enumValue(Types.enumGet("HumanoidRigType", "R6"));
        }
        if (in == localPlayer) {
            if (key.equals("Character") || key.equals("character")) return wrap(character);
            if (key.equals("userId") || key.equals("UserId")) return LuaValue.valueOf(1);
            if (key.equals("DisplayName")) return LuaValue.valueOf(in.name());
            if (key.equals("AccountAge")) return LuaValue.valueOf(365);
            if (key.equals("MembershipType")) return Types.enumValue(Types.enumGet("MembershipType", "None"));
        }
        if (in == players) {
            if (key.equals("LocalPlayer") || key.equals("localPlayer")) return wrap(localPlayer);
            if (key.equals("NumPlayers")) return LuaValue.valueOf(1);
            if (key.equals("MaxPlayers")) return LuaValue.valueOf(1);
            if (key.equals("RespawnTime")) return LuaValue.valueOf(Character.RESPAWN_TIME);
        }
        if (in == workspace) {
            if (key.equals("Gravity")) return LuaValue.valueOf(world.gravity);
            if (key.equals("CurrentCamera") || key.equals("currentCamera")) return wrap(camera());
            if (key.equals("DistributedGameTime")) return LuaValue.valueOf(time);
        }
        if (in == game) {
            if (key.equals("Workspace") || key.equals("workspace")) return wrap(workspace);
            if (key.equals("Players")) return wrap(players);
            if (key.equals("Lighting")) return wrap(lighting);
            if (key.equals("PlaceId") || key.equals("GameId") || key.equals("CreatorId") || key.equals("PlaceVersion")) return LuaValue.valueOf(0);
            if (key.equals("JobId")) return LuaValue.valueOf("");
        }
        if (cls.equals("Camera")) {
            if (key.equals("CFrame") || key.equals("CoordinateFrame")) {
                Types.V3 pos = new Types.V3(camera[0], camera[1], camera[2]);
                return Types.cf(Types.lookAt(pos, pos.add(new Types.V3(camera[3], camera[4], camera[5])), new Types.V3(0, 1, 0)));
            }
            if (key.equals("CameraSubject")) return wrap(humanoid);
            if (key.equals("FieldOfView")) return LuaValue.valueOf(70);
            if (key.equals("ViewportSize")) return Types.v2(800, 480);
        }
        if (in == lighting) {
            if (key.equals("TimeOfDay")) return LuaValue.valueOf(timeOfDay());
            if (key.equals("ClockTime")) return LuaValue.valueOf(clockTime());
        }
        if (cls.equals("Model")) {
            if (key.equals("PrimaryPart")) {
                Object r = in.props.get("PrimaryPart");
                return r instanceof Values.Ref ? wrap(((Values.Ref) r).target) : LuaValue.NIL;
            }
        }
        return null;
    }

    private Instance cameraInst;

    private Instance camera() {
        if (cameraInst != null) return cameraInst;
        for (Instance c : workspace.children) if (c.className.equals("Camera")) { cameraInst = c; return c; }
        cameraInst = new Instance("Camera");
        cameraInst.props.put("Name", "Camera");
        rawParent(cameraInst, workspace);
        return cameraInst;
    }

    private LuaValue defaultProp(Instance in, String key) {
        String cls = in.className;
        if (key.equals("Value")) {
            if (cls.equals("IntValue") || cls.equals("NumberValue")) return LuaValue.valueOf(0);
            if (cls.equals("StringValue")) return LuaValue.valueOf("");
            if (cls.equals("BoolValue")) return LuaValue.FALSE;
            if (cls.equals("Vector3Value")) return Types.v3(0, 0, 0);
            if (cls.equals("CFrameValue")) return Types.cf(Types.CF.at(0, 0, 0));
            if (cls.equals("Color3Value")) return Types.c3(0, 0, 0);
            if (cls.equals("BrickColorValue")) return Types.bc(194);
        }
        if (key.equals("Disabled") || key.equals("Enabled") && cls.equals("Script")) return LuaValue.FALSE;
        if (key.equals("Text")) return LuaValue.valueOf("");
        if (key.equals("Visible") || key.equals("Enabled")) return LuaValue.TRUE;
        if (cls.equals("Humanoid")) {
            if (key.equals("Health") || key.equals("MaxHealth")) return LuaValue.valueOf(100);
            if (key.equals("WalkSpeed")) return LuaValue.valueOf(16);
            if (key.equals("JumpPower")) return LuaValue.valueOf(50);
        }
        if (cls.equals("ClickDetector") && key.equals("MaxActivationDistance")) return LuaValue.valueOf(32);
        if (cls.equals("Sound")) {
            if (key.equals("IsPlaying") || key.equals("Playing") || key.equals("Looped")) return LuaValue.FALSE;
            if (key.equals("Volume")) return LuaValue.valueOf(0.5);
            if (key.equals("TimeLength") || key.equals("TimePosition")) return LuaValue.valueOf(0);
        }
        return null;
    }

    private LuaValue limbGet(int i, String key) {
        Types.CF cf = limbCFrame(i);
        if (key.equals("Position") || key.equals("position")) return Types.v3(cf.x, cf.y, cf.z);
        if (key.equals("CFrame") || key.equals("CoordinateFrame")) return Types.cf(cf);
        if (key.equals("Size") || key.equals("size")) {
            if (i == Character.HEAD) return Types.v3(2, 1, 1);
            return i == Character.TORSO || i == 6 ? Types.v3(2, 2, 1) : Types.v3(1, 2, 1);
        }
        if (key.equals("Velocity") || key.equals("AssemblyLinearVelocity")) return Types.v3(player.vx, player.vy, player.vz);
        if (key.equals("Anchored")) return LuaValue.FALSE;
        if (key.equals("CanCollide")) return LuaValue.valueOf(i != 6);
        if (key.equals("Color")) return Types.c3(player.colors[Math.min(i, 5)][0], player.colors[Math.min(i, 5)][1], player.colors[Math.min(i, 5)][2]);
        return null;
    }

    private LuaValue partGet(Instance in, String key) {
        Part p = partOf.get(in);
        if (key.equals("Position") || key.equals("position")) {
            if (p != null) return Types.v3(p.px, p.py, p.pz);
            Types.CF c = cframeProp(in);
            return Types.v3(c.x, c.y, c.z);
        }
        if (key.equals("CFrame") || key.equals("CoordinateFrame")) {
            if (p != null) return Types.cf(partCF(p));
            return Types.cf(cframeProp(in));
        }
        if (key.equals("Rotation") || key.equals("Orientation")) {
            Types.CF c = p != null ? partCF(p) : cframeProp(in);
            double[] e = c.eulerXYZ();
            return Types.v3(Math.toDegrees(e[0]), Math.toDegrees(e[1]), Math.toDegrees(e[2]));
        }
        if (key.equals("Size") || key.equals("size")) {
            if (p != null) return Types.v3(p.sx, p.sy, p.sz);
            Object s = in.getAny("size", "Size");
            if (s instanceof Values.Vec3) return Types.v3(((Values.Vec3) s).x, ((Values.Vec3) s).y, ((Values.Vec3) s).z);
            return Types.v3(4, 1.2, 2);
        }
        if (key.equals("Velocity") || key.equals("velocity") || key.equals("AssemblyLinearVelocity"))
            return p != null ? Types.v3(p.velX, p.velY, p.velZ) : Types.v3(0, 0, 0);
        if (key.equals("Color")) {
            if (p != null) return Types.c3(p.r, p.g, p.b);
        }
        if (key.equals("BrickColor") || key.equals("brickColor")) {
            Object bc = in.get("BrickColor");
            if (bc instanceof Values.BrickColor) return Types.bc(((Values.BrickColor) bc).number);
            if (p != null) return Types.bc(Types.bcNearest(p.r, p.g, p.b));
            return Types.bc(194);
        }
        if (key.equals("Material")) return Types.enumValue(Types.enumOf("Material", in.getInt("Material", 256)));
        if (key.equals("Shape")) return Types.enumValue(Types.enumOf("PartType", in.getInt("shape", in.getInt("Shape", 1))));
        if (key.equals("Transparency")) return LuaValue.valueOf(in.getFloat("Transparency", 0));
        if (key.equals("Reflectance")) return LuaValue.valueOf(in.getFloat("Reflectance", 0));
        if (key.equals("Anchored")) return LuaValue.valueOf(p != null ? p.anchored : in.getBool("Anchored", false));
        if (key.equals("CanCollide")) return LuaValue.valueOf(p != null ? p.canCollide : in.getBool("CanCollide", true));
        if (key.equals("Locked")) return LuaValue.valueOf(in.getBool("Locked", false));
        if (key.endsWith("Surface") && !key.endsWith("Input")) return Types.enumValue(Types.enumOf("SurfaceType", in.getInt(key, 0)));
        return null;
    }

    static Types.CF partCF(Part p) {
        double[] r = new double[9];
        for (int i = 0; i < 9; i++) r[i] = p.rot[i];
        return new Types.CF(p.px, p.py, p.pz, r);
    }

    private static Types.CF cframeProp(Instance in) {
        Object o = in.getAny("CFrame", "CoordinateFrame");
        if (o instanceof Values.CFrame) {
            Values.CFrame c = (Values.CFrame) o;
            double[] r = new double[9];
            for (int i = 0; i < 9; i++) r[i] = c.r[i];
            return new Types.CF(c.x, c.y, c.z, r);
        }
        return Types.CF.at(0, 0, 0);
    }

    LuaValue toLua(Instance owner, String key, Object v) {
        if (v instanceof LuaValue) return (LuaValue) v;
        if (v instanceof String) return LuaValue.valueOf((String) v);
        if (v instanceof Boolean) return LuaValue.valueOf((Boolean) v);
        if (v instanceof Number) return LuaValue.valueOf(((Number) v).doubleValue());
        if (v instanceof Values.Vec3) { Values.Vec3 x = (Values.Vec3) v; return Types.v3(x.x, x.y, x.z); }
        if (v instanceof Values.Color3) { Values.Color3 c = (Values.Color3) v; return Types.c3(c.r, c.g, c.b); }
        if (v instanceof Values.BrickColor) return Types.bc(((Values.BrickColor) v).number);
        if (v instanceof Values.CFrame) {
            Values.CFrame c = (Values.CFrame) v;
            double[] r = new double[9];
            for (int i = 0; i < 9; i++) r[i] = c.r[i];
            return Types.cf(new Types.CF(c.x, c.y, c.z, r));
        }
        if (v instanceof Values.Ref) return wrap(((Values.Ref) v).target);
        if (v instanceof Instance) return wrap((Instance) v);
        if (v instanceof Types.EnumItem) return Types.enumValue((Types.EnumItem) v);
        return LuaValue.valueOf(String.valueOf(v));
    }

    /** Lua value to what the place-file property maps store. */
    Object toJava(LuaValue v, Object old) {
        if (v.isnil()) return null;
        if (v.isboolean()) return v.toboolean();
        if (v.isnumber() && !v.isstring()) {
            if (old instanceof Integer) return (int) Math.round(v.todouble());
            return (float) v.todouble();
        }
        if (v.type() == LuaValue.TNUMBER) return (float) v.todouble();
        if (v.isstring()) {
            if (old instanceof Integer || old instanceof Float) {
                try { return old instanceof Integer ? (Object) Integer.parseInt(v.tojstring()) : (Object) Float.parseFloat(v.tojstring()); }
                catch (NumberFormatException ignored) { }
            }
            return v.tojstring();
        }
        if (v.isuserdata()) {
            Object o = v.touserdata();
            if (o instanceof Types.V3) { Types.V3 x = (Types.V3) o; return new Values.Vec3((float) x.x, (float) x.y, (float) x.z); }
            if (o instanceof Types.C3) { Types.C3 c = (Types.C3) o; return new Values.Color3((float) c.r, (float) c.g, (float) c.b); }
            if (o instanceof Types.BC) return new Values.BrickColor(((Types.BC) o).number);
            if (o instanceof Types.CF) {
                Types.CF c = (Types.CF) o;
                float[] r = new float[9];
                for (int i = 0; i < 9; i++) r[i] = (float) c.r[i];
                return new Values.CFrame((float) c.x, (float) c.y, (float) c.z, r);
            }
            if (o instanceof Types.EnumItem) return ((Types.EnumItem) o).value;
            if (o instanceof Instance) return new Values.Ref((Instance) o);
        }
        return v;
    }

    // ---------------------------------------------------------------- property set

    void setProp(Instance in, String key, LuaValue v) {
        if (key.equals("Parent") || key.equals("parent")) {
            Instance np = toInstance(v);
            if (!v.isnil() && np == null) throw new LuaError("Parent must be an Instance");
            if (in.locked) throw new LuaError("The Parent property of " + in.name() + " is locked");
            if (np == in) throw new LuaError("Attempt to set " + in.name() + " as its own parent");
            setParent(in, np);
            return;
        }
        if (key.equals("Name") || key.equals("name")) {
            in.props.put("Name", v.tojstring());
            Part p = partOf.get(in);
            if (p != null) p.name = v.tojstring();
            changed(in, "Name");
            return;
        }
        Integer limb = limbIndex.get(in);
        if (limb != null) { limbSet(limb, key, v); changed(in, key); return; }
        if (in == humanoid && humanoidSet(key, v)) { changed(in, key); return; }
        if (in == workspace && key.equals("Gravity")) { world.gravity = (float) v.checkdouble(); return; }
        if (in == lighting && lightingSet(key, v)) { changed(in, key); return; }
        if (in.className.equals("Humanoid") && (key.equals("Health") || key.equals("health"))) {
            float h = (float) v.checkdouble();
            in.props.put("Health", h);
            fire(in, "HealthChanged", LuaValue.valueOf(h));
            if (h <= 0) fire(in, "Died");
            return;
        }
        if (isPartClass(in.className)) { partSet(in, key, v); changed(in, key); return; }

        Object old = in.props.get(key);
        Object nv = toJava(v, old);
        if (in.className.equals("IntValue") && nv instanceof Float) nv = (float) Math.floor((Float) nv + 0.5);
        if (nv == null) in.props.remove(key); else in.props.put(key, nv);
        if ((in.className.equals("Script")) && key.equals("Disabled")) {
            if (!v.toboolean() && inWorkspace(in)) { in.started = false; runScript(in); }
        }
        if (in.className.equals("Message") || in.className.equals("Hint")) updateMessages();
        if (isA(in, "ValueBase") && key.equals("Value")) { fire(in, "Changed", v); return; }
        changed(in, key);
    }

    private void changed(Instance in, String key) {
        if (in.signals != null && in.signals.containsKey("Changed") && !isA(in, "ValueBase")) fire(in, "Changed", LuaValue.valueOf(key));
    }

    private boolean humanoidSet(String key, LuaValue v) {
        if (key.equals("Health") || key.equals("health")) {
            float h = (float) Math.min(v.checkdouble(), player.maxHealth);
            if (player.dead) return true;
            player.health = h;
            if (h <= 0) player.kill();
            return true;
        }
        if (key.equals("MaxHealth") || key.equals("maxHealth")) { player.maxHealth = (float) v.checkdouble(); return true; }
        if (key.equals("WalkSpeed") || key.equals("walkSpeed")) { player.walkSpeed = (float) v.checkdouble(); return true; }
        if (key.equals("JumpPower")) { player.jumpPower = (float) v.checkdouble(); return true; }
        if (key.equals("Jump")) { if (v.toboolean()) player.jumpRequest = true; return true; }
        return false;
    }

    private void limbSet(int i, String key, LuaValue v) {
        if (key.equals("CFrame") || key.equals("CoordinateFrame")) { teleport(Types.checkCF(v, "CFrame"), i); return; }
        if (key.equals("Position") || key.equals("position")) {
            Types.V3 p = Types.checkV3(v, "Position");
            Types.CF c = limbCFrame(i);
            teleport(new Types.CF(p.x, p.y, p.z, c.r), i);
            return;
        }
        if (key.equals("Velocity")) {
            Types.V3 p = Types.checkV3(v, "Velocity");
            player.vy = (float) p.y;
            return;
        }
        if (i < 6 && (key.equals("BrickColor") || key.equals("brickColor"))) {
            Types.BC b = Types.toBC(v);
            if (b != null) { setLimbColor(i, b.number); limbs[i].props.put("BrickColor", new Values.BrickColor(b.number)); }
            return;
        }
        if (i < 6 && key.equals("Color")) {
            Types.C3 c = Types.toC3(v);
            if (c != null) { player.colors[i][0] = (float) c.r; player.colors[i][1] = (float) c.g; player.colors[i][2] = (float) c.b; }
            return;
        }
        limbs[i].props.put(key, toJava(v, limbs[i].props.get(key)));
    }

    private void partSet(Instance in, String key, LuaValue v) {
        Part p = partOf.get(in);
        if (key.equals("Position") || key.equals("position")) {
            Types.V3 pos = Types.checkV3(v, "Position");
            if (p == null) { Types.CF c = cframeProp(in); setCFrameProp(in, new Types.CF(pos.x, pos.y, pos.z, c.r)); return; }
            if (p.px == (float) pos.x && p.py == (float) pos.y && p.pz == (float) pos.z) return;
            p.px = (float) pos.x; p.py = (float) pos.y; p.pz = (float) pos.z;
            moved(p);
            return;
        }
        if (key.equals("CFrame") || key.equals("CoordinateFrame")) {
            Types.CF c = Types.checkCF(v, "CFrame");
            if (p == null) { setCFrameProp(in, c); return; }
            setTransform(p, c);
            return;
        }
        if (key.equals("Rotation") || key.equals("Orientation")) {
            Types.V3 r = Types.checkV3(v, key);
            Types.CF rot = Types.angles(Math.toRadians(r.x), Math.toRadians(r.y), Math.toRadians(r.z));
            Types.CF cur = p != null ? partCF(p) : cframeProp(in);
            Types.CF c = new Types.CF(cur.x, cur.y, cur.z, rot.r);
            if (p == null) setCFrameProp(in, c); else setTransform(p, c);
            return;
        }
        if (key.equals("Velocity") || key.equals("velocity") || key.equals("AssemblyLinearVelocity")) {
            Types.V3 vel = Types.checkV3(v, "Velocity");
            if (p != null) {
                p.velX = (float) vel.x; p.velY = (float) vel.y; p.velZ = (float) vel.z;
                if (!p.anchored) { p.resting = false; markDynamic(p); }
            }
            return;
        }
        if (key.equals("Size") || key.equals("size")) {
            Types.V3 s = Types.checkV3(v, "Size");
            in.props.remove("size");
            in.props.put("Size", new Values.Vec3((float) s.x, (float) s.y, (float) s.z));
        } else if (key.equals("BrickColor") || key.equals("brickColor")) {
            Types.BC b = Types.toBC(v);
            if (b == null) throw new LuaError("BrickColor expected");
            in.props.remove("Color3uint8"); in.props.remove("Color");
            in.props.put("BrickColor", new Values.BrickColor(b.number));
        } else if (key.equals("Color")) {
            Types.C3 c = Types.toC3(v);
            if (c == null) throw new LuaError("Color3 expected");
            in.props.put("Color3uint8", new Values.Color3((float) c.r, (float) c.g, (float) c.b));
            in.props.put("BrickColor", new Values.BrickColor(Types.bcNearest(c.r, c.g, c.b)));
        } else if (key.equals("Material") || key.equals("Shape") || key.equals("shape") || key.endsWith("Surface") || key.equals("FormFactor") || key.equals("formFactor")) {
            int val;
            if (v.isuserdata() && v.touserdata() instanceof Types.EnumItem) val = ((Types.EnumItem) v.touserdata()).value;
            else if (v.isnumber()) val = v.toint();
            else val = Types.enumGet(key.equals("Material") ? "Material" : key.startsWith("Shape") || key.equals("shape") ? "PartType" : "SurfaceType", v.tojstring()).value;
            if (key.equals("Shape")) { in.props.remove("shape"); }
            in.props.put(key.equals("shape") ? "Shape" : key, val);
        } else {
            Object old = in.props.get(key);
            Object nv = toJava(v, old);
            if (nv != null && nv.equals(old)) return;
            if (nv == null) in.props.remove(key); else in.props.put(key, nv);
            if (!key.equals("Transparency") && !key.equals("CanCollide") && !key.equals("Anchored") && !key.equals("Reflectance")) return;
        }
        if (p != null) refreshLook(p, in);
    }

    private void setCFrameProp(Instance in, Types.CF c) {
        float[] r = new float[9];
        for (int i = 0; i < 9; i++) r[i] = (float) c.r[i];
        in.props.remove("CoordinateFrame");
        in.props.put("CFrame", new Values.CFrame((float) c.x, (float) c.y, (float) c.z, r));
    }

    private void setTransform(Part p, Types.CF c) {
        boolean same = p.px == (float) c.x && p.py == (float) c.y && p.pz == (float) c.z;
        for (int i = 0; i < 9 && same; i++) if (p.rot[i] != (float) c.r[i]) same = false;
        if (same) return;
        p.px = (float) c.x; p.py = (float) c.y; p.pz = (float) c.z;
        for (int i = 0; i < 9; i++) p.rot[i] = (float) c.r[i];
        moved(p);
    }

    private void moved(Part p) {
        markDynamic(p);
        syncCFrameProp(p);
        p.resting = false;
        collisionDirty = true;
    }

    private static void syncCFrameProp(Part p) {
        if (!(p.src instanceof Instance)) return;
        Instance in = (Instance) p.src;
        in.props.remove("CoordinateFrame");
        in.props.put("CFrame", new Values.CFrame(p.px, p.py, p.pz, p.rot.clone()));
    }

    private void refreshLook(Part p, Instance in) {
        Part fresh = WorldBuilder.makePart(in, classicStuds);
        if (fresh == null) return;
        float x = p.px, y = p.py, z = p.pz;
        float[] r = p.rot.clone();
        p.copyLook(fresh);
        p.px = x; p.py = y; p.pz = z;
        System.arraycopy(r, 0, p.rot, 0, 9);
        markDynamic(p);
        collisionDirty = true;
        if (p.touchWatch && !p.canCollide && !world.watched.contains(p)) world.watched.add(p);
    }

    void markDynamic(Part p) {
        if (p.dynamic) return;
        p.dynamic = true;
        newlyDynamic.add(p);
        collisionDirty = true;
    }

    // ---------------------------------------------------------------- lighting

    private float clock = -1;

    private float clockTime() {
        if (clock >= 0) return clock;
        Object ct = lighting.get("ClockTime");
        if (ct instanceof Number) return clock = ((Number) ct).floatValue();
        String tod = lighting.getString("TimeOfDay");
        clock = 14f;
        if (tod != null) {
            try {
                String[] p = tod.split(":");
                clock = Integer.parseInt(p[0].trim()) + (p.length > 1 ? Integer.parseInt(p[1].trim()) / 60f : 0)
                        + (p.length > 2 ? Integer.parseInt(p[2].trim()) / 3600f : 0);
            } catch (Exception ignored) { }
        }
        return clock;
    }

    private String timeOfDay() {
        float c = clockTime();
        int h = (int) c, m = (int) ((c - h) * 60), s = (int) (((c - h) * 60 - m) * 60);
        return String.format(Locale.US, "%02d:%02d:%02d", h, m, s);
    }

    private boolean lightingSet(String key, LuaValue v) {
        if (key.equals("TimeOfDay")) {
            clock = -1;
            lighting.props.remove("ClockTime");
            lighting.props.put("TimeOfDay", v.tojstring());
            clockTime();
        } else if (key.equals("ClockTime")) {
            clock = (float) (((v.checkdouble() % 24) + 24) % 24);
            lighting.props.put("ClockTime", clock);
        } else if (key.equals("FogEnd") || key.equals("FogStart") || key.equals("FogColor") || key.equals("OutdoorAmbient") || key.equals("Ambient") || key.equals("Brightness")) {
            lighting.props.put(key, toJava(v, lighting.props.get(key)));
        } else return false;
        lighting.props.put("ClockTime", clockTime());
        WorldBuilder.applyLighting(world, lighting);
        lightingDirty = true;
        return true;
    }

    // ---------------------------------------------------------------- tree changes

    boolean inWorkspace(Instance in) {
        for (Instance p = in; p != null; p = p.parent) if (p == workspace) return true;
        return false;
    }

    void setParent(Instance in, Instance np) {
        Instance op = in.parent;
        if (op == np) return;
        for (Instance a = np; a != null; a = a.parent) if (a == in) throw new LuaError("Attempt to set parent of " + in.name() + " to a descendant of itself");
        boolean wasIn = op != null && inWorkspace(op);
        in.setParent(np);
        boolean nowIn = np != null && inWorkspace(np);
        if (op != null) { fire(op, "ChildRemoved", wrap(in)); }
        if (np != null) {
            fire(np, "ChildAdded", wrap(in));
            for (Instance a = np; a != null; a = a.parent) fire(a, "DescendantAdded", wrap(in));
        }
        fire(in, "AncestryChanged", wrap(in), wrap(np));
        if (in.signals != null && in.signals.containsKey("Changed")) fire(in, "Changed", LuaValue.valueOf("Parent"));
        if (wasIn && !nowIn) leaveWorld(in);
        if (nowIn) enterWorld(in, !wasIn);
        if (in.className.equals("Message") || in.className.equals("Hint") || hasMessages(in)) updateMessages();
    }

    private boolean hasMessages(Instance in) {
        for (Instance c : in.children) if (c.className.equals("Message") || c.className.equals("Hint") || hasMessages(c)) return true;
        return false;
    }

    private void enterWorld(Instance in, boolean startScripts) {
        if (limbIndex.containsKey(in) || in == character) return;
        if (isPartClass(in.className)) {
            Part p = partOf.get(in);
            if (p == null) {
                p = WorldBuilder.makePart(in, classicStuds);
                if (p != null) {
                    p.src = in;
                    p.index = world.parts.size();
                    p.dynamic = true;
                    world.parts.add(p);
                    partOf.put(in, p);
                    collisionDirty = true;
                    if (in.signals != null && in.signals.containsKey("Touched")) {
                        p.touchWatch = true;
                        if (!p.canCollide) world.watched.add(p);
                    }
                }
            } else if (p.removed) {
                p.removed = false;
                markDynamic(p);
                collisionDirty = true;
                p.look++;
            }
        }
        if (startScripts && in.className.equals("Script") && !in.getBool("Disabled", false)) {
            // run after the current script yields, like a newly parented script does
            final Instance s = in;
            defer(new Types.Fn() {
                @Override public Varargs invoke(Varargs a) { runScript(s); return LuaValue.NONE; }
            }, 0, LuaValue.NONE);
        }
        for (Object c : in.children.toArray()) enterWorld((Instance) c, startScripts);
    }

    private void leaveWorld(Instance in) {
        Part p = partOf.get(in);
        if (p != null && !p.removed) {
            p.removed = true;
            markDynamic(p);
            collisionDirty = true;
            world.watched.remove(p);
        }
        for (Instance c : in.children) leaveWorld(c);
    }

    void destroy(Instance in) {
        if (in == null || in.locked) return;
        if (in == character) { player.kill(); return; }
        setParent(in, null);
        in.locked = true;
        if (in.signals != null) {
            for (Object s : in.signals.values()) ((Signal) s).handlers.clear();
        }
        for (Object c : in.children.toArray()) destroy((Instance) c);
    }

    private Instance cloneOf(Instance in) {
        if (limbIndex.containsKey(in) || in == character || in == humanoid) {
            // characters can't be copied wholesale; give an empty stand-in
            Instance c = new Instance(in.className);
            c.props.put("Name", in.name());
            return c;
        }
        Instance c = new Instance(in.className);
        c.props.putAll(in.props);
        Part p = partOf.get(in);
        if (p != null) c.props.put("CFrame", new Values.CFrame(p.px, p.py, p.pz, p.rot.clone()));
        for (Instance ch : in.children) cloneOf(ch).setParent(c);
        return c;
    }

    private void updateMessages() {
        String msg = null, hint = null;
        ArrayList<Instance> found = new ArrayList<Instance>();
        findMessages(workspace, found);
        findMessages(localPlayer, found);
        for (Instance m : found) {
            String t = m.getString("Text");
            if (t == null || t.length() == 0) continue;
            if (m.className.equals("Hint")) hint = t; else msg = t;
        }
        host.messages(msg, hint);
    }

    private void findMessages(Instance in, List<Instance> out) {
        for (Instance c : in.children) {
            if (c.className.equals("Message") || c.className.equals("Hint")) out.add(c);
            findMessages(c, out);
        }
    }

    // ---------------------------------------------------------------- Model helpers

    private void collectParts(Instance in, List<Part> out) {
        Part p = partOf.get(in);
        if (p != null && !p.removed) out.add(p);
        for (Instance c : in.children) collectParts(c, out);
    }

    private Types.CF modelPivot(Instance model) {
        Object r = model.props.get("PrimaryPart");
        if (r instanceof Values.Ref && ((Values.Ref) r).target != null) {
            Instance t = ((Values.Ref) r).target;
            if (limbIndex.containsKey(t)) return limbCFrame(limbIndex.get(t));
            Part p = partOf.get(t);
            if (p != null) return partCF(p);
        }
        float[] b = bounds(model);
        if (b == null) return Types.CF.at(0, 0, 0);
        return Types.CF.at((b[0] + b[3]) / 2, (b[1] + b[4]) / 2, (b[2] + b[5]) / 2);
    }

    private float[] bounds(Instance model) {
        ArrayList<Part> ps = new ArrayList<Part>();
        collectParts(model, ps);
        if (ps.isEmpty()) return null;
        float[] b = { Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE };
        for (Part p : ps) {
            float r = 0.5f * (float) Math.sqrt(p.sx * p.sx + p.sy * p.sy + p.sz * p.sz);
            float hy = 0.5f * (Math.abs(p.rot[3]) * p.sx + Math.abs(p.rot[4]) * p.sy + Math.abs(p.rot[5]) * p.sz);
            b[0] = Math.min(b[0], p.px - r); b[3] = Math.max(b[3], p.px + r);
            b[1] = Math.min(b[1], p.py - hy); b[4] = Math.max(b[4], p.py + hy);
            b[2] = Math.min(b[2], p.pz - r); b[5] = Math.max(b[5], p.pz + r);
        }
        return b;
    }

    /** Move every part of a model by the transform taking 'from' to 'to'. */
    private void transformModel(Instance model, Types.CF from, Types.CF to) {
        if (model == character) {
            teleport(to, 6);
            return;
        }
        Types.CF delta = to.mul(from.inverse());
        ArrayList<Part> ps = new ArrayList<Part>();
        collectParts(model, ps);
        for (Part p : ps) setTransform(p, delta.mul(partCF(p)));
    }

    // ================================================================== methods

    private final HashMap<String, LuaValue> METHODS = new HashMap<String, LuaValue>();

    private void method(String name, Types.Fn f) {
        METHODS.put(name, f);
        String lower = java.lang.Character.toLowerCase(name.charAt(0)) + name.substring(1);
        if (!METHODS.containsKey(lower)) METHODS.put(lower, f);
    }

    {
        method("FindFirstChild", new Types.Fn() {
            @Override public Varargs invoke(Varargs a) {
                Instance in = checkInst(a, "FindFirstChild");
                return wrap(findChild(in, a.checkjstring(2), a.optboolean(3, false)));
            }
        });
        method("FindFirstChildOfClass", new Types.Fn() {
            @Override public Varargs invoke(Varargs a) {
                Instance in = checkInst(a, "FindFirstChildOfClass");
                String cls = a.checkjstring(2);
                for (Instance c : in.children) if (c.className.equals(cls)) return wrap(c);
                return LuaValue.NIL;
            }
        });
        method("FindFirstChildWhichIsA", new Types.Fn() {
            @Override public Varargs invoke(Varargs a) {
                Instance in = checkInst(a, "FindFirstChildWhichIsA");
                String cls = a.checkjstring(2);
                for (Instance c : in.children) if (isA(c, cls)) return wrap(c);
                return LuaValue.NIL;
            }
        });
        method("FindFirstAncestor", new Types.Fn() {
            @Override public Varargs invoke(Varargs a) {
                Instance in = checkInst(a, "FindFirstAncestor");
                String n = a.checkjstring(2);
                for (Instance p = in.parent; p != null; p = p.parent) if (p.name().equals(n)) return wrap(p);
                return LuaValue.NIL;
            }
        });
        Types.Fn ancestorOfClass = new Types.Fn() {
            @Override public Varargs invoke(Varargs a) {
                Instance in = checkInst(a, "FindFirstAncestorOfClass");
                String n = a.checkjstring(2);
                for (Instance p = in.parent; p != null; p = p.parent) if (isA(p, n)) return wrap(p);
                return LuaValue.NIL;
            }
        };
        method("FindFirstAncestorOfClass", ancestorOfClass);
        method("FindFirstAncestorWhichIsA", ancestorOfClass);
        method("WaitForChild", new Types.Fn() {
            @Override public Varargs invoke(Varargs a) {
                Instance in = checkInst(a, "WaitForChild");
                String n = a.checkjstring(2);
                double limit = a.optdouble(3, -1), start = time;
                boolean warned = false;
                while (true) {
                    Instance c = findChild(in, n, false);
                    if (c != null) return wrap(c);
                    if (limit >= 0 && time - start >= limit) return LuaValue.NIL;
                    if (current() == null) return LuaValue.NIL;
                    if (!warned && time - start > 5) { warned = true; host.output("Infinite yield possible on '" + fullName(in) + ":WaitForChild(\"" + n + "\")'", 1); }
                    sleep(0);
                }
            }
        });
        Types.Fn children = new Types.Fn() {
            @Override public Varargs invoke(Varargs a) {
                Instance in = checkInst(a, "GetChildren");
                LuaTable t = new LuaTable();
                int i = 1;
                for (Object c : in.children.toArray()) t.set(i++, wrap((Instance) c));
                return t;
            }
        };
        method("GetChildren", children);
        method("children", children);
        method("GetDescendants", new Types.Fn() {
            @Override public Varargs invoke(Varargs a) {
                Instance in = checkInst(a, "GetDescendants");
                LuaTable t = new LuaTable();
                ArrayList<Instance> all = new ArrayList<Instance>();
                descendants(in, all);
                for (int i = 0; i < all.size(); i++) t.set(i + 1, wrap(all.get(i)));
                return t;
            }
        });
        Types.Fn destroyFn = new Types.Fn() {
            @Override public Varargs invoke(Varargs a) { destroy(checkInst(a, "Destroy")); return LuaValue.NONE; }
        };
        method("Destroy", destroyFn);
        method("Remove", new Types.Fn() {
            @Override public Varargs invoke(Varargs a) {
                Instance in = checkInst(a, "Remove");
                if (in == character) { player.kill(); return LuaValue.NONE; }
                setParent(in, null);
                return LuaValue.NONE;
            }
        });
        method("ClearAllChildren", new Types.Fn() {
            @Override public Varargs invoke(Varargs a) {
                Instance in = checkInst(a, "ClearAllChildren");
                for (Object c : in.children.toArray()) destroy((Instance) c);
                return LuaValue.NONE;
            }
        });
        method("Clone", new Types.Fn() {
            @Override public Varargs invoke(Varargs a) { return wrap(cloneOf(checkInst(a, "Clone"))); }
        });
        method("IsA", new Types.Fn() {
            @Override public Varargs invoke(Varargs a) { return LuaValue.valueOf(isA(checkInst(a, "IsA"), a.checkjstring(2))); }
        });
        method("IsDescendantOf", new Types.Fn() {
            @Override public Varargs invoke(Varargs a) {
                Instance in = checkInst(a, "IsDescendantOf"), other = toInstance(a.arg(2));
                for (Instance p = in.parent; p != null; p = p.parent) if (p == other) return LuaValue.TRUE;
                return LuaValue.FALSE;
            }
        });
        method("IsAncestorOf", new Types.Fn() {
            @Override public Varargs invoke(Varargs a) {
                Instance in = checkInst(a, "IsAncestorOf"), other = toInstance(a.arg(2));
                for (Instance p = other == null ? null : other.parent; p != null; p = p.parent) if (p == in) return LuaValue.TRUE;
                return LuaValue.FALSE;
            }
        });
        method("GetFullName", new Types.Fn() {
            @Override public Varargs invoke(Varargs a) { return LuaValue.valueOf(fullName(checkInst(a, "GetFullName"))); }
        });
        method("GetPropertyChangedSignal", new Types.Fn() {
            @Override public Varargs invoke(Varargs a) {
                Instance in = checkInst(a, "GetPropertyChangedSignal");
                final Signal s = signal(in, "Changed:" + a.checkjstring(2));
                final Signal ch = signal(in, "Changed");
                final String prop = a.checkjstring(2);
                if (!s.relayed) {
                    s.relayed = true;
                    ch.handlers.add(new Types.Fn() {
                        @Override public Varargs invoke(Varargs b) {
                            if (b.arg1().tojstring().equals(prop)) s.fire();
                            return LuaValue.NONE;
                        }
                    });
                }
                return Signal.wrap(s);
            }
        });
        Types.Fn getService = new Types.Fn() {
            @Override public Varargs invoke(Varargs a) {
                String n = a.checkjstring(2);
                if (n.equals("Workspace")) return wrap(workspace);
                return wrap(service(n));
            }
        };
        method("GetService", getService);
        method("service", getService);
        method("FindService", getService);
        method("IsLoaded", new Types.Fn() {
            @Override public Varargs invoke(Varargs a) { return LuaValue.TRUE; }
        });
        method("GetAttribute", new Types.Fn() {
            @Override public Varargs invoke(Varargs a) {
                Object v = checkInst(a, "GetAttribute").props.get("@" + a.checkjstring(2));
                return v == null ? LuaValue.NIL : toLua(null, null, v);
            }
        });
        method("SetAttribute", new Types.Fn() {
            @Override public Varargs invoke(Varargs a) {
                checkInst(a, "SetAttribute").props.put("@" + a.checkjstring(2), a.arg(3));
                return LuaValue.NONE;
            }
        });
        // ---- parts and models
        Types.Fn breakJoints = new Types.Fn() {
            @Override public Varargs invoke(Varargs a) {
                Instance in = checkInst(a, "BreakJoints");
                if (in == character || limbIndex.containsKey(in)) player.kill();
                return LuaValue.NONE;
            }
        };
        method("BreakJoints", breakJoints);
        method("MakeJoints", NOOP_M);
        method("GetMass", new Types.Fn() {
            @Override public Varargs invoke(Varargs a) {
                Part p = partOf.get(checkInst(a, "GetMass"));
                return LuaValue.valueOf(p == null ? 1 : p.sx * p.sy * p.sz * 0.7);
            }
        });
        method("GetTouchingParts", new Types.Fn() {
            @Override public Varargs invoke(Varargs a) { return new LuaTable(); }
        });
        method("MoveTo", new Types.Fn() {
            @Override public Varargs invoke(Varargs a) {
                Instance in = checkInst(a, "MoveTo");
                Types.V3 to = Types.checkV3(a.arg(2), "MoveTo");
                if (in == humanoid) return LuaValue.NONE;
                if (in == character) { teleport(Types.CF.at(to.x, to.y + 3, to.z), 6); return LuaValue.NONE; }
                float[] b = bounds(in);
                if (b == null) return LuaValue.NONE;
                Types.CF from = Types.CF.at((b[0] + b[3]) / 2, b[1], (b[2] + b[5]) / 2);
                transformModel(in, from, Types.CF.at(to.x, to.y, to.z));
                return LuaValue.NONE;
            }
        });
        method("TranslateBy", new Types.Fn() {
            @Override public Varargs invoke(Varargs a) {
                Instance in = checkInst(a, "TranslateBy");
                Types.V3 d = Types.checkV3(a.arg(2), "TranslateBy");
                transformModel(in, Types.CF.at(0, 0, 0), Types.CF.at(d.x, d.y, d.z));
                return LuaValue.NONE;
            }
        });
        Types.Fn getPivot = new Types.Fn() {
            @Override public Varargs invoke(Varargs a) {
                Instance in = checkInst(a, "GetPivot");
                Part p = partOf.get(in);
                if (p != null) return Types.cf(partCF(p));
                if (limbIndex.containsKey(in)) return Types.cf(limbCFrame(limbIndex.get(in)));
                return Types.cf(modelPivot(in));
            }
        };
        method("GetPivot", getPivot);
        method("GetModelCFrame", getPivot);
        method("GetPrimaryPartCFrame", getPivot);
        method("GetBoundingBox", new Types.Fn() {
            @Override public Varargs invoke(Varargs a) {
                Instance in = checkInst(a, "GetBoundingBox");
                float[] b = bounds(in);
                if (b == null) return LuaValue.varargsOf(Types.cf(Types.CF.at(0, 0, 0)), Types.v3(0, 0, 0));
                return LuaValue.varargsOf(Types.cf(Types.CF.at((b[0] + b[3]) / 2, (b[1] + b[4]) / 2, (b[2] + b[5]) / 2)),
                        Types.v3(b[3] - b[0], b[4] - b[1], b[5] - b[2]));
            }
        });
        method("GetExtentsSize", new Types.Fn() {
            @Override public Varargs invoke(Varargs a) {
                float[] b = bounds(checkInst(a, "GetExtentsSize"));
                return b == null ? Types.v3(0, 0, 0) : Types.v3(b[3] - b[0], b[4] - b[1], b[5] - b[2]);
            }
        });
        Types.Fn setPivot = new Types.Fn() {
            @Override public Varargs invoke(Varargs a) {
                Instance in = checkInst(a, "SetPrimaryPartCFrame");
                Types.CF to = Types.checkCF(a.arg(2), "SetPrimaryPartCFrame");
                Part p = partOf.get(in);
                if (p != null) { setTransform(p, to); return LuaValue.NONE; }
                transformModel(in, modelPivot(in), to);
                return LuaValue.NONE;
            }
        };
        method("SetPrimaryPartCFrame", setPivot);
        method("PivotTo", setPivot);
        // ---- humanoid
        method("TakeDamage", new Types.Fn() {
            @Override public Varargs invoke(Varargs a) {
                Instance in = checkInst(a, "TakeDamage");
                double d = a.checkdouble(2);
                if (in == humanoid) {
                    if (!player.dead) { player.health -= (float) d; if (player.health <= 0) player.kill(); }
                } else {
                    float before = in.getFloat("Health", 100);
                    if (before <= 0) return LuaValue.NONE;
                    float h = Math.max(0, before - (float) d);
                    in.props.put("Health", h);
                    fire(in, "HealthChanged", LuaValue.valueOf(h));
                    if (h <= 0) fire(in, "Died");
                }
                return LuaValue.NONE;
            }
        });
        method("GetState", new Types.Fn() {
            @Override public Varargs invoke(Varargs a) {
                String s = player.dead ? "Dead" : player.climbing ? "Climbing" : player.grounded ? "Running" : "Freefall";
                return Types.enumValue(Types.enumGet("HumanoidStateType", s));
            }
        });
        method("ChangeState", NOOP_M);
        method("SetStateEnabled", NOOP_M);
        method("EquipTool", NOOP_M);
        method("UnequipTools", NOOP_M);
        method("LoadAnimation", new Types.Fn() {
            @Override public Varargs invoke(Varargs a) {
                LuaTable t = new LuaTable();
                t.set("Play", NOOP_M); t.set("Stop", NOOP_M); t.set("AdjustSpeed", NOOP_M);
                t.set("Length", LuaValue.valueOf(1));
                return t;
            }
        });
        // ---- players
        Types.Fn fromCharacter = new Types.Fn() {
            @Override public Varargs invoke(Varargs a) {
                Instance c = toInstance(a.arg(2));
                return c != null && c == character ? wrap(localPlayer) : LuaValue.NIL;
            }
        };
        method("GetPlayerFromCharacter", fromCharacter);
        method("playerFromCharacter", fromCharacter);
        method("getPlayerFromCharacter", fromCharacter);
        Types.Fn getPlayers = new Types.Fn() {
            @Override public Varargs invoke(Varargs a) {
                LuaTable t = new LuaTable();
                t.set(1, wrap(localPlayer));
                return t;
            }
        };
        method("GetPlayers", getPlayers);
        method("getPlayers", getPlayers);
        method("GetPlayerByUserId", new Types.Fn() {
            @Override public Varargs invoke(Varargs a) { return a.optint(2, 0) == 1 ? wrap(localPlayer) : LuaValue.NIL; }
        });
        method("LoadCharacter", new Types.Fn() {
            @Override public Varargs invoke(Varargs a) {
                fire(localPlayer, "CharacterRemoving", wrap(character));
                setParent(character, null);
                player.respawn();
                makeCharacter();
                fire(localPlayer, "CharacterAdded", wrap(character));
                return LuaValue.NONE;
            }
        });
        method("Kick", new Types.Fn() {
            @Override public Varargs invoke(Varargs a) {
                host.messages("You were kicked from this place" + (a.isnil(2) ? "" : ": " + a.tojstring(2)), null);
                return LuaValue.NONE;
            }
        });
        method("GetMouse", new Types.Fn() {
            @Override public Varargs invoke(Varargs a) {
                Instance m = new Instance("Mouse");
                m.props.put("Name", "Mouse");
                return wrap(m);
            }
        });
        method("DistanceFromCharacter", new Types.Fn() {
            @Override public Varargs invoke(Varargs a) {
                Types.V3 p = Types.checkV3(a.arg(2), "DistanceFromCharacter");
                double dx = p.x - player.x, dy = p.y - (player.y + 3), dz = p.z - player.z;
                return LuaValue.valueOf(Math.sqrt(dx * dx + dy * dy + dz * dz));
            }
        });
        method("IsInGroup", new Types.Fn() {
            @Override public Varargs invoke(Varargs a) { return LuaValue.FALSE; }
        });
        method("GetRankInGroup", new Types.Fn() {
            @Override public Varargs invoke(Varargs a) { return LuaValue.valueOf(0); }
        });
        // ---- workspace
        Types.Fn rayFn = new Types.Fn() {
            @Override public Varargs invoke(Varargs a) {
                Object ro = a.arg(2).checkuserdata(Types.RayV.class);
                Types.RayV r = (Types.RayV) ro;
                Instance ignore = toInstance(a.arg(3));
                return raycast(r.origin, r.dir, ignore);
            }
        };
        method("FindPartOnRay", rayFn);
        method("FindPartOnRayWithIgnoreList", rayFn);
        method("findPartOnRay", rayFn);
        method("Raycast", new Types.Fn() {
            @Override public Varargs invoke(Varargs a) {
                Types.V3 o = Types.checkV3(a.arg(2), "Raycast"), d = Types.checkV3(a.arg(3), "Raycast");
                Varargs r = raycast(o, d, null);
                if (r.arg1().isnil()) return LuaValue.NIL;
                LuaTable t = new LuaTable();
                t.set("Instance", r.arg1());
                t.set("Position", r.arg(2));
                t.set("Normal", r.arg(3));
                t.set("Material", Types.enumValue(Types.enumGet("Material", "Plastic")));
                return t;
            }
        });
        method("FindPartsInRegion3", new Types.Fn() {
            @Override public Varargs invoke(Varargs a) { return new LuaTable(); }
        });
        // ---- lighting
        method("GetMinutesAfterMidnight", new Types.Fn() {
            @Override public Varargs invoke(Varargs a) { return LuaValue.valueOf(clockTime() * 60.0); }
        });
        method("SetMinutesAfterMidnight", new Types.Fn() {
            @Override public Varargs invoke(Varargs a) {
                lightingSet("ClockTime", LuaValue.valueOf(a.checkdouble(2) / 60.0));
                return LuaValue.NONE;
            }
        });
        // ---- Debris, TweenService, Chat
        method("AddItem", new Types.Fn() {
            @Override public Varargs invoke(Varargs a) {
                Instance in = toInstance(a.arg(2));
                if (in != null) debris.add(new Object[] { in, time + a.optdouble(3, 10) });
                return LuaValue.NONE;
            }
        });
        method("Create", new Types.Fn() {
            @Override public Varargs invoke(Varargs a) {
                Instance svc = checkInst(a, "Create");
                if (!svc.className.equals("TweenService")) return LuaValue.NIL;
                return makeTween(toInstance(a.arg(2)), a.arg(3), a.arg(4));
            }
        });
        method("Chat", new Types.Fn() {
            @Override public Varargs invoke(Varargs a) {
                Instance part = toInstance(a.arg(2));
                if (part != null && limbIndex.containsKey(part)) host.say(a.optjstring(3, ""));
                return LuaValue.NONE;
            }
        });
        // ---- Bindable / Remote events and functions (one player, so client and server are the same place)
        method("Fire", new Types.Fn() {
            @Override public Varargs invoke(Varargs a) { fireArgs(checkInst(a, "Fire"), "Event", null, a.subargs(2)); return LuaValue.NONE; }
        });
        method("FireServer", new Types.Fn() {
            @Override public Varargs invoke(Varargs a) { fireArgs(checkInst(a, "FireServer"), "OnServerEvent", wrap(localPlayer), a.subargs(2)); return LuaValue.NONE; }
        });
        method("FireClient", new Types.Fn() {
            @Override public Varargs invoke(Varargs a) { fireArgs(checkInst(a, "FireClient"), "OnClientEvent", null, a.subargs(3)); return LuaValue.NONE; }
        });
        method("FireAllClients", new Types.Fn() {
            @Override public Varargs invoke(Varargs a) { fireArgs(checkInst(a, "FireAllClients"), "OnClientEvent", null, a.subargs(2)); return LuaValue.NONE; }
        });
        method("Invoke", new Types.Fn() {
            @Override public Varargs invoke(Varargs a) { return callCallback(checkInst(a, "Invoke"), "OnInvoke", null, a.subargs(2)); }
        });
        method("InvokeServer", new Types.Fn() {
            @Override public Varargs invoke(Varargs a) { return callCallback(checkInst(a, "InvokeServer"), "OnServerInvoke", wrap(localPlayer), a.subargs(2)); }
        });
        method("InvokeClient", new Types.Fn() {
            @Override public Varargs invoke(Varargs a) { return callCallback(checkInst(a, "InvokeClient"), "OnClientInvoke", null, a.subargs(3)); }
        });
        // ---- sounds and misc
        method("Play", NOOP_M);
        method("Stop", NOOP_M);
        method("Pause", NOOP_M);
        method("Resume", NOOP_M);
        method("BindToClose", NOOP_M);
        method("SetCore", NOOP_M);
        method("SetCoreGuiEnabled", NOOP_M);
        method("GetCoreGuiEnabled", new Types.Fn() {
            @Override public Varargs invoke(Varargs a) { return LuaValue.TRUE; }
        });
        method("IsStudio", new Types.Fn() {
            @Override public Varargs invoke(Varargs a) { return LuaValue.FALSE; }
        });
        Types.Fn yes = new Types.Fn() {
            @Override public Varargs invoke(Varargs a) { return LuaValue.TRUE; }
        };
        method("IsServer", yes);
        method("IsClient", yes);
        method("IsRunning", yes);
        method("IsRunMode", yes);
    }

    private static final Types.Fn NOOP_M = new Types.Fn() {
        @Override public Varargs invoke(Varargs a) { return LuaValue.NONE; }
    };

    private void fireArgs(Instance in, String event, LuaValue first, Varargs rest) {
        int n = rest.narg() + (first != null ? 1 : 0);
        LuaValue[] args = new LuaValue[n];
        int i = 0;
        if (first != null) args[i++] = first;
        for (int k = 1; k <= rest.narg(); k++) args[i++] = rest.arg(k);
        fire(in, event, args);
    }

    private Varargs callCallback(Instance in, String prop, LuaValue first, Varargs rest) {
        Object f = in.props.get(prop);
        if (!(f instanceof LuaValue) || !((LuaValue) f).isfunction()) throw new LuaError(prop + " is not set on " + in.name());
        return first != null ? ((LuaValue) f).invoke(LuaValue.varargsOf(first, rest)) : ((LuaValue) f).invoke(rest);
    }

    private Instance findChild(Instance in, String name, boolean recursive) {
        for (Instance c : in.children) if (c.name().equals(name)) return c;
        if (recursive) for (Instance c : in.children) { Instance r = findChild(c, name, true); if (r != null) return r; }
        return null;
    }

    private static void descendants(Instance in, List<Instance> out) {
        for (Instance c : in.children) { out.add(c); descendants(c, out); }
    }

    private Varargs raycast(Types.V3 o, Types.V3 d, Instance ignore) {
        double len = d.mag();
        if (len < 1e-6) return LuaValue.varargsOf(LuaValue.NIL, Types.v3(o));
        Types.V3 u = d.mul(1 / len);
        col.query((float) Math.min(o.x, o.x + d.x) - 1, (float) Math.min(o.z, o.z + d.z) - 1,
                (float) Math.max(o.x, o.x + d.x) + 1, (float) Math.max(o.z, o.z + d.z) + 1, cand);
        if (ignore != null) {
            int k = 0;
            for (int i = 0; i < cand.size; i++) {
                Part p = world.parts.get(col.partOf(cand.data[i]));
                boolean skip = false;
                for (Instance x = p.src instanceof Instance ? (Instance) p.src : null; x != null; x = x.parent) if (x == ignore) { skip = true; break; }
                if (!skip) cand.data[k++] = cand.data[i];
            }
            cand.size = k;
        }
        float t = col.raycast((float) o.x, (float) o.y, (float) o.z, (float) u.x, (float) u.y, (float) u.z, (float) len, cand, hit);
        if (t < 0) return LuaValue.varargsOf(LuaValue.NIL, Types.v3(o.add(d)));
        Part p = world.parts.get(col.partOf(hit[0]));
        return LuaValue.varargsOf(new LuaValue[] { wrap(p.src instanceof Instance ? (Instance) p.src : null), Types.v3(o.add(u.mul(t))), Types.v3(0, 1, 0) });
    }

    // ---------------------------------------------------------------- tweens

    private LuaValue makeTween(Instance target, LuaValue info, LuaValue goals) {
        if (target == null || !goals.istable()) throw new LuaError("TweenService:Create needs an instance and a table of goals");
        final Tween tw = new Tween();
        tw.target = target;
        tw.length = info.istable() ? info.get("Time").optdouble(1) : 1;
        if (info.istable()) {
            LuaValue st = info.get("EasingStyle"), dir = info.get("EasingDirection");
            if (st.isuserdata()) tw.style = ((Types.EnumItem) st.touserdata()).value;
            if (dir.isuserdata()) tw.direction = ((Types.EnumItem) dir.touserdata()).value;
        }
        ArrayList<String> keys = new ArrayList<String>();
        ArrayList<LuaValue> to = new ArrayList<LuaValue>();
        LuaValue k = LuaValue.NIL;
        while (true) {
            Varargs n = goals.next(k);
            if ((k = n.arg1()).isnil()) break;
            keys.add(k.tojstring());
            to.add(n.arg(2));
        }
        tw.keys = keys.toArray(new String[0]);
        tw.to = to.toArray(new LuaValue[0]);
        Instance obj = new Instance("Tween");
        obj.props.put("Name", "Tween");
        tw.completed = signal(obj, "Completed");
        obj.props.put("__tween", tw);
        tweenOf.put(obj, tw);
        LuaTable t = new LuaTable();
        t.set("Completed", Signal.wrap(tw.completed));
        t.set("Play", new Types.Fn() {
            @Override public Varargs invoke(Varargs a) {
                tw.from = new LuaValue[tw.keys.length];
                for (int i = 0; i < tw.keys.length; i++) tw.from[i] = index(tw.target, tw.keys[i]);
                tw.start = time;
                if (!tw.playing) { tw.playing = true; tweens.add(tw); }
                return LuaValue.NONE;
            }
        });
        Types.Fn stop = new Types.Fn() {
            @Override public Varargs invoke(Varargs a) { tw.playing = false; tweens.remove(tw); return LuaValue.NONE; }
        };
        t.set("Cancel", stop);
        t.set("Pause", stop);
        return t;
    }

    private final IdentityHashMap<Instance, Tween> tweenOf = new IdentityHashMap<Instance, Tween>();

    private void stepTweens() {
        if (tweens.isEmpty()) return;
        for (Object o : tweens.toArray()) {
            Tween tw = (Tween) o;
            double a = tw.length <= 0 ? 1 : Math.min(1, (time - tw.start) / tw.length);
            double e = ease(a, tw.style, tw.direction);
            for (int i = 0; i < tw.keys.length; i++) {
                LuaValue v = mix(tw.from[i], tw.to[i], e);
                try { setProp(tw.target, tw.keys[i], v); } catch (LuaError err) { host.output(clean(err.getMessage()), 2); }
            }
            if (a >= 1) {
                tw.playing = false;
                tweens.remove(tw);
                tw.completed.fire(Types.enumValue(Types.enumGet("PlaybackState", "Completed")));
            }
        }
    }

    private static double ease(double t, int style, int dir) {
        if (style == 0) return t;
        if (dir == 0) return easeIn(t, style);
        if (dir == 1) return 1 - easeIn(1 - t, style);
        return t < 0.5 ? easeIn(t * 2, style) / 2 : 1 - easeIn((1 - t) * 2, style) / 2;
    }

    private static double easeIn(double t, int style) {
        switch (style) {
            case 1: return 1 - Math.cos(t * Math.PI / 2);
            case 3: return t * t;
            case 10: return t * t * t;
            case 4: return t * t * t * t;
            case 5: return t * t * t * t * t;
            case 8: return t == 0 ? 0 : Math.pow(2, 10 * t - 10);
            case 9: return 1 - Math.sqrt(1 - t * t);
            case 2: return 2.70158 * t * t * t - 1.70158 * t * t;
            default: return t * t;
        }
    }

    private static LuaValue mix(LuaValue a, LuaValue b, double t) {
        if (a.isnumber() && b.isnumber()) return LuaValue.valueOf(a.todouble() + (b.todouble() - a.todouble()) * t);
        Types.V3 va = Types.toV3(a), vb = Types.toV3(b);
        if (va != null && vb != null) return Types.v3(va.x + (vb.x - va.x) * t, va.y + (vb.y - va.y) * t, va.z + (vb.z - va.z) * t);
        Types.CF ca = Types.toCF(a), cb = Types.toCF(b);
        if (ca != null && cb != null) return Types.cf(Types.lerp(ca, cb, t));
        Types.C3 xa = Types.toC3(a), xb = Types.toC3(b);
        if (xa != null && xb != null) return Types.c3(xa.r + (xb.r - xa.r) * t, xa.g + (xb.g - xa.g) * t, xa.b + (xb.b - xa.b) * t);
        return t >= 1 ? b : a;
    }

    // ================================================================== Instance.new and the instance metatable

    private void installInstanceNew() {
        final ScriptEngine self = this;
        INST_META = new LuaTable();
        INST_META.set("__index", new TwoArgFunction() {
            @Override public LuaValue call(LuaValue s, LuaValue k) { return self.index((Instance) s.touserdata(), k.tojstring()); }
        });
        INST_META.set("__newindex", new ThreeArgFunction() {
            @Override public LuaValue call(LuaValue s, LuaValue k, LuaValue v) {
                self.setProp((Instance) s.touserdata(), k.tojstring(), v);
                return LuaValue.NONE;
            }
        });
        INST_META.set("__tostring", new OneArgFunction() {
            @Override public LuaValue call(LuaValue s) { return LuaValue.valueOf(((Instance) s.touserdata()).name()); }
        });
        INST_META.set("__type", "Instance");
        LuaTable inst = new LuaTable();
        inst.set("new", new Types.Fn() {
            @Override public Varargs invoke(Varargs a) {
                String cls = a.checkjstring(1);
                Instance in = new Instance(cls);
                in.props.put("Name", cls);
                defaults(in);
                Instance parent = toInstance(a.arg(2));
                if (parent != null) setParent(in, parent);
                return wrap(in);
            }
        });
        g.set("Instance", inst);
    }

    private static void defaults(Instance in) {
        if (isPartClass(in.className)) {
            in.props.put("Size", in.className.equals("TrussPart") ? new Values.Vec3(2, 2, 2) : new Values.Vec3(4, 1.2f, 2));
            in.props.put("CFrame", Values.CFrame.identity(0, 0, 0));
            in.props.put("BrickColor", new Values.BrickColor(194));
            in.props.put("Anchored", false);
            in.props.put("CanCollide", true);
            in.props.put("Transparency", 0f);
            in.props.put("Material", 256);
            in.props.put("TopSurface", 3);
            in.props.put("BottomSurface", 4);
        }
        if (in.className.equals("Humanoid")) { in.props.put("Health", 100f); in.props.put("MaxHealth", 100f); }
        if (in.className.equals("IntValue") || in.className.equals("NumberValue")) in.props.put("Value", 0f);
        if (in.className.equals("StringValue")) in.props.put("Value", "");
        if (in.className.equals("BoolValue")) in.props.put("Value", false);
        if (in.className.equals("Message") || in.className.equals("Hint")) in.props.put("Text", "");
    }
}
