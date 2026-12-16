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
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.servermanagerportal.mediaplayer.compat.JSObject;
import com.servermanagerportal.mediaplayer.compat.Plugin;
import com.servermanagerportal.mediaplayer.compat.PluginCall;
import com.servermanagerportal.mediaplayer.compat.PluginMethod;
import com.servermanagerportal.mediaplayer.compat.CapacitorPlugin;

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

    /** The live plugin, so Kotlin (PhoneNavigator) can draw a page and sees taps without the web page. */
    static volatile NativePhoneDetailsPlugin instance;

    /** Native navigation: sees every tap (`back`, `play`, `item:r:i`, ...) before it goes to JS; true = handled, nothing is emitted. */
    interface Interceptor {
        boolean handle(String id);
    }

    static volatile Interceptor interceptor;

    @Override
    public void load() {
        instance = this;
    }

    /** Shows a page built by Kotlin (no PluginCall); `done` runs on the UI thread with whether it was drawn. */
    void showNative(String json, int scrollTo, java.util.function.Consumer<Boolean> done) {
        final Activity activity = getActivity();
        if (activity == null) { done.accept(false); return; }
        activity.runOnUiThread(() -> {
            try {
                ensureView(activity);
                if (scrollTo >= 0) view.setScroll(0);
                final boolean wasUp = view.getVisibility() == View.VISIBLE;
                view.bind(new JSONObject(json));
                view.setVisibility(View.VISIBLE);
                view.bringToFront();
                // a page coming up over another screen eases in (fade and a short rise); a rebuild of the page already up does not replay it
                view.animate().cancel();
                if (!wasUp && !NativeMotion.reduce) {
                    view.setAlpha(0.55f);
                    view.setTranslationY(view.getResources().getDisplayMetrics().density * 8f);
                    view.animate().alpha(1f).translationY(0f).setDuration(110).setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
                } else {
                    view.setAlpha(1f);
                    view.setTranslationY(0f);
                }
                if (scrollTo > 0) view.post(() -> view.setScroll(scrollTo));
                done.accept(true);
            } catch (Throwable t) {
                done.accept(false);
            }
        });
    }

    /** Runs a script in the page (the hand-over to a web screen). */
    void evalJs(String js) {
        final Activity activity = getActivity();
        if (activity == null) return;
        activity.runOnUiThread(() -> getBridge().eval(js, null));
    }

    /** Opens a bottom sheet from Kotlin (its result comes to the interceptor as "sheet:..."). */
    void sheetNative(String spec) {
        final Activity activity = getActivity();
        if (activity == null || view == null || view.getVisibility() != View.VISIBLE) return;
        activity.runOnUiThread(() -> {
            try {
                closeSheet();
                final NativePhoneSheet s = new NativePhoneSheet(activity, new JSONObject(spec), images, id -> {
                    if (sheet != null) sheet = null;
                    emit(id);
                });
                sheet = s;
                ViewGroup parent = (ViewGroup) view.getParent();
                parent.addView(s, new ViewGroup.MarginLayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                s.open();
            } catch (Throwable ignored) { SpLog.swallowed(ignored); }
        });
    }

    /** [sheetNative] that says whether the native page was up to hold it (false: nothing was shown). */
    boolean sheetShown(String spec) {
        if (getActivity() == null || view == null || view.getVisibility() != View.VISIBLE) return false;
        sheetNative(spec);
        return true;
    }

    /** The page's scroll position now (blocks the caller until the UI thread answers). */
    int scrollNow() {
        final Activity activity = getActivity();
        if (activity == null) return 0;
        final int[] out = {0};
        final java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);
        activity.runOnUiThread(() -> { if (view != null) out[0] = view.scrollNow(); latch.countDown(); });
        try { latch.await(1, java.util.concurrent.TimeUnit.SECONDS); } catch (InterruptedException ignored) { }
        return out[0];
    }

    void hideNative() {
        final Activity activity = getActivity();
        if (activity == null) return;
        activity.runOnUiThread(() -> {
            if (view != null) view.setVisibility(View.GONE);
            closeSheet();
        });
    }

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
                closeSheet();
            });
        }
        call.resolve();
    }

    private NativePhoneSheet sheet;

    private void closeSheet() {
        if (sheet != null && sheet.getParent() instanceof ViewGroup) ((ViewGroup) sheet.getParent()).removeView(sheet);
        sheet = null;
    }

    /** Opens a native bottom sheet over the title page. Its result comes back as an `action` event ("sheet:..."). */
    @PluginMethod
    public void sheet(PluginCall call) {
        final String json = call.getString("spec", "");
        final Activity activity = getActivity();
        if (activity == null || view == null || view.getVisibility() != View.VISIBLE) {
            call.reject("not showing");
            return;
        }
        activity.runOnUiThread(() -> {
            try {
                closeSheet();
                final NativePhoneSheet s = new NativePhoneSheet(activity, new JSONObject(json), images, id -> {
                    if (sheet != null) sheet = null;
                    emit(id);
                });
                sheet = s;
                ViewGroup parent = (ViewGroup) view.getParent();
                parent.addView(s, new ViewGroup.MarginLayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                s.open();
                call.resolve();
            } catch (Throwable t) {
                call.reject(String.valueOf(t));
            }
        });
    }

    /** Decode a title page's backdrop and logo ahead of its tap, so the page paints with its pictures at once. */
    static void warmImages(String json) {
        try {
            NativePhoneDetailsPlugin p = instance;
            if (p == null || p.getActivity() == null) return;
            if (p.images == null) p.images = new NativeHomeImages(p.getActivity().getApplicationContext());
            float d = p.getActivity().getResources().getDisplayMetrics().density;
            JSONObject o = new JSONObject(json);
            String backdrop = o.optString("backdrop");
            if (!backdrop.isEmpty()) p.images.prefetch(backdrop, Math.round(448 * d) * 2, Math.round(323 * d) * 2);
            JSONObject logo = o.optJSONObject("logo");
            if (logo != null && !logo.optString("url").isEmpty()) p.images.prefetch(logo.optString("url"), Math.round(320 * d), Math.round(160 * d));
        } catch (Throwable ignored) { }
    }

    private void ensureView(Activity activity) {
        if (view != null) return;
        if (images == null) images = new NativeHomeImages(activity.getApplicationContext());
        view = new DetailsView(activity);
        view.setVisibility(View.GONE);
        android.view.View anchorView = getBridge() == null ? null : getBridge().getAnchor();
        ViewGroup parent = anchorView != null && anchorView.getParent() instanceof ViewGroup
            ? (ViewGroup) anchorView.getParent()
            : activity.findViewById(android.R.id.content);
        parent.addView(view, new ViewGroup.MarginLayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private void emit(String id) {
        if (PlayPrompts.offerPhone(id)) return;
        Interceptor hook = interceptor;
        if (hook != null && hook.handle(id)) return;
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

    /** Backdrop drawn like object-fit: cover, top-aligned so heads are never cut off. */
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
            float dy = (getHeight() - dh * s) * 0.0f;
            Matrix m = new Matrix();
            m.setScale(s, s);
            m.postTranslate(dx, dy);
            setImageMatrix(m);
            reportSurface(s, dy);
        }

        /** Called with the page colour: the prominent colour of what is drawn. */
        java.util.function.IntConsumer onSurface;
        private int reported;

        private void reportSurface(float s, float dy) {
            if (onSurface == null || !(getDrawable() instanceof android.graphics.drawable.BitmapDrawable)) return;
            Bitmap bm = ((android.graphics.drawable.BitmapDrawable) getDrawable()).getBitmap();
            if (bm == null || bm.isRecycled() || s <= 0f) return;
            try {
                // The picture's prominent colour: bucket every visible pixel, favour colourful buckets
                // over near-black / near-white ones, and take that bucket's average.
                // Everything that is visible.
                int srcTop = Math.max(0, Math.round(-dy / s));
                int srcH = Math.max(2, Math.min(bm.getHeight() - srcTop, Math.round(getHeight() / s)));
                Bitmap slice = Bitmap.createBitmap(bm, 0, srcTop, bm.getWidth(), srcH);
                Bitmap tiny = Bitmap.createScaledBitmap(slice, 48, 48, true);
                double[] score = new double[512];
                long[] sr = new long[512], sg = new long[512], sb = new long[512];
                int[] cnt = new int[512];
                float[] hsv = new float[3];
                for (int y2 = 0; y2 < 48; y2++) {
                    for (int x = 0; x < 48; x++) {
                        int p = tiny.getPixel(x, y2);
                        if (Color.alpha(p) < 20) continue;
                        int pr = Color.red(p), pg = Color.green(p), pb = Color.blue(p);
                        Color.RGBToHSV(pr, pg, pb, hsv);
                        if (hsv[2] < 0.12f) continue;
                        if (hsv[1] < 0.10f && hsv[2] > 0.85f) continue;
                        int key = ((pr >> 5) << 6) | ((pg >> 5) << 3) | (pb >> 5);
                        score[key] += 0.05 + 2.0 * hsv[1] * hsv[1];
                        sr[key] += pr;
                        sg[key] += pg;
                        sb[key] += pb;
                        cnt[key]++;
                    }
                }
                int best = -1;
                for (int k = 0; k < 512; k++) {
                    if (cnt[k] > 0 && (best < 0 || score[k] > score[best])) best = k;
                }
                if (best < 0) return;
                double fr = sr[best] / (double) cnt[best], fg = sg[best] / (double) cnt[best], fb = sb[best] / (double) cnt[best];
                // Darken by value only, so the hue and richness of the artwork stay (no muddy brown).
                float[] pick = new float[3];
                Color.RGBToHSV((int) Math.round(fr), (int) Math.round(fg), (int) Math.round(fb), pick);
                pick[1] = Math.min(0.92f, pick[1]);
                pick[2] = Math.min(0.36f, pick[2] * 0.62f);
                int dark = Color.HSVToColor(pick);
                fr = Color.red(dark);
                fg = Color.green(dark);
                fb = Color.blue(dark);
                int rgb = 0xFF000000 | (Math.round((float) fr) << 16) | (Math.round((float) fg) << 8) | Math.round((float) fb);
                if (rgb == reported) return;
                reported = rgb;
                onSurface.accept(rgb);
            } catch (Throwable ignored) { SpLog.swallowed(ignored); }
        }
    }

    /** The hero's scrim: the page's own gradient from dark at the top to the page colour at the bottom. */
    private static final class Scrim extends View {
        private final Paint paint = new Paint();
        private int surface = NativeTheme.page;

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
                // A long eased fade: starts high up the picture and eases in so there is no visible edge.
                int[] colors = {
                    0x38000000, 0x00000000, (0x08 << 24) | rgb, (0x1C << 24) | rgb, (0x3C << 24) | rgb,
                    (0x66 << 24) | rgb, (0x98 << 24) | rgb, (0xC8 << 24) | rgb, (0xEC << 24) | rgb, 0xFF000000 | rgb,
                };
                float[] pos = {0f, 0.22f, 0.34f, 0.46f, 0.58f, 0.69f, 0.79f, 0.88f, 0.95f, 1f};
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
        private int surface = NativeTheme.page;

        private float swipeX;
        private float swipeY;
        private boolean swipeOk;

        private boolean insideRail(View root, float x, float y) {
            if (root instanceof android.widget.HorizontalScrollView) {
                int[] loc = new int[2];
                root.getLocationOnScreen(loc);
                if (x >= loc[0] && x <= loc[0] + root.getWidth() && y >= loc[1] && y <= loc[1] + root.getHeight()) return true;
            }
            if (root instanceof ViewGroup) {
                ViewGroup g = (ViewGroup) root;
                for (int i = 0; i < g.getChildCount(); i++) if (insideRail(g.getChildAt(i), x, y)) return true;
            }
            return false;
        }

        /** Horizontal swipe on the page body (not on a rail) steps to the next / previous episode. */
        @Override
        public boolean dispatchTouchEvent(MotionEvent ev) {
            int act = ev.getActionMasked();
            if (act == MotionEvent.ACTION_DOWN) {
                swipeX = ev.getRawX();
                swipeY = ev.getRawY();
                swipeOk = !insideRail(this, ev.getRawX(), ev.getRawY());
            } else if (act == MotionEvent.ACTION_UP && swipeOk) {
                float dx = ev.getRawX() - swipeX;
                float dy = ev.getRawY() - swipeY;
                if (Math.abs(dx) >= 56 * d && Math.abs(dx) >= Math.abs(dy) * 1.2f) emit(dx < 0 ? "swipe:next" : "swipe:prev");
                swipeOk = false;
            } else if (act == MotionEvent.ACTION_CANCEL) {
                swipeOk = false;
            }
            return super.dispatchTouchEvent(ev);
        }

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
            NativePhoneTheme.addListener(() -> {
                try {
                    if (!lastJson.isEmpty() && getVisibility() == View.VISIBLE) bind(new JSONObject(lastJson));
                } catch (Exception ignored) {
                    SpLog.swallowed(ignored);
                }
            });
        }

        private float sc() {
            return NativePhoneTheme.scale();
        }

        private String lastJson = "";
        private int tintSurface;
        private String tintKey = "";
        private final Runnable revealRunnable = this::reveal;

        private boolean revealPending;

        private boolean revealed;

        private void reveal() {
            revealed = true;
            setBackgroundColor(surface);
            revealPending = false;
            removeCallbacks(revealRunnable);
            scroll.setAlpha(1f);
            bar.setAlpha(1f);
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
            tv.setTypeface(NativePhoneTheme.face(getContext(), (style & Typeface.BOLD) != 0 ? 700 : 400), (style & Typeface.ITALIC) != 0 ? Typeface.ITALIC : Typeface.NORMAL);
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

        int scrollNow() { return scroll.getScrollY(); }

        void setScroll(int y) { scroll.scrollTo(0, y); }

        void bind(JSONObject o) throws Exception {
            lastJson = o.toString();
            surface = css(o.optString("surface"), NativeTheme.page) | 0xFF000000;
            // The page rebuilds this view on every refresh: keep the colour sampled from the picture so it never
            // falls back to the page's own colour and back (that was the flicker).
            final boolean tintOn = o.optBoolean("tint", true);
            // Keyed by the backdrop picture: the page first sends an early picture and swaps it as data loads.
            final String pageKey = o.optString("title");
            if (!pageKey.equals(tintKey)) {
                tintKey = pageKey;
                tintSurface = 0;
                revealPending = false;
                revealed = false;
            }
            if (tintOn && tintSurface != 0) surface = tintSurface;
            // No colour yet: show nothing (dark) until the picture is sampled, so the page opens in its final
            // colour instead of one colour that then changes. A short timeout shows it anyway.
            final boolean waitForTint = tintOn && tintSurface == 0;
            if (waitForTint) surface = NativeTheme.page;
            setBackgroundColor(revealed ? surface : NativeTheme.page);
            final boolean hold = !revealed;
            scroll.setAlpha(hold ? 0f : 1f);
            bar.setAlpha(hold ? 0f : 1f);
            if (waitForTint) {
                // Safety: show the page anyway if the picture never gives a colour.
                removeCallbacks(revealRunnable);
                postDelayed(revealRunnable, 350);
            }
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
            // Tint from the pixels actually drawn at the hero's lower edge (only when the page asks for the tint:
            // the page sends a flat floor colour otherwise, and the floor must stay).
            if (o.optBoolean("tint", true)) {
                art.onSurface = (rgb) -> post(() -> {
                    // While hidden the colour follows the picture (the page swaps an early backdrop for the final one);
                    // once the page has been shown the colour is frozen for this title.
                    if (revealed) return;
                    tintSurface = rgb;
                    surface = rgb;
                    scrim.setSurface(surface);
                    applyBar(scroll.getScrollY());
                    // Show only once the picture has stayed the same for a moment, so no later swap can change the colour.
                    revealPending = true;
                    removeCallbacks(revealRunnable);
                    postDelayed(revealRunnable, 30);
                });
            }
            hero.addView(scrim, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
            column.addView(hero, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(o.optInt("heroH", 323))));
            String backdrop = o.optString("backdrop");
            if (!backdrop.isEmpty()) images.load(backdrop, art, dp(448) * 2, dp(323) * 2);

            // Everything under the hero starts over its lower edge.
            LinearLayout body = new LinearLayout(getContext());
            body.setOrientation(LinearLayout.VERTICAL);
            body.setPadding(dp(16), 0, dp(16), dp(110));
            // Rails run past the 16dp page margin to the screen edge: do not clip them to the padding (that was the hard line on the right).
            body.setClipToPadding(false);
            body.setClipChildren(false);
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            // Title, logo and everything under it sit 5% of the screen height lower than the page puts them;
            // the backdrop stays where it is.
            float shiftDp = getResources().getDisplayMetrics().heightPixels * 0.05f / d;
            bp.topMargin = -Math.max(0, dp(o.optInt("overlap", 90)) - Math.round(shiftDp * d));
            column.addView(body, bp);

            // Logo (or the title as text).
            JSONObject logo = o.optJSONObject("logo");
            if (logo != null && !logo.optString("url").isEmpty()) {
                ImageView li = new ImageView(getContext());
                final float logoRadius = (float) logo.optDouble("br", 0);
                if (logoRadius > 0) {
                    // "Show poster instead of logo": a rounded poster with the page's shadow.
                    li.setScaleType(ImageView.ScaleType.CENTER_CROP);
                    li.setOutlineProvider(new ViewOutlineProvider() {
                        @Override
                        public void getOutline(View v, Outline out) {
                            out.setRoundRect(0, 0, v.getWidth(), v.getHeight(), dp(logoRadius));
                        }
                    });
                    li.setClipToOutline(true);
                    li.setElevation(dp(8));
                } else {
                    li.setScaleType(ImageView.ScaleType.FIT_CENTER);
                }
                body.addView(li, centered(dp((float) logo.optDouble("w", 171)), dp((float) logo.optDouble("h", 76)), 0));
                images.load(logo.optString("url"), li, dp(320), dp(160));
            } else {
                TextView title = text(o.optString("title"), 29.6f * sc(), Color.WHITE, Typeface.BOLD, Gravity.CENTER);
                lineHeight(title, 31.1f);
                body.addView(title, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 28));
            }
            JSONObject picker = o.optJSONObject("picker");
            if (picker != null && !picker.optString("label").isEmpty()) {
                LinearLayout pk = new LinearLayout(getContext());
                pk.setGravity(Gravity.CENTER);
                TextView pt = text(picker.optString("label"), 18f * sc(), 0xE6FFFFFF, Typeface.BOLD, Gravity.CENTER);
                pt.setTypeface(NativePhoneTheme.face(getContext(), 700));
                pk.addView(pt);
                Bitmap pic = png(picker.optString("icon"));
                if (pic != null) {
                    ImageView piv = new ImageView(getContext());
                    piv.setImageBitmap(pic);
                    LinearLayout.LayoutParams pip = new LinearLayout.LayoutParams(dp(20), dp(20));
                    pip.leftMargin = dp(4);
                    pk.addView(piv, pip);
                }
                pk.setOnClickListener(v -> emit("picker"));
                body.addView(pk, centered(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, 4));
            }
            if (!o.optString("tagline").isEmpty()) {
                TextView tg = text(o.optString("tagline"), 15.2f * sc(), css(o.optString("taglineColor"), 0xD9FFFFFF), Typeface.ITALIC, Gravity.CENTER);
                lineHeight(tg, 20.9f);
                body.addView(tg, centered(dp(317), ViewGroup.LayoutParams.WRAP_CONTENT, 8));
            }
            if (!o.optString("date").isEmpty()) {
                TextView dt = text(o.optString("date"), 15.2f * sc(), css(o.optString("dateColor"), 0xD9FFFFFF), Typeface.BOLD, Gravity.CENTER);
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
                TextView label = text(play.optString("label"), 16f * sc(), 0xFF111111, Typeface.BOLD, Gravity.CENTER);
                label.setTypeface(NativePhoneTheme.face(getContext(), 600));
                LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                tp.leftMargin = dp(8);
                btn.addView(label, tp);
                btn.setAlpha(play.optBoolean("disabled") ? 0.6f : 1f);
                btn.setOnClickListener(v -> emit("play"));
                JSONObject so = o.optJSONObject("startOver");
                if (so == null) {
                    body.addView(btn, lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(44 * sc()), 14));
                } else {
                    // Resume + "start from the beginning" round button beside it.
                    LinearLayout line = new LinearLayout(getContext());
                    line.addView(btn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
                    FrameLayout again = new FrameLayout(getContext());
                    GradientDrawable ab = new GradientDrawable();
                    ab.setCornerRadius(dp((float) so.optDouble("br", 22)));
                    ab.setColor(css(so.optString("bg"), 0x0DFFFFFF));
                    ab.setStroke(dp(1), css(so.optString("bc"), 0x26FFFFFF));
                    again.setBackground(ab);
                    Bitmap sic = png(so.optString("icon"));
                    if (sic != null) {
                        ImageView siv = new ImageView(getContext());
                        siv.setImageBitmap(sic);
                        again.addView(siv, new FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER));
                    }
                    again.setOnClickListener(v -> emit("startover"));
                    LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(dp((float) so.optDouble("w", 44)), ViewGroup.LayoutParams.MATCH_PARENT);
                    ap.leftMargin = dp(8);
                    line.addView(again, ap);
                    body.addView(line, lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(44 * sc()), 14));
                }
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
                    TextView lb = text(c.optString("label"), 12f * sc(), 0xB8FFFFFF, Typeface.NORMAL, Gravity.CENTER_HORIZONTAL);
                    lineHeight(lb, 15f);
                    cell.addView(lb, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 4));
                    cell.setOnClickListener(v -> emit("chip:" + c.optString("key")));
                    LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(dp(83), ViewGroup.LayoutParams.WRAP_CONTENT);
                    row.addView(cell, cp);
                }
                body.addView(row, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 14));
            }
            if (!o.optString("summary").isEmpty()) {
                TextView sm = text(o.optString("summary"), 15f * sc(), css(o.optString("summaryColor"), 0xFFF4F4F5), Typeface.NORMAL, Gravity.START);
                lineHeight(sm, 21.75f);
                sm.setMaxLines(3);
                sm.setEllipsize(TextUtils.TruncateAt.END);
                body.addView(sm, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 28));
            }
            if (!o.optString("directed").isEmpty()) {
                TextView dr = text(o.optString("directed"), 13f * sc(), 0x99FFFFFF, Typeface.NORMAL, Gravity.START);
                body.addView(dr, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 5));
            }
            addBlocks(body, o);
            if (keepScroll > 0) scroll.post(() -> scroll.scrollTo(0, keepScroll));
        }

        private final class Placed {
            final double top;
            final double h;
            final View v;
            final int leftBleed;

            Placed(double top, double h, View v, int leftBleed) {
                this.top = top;
                this.h = h;
                this.v = v;
                this.leftBleed = leftBleed;
            }
        }

        /** Everything under "Directed by": Did you know, Media info, cast / extras / related rails, laid out at the web page's own offsets. */
        private void addBlocks(LinearLayout body, JSONObject o) throws Exception {
            JSONArray blocks = o.optJSONArray("blocks");
            if (blocks == null) return;
            java.util.ArrayList<Placed> list = new java.util.ArrayList<>();
            for (int i = 0; i < blocks.length(); i++) {
                JSONObject b = blocks.getJSONObject(i);
                String k = b.optString("k");
                double top = b.optDouble("top", 0);
                double h = b.optDouble("h", 0);
                if ("dyk".equals(k)) list.add(new Placed(top, h, dykView(b), 0));
                else if ("kv".equals(k)) list.add(new Placed(top, h, kvView(b), 0));
                else if ("epshead".equals(k)) list.add(new Placed(top, h, headerView(b), 0));
                else if ("eps".equals(k)) list.add(new Placed(top, h, epsView(b), 0));
                else if ("line".equals(k)) {
                    View line = new View(getContext());
                    line.setBackgroundColor(css(b.optString("col"), 0x1FFFFFFF));
                    list.add(new Placed(top, 1, line, -1));
                } else if ("rail".equals(k)) {
                    JSONObject head = b.optJSONObject("header");
                    if (head != null) list.add(new Placed(head.optDouble("top", 0), head.optDouble("h", 0), headerView(head), 0));
                    list.add(new Placed(top, h, railView(b), (int) Math.round(b.optDouble("left", 16))));
                }
            }
            java.util.Collections.sort(list, (a, c) -> Double.compare(a.top, c.top));
            double prev = o.optDouble("directedBottom", 0);
            for (Placed p : list) {
                // leftBleed: -1 = full-bleed line at the page edge, >= 0 = rail whose own padding starts at that offset.
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, p.h <= 0 ? ViewGroup.LayoutParams.WRAP_CONTENT : dp((float) p.h));
                lp.topMargin = dp((float) Math.max(0, p.top - prev));
                if (p.leftBleed != 0) {
                    lp.leftMargin = -dp(16);
                    lp.rightMargin = -dp(16);
                }
                body.addView(p.v, lp);
                prev = p.top + p.h;
            }
        }

        /** Episode list of a season page: thumbnail with badge/tick, title, date and a two-line summary per row. */
        private View epsView(JSONObject b) {
            LinearLayout col = new LinearLayout(getContext());
            col.setOrientation(LinearLayout.VERTICAL);
            JSONArray rows = b.optJSONArray("rows");
            if (rows == null) return col;
            double prev = 0;
            for (int i = 0; i < rows.length(); i++) {
                final JSONObject r = rows.optJSONObject(i);
                if (r == null) continue;
                final int idx = i;
                FrameLayout row = new FrameLayout(getContext());
                row.setOnClickListener(v -> emit("ep:" + idx));
                if (r.optDouble("bt", 0) > 0) {
                    View ln = new View(getContext());
                    ln.setBackgroundColor(css(r.optString("bc"), 0x1AFFFFFF));
                    row.addView(ln, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp((float) r.optDouble("bt", 1)))));
                }
                final float aw = (float) r.optDouble("aw", 125);
                final float ah = (float) r.optDouble("ah", 70);
                final float abr = (float) r.optDouble("abr", 7);
                FrameLayout art = new FrameLayout(getContext());
                art.setBackgroundColor(css(r.optString("abg"), 0x59000000));
                art.setOutlineProvider(new ViewOutlineProvider() {
                    @Override
                    public void getOutline(View v, android.graphics.Outline out) {
                        out.setRoundRect(0, 0, v.getWidth(), v.getHeight(), dp(abr));
                    }
                });
                art.setClipToOutline(true);
                ImageView img = new ImageView(getContext());
                img.setScaleType(ImageView.ScaleType.CENTER_CROP);
                art.addView(img, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                NativePhoneTheme.spoiler(img, r.optBoolean("spoiler", false));
                String url = r.optString("img");
                if (!url.isEmpty()) images.load(url, img, dp(aw) * 2, dp(ah) * 2);
                final float ax = (float) r.optDouble("ax", 0);
                final float ay = (float) r.optDouble("ay", 0);
                JSONObject bd = r.optJSONObject("badge");
                if (bd != null) {
                    TextView bt = text(bd.optString("t"), (float) bd.optDouble("fs", 12), css(bd.optString("col"), Color.WHITE), Typeface.BOLD, Gravity.CENTER);
                    bt.setTypeface(NativePhoneTheme.face(getContext(), 500));
                    GradientDrawable bbg = new GradientDrawable();
                    bbg.setColor(css(bd.optString("bg"), 0xB8000000));
                    float cr = dp(abr);
                    bbg.setCornerRadii(new float[] {0, 0, 0, 0, 0, 0, cr, cr});
                    bt.setBackground(bbg);
                    FrameLayout.LayoutParams bp = new FrameLayout.LayoutParams(dp((float) bd.optDouble("w", 28)), dp((float) bd.optDouble("h", 19)));
                    bp.leftMargin = dp((float) (bd.optDouble("x", 0) - ax));
                    bp.topMargin = dp((float) (bd.optDouble("y", 0) - ay));
                    art.addView(bt, bp);
                }
                double prog = r.optDouble("progress", 0);
                if (prog > 0) {
                    View bar = new View(getContext());
                    bar.setBackgroundColor(NativeTheme.gold);
                    FrameLayout.LayoutParams pp = new FrameLayout.LayoutParams(Math.round(dp(aw) * (float) Math.min(1, prog)), dp(3), Gravity.BOTTOM | Gravity.START);
                    art.addView(bar, pp);
                }
                JSONObject tk = r.optJSONObject("tick");
                if (tk != null) {
                    NativePhoneTheme.Tick tick = new NativePhoneTheme.Tick(getContext());
                    FrameLayout.LayoutParams tp = new FrameLayout.LayoutParams(dp((float) tk.optDouble("s", 16)), dp((float) tk.optDouble("s", 16)));
                    tp.leftMargin = dp((float) (tk.optDouble("x", 0) - ax));
                    tp.topMargin = dp((float) (tk.optDouble("y", 0) - ay));
                    art.addView(tick, tp);
                }
                FrameLayout.LayoutParams ap = new FrameLayout.LayoutParams(dp(aw), dp(ah));
                ap.leftMargin = dp(ax);
                ap.topMargin = dp(ay);
                row.addView(art, ap);

                LinearLayout tx = new LinearLayout(getContext());
                tx.setOrientation(LinearLayout.VERTICAL);
                TextView title = text(r.optString("title"), (float) r.optDouble("tfs", 15) * sc(), css(r.optString("tcol"), Color.WHITE), Typeface.NORMAL, Gravity.START);
                title.setTypeface(NativePhoneTheme.face(getContext(), r.optInt("tfw", 500)));
                title.setMaxLines(1);
                title.setEllipsize(TextUtils.TruncateAt.END);
                lineHeight(title, (float) r.optDouble("tlh", 19.5));
                tx.addView(title, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0));
                if (!r.optString("date").isEmpty()) {
                    TextView dt = text(r.optString("date"), (float) r.optDouble("dfs", 13) * sc(), css(r.optString("dcol"), 0x99FFFFFF), Typeface.NORMAL, Gravity.START);
                    dt.setMaxLines(1);
                    lineHeight(dt, (float) r.optDouble("dlh", 16.9));
                    tx.addView(dt, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0));
                }
                if (!r.optString("summary").isEmpty()) {
                    TextView sm = text(r.optString("summary"), (float) r.optDouble("sfs", 13) * sc(), css(r.optString("scol"), 0x99FFFFFF), Typeface.NORMAL, Gravity.START);
                    sm.setMaxLines(r.optInt("sclamp", 2));
                    sm.setEllipsize(TextUtils.TruncateAt.END);
                    lineHeight(sm, (float) r.optDouble("slh", 16.9));
                    tx.addView(sm, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, (int) Math.round(r.optDouble("smt", 1))));
                }
                FrameLayout.LayoutParams xp = new FrameLayout.LayoutParams(dp((float) r.optDouble("tw", 270)), ViewGroup.LayoutParams.WRAP_CONTENT);
                xp.leftMargin = dp((float) r.optDouble("tx", 138));
                xp.topMargin = dp(ay);
                row.addView(tx, xp);

                double top = r.optDouble("top", 0);
                double h = r.optDouble("h", 95);
                // h <= 0 (flow layout): the row sizes itself from its content.
                LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, h > 0 ? dp((float) h) : ViewGroup.LayoutParams.WRAP_CONTENT);
                rp.topMargin = dp((float) Math.max(0, top - prev));
                col.addView(row, rp);
                prev = top + h;
            }
            return col;
        }

        private View dykView(JSONObject b) {
            LinearLayout card = new LinearLayout(getContext());
            card.setOrientation(LinearLayout.HORIZONTAL);
            card.setGravity(Gravity.CENTER_VERTICAL);
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(dp((float) b.optDouble("br", 16)));
            bg.setColor(css(b.optString("bg"), 0x0DFFFFFF));
            bg.setStroke(dp(1), css(b.optString("bc"), 0x14FFFFFF));
            card.setBackground(bg);
            card.setPadding(dp(14), dp(12), dp(14), dp(12));
            // Flow layout: the web card was one or two lines of text tall; keep that much room.
            if (b.optDouble("minH", 0) > 0) card.setMinimumHeight(dp((float) b.optDouble("minH")));
            Bitmap ic = png(b.optString("icon"));
            if (ic != null) {
                ImageView iv = new ImageView(getContext());
                iv.setImageBitmap(ic);
                LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(dp(20), dp(20));
                ip.rightMargin = dp(12);
                card.addView(iv, ip);
            }
            LinearLayout col = new LinearLayout(getContext());
            col.setOrientation(LinearLayout.VERTICAL);
            TextView label = text(b.optString("label").toUpperCase(), 11f * sc(), css(b.optString("labelCol"), NativeTheme.gold), Typeface.BOLD, Gravity.START);
            label.setLetterSpacing(0.08f);
            col.addView(label);
            TextView tx = text(b.optString("text"), 14f * sc(), css(b.optString("textCol"), 0xE6FFFFFF), Typeface.NORMAL, Gravity.START);
            lineHeight(tx, 19f);
            col.addView(tx, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 3));
            card.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            return card;
        }

        private View kvView(JSONObject b) throws Exception {
            LinearLayout box = new LinearLayout(getContext());
            box.setOrientation(LinearLayout.VERTICAL);
            if (!b.optString("title").isEmpty()) {
                float tfs = (float) b.optDouble("tfs", 12);
                TextView ti = text(b.optString("title").toUpperCase(), tfs, css(b.optString("tcol"), 0x99FFFFFF), Typeface.BOLD, Gravity.START);
                if (b.optDouble("tls", 0) > 0) ti.setLetterSpacing((float) b.optDouble("tls") / tfs);
                box.addView(ti, lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0));
            }
            JSONArray rows = b.optJSONArray("rows");
            if (rows == null) return box;
            float lfs = (float) b.optDouble("lfs", 12);
            for (int i = 0; i < rows.length(); i++) {
                JSONObject r = rows.getJSONObject(i);
                LinearLayout row = new LinearLayout(getContext());
                row.setOrientation(LinearLayout.HORIZONTAL);
                String lt = b.optBoolean("lup") ? r.optString("l").toUpperCase() : r.optString("l");
                TextView l = text(lt, lfs, css(b.optString("lcol"), 0x99FFFFFF), b.optInt("lfw", 400) >= 600 ? Typeface.BOLD : Typeface.NORMAL, Gravity.START);
                if (b.optDouble("lls", 0) > 0) l.setLetterSpacing((float) b.optDouble("lls") / lfs);
                TextView v = text(r.optString("v"), (float) b.optDouble("vfs", 14), css(b.optString("vcol"), 0xFFF4F4F5), b.optInt("vfw", 400) >= 600 ? Typeface.BOLD : Typeface.NORMAL, Gravity.START);
                LinearLayout.LayoutParams lpL = new LinearLayout.LayoutParams(dp((float) (b.optDouble("lw", 90) + b.optDouble("colGap", 24))), ViewGroup.LayoutParams.WRAP_CONTENT);
                lpL.topMargin = dp(2);
                row.addView(l, lpL);
                row.addView(v, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                box.addView(row, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, i == 0 ? (b.optString("title").isEmpty() ? 0 : 12) : (int) b.optDouble("rowGap", 6)));
            }
            return box;
        }

        private View headerView(JSONObject head) {
            LinearLayout row = new LinearLayout(getContext());
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            android.graphics.drawable.Drawable mk = head.optDouble("markSize", 0) > 0
                ? NativePhoneTheme.markerDrawable(NativePhoneTheme.marker(), dp((float) Math.max(8, head.optDouble("markSize", 12)))) : null;
            if (mk != null) {
                ImageView iv = new ImageView(getContext());
                iv.setImageDrawable(mk);
                int s = dp((float) Math.max(8, head.optDouble("markSize", 12)));
                LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(s, s);
                ip.rightMargin = dp(8);
                row.addView(iv, ip);
            }
            String t = head.optString("t");
            if (head.optBoolean("upper")) t = t.toUpperCase();
            TextView title = text(t, (float) head.optDouble("fs", 16), css(head.optString("col"), Color.WHITE),
                head.optInt("fw", 700) >= 600 ? Typeface.BOLD : Typeface.NORMAL, Gravity.START);
            float ls = (float) head.optDouble("ls", 0);
            if (ls > 0 && head.optDouble("fs", 16) > 0) title.setLetterSpacing(ls / (float) head.optDouble("fs", 16));
            row.addView(title);
            String aside = head.optString("aside");
            if (!aside.isEmpty()) {
                TextView as = text(aside, (float) head.optDouble("asideFs", 12), css(head.optString("asideCol"), 0x99FFFFFF), Typeface.NORMAL, Gravity.START);
                row.addView(as, lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0));
                ((LinearLayout.LayoutParams) as.getLayoutParams()).leftMargin = dp(10);
            }
            row.setPadding(dp(0), 0, 0, 0);
            return row;
        }

        private View railView(JSONObject b) throws Exception {
            final int railIdx = b.optInt("idx");
            android.widget.HorizontalScrollView hs = new android.widget.HorizontalScrollView(getContext());
            hs.setHorizontalScrollBarEnabled(false);
            hs.setOverScrollMode(View.OVER_SCROLL_NEVER);
            LinearLayout strip = new LinearLayout(getContext());
            strip.setOrientation(LinearLayout.HORIZONTAL);
            strip.setPadding(dp((float) b.optDouble("left", 16)), 0, dp(16), 0);
            hs.addView(strip, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT));
            JSONArray items = b.optJSONArray("items");
            if (items == null) return hs;
            float gap = (float) b.optDouble("gap", 12);
            for (int i = 0; i < items.length(); i++) {
                final int idx = i;
                JSONObject it = items.getJSONObject(i);
                float w = (float) it.optDouble("w", 100);
                float h = (float) it.optDouble("h", 150);
                float cw = (float) Math.max(w, it.optDouble("cw", w));
                LinearLayout cell = new LinearLayout(getContext());
                cell.setOrientation(LinearLayout.VERTICAL);
                FrameLayout frame = new FrameLayout(getContext());
                final boolean round = it.optBoolean("round");
                final float radius = (float) it.optDouble("br", 8);
                frame.setOutlineProvider(new ViewOutlineProvider() {
                    @Override
                    public void getOutline(View v, Outline out) {
                        if (round) out.setOval(0, 0, v.getWidth(), v.getHeight());
                        else out.setRoundRect(0, 0, v.getWidth(), v.getHeight(), NativePhoneTheme.radiusPx(v.getWidth(), v.getHeight()));
                    }
                });
                frame.setClipToOutline(true);
                frame.setBackgroundColor(0x14FFFFFF);
                ImageView img = new ImageView(getContext());
                img.setScaleType(ImageView.ScaleType.CENTER_CROP);
                frame.addView(img, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                String url = it.optString("img");
                NativePhoneTheme.spoiler(img, it.optBoolean("spoiler", false));
                Bitmap ph = png(it.optString("ph"));
                // A person with no photo, or whose photo does not load, shows the placeholder icon.
                ImageView pv = null;
                if (ph != null) {
                    pv = new ImageView(getContext());
                    pv.setImageBitmap(ph);
                    int ps = dp((float) it.optDouble("phSize", 48));
                    frame.addView(pv, new FrameLayout.LayoutParams(ps, ps, Gravity.CENTER));
                    pv.setVisibility(url.isEmpty() ? View.VISIBLE : View.GONE);
                }
                if (!url.isEmpty()) {
                    final ImageView phView = pv;
                    images.load(url, img, dp(w) * 2, dp(h) * 2, () -> { img.setTag(null); if (phView != null) phView.setVisibility(View.VISIBLE); });
                }
                double progress = it.optDouble("progress", 0);
                if (progress > 0) {
                    View track = new View(getContext());
                    track.setBackgroundColor(0x66000000);
                    frame.addView(track, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(3), Gravity.BOTTOM));
                    View fill = new View(getContext());
                    fill.setBackgroundColor(NativeTheme.gold);
                    frame.addView(fill, new FrameLayout.LayoutParams(Math.round(dp(w) * (float) Math.min(1, progress)), dp(3), Gravity.BOTTOM));
                }
                JSONObject tick = it.optJSONObject("tick");
                if (tick != null) {
                    ImageView tv = new ImageView(getContext());
                    GradientDrawable tb = new GradientDrawable();
                    tb.setShape(GradientDrawable.OVAL);
                    tb.setColor(css(tick.optString("bg"), 0xCC000000));
                    tv.setBackground(tb);
                    Bitmap ic = png(tick.optString("icon"));
                    if (ic != null) tv.setImageBitmap(ic);
                    tv.setPadding(dp(3), dp(3), dp(3), dp(3));
                    FrameLayout.LayoutParams tp = new FrameLayout.LayoutParams(dp((float) tick.optDouble("s", 20)), dp((float) tick.optDouble("s", 20)));
                    tp.leftMargin = dp((float) tick.optDouble("x", 0));
                    tp.topMargin = dp((float) tick.optDouble("y", 0));
                    frame.addView(tv, tp);
                }
                LinearLayout.LayoutParams fp = new LinearLayout.LayoutParams(dp(w), dp(h));
                fp.leftMargin = dp((float) it.optDouble("fx", 0));
                cell.addView(frame, fp);
                JSONArray lines = it.optJSONArray("lines");
                if (lines != null) {
                    for (int j = 0; j < lines.length(); j++) {
                        JSONObject ln = lines.getJSONObject(j);
                        TextView lt = text(ln.optString("t"), (float) ln.optDouble("fs", 12), css(ln.optString("col"), 0xCCFFFFFF),
                            ln.optInt("fw", 400) >= 600 ? Typeface.BOLD : Typeface.NORMAL, round ? Gravity.CENTER_HORIZONTAL : Gravity.START);
                        lt.setMaxLines(2);
                        lt.setEllipsize(TextUtils.TruncateAt.END);
                        cell.addView(lt, lp(dp(cw) == 0 ? ViewGroup.LayoutParams.WRAP_CONTENT : dp(cw), ViewGroup.LayoutParams.WRAP_CONTENT, j == 0 ? 6 : 2));
                    }
                }
                cell.setOnClickListener(v -> emit("item:" + railIdx + ":" + idx));
                LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(dp(cw), ViewGroup.LayoutParams.WRAP_CONTENT);
                if (i > 0) cp.leftMargin = dp(gap);
                strip.addView(cell, cp);
            }
            return hs;
        }
    }
}
