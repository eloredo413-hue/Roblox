package com.brickplay.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;

import com.brickplay.game.Input;
import com.brickplay.script.ScriptEngine;

import java.util.ArrayList;
import java.util.List;

/**
 * In-game HUD in the early-2010s phone layout, all drawn in code:
 * Leave / Chat buttons top-left, health bar bottom-centre, thumbstick bottom-left, jump button bottom-right,
 * leaderboard top-right, script Messages and Hints, a slide-up "leave?" box, speech bubbles and an output console.
 */
public final class ControlsView extends View {
    public interface HudListener {
        void onLeaveConfirmed();
        void onChatPressed();
    }

    private final Input input;
    private final HudListener listener;
    private final float dp;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG), text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Typeface bold = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD);
    public ScriptEngine engine;

    // touch state
    private int joyId = -1, jumpId = -1, camA = -1, camB = -1, buttonId = -1;
    private float joyX, joyY;
    private float lastAx, lastAy, lastBx, lastBy;
    private float downX, downY;
    private long downTime;
    private boolean camMoved;
    public com.brickplay.game.Sfx sfx;
    private int pressedButton = 0; // 1 leave, 2 chat, 3 cancel, 4 confirm

    // layout
    private final RectF leaveRect = new RectF(), chatRect = new RectF(), healthRect = new RectF();
    private final RectF dialogRect = new RectF(), cancelRect = new RectF(), confirmRect = new RectF();
    private float joyCx, joyCy, joyR, jumpCx, jumpCy, jumpR;

    // state from the game
    public volatile float headX, headY, health = 100f;
    public volatile boolean headOnScreen;
    private float shownHealth = 100f;
    private long hurtStart = -100000;
    public String status = "";
    public String note = "";
    private volatile String message, hint;

    // leave dialog
    private boolean dialogOpen;
    private long dialogAnimStart;

    // chat bubbles
    private static final class Bubble { String text; long expires; }
    private final List<Bubble> bubbles = new ArrayList<Bubble>();

    // output console
    private final List<String[]> outputLines = new ArrayList<String[]>();
    private boolean showOutput;
    private long lastErrorFlash = -100000;
    private String lastError;

    public ControlsView(Context ctx, Input input, HudListener listener) {
        super(ctx);
        this.input = input;
        this.listener = listener;
        dp = ctx.getResources().getDisplayMetrics().density;
        text.setTypeface(bold);
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        float bw = 66 * dp, bh = 28 * dp, top = 5 * dp, left = 6 * dp;
        leaveRect.set(left, top, left + bw, top + bh);
        chatRect.set(left + bw + 8 * dp, top, left + 2 * bw + 8 * dp, top + bh);
        // the 2013 health bar: a 170 x 18 black frame centred 22 above the bottom edge
        float hw = 170 * dp, hh = 18 * dp;
        healthRect.set(w / 2f - hw / 2, h - 22 * dp - hh / 2 - 4 * dp, w / 2f + hw / 2, h - 22 * dp + hh / 2 - 4 * dp);
        joyR = 52 * dp; joyCx = 16 * dp + joyR; joyCy = h - 16 * dp - joyR;
        jumpR = 38 * dp; jumpCx = w - 18 * dp - jumpR; jumpCy = h - 22 * dp - jumpR;
        float dw = Math.min(330 * dp, w * 0.8f), dh = 190 * dp;
        dialogRect.set(w / 2f - dw / 2, h / 2f - dh / 2, w / 2f + dw / 2, h / 2f + dh / 2);
        float btw = (dw - 3 * 16 * dp) / 2, bth = 44 * dp;
        cancelRect.set(dialogRect.left + 16 * dp, dialogRect.bottom - 16 * dp - bth, dialogRect.left + 16 * dp + btw, dialogRect.bottom - 16 * dp);
        confirmRect.set(cancelRect.right + 16 * dp, cancelRect.top, cancelRect.right + 16 * dp + btw, cancelRect.bottom);
    }

    // ------------------------------------------------------------------ public API

    public void say(String msg) {
        if (msg == null) return;
        msg = msg.trim();
        if (msg.length() == 0) return;
        if (msg.length() > 120) msg = msg.substring(0, 120);
        Bubble b = new Bubble();
        b.text = msg;
        float t = Math.min(msg.length() / 75f, 1f);
        b.expires = SystemClock.uptimeMillis() + (long) ((8 + 7 * t) * 1000);
        synchronized (bubbles) {
            bubbles.add(b);
            while (bubbles.size() > 3) bubbles.remove(0);
        }
        invalidate();
    }

    /** Script output; any thread. */
    public void output(String line, int kind) {
        synchronized (outputLines) {
            outputLines.add(new String[] { line, String.valueOf(kind) });
            while (outputLines.size() > 60) outputLines.remove(0);
        }
        if (kind == 2) { lastError = line; lastErrorFlash = SystemClock.uptimeMillis(); }
        postInvalidate();
    }

    public void toggleOutput() { showOutput = !showOutput; invalidate(); }

    public void setMessages(String message, String hint) {
        this.message = message;
        this.hint = hint;
        postInvalidate();
    }

    public void openLeaveDialog() {
        if (dialogOpen) return;
        dialogOpen = true;
        dialogAnimStart = SystemClock.uptimeMillis();
        releaseAll();
        invalidate();
    }

    public boolean isDialogOpen() { return dialogOpen; }

    public void closeLeaveDialog() { dialogOpen = false; invalidate(); }

    /** Called from the GL thread every frame. */
    private String[] lastBoard;

    public void frame(float hx, float hy, boolean on, float hp) {
        headX = hx; headY = hy; headOnScreen = on;
        if (hp < health - 5f) hurtStart = SystemClock.uptimeMillis();
        health = hp;
        boolean busy;
        synchronized (bubbles) { busy = !bubbles.isEmpty(); }
        String[] board = engine != null ? engine.leaderboard : null;
        boolean boardChanged = board != lastBoard;
        lastBoard = board;
        if (busy || boardChanged || Math.abs(shownHealth - hp) > 0.5f || SystemClock.uptimeMillis() - hurtStart < 1500) postInvalidate();
    }

    // ------------------------------------------------------------------ touch

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        int action = e.getActionMasked();
        int idx = e.getActionIndex();
        switch (action) {
            case MotionEvent.ACTION_DOWN:
            case MotionEvent.ACTION_POINTER_DOWN: {
                int id = e.getPointerId(idx);
                float x = e.getX(idx), y = e.getY(idx);
                if (dialogOpen) {
                    if (cancelRect.contains(x, y)) { pressedButton = 3; buttonId = id; }
                    else if (confirmRect.contains(x, y)) { pressedButton = 4; buttonId = id; }
                    break;
                }
                if (leaveRect.contains(x, y)) { pressedButton = 1; buttonId = id; break; }
                if (chatRect.contains(x, y)) { pressedButton = 2; buttonId = id; break; }
                if (dist(x, y, jumpCx, jumpCy) < jumpR * 1.3f) { jumpId = id; input.jump = true; break; }
                if (joyId == -1 && (dist(x, y, joyCx, joyCy) < joyR * 1.5f || x < getWidth() * 0.3f && y > getHeight() * 0.4f)) {
                    joyId = id; joyX = x; joyY = y; updateJoy();
                } else if (camA == -1) {
                    camA = id; lastAx = x; lastAy = y;
                    downX = x; downY = y; downTime = SystemClock.uptimeMillis(); camMoved = false;
                } else if (camB == -1) { camB = id; lastBx = x; lastBy = y; camMoved = true; }
                break;
            }
            case MotionEvent.ACTION_MOVE: {
                if (dialogOpen) break;
                for (int i = 0; i < e.getPointerCount(); i++) {
                    if (e.getPointerId(i) == joyId) { joyX = e.getX(i); joyY = e.getY(i); updateJoy(); }
                }
                int ia = camA == -1 ? -1 : e.findPointerIndex(camA);
                int ib = camB == -1 ? -1 : e.findPointerIndex(camB);
                if (ia >= 0 && ib >= 0) {
                    float ax = e.getX(ia), ay = e.getY(ia), bx = e.getX(ib), by = e.getY(ib);
                    float d0 = dist(lastAx, lastAy, lastBx, lastBy), d1 = dist(ax, ay, bx, by);
                    if (d0 > 10 && d1 > 10) input.addZoom(d1 / d0);
                    lastAx = ax; lastAy = ay; lastBx = bx; lastBy = by;
                } else if (ia >= 0) {
                    float ax = e.getX(ia), ay = e.getY(ia);
                    if (dist(ax, ay, downX, downY) > 10 * dp) camMoved = true;
                    float k = 0.006f / dp;
                    input.addLook(-(ax - lastAx) * k, (ay - lastAy) * k);
                    lastAx = ax; lastAy = ay;
                }
                break;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_POINTER_UP: {
                int id = e.getPointerId(idx);
                float x = e.getX(idx), y = e.getY(idx);
                if (id == buttonId) {
                    int b = pressedButton;
                    pressedButton = 0; buttonId = -1;
                    if (sfx != null && b >= 1 && b <= 4) sfx.play(com.brickplay.game.Sfx.CLICK);
                    if (b == 1 && leaveRect.contains(x, y)) openLeaveDialog();
                    else if (b == 2 && chatRect.contains(x, y) && listener != null) listener.onChatPressed();
                    else if (b == 3 && cancelRect.contains(x, y)) closeLeaveDialog();
                    else if (b == 4 && confirmRect.contains(x, y) && listener != null) listener.onLeaveConfirmed();
                }
                if (id == camA && camB == -1 && !camMoved && SystemClock.uptimeMillis() - downTime < 350) input.tap(x, y);
                release(id);
                break;
            }
            case MotionEvent.ACTION_CANCEL:
                releaseAll();
                break;
        }
        invalidate();
        return true;
    }

    private void releaseAll() {
        joyId = jumpId = camA = camB = buttonId = -1;
        pressedButton = 0;
        input.joyX = 0; input.joyY = 0; input.jump = false;
    }

    private void release(int id) {
        if (id == joyId) { joyId = -1; input.joyX = 0; input.joyY = 0; }
        if (id == jumpId) { jumpId = -1; input.jump = false; }
        if (id == camA) { camA = camB; lastAx = lastBx; lastAy = lastBy; camB = -1; }
        else if (id == camB) camB = -1;
    }

    private void updateJoy() {
        float dx = joyX - joyCx, dy = joyY - joyCy;
        float d = (float) Math.sqrt(dx * dx + dy * dy);
        float max = joyR * 0.62f;
        if (d > max) { dx = dx / d * max; dy = dy / d * max; }
        input.joyX = dx / max;
        input.joyY = dy / max;
    }

    private static float dist(float ax, float ay, float bx, float by) {
        float dx = ax - bx, dy = ay - by;
        return (float) Math.sqrt(dx * dx + dy * dy);
    }

    // ------------------------------------------------------------------ drawing

    @Override
    protected void onDraw(Canvas c) {
        long now = SystemClock.uptimeMillis();
        drawHurt(c, now);
        drawMessage(c);
        drawBubbles(c, now);
        drawGreyButton(c, leaveRect, "Leave", pressedButton == 1 || dialogOpen);
        drawGreyButton(c, chatRect, "Chat", pressedButton == 2);
        drawLeaderboard(c);
        drawHealth(c);
        drawThumbstick(c);
        drawJump(c);
        text.setTextAlign(Paint.Align.LEFT);
        text.setTextSize(12 * dp);
        text.setColor(0xFFFFFFFF);
        text.setShadowLayer(2 * dp, 0, 1 * dp, 0xFF000000);
        if (status.length() > 0) c.drawText(status, chatRect.right + 10 * dp, chatRect.centerY() + 4 * dp, text);
        if (note.length() > 0) c.drawText(note, leaveRect.left, leaveRect.bottom + 18 * dp, text);
        if (lastError != null && now - lastErrorFlash < 5000 && !showOutput) {
            text.setTextSize(11 * dp);
            String s = lastError.length() > 90 ? lastError.substring(0, 90) + "…" : lastError;
            String hint = "Script error · type /output in chat to see all";
            float bw = Math.max(text.measureText(s), text.measureText(hint)) + 16 * dp;
            RectF box = new RectF(leaveRect.left, leaveRect.bottom + 10 * dp, leaveRect.left + bw, leaveRect.bottom + 54 * dp);
            text.clearShadowLayer();
            p.setStyle(Paint.Style.FILL);
            p.setColor(0xB0000000);
            c.drawRoundRect(box, 4 * dp, 4 * dp, p);
            p.setColor(0xFFD83A2E);
            c.drawRect(box.left, box.top + 4 * dp, box.left + 3 * dp, box.bottom - 4 * dp, p);
            text.setColor(0xFFFF7A6E);
            c.drawText(s, box.left + 9 * dp, box.top + 18 * dp, text);
            text.setColor(0xFFE6E6E6);
            c.drawText(hint, box.left + 9 * dp, box.top + 35 * dp, text);
            postInvalidateDelayed(500);
        }
        text.clearShadowLayer();
        if (showOutput) drawOutput(c);
        if (dialogOpen) drawLeaveDialog(c, now);
    }

    /** Flat grey rounded button with white text, like the era's phone HUD. */
    private void drawGreyButton(Canvas c, RectF r, String label, boolean pressed) {
        float rad = 3 * dp;
        p.setStyle(Paint.Style.FILL);
        // grey, going slightly darker towards the bottom (no gloss)
        int top = pressed ? 0xE0727272 : 0xE09C9C9C, bottom = pressed ? 0xE0565656 : 0xE0787878;
        p.setShader(new LinearGradient(0, r.top, 0, r.bottom, top, bottom, Shader.TileMode.CLAMP));
        c.drawRoundRect(r, rad, rad, p);
        p.setShader(null);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(1 * dp);
        p.setColor(0xD0404040);
        c.drawRoundRect(r, rad, rad, p);
        p.setStyle(Paint.Style.FILL);
        text.setTextAlign(Paint.Align.CENTER);
        text.setTextSize(15 * dp);
        text.setColor(0xFF2A2A2A);
        c.drawText(label, r.centerX(), r.centerY() + 5 * dp + 1.2f * dp, text);
        text.setColor(0xFFFFFFFF);
        c.drawText(label, r.centerX(), r.centerY() + 5 * dp, text);
    }

    /**
     * The 2013 health bar: a black frame; inside it a bar image (green, or red at 25% and below) whose width is the
     * health fraction, eased over 0.3 s; "Health" right-aligned in white with a black outline over it.
     */
    private void drawHealth(Canvas c) {
        shownHealth += (health - shownHealth) * 0.2f;
        if (Math.abs(shownHealth - health) < 0.3f) shownHealth = health;
        else postInvalidateDelayed(16);
        RectF r = healthRect;
        p.setStyle(Paint.Style.FILL);
        p.setColor(0xFF000000);
        c.drawRect(r.left - 1 * dp, r.top - 1 * dp, r.right + 1 * dp, r.bottom + 1 * dp, p);
        float frac = Math.max(0, Math.min(1, shownHealth / 100f));
        if (frac > 0) {
            boolean low = health <= 25f;
            float right = r.left + r.width() * frac;
            int top = low ? 0xFFC8392C : 0xFF3FA834, mid = low ? 0xFFA81E14 : 0xFF1E7F16, bot = low ? 0xFF6E0E06 : 0xFF0F520A;
            p.setShader(new LinearGradient(0, r.top, 0, r.bottom, new int[] { top, mid, bot }, new float[] { 0, 0.45f, 1 }, Shader.TileMode.CLAMP));
            c.drawRect(r.left, r.top, right, r.bottom, p);
            p.setShader(null);
            // glossy upper half
            p.setColor(0x18FFFFFF);
            c.drawRect(r.left, r.top, right, r.top + r.height() * 0.4f, p);
        }
        text.setTextAlign(Paint.Align.RIGHT);
        text.setTextSize(14 * dp);
        float tx = r.right - 3 * dp, ty = r.centerY() + 5 * dp;
        text.setStyle(Paint.Style.STROKE);
        text.setStrokeWidth(2.2f * dp);
        text.setColor(0xFF000000);
        c.drawText("Health", tx, ty, text);
        text.setStyle(Paint.Style.FILL);
        text.setColor(0xFFFFFFFF);
        c.drawText("Health", tx, ty, text);
    }

    /** Thumbstick: a big white glassy disc in a grey ring, with a smaller grey knob that follows the finger. */
    private void drawThumbstick(Canvas c) {
        drawRingDisc(c, joyCx, joyCy, joyR, 0xFFFFFFFF, 0xFFDCDCDC, 0.62f);
        float kx = joyCx + input.joyX * joyR * 0.62f, ky = joyCy + input.joyY * joyR * 0.62f, kr = joyR * 0.48f;
        // knob: grey dome with a darker rim
        p.setStyle(Paint.Style.FILL);
        p.setColor(0x50000000);
        c.drawCircle(kx, ky + 2 * dp, kr, p);
        p.setColor(0xD0909090);
        c.drawCircle(kx, ky, kr, p);
        p.setShader(new RadialGradient(kx, ky - kr * 0.25f, kr * 0.9f, 0xF0D2D2D2, 0xF08C8C8C, Shader.TileMode.CLAMP));
        c.drawCircle(kx, ky, kr * 0.86f, p);
        p.setShader(null);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(1 * dp);
        p.setColor(0x90FFFFFF);
        c.drawCircle(kx, ky, kr * 0.86f, p);
        p.setStyle(Paint.Style.FILL);
    }

    /** Disc with a soft white centre fading to grey, a thick grey ring and a thin light inner edge. */
    private void drawRingDisc(Canvas c, float cx, float cy, float r, int centre, int edge, float alpha) {
        int a = (int) (alpha * 255) << 24;
        p.setStyle(Paint.Style.FILL);
        p.setShader(new RadialGradient(cx, cy - r * 0.1f, r, new int[] { a | (centre & 0xFFFFFF), a | (centre & 0xFFFFFF), a | (edge & 0xFFFFFF) },
                new float[] { 0, 0.45f, 1 }, Shader.TileMode.CLAMP));
        c.drawCircle(cx, cy, r * 0.9f, p);
        p.setShader(null);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(r * 0.1f);
        p.setShader(new LinearGradient(0, cy - r, 0, cy + r, a | 0xA8A8A8, a | 0x7A7A7A, Shader.TileMode.CLAMP));
        c.drawCircle(cx, cy, r * 0.95f, p);
        p.setShader(null);
        p.setStrokeWidth(1.2f * dp);
        p.setColor(a | 0x5C5C5C);
        c.drawCircle(cx, cy, r, p);
        p.setColor(((int) (alpha * 200) << 24) | 0xF0F0F0);
        c.drawCircle(cx, cy, r * 0.895f, p);
        p.setStyle(Paint.Style.FILL);
    }

    /** Jump button: white disc in a grey ring with a little grey figure, arms up, over a bar. */
    private void drawJump(Canvas c) {
        boolean down = jumpId != -1;
        drawRingDisc(c, jumpCx, jumpCy, jumpR, down ? 0xFFD8D8D8 : 0xFFFFFFFF, down ? 0xFFB0B0B0 : 0xFFDADADA, 0.75f);
        float s = jumpR / 38f * 0.95f, x = jumpCx, y = jumpCy - 1.5f * s; // jumpR is already in pixels
        int fill = down ? 0xE0606060 : 0xE0858585, edge = 0xE04A4A4A;
        // body parts: head, torso, two raised arms, two legs (rounded blocks)
        float[][] blocks = {
                { -3.5f, -21, 3.5f, -14 },     // head
                { -7, -13, 7, 2 },             // torso
                { -15, -20, -8.5f, -5 },       // left arm, raised
                { 8.5f, -20, 15, -5 },         // right arm, raised
                { -7, 3, -0.6f, 17 },          // left leg
                { 0.6f, 3, 7, 17 },            // right leg
        };
        for (float[] b : blocks) {
            RectF r = new RectF(x + b[0] * s, y + b[1] * s, x + b[2] * s, y + b[3] * s);
            p.setStyle(Paint.Style.FILL);
            p.setShader(new LinearGradient(0, r.top, 0, r.bottom, fill | 0x00202020, fill, Shader.TileMode.CLAMP));
            c.drawRoundRect(r, 1.5f * s, 1.5f * s, p);
            p.setShader(null);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(0.8f * dp);
            p.setColor(edge);
            c.drawRoundRect(r, 1.5f * s, 1.5f * s, p);
        }
        p.setStyle(Paint.Style.FILL);
        p.setColor(fill);
        RectF bar = new RectF(x - 15 * s, y + 21 * s, x + 15 * s, y + 24 * s);
        c.drawRoundRect(bar, 1.5f * s, 1.5f * s, p);
        p.setStyle(Paint.Style.STROKE);
        p.setColor(edge);
        c.drawRoundRect(bar, 1.5f * s, 1.5f * s, p);
        p.setStyle(Paint.Style.FILL);
    }

    /** Classic leaderboard: dark see-through panel top-right with the player's name and stats. */
    private void drawLeaderboard(Canvas c) {
        String[] rows = engine != null ? engine.leaderboard : null;
        if (rows == null || rows.length == 0) return;
        text.setTextAlign(Paint.Align.LEFT);
        text.setTextSize(13 * dp);
        int stats = rows.length - 1;
        float colW = 70 * dp, nameW = Math.max(100 * dp, text.measureText(rows[0]) + 16 * dp);
        float w = nameW + stats * colW, h = 46 * dp;
        float right = getWidth() - 6 * dp, top = 6 * dp, left = right - w;
        p.setStyle(Paint.Style.FILL);
        p.setColor(0x99000000);
        c.drawRoundRect(new RectF(left, top, right, top + h), 3 * dp, 3 * dp, p);
        text.setColor(0xFFFFFFFF);
        c.drawText("Player", left + 8 * dp, top + 17 * dp, text);
        c.drawText(rows[0], left + 8 * dp, top + 37 * dp, text);
        for (int i = 1; i < rows.length; i++) {
            String[] kv = rows[i].split("=", 2);
            float x = left + nameW + (i - 1) * colW;
            text.setColor(0xFFFFFFFF);
            c.drawText(ellipsize(kv[0], colW - 8 * dp), x, top + 17 * dp, text);
            text.setColor(0xFFF0F0F0);
            c.drawText(ellipsize(kv.length > 1 ? kv[1] : "", colW - 8 * dp), x, top + 37 * dp, text);
        }
        p.setColor(0x60FFFFFF);
        c.drawRect(left + 6 * dp, top + 22 * dp, right - 6 * dp, top + 22 * dp + Math.max(1, dp), p);
    }

    private String ellipsize(String s, float w) {
        if (text.measureText(s) <= w) return s;
        while (s.length() > 1 && text.measureText(s + "…") > w) s = s.substring(0, s.length() - 1);
        return s + "…";
    }

    /** Script Message (full-screen veil with centred text) and Hint (black bar along the top). */
    private void drawMessage(Canvas c) {
        String m = message, h = hint;
        if (m != null) {
            p.setStyle(Paint.Style.FILL);
            p.setColor(0x80404040);
            c.drawRect(0, 0, getWidth(), getHeight(), p);
            text.setTextAlign(Paint.Align.LEFT);
            text.setTextSize(20 * dp);
            text.setColor(0xFFFFFFFF);
            List<String> lines = wrap(m, getWidth() * 0.8f);
            float y = getHeight() / 2f - (lines.size() - 1) * 13 * dp;
            for (String l : lines) {
                c.drawText(l, getWidth() / 2f - text.measureText(l) / 2, y, text);
                y += 26 * dp;
            }
        }
        if (h != null) {
            p.setStyle(Paint.Style.FILL);
            p.setColor(0xFF000000);
            c.drawRect(0, 0, getWidth(), 22 * dp, p);
            text.setTextAlign(Paint.Align.CENTER);
            text.setTextSize(13 * dp);
            text.setColor(0xFFFFFFFF);
            c.drawText(ellipsize(h, getWidth() - 20 * dp), getWidth() / 2f, 16 * dp, text);
        }
    }

    private void drawOutput(Canvas c) {
        List<String[]> lines;
        synchronized (outputLines) { lines = new ArrayList<String[]>(outputLines); }
        float w = Math.min(getWidth() * 0.62f, 460 * dp), lh = 14 * dp;
        int max = (int) ((getHeight() * 0.5f) / lh);
        int from = Math.max(0, lines.size() - max);
        float h = (lines.size() - from) * lh + 26 * dp;
        float left = 6 * dp, top = leaveRect.bottom + 8 * dp;
        p.setStyle(Paint.Style.FILL);
        p.setColor(0xC0000000);
        c.drawRect(left, top, left + w, top + h, p);
        text.setTextAlign(Paint.Align.LEFT);
        text.setTextSize(11 * dp);
        text.setColor(0xFFFFFFFF);
        c.drawText("Output  (type /output to hide)", left + 6 * dp, top + 14 * dp, text);
        text.setTypeface(Typeface.MONOSPACE);
        float y = top + 28 * dp;
        for (int i = from; i < lines.size(); i++) {
            String[] l = lines.get(i);
            int kind = Integer.parseInt(l[1]);
            text.setColor(kind == 2 ? 0xFFFF6A6A : kind == 1 ? 0xFFFFB347 : 0xFFE8E8E8);
            c.drawText(ellipsize(l[0], w - 12 * dp), left + 6 * dp, y, text);
            y += lh;
        }
        text.setTypeface(bold);
    }

    private void drawHurt(Canvas c, long now) {
        float t = (now - hurtStart) / 1500f;
        if (t < 0 || t >= 1) return;
        int a = (int) (170 * (1 - t));
        float w = getWidth(), h = getHeight();
        float r = (float) Math.sqrt(w * w + h * h) / 2 * (1 + t);
        p.setShader(new RadialGradient(w / 2, h / 2, r, new int[] { 0x00FF0000, (a << 24) | 0xC00000 }, new float[] { 0.45f, 1f }, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, w, h, p);
        p.setShader(null);
    }

    private void drawBubbles(Canvas c, long now) {
        List<Bubble> live = new ArrayList<Bubble>();
        synchronized (bubbles) {
            for (int i = bubbles.size() - 1; i >= 0; i--) if (bubbles.get(i).expires < now) bubbles.remove(i);
            live.addAll(bubbles);
        }
        if (live.isEmpty() || !headOnScreen) return;
        text.setTextAlign(Paint.Align.LEFT);
        text.setTypeface(Typeface.SANS_SERIF);
        text.setTextSize(15 * dp);
        float maxW = 200 * dp, padX = 10 * dp, padY = 7 * dp, line = 18 * dp, tail = 10 * dp;
        float bottom = headY - 4 * dp;
        for (int i = live.size() - 1; i >= 0; i--) {
            boolean newest = i == live.size() - 1;
            List<String> lines = wrap(live.get(i).text, maxW);
            float tw = 0;
            for (String l : lines) tw = Math.max(tw, text.measureText(l));
            float bw = tw + 2 * padX, bh = lines.size() * line + 2 * padY;
            float top = bottom - bh - (newest ? tail : 0);
            RectF r = new RectF(headX - bw / 2, top, headX + bw / 2, top + bh);
            p.setStyle(Paint.Style.FILL);
            p.setColor(0xFFFFFFFF);
            c.drawRoundRect(r, 10 * dp, 10 * dp, p);
            Path tp = null;
            if (newest) {
                tp = new Path();
                tp.moveTo(headX - 7 * dp, r.bottom - 1);
                tp.lineTo(headX + 7 * dp, r.bottom - 1);
                tp.lineTo(headX, r.bottom + tail);
                tp.close();
                c.drawPath(tp, p);
            }
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(1.2f * dp);
            p.setColor(0xFFA0A0A0);
            c.drawRoundRect(r, 10 * dp, 10 * dp, p);
            if (tp != null) {
                c.drawLine(headX - 7 * dp, r.bottom, headX, r.bottom + tail, p);
                c.drawLine(headX + 7 * dp, r.bottom, headX, r.bottom + tail, p);
                p.setStyle(Paint.Style.FILL);
                p.setColor(0xFFFFFFFF);
                c.drawRect(headX - 6 * dp, r.bottom - 2 * dp, headX + 6 * dp, r.bottom + 0.5f * dp, p);
            }
            p.setStyle(Paint.Style.FILL);
            text.setColor(newest ? 0xFF000000 : 0xFFA0A0A0);
            float y = r.top + padY + line * 0.78f;
            for (String l : lines) { c.drawText(l, r.left + padX + (tw - text.measureText(l)) / 2, y, text); y += line; }
            bottom = top - 2 * dp;
        }
        text.setTypeface(bold);
    }

    private List<String> wrap(String s, float maxW) {
        List<String> out = new ArrayList<String>();
        for (String para : s.split("\n")) {
            StringBuilder cur = new StringBuilder();
            for (String w : para.split(" ")) {
                String trial = cur.length() == 0 ? w : cur + " " + w;
                if (text.measureText(trial) <= maxW || cur.length() == 0) { cur.setLength(0); cur.append(trial); }
                else { out.add(cur.toString()); cur.setLength(0); cur.append(w); }
            }
            out.add(cur.toString());
        }
        return out;
    }

    private void drawLeaveDialog(Canvas c, long now) {
        float t = Math.min(1f, (now - dialogAnimStart) / 250f);
        float ease = 1 - (1 - t) * (1 - t);
        float offset = (1 - ease) * (getHeight() - dialogRect.top);
        if (t < 1) postInvalidateDelayed(16);
        p.setStyle(Paint.Style.FILL);
        p.setColor((int) (0x60 * ease) << 24);
        c.drawRect(0, 0, getWidth(), getHeight(), p);
        c.save();
        c.translate(0, offset);
        p.setColor(0xFF737373);
        c.drawRoundRect(dialogRect, 2 * dp, 2 * dp, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(1 * dp);
        p.setColor(0xFFFFFFFF);
        c.drawRoundRect(dialogRect, 2 * dp, 2 * dp, p);
        p.setStyle(Paint.Style.FILL);
        text.setTextAlign(Paint.Align.LEFT);
        text.setTextSize(24 * dp);
        text.setColor(0xFFFFFFFF);
        List<String> lines = wrap("Are you sure you want to leave this place?", dialogRect.width() - 32 * dp);
        float y = dialogRect.top + 22 * dp + 24 * dp;
        for (String l : lines) {
            c.drawText(l, dialogRect.centerX() - text.measureText(l) / 2, y, text);
            y += 28 * dp;
        }
        drawDialogButton(c, cancelRect, "Cancel", pressedButton == 3, false);
        drawDialogButton(c, confirmRect, "Leave", pressedButton == 4, true);
        c.restore();
    }

    private void drawDialogButton(Canvas c, RectF r, String label, boolean pressed, boolean primary) {
        float rad = 4 * dp;
        // both buttons the same grey (no white one)
        int topCol = 0xFF9A9A9A, botCol = 0xFF6A6A6A;
        if (pressed) { topCol = 0xFF7C7C7C; botCol = 0xFF545454; }
        p.setShader(new LinearGradient(0, r.top, 0, r.bottom, topCol, botCol, Shader.TileMode.CLAMP));
        c.drawRoundRect(r, rad, rad, p);
        p.setShader(null);
        p.setStyle(Paint.Style.STROKE);
        p.setColor(0xFFFFFFFF);
        p.setStrokeWidth(1 * dp);
        c.drawRoundRect(r, rad, rad, p);
        p.setStyle(Paint.Style.FILL);
        text.setTextAlign(Paint.Align.CENTER);
        text.setTextSize(19 * dp);
        text.setColor(0xFFFFFFFF);
        c.drawText(label, r.centerX(), r.centerY() + 7 * dp, text);
    }
}
