package com.servermanagerportal.mediaplayer;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The TV sign-in and "Who's watching?" screens drawn natively over the page. The page keeps every bit of logic
 * (the link code, polling, the profile switch): it sends what to draw and this view reports a pressed key back
 * ("auth-plex", "start-over", "user:&lt;id&gt;", "user:&lt;id&gt;:&lt;pin&gt;", "back"). A profile's PIN is typed on a native pad here.
 */
final class NativeAuthView extends FrameLayout {

    interface Pick {
        void onPick(String key);
    }

    private static final int PIN_LEN = 4;
    private static final Map<String, Bitmap> THUMBS = new HashMap<>();
    private static final ExecutorService IO = Executors.newFixedThreadPool(3);

    private final Pick pick;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final LinearLayout column;
    private final float density;
    /** Phone: profiles wrap two to a row and everything is a little smaller (the TV layout is one wide row). */
    private final boolean phone;
    private int accent = NativeTheme.accent;
    private String sig = "";
    private JSONObject data;
    private JSONObject pinUser;
    private String pin = "";
    private String lastError = "";
    private String focusKey = "";
    /** TV Who's watching: the poster wall (dimmed there), the focused profile's colour behind it, and our mark in the corner. */
    private final AuthWallView wall;
    private final GlowView glow;
    private ImageView corner;

