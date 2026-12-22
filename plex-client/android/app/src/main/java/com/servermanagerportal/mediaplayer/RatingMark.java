package com.servermanagerportal.mediaplayer;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.view.View;

/**
 * The rating sources' marks as the official Plex app shows them: the IMDb tile, the Rotten Tomatoes tomato (a green splat
 * when rotten), the popcorn tub (tipped over when the audience did not like it) and the stacked TMDB wordmark.
 * One drawing for the Home header and the title pages.
 */
final class RatingMark {
    private RatingMark() {}

    private static final Paint P = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Path PATH = new Path();

    static boolean has(String kind) {
        return "imdb".equals(kind) || "rt".equals(kind) || "rta".equals(kind) || "tmdb".equals(kind);
    }

    /** Width of the mark when drawn {@code h} tall. */
    static float width(String kind, float h) {
        if ("imdb".equals(kind)) return h * 2f;
        if ("tmdb".equals(kind)) return h * 1.7f;
        return h;
    }

    /** The mark as a view, sized from the height its row gives it. */
    static final class Mark extends View {
        private final String kind;
        private final boolean fresh;

        Mark(Context context, String kind, boolean fresh) {
            super(context);
            this.kind = kind;
            this.fresh = fresh;
        }

        @Override protected void onMeasure(int w, int h) {
            int hh = MeasureSpec.getSize(h) > 0 ? MeasureSpec.getSize(h) : Math.round(22 * getResources().getDisplayMetrics().density);
            setMeasuredDimension((int) Math.ceil(RatingMark.width(kind, hh)), hh);
        }

        @Override protected void onDraw(Canvas c) {
            RatingMark.draw(c, kind, fresh, 0f, 0f, getHeight());
        }
    }

    /** Draws the mark with its top left corner at (x, y), {@code h} tall. Main thread only. */
    static void draw(Canvas c, String kind, boolean fresh, float x, float y, float h) {
        int save = c.save();
        c.translate(x, y);
        float s = h / 24f;
        c.scale(s, s); // every mark is laid out 24 units tall
        P.setShader(null);
        P.setStyle(Paint.Style.FILL);
        P.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        P.setTextAlign(Paint.Align.CENTER);
        P.setTextScaleX(1f);
        switch (kind) {
            case "imdb": imdb(c); break;
            case "tmdb": tmdb(c); break;
            case "rt": if (fresh) tomato(c); else splat(c); break;
            case "rta": popcorn(c, fresh); break;
            default: break;
        }
        c.restoreToCount(save);
    }

    private static void imdb(Canvas c) {
        P.setColor(0xFFF5C518);
        c.drawRoundRect(0f, 2f, 48f, 22f, 4f, 4f, P);
        P.setColor(0xFF000000);
        P.setTextSize(16f);
        P.setTextScaleX(0.95f);
        c.drawText("IMDb", 24f, 17.8f, P);
    }

    private static void tmdb(Canvas c) {
        P.setTextSize(11.5f);
        P.setTextAlign(Paint.Align.LEFT);
        P.setColor(0xFF90CEA1);
        c.drawText("TM", 0f, 11f, P);
        c.drawRoundRect(20f, 3f, 40f, 11f, 4f, 4f, P);
        P.setColor(0xFF01B4E4);
        c.drawRoundRect(0f, 14f, 20f, 22f, 4f, 4f, P);
        c.drawText("DB", 22f, 22f, P);
    }

    private static void tomato(Canvas c) {
        P.setColor(0xFFFA320A);
        c.drawOval(2f, 6f, 22f, 23f, P);
        P.setColor(0xFF00912D);
        PATH.rewind();
        PATH.moveTo(12f, 8.5f); PATH.quadTo(9f, 12f, 5.5f, 9.5f); PATH.quadTo(7.5f, 7f, 9.5f, 6.8f);
        PATH.quadTo(7f, 4f, 6.5f, 4f); PATH.quadTo(10f, 2.5f, 11.5f, 5f); PATH.lineTo(12.5f, 1f); PATH.lineTo(14.5f, 1.8f); PATH.lineTo(13.5f, 5f);
        PATH.quadTo(16.5f, 3f, 18.5f, 5f); PATH.quadTo(16f, 5.5f, 15f, 6.8f); PATH.quadTo(18f, 7.5f, 19f, 9.5f); PATH.quadTo(14.5f, 11.5f, 12f, 8.5f);
        PATH.close();
        c.drawPath(PATH, P);
    }

    private static void splat(Canvas c) {
        P.setColor(0xFF0AC855);
        c.drawCircle(12f, 12.5f, 6.5f, P);
        P.setStyle(Paint.Style.STROKE);
        P.setStrokeCap(Paint.Cap.ROUND);
        float[][] arms = {{12f, 1.8f, 4.2f}, {20.5f, 5.5f, 3f}, {22f, 14f, 3.8f}, {17f, 21.5f, 3.2f}, {8f, 22f, 4f}, {2.2f, 15.5f, 3.2f}, {3.8f, 6f, 3.8f}};
        for (float[] a : arms) {
            P.setStrokeWidth(a[2]);
            c.drawLine(12f, 12.5f, a[0], a[1], P);
        }
        P.setStyle(Paint.Style.FILL);
    }

    private static void popcorn(Canvas c, boolean full) {
        if (!full) c.rotate(-55f, 12f, 14f); // spilled
        P.setColor(0xFFFFD23F);
        if (full) {
            c.drawCircle(7.5f, 8.5f, 3.2f, P); c.drawCircle(12f, 6.5f, 4f, P); c.drawCircle(16.5f, 8.5f, 3.2f, P);
        } else {
            c.drawCircle(10f, 7.5f, 2.4f, P); c.drawCircle(14f, 6.5f, 2.4f, P);
        }
        PATH.rewind();
        PATH.moveTo(4.5f, 9.5f); PATH.lineTo(19.5f, 9.5f); PATH.lineTo(17f, 23f); PATH.lineTo(7f, 23f); PATH.close();
        P.setColor(0xFFFA320A);
        c.drawPath(PATH, P);
        P.setColor(0xFFFFFFFF);
        for (float top : new float[] {8f, 13.8f}) { // the tub's two white stripes, narrowing with it
            float bottom = 12f + (top - 12f) * 0.7f;
            PATH.rewind();
            PATH.moveTo(top - 0.6f, 9.5f); PATH.lineTo(top + 2.2f, 9.5f); PATH.lineTo(bottom + 2f, 23f); PATH.lineTo(bottom, 23f); PATH.close();
            c.drawPath(PATH, P);
        }
    }
}
