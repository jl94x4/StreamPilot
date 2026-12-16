package com.servermanagerportal.mediaplayer;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PathMeasure;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.util.SparseArray;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * The seasonal themes' decorations, drawn on top of the normal look (they never change its colours): tinsel draped along
 * the top of Home's posters and strings of fairy lights on the side menu and the context menus. Christmas uses gold,
 * silver, red and green; New Year gold, silver, champagne and rose gold with warm white / gold / silver bulbs. Everything
 * here is drawn once into small bitmaps and then only stamped, so a scrolling row or an opening menu pays one bitmap draw
 * per piece; the bitmaps are redrawn when the theme changes.
 */
final class ChristmasDecor {
    private ChristmasDecor() {}

    /** Tinsel colours: gold, silver, red, green, each with a lighter glint. */
    private static final int[][] TINSEL = {
        {0xFFE8B830, 0xFFFFE9A6}, {0xFFC9CED6, 0xFFFFFFFF}, {0xFFC81E32, 0xFFFF8A96}, {0xFF1F8A4C, 0xFF8FE3AE},
    };
    /** Fairy light bulbs: warm white, red, green, gold, blue. */
    private static final int[] BULBS = {0xFFFFF1C9, 0xFFFF4B4B, 0xFF4BE37A, 0xFFFFC93C, 0xFF5AA9FF};
    /** New Year tinsel: gold, silver, champagne, rose gold. */
    private static final int[][] TINSEL_NY = {
        {0xFFE8B830, 0xFFFFF0B8}, {0xFFC9CED6, 0xFFFFFFFF}, {0xFFE2C48E, 0xFFFFF3D8}, {0xFFD49A86, 0xFFFFD9CC},
    };
    /** New Year bulbs: warm white, gold, silver white, champagne, soft gold. */
    private static final int[] BULBS_NY = {0xFFFFF4D6, 0xFFFFC93C, 0xFFE8EEF7, 0xFFFFE3A3, 0xFFFFB627};

    private static int[][] tinsels = TINSEL;
    private static int[] bulbs = BULBS;
    private static String decorFor = "";

    /** The colour sets of the theme on now; every cached drawing is dropped when it changes. */
    private static void sync() {
        String k = NativeTheme.key;
        if (k.equals(decorFor)) return;
        decorFor = k;
        boolean ny = "newyear".equals(k);
        tinsels = ny ? TINSEL_NY : TINSEL;
        bulbs = ny ? BULBS_NY : BULBS;
        tinselCache.clear();
        glows[0] = null;
        garland = null;
    }

    private static final SparseArray<Bitmap> tinselCache = new SparseArray<>();
    private static final Bitmap[] glows = new Bitmap[BULBS.length];
    private static float glowDensity;
    private static final Paint bmp = new Paint(Paint.FILTER_BITMAP_FLAG);
    private static final Paint wire = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Paint bulb = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Path path = new Path();
    private static final float[] pos = new float[2];

    /** Tinsel over the top edge of a card [w] pixels wide whose top-left corner is at ([x], [y]). */
    static void tinsel(Canvas c, float x, float y, int w, float density, int seed) {
        c.save();
        c.translate(x, y);
        tinsel(c, w, density, seed);
        c.restore();
    }

    /** Tinsel over the top edge of a card [w] pixels wide; [seed] picks the colour so neighbours differ. */
    static void tinsel(Canvas c, int w, float density, int seed) {
        if (w <= 0) return;
        sync();
        int colour = Math.floorMod(seed, tinsels.length);
        int key = w * 8 + colour;
        Bitmap b = tinselCache.get(key);
        if (b == null) {
            b = drawTinsel(w, density, colour);
            if (tinselCache.size() > 24) tinselCache.clear();
            tinselCache.put(key, b);
        }
        c.drawBitmap(b, 0f, -6f * density, bmp);
    }

    private static Bitmap drawTinsel(int w, float d, int colour) {
        int h = Math.round(24f * d);
        Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        Random r = new Random(w * 31L + colour);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setStrokeCap(Paint.Cap.ROUND);
        int base = tinsels[colour][0];
        int glint = tinsels[colour][1];
        // Two shallow swags pinned at the corners and the middle, 6 units down from the bitmap's top (the card's own top edge).
        float top = 6f * d;
        float sag = 6f * d;
        int steps = Math.max(8, Math.round(w / (1.1f * d)));
        for (int i = 0; i <= steps; i++) {
            float t = i / (float) steps;
            float half = t < 0.5f ? t * 2f : (t - 0.5f) * 2f;
            strands(c, p, r, t * w, top + (float) Math.sin(half * Math.PI) * sag, base, glint, d, 1f);
        }
        return b;
    }

