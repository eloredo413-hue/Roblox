package com.brickplay.world;

import com.brickplay.io.Instance;
import com.brickplay.io.Values;

import java.util.Locale;

/** Turns an Instance tree into a World of Parts. */
public final class WorldBuilder {
    private final boolean classicStuds;
    /** When scripts run for real, kill bricks are left to them instead of guessed from names and script text. */
    private final boolean guessKill;
    private final World world = new World();

    public WorldBuilder(boolean classicStuds, boolean guessKill) { this.classicStuds = classicStuds; this.guessKill = guessKill; }

    public static World build(Instance root, boolean classicStuds) { return build(root, classicStuds, true); }

    public static World build(Instance root, boolean classicStuds, boolean guessKill) {
        return new WorldBuilder(classicStuds, guessKill).run(root);
    }

    /** Builds one part from an instance (used for parts made or changed by scripts). Null if it can't be a part. */
    public static Part makePart(Instance in, boolean classicStuds) {
        WorldBuilder b = new WorldBuilder(classicStuds, false);
        b.addPart(in, true);
        return b.world.parts.isEmpty() ? null : b.world.parts.get(0);
    }

    private World run(Instance root) {
        Instance ws = null;
        for (Instance c : root.children) if (c.className.equals("Workspace")) ws = c;
        // Model files (.rbxm) and very old places may have parts directly at the root
        walk(ws != null ? ws : root);
        if (ws != null) world.gravity = ws.getFloat("Gravity", 196.2f);
        if (world.gravity <= 0 || world.gravity > 2000) world.gravity = 196.2f;
        for (Instance c : root.children) if (c.className.equals("Lighting")) lighting(c);
        chooseSpawn();
        return world;
    }

    /** Re-read the Lighting service (scripts changing the time of day or fog). */
    public static void applyLighting(World w, Instance l) {
        WorldBuilder b = new WorldBuilder(false, false);
        b.lighting(l);
        w.daylight = b.world.daylight;
        w.fogEnd = b.world.fogEnd; w.fogStart = b.world.fogStart; w.fogColor = b.world.fogColor;
        w.ambientR = b.world.ambientR; w.ambientG = b.world.ambientG; w.ambientB = b.world.ambientB;
    }

    private void lighting(Instance l) {
        float clock = 14f;
        Object ct = l.get("ClockTime");
        if (ct instanceof Number) clock = ((Number) ct).floatValue();
        else {
            String tod = l.getString("TimeOfDay");
            if (tod != null) {
                try {
                    String[] p = tod.split(":");
                    clock = Integer.parseInt(p[0].trim()) + (p.length > 1 ? Integer.parseInt(p[1].trim()) / 60f : 0);
                } catch (Exception ignored) { }
            }
        }
        // 1 at noon, 0 at night, smooth around sunrise/sunset
        float d;
        if (clock < 5.5f || clock > 18.5f) d = 0f;
        else if (clock < 7f) d = (clock - 5.5f) / 1.5f;
        else if (clock > 17f) d = (18.5f - clock) / 1.5f;
        else d = 1f;
        world.daylight = 0.25f + 0.75f * d;
        float fe = l.getFloat("FogEnd", 100000f);
        if (fe < 5000f && fe > 1f) {
            world.fogEnd = fe;
            world.fogStart = Math.min(l.getFloat("FogStart", 0f), fe - 1f);
            Object fc = l.get("FogColor");
            if (fc instanceof Values.Color3) {
                Values.Color3 c = (Values.Color3) fc;
                world.fogColor = new float[] { c.r, c.g, c.b };
            }
        }
        Object amb = l.get("OutdoorAmbient");
        if (amb instanceof Values.Color3) {
            Values.Color3 c = (Values.Color3) amb;
            world.ambientR = c.r; world.ambientG = c.g; world.ambientB = c.b;
        }
    }

    private void walk(Instance in) {
        for (Instance c : in.children) {
            String cls = c.className;
            if (cls.equals("Camera") || cls.equals("Tool") || cls.equals("HopperBin")) continue;
            if (cls.equals("Terrain")) {
                if (LegacyTerrain.build(c, world) == 0 && hasSmoothTerrain(c)) world.skippedTerrain++;
                continue;
            }
            if (isPart(cls)) addPart(c, false);
            walk(c);
        }
    }

    /** Whether a Terrain object holds the newer smooth terrain, which is not drawn. */
    private static boolean hasSmoothTerrain(Instance t) {
        Object o = t.get("SmoothGrid");
        if (o instanceof byte[]) return ((byte[]) o).length > 8;
        if (o instanceof String) return ((String) o).length() > 8;
        return false;
    }

    static boolean isPart(String cls) {
        return cls.equals("Part") || cls.equals("WedgePart") || cls.equals("CornerWedgePart") || cls.equals("TrussPart")
                || cls.equals("SpawnLocation") || cls.equals("Seat") || cls.equals("VehicleSeat")
                || cls.equals("SkateboardPlatform") || cls.equals("FlagStand") || cls.equals("Platform")
                || cls.equals("MeshPart") || cls.equals("UnionOperation") || cls.equals("PartOperation")
                || cls.equals("IntersectOperation") || cls.equals("BasePart") || cls.equals("FormFactorPart");
    }

