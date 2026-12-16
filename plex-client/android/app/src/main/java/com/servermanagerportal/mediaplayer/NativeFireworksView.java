package com.servermanagerportal.mediaplayer;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PathMeasure;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.view.View;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * The New Year theme's sky, behind Home and the title pages (over the backdrop, under the copy and rows, like the snow):
 * fireworks bursting across the upper part of the screen (every few bursts one writes the year in gold sparks), confetti
 * tumbling down, and a HAPPY NEW YEAR bunting hung across the top right of the picture.
 *
 * Kept cheap for the Fire TV the same way as [NativeSnowView]: it redraws only itself, at about 30 frames a second, holds
 * still for a moment after every remote press, and stops under Reduce motion, in Browse, under the screensaver and while
 * the player is open. The bunting and the burst glow are drawn once into bitmaps and stamped.
 */
final class NativeFireworksView extends View {
    private static final long FRAME_MS = 33;
    private static final long HOLD_AFTER_KEY_MS = 450;
    private static final int CONFETTI = 40;
    private static final int SPARKS = 64;
    /** Spark colours: gold, silver white, rose, teal, violet, champagne. */
    private static final int[] SPARK = {0xFFFFC93C, 0xFFF2F5FF, 0xFFFF5FA2, 0xFF3FE0D0, 0xFFA98BFF, 0xFFFFE3A3};
    private static final int[] CONFETTI_COLOURS = {0xFFFFC93C, 0xFFE8EEF7, 0xFFFF5FA2, 0xFF3FE0D0, 0xFFA98BFF, 0xFFFFFFFF, 0xFFE2C48E};

    private final NativeSnowView.Gate gate;
    private final float d;
    private final Random random = new Random();
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bmp = new Paint(Paint.FILTER_BITMAP_FLAG);
    private boolean running;
    private long last;
    private boolean seeded;

    // confetti
    private final float[] cx = new float[CONFETTI], cy = new float[CONFETTI], cvy = new float[CONFETTI], csway = new float[CONFETTI];
    private final float[] cphase = new float[CONFETTI], crot = new float[CONFETTI], cspin = new float[CONFETTI];
    private final float[] cw = new float[CONFETTI], ch = new float[CONFETTI];
    private final int[] ccol = new int[CONFETTI];

    /** One firework: a rocket climbing to (x, y), then sparks; a "year" burst sends its sparks to the digits' outline. */
    private static final class Burst {
        float x, y, startY;
        float age;
        float rise;
        int colour;
        boolean year;
        float[] px, py, vx, vy, tx, ty;
    }

    private final List<Burst> bursts = new ArrayList<>();
    private float untilNext = 0.6f;
    private int count;

    private Bitmap glow;
    private Bitmap bunting;
    private float[] yearShape; // x, y pairs around (0, 0), in pixels
    private int yearFor;

