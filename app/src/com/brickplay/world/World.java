package com.brickplay.world;

import java.util.ArrayList;
import java.util.List;

/** Everything needed to play a loaded place. */
public final class World {
    public final List<Part> parts = new ArrayList<Part>();
    public String title = "Place";
    public float spawnX = 0, spawnY = 10, spawnZ = 0;
    public boolean hasSpawn;
    public float gravity = 196.2f;
    /** Daylight 0..1 derived from the Lighting service's clock time. */
    public float daylight = 1f;
    public float fogEnd = 1500f, fogStart = 600f;
    public float[] fogColor; // null = use sky colour
    public float ambientR = 0.5f, ambientG = 0.5f, ambientB = 0.5f;
    public int skippedMeshes;
    public int skippedTerrain;
    /** Non-collidable parts that scripts listen to with Touched; tested against the character by volume. */
    public final List<Part> watched = new ArrayList<Part>();
}