    private void addPart(Instance in, boolean keepAlways) {
        Part p = new Part();
        p.src = in;
        p.name = in.name();
        Object cfo = in.getAny("CFrame", "CoordinateFrame");
        if (cfo instanceof Values.CFrame) {
            Values.CFrame cf = (Values.CFrame) cfo;
            p.px = cf.x; p.py = cf.y; p.pz = cf.z;
            System.arraycopy(cf.r, 0, p.rot, 0, 9);
            orthonormalize(p.rot);
        }
        Object so = in.getAny("size", "Size", "InitialSize");
        if (so instanceof Values.Vec3) {
            Values.Vec3 v = (Values.Vec3) so;
            p.sx = v.x; p.sy = v.y; p.sz = v.z;
        } else if (in.className.equals("TrussPart")) {
            p.sx = 2; p.sy = 2; p.sz = 2;
        }
        if (!finite(p.px) || !finite(p.py) || !finite(p.pz) || !finite(p.sx) || !finite(p.sy) || !finite(p.sz)) return;
        if (Math.abs(p.px) > 1e6f || Math.abs(p.py) > 1e6f || Math.abs(p.pz) > 1e6f) return;
        p.sx = clampSize(p.sx); p.sy = clampSize(p.sy); p.sz = clampSize(p.sz);

        // colour
        Object col = in.getAny("Color3uint8", "Color");
        if (col instanceof Values.Color3) {
            Values.Color3 c = (Values.Color3) col;
            p.r = c.r; p.g = c.g; p.b = c.b;
        } else {
            Object bc = in.get("BrickColor");
            int num = 194;
            if (bc instanceof Values.BrickColor) num = ((Values.BrickColor) bc).number;
            else if (bc instanceof Integer) num = (Integer) bc;
            int rgb = BrickColors.rgb(num);
            p.r = ((rgb >> 16) & 255) / 255f; p.g = ((rgb >> 8) & 255) / 255f; p.b = (rgb & 255) / 255f;
        }
        float tr = in.getFloat("Transparency", 0f);
        p.alpha = 1f - Math.max(0f, Math.min(1f, tr));
        p.material = in.getInt("Material", Materials.PLASTIC);
        p.canCollide = in.getBool("CanCollide", true);
        p.anchored = in.getBool("Anchored", false);

        // shape
        String cls = in.className;
        if (cls.equals("WedgePart")) p.shape = Part.WEDGE;
        else if (cls.equals("CornerWedgePart")) p.shape = Part.CORNER_WEDGE;
        else if (cls.equals("TrussPart")) p.truss = true;
        else {
            Object sh = in.getAny("shape", "Shape");
            if (sh instanceof Integer) {
                switch ((Integer) sh) {
                    case 0: p.shape = Part.BALL; break;
                    case 2: p.shape = Part.CYLINDER; break;
                    case 3: p.shape = Part.WEDGE; break;
                    case 4: p.shape = Part.CORNER_WEDGE; break;
                    default: p.shape = Part.BLOCK;
                }
            }
        }
        p.visualShape = p.shape;
        p.vsx = p.sx; p.vsy = p.sy; p.vsz = p.sz;

        // surfaces (classic studs and inlets)
        String[] names = { "RightSurface", "LeftSurface", "TopSurface", "BottomSurface", "BackSurface", "FrontSurface" };
        boolean any = false;
        for (int i = 0; i < 6; i++) {
            int v = in.getInt(names[i], 0);
            p.surfaces[i] = (v == 3 || v == 5) ? Part.SURF_STUDS : v == 4 ? Part.SURF_INLET : v == 2 ? Part.SURF_WELD : v == 1 ? Part.SURF_GLUE : Part.SURF_SMOOTH;
            if (p.surfaces[i] != Part.SURF_SMOOTH) any = true;
        }
        if (classicStuds && !any && p.material == Materials.PLASTIC && p.shape == Part.BLOCK && !p.truss) {
            p.surfaces[Part.TOP] = Part.SURF_STUDS;
            p.surfaces[Part.BOTTOM] = Part.SURF_INLET;
        }

        // child meshes
        for (Instance c : in.children) {
            if (c.className.equals("SpecialMesh") || c.className.equals("BlockMesh") || c.className.equals("CylinderMesh")) {
                applyMesh(p, c);
            } else if (c.className.equals("Decal") || c.className.equals("Texture")) {
                // image assets need the internet; ignore
            } else if (c.className.equals("Script") || c.className.equals("LocalScript")) {
                if (guessKill && !c.getBool("Disabled", false) && looksLikeKillScript(c.getString("Source"))) p.kill = true;
            }
        }
        if (cls.equals("MeshPart")) world.skippedMeshes++;

        String lname = p.name.toLowerCase(Locale.US);
        if (guessKill && (lname.contains("kill") || lname.contains("lava"))) p.kill = true;
        if (cls.equals("SpawnLocation")) p.spawn = in.getBool("Enabled", true);
        p.visible = p.alpha > 0.02f;
        if (!keepAlways && !p.visible && !p.canCollide && !p.kill && !p.spawn && !hasScript(in)) return;
        p.index = world.parts.size();
        world.parts.add(p);
    }

