package com.servermanagerportal.mediaplayer;

import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Native phone Settings (beta). The page scans its own Settings screen into rows and sends them here; taps go back as
 * `action` events (a row key) that the page turns into clicks on its own controls, so every setting keeps working.
 */
@CapacitorPlugin(name = "NativePhoneSettings")
public class NativePhoneSettingsPlugin extends Plugin {

    private SettingsView view;

    @PluginMethod
    public void show(PluginCall call) {
        final String json = call.getString("page", "");
        final Integer top = call.getInt("top", 0);
        final Activity activity = getActivity();
        if (activity == null) {
            call.reject("no activity");
            return;
        }
        activity.runOnUiThread(() -> {
            try {
                ensureView(activity);
                view.bind(new JSONObject(json));
                ViewGroup.MarginLayoutParams lp = (ViewGroup.MarginLayoutParams) view.getLayoutParams();
                int px = Math.max(0, top == null ? 0 : top);
                if (lp.topMargin != px) {
                    lp.topMargin = px;
                    view.setLayoutParams(lp);
                }
                view.setVisibility(View.VISIBLE);
                call.resolve();
            } catch (Throwable t) {
                call.reject(String.valueOf(t));
            }
        });
    }

    @PluginMethod
    public void hide(PluginCall call) {
        final Activity activity = getActivity();
        if (activity != null) {
            activity.runOnUiThread(() -> {
                if (view != null) view.setVisibility(View.GONE);
            });
        }
        call.resolve();
    }

    private void ensureView(Activity activity) {
        if (view != null) return;
        view = new SettingsView(activity);
        view.setVisibility(View.GONE);
        android.webkit.WebView web = getBridge() == null ? null : getBridge().getWebView();
        ViewGroup parent = web != null && web.getParent() instanceof ViewGroup
            ? (ViewGroup) web.getParent()
            : activity.findViewById(android.R.id.content);
        // Above the WebView (touches must reach it); the page keeps its top bar above `top`.
        parent.addView(view, new ViewGroup.MarginLayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private void emit(String id) {
        JSObject data = new JSObject();
        data.put("id", id);
        notifyListeners("action", data);
    }

    /** "rgb(1, 2, 3)" / "rgba(1, 2, 3, 0.5)" / "1 2 3" as an ARGB int. */
    private static int css(String value, int fallback) {
        if (value == null || value.isEmpty()) return fallback;
        try {
            String v = value.replaceAll("[^0-9.,\\s]", " ").trim().replace(",", " ");
            String[] p = v.split("\\s+");
            if (p.length < 3) return fallback;
            int r = Math.round(Float.parseFloat(p[0]));
            int g = Math.round(Float.parseFloat(p[1]));
            int b = Math.round(Float.parseFloat(p[2]));
            float a = p.length > 3 ? Float.parseFloat(p[3]) : 1f;
            return Color.argb(Math.round(a * 255), r, g, b);
        } catch (Throwable t) {
            return fallback;
        }
    }

    /** A row of pills that wraps onto further lines, each line centred (the web tab bar: flex-wrap + justify-center). */
    private static final class CenterWrap extends ViewGroup {
        private final int gap;

        CenterWrap(Context c, int gap) {
            super(c);
            this.gap = gap;
        }

        @Override
        protected void onMeasure(int wSpec, int hSpec) {
            int maxW = MeasureSpec.getSize(wSpec);
            int x = 0;
            int lineH = 0;
            int total = 0;
            for (int i = 0; i < getChildCount(); i++) {
                View ch = getChildAt(i);
                int hh = ch.getLayoutParams() != null && ch.getLayoutParams().height > 0 ? MeasureSpec.makeMeasureSpec(ch.getLayoutParams().height, MeasureSpec.EXACTLY) : MeasureSpec.UNSPECIFIED;
                ch.measure(MeasureSpec.makeMeasureSpec(maxW, MeasureSpec.AT_MOST), hh);
                if (x > 0 && x + gap + ch.getMeasuredWidth() > maxW) {
                    total += lineH + gap;
                    x = 0;
                    lineH = 0;
                }
                x += (x > 0 ? gap : 0) + ch.getMeasuredWidth();
                lineH = Math.max(lineH, ch.getMeasuredHeight());
            }
            total += lineH;
            setMeasuredDimension(maxW, total);
        }

        @Override
        protected void onLayout(boolean changed, int l, int t, int r, int b) {
            int maxW = r - l;
            int i = 0;
            int y = 0;
            while (i < getChildCount()) {
                int start = i;
                int w = 0;
                int lineH = 0;
                while (i < getChildCount()) {
                    View ch = getChildAt(i);
                    int add = (i > start ? gap : 0) + ch.getMeasuredWidth();
                    if (i > start && w + add > maxW) break;
                    w += add;
                    lineH = Math.max(lineH, ch.getMeasuredHeight());
                    i++;
                }
                int x = (maxW - w) / 2;
                for (int k = start; k < i; k++) {
                    View ch = getChildAt(k);
                    ch.layout(x, y, x + ch.getMeasuredWidth(), y + ch.getMeasuredHeight());
                    x += ch.getMeasuredWidth() + gap;
                }
                y += lineH + gap;
            }
        }
    }

    /** The page's switch: 42x25 pill, white knob, accent track when on. */
    private static final class Switch extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private boolean on;
        private int accent = 0xFFF7C600;
        private int offTrack = 0x24FFFFFF;

        Switch(Context c) {
            super(c);
        }

        void set(boolean on, int accent) {
            this.on = on;
            this.accent = accent;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float w = getWidth();
            float h = getHeight();
            paint.setColor(on ? accent : offTrack);
            canvas.drawRoundRect(0, 0, w, h, h / 2f, h / 2f, paint);
            float pad = h * 0.12f;
            float r = (h - pad * 2f) / 2f;
            float cx = on ? w - pad - r : pad + r;
            paint.setColor(Color.WHITE);
            canvas.drawCircle(cx, h / 2f, r, paint);
        }
    }

    /** A small right-pointing chevron. */
    private static final class Chevron extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();

        Chevron(Context c, int color, float strokePx) {
            super(c);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
            paint.setStrokeWidth(strokePx);
            paint.setColor(color);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float w = getWidth();
            float h = getHeight();
            path.reset();
            path.moveTo(w * 0.35f, h * 0.2f);
            path.lineTo(w * 0.68f, h * 0.5f);
            path.lineTo(w * 0.35f, h * 0.8f);
            canvas.drawPath(path, paint);
        }
    }

