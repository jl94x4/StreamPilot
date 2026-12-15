package com.servermanagerportal.mediaplayer;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.Handler;
import android.os.Looper;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * The always-there chrome of the TV app drawn natively over the page: the side menu (icons when closed, labelled
 * panel when open) and the clock. The web copies stay mounted (invisible) and stay the source of truth: their layout
 * is measured into the payload, so the native menu sits exactly where the web one is, and Enter on an item asks the
 * page to click its web twin. Positions arrive in the page's layout px; {@code k} scales them to the screen.
 */
final class NativeChromeView extends FrameLayout {

    static final String PREFIX = "nav~";
    private static final long LONG_PRESS_MS = 600;
    private boolean okLong;
    private static final long FOCUS_NOTIFY_MS = 70;

    private static final class Shape {
        Path[] paths = new Path[0];
        float x;
        float y;
        float w;
        float h;
        int color = Color.WHITE;
        float stroke = 2f;
        float vbSize = 24f;
    }

    private static final class Item {
        String key = "";
        String label = "";
        boolean active;
        boolean focusable;
        float x;
        float y;
        float w;
        float h;
        float clipTop = -1f;
        float clipBottom = -1f;
        float labelX;
        float labelW;
        float labelSize = 14f;
        int labelColor = Color.WHITE;
        boolean hasLabel;
        String avatar = "";
        String initial = "";
        float avX;
        float avY;
        float avW;
        List<Shape> shapes = new ArrayList<>();
        Bitmap avatarBmp;
    }

    private static final class Text {
        String t = "";
        float x;
        float y;
        float w;
        float h;
        float size = 10f;
        int color = Color.WHITE;
        float spacing;
    }

    /** One button of the now-playing widget (music playing while you browse): the card, pause / play, next. */
    private static final class NpItem {
        String key = "";
        String name = "";
        float x;
        float y;
        float w;
        float h;
    }

    private final List<NpItem> npItems = new ArrayList<>();
    private boolean npOn;
    private String npTitle = "";
    private String npArtist = "";
    private String npElapsed = "";
    private String npLeft = "";
    private boolean npPaused;
    private float npProgress;
    private long npPosMs;
    private long npDurMs;
    private long npStamp;
    private float npTitleSize = 14f;
    private float npArtistSize = 12f;
    private float npAx;
    private float npAy;
    private float npAw;
    private Bitmap npBmp;
    private String npBmpUrl = "";
    /** Index into npItems while the widget holds the remote, else -1. */
    private int npFocus = -1;
    private int npDirtyL, npDirtyT, npDirtyR, npDirtyB;
    private final Runnable npTick = new Runnable() {
        @Override
        public void run() {
            if (!npOn || npPaused || hidden || getVisibility() != VISIBLE) return;
            // Only the widget's own strip is redrawn: invalidating the whole chrome every tick made TVs lag.
            if (npDirtyR > npDirtyL) body.invalidate(npDirtyL, npDirtyT, npDirtyR, npDirtyB);
            else body.invalidate();
            handler.postDelayed(this, 250);
        }
    };

    private final NativeEpisodeRail.Listener listener;
    private final NativeHomeImages images;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final List<Item> items = new ArrayList<>();
    private final List<Text> labels = new ArrayList<>();
    private final List<float[]> rules = new ArrayList<>();
    private final List<int[]> ruleColors = new ArrayList<>();
    private final Body body;

    private String sig = "";
    private float k = 1f;
    private boolean navOn;
    private boolean expanded;
    /** The open menu slides in from the left edge (0 = off screen, 1 = in place). */
    private float slide = 1f;
    private android.animation.ValueAnimator slideAnim;
    private void startSlide() {
        if (slideAnim != null) slideAnim.cancel();
        slide = 0f;
        slideAnim = android.animation.ValueAnimator.ofFloat(0f, 1f);
        slideAnim.setDuration(NativeMotion.dur(200));
        slideAnim.setInterpolator(new android.view.animation.DecelerateInterpolator());
        slideAnim.addUpdateListener(a -> { slide = (float) a.getAnimatedValue(); body.invalidate(); });
        slideAnim.start();
    }
    private int panelColor;
    private float rootX;
    private float rootY;
    private float rootW;
    private float rootH;
    private float rootRadius = 28f;
    private boolean clockOn;
    /**
     * Home's clock as last drawn, in screen px, so the player's clock can be the same (PlayerActivity): its top and
     * right edge, size, text size, pill and text colours, and 12 / 24 hour (from Home's own label).
     */
    static volatile boolean clockKnown;
    static volatile float clockTopPx, clockRightPx, clockWidthPx, clockHeightPx, clockTextPx;
    static volatile int clockBgColor, clockTextColor = Color.WHITE;
    static volatile boolean clock24 = true;
    private String clockText = "";
    private float clkX;
    private float clkY;
    private float clkW;
    private float clkH;
    private float clkSize = 17f;
    private int clkBg;
    private int clkColor = Color.WHITE;
    private boolean hidden;
    private boolean dimmed;
    private int accent = Color.rgb(247, 198, 0);
    private int focusIdx = -1;
    private String notifyKey = "";
    private boolean handedOff;
    private long handoffAt;
    private long lastActivityAt;

