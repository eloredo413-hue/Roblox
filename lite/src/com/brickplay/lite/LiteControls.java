package com.brickplay.lite;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;

import com.brickplay.game.Input;

/**
 * On-screen controls for one finger (Android 1.5 has no multitouch): thumbstick bottom-left, jump button
 * bottom-right, drag anywhere else to turn the camera, tap a part to click it. The health bar sits at the bottom.
 */
final class LiteControls extends View {
    private final Input input;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG), text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float dp;
    private int mode; // 0 none, 1 stick, 2 jump, 3 camera
    private float lastX, lastY, downX, downY;
    private long downTime;
    private float stickX, stickY;
    volatile float health = 100f;
    volatile String fps = "", message = "", hint = "", say = "";
    private long sayTime;

    LiteControls(Context c, Input input) {
        super(c);
        this.input = input;
        dp = c.getResources().getDisplayMetrics().density;
        text.setColor(0xFFFFFFFF);
        text.setTextSize(13 * dp);
        text.setFakeBoldText(true);
    }

    private float stickR() { return 46 * dp; }
    private float stickCx() { return 16 * dp + stickR(); }
    private float stickCy() { return getHeight() - 16 * dp - stickR(); }
    private float jumpR() { return 32 * dp; }
    private float jumpCx() { return getWidth() - 16 * dp - jumpR(); }
    private float jumpCy() { return getHeight() - 22 * dp - jumpR(); }

    void setSay(String s) { say = s; sayTime = SystemClock.uptimeMillis(); postInvalidate(); }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        float x = e.getX(), y = e.getY();
        switch (e.getAction()) {
            case MotionEvent.ACTION_DOWN:
                downX = lastX = x; downY = lastY = y;
                downTime = SystemClock.uptimeMillis();
                if (dist(x, y, stickCx(), stickCy()) < stickR() * 1.4f) { mode = 1; stick(x, y); }
                else if (dist(x, y, jumpCx(), jumpCy()) < jumpR() * 1.5f) { mode = 2; input.jump = true; }
                else mode = 3;
                break;
            case MotionEvent.ACTION_MOVE:
                if (mode == 1) {
                    stick(x, y);
                    // slide onto the jump button to jump while walking
                    if (dist(x, y, jumpCx(), jumpCy()) < jumpR() * 1.3f) input.jump = true;
                } else if (mode == 3) {
                    input.addLook(-(x - lastX) / (180 * dp), -(y - lastY) / (240 * dp));
                }
                lastX = x; lastY = y;
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (mode == 3 && SystemClock.uptimeMillis() - downTime < 300 && dist(x, y, downX, downY) < 10 * dp) input.tap(x, y);
                mode = 0;
                stickX = stickY = 0;
                input.joyX = input.joyY = 0;
                input.jump = false;
                break;
        }
        invalidate();
        return true;
    }

    private void stick(float x, float y) {
        float dx = x - stickCx(), dy = y - stickCy();
        float l = (float) Math.sqrt(dx * dx + dy * dy), max = stickR() * 0.7f;
        if (l > max) { dx *= max / l; dy *= max / l; }
        stickX = dx; stickY = dy;
        input.joyX = dx / max;
        input.joyY = dy / max;
    }

    private static float dist(float ax, float ay, float bx, float by) {
        float dx = ax - bx, dy = ay - by;
        return (float) Math.sqrt(dx * dx + dy * dy);
    }

    @Override
    protected void onDraw(Canvas c) {
        int w = getWidth(), h = getHeight();
        // thumbstick
        p.setStyle(Paint.Style.FILL);
        p.setColor(0x60FFFFFF);
        c.drawCircle(stickCx(), stickCy(), stickR(), p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(3 * dp);
        p.setColor(0xA0808080);
        c.drawCircle(stickCx(), stickCy(), stickR(), p);
        p.setStyle(Paint.Style.FILL);
        p.setColor(0xD0A0A0A0);
        c.drawCircle(stickCx() + stickX, stickCy() + stickY, stickR() * 0.45f, p);
        // jump button with a little figure, arms up
        boolean down = input.jump;
        p.setColor(down ? 0x90D0D0D0 : 0x70FFFFFF);
        c.drawCircle(jumpCx(), jumpCy(), jumpR(), p);
        p.setStyle(Paint.Style.STROKE);
        p.setColor(0xA0808080);
        c.drawCircle(jumpCx(), jumpCy(), jumpR(), p);
        p.setStyle(Paint.Style.FILL);
        p.setColor(0xE0303030);
        float s = jumpR() / 30f, x = jumpCx(), y = jumpCy();
        c.drawRect(x - 3 * s, y - 17 * s, x + 3 * s, y - 11 * s, p);
        c.drawRect(x - 6 * s, y - 10 * s, x + 6 * s, y + 3 * s, p);
        c.drawRect(x - 13 * s, y - 17 * s, x - 7.5f * s, y - 4 * s, p);
        c.drawRect(x + 7.5f * s, y - 17 * s, x + 13 * s, y - 4 * s, p);
        c.drawRect(x - 6 * s, y + 4 * s, x - 0.5f * s, y + 15 * s, p);
        c.drawRect(x + 0.5f * s, y + 4 * s, x + 6 * s, y + 15 * s, p);
        // health bar: black frame, dark green fill (red when low)
        float hw = 150 * dp, hh = 14 * dp;
        RectF r = new RectF(w / 2f - hw / 2, h - 10 * dp - hh, w / 2f + hw / 2, h - 10 * dp);
        p.setColor(0xFF000000);
        c.drawRect(r.left - dp, r.top - dp, r.right + dp, r.bottom + dp, p);
        float f = Math.max(0, Math.min(1, health / 100f));
        p.setColor(health <= 25 ? 0xFFA81E14 : 0xFF1E7F16);
        c.drawRect(r.left, r.top, r.left + r.width() * f, r.bottom, p);
        text.setTextAlign(Paint.Align.RIGHT);
        text.setTextSize(11 * dp);
        c.drawText("Health", r.right - 3 * dp, r.bottom - 3 * dp, text);
        // top-left: fps and hints
        text.setTextAlign(Paint.Align.LEFT);
        text.setTextSize(11 * dp);
        c.drawText(fps + "   Menu: chat · Back: leave", 6 * dp, 16 * dp, text);
        // script Message (centre) and Hint (top bar)
        if (hint.length() > 0) {
            p.setColor(0xC0000000);
            c.drawRect(0, 22 * dp, w, 40 * dp, p);
            text.setTextAlign(Paint.Align.CENTER);
            c.drawText(hint, w / 2f, 35 * dp, text);
        }
        if (message.length() > 0) {
            p.setColor(0x90000000);
            c.drawRect(0, h * 0.35f, w, h * 0.5f, p);
            text.setTextAlign(Paint.Align.CENTER);
            text.setTextSize(15 * dp);
            c.drawText(message, w / 2f, h * 0.44f, text);
        }
        if (say.length() > 0 && SystemClock.uptimeMillis() - sayTime < 5000) {
            text.setTextAlign(Paint.Align.CENTER);
            text.setTextSize(13 * dp);
            float tw = text.measureText(say) + 16 * dp;
            p.setColor(0xF0FFFFFF);
            c.drawRoundRect(new RectF(w / 2f - tw / 2, h * 0.18f, w / 2f + tw / 2, h * 0.18f + 24 * dp), 6 * dp, 6 * dp, p);
            text.setColor(0xFF202020);
            c.drawText(say, w / 2f, h * 0.18f + 17 * dp, text);
            text.setColor(0xFFFFFFFF);
            postInvalidateDelayed(500);
        }
    }
}