    /** One tuft of tinsel at (x, y): five short shiny strands in random directions; [size] scales their length. */
    private static void strands(Canvas c, Paint p, Random r, float x, float y, int base, int glint, float d, float size) {
        for (int s = 0; s < 5; s++) {
            double a = r.nextDouble() * Math.PI * 2;
            float len = (3f + r.nextFloat() * 4f) * d * size;
            p.setStrokeWidth((1f + r.nextFloat() * 0.8f) * d * (0.5f + size / 2f));
            p.setColor(r.nextFloat() < 0.28f ? glint : shade(base, 0.75f + r.nextFloat() * 0.35f));
            c.drawLine(x, y, x + (float) Math.cos(a) * len, y + (float) Math.sin(a) * len, p);
        }
    }

    /** Tinsel following the top of a round picture (cast photos), centred on ([cx], [cy]) with radius [radius]. */
    static void tinselArc(Canvas c, float cx, float cy, float radius, float density, int seed) {
        int rr = Math.round(radius);
        if (rr <= 0) return;
        sync();
        int colour = Math.floorMod(seed, tinsels.length);
        int key = -(rr * 8 + colour) - 1;
        Bitmap b = tinselCache.get(key);
        int pad = Math.round(10f * density);
        if (b == null) {
            b = Bitmap.createBitmap(rr * 2 + pad * 2, rr + pad * 2, Bitmap.Config.ARGB_8888);
            Canvas bc = new Canvas(b);
            Random r = new Random(rr * 31L + colour);
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setStrokeCap(Paint.Cap.ROUND);
            // the upper arc, from about 8 o'clock round to 4 o'clock
            float from = (float) Math.toRadians(205);
            float to = (float) Math.toRadians(335);
            int steps = Math.max(8, Math.round(radius * (to - from) / (1.1f * density)));
            for (int i = 0; i <= steps; i++) {
                double a = from + (to - from) * i / (double) steps;
                strands(bc, p, r, pad + rr + (float) Math.cos(a) * rr, pad + rr + (float) Math.sin(a) * rr,
                    tinsels[colour][0], tinsels[colour][1], density, 1f);
            }
            if (tinselCache.size() > 24) tinselCache.clear();
            tinselCache.put(key, b);
        }
        c.drawBitmap(b, cx - rr - pad, cy - rr - pad, bmp);
    }

    private static Bitmap garland;

    /**
     * The garland draped along the top of the screen: big swags of gold and red tinsel with a string of lights hung just under
     * them. Drawn once for the screen width and then only stamped.
     */
    static void garland(Canvas c, int w, float d) {
        if (w <= 0) return;
        sync();
        if (garland == null || garland.getWidth() != w) {
            int h = Math.round(70f * d);
            Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            Canvas bc = new Canvas(b);
            Random r = new Random(w);
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setStrokeCap(Paint.Cap.ROUND);
            int swags = Math.max(3, Math.round(w / (300f * d)));
            float sw = w / (float) swags;
            float sag = 22f * d;
            // two tinsel ropes (Christmas: red behind gold; New Year: silver behind gold), each swag pinned at the very top of the screen
            int[][] ropes = {tinsels == TINSEL_NY ? tinsels[1] : tinsels[2], tinsels[0]};
            for (int rope = 0; rope < ropes.length; rope++) {
                float drop = rope == 0 ? sag * 1.15f : sag;
                int steps = Math.round(w / (1.6f * d));
                for (int i = 0; i <= steps; i++) {
                    float x = w * i / (float) steps;
                    float u = (x % sw) / sw;
                    float y = 2f * d + (float) Math.sin(u * Math.PI) * drop;
                    strands(bc, p, r, x, y, ropes[rope][0], ropes[rope][1], d, 1.35f);
                }
            }
            garland = b;
            // the lights hang a little lower, in their own swags offset by half a swag (drawn live: they twinkle)
            garlandLights.reset();
            garlandLights.moveTo(0f, 6f * d + sag * 0.9f);
            for (int i = 0; i <= swags; i++) {
                float x0 = (i - 0.5f) * sw;
                garlandLights.quadTo(x0 + sw / 2f, 6f * d + sag * 2.6f, x0 + sw, 6f * d + sag * 0.6f);
            }
        }
        c.drawBitmap(garland, 0f, 0f, bmp);
        ensureGlows(d);
        string(c, garlandLights, 30f * d, d);
    }

    private static final Path garlandLights = new Path();

    /** How long each twinkle step lasts. */
    private static final long TWINKLE_MS = 700;
    private static final List<WeakReference<Object>> twinklers = new ArrayList<>();
    private static final android.os.Handler ui = new android.os.Handler(android.os.Looper.getMainLooper());
    private static boolean ticking;

    /**
     * Keep [target] (a View, or a Drawable in an overlay) redrawn as the lights twinkle; call it from the code that draws its
     * lights. The step is skipped just after a remote press (no press frame pays for it), under the screensaver and while the
     * player is open.
     */
    static void twinkle(Object target) {
        for (WeakReference<Object> w : twinklers) if (w.get() == target) return;
        twinklers.add(new WeakReference<>(target));
        if (!ticking) {
            ticking = true;
            ui.postDelayed(TICK, TWINKLE_MS);
        }
    }

