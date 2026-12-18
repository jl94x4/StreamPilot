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
 * A seasonal theme's sky, behind Home and the title pages (over the backdrop, under the copy and rows, like the snow): the
 * theme's bunting hung across the top right of the picture, its moving pieces ([Spec]) and, for New Year and Bonfire Night,
 * fireworks bursting across the upper part of the screen (New Year: every few bursts one writes the year in gold sparks).
 * New Year: confetti; Halloween: bats; Bonfire Night: rising embers; Valentine's: drifting hearts; Easter: blossom and eggs; St Patrick's: shamrocks; Lunar New Year: gold and red confetti with fireworks; Summer: bubbles.
 * On "No moving effects" (NativeTheme.motion off) only the bunting is drawn.
 *
 * Kept cheap for the Fire TV the same way as [NativeSnowView]: it redraws only itself, at about 30 frames a second, holds
 * still for a moment after every remote press, and stops under Reduce motion, in Browse, under the screensaver and while
 * the player is open. The bunting and the burst glow are drawn once into bitmaps and stamped.
 */
final class NativeFireworksView extends View {
    private static final long FRAME_MS = 33;
    private static final long HOLD_AFTER_KEY_MS = 450;
    private static final int CONFETTI = 48; // the most pieces any theme uses
    private static final int SPARKS = 64;

    /** What one theme puts in the sky. */
    private static final class Spec {
        final String banner;  // null: HAPPY NEW YEAR <year>
        final char end;       // the pennant at each end of the bunting
        final int[] flags, ink;
        final boolean bursts, yearBursts;
        final int[] sparks;
        final String pieces;  // confetti, bats, embers, hearts, blossom
        final int count;
        final int[] colours;
        Spec(String banner, char end, int[] flags, int[] ink, boolean bursts, boolean yearBursts, int[] sparks, String pieces, int count, int[] colours) {
            this.banner = banner; this.end = end; this.flags = flags; this.ink = ink; this.bursts = bursts; this.yearBursts = yearBursts;
            this.sparks = sparks; this.pieces = pieces; this.count = Math.min(CONFETTI, count); this.colours = colours;
        }
    }