    private final Runnable notifyFocus = new Runnable() {
        @Override
        public void run() {
            if (!notifyKey.isEmpty() && body.isFocused() && !handedOff) listener.onFocus(PREFIX + notifyKey);
        }
    };

    NativeChromeView(Context context, NativeEpisodeRail.Listener listener, NativeHomeImages images) {
        super(context);
        this.listener = listener;
        this.images = images;
        setFocusable(false);
        setClipChildren(false);
        setDescendantFocusability(FOCUS_BLOCK_DESCENDANTS);
        body = new Body(context);
        addView(body, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        setVisibility(GONE);
    }

    // ----- data -----------------------------------------------------------------------

    void setData(JSONObject root) {
        String next = root.toString();
        if (next.equals(sig)) return;
        sig = next;
        View parent = (View) getParent();
        float vw = (float) root.optDouble("vw", 0);
        if (parent != null && vw > 0 && parent.getWidth() > 0) k = parent.getWidth() / vw;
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
        hidden = root.optBoolean("hidden", false);
        dimmed = root.optBoolean("dim", false);
        String held = focusedKey();
        items.clear();
        labels.clear();
        rules.clear();
        ruleColors.clear();
        JSONObject nav = root.optJSONObject("nav");
        navOn = nav != null;
        if (nav != null) {
            boolean wasExpanded = expanded;
            expanded = nav.optBoolean("expanded", false);
            if (expanded && !wasExpanded) startSlide(); else if (!expanded) { if (slideAnim != null) slideAnim.cancel(); slide = 1f; }
            panelColor = nav.optInt("panel", 0) != 0 ? 0xF52B2B2E : 0; // the same grey as the context menus
            rootX = (float) nav.optDouble("x", 0);
            rootY = (float) nav.optDouble("y", 0);
            rootW = (float) nav.optDouble("w", 0);
            rootH = (float) nav.optDouble("h", 0);
            rootRadius = (float) nav.optDouble("r", 28);
            JSONArray arr = nav.optJSONArray("items");
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject o = arr.optJSONObject(i);
                    if (o != null) items.add(parseItem(o));
                }
            }
            JSONArray ls = nav.optJSONArray("labels");
            if (ls != null) {
                for (int i = 0; i < ls.length(); i++) {
                    JSONObject o = ls.optJSONObject(i);
                    if (o == null) continue;
                    Text t = new Text();
                    t.t = o.optString("t");
                    t.x = (float) o.optDouble("x");
                    t.y = (float) o.optDouble("y");
                    t.w = (float) o.optDouble("w");
                    t.h = (float) o.optDouble("h");
                    t.size = (float) o.optDouble("s", 10);
                    t.color = o.optInt("c", Color.WHITE);
                    t.spacing = (float) o.optDouble("sp", 0);
                    labels.add(t);
                }
            }
            JSONArray rs = nav.optJSONArray("rules");
            if (rs != null) {
                for (int i = 0; i < rs.length(); i++) {
                    JSONObject o = rs.optJSONObject(i);
                    if (o == null) continue;
                    rules.add(new float[]{(float) o.optDouble("x"), (float) o.optDouble("y"), (float) o.optDouble("w"), (float) o.optDouble("h")});
                    ruleColors.add(new int[]{o.optInt("c", Color.argb(38, 255, 255, 255))});
                }
            }
        }
        JSONObject clk = root.optJSONObject("clock");
        clockOn = clk != null && !clk.optString("t").isEmpty();
        if (clk != null) {
            clockText = clk.optString("t");
            clkX = (float) clk.optDouble("x");
            clkY = (float) clk.optDouble("y");
            clkW = (float) clk.optDouble("w");
            clkH = (float) clk.optDouble("h");
            clkSize = (float) clk.optDouble("s", 17);
            clkBg = clk.optInt("bg", 0); if (clkBg != 0) clkBg = (clkBg & 0x00FFFFFF) | (((int) ((clkBg >>> 24) * 0.45f)) << 24); // a see-through pill; the text stays as it was
            clkColor = clk.optInt("c", Color.WHITE);
        }
        parseNp(root.optJSONObject("np"));
        if (held != null) {
            if (held.startsWith("np|")) {
                int at = npIndexOf(held);
                npFocus = at;
                if (at < 0) {
                    focusIdx = firstFocusable();
                    handedOff = false;
                }
            } else {
                int at = indexOf(held);
                focusIdx = at >= 0 ? at : firstFocusable();
            }
        }
        updateVisibility();
        body.invalidate();
        handler.removeCallbacks(npTick);
        if (npOn && !npPaused) handler.postDelayed(npTick, 250);
    }

    private void parseNp(JSONObject np) {
        npItems.clear();
        npOn = np != null;
        if (np == null) {
            npFocus = -1;
            return;
        }
        npTitle = np.optString("title");
        npArtist = np.optString("artist");
        npElapsed = np.optString("el");
        npLeft = np.optString("rm");
        npPaused = np.optBoolean("paused", false);
        npProgress = (float) np.optDouble("progress", 0);
        npPosMs = np.optLong("pos", 0);
        npDurMs = np.optLong("dur", 0);
        npStamp = android.os.SystemClock.uptimeMillis();
        npTitleSize = (float) np.optDouble("ts", 14);
        npArtistSize = (float) np.optDouble("as", 12);
        npAx = (float) np.optDouble("ax", 0);
        npAy = (float) np.optDouble("ay", 0);
        npAw = (float) np.optDouble("aw", 0);
        JSONArray arr = np.optJSONArray("items");
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                NpItem it = new NpItem();
                it.key = o.optString("k");
                it.name = o.optString("n");
                it.x = (float) o.optDouble("x");
                it.y = (float) o.optDouble("y");
                it.w = (float) o.optDouble("w");
                it.h = (float) o.optDouble("h");
                npItems.add(it);
            }
        }
        if (npFocus >= npItems.size()) npFocus = npItems.isEmpty() ? -1 : 0;
        String art = np.optString("art");
        if (!art.equals(npBmpUrl)) {
            npBmpUrl = art;
            npBmp = null;
            if (!art.isEmpty()) {
                final String want = art;
                int px = Math.max(64, Math.round(npAw * k * 2));
                images.get(art, px, px, bmp -> {
                    if (bmp == null || !want.equals(npBmpUrl)) return;
                    npBmp = bmp;
                    body.invalidate();
                });
            }
        }
    }

    private int npIndexOf(String key) {
        if (key == null) return -1;
        String kk = key.startsWith(PREFIX) ? key.substring(PREFIX.length()) : key;
        for (int i = 0; i < npItems.size(); i++) if (npItems.get(i).key.equals(kk)) return i;
        return -1;
    }

    private Item parseItem(JSONObject o) {
        Item it = new Item();
        it.key = o.optString("k");
        it.label = o.optString("l");
        it.active = o.optBoolean("a", false);
        it.focusable = o.optBoolean("f", false);
        it.x = (float) o.optDouble("x");
        it.y = (float) o.optDouble("y");
        it.w = (float) o.optDouble("w");
        it.h = (float) o.optDouble("h");
        it.clipTop = (float) o.optDouble("ct", -1);
        it.clipBottom = (float) o.optDouble("cb", -1);
        it.hasLabel = o.optBoolean("hl", false);
        it.labelX = (float) o.optDouble("lx", 0);
        it.labelW = (float) o.optDouble("lw", 0);
        it.labelSize = (float) o.optDouble("ls", 14);
        it.labelColor = o.optInt("lc", Color.WHITE);
        it.avatar = o.optString("av");
        it.initial = o.optString("in");
        it.avX = (float) o.optDouble("avx", 0);
        it.avY = (float) o.optDouble("avy", 0);
        it.avW = (float) o.optDouble("avw", 0);
        JSONArray sh = o.optJSONArray("sh");
        if (sh != null) {
            for (int i = 0; i < sh.length(); i++) {
                JSONObject s = sh.optJSONObject(i);
                if (s == null) continue;
                Shape shape = new Shape();
                JSONArray ds = s.optJSONArray("d");
                int n = ds != null ? ds.length() : 0;
                shape.paths = new Path[n];
                for (int j = 0; j < n; j++) {
                    try {
                        shape.paths[j] = androidx.core.graphics.PathParser.createPathFromPathData(ds.optString(j));
                    } catch (Throwable ignored) {
                        shape.paths[j] = null;
                    }
                }
                shape.x = (float) s.optDouble("x");
                shape.y = (float) s.optDouble("y");
                shape.w = (float) s.optDouble("w");
                shape.h = (float) s.optDouble("h");
                shape.color = s.optInt("c", Color.WHITE);
                shape.stroke = (float) s.optDouble("sw", 2);
                shape.vbSize = (float) s.optDouble("vb", 24);
                it.shapes.add(shape);
            }
        }
        if (!it.avatar.isEmpty()) {
            final String url = it.avatar;
            final Item target = it;
            images.get(url, Math.max(64, Math.round(it.avW * k * 2)), Math.max(64, Math.round(it.avW * k * 2)), bmp -> {
                if (bmp == null) return;
                target.avatarBmp = bmp;
                body.invalidate();
            });
        }
        return it;
    }

    private int indexOf(String key) {
        if (key == null) return -1;
        String kk = key.startsWith(PREFIX) ? key.substring(PREFIX.length()) : key;
        for (int i = 0; i < items.size(); i++) if (items.get(i).key.equals(kk)) return i;
        return -1;
    }

    private int firstFocusable() {
        for (int i = 0; i < items.size(); i++) if (items.get(i).focusable) return i;
        return -1;
    }

    private String focusedKey() {
        if (!body.isFocused()) return null;
        if (npFocus >= 0 && npFocus < npItems.size()) return npItems.get(npFocus).key;
        if (focusIdx < 0 || focusIdx >= items.size()) return null;
        return items.get(focusIdx).key;
    }

    boolean hasKey(String key) {
        return key != null && key.startsWith(PREFIX) && (indexOf(key) >= 0 || npIndexOf(key) >= 0);
    }

    boolean hasFocusInside() {
        return getVisibility() == VISIBLE && body.isFocused();
    }

    private void updateVisibility() {
        boolean any = !hidden && (navOn || clockOn || npOn);
        int want = any ? VISIBLE : GONE;
        if (getVisibility() != want) setVisibility(want);
        setAlpha(dimmed ? 0.3f : 1f);
    }

    void clear() {
        allowFocus(false);
        handler.removeCallbacks(notifyFocus);
        items.clear();
        labels.clear();
        rules.clear();
        ruleColors.clear();
        sig = "";
        navOn = false;
        clockOn = false;
        focusIdx = -1;
        npFocus = -1;
        npOn = false;
        npItems.clear();
        handler.removeCallbacks(npTick);
        setVisibility(GONE);
    }

    // ----- focus + keys ---------------------------------------------------------------

    private void allowFocus(boolean on) {
        setDescendantFocusability(on ? FOCUS_AFTER_DESCENDANTS : FOCUS_BLOCK_DESCENDANTS);
    }

    void focusKey(String key) {
        if (items.isEmpty() && npItems.isEmpty()) return;
        if (android.os.SystemClock.uptimeMillis() - handoffAt < 300) return;
        int np = npIndexOf(key);
        if (np >= 0) {
            handedOff = false;
            npFocus = np;
            allowFocus(true);
            body.requestFocus();
            body.invalidate();
            scheduleNotify();
            return;
        }
        npFocus = -1;
        int at = indexOf(key);
        if (at < 0 || !items.get(at).focusable) at = firstFocusable();
        if (at < 0) return;
        handedOff = false;
        focusIdx = at;
        allowFocus(true);
        body.requestFocus();
        body.invalidate();
        scheduleNotify();
    }

    private void scheduleNotify() {
        String key = focusedKey();
        if (key == null) return;
        notifyKey = key;
        handler.removeCallbacks(notifyFocus);
        handler.postDelayed(notifyFocus, FOCUS_NOTIFY_MS);
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (getVisibility() == VISIBLE && body.isFocused() && handleKey(event)) return true;
        return super.dispatchKeyEvent(event);
    }

    private boolean handleKey(KeyEvent event) {
        int code = event.getKeyCode();
        boolean left = code == KeyEvent.KEYCODE_DPAD_LEFT;
        boolean right = code == KeyEvent.KEYCODE_DPAD_RIGHT;
        boolean up = code == KeyEvent.KEYCODE_DPAD_UP;
        boolean down = code == KeyEvent.KEYCODE_DPAD_DOWN;
        boolean ok = code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_NUMPAD_ENTER;
        boolean menu = code == KeyEvent.KEYCODE_MENU;
        if (!(left || right || up || down || ok || menu)) return false;
        if (npFocus >= 0 && npFocus < npItems.size()) return handleNpKey(event, left, right, down, ok);
        if (focusIdx < 0 || focusIdx >= items.size()) return true;
        if (menu) {
            // The remote's Menu key: same as holding OK (library options for a library row).
            if (event.getAction() == KeyEvent.ACTION_UP) listener.onLongPress(PREFIX + items.get(focusIdx).key);
            return true;
        }
        if (ok) {
            if (event.getAction() == KeyEvent.ACTION_DOWN) {
                if (event.getRepeatCount() == 0) okLong = false;
                else if (!okLong && (event.isLongPress() || event.getEventTime() - event.getDownTime() >= LONG_PRESS_MS)) {
                    // Held: the page shows the row's options (library scan); the release must not open it.
                    okLong = true;
                    listener.onLongPress(PREFIX + items.get(focusIdx).key);
                }
                return true;
            }
            if (okLong) {
                okLong = false;
                return true;
            }
            if (event.getRepeatCount() == 0) listener.onOpen(PREFIX + items.get(focusIdx).key);
            return true;
        }
        if (event.getAction() == KeyEvent.ACTION_UP) return true;
        long now = event.getEventTime();
        if (now - lastActivityAt > 250) {
            lastActivityAt = now;
            listener.onActivity();
        }
        if (left) return true;
        if (right) {
            if (event.getRepeatCount() == 0) {
                handedOff = true;
                handoffAt = android.os.SystemClock.uptimeMillis();
                listener.onHandoff("right", PREFIX + items.get(focusIdx).key);
                allowFocus(false);
                handler.removeCallbacks(notifyFocus);
                body.invalidate();
            }
            return true;
        }
        int step = up ? -1 : 1;
        int i = focusIdx + step;
        while (i >= 0 && i < items.size() && !items.get(i).focusable) i += step;
        if (i >= 0 && i < items.size()) {
            focusIdx = i;
            body.invalidate();
            scheduleNotify();
        }
        return true;
    }

    /** The remote is on the now-playing widget: Left / Right walk its buttons, OK acts, Down returns to the page. */
    private boolean handleNpKey(KeyEvent event, boolean left, boolean right, boolean down, boolean ok) {
        NpItem cur = npItems.get(npFocus);
        if (ok) {
            if (event.getAction() == KeyEvent.ACTION_UP && event.getRepeatCount() == 0) listener.onOpen(PREFIX + cur.key);
            return true;
        }
        if (event.getAction() == KeyEvent.ACTION_UP) return true;
        long now = event.getEventTime();
        if (now - lastActivityAt > 250) {
            lastActivityAt = now;
            listener.onActivity();
        }
        if (left || right) {
            int to = npFocus + (left ? -1 : 1);
            if (to >= 0 && to < npItems.size()) {
                npFocus = to;
                body.invalidate();
                scheduleNotify();
            }
            return true;
        }
        if (down && event.getRepeatCount() == 0) {
            handedOff = true;
            handoffAt = android.os.SystemClock.uptimeMillis();
            listener.onHandoff("down", PREFIX + cur.key);
            npFocus = -1;
            allowFocus(false);
            handler.removeCallbacks(notifyFocus);
            body.invalidate();
        }
        return true;
    }

    // ----- drawing --------------------------------------------------------------------

    private final class Body extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final TextPaint tp = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final RectF box = new RectF();
        private final Path scaled = new Path();
        private final android.graphics.Matrix matrix = new android.graphics.Matrix();

        Body(Context context) {
            super(context);
            setFocusable(true);
            setFocusableInTouchMode(false);
            setDefaultFocusHighlightEnabled(false);
        }

        @Override
        protected void onFocusChanged(boolean gainFocus, int direction, android.graphics.Rect previouslyFocusedRect) {
            super.onFocusChanged(gainFocus, direction, previouslyFocusedRect);
            if (gainFocus && (focusIdx < 0 || focusIdx >= items.size())) focusIdx = firstFocusable();
            invalidate();
            if (gainFocus) scheduleNotify();
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            if (!navOn || hidden) return false;
            float x = e.getX() / k;
            float y = e.getY() / k;
            if (e.getX() / k < rootX || e.getX() / k > rootX + rootW || e.getY() / k < rootY || e.getY() / k > rootY + rootH) return false;
            for (int i = 0; i < items.size(); i++) {
                Item it = items.get(i);
                if (x >= it.x && x <= it.x + it.w && y >= it.y && y <= it.y + it.h) {
                    if (e.getActionMasked() == MotionEvent.ACTION_UP) {
                        focusIdx = it.focusable ? i : focusIdx;
                        handedOff = false;
                        listener.onOpen(PREFIX + it.key);
                    }
                    return true;
                }
            }
            return false;
        }

        private void text(Canvas c, String s, float x, float cy, float size, int weight, int color, float spacing, float maxW, boolean center) {
            tp.setTypeface(NativeHomeView.font(getContext(), weight));
            tp.setTextSize(size * k);
            tp.setColor(color);
            tp.setLetterSpacing(spacing);
            String out = maxW > 0 ? TextUtils.ellipsize(s, tp, maxW, TextUtils.TruncateAt.END).toString() : s;
            float w = tp.measureText(out);
            Paint.FontMetrics fm = tp.getFontMetrics();
            c.drawText(out, center ? x - w / 2f : x, cy - (fm.ascent + fm.descent) / 2f, tp);
        }

        @Override
        protected void onDraw(Canvas c) {
            if (hidden) return;
            if (clockOn) drawClock(c);
            if (npOn) drawNp(c);
            if (!navOn) return;
            boolean held = isFocused();
            boolean sliding = expanded && slide < 1f;
            if (sliding) { c.save(); c.translate(-(1f - slide) * (rootX + rootW + 24f) * k, 0f); }
            // Panel.
            if (panelColor != 0) {
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(panelColor);
                box.set(rootX * k, rootY * k, (rootX + rootW) * k, (rootY + rootH) * k);
                c.drawRoundRect(box, rootRadius * k, rootRadius * k, paint);
            }
            c.save();
            // The web list clips at its box vertically only: icons may overhang sideways (the focus pill).
            c.clipRect(0, rootY * k, getWidth(), (rootY + rootH) * k);
            for (int i = 0; i < rules.size(); i++) {
                float[] r = rules.get(i);
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(ruleColors.get(i)[0]);
                c.drawRect(r[0] * k, r[1] * k, (r[0] + r[2]) * k, (r[1] + Math.max(1f, r[3])) * k, paint);
            }
            for (Text t : labels) {
                text(c, t.t.toUpperCase(), t.x * k, (t.y + t.h / 2f) * k, t.size, 700, t.color, t.spacing, t.w * k + 4f * k, false);
            }
            for (int i = 0; i < items.size(); i++) {
                Item it = items.get(i);
                if (it.clipTop >= 0f) {
                    c.save();
                    c.clipRect(0, it.clipTop * k, getWidth(), it.clipBottom * k);
                    drawItem(c, it, held && i == focusIdx);
                    c.restore();
                } else {
                    drawItem(c, it, held && i == focusIdx);
                }
            }
            c.restore();
            if (sliding) c.restore();
        }

        private void drawItem(Canvas c, Item it, boolean focus) {
            float cy = (it.y + it.h / 2f) * k;
            if (focus) {
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(Color.WHITE);
                box.set(it.x * k, it.y * k, (it.x + it.w) * k, (it.y + it.h) * k);
                float r = Math.min(it.w, it.h) / 2f * k;
                c.drawRoundRect(box, r, r, paint);
            }
            int ink = Color.rgb(17, 17, 20);
            for (Shape s : it.shapes) drawShape(c, s, focus ? ink : s.color);
            if (it.avW > 0) drawAvatar(c, it, focus);
            if (it.hasLabel && !it.label.isEmpty()) {
                int col = focus ? ink : it.labelColor;
                // the web measured labelW in its own font: the app font can run wider, so a label may use the room to the row's right edge
                float room = Math.max(it.labelW + 2f, it.x + it.w - 30f - it.labelX);
                text(c, it.label, it.labelX * k, cy, it.labelSize, 600, col, 0f, room * k, false);
            }
        }

        private void drawShape(Canvas c, Shape s, int color) {
            float sc = Math.min(s.w, s.h) / s.vbSize * k;
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Math.max(1f, s.stroke * sc));
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
            paint.setColor(color);
            for (Path p : s.paths) {
                if (p == null) continue;
                matrix.reset();
                matrix.setScale(sc, sc);
                matrix.postTranslate(s.x * k, s.y * k);
                scaled.reset();
                p.transform(matrix, scaled);
                c.drawPath(scaled, paint);
            }
            paint.setStyle(Paint.Style.FILL);
        }

        private void drawAvatar(Canvas c, Item it, boolean focus) {
            float d = it.avW * k;
            float cx = (it.avX + it.avW / 2f) * k;
            float cy = (it.avY + it.avW / 2f) * k;
            paint.setStyle(Paint.Style.FILL);
            if (it.avatarBmp != null) {
                BitmapShader sh = new BitmapShader(it.avatarBmp, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
                matrix.reset();
                float s = d / Math.min(it.avatarBmp.getWidth(), it.avatarBmp.getHeight());
                matrix.setScale(s, s);
                matrix.postTranslate(cx - it.avatarBmp.getWidth() * s / 2f, cy - it.avatarBmp.getHeight() * s / 2f);
                sh.setLocalMatrix(matrix);
                paint.setShader(sh);
                c.drawCircle(cx, cy, d / 2f, paint);
                paint.setShader(null);
            } else {
                paint.setColor(Color.argb(26, 255, 255, 255));
                c.drawCircle(cx, cy, d / 2f, paint);
                text(c, it.initial, cx, cy, it.avW * 0.55f, 800, focus ? Color.rgb(17, 17, 20) : Color.WHITE, 0f, 0f, true);
            }
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Math.max(1f, k));
            paint.setColor(Color.argb(focus ? 60 : 51, focus ? 0 : 255, focus ? 0 : 255, focus ? 0 : 255));
            c.drawCircle(cx, cy, d / 2f, paint);
            paint.setStyle(Paint.Style.FILL);
        }

        private void drawNp(Canvas c) {
            NpItem card = null;
            for (NpItem it : npItems) if ("open".equals(it.name)) card = it;
            if (card == null) return;
            boolean held = isFocused();
            int ink = Color.rgb(17, 17, 20);
            int pill = Color.argb(117, 0, 0, 0);
            for (int i = 0; i < npItems.size(); i++) {
                NpItem it = npItems.get(i);
                boolean focus = held && i == npFocus;
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(focus ? Color.WHITE : pill);
                box.set(it.x * k, it.y * k, (it.x + it.w) * k, (it.y + it.h) * k);
                float r = Math.min(it.w, it.h) / 2f * k;
                c.drawRoundRect(box, r, r, paint);
                if (!"open".equals(it.name)) {
                    drawNpIcon(c, it, focus ? ink : Color.WHITE);
                }
            }
            {
                float l = Float.MAX_VALUE, t0 = Float.MAX_VALUE, r = 0, bt = 0;
                for (NpItem q : npItems) {
                    l = Math.min(l, q.x); t0 = Math.min(t0, q.y); r = Math.max(r, q.x + q.w); bt = Math.max(bt, q.y + q.h);
                }
                if (r > l) {
                    npDirtyL = (int) ((l - 12) * k); npDirtyT = (int) ((t0 - 12) * k);
                    npDirtyR = (int) ((r + 12) * k); npDirtyB = (int) ((bt + 12) * k);
                }
            }
            boolean cardFocus = held && npFocus >= 0 && npFocus < npItems.size() && "open".equals(npItems.get(npFocus).name);
            // Art.
            float acx = (npAx + npAw / 2f) * k;
            float acy = (npAy + npAw / 2f) * k;
            float ad = npAw * k;
            paint.setStyle(Paint.Style.FILL);
            if (npBmp != null && ad > 0) {
                BitmapShader sh = new BitmapShader(npBmp, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
                matrix.reset();
                float sc = ad / Math.min(npBmp.getWidth(), npBmp.getHeight());
                matrix.setScale(sc, sc);
                matrix.postTranslate(acx - npBmp.getWidth() * sc / 2f, acy - npBmp.getHeight() * sc / 2f);
                sh.setLocalMatrix(matrix);
                paint.setShader(sh);
                c.drawCircle(acx, acy, ad / 2f, paint);
                paint.setShader(null);
            } else if (ad > 0) {
                paint.setColor(Color.argb(40, 255, 255, 255));
                c.drawCircle(acx, acy, ad / 2f, paint);
            }
            // Titles.
            float textX = (npAx + npAw + npAw * 0.26f) * k;
            float rightPad = card.h * 1.0f * k;
            float maxW = (card.x + card.w) * k - textX - rightPad;
            int titleCol = cardFocus ? ink : Color.WHITE;
            int artistCol = cardFocus ? Color.argb(170, 17, 17, 20) : Color.argb(173, 255, 255, 255);
            float cy1 = (card.y + card.h * 0.37f) * k;
            float cy2 = (card.y + card.h * 0.66f) * k;
            if (maxW > 0) {
                text(c, npTitle, textX, cy1, npTitleSize, 700, titleCol, 0f, maxW, false);
                if (!npArtist.isEmpty()) text(c, npArtist, textX, cy2, npArtistSize, 500, artistCol, 0f, maxW, false);
            }
            // Equalizer: three bars that dance while the music plays and rest low when paused.
            float eqW = card.h * 0.34f * k;
            float eqX = (card.x + card.w) * k - card.h * 0.52f * k - eqW / 2f;
            float eqBase = (card.y + card.h * 0.66f) * k;
            float barW = eqW / 5f;
            long t = android.os.SystemClock.uptimeMillis();
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(cardFocus ? ink : accent);
            for (int b = 0; b < 3; b++) {
                float phase = (float) (Math.sin(t / (210.0 + b * 70.0) + b * 1.7) * 0.5 + 0.5);
                float frac = npPaused ? 0.22f : 0.25f + 0.75f * phase;
                float bh = card.h * 0.34f * k * frac;
                float bx = eqX + b * barW * 2f;
                box.set(bx, eqBase - bh, bx + barW, eqBase);
                c.drawRoundRect(box, barW / 2f, barW / 2f, paint);
            }
            // Progress.
            float p = Math.max(0f, Math.min(1f, npProgress / 100f));
            float py = (card.y + card.h) * k - card.h * 0.14f * k;
            float px0 = textX;
            float px1 = (card.x + card.w) * k - card.h * 0.5f * k;
            float ph = Math.max(2f, card.h * 0.045f * k);
            // Playing time is worked out here between the page's updates (it only reports every few seconds).
            if (npDurMs > 0) {
                long pos = npPosMs;
                if (!npPaused) pos += android.os.SystemClock.uptimeMillis() - npStamp;
                pos = Math.max(0, Math.min(npDurMs, pos));
                p = pos / (float) npDurMs;
                npElapsed = clockText(pos);
                npLeft = "-" + clockText(npDurMs - pos);
            }
            // Time played and time left, either end of the bar.
            if (!npElapsed.isEmpty() && !npLeft.isEmpty()) {
                float ts = npArtistSize * 0.82f;
                int tcol = cardFocus ? Color.argb(190, 17, 17, 20) : Color.argb(190, 255, 255, 255);
                tp.setTypeface(NativeHomeView.font(getContext(), 600));
                tp.setTextSize(ts * k);
                float gapPx = card.h * 0.07f * k;
                float lw = tp.measureText(npLeft);
                float ew = tp.measureText(npElapsed);
                text(c, npElapsed, px0, py, ts, 600, tcol, 0f, 0f, false);
                text(c, npLeft, px1 - lw, py, ts, 600, tcol, 0f, 0f, false);
                px0 += ew + gapPx;
                px1 -= lw + gapPx;
            }
            if (px1 > px0) {
                paint.setColor(cardFocus ? Color.argb(50, 0, 0, 0) : Color.argb(46, 255, 255, 255));
                box.set(px0, py - ph / 2f, px1, py + ph / 2f);
                c.drawRoundRect(box, ph / 2f, ph / 2f, paint);
                if (p > 0f) {
                    paint.setColor(cardFocus ? ink : accent);
                    box.set(px0, py - ph / 2f, px0 + (px1 - px0) * p, py + ph / 2f);
                    c.drawRoundRect(box, ph / 2f, ph / 2f, paint);
                }
            }
        }

        private String clockText(long ms) {
            long total = Math.max(0, ms / 1000);
            return (total / 60) + ":" + (total % 60 < 10 ? "0" : "") + (total % 60);
        }

        private void drawNpIcon(Canvas c, NpItem it, int color) {
            float cx = (it.x + it.w / 2f) * k;
            float cy = (it.y + it.h / 2f) * k;
            float u = Math.min(it.w, it.h) * k * 0.15f;
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(color);
            scaled.reset();
            if ("pause".equals(it.name)) {
                if (npPaused) {
                    scaled.moveTo(cx - u * 0.9f, cy - u * 1.3f);
                    scaled.lineTo(cx + u * 1.5f, cy);
                    scaled.lineTo(cx - u * 0.9f, cy + u * 1.3f);
                    scaled.close();
                    c.drawPath(scaled, paint);
                } else {
                    box.set(cx - u * 1.1f, cy - u * 1.3f, cx - u * 0.3f, cy + u * 1.3f);
                    c.drawRoundRect(box, u * 0.2f, u * 0.2f, paint);
                    box.set(cx + u * 0.3f, cy - u * 1.3f, cx + u * 1.1f, cy + u * 1.3f);
                    c.drawRoundRect(box, u * 0.2f, u * 0.2f, paint);
                }
            } else {
                scaled.moveTo(cx - u * 1.2f, cy - u * 1.2f);
                scaled.lineTo(cx + u * 0.5f, cy);
                scaled.lineTo(cx - u * 1.2f, cy + u * 1.2f);
                scaled.close();
                c.drawPath(scaled, paint);
                box.set(cx + u * 0.7f, cy - u * 1.2f, cx + u * 1.3f, cy + u * 1.2f);
                c.drawRoundRect(box, u * 0.15f, u * 0.15f, paint);
            }
        }

        private void drawClock(Canvas c) {
            clockTopPx = clkY * k;
            clockRightPx = getWidth() - (clkX + clkW) * k;
            clockWidthPx = clkW * k;
            clockHeightPx = clkH * k;
            clockTextPx = clkSize * k;
            clockBgColor = clkBg;
            clockTextColor = clkColor;
            clock24 = !clockText.matches("(?i).*\\b[ap]\\.?m\\.?(\\b.*|$)");
            clockKnown = clockWidthPx > 0;
            paint.setStyle(Paint.Style.FILL);
            if (clkBg != 0) {
                paint.setColor(clkBg);
                box.set(clkX * k, clkY * k, (clkX + clkW) * k, (clkY + clkH) * k);
                float r = clkH / 2f * k;
                c.drawRoundRect(box, r, r, paint);
            }
            text(c, clockText, (clkX + clkW / 2f) * k, (clkY + clkH / 2f) * k, clkSize, 500, clkColor, 0f, 0f, true);
        }
    }
}
