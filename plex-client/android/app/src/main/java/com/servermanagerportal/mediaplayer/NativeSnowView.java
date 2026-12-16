package com.servermanagerportal.mediaplayer;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.os.SystemClock;
import android.view.View;

import java.util.Random;

/**
 * The Christmas theme's snow on Home (and the title pages drawn over it): a few dozen soft flakes drifting down over the
 * backdrop, under the billboard copy and the rows. Kept cheap for the Fire TV: it redraws only itself, at about 30 frames a second, and holds still for a moment
 * after every remote press so a press frame never pays for snow. Off with Reduce motion, in Browse, under the screensaver and while the player is open.
 */
final class NativeSnowView extends View {
    /** Uptime of the last remote press (MainActivity). */
    static volatile long lastKey;
    private static final long HOLD_AFTER_KEY_MS = 450;
    private static final long FRAME_MS = 33;
    private static final int FLAKES = 44;

    interface Gate {
        boolean showing();
    }

    private final Gate gate;
    private final float density;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Random random = new Random();
    private final float[] x = new float[FLAKES];
    private final float[] y = new float[FLAKES];
    private final float[] r = new float[FLAKES];
    private final float[] speed = new float[FLAKES];
    private final float[] sway = new float[FLAKES];
    private final float[] phase = new float[FLAKES];
    private final int[] alpha = new int[FLAKES];
    private boolean seeded;
    private boolean running;
    private long last;

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (!running) return;
            long now = SystemClock.uptimeMillis();
            if (now - lastKey >= HOLD_AFTER_KEY_MS && gate.showing() && isShown() && !NativeScreensaver.INSTANCE.isShowing()
                && !PlayerBridge.get().isPlayerForeground()) {
                step(Math.min(50L, now - last) / 1000f);
                invalidate();
            }
            last = now;
            postDelayed(this, FRAME_MS);
        }
    };

    NativeSnowView(Context context, Gate gate) {
        super(context);
        this.gate = gate;
        density = context.getResources().getDisplayMetrics().density;
        paint.setColor(0xFFFFFFFF);
        setFocusable(false);
        setClickable(false);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    private void seed(int w, int h) {
        for (int i = 0; i < FLAKES; i++) place(i, w, random.nextFloat() * h);
        seeded = true;
    }

    private void place(int i, int w, float top) {
        float depth = random.nextFloat(); // 0 far, 1 near: near flakes are bigger, brighter and faster
        x[i] = random.nextFloat() * w;
        y[i] = top;
        r[i] = (1.2f + depth * 2.6f) * density;
        speed[i] = (18f + depth * 42f) * density;
        sway[i] = (6f + random.nextFloat() * 14f) * density;
        phase[i] = random.nextFloat() * 6.283f;
        alpha[i] = 70 + Math.round(depth * 120f);
    }

    private void step(float dt) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;
        if (!seeded) seed(w, h);
        for (int i = 0; i < FLAKES; i++) {
            y[i] += speed[i] * dt;
            phase[i] += dt * 0.9f;
            if (y[i] - r[i] > h) place(i, w, -r[i] - random.nextFloat() * 40f * density);
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (!seeded || NativeMotion.reduce) return;
        for (int i = 0; i < FLAKES; i++) {
            paint.setAlpha(alpha[i]);
            canvas.drawCircle(x[i] + (float) Math.sin(phase[i]) * sway[i], y[i], r[i], paint);
        }
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (NativeMotion.reduce) return;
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