    private static Spec specFor(String key) {
        switch (key) {
            case "halloween":
                return new Spec("HAPPY HALLOWEEN", '✦', new int[] {0xFFF07A1A, 0xFF17101F, 0xFF7B3FBF}, new int[] {0xFF17101F, 0xFFFF9A3C, 0xFFF4E9FF},
                    false, false, null, "bats", 7, new int[] {0xF0140C1C});
            case "bonfire":
                return new Spec("BONFIRE NIGHT", '✦', new int[] {0xFFE0641F, 0xFF1C1A22, 0xFFE8B830}, new int[] {0xFF1C1A22, 0xFFFFB25A, 0xFF1C1A22},
                    true, false, new int[] {0xFFFFC93C, 0xFFFF8A1F, 0xFFFF4B2B, 0xFFF2F5FF, 0xFF8BEA4A, 0xFFE6E8EC},
                    "embers", 42, new int[] {0xFFFF8A1F, 0xFFFFB627, 0xFFFF5A2A, 0xFFFFD36A});
            case "valentines":
                return new Spec("HAPPY VALENTINE'S", '♥', new int[] {0xFFE8559A, 0xFFFFF1F5, 0xFFC8102E}, new int[] {0xFFFFFFFF, 0xFFC8102E, 0xFFFFFFFF},
                    false, false, null, "hearts", 26, new int[] {0xFFFF6FAE, 0xFFFF3B5C, 0xFFFFB3CF, 0xFFE8559A, 0xFFFFFFFF});
            case "easter":
                return new Spec("HAPPY EASTER", '✿', new int[] {0xFFF2D96B, 0xFFF2A7C3, 0xFF8FD9B6, 0xFFB9A3E8, 0xFFA8D8FF},
                    new int[] {0xFF3A2F4F, 0xFF3A2F4F, 0xFF3A2F4F, 0xFF3A2F4F, 0xFF3A2F4F},
                    false, false, null, "blossom", 34, new int[] {0xFFFFE98A, 0xFFFFC2D8, 0xFFB5F2D5, 0xFFD9C9FF, 0xFFFFFFFF, 0xFFBFE3FF});
            case "stpatricks":
                return new Spec("ST PATRICK'S DAY", '♣', new int[] {0xFF2FA85A, 0xFFF2F5EE, 0xFFE8B830}, new int[] {0xFFFFFFFF, 0xFF1B7F45, 0xFF1B3A22},
                    false, false, null, "clover", 26, new int[] {0xFF3FBF6A, 0xFF2FA85A, 0xFF7FE0A0, 0xFFE8B830, 0xFFFFE08A});
            case "lunar":
                return new Spec("HAPPY LUNAR NEW YEAR", '✦', new int[] {0xFFD6212E, 0xFFE8B830, 0xFFB3121F}, new int[] {0xFFFFE9A6, 0xFF7A1018, 0xFFFFE9A6},
                    true, false, new int[] {0xFFFFC93C, 0xFFFF3B3B, 0xFFFFE3A3, 0xFFFF8A1F, 0xFFF2F5FF, 0xFFE8B830},
                    "confetti", 30, new int[] {0xFFE8B830, 0xFFD6212E, 0xFFFFE08A, 0xFFFF5A4A, 0xFFFFC93C});
            case "summer":
                return new Spec("HELLO SUMMER", '✦', new int[] {0xFFFF6F61, 0xFFFFD23F, 0xFF2EC4B6, 0xFF4DA8FF},
                    new int[] {0xFFFFFFFF, 0xFF5A4300, 0xFFFFFFFF, 0xFFFFFFFF},
                    false, false, null, "bubbles", 24, new int[] {0xFFFFFFFF, 0xFFBFEFFF, 0xFFA6F2EA, 0xFFFFF0A8});
            case "diwali":
                return new Spec("HAPPY DIWALI", '✦', new int[] {0xFFF59E0B, 0xFFD6336C, 0xFFE8590C, 0xFFE8B830}, new int[] {0xFF3A1A04, 0xFFFFFFFF, 0xFFFFFFFF, 0xFF3A1A04},
                    true, false, new int[] {0xFFFFC93C, 0xFFFF8A1F, 0xFFFF5C9D, 0xFFFFE3A3, 0xFFE040A0, 0xFFF2F5FF},
                    "embers", 46, new int[] {0xFFFFC857, 0xFFFF8A1F, 0xFFFF5C9D, 0xFFFFE08A});
            case "eid":
                return new Spec("EID MUBARAK", '✦', new int[] {0xFF1F9D6B, 0xFFE8B830, 0xFFF2F5FF}, new int[] {0xFFFFFFFF, 0xFF3A2E00, 0xFF0E3B2A},
                    false, false, null, "stars", 22, new int[] {0xFFFFE08A, 0xFFFFFFFF, 0xFF9DF0C8, 0xFFE8B830});
            case "hanukkah":
                return new Spec("HAPPY HANUKKAH", '✦', new int[] {0xFF2F6FD6, 0xFFF2F5FF, 0xFFC9CED6}, new int[] {0xFFFFFFFF, 0xFF1B2F5C, 0xFF1B2F5C},
                    false, false, null, "stars", 24, new int[] {0xFFFFFFFF, 0xFFBFDFFF, 0xFF7FB2F0, 0xFFE8EEF7});
            case "birthday":
                return new Spec("HAPPY BIRTHDAY", '✦', new int[] {0xFFFF5FA2, 0xFFFFD23F, 0xFF2EC4B6, 0xFFA98BFF}, new int[] {0xFFFFFFFF, 0xFF5A4300, 0xFFFFFFFF, 0xFFFFFFFF},
                    true, false, new int[] {0xFFFFC93C, 0xFFFF5FA2, 0xFF3FE0D0, 0xFFA98BFF, 0xFFFFFFFF, 0xFFFF8A1F},
                    "confetti", 44, new int[] {0xFFFF5FA2, 0xFFFFD23F, 0xFF2EC4B6, 0xFFA98BFF, 0xFFFFFFFF, 0xFFFF8A1F});
            default: // newyear
                return new Spec(null, '✦', new int[] {0xFFE8B830, 0xFF151C33, 0xFFD5DAE3}, new int[] {0xFF151C33, 0xFFFFD36A, 0xFF151C33},
                    true, true, new int[] {0xFFFFC93C, 0xFFF2F5FF, 0xFFFF5FA2, 0xFF3FE0D0, 0xFFA98BFF, 0xFFFFE3A3},
                    "confetti", 40, new int[] {0xFFFFC93C, 0xFFE8EEF7, 0xFFFF5FA2, 0xFF3FE0D0, 0xFFA98BFF, 0xFFFFFFFF, 0xFFE2C48E});
        }
    }

