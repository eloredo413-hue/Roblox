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
import android.view.MotionEvent;
import android.view.View;

import java.util.Random;

/** Home screen artwork, drawn in code: the blue city backdrop, menu tiles and their icons, the avatar figure. */
final class HomeArt {
    private HomeArt() {}

    static final int ICON_PLACES = 0, ICON_FOLDER = 1, ICON_GEAR = 2, ICON_AVATAR = 3, ICON_HELP = 4, ICON_ABOUT = 5;

    /** Blue backdrop with a skyline of blocky towers fading into the haze. */
    static final class Backdrop extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        Backdrop(Context c) { super(c); }

        @Override
        protected void onDraw(Canvas c) {
            int w = getWidth(), h = getHeight();
            p.setShader(new LinearGradient(0, 0, 0, h, 0xFF1C4FA8, 0xFF123B82, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, w, h, p);
            p.setShader(null);
            float u = Math.max(w, h) / 100f;
            Random r = new Random(2014);
            // three rows of towers, back to front, each a little darker and more solid
            int[] cols = { 0x302A63C0, 0x50245AB0, 0x701E4C9A };
            float[] base = { h * 0.62f, h * 0.74f, h * 0.88f };
            for (int row = 0; row < 3; row++) {
                float x = -u * 2;
                while (x < w) {
                    float bw = u * (4 + r.nextInt(7)), bh = u * (8 + r.nextInt(row == 0 ? 30 : 22));
                    float top = base[row] - bh;
                    p.setColor(cols[row]);
                    c.drawRect(x, top, x + bw, h, p);
                    // stepped top or a spire now and then
                    if (r.nextInt(4) == 0) c.drawRect(x + bw * 0.25f, top - u * 3, x + bw * 0.75f, top, p);
                    if (r.nextInt(9) == 0) {
                        Path sp = new Path();
                        sp.moveTo(x + bw * 0.3f, top);
                        sp.lineTo(x + bw * 0.5f, top - u * 12);
                        sp.lineTo(x + bw * 0.7f, top);
                        sp.close();
                        c.drawPath(sp, p);
                    }
                    // windows
                    p.setColor(0x14FFFFFF);
                    for (float wy = top + u * 1.5f; wy < h - u; wy += u * 2.2f)
                        for (float wx = x + u * 0.8f; wx < x + bw - u; wx += u * 1.6f) c.drawRect(wx, wy, wx + u * 0.7f, wy + u * 1.0f, p);
                    x += bw + u * (0.3f + r.nextInt(3) * 0.5f);
                }
            }
            // haze over the bottom so the tiles read clearly
            p.setShader(new LinearGradient(0, h * 0.4f, 0, h, 0x00133C84, 0xC0123A80, Shader.TileMode.CLAMP));
            c.drawRect(0, h * 0.4f, w, h, p);
            p.setShader(null);
        }
    }

