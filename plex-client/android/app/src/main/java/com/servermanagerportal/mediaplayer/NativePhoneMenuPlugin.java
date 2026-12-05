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

import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Native phone navigation menu (beta): the slide-in panel behind the top bar's menu button. The page scans its own (hidden) menu into rows
 * and sends them here; a tap comes back as an `action` event (`item:<key>` or `close`) that the page turns into a click on the web item,
 * so every destination keeps working.
 */
@CapacitorPlugin(name = "NativePhoneMenu")
public class NativePhoneMenuPlugin extends Plugin {

    private MenuView view;
    private NativeHomeImages images;

    @PluginMethod
    public void show(PluginCall call) {
        final String json = call.getString("spec", "");
        final Activity activity = getActivity();
        if (activity == null) {
            call.reject("no activity");
            return;
        }
        activity.runOnUiThread(() -> {
            try {
                if (images == null) images = new NativeHomeImages(activity.getApplicationContext());
                if (view == null) {
                    view = new MenuView(activity);
                    android.webkit.WebView web = getBridge() == null ? null : getBridge().getWebView();
                    ViewGroup parent = web != null && web.getParent() instanceof ViewGroup ? (ViewGroup) web.getParent() : activity.findViewById(android.R.id.content);
                    parent.addView(view, new ViewGroup.MarginLayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                }
                boolean wasHidden = view.getVisibility() != View.VISIBLE;
                view.bind(new JSONObject(json));
                view.setVisibility(View.VISIBLE);
                view.bringToFront();
                if (wasHidden) view.open();
                call.resolve();
            } catch (Throwable t) {
                call.reject(String.valueOf(t));
            }
        });
    }

    private FrameLayout bar;

    /**
     * The phone top bar (a fixed strip with the menu button): the page sends the strip, the button and the icon as measured from its own
     * copy (px), and a tap on the button comes back as `action` `bar:menu`.
     */
    @PluginMethod
    public void showBar(PluginCall call) {
        final String json = call.getString("spec", "");
        final Activity activity = getActivity();
        if (activity == null) {
            call.reject("no activity");
            return;
        }
        activity.runOnUiThread(() -> {
            try {
                JSONObject spec = new JSONObject(json);
                android.webkit.WebView web = getBridge() == null ? null : getBridge().getWebView();
                ViewGroup parent = web != null && web.getParent() instanceof ViewGroup ? (ViewGroup) web.getParent() : activity.findViewById(android.R.id.content);
                if (bar != null && bar.getParent() != parent) {
                    if (bar.getParent() instanceof ViewGroup) ((ViewGroup) bar.getParent()).removeView(bar);
                    bar = null;
                }
                if (bar == null) {
                    bar = new FrameLayout(activity);
                    parent.addView(bar, new ViewGroup.MarginLayoutParams(1, 1));
                }
                bar.removeAllViews();
                ViewGroup.MarginLayoutParams lp = (ViewGroup.MarginLayoutParams) bar.getLayoutParams();
                lp.width = Math.round((float) spec.optDouble("w"));
                lp.height = Math.round((float) spec.optDouble("h"));
                lp.leftMargin = Math.round((float) spec.optDouble("x"));
                lp.topMargin = Math.round((float) spec.optDouble("y"));
                bar.setLayoutParams(lp);
                GradientDrawable bg = new GradientDrawable();
                bg.setColor(spec.optInt("bg", 0xFF0B1018));
                bar.setBackground(new android.graphics.drawable.LayerDrawable(new android.graphics.drawable.Drawable[] {bg}));
                int bd = spec.optInt("bd", 0);
                if (bd != 0) {
                    View line = new View(activity);
                    line.setBackgroundColor(bd);
                    bar.addView(line, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, Math.round((float) spec.optDouble("bw", 1))), Gravity.BOTTOM));
                }
                JSONObject b = spec.optJSONObject("btn");
                if (b != null) {
                    FrameLayout button = new FrameLayout(activity);
                    GradientDrawable bb = new GradientDrawable();
                    bb.setColor(b.optInt("bg", 0x14FFFFFF));
                    bb.setCornerRadius((float) b.optDouble("r", 0));
                    if (b.optInt("bd", 0) != 0) bb.setStroke(Math.max(1, Math.round((float) b.optDouble("bw", 1))), b.optInt("bd"));
                    button.setBackground(bb);
                    button.setOnClickListener(v -> emit("bar:menu"));
                    JSONObject ic = b.optJSONObject("icon");
                    if (ic != null) {
                        float vb = (float) ic.optDouble("vb", 24);
                        NativePathIcon icon = new NativePathIcon(activity, vb, vb);
                        JSONArray ds = ic.optJSONArray("d");
                        for (int i = 0; ds != null && i < ds.length(); i++) icon.path(ds.getString(i), 0, ic.optInt("c", 0xFFFFFFFF), (float) ic.optDouble("sw", 2));
                        int is = Math.round((float) ic.optDouble("s", 0));
                        button.addView(icon, new FrameLayout.LayoutParams(is, is, Gravity.CENTER));
                    }
                    FrameLayout.LayoutParams bl = new FrameLayout.LayoutParams(Math.round((float) b.optDouble("w")), Math.round((float) b.optDouble("h")), Gravity.TOP | Gravity.START);
                    bl.leftMargin = Math.round((float) b.optDouble("x"));
                    bl.topMargin = Math.round((float) b.optDouble("y"));
                    bar.addView(button, bl);
                }
                bar.setVisibility(View.VISIBLE);
                if (view != null && view.getVisibility() == View.VISIBLE) view.bringToFront();
                call.resolve();
            } catch (Throwable t) {
                call.reject(String.valueOf(t));
            }
        });
    }

    @PluginMethod
    public void hideBar(PluginCall call) {
        final Activity activity = getActivity();
        if (activity != null) activity.runOnUiThread(() -> {
            if (bar != null) bar.setVisibility(View.GONE);
        });
        call.resolve();
    }

    @PluginMethod
    public void hide(PluginCall call) {
        final Activity activity = getActivity();
        if (activity != null) activity.runOnUiThread(() -> {
            if (view != null) view.setVisibility(View.GONE);
        });
        call.resolve();
    }

    private void emit(String id) {
        JSObject data = new JSObject();
        data.put("id", id);
        notifyListeners("action", data);
    }

    private final class MenuView extends FrameLayout {
        private final float d;
        private final LinearLayout column;
        private final FrameLayout panel;
        private int accent = 0xFFF7C600;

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
            String rgb = spec.optString("accent", "247 198 0").trim();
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
