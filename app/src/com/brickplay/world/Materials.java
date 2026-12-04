package com.brickplay.world;

/** Material enum values used in place files, and the texture each maps to. */
public final class Materials {
    private Materials() {}

    public static final int PLASTIC = 256, SMOOTH_PLASTIC = 272, NEON = 288, WOOD = 512, WOOD_PLANKS = 528,
            MARBLE = 784, BASALT = 788, SLATE = 800, CRACKED_LAVA = 804, CONCRETE = 816, LIMESTONE = 820,
            GRANITE = 832, PAVEMENT = 836, BRICK = 848, PEBBLE = 864, COBBLESTONE = 880, ROCK = 896,
            SANDSTONE = 912, CORRODED_METAL = 1040, DIAMOND_PLATE = 1056, FOIL = 1072, METAL = 1088,
            GRASS = 1280, LEAFY_GRASS = 1284, SAND = 1296, FABRIC = 1312, SNOW = 1328, MUD = 1344,
            GROUND = 1360, ASPHALT = 1376, SALT = 1392, ICE = 1536, GLACIER = 1552, GLASS = 1568,
            FORCE_FIELD = 1584, AIR = 1792, WATER = 2048;

    // texture ids (see render.Textures)
    public static final int TEX_SMOOTH = 0, TEX_STUDS = 1, TEX_INLET = 2, TEX_WOOD = 3, TEX_BRICK = 4,
            TEX_ROCK = 5, TEX_GRASS = 6, TEX_METAL = 7, TEX_TRUSS = 8, TEX_PLANKS = 9, TEX_WELD = 10, TEX_GLUE = 11, TEX_COUNT = 12;

    /** Texture for a non-plastic material, or -1 to use the surface (studs/inlet/smooth). */
    public static int texture(int mat) {
        switch (mat) {
            case WOOD: return TEX_WOOD;
            case WOOD_PLANKS: return TEX_PLANKS;
            case BRICK: case COBBLESTONE: case PAVEMENT: return TEX_BRICK;
            case MARBLE: case BASALT: case SLATE: case CRACKED_LAVA: case CONCRETE: case LIMESTONE: case GRANITE:
            case PEBBLE: case ROCK: case SANDSTONE: case SAND: case SNOW: case MUD: case GROUND: case ASPHALT:
            case SALT: case GLACIER: case FABRIC:
                return TEX_ROCK;
            case CORRODED_METAL: case DIAMOND_PLATE: case METAL: case FOIL: return TEX_METAL;
            case GRASS: case LEAFY_GRASS: return TEX_GRASS;
            default: return -1;
        }
    }

    /** Texture repeat size in studs. */
    public static float tile(int tex) {
        switch (tex) {
            case TEX_STUDS: case TEX_INLET: case TEX_TRUSS: case TEX_WELD: case TEX_GLUE: return 1f;
            case TEX_BRICK: case TEX_PLANKS: return 4f;
            case TEX_GRASS: case TEX_ROCK: return 8f;
            default: return 4f;
        }
    }
}
