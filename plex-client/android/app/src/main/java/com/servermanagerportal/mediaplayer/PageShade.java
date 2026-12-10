package com.servermanagerportal.mediaplayer;

import android.graphics.Color;
import android.widget.TextView;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * The soft shadow under the billboard and title-page copy, in a deep shade of the page's own fade colour instead of
 * black. Black read as a grey smudge over bright, colourful pictures (a blue Home Alone backdrop); a dark blue there
 * keeps the text readable and belongs to the picture. Home tells this the colour each time it blends a new picture.
 */
final class PageShade {

    private static int surface = Color.rgb(6, 10, 16);
    private static final List<WeakReference<TextView>> VIEWS = new ArrayList<>();

    private PageShade() {}

    /** The shadow colour: the page colour taken well down, at the old shadow's strength. */
    static int shadowColor() {
        float k = 0.35f;
        return Color.argb(150, Math.round(Color.red(surface) * k), Math.round(Color.green(surface) * k),
            Math.round(Color.blue(surface) * k));
    }

    /** Give a text its shadow now, and keep it in step with later page colours. */
    static void apply(TextView t, float radius, float dy) {
        t.setShadowLayer(radius, 0f, dy, shadowColor());
        t.setTag(R.id.page_shade_radius, new float[] {radius, dy});
        synchronized (VIEWS) {
            VIEWS.add(new WeakReference<>(t));
        }
    }

    /** No shadow on this text (dark text on its own coloured badge, such as IMDb): it stays off on later colours too. */
    static void clear(TextView t) {
        t.setTag(R.id.page_shade_radius, null);
        t.setShadowLayer(0f, 0f, 0f, 0);
    }

    /** Home blended a new picture: this is the colour it faded into. */
    static void setSurface(int color) {
        if (color == surface) return;
        surface = color;
        int shadow = shadowColor();
        synchronized (VIEWS) {
            Iterator<WeakReference<TextView>> it = VIEWS.iterator();
            while (it.hasNext()) {
                TextView t = it.next().get();
                if (t == null || !t.isAttachedToWindow()) {
                    it.remove();
                    continue;
                }
                Object tag = t.getTag(R.id.page_shade_radius);
                if (tag instanceof float[]) {
                    float[] rd = (float[]) tag;
                    t.setShadowLayer(rd[0], 0f, rd[1], shadow);
                }
            }
        }
    }
}