    private Spec spec = specFor("newyear");
    private String specFor = "";

    /** The spec of the theme on now; the pieces start again when it changes. */
    private Spec spec() {
        String k = NativeTheme.key;
        if (!k.equals(specFor)) {
            specFor = k;
            spec = specFor(k);
            seeded = false;
            bursts.clear();
            bunting = null;
        }
        return spec;
    }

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
    private final float[] cw = new float[CONFETTI], ch = new float[CONFETTI], cvx = new float[CONFETTI];
    private final int[] ccol = new int[CONFETTI];
    private final Path heart = new Path(), batPath = new Path();

    // Halloween's spiders: the first ones crawl over the picture, the rest drop and climb on threads from the top edge
    private static final int SPIDERS = 5, CRAWLERS = 3;
    private final float[] sx = new float[SPIDERS], sy = new float[SPIDERS], sHead = new float[SPIDERS], sSpeed = new float[SPIDERS];
    private final float[] sStride = new float[SPIDERS], sPause = new float[SPIDERS], sTurn = new float[SPIDERS], sSize = new float[SPIDERS];

    private void placeSpider(int i, int w, int h, boolean first) {
        sSize[i] = (i < CRAWLERS ? 15f + random.nextFloat() * 9f : 12f + random.nextFloat() * 5f) * d;
        sStride[i] = random.nextFloat() * 6.283f;
        sPause[i] = 0f;
        if (i < CRAWLERS) {
            // in from a side edge, heading roughly across, anywhere below the bunting
            boolean right = random.nextBoolean();
            sx[i] = first ? random.nextFloat() * w : (right ? -sSize[i] * 2f : w + sSize[i] * 2f);
            sy[i] = h * (0.25f + random.nextFloat() * 0.65f);
            sHead[i] = (right ? 0f : 180f) + (random.nextFloat() - 0.5f) * 50f;
            sSpeed[i] = (22f + random.nextFloat() * 26f) * d;
        } else {
            sx[i] = w * (0.12f + random.nextFloat() * 0.8f);
            sy[i] = first ? h * (0.1f + random.nextFloat() * 0.3f) : -sSize[i];
            sHead[i] = 90f;
            sSpeed[i] = (18f + random.nextFloat() * 18f) * d; // + going down, - climbing back up
            sTurn[i] = h * (0.18f + random.nextFloat() * 0.3f); // how far down it drops
        }
    }

