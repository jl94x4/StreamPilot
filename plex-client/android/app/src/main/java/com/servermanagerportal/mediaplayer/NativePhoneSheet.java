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
    private final NativeHomeImages images;
    /** The view that slides / fades in: the bottom panel, or the centred card of the resume dialog. */
    private View animated;
    private boolean centred;
    private int padH = 24;
    private float padTop = 12f;
    private float padBottom = 20f;
    private float handleW = 44f;
    private float handleH = 4f;
    private float titleTop = 16f;
    private float titleSp = 17.6f;
    private boolean closing;
    private float dragStartY;
    private boolean dragging;

    NativePhoneSheet(Context context, JSONObject spec, NativeHomeImages images, Listener listener) {
        super(context);
        this.listener = listener;
        this.images = images;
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
        animated = panel;
        if ("confirm".equals(spec.optString("kind"))) {
            centred = true;
            buildConfirm(context, spec);
            return;
        }
        if ("resume".equals(spec.optString("kind")) || "versions".equals(spec.optString("kind"))) {
            centred = true;
            buildResume(context, spec);
            return;
        }
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setGravity(Gravity.CENTER_HORIZONTAL);
        panel.setClickable(true);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(NativeMenuView.SURFACE);
        float r = "pick".equals(spec.optString("kind")) ? dp(20) : dp(28);
        bg.setCornerRadii(new float[] {r, r, r, r, 0, 0, 0, 0});
        bg.setStroke(Math.max(1, dp(1)), NativeMenuView.EDGE);
        panel.setBackground(bg);
        // the picker lists (season / episode) use their own paddings and type size, set before the panel is laid out
        if ("pick".equals(spec.optString("kind"))) { padH = 16; padTop = 8.8f; padBottom = 14.4f; handleW = 36f; handleH = 3.52f; titleTop = 14.4f; titleSp = 16.8f; }
        panel.setPadding(dp(padH), dp(padTop), dp(padH), dp(padBottom));
        panel.setOnApplyWindowInsetsListener((v, insets) -> {
            int bottom = insets.getSystemWindowInsetBottom();
            panel.setPadding(dp(padH), dp(padTop), dp(padH), Math.max(dp(padBottom), bottom));
            return insets;
        });
        FrameLayout.LayoutParams pp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
        addView(panel, pp);

        View handle = new View(context);
        GradientDrawable hb = new GradientDrawable();
        hb.setColor(0x59FFFFFF);
        hb.setCornerRadius(dp(2));
        handle.setBackground(hb);
        panel.addView(handle, new LinearLayout.LayoutParams(dp(handleW), Math.max(1, dp(handleH))));

        float sc = NativePhoneTheme.scale();
        String title = spec.optString("title");
        if (!title.isEmpty()) {
            TextView t = text(title, titleSp * sc, Color.WHITE, 700);
            t.setGravity(Gravity.CENTER);
            t.setMaxLines(2);
            t.setEllipsize(android.text.TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            tp.topMargin = dp(titleTop);
            panel.addView(t, tp);
        }

        if ("stars".equals(spec.optString("kind"))) buildStars(context, spec, sc);
        else if ("menu".equals(spec.optString("kind"))) buildMenu(context, spec, sc);
        else if ("pick".equals(spec.optString("kind"))) buildPick(context, spec, sc);
    }

    /** The "More" sheet: title, then every row the web menu rendered (items with icon + optional chevron, the star row, hairlines). */
    /**
     * The season / episode picker (web `PhoneSheet`): a list of rows, a hairline between them and one under the last, and optional
     * "Go to ..." pills below. Rows: {id, art:"season"|"episode", img, title, date, summary, badge, watched, progress, spoiler, current};
     * a row reports "sheet:pick:<id>", a pill "sheet:foot:<id>". The page's accent colour comes in `accent` ("r g b").
     */
    private void buildPick(Context context, JSONObject spec, float sc) {
        padH = 16;
        int accent = NativeTheme.accent;
        java.util.regex.Matcher am = java.util.regex.Pattern.compile("(\\d+) (\\d+) (\\d+)").matcher(spec.optString("accent"));
        if (am.matches()) accent = Color.rgb(Integer.parseInt(am.group(1)), Integer.parseInt(am.group(2)), Integer.parseInt(am.group(3)));
        final int maxPx = (int) (getResources().getDisplayMetrics().heightPixels * 0.72f) - dp(spec.optJSONArray("footer") != null ? 150 : 90);
        android.widget.ScrollView sv = new android.widget.ScrollView(context) {
            @Override
            protected void onMeasure(int w, int h) {
                super.onMeasure(w, MeasureSpec.makeMeasureSpec(maxPx, MeasureSpec.AT_MOST));
            }
        };
        sv.setVerticalScrollBarEnabled(false);
        sv.setOverScrollMode(View.OVER_SCROLL_NEVER);
        LinearLayout list = new LinearLayout(context);
        list.setOrientation(LinearLayout.VERTICAL);
        sv.addView(list, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams svp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        svp.topMargin = dp(8);
        panel.addView(sv, svp);
        org.json.JSONArray rows = spec.optJSONArray("rows");
        View current = null;
        for (int i = 0; rows != null && i < rows.length(); i++) {
            JSONObject r = rows.optJSONObject(i);
            if (r == null) continue;
            if (i > 0) list.addView(hairline(context));
            View row = "season".equals(r.optString("art")) ? pickSeasonRow(context, r, sc, accent) : pickEpisodeRow(context, r, sc, accent);
            final String id = "sheet:pick:" + r.optString("id");
            row.setOnClickListener(v -> close(id));
            list.addView(row);
            if (r.optBoolean("current")) current = row;
        }
        list.addView(hairline(context));
        final View focus = current;
        if (focus != null) sv.post(() -> sv.scrollTo(0, Math.max(0, focus.getTop() - (sv.getHeight() - focus.getHeight()) / 2)));
        org.json.JSONArray foot = spec.optJSONArray("footer");
        if (foot != null && foot.length() > 0) {
            LinearLayout fr = new LinearLayout(context);
            fr.setOrientation(LinearLayout.HORIZONTAL);
            fr.setPadding(dp(8), 0, dp(8), 0);
            for (int i = 0; i < foot.length(); i++) {
                JSONObject f = foot.optJSONObject(i);
                if (f == null) continue;
                TextView pill = text(f.optString("label"), 15f * sc, Color.WHITE, 500);
                pill.setGravity(Gravity.CENTER);
                pill.setSingleLine(true);
                pill.setEllipsize(android.text.TextUtils.TruncateAt.END);
                pill.setPadding(dp(12), dp(11.2f), dp(12), dp(11.2f));
                GradientDrawable pb = new GradientDrawable();
                pb.setColor(0x1FFFFFFF);
                pb.setCornerRadius(dp(999));
                pill.setBackground(pb);
                final String fid = "sheet:foot:" + f.optString("id");
                pill.setOnClickListener(v -> close(fid));
                LinearLayout.LayoutParams pl = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                if (i > 0) pl.leftMargin = dp(9.6f);
                fr.addView(pill, pl);
            }
            LinearLayout.LayoutParams frp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            frp.topMargin = dp(12.8f);
            panel.addView(fr, frp);
        }
    }

    private View hairline(Context context) {
        View ln = new View(context);
        ln.setBackgroundColor(0x1AFFFFFF);
        ln.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(1))));
        return ln;
    }

    private View pickSeasonRow(Context context, JSONObject r, float sc, int accent) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(8.8f), 0, dp(8.8f));
        row.setClickable(true);
        android.widget.ImageView img = new android.widget.ImageView(context);
        img.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
        GradientDrawable ib = new GradientDrawable();
        ib.setColor(0x0FFFFFFF);
        ib.setCornerRadius(dp(4.8f));
        img.setBackground(ib);
        img.setClipToOutline(true);
        img.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override
            public void getOutline(View v, android.graphics.Outline out) { out.setRoundRect(0, 0, v.getWidth(), v.getHeight(), dp(4.8f)); }
        });
        if (!r.optString("img").isEmpty()) images.load(r.optString("img"), img, dp(43.2f) * 2, dp(64.8f) * 2);
        row.addView(img, new LinearLayout.LayoutParams(dp(43.2f), dp(64.8f)));
        LinearLayout tx = pickText(context, r, sc, accent);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tp.leftMargin = dp(13.6f);
        row.addView(tx, tp);
        if (r.optBoolean("current")) {
            LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(dp(20), dp(20));
            cp.leftMargin = dp(13.6f);
            row.addView(new IconView(context, new String[] {"M20 6 9 17l-5-5"}, false, accent), cp);
        }
        return row;
    }

    private LinearLayout pickText(Context context, JSONObject r, float sc, int accent) {
        LinearLayout tx = new LinearLayout(context);
        tx.setOrientation(LinearLayout.VERTICAL);
        TextView title = text(r.optString("title"), 15f * sc, r.optBoolean("current") ? accent : Color.WHITE, 500);
        title.setSingleLine(true);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        tx.addView(title);
        if (!r.optString("date").isEmpty()) {
            TextView dt = text(r.optString("date"), 13f * sc, 0x99FFFFFF, 400);
            dt.setSingleLine(true);
            tx.addView(dt);
        }
        if (!r.optString("summary").isEmpty()) {
            TextView sm = text(r.optString("summary"), 13f * sc, 0x99FFFFFF, 400);
            sm.setMaxLines(2);
            sm.setEllipsize(android.text.TextUtils.TruncateAt.END);
            tx.addView(sm);
        }
        return tx;
    }

    private View pickEpisodeRow(Context context, JSONObject r, float sc, int accent) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.TOP);
        row.setPadding(0, dp(11.2f), 0, dp(11.2f));
        row.setClickable(true);
        FrameLayout art = new FrameLayout(context);
        GradientDrawable ab = new GradientDrawable();
        ab.setColor(0x59000000);
        ab.setCornerRadius(dp(7.2f));
        art.setBackground(ab);
        art.setClipToOutline(true);
        art.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override
            public void getOutline(View v, android.graphics.Outline out) { out.setRoundRect(0, 0, v.getWidth(), v.getHeight(), dp(7.2f)); }
        });
        android.widget.ImageView img = new android.widget.ImageView(context);
        img.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
        art.addView(img, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        NativePhoneTheme.spoiler(img, r.optBoolean("spoiler", false));
        if (!r.optString("img").isEmpty()) images.load(r.optString("img"), img, dp(124.8f) * 2, dp(70.2f) * 2);
        if (!r.optString("badge").isEmpty()) {
            TextView bt = text(r.optString("badge"), 12f * sc, Color.WHITE, 500);
            bt.setGravity(Gravity.CENTER);
            bt.setPadding(dp(7.2f), dp(1.9f), dp(7.2f), dp(1.9f));
            GradientDrawable bb = new GradientDrawable();
            bb.setColor(0xB8000000);
            float cr = dp(7.2f);
            bb.setCornerRadii(new float[] {0, 0, 0, 0, 0, 0, cr, cr});
            bt.setBackground(bb);
            art.addView(bt, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.END));
        }
        double prog = r.optDouble("progress", 0);
        if (prog > 0) {
            FrameLayout bar = new FrameLayout(context);
            bar.setBackgroundColor(0x80000000);
            View fill = new View(context);
            fill.setBackgroundColor(accent);
            bar.addView(fill, new FrameLayout.LayoutParams(Math.round(dp(124.8f) * (float) Math.min(1, prog)), ViewGroup.LayoutParams.MATCH_PARENT));
            art.addView(bar, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(3.2f)), Gravity.BOTTOM));
        }
        if (r.optBoolean("watched")) {
            NativePhoneTheme.Tick tick = new NativePhoneTheme.Tick(context);
            FrameLayout.LayoutParams tp = new FrameLayout.LayoutParams(dp(16), dp(16), Gravity.BOTTOM | Gravity.START);
            tp.leftMargin = dp(4.8f);
            tp.bottomMargin = dp(4.8f + (prog > 0 ? 0 : 0));
            art.addView(tick, tp);
        }
        row.addView(art, new LinearLayout.LayoutParams(dp(124.8f), dp(70.2f)));
        LinearLayout tx = pickText(context, r, sc, accent);
        LinearLayout.LayoutParams xp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        xp.leftMargin = dp(13.6f);
        row.addView(tx, xp);
        return row;
    }

    private void buildMenu(Context context, JSONObject spec, float sc) {
        padH = 0;
        panel.setPadding(0, dp(12), 0, dp(20));
        String subtitle = spec.optString("subtitle");
        if (!subtitle.isEmpty()) {
            TextView st = text(subtitle, 14f * sc, 0x99FFFFFF, 400);
            st.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            sp.topMargin = dp(2);
            panel.addView(st, sp);
        }
        final int maxPx = (int) (getResources().getDisplayMetrics().heightPixels * 0.5f);
        android.widget.ScrollView sv = new android.widget.ScrollView(context) {
            @Override
            protected void onMeasure(int w, int h) {
                super.onMeasure(w, MeasureSpec.makeMeasureSpec(maxPx, MeasureSpec.AT_MOST));
            }
        };
        sv.setVerticalScrollBarEnabled(false);
        sv.setOverScrollMode(View.OVER_SCROLL_NEVER);
        LinearLayout list = new LinearLayout(context);
        list.setOrientation(LinearLayout.VERTICAL);
        sv.addView(list, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams svp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        svp.topMargin = dp(12);
        panel.addView(sv, svp);

        org.json.JSONArray rows = spec.optJSONArray("rows");
        if (rows == null) return;
        for (int i = 0; i < rows.length(); i++) {
            JSONObject r = rows.optJSONObject(i);
            if (r == null) continue;
            String k = r.optString("k");
            if ("line".equals(k)) {
                View ln = new View(context);
                ln.setBackgroundColor(0x1AFFFFFF);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(1)));
                lp.topMargin = dp(6);
                lp.bottomMargin = dp(6);
                list.addView(ln, lp);
            } else if ("rate".equals(k)) {
                list.addView(menuRate(context, r, sc));
            } else {
                list.addView(menuItem(context, r, sc));
            }
        }
    }

    private View menuItem(Context context, JSONObject r, float sc) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(20), dp(12), dp(20), dp(12));
        row.setMinimumHeight(dp(52));
        boolean disabled = r.optBoolean("disabled");
        if (disabled) row.setAlpha(0.5f);
        else {
            row.setClickable(true);
            row.setForeground(pressed());
            final String id = "sheet:menu:" + r.optInt("id");
            row.setOnClickListener(v -> close(id));
        }
        android.widget.ImageView icon = new android.widget.ImageView(context);
        android.graphics.Bitmap bm = decode(r.optString("icon"));
        if (bm != null) {
            icon.setImageBitmap(bm);
            row.addView(icon, new LinearLayout.LayoutParams(dp(20), dp(20)));
        }
        TextView label = text(r.optString("label"), 14.7f * sc, Color.WHITE, 500);
        label.setMaxLines(2);
        label.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.leftMargin = bm != null ? dp(16) : 0;
        row.addView(label, lp);
        if (r.optBoolean("current")) {
            row.addView(new IconView(context, new String[] {"M20 6 9 17l-5-5"}, false, NativeTheme.gold), new LinearLayout.LayoutParams(dp(20), dp(20)));
        }
        if (r.optBoolean("chevron")) {
            row.addView(new IconView(context, new String[] {"m9 18 6-6-6-6"}, false, 0x99FFFFFF), new LinearLayout.LayoutParams(dp(16), dp(16)));
        }
        return row;
    }

    /** "Rate" caption, five stars and (when rated) Clear. A star tap reports "sheet:menustar:N", Clear "sheet:menustar:0". */
    private View menuRate(Context context, JSONObject r, float sc) {
        LinearLayout box = new LinearLayout(context);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(8), dp(20), dp(8));
        TextView cap = text(r.optString("label").toUpperCase(), 11f * sc, 0x73FFFFFF, 700);
        cap.setLetterSpacing(0.16f);
        box.addView(cap);
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        int stars = r.optInt("stars");
        for (int i = 1; i <= 5; i++) {
            final int n = i;
            StarView sv = new StarView(context, stars >= i);
            sv.setPadding(dp(8), dp(8), dp(8), dp(8));
            sv.setOnClickListener(v -> close("sheet:menustar:" + n));
            row.addView(sv, new LinearLayout.LayoutParams(dp(40), dp(40)));
        }
        String clear = r.optString("clearLabel");
        if (stars > 0 && !clear.isEmpty()) {
            TextView c = text(clear, 12.5f * sc, 0x8CFFFFFF, 700);
            c.setPadding(dp(10), dp(8), dp(10), dp(8));
            c.setOnClickListener(v -> close("sheet:menustar:0"));
            row.addView(c);
        }
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rp.topMargin = dp(4);
        box.addView(row, rp);
        return box;
    }

    private android.graphics.drawable.Drawable pressed() {
        return new android.graphics.drawable.RippleDrawable(
            android.content.res.ColorStateList.valueOf(0x22FFFFFF), null, new android.graphics.drawable.ColorDrawable(Color.WHITE));
    }

    private static android.graphics.Bitmap decode(String b64) {
        if (b64 == null || b64.isEmpty()) return null;
        try {
            byte[] raw = android.util.Base64.decode(b64, android.util.Base64.DEFAULT);
            return android.graphics.BitmapFactory.decodeByteArray(raw, 0, raw.length);
        } catch (Throwable t) {
            return null;
        }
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
        if (centred) {
            animated.setAlpha(0f);
            animated.setScaleX(0.96f);
            animated.setScaleY(0.96f);
            animated.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(180).start();
            return;
        }
        panel.setTranslationY(dp(400));
        post(() -> {
            panel.setTranslationY(panel.getHeight() > 0 ? panel.getHeight() : dp(400));
            ObjectAnimator.ofFloat(panel, "translationY", panel.getTranslationY(), 0f).setDuration(220).start();
        });
    }

    void close(String result) {
        if (closing) return;
        closing = true;
        if (centred) {
            animated.animate().alpha(0f).setDuration(140).withEndAction(() -> {
                if (getParent() instanceof ViewGroup) ((ViewGroup) getParent()).removeView(NativePhoneSheet.this);
                if (listener != null) listener.onResult(result);
            }).start();
            return;
        }
        ObjectAnimator a =ObjectAnimator.ofFloat(panel, "translationY", panel.getTranslationY(), panel.getHeight());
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
        } else if (act == MotionEvent.ACTION_MOVE && !closing && !centred) {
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

    /** A small centred confirm: title, body, Cancel and the main button (in the accent colour). */
    private void buildConfirm(Context context, JSONObject spec) {
        final float sc = NativePhoneTheme.scale();
        LinearLayout card = new LinearLayout(context);
        animated = card;
        card.setOrientation(LinearLayout.VERTICAL);
        card.setClickable(true);
        card.setPadding(dp(24), dp(24), dp(24), dp(24));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(NativeMenuView.SURFACE);
        bg.setCornerRadius(dp(24));
        bg.setStroke(Math.max(1, dp(1)), NativeMenuView.EDGE);
        card.setBackground(bg);
        card.addView(text(spec.optString("title"), 18f * sc, Color.WHITE, 700));
        String body = spec.optString("body");
        if (!body.isEmpty()) {
            TextView b = text(body, 14f * sc, 0xD9FFFFFF, 400);
            b.setLineSpacing(0, 1.25f);
            android.widget.ScrollView bs = new android.widget.ScrollView(context) {
                @Override
                protected void onMeasure(int w, int h) {
                    super.onMeasure(w, MeasureSpec.makeMeasureSpec((int) (getResources().getDisplayMetrics().heightPixels * 0.55f), MeasureSpec.AT_MOST));
                }
            };
            bs.setVerticalScrollBarEnabled(false);
            bs.addView(b);
            card.addView(bs, stack(12));
        }
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.END);
        row.addView(confirmButton(context, spec.optString("cancelLabel"), false, "sheet:close"));
        if (!spec.optString("confirmLabel").isEmpty()) {
            View yes = confirmButton(context, spec.optString("confirmLabel"), true, "sheet:confirm:yes");
            LinearLayout.LayoutParams yp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            yp.leftMargin = dp(12);
            row.addView(yes, yp);
        }
        card.addView(row, stack(24));
        FrameLayout.LayoutParams cp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER);
        cp.leftMargin = dp(20);
        cp.rightMargin = dp(20);
        addView(card, cp);
    }

    private View confirmButton(Context context, String label, boolean primary, String result) {
        TextView t = text(label, 14f * NativePhoneTheme.scale(), Color.WHITE, 700);
        t.setGravity(Gravity.CENTER);
        t.setSingleLine(true);
        t.setMinHeight(dp(44));
        t.setPadding(dp(20), 0, dp(20), 0);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(12));
        if (primary) {
            bg.setColor(NativePhoneTheme.accent);
            // a light accent (white on some pages) needs dark text
            if (android.graphics.Color.luminance(NativePhoneTheme.accent) > 0.6f) t.setTextColor(0xFF111111);
        } else {
            bg.setColor(0x1AFFFFFF);
            bg.setStroke(Math.max(1, dp(1)), 0x26FFFFFF);
        }
        t.setBackground(bg);
        t.setClickable(true);
        t.setOnClickListener(v -> close(result));
        return t;
    }

    /** "Resume playback?" as one centred card: the title's art fading into it, logo / title, meta, summary, progress, one row of buttons. */
    private void buildResume(Context context, JSONObject spec) {
        final float sc = NativePhoneTheme.scale();
        final int cardBg = 0xFF0B0B0E;
        FrameLayout card = new FrameLayout(context);
        animated = card;
        card.setClickable(true);
        GradientDrawable border = new GradientDrawable();
        border.setColor(cardBg);
        border.setCornerRadius(dp(24));
        border.setStroke(Math.max(1, dp(1)), 0x1AFFFFFF);
        card.setBackground(border);
        card.setClipToOutline(true);
        card.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override
            public void getOutline(View v, android.graphics.Outline out) {
                out.setRoundRect(0, 0, v.getWidth(), v.getHeight(), dp(24));
            }
        });

        String art = spec.optString("art");
        if (!art.isEmpty() && images != null) {
            android.widget.ImageView iv = new android.widget.ImageView(context);
            iv.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
            card.addView(iv, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(230), Gravity.TOP));
            images.load(art, iv, dp(480), dp(270));
            View fade = new View(context);
            fade.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[] {0x66000000, 0xB30B0B0E, cardBg}));
            card.addView(fade, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(230), Gravity.TOP));
        }

        LinearLayout col = new LinearLayout(context);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(22), dp(24), dp(22), dp(22));
        card.addView(col, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView eyebrow = text(spec.optString("eyebrow").toUpperCase(), 12f * sc, NativePhoneTheme.accent, 700);
        eyebrow.setLetterSpacing(0.12f);
        col.addView(eyebrow);

        String logo = spec.optString("logo");
        if (!logo.isEmpty() && images != null) {
            android.widget.ImageView li = new android.widget.ImageView(context);
            li.setScaleType(android.widget.ImageView.ScaleType.FIT_START);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(200), dp(64));
            lp.topMargin = dp(14);
            col.addView(li, lp);
            images.load(logo, li, dp(400), dp(128));
        } else {
            TextView title = text(spec.optString("title"), 28f * sc, Color.WHITE, 700);
            title.setMaxLines(2);
            title.setEllipsize(android.text.TextUtils.TruncateAt.END);
            col.addView(title, stack(14));
        }
        String sub = spec.optString("subtitle");
        if (!sub.isEmpty()) {
            TextView st = text(sub, 15f * sc, 0xE6FFFFFF, 700);
            st.setMaxLines(2);
            col.addView(st, stack(8));
        }
        String meta = spec.optString("meta");
        if (!meta.isEmpty()) col.addView(text(meta, 14f * sc, 0xB3FFFFFF, 500), stack(10));
        String summary = spec.optString("summary");
        if (!summary.isEmpty()) {
            TextView sm = text(summary, 15f * sc, 0xD9FFFFFF, 400);
            sm.setMaxLines(3);
            sm.setEllipsize(android.text.TextUtils.TruncateAt.END);
            sm.setLineSpacing(0, 1.28f);
            col.addView(sm, stack(12));
        }

        final boolean versions = "versions".equals(spec.optString("kind"));
        org.json.JSONArray rows = spec.optJSONArray("rows");
        if (versions && rows != null) {
            for (int i = 0; i < rows.length(); i++) {
                JSONObject r = rows.optJSONObject(i);
                if (r == null) continue;
                col.addView(versionRow(context, r, sc), stack(i == 0 ? 18 : 8));
            }
        }

        double pct = spec.optDouble("pct", 0);
        if (pct > 0) {
            final float frac = (float) Math.min(1.0, pct / 100.0);
            View bar = new View(context) {
                private final Paint pa = new Paint(Paint.ANTI_ALIAS_FLAG);

                @Override
                protected void onDraw(Canvas c) {
                    float h = getHeight();
                    pa.setColor(0x33FFFFFF);
                    c.drawRoundRect(0, 0, getWidth(), h, h / 2f, h / 2f, pa);
                    pa.setColor(NativeTheme.gold);
                    c.drawRoundRect(0, 0, getWidth() * frac, h, h / 2f, h / 2f, pa);
                }
            };
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(5));
            bp.topMargin = dp(20);
            col.addView(bar, bp);
        }
        String left = spec.optString("left");
        String right = spec.optString("right");
        if (!left.isEmpty() || !right.isEmpty()) {
            LinearLayout times = new LinearLayout(context);
            times.setOrientation(LinearLayout.HORIZONTAL);
            TextView l = text(left, 14f * sc, Color.WHITE, 700);
            TextView r = text(right, 13f * sc, 0xB3FFFFFF, 400);
            r.setGravity(Gravity.END);
            times.addView(l, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            times.addView(r, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            col.addView(times, stack(10));
        }

        if (versions) {
            col.addView(pill(context, spec.optString("closeLabel"), "M18 6 6 18|m6 6 12 12", false, false, "sheet:close"),
                new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)));
            ((LinearLayout.LayoutParams) col.getChildAt(col.getChildCount() - 1).getLayoutParams()).topMargin = dp(16);
            FrameLayout.LayoutParams vp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER);
            vp.leftMargin = dp(20);
            vp.rightMargin = dp(20);
            addView(card, vp);
            return;
        }
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.addView(pill(context, spec.optString("resumeLabel"), "M6 3 20 12 6 21 6 3", true, true, "sheet:resume:resume"),
            new LinearLayout.LayoutParams(0, dp(48), 1f));
        LinearLayout.LayoutParams so = new LinearLayout.LayoutParams(0, dp(48), 1f);
        so.leftMargin = dp(10);
        row.addView(pill(context, spec.optString("startLabel"), "M3 12a9 9 0 1 0 9-9 9.75 9.75 0 0 0-6.74 2.74L3 8|M3 3v5h5", false, false, "sheet:resume:start"), so);
        LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(dp(48), dp(48));
        cl.leftMargin = dp(10);
        row.addView(pill(context, "", "M18 6 6 18|m6 6 12 12", false, false, "sheet:close"), cl);
        col.addView(row, stack(22));

        FrameLayout.LayoutParams cp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER);
        cp.leftMargin = dp(20);
        cp.rightMargin = dp(20);
        addView(card, cp);
    }

    /** One file of a title: resolution, codec / HDR / audio line, bitrate and a "Current" tag for the remembered one. */
    private View versionRow(Context context, JSONObject r, float sc) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(16), dp(12), dp(16), dp(12));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(16));
        bg.setColor(r.optBoolean("current") ? 0x1FFFFFFF : 0x0DFFFFFF);
        bg.setStroke(Math.max(1, dp(1)), r.optBoolean("current") ? 0x59FFFFFF : 0x1AFFFFFF);
        row.setBackground(bg);
        row.setClickable(true);
        final String id = "sheet:version:" + r.optString("id");
        row.setOnClickListener(v -> close(id));
        TextView res = text(r.optString("res"), 17f * sc, Color.WHITE, 700);
        row.addView(res, new LinearLayout.LayoutParams(dp(64), ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView detail = text(r.optString("detail"), 13f * sc, 0xB3FFFFFF, 400);
        detail.setMaxLines(2);
        detail.setEllipsize(android.text.TextUtils.TruncateAt.END);
        row.addView(detail, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        String rate = r.optString("rate");
        if (!rate.isEmpty()) {
            TextView rt = text(rate, 13f * sc, 0xE6FFFFFF, 700);
            rt.setSingleLine(true);
            LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rp.leftMargin = dp(10);
            row.addView(rt, rp);
        }
        if (r.optBoolean("current")) {
            TextView cur = text(r.optString("currentLabel"), 12f * sc, NativePhoneTheme.accent, 700);
            cur.setSingleLine(true);
            LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            cp.leftMargin = dp(10);
            row.addView(cur, cp);
        }
        return row;
    }

    private LinearLayout.LayoutParams stack(int topDp) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.topMargin = dp(topDp);
        return p;
    }

    /** A pill button with a lucide icon (paths separated by "|") and an optional label. */
    private View pill(Context context, String label, String paths, boolean fillIcon, boolean primary, String result) {
        int fg = primary ? 0xFF111111 : Color.WHITE;
        LinearLayout b = new LinearLayout(context);
        b.setOrientation(LinearLayout.HORIZONTAL);
        b.setGravity(Gravity.CENTER);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(24));
        if (primary) {
            bg.setColor(Color.WHITE);
        } else {
            bg.setColor(0x0DFFFFFF);
            bg.setStroke(Math.max(1, dp(1)), 0x26FFFFFF);
        }
        b.setBackground(bg);
        b.setClickable(true);
        b.setOnClickListener(v -> close(result));
        int icon = label.isEmpty() ? 20 : 18;
        b.addView(new IconView(context, paths.split("\\|"), fillIcon, fg), new LinearLayout.LayoutParams(dp(icon), dp(icon)));
        if (!label.isEmpty()) {
            TextView t = text(label, 15f * NativePhoneTheme.scale(), fg, 700);
            t.setSingleLine(true);
            LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            tp.leftMargin = dp(8);
            b.addView(t, tp);
        }
        return b;
    }

    /** Lucide icons from their SVG path data (24 x 24 box, 2 wide round stroke). */
    private static final class IconView extends View {
        private final Path[] paths;
        private final boolean fill;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        IconView(Context context, String[] data, boolean fill, int color) {
            super(context);
            this.fill = fill;
            paths = new Path[data.length];
            for (int i = 0; i < data.length; i++) paths[i] = androidx.core.graphics.PathParser.createPathFromPathData(data[i]);
            paint.setColor(color);
            paint.setStrokeJoin(Paint.Join.ROUND);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeWidth(2f);
            paint.setStyle(fill ? Paint.Style.FILL_AND_STROKE : Paint.Style.STROKE);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float s = Math.min(getWidth(), getHeight()) / 24f;
            canvas.save();
            canvas.translate((getWidth() - 24f * s) / 2f, (getHeight() - 24f * s) / 2f);
            canvas.scale(s, s);
            for (Path p : paths) if (p != null) canvas.drawPath(p, paint);
            canvas.restore();
        }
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
