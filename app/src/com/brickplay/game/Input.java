package com.brickplay.game;

/** Touch input shared between the UI thread (writer) and the GL thread (reader). */
public final class Input {
    public volatile float joyX, joyY;     // -1..1, joyY negative = forward
    public volatile boolean jump;
    private float yawDelta, pitchDelta, zoomFactor = 1f;

    public synchronized void addLook(float dyaw, float dpitch) { yawDelta += dyaw; pitchDelta += dpitch; }
    public synchronized void addZoom(float factor) { zoomFactor *= factor; }

    /** Returns {yaw, pitch, zoom} accumulated since the last call and resets them. */
    public synchronized void take(float[] out) {
        out[0] = yawDelta; out[1] = pitchDelta; out[2] = zoomFactor;
        yawDelta = 0; pitchDelta = 0; zoomFactor = 1f;
    }
}
