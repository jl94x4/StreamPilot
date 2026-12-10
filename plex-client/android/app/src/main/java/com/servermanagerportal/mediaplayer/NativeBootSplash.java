package com.servermanagerportal.mediaplayer;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.Keyframe;
import android.animation.ObjectAnimator;
import android.animation.PropertyValuesHolder;
import android.app.Activity;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.AccelerateDecelerateInterpolator;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.LinearInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * The app's loading screen, drawn natively on top of the WebView from the first frame. The page's own splash
 * is still there underneath, but a cold WebView takes seconds to start, and animations in it stall while the
 * page loads. These run in the activity, so they stay smooth until the page says it has something to show
 * (NativeHome.hideBootSplash) or a safety timeout passes. Same look as the page's splash.
 */
public final class NativeBootSplash extends FrameLayout {
    private static final int ORANGE = Color.rgb(255, 90, 20);
    private static final long SAFETY_MS = 30_000L;
    private static NativeBootSplash current;

    private final List<Animator> animators = new ArrayList<>();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean dismissed;
    private boolean built;
    private final long shownAt = android.os.SystemClock.uptimeMillis();
    /** Long enough for the logo's entrance to finish, so a quick start does not flash half an animation. */
    private static final long MIN_SHOW_MS = 1500L;

