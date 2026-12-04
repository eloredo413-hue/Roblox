package com.brickplay.game;

import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.media.AudioManager;
import android.media.SoundPool;

/**
 * The character's sound effects (assets/sfx, made by tools/make_sounds.py), played through a SoundPool.
 * Works from Android 1.5 up. Safe to call from any thread; does nothing if the sounds could not be loaded.
 */
public final class Sfx {
    public static final int JUMP = 0, LAND = 1, HIT = 2, DIE = 3, SWOOSH = 4, STEP1 = 5, STEP2 = 6, BOING = 7, CLICK = 8;
    private static final String[] NAMES = { "jump", "land", "hit", "die", "swoosh", "step1", "step2", "boing", "click" };
    private static final float[] VOLUME = { 0.8f, 0.7f, 0.9f, 1f, 0.55f, 0.35f, 0.35f, 0.8f, 0.6f };

    private SoundPool pool;
    private final int[] ids = new int[NAMES.length];
    public volatile boolean enabled = true;
    private int stepToggle;
    private float stepPhase = -1;

    public Sfx(Context c) {
        try {
            pool = new SoundPool(5, AudioManager.STREAM_MUSIC, 0);
            for (int i = 0; i < NAMES.length; i++) {
                AssetFileDescriptor fd = c.getAssets().openFd("sfx/" + NAMES[i] + ".wav");
                ids[i] = pool.load(fd, 1);
                fd.close();
            }
        } catch (Throwable t) {
            pool = null;
        }
    }

    public void play(int s) {
        SoundPool p = pool;
        if (p == null || !enabled || ids[s] == 0) return;
        try { p.play(ids[s], VOLUME[s], VOLUME[s], 1, 0, 1f); } catch (Throwable ignored) { }
    }

    /** Plays the sounds for the character's events of this frame, and its footsteps. */
    public void character(Character ch) {
        int ev = ch.events;
        ch.events = 0;
        if ((ev & Character.EV_DIE) != 0) play(DIE);
        if ((ev & Character.EV_BOUNCE) != 0) play(BOING);
        else if ((ev & Character.EV_JUMP) != 0) play(JUMP);
        if ((ev & Character.EV_HARD_LAND) != 0) play(HIT);
        else if ((ev & Character.EV_LAND) != 0) play(LAND);
        if ((ev & Character.EV_FALL) != 0) play(SWOOSH);
        // a footstep each time a foot comes down
        if (ch.grounded && !ch.dead && ch.walkAmount > 0.6f) {
            float ph = (float) Math.floor(ch.walkPhase / (float) Math.PI);
            if (stepPhase >= 0 && ph != stepPhase) play((stepToggle++ & 1) == 0 ? STEP1 : STEP2);
            stepPhase = ph;
        } else stepPhase = -1;
    }

    public void release() {
        SoundPool p = pool;
        pool = null;
        if (p != null) p.release();
    }
}