    private final class SettingsView extends FrameLayout {
        private final float d;
        private final ScrollView scroll;
        private final LinearLayout column;
        private final LinearLayout barBox;
        private int accent = 0xFFF7C600;
        private int titleCol = 0xFFC9D1D9;
        private int descCol = 0xFF8B949E;
        private int cardBorder = 0x1AFFFFFF;
        private int cardBg = 0x08FFFFFF;
        private float cardRadius = 16f;
        private String lastJson = "";
        private int savedScroll = -1;

        SettingsView(Context context) {
            super(context);
            d = context.getResources().getDisplayMetrics().density;
            setBackgroundColor(0xFF07080C);
            scroll = new ScrollView(context);
            scroll.setVerticalScrollBarEnabled(false);
            scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
            column = new LinearLayout(context);
            column.setOrientation(LinearLayout.VERTICAL);
            column.setPadding(dp(16), dp(24), dp(16), dp(112));
            scroll.addView(column, new ScrollView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            addView(scroll, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            barBox = new LinearLayout(context);
            barBox.setOrientation(LinearLayout.VERTICAL);
            barBox.setGravity(Gravity.END);
            LayoutParams bp = new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.END);
            bp.setMargins(dp(16), 0, dp(16), dp(20));
            addView(barBox, bp);
            NativePhoneTheme.addListener(() -> {
                try {
                    if (!lastJson.isEmpty() && getVisibility() == View.VISIBLE) bind(new JSONObject(lastJson));
                } catch (Exception ignored) {
                    android.util.Log.w("SPSwallowed", "NativePhoneSettings:theme");
                }
            });
        }

        int dp(float v) {
            return Math.round(v * d);
        }

        private float sc() {
            return NativePhoneTheme.scale();
        }

        private TextView text(String s, float sp, int color, int weight) {
            TextView tv = new TextView(getContext());
            tv.setText(s);
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp * sc());
            tv.setTextColor(color);
            tv.setTypeface(NativePhoneTheme.face(getContext(), weight));
            tv.setIncludeFontPadding(false);
            return tv;
        }

        private LinearLayout.LayoutParams lp(int w, int h, float topDp) {
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w, h);
            p.topMargin = dp(topDp);
            return p;
        }

        private GradientDrawable pill(int fill, int stroke, float radiusDp) {
            GradientDrawable g = new GradientDrawable();
            g.setColor(fill);
            g.setCornerRadius(dp(radiusDp));
            if (stroke != 0) g.setStroke(dp(1), stroke);
            return g;
        }

