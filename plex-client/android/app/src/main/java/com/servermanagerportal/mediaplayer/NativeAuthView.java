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
    private int accent = Color.rgb(247, 198, 0);
    private String sig = "";
    private JSONObject data;
    private JSONObject pinUser;
    private String pin = "";
    private String lastError = "";
    private String focusKey = "";

    NativeAuthView(Context context, Pick pick) {
        super(context);
        this.pick = pick;
        this.density = context.getResources().getDisplayMetrics().density;
        setVisibility(GONE);
        setClickable(true);
        GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[] {Color.rgb(16, 19, 30), Color.rgb(6, 7, 11)});
        setBackground(bg);
        // The original sign-in look: a slow, tilted poster wall behind left-aligned copy.
        addView(new AuthWallView(context), new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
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
        if (pinUser != null) renderPin();
        else if ("profiles".equals(stage)) renderProfiles();
        else renderText();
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
        try (InputStream in = getContext().getAssets().open("public/logo.png")) {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inSampleSize = 2;
            Bitmap b = BitmapFactory.decodeStream(in, null, o);
            if (b != null) logo.setImageBitmap(b);
        } catch (Throwable ignored) {
            /* no logo */
        }
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(dp(300), dp(66));
        if (center) p.gravity = Gravity.CENTER_HORIZONTAL;
        into.addView(logo, p);
    }

    /** Text sizes on the sign-in copy: a little larger than the old page, which read small on a big TV. */
    private static final float BIG = 1.15f;

    private static final int AMBER = Color.rgb(247, 198, 0);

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
        bg.setColor(Color.argb(26, 247, 198, 0));
        bg.setStroke(dp(1), Color.argb(90, 247, 198, 0));
        pill.setBackground(bg);
        View dot = new View(getContext());
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(AMBER);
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
                new int[] {Color.rgb(255, 210, 122), AMBER, Color.rgb(255, 122, 26)}, new float[] {0f, 0.45f, 1f},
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
        m.setColor(AMBER);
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
        TextView b = px(label, 19, Color.rgb(24, 24, 27), 800);
        b.setGravity(Gravity.CENTER);
        b.setTag(key);
        b.setFocusable(true);
        b.setClickable(true);
        b.setMinWidth(dp(380));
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
            new int[] {Color.rgb(247, 197, 72), AMBER, Color.rgb(240, 138, 18)});
        g.setCornerRadius(dp(999));
        if (focused) g.setStroke(dp(3), Color.WHITE);
        return g;
    }

    /** Connect and "enter this code" screens: left-aligned copy over the poster wall, as the page had it. */
    private void renderText() {
        column.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        column.setPadding(dp(110), dp(40), dp(96), dp(40));
        ImageView mark = new ImageView(getContext());
        mark.setScaleType(ImageView.ScaleType.FIT_START);
        try (InputStream in = getContext().getAssets().open("public/logo.png")) {
            Bitmap b = BitmapFactory.decodeStream(in);
            if (b != null) mark.setImageBitmap(b);
        } catch (Throwable ignored) {
            /* no logo */
        }
        column.addView(mark, lp(dp(300 * BIG), dp(66 * BIG), 0));
        String eyebrow = data.optString("eyebrow", "");
        String title = data.optString("title", "");
        String accentLine = data.optString("titleAccent", "");
        if (!eyebrow.isEmpty()) column.addView(eyebrowPill(eyebrow), lp(-2, -2, 34));
        TextView h = px(title, accentLine.isEmpty() ? 52 : 64, Color.WHITE, 900);
        h.setLetterSpacing(-0.02f);
        column.addView(h, lp(-2, -2, eyebrow.isEmpty() ? 34 : 22));
        if (!accentLine.isEmpty()) {
            TextView a = gradientLine(accentLine, 64);
            a.setLetterSpacing(-0.02f);
            column.addView(a, lp(-2, -2, 4));
        }
        String sub = data.optString("subtitle", "");
        if (!sub.isEmpty()) {
            TextView s = px(sub, 20, Color.rgb(161, 161, 170), 400);
            s.setMaxWidth(dp(640));
            s.setLineSpacing(0, 1.3f);
            column.addView(s, lp(-2, -2, 20));
        }
        JSONArray features = data.optJSONArray("features");
        if (features != null && features.length() > 0) {
            LinearLayout row = new LinearLayout(getContext());
            row.setOrientation(LinearLayout.HORIZONTAL);
            for (int i = 0; i < features.length(); i++) {
                LinearLayout.LayoutParams fp = new LinearLayout.LayoutParams(-2, -2);
                if (i > 0) fp.leftMargin = dp(12);
                row.addView(featureChip(features.optString(i)), fp);
            }
            column.addView(row, lp(-2, -2, 26));
        }
        String code = data.optString("code", "");
        if (!code.isEmpty()) {
            LinearLayout tiles = new LinearLayout(getContext());
            tiles.setOrientation(LinearLayout.HORIZONTAL);
            for (int i = 0; i < code.length(); i++) {
                TextView t = px(String.valueOf(code.charAt(i)), 44, Color.WHITE, 700);
                t.setGravity(Gravity.CENTER);
                t.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
                GradientDrawable d = new GradientDrawable();
                d.setColor(Color.argb(140, 0, 0, 0));
                d.setCornerRadius(dp(16));
                d.setStroke(dp(1.5f), Color.argb(120, Color.red(accent), Color.green(accent), Color.blue(accent)));
                t.setBackground(d);
                LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(dp(70), dp(92));
                if (i > 0) p.leftMargin = dp(12);
                tiles.addView(t, p);
            }
            column.addView(tiles, lp(-2, -2, 28));
            String where = data.optString("codeHint", "");
            if (!where.isEmpty()) column.addView(px(where, 18, Color.rgb(212, 212, 216), 500), lp(-2, -2, 18));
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
                column.addView(v, lp(-2, dp(62), i == 0 ? 32 : 14));
            }
        }
        String note = data.optString("note", "");
        if (!note.isEmpty()) column.addView(px(note, 15, Color.rgb(113, 113, 122), 400), lp(-2, -2, 18));
        errorLine(column, false);
    }

    private void errorLine(ViewGroup into, boolean center) {
        String err = data == null ? "" : data.optString("error", "");
        if (err.isEmpty()) return;
        TextView e = text(err, 14, Color.rgb(254, 202, 202), false);
        e.setMaxWidth(dp(520));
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
        column.setPadding(dp(60), dp(30), dp(60), dp(30));
        logo(column, true);
        TextView t = text(data.optString("title", "Who’s watching?"), 34, Color.WHITE, true);
        t.setGravity(Gravity.CENTER);
        column.addView(t, lp(-2, -2, 26));
        String sub = data.optString("subtitle", "");
        if (!sub.isEmpty()) {
            TextView s = text(sub, 15, Color.rgb(161, 161, 170), false);
            column.addView(s, lp(-2, -2, 8));
        }
        LinearLayout row = new LinearLayout(getContext());
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER);
        row.setClipChildren(false);
        row.setClipToPadding(false);
        JSONArray users = data.optJSONArray("users");
        if (users != null) {
            for (int i = 0; i < users.length(); i++) {
                JSONObject u = users.optJSONObject(i);
                if (u != null) row.addView(profile(u), new LinearLayout.LayoutParams(dp(220), ViewGroup.LayoutParams.WRAP_CONTENT));
            }
        }
        column.addView(row, lp(-2, -2, 30));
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
        ImageView av = avatarView(u.optString("thumb"), name, 150);
        ring.addView(av, new FrameLayout.LayoutParams(dp(150), dp(150)));
        cell.addView(ring, new LinearLayout.LayoutParams(dp(160), dp(160)));
        TextView n = text(name + (prot ? "  🔒" : ""), 19, Color.rgb(212, 212, 216), true);
        n.setGravity(Gravity.CENTER);
        // Long account names (e-mail style) wrap onto a second line instead of being cut off.
        n.setMaxLines(2);
        n.setEllipsize(android.text.TextUtils.TruncateAt.END);
        cell.addView(n, lp(-1, -2, 10));
        cell.setOnFocusChangeListener((v, has) -> {
            focusKey = has ? key : focusKey;
            ring.setBackground(ovalRing(has ? Color.WHITE : Color.TRANSPARENT));
            cell.animate().scaleX(has ? 1.06f : 1f).scaleY(has ? 1.06f : 1f).setDuration(120).start();
            n.setTextColor(has ? Color.WHITE : Color.rgb(212, 212, 216));
        });
        cell.setOnClickListener(v -> chooseUser(u));
        return cell;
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
                HttpURLConnection c = (HttpURLConnection) new URL(thumb).openConnection();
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
        b.setMinWidth(dp(widthDp));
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

    private int lighten(int c) {
        return Color.rgb(Math.min(255, Color.red(c) + 24), Math.min(255, Color.green(c) + 24), Math.min(255, Color.blue(c) + 24));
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
