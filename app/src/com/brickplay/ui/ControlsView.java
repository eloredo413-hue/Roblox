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

import java.util.ArrayList;
import java.util.List;

/**
 * In-game HUD in a classic early-2010s phone layout, drawn from scratch:
 * Leave / Chat buttons top-left, health bar bottom-centre, thumbstick bottom-left, jump button bottom-right,
 * a slide-up "leave?" box, and speech bubbles over the player's head.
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

    // touch state
    private int joyId = -1, jumpId = -1, camA = -1, camB = -1, buttonId = -1;
    private float joyX, joyY;
    private float lastAx, lastAy, lastBx, lastBy;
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

    // leave dialog
    private boolean dialogOpen;
    private long dialogAnimStart;

    // chat bubbles
    private static final class Bubble { String text; long expires; }
    private final List<Bubble> bubbles = new ArrayList<Bubble>();

    public ControlsView(Context ctx, Input input, HudListener listener) {
        super(ctx);
        this.input = input;
        this.listener = listener;
        dp = ctx.getResources().getDisplayMetrics().density;
        text.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        float bw = 62 * dp, bh = 26 * dp, top = 4 * dp, left = 6 * dp;
        leaveRect.set(left, top, left + bw, top + bh);
        chatRect.set(left + bw + 8 * dp, top, left + 2 * bw + 8 * dp, top + bh);
        float hw = Math.min(200 * dp, w * 0.4f), hh = 14 * dp;
        healthRect.set(w / 2f - hw / 2, h - hh - 6 * dp, w / 2f + hw / 2, h - 6 * dp);
        joyR = 46 * dp; joyCx = 18 * dp + joyR; joyCy = h - 18 * dp - joyR;
        jumpR = 34 * dp; jumpCx = w - 22 * dp - jumpR; jumpCy = h - 26 * dp - jumpR;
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
    public void frame(float hx, float hy, boolean on, float hp) {
        headX = hx; headY = hy; headOnScreen = on;
        if (hp < health - 0.5f) hurtStart = SystemClock.uptimeMillis();
        health = hp;
        boolean busy;
        synchronized (bubbles) { busy = !bubbles.isEmpty(); }
        if (busy || Math.abs(shownHealth - hp) > 0.5f || SystemClock.uptimeMillis() - hurtStart < 1500) postInvalidate();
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
                if (joyId == -1 && (dist(x, y, joyCx, joyCy) < joyR * 1.6f || x < getWidth() * 0.3f && y > getHeight() * 0.4f)) {
                    joyId = id; joyX = x; joyY = y; updateJoy();
                } else if (camA == -1) { camA = id; lastAx = x; lastAy = y; }
                else if (camB == -1) { camB = id; lastBx = x; lastBy = y; }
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
                    if (b == 1 && leaveRect.contains(x, y)) openLeaveDialog();
                    else if (b == 2 && chatRect.contains(x, y) && listener != null) listener.onChatPressed();
                    else if (b == 3 && cancelRect.contains(x, y)) closeLeaveDialog();
                    else if (b == 4 && confirmRect.contains(x, y) && listener != null) listener.onLeaveConfirmed();
                }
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
        if (d > joyR) { dx = dx / d * joyR; dy = dy / d * joyR; }
        input.joyX = dx / joyR;
        input.joyY = dy / joyR;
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
        drawBubbles(c, now);
        drawGreyButton(c, leaveRect, "Leave", pressedButton == 1 || dialogOpen);
        drawGreyButton(c, chatRect, "Chat", pressedButton == 2);
        drawHealth(c);
        drawThumbstick(c);
        drawJump(c);
        text.setTextAlign(Paint.Align.LEFT);
        text.setTextSize(12 * dp);
        text.setColor(0xFFFFFFFF);
        text.setShadowLayer(2 * dp, 0, 1 * dp, 0xFF000000);
        if (status.length() > 0) c.drawText(status, chatRect.right + 10 * dp, chatRect.centerY() + 4 * dp, text);
        if (note.length() > 0) c.drawText(note, leaveRect.left, leaveRect.bottom + 18 * dp, text);
        text.clearShadowLayer();
        if (dialogOpen) drawLeaveDialog(c, now);
    }

    /** Light-grey rounded button with a top-to-bottom gradient, like the era's flat-glossy style. */
    private void drawGreyButton(Canvas c, RectF r, String label, boolean pressed) {
        float rad = 4 * dp;
        p.setStyle(Paint.Style.FILL);
        p.setShader(new LinearGradient(0, r.top, 0, r.bottom,
                pressed ? 0xE0707070 : 0xE0A8A8A8, pressed ? 0xE0505050 : 0xE0767676, Shader.TileMode.CLAMP));
        c.drawRoundRect(r, rad, rad, p);
        p.setShader(null);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(1 * dp);
        p.setColor(0xB0E8E8E8);
        c.drawRoundRect(r, rad, rad, p);
        p.setStyle(Paint.Style.FILL);
        text.setTextAlign(Paint.Align.CENTER);
        text.setTextSize(14 * dp);
        text.setColor(0xFF303030);
        c.drawText(label, r.centerX(), r.centerY() + 5 * dp + 1, text);
        text.setColor(0xFFFFFFFF);
        c.drawText(label, r.centerX(), r.centerY() + 5 * dp, text);
    }

    private void drawHealth(Canvas c) {
        shownHealth += (health - shownHealth) * 0.25f;
        if (Math.abs(shownHealth - health) < 0.5f) shownHealth = health;
        RectF r = healthRect;
        p.setStyle(Paint.Style.FILL);
        p.setColor(0xFF000000);
        c.drawRect(r.left - 1 * dp, r.top - 1 * dp, r.right + 1 * dp, r.bottom + 1 * dp, p);
        float frac = Math.max(0, Math.min(1, shownHealth / 100f));
        if (frac > 0) {
            boolean low = frac <= 0.25f;
            p.setShader(new LinearGradient(0, r.top, 0, r.bottom,
                    low ? 0xFFFF6A5A : 0xFF6BE35B, low ? 0xFFB8160C : 0xFF1F9A13, Shader.TileMode.CLAMP));
            c.drawRect(r.left, r.top, r.left + r.width() * frac, r.bottom, p);
            p.setShader(null);
        }
        text.setTextAlign(Paint.Align.RIGHT);
        text.setTextSize(10 * dp);
        text.setColor(0xFF000000);
        c.drawText("HEALTH", r.right - 5 * dp + 1, r.centerY() + 4 * dp + 1, text);
        text.setColor(0xFFFFFFFF);
        c.drawText("HEALTH", r.right - 5 * dp, r.centerY() + 4 * dp, text);
    }

    private void drawThumbstick(Canvas c) {
        p.setStyle(Paint.Style.FILL);
        p.setShader(new RadialGradient(joyCx, joyCy, joyR, 0x30FFFFFF, 0x50FFFFFF, Shader.TileMode.CLAMP));
        c.drawCircle(joyCx, joyCy, joyR, p);
        p.setShader(null);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(2 * dp);
        p.setColor(0x90FFFFFF);
        c.drawCircle(joyCx, joyCy, joyR, p);
        float kx = joyCx + input.joyX * joyR, ky = joyCy + input.joyY * joyR, kr = joyR * 0.45f;
        p.setStyle(Paint.Style.FILL);
        p.setShader(new RadialGradient(kx - kr * 0.3f, ky - kr * 0.3f, kr * 1.3f, 0xE0F0F0F0, 0xC0909090, Shader.TileMode.CLAMP));
        c.drawCircle(kx, ky, kr, p);
        p.setShader(null);
        p.setStyle(Paint.Style.STROKE);
        p.setColor(0x80303030);
        p.setStrokeWidth(1 * dp);
        c.drawCircle(kx, ky, kr, p);
        p.setStyle(Paint.Style.FILL);
    }

    private void drawJump(Canvas c) {
        boolean down = jumpId != -1;
        p.setStyle(Paint.Style.FILL);
        p.setShader(new RadialGradient(jumpCx - jumpR * 0.3f, jumpCy - jumpR * 0.4f, jumpR * 1.4f,
                down ? 0xD0B0B0B0 : 0xD0E4E4E4, down ? 0xC0505050 : 0xC0808080, Shader.TileMode.CLAMP));
        c.drawCircle(jumpCx, jumpCy, jumpR, p);
        p.setShader(null);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(2 * dp);
        p.setColor(0xC0FFFFFF);
        c.drawCircle(jumpCx, jumpCy, jumpR, p);
        // icon: an upward arrow over a short bar
        p.setStyle(Paint.Style.FILL);
        p.setColor(down ? 0xFFD8D8D8 : 0xFFFFFFFF);
        float s = jumpR * 0.5f;
        Path arrow = new Path();
        arrow.moveTo(jumpCx, jumpCy - s);
        arrow.lineTo(jumpCx + s * 0.75f, jumpCy - s * 0.1f);
        arrow.lineTo(jumpCx + s * 0.3f, jumpCy - s * 0.1f);
        arrow.lineTo(jumpCx + s * 0.3f, jumpCy + s * 0.45f);
        arrow.lineTo(jumpCx - s * 0.3f, jumpCy + s * 0.45f);
        arrow.lineTo(jumpCx - s * 0.3f, jumpCy - s * 0.1f);
        arrow.lineTo(jumpCx - s * 0.75f, jumpCy - s * 0.1f);
        arrow.close();
        c.drawPath(arrow, p);
        c.drawRect(jumpCx - s * 0.6f, jumpCy + s * 0.65f, jumpCx + s * 0.6f, jumpCy + s * 0.85f, p);
        p.setColor(0x60303030);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(1 * dp);
        c.drawPath(arrow, p);
        p.setStyle(Paint.Style.FILL);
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
        text.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
    }

    private List<String> wrap(String s, float maxW) {
        List<String> out = new ArrayList<String>();
        StringBuilder cur = new StringBuilder();
        for (String w : s.split(" ")) {
            String trial = cur.length() == 0 ? w : cur + " " + w;
            if (text.measureText(trial) <= maxW || cur.length() == 0) { cur.setLength(0); cur.append(trial); }
            else { out.add(cur.toString()); cur.setLength(0); cur.append(w); }
        }
        if (cur.length() > 0) out.add(cur.toString());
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
        int topCol = primary ? 0xFFF2F2F2 : 0xFF9A9A9A, botCol = primary ? 0xFFC8C8C8 : 0xFF6A6A6A;
        if (pressed) { topCol = 0xFF8A8A8A; botCol = 0xFF5A5A5A; }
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
        text.setColor(primary && !pressed ? 0xFF333333 : 0xFFFFFFFF);
        c.drawText(label, r.centerX(), r.centerY() + 7 * dp, text);
    }
}
