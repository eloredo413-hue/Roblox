package com.brickplay.game;

/** Touch input shared between the UI thread (writer) and the GL thread (reader). */
public final class Input {
    public volatile float joyX, joyY;     // -1..1, joyY negative = forward
    public volatile boolean jump;
    private float yawDelta, pitchDelta, zoomFactor = 1f;
    private float tapX = -1, tapY = -1;

    public synchronized void addLook(float dyaw, float dpitch) { yawDelta += dyaw; pitchDelta += dpitch; }
    public synchronized void addZoom(float factor) { zoomFactor *= factor; }
    /** A short tap on the 3D view (for click detectors), in pixels. */
    public synchronized void tap(float x, float y) { tapX = x; tapY = y; }

    /** Returns {yaw, pitch, zoom, tapX, tapY} accumulated since the last call and resets them (tap -1 when none). */
    public synchronized void take(float[] out) {
        out[0] = yawDelta; out[1] = pitchDelta; out[2] = zoomFactor; out[3] = tapX; out[4] = tapY;
        yawDelta = 0; pitchDelta = 0; zoomFactor = 1f; tapX = -1; tapY = -1;
    }
}
