package com.brickplay.game;

import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.media.AudioManager;
import android.media.SoundPool;
import android.os.SystemClock;

import java.io.File;

/**
 * The character's sounds, triggered like the classic avatar sounds (the project owner's "Old Sounds" script):
 * a button click on jumping (cut off after 0.15 s), a whoosh when falling starts (stopped on landing), minifig
 * footsteps looping while running on the ground, and a death sound. Nothing plays on landing.
 *
 * Sound files: if the phone has a file with one of the classic names in BrickPlay/sounds/ (button.wav,
 * swoosh.wav, bfsl-minifigfoots1.mp3, uuhhh.mp3 or oof.ogg / oof.mp3, splat.wav, hit.wav, click.wav), that file is
 * used; otherwise the app's own stand-in sound (assets/sfx, made by tools/make_sounds.py). The app itself ships
 * no game's sound files. Works from Android 1.5 up; does nothing if no sound could be loaded.
 */
public final class Sfx {
    public static final int JUMP = 0, FALL = 1, RUN = 2, DIE = 3, SPLAT = 4, HIT = 5, CLICK = 6;
    /** File names looked for in BrickPlay/sounds/ (first match wins), per sound. */
    private static final String[][] FILES = {
            { "button.wav", "button.mp3", "button.ogg", "jump.wav" },
            { "swoosh.wav", "swoosh.mp3", "swoosh.ogg", "freefall.wav", "freefall.mp3", "freefall.ogg" },
            { "bfsl-minifigfoots1.mp3", "bfsl-minifigfoots1.wav", "bfsl-minifigfoots1.ogg", "running.wav", "running.mp3" },
            { "uuhhh.mp3", "uuhhh.wav", "uuhhh.ogg", "oof.ogg", "oof.mp3", "oof.wav" },
            { "splat.wav", "splat.mp3", "splat.ogg" },
            { "hit.wav", "hit.mp3", "hit.ogg" },
            { "click.wav", "click.mp3", "click.ogg" },
    };
    private static final String[] BUILT_IN = { "jump", "swoosh", "run", "die", "land", "hit", "click" };
    private static final float[] VOLUME = { 0.9f, 0.7f, 0.6f, 1f, 0.8f, 0.8f, 0.6f };

    private SoundPool pool;
    private final int[] ids = new int[FILES.length];
    public volatile boolean enabled = true;
    /** How many sounds came from BrickPlay/sounds/ (for the settings screen). */
    public int customCount;
    private int jumpStream, fallStream, runStream;
    private long jumpStop;
    private boolean wasAir, wasDead;

    public Sfx(Context c) {
        try {
            pool = new SoundPool(6, AudioManager.STREAM_MUSIC, 0);
            File dir = new File(android.os.Environment.getExternalStorageDirectory(), "BrickPlay/sounds");
            for (int i = 0; i < FILES.length; i++) {
                for (String name : FILES[i]) {
                    File f = new File(dir, name);
                    if (f.isFile() && f.length() > 0) {
                        try { ids[i] = pool.load(f.getAbsolutePath(), 1); customCount++; } catch (Throwable ignored) { ids[i] = 0; }
                        if (ids[i] != 0) break;
                    }
                }
                if (ids[i] == 0) {
                    AssetFileDescriptor fd = c.getAssets().openFd("sfx/" + BUILT_IN[i] + ".wav");
                    ids[i] = pool.load(fd, 1);
                    fd.close();
                }
            }
        } catch (Throwable t) {
            pool = null;
        }
    }

    public int play(int s) { return play(s, 0); }

    private int play(int s, int loop) {
        SoundPool p = pool;
        if (p == null || !enabled || ids[s] == 0) return 0;
        try { return p.play(ids[s], VOLUME[s], VOLUME[s], 1, loop, 1f); } catch (Throwable ignored) { return 0; }
    }

    private int stop(int stream) {
        SoundPool p = pool;
        if (p != null && stream != 0) try { p.stop(stream); } catch (Throwable ignored) { }
        return 0;
    }

    /** Once a frame: plays and stops the character's sounds from its state and events. */
    public void character(Character ch) {
        int ev = ch.events;
        ch.events = 0;
        long now = SystemClock.uptimeMillis();
        if (ch.dead) {
            if (!wasDead) {
                jumpStream = stop(jumpStream); fallStream = stop(fallStream); runStream = stop(runStream);
                play(DIE);
            }
            wasDead = true;
            wasAir = false;
            return;
        }
        wasDead = false;
        if ((ev & Character.EV_JUMP) != 0 || (ev & Character.EV_BOUNCE) != 0) {
            stop(jumpStream);
            jumpStream = play(JUMP);
            jumpStop = now + 150;
        }
        if (jumpStream != 0 && now >= jumpStop) jumpStream = stop(jumpStream);
        // falling (also right after a jump, as the old humanoid went from jumping straight into free fall)
        boolean air = !ch.grounded && !ch.climbing && !ch.bouncing && (ch.airTime > 0.1f || ch.vy > 0);
        if (air && !wasAir) { stop(fallStream); fallStream = play(FALL); }
        if (!air && wasAir) fallStream = stop(fallStream);
        wasAir = air;
        // running: footsteps loop while moving on the ground
        boolean running = ch.grounded && !ch.climbing && ch.moveSpeed > 0.5f && ch.walkAmount > 0.05f;
        if (running && runStream == 0) runStream = play(RUN, -1);
        else if (!running && runStream != 0) runStream = stop(runStream);
    }

    public void release() {
        SoundPool p = pool;
        pool = null;
        if (p != null) p.release();
    }
}