    NativeAuthView(Context context, Pick pick) {
        super(context);
        this.pick = pick;
        this.density = context.getResources().getDisplayMetrics().density;
        this.phone = (context.getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_TYPE_MASK)
            != android.content.res.Configuration.UI_MODE_TYPE_TELEVISION;
        setVisibility(GONE);
        setClickable(true);
        GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[] {Color.rgb(16, 19, 30), Color.rgb(6, 7, 11)});
        setBackground(bg);
        // The original sign-in look: a slow, tilted poster wall behind left-aligned copy.
        wall = new AuthWallView(context);
        addView(wall, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        glow = new GlowView(context);
        addView(glow, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        column = new LinearLayout(context);
        column.setOrientation(LinearLayout.VERTICAL);
        // Focused buttons and profiles grow a little: do not clip them at the padding.
        column.setClipToPadding(false);
        column.setClipChildren(false);
        setClipChildren(false);
        addView(column, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private int dp(float v) {
        return Math.round(v * density);
    }

    boolean hasFocusInside() {
        return getVisibility() == VISIBLE && findFocus() != null;
    }

    void setData(JSONObject root) {
        String next = root.toString();
        if (next.equals(sig)) return;
        sig = next;
        String rgb = root.optString("accent", "");
        if (!rgb.isEmpty()) {
            String[] p = rgb.trim().split("[ ,]+");
            if (p.length >= 3) {
                try {
                    accent = Color.rgb(Integer.parseInt(p[0]), Integer.parseInt(p[1]), Integer.parseInt(p[2]));
                } catch (NumberFormatException ignored) {
                    /* keep */
                }
            }
        }
        String err = root.optString("error", "");
        if (!err.isEmpty() && !err.equals(lastError)) pin = "";
        lastError = err;
        String prevStage = data == null ? "" : data.optString("stage", "text");
        data = root;
        if (pinUser != null && !"profiles".equals(root.optString("stage"))) pinUser = null;
        // Arriving at Who's watching: the first profile is selected, never a button left over from the last screen.
        if ("profiles".equals(root.optString("stage")) && !"profiles".equals(prevStage) && pinUser == null) {
            JSONArray users = root.optJSONArray("users");
            JSONObject first = users == null ? null : users.optJSONObject(0);
            focusKey = first != null ? "user:" + first.optString("id") : "";
        }
        render();
        if (getVisibility() != VISIBLE) setVisibility(VISIBLE);
        takeFocus();
    }

    /** Back from outside the key path (the phone's Back gesture): the PIN pad closes first, then the screen asks to go back. */
    void goBack() {
        if (pinUser != null) {
            pinUser = null;
            pin = "";
            focusKey = "";
            render();
            takeFocus();
        } else {
            pick.onPick("back");
        }
    }

    boolean showing() { return getVisibility() == VISIBLE && data != null; }

    void clear() {
        data = null;
        sig = "";
        pinUser = null;
        pin = "";
        lastError = "";
        column.removeAllViews();
        setVisibility(GONE);
    }

    private void takeFocus() {
        post(() -> {
            View target = null;
            if (!focusKey.isEmpty()) target = findViewWithTag(focusKey);
            if (target == null) target = firstFocusable(column);
            if (target != null) target.requestFocus();
        });
        // The page can take the remote back a moment later (the menu it was opened from closing): look again until this view holds it.
        for (int ms : new int[]{150, 450, 900}) {
            postDelayed(() -> {
                if (getVisibility() != VISIBLE || findFocus() != null) return;
                View target = focusKey.isEmpty() ? null : findViewWithTag(focusKey);
                if (target == null) target = firstFocusable(column);
                if (target != null) target.requestFocus();
            }, ms);
        }
    }

    private View firstFocusable(ViewGroup g) {
        for (int i = 0; i < g.getChildCount(); i++) {
            View c = g.getChildAt(i);
            if (c.isFocusable() && c.getTag() != null) return c;
            if (c instanceof ViewGroup) {
                View f = firstFocusable((ViewGroup) c);
                if (f != null) return f;
            }
        }
        return null;
    }

    // ----- rendering ---------------------------------------------------------------------

    private void render() {
        column.removeAllViews();
        if (data == null) return;
        String stage = data.optString("stage", "text");
        boolean who = !phone && (pinUser != null || "profiles".equals(stage));
        wall.setAlpha(who ? 0.3f : 1f);
        glow.setVisibility(who ? VISIBLE : GONE);
        if (who && corner == null) {
            LinearLayout holder = new LinearLayout(getContext());
            logo(holder, false);
            corner = (ImageView) holder.getChildAt(0);
            holder.removeView(corner);
            LayoutParams at = new LayoutParams(dp(220), dp(48));
            at.leftMargin = dp(56);
            at.topMargin = dp(44);
            addView(corner, at);
        }
        if (corner != null) corner.setVisibility(who ? VISIBLE : GONE);
        if (who) renderWho();
        else if (pinUser != null) renderPin();
        else if ("profiles".equals(stage)) renderProfiles();
        else if ("setup".equals(stage)) { if (phone) renderSetupPhone(); else renderSetup(); }
        else renderText();
    }

    /** First-run "Make Home yours": the intro on the left, server chips and library hearts on the right. */
    private void renderSetup() {
        column.setGravity(Gravity.CENTER_VERTICAL);
        column.setPadding(dp(80), dp(30), dp(80), dp(30));
        LinearLayout row = new LinearLayout(getContext());
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setClipChildren(false);
        row.setClipToPadding(false);
        LinearLayout left = new LinearLayout(getContext());
        left.setOrientation(LinearLayout.VERTICAL);
        left.setGravity(Gravity.CENTER_VERTICAL);
        left.setClipChildren(false);
        ImageView mark = new ImageView(getContext());
        mark.setScaleType(ImageView.ScaleType.FIT_START);
        try (InputStream in = getContext().getAssets().open("native/logo.png")) {
            Bitmap b = BitmapFactory.decodeStream(in);
            if (b != null) mark.setImageBitmap(b);
        } catch (Throwable ignored) {
            /* no logo */
        }
        left.addView(mark, lp(dp(240), dp(52), 0));
        String eyebrow = data.optString("eyebrow", "");
        if (!eyebrow.isEmpty()) left.addView(eyebrowPill(eyebrow), lp(-2, -2, 28));
        TextView h = px(data.optString("title"), 52, Color.WHITE, 900);
        h.setLetterSpacing(-0.02f);
        left.addView(h, lp(-2, -2, 18));
        TextView a = gradientLine(data.optString("titleAccent"), 52);
        a.setLetterSpacing(-0.02f);
        left.addView(a, lp(-2, -2, 2));
        TextView sub = px(data.optString("subtitle"), 18, Color.rgb(161, 161, 170), 400);
        sub.setLineSpacing(0, 1.3f);
        sub.setMaxWidth(dp(420));
        left.addView(sub, lp(-2, -2, 16));
        String count = data.optString("count", "");
        if (!count.isEmpty()) left.addView(px("\u2665  " + count, 17, Color.WHITE, 700), lp(-2, -2, 18));
        JSONArray buttons = data.optJSONArray("buttons");
        if (buttons != null) {
            for (int i = 0; i < buttons.length(); i++) {
                JSONObject b = buttons.optJSONObject(i);
                if (b == null) continue;
                View v = b.optBoolean("p", false) ? primaryButton(b.optString("l"), b.optString("k"))
                    : button(b.optString("l"), b.optString("k"), false, 200);
                left.addView(v, lp(-2, dp(i == 0 ? 60 : 50), i == 0 ? 24 : 12));
            }
        }
        String note = data.optString("note", "");
        if (!note.isEmpty()) left.addView(px(note, 14, Color.rgb(113, 113, 122), 400), lp(-2, -2, 16));
        row.addView(left, new LinearLayout.LayoutParams(dp(440), ViewGroup.LayoutParams.MATCH_PARENT));

        android.widget.ScrollView scroll = new android.widget.ScrollView(getContext());
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setClipChildren(false);
        scroll.setClipToPadding(false);
        LinearLayout right = new LinearLayout(getContext());
        right.setOrientation(LinearLayout.VERTICAL);
        right.setClipChildren(false);
        right.setPadding(dp(30), dp(26), dp(30), dp(26));
        right.setBackground(roundRect(Color.argb(205, 12, 14, 20), 30, 1, Color.argb(22, 255, 255, 255)));
        if (data.optBoolean("loading")) {
            right.addView(px(data.optString("loadingLabel", "Loading"), 18, Color.rgb(161, 161, 170), 400), lp(-2, -2, 40));
        } else {
            JSONArray servers = data.optJSONArray("servers");
            if (servers != null && servers.length() > 1) {
                right.addView(label(data.optString("serversLabel")), lp(-2, -2, 0));
                LinearLayout chips = new LinearLayout(getContext());
                chips.setOrientation(LinearLayout.HORIZONTAL);
                chips.setClipChildren(false);
                for (int i = 0; i < servers.length(); i++) {
                    JSONObject sv = servers.optJSONObject(i);
                    if (sv == null) continue;
                    LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(-2, dp(48));
                    if (i > 0) cp.leftMargin = dp(10);
                    chips.addView(setupChip(sv), cp);
                }
                right.addView(chips, lp(-2, -2, 10));
            }
            right.addView(label(data.optString("libsLabel")), lp(-2, -2, servers != null && servers.length() > 1 ? 26 : 0));
            JSONArray libs = data.optJSONArray("libs");
            if (libs == null || libs.length() == 0) {
                right.addView(px(data.optString("empty"), 16, Color.rgb(161, 161, 170), 400), lp(-2, -2, 10));
            } else {
                for (int i = 0; i < libs.length(); i += 2) {
                    LinearLayout line = new LinearLayout(getContext());
                    line.setOrientation(LinearLayout.HORIZONTAL);
                    line.setClipChildren(false);
                    for (int j = 0; j < 2; j++) {
                        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(0, dp(84), 1f);
                        if (j > 0) cp.leftMargin = dp(12);
                        JSONObject lib = i + j < libs.length() ? libs.optJSONObject(i + j) : null;
                        if (lib == null) line.addView(new View(getContext()), cp);
                        else line.addView(setupCard(lib, i + j), cp);
                    }
                    right.addView(line, lp(-1, -2, 12));
                }
            }
        }
        FrameLayout pad = new FrameLayout(getContext());
        pad.setPadding(dp(8), dp(10), dp(8), dp(10));
        pad.addView(right, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        scroll.addView(pad, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        row.addView(scroll, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        column.addView(row, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    /** Phone "Make Home yours": one scrolling column (intro, servers, one library per row, then the buttons), not the TV's two panes. */
    private void renderSetupPhone() {
        column.setGravity(Gravity.TOP);
        column.setPadding(dp(20), dp(48), dp(20), dp(0));
        android.widget.ScrollView scroll = new android.widget.ScrollView(getContext());
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setClipToPadding(false);
        LinearLayout col = new LinearLayout(getContext());
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(0, 0, 0, dp(32));
        ImageView mark = new ImageView(getContext());
        mark.setScaleType(ImageView.ScaleType.FIT_START);
        try (InputStream in = getContext().getAssets().open("native/logo.png")) {
            Bitmap b = BitmapFactory.decodeStream(in);
            if (b != null) mark.setImageBitmap(b);
        } catch (Throwable ignored) { /* no logo */ }
        col.addView(mark, lp(dp(180), dp(40), 0));
        String eyebrow = data.optString("eyebrow", "");
        if (!eyebrow.isEmpty()) col.addView(eyebrowPill(eyebrow), lp(-2, -2, 20));
        TextView h = px(data.optString("title"), 32, Color.WHITE, 900);
        h.setLetterSpacing(-0.02f);
        col.addView(h, lp(-2, -2, 14));
        TextView a = gradientLine(data.optString("titleAccent"), 32);
        a.setLetterSpacing(-0.02f);
        col.addView(a, lp(-2, -2, 0));
        TextView sub = px(data.optString("subtitle"), 15, Color.rgb(161, 161, 170), 400);
        sub.setLineSpacing(0, 1.3f);
        col.addView(sub, lp(-2, -2, 12));
        String count = data.optString("count", "");
        if (!count.isEmpty()) col.addView(px("\u2665  " + count, 15, Color.WHITE, 700), lp(-2, -2, 14));
        if (data.optBoolean("loading")) {
            col.addView(px(data.optString("loadingLabel", "Loading"), 16, Color.rgb(161, 161, 170), 400), lp(-2, -2, 28));
        } else {
            JSONArray servers = data.optJSONArray("servers");
            if (servers != null && servers.length() > 1) {
                col.addView(label(data.optString("serversLabel")), lp(-2, -2, 24));
                android.widget.HorizontalScrollView hs = new android.widget.HorizontalScrollView(getContext());
                hs.setHorizontalScrollBarEnabled(false);
                LinearLayout chips = new LinearLayout(getContext());
                chips.setOrientation(LinearLayout.HORIZONTAL);
                for (int i = 0; i < servers.length(); i++) {
                    JSONObject sv = servers.optJSONObject(i);
                    if (sv == null) continue;
                    LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(-2, dp(44));
                    if (i > 0) cp.leftMargin = dp(8);
                    chips.addView(setupChip(sv), cp);
                }
                hs.addView(chips);
                col.addView(hs, lp(-1, -2, 10));
            }
            col.addView(label(data.optString("libsLabel")), lp(-2, -2, 24));
            JSONArray libs = data.optJSONArray("libs");
            if (libs == null || libs.length() == 0) {
                col.addView(px(data.optString("empty"), 15, Color.rgb(161, 161, 170), 400), lp(-2, -2, 10));
            } else {
                for (int i = 0; i < libs.length(); i++) {
                    JSONObject lib = libs.optJSONObject(i);
                    if (lib != null) col.addView(setupCard(lib, i), lp(-1, dp(72), 10));
                }
            }
        }
        JSONArray buttons = data.optJSONArray("buttons");
        if (buttons != null) {
            for (int i = 0; i < buttons.length(); i++) {
                JSONObject b = buttons.optJSONObject(i);
                if (b == null) continue;
                View v = b.optBoolean("p", false) ? primaryButton(b.optString("l"), b.optString("k")) : button(b.optString("l"), b.optString("k"), false, 200);
                col.addView(v, lp(-1, dp(i == 0 ? 54 : 48), i == 0 ? 26 : 10));
            }
        }
        String note = data.optString("note", "");
        if (!note.isEmpty()) col.addView(px(note, 13, Color.rgb(113, 113, 122), 400), lp(-2, -2, 14));
        scroll.addView(col, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        column.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    /** A heart drawn as a path, so it takes the accent colour (the heart character comes out as a red emoji). */
    private static final class HeartView extends View {
        private final android.graphics.Paint paint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.Path path = new android.graphics.Path();
        private final boolean filled;

        HeartView(Context c, boolean filled, int color) {
            super(c);
            this.filled = filled;
            paint.setColor(color);
            paint.setStyle(filled ? android.graphics.Paint.Style.FILL : android.graphics.Paint.Style.STROKE);
            paint.setStrokeWidth(2.2f * c.getResources().getDisplayMetrics().density);
            paint.setStrokeJoin(android.graphics.Paint.Join.ROUND);
        }

        @Override
        protected void onDraw(android.graphics.Canvas cv) {
            float w = getWidth();
            float h = getHeight();
            float s = Math.min(w, h) * 0.5f;
            float cx = w / 2f;
            float cy = h / 2f + s * 0.08f;
            path.reset();
            path.moveTo(cx, cy + s * 0.9f);
            path.cubicTo(cx - s * 1.5f, cy - s * 0.1f, cx - s * 0.9f, cy - s * 1.1f, cx, cy - s * 0.35f);
            path.cubicTo(cx + s * 0.9f, cy - s * 1.1f, cx + s * 1.5f, cy - s * 0.1f, cx, cy + s * 0.9f);
            path.close();
            cv.drawPath(path, paint);
        }
    }

    private TextView label(String s) {
        TextView t = px(s.toUpperCase(), 12, Color.rgb(113, 113, 122), 800);
        t.setLetterSpacing(0.16f);
        return t;
    }

    private int tint(int a) {
        return Color.argb(a, Color.red(accent), Color.green(accent), Color.blue(accent));
    }

    private View setupChip(JSONObject sv) {
        final String key = "fr-server~" + sv.optString("id");
        final boolean on = sv.optBoolean("enabled");
        TextView t = px((on ? "\u2713  " : "") + sv.optString("name"), 16, Color.WHITE, 700);
        t.setGravity(Gravity.CENTER_VERTICAL);
        t.setPadding(dp(18), 0, dp(18), 0);
        t.setTag(key);
        t.setFocusable(true);
        t.setClickable(true);
        t.setBackground(roundRect(on ? tint(51) : Color.argb(15, 255, 255, 255), 24, 1, on ? accent : Color.argb(38, 255, 255, 255)));
        t.setOnFocusChangeListener((v, has) -> {
            if (has) focusKey = key;
            t.setBackground(roundRect(on ? tint(51) : Color.argb(15, 255, 255, 255), 24, has ? 3 : 1, has ? Color.WHITE : (on ? accent : Color.argb(38, 255, 255, 255))));
        });
        t.setOnClickListener(v -> pick.onPick(key));
        return t;
    }

    private View setupCard(JSONObject lib, int index) {
        final String key = "fr-lib~" + index;
        final boolean on = lib.optBoolean("shown");
        LinearLayout card = new LinearLayout(getContext());
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(dp(16), 0, dp(16), 0);
        card.setTag(key);
        card.setFocusable(true);
        card.setClickable(true);
        card.setBackground(roundRect(on ? tint(26) : Color.argb(13, 255, 255, 255), 16, 1, on ? accent : Color.argb(26, 255, 255, 255)));
        String type = lib.optString("type");
        int c1 = "movie".equals(type) ? Color.rgb(251, 191, 36) : "show".equals(type) ? Color.rgb(129, 140, 248) : Color.rgb(244, 114, 182);
        int c2 = "movie".equals(type) ? Color.rgb(234, 128, 12) : "show".equals(type) ? Color.rgb(139, 92, 246) : Color.rgb(225, 29, 100);
        TextView tile = px("movie".equals(type) ? "▦" : "show".equals(type) ? "▭" : "♫", 26, Color.WHITE, 700);
        tile.setGravity(Gravity.CENTER);
        GradientDrawable tg = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[] {c1, c2});
        tg.setCornerRadius(dp(14));
        tile.setBackground(tg);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(dp(54), dp(54));
        tp.rightMargin = dp(16);
        card.addView(tile, tp);
        LinearLayout names = new LinearLayout(getContext());
        names.setOrientation(LinearLayout.VERTICAL);
        TextView title = px(lib.optString("title"), 18, Color.WHITE, 700);
        title.setSingleLine(true);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        names.addView(title, lp(-2, -2, 0));
        TextView sub = px(lib.optString("sub"), 13, Color.rgb(161, 161, 170), 400);
        sub.setSingleLine(true);
        sub.setEllipsize(android.text.TextUtils.TruncateAt.END);
        names.addView(sub, lp(-2, -2, 3));
        card.addView(names, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView heart = px(on ? "\u2665" : "\u2661", 28, on ? accent : Color.rgb(113, 113, 122), 700);
        card.addView(heart, new LinearLayout.LayoutParams(-2, -2));
        card.setOnFocusChangeListener((v, has) -> {
            if (has) focusKey = key;
            card.setBackground(roundRect(on ? tint(26) : Color.argb(13, 255, 255, 255), 16, has ? 3 : 1, has ? Color.WHITE : (on ? accent : Color.argb(26, 255, 255, 255))));
        });
        card.setOnClickListener(v -> pick.onPick(key));
        return card;
    }

    private TextView text(String s, float sp, int color, boolean bold) {
        TextView t = new TextView(getContext());
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        t.setTypeface(NativeFonts.face(getContext(), bold ? 700 : 400));
        t.setIncludeFontPadding(false);
        return t;
    }

    private LinearLayout.LayoutParams lp(int w, int h, float top) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w, h);
        p.topMargin = dp(top);
        return p;
    }

    private void logo(ViewGroup into, boolean center) {
        ImageView logo = new ImageView(getContext());
        logo.setScaleType(ImageView.ScaleType.FIT_START);
        try (InputStream in = getContext().getAssets().open("native/logo.png")) {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inSampleSize = 2;
            Bitmap b = BitmapFactory.decodeStream(in, null, o);
            if (b != null) logo.setImageBitmap(b);
        } catch (Throwable ignored) {
            /* no logo */
        }
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(dp(phone ? 210 : 300), dp(phone ? 46 : 66));
        if (center) p.gravity = Gravity.CENTER_HORIZONTAL;
        into.addView(logo, p);
    }

    /** Text sizes on the sign-in copy: a little larger than the old page, which read small on a big TV. */
    private static final float BIG = 1.15f;


    private TextView px(String s, float size, int color, int weight) {
        TextView t = new TextView(getContext());
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_PX, size * BIG * density);
        t.setTextColor(color);
        t.setTypeface(NativeFonts.face(getContext(), weight));
        t.setIncludeFontPadding(false);
        return t;
    }

    /** "Your media, every screen": an amber pill with a glowing dot, like the page had. */
    private View eyebrowPill(String label) {
        LinearLayout pill = new LinearLayout(getContext());
        pill.setOrientation(LinearLayout.HORIZONTAL);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        pill.setPadding(dp(16), dp(8), dp(18), dp(8));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(999));
        bg.setColor(NativeTheme.alpha(26, NativeTheme.gold));
        bg.setStroke(dp(1), NativeTheme.alpha(90, NativeTheme.gold));
        pill.setBackground(bg);
        View dot = new View(getContext());
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(NativeTheme.gold);
        dot.setBackground(d);
        pill.addView(dot, new LinearLayout.LayoutParams(dp(9), dp(9)));
        TextView t = px(label.toUpperCase(), 14, Color.rgb(245, 195, 90), 800);
        t.setLetterSpacing(0.16f);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(-2, -2);
        tp.leftMargin = dp(10);
        pill.addView(t, tp);
        return pill;
    }

    /** The headline's second line in the page's amber gradient. */
    private TextView gradientLine(String s, float size) {
        final TextView t = px(s, size, Color.WHITE, 900);
        t.addOnLayoutChangeListener((v, l, top, r, b, ol, ot, or, ob) -> {
            float w = t.getPaint().measureText(t.getText().toString());
            t.getPaint().setShader(new android.graphics.LinearGradient(0, 0, Math.max(1f, w), 0,
                new int[] {Color.rgb(255, 210, 122), NativeTheme.gold, Color.rgb(255, 122, 26)}, new float[] {0f, 0.45f, 1f},
                android.graphics.Shader.TileMode.CLAMP));
            t.invalidate();
        });
        return t;
    }

    /** One feature chip: amber mark, label, soft pill. */
    private View featureChip(String label) {
        LinearLayout chip = new LinearLayout(getContext());
        chip.setOrientation(LinearLayout.HORIZONTAL);
        chip.setGravity(Gravity.CENTER_VERTICAL);
        chip.setPadding(dp(14), dp(10), dp(16), dp(10));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(14));
        bg.setColor(Color.argb(13, 255, 255, 255));
        bg.setStroke(dp(1), Color.argb(20, 255, 255, 255));
        chip.setBackground(bg);
        View mark = new View(getContext());
        GradientDrawable m = new GradientDrawable();
        m.setShape(GradientDrawable.OVAL);
        m.setColor(NativeTheme.gold);
        mark.setBackground(m);
        chip.addView(mark, new LinearLayout.LayoutParams(dp(8), dp(8)));
        TextView t = px(label, 16, Color.rgb(212, 212, 216), 600);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(-2, -2);
        tp.leftMargin = dp(10);
        chip.addView(t, tp);
        return chip;
    }

    /** The page's amber Sign in button; a white ring shows it is selected. */
    private View primaryButton(String label, String key) {
        TextView b = px(label, phone ? 16 : 19, Color.rgb(24, 24, 27), 800);
        b.setGravity(Gravity.CENTER);
        b.setTag(key);
        b.setFocusable(true);
        b.setClickable(true);
        b.setMinWidth(dp(phone ? 0 : 380));
        b.setPadding(dp(32), 0, dp(32), 0);
        b.setBackground(amberPill(false));
        b.setOnFocusChangeListener((v, has) -> {
            if (has) focusKey = key;
            b.setBackground(amberPill(has));
        });
        b.setOnClickListener(v -> pick.onPick(key));
        return b;
    }

    private android.graphics.drawable.Drawable amberPill(boolean focused) {
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
            new int[] {Color.rgb(247, 197, 72), NativeTheme.gold, Color.rgb(240, 138, 18)});
        g.setCornerRadius(dp(999));
        if (focused) g.setStroke(dp(3), Color.WHITE);
        return g;
    }

    /** Connect and "enter this code" screens: left-aligned copy over the poster wall, as the page had it. */
    private void renderText() {
        column.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        column.setPadding(dp(phone ? 24 : 110), dp(phone ? 56 : 40), dp(phone ? 24 : 96), dp(phone ? 32 : 40));
        ImageView mark = new ImageView(getContext());
        mark.setScaleType(ImageView.ScaleType.FIT_START);
        try (InputStream in = getContext().getAssets().open("native/logo.png")) {
            Bitmap b = BitmapFactory.decodeStream(in);
            if (b != null) mark.setImageBitmap(b);
        } catch (Throwable ignored) {
            /* no logo */
        }
        column.addView(mark, lp(dp(phone ? 200 : 300 * BIG), dp(phone ? 44 : 66 * BIG), 0));
        String eyebrow = data.optString("eyebrow", "");
        String title = data.optString("title", "");
        String accentLine = data.optString("titleAccent", "");
        if (!eyebrow.isEmpty()) column.addView(eyebrowPill(eyebrow), lp(-2, -2, 34));
        TextView h = px(title, phone ? (accentLine.isEmpty() ? 30 : 34) : (accentLine.isEmpty() ? 52 : 64), Color.WHITE, 900);
        h.setLetterSpacing(-0.02f);
        column.addView(h, lp(-2, -2, eyebrow.isEmpty() ? 34 : 22));
        if (!accentLine.isEmpty()) {
            TextView a = gradientLine(accentLine, phone ? 34 : 64);
            a.setLetterSpacing(-0.02f);
            column.addView(a, lp(-2, -2, 4));
        }
        String sub = data.optString("subtitle", "");
        if (!sub.isEmpty()) {
            TextView s = px(sub, phone ? 15 : 20, Color.rgb(161, 161, 170), 400);
            s.setMaxWidth(dp(phone ? 2000 : 640));
            s.setLineSpacing(0, 1.3f);
            column.addView(s, lp(-2, -2, 20));
        }
        JSONArray features = data.optJSONArray("features");
        if (features != null && features.length() > 0) {
            LinearLayout row = new LinearLayout(getContext());
            row.setOrientation(phone ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
            for (int i = 0; i < features.length(); i++) {
                LinearLayout.LayoutParams fp = new LinearLayout.LayoutParams(-2, -2);
                if (i > 0) { if (phone) fp.topMargin = dp(8); else fp.leftMargin = dp(12); }
                row.addView(featureChip(features.optString(i)), fp);
            }
            column.addView(row, lp(-2, -2, 26));
        }
        String code = data.optString("code", "");
        if (!code.isEmpty()) {
            LinearLayout tiles = new LinearLayout(getContext());
            tiles.setOrientation(LinearLayout.HORIZONTAL);
            for (int i = 0; i < code.length(); i++) {
                TextView t = px(String.valueOf(code.charAt(i)), phone ? 28 : 44, Color.WHITE, 700);
                t.setGravity(Gravity.CENTER);
                t.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
                GradientDrawable d = new GradientDrawable();
                d.setColor(Color.argb(140, 0, 0, 0));
                d.setCornerRadius(dp(16));
                d.setStroke(dp(1.5f), Color.argb(120, Color.red(accent), Color.green(accent), Color.blue(accent)));
                t.setBackground(d);
                LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(dp(phone ? 44 : 70), dp(phone ? 62 : 92));
                if (i > 0) p.leftMargin = dp(phone ? 8 : 12);
                tiles.addView(t, p);
            }
            column.addView(tiles, lp(-2, -2, 28));
            String where = data.optString("codeHint", "");
            if (!where.isEmpty()) column.addView(px(where, phone ? 15 : 18, Color.rgb(212, 212, 216), 500), lp(-2, -2, 18));
        }
        String status = data.optString("status", "");
        if (!status.isEmpty()) {
            TextView st = px(status.toUpperCase(), 13, Color.rgb(113, 113, 122), 800);
            st.setLetterSpacing(0.16f);
            column.addView(st, lp(-2, -2, 16));
        }
        JSONArray buttons = data.optJSONArray("buttons");
        if (buttons != null) {
            for (int i = 0; i < buttons.length(); i++) {
                JSONObject b = buttons.optJSONObject(i);
                if (b == null) continue;
                boolean primary = b.optBoolean("p", false);
                View v = primary ? primaryButton(b.optString("l"), b.optString("k"))
                    : button(b.optString("l"), b.optString("k"), false, 380);
                column.addView(v, lp(phone ? -1 : -2, dp(phone ? 54 : 62), i == 0 ? 32 : 14));
            }
        }
        String note = data.optString("note", "");
        if (!note.isEmpty()) column.addView(px(note, phone ? 13 : 15, Color.rgb(113, 113, 122), 400), lp(-2, -2, 18));
        errorLine(column, false);
    }

    private void errorLine(ViewGroup into, boolean center) {
        String err = data == null ? "" : data.optString("error", "");
        if (err.isEmpty()) return;
        TextView e = text(err, 14, Color.rgb(254, 202, 202), false);
        e.setMaxWidth(dp(phone ? 2000 : 520));
        e.setGravity(center ? Gravity.CENTER : Gravity.START);
        GradientDrawable d = new GradientDrawable();
        d.setColor(Color.argb(100, 127, 29, 29));
        d.setCornerRadius(dp(14));
        e.setBackground(d);
        e.setPadding(dp(14), dp(10), dp(14), dp(10));
        LinearLayout.LayoutParams p = lp(-2, -2, 18);
        if (center) p.gravity = Gravity.CENTER_HORIZONTAL;
        into.addView(e, p);
    }

    private void renderProfiles() {
        column.setGravity(Gravity.CENTER);
        column.setPadding(dp(phone ? 16 : 60), dp(phone ? 48 : 30), dp(phone ? 16 : 60), dp(30));
        logo(column, true);
        TextView t = text(data.optString("title", "Who’s watching?"), phone ? 26 : 34, Color.WHITE, true);
        t.setGravity(Gravity.CENTER);
        column.addView(t, lp(-2, -2, 26));
        String sub = data.optString("subtitle", "");
        if (!sub.isEmpty()) {
            TextView s = text(sub, phone ? 14 : 15, Color.rgb(161, 161, 170), false);
            s.setGravity(Gravity.CENTER);
            column.addView(s, lp(-2, -2, 8));
        }
        JSONArray users = data.optJSONArray("users");
        if (phone) {
            // Two to a row, each cell half of the screen width.
            int cellW = Math.round(getResources().getDisplayMetrics().widthPixels - dp(32)) / 2;
            LinearLayout rowL = null;
            for (int i = 0; users != null && i < users.length(); i++) {
                JSONObject u = users.optJSONObject(i);
                if (u == null) continue;
                if (rowL == null || rowL.getChildCount() == 2) {
                    rowL = new LinearLayout(getContext());
                    rowL.setOrientation(LinearLayout.HORIZONTAL);
                    rowL.setGravity(Gravity.CENTER);
                    rowL.setClipChildren(false);
                    rowL.setClipToPadding(false);
                    column.addView(rowL, lp(-2, -2, i == 0 ? 24 : 12));
                }
                rowL.addView(profile(u), new LinearLayout.LayoutParams(cellW, ViewGroup.LayoutParams.WRAP_CONTENT));
            }
        } else {
            LinearLayout row = new LinearLayout(getContext());
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER);
            row.setClipChildren(false);
            row.setClipToPadding(false);
            if (users != null) {
                for (int i = 0; i < users.length(); i++) {
                    JSONObject u = users.optJSONObject(i);
                    if (u != null) row.addView(profile(u), new LinearLayout.LayoutParams(dp(220), ViewGroup.LayoutParams.WRAP_CONTENT));
                }
            }
            column.addView(row, lp(-2, -2, 30));
        }
        JSONArray buttons = data.optJSONArray("buttons");
        if (buttons != null) {
            for (int i = 0; i < buttons.length(); i++) {
                JSONObject b = buttons.optJSONObject(i);
                if (b == null) continue;
                LinearLayout.LayoutParams p = lp(-2, dp(46), 26);
                p.gravity = Gravity.CENTER_HORIZONTAL;
                column.addView(button(b.optString("l"), b.optString("k"), false, 240), p);
            }
        }
        errorLine(column, true);
    }

    private View profile(JSONObject u) {
        final String id = u.optString("id");
        final String name = u.optString("name");
        final boolean prot = u.optBoolean("prot", false);
        final String key = "user:" + id;
        LinearLayout cell = new LinearLayout(getContext());
        cell.setOrientation(LinearLayout.VERTICAL);
        cell.setGravity(Gravity.CENTER_HORIZONTAL);
        cell.setPadding(dp(8), dp(10), dp(8), dp(10));
        cell.setTag(key);
        cell.setFocusable(true);
        cell.setClickable(true);
        cell.setBackground(roundRect(Color.TRANSPARENT, 18, 0, 0));
        // Larger than before: at 104 the pictures were small on a big TV and looked squashed / blurry.
        FrameLayout ring = new FrameLayout(getContext());
        ring.setPadding(dp(5), dp(5), dp(5), dp(5));
        ring.setBackground(ovalRing(Color.TRANSPARENT));
        final int avDp = phone ? 104 : 150;
        ImageView av = avatarView(u.optString("thumb"), name, avDp);
        ring.addView(av, new FrameLayout.LayoutParams(dp(avDp), dp(avDp)));
        cell.addView(ring, new LinearLayout.LayoutParams(dp(avDp + 10), dp(avDp + 10)));
        TextView n = text(name + (prot ? "  🔒" : ""), phone ? 16 : 19, Color.rgb(212, 212, 216), true);
        n.setGravity(Gravity.CENTER);
        // Long account names (e-mail style) wrap onto a second line instead of being cut off.
        n.setMaxLines(2);
        n.setEllipsize(android.text.TextUtils.TruncateAt.END);
        cell.addView(n, lp(-1, -2, 10));
        // A small line under the name: "Watching" for the current profile, "Auto sign-in" for the remembered one (the in-session switcher).
        String tag = u.optString("tag", "");
        if (!tag.isEmpty()) {
            TextView tg = text(tag.toUpperCase(java.util.Locale.ROOT), phone ? 10 : 12, u.optBoolean("cur", false) ? accent : Color.rgb(161, 161, 170), true);
            tg.setGravity(Gravity.CENTER);
            tg.setLetterSpacing(0.12f);
            cell.addView(tg, lp(-2, -2, 6));
        }
        cell.setOnFocusChangeListener((v, has) -> {
            focusKey = has ? key : focusKey;
            ring.setBackground(ovalRing(has ? Color.WHITE : Color.TRANSPARENT));
            cell.animate().scaleX(has ? 1.06f : 1f).scaleY(has ? 1.06f : 1f).setDuration(120).start();
            n.setTextColor(has ? Color.WHITE : Color.rgb(212, 212, 216));
        });
        cell.setOnClickListener(v -> chooseUser(u));
        return cell;
    }

    // ----- TV: Who's watching ------------------------------------------------------------
    // The Plex app's layout (big round pictures, a padlock on the PIN-protected ones, the pad opening under the chosen
    // profile), with ours on top: the screen takes the colour of whoever is selected and the ring is the saved one.
    // Sizes are TV units (one per pixel on a 1080p screen).

    private void renderWho() {
        column.setGravity(Gravity.CENTER_HORIZONTAL);
        column.setPadding(dp(60), dp(68), dp(60), dp(8));
        TextView t = text(data.optString("title", "Who’s watching?"), 68, Color.WHITE, true);
        t.setGravity(Gravity.CENTER);
        column.addView(t, lp(-2, -2, 0));

        JSONArray users = data.optJSONArray("users");
        int n = users == null ? 0 : users.length();
        int cellW = n == 0 ? 0 : Math.min(320, 1760 / n);
        int av = Math.max(110, Math.min(230, cellW - 60));
        LinearLayout row = new LinearLayout(getContext());
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_HORIZONTAL);
        row.setClipChildren(false);
        row.setClipToPadding(false);
        int chosen = 0;
        for (int i = 0; i < n; i++) {
            JSONObject u = users.optJSONObject(i);
            if (u == null) continue;
            boolean picked = pinUser != null && u.optString("id").equals(pinUser.optString("id"));
            if (picked) chosen = i;
            row.addView(whoCell(u, av, cellW, i, n, picked), new LinearLayout.LayoutParams(dp(cellW), ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        column.addView(row, lp(-2, -2, 46));

        if (pinUser != null) {
            float off = (chosen - (n - 1) / 2f) * cellW;
            View pad = whoPad();
            pad.setTranslationX(dp(Math.max(-740f, Math.min(740f, off))));
            column.addView(pad, lp(-2, -2, 14));
            return;
        }
        String sub = n == 0 ? data.optString("subtitle", "") : "";
        if (!sub.isEmpty()) column.addView(text(sub, 24, Color.rgb(161, 161, 170), false), lp(-2, -2, 0));
        JSONArray buttons = data.optJSONArray("buttons");
        for (int i = 0; buttons != null && i < buttons.length(); i++) {
            JSONObject b = buttons.optJSONObject(i);
            if (b == null) continue;
            TextView v = (TextView) button(b.optString("l"), b.optString("k"), false, 280);
            v.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24);
            LinearLayout.LayoutParams p = lp(-2, dp(68), i == 0 ? 96 : 18);
            p.gravity = Gravity.CENTER_HORIZONTAL;
            column.addView(v, p);
        }
        errorLine(column, true);
    }

    private View whoCell(JSONObject u, int av, int cellW, int index, int count, boolean picked) {
        final String key = "user:" + u.optString("id");
        final String name = u.optString("name");
        final float where = (index - (count - 1) / 2f) * cellW;
        LinearLayout cell = new LinearLayout(getContext());
        cell.setOrientation(LinearLayout.VERTICAL);
        cell.setGravity(Gravity.CENTER_HORIZONTAL);
        cell.setClipChildren(false);
        cell.setClipToPadding(false);
        int size = av + 16;
        FrameLayout face = new FrameLayout(getContext());
        face.setClipChildren(false);
        FrameLayout ring = new FrameLayout(getContext());
        ring.setPadding(dp(8), dp(8), dp(8), dp(8));
        ImageView picture = avatarView(u.optString("thumb"), name, av);
        ring.addView(picture, new FrameLayout.LayoutParams(dp(av), dp(av)));
        face.addView(ring, new FrameLayout.LayoutParams(dp(size), dp(size)));
        final LockView lock = u.optBoolean("prot", false) ? new LockView(getContext()) : null;
        if (lock != null) {
            FrameLayout.LayoutParams at = new FrameLayout.LayoutParams(dp(58), dp(58), Gravity.BOTTOM | Gravity.END);
            at.rightMargin = dp(8);
            at.bottomMargin = dp(8);
            face.addView(lock, at);
        }
        cell.addView(face, new LinearLayout.LayoutParams(dp(size), dp(size)));
        TextView label = text(name, 30, Color.rgb(161, 161, 170), false);
        label.setGravity(Gravity.CENTER);
        label.setMaxLines(1);
        label.setEllipsize(android.text.TextUtils.TruncateAt.END);
        cell.addView(label, lp(-1, -2, 42));
        String tag = u.optString("tag", "");
        TextView small = text(tag.toUpperCase(java.util.Locale.ROOT), 17, u.optBoolean("cur", false) ? accent : Color.rgb(161, 161, 170), true);
        small.setLetterSpacing(0.12f);
        small.setGravity(Gravity.CENTER);
        cell.addView(small, lp(-2, dp(20), 8));

        java.util.function.Consumer<Boolean> look = on -> {
            ring.setBackground(whoRing(on));
            if (lock != null) lock.focused(on);
            label.setTextColor(on ? Color.WHITE : Color.rgb(161, 161, 170));
            label.setTypeface(NativeFonts.face(getContext(), on ? 700 : 400));
        };
        if (pinUser != null) {
            look.accept(picked);
            float grow = picked ? 1.12f : 1f;
            face.setScaleX(grow);
            face.setScaleY(grow);
            if (!picked) cell.setAlpha(0.55f);
            else glow.aim(where, u.optString("thumb"), true);
            return cell;
        }
        look.accept(false);
        cell.setTag(key);
        cell.setFocusable(true);
        cell.setClickable(true);
        cell.setOnFocusChangeListener((v, has) -> {
            if (has) {
                focusKey = key;
                glow.aim(where, u.optString("thumb"), false);
            }
            look.accept(has);
            float grow = has ? 1.24f : 1f;
            if (NativeMotion.reduce) {
                face.setScaleX(grow);
                face.setScaleY(grow);
            } else {
                face.animate().scaleX(grow).scaleY(grow).setDuration(160).start();
            }
        });
        cell.setOnClickListener(v -> chooseUser(u));
        return cell;
    }

    private android.graphics.drawable.Drawable whoRing(boolean on) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(Color.TRANSPARENT);
        int color = NativeHomeView.ringColor != 0 ? NativeHomeView.ringColor : Color.rgb(245, 245, 245);
        g.setStroke(Math.max(2, Math.round(dp(6) * NativeHomeView.ringScale)), on ? color : Color.TRANSPARENT);
        return g;
    }

    /** The PIN box with its dots, then 1 to 9, a wide 0 and a tall delete key. The remote's Back closes it. */
    private View whoPad() {
        final int key = 84, gap = 10, w = key * 4 + gap * 3;
        LinearLayout pad = new LinearLayout(getContext());
        pad.setOrientation(LinearLayout.VERTICAL);
        pad.setGravity(Gravity.CENTER_HORIZONTAL);

        FrameLayout box = new FrameLayout(getContext());
        GradientDrawable edge = roundRect(Color.argb(60, 0, 0, 0), 40, 2, Color.argb(120, 255, 255, 255));
        box.setBackground(edge);
        if (pin.isEmpty()) {
            TextView hint = text("Enter your PIN", 24, Color.rgb(161, 161, 170), false);
            box.addView(hint, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        } else {
            LinearLayout dots = new LinearLayout(getContext());
            for (int i = 0; i < PIN_LEN; i++) {
                View d = new View(getContext());
                GradientDrawable g = new GradientDrawable();
                g.setShape(GradientDrawable.OVAL);
                if (i < pin.length()) g.setColor(accent);
                else g.setStroke(dp(2), Color.rgb(113, 113, 122));
                d.setBackground(g);
                LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(dp(20), dp(20));
                p.leftMargin = p.rightMargin = dp(14);
                dots.addView(d, p);
            }
            box.addView(dots, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        }
        pad.addView(box, new LinearLayout.LayoutParams(dp(w), dp(72)));
        String err = data == null ? "" : data.optString("error", "");
        TextView e = text(err, 20, Color.rgb(252, 165, 165), false);
        e.setGravity(Gravity.CENTER);
        e.setMaxLines(1);
        pad.addView(e, lp(-2, dp(24), 6));

        LinearLayout keys = new LinearLayout(getContext());
        keys.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout digits = new LinearLayout(getContext());
        digits.setOrientation(LinearLayout.VERTICAL);
        for (int r = 0; r < 3; r++) {
            LinearLayout line = new LinearLayout(getContext());
            for (int c = 0; c < 3; c++) {
                String k = String.valueOf(r * 3 + c + 1);
                LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(dp(key), dp(key));
                if (c > 0) p.leftMargin = dp(gap);
                line.addView(whoKey(k, k), p);
            }
            digits.addView(line, lp(-2, -2, r == 0 ? 0 : gap));
        }
        digits.addView(whoKey("0", "0"), lp(dp(key * 3 + gap * 2), dp(key), gap));
        keys.addView(digits);
        LinearLayout.LayoutParams tall = new LinearLayout.LayoutParams(dp(key), dp(key * 4 + gap * 3));
        tall.leftMargin = dp(gap);
        keys.addView(whoKey("\u232b", "back"), tall);
        pad.addView(keys, lp(-2, -2, 6));
        return pad;
    }

    private View whoKey(String label, String k) {
        TextView t = text(label, 32, Color.WHITE, false);
        t.setGravity(Gravity.CENTER);
        final String tag = "pad:" + k;
        t.setTag(tag);
        t.setFocusable(true);
        t.setClickable(true);
        t.setBackground(roundRect(Color.argb(34, 255, 255, 255), 42, 0, 0));
        t.setOnFocusChangeListener((v, has) -> {
            if (has) focusKey = tag;
            t.setBackground(roundRect(has ? Color.WHITE : Color.argb(34, 255, 255, 255), 42, 0, 0));
            t.setTextColor(has ? Color.rgb(24, 24, 27) : Color.WHITE);
        });
        t.setOnClickListener(v -> onPad(k));
        return t;
    }

    /** The padlock badge on a PIN-protected profile: white with an amber lock when selected, amber with a white lock otherwise. */
    private static final class LockView extends View {
        private final android.graphics.Paint paint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private boolean on;

        LockView(Context context) {
            super(context);
        }

        void focused(boolean value) {
            on = value;
            invalidate();
        }

        @Override
        protected void onDraw(android.graphics.Canvas c) {
            float w = getWidth(), u = w / 58f;
            int amber = Color.rgb(229, 160, 13);
            paint.setStyle(android.graphics.Paint.Style.FILL);
            paint.setColor(on ? Color.WHITE : amber);
            c.drawCircle(w / 2f, w / 2f, w / 2f, paint);
            paint.setColor(on ? amber : Color.WHITE);
            c.drawRoundRect(18 * u, 27 * u, 40 * u, 43 * u, 3 * u, 3 * u, paint);
            paint.setStyle(android.graphics.Paint.Style.STROKE);
            paint.setStrokeWidth(3.6f * u);
            android.graphics.Path shackle = new android.graphics.Path();
            shackle.moveTo(22.5f * u, 28 * u);
            shackle.lineTo(22.5f * u, 22 * u);
            shackle.arcTo(22.5f * u, 15.5f * u, 35.5f * u, 28.5f * u, 180, 180, false);
            shackle.lineTo(35.5f * u, 28 * u);
            c.drawPath(shackle, paint);
        }
    }

    /** A soft light behind the selected profile in the colour of their picture; it slides and recolours as focus moves. */
    private final class GlowView extends View {
        private final android.graphics.Paint paint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG | android.graphics.Paint.DITHER_FLAG);
        private final android.animation.ArgbEvaluator mix = new android.animation.ArgbEvaluator();
        private float x, toX;
        private int color = Color.rgb(70, 80, 120), toColor = color;
        private String thumb = "";

        GlowView(Context context) {
            super(context);
        }

        /** [offset] from the middle of the screen, in TV units. */
        void aim(float offset, String picture, boolean atOnce) {
            toX = dp(offset);
            thumb = picture == null ? "" : picture;
            if (atOnce || NativeMotion.reduce) {
                x = toX;
                color = toColor;
            }
            invalidate();
        }

        /** The average of the picture's colourful pixels, once it is loaded. */
        private void sample() {
            if (thumb.isEmpty()) return;
            Bitmap b;
            synchronized (THUMBS) {
                b = THUMBS.get(thumb);
            }
            if (b == null) {
                postInvalidateDelayed(200);
                return;
            }
            Bitmap small = Bitmap.createScaledBitmap(b, 12, 12, true);
            float r = 0, g = 0, bl = 0, total = 0;
            float[] hsv = new float[3];
            for (int i = 0; i < 144; i++) {
                int p = small.getPixel(i % 12, i / 12);
                Color.colorToHSV(p, hsv);
                float weight = 0.02f + hsv[1] * hsv[2];
                r += Color.red(p) * weight;
                g += Color.green(p) * weight;
                bl += Color.blue(p) * weight;
                total += weight;
            }
            Color.colorToHSV(Color.rgb((int) (r / total), (int) (g / total), (int) (bl / total)), hsv);
            hsv[1] = Math.min(0.85f, hsv[1] * 1.3f);
            hsv[2] = Math.max(0.55f, Math.min(0.75f, hsv[2]));
            toColor = Color.HSVToColor(hsv);
            thumb = "";
            if (NativeMotion.reduce) color = toColor;
        }

        @Override
        protected void onDraw(android.graphics.Canvas c) {
            sample();
            boolean moving = Math.abs(toX - x) > 1f || color != toColor;
            x = Math.abs(toX - x) > 1f ? x + (toX - x) * 0.18f : toX;
            if (color != toColor) {
                int next = (int) mix.evaluate(0.16f, color, toColor);
                color = next == color ? toColor : next;
            }
            float cx = getWidth() / 2f + x, cy = getHeight() * 0.4f, radius = getWidth() * 0.52f;
            paint.setShader(new android.graphics.RadialGradient(cx, cy, radius,
                    new int[] {(color & 0x00ffffff) | 0x70000000, (color & 0x00ffffff) | 0x28000000, color & 0x00ffffff},
                    new float[] {0f, 0.5f, 1f}, android.graphics.Shader.TileMode.CLAMP));
            c.drawRect(0, 0, getWidth(), getHeight(), paint);
            if (moving) postInvalidateOnAnimation();
        }
    }

    private void chooseUser(JSONObject u) {
        if (u.optBoolean("prot", false)) {
            pinUser = u;
            pin = "";
            focusKey = "pad:5";
            render();
            takeFocus();
        } else {
            pick.onPick("user:" + u.optString("id"));
        }
    }

    private android.graphics.drawable.Drawable ovalRing(int color) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(Color.TRANSPARENT);
        g.setStroke(dp(3), color);
        return g;
    }

    private ImageView avatarView(String thumb, String name, int size) {
        ImageView iv = new ImageView(getContext());
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        GradientDrawable fallback = new GradientDrawable();
        fallback.setShape(GradientDrawable.OVAL);
        fallback.setColor(Color.rgb(39, 39, 48));
        iv.setBackground(fallback);
        iv.setClipToOutline(true);
        iv.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override
            public void getOutline(View v, android.graphics.Outline o) {
                o.setOval(0, 0, v.getWidth(), v.getHeight());
            }
        });
        if (thumb == null || thumb.isEmpty()) return iv;
        Bitmap cached;
        synchronized (THUMBS) {
            cached = THUMBS.get(thumb);
        }
        if (cached != null) {
            iv.setImageBitmap(cached);
            return iv;
        }
        IO.execute(() -> {
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(com.servermanagerportal.mediaplayer.data.PlexProfile.sharpAvatar(thumb)).openConnection();
                c.setConnectTimeout(8000);
                c.setReadTimeout(8000);
                try (InputStream in = c.getInputStream()) {
                    Bitmap b = BitmapFactory.decodeStream(in);
                    if (b == null) return;
                    synchronized (THUMBS) {
                        THUMBS.put(thumb, b);
                    }
                    ui.post(() -> iv.setImageBitmap(b));
                }
            } catch (Throwable ignored) {
                /* initial stays */
            }
        });
        return iv;
    }

    private void renderPin() {
        column.setGravity(Gravity.CENTER_HORIZONTAL | Gravity.CENTER_VERTICAL);
        column.setPadding(dp(60), dp(20), dp(60), dp(20));
        ImageView av = avatarView(pinUser.optString("thumb"), pinUser.optString("name"), 80);
        column.addView(av, new LinearLayout.LayoutParams(dp(80), dp(80)));
        column.addView(text(pinUser.optString("name"), 24, Color.WHITE, true), lp(-2, -2, 10));
        column.addView(text("Enter your PIN", 14, Color.rgb(161, 161, 170), false), lp(-2, -2, 4));
        LinearLayout dots = new LinearLayout(getContext());
        for (int i = 0; i < PIN_LEN; i++) {
            View d = new View(getContext());
            GradientDrawable g = new GradientDrawable();
            g.setShape(GradientDrawable.OVAL);
            if (i < pin.length()) g.setColor(accent);
            else g.setStroke(dp(2), Color.rgb(82, 82, 91));
            d.setBackground(g);
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(dp(14), dp(14));
            p.leftMargin = dp(8);
            p.rightMargin = dp(8);
            dots.addView(d, p);
        }
        column.addView(dots, lp(-2, -2, 14));
        String err = data == null ? "" : data.optString("error", "");
        TextView e = text(err, 13, Color.rgb(252, 165, 165), false);
        e.setMinHeight(dp(20));
        column.addView(e, lp(-2, -2, 8));
        String[] keys = {"1", "2", "3", "4", "5", "6", "7", "8", "9", "back", "0", "ok"};
        LinearLayout grid = new LinearLayout(getContext());
        grid.setOrientation(LinearLayout.VERTICAL);
        for (int r = 0; r < 4; r++) {
            LinearLayout rowL = new LinearLayout(getContext());
            for (int c = 0; c < 3; c++) {
                String k = keys[r * 3 + c];
                String label = "back".equals(k) ? "⌫" : "ok".equals(k) ? "✕" : k;
                TextView pad = padKey(label, k);
                LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(dp(64), dp(64));
                p.setMargins(dp(5), dp(5), dp(5), dp(5));
                rowL.addView(pad, p);
            }
            grid.addView(rowL);
        }
        column.addView(grid, lp(-2, -2, 6));
    }

    private TextView padKey(String label, String k) {
        TextView t = text(label, 22, Color.WHITE, true);
        t.setGravity(Gravity.CENTER);
        final String tag = "pad:" + k;
        t.setTag(tag);
        t.setFocusable(true);
        t.setClickable(true);
        t.setBackground(circle(Color.argb(30, 255, 255, 255), 0, 0));
        t.setOnFocusChangeListener((v, has) -> {
            if (has) focusKey = tag;
            t.setBackground(circle(has ? Color.WHITE : Color.argb(30, 255, 255, 255), 0, 0));
            t.setTextColor(has ? Color.rgb(24, 24, 27) : Color.WHITE);
        });
        t.setOnClickListener(v -> onPad(k));
        return t;
    }

    private void onPad(String k) {
        if ("ok".equals(k)) {
            pinUser = null;
            pin = "";
            focusKey = "";
            render();
            takeFocus();
            return;
        }
        if ("back".equals(k)) {
            if (!pin.isEmpty()) pin = pin.substring(0, pin.length() - 1);
        } else if (pin.length() < PIN_LEN) {
            pin += k;
        }
        render();
        takeFocus();
        if (pin.length() >= PIN_LEN && pinUser != null) {
            String id = pinUser.optString("id");
            String value = pin;
            lastError = "";
            pick.onPick("user:" + id + ":" + value);
        }
    }

    /** Same look as the Settings buttons: white with dark text when selected, a soft grey pill when not. */
    private View button(String label, String key, boolean primary, int widthDp) {
        TextView b = text(label, widthDp >= 380 ? 19 : 17, Color.WHITE, true);
        b.setGravity(Gravity.CENTER);
        b.setTag(key);
        b.setFocusable(true);
        b.setClickable(true);
        b.setMinWidth(dp(phone ? 0 : widthDp));
        b.setPadding(dp(28), 0, dp(28), 0);
        b.setBackground(pill(false));
        b.setOnFocusChangeListener((v, has) -> {
            if (has) focusKey = key;
            b.setBackground(pill(has));
            b.setTextColor(has ? Color.rgb(24, 24, 27) : Color.WHITE);
        });
        b.setOnClickListener(v -> pick.onPick(key));
        return b;
    }

    private GradientDrawable pill(boolean focused) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(focused ? Color.WHITE : Color.argb(26, 255, 255, 255));
        d.setCornerRadius(dp(40));
        if (!focused) d.setStroke(dp(1), Color.argb(38, 255, 255, 255));
        return d;
    }