    /** Adds the splash over the activity's content. Safe to call once per launch. */
    public static void show(Activity activity, String version) {
        if (current != null) return;
        try {
            NativeBootSplash view = new NativeBootSplash(activity, version);
            current = view;
            // On the window's decor, not the content: the native chrome (side rail, clock) is added to the content later and would draw over it.
            ViewGroup root = (ViewGroup) activity.getWindow().getDecorView();
            root.addView(view, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            android.util.Log.i("SPBoot", "show");
            view.handler.postDelayed(NativeBootSplash::dismiss, SAFETY_MS);
        } catch (Throwable ignored) {
            current = null;
            android.util.Log.w("SPSwallowed", "NativeBootSplash:show " + ignored.getClass().getSimpleName());
        }
    }

    /** Fades the splash out and removes it. */
    public static void dismiss() {
        final NativeBootSplash view = current;
        if (view == null) return;
        current = null;
        long wait = Math.max(0L, MIN_SHOW_MS - (android.os.SystemClock.uptimeMillis() - view.shownAt));
        if (wait == 0L) view.fadeOut();
        else view.handler.postDelayed(view::fadeOut, wait);
    }

    private NativeBootSplash(Context context, String version) {
        super(context);
        setClickable(true); // nothing underneath should react while this is up
        setFocusable(false);
        setBackground(background());
        addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (built || r - l <= 0 || b - t <= 0) return;
            built = true;
            final int w = r - l;
            final int h = b - t;
            // Not inside this layout pass: children added here were never measured.
            post(() -> {
                try {
                    build(w, h, version);
                    requestLayout();
                    android.util.Log.i("SPBoot", "built children=" + getChildCount() + " animators=" + animators.size());
                } catch (Throwable e) {
                    android.util.Log.w("SPBoot", "build failed", e);
                }
            });
        });
    }

    private static GradientDrawable background() {
        GradientDrawable bg = new GradientDrawable();
        bg.setGradientType(GradientDrawable.RADIAL_GRADIENT);
        bg.setGradientCenter(0.5f, 0.4f);
        bg.setGradientRadius(1400f);
        bg.setColors(new int[]{Color.rgb(0x17, 0x11, 0x0d), Color.rgb(0x0b, 0x0a, 0x0e), Color.rgb(0x05, 0x05, 0x07)});
        return bg;
    }

    private float dp(float v) {
        return v * getResources().getDisplayMetrics().density;
    }

    private void build(int w, int h, String version) {
        android.util.Log.i("SPBoot", "build " + w + "x" + h);
        final boolean wide = w > h;
        if (getBackground() instanceof GradientDrawable) ((GradientDrawable) getBackground()).setGradientRadius(Math.max(w, h) * 0.75f);
        final int cx = w / 2;
        final int cy = (int) (h * 0.5f);

        // Ambient glow behind the mark.
        int glow = (int) Math.min(w * 1.1f, h * 1.35f);
        GradientDrawable glowDrawable = new GradientDrawable();
        glowDrawable.setGradientType(GradientDrawable.RADIAL_GRADIENT);
        glowDrawable.setGradientRadius(glow / 2f);
        glowDrawable.setColors(new int[]{Color.argb(26, 255, 90, 20), Color.argb(10, 255, 90, 20), Color.TRANSPARENT});
        View glowView = new View(getContext());
        glowView.setBackground(glowDrawable);
        place(glowView, glow, glow, cx - glow / 2, cy - glow / 2);

        // Slowly orbiting arc.
        int orbit = (int) Math.min(w * 0.46f, dp(wide ? 330f : 260f) * 1.2f);
        ArcView arc = new ArcView(getContext());
        place(arc, orbit, orbit, cx - orbit / 2, cy - orbit / 2);
        spin(arc);

        // Pulse ring behind the logo.
        int ringW = (int) (w * (wide ? 0.62f : 0.88f));
        int ringH = (int) Math.min(h * 0.22f, dp(150f));
        View ring = new View(getContext());
        GradientDrawable ringDrawable = new GradientDrawable();
        ringDrawable.setShape(GradientDrawable.OVAL);
        ringDrawable.setStroke(Math.max(1, (int) dp(1f)), Color.argb(38, 255, 90, 20));
        ring.setBackground(ringDrawable);
        place(ring, ringW, ringH, cx - ringW / 2, cy - ringH / 2);
        pulseRing(ring);

        // Speed streaks crossing behind the logo.
        addStreak(w, (int) (h * 0.41f), (int) (w * 0.26f), 900);
        addStreak(w, (int) (h * 0.47f), (int) (w * 0.38f), 1500);
        addStreak(w, (int) (h * 0.54f), (int) (w * 0.20f), 2100);

        // Rising particles.
        int partsW = (int) Math.min(w * 0.7f, dp(520f));
        float[] xs = {0.12f, 0.28f, 0.44f, 0.60f, 0.76f, 0.88f};
        long[] delays = {400, 1100, 700, 1600, 200, 1300};
        for (int i = 0; i < xs.length; i++) {
            int size = Math.max(2, (int) dp(2.5f));
            View dot = new View(getContext());
            GradientDrawable dotDrawable = new GradientDrawable();
            dotDrawable.setShape(GradientDrawable.OVAL);
            dotDrawable.setColor(Color.argb(153, 255, 90, 20));
            dot.setBackground(dotDrawable);
            place(dot, size, size, cx - partsW / 2 + (int) (partsW * xs[i]), cy);
            dot.setAlpha(0f);
            rise(dot, delays[i]);
        }

        // The mark.
        ImageView logo = new ImageView(getContext());
        logo.setScaleType(ImageView.ScaleType.FIT_CENTER);
        int logoW = (int) Math.min(w * (wide ? 0.62f : 0.78f), h * 0.24f * 3f);
        int logoH = (int) (logoW / 3f);
        Bitmap bitmap = readLogo(logoW);
        if (bitmap != null) logo.setImageBitmap(bitmap);
        place(logo, logoW, logoH, cx - logoW / 2, cy - logoH / 2);
        logo.setAlpha(0f);
        logoIn(logo, w);

        // Status, progress and version.
        int bottom = (int) Math.max(h * 0.12f, dp(60f));
        TextView status = new TextView(getContext());
        status.setText("LOADING YOUR LIBRARY");
        status.setTextColor(Color.argb(140, 255, 255, 255));
        status.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, dp(wide ? 12.5f : 12f));
        status.setLetterSpacing(0.22f);
        status.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        status.setGravity(Gravity.CENTER);
        FrameLayout.LayoutParams statusLp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        statusLp.topMargin = h - bottom - (int) dp(34f);
        addView(status, statusLp);
        status.setAlpha(0.45f);
        ObjectAnimator pulse = ObjectAnimator.ofFloat(status, View.ALPHA, 0.45f, 0.85f);
        pulse.setDuration(1100);
        pulse.setStartDelay(1000);
        pulse.setRepeatCount(ObjectAnimator.INFINITE);
        pulse.setRepeatMode(ObjectAnimator.REVERSE);
        pulse.setInterpolator(new AccelerateDecelerateInterpolator());
        run(pulse);

        int trackW = (int) Math.min(w * 0.38f, dp(wide ? 230f : 200f));
        int trackH = Math.max(2, (int) dp(2f));
        View track = new View(getContext());
        GradientDrawable trackDrawable = new GradientDrawable();
        trackDrawable.setCornerRadius(trackH);
        trackDrawable.setColor(Color.argb(15, 255, 255, 255));
        track.setBackground(trackDrawable);
        place(track, trackW, trackH, cx - trackW / 2, h - bottom);
        View fill = new View(getContext());
        GradientDrawable fillDrawable = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
            new int[]{Color.rgb(0xc2, 0x41, 0x0c), ORANGE, Color.rgb(0xff, 0xb9, 0x8a)});
        fillDrawable.setCornerRadius(trackH);
        fill.setBackground(fillDrawable);
        place(fill, trackW, trackH, cx - trackW / 2, h - bottom);
        fill.setPivotX(0f);
        fill.setScaleX(0f);
        PropertyValuesHolder bar = PropertyValuesHolder.ofKeyframe(View.SCALE_X,
            Keyframe.ofFloat(0f, 0f), Keyframe.ofFloat(0.2f, 0.24f), Keyframe.ofFloat(0.55f, 0.58f),
            Keyframe.ofFloat(0.8f, 0.82f), Keyframe.ofFloat(1f, 1f));
        ObjectAnimator fillAnim = ObjectAnimator.ofPropertyValuesHolder(fill, bar);
        fillAnim.setDuration(2800);
        fillAnim.setStartDelay(300);
        fillAnim.setInterpolator(new DecelerateInterpolator(1.2f));
        run(fillAnim);

        if (version != null && !version.isEmpty()) {
            TextView ver = new TextView(getContext());
            ver.setText(version.toUpperCase());
            ver.setTextColor(Color.argb(82, 255, 255, 255));
            ver.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, dp(10.5f));
            ver.setLetterSpacing(0.14f);
            ver.setGravity(Gravity.CENTER);
            FrameLayout.LayoutParams verLp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            verLp.topMargin = h - (int) Math.max(h * 0.035f, dp(16f)) - (int) dp(12f);
            addView(ver, verLp);
            ver.setAlpha(0f);
            ObjectAnimator verIn = ObjectAnimator.ofFloat(ver, View.ALPHA, 0f, 1f);
            verIn.setDuration(600);
            verIn.setStartDelay(800);
            run(verIn);
        }
    }

    private Bitmap readLogo(int targetW) {
        try (InputStream in = getContext().getAssets().open("public/logo.png")) {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            byte[] data = readAll(in);
            BitmapFactory.decodeByteArray(data, 0, data.length, bounds);
            int sample = 1;
            while (bounds.outWidth / (sample * 2) >= targetW) sample *= 2;
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = sample;
            return BitmapFactory.decodeByteArray(data, 0, data.length, opts);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static byte[] readAll(InputStream in) throws java.io.IOException {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[16384];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        return out.toByteArray();
    }

    private void place(View view, int w, int h, int left, int top) {
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(w, h);
        lp.leftMargin = left;
        lp.topMargin = top;
        addView(view, lp);
    }

    private void run(Animator animator) {
        animators.add(animator);
        animator.start();
    }

    private void spin(View view) {
        ObjectAnimator a = ObjectAnimator.ofFloat(view, View.ROTATION, 0f, 360f);
        a.setDuration(4000);
        a.setInterpolator(new LinearInterpolator());
        a.setRepeatCount(ObjectAnimator.INFINITE);
        run(a);
    }

    private void pulseRing(View ring) {
        ring.setAlpha(0f);
        PropertyValuesHolder sx = PropertyValuesHolder.ofFloat(View.SCALE_X, 0.85f, 1.15f, 0.85f);
        PropertyValuesHolder sy = PropertyValuesHolder.ofFloat(View.SCALE_Y, 0.85f, 1.15f, 0.85f);
        PropertyValuesHolder al = PropertyValuesHolder.ofKeyframe(View.ALPHA,
            Keyframe.ofFloat(0f, 0.5f), Keyframe.ofFloat(0.5f, 0f), Keyframe.ofFloat(1f, 0f));
        ObjectAnimator a = ObjectAnimator.ofPropertyValuesHolder(ring, sx, sy, al);
        a.setDuration(2800);
        a.setStartDelay(600);
        a.setRepeatCount(ObjectAnimator.INFINITE);
        run(a);
    }

    private void addStreak(int w, int top, int width, long delay) {
        View streak = new View(getContext());
        GradientDrawable d = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
            new int[]{Color.TRANSPARENT, Color.argb(217, 255, 90, 20), Color.argb(230, 255, 185, 138), Color.TRANSPARENT});
        d.setCornerRadius(dp(2f));
        streak.setBackground(d);
        place(streak, width, Math.max(2, (int) dp(1.5f)), 0, top);
        streak.setAlpha(0f);
        PropertyValuesHolder tx = PropertyValuesHolder.ofFloat(View.TRANSLATION_X, -w * 0.4f, w * 1.4f);
        PropertyValuesHolder al = PropertyValuesHolder.ofKeyframe(View.ALPHA,
            Keyframe.ofFloat(0f, 0f), Keyframe.ofFloat(0.12f, 1f), Keyframe.ofFloat(0.7f, 0.9f), Keyframe.ofFloat(1f, 0f));
        ObjectAnimator a = ObjectAnimator.ofPropertyValuesHolder(streak, tx, al);
        a.setDuration(2600);
        a.setStartDelay(delay);
        a.setRepeatCount(ObjectAnimator.INFINITE);
        run(a);
    }

    private void rise(View dot, long delay) {
        PropertyValuesHolder ty = PropertyValuesHolder.ofFloat(View.TRANSLATION_Y, 0f, -dp(6f), -dp(45f));
        PropertyValuesHolder sc = PropertyValuesHolder.ofKeyframe(View.SCALE_X,
            Keyframe.ofFloat(0f, 0f), Keyframe.ofFloat(0.15f, 1f), Keyframe.ofFloat(1f, 0.3f));
        PropertyValuesHolder sc2 = PropertyValuesHolder.ofKeyframe(View.SCALE_Y,
            Keyframe.ofFloat(0f, 0f), Keyframe.ofFloat(0.15f, 1f), Keyframe.ofFloat(1f, 0.3f));
        PropertyValuesHolder al = PropertyValuesHolder.ofKeyframe(View.ALPHA,
            Keyframe.ofFloat(0f, 0f), Keyframe.ofFloat(0.15f, 1f), Keyframe.ofFloat(1f, 0f));
        ObjectAnimator a = ObjectAnimator.ofPropertyValuesHolder(dot, ty, sc, sc2, al);
        a.setDuration(2600);
        a.setStartDelay(delay);
        a.setRepeatCount(ObjectAnimator.INFINITE);
        run(a);
    }

    /** The mark flies in from the left, overshoots, recoils and settles. */
    private void logoIn(View logo, int w) {
        PropertyValuesHolder tx = PropertyValuesHolder.ofKeyframe(View.TRANSLATION_X,
            Keyframe.ofFloat(0f, -w * 1.2f), Keyframe.ofFloat(0.28f, 0f), Keyframe.ofFloat(0.34f, w * 0.04f),
            Keyframe.ofFloat(0.46f, -w * 0.03f), Keyframe.ofFloat(0.58f, w * 0.012f), Keyframe.ofFloat(0.72f, -w * 0.004f),
            Keyframe.ofFloat(1f, 0f));
        PropertyValuesHolder sx = PropertyValuesHolder.ofKeyframe(View.SCALE_X,
            Keyframe.ofFloat(0f, 1.3f), Keyframe.ofFloat(0.28f, 1f), Keyframe.ofFloat(0.34f, 0.92f),
            Keyframe.ofFloat(0.46f, 1.07f), Keyframe.ofFloat(0.58f, 0.97f), Keyframe.ofFloat(0.72f, 1.01f),
            Keyframe.ofFloat(1f, 1f));
        PropertyValuesHolder sy = PropertyValuesHolder.ofKeyframe(View.SCALE_Y,
            Keyframe.ofFloat(0f, 1.3f), Keyframe.ofFloat(0.28f, 1f), Keyframe.ofFloat(0.34f, 1.06f),
            Keyframe.ofFloat(0.46f, 0.96f), Keyframe.ofFloat(0.58f, 1.02f), Keyframe.ofFloat(0.72f, 0.995f),
            Keyframe.ofFloat(1f, 1f));
        PropertyValuesHolder al = PropertyValuesHolder.ofKeyframe(View.ALPHA,
            Keyframe.ofFloat(0f, 0f), Keyframe.ofFloat(0.05f, 1f), Keyframe.ofFloat(1f, 1f));
        ObjectAnimator a = ObjectAnimator.ofPropertyValuesHolder(logo, tx, sx, sy, al);
        a.setDuration(1050);
        a.setStartDelay(100);
        a.setInterpolator(new DecelerateInterpolator(1.4f));
        run(a);
    }

    private void fadeOut() {
        if (dismissed) return;
        dismissed = true;
        handler.removeCallbacksAndMessages(null);
        ObjectAnimator out = ObjectAnimator.ofFloat(this, View.ALPHA, 1f, 0f);
        out.setDuration(280);
        out.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                for (Animator a : animators) a.cancel();
                animators.clear();
                ViewGroup parent = (ViewGroup) getParent();
                if (parent != null) parent.removeView(NativeBootSplash.this);
            }
        });
        out.start();
    }

    /** Two quarter arcs, the brighter one leading, rotated by the parent animator. */
    private static final class ArcView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF box = new RectF();

        ArcView(Context context) {
            super(context);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Math.max(1f, context.getResources().getDisplayMetrics().density));
            paint.setStrokeCap(Paint.Cap.ROUND);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float pad = paint.getStrokeWidth();
            box.set(pad, pad, getWidth() - pad, getHeight() - pad);
            paint.setColor(Color.argb(64, 255, 90, 20));
            canvas.drawArc(box, -90f, 90f, false, paint);
            paint.setColor(Color.argb(20, 255, 90, 20));
            canvas.drawArc(box, 0f, 90f, false, paint);
        }
    }
}
