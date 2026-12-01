package com.servermanagerportal.mediaplayer;

import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * The app's own toast, in place of Android's grey system one (which showed the launcher icon and the system font):
 * a dark rounded pill near the bottom of the screen with an amber tick (or a red mark for an error), in the app font.
 * It slides up and fades in, stays a moment, then fades out. A newer message replaces the one showing.
 */
final class AppToast {

    private static final long SHOW_MS = 2600L;

    private AppToast() {}

    static void show(Activity activity, String text, boolean error) {
        if (activity == null || text == null || text.trim().isEmpty() || activity.isFinishing()) return;
        activity.runOnUiThread(() -> {
            try {
                ViewGroup root = activity.findViewById(android.R.id.content);
                if (root == null) return;
                View old = root.findViewWithTag(AppToast.class);
                if (old != null) {
                    old.animate().cancel();
                    root.removeView(old);
                }
                View pill = build(activity, text.trim(), error);
                pill.setTag(AppToast.class);
                float u = root.getWidth() > 0 ? root.getWidth() / 1920f : activity.getResources().getDisplayMetrics().widthPixels / 1920f;
                FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
                lp.bottomMargin = Math.round(64 * u);
                root.addView(pill, lp);
                // Above the native screens (rows, menus, dialogs) that sit in the same content view.
                pill.setTranslationZ(1000f);
                pill.bringToFront();
                pill.setAlpha(0f);
                pill.setTranslationY(24 * u);
                pill.animate().alpha(1f).translationY(0f).setDuration(220).start();
                pill.postDelayed(() -> pill.animate().alpha(0f).translationY(12 * u).setDuration(260)
                    .withEndAction(() -> {
                        if (pill.getParent() == root) root.removeView(pill);
                    }).start(), SHOW_MS);
            } catch (Throwable ignored) {
                android.util.Log.w("SPSwallowed", "AppToast " + ignored.getClass().getSimpleName());
            }
        });
    }

    private static View build(Context context, String text, boolean error) {
        float u = context.getResources().getDisplayMetrics().widthPixels / 1920f;
        LinearLayout pill = new LinearLayout(context);
        pill.setOrientation(LinearLayout.HORIZONTAL);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        pill.setPadding(Math.round(16 * u), Math.round(14 * u), Math.round(28 * u), Math.round(14 * u));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.argb(242, 20, 23, 31));
        bg.setCornerRadius(999f);
        bg.setStroke(Math.max(1, Math.round(1.5f * u)), Color.argb(38, 255, 255, 255));
        pill.setBackground(bg);
        pill.setElevation(18 * u);
        pill.addView(new Mark(context, error), new LinearLayout.LayoutParams(Math.round(36 * u), Math.round(36 * u)));
        TextView t = new TextView(context);
        t.setText(text);
        t.setTextColor(Color.WHITE);
        t.setTextSize(TypedValue.COMPLEX_UNIT_PX, 21 * u);
        t.setTypeface(NativeFonts.face(context, 600));
        t.setIncludeFontPadding(false);
        t.setMaxLines(2);
        t.setMaxWidth(Math.round(900 * u));
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tp.leftMargin = Math.round(14 * u);
        pill.addView(t, tp);
        return pill;
    }

    /** Amber circle with a tick, or red with an exclamation mark. */
    private static final class Mark extends View {
        private final boolean error;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();

        Mark(Context context, boolean error) {
            super(context);
            this.error = error;
        }

        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth();
            float h = getHeight();
            float r = Math.min(w, h) / 2f;
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(error ? Color.rgb(239, 68, 68) : Color.rgb(247, 198, 0));
            c.drawCircle(w / 2f, h / 2f, r, paint);
            paint.setColor(error ? Color.WHITE : Color.rgb(17, 17, 20));
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(r * 0.2f);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
            if (error) {
                c.drawLine(w / 2f, h / 2f - r * 0.45f, w / 2f, h / 2f + r * 0.1f, paint);
                paint.setStyle(Paint.Style.FILL);
                c.drawCircle(w / 2f, h / 2f + r * 0.42f, r * 0.11f, paint);
            } else {
                path.reset();
                path.moveTo(w / 2f - r * 0.42f, h / 2f + r * 0.02f);
                path.lineTo(w / 2f - r * 0.1f, h / 2f + r * 0.34f);
                path.lineTo(w / 2f + r * 0.45f, h / 2f - r * 0.3f);
                c.drawPath(path, paint);
            }
        }
    }
}
