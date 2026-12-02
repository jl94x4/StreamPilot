package com.servermanagerportal.mediaplayer;

import android.animation.ObjectAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONObject;

/**
 * A bottom sheet drawn natively over the native phone title page (the web sheets it replaces were mounted in the page
 * underneath). Kinds: "stars" (rating). Taps are reported through {@link Listener} and the sheet closes itself.
 */
final class NativePhoneSheet extends FrameLayout {

    interface Listener {
        void onResult(String id);
    }

    private final float d;
    private final LinearLayout panel;
    private final Listener listener;
    private boolean closing;
    private float dragStartY;
    private boolean dragging;

    NativePhoneSheet(Context context, JSONObject spec, Listener listener) {
        super(context);
        this.listener = listener;
        d = context.getResources().getDisplayMetrics().density;
        setBackgroundColor(0x99000000);
        setClickable(true);
        setFocusableInTouchMode(true);
        setOnClickListener(v -> close("sheet:close"));
        setOnKeyListener((v, keyCode, event) -> {
            if (keyCode == KeyEvent.KEYCODE_BACK && event.getAction() == KeyEvent.ACTION_UP) {
                close("sheet:close");
                return true;
            }
            return keyCode == KeyEvent.KEYCODE_BACK;
        });

        panel = new LinearLayout(context);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setGravity(Gravity.CENTER_HORIZONTAL);
        panel.setClickable(true);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.BLACK);
        float r = dp(28);
        bg.setCornerRadii(new float[] {r, r, r, r, 0, 0, 0, 0});
        panel.setBackground(bg);
        panel.setPadding(dp(24), dp(12), dp(24), dp(20));
        panel.setOnApplyWindowInsetsListener((v, insets) -> {
            int bottom = insets.getSystemWindowInsetBottom();
            panel.setPadding(dp(24), dp(12), dp(24), Math.max(dp(20), bottom));
            return insets;
        });
        FrameLayout.LayoutParams pp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
        addView(panel, pp);

        View handle = new View(context);
        GradientDrawable hb = new GradientDrawable();
        hb.setColor(0x59FFFFFF);
        hb.setCornerRadius(dp(2));
        handle.setBackground(hb);
        panel.addView(handle, new LinearLayout.LayoutParams(dp(44), dp(4)));

        float sc = NativePhoneTheme.scale();
        String title = spec.optString("title");
        if (!title.isEmpty()) {
            TextView t = text(title, 17.6f * sc, Color.WHITE, 700);
            t.setGravity(Gravity.CENTER);
            t.setMaxLines(2);
            t.setEllipsize(android.text.TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            tp.topMargin = dp(16);
            panel.addView(t, tp);
        }

        if ("stars".equals(spec.optString("kind"))) buildStars(context, spec, sc);
    }

    private void buildStars(Context context, JSONObject spec, float sc) {
        final int stars = Math.max(0, Math.min(5, spec.optInt("stars", 0)));
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER);
        for (int i = 1; i <= 5; i++) {
            final int n = i;
            StarView sv = new StarView(context, stars >= i);
            sv.setPadding(dp(6), dp(6), dp(6), dp(6));
            sv.setContentDescription(String.valueOf(i));
            sv.setOnClickListener(v -> close("sheet:rate:" + n));
            row.addView(sv, new LinearLayout.LayoutParams(dp(48), dp(48)));
        }
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rp.topMargin = dp(16);
        panel.addView(row, rp);
        String clear = spec.optString("clearLabel");
        if (stars > 0 && !clear.isEmpty()) {
            TextView c = text(clear, 14f * sc, 0xA6FFFFFF, 700);
            c.setGravity(Gravity.CENTER);
            c.setPadding(dp(16), dp(8), dp(16), dp(8));
            c.setOnClickListener(v -> close("sheet:rate:0"));
            LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            cp.topMargin = dp(16);
            panel.addView(c, cp);
        }
    }

    private TextView text(String s, float sp, int color, int weight) {
        TextView tv = new TextView(getContext());
        tv.setText(s);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, sp);
        tv.setTextColor(color);
        tv.setTypeface(NativePhoneTheme.face(getContext(), weight), Typeface.NORMAL);
        tv.setIncludeFontPadding(false);
        return tv;
    }

    private int dp(float v) {
        return Math.round(v * d);
    }

    /** Slide up from the bottom and take focus so Back closes the sheet. */
    void open() {
        requestFocus();
        requestApplyInsets();
        panel.setTranslationY(dp(400));
        post(() -> {
            panel.setTranslationY(panel.getHeight() > 0 ? panel.getHeight() : dp(400));
            ObjectAnimator.ofFloat(panel, "translationY", panel.getTranslationY(), 0f).setDuration(220).start();
        });
    }

    void close(String result) {
        if (closing) return;
        closing = true;
        ObjectAnimator a = ObjectAnimator.ofFloat(panel, "translationY", panel.getTranslationY(), panel.getHeight());
        a.setDuration(160);
        a.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(android.animation.Animator animation) {
                if (getParent() instanceof ViewGroup) ((ViewGroup) getParent()).removeView(NativePhoneSheet.this);
                if (listener != null) listener.onResult(result);
            }
        });
        a.start();
    }

    /** Dragging the panel down closes it. */
    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        int act = ev.getActionMasked();
        if (act == MotionEvent.ACTION_DOWN) {
            dragStartY = ev.getRawY();
            dragging = false;
        } else if (act == MotionEvent.ACTION_MOVE && !closing) {
            float dy = ev.getRawY() - dragStartY;
            if (dy > dp(8) && ev.getY() >= panel.getTop()) dragging = true;
            if (dragging) panel.setTranslationY(Math.max(0f, dy));
        } else if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) {
            if (dragging) {
                dragging = false;
                if (panel.getTranslationY() > dp(80)) close("sheet:close");
                else ObjectAnimator.ofFloat(panel, "translationY", panel.getTranslationY(), 0f).setDuration(120).start();
                return true;
            }
        }
        return super.dispatchTouchEvent(ev);
    }

    /** Lucide's star: outline, filled with the accent colour when it is part of the current rating. */
    private static final class StarView extends View {
        private final boolean on;
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();

        StarView(Context context, boolean on) {
            super(context);
            this.on = on;
            fill.setStyle(Paint.Style.FILL);
            fill.setColor(NativePhoneTheme.accent);
            line.setStyle(Paint.Style.STROKE);
            line.setStrokeJoin(Paint.Join.ROUND);
            line.setStrokeCap(Paint.Cap.ROUND);
            line.setColor(on ? NativePhoneTheme.accent : 0x66FFFFFF);
            float[] p = {12, 2, 15.09f, 8.26f, 22, 9.27f, 17, 14.14f, 18.18f, 21.02f, 12, 17.77f, 5.82f, 21.02f, 7, 14.14f, 2, 9.27f, 8.91f, 8.26f};
            path.moveTo(p[0], p[1]);
            for (int i = 2; i < p.length; i += 2) path.lineTo(p[i], p[i + 1]);
            path.close();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float w = getWidth() - getPaddingLeft() - getPaddingRight();
            float h = getHeight() - getPaddingTop() - getPaddingBottom();
            float s = Math.min(w, h) / 24f;
            canvas.save();
            canvas.translate(getPaddingLeft() + (w - 24f * s) / 2f, getPaddingTop() + (h - 24f * s) / 2f);
            canvas.scale(s, s);
            line.setStrokeWidth(2f);
            if (on) canvas.drawPath(path, fill);
            canvas.drawPath(path, line);
            canvas.restore();
        }
    }
}
