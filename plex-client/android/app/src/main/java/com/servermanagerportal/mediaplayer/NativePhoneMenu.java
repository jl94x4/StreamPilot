package com.servermanagerportal.mediaplayer;

import android.app.Activity;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;


import org.json.JSONArray;
import org.json.JSONObject;

/**
 * The phone's top bar and slide-in navigation menu, drawn natively exactly as the web app drew them (the bar was
 * `.player-phone-topbar`: a 36 dp strip under the status bar with a 29.6 dp menu button; the panel is the page's
 * `.player-phone-nav-panel`). Ported from the old NativePhoneMenuPlugin (git history before 4335dd22). Rows come from
 * [PhoneChrome]; a tap goes back through [Listener] as `bar:menu`, `close` or `item:<key>`.
 */
final class NativePhoneMenu {
    interface Listener { void action(String id); }

    private final Activity activity;
    private final ViewGroup parent;
    private final Listener listener;
    private final NativeHomeImages images;
    private MenuView view;
    private FrameLayout bar;

    NativePhoneMenu(Activity activity, ViewGroup parent, Listener listener) {
        this.activity = activity;
        this.parent = parent;
        this.listener = listener;
        this.images = new NativeHomeImages(activity.getApplicationContext());
    }

    private void emit(String id) { listener.action(id); }

    private int dp(float v) { return Math.round(v * activity.getResources().getDisplayMetrics().density); }

    /** Height of the bar in px: status bar + 0.2rem + the 1.85rem button + 0.2rem. */
    int barHeight() { return statusInset() + dp(36f); }

    int statusInset() {
        int id = activity.getResources().getIdentifier("status_bar_height", "dimen", "android");
        int fixed = id > 0 ? activity.getResources().getDimensionPixelSize(id) : 0;
        // a camera cut-out can make the real bar taller than the fixed height: the button under it could not be pressed
        android.view.WindowInsets live = activity.getWindow().getDecorView().getRootWindowInsets();
        return live == null ? fixed : Math.max(fixed, live.getSystemWindowInsetTop());
    }

