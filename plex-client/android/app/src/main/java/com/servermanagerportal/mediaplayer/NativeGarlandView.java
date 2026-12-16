package com.servermanagerportal.mediaplayer;

import android.app.Activity;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.PixelFormat;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.view.ViewGroup;

import java.lang.ref.WeakReference;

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
        if (fade <= 0f) return; // hidden while a page is scrolled down (and no twinkle is booked)
        boolean part = fade < 1f;
        if (part) canvas.saveLayerAlpha(0f, 0f, getBounds().width(), getBounds().height(), Math.round(fade * 255f));
        ChristmasDecor.garland(canvas, getBounds().width(), density);
        if (part) canvas.restore();
        ChristmasDecor.twinkle(this);
    }

    // ----- hidden while scrolled down ---------------------------------------------------------
    // The garland (tinsel and lights) and the sky (the banner and its moving pieces) go while the page on screen is scrolled
    // down from its top, and come back when it is back at the top. Each scrolling screen reports from its draw; the screen
    // that hid them is the only one that can bring them back, unless it is no longer on screen.

    private static float fade = 1f;
    private static boolean away;
    private static WeakReference<View> by;
    private static WeakReference<View> sky;
    private static android.animation.ValueAnimator anim;

    /** [down]: whether [v], a scrolling screen, is scrolled away from its top. Cheap: call it from the screen's draw. */
    static void scrolled(View v, boolean down) {
        if (down) {
            if (by == null || by.get() != v) by = new WeakReference<>(v);
            if (!away) fadeTo(true);
            return;
        }
        if (!away) return;
        View owner = by != null ? by.get() : null;
        if (owner == null || owner == v || !owner.isShown()) fadeTo(false);
    }

    /** The theme's sky view (banner, confetti, bats ...): faded with the garland. */
    static void sky(View v) {
        sky = new WeakReference<>(v);
        v.setAlpha(fade);
    }

    private static void fadeTo(boolean hide) {
        away = hide;
        if (anim != null) anim.cancel();
        float to = hide ? 0f : 1f;
        if (NativeMotion.reduce) { setFade(to); return; }
        anim = android.animation.ValueAnimator.ofFloat(fade, to);
        anim.setDuration(NativeMotion.dur(200));
        anim.addUpdateListener(a -> setFade((float) a.getAnimatedValue()));
        anim.start();
    }

    private static void setFade(float f) {
        fade = f;
        if (shown != null) shown.invalidateSelf();
        View s = sky != null ? sky.get() : null;
        if (s != null) s.setAlpha(f);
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
        if (!want) return;
        if (shown != null) { shown.invalidateSelf(); return; } // the theme changed under a hung garland (Settings' preview): draw it again
        float d = activity.getResources().getDisplayMetrics().density;
        NativeGarlandView g = new NativeGarlandView(d);
        Runnable place = () -> g.setBounds(0, 0, content.getWidth(), Math.round(70f * d));
        place.run();
        content.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> place.run());
        // a page change: when the screen that hid the garland has gone, bring it back
        content.getViewTreeObserver().addOnGlobalLayoutListener(() -> {
            if (!away) return;
            View owner = by != null ? by.get() : null;
            if (owner == null || !owner.isShown()) fadeTo(false);
        });
        content.getOverlay().add(g);
        shown = g;
        host = content;
    }
}