    private void stepSpiders(float dt, int w, int h) {
        for (int i = 0; i < SPIDERS; i++) {
            if (i < CRAWLERS) {
                if (sPause[i] > 0f) { sPause[i] -= dt; continue; } // spiders stop dead now and then
                if (random.nextFloat() < dt * 0.25f) { sPause[i] = 0.4f + random.nextFloat() * 1.3f; continue; }
                sTurn[i] += (random.nextFloat() - 0.5f) * 220f * dt; // a wandering turn
                sTurn[i] *= 1f - 1.5f * dt;
                sHead[i] += sTurn[i] * dt;
                double a = Math.toRadians(sHead[i]);
                sx[i] += (float) Math.cos(a) * sSpeed[i] * dt;
                sy[i] += (float) Math.sin(a) * sSpeed[i] * dt;
                sStride[i] += dt * sSpeed[i] / Math.max(1f, sSize[i]) * 3.2f;
                if (sy[i] < h * 0.2f) sHead[i] += 90f * dt; else if (sy[i] > h * 0.95f) sHead[i] -= 90f * dt;
                if (sx[i] < -sSize[i] * 3f || sx[i] > w + sSize[i] * 3f) placeSpider(i, w, h, false);
            } else {
                sy[i] += sSpeed[i] * dt;
                sStride[i] += dt * 1.5f;
                if (sSpeed[i] > 0f && sy[i] > sTurn[i]) { sSpeed[i] = -sSpeed[i] * 0.7f; }
                if (sSpeed[i] < 0f && sy[i] < -sSize[i] * 2f) placeSpider(i, w, h, false);
            }
        }
    }

    private void drawSpiders(Canvas canvas) {
        for (int i = 0; i < SPIDERS; i++) {
            if (i >= CRAWLERS) {
                line.setStrokeWidth(Math.max(1f, 0.8f * d));
                line.setColor(0xB0E4E6EE);
                canvas.drawLine(sx[i], 0f, sx[i], sy[i] - sSize[i] * 0.6f, line);
                ChristmasDecor.spider(canvas, sx[i], sy[i], sSize[i], 90f, (float) Math.sin(sStride[i]) * 0.6f, d);
            } else {
                ChristmasDecor.spider(canvas, sx[i], sy[i], sSize[i], sHead[i], sPause[i] > 0f ? 0f : sStride[i], d);
            }
        }
    }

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

    /** Piece [i] placed fresh: [first] scatters it anywhere on screen (the sky is already full when it appears). */
    private void place(int i, int w, int h, boolean first) {
        Spec sp = spec;
        float depth = random.nextFloat();
        int c = sp.colours[random.nextInt(sp.colours.length)];
        cphase[i] = random.nextFloat() * 6.283f;
        crot[i] = random.nextFloat() * 360f;
        cspin[i] = (random.nextBoolean() ? 1 : -1) * (90f + random.nextFloat() * 240f);
        cvx[i] = 0f;
        switch (sp.pieces) {
            case "bats": {
                // across the upper half, either way, flapping and bobbing
                boolean right = random.nextBoolean();
                cw[i] = (26f + depth * 26f) * d;
                ch[i] = cw[i] * 0.5f;
                cvx[i] = (right ? 1 : -1) * (55f + depth * 70f) * d;
                cx[i] = first ? random.nextFloat() * w : (right ? -cw[i] - random.nextFloat() * w * 0.6f : w + cw[i] + random.nextFloat() * w * 0.6f);
                cy[i] = h * (0.07f + random.nextFloat() * 0.42f);
                csway[i] = (6f + random.nextFloat() * 12f) * d;
                cspin[i] = 7f + random.nextFloat() * 5f; // wing beats a second (x 2 pi)
                ccol[i] = c;
                return;
            }
            case "embers": {
                // sparks off the bonfire: rising from the bottom edge, flickering out on the way up
                cw[i] = (1.4f + depth * 2.2f) * d;
                ch[i] = h * (0.25f + random.nextFloat() * 0.45f); // where it burns out
                cx[i] = random.nextFloat() * w;
                cy[i] = first ? h * (0.3f + random.nextFloat() * 0.7f) : h + random.nextFloat() * 40f * d;
                cvy[i] = -(32f + depth * 60f) * d;
                csway[i] = (10f + random.nextFloat() * 22f) * d;
                ccol[i] = c;
                return;
            }
            case "bubbles": {
                // drifting up from the bottom edge, wobbling, translucent
                cw[i] = (6f + depth * 12f) * d;
                ch[i] = cw[i];
                cvy[i] = -(14f + depth * 26f) * d;
                csway[i] = (8f + random.nextFloat() * 16f) * d;
                cx[i] = random.nextFloat() * w;
                cy[i] = first ? random.nextFloat() * h : h + cw[i] + random.nextFloat() * 40f * d;
                ccol[i] = ((90 + Math.round(depth * 100f)) << 24) | (c & 0xFFFFFF);
                return;
            }
            case "stars":
                cw[i] = (9f + depth * 9f) * d;
                ch[i] = cw[i];
                cvy[i] = (12f + depth * 22f) * d;
                csway[i] = (10f + random.nextFloat() * 18f) * d;
                break;
            case "clover":
                cw[i] = (12f + depth * 10f) * d;
                ch[i] = cw[i];
                cvy[i] = (16f + depth * 26f) * d;
                csway[i] = (12f + random.nextFloat() * 22f) * d;
                break;
            case "hearts":
                cw[i] = (14f + depth * 12f) * d;
                ch[i] = cw[i];
                cvy[i] = (16f + depth * 26f) * d;
                csway[i] = (12f + random.nextFloat() * 22f) * d;
                break;
            case "blossom":
                cw[i] = (9f + depth * 7f) * d;
                ch[i] = cw[i] * (1.3f + random.nextFloat() * 0.4f);
                cvy[i] = (18f + depth * 28f) * d;
                csway[i] = (14f + random.nextFloat() * 22f) * d;
                if (i % 7 == 0) { cw[i] *= 1.25f; ch[i] = cw[i] * 1.32f; cspin[i] = 0f; } // an egg
                break;
            default: // confetti
                cw[i] = (5f + depth * 5f) * d;
                ch[i] = cw[i] * (1.6f + random.nextFloat() * 0.8f);
                cvy[i] = (26f + depth * 46f) * d;
                csway[i] = (8f + random.nextFloat() * 18f) * d;
                break;
        }
        cx[i] = random.nextFloat() * w;
        cy[i] = first ? random.nextFloat() * h : -ch[i] - random.nextFloat() * 50f * d;
        ccol[i] = ((150 + Math.round(depth * 105f)) << 24) | (c & 0xFFFFFF);
    }