    /** A square menu tile: carbon-fibre top with a silver icon, a blue strip with the label. */
    static final class Tile extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG), t = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final String label;
        private final int icon;
        private boolean down;
        private final float dp;

        Tile(Context c, String label, int icon) {
            super(c);
            this.label = label;
            this.icon = icon;
            dp = c.getResources().getDisplayMetrics().density;
            t.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
            t.setTextAlign(Paint.Align.CENTER);
            setClickable(true);
            // clipPath needs a software layer before Android 4.3
            setLayerType(View.LAYER_TYPE_SOFTWARE, null);
        }

        @Override
        protected void onMeasure(int ws, int hs) {
            int w = MeasureSpec.getSize(ws);
            setMeasuredDimension(w, (int) (w * 0.93f));
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            if (e.getAction() == MotionEvent.ACTION_DOWN) { down = true; invalidate(); }
            else if (e.getAction() == MotionEvent.ACTION_UP || e.getAction() == MotionEvent.ACTION_CANCEL) { down = false; invalidate(); }
            return super.onTouchEvent(e);
        }

        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight(), rad = 3 * dp;
            float strip = h * 0.27f;
            RectF all = new RectF(0.5f, 0.5f, w - 0.5f, h - 0.5f);
            c.save();
            Path clip = new Path();
            clip.addRoundRect(all, rad, rad, Path.Direction.CW);
            c.clipPath(clip);
            // carbon fibre: small alternating diagonal cells over a dark gradient
            p.setShader(new LinearGradient(0, 0, 0, h - strip, 0xFF3A3A3A, 0xFF161616, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, w, h - strip, p);
            p.setShader(null);
            p.setShader(carbon(dp));
            c.drawRect(0, 0, w, h - strip, p);
            p.setShader(null);
            // blue label strip
            p.setShader(new LinearGradient(0, h - strip, 0, h, down ? 0xFF16477F : 0xFF1F67B3, down ? 0xFF103A6A : 0xFF175494, Shader.TileMode.CLAMP));
            c.drawRect(0, h - strip, w, h, p);
            p.setShader(null);
            p.setColor(0x40FFFFFF);
            c.drawRect(0, h - strip, w, h - strip + Math.max(1, dp), p);
            c.restore();
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(dp);
            p.setColor(0xFF0B1E3A);
            c.drawRoundRect(all, rad, rad, p);
            p.setStyle(Paint.Style.FILL);
            // icon
            float s = Math.min(w, h - strip) * 0.62f;
            drawIcon(c, p, icon, w / 2, (h - strip) / 2, s, down);
            // label
            float size = 17 * dp;
            t.setTextSize(size);
            while (t.measureText(label) > w - 8 * dp && size > 9 * dp) { size -= dp; t.setTextSize(size); }
            t.setColor(0x80000000);
            c.drawText(label, w / 2, h - strip / 2 + size * 0.36f + dp, t);
            t.setColor(0xFFFFFFFF);
            c.drawText(label, w / 2, h - strip / 2 + size * 0.36f, t);
        }
    }

    private static android.graphics.BitmapShader carbonShader;

    /** Tiny repeating weave: light and dark half-cells alternating on a diagonal. */
    static synchronized android.graphics.BitmapShader carbon(float dp) {
        if (carbonShader != null) return carbonShader;
        int cell = Math.max(4, Math.round(3 * dp)), n = cell * 2;
        android.graphics.Bitmap b = android.graphics.Bitmap.createBitmap(n, n, android.graphics.Bitmap.Config.ARGB_8888);
        for (int y = 0; y < n; y++)
            for (int x = 0; x < n; x++) {
                boolean a = ((x / cell) + (y / cell)) % 2 == 0;
                boolean first = (x % cell) < cell / 2 == (y % cell) < cell / 2;
                b.setPixel(x, y, a == first ? 0x16FFFFFF : 0x26000000);
            }
        carbonShader = new android.graphics.BitmapShader(b, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT);
        return carbonShader;
    }

    private static int silver(boolean down) { return down ? 0xFF7A7A7A : 0xFFD6D6D6; }

    private static void silverFill(Paint p, float top, float bottom, boolean down) {
        p.setShader(new LinearGradient(0, top, 0, bottom, down ? 0xFF8A8A8A : 0xFFEDEDED, down ? 0xFF5E5E5E : 0xFFA8A8A8, Shader.TileMode.CLAMP));
    }

    /** Silver line-art icons centred at (cx, cy), about s across. */
    static void drawIcon(Canvas c, Paint p, int icon, float cx, float cy, float s, boolean down) {
        float u = s / 20f;
        p.setStyle(Paint.Style.FILL);
        switch (icon) {
            case ICON_PLACES: {
                // arcade joystick: base slab, shaft, glossy green ball, small button
                silverFill(p, cy + u * 2, cy + u * 9, down);
                Path base = new Path();
                base.moveTo(cx - u * 9, cy + u * 4);
                base.lineTo(cx, cy + u * 1);
                base.lineTo(cx + u * 9, cy + u * 4);
                base.lineTo(cx + u * 9, cy + u * 6.5f);
                base.lineTo(cx, cy + u * 9.5f);
                base.lineTo(cx - u * 9, cy + u * 6.5f);
                base.close();
                c.drawPath(base, p);
                p.setShader(null);
                p.setColor(down ? 0xFF505050 : 0xFF8A8A8A);
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(u * 0.5f);
                c.drawLine(cx - u * 9, cy + u * 4, cx, cy + u * 7, p);
                c.drawLine(cx, cy + u * 7, cx + u * 9, cy + u * 4, p);
                p.setStyle(Paint.Style.FILL);
                silverFill(p, cy - u * 4, cy + u * 4, down);
                c.drawRoundRect(new RectF(cx - u * 1.2f, cy - u * 3, cx + u * 1.2f, cy + u * 4.5f), u, u, p);
                p.setShader(null);
                p.setColor(down ? 0xFF1F7A2A : 0xFF2EC23F);
                c.drawOval(new RectF(cx - u * 5.5f, cy + u * 3, cx - u * 3, cy + u * 4.4f), p);
                p.setShader(new RadialGradient(cx - u * 1.6f, cy - u * 7.5f, u * 6, down ? 0xFF7CC283 : 0xFFB8FFBF, down ? 0xFF14641F : 0xFF0E9A25, Shader.TileMode.CLAMP));
                c.drawCircle(cx, cy - u * 5.5f, u * 4.6f, p);
                p.setShader(null);
                break;
            }
            case ICON_FOLDER: {
                silverFill(p, cy - u * 7, cy + u * 7, down);
                Path f = new Path();
                f.moveTo(cx - u * 9, cy - u * 6);
                f.lineTo(cx - u * 3, cy - u * 6);
                f.lineTo(cx - u * 1.5f, cy - u * 4);
                f.lineTo(cx + u * 9, cy - u * 4);
                f.lineTo(cx + u * 9, cy + u * 7);
                f.lineTo(cx - u * 9, cy + u * 7);
                f.close();
                c.drawPath(f, p);
                p.setShader(null);
                p.setColor(down ? 0xFF3A3A3A : 0xFF707070);
                c.drawRect(cx - u * 9, cy - u * 2, cx + u * 9, cy - u * 1.3f, p);
                // a little brick on the folder
                p.setColor(down ? 0xFF4A4A4A : 0xFF8C8C8C);
                c.drawRect(cx - u * 4, cy + u * 1, cx + u * 4, cy + u * 5, p);
                c.drawRect(cx - u * 3, cy, cx - u * 1, cy + u * 1, p);
                c.drawRect(cx + u * 1, cy, cx + u * 3, cy + u * 1, p);
                break;
            }
            case ICON_GEAR: {
                silverFill(p, cy - u * 9, cy + u * 9, down);
                Path g = new Path();
                int teeth = 8;
                for (int i = 0; i < teeth * 2; i++) {
                    double a0 = Math.PI * 2 * i / (teeth * 2), a1 = Math.PI * 2 * (i + 1) / (teeth * 2);
                    float r = i % 2 == 0 ? u * 9 : u * 7;
                    if (i == 0) g.moveTo(cx + (float) Math.cos(a0) * r, cy + (float) Math.sin(a0) * r);
                    else g.lineTo(cx + (float) Math.cos(a0) * r, cy + (float) Math.sin(a0) * r);
                    g.lineTo(cx + (float) Math.cos(a1) * r, cy + (float) Math.sin(a1) * r);
                }
                g.close();
                g.addCircle(cx, cy, u * 3, Path.Direction.CCW);
                g.setFillType(Path.FillType.EVEN_ODD);
                c.drawPath(g, p);
                p.setShader(null);
                break;
            }
            case ICON_AVATAR: {
                p.setColor(silver(down));
                drawFigure(c, p, cx, cy, u * 1.05f, null, down);
                break;
            }
            case ICON_HELP: {
                // two speech bubbles
                silverFill(p, cy - u * 8, cy + u * 8, down);
                RectF back = new RectF(cx - u * 9, cy - u * 6, cx + u * 2, cy + u * 2);
                c.drawRoundRect(back, u, u, p);
                Path tail = new Path();
                tail.moveTo(cx - u * 7, cy + u * 2); tail.lineTo(cx - u * 7, cy + u * 6); tail.lineTo(cx - u * 4, cy + u * 2); tail.close();
                c.drawPath(tail, p);
                p.setShader(null);
                p.setColor(0xFF1E1E1E);
                RectF front = new RectF(cx - u * 4.2f, cy - u * 8.2f, cx + u * 9.2f, cy + u * 3.2f);
                c.drawRoundRect(front, u, u, p);
                silverFill(p, cy - u * 8, cy + u * 8, down);
                front.inset(u * 0.6f, u * 0.6f);
                c.drawRoundRect(front, u, u, p);
                Path t2 = new Path();
                t2.moveTo(cx + u * 4, cy + u * 2.6f); t2.lineTo(cx + u * 7.5f, cy + u * 6.5f); t2.lineTo(cx + u * 7, cy + u * 2.6f); t2.close();
                c.drawPath(t2, p);
                p.setShader(null);
                p.setColor(0xFF2A2A2A);
                for (int i = 0; i < 3; i++) c.drawRect(cx - u * 1.5f, cy - u * (5.5f - i * 2.5f), cx + u * 6.5f, cy - u * (4.6f - i * 2.5f), p);
                break;
            }
            case ICON_ABOUT: {
                // ID card with a figure and lines
                silverFill(p, cy - u * 6, cy + u * 6, down);
                c.drawRoundRect(new RectF(cx - u * 10, cy - u * 6.5f, cx + u * 10, cy + u * 6.5f), u, u, p);
                p.setShader(null);
                p.setColor(0xFF2A2A2A);
                c.drawRect(cx - u * 8.5f, cy - u * 5, cx - u * 1, cy + u * 5, p);
                p.setColor(silver(down));
                drawFigure(c, p, cx - u * 4.75f, cy, u * 0.42f, null, down);
                p.setColor(0xFF2A2A2A);
                c.drawRect(cx + u * 0.5f, cy - u * 4.5f, cx + u * 8.5f, cy - u * 3.3f, p);
                c.drawRect(cx + u * 0.5f, cy - u * 1.8f, cx + u * 7, cy - u * 0.6f, p);
                c.drawRect(cx + u * 0.5f, cy + u * 0.9f, cx + u * 5.5f, cy + u * 2.1f, p);
                break;
            }
        }
        p.setShader(null);
    }

    /**
     * Blocky figure facing forward, about 20u tall. colors: head, torso, legs (ARGB) or null for the current paint colour.
     */
    static void drawFigure(Canvas c, Paint p, float cx, float cy, float u, int[] colors, boolean down) {
        float[][] parts = {
                { -2, -9.5f, 2, -6, 0 },        // head
                { -4, -6, 4, 1.5f, 1 },          // torso
                { -6.3f, -6, -4.3f, 1.5f, 0 },  // arms (head colour, classic)
                { 4.3f, -6, 6.3f, 1.5f, 0 },
                { -4, 1.5f, -0.2f, 9.5f, 2 },   // legs
                { 0.2f, 1.5f, 4, 9.5f, 2 },
        };
        int base = p.getColor();
        for (float[] b : parts) {
            RectF r = new RectF(cx + b[0] * u, cy + b[1] * u, cx + b[2] * u, cy + b[3] * u);
            int col = colors != null ? colors[(int) b[4]] : base;
            p.setColor(0xFF000000);
            p.setShader(new LinearGradient(0, r.top, 0, r.bottom, lighten(col, 0.18f), darken(col, 0.12f), Shader.TileMode.CLAMP));
            c.drawRoundRect(r, u * 0.7f, u * 0.7f, p);
            p.setShader(null);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(Math.max(1, u * 0.3f));
            p.setColor(0x60000000);
            c.drawRoundRect(r, u * 0.7f, u * 0.7f, p);
            p.setStyle(Paint.Style.FILL);
        }
        p.setColor(base);
        if (colors != null) {
            // a simple smile on the head
            p.setColor(0xFF1A1A1A);
            c.drawCircle(cx - u * 0.8f, cy - u * 8.2f, u * 0.32f, p);
            c.drawCircle(cx + u * 0.8f, cy - u * 8.2f, u * 0.32f, p);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(u * 0.3f);
            c.drawArc(new RectF(cx - u * 1.1f, cy - u * 8.4f, cx + u * 1.1f, cy - u * 6.7f), 20, 140, false, p);
            p.setStyle(Paint.Style.FILL);
            p.setColor(base);
        }
    }

    static int lighten(int c, float k) {
        int r = (c >> 16) & 255, g = (c >> 8) & 255, b = c & 255;
        r += (int) ((255 - r) * k); g += (int) ((255 - g) * k); b += (int) ((255 - b) * k);
        return (c & 0xFF000000) | (r << 16) | (g << 8) | b;
    }

    static int darken(int c, float k) {
        int r = (int) (((c >> 16) & 255) * (1 - k)), g = (int) (((c >> 8) & 255) * (1 - k)), b = (int) ((c & 255) * (1 - k));
        return (c & 0xFF000000) | (r << 16) | (g << 8) | b;
    }

    /** White square with the player's figure in their chosen colours. */
    static final class AvatarView extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        int[] colors;
        AvatarView(Context c, int[] colors) { super(c); this.colors = colors; }

        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight();
            p.setColor(0xFFFFFFFF);
            c.drawRect(0, 0, w, h, p);
            drawFigure(c, p, w / 2, h / 2 + h * 0.02f, Math.min(w, h) / 23f, colors, false);
        }
    }
}
