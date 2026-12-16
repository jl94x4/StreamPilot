package com.servermanagerportal.mediaplayer;

import android.app.Activity;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.PixelFormat;
import android.graphics.drawable.Drawable;
import android.view.ViewGroup;

/**
 * The Christmas garland ([ChristmasDecor#garland]) hung along the top of every screen. It lives in the app root's overlay,
 * which draws above every page whatever order they were added in, and it never takes focus or touches.
 */
final class NativeGarlandView extends Drawable {
    private static NativeGarlandView shown;
    private static ViewGroup host;
    private final float density;

    private NativeGarlandView(float density) {
        this.density = density;
    }

    @Override
    public void draw(Canvas canvas) {
        ChristmasDecor.garland(canvas, getBounds().width(), density);
        ChristmasDecor.twinkle(this);
    }

    @Override
    public void setAlpha(int alpha) {
    }

    @Override
    public void setColorFilter(ColorFilter colorFilter) {
    }

    @Override
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }

    private static final int[] loc = new int[2];

    /**
     * Keep scrolled content out of the garland's strip: call at the start of a scrolling view's draw (before its scroll
     * translate) with how far it has scrolled, in pixels. Nothing is drawn above the bottom of the lights once the content has
     * moved, so rows go away under the tinsel rather than sliding beneath it; at rest (or with no garland up) nothing is clipped.
     */
    static void clipScrolled(Canvas c, android.view.View v, float scrolled) {
        NativeGarlandView g = shown;
        if (g == null || scrolled <= 0f) return;
        v.getLocationInWindow(loc);
        float top = 48f * g.density - loc[1];
        if (top <= 0f) return;
        c.clipRect(0f, Math.min(top, scrolled), v.getWidth(), v.getHeight());
    }

    /** Hang the garland when the theme has one, take it down when not. Call on the UI thread after the theme is applied. */
    static void sync(Activity activity) {
        if (activity == null) return;
        ViewGroup content = activity.findViewById(android.R.id.content);
        if (content == null) return;
        boolean want = NativeTheme.lights && NativeTheme.tinsel;
        if (shown != null && (!want || host != content)) {
            if (host != null) host.getOverlay().remove(shown);
            shown = null;
            host = null;
        }
        if (!want || shown != null) return;
        float d = activity.getResources().getDisplayMetrics().density;
        NativeGarlandView g = new NativeGarlandView(d);
        Runnable place = () -> g.setBounds(0, 0, content.getWidth(), Math.round(70f * d));
        place.run();
        content.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> place.run());
        content.getOverlay().add(g);
        shown = g;
        host = content;
    }
}
