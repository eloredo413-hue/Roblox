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
 * bottom-right, drag anywhere else to turn the camera, tap a part to click it. Laid out like a 2006-2007 game
 * screen: flat grey menu buttons top-left, the player list top-right, a vertical health bar on the right and a
 * dark chat bar along the bottom. No bevels or rounded corners anywhere.
 */
final class LiteControls extends View {
    interface Buttons { void chat(); void leave(); void help(); }
    private static final String[] MENU = { "Chat", "Help...", "Exit" };
    private final Input input;
    Buttons buttons;
    volatile com.brickplay.game.Sfx sfx;
    private int pressedMenu = -1;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG), text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float dp;
    private int mode; // 0 none, 1 stick, 2 jump, 3 camera, 4 menu, 5 zoom
    private int zoomDir; // while a zoom button is held: 1 in, -1 out

    // zoom buttons (2007-style magnifiers), side by side left of the jump button
    private float zoomS() { return 30 * dp; }
    private float zoomX(int i) { return jumpCx() - jumpR() - 14 * dp - (2 - i) * (zoomS() + 6 * dp); }
    private float zoomY() { return getHeight() - chatH() - 10 * dp - zoomS(); }
    /** 1 = zoom in button, -1 = zoom out, 0 = neither. */
    private int zoomAt(float x, float y) {
        float m = 4 * dp;
        if (y < zoomY() - m || y > zoomY() + zoomS() + m) return 0;
        for (int i = 0; i < 2; i++) if (x > zoomX(i) - m && x < zoomX(i) + zoomS() + m) return i == 0 ? 1 : -1;
        return 0;
    }

    /** Zooms a little every frame-ish while a zoom button is held. */
    private final Runnable zoomTick = new Runnable() {
        public void run() {
            if (zoomDir == 0) return;
            input.addZoom(zoomDir > 0 ? 1.06f : 1 / 1.06f);
            postDelayed(this, 33);
        }
    };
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
    private float stickCy() { return getHeight() - chatH() - 12 * dp - stickR(); }
    private float chatH() { return 20 * dp; }
    private float menuW() { return 58 * dp; }
    private float menuH() { return 20 * dp; }
    /** The menu button under (x, y), or -1; 3 means the chat bar. */
    private int menuAt(float x, float y) {
        if (y < menuH() + 4 * dp && x < MENU.length * (menuW() + 2 * dp)) return (int) (x / (menuW() + 2 * dp));
        if (y > getHeight() - chatH() && x > stickCx() + stickR() && x < jumpCx() - jumpR() * 1.5f) return 3;
        return -1;
    }
    private float jumpR() { return 32 * dp; }
    private float jumpCx() { return getWidth() - 16 * dp - jumpR(); }
    private float jumpCy() { return getHeight() - chatH() - 16 * dp - jumpR(); }

    void setSay(String s) { say = s; sayTime = SystemClock.uptimeMillis(); postInvalidate(); }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        float x = e.getX(), y = e.getY();
        switch (e.getAction()) {
            case MotionEvent.ACTION_DOWN:
                downX = lastX = x; downY = lastY = y;
                downTime = SystemClock.uptimeMillis();
                if (menuAt(x, y) >= 0) { mode = 4; pressedMenu = menuAt(x, y); }
                else if (zoomAt(x, y) != 0) { mode = 5; zoomDir = zoomAt(x, y); removeCallbacks(zoomTick); zoomTick.run(); }
                else if (dist(x, y, stickCx(), stickCy()) < stickR() * 1.4f) { mode = 1; stick(x, y); }
                else if (dist(x, y, jumpCx(), jumpCy()) < jumpR() * 1.5f) { mode = 2; input.jump = true; }
                else mode = 3;
                break;
            case MotionEvent.ACTION_MOVE:
                if (mode == 1) {
                    stick(x, y);
                    // slide onto the jump button to jump while walking
                    if (dist(x, y, jumpCx(), jumpCy()) < jumpR() * 1.3f) input.jump = true;
                } else if (mode == 3) {
                    // as in the main app: drag right turns right, drag down looks down from higher up
                    float k = 0.006f / dp;
                    input.addLook(-(x - lastX) * k, (y - lastY) * k);
                }
                lastX = x; lastY = y;
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (mode == 3 && SystemClock.uptimeMillis() - downTime < 300 && dist(x, y, downX, downY) < 10 * dp) input.tap(x, y);
                if (mode == 4 && e.getAction() == MotionEvent.ACTION_UP && menuAt(x, y) == pressedMenu && buttons != null) {
                    if (sfx != null) sfx.play(com.brickplay.game.Sfx.CLICK);
                    if (pressedMenu == 0 || pressedMenu == 3) buttons.chat();
                    else if (pressedMenu == 1) buttons.help();
                    else buttons.leave();
                }
                pressedMenu = -1;
                zoomDir = 0;
                removeCallbacks(zoomTick);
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
        // 2007-style menu buttons, top-left: flat translucent grey, white text
        text.setTextSize(12 * dp);
        text.setTextAlign(Paint.Align.CENTER);
        for (int i = 0; i < MENU.length; i++) {
            float l = i * (menuW() + 2 * dp);
            p.setColor(pressedMenu == i ? 0xC0505050 : 0x96787878);
            c.drawRect(l, 0, l + menuW(), menuH(), p);
            c.drawText(MENU[i], l + menuW() / 2, menuH() - 6 * dp, text);
        }
        // zoom buttons: grey squares with a magnifier, "+" zooms in, "-" zooms out
        for (int i = 0; i < 2; i++) {
            float zx = zoomX(i), zy = zoomY(), zs = zoomS();
            boolean held = zoomDir == (i == 0 ? 1 : -1);
            p.setStyle(Paint.Style.FILL);
            p.setColor(held ? 0xC0505050 : 0x96787878);
            c.drawRect(zx, zy, zx + zs, zy + zs, p);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(2 * dp);
            p.setColor(0xFFFFFFFF);
            float cx = zx + zs * 0.42f, cy = zy + zs * 0.42f, r = zs * 0.24f;
            c.drawCircle(cx, cy, r, p);
            p.setStrokeWidth(3 * dp);
            c.drawLine(cx + r * 0.7f, cy + r * 0.7f, zx + zs * 0.84f, zy + zs * 0.84f, p);
            p.setStrokeWidth(1.6f * dp);
            c.drawLine(cx - r * 0.55f, cy, cx + r * 0.55f, cy, p);
            if (i == 0) c.drawLine(cx, cy - r * 0.55f, cx, cy + r * 0.55f, p);
            p.setStyle(Paint.Style.FILL);
        }
        // player list, top-right
        text.setTextAlign(Paint.Align.RIGHT);
        text.setTextSize(11 * dp);
        text.setColor(0xFFE8E8E8);
        c.drawText("Player List", w - 6 * dp, 14 * dp, text);
        text.setColor(0xFFFFFFFF);
        c.drawText("Player", w - 6 * dp, 28 * dp, text);
        text.setTextSize(9 * dp);
        text.setColor(0xFFD0D0D0);
        c.drawText(fps, w - 6 * dp, 40 * dp, text);
        text.setColor(0xFFFFFFFF);
        // vertical health bar, right side: red behind, green from the bottom, blue "Health" under it
        float bw = 10 * dp, bh = Math.min(110 * dp, h * 0.32f), bx = w - 14 * dp - bw, by = 52 * dp;
        p.setColor(0xFFC80000);
        c.drawRect(bx, by, bx + bw, by + bh, p);
        float f = Math.max(0, Math.min(1, health / 100f));
        p.setColor(0xFF20C020);
        c.drawRect(bx, by + bh * (1 - f), bx + bw, by + bh, p);
        text.setTextAlign(Paint.Align.CENTER);
        text.setTextSize(11 * dp);
        text.setColor(0xFF3050FF);
        c.drawText("Health", bx + bw / 2, by + bh + 13 * dp, text);
        text.setColor(0xFFFFFFFF);
        // chat bar along the bottom
        p.setColor(pressedMenu == 3 ? 0xD0202020 : 0xA0000000);
        c.drawRect(0, h - chatH(), w, h, p);
        text.setTextAlign(Paint.Align.LEFT);
        text.setTextSize(11 * dp);
        text.setColor(0xFFB0B0B0);
        c.drawText("To chat click here or press Menu", stickCx() + stickR() + 8 * dp, h - 6 * dp, text);
        text.setColor(0xFFFFFFFF);
        // script Message (centre) and Hint (top bar)
        if (hint.length() > 0) {
            p.setColor(0xC0000000);
            c.drawRect(0, 24 * dp, w, 42 * dp, p);
            text.setTextAlign(Paint.Align.CENTER);
            c.drawText(hint, w / 2f, 37 * dp, text);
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
            c.drawRect(new RectF(w / 2f - tw / 2, h * 0.18f, w / 2f + tw / 2, h * 0.18f + 24 * dp), p);
            text.setColor(0xFF202020);
            c.drawText(say, w / 2f, h * 0.18f + 17 * dp, text);
            text.setColor(0xFFFFFFFF);
            postInvalidateDelayed(500);
        }
    }
}