    private GradientDrawable roundRect(int fill, float radiusDp, float strokeDp, int stroke) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(dp(radiusDp));
        if (strokeDp > 0) d.setStroke(dp(strokeDp), stroke);
        return d;
    }

    private GradientDrawable circle(int fill, float strokeDp, int stroke) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(fill);
        if (strokeDp > 0) d.setStroke(dp(strokeDp), stroke);
        return d;
    }

    // ----- keys ----------------------------------------------------------------------------


    private void collect(View v, java.util.List<View> out) {
        if (v.isFocusable() && v.getTag() != null && v.getVisibility() == VISIBLE) out.add(v);
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) collect(g.getChildAt(i), out);
        }
    }

    private static float[] centre(View v) {
        int[] loc = new int[2];
        v.getLocationOnScreen(loc);
        return new float[] {loc[0] + v.getWidth() / 2f, loc[1] + v.getHeight() / 2f};
    }

    /** Arrow keys move between this view's own buttons (and never reach the page behind). */
    private boolean moveFocus(KeyEvent e) {
        int code = e.getKeyCode();
        if (code != KeyEvent.KEYCODE_DPAD_UP && code != KeyEvent.KEYCODE_DPAD_DOWN
                && code != KeyEvent.KEYCODE_DPAD_LEFT && code != KeyEvent.KEYCODE_DPAD_RIGHT) return false;
        if (e.getAction() != KeyEvent.ACTION_DOWN) return true;
        java.util.List<View> all = new java.util.ArrayList<>();
        collect(this, all);
        View f = findFocus();
        if (all.isEmpty()) return true;
        if (f == null || !all.contains(f)) {
            all.get(0).requestFocus();
            return true;
        }
        float[] fc = centre(f);
        View best = null;
        float bestScore = Float.MAX_VALUE;
        for (View c : all) {
            if (c == f) continue;
            float[] cc = centre(c);
            float dx = cc[0] - fc[0];
            float dy = cc[1] - fc[1];
            float along;
            float across;
            if (code == KeyEvent.KEYCODE_DPAD_DOWN) { along = dy; across = Math.abs(dx); }
            else if (code == KeyEvent.KEYCODE_DPAD_UP) { along = -dy; across = Math.abs(dx); }
            else if (code == KeyEvent.KEYCODE_DPAD_RIGHT) { along = dx; across = Math.abs(dy); }
            else { along = -dx; across = Math.abs(dy); }
            if (along < 4f) continue;
            float score = along + across * 2.5f;
            if (score < bestScore) {
                bestScore = score;
                best = c;
            }
        }
        if (best != null) best.requestFocus();
        return true;
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        if (getVisibility() != VISIBLE) return super.dispatchKeyEvent(e);
        if (moveFocus(e)) return true;
        int code = e.getKeyCode();
        // a keyboard or a remote with number keys types the PIN; Delete takes a digit back
        if (pinUser != null) {
            char typed = (char) e.getUnicodeChar();
            boolean digit = typed >= '0' && typed <= '9';
            if (digit || code == KeyEvent.KEYCODE_DEL) {
                if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0) onPad(digit ? String.valueOf(typed) : "back");
                return true;
            }
        }
        if (code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_ESCAPE) {
            if (e.getAction() == KeyEvent.ACTION_UP) {
                if (pinUser != null) {
                    pinUser = null;
                    pin = "";
                    focusKey = "";
                    render();
                    takeFocus();
                } else {
                    pick.onPick("back");
                }
            }
            return true;
        }
        if ((code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER) && e.getAction() == KeyEvent.ACTION_UP) {
            View f = findFocus();
            if (f != null) f.performClick();
            return true;
        }
        if (code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER) return true;
        return super.dispatchKeyEvent(e);
    }
}