    void showBar() {
        if (bar == null) {
            bar = new FrameLayout(activity);
            bar.setBackgroundColor(0xFF0B1018);
            View line = new View(activity);
            line.setBackgroundColor(0x0FFFFFFF);
            bar.addView(line, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(1f)), Gravity.BOTTOM));
            FrameLayout button = new FrameLayout(activity);
            GradientDrawable bb = new GradientDrawable();
            bb.setColor(0x14FFFFFF);
            bb.setCornerRadius(dp(7.2f));
            bb.setStroke(Math.max(1, dp(1f)), 0x1AFFFFFF);
            button.setBackground(bb);
            button.setContentDescription("Expand sidebar");
            button.setOnClickListener(v -> emit("bar:menu"));
            NativePathIcon icon = new NativePathIcon(activity, 24, 24);
            icon.path("M4 5h16", 0, 0xFFFFFFFF, 2f).path("M4 12h16", 0, 0xFFFFFFFF, 2f).path("M4 19h16", 0, 0xFFFFFFFF, 2f);
            button.addView(icon, new FrameLayout.LayoutParams(dp(16f), dp(16f), Gravity.CENTER));
            FrameLayout.LayoutParams bl = new FrameLayout.LayoutParams(dp(29.6f), dp(29.6f), Gravity.TOP | Gravity.START);
            bl.leftMargin = dp(10.4f);
            bl.topMargin = statusInset() + dp(3.2f);
            bar.addView(button, bl);
            parent.addView(bar, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, barHeight(), Gravity.TOP));
        }
        bar.setVisibility(View.VISIBLE);
        bar.bringToFront();
        if (view != null && view.getVisibility() == View.VISIBLE) view.bringToFront();
    }

    void bringBarToFront() {
        if (bar != null) bar.bringToFront();
        if (view != null && view.getVisibility() == View.VISIBLE) view.bringToFront();
    }

    void hideBar() { if (bar != null) bar.setVisibility(View.GONE); }

    boolean isOpen() { return view != null && view.getVisibility() == View.VISIBLE; }

    void show(JSONObject spec) throws Exception {
        if (view == null) {
            view = new MenuView(activity);
            parent.addView(view, new ViewGroup.MarginLayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }
        boolean wasHidden = view.getVisibility() != View.VISIBLE;
        view.bind(spec);
        view.setVisibility(View.VISIBLE);
        view.bringToFront();
        if (wasHidden) view.open();
    }

    void hide() { if (view != null) view.setVisibility(View.GONE); }

    private final class MenuView extends FrameLayout {
        private final float d;
        private final LinearLayout column;
        private final FrameLayout panel;
        private int accent = NativeTheme.accent;

        MenuView(Context context) {
            super(context);
            d = context.getResources().getDisplayMetrics().density;
            setVisibility(GONE);
            setBackgroundColor(0x99000000);
            setClickable(true);
            setFocusableInTouchMode(true);
            setOnClickListener(v -> emit("close"));
            setOnKeyListener((v, keyCode, event) -> {
                if (keyCode == KeyEvent.KEYCODE_BACK && event.getAction() == KeyEvent.ACTION_UP) {
                    emit("close");
                    return true;
                }
                return keyCode == KeyEvent.KEYCODE_BACK;
            });
            panel = new FrameLayout(context);
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(0xF20B1018);
            bg.setCornerRadius(dp(28));
            bg.setStroke(Math.max(1, dp(0.5f)), 0x1AFFFFFF);
            panel.setBackground(bg);
            panel.setClipToOutline(true);
            panel.setClickable(true);
            ScrollView scroll = new ScrollView(context);
            scroll.setVerticalScrollBarEnabled(false);
            scroll.setOverScrollMode(OVER_SCROLL_NEVER);
            column = new LinearLayout(context);
            column.setOrientation(LinearLayout.VERTICAL);
            column.setPadding(dp(10), dp(12), dp(10), dp(12));
            scroll.addView(column, new ScrollView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            panel.addView(scroll, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            TextView x = new TextView(context);
            x.setText("✕");
            x.setTextColor(0x99FFFFFF);
            x.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
            x.setGravity(Gravity.CENTER);
            x.setOnClickListener(v -> emit("close"));
            FrameLayout.LayoutParams xl = new FrameLayout.LayoutParams(dp(40), dp(40), Gravity.TOP | Gravity.END);
            xl.topMargin = dp(8);
            xl.rightMargin = dp(8);
            panel.addView(x, xl);
            FrameLayout.LayoutParams pl = new FrameLayout.LayoutParams(Math.min(dp(320), Math.round(context.getResources().getDisplayMetrics().widthPixels * 0.86f)),
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.START);
            pl.leftMargin = dp(12);
            pl.topMargin = dp(12);
            pl.bottomMargin = dp(12);
            addView(panel, pl);
        }

        private int dp(float v) {
            return Math.round(v * d);
        }

        void open() {
            requestFocus();
            panel.setAlpha(0f);
            panel.setTranslationX(-dp(24));
            panel.animate().alpha(1f).translationX(0f).setDuration(160).start();
        }

        @Override
        protected void onMeasure(int w, int h) {
            // The panel never grows past the screen: the list inside scrolls.
            ViewGroup.MarginLayoutParams pl = (ViewGroup.MarginLayoutParams) panel.getLayoutParams();
            int top = 0;
            android.view.WindowInsets ins = getRootWindowInsets();
            if (ins != null) top = ins.getSystemWindowInsetTop();
            pl.topMargin = dp(12) + top;
            super.onMeasure(w, h);
        }

        void bind(JSONObject spec) throws Exception {
            String rgb = spec.optString("accent", NativeTheme.spaced(NativeTheme.accent)).trim();
            String[] p = rgb.split("[ ,]+");
            if (p.length >= 3) accent = Color.rgb(Integer.parseInt(p[0]), Integer.parseInt(p[1]), Integer.parseInt(p[2]));
            column.removeAllViews();
            JSONArray rows = spec.optJSONArray("rows");
            if (rows == null) return;
            for (int i = 0; i < rows.length(); i++) {
                JSONObject r = rows.getJSONObject(i);
                String t = r.optString("t");
                if ("item".equals(t)) column.addView(item(r));
                else if ("label".equals(t)) {
                    TextView l = text(r.optString("l").toUpperCase(), 10, 700, 0x66FFFFFF);
                    l.setLetterSpacing(0.18f);
                    l.setPadding(dp(12), dp(10), dp(12), dp(4));
                    column.addView(l);
                } else if ("rule".equals(t)) {
                    View v = new View(getContext());
                    v.setBackgroundColor(0x1AFFFFFF);
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(0.5f)));
                    lp.topMargin = dp(6);
                    lp.bottomMargin = dp(6);
                    column.addView(v, lp);
                } else if ("note".equals(t)) {
                    TextView l = text(r.optString("l").toUpperCase(), 10, 700, 0xE6FDE68A);
                    l.setGravity(Gravity.CENTER);
                    l.setLetterSpacing(0.14f);
                    GradientDrawable nb = new GradientDrawable();
                    nb.setColor(0x1AF59E0B);
                    nb.setCornerRadius(dp(10));
                    nb.setStroke(Math.max(1, dp(0.5f)), 0x40FBBF24);
                    l.setBackground(nb);
                    l.setPadding(dp(8), dp(6), dp(8), dp(6));
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    lp.leftMargin = dp(4);
                    lp.rightMargin = dp(44);
                    lp.bottomMargin = dp(6);
                    column.addView(l, lp);
                }
            }
        }

        private TextView text(String s, float sp, int weight, int color) {
            TextView v = new TextView(getContext());
            v.setText(s);
            v.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
            v.setTextColor(color);
            v.setTypeface(NativePhoneTheme.face(getContext(), weight));
            return v;
        }

        private View icon(JSONObject shape, int size) throws Exception {
            float vb = (float) shape.optDouble("vb", 24);
            NativePathIcon icon = new NativePathIcon(getContext(), vb, vb);
            JSONArray ds = shape.optJSONArray("d");
            int color = shape.optInt("c", 0xFFFFFFFF);
            float sw = (float) shape.optDouble("sw", 2);
            for (int i = 0; ds != null && i < ds.length(); i++) icon.path(ds.getString(i), 0, color, sw);
            icon.setLayoutParams(new LinearLayout.LayoutParams(size, size));
            return icon;
        }

        private View item(final JSONObject r) throws Exception {
            boolean active = r.optBoolean("a");
            LinearLayout row = new LinearLayout(getContext());
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setMinimumHeight(dp(40));
            row.setPadding(dp(12), dp(4), dp(12), dp(4));
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(dp(22));
            bg.setColor(active ? 0xFFFFFFFF : 0);
            row.setBackground(bg);
            row.setOnClickListener(v -> emit("item:" + r.optString("k")));
            JSONArray shapes = r.optJSONArray("sh");
            String av = r.optString("av");
            String initial = r.optString("in");
            View lead = null;
            boolean avatarLead = !av.isEmpty() || !initial.isEmpty();
            if (!av.isEmpty()) {
                ImageView iv = new ImageView(getContext());
                iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
                iv.setClipToOutline(true);
                iv.setOutlineProvider(new android.view.ViewOutlineProvider() {
                    @Override
                    public void getOutline(View v, android.graphics.Outline o) {
                        o.setOval(0, 0, v.getWidth(), v.getHeight());
                    }
                });
                iv.setLayoutParams(new LinearLayout.LayoutParams(dp(24), dp(24)));
                images.load(av, iv, dp(24), dp(24), () -> iv.setTag(null));
                lead = iv;
            } else if (!initial.isEmpty()) {
                TextView tv = text(initial.substring(0, 1).toUpperCase(), 12, 700, accent);
                tv.setGravity(Gravity.CENTER);
                GradientDrawable ob = new GradientDrawable();
                ob.setShape(GradientDrawable.OVAL);
                ob.setColor((accent & 0x00FFFFFF) | 0x33000000);
                tv.setBackground(ob);
                tv.setLayoutParams(new LinearLayout.LayoutParams(dp(24), dp(24)));
                lead = tv;
            } else if (shapes != null && shapes.length() > 0) {
                lead = icon(shapes.getJSONObject(0), dp(20));
            }
            if (lead != null) {
                FrameLayout slot = new FrameLayout(getContext());
                slot.setLayoutParams(new LinearLayout.LayoutParams(dp(28), dp(28)));
                FrameLayout.LayoutParams ll = new FrameLayout.LayoutParams(lead.getLayoutParams().width, lead.getLayoutParams().height, Gravity.CENTER);
                slot.addView(lead, ll);
                row.addView(slot);
            }
            TextView label = text(r.optString("l"), 14, 600, active ? 0xFF18181B : 0xCCFFFFFF);
            label.setSingleLine(true);
            label.setEllipsize(android.text.TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            lp.leftMargin = dp(10);
            row.addView(label, lp);
            String badge = r.optString("badge");
            if (!badge.isEmpty()) {
                TextView b = text(badge, 11, 800, 0xFF18181B);
                b.setGravity(Gravity.CENTER);
                GradientDrawable bb = new GradientDrawable();
                bb.setCornerRadius(dp(10));
                bb.setColor(accent);
                b.setBackground(bb);
                b.setMinWidth(dp(20));
                b.setPadding(dp(6), dp(1), dp(6), dp(1));
                row.addView(b);
            } else if (shapes != null && shapes.length() > (avatarLead ? 0 : 1)) {
                row.addView(icon(shapes.getJSONObject(shapes.length() - 1), dp(16)));
            }
            LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rl.bottomMargin = dp(4);
            row.setLayoutParams(rl);
            return row;
        }
    }
}