    private void applyMesh(Part p, Instance m) {
        float sx = 1, sy = 1, sz = 1;
        Object sc = m.get("Scale");
        if (sc instanceof Values.Vec3) {
            Values.Vec3 v = (Values.Vec3) sc;
            sx = v.x; sy = v.y; sz = v.z;
        }
        int vs;
        if (m.className.equals("BlockMesh")) vs = Part.BLOCK;
        else if (m.className.equals("CylinderMesh")) vs = Part.CYLINDER_Y;
        else {
            int type = m.getInt("MeshType", 6);
            switch (type) {
                case 0: vs = Part.CYLINDER_Y; break;   // Head
                case 2: vs = Part.WEDGE; break;
                case 3: vs = Part.BALL; break;
                case 4: vs = Part.CYLINDER; break;
                case 5: world.skippedMeshes++; return; // FileMesh: needs downloaded asset; keep the box
                case 11: vs = Part.CORNER_WEDGE; break;
                default: vs = Part.BLOCK; break;
            }
            if (type == 0) { sx *= 1.25f; sz *= 1.25f; }
        }
        p.visualShape = vs;
        p.vsx = clampSize(p.sx * Math.abs(sx));
        p.vsy = clampSize(p.sy * Math.abs(sy));
        p.vsz = clampSize(p.sz * Math.abs(sz));
        if (vs != Part.BLOCK) { for (int i = 0; i < 6; i++) p.surfaces[i] = Part.SURF_SMOOTH; }
    }

    private static boolean hasScript(Instance in) {
        for (Instance c : in.children) if (c.className.equals("Script") || c.className.equals("LocalScript")) return true;
        return false;
    }

    static boolean looksLikeKillScript(String src) {
        if (src == null || src.length() == 0) return false;
        String s = src.replace(" ", "").replace("\t", "");
        return s.contains("Health=0") || s.contains(":BreakJoints()") || s.contains(".Health=-") || s.contains(":TakeDamage(100")
                || s.contains(":TakeDamage(math.huge") || s.contains("Health=Humanoid.Health-100") || s.contains(".Health-100");
    }

    private void chooseSpawn() {
        Part best = null;
        for (Part p : world.parts) if (p.spawn) { best = p; break; }
        if (best != null) {
            world.spawnX = best.px; world.spawnZ = best.pz; world.spawnY = best.topY() + 0.1f;
            world.hasSpawn = true;
            return;
        }
        // no spawn: stand on top of whatever is under the origin, or the highest part near the middle
        float top = Float.NEGATIVE_INFINITY;
        for (Part p : world.parts) {
            if (!p.canCollide) continue;
            if (p.contains(0, p.py, 0, 0.01f)) top = Math.max(top, p.topY());
        }
        if (top == Float.NEGATIVE_INFINITY) {
            Part pick = null;
            float bestD = Float.MAX_VALUE;
            for (Part p : world.parts) {
                if (!p.canCollide || p.kill) continue;
                float d = p.px * p.px + p.pz * p.pz;
                if (d < bestD) { bestD = d; pick = p; }
            }
            if (pick != null) { world.spawnX = pick.px; world.spawnZ = pick.pz; top = pick.topY(); }
            else top = 0;
        }
        world.spawnY = top + 0.1f;
    }

    private static float clampSize(float v) {
        v = Math.abs(v);
        if (v < 0.05f) return 0.05f;
        return Math.min(v, 4096f);
    }

    private static boolean finite(float v) { return !Float.isNaN(v) && !Float.isInfinite(v); }

    /** Gram-Schmidt on the columns so slightly bad matrices don't skew geometry. */
    static void orthonormalize(float[] m) {
        float ax = m[0], ay = m[3], az = m[6];
        float bx = m[1], by = m[4], bz = m[7];
        float la = (float) Math.sqrt(ax * ax + ay * ay + az * az);
        if (la < 1e-6f || Float.isNaN(la)) { m[0] = 1; m[1] = 0; m[2] = 0; m[3] = 0; m[4] = 1; m[5] = 0; m[6] = 0; m[7] = 0; m[8] = 1; return; }
        ax /= la; ay /= la; az /= la;
        float d = ax * bx + ay * by + az * bz;
        bx -= d * ax; by -= d * ay; bz -= d * az;
        float lb = (float) Math.sqrt(bx * bx + by * by + bz * bz);
        if (lb < 1e-6f) { bx = 0; by = 1; bz = 0; if (Math.abs(ay) > 0.9f) { bx = 1; by = 0; } lb = 1; }
        bx /= lb; by /= lb; bz /= lb;
        float cx = ay * bz - az * by, cy = az * bx - ax * bz, cz = ax * by - ay * bx;
        m[0] = ax; m[3] = ay; m[6] = az;
        m[1] = bx; m[4] = by; m[7] = bz;
        m[2] = cx; m[5] = cy; m[8] = cz;
    }
}