        private String pendingJson;

        private boolean typing() {
            View f = findFocus();
            return f instanceof android.widget.EditText;
        }

        void bind(JSONObject o) throws Exception {
            // Keep the text box (and keyboard) alive while typing: draw the newest page when it loses focus.
            if (typing()) {
                pendingJson = o.toString();
                return;
            }
            lastJson = o.toString();
            JSONObject st = o.optJSONObject("style");
            if (st != null) {
                setBackgroundColor(0xFF000000 | css(st.optString("surface"), 0xFF07080C));
                accent = 0xFF000000 | css(st.optString("accent"), 0xFFF7C600);
                NativePhoneTheme.setAccent(st.optString("accent"));
                accent = NativePhoneTheme.accent;
                titleCol = css(st.optString("titleCol"), 0xFFC9D1D9);
                descCol = css(st.optString("descCol"), 0xFF8B949E);
                cardBorder = css(st.optString("cardBorder"), 0x1AFFFFFF);
                cardBg = css(st.optString("cardBg"), 0x08FFFFFF);
                cardRadius = (float) st.optDouble("cardRadius", 16);
            }
            int keep = scroll.getScrollY();
            column.removeAllViews();
            JSONArray rows = o.optJSONArray("rows");
            String prev = "";
            if (rows != null) {
                for (int i = 0; i < rows.length(); i++) {
                    JSONObject r = rows.getJSONObject(i);
                    String k = r.optString("k");
                    addRow(r, k, prev, st);
                    prev = k;
                }
            }
            bindBar(o.optJSONObject("bar"));
            final int y = keep;
            scroll.post(() -> scroll.scrollTo(0, y));
        }

