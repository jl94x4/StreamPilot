package com.servermanagerportal.mediaplayer;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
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
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * A centred confirm box over a dimmed page ("Exit StreamPilot?", "Still watching?"). The page keeps the actions:
 * it sends the text and buttons, this view reports the pressed key ("back" for Back). It takes the remote while shown.
 */
final class NativeDialogView extends FrameLayout {

    interface Pick {
        void onPick(String key);
    }

    private static final ExecutorService IO = Executors.newFixedThreadPool(2);

    private final Pick pick;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final float density;
    private final boolean tv;
    private final LinearLayout card;
    private int accent = Color.rgb(247, 198, 0);
    private String sig = "";
    private String focusKey = "";

    NativeDialogView(Context context, Pick pick) {
        super(context);
        this.pick = pick;
        android.util.DisplayMetrics dm = context.getResources().getDisplayMetrics();
        // On a TV the box is 1.6 times the size the phone layout gives (it read as tiny from the sofa): scale from the
        // screen width, so it is the same share of the screen on every TV whatever its density setting.
        this.tv = dm.widthPixels / dm.density >= 900f;
        this.density = tv ? (dm.widthPixels / 1920f) * 1.6f : dm.density;
        setVisibility(GONE);
        setClickable(true);
        setBackgroundColor(Color.argb(166, 0, 0, 0));
        card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(32), dp(32), dp(32), dp(32));
        // A focused button grows a little: it must not be clipped by the card's padding.
        card.setClipToPadding(false);
        card.setClipChildren(false);
        setClipChildren(false);
        GradientDrawable d = new GradientDrawable();
        d.setColor(Color.rgb(20, 22, 29));
        d.setCornerRadius(dp(26));
        d.setStroke(dp(1), Color.argb(30, 255, 255, 255));
        card.setBackground(d);
        LayoutParams lp = new LayoutParams(dp(520), ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER);
        addView(card, lp);
    }

    /** TV dialogs read too big on a big screen (buttons especially): everything in them is drawn a size smaller. */
    private static final float TV_SCALE = 0.86f;

    private int dp(float v) {
        return Math.round(v * density * (tv ? TV_SCALE : 1f));
    }

    boolean hasFocusInside() {
        return getVisibility() == VISIBLE && findFocus() != null;
    }

    void setData(JSONObject root) {
        String next = root.toString();
        if (next.equals(sig) && getVisibility() == VISIBLE) return;
        boolean fresh = getVisibility() != VISIBLE || !next.equals(sig);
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
        focusKey = root.optString("focus", "");
        render(root);
        setVisibility(VISIBLE);
        if (fresh) {
            setAlpha(0f);
            animate().alpha(1f).setDuration(NativeMotion.dur(140)).start();
        }
        post(this::takeFocus);
        // Whatever opened the dialog (a native menu closing, the page's own focus restore) can hand the remote back to
        // the WebView a moment later; a dialog that never has focus never sees the D-pad. Take it again if it was lost.
        postDelayed(this::takeFocusIfLost, 150);
        postDelayed(this::takeFocusIfLost, 450);
    }

    private void takeFocus() {
        View target = focusKey.isEmpty() ? null : findViewWithTag(focusKey);
        if (target == null) target = firstButton();
        if (target != null) target.requestFocus();
    }

    private void takeFocusIfLost() {
        if (getVisibility() == VISIBLE && findFocus() == null) takeFocus();
    }

    void clear() {
        sig = "";
        card.removeAllViews();
        setVisibility(GONE);
    }

    private View firstButton() {
        java.util.List<View> all = new java.util.ArrayList<>();
        collect(card, all);
        return all.isEmpty() ? null : all.get(0);
    }

    private TextView text(String s, float sp, int color, boolean bold) {
        TextView t = new TextView(getContext());
        t.setText(s);
        if (tv) t.setTextSize(TypedValue.COMPLEX_UNIT_PX, sp * density * TV_SCALE);
        else t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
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

    private void render(JSONObject root) {
        card.removeAllViews();
        String art = root.optString("art", "");
        ViewGroup.LayoutParams cardLp = card.getLayoutParams();
        if (cardLp != null) {
            cardLp.width = dp(art.isEmpty() ? 520 : 640);
            card.setLayoutParams(cardLp);
        }
        card.setClipToOutline(true);
        if (!art.isEmpty()) {
            FrameLayout banner = new FrameLayout(getContext());
            ImageView bg = new ImageView(getContext());
            bg.setScaleType(ImageView.ScaleType.CENTER_CROP);
            banner.addView(bg, new FrameLayout.LayoutParams(-1, -1));
            View fade = new View(getContext());
            GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[] {Color.argb(40, 20, 22, 29), Color.rgb(20, 22, 29)});
            fade.setBackground(g);
            banner.addView(fade, new FrameLayout.LayoutParams(-1, -1));
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-1, dp(190));
            bp.setMargins(-dp(32), -dp(32), -dp(32), -dp(70));
            card.addView(banner, bp);
            load(art, bg);
        }
        String thumb = root.optString("thumb", "");
        boolean wide = root.optBoolean("thumbWide", false);
        boolean left = root.optBoolean("left", false);
        LinearLayout copy = new LinearLayout(getContext());
        copy.setOrientation(LinearLayout.VERTICAL);
        int gravity = left && !thumb.isEmpty() ? Gravity.START : Gravity.CENTER_HORIZONTAL;
        String eyebrow = root.optString("eyebrow", "");
        if (!eyebrow.isEmpty()) {
            TextView e = text(eyebrow.toUpperCase(), 12, accent, true);
            e.setLetterSpacing(0.2f);
            e.setGravity(gravity);
            copy.addView(e, lp(-1, -2, 0));
        }
        TextView title = text(root.optString("title", ""), 26, Color.WHITE, true);
        title.setGravity(gravity);
        title.setMaxLines(3);
        title.setEllipsize(TextUtils.TruncateAt.END);
        String logo = root.optString("logo", "");
        if (!logo.isEmpty()) {
            ImageView li = new ImageView(getContext());
            li.setAdjustViewBounds(true);
            li.setScaleType(ImageView.ScaleType.FIT_CENTER);
            li.setVisibility(GONE);
            LinearLayout.LayoutParams logoLp = lp(-2, dp(64), 8);
            logoLp.gravity = Gravity.CENTER_HORIZONTAL;
            copy.addView(li, logoLp);
            load(logo, li, () -> {
                li.setVisibility(VISIBLE);
                title.setVisibility(GONE);
            });
        }
        copy.addView(title, lp(-1, -2, eyebrow.isEmpty() ? 0 : 8));
        String sub = root.optString("subtitle", "");
        if (!sub.isEmpty()) {
            TextView s = text(sub, 16, Color.argb(115, 255, 255, 255), false);
            s.setGravity(gravity);
            copy.addView(s, lp(-1, -2, 4));
        }
        String body = root.optString("body", "");
        if (!body.isEmpty()) {
            TextView b = text(body, 18, Color.argb(190, 255, 255, 255), false);
            b.setGravity(gravity);
            b.setLineSpacing(0, 1.2f);
            copy.addView(b, lp(-1, -2, 14));
        }
        String meta = root.optString("meta", "");
        if (!meta.isEmpty()) {
            TextView m = text(meta, 15, Color.argb(150, 255, 255, 255), false);
            m.setGravity(gravity);
            copy.addView(m, lp(-1, -2, 8));
        }
        String summary = root.optString("summary", "");
        if (!summary.isEmpty()) {
            TextView sm = text(summary, 15, Color.argb(170, 255, 255, 255), false);
            sm.setGravity(gravity);
            sm.setMaxLines(3);
            sm.setEllipsize(TextUtils.TruncateAt.END);
            sm.setLineSpacing(0, 1.15f);
            copy.addView(sm, lp(-1, -2, 10));
        }
        JSONObject prog = root.optJSONObject("progress");
        if (prog != null) {
            LinearLayout bar = new LinearLayout(getContext());
            GradientDrawable track = new GradientDrawable();
            track.setColor(Color.argb(46, 255, 255, 255));
            track.setCornerRadius(dp(3));
            bar.setBackground(track);
            View fill = new View(getContext());
            GradientDrawable fd = new GradientDrawable();
            fd.setColor(accent);
            fd.setCornerRadius(dp(3));
            fill.setBackground(fd);
            float pct = (float) Math.max(0, Math.min(100, prog.optDouble("pct", 0)));
            bar.addView(fill, new LinearLayout.LayoutParams(0, -1, pct));
            bar.addView(new View(getContext()), new LinearLayout.LayoutParams(0, -1, 100f - pct));
            copy.addView(bar, lp(-1, dp(5), 16));
            LinearLayout times = new LinearLayout(getContext());
            TextView tl = text(prog.optString("l", ""), 14, Color.argb(160, 255, 255, 255), false);
            TextView tr = text(prog.optString("r", ""), 14, Color.argb(160, 255, 255, 255), false);
            tr.setGravity(Gravity.END);
            times.addView(tl, new LinearLayout.LayoutParams(-2, -2));
            times.addView(tr, new LinearLayout.LayoutParams(0, -2, 1f));
            copy.addView(times, lp(-1, -2, 8));
        }
        if (!thumb.isEmpty()) {
            LinearLayout row = new LinearLayout(getContext());
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            int w = wide ? 190 : 110;
            int h = wide ? 107 : 165;
            ImageView img = new ImageView(getContext());
            img.setScaleType(ImageView.ScaleType.CENTER_CROP);
            GradientDrawable ph = new GradientDrawable();
            ph.setColor(Color.rgb(39, 39, 48));
            ph.setCornerRadius(dp(14));
            img.setBackground(ph);
            img.setClipToOutline(true);
            img.setOutlineProvider(new android.view.ViewOutlineProvider() {
                @Override
                public void getOutline(View v, android.graphics.Outline o) {
                    o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), dp(14));
                }
            });
            row.addView(img, new LinearLayout.LayoutParams(dp(w), dp(h)));
            LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            cp.leftMargin = dp(24);
            row.addView(copy, cp);
            card.addView(row, lp(-1, -2, 0));
            load(thumb, img);
        } else {
            card.addView(copy, lp(-1, -2, 0));
        }
        JSONArray buttons = root.optJSONArray("buttons");
        if (buttons != null) {
            boolean inRow = root.optBoolean("row", false);
            LinearLayout rowBox = null;
            if (inRow) {
                rowBox = new LinearLayout(getContext());
                rowBox.setOrientation(LinearLayout.HORIZONTAL);
                rowBox.setClipChildren(false);
                rowBox.setClipToPadding(false);
                card.addView(rowBox, lp(-1, -2, 24));
            }
            int shown = 0;
            for (int i = 0; i < buttons.length(); i++) {
                JSONObject b = buttons.optJSONObject(i);
                if (b == null) continue;
                String detail = b.optString("d", "");
                String right = b.optString("r", "");
                View v = (detail.isEmpty() && right.isEmpty())
                        ? button(b.optString("l"), b.optString("k"), b.optBoolean("p", false))
                        : listButton(b.optString("l"), detail, right, b.optString("k"));
                if (inRow) {
                    LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(0, dp(tv ? 40 : 54), 1f);
                    if (shown > 0) rp.leftMargin = dp(10);
                    rowBox.addView(v, rp);
                } else {
                    card.addView(v, lp(-1, dp(detail.isEmpty() ? (tv ? 40 : 54) : (tv ? 54 : 64)), shown == 0 ? 24 : 10));
                }
                shown++;
            }
        }
    }

    /** A picker row: big label, a dimmer detail line after it, and a value on the right. Same pill look. */
    private View listButton(String label, String detail, String right, String key) {
        LinearLayout row = new LinearLayout(getContext());
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(24), 0, dp(24), 0);
        row.setTag(key);
        row.setFocusable(true);
        row.setClickable(true);
        row.setBackground(pill(false));
        TextView l = text(label, 18, Color.WHITE, true);
        TextView d = text(detail, 14, Color.argb(150, 255, 255, 255), false);
        d.setSingleLine(true);
        d.setEllipsize(TextUtils.TruncateAt.END);
        TextView r = text(right, 14, Color.argb(150, 255, 255, 255), false);
        row.addView(l, new LinearLayout.LayoutParams(-2, -2));
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(0, -2, 1f);
        dlp.leftMargin = dp(14);
        row.addView(d, dlp);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-2, -2);
        rlp.leftMargin = dp(12);
        row.addView(r, rlp);
        row.setOnFocusChangeListener((v, has) -> {
            row.setBackground(pill(has));
            l.setTextColor(has ? Color.rgb(24, 24, 27) : Color.WHITE);
            int dim = has ? Color.argb(170, 24, 24, 27) : Color.argb(150, 255, 255, 255);
            d.setTextColor(dim);
            r.setTextColor(dim);
        });
        row.setOnClickListener(v -> pick.onPick(key));
        return row;
    }

    private void load(String url, ImageView into) {
        load(url, into, null);
    }

    private void load(String url, ImageView into, Runnable done) {
        IO.execute(() -> {
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
                c.setConnectTimeout(8000);
                c.setReadTimeout(8000);
                try (InputStream in = c.getInputStream()) {
                    Bitmap b = BitmapFactory.decodeStream(in);
                    if (b != null) ui.post(() -> {
                        into.setImageBitmap(b);
                        if (done != null) done.run();
                    });
                }
            } catch (Throwable ignored) {
                /* placeholder stays */
            }
        });
    }

    /** Same look as the Settings buttons: white with dark text when selected, a soft grey pill when not. */
    private View button(String label, String key, boolean primary) {
        TextView b = text(label, tv ? 15 : 17, Color.WHITE, true);
        b.setGravity(Gravity.CENTER);
        b.setTag(key);
        b.setFocusable(true);
        b.setClickable(true);
        b.setBackground(pill(false));
        b.setOnFocusChangeListener((v, has) -> {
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
        if (findFocus() == null) takeFocus();
        if (moveFocus(e)) return true;
        int code = e.getKeyCode();
        if (code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_ESCAPE) {
            if (e.getAction() == KeyEvent.ACTION_UP) pick.onPick("back");
            return true;
        }
        if (code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER) {
            if (e.getAction() == KeyEvent.ACTION_UP) {
                View f = findFocus();
                if (f != null) f.performClick();
            }
            return true;
        }
        return super.dispatchKeyEvent(e);
    }
}