    private static final Runnable TICK = new Runnable() {
        @Override
        public void run() {
            for (int i = twinklers.size() - 1; i >= 0; i--) if (twinklers.get(i).get() == null) twinklers.remove(i);
            if (!NativeTheme.lights || twinklers.isEmpty()) {
                twinklers.clear();
                ticking = false;
                return;
            }
            boolean quiet = android.os.SystemClock.uptimeMillis() - NativeSnowView.lastKey >= 450
                && !NativeScreensaver.INSTANCE.isShowing() && !PlayerBridge.get().isPlayerForeground();
            if (quiet && !NativeMotion.reduce) {
                for (WeakReference<Object> w : twinklers) {
                    Object o = w.get();
                    if (o instanceof android.view.View) {
                        android.view.View v = (android.view.View) o;
                        if (v.isShown()) v.invalidate();
                    } else if (o instanceof android.graphics.drawable.Drawable) {
                        ((android.graphics.drawable.Drawable) o).invalidateSelf();
                    }
                }
            }
            ui.postDelayed(this, TWINKLE_MS);
        }
    };

    private static int shade(int c, float k) {
        return Color.rgb(Math.min(255, Math.round(Color.red(c) * k)), Math.min(255, Math.round(Color.green(c) * k)),
            Math.min(255, Math.round(Color.blue(c) * k)));
    }

    /**
     * A string of fairy lights from (x0, y0) to (x1, y1), hung in swags about [swag] pixels long that dip [sag] pixels to
     * the side of the line (down for a level string); a bulb every [gap] pixels along the wire.
     */
    static void lights(Canvas c, float x0, float y0, float x1, float y1, float swag, float sag, float gap, float density) {
        sync();
        ensureGlows(density);
        float dx = x1 - x0;
        float dy = y1 - y0;
        float len = (float) Math.hypot(dx, dy);
        if (len < 1f) return;
        // The side the wire droops to: below a level string, to the right of an upright one.
        float nx = -dy / len;
        float ny = dx / len;
        if (ny < 0 || (Math.abs(ny) < 0.01f && nx < 0)) { nx = -nx; ny = -ny; }
        int swags = Math.max(1, Math.round(len / swag));
        path.reset();
        path.moveTo(x0, y0);
        for (int i = 0; i < swags; i++) {
            float a = i / (float) swags;
            float b = (i + 1) / (float) swags;
            float mx = x0 + dx * (a + b) / 2f + nx * sag * 2f;
            float my = y0 + dy * (a + b) / 2f + ny * sag * 2f;
            path.quadTo(mx, my, x0 + dx * b, y0 + dy * b);
        }
        string(c, path, gap, density);
    }

    /** Fairy lights all the way round a rounded box (the open side menu, a context menu). */
    static void around(Canvas c, android.graphics.RectF box, float radius, float gap, float density) {
        sync();
        ensureGlows(density);
        path.reset();
        path.addRoundRect(box, radius, radius, Path.Direction.CW);
        string(c, path, gap, density);
    }

    /** The wire along [p] and a bulb every [gap] pixels on it. */
    private static void string(Canvas c, Path p, float gap, float density) {
        wire.setStyle(Paint.Style.STROKE);
        wire.setStrokeWidth(Math.max(1f, 1.1f * density));
        wire.setColor(0xCC1E2B22);
        c.drawPath(p, wire);
        PathMeasure m = new PathMeasure(p, false);
        float total = m.getLength();
        int n = 0;
        int phase = (int) ((android.os.SystemClock.uptimeMillis() / TWINKLE_MS) % 3);
        for (float at = gap / 2f; at < total; at += gap, n++) {
            m.getPosTan(at, pos, null);
            int k = n % bulbs.length;
            boolean dim = (n + phase) % 3 == 0; // every third bulb rests, and the gap rolls along the string
            Bitmap g = glows[k];
            if (!dim) c.drawBitmap(g, pos[0] - g.getWidth() / 2f, pos[1] + 2.5f * density - g.getHeight() / 2f, bmp);
            bulb.setColor(0xFF2A2F2C);
            c.drawRect(pos[0] - 1.3f * density, pos[1] - 0.6f * density, pos[0] + 1.3f * density, pos[1] + 1.4f * density, bulb);
            bulb.setColor(dim ? shade(bulbs[k], 0.45f) : bulbs[k]);
            c.drawOval(pos[0] - 1.9f * density, pos[1] + 0.8f * density, pos[0] + 1.9f * density, pos[1] + 5.4f * density, bulb);
        }
    }

    private static void ensureGlows(float d) {
        if (glows[0] != null && glowDensity == d) return;
        glowDensity = d;
        int size = Math.round(18f * d);
        for (int i = 0; i < bulbs.length; i++) {
            Bitmap b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            int col = bulbs[i];
            p.setShader(new RadialGradient(size / 2f, size / 2f, size / 2f,
                new int[] {(0x90 << 24) | (col & 0xFFFFFF), (0x30 << 24) | (col & 0xFFFFFF), col & 0xFFFFFF},
                new float[] {0f, 0.45f, 1f}, Shader.TileMode.CLAMP));
            new Canvas(b).drawCircle(size / 2f, size / 2f, size / 2f, p);
            glows[i] = b;
        }
    }
}
