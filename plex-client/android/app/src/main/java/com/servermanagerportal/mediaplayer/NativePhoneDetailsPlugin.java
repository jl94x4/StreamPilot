package com.servermanagerportal.mediaplayer;

import android.app.Activity;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.util.Base64;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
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
 * Native phone title page (beta). The page keeps all the data and logic: it scrapes what it shows (text, colours,
 * icons as PNGs) and sends it here; taps go back as `action` events that the page turns into clicks on its own buttons.
 */
@CapacitorPlugin(name = "NativePhoneDetails")
public class NativePhoneDetailsPlugin extends Plugin {

    private DetailsView view;
    private NativeHomeImages images;

    @PluginMethod
    public void show(PluginCall call) {
        final String json = call.getString("page", "");
        final Activity activity = getActivity();
        if (activity == null) {
            call.reject("no activity");
            return;
        }
        activity.runOnUiThread(() -> {
            try {
                ensureView(activity);
                view.bind(new JSONObject(json));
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
        if (images == null) images = new NativeHomeImages(activity.getApplicationContext());
        view = new DetailsView(activity);
        view.setVisibility(View.GONE);
        android.webkit.WebView web = getBridge() == null ? null : getBridge().getWebView();
        ViewGroup parent = web != null && web.getParent() instanceof ViewGroup
            ? (ViewGroup) web.getParent()
            : activity.findViewById(android.R.id.content);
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

    private static Bitmap png(String b64) {
        if (b64 == null || b64.isEmpty()) return null;
        try {
            byte[] raw = Base64.decode(b64, Base64.DEFAULT);
            return BitmapFactory.decodeByteArray(raw, 0, raw.length);
        } catch (Throwable t) {
            return null;
        }
    }

    /** Backdrop drawn like object-fit: cover with object-position 50% 18%. */
    private static final class Backdrop extends ImageView {
        Backdrop(Context c) {
            super(c);
            setScaleType(ScaleType.MATRIX);
        }

        @Override
        protected void onSizeChanged(int w, int h, int ow, int oh) {
            super.onSizeChanged(w, h, ow, oh);
            fit();
        }

        @Override
        public void setImageBitmap(Bitmap bm) {
            super.setImageBitmap(bm);
            fit();
        }

        void fit() {
            if (getDrawable() == null || getWidth() == 0) return;
            float dw = getDrawable().getIntrinsicWidth();
            float dh = getDrawable().getIntrinsicHeight();
            if (dw <= 0 || dh <= 0) return;
            float s = Math.max(getWidth() / dw, getHeight() / dh);
            float dx = (getWidth() - dw * s) * 0.5f;
            float dy = (getHeight() - dh * s) * 0.18f;
            Matrix m = new Matrix();
            m.setScale(s, s);
            m.postTranslate(dx, dy);
            setImageMatrix(m);
        }
    }

    /** The hero's scrim: the page's own gradient from dark at the top to the page colour at the bottom. */
    private static final class Scrim extends View {
        private final Paint paint = new Paint();
        private int surface = 0xFF07080C;

        Scrim(Context c) {
            super(c);
        }

        void setSurface(int color) {
            surface = color;
            paint.setShader(null);
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            if (paint.getShader() == null) {
                int rgb = surface & 0x00FFFFFF;
                int[] colors = {
                    0x38000000, 0x00000000, (0x0F << 24) | rgb, (0x61 << 24) | rgb, (0xD1 << 24) | rgb, 0xFF000000 | rgb,
                };
                float[] pos = {0f, 0.32f, 0.62f, 0.80f, 0.93f, 1f};
                paint.setShader(new LinearGradient(0, 0, 0, getHeight(), colors, pos, Shader.TileMode.CLAMP));
            }
            canvas.drawRect(0, 0, getWidth(), getHeight(), paint);
        }
    }

    private final class DetailsView extends FrameLayout {
        private final float d;
        private final ScrollView scroll;
        private final LinearLayout column;
        private final FrameLayout bar;
        private final TextView barTitle;
        private final ImageView backIcon;
        private int surface = 0xFF07080C;

        DetailsView(Context context) {
            super(context);
            d = context.getResources().getDisplayMetrics().density;
            scroll = new ScrollView(context);
            scroll.setVerticalScrollBarEnabled(false);
            scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
            column = new LinearLayout(context);
            column.setOrientation(LinearLayout.VERTICAL);
            scroll.addView(column, new ScrollView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            addView(scroll, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
            // Top bar: a round back button; once the page scrolls it turns solid and shows the title.
            bar = new FrameLayout(context);
            bar.setClickable(false);
            barTitle = new TextView(context);
            barTitle.setTextColor(Color.WHITE);
            barTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
            barTitle.setTypeface(Typeface.DEFAULT_BOLD);
            barTitle.setSingleLine(true);
            barTitle.setEllipsize(TextUtils.TruncateAt.END);
            barTitle.setGravity(Gravity.CENTER);
            barTitle.setAlpha(0f);
            FrameLayout.LayoutParams tl = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(40), Gravity.BOTTOM);
            tl.setMargins(dp(64), 0, dp(64), dp(8));
            bar.addView(barTitle, tl);
            backIcon = new ImageView(context);
            backIcon.setScaleType(ImageView.ScaleType.CENTER);
            GradientDrawable circle = new GradientDrawable();
            circle.setShape(GradientDrawable.OVAL);
            circle.setColor(0x66000000);
            backIcon.setBackground(circle);
            backIcon.setOnClickListener(v -> emit("back"));
            FrameLayout.LayoutParams bl = new FrameLayout.LayoutParams(dp(40), dp(40), Gravity.BOTTOM | Gravity.START);
            bl.setMargins(dp(10), 0, 0, dp(8));
            bar.addView(backIcon, bl);
            addView(bar, new LayoutParams(LayoutParams.MATCH_PARENT, dp(107), Gravity.TOP));
            scroll.setOnScrollChangeListener((v, x, y, ox, oy) -> applyBar(y));
        }

        int dp(float v) {
            return Math.round(v * d);
        }

        private void applyBar(int y) {
            float t = Math.max(0f, Math.min(1f, (y - dp(150)) / (float) dp(60)));
            bar.setBackgroundColor(Color.argb(Math.round(t * 255), Color.red(surface), Color.green(surface), Color.blue(surface)));
            barTitle.setAlpha(t);
        }

        /** Line height in dp, as the page's CSS gives it (not a multiple of the font's own height). */
        private void lineHeight(TextView tv, float lhDp) {
            if (android.os.Build.VERSION.SDK_INT >= 28) tv.setLineHeight(dp(lhDp));
        }

        private TextView text(String s, float sp, int color, int style, int gravity) {
            TextView tv = new TextView(getContext());
            tv.setText(s);
            tv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, sp);
            tv.setTextColor(color);
            tv.setTypeface(Typeface.DEFAULT, style);
            tv.setGravity(gravity);
            tv.setIncludeFontPadding(false);
            return tv;
        }

        private LinearLayout.LayoutParams lp(int w, int h, int top) {
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w, h);
            p.topMargin = dp(top);
            return p;
        }

        private LinearLayout.LayoutParams centered(int w, int h, int top) {
            LinearLayout.LayoutParams p = lp(w, h, top);
            p.gravity = Gravity.CENTER_HORIZONTAL;
            return p;
        }

        void bind(JSONObject o) throws Exception {
            surface = css(o.optString("surface"), 0xFF07080C) | 0xFF000000;
            setBackgroundColor(surface);
            int keepScroll = scroll.getScrollY();
            column.removeAllViews();
            Bitmap back = png(o.optString("backIcon"));
            backIcon.setImageBitmap(back);
            barTitle.setText(o.optString("title"));
            applyBar(keepScroll);

            // Hero: backdrop + scrim.
            FrameLayout hero = new FrameLayout(getContext());
            Backdrop art = new Backdrop(getContext());
            hero.addView(art, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
            Scrim scrim = new Scrim(getContext());
            scrim.setSurface(surface);
            hero.addView(scrim, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
            column.addView(hero, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(o.optInt("heroH", 323))));
            String backdrop = o.optString("backdrop");
            if (!backdrop.isEmpty()) images.load(backdrop, art, dp(448) * 2, dp(323) * 2);

            // Everything under the hero starts over its lower edge.
            LinearLayout body = new LinearLayout(getContext());
            body.setOrientation(LinearLayout.VERTICAL);
            body.setPadding(dp(16), 0, dp(16), dp(110));
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            bp.topMargin = -dp(o.optInt("overlap", 90));
            column.addView(body, bp);

            // Logo (or the title as text).
            JSONObject logo = o.optJSONObject("logo");
            if (logo != null && !logo.optString("url").isEmpty()) {
                ImageView li = new ImageView(getContext());
                li.setScaleType(ImageView.ScaleType.FIT_CENTER);
                body.addView(li, centered(dp((float) logo.optDouble("w", 171)), dp((float) logo.optDouble("h", 76)), 0));
                images.load(logo.optString("url"), li, dp(320), dp(160));
            } else {
                TextView title = text(o.optString("title"), 29.6f, Color.WHITE, Typeface.BOLD, Gravity.CENTER);
                lineHeight(title, 31.1f);
                body.addView(title, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 28));
            }
            if (!o.optString("tagline").isEmpty()) {
                TextView tg = text(o.optString("tagline"), 15.2f, css(o.optString("taglineColor"), 0xD9FFFFFF), Typeface.ITALIC, Gravity.CENTER);
                lineHeight(tg, 20.9f);
                body.addView(tg, centered(dp(317), ViewGroup.LayoutParams.WRAP_CONTENT, 8));
            }
            if (!o.optString("date").isEmpty()) {
                TextView dt = text(o.optString("date"), 15.2f, css(o.optString("dateColor"), 0xD9FFFFFF), Typeface.BOLD, Gravity.CENTER);
                body.addView(dt, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 7));
            }
            JSONArray meta = o.optJSONArray("meta");
            if (meta != null && meta.length() > 0) {
                LinearLayout row = new LinearLayout(getContext());
                row.setGravity(Gravity.CENTER);
                row.setOrientation(LinearLayout.HORIZONTAL);
                for (int i = 0; i < meta.length(); i++) {
                    JSONObject m = meta.getJSONObject(i);
                    TextView tv = text(m.optString("t"), (float) m.optDouble("fs", 14),  css(m.optString("col"), 0xEBFFFFFF), Typeface.NORMAL, Gravity.CENTER);
                    LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    if (i > 0) p.leftMargin = dp(10);
                    if (m.optBoolean("box")) {
                        GradientDrawable box = new GradientDrawable();
                        box.setCornerRadius(dp((float) m.optDouble("br", 4)));
                        box.setColor(css(m.optString("bg"), 0x00000000));
                        if (m.optDouble("bw", 0) > 0) box.setStroke(dp(1), css(m.optString("bc"), 0x00000000));
                        tv.setBackground(box);
                        int ph = dp((float) m.optDouble("ph", 6));
                        int pv = dp((float) m.optDouble("pv", 2));
                        tv.setPadding(ph, pv, ph, pv);
                    }
                    row.addView(tv, p);
                }
                body.addView(row, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 7));
            }
            JSONArray pills = o.optJSONArray("pills");
            if (pills != null && pills.length() > 0) {
                LinearLayout row = new LinearLayout(getContext());
                row.setGravity(Gravity.CENTER);
                for (int i = 0; i < pills.length(); i++) {
                    JSONObject p = pills.getJSONObject(i);
                    LinearLayout pill = new LinearLayout(getContext());
                    pill.setGravity(Gravity.CENTER_VERTICAL);
                    pill.setOrientation(LinearLayout.HORIZONTAL);
                    Bitmap ic = png(p.optString("icon"));
                    if (ic != null) {
                        ImageView iv = new ImageView(getContext());
                        iv.setImageBitmap(ic);
                        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
                        pill.addView(iv, new LinearLayout.LayoutParams(dp((float) p.optDouble("is", 15.2)), dp((float) p.optDouble("is", 15.2))));
                    } else if (!p.optString("mark").isEmpty()) {
                        TextView mk = text(p.optString("mark"), (float) p.optDouble("mfs", 8.5), css(p.optString("mfg"), Color.WHITE), Typeface.BOLD, Gravity.CENTER);
                        GradientDrawable box = new GradientDrawable();
                        box.setCornerRadius(dp((float) p.optDouble("mbr", 4)));
                        box.setColor(css(p.optString("mbg"), 0xFFF5C518));
                        mk.setBackground(box);
                        mk.setPadding(dp(4.8f), 0, dp(4.8f), 0);
                        pill.addView(mk, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(16)));
                    }
                    TextView tv = text(p.optString("text"), (float) p.optDouble("fs", 14), css(p.optString("col"), Color.WHITE), Typeface.NORMAL, Gravity.CENTER);
                    LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    tp.leftMargin = dp(4.8f);
                    pill.addView(tv, tp);
                    pill.setPadding(dp(7.2f), 0, dp(7.2f), 0);
                    LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(25.6f));
                    if (i > 0) pp.leftMargin = dp(5.6f);
                    row.addView(pill, pp);
                }
                body.addView(row, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 8));
            }
            // Watch.
            JSONObject play = o.optJSONObject("play");
            if (play != null) {
                LinearLayout btn = new LinearLayout(getContext());
                btn.setGravity(Gravity.CENTER);
                GradientDrawable bg = new GradientDrawable();
                bg.setCornerRadius(dp(22));
                bg.setColor(0xFFFFFFFF);
                btn.setBackground(bg);
                Bitmap ic = png(play.optString("icon"));
                if (ic != null) {
                    ImageView iv = new ImageView(getContext());
                    iv.setImageBitmap(ic);
                    btn.addView(iv, new LinearLayout.LayoutParams(dp(16), dp(16)));
                }
                TextView label = text(play.optString("label"), 16f, 0xFF111111, Typeface.BOLD, Gravity.CENTER);
                label.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
                LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                tp.leftMargin = dp(8);
                btn.addView(label, tp);
                btn.setAlpha(play.optBoolean("disabled") ? 0.6f : 1f);
                btn.setOnClickListener(v -> emit("play"));
                body.addView(btn, lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(44), 14));
            }
            // Round action buttons with their labels.
            JSONArray chips = o.optJSONArray("chips");
            if (chips != null && chips.length() > 0) {
                LinearLayout row = new LinearLayout(getContext());
                row.setGravity(Gravity.CENTER_HORIZONTAL);
                for (int i = 0; i < chips.length(); i++) {
                    final JSONObject c = chips.getJSONObject(i);
                    LinearLayout cell = new LinearLayout(getContext());
                    cell.setOrientation(LinearLayout.VERTICAL);
                    cell.setGravity(Gravity.CENTER_HORIZONTAL);
                    FrameLayout circle = new FrameLayout(getContext());
                    GradientDrawable cb = new GradientDrawable();
                    cb.setShape(GradientDrawable.OVAL);
                    cb.setColor(0x14FFFFFF);
                    cb.setStroke(dp(1), 0x24FFFFFF);
                    circle.setBackground(cb);
                    Bitmap ic = png(c.optString("icon"));
                    if (ic != null) {
                        ImageView iv = new ImageView(getContext());
                        iv.setImageBitmap(ic);
                        FrameLayout.LayoutParams ip = new FrameLayout.LayoutParams(dp(19.2f), dp(19.2f), Gravity.CENTER);
                        circle.addView(iv, ip);
                    }
                    cell.addView(circle, new LinearLayout.LayoutParams(dp(50.4f), dp(50.4f)));
                    TextView lb = text(c.optString("label"), 12f, 0xB8FFFFFF, Typeface.NORMAL, Gravity.CENTER_HORIZONTAL);
                    lineHeight(lb, 15f);
                    cell.addView(lb, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 4));
                    cell.setOnClickListener(v -> emit("chip:" + c.optString("key")));
                    LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(dp(83), ViewGroup.LayoutParams.WRAP_CONTENT);
                    row.addView(cell, cp);
                }
                body.addView(row, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 14));
            }
            if (!o.optString("summary").isEmpty()) {
                TextView sm = text(o.optString("summary"), 15f, css(o.optString("summaryColor"), 0xFFF4F4F5), Typeface.NORMAL, Gravity.START);
                lineHeight(sm, 21.75f);
                sm.setMaxLines(3);
                sm.setEllipsize(TextUtils.TruncateAt.END);
                body.addView(sm, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 28));
            }
            if (!o.optString("directed").isEmpty()) {
                TextView dr = text(o.optString("directed"), 13f, 0x99FFFFFF, Typeface.NORMAL, Gravity.START);
                body.addView(dr, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 5));
            }
            if (keepScroll > 0) scroll.post(() -> scroll.scrollTo(0, keepScroll));
        }
    }
}