    // ----- fireworks ------------------------------------------------------------------------

    private void launch(int w, int h) {
        Burst b = new Burst();
        count++;
        b.year = spec.yearBursts && count % 4 == 0 && yearShape != null && !anyYear();
        // the sky: the upper part of the picture, clear of the far edges (a year burst nearer the middle, where it reads)
        b.x = b.year ? w * (0.45f + random.nextFloat() * 0.25f) : w * (0.08f + random.nextFloat() * 0.84f);
        b.y = b.year ? h * (0.20f + random.nextFloat() * 0.08f) : h * (0.10f + random.nextFloat() * 0.30f);
        b.startY = b.y + (120f + random.nextFloat() * 80f) * d;
        b.rise = 0.55f + random.nextFloat() * 0.2f;
        b.colour = b.year ? spec.sparks[0] : spec.sparks[random.nextInt(spec.sparks.length)];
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
        Spec sp = spec();
        if (!seeded) {
            for (int i = 0; i < sp.count; i++) place(i, w, h, true);
            if ("bats".equals(sp.pieces)) for (int i = 0; i < SPIDERS; i++) placeSpider(i, w, h, true);
            seeded = true;
        }
        if ("bats".equals(sp.pieces)) stepSpiders(dt, w, h);
        for (int i = 0; i < sp.count; i++) {
            switch (sp.pieces) {
                case "bats":
                    cx[i] += cvx[i] * dt;
                    cphase[i] += dt * cspin[i] * 6.283f;
                    if (cvx[i] > 0 ? cx[i] - cw[i] > w : cx[i] + cw[i] < 0) place(i, w, h, false);
                    break;
                case "embers":
                    cy[i] += cvy[i] * dt;
                    cphase[i] += dt * 2.2f;
                    if (cy[i] < ch[i]) place(i, w, h, false);
                    break;
                case "bubbles":
                    cy[i] += cvy[i] * dt;
                    cphase[i] += dt * 1.3f;
                    if (cy[i] + ch[i] < 0) place(i, w, h, false);
                    break;
                default:
                    cy[i] += cvy[i] * dt;
                    cphase[i] += dt * 1.4f;
                    crot[i] += cspin[i] * dt;
                    if (cy[i] - ch[i] > h) place(i, w, h, false);
                    break;
            }
        }
        untilNext -= dt;
        if (sp.bursts && untilNext <= 0f && bursts.size() < 3) {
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
        Spec sp = spec();
        String text = sp.banner != null ? sp.banner : "HAPPY NEW YEAR " + NativeTheme.celebratedYear();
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
        int[] flags = sp.flags, ink = sp.ink;
        float[] pos = new float[2];
        for (int i = 0; i < slots; i++) {
            m.getPosTan(gap * (i + 1), pos, null);
            char ch = i == 0 || i == slots - 1 ? sp.end : text.charAt(i - 1);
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
        if (!seeded || !NativeTheme.motion) return;
        ensureGlow();
        for (Burst b : bursts) drawBurst(canvas, b);
        paint.setStyle(Paint.Style.FILL);
        Spec sp = spec;
        if ("bats".equals(sp.pieces)) drawSpiders(canvas);
        for (int i = 0; i < sp.count; i++) {
            switch (sp.pieces) {
                case "bats": drawBat(canvas, i); break;
                case "embers": drawEmber(canvas, i); break;
                case "hearts": drawHeart(canvas, i); break;
                case "blossom": drawBlossom(canvas, i); break;
                case "clover": drawClover(canvas, i); break;
                case "stars": drawStar(canvas, i); break;
                case "bubbles": drawBubble(canvas, i); break;
                default: drawConfetti(canvas, i); break;
            }
        }
    }

    private void drawConfetti(Canvas canvas, int i) {
        canvas.save();
        canvas.translate(cx[i] + (float) Math.sin(cphase[i]) * csway[i], cy[i]);
        canvas.rotate(crot[i]);
        // a piece seen turning: its width follows the spin, so it flickers like paper
        float flip = Math.abs((float) Math.cos(Math.toRadians(crot[i] * 1.7f)));
        paint.setColor(ccol[i]);
        canvas.drawRect(-cw[i] * flip / 2f, -ch[i] / 2f, cw[i] * flip / 2f, ch[i] / 2f, paint);
        canvas.restore();
    }

    /** A bat seen from below: body, two scalloped wings beating up and down, a thin orange rim so it shows on dark pictures. */
    private void drawBat(Canvas canvas, int i) {
        float s = cw[i] / 2f; // half the wingspan
        float beat = (float) Math.sin(cphase[i]);
        float tipY = -beat * s * 0.55f, elbowY = -beat * s * 0.3f;
        Path p = batPath;
        p.reset();
        p.moveTo(0f, -s * 0.18f);
        // right wing: shoulder, up / down to the tip, back along three scallops
        p.quadTo(s * 0.35f, elbowY - s * 0.25f, s, tipY);
        p.quadTo(s * 0.82f, tipY + s * 0.22f, s * 0.66f, elbowY + s * 0.16f);
        p.quadTo(s * 0.52f, elbowY + s * 0.02f, s * 0.38f, s * 0.14f);
        p.quadTo(s * 0.26f, s * 0.02f, s * 0.12f, s * 0.2f);
        p.lineTo(0f, s * 0.3f);
        // left wing, mirrored
        p.lineTo(-s * 0.12f, s * 0.2f);
        p.quadTo(-s * 0.26f, s * 0.02f, -s * 0.38f, s * 0.14f);
        p.quadTo(-s * 0.52f, elbowY + s * 0.02f, -s * 0.66f, elbowY + s * 0.16f);
        p.quadTo(-s * 0.82f, tipY + s * 0.22f, -s, tipY);
        p.quadTo(-s * 0.35f, elbowY - s * 0.25f, 0f, -s * 0.18f);
        p.close();
        canvas.save();
        canvas.translate(cx[i], cy[i] + (float) Math.sin(cphase[i] * 0.12f) * csway[i]);
        if (cvx[i] < 0) canvas.scale(-1f, 1f);
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeWidth(1.6f * d);
        line.setColor(0x88FF8A1F);
        canvas.drawPath(p, line);
        line.setStyle(Paint.Style.FILL_AND_STROKE);
        paint.setColor(ccol[i]);
        canvas.drawPath(p, paint);
        // ears
        canvas.drawCircle(0f, -s * 0.12f, s * 0.13f, paint);
        line.setStyle(Paint.Style.STROKE);
        canvas.restore();
    }

    /** An ember: a hot core in a soft glow, flickering, dimming as it nears the height where it burns out. */
    private void drawEmber(Canvas canvas, int i) {
        float h = getHeight();
        float life = Math.max(0f, Math.min(1f, (cy[i] - ch[i]) / Math.max(1f, h - ch[i])));
        float flick = 0.65f + 0.35f * (float) Math.sin(cphase[i] * 5f);
        int a = Math.round(255 * life * flick);
        float x = cx[i] + (float) Math.sin(cphase[i]) * csway[i];
        paint.setColor((Math.round(a * 0.22f) << 24) | (ccol[i] & 0xFFFFFF));
        canvas.drawCircle(x, cy[i], cw[i] * 3.2f, paint);
        paint.setColor((a << 24) | (ccol[i] & 0xFFFFFF));
        canvas.drawCircle(x, cy[i], cw[i], paint);
    }

    /** A heart drifting down, swaying and tilting gently. */
    private void drawHeart(Canvas canvas, int i) {
        if (heart.isEmpty()) {
            // unit heart (about 1 wide), point down, centred on (0, 0)
            heart.moveTo(0f, 0.42f);
            heart.cubicTo(-0.62f, 0.02f, -0.5f, -0.48f, -0.24f, -0.46f);
            heart.cubicTo(-0.1f, -0.45f, -0.02f, -0.36f, 0f, -0.25f);
            heart.cubicTo(0.02f, -0.36f, 0.1f, -0.45f, 0.24f, -0.46f);
            heart.cubicTo(0.5f, -0.48f, 0.62f, 0.02f, 0f, 0.42f);
            heart.close();
        }
        canvas.save();
        canvas.translate(cx[i] + (float) Math.sin(cphase[i]) * csway[i], cy[i]);
        canvas.rotate((float) Math.sin(cphase[i] * 0.8f) * 18f);
        canvas.scale(cw[i], cw[i]);
        paint.setColor(ccol[i]);
        canvas.drawPath(heart, paint);
        canvas.restore();
    }

    /** A shamrock turning as it falls: three round leaves and a stem. */
    private void drawClover(Canvas canvas, int i) {
        canvas.save();
        canvas.translate(cx[i] + (float) Math.sin(cphase[i]) * csway[i], cy[i]);
        canvas.rotate((float) Math.sin(cphase[i] * 0.6f) * 40f + crot[i] * 0.15f);
        float s = cw[i], r = 0.27f * s;
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(ccol[i]);
        canvas.drawCircle(0f, -0.2f * s, r, paint);
        canvas.drawCircle(-0.22f * s, 0.07f * s, r, paint);
        canvas.drawCircle(0.22f * s, 0.07f * s, r, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeWidth(Math.max(1f, 0.09f * s));
        canvas.drawLine(0f, 0.02f * s, 0.06f * s, 0.55f * s, paint);
        paint.setStyle(Paint.Style.FILL);
        canvas.restore();
    }

    /** A twinkling four-point star falling slowly (a crescent every fourth piece). */
    private void drawStar(Canvas canvas, int i) {
        canvas.save();
        canvas.translate(cx[i] + (float) Math.sin(cphase[i]) * csway[i], cy[i]);
        float s = cw[i];
        float tw = 0.65f + 0.35f * (float) Math.sin(cphase[i] * 2.4f);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor((ccol[i] & 0x00FFFFFF) | (Math.round((ccol[i] >>> 24) * tw) << 24));
        if (i % 4 == 0) {
            canvas.rotate(-25f);
            starPath.reset();
            starPath.addCircle(0f, 0f, s * 0.5f, Path.Direction.CW);
            bitePath.reset();
            bitePath.addCircle(s * 0.22f, -s * 0.06f, s * 0.42f, Path.Direction.CW);
            starPath.op(bitePath, Path.Op.DIFFERENCE);
            canvas.drawPath(starPath, paint);
        } else {
            starPath.reset();
            float r = s * 0.5f, q = s * 0.13f;
            starPath.moveTo(0f, -r); starPath.lineTo(q, -q); starPath.lineTo(r, 0f); starPath.lineTo(q, q);
            starPath.lineTo(0f, r); starPath.lineTo(-q, q); starPath.lineTo(-r, 0f); starPath.lineTo(-q, -q);
            starPath.close();
            canvas.drawPath(starPath, paint);
        }
        canvas.restore();
    }
    private final Path starPath = new Path(), bitePath = new Path();

    /** A soap bubble drifting up: a faint disc, a brighter rim and a shine. */
    private void drawBubble(Canvas canvas, int i) {
        float x = cx[i] + (float) Math.sin(cphase[i]) * csway[i];
        int a = ccol[i] >>> 24;
        paint.setStyle(Paint.Style.FILL);
        paint.setColor((Math.round(a * 0.3f) << 24) | (ccol[i] & 0xFFFFFF));
        canvas.drawCircle(x, cy[i], cw[i], paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Math.max(1f, 0.9f * d));
        paint.setColor((Math.min(255, a + 60) << 24) | (ccol[i] & 0xFFFFFF));
        canvas.drawCircle(x, cy[i], cw[i], paint);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0x99FFFFFF);
        canvas.drawCircle(x - cw[i] * 0.35f, cy[i] - cw[i] * 0.35f, Math.max(1f, cw[i] * 0.16f), paint);
    }

    /** A blossom petal turning as it falls; every seventh piece is a small striped egg. */
    private void drawBlossom(Canvas canvas, int i) {
        canvas.save();
        canvas.translate(cx[i] + (float) Math.sin(cphase[i]) * csway[i], cy[i]);
        paint.setColor(ccol[i]);
        if (cspin[i] == 0f) {
            canvas.rotate((float) Math.sin(cphase[i] * 0.7f) * 14f);
            float rw = cw[i] / 2f, rh = ch[i] / 2f;
            android.graphics.RectF egg = new android.graphics.RectF(-rw, -rh, rw, rh);
            canvas.drawOval(egg, paint);
            paint.setColor(0xAAFFFFFF);
            canvas.save();
            canvas.clipPath(eggClip(egg));
            canvas.drawRect(-rw, -rh * 0.12f, rw, rh * 0.14f, paint);
            canvas.restore();
        } else {
            canvas.rotate(crot[i]);
            float flip = 0.35f + 0.65f * Math.abs((float) Math.cos(Math.toRadians(crot[i] * 1.3f)));
            android.graphics.RectF petal = new android.graphics.RectF(-cw[i] * flip / 2f, -ch[i] / 2f, cw[i] * flip / 2f, ch[i] / 2f);
            canvas.drawOval(petal, paint);
        }
        canvas.restore();
    }

    private final Path eggPath = new Path();

    private Path eggClip(android.graphics.RectF egg) {
        eggPath.reset();
        eggPath.addOval(egg, Path.Direction.CW);
        return eggPath;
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
        NativeGarlandView.sky(this);
        if (NativeMotion.reduce) return;
        ensureYearShape();
        if (!NativeTheme.motion) { invalidate(); return; } // the bunting only: drawn once, nothing to tick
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