    NativeFireworksView(Context context, NativeSnowView.Gate gate) {
        super(context);
        this.gate = gate;
        d = context.getResources().getDisplayMetrics().density;
        line.setStrokeCap(Paint.Cap.ROUND);
        setFocusable(false);
        setClickable(false);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (!running) return;
            long now = SystemClock.uptimeMillis();
            if (now - NativeSnowView.lastKey >= HOLD_AFTER_KEY_MS && gate.showing() && isShown()
                && !NativeScreensaver.INSTANCE.isShowing() && !PlayerBridge.get().isPlayerForeground()) {
                step(Math.min(50L, now - last) / 1000f);
                invalidate();
            }
            last = now;
            postDelayed(this, FRAME_MS);
        }
    };

    // ----- confetti -------------------------------------------------------------------------

    private void placeConfetti(int i, int w, float top) {
        float depth = random.nextFloat();
        cx[i] = random.nextFloat() * w;
        cy[i] = top;
        cvy[i] = (26f + depth * 46f) * d;
        csway[i] = (8f + random.nextFloat() * 18f) * d;
        cphase[i] = random.nextFloat() * 6.283f;
        crot[i] = random.nextFloat() * 360f;
        cspin[i] = (random.nextBoolean() ? 1 : -1) * (90f + random.nextFloat() * 240f);
        cw[i] = (5f + depth * 5f) * d;
        ch[i] = cw[i] * (1.6f + random.nextFloat() * 0.8f);
        int c = CONFETTI_COLOURS[random.nextInt(CONFETTI_COLOURS.length)];
        ccol[i] = ((150 + Math.round(depth * 105f)) << 24) | (c & 0xFFFFFF);
    }

    // ----- fireworks ------------------------------------------------------------------------

    private void launch(int w, int h) {
        Burst b = new Burst();
        count++;
        b.year = count % 4 == 0 && yearShape != null && !anyYear();
        // the sky: the upper part of the picture, clear of the far edges (a year burst nearer the middle, where it reads)
        b.x = b.year ? w * (0.45f + random.nextFloat() * 0.25f) : w * (0.08f + random.nextFloat() * 0.84f);
        b.y = b.year ? h * (0.20f + random.nextFloat() * 0.08f) : h * (0.10f + random.nextFloat() * 0.30f);
        b.startY = b.y + (120f + random.nextFloat() * 80f) * d;
        b.rise = 0.55f + random.nextFloat() * 0.2f;
        b.colour = b.year ? SPARK[0] : SPARK[random.nextInt(SPARK.length)];
        int n = b.year ? yearShape.length / 2 : SPARKS;
        b.px = new float[n]; b.py = new float[n]; b.vx = new float[n]; b.vy = new float[n];
        if (b.year) { b.tx = new float[n]; b.ty = new float[n]; }
        for (int i = 0; i < n; i++) {
            if (b.year) {
                b.tx[i] = yearShape[i * 2];
                b.ty[i] = yearShape[i * 2 + 1];
            } else {
                double a = (Math.PI * 2 * i) / n + random.nextFloat() * 0.12f;
                float sp = (120f + random.nextFloat() * 90f) * d;
                b.vx[i] = (float) Math.cos(a) * sp;
                b.vy[i] = (float) Math.sin(a) * sp;
            }
        }
        bursts.add(b);
    }

    private boolean anyYear() {
        for (Burst b : bursts) if (b.year) return true;
        return false;
    }

    /** Seconds a burst lives after it opens. */
    private static float life(Burst b) { return b.year ? 3.0f : 1.7f; }

    private void step(float dt) {
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        if (!seeded) {
            for (int i = 0; i < CONFETTI; i++) placeConfetti(i, w, random.nextFloat() * h);
            seeded = true;
        }
        for (int i = 0; i < CONFETTI; i++) {
            cy[i] += cvy[i] * dt;
            cphase[i] += dt * 1.4f;
            crot[i] += cspin[i] * dt;
            if (cy[i] - ch[i] > h) placeConfetti(i, w, -ch[i] - random.nextFloat() * 50f * d);
        }
        untilNext -= dt;
        if (untilNext <= 0f && bursts.size() < 3) {
            launch(w, h);
            untilNext = 0.9f + random.nextFloat() * 1.4f;
        }
        float g = 46f * d;
        for (int k = bursts.size() - 1; k >= 0; k--) {
            Burst b = bursts.get(k);
            b.age += dt;
            float open = b.age - b.rise;
            if (open > life(b)) { bursts.remove(k); continue; }
            if (open <= 0f) continue;
            for (int i = 0; i < b.px.length; i++) {
                if (b.year) {
                    if (open < 0.7f) {
                        float e = 1f - (float) Math.pow(1f - open / 0.7f, 3);
                        b.px[i] = b.tx[i] * e;
                        b.py[i] = b.ty[i] * e;
                    } else if (open > 2.1f) {
                        b.vy[i] += g * 0.6f * dt;
                        b.py[i] += b.vy[i] * dt;
                    } else {
                        b.px[i] = b.tx[i];
                        b.py[i] = b.ty[i];
                    }
                } else {
                    b.vx[i] *= 1f - 1.1f * dt;
                    b.vy[i] = b.vy[i] * (1f - 1.1f * dt) + g * dt;
                    b.px[i] += b.vx[i] * dt;
                    b.py[i] += b.vy[i] * dt;
                }
            }
        }
    }

    // ----- one-off drawings -----------------------------------------------------------------

    private void ensureGlow() {
        if (glow != null) return;
        int size = Math.round(130f * d);
        glow = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setShader(new RadialGradient(size / 2f, size / 2f, size / 2f,
            new int[] {0x66FFFFFF, 0x22FFFFFF, 0x00FFFFFF}, new float[] {0f, 0.35f, 1f}, Shader.TileMode.CLAMP));
        new Canvas(glow).drawCircle(size / 2f, size / 2f, size / 2f, p);
    }

    /** The year as points along its digits' outline, centred on (0, 0). */
    private void ensureYearShape() {
        int year = NativeTheme.celebratedYear();
        if (yearShape != null && yearFor == year) return;
        yearFor = year;
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        p.setTextSize(110f * d);
        String text = String.valueOf(year);
        Path outline = new Path();
        p.getTextPath(text, 0, text.length(), 0f, 0f, outline);
        android.graphics.RectF bounds = new android.graphics.RectF();
        outline.computeBounds(bounds, true);
        float ox = bounds.centerX(), oy = bounds.centerY();
        List<Float> pts = new ArrayList<>();
        PathMeasure m = new PathMeasure(outline, false);
        float[] pos = new float[2];
        float gap = 5.5f * d;
        do {
            float len = m.getLength();
            for (float at = 0f; at < len; at += gap) {
                m.getPosTan(at, pos, null);
                pts.add(pos[0] - ox);
                pts.add(pos[1] - oy);
            }
        } while (m.nextContour());
        yearShape = new float[pts.size()];
        for (int i = 0; i < yearShape.length; i++) yearShape[i] = pts.get(i);
    }

    /**
     * HAPPY NEW YEAR <year> on pennants hung in one swag from the top edge, across the right of the picture (clear of the
     * copy on the left and the rows below).
     */
    private void ensureBunting(int w) {
        String text = "HAPPY NEW YEAR " + NativeTheme.celebratedYear();
        if (bunting != null && bunting.getWidth() == w && text.equals(buntingText)) return;
        buntingText = text;
        int h = Math.round(200f * d);
        Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        float x0 = w * 0.40f, x1 = w * 0.965f, top = 0f, sag = 115f * d;
        Path cord = new Path();
        cord.moveTo(x0, top);
        cord.quadTo((x0 + x1) / 2f, top + sag * 2f, x1, top);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(1.6f * d);
        p.setColor(0xCCE8D7A8);
        c.drawPath(cord, p);
        PathMeasure m = new PathMeasure(cord, false);
        float total = m.getLength();
        int slots = text.length() + 2; // a star at each end
        float gap = total / (slots + 1);
        float fw = Math.min(gap * 0.9f, 56f * d), fh = fw * 1.2f;
        Paint flag = new Paint(Paint.ANTI_ALIAS_FLAG);
        Paint letter = new Paint(Paint.ANTI_ALIAS_FLAG);
        letter.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        letter.setTextAlign(Paint.Align.CENTER);
        letter.setTextSize(fw * 0.56f);
        int[] flags = {0xFFE8B830, 0xFF151C33, 0xFFD5DAE3}; // gold, midnight, silver
        int[] ink = {0xFF151C33, 0xFFFFD36A, 0xFF151C33};
        float[] pos = new float[2];
        for (int i = 0; i < slots; i++) {
            m.getPosTan(gap * (i + 1), pos, null);
            char ch = i == 0 || i == slots - 1 ? '✦' : text.charAt(i - 1);
            if (ch == ' ') continue; // the cord shows between the words
            int k = i % flags.length;
            Path tri = new Path();
            tri.moveTo(pos[0] - fw / 2f, pos[1]);
            tri.lineTo(pos[0] + fw / 2f, pos[1]);
            tri.lineTo(pos[0], pos[1] + fh);
            tri.close();
            flag.setStyle(Paint.Style.FILL);
            flag.setColor(0x55000000);
            c.save();
            c.translate(1.5f * d, 2f * d);
            c.drawPath(tri, flag);
            c.restore();
            flag.setColor(flags[k]);
            c.drawPath(tri, flag);
            letter.setColor(ink[k]);
            c.drawText(String.valueOf(ch), pos[0], pos[1] + fh * 0.42f, letter);
        }
        bunting = b;
    }

    private String buntingText = "";

    // ----- drawing --------------------------------------------------------------------------

    @Override
    protected void onDraw(Canvas canvas) {
        if (NativeMotion.reduce) return;
        int w = getWidth();
        if (w <= 0) return;
        ensureBunting(w);
        canvas.drawBitmap(bunting, 0f, 0f, bmp);
        if (!seeded) return;
        ensureGlow();
        for (Burst b : bursts) drawBurst(canvas, b);
        paint.setStyle(Paint.Style.FILL);
        for (int i = 0; i < CONFETTI; i++) {
            canvas.save();
            canvas.translate(cx[i] + (float) Math.sin(cphase[i]) * csway[i], cy[i]);
            canvas.rotate(crot[i]);
            // a piece seen turning: its width follows the spin, so it flickers like paper
            float flip = Math.abs((float) Math.cos(Math.toRadians(crot[i] * 1.7f)));
            paint.setColor(ccol[i]);
            canvas.drawRect(-cw[i] * flip / 2f, -ch[i] / 2f, cw[i] * flip / 2f, ch[i] / 2f, paint);
            canvas.restore();
        }
    }

    private void drawBurst(Canvas c, Burst b) {
        float open = b.age - b.rise;
        if (open <= 0f) {
            // the rocket: a short bright streak climbing to the burst point
            float t = b.age / b.rise;
            float y = b.startY + (b.y - b.startY) * (1f - (1f - t) * (1f - t));
            line.setStrokeWidth(2f * d);
            line.setColor(0xCCFFE9B0);
            c.drawLine(b.x, y, b.x, y + 16f * d, line);
            paint.setColor(0xFFFFF4D6);
            c.drawCircle(b.x, y, 2f * d, paint);
            return;
        }
        float life = life(b);
        if (open < 0.35f) {
            int a = Math.round(255 * (1f - open / 0.35f));
            bmp.setAlpha(a);
            float s = glow.getWidth() * (b.year ? 2.2f : 1f) * (0.6f + open);
            c.drawBitmap(glow, null, new android.graphics.RectF(b.x - s / 2f, b.y - s / 2f, b.x + s / 2f, b.y + s / 2f), bmp);
            bmp.setAlpha(255);
        }
        float fade = b.year ? (open < 2.1f ? 1f : Math.max(0f, 1f - (open - 2.1f) / (life - 2.1f)))
            : Math.max(0f, 1f - (open / life) * (open / life));
        boolean twinkle = b.year && open > 0.7f && open < 2.1f;
        long now = SystemClock.uptimeMillis();
        line.setStrokeWidth(2.2f * d);
        for (int i = 0; i < b.px.length; i++) {
            float x = b.x + b.px[i], y = b.y + b.py[i];
            int a = Math.round(255 * fade);
            if (twinkle && ((i * 7 + now / 90) % 5 == 0)) a = a / 3;
            int col = (a << 24) | (b.colour & 0xFFFFFF);
            if (!b.year) {
                // a short trail behind each spark, along its flight
                line.setColor((Math.round(a * 0.5f) << 24) | (b.colour & 0xFFFFFF));
                c.drawLine(x, y, x - b.vx[i] * 0.09f, y - b.vy[i] * 0.09f, line);
            }
            paint.setColor(col);
            c.drawCircle(x, y, (b.year ? 2.6f : 2.4f) * d, paint);
        }
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (NativeMotion.reduce) return;
        ensureYearShape();
        running = true;
        last = SystemClock.uptimeMillis();
        postDelayed(tick, FRAME_MS);
    }

    @Override
    protected void onDetachedFromWindow() {
        running = false;
        removeCallbacks(tick);
        super.onDetachedFromWindow();
    }
}
