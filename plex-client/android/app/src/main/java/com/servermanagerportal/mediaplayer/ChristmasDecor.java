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

    /** Halloween: pumpkin orange, witch purple, slime green, cobweb grey; bulbs orange, purple, green, candle yellow, ember red. */
    private static final int[][] TINSEL_HW = {
        {0xFFF07A1A, 0xFFFFC08A}, {0xFF7B3FBF, 0xFFC9A6F2}, {0xFF7FCF3A, 0xFFC8F59E}, {0xFF5A5A66, 0xFFC4C4D0},
    };
    private static final int[] BULBS_HW = {0xFFFF8A1F, 0xFFA45CFF, 0xFF8BEA4A, 0xFFFFD36A, 0xFFFF5A2A};
    /** Bonfire Night: copper, gold, flame, smoke silver; bulbs warm white, orange, amber, red, gold. */
    private static final int[][] TINSEL_BF = {
        {0xFFC46A2B, 0xFFFFC79A}, {0xFFE8B830, 0xFFFFE9A6}, {0xFFD9481F, 0xFFFF9A7A}, {0xFF9EA3AD, 0xFFE6E8EC},
    };
    private static final int[] BULBS_BF = {0xFFFFF1C9, 0xFFFF8A1F, 0xFFFFB627, 0xFFFF4B2B, 0xFFFFC93C};
    /** Valentine's: pink, red, rose gold, silver; bulbs pink, red, warm white, rose, blush. */
    private static final int[][] TINSEL_VD = {
        {0xFFE8559A, 0xFFFFB8D8}, {0xFFC8102E, 0xFFFF7F92}, {0xFFD49A86, 0xFFFFD9CC}, {0xFFC9CED6, 0xFFFFFFFF},
    };
    private static final int[] BULBS_VD = {0xFFFF6FAE, 0xFFFF3B5C, 0xFFFFF1E6, 0xFFFF9EB8, 0xFFFFC8DA};
    /** Easter: primrose, blossom pink, mint, lilac; bulbs in the same pastels and sky blue. */
    private static final int[][] TINSEL_EA = {
        {0xFFF2D96B, 0xFFFFF6C8}, {0xFFF2A7C3, 0xFFFFE0EC}, {0xFF8FD9B6, 0xFFDDF7EA}, {0xFFB9A3E8, 0xFFEDE4FF},
    };
    private static final int[] BULBS_EA = {0xFFFFE98A, 0xFFFFB3CF, 0xFF9DF0C8, 0xFFC9B5FF, 0xFFA8D8FF};

    /** St Patrick's Day: shamrock green, emerald, gold, white; bulbs green, gold, white, light green, amber. */
    private static final int[][] TINSEL_SP = {
        {0xFF2FA85A, 0xFF9DF0B8}, {0xFF1B7F45, 0xFF7FD9A2}, {0xFFE8B830, 0xFFFFE9A6}, {0xFFF2F5EE, 0xFFFFFFFF},
    };
    private static final int[] BULBS_SP = {0xFF5CE08A, 0xFFFFC93C, 0xFFF4FFF0, 0xFF9DF0B8, 0xFFFFB627};
    /** Lunar New Year: lantern red, gold, crimson, amber; bulbs red, gold, warm white, orange, deep red. */
    private static final int[][] TINSEL_LN = {
        {0xFFD6212E, 0xFFFF8A94}, {0xFFE8B830, 0xFFFFE9A6}, {0xFFB3121F, 0xFFFF6F7C}, {0xFFF0A02A, 0xFFFFD58A},
    };
    private static final int[] BULBS_LN = {0xFFFF3B3B, 0xFFFFC93C, 0xFFFFF1C9, 0xFFFF8A1F, 0xFFE0242F};
    /** Summer: coral, sun yellow, turquoise, sky blue; bulbs the same, brightened. */
    private static final int[][] TINSEL_SU = {
        {0xFFFF6F61, 0xFFFFB8B0}, {0xFFFFD23F, 0xFFFFF0A8}, {0xFF2EC4B6, 0xFFA6F2EA}, {0xFF4DA8FF, 0xFFB8DCFF},
    };
    private static final int[] BULBS_SU = {0xFFFF8A7A, 0xFFFFE066, 0xFF5CE8DA, 0xFF7DBEFF, 0xFFFFFFFF};

    /** Diwali: marigold, saffron, rani pink, gold; bulbs warm diya yellow, orange, pink, gold, magenta. */
    private static final int[][] TINSEL_DW = {
        {0xFFF59E0B, 0xFFFFD98A}, {0xFFE8590C, 0xFFFFB38A}, {0xFFD6336C, 0xFFFFA3C2}, {0xFFE8B830, 0xFFFFE9A6},
    };
    private static final int[] BULBS_DW = {0xFFFFC857, 0xFFFF8A1F, 0xFFFF5C9D, 0xFFFFE08A, 0xFFE040A0};
    /** Eid: emerald, gold, moonlight silver, soft teal; bulbs warm white, gold, green, silver, teal. */
    private static final int[][] TINSEL_ED = {
        {0xFF1F9D6B, 0xFF9DF0C8}, {0xFFE8B830, 0xFFFFE9A6}, {0xFFC9CED6, 0xFFFFFFFF}, {0xFF2EB5B0, 0xFFA6F2EE},
    };
    private static final int[] BULBS_ED = {0xFFFFF1C9, 0xFFFFC93C, 0xFF5CE8A8, 0xFFE8EEF7, 0xFF5CE8E0};
    /** Hanukkah: royal blue, silver, white, pale blue; bulbs white, blue, silver, ice, gold (the shamash). */
    private static final int[][] TINSEL_HK = {
        {0xFF2F6FD6, 0xFF9DC2FF}, {0xFFC9CED6, 0xFFFFFFFF}, {0xFFF2F5FF, 0xFFFFFFFF}, {0xFF7FB2F0, 0xFFD6E8FF},
    };
    private static final int[] BULBS_HK = {0xFFFFFFFF, 0xFF5A9BFF, 0xFFE8EEF7, 0xFFBFDFFF, 0xFFFFD36A};
    /** Birthday: party pink, yellow, aqua, violet; bulbs the same, bright. */
    private static final int[][] TINSEL_BD = {
        {0xFFFF5FA2, 0xFFFFB8D8}, {0xFFFFD23F, 0xFFFFF0A8}, {0xFF2EC4B6, 0xFFA6F2EA}, {0xFFA98BFF, 0xFFE0D4FF},
    };
    private static final int[] BULBS_BD = {0xFFFF6FAE, 0xFFFFE066, 0xFF5CE8DA, 0xFFB9A3FF, 0xFFFFFFFF};

    private static int[][] tinsels = TINSEL;
    private static int[] bulbs = BULBS;
    private static String decorFor = "";

    /** The colour sets of the theme on now; every cached drawing is dropped when it changes. */
    private static void sync() {
        String k = NativeTheme.key;
        if (k.equals(decorFor)) return;
        decorFor = k;
        switch (k) {
            case "newyear": tinsels = TINSEL_NY; bulbs = BULBS_NY; break;
            case "halloween": tinsels = TINSEL_HW; bulbs = BULBS_HW; break;
            case "bonfire": tinsels = TINSEL_BF; bulbs = BULBS_BF; break;
            case "valentines": tinsels = TINSEL_VD; bulbs = BULBS_VD; break;
            case "easter": tinsels = TINSEL_EA; bulbs = BULBS_EA; break;
            case "stpatricks": tinsels = TINSEL_SP; bulbs = BULBS_SP; break;
            case "lunar": tinsels = TINSEL_LN; bulbs = BULBS_LN; break;
            case "summer": tinsels = TINSEL_SU; bulbs = BULBS_SU; break;
            case "diwali": tinsels = TINSEL_DW; bulbs = BULBS_DW; break;
            case "eid": tinsels = TINSEL_ED; bulbs = BULBS_ED; break;
            case "hanukkah": tinsels = TINSEL_HK; bulbs = BULBS_HK; break;
            case "birthday": tinsels = TINSEL_BD; bulbs = BULBS_BD; break;
            default: tinsels = TINSEL; bulbs = BULBS; break;
        }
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
        c.drawBitmap(b, 0f, (hay() ? -16f : -6f) * density, bmp); // Easter's bitmap has room above for its eggs
    }

    /** Halloween hangs cobwebs where the other themes hang tinsel. */
    private static boolean webs() { return "halloween".equals(NativeTheme.key); }

    private static final int WEB = 0xC8E4E6EE;

    /**
     * A cobweb in a corner: spokes fanning out from the corner at ([ox], [oy]) across a quarter turn, joined by sagging threads.
     * [right] puts it in a top-right corner (fanning left and down), otherwise top-left. [size] is the longest spoke.
     */
    static void web(Canvas c, float ox, float oy, float size, boolean right, float d, int colour) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setColor(colour);
        int spokes = 6, rings = 5;
        float[] ax = new float[spokes], ay = new float[spokes];
        for (int i = 0; i < spokes; i++) {
            double a = Math.toRadians(4 + 82.0 * i / (spokes - 1)); // from along the top edge round to down the side
            ax[i] = (float) Math.cos(a) * (right ? -1 : 1);
            ay[i] = (float) Math.sin(a);
        }
        p.setStrokeWidth(Math.max(1f, 0.9f * d));
        for (int i = 0; i < spokes; i++) {
            float len = size * (i % 2 == 0 ? 1f : 0.88f);
            c.drawLine(ox, oy, ox + ax[i] * len, oy + ay[i] * len, p);
        }
        p.setStrokeWidth(Math.max(1f, 0.7f * d));
        Path ring = new Path();
        for (int k = 1; k <= rings; k++) {
            float r = size * k / (rings + 0.6f);
            ring.reset();
            for (int i = 0; i < spokes; i++) {
                float x = ox + ax[i] * r, y = oy + ay[i] * r;
                if (i == 0) { ring.moveTo(x, y); continue; }
                float px = ox + ax[i - 1] * r, py = oy + ay[i - 1] * r;
                // each thread sags towards the corner between its two spokes
                float mx = (px + x) / 2f, my = (py + y) / 2f;
                ring.quadTo(mx + (ox - mx) * 0.16f, my + (oy - my) * 0.16f, x, y);
            }
            c.drawPath(ring, p);
        }
    }

    /** A spider hanging on its thread from ([x], [top]) down to [y] (the garland's): body, head, eight bent legs. */
    static void hangingSpider(Canvas c, float x, float top, float y, float size, float d) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(1f, 0.8f * d));
        p.setColor(WEB);
        c.drawLine(x, top, x, y - size * 0.6f, p);
        spider(c, x, y, size, 90f, 0f, d);
    }

    /**
     * A spider at ([x], [y]) facing [heading] degrees (0 = right, 90 = down), [size] its body length, legs stepping with
     * [stride] (radians). Dark body with a thin orange rim so it shows on dark pictures.
     */
    private static final Paint spiderP = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final android.graphics.RectF spiderR = new android.graphics.RectF();

    static void spider(Canvas c, float x, float y, float size, float heading, float stride, float d) {
        Paint p = spiderP; // drawn every frame by the Halloween sky: nothing allocated
        p.setStrokeCap(Paint.Cap.ROUND);
        c.save();
        c.translate(x, y);
        c.rotate(heading - 90f); // drawn facing down the y axis
        float s = size;
        p.setStyle(Paint.Style.STROKE);
        for (int side = -1; side <= 1; side += 2) {
            for (int i = 0; i < 4; i++) {
                float swing = (float) Math.sin(stride + i * 1.6f + (side > 0 ? Math.PI : 0)) * 0.22f;
                double a = Math.toRadians(-60 + i * 40) + swing; // front legs forward, back legs back
                float kx = side * (float) Math.cos(a) * s * 0.55f, ky = (float) Math.sin(a) * s * 0.55f + s * 0.05f;
                float fx = side * (float) Math.cos(a) * s * 1.05f, fy = (float) Math.sin(a) * s * 1.05f + s * 0.25f;
                p.setStrokeWidth(Math.max(1f, s * 0.11f) + 1.2f * d);
                p.setColor(0x66FF8A1F);
                c.drawLine(0f, 0f, kx, ky - s * 0.18f, p);
                c.drawLine(kx, ky - s * 0.18f, fx, fy, p);
                p.setStrokeWidth(Math.max(1f, s * 0.11f));
                p.setColor(0xFF120C16);
                c.drawLine(0f, 0f, kx, ky - s * 0.18f, p);
                c.drawLine(kx, ky - s * 0.18f, fx, fy, p);
            }
        }
        p.setStyle(Paint.Style.FILL);
        p.setColor(0x88FF8A1F);
        spiderR.set(-s * 0.36f, -s * 0.66f, s * 0.36f, s * 0.12f);
        c.drawOval(spiderR, p);
        p.setColor(0xFF120C16);
        spiderR.set(-s * 0.32f, -s * 0.62f, s * 0.32f, s * 0.08f);
        c.drawOval(spiderR, p); // abdomen
        c.drawCircle(0f, s * 0.2f, s * 0.2f, p); // head
        p.setColor(0xFFFF6A2A);
        c.drawCircle(-s * 0.07f, s * 0.3f, s * 0.04f, p);
        c.drawCircle(s * 0.07f, s * 0.3f, s * 0.04f, p);
        c.restore();
    }

    private static Bitmap drawTinsel(int w, float d, int colour) {
        if (webs()) {
            // a cobweb in one top corner of the card (alternating with the neighbours), from the card's top edge
            int h = Math.round(Math.min(w * 0.42f, 52f * d) + 8f * d);
            Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            boolean right = colour % 2 == 1;
            web(new Canvas(b), right ? w - d : d, 6f * d, Math.min(w * 0.42f, 52f * d), right, d, WEB);
            return b;
        }
        int h = Math.round((hay() ? 36f : heartGarland() && !"valentines".equals(NativeTheme.key) ? 32f : 24f) * d);
        Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        Random r = new Random(w * 31L + colour);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setStrokeCap(Paint.Cap.ROUND);
        int base = tinsels[colour][0];
        int glint = tinsels[colour][1];
        // Two shallow swags pinned at the corners and the middle, 6 units down from the bitmap's top (the card's own top edge).
        float top = (hay() ? 16f : 6f) * d;
        float sag = 6f * d;
        if (heartGarland()) {
            // two shallow swags of ribbon with hearts on, pinned at the corners and the middle
            Path rib = new Path();
            rib.moveTo(0f, top);
            rib.quadTo(w * 0.25f, top + sag * 2f, w * 0.5f, top);
            rib.quadTo(w * 0.75f, top + sag * 2f, w, top);
            heartString(c, rib, 15f * d, 11f * d, d, colour);
            return b;
        }
        int steps = Math.max(8, Math.round(w / (1.1f * d)));
        for (int i = 0; i <= steps; i++) {
            float t = i / (float) steps;
            float half = t < 0.5f ? t * 2f : (t - 0.5f) * 2f;
            tuft(c, p, r, t * w, top + (float) Math.sin(half * Math.PI) * sag, base, glint, d, 1f);
        }
        if (hay()) {
            // a pastel egg or two nestled in the straw
            int eggs = w > 140f * d ? 2 : 1;
            for (int e = 0; e < eggs; e++) {
                float t = eggs == 1 ? 0.3f + r.nextFloat() * 0.4f : (e == 0 ? 0.2f : 0.72f) + r.nextFloat() * 0.08f;
                float half = t < 0.5f ? t * 2f : (t - 0.5f) * 2f;
                egg(c, t * w, top + (float) Math.sin(half * Math.PI) * sag + 5f * d, 18f * d, tinsels[(colour + e + 1) % tinsels.length][0]);
            }
        }
        return b;
    }

    /**
     * Valentine's hangs a ribbon strung with little hearts where the other themes hang tinsel; St Patrick's a vine of
     * shamrocks, Lunar New Year a string of paper lanterns and Summer a line of bunting flags (all drawn by [motif]).
     */
    private static boolean heartGarland() {
        String k = NativeTheme.key;
        return "valentines".equals(k) || "stpatricks".equals(k) || "lunar".equals(k) || "summer".equals(k)
            || "diwali".equals(k) || "eid".equals(k) || "hanukkah".equals(k) || "birthday".equals(k);
    }

    /** The ribbon (or vine, cord, rope) the theme's shapes hang from. */
    private static int ribbon() {
        switch (NativeTheme.key) {
            case "stpatricks": return 0xFF2E8B57;
            case "lunar": return 0xFFE8B830;
            case "summer": return 0xFFF2E3C0;
            case "diwali": return 0xFFE8B830;
            case "eid": return 0xFFE8B830;
            case "hanukkah": return 0xFFC9CED6;
            case "birthday": return 0xFFFFF0A8;
            default: return 0xFFF2A7C3;
        }
    }

    /** One shape of the theme's garland at ([x], [y]) on its string, [size] across. */
    private static void motif(Canvas c, float x, float y, float size, int colour, float d) {
        switch (NativeTheme.key) {
            case "stpatricks": clover(c, x, y, size, colour); break;
            case "lunar": lantern(c, x, y, size, colour, d); break;
            case "summer": pennant(c, x, y, size, colour); break;
            case "diwali": diya(c, x, y, size, colour); break;
            case "eid": crescent(c, x, y, size, colour); break;
            case "hanukkah": starOfDavid(c, x, y, size, colour); break;
            case "birthday": balloon(c, x, y, size, colour); break;
            default: heart(c, x, y, size, colour); break;
        }
    }

    private static final Paint motifP = new Paint(Paint.ANTI_ALIAS_FLAG);

    /** A diya hanging from ([x], [y]): a clay lamp bowl in [colour] with a little flame and its glow above it. */
    private static void diya(Canvas c, float x, float y, float s, int colour) {
        Paint p = motifP;
        float w = 0.8f * s;
        float top = y + 0.32f * s;
        p.setStyle(Paint.Style.FILL);
        android.graphics.RectF bowl = new android.graphics.RectF(x - w / 2f, top - 0.2f * s, x + w / 2f, top + 0.5f * s);
        p.setColor(0x40000000);
        c.drawArc(new android.graphics.RectF(bowl.left + 0.04f * s, bowl.top + 0.06f * s, bowl.right + 0.04f * s, bowl.bottom + 0.06f * s), 0f, 180f, true, p);
        p.setColor(colour);
        c.drawArc(bowl, 0f, 180f, true, p);
        p.setColor(shade(colour, 0.7f));
        c.drawRect(x - w / 2f, top - 0.03f * s, x + w / 2f, top + 0.02f * s, p);
        p.setColor(0x33FFC857);
        c.drawCircle(x, top - 0.3f * s, 0.3f * s, p);
        p.setColor(0xFFFFB627);
        path.reset();
        path.moveTo(x, top - 0.62f * s);
        path.quadTo(x + 0.2f * s, top - 0.3f * s, x, top - 0.1f * s);
        path.quadTo(x - 0.2f * s, top - 0.3f * s, x, top - 0.62f * s);
        c.drawPath(path, p);
        p.setColor(0xFFFFF1B8);
        c.drawCircle(x, top - 0.28f * s, 0.07f * s, p);
    }

    /** A crescent moon with a small star beside it, hanging from ([x], [y]). */
    private static void crescent(Canvas c, float x, float y, float s, int colour) {
        Paint p = motifP;
        float r = 0.4f * s;
        float cy = y + 0.5f * s;
        p.setStyle(Paint.Style.FILL);
        Path moon = new Path();
        moon.addCircle(x - 0.06f * s, cy, r, Path.Direction.CW);
        Path bite = new Path();
        bite.addCircle(x + 0.12f * s, cy - 0.05f * s, r * 0.82f, Path.Direction.CW);
        moon.op(bite, Path.Op.DIFFERENCE);
        p.setColor(0x40000000);
        c.save(); c.translate(0.05f * s, 0.06f * s); c.drawPath(moon, p); c.restore();
        p.setColor(colour);
        c.drawPath(moon, p);
        float sx = x + 0.28f * s, sy = cy - 0.1f * s, sr = 0.13f * s;
        path.reset();
        for (int i = 0; i < 10; i++) {
            double a = -Math.PI / 2 + i * Math.PI / 5;
            float rr = (i % 2 == 0) ? sr : sr * 0.42f;
            float px = sx + (float) Math.cos(a) * rr, py = sy + (float) Math.sin(a) * rr;
            if (i == 0) path.moveTo(px, py); else path.lineTo(px, py);
        }
        path.close();
        c.drawPath(path, p);
    }

    /** A six-pointed star (two triangles) hanging from ([x], [y]). */
    private static void starOfDavid(Canvas c, float x, float y, float s, int colour) {
        Paint p = motifP;
        float r = 0.42f * s;
        float cy = y + 0.5f * s;
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeJoin(Paint.Join.ROUND);
        p.setStrokeWidth(Math.max(1.5f, 0.1f * s));
        for (int pass = 0; pass < 2; pass++) {
            p.setColor(pass == 0 ? 0x40000000 : colour);
            float dx = pass == 0 ? 0.05f * s : 0f, dy = pass == 0 ? 0.06f * s : 0f;
            for (int t = 0; t < 2; t++) {
                path.reset();
                for (int i = 0; i < 3; i++) {
                    double a = -Math.PI / 2 + (t == 0 ? 0 : Math.PI) + i * 2 * Math.PI / 3;
                    float px = x + dx + (float) Math.cos(a) * r, py = cy + dy + (float) Math.sin(a) * r;
                    if (i == 0) path.moveTo(px, py); else path.lineTo(px, py);
                }
                path.close();
                c.drawPath(path, p);
            }
        }
        p.setStyle(Paint.Style.FILL);
    }

    /** A party balloon on a string from ([x], [y]): a shiny oval in [colour] with a little knot. */
    private static void balloon(Canvas c, float x, float y, float s, int colour) {
        Paint p = motifP;
        float w = 0.62f * s, h = 0.74f * s;
        float top = y + 0.05f * s;
        p.setStyle(Paint.Style.FILL);
        android.graphics.RectF body = new android.graphics.RectF(x - w / 2f, top, x + w / 2f, top + h);
        p.setColor(0x40000000);
        c.drawOval(new android.graphics.RectF(body.left + 0.05f * s, body.top + 0.07f * s, body.right + 0.05f * s, body.bottom + 0.07f * s), p);
        p.setColor(colour);
        c.drawOval(body, p);
        path.reset();
        path.moveTo(x, top + h - 0.01f * s);
        path.lineTo(x - 0.06f * s, top + h + 0.08f * s);
        path.lineTo(x + 0.06f * s, top + h + 0.08f * s);
        path.close();
        c.drawPath(path, p);
        p.setColor(0x66FFFFFF);
        c.drawOval(new android.graphics.RectF(x - 0.2f * s, top + 0.1f * s, x - 0.07f * s, top + 0.28f * s), p);
    }

    /** A shamrock: three round leaves round a point, a short curved stem, a small shine. */
    private static void clover(Canvas c, float x, float y, float s, int colour) {
        Paint p = motifP;
        p.setStyle(Paint.Style.FILL);
        float r = 0.27f * s;
        float[][] leaf = {{0f, -0.2f * s}, {-0.22f * s, 0.07f * s}, {0.22f * s, 0.07f * s}};
        p.setColor(0x40000000);
        for (float[] l : leaf) c.drawCircle(x + l[0] + 0.05f * s, y + l[1] + 0.07f * s, r, p);
        p.setColor(colour);
        for (float[] l : leaf) c.drawCircle(x + l[0], y + l[1], r, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeWidth(Math.max(1f, 0.09f * s));
        p.setColor(shade(colour, 0.7f));
        c.drawLine(x, y + 0.02f * s, x + 0.06f * s, y + 0.55f * s, p);
        p.setStyle(Paint.Style.FILL);
        p.setColor(0x55FFFFFF);
        c.drawCircle(x - 0.1f * s, y - 0.3f * s, 0.07f * s, p);
    }

    /** A paper lantern hanging from ([x], [y]): gold caps, a ribbed round body in [colour], a tassel. */
    private static void lantern(Canvas c, float x, float y, float s, int colour, float d) {
        Paint p = motifP;
        float w = 0.74f * s, h = 0.82f * s;
        float top = y + 0.06f * s;
        p.setStyle(Paint.Style.FILL);
        android.graphics.RectF body = new android.graphics.RectF(x - w / 2f, top + 0.1f * s, x + w / 2f, top + 0.1f * s + h);
        p.setColor(0x40000000);
        c.drawOval(new android.graphics.RectF(body.left + 0.05f * s, body.top + 0.07f * s, body.right + 0.05f * s, body.bottom + 0.07f * s), p);
        boolean gold = Color.red(colour) > 200 && Color.green(colour) > 150;
        p.setColor(colour);
        c.drawOval(body, p);
        p.setStyle(Paint.Style.STROKE); // ribs
        p.setStrokeWidth(Math.max(1f, 0.05f * s));
        p.setColor(gold ? 0x88A8501A : 0x66FFB8B0);
        c.drawOval(new android.graphics.RectF(x - w * 0.22f, body.top, x + w * 0.22f, body.bottom), p);
        c.drawLine(x, body.top, x, body.bottom, p);
        p.setStyle(Paint.Style.FILL);
        p.setColor(gold ? 0xFFB8741A : 0xFFE8B830);
        c.drawRect(x - w * 0.2f, top, x + w * 0.2f, top + 0.12f * s, p); // top cap
        c.drawRect(x - w * 0.16f, body.bottom - 0.02f * s, x + w * 0.16f, body.bottom + 0.08f * s, p); // bottom cap
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeWidth(Math.max(1f, 0.07f * s));
        c.drawLine(x, body.bottom + 0.08f * s, x, body.bottom + 0.3f * s, p); // tassel
        p.setStyle(Paint.Style.FILL);
        p.setColor(0x55FFFFFF);
        c.drawCircle(x - w * 0.22f, body.top + h * 0.3f, 0.06f * s, p);
    }

    private static final Path flag = new Path();

    /** A bunting flag hanging by its top edge from ([x], [y]): a triangle point down with a pale stripe. */
    private static void pennant(Canvas c, float x, float y, float s, int colour) {
        Paint p = motifP;
        p.setStyle(Paint.Style.FILL);
        Path f = flag;
        f.reset();
        f.moveTo(x - 0.5f * s, y);
        f.lineTo(x + 0.5f * s, y);
        f.lineTo(x, y + 1.05f * s);
        f.close();
        p.setColor(0x40000000);
        c.save();
        c.translate(0.05f * s, 0.07f * s);
        c.drawPath(f, p);
        c.restore();
        p.setColor(colour);
        c.drawPath(f, p);
        p.setColor(0x66FFFFFF);
        c.save();
        c.clipPath(f);
        c.drawRect(x - 0.5f * s, y + 0.3f * s, x + 0.5f * s, y + 0.42f * s, p);
        c.restore();
    }

    private static final int RIBBON = 0xFFF2A7C3;
    private static final Path heartPath = new Path();

    /** A heart centred on ([x], [y]), [size] wide, with a small shine. */
    private static void heart(Canvas c, float x, float y, float size, int colour) {
        Path h = heartPath;
        h.reset();
        float s = size;
        h.moveTo(x, y + 0.42f * s);
        h.cubicTo(x - 0.62f * s, y + 0.02f * s, x - 0.5f * s, y - 0.48f * s, x - 0.24f * s, y - 0.46f * s);
        h.cubicTo(x - 0.1f * s, y - 0.45f * s, x - 0.02f * s, y - 0.36f * s, x, y - 0.25f * s);
        h.cubicTo(x + 0.02f * s, y - 0.36f * s, x + 0.1f * s, y - 0.45f * s, x + 0.24f * s, y - 0.46f * s);
        h.cubicTo(x + 0.5f * s, y - 0.48f * s, x + 0.62f * s, y + 0.02f * s, x, y + 0.42f * s);
        h.close();
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(0x40000000);
        c.save();
        c.translate(0.06f * s, 0.08f * s);
        c.drawPath(h, p);
        c.restore();
        p.setColor(colour);
        c.drawPath(h, p);
        p.setColor(0x66FFFFFF);
        c.drawCircle(x - 0.22f * s, y - 0.22f * s, 0.09f * s, p);
    }

    /** A ribbon along [path] with hearts every [gap] pixels along it, sizes [size] and a little smaller, colours by turn. */
    private static void heartString(Canvas c, Path path, float gap, float size, float d, int seed) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(1.4f * d);
        p.setColor(ribbon());
        c.drawPath(path, p);
        PathMeasure m = new PathMeasure(path, false);
        float len = m.getLength();
        int k = Math.floorMod(seed, tinsels.length);
        for (float at = gap / 2f; at < len; at += gap) {
            m.getPosTan(at, pos, null);
            float sz = (k % 2 == 0) ? size : size * 0.78f;
            motif(c, pos[0], "valentines".equals(NativeTheme.key) || "stpatricks".equals(NativeTheme.key) ? pos[1] + sz * 0.2f : pos[1], sz, tinsels[k % tinsels.length][0], d);
            k++;
        }
    }

    /** Easter lines its cards and the top of the screen with hay (with a few pastel eggs in it), not tinsel. */
    private static boolean hay() { return "easter".equals(NativeTheme.key); }

    /** Straw: golds and wheat browns. */
    private static final int[] HAY = {0xFFE3C26B, 0xFFC9A04A, 0xFFF0DA94, 0xFFB08A3A, 0xFFD9B45A};

    /** A tuft at (x, y): tinsel, or Easter's straw. */
    private static void tuft(Canvas c, Paint p, Random r, float x, float y, int base, int glint, float d, float size) {
        if (hay()) hayTuft(c, p, r, x, y, d, size); else strands(c, p, r, x, y, base, glint, d, size);
    }

    /** A tuft of straw: six long thin stalks lying mostly flat, as in a nest. */
    private static void hayTuft(Canvas c, Paint p, Random r, float x, float y, float d, float size) {
        for (int s = 0; s < 6; s++) {
            double a = (r.nextBoolean() ? 0 : Math.PI) + (r.nextDouble() - 0.5) * 1.1;
            float len = (5f + r.nextFloat() * 7f) * d * size;
            p.setStrokeWidth((0.7f + r.nextFloat() * 0.6f) * d);
            p.setColor(HAY[r.nextInt(HAY.length)]);
            c.drawLine(x, y, x + (float) Math.cos(a) * len, y + (float) Math.sin(a) * len, p);
        }
    }

    /** A small Easter egg sitting at ([x], [y]) (its bottom), [h] tall: pastel shell, a white band, a soft shadow. */
    private static void egg(Canvas c, float x, float y, float h, int colour) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        float w = h * 0.76f;
        android.graphics.RectF o = new android.graphics.RectF(x - w / 2f, y - h, x + w / 2f, y);
        p.setColor(0x40000000);
        c.drawOval(new android.graphics.RectF(o.left + h * 0.06f, o.top + h * 0.08f, o.right + h * 0.06f, o.bottom + h * 0.08f), p);
        p.setColor(colour);
        c.drawOval(o, p);
        c.save();
        Path clip = new Path();
        clip.addOval(o, Path.Direction.CW);
        c.clipPath(clip);
        p.setColor(0xCCFFFFFF);
        c.drawRect(o.left, y - h * 0.56f, o.right, y - h * 0.44f, p);
        p.setColor(0x55FFFFFF);
        c.drawOval(new android.graphics.RectF(x - w * 0.3f, y - h * 0.9f, x - w * 0.02f, y - h * 0.62f), p); // shine
        c.restore();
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
            if (webs()) {
                // a cobweb strung across the photo's upper corner, from the top of the circle out to its side
                boolean right = colour % 2 == 1;
                float ox = right ? pad + rr * 1.72f : pad + rr * 0.28f, oy = pad + rr * 0.28f;
                web(bc, ox, oy, rr * 0.62f, right, density, WEB);
                if (tinselCache.size() > 24) tinselCache.clear();
                tinselCache.put(key, b);
                c.drawBitmap(b, cx - rr - pad, cy - rr - pad, bmp);
                return;
            }
            // the upper arc, from about 8 o'clock round to 4 o'clock
            float from = (float) Math.toRadians(205);
            float to = (float) Math.toRadians(335);
            int steps = Math.max(8, Math.round(radius * (to - from) / (1.1f * density)));
            for (int i = 0; i <= steps; i++) {
                double a = from + (to - from) * i / (double) steps;
                tuft(bc, p, r, pad + rr + (float) Math.cos(a) * rr, pad + rr + (float) Math.sin(a) * rr,
                    tinsels[colour][0], tinsels[colour][1], density, 1f);
            }
            if (heartGarland()) {
                Path rib = new Path();
                rib.addArc(new android.graphics.RectF(pad, pad, pad + rr * 2, pad + rr * 2), 205f, 130f);
                heartString(bc, rib, 14f * density, 10f * density, density, colour);
                if (tinselCache.size() > 24) tinselCache.clear();
                tinselCache.put(key, b);
                c.drawBitmap(b, cx - rr - pad, cy - rr - pad, bmp);
                return;
            }
            if (hay()) egg(bc, pad + rr + rr * 0.5f, pad + rr * 0.3f + 6f * density, 17f * density, tinsels[(colour + 1) % tinsels.length][0]);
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
            // two tinsel ropes (Christmas: red behind gold; the other themes: their second colour behind their first), each swag pinned at the very top of the screen
            int[][] ropes = {tinsels == TINSEL ? tinsels[2] : tinsels[1], tinsels[0]};
            if (webs()) {
                // Halloween: cobwebs in both top corners, a sagging web strand along each swag with wisps hanging off it,
                // and a few spiders dangling on their threads
                Paint wp = new Paint(Paint.ANTI_ALIAS_FLAG);
                wp.setStyle(Paint.Style.STROKE);
                wp.setStrokeCap(Paint.Cap.ROUND);
                wp.setColor(0xA8E4E6EE);
                for (int i = 0; i < swags; i++) {
                    float x0 = i * sw, x1 = x0 + sw;
                    Path strand = new Path();
                    strand.moveTo(x0, 0f);
                    strand.quadTo((x0 + x1) / 2f, sag * 2.1f, x1, 0f);
                    wp.setStrokeWidth(1.1f * d);
                    bc.drawPath(strand, wp);
                    wp.setStrokeWidth(0.7f * d);
                    for (int k = 1; k < 6; k++) { // wisps: short threads hanging from the strand
                        float t = k / 6f;
                        float x = x0 + sw * t, y = sag * 2.1f * 2f * t * (1f - t);
                        bc.drawLine(x, y, x + (r.nextFloat() - 0.5f) * 6f * d, y + (5f + r.nextFloat() * 9f) * d, wp);
                    }
                }
                web(bc, 0f, 0f, 62f * d, false, d, WEB);
                web(bc, w, 0f, 62f * d, true, d, WEB);
                for (int i = 0; i < swags; i += 2) {
                    float x = (i + 0.5f) * sw + (r.nextFloat() - 0.5f) * sw * 0.3f;
                    hangingSpider(bc, x, sag * 0.9f, sag * 2.2f + r.nextFloat() * 8f * d, 11f * d, d);
                }
            }
            if (heartGarland()) {
                // two ribbons of hearts in swags along the top of the screen (the back one deeper, smaller hearts)
                for (int rope = 0; rope < 2; rope++) {
                    float drop = rope == 0 ? sag * 1.15f : sag;
                    Path rib = new Path();
                    rib.moveTo(0f, 2f * d);
                    for (int i = 0; i < swags; i++) rib.quadTo((i + 0.5f) * sw, 2f * d + drop * 2f, (i + 1) * sw, 2f * d);
                    heartString(bc, rib, (rope == 0 ? 30f : 24f) * d, (rope == 0 ? 13f : 17f) * d, d, rope);
                }
            }
            for (int rope = 0; rope < ropes.length && !webs() && !heartGarland(); rope++) {
                float drop = rope == 0 ? sag * 1.15f : sag;
                int steps = Math.round(w / (1.6f * d));
                for (int i = 0; i <= steps; i++) {
                    float x = w * i / (float) steps;
                    float u = (x % sw) / sw;
                    float y = 2f * d + (float) Math.sin(u * Math.PI) * drop;
                    tuft(bc, p, r, x, y, ropes[rope][0], ropes[rope][1], d, 1.35f);
                }
            }
            if (hay()) {
                // eggs sitting along the front rope of straw
                int n = Math.max(4, Math.round(w / (110f * d)));
                for (int e = 0; e < n; e++) {
                    float x = (e + 0.5f) * w / n + (r.nextFloat() - 0.5f) * 30f * d;
                    float u = (x % sw) / sw;
                    egg(bc, x, 2f * d + (float) Math.sin(u * Math.PI) * sag + 8f * d, 22f * d, tinsels[e % tinsels.length][0]);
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
            if (quiet && !NativeMotion.reduce && NativeTheme.motion) {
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
