package com.servermanagerportal.mediaplayer;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.animation.LinearInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;

/**
 * The TV screensaver, drawn natively. The page keeps the deck, timing and facts: it sends the current picture and
 * details (and the next picture, to warm the cache); this view draws the look (slideshow, pan and zoom, gallery,
 * spotlight, poster wall, clock), keeps its own clock, and reports "dismiss" for any key or touch, or "up" for
 * Up when a title can be opened.
 */
final class NativeScreensaverView extends FrameLayout {

    interface Pick {
        void onPick(String key);
    }

    private final NativeHomeImages images;
    private final Pick pick;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final float density;
    private final int screenW;
    private final int screenH;
    private final FrameLayout artLayer;
    private final ShadeView scrim;
    private final FrameLayout textLayer;
    private final ArrowView arrow;
    private final List<ValueAnimator> loops = new ArrayList<>();
    private String artKey = "";
    private String sig = "";
    private boolean canOpen;
    /** The slide on screen is a trailer: Down plays it too (Up opens a library title). */
    private boolean trailer;
    private TextView clockView;
    private ImageView preload;
    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (clockView != null) clockView.setText(clockText());
            ui.postDelayed(this, 1000);
        }
    };

    NativeScreensaverView(Context context, NativeHomeImages images, Pick pick) {
        super(context);
        this.images = images;
        this.pick = pick;
        DisplayMetrics dm = context.getResources().getDisplayMetrics();
        this.screenW = dm.widthPixels;
        this.screenH = dm.heightPixels;
        // Sizes are the page's rem values at 16px, scaled by 1.25 (the TV page uses a 20px rem) for a 1920-wide screen and scale with it, whatever the screen's density.
        this.density = screenW / 1920f * 1.25f;
        setVisibility(GONE);
        setBackgroundColor(Color.rgb(5, 7, 12));
        setFocusable(true);
        setFocusableInTouchMode(true);
        setClickable(true);
        artLayer = new FrameLayout(context);
        addView(artLayer, new LayoutParams(-1, -1));
        scrim = new ShadeView(context);
        addView(scrim, new LayoutParams(-1, -1));
        textLayer = new FrameLayout(context);
        textLayer.setClipChildren(false);
        addView(textLayer, new LayoutParams(-1, -1));
        // The soft pools follow the clock, fact and weather wherever they land.
        textLayer.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> scrim.invalidate());
        arrow = new ArrowView(context);
        LayoutParams ap = new LayoutParams(dp(44), dp(44), Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        ap.topMargin = dp(26);
        addView(arrow, ap);
    }

    private int dp(float v) {
        return Math.round(v * density);
    }

    private static String clockText() {
        Calendar c = Calendar.getInstance();
        return String.format(java.util.Locale.US, "%02d:%02d", c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE));
    }

    boolean isShowing() {
        return getVisibility() == VISIBLE;
    }

    /** A small bobbing chevron: Up opens the title. */
    private final class ArrowView extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private float phase;
        private ValueAnimator anim;

        ArrowView(Context c) {
            super(c);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeJoin(Paint.Join.ROUND);
            p.setStrokeWidth(dp(3));
            p.setColor(Color.WHITE);
        }

        void run(boolean on) {
            if (anim != null) {
                anim.cancel();
                anim = null;
            }
            setVisibility(on ? VISIBLE : GONE);
            if (!on) return;
            anim = ValueAnimator.ofFloat(0f, 1f);
            anim.setDuration(1800);
            anim.setRepeatCount(ValueAnimator.INFINITE);
            anim.addUpdateListener(a -> {
                phase = (float) a.getAnimatedValue();
                invalidate();
            });
            anim.start();
        }

        @Override
        protected void onDraw(Canvas c) {
            float wave = (float) Math.sin(phase * Math.PI);
            p.setAlpha((int) (255 * (0.25f + 0.75f * wave)));
            float w = getWidth();
            float h = getHeight();
            float dy = (1f - wave) * dp(8) - dp(4);
            path.reset();
            path.moveTo(w * 0.2f, h * 0.62f + dy);
            path.lineTo(w * 0.5f, h * 0.32f + dy);
            path.lineTo(w * 0.8f, h * 0.62f + dy);
            c.drawPath(path, p);
        }
    }

    void setData(JSONObject o) {
        String next = o.toString();
        if (next.equals(sig) && isShowing()) return;
        sig = next;
        String look = o.optString("look", "slideshow");
        canOpen = o.optBoolean("canOpen", false);
        trailer = o.optBoolean("trailer", false);
        arrow.run(canOpen && !"clock".equals(look));
        boolean wasShowing = isShowing();
        setVisibility(VISIBLE);
        if (!wasShowing) {
            setAlpha(0f);
            animate().alpha(1f).setDuration(400).start();
            ui.removeCallbacks(tick);
            ui.postDelayed(tick, 1000);
        }
        applyShading(look, o.optString("dim", "medium"));
        String key = look + "|" + o.optString("art") + "|" + o.optInt("gen") + "|" + o.optString("transition");
        JSONArray posters = o.optJSONArray("posters");
        if ("posters".equals(look)) key = look + "|" + (posters == null ? 0 : posters.length()) + "|" + o.optInt("rows", 3);
        if (!key.equals(artKey)) {
            artKey = key;
            buildArt(o, look);
        }
        buildText(o, look);
        String nextArt = o.optString("nextArt", "");
        if (!nextArt.isEmpty()) {
            if (preload == null) preload = new ImageView(getContext());
            images.load(nextArt, preload, screenW, screenH);
        }
        requestFocus();
    }

    void clear() {
        ui.removeCallbacks(tick);
        stopLoops();
        arrow.run(false);
        artLayer.removeAllViews();
        textLayer.removeAllViews();
        clockView = null;
        sig = "";
        artKey = "";
        setVisibility(GONE);
    }

    private void stopLoops() {
        for (ValueAnimator a : loops) a.cancel();
        loops.clear();
    }

    private void applyShading(String look, String dim) {
        if ("clock".equals(look)) {
            scrim.set(false, false, dim);
            setBackgroundColor(Color.BLACK);
            return;
        }
        setBackgroundColor(Color.rgb(5, 7, 12));
        scrim.set(true, "spotlight".equals(look), dim);
    }

    /**
     * Shading over the picture, as the page had it: a fade from the left and from the bottom (stops at 42% / 70% and
     * 38% / 62%, not spread evenly), plus a soft, feathered dark pool behind the clock, the fact line and the weather
     * so they read over any picture without a hard box. Settings → Screensaver → Shading: Light, Medium or Dark.
     */
    private final class ShadeView extends View {
        private final android.graphics.Paint paint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.Rect box = new android.graphics.Rect();
        private boolean on;
        private boolean spotlight;
        private String dim = "medium";
        private int builtW;
        private int builtH;
        private String builtKey = "";
        private android.graphics.Shader side;
        private android.graphics.Shader bottom;

        ShadeView(Context context) {
            super(context);
        }

        void set(boolean on, boolean spotlight, String dim) {
            this.on = on;
            this.spotlight = spotlight;
            this.dim = dim == null ? "medium" : dim;
            builtKey = "";
            invalidate();
        }

        private void build(int w, int h) {
            builtW = w;
            builtH = h;
            builtKey = spotlight + "|" + dim;
            boolean dark = "dark".equals(dim);
            if (dark) {
                side = new android.graphics.LinearGradient(0, 0, w, 0,
                    new int[] {Color.argb(230, 0, 0, 0), Color.argb(148, 0, 0, 0), Color.argb(92, 0, 0, 0)},
                    new float[] {0f, 0.45f, 1f}, android.graphics.Shader.TileMode.CLAMP);
                bottom = new android.graphics.LinearGradient(0, h, 0, 0,
                    new int[] {Color.argb(235, 0, 0, 0), Color.argb(107, 0, 0, 0), Color.argb(71, 0, 0, 0)},
                    new float[] {0f, 0.40f, 1f}, android.graphics.Shader.TileMode.CLAMP);
            } else {
                int a0 = spotlight ? 224 : 184;
                side = new android.graphics.LinearGradient(0, 0, w, 0,
                    new int[] {Color.argb(a0, 0, 0, 0), Color.argb(spotlight ? 158 : 71, 0, 0, 0), Color.argb(20, 0, 0, 0), 0},
                    new float[] {0f, 0.42f, 0.70f, 1f}, android.graphics.Shader.TileMode.CLAMP);
                bottom = new android.graphics.LinearGradient(0, h, 0, 0,
                    new int[] {Color.argb(150, 0, 0, 0), Color.argb(36, 0, 0, 0), 0},
                    new float[] {0f, 0.38f, 0.62f}, android.graphics.Shader.TileMode.CLAMP);
            }
        }

        @Override
        protected void onDraw(android.graphics.Canvas c) {
            if (!on) return;
            int w = getWidth();
            int h = getHeight();
            if (w < 2 || h < 2) return;
            if (w != builtW || h != builtH || !builtKey.equals(spotlight + "|" + dim)) build(w, h);
            float strength = "light".equals(dim) ? 0.3f : 1f;
            paint.setAlpha(Math.round(255 * strength));
            paint.setShader(side);
            c.drawRect(0, 0, w, h, paint);
            paint.setShader(bottom);
            c.drawRect(0, 0, w, h, paint);
            paint.setShader(null);
            paint.setAlpha(255);
            // A soft pool behind each piece of text (clock and logo, fact, weather): feathered, so it reads as a blur.
            int pool = "dark".equals(dim) ? 80 : "light".equals(dim) ? 36 : 56;
            for (int i = 0; i < textLayer.getChildCount(); i++) {
                View v = textLayer.getChildAt(i);
                if (v.getVisibility() != VISIBLE || v.getWidth() < 2) continue;
                box.set(v.getLeft(), v.getTop(), v.getRight(), v.getBottom());
                box.offset(Math.round(v.getTranslationX()), Math.round(v.getTranslationY()));
                float cx = box.exactCenterX();
                float cy = box.exactCenterY();
                float rx = box.width() * 0.5f + dp(40);
                float ry = box.height() * 0.5f + dp(32);
                c.save();
                c.translate(cx, cy);
                c.scale(rx, ry);
                paint.setShader(new android.graphics.RadialGradient(0, 0, 1f,
                    new int[] {Color.argb(pool, 0, 0, 0), Color.argb(Math.round(pool * 0.55f), 0, 0, 0), 0},
                    new float[] {0f, 0.55f, 1f}, android.graphics.Shader.TileMode.CLAMP));
                c.drawCircle(0, 0, 1f, paint);
                c.restore();
            }
            paint.setShader(null);
        }
    }

    // ---- picture layer ----

    private void buildArt(JSONObject o, String look) {
        stopLoops();
        if ("clock".equals(look)) {
            artLayer.removeAllViews();
            return;
        }
        if ("posters".equals(look)) {
            artLayer.removeAllViews();
            buildWall(o.optJSONArray("posters"), Math.max(1, o.optInt("rows", 3)));
            return;
        }
        boolean gallery = "gallery".equals(look);
        FrameLayout host = artLayer;
        if (gallery) {
            FrameLayout frame = artLayer.getChildCount() == 1 && artLayer.getChildAt(0) instanceof FrameLayout
                    ? (FrameLayout) artLayer.getChildAt(0) : null;
            if (frame == null) {
                artLayer.removeAllViews();
                frame = new FrameLayout(getContext());
                frame.setBackgroundColor(Color.rgb(11, 15, 22));
                frame.setClipToOutline(true);
                frame.setOutlineProvider(new ViewOutlineProvider() {
                    @Override
                    public void getOutline(View v, Outline out) {
                        out.setRoundRect(0, 0, v.getWidth(), v.getHeight(), dp(8));
                    }
                });
                int w = Math.round(Math.min(screenW * 0.66f, screenH * 0.66f * 16f / 9f));
                LayoutParams fp = new LayoutParams(w, Math.round(w * 9f / 16f), Gravity.TOP | Gravity.CENTER_HORIZONTAL);
                fp.topMargin = Math.round(screenH * 0.07f);
                artLayer.addView(frame, fp);
            }
            host = frame;
        } else if (artLayer.getChildCount() == 1 && artLayer.getChildAt(0) instanceof FrameLayout) {
            artLayer.removeAllViews();
        }
        final FrameLayout target = host;
        final ImageView iv = new ImageView(getContext());
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        final String artUrl = o.optString("art", "");
        final int artW = gallery ? Math.round(screenW * 0.66f) : screenW;
        final int artH = gallery ? Math.round(artW * 9f / 16f) : screenH;
        iv.setTag(artUrl);
        images.get(artUrl, artW, artH, bmp -> {
            if (!artUrl.equals(iv.getTag())) return;
            if (bmp == null) {
                // this title's picture would not load: the last title's picture must not stay up under this title's name
                while (target.getChildCount() > 1 && target.getChildAt(0) != iv) target.removeViewAt(0);
                iv.setAlpha(1f);
                return;
            }
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP); // a crop matrix made for an earlier (smaller or larger) bitmap must not outlive it
            iv.setImageBitmap(bmp);
            faceFit(iv, bmp, artUrl, artW, artH);
        });
        boolean instant = "instant".equals(o.optString("transition"));
        boolean fresh = target.getChildCount() > 0;
        target.addView(iv, new LayoutParams(-1, -1));
        if (fresh && !instant) {
            iv.setAlpha(0f);
            iv.animate().alpha(1f).setDuration(1400).setListener(new AnimatorListenerAdapter() {
                @Override
                public void onAnimationEnd(Animator a) {
                    while (target.getChildCount() > 1 && target.getChildAt(0) != iv) target.removeViewAt(0);
                }
                @Override
                public void onAnimationCancel(Animator a) {
                    while (target.getChildCount() > 1 && target.getChildAt(0) != iv) target.removeViewAt(0);
                }
            }).start();
        } else {
            while (target.getChildCount() > 1) target.removeViewAt(0);
        }
        if ("panZoom".equals(look)) {
            boolean a = o.optInt("gen") % 2 == 0;
            iv.setScaleX(1f);
            iv.setScaleY(1f);
            iv.animate().scaleX(1.12f).scaleY(1.12f).translationX(dp(a ? -22 : 22)).translationY(dp(a ? -10 : 10))
                    .setDuration(Math.max(4000, o.optLong("slideMs", 14000))).setInterpolator(new LinearInterpolator()).start();
        }
    }

    private static final java.util.HashMap<String, float[]> faceFocus = new java.util.HashMap<>();

    /** Face aware crop: fills the frame like centre-crop, but keeps the faces in view when the picture has to be cropped. */
    private void faceFit(final ImageView iv, final Bitmap bmp, final String url, final int vw, final int vh) {
        final float fillScale = Math.max((float) vw / bmp.getWidth(), (float) vh / bmp.getHeight());
        boolean crops = bmp.getWidth() * fillScale - vw > 2 || bmp.getHeight() * fillScale - vh > 2;
        if (!crops) return;
        float[] known;
        synchronized (faceFocus) { known = faceFocus.get(url); }
        if (known != null) { applyFocus(iv, bmp, known, vw, vh); return; }
        new Thread(() -> {
            float[] focus = new float[]{-1f, -1f};
            try {
                int w = Math.min(480, bmp.getWidth());
                w -= w % 2;
                int h = Math.round(bmp.getHeight() * (w / (float) bmp.getWidth()));
                Bitmap small = Bitmap.createScaledBitmap(bmp, w, h, true).copy(Bitmap.Config.RGB_565, false);
                android.media.FaceDetector.Face[] faces = new android.media.FaceDetector.Face[6];
                int found = new android.media.FaceDetector(w, h, faces.length).findFaces(small, faces);
                float sx = 0, sy = 0; int c = 0;
                for (int i = 0; i < found; i++) {
                    if (faces[i] == null || faces[i].confidence() < 0.4f) continue;
                    android.graphics.PointF p = new android.graphics.PointF();
                    faces[i].getMidPoint(p);
                    sx += p.x / w; sy += p.y / h; c++;
                }
                if (c > 0) { focus[0] = sx / c; focus[1] = sy / c; }
            } catch (Throwable ignored) { SpLog.swallowed(ignored); }
            synchronized (faceFocus) { faceFocus.put(url, focus); }
            final float[] f = focus;
            post(() -> { if (url.equals(iv.getTag())) applyFocus(iv, bmp, f, vw, vh); });
        }).start();
    }

    private void applyFocus(ImageView iv, Bitmap bmp, float[] focus, int vw, int vh) {
        if (focus[0] < 0) return;
        if (!(iv.getDrawable() instanceof android.graphics.drawable.BitmapDrawable) || ((android.graphics.drawable.BitmapDrawable) iv.getDrawable()).getBitmap() != bmp) return; // the picture was swapped meanwhile
        float scale = Math.max((float) vw / bmp.getWidth(), (float) vh / bmp.getHeight());
        float dw = bmp.getWidth() * scale, dh = bmp.getHeight() * scale;
        // the faces sit in the upper-middle of the frame, never past the edges of the picture
        float tx = Math.max(vw - dw, Math.min(0f, vw * 0.5f - focus[0] * dw));
        float ty = Math.max(vh - dh, Math.min(0f, vh * 0.4f - focus[1] * dh));
        android.graphics.Matrix m = new android.graphics.Matrix();
        m.setScale(scale, scale);
        m.postTranslate(tx, ty);
        iv.setScaleType(ImageView.ScaleType.MATRIX);
        iv.setImageMatrix(m);
    }

    private void buildWall(JSONArray posters, int rows) {
        if (posters == null || posters.length() == 0) return;
        int ph = Math.round(screenH * 0.28f);
        int pw = Math.round(ph * 2f / 3f);
        int gap = dp(19);
        int perRow = 10;
        LinearLayout wall = new LinearLayout(getContext());
        wall.setOrientation(LinearLayout.VERTICAL);
        wall.setGravity(Gravity.CENTER_VERTICAL);
        wall.setRotation(-4f);
        wall.setClipChildren(false);
        LayoutParams wp = new LayoutParams(Math.round(screenW * 1.16f), Math.round(screenH * 1.16f));
        wp.leftMargin = -Math.round(screenW * 0.08f);
        wp.topMargin = -Math.round(screenH * 0.08f);
        artLayer.addView(wall, wp);
        for (int r = 0; r < rows; r++) {
            LinearLayout row = new LinearLayout(getContext());
            row.setOrientation(LinearLayout.HORIZONTAL);
            for (int copy = 0; copy < 2; copy++) {
                for (int i = 0; i < perRow; i++) {
                    ImageView p = new ImageView(getContext());
                    p.setScaleType(ImageView.ScaleType.CENTER_CROP);
                    p.setClipToOutline(true);
                    p.setOutlineProvider(new ViewOutlineProvider() {
                        @Override
                        public void getOutline(View v, Outline out) {
                            out.setRoundRect(0, 0, v.getWidth(), v.getHeight(), dp(7));
                        }
                    });
                    p.setBackgroundColor(Color.rgb(24, 26, 33));
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(pw, ph);
                    lp.rightMargin = gap;
                    row.addView(p, lp);
                    images.load(posters.optString((r * 3 + i) % posters.length(), ""), p, pw, ph);
                }
            }
            LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(-2, ph);
            rl.topMargin = r == 0 ? 0 : gap;
            wall.addView(row, rl);
            final float half = perRow * (pw + gap);
            final boolean reverse = r % 2 == 1;
            ValueAnimator a = ValueAnimator.ofFloat(0f, 1f);
            a.setDuration(70_000L + r * 14_000L);
            a.setRepeatCount(ValueAnimator.INFINITE);
            a.setInterpolator(new LinearInterpolator());
            a.addUpdateListener(v -> {
                float f = (float) v.getAnimatedValue();
                row.setTranslationX(-half * (reverse ? 1f - f : f));
            });
            a.start();
            loops.add(a);
        }
    }

    // ---- text layer ----

    private TextView text(String s, float sp, int color, boolean bold) {
        TextView t = new TextView(getContext());
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_PX, sp * density);
        t.setTextColor(color);
        t.setTypeface(NativeFonts.face(getContext(), bold ? 700 : 400));
        t.setIncludeFontPadding(false);
        t.setShadowLayer(dp(10), 0, dp(3), Color.argb(140, 0, 0, 0));
        return t;
    }

    private LinearLayout.LayoutParams lp(int w, int h, float top) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w, h);
        p.topMargin = dp(top);
        return p;
    }

    private TextView clockBlockInto(LinearLayout col, String watermark, float scale, float size) {
        if (!watermark.isEmpty()) {
            TextView w = text(watermark.toUpperCase(), 13, Color.argb(140, 255, 255, 255), true);
            w.setLetterSpacing(0.14f);
            w.setGravity(Gravity.CENTER);
            col.addView(w, lp(-2, -2, 0));
        }
        TextView c = text(clockText(), size * scale, Color.WHITE, true);
        c.setTextSize(TypedValue.COMPLEX_UNIT_PX, size * scale * density);
        c.setLetterSpacing(0.02f);
        c.setGravity(Gravity.CENTER);
        c.setSingleLine(true);
        // Wider than the narrow footer column on purpose: the clock never wraps, it spills evenly either side.
        col.setClipChildren(false);
        col.addView(c, lp(Math.round(size * scale * density * 4.5f), -2, 8));
        return c;
    }

    private void buildText(JSONObject o, String look) {
        textLayer.removeAllViews();
        clockView = null;
        boolean isClock = "clock".equals(look);
        boolean spotlight = "spotlight".equals(look);
        boolean gallery = "gallery".equals(look);
        boolean wall = "posters".equals(look);
        String size = o.optString("size", "medium");
        float scale = "small".equals(size) ? 0.7f : "large".equals(size) ? 1.3f : 1f;
        String pos = o.optString("clockPos", "bottomLeft");
        boolean showClock = o.optBoolean("showClock", true) && (isClock || !"off".equals(pos));
        String watermark = o.optString("watermark", "");
        JSONObject nudge = o.optJSONObject("nudge");

        LinearLayout footer = new LinearLayout(getContext());
        footer.setOrientation(LinearLayout.VERTICAL);
        footer.setGravity(Gravity.CENTER_HORIZONTAL);
        footer.setClipChildren(false);
        textLayer.setClipChildren(false);
        boolean clockInFooter = showClock && !isClock && "bottomLeft".equals(pos);

        if (isClock) {
            LinearLayout col = new LinearLayout(getContext());
            col.setOrientation(LinearLayout.VERTICAL);
            col.setGravity(Gravity.CENTER_HORIZONTAL);
            clockView = clockBlockInto(col, "", scale, 150);
            clockView.setTextColor(Color.argb(209, 255, 255, 255));
            placeCorner(col, pos.equals("bottomLeft") ? "center" : pos, nudge);
            addWeather(o);
            return;
        }
        if (clockInFooter) {
            LinearLayout col = new LinearLayout(getContext());
            col.setOrientation(LinearLayout.VERTICAL);
            col.setGravity(Gravity.CENTER_HORIZONTAL);
            clockView = clockBlockInto(col, watermark, scale, 84);
            if (nudge != null) col.setTranslationX(dp((float) nudge.optDouble("x", 0)));
            if (nudge != null) col.setTranslationY(dp((float) nudge.optDouble("y", 0)));
            footer.addView(col, lp(-1, -2, 0));
        } else if (showClock) {
            LinearLayout col = new LinearLayout(getContext());
            col.setOrientation(LinearLayout.VERTICAL);
            col.setGravity(Gravity.CENTER_HORIZONTAL);
            clockView = clockBlockInto(col, watermark, scale, 62);
            placeCorner(col, pos, nudge);
        }
        if (!wall && o.optBoolean("showTitle", true)) {
            int gravity = spotlight ? Gravity.START : Gravity.CENTER_HORIZONTAL;
            String logo = o.optString("logo", "");
            String title = o.optString("title", "");
            TextView t = text(title, spotlight ? 32 : 21, Color.argb(224, 255, 255, 255), true);
            t.setGravity(gravity);
            if (!logo.isEmpty()) {
                ImageView li = new ImageView(getContext());
                li.setAdjustViewBounds(true);
                li.setScaleType(spotlight ? ImageView.ScaleType.FIT_START : ImageView.ScaleType.FIT_CENTER);
                li.setVisibility(GONE);
                // the picture is only as tall as the logo is (a wide, short logo no longer leaves a gap above it, between it and the clock)
                li.setMaxHeight(dp(spotlight ? 150 : 130));
                li.setMaxWidth(dp(spotlight ? 560 : 520));
                footer.addView(li, lp(-2, -2, 10));
                t.setVisibility(GONE);
                images.load(logo, li, dp(720), dp(260),() -> t.setVisibility(VISIBLE));
                li.setVisibility(VISIBLE);
            }
            footer.addView(t, lp(-1, -2, 10));
            if (o.optBoolean("details", false)) {
                String meta = o.optString("meta", "");
                if (!meta.isEmpty()) {
                    TextView m = text(meta, 16, Color.argb(178, 255, 255, 255), false);
                    m.setGravity(gravity);
                    footer.addView(m, lp(-1, -2, 10));
                }
                String summary = o.optString("summary", "");
                if (!summary.isEmpty()) {
                    TextView s = text(summary, 17, Color.argb(209, 255, 255, 255), false);
                    s.setGravity(gravity);
                    s.setMaxLines(3);
                    s.setEllipsize(TextUtils.TruncateAt.END);
                    s.setLineSpacing(0, 1.2f);
                    footer.addView(s, lp(-1, -2, 12));
                }
            }
        }
        LayoutParams fp;
        if (spotlight) {
            footer.setGravity(Gravity.START);
            fp = new LayoutParams(dp(576), -2, Gravity.START | Gravity.CENTER_VERTICAL);
            fp.leftMargin = dp(72);
        } else if (gallery) {
            fp = new LayoutParams(dp(576), -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
            fp.bottomMargin = dp(35);
        } else {
            fp = new LayoutParams(dp(240), -2, Gravity.BOTTOM | Gravity.START);
            fp.leftMargin = dp(44);
            fp.bottomMargin = dp(38);
        }
        if (footer.getChildCount() > 0) textLayer.addView(footer, fp);

        String fact = o.optString("fact", "");
        if (!fact.isEmpty() && o.optBoolean("showTitle", true) && !wall) {
            LinearLayout f = new LinearLayout(getContext());
            f.setOrientation(LinearLayout.VERTICAL);
            f.setGravity(Gravity.CENTER_HORIZONTAL);
            TextView h = text("DID YOU KNOW?", 11, Color.rgb(229, 160, 13), true);
            h.setLetterSpacing(0.14f);
            TextView b = text(fact, 16, Color.argb(199, 255, 255, 255), false);
            b.setGravity(Gravity.CENTER_HORIZONTAL);
            b.setLineSpacing(0, 1.2f);
            f.addView(h, lp(-2, -2, 0));
            f.addView(b, lp(-1, -2, 3));
            LayoutParams fp2 = new LayoutParams(Math.min(dp(640), Math.round(screenW * 0.6f)), -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
            fp2.bottomMargin = dp(35);
            if (gallery || "bottomLeft".equals(pos) || true) fp2.bottomMargin = dp(gallery ? 22 : 56);
            textLayer.addView(f, fp2);
        }
        addWeather(o);
    }

    private void placeCorner(View v, String pos, JSONObject nudge) {
        int g;
        switch (pos) {
            case "topLeft": g = Gravity.TOP | Gravity.START; break;
            case "bottomRight": g = Gravity.BOTTOM | Gravity.END; break;
            case "center": g = Gravity.CENTER; break;
            default: g = Gravity.TOP | Gravity.END; break;
        }
        LayoutParams p = new LayoutParams(-2, -2, g);
        p.setMargins(dp(44), dp(38), dp(44), dp(38));
        if (nudge != null) {
            v.setTranslationX(dp((float) nudge.optDouble("x", 0)));
            v.setTranslationY(dp((float) nudge.optDouble("y", 0)));
        }
        textLayer.addView(v, p);
    }

    private void addWeather(JSONObject o) {
        JSONObject w = o.optJSONObject("weather");
        if (w == null) return;
        LinearLayout box = new LinearLayout(getContext());
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        GradientDrawable bg = new GradientDrawable();
        // No hard box: the shading draws a soft pool behind it instead.
        bg.setColor(Color.TRANSPARENT);
        box.setBackground(bg);
        box.setPadding(dp(22), dp(14), dp(22), dp(14));
        String temp = w.optString("temp", "");
        TextView t = text(temp, 40, Color.WHITE, true);
        box.addView(t, lp(-2, -2, 0));
        String line = w.optString("text", "");
        if (!line.isEmpty()) box.addView(text(line, 15, Color.argb(200, 255, 255, 255), false), lp(-2, -2, 4));
        String city = w.optString("city", "");
        if (!city.isEmpty()) {
            TextView ct = text(city.toUpperCase(), 16, Color.argb(160, 255, 255, 255), true);
            ct.setLetterSpacing(0.14f);
            ct.setGravity(Gravity.CENTER);
            box.addView(ct, lp(-2, -2, 4));
        }
        JSONArray days = w.optJSONArray("days");
        if (days != null && days.length() > 0) {
            LinearLayout row = new LinearLayout(getContext());
            for (int i = 0; i < days.length(); i++) {
                JSONObject d = days.optJSONObject(i);
                if (d == null) continue;
                LinearLayout c = new LinearLayout(getContext());
                c.setOrientation(LinearLayout.VERTICAL);
                c.setGravity(Gravity.CENTER_HORIZONTAL);
                c.addView(text(d.optString("l"), 13, Color.argb(160, 255, 255, 255), false), lp(-2, -2, 0));
                c.addView(text(d.optString("hi"), 18, Color.WHITE, true), lp(-2, -2, 4));
                c.addView(text(d.optString("lo"), 13, Color.argb(150, 255, 255, 255), false), lp(-2, -2, 2));
                LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(-2, -2);
                if (i > 0) cp.leftMargin = dp(18);
                row.addView(c, cp);
            }
            box.addView(row, lp(-2, -2, 10));
        }
        boolean left = "bottomLeft".equals(w.optString("pos", "bottomRight"));
        boolean raised = w.optBoolean("raised", false);
        LayoutParams p = new LayoutParams(-2, -2, Gravity.BOTTOM | (left ? Gravity.START : Gravity.END));
        p.leftMargin = dp(48);
        p.rightMargin = dp(48);
        if (raised && left) {
            p.leftMargin = dp(44 + 240 + 28);
            p.bottomMargin = dp(120);
        } else {
            p.bottomMargin = dp(raised ? 150 : 42);
        }
        textLayer.addView(box, p);
    }

    // ---- remote ----

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        if (!isShowing()) return super.dispatchKeyEvent(e);
        if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0) {
            boolean open = canOpen && (e.getKeyCode() == KeyEvent.KEYCODE_DPAD_UP
                    || (trailer && e.getKeyCode() == KeyEvent.KEYCODE_DPAD_DOWN));
            pick.onPick(open ? "up" : "dismiss");
        }
        return true;
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (isShowing() && e.getAction() == MotionEvent.ACTION_DOWN) pick.onPick("dismiss");
        return true;
    }
}
