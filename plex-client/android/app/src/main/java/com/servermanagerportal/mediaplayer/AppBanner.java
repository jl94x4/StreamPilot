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
 * The TV "server unreachable" banner (web: PlayerOfflineBanner): a dark pill at the top centre with an amber wifi-off mark,
 * the servers that did not answer, the saved-Home note and "Retrying". Shown until [hide]; a new call replaces the text.
 */
final class AppBanner {

    private AppBanner() {}

    static void show(Activity activity, String title, String sub, String retrying) {
        if (activity == null || activity.isFinishing()) return;
        activity.runOnUiThread(() -> {
            try {
                ViewGroup root = activity.findViewById(android.R.id.content);
                if (root == null) return;
                View old = root.findViewWithTag(AppBanner.class);
                if (old != null) root.removeView(old);
                View pill = build(activity, title, sub, retrying);
                pill.setTag(AppBanner.class);
                float u = activity.getResources().getDisplayMetrics().widthPixels / 1920f;
                FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
                lp.topMargin = Math.round(15 * u);
                root.addView(pill, lp);
                pill.setTranslationZ(900f);
                pill.bringToFront();
            } catch (Throwable ignored) {
                android.util.Log.w("SPSwallowed", "AppBanner " + ignored.getClass().getSimpleName());
            }
        });
    }

    static void hide(Activity activity) {
        if (activity == null) return;
        activity.runOnUiThread(() -> {
            ViewGroup root = activity.findViewById(android.R.id.content);
            View old = root == null ? null : root.findViewWithTag(AppBanner.class);
            if (old != null) root.removeView(old);
        });
    }

    private static View build(Context context, String title, String sub, String retrying) {
        float u = context.getResources().getDisplayMetrics().widthPixels / 1920f;
        LinearLayout pill = new LinearLayout(context);
        pill.setOrientation(LinearLayout.HORIZONTAL);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        pill.setPadding(Math.round(20 * u), Math.round(10 * u), Math.round(20 * u), Math.round(10 * u));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.argb(230, 11, 16, 24));
        bg.setCornerRadius(999f);
        bg.setStroke(Math.max(1, Math.round(u)), Color.argb(64, 252, 211, 77));
        pill.setBackground(bg);
        pill.setElevation(14 * u);
        pill.addView(new WifiOff(context), new LinearLayout.LayoutParams(Math.round(25 * u), Math.round(25 * u)));
        LinearLayout col = new LinearLayout(context);
        col.setOrientation(LinearLayout.VERTICAL);
        TextView t = text(context, title, 20 * u, 700, Color.WHITE);
        TextView s = text(context, sub, 17.5f * u, 400, Color.argb(140, 255, 255, 255));
        col.addView(t);
        col.addView(s);
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cp.leftMargin = Math.round(15 * u);
        pill.addView(col, cp);
        if (retrying != null && !retrying.isEmpty()) {
            TextView r = text(context, retrying, 17.5f * u, 600, Color.argb(153, 255, 255, 255));
            LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rp.leftMargin = Math.round(18 * u);
            rp.rightMargin = Math.round(8 * u);
            pill.addView(r, rp);
        }
        return pill;
    }

    private static TextView text(Context c, String s, float px, int weight, int color) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextColor(color);
        t.setTextSize(TypedValue.COMPLEX_UNIT_PX, px);
        t.setTypeface(NativeFonts.face(c, weight));
        t.setIncludeFontPadding(false);
        t.setSingleLine(true);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        return t;
    }

    /** lucide wifi-off, amber. */
    private static final class WifiOff extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

        WifiOff(Context c) {
            super(c);
        }

        @Override
        protected void onDraw(Canvas c) {
            float u = getWidth() / 24f;
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(2f * u);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeJoin(Paint.Join.ROUND);
            p.setColor(Color.rgb(252, 211, 77));
            c.drawLine(2 * u, 2 * u, 22 * u, 22 * u, p);
            c.drawLine(12 * u, 20 * u, 12.01f * u, 20 * u, p);
            Path a = new Path();
            a.moveTo(8.5f * u, 16.4f * u);
            a.quadTo(12 * u, 13.4f * u, 15.5f * u, 16.4f * u);
            c.drawPath(a, p);
            Path b = new Path();
            b.moveTo(5 * u, 12.9f * u);
            b.quadTo(7 * u, 11.2f * u, 10.7f * u, 10.2f * u);
            c.drawPath(b, p);
            Path d = new Path();
            d.moveTo(19 * u, 12.9f * u);
            d.quadTo(17.6f * u, 11.7f * u, 15.5f * u, 10.7f * u);
            c.drawPath(d, p);
            Path e = new Path();
            e.moveTo(2 * u, 8.8f * u);
            e.quadTo(4 * u, 7 * u, 7 * u, 6 * u);
            c.drawPath(e, p);
            Path f = new Path();
            f.moveTo(22 * u, 8.8f * u);
            f.quadTo(17 * u, 3.7f * u, 10.5f * u, 4.3f * u);
            c.drawPath(f, p);
        }
    }
}