        private void addRow(JSONObject r, String k, String prev, JSONObject st) throws Exception {
            switch (k) {
                case "eyebrow": {
                    TextView t = text(r.optString("t").toUpperCase(), 10f, accent, 900);
                    t.setLetterSpacing(0.25f);
                    column.addView(t, lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0));
                    break;
                }
                case "title": {
                    TextView t = text(r.optString("t"), 24f, css(st == null ? "" : st.optString("h1Col"), 0xFFC9D1D9), 900);
                    t.setLetterSpacing(-0.025f);
                    column.addView(t, lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, 4));
                    break;
                }
                case "hint": {
                    TextView t = text(r.optString("t"), 16f, descCol, 400);
                    column.addView(t, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 8));
                    break;
                }
                case "tabs":
                    addTabs(r, st);
                    break;
                case "h": {
                    TextView t = text(r.optString("t").toUpperCase(), 12f, descCol, 900);
                    t.setLetterSpacing(0.1f);
                    column.addView(t, lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, "h".equals(prev) || "tabs".equals(prev) ? 24 : 24));
                    break;
                }
                case "p": {
                    TextView t = text(r.optString("t"), 13f, r.optBoolean("err") ? 0xFFF87171 : descCol, 400);
                    column.addView(t, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 12));
                    break;
                }
                case "ver": {
                    TextView t = text(r.optString("t"), 12f, (descCol & 0x00FFFFFF) | 0xB3000000, 700);
                    column.addView(t, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 24));
                    break;
                }
                case "toggle":
                case "heart":
                    addToggle(r, k);
                    break;
                case "choice":
                    addChoice(r, st);
                    break;
                case "btn":
                    addButton(r);
                    break;
                case "reorder":
                    addReorder(r);
                    break;
                case "input":
                    addInput(r);
                    break;
                default:
                    break;
            }
        }

        private void addTabs(JSONObject r, JSONObject st) {
            JSONArray keys = r.optJSONArray("keys");
            JSONArray labels = r.optJSONArray("labels");
            if (keys == null || labels == null) return;
            int sel = r.optInt("sel", 0);
            CenterWrap wrap = new CenterWrap(getContext(), dp(8));
            int onCol = css(st == null ? "" : st.optString("tabOnCol"), accent);
            int onBg = css(st == null ? "" : st.optString("tabOnBg"), 0x26F7C600);
            int onBd = css(st == null ? "" : st.optString("tabOnBd"), 0x80F7C600);
            int offCol = css(st == null ? "" : st.optString("tabOffCol"), 0xFF8B949E);
            int offBg = css(st == null ? "" : st.optString("tabOffBg"), 0x0DFFFFFF);
            int offBd = css(st == null ? "" : st.optString("tabOffBd"), 0xFF30363D);
            for (int i = 0; i < keys.length(); i++) {
                final String key = keys.optString(i);
                boolean on = i == sel;
                TextView t = text(labels.optString(i), 12.8f, on ? onCol : offCol, 700);
                t.setGravity(Gravity.CENTER);
                t.setBackground(pill(on ? onBg : offBg, on ? onBd : offBd, 22));
                t.setPadding(dp(13), 0, dp(13), 0);
                t.setOnClickListener(v -> emit(key));
                wrap.addView(t, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(44)));
            }
            column.addView(wrap, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 24));
        }

        /** Card with the row's title and description on the left; `right` goes on the right. */
        private LinearLayout card(JSONObject r, View right, final String key, boolean topRow) {
            LinearLayout card = new LinearLayout(getContext());
            card.setOrientation(LinearLayout.HORIZONTAL);
            card.setGravity(Gravity.CENTER_VERTICAL);
            card.setBackground(pill(cardBg, cardBorder, cardRadius));
            card.setPadding(dp(14.4f), dp(11.2f), dp(14.4f), dp(11.2f));
            LinearLayout left = new LinearLayout(getContext());
            left.setOrientation(LinearLayout.VERTICAL);
            TextView t = text(r.optString("t"), 15.2f, titleCol, 700);
            left.addView(t, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            if (!r.optString("d").isEmpty()) {
                TextView dsc = text(r.optString("d"), 12.48f, descCol, 400);
                if (android.os.Build.VERSION.SDK_INT >= 28) dsc.setLineHeight(dp(17.16f * sc()));
                left.addView(dsc, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 3));
            }
            card.addView(left, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rp.leftMargin = dp(12);
            card.addView(right, rp);
            card.setOnClickListener(v -> emit(key));
            column.addView(card, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 12));
            return card;
        }

        private void addToggle(JSONObject r, String kind) {
            boolean on = r.optBoolean("on");
            LinearLayout right = new LinearLayout(getContext());
            right.setGravity(Gravity.CENTER_VERTICAL);
            TextView lab = text(on ? "ON" : "OFF", 12.48f, on ? accent : descCol, 900);
            lab.setLetterSpacing(0.12f);
            right.addView(lab);
            Switch sw = new Switch(getContext());
            sw.set(on, accent);
            LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(dp(42), dp(25));
            sp.leftMargin = dp(12);
            right.addView(sw, sp);
            card(r, right, r.optString("key"), false);
        }

        private void addChoice(JSONObject r, JSONObject st) {
            LinearLayout chip = new LinearLayout(getContext());
            chip.setGravity(Gravity.CENTER_VERTICAL);
            chip.setBackground(pill(css(st == null ? "" : st.optString("chipBg"), 0x1AFFFFFF), 0, 22));
            chip.setPadding(dp(16), dp(7), dp(12), dp(7));
            TextView v = text(r.optString("v"), 13.12f, css(st == null ? "" : st.optString("chipCol"), 0xE6FFFFFF), 700);
            chip.addView(v);
            Chevron cv = new Chevron(getContext(), 0xB3FFFFFF, dp(1.8f));
            LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(dp(18), dp(18));
            cp.leftMargin = dp(6);
            chip.addView(cv, cp);
            card(r, chip, r.optString("key"), false);
        }

        private View arrowButton(boolean up, boolean disabled, final String key) {
            FrameLayout f = new FrameLayout(getContext());
            f.setBackground(pill(0x1AFFFFFF, 0, 18));
            Chevron cv = new Chevron(getContext(), 0xE6FFFFFF, dp(1.8f));
            cv.setRotation(up ? -90f : 90f);
            f.addView(cv, new FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER));
            f.setAlpha(disabled ? 0.3f : 1f);
            if (!disabled) f.setOnClickListener(v -> emit(key));
            return f;
        }

        private void addReorder(JSONObject r) {
            LinearLayout card = new LinearLayout(getContext());
            card.setGravity(Gravity.CENTER_VERTICAL);
            card.setBackground(pill(cardBg, cardBorder, cardRadius));
            card.setPadding(dp(14.4f), dp(8), dp(10), dp(8));
            TextView n = text(String.valueOf(r.optInt("n")), 13f, descCol, 900);
            card.addView(n, new LinearLayout.LayoutParams(dp(24), ViewGroup.LayoutParams.WRAP_CONTENT));
            TextView t = text(r.optString("t"), 15.2f, titleCol, 700);
            card.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(dp(36), dp(36));
            ap.leftMargin = dp(6);
            card.addView(arrowButton(true, r.optBoolean("upDis"), r.optString("up")), ap);
            card.addView(arrowButton(false, r.optBoolean("downDis"), r.optString("down")), ap);
            column.addView(card, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 8));
        }

        private void addInput(JSONObject r) {
            LinearLayout box = new LinearLayout(getContext());
            box.setOrientation(LinearLayout.VERTICAL);
            box.setBackground(pill(cardBg, cardBorder, cardRadius));
            box.setPadding(dp(14.4f), dp(11.2f), dp(14.4f), dp(11.2f));
            box.addView(text(r.optString("t"), 15.2f, titleCol, 700));
            final android.widget.EditText et = new android.widget.EditText(getContext());
            et.setText(r.optString("v"));
            et.setHint(r.optString("ph"));
            et.setHintTextColor(0x66FFFFFF & descCol | 0x66000000);
            et.setTextColor(0xFFF4F4F5);
            et.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f * sc());
            et.setTypeface(NativePhoneTheme.face(getContext(), 400));
            et.setSingleLine(true);
            et.setBackground(pill(0x14FFFFFF, 0, 12));
            et.setPadding(dp(12), dp(10), dp(12), dp(10));
            int type = r.optBoolean("num") ? android.text.InputType.TYPE_CLASS_NUMBER
                : android.text.InputType.TYPE_CLASS_TEXT | (r.optBoolean("url") ? android.text.InputType.TYPE_TEXT_VARIATION_URI : 0);
            et.setInputType(type | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
            et.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
            final String key = r.optString("key");
            final String start = r.optString("v");
            final Runnable commit = () -> {
                String now = et.getText().toString();
                if (!now.equals(start)) emit("set\u0001" + key + "\u0001" + now);
                if (pendingJson != null) {
                    final String p = pendingJson;
                    pendingJson = null;
                    post(() -> {
                        try {
                            bind(new JSONObject(p));
                        } catch (Exception ignored) {
                            android.util.Log.w("SPSwallowed", "NativePhoneSettings:pending");
                        }
                    });
                }
            };
            et.setOnEditorActionListener((v, actionId, ev) -> {
                et.clearFocus();
                android.view.inputmethod.InputMethodManager imm = (android.view.inputmethod.InputMethodManager) getContext().getSystemService(Context.INPUT_METHOD_SERVICE);
                if (imm != null) imm.hideSoftInputFromWindow(et.getWindowToken(), 0);
                return true;
            });
            et.setOnFocusChangeListener((v, has) -> {
                if (!has) commit.run();
            });
            LinearLayout.LayoutParams ep = lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 8);
            box.addView(et, ep);
            column.addView(box, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 12));
        }

        private void addButton(JSONObject r) {
            TextView b = text(r.optString("t"), 14f, r.optBoolean("accent") ? accent : titleCol, 700);
            b.setGravity(Gravity.CENTER);
            b.setBackground(pill(cardBg, cardBorder, cardRadius));
            b.setPadding(dp(14), dp(12), dp(14), dp(12));
            b.setAlpha(r.optBoolean("dis") ? 0.5f : 1f);
            final String key = r.optString("key");
            b.setOnClickListener(v -> emit(key));
            column.addView(b, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 12));
        }

        private void bindBar(JSONObject bar) {
            barBox.removeAllViews();
            if (bar == null) {
                barBox.setVisibility(View.GONE);
                return;
            }
            barBox.setVisibility(View.VISIBLE);
            String status = bar.optString("status");
            if (!status.isEmpty()) {
                TextView s = text(status, 12f, bar.optBoolean("statusErr") ? 0xFFF87171 : descCol, 700);
                s.setPadding(dp(8), 0, dp(8), dp(4));
                barBox.addView(s);
            }
            LinearLayout row = new LinearLayout(getContext());
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.addView(barButton(bar.optString("save"), bar.optBoolean("saveDis"), "save"));
            LinearLayout.LayoutParams dp2 = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(44));
            dp2.leftMargin = dp(8);
            row.addView(barButton(bar.optString("discard"), bar.optBoolean("discardDis"), "discard"), dp2);
            barBox.addView(row);
        }

        private View barButton(String label, boolean disabled, final String key) {
            TextView b = text(label, 14f, disabled ? 0x66FFFFFF : 0xFFF4F4F5, 700);
            b.setGravity(Gravity.CENTER);
            b.setBackground(pill(0xFF1C1E24, 0x26FFFFFF, 22));
            b.setPadding(dp(20), 0, dp(20), 0);
            b.setMinHeight(dp(44));
            if (!disabled) b.setOnClickListener(v -> emit(key));
            return b;
        }
    }
}
