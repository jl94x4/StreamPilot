package com.servermanagerportal.mediaplayer;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.Handler;
import android.os.Looper;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * TV Live TV, drawn natively to match the web page (PlayerLiveTv + the smp-live CSS): header with Guide / On Now tabs, the hero
 * (whatever is focused below), the time guide (channel column, ruler, now line, programme cells) or the On now / Up next poster rows.
 * The page keeps the data and the actions; it sends one JSON document and gets keys back:
 * "lt-tab:guide|onnow", "lt-open:<airing>" (guide cell, Up next poster: the airing sheet), "lt-watch:<airing>" (On now poster),
 * "lt-focus:<airing>" (the hero changed; the page looks up a backdrop when there is none).
 * All sizes are the web layout measured at 1920 x 1080 (1 rem = 20 px); the canvas is scaled from that.
 */
final class NativeLiveTvView extends FrameLayout {

    interface Listener {
        void onKey(String key);

        void onActivity();

        /** Left at the left edge: the sidebar. */
        void onEdgeLeft();
    }

    private static final int PAGE_W = 1920;
    private static final int PAGE_H = 1080;
    private static final int PROGRESS = Color.rgb(229, 160, 13);
    private static final int LIVE_RED = Color.rgb(229, 55, 45);

    private final NativeHomeImages images;
    private final Listener listener;
    private final Body body;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Map<String, Bitmap> bitmaps = new HashMap<>();
    private final Set<String> pending = new HashSet<>();
    private final Map<String, Long> failedUrls = new HashMap<>();
    private final Map<String, StaticLayout> layouts = new HashMap<>();
    private final Map<String, TextPaint> paints = new HashMap<>();
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final Path clip = new Path();

    // ---- model -------------------------------------------------------------------------
    private static final class Air {
        String title = "", episode = "", channel = "", summary = "", cast = "", art = "", poster = "", sub = "", name = "";
        List<String> pills = new ArrayList<>();
        boolean isNew;
        long from, to;
        boolean needArt;
    }

    private static final class Cell {
        int a;
        long from, to;
        String time = "";
    }

    private static final class Row {
        String num = "", name = "", logo = "";
        List<Cell> cells = new ArrayList<>();
    }

    private static final class Poster {
        int a;
    }

    private boolean onNowTab;
    private String[] genres = new String[0];
    private String genre = "";
    private int chipIdx;
    private float chipScroll;

    private boolean genreBar() { return !onNowTab && genres.length > 1; }

    private String chipLabel(int i) { return genres[i].isEmpty() ? "All" : genres[i]; }

    private float chipW(int i) { return textWidth(chipLabel(i), 19, 500, 0) + 40f; }

    private float chipX(int i) {
        float x = GUIDE_LEFT;
        for (int k = 0; k < i; k++) x += chipW(k) + 10f;
        return x;
    }
    private String tabId = "guide";
    private String[] tabIds = {"guide", "onnow"};
    private String[] tabLabels = {"Guide", "On Now"};
    private String server = "";
    private String tabGuide = "Guide", tabNow = "On Now", titleText = "Live TV";
    private String sLive = "LIVE", sNow = "NOW", sOnAir = "On now", sUpNext = "Up next", sMinLeft = "{n} min left", sStartsAt = "Starts at {time}", sStarring = "Starring", sNew = "NEW", sEmpty = "";
    private long gStart, gEnd;
    private int plex = NativeTheme.gold;
    private final List<Air> airs = new ArrayList<>();
    private final List<Row> rows = new ArrayList<>();
    private final List<Poster> nowRow = new ArrayList<>();
    private final List<Poster> nextRow = new ArrayList<>();
    private boolean loading;
    private String signature = "";

    // ---- state -------------------------------------------------------------------------
    private int region; // 0 tabs, 1 guide, 2 on-now posters, 3 up-next posters
    private int tabIdx;
    private int rowIdx;
    private int cellIdx;
    private int postIdx;
    private int heroA = -1;
    private int heroArtA = -1;
    private float rowScroll;
    private float pageScroll;
    private long openedAt;
    private long nowSec = System.currentTimeMillis() / 1000;

    NativeLiveTvView(Context context, NativeHomeImages images, Listener listener) {
        super(context);
        this.images = images;
        this.listener = listener;
        setVisibility(GONE);
        setBackgroundColor(NativeTheme.surface);
        setClickable(true);
        body = new Body(context);
        addView(body, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    /** The remote is lost when the focused view goes away (the screensaver closing, a dialog, coming back from the player): take it back. */
    @Override
    public void onWindowFocusChanged(boolean hasWindowFocus) {
        super.onWindowFocusChanged(hasWindowFocus);
        if (hasWindowFocus) ui.postDelayed(this::rescueFocus, 200);
    }

    void rescueFocus() {
        if (getVisibility() != VISIBLE || body.hasFocus()) return;
        View focused = getRootView() == null ? null : getRootView().findFocus();
        if (focused == null || focused.getVisibility() != VISIBLE) body.requestFocus();
    }

    boolean hasFocusInside() {
        return getVisibility() == VISIBLE && body.hasFocus();
    }

    void requestFocusInside() {
        if (getVisibility() == VISIBLE) body.requestFocus();
    }

    void hideLiveTv() {
        setVisibility(GONE);
        signature = "";
        ui.removeCallbacksAndMessages(null);
    }

    /** The page found a wide backdrop for an airing. */
    void setArt(int a, String url) {
        if (a < 0 || a >= airs.size()) return;
        airs.get(a).art = url == null ? "" : url;
        airs.get(a).needArt = false;
        body.invalidate();
    }

    void setData(JSONObject o) {
        String sig = o.toString();
        if (sig.equals(signature)) {
            if (getVisibility() != VISIBLE) show();
            return;
        }
        signature = sig;
        boolean firstShow = getVisibility() != VISIBLE;
        boolean sameTab = !firstShow && tabId.equals(o.optString("tab", "guide"));
        parse(o);
        layouts.clear();
        if (!sameTab) {
            region = 0;
            rowIdx = 0;
            cellIdx = 0;
            postIdx = 0;
            rowScroll = 0;
            pageScroll = 0;
            tabIdx = Math.max(0, java.util.Arrays.asList(tabIds).indexOf(tabId));
            heroA = o.optInt("hero", -1);
            heroArtA = heroA;
        } else {
            clampFocus();
            if (heroA < 0 || heroA >= airs.size()) heroA = o.optInt("hero", -1);
            if (heroArtA < 0 || heroArtA >= airs.size()) heroArtA = heroA;
        }
        if (firstShow) show();
        body.invalidate();
    }

    private void show() {
        openedAt = System.currentTimeMillis();
        setVisibility(VISIBLE);
        body.requestFocus();
        ui.removeCallbacks(tick);
        ui.postDelayed(tick, 30_000);
    }

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (getVisibility() != VISIBLE) return;
            nowSec = System.currentTimeMillis() / 1000;
            layouts.clear();
            body.invalidate();
            ui.postDelayed(this, 30_000);
        }
    };

    private void clampFocus() {
        rowIdx = Math.max(0, Math.min(rowIdx, Math.max(0, rows.size() - 1)));
        if (rowIdx < rows.size()) cellIdx = Math.max(0, Math.min(cellIdx, Math.max(0, rows.get(rowIdx).cells.size() - 1)));
        postIdx = Math.max(0, Math.min(postIdx, Math.max(0, (region == 3 ? nextRow : nowRow).size() - 1)));
        if (region == 1 && rows.isEmpty()) region = 0;
        if (region == 2 && nowRow.isEmpty()) region = 0;
        if (region == 3 && nextRow.isEmpty()) region = 0;
        if (region == 4 && !genreBar()) region = 0;
    }

    private void parse(JSONObject o) {
        thinGuide = o.optBoolean("thin", false);
        JSONArray gl = o.optJSONArray("genres");
        genres = new String[gl == null ? 0 : gl.length()];
        for (int i = 0; i < genres.length; i++) genres[i] = gl.optString(i);
        genre = o.optString("genre", "");
        tabId = o.optString("tab", "guide");
        onNowTab = "onnow".equals(tabId);
        JSONArray tl = o.optJSONArray("tabs");
        if (tl != null && tl.length() > 0) {
            tabIds = new String[tl.length()];
            tabLabels = new String[tl.length()];
            for (int i = 0; i < tl.length(); i++) {
                JSONObject t = tl.optJSONObject(i);
                tabIds[i] = t == null ? "" : t.optString("id");
                tabLabels[i] = t == null ? "" : t.optString("label");
            }
        }
        server = o.optString("server");
        loading = o.optBoolean("loading");
        JSONObject st = o.optJSONObject("strings");
        if (st != null) {
            titleText = st.optString("title", titleText);
            tabGuide = st.optString("guide", tabGuide);
            tabNow = st.optString("onNow", tabNow);
            sLive = st.optString("live", sLive);
            sNow = st.optString("now", sNow);
            sOnAir = st.optString("onAir", sOnAir);
            sUpNext = st.optString("upNext", sUpNext);
            sMinLeft = st.optString("minLeft", sMinLeft);
            sStartsAt = st.optString("startsAt", sStartsAt);
            sStarring = st.optString("starring", sStarring);
            sNew = st.optString("isNew", sNew);
            sEmpty = st.optString("empty", sEmpty);
        }
        String rgb = o.optString("accent", "");
        if (!rgb.isEmpty()) {
            String[] p = rgb.trim().split("[ ,]+");
            if (p.length >= 3) {
                try {
                    plex = Color.rgb(Integer.parseInt(p[0]), Integer.parseInt(p[1]), Integer.parseInt(p[2]));
                } catch (NumberFormatException ignored) {
                    /* keep */
                }
            }
        }
        gStart = o.optLong("start");
        gEnd = o.optLong("end");
        long now = o.optLong("at", 0);
        if (now > 0) nowSec = Math.max(now, nowSec);
        airs.clear();
        JSONArray aa = o.optJSONArray("airs");
        for (int i = 0; aa != null && i < aa.length(); i++) {
            JSONObject j = aa.optJSONObject(i);
            Air a = new Air();
            if (j != null) {
                a.title = j.optString("t");
                a.episode = j.optString("ep");
                a.channel = j.optString("ch");
                a.summary = j.optString("sum");
                a.cast = j.optString("cast");
                a.art = j.optString("art");
                a.poster = j.optString("poster");
                a.sub = j.optString("sub");
                a.name = j.optString("name");
                a.isNew = j.optBoolean("isNew");
                a.from = j.optLong("from");
                a.to = j.optLong("to");
                a.needArt = j.optBoolean("needArt");
                JSONArray pl = j.optJSONArray("pills");
                for (int k = 0; pl != null && k < pl.length(); k++) a.pills.add(pl.optString(k));
            }
            airs.add(a);
        }
        rows.clear();
        JSONArray rr = o.optJSONArray("rows");
        for (int i = 0; rr != null && i < rr.length(); i++) {
            JSONObject j = rr.optJSONObject(i);
            if (j == null) continue;
            Row r = new Row();
            r.num = j.optString("num");
            r.name = j.optString("name");
            r.logo = j.optString("logo");
            JSONArray cc = j.optJSONArray("cells");
            for (int k = 0; cc != null && k < cc.length(); k++) {
                JSONObject c = cc.optJSONObject(k);
                if (c == null) continue;
                Cell cell = new Cell();
                cell.a = c.optInt("a");
                cell.from = c.optLong("from");
                cell.to = c.optLong("to");
                cell.time = c.optString("time");
                r.cells.add(cell);
            }
            rows.add(r);
        }
        fillPosters(o.optJSONArray("now"), nowRow);
        fillPosters(o.optJSONArray("next"), nextRow);
    }

    private void fillPosters(JSONArray a, List<Poster> out) {
        out.clear();
        for (int i = 0; a != null && i < a.length(); i++) {
            Poster p = new Poster();
            p.a = a.optInt(i);
            out.add(p);
        }
    }

    // ---- helpers ------------------------------------------------------------------------
    private static boolean onAir(long from, long to, long now) {
        return from <= now && to > now;
    }

    private static float pct(long v, long a, long b) {
        return Math.max(0f, Math.min(100f, (v - a) / (float) Math.max(1, b - a) * 100f));
    }

    private TextPaint paint(float size, int weight, int color, float ls) {
        String key = size + "|" + weight + "|" + color + "|" + ls;
        TextPaint p = paints.get(key);
        if (p == null) {
            p = new TextPaint(Paint.ANTI_ALIAS_FLAG);
            p.setTextSize(size);
            p.setColor(color);
            p.setTypeface(NativeFonts.face(getContext(), weight));
            p.setLetterSpacing(ls);
            paints.put(key, p);
        }
        return p;
    }

    private StaticLayout layout(String s, float size, int weight, int color, float ls, int width, int maxLines, float lineHeight) {
        String key = s + "|" + size + "|" + weight + "|" + color + "|" + ls + "|" + width + "|" + maxLines + "|" + lineHeight;
        StaticLayout l = layouts.get(key);
        if (l == null) {
            TextPaint p = paint(size, weight, color, ls);
            StaticLayout.Builder b = StaticLayout.Builder.obtain(s, 0, s.length(), p, Math.max(1, width))
                .setAlignment(Layout.Alignment.ALIGN_NORMAL).setIncludePad(false)
                .setMaxLines(Math.max(1, maxLines)).setEllipsize(TextUtils.TruncateAt.END);
            if (lineHeight > 0) { b.setLineSpacing(0, 1); if (android.os.Build.VERSION.SDK_INT >= 28) b.setUseLineSpacingFromFallbacks(false); }
            l = b.build();
            layouts.put(key, l);
        }
        return l;
    }

    /** Draws text whose line box is [lineHeight] tall at (x, y); returns the block height. */
    private float text(Canvas c, String s, float x, float y, float size, int weight, int color, float ls, int width, int maxLines, float lineHeight) {
        if (s == null || s.isEmpty()) return 0;
        StaticLayout l = layout(s, size, weight, color, ls, width, maxLines, 0);
        int lines = l.getLineCount();
        float natural = l.getHeight() / (float) Math.max(1, lines);
        float lh = lineHeight > 0 ? lineHeight : natural;
        c.save();
        // Lines are drawn one at a time so the web's line-height (not the font's) sets the rhythm.
        for (int i = 0; i < lines; i++) {
            float top = y + i * lh + (lh - natural) / 2f;
            c.save();
            c.translate(x, top - l.getLineTop(i));
            c.clipRect(0, l.getLineTop(i), width + 4, l.getLineBottom(i));
            l.draw(c);
            c.restore();
        }
        c.restore();
        return lines * lh;
    }

    private float textWidth(String s, float size, int weight, float ls) {
        return paint(size, weight, Color.WHITE, ls).measureText(s);
    }

    private Bitmap bitmap(String url, int w, int h) {
        if (url == null || url.isEmpty() || (failedUrls.containsKey(url) && System.currentTimeMillis() - failedUrls.get(url) < 20_000)) return null;
        Bitmap b = bitmaps.get(url);
        if (b != null) return b;
        if (pending.add(url)) {
            images.get(url, w, h, bmp -> {
                if (bmp != null) { bitmaps.put(url, bmp); failedUrls.remove(url); }
                else failedUrls.put(url, System.currentTimeMillis());
                pending.remove(url);
                body.invalidate();
            });
        }
        return null;
    }

    private void imageRound(Canvas c, Bitmap b, RectF dst, float radius, float fx, float fy, boolean contain) {
        if (b == null) return;
        float bw = b.getWidth(), bh = b.getHeight();
        float sc = contain ? Math.min(dst.width() / bw, dst.height() / bh) : Math.max(dst.width() / bw, dst.height() / bh);
        float dw = bw * sc, dh = bh * sc;
        float ox = dst.left + (dst.width() - dw) * fx;
        float oy = dst.top + (dst.height() - dh) * fy;
        Matrix m = new Matrix();
        m.setScale(sc, sc);
        m.postTranslate(ox, oy);
        BitmapShader sh = new BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
        sh.setLocalMatrix(m);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        p.setShader(sh);
        if (contain) {
            c.save();
            clip.reset();
            clip.addRoundRect(dst, radius, radius, Path.Direction.CW);
            c.clipPath(clip);
            c.drawRect(ox, oy, ox + dw, oy + dh, p);
            c.restore();
        } else {
            c.drawRoundRect(dst, radius, radius, p);
        }
    }

    private void box(Canvas c, float l, float t, float r, float b, float rad, int color) {
        fill.setStyle(Paint.Style.FILL);
        fill.setShader(null);
        fill.setColor(color);
        rect.set(l, t, r, b);
        c.drawRoundRect(rect, rad, rad, fill);
    }

    private void outline(Canvas c, float l, float t, float r, float b, float rad, float w, int color) {
        fill.setStyle(Paint.Style.STROKE);
        fill.setShader(null);
        fill.setStrokeWidth(w);
        fill.setColor(color);
        rect.set(l + w / 2f, t + w / 2f, r - w / 2f, b - w / 2f);
        c.drawRoundRect(rect, Math.max(0, rad - w / 2f), Math.max(0, rad - w / 2f), fill);
        fill.setStyle(Paint.Style.FILL);
    }

    private static int alpha(int color, float a) {
        return Color.argb(Math.round(a * 255), Color.red(color), Color.green(color), Color.blue(color));
    }

    private String clock(long unix) {
        java.util.Calendar cal = java.util.Calendar.getInstance();
        cal.setTimeInMillis(unix * 1000);
        return String.format(java.util.Locale.US, "%02d:%02d", cal.get(java.util.Calendar.HOUR_OF_DAY), cal.get(java.util.Calendar.MINUTE));
    }

    private int minLeft(Air a) {
        return (int) Math.max(1, Math.round((a.to - nowSec) / 60.0));
    }

    // ---- geometry shared by drawing and focus ---------------------------------------------
    private static final float HEAD_TOP = 55f;
    private static final float HERO_TOP = 168.3f;
    private static final float GUIDE_LEFT = 135f;
    private static final float GUIDE_W = 1755f;
    private static final float CHAN_W = 280f;
    private static final float TRACK_X = 416f;
    private static final float TRACK_W = 1473f;
    private static final float GUIDE_BOTTOM = 1047f;

    // Settings > Home > Streamlined TV guide: a slim hero and short rows, so about ten channels fit instead of five.
    private boolean thinGuide;

    private boolean thin() { return thinGuide && !onNowTab; }

    private float rowH() { return thin() ? 62f : 100f; }

    private float cellH() { return thin() ? 50f : 83f; }

    private float guideTop() { return thin() ? HERO_TOP + 170f + 16f + (genreBar() ? 62f : 0f) : 551.1f; }

    private float rowsTop() { return guideTop() + 57f; }

    private float heroHeight(boolean compact) {
        // with the genre chips there is a row between the hero and the guide, so the hero gives up the room
        if (thin()) return 170f;
        return (compact ? 354.8f : 391f) - (genreBar() ? 62f : 0f);
    }

    // ---- the canvas ------------------------------------------------------------------------
    private final class Body extends View {
        private final float[] last = new float[2];

        Body(Context context) {
            super(context);
            setFocusable(true);
            setFocusableInTouchMode(true);
            if (android.os.Build.VERSION.SDK_INT >= 26) setDefaultFocusHighlightEnabled(false);
        }

        @Override
        protected void onDraw(Canvas c) {
            float sc = getWidth() / (float) PAGE_W;
            c.save();
            c.scale(sc, sc);
            c.clipRect(0, 0, PAGE_W, getHeight() / sc);
            drawPage(c);
            c.restore();
        }

        @Override
        public boolean onKeyDown(int code, KeyEvent e) {
            return NativeLiveTvView.this.key(code, e, true) || super.onKeyDown(code, e);
        }

        @Override
        public boolean onKeyUp(int code, KeyEvent e) {
            return NativeLiveTvView.this.key(code, e, false) || super.onKeyUp(code, e);
        }

        @Override
        protected void onFocusChanged(boolean gained, int direction, android.graphics.Rect previouslyFocusedRect) {
            super.onFocusChanged(gained, direction, previouslyFocusedRect);
            invalidate();
        }
    }

    private void drawPage(Canvas c) {
        boolean compact = !onNowTab;
        float scroll = onNowTab ? pageScroll : 0f;
        c.save();
        c.translate(0, -scroll);
        drawHeader(c);
        if (loading && rows.isEmpty() && airs.isEmpty()) {
            c.restore();
            if (!onNowTab) drawGuide(c);
            return;
        }
        drawHero(c, compact);
        c.restore();
        if (genreBar()) drawChips(c);
        if (onNowTab) {
            c.save();
            c.translate(0, -scroll);
            drawShelves(c);
            c.restore();
        } else {
            drawGuide(c);
        }
    }

    // ---- header ----------------------------------------------------------------------------
    private float tabW(int i) {
        if (tabLabels.length <= 2) return i == 0 ? 106.8f : 125.6f;
        return 54f + tabLabels[i].length() * 10.4f;
    }

    private float pillLeft() {
        float total = 0;
        for (int i = 0; i < tabLabels.length; i++) total += tabW(i) + (i > 0 ? 4f : 0f);
        return 1881.9f - total;
    }

    private float[] tabRect(int i) {
        // [left, top, width, height] of the tab buttons inside the pill (right-aligned, so more tabs grow it leftwards)
        float left = pillLeft();
        for (int k = 0; k < i; k++) left += tabW(k) + 4f;
        return new float[] {left, 78.7f, tabW(i), 54.6f};
    }

    private void drawHeader(Canvas c) {
        text(c, titleText, 135, HEAD_TOP, 46, 800, Color.WHITE, -0.012f, 900, 1, 48.3f);
        if (!server.isEmpty()) text(c, server, 135, 110.3f, 20, 500, alpha(Color.WHITE, 0.55f), 0, 900, 1, 30);
        float pl = pillLeft() - 7f;
        box(c, pl, 71.7f, 1890f, 140.3f, 40, Color.argb(191, 8, 11, 17));
        outline(c, pl, 71.7f, 1890f, 140.3f, 40, 1, alpha(Color.WHITE, 0.1f));
        String[] labels = tabLabels;
        for (int i = 0; i < labels.length; i++) {
            float[] r = tabRect(i);
            boolean on = tabIds[i].equals(tabId);
            boolean focused = region == 0 && tabIdx == i && body.hasFocus();
            // the open tab is a white pill; the focused one gets a gold ring, so a focused open tab is still easy to find
            if (on) box(c, r[0], r[1], r[0] + r[2], r[1] + r[3], 28, Color.WHITE);
            else if (focused) box(c, r[0], r[1], r[0] + r[2], r[1] + r[3], 28, alpha(Color.WHITE, 0.16f));
            if (focused) outline(c, r[0] - 3f, r[1] - 3f, r[0] + r[2] + 3f, r[1] + r[3] + 3f, 31, 3f, plex);
            int color = on ? Color.rgb(11, 11, 13) : focused ? Color.WHITE : alpha(Color.WHITE, 0.78f);
            text(c, labels[i], r[0] + 27, r[1] + (r[3] - 30.6f) / 2f, 20.4f, 500, color, 0, 400, 1, 30.6f);
        }
    }

    private void drawChips(Canvas c) {
        float top = HERO_TOP + heroHeight(true) + 12f, h = 50f;
        c.save();
        c.clipRect(GUIDE_LEFT - 4, top - 4, GUIDE_LEFT + GUIDE_W + 4, top + h + 4);
        c.translate(-chipScroll, 0);
        for (int i = 0; i < genres.length; i++) {
            float l = chipX(i), r = l + chipW(i);
            boolean on = genres[i].equals(genre);
            boolean focused = region == 4 && chipIdx == i && body.hasFocus();
            if (focused) box(c, l, top, r, top + h, 25, Color.WHITE);
            else if (on) box(c, l, top, r, top + h, 25, alpha(plex, 0.22f));
            else box(c, l, top, r, top + h, 25, Color.argb(120, 8, 11, 17));
            if (!focused) outline(c, l, top, r, top + h, 25, 1, on ? alpha(plex, 0.9f) : alpha(Color.WHITE, 0.1f));
            text(c, chipLabel(i), l + 20, top + (h - 28.5f) / 2f, 19, 500, focused ? Color.rgb(11, 11, 13) : on ? Color.WHITE : alpha(Color.WHITE, 0.78f), 0, 400, 1, 28.5f);
        }
        c.restore();
    }

    private void revealChip() {
        float l = chipX(chipIdx), r = l + chipW(chipIdx);
        if (r - chipScroll > GUIDE_LEFT + GUIDE_W) chipScroll = r - (GUIDE_LEFT + GUIDE_W);
        if (l - chipScroll < GUIDE_LEFT) chipScroll = Math.max(0f, l - GUIDE_LEFT);
    }

    private void enterGuide() {
        region = 1;
        rowIdx = 0;
        Row r = rows.get(0);
        int first = 0;
        for (int i = 0; i < r.cells.size(); i++) if (onAir(r.cells.get(i).from, r.cells.get(i).to, nowSec)) { first = i; break; }
        cellIdx = first;
        revealRow();
        focusHeroFor();
    }

    // ---- hero --------------------------------------------------------------------------------
    private void drawHero(Canvas c, boolean compact) {
        float h = heroHeight(compact);
        float l = GUIDE_LEFT, t = HERO_TOP, r = GUIDE_LEFT + GUIDE_W, b = t + h;
        Air a = heroA >= 0 && heroA < airs.size() ? airs.get(heroA) : null;
        Air artAir = heroArtA >= 0 && heroArtA < airs.size() ? airs.get(heroArtA) : a;
        c.save();
        clip.reset();
        rect.set(l, t, r, b);
        clip.addRoundRect(rect, 28, 28, Path.Direction.CW);
        c.clipPath(clip);
        // base gradient 110deg #121722 -> #0b0e14 at 62%
        fill.setShader(new LinearGradient(l, t, r, b, new int[] {Color.rgb(18, 23, 34), Color.rgb(11, 14, 20)}, new float[] {0f, 0.62f}, Shader.TileMode.CLAMP));
        c.drawRect(rect, fill);
        fill.setShader(null);
        if (a == null) {
            c.restore();
            outline(c, l, t, r, b, 28, 1, alpha(Color.WHITE, 0.06f));
            return;
        }
        if (artAir != null && !artAir.art.isEmpty()) {
            Bitmap bm = bitmap(artAir.art, 1755, 400);
            if (bm != null) {
                Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
                p.setAlpha(Math.round(0.6f * 255));
                float sc = Math.max((r - l) / bm.getWidth(), h / bm.getHeight());
                float dw = bm.getWidth() * sc, dh = bm.getHeight() * sc;
                float ox = l + ((r - l) - dw) * 0.7f;
                float oy = t + (h - dh) * 0.15f;
                Matrix m = new Matrix();
                m.setScale(sc, sc);
                m.postTranslate(ox, oy);
                c.drawBitmap(bm, m, p);
            }
        }
        // fade: horizontal then vertical
        fill.setShader(new LinearGradient(l, 0, r, 0, new int[] {Color.rgb(11, 14, 20), Color.argb(240, 11, 14, 20), Color.argb(115, 11, 14, 20), Color.argb(51, 11, 14, 20)}, new float[] {0f, 0.36f, 0.68f, 1f}, Shader.TileMode.CLAMP));
        c.drawRect(rect, fill);
        fill.setShader(new LinearGradient(0, b, 0, t, new int[] {Color.argb(217, 11, 14, 20), Color.argb(0, 11, 14, 20)}, new float[] {0f, 0.55f}, Shader.TileMode.CLAMP));
        c.drawRect(rect, fill);
        fill.setShader(null);

        // poster on the right
        float inH = h - 2;
        float ph = thin() ? inH - 24f : compact ? inH - 48f : inH - 64f;
        float pw = ph * 2f / 3f;
        float px = r - 1 - 48f - pw;
        float py = t + 1 + (inH - ph) / 2f;
        rect.set(px, py + 22, px + pw, py + ph + 22);
        box(c, px - 6, py + 18, px + pw + 6, py + ph + 36, 24, Color.argb(45, 0, 0, 0));
        Bitmap pb = bitmap(a.poster, 320, 480);
        rect.set(px, py, px + pw, py + ph);
        if (pb != null) imageRound(c, pb, new RectF(rect), 19, 0.5f, 0.5f, false);
        else box(c, px, py, px + pw, py + ph, 19, Color.rgb(21, 26, 35));

        // copy, bottom aligned
        boolean thinHero = thin();
        float padX = compact ? 44f : 52f;
        float padB = thinHero ? 20f : compact ? 34f : 40f;
        float gap = compact ? 9f : 12f;
        int copyW = (int) (1008 - 2 * padX);
        boolean live = onAir(a.from, a.to, nowSec);
        List<Object[]> items = new ArrayList<>(); // {type, height}
        items.add(new Object[] {"eyebrow", 28.5f});
        float titleSize = thinHero ? 36f : compact ? 47f : 58f;
        StaticLayout titleL = layout(a.title, titleSize, 800, Color.WHITE, -0.015f, copyW, compact ? 1 : 2, 0);
        float titleLine = titleSize * 1.02f;
        float titleH = titleL.getLineCount() * titleLine;
        items.add(new Object[] {"title", titleH});
        if (!a.episode.isEmpty() && !thinHero) items.add(new Object[] {"episode", 33.6f - 2f});
        if (!a.pills.isEmpty()) items.add(new Object[] {"pills", 37f});
        StaticLayout sumL = a.summary.isEmpty() || thinHero ? null : layout(a.summary, 20.8f, 400, alpha(Color.WHITE, 0.66f), 0, Math.min(920, copyW), 2, 0);
        float sumH = sumL == null ? 0 : sumL.getLineCount() * 29.58f;
        if (sumL != null) items.add(new Object[] {"summary", sumH + 3f});
        if (!a.cast.isEmpty() && !thinHero) items.add(new Object[] {"cast", 28.5f});
        if (live && !thinHero) items.add(new Object[] {"progress", 27.6f + 7f});
        float total = 0;
        for (Object[] it : items) total += (Float) it[1];
        total += gap * (items.size() - 1);
        float y = b - 1 - padB - total;
        float x = l + 1 + padX;
        for (Object[] it : items) {
            String type = (String) it[0];
            float ih = (Float) it[1];
            switch (type) {
                case "eyebrow": {
                    float ex = x;
                    if (live) {
                        float bw = 82.2f;
                        box(c, ex, y + 1, ex + bw, y + 1 + 26.8f, 9, LIVE_RED);
                        fill.setColor(Color.WHITE);
                        c.drawCircle(ex + 12.4f + 4.8f, y + 1 + 13.4f, 4.8f, fill);
                        text(c, sLive.toUpperCase(), ex + 12.4f + 9.6f + 8.4f, y + 1 + (26.8f - 15.6f) / 2f, 15.6f, 700, Color.WHITE, 0.12f, 70, 1, 15.6f);
                        ex += bw + 16f;
                    }
                    String ch = a.channel.toUpperCase();
                    text(c, ch, ex, y, 19, 600, alpha(Color.WHITE, 0.72f), 0.12f, (int) (x + copyW - ex), 1, 28.5f);
                    if (a.isNew) {
                        float cw = textWidth(ch, 19, 600, 0.12f) + 16f;
                        float nx = ex + cw;
                        float nw = textWidth(sNew.toUpperCase(), 14.8f, 800, 0.1f) + 22f;
                        box(c, nx, y + 2, nx + nw, y + 2 + 26, 9, plex);
                        text(c, sNew.toUpperCase(), nx + 11, y + 2 + (26 - 22f) / 2f, 14.8f, 800, Color.rgb(17, 17, 17), 0.1f, (int) nw, 1, 22f);
                    }
                    break;
                }
                case "title":
                    text(c, a.title, x, y, compact ? 47f : 58f, 800, Color.WHITE, -0.015f, copyW, compact ? 1 : 2, titleLine);
                    break;
                case "episode":
                    text(c, a.episode, x, y - 4f, 23.2f, 500, alpha(Color.WHITE, 0.86f), 0, copyW, 1, 33.6f);
                    break;
                case "pills": {
                    float px2 = x;
                    for (int i = 0; i < a.pills.size(); i++) {
                        String s = a.pills.get(i);
                        int wt = i == 0 ? 700 : 500;
                        float w = textWidth(s, 18.5f, wt, 0) + 30f;
                        box(c, px2, y, px2 + w, y + 37, 9, Color.argb(89, 0, 0, 0));
                        outline(c, px2, y, px2 + w, y + 37, 9, 1, alpha(Color.WHITE, i == 0 ? 0.35f : 0.12f));
                        text(c, s, px2 + 14, y + (37 - 27f) / 2f, 18.5f, wt, alpha(Color.WHITE, 0.88f), 0, (int) w, 1, 27f);
                        px2 += w + 10f;
                    }
                    break;
                }
                case "summary":
                    text(c, a.summary, x, y + 3f, 20.8f, 400, alpha(Color.WHITE, 0.66f), 0, Math.min(920, copyW), 2, 29.58f);
                    break;
                case "cast": {
                    float lw = textWidth(sStarring, 19, 600, 0) + 6f;
                    text(c, sStarring, x, y, 19, 600, alpha(Color.WHITE, 0.85f), 0, 300, 1, 28.5f);
                    text(c, a.cast, x + lw, y, 19, 400, alpha(Color.WHITE, 0.62f), 0, (int) (copyW - lw), 1, 28.5f);
                    break;
                }
                case "progress": {
                    float by = y + 7f;
                    box(c, x, by + 10.6f, x + 560, by + 17f, 4, alpha(Color.WHITE, 0.18f));
                    box(c, x, by + 10.6f, x + 560 * pct(nowSec, a.from, a.to) / 100f, by + 17f, 4, PROGRESS);
                    text(c, sMinLeft.replace("{n}", String.valueOf(minLeft(a))), x + 560 + 18, by, 18.4f, 500, alpha(Color.WHITE, 0.75f), 0, 300, 1, 27.6f);
                    break;
                }
                default:
                    break;
            }
            y += ih + gap;
        }
        c.restore();
        outline(c, l, t, r, b, 28, 1, alpha(Color.WHITE, 0.06f));
    }

    // ---- guide -------------------------------------------------------------------------------
    private float rowsViewH() {
        return GUIDE_BOTTOM - rowsTop() - 1;
    }

    private float cellX(long from) {
        return TRACK_X + TRACK_W * pct(Math.max(gStart, from), gStart, gEnd) / 100f;
    }

    private float[] cellRect(int r, int ci) {
        Cell cell = rows.get(r).cells.get(ci);
        long from = Math.max(gStart, cell.from > 0 ? cell.from : gStart);
        long to = Math.min(gEnd, cell.to > 0 ? cell.to : gEnd);
        float left = TRACK_X + TRACK_W * pct(from, gStart, gEnd) / 100f;
        float w = TRACK_W * Math.max(2f, pct(to, gStart, gEnd) - pct(from, gStart, gEnd)) / 100f - 9f;
        float top = rowsTop() + r * rowH() + (thin() ? 6f : 8f) - rowScroll;
        return new float[] {left, top, w, cellH()};
    }

    private void drawGuide(Canvas c) {
        float l = GUIDE_LEFT, t = guideTop(), r = GUIDE_LEFT + GUIDE_W, b = GUIDE_BOTTOM;
        final float rowH = rowH(), rowsTop = rowsTop();
        box(c, l, t, r, b, 24, Color.argb(6, 255, 255, 255));
        c.save();
        clip.reset();
        rect.set(l, t, r, b);
        clip.addRoundRect(rect, 24, 24, Path.Direction.CW);
        c.clipPath(clip);
        // ruler
        box(c, l + 1, t + 1, r - 1, t + 57, 0, Color.argb(153, 8, 11, 17));
        box(c, l + 1, t + 56, r - 1, t + 57, 0, alpha(Color.WHITE, 0.08f));
        boolean nowIn = nowSec >= gStart && nowSec < gEnd;
        if (nowIn) text(c, sNow.toUpperCase(), 136 + 22, t + 1f + (55 - 24f) / 2f, 16, 700, plex, 0.16f, 240, 1, 24f);
        for (long tick = ((gStart + 1799) / 1800) * 1800; tick < gEnd; tick += 1800) {
            float x = cellX(tick);
            box(c, x, t + 1f + 55f / 2f - 14.25f - 18f, x + 1, t + 1f + 55f / 2f + 14.25f + 18f, 0, alpha(Color.WHITE, 0.1f));
            text(c, clock(tick), x + 10, t + 14.3f, 19, 500, alpha(Color.WHITE, 0.7f), 0, 120, 1, 28.5f);
        }
        // rows
        c.save();
        c.clipRect(l + 1, rowsTop, r - 1, b - 1);
        int first = Math.max(0, (int) (rowScroll / rowH));
        int lastRow = Math.min(rows.size() - 1, (int) ((rowScroll + rowsViewH()) / rowH) + 1);
        if (loading && rows.isEmpty()) {
            for (int i = 0; i < 5; i++) {
                float ry = rowsTop + i * rowH;
                box(c, l + 1, ry, l + 1 + CHAN_W - 1, ry + rowH - 1, 0, Color.argb(115, 8, 11, 17));
                box(c, 156, ry + 17.5f, 220, ry + 81.5f, 14, Color.argb(15, 255, 255, 255));
                box(c, TRACK_X, ry + 8, TRACK_X + TRACK_W * 0.62f, ry + 91, 15, Color.argb(15, 255, 255, 255));
            }
        }
        for (int i = first; i <= lastRow; i++) drawRow(c, i);
        // now line
        if (nowIn) {
            float nx = TRACK_X + TRACK_W * pct(nowSec, gStart, gEnd) / 100f - 0.6f;
            box(c, nx - 5, rowsTop, nx + 7, b - 1, 0, alpha(plex, 0.12f));
            box(c, nx, rowsTop, nx + 2, b - 1, 0, plex);
        }
        // focused cell on top
        if (region == 1 && body.hasFocus() && rowIdx < rows.size() && cellIdx < rows.get(rowIdx).cells.size()) drawCell(c, rowIdx, cellIdx, true);
        c.restore();
        c.restore();
        outline(c, l, t, r, b, 24, 1, alpha(Color.WHITE, 0.08f));
        if (rows.isEmpty() && !loading && !sEmpty.isEmpty()) {
            text(c, sEmpty, l + 40, rowsTop + 40, 22, 500, alpha(Color.WHITE, 0.7f), 0, 1600, 2, 30);
        }
    }

    private void drawRow(Canvas c, int i) {
        Row row = rows.get(i);
        float rowH = rowH();
        float ry = rowsTop() + i * rowH - rowScroll;
        box(c, 136, ry, 136 + CHAN_W, ry + rowH - 1, 0, Color.argb(115, 8, 11, 17));
        // logo
        boolean th = thin();
        float ls = th ? 42f : 64f;
        float lx = 156, ly = ry + (rowH - 1 - ls) / 2f;
        box(c, lx, ly, lx + ls, ly + ls, th ? 10 : 14, Color.argb(15, 255, 255, 255));
        Bitmap lb = bitmap(row.logo, 128, 128);
        if (lb != null) imageRound(c, lb, new RectF(lx, ly, lx + ls, ly + ls), th ? 10 : 14, 0.5f, 0.5f, true);
        float tx = th ? 212f : 236f;
        if (th) {
            text(c, row.num, tx, ry + 7f, 17, 700, Color.WHITE, 0, 190, 1, 25);
            text(c, row.name, tx, ry + 31f, 15, 500, alpha(Color.WHITE, 0.6f), 0, 190, 1, 22);
        } else {
            text(c, row.num, tx, ry + 21.8f, 20, 700, Color.WHITE, 0, 160, 1, 30);
            text(c, row.name, tx, ry + 49.8f, 17, 500, alpha(Color.WHITE, 0.6f), 0, 160, 1, 25.5f);
        }
        for (int k = 0; k < row.cells.size(); k++) {
            if (region == 1 && body.hasFocus() && i == rowIdx && k == cellIdx) continue;
            drawCell(c, i, k, false);
        }
        box(c, 136, ry + rowH - 1, 136 + 1753, ry + rowH, 0, alpha(Color.WHITE, 0.05f));
    }

    private void drawCell(Canvas c, int i, int k, boolean focused) {
        Cell cell = rows.get(i).cells.get(k);
        float[] g = cellRect(i, k);
        if (g[0] + g[2] < TRACK_X - 2 || g[0] > 1890) return;
        Air a = cell.a >= 0 && cell.a < airs.size() ? airs.get(cell.a) : new Air();
        boolean live = onAir(cell.from, cell.to, nowSec);
        float l = g[0], t = g[1], r = g[0] + g[2], b = g[1] + g[3];
        int titleColor = Color.WHITE, timeColor = alpha(Color.WHITE, 0.55f);
        if (focused) {
            outline(c, l - 4, t - 4, r + 4, b + 4, 19, 4, Color.rgb(245, 245, 245));
            box(c, l, t, r, b, 15, Color.WHITE);
            titleColor = Color.rgb(11, 11, 13);
            timeColor = alpha(Color.rgb(11, 11, 13), 0.65f);
        } else if (live) {
            box(c, l, t, r, b, 15, alpha(plex, 0.12f));
            outline(c, l, t, r, b, 15, 1, alpha(plex, 0.35f));
        } else {
            box(c, l, t, r, b, 15, Color.argb(15, 255, 255, 255));
            outline(c, l, t, r, b, 15, 1, Color.argb(15, 255, 255, 255));
        }
        c.save();
        clip.reset();
        rect.set(l, t, r, b);
        clip.addRoundRect(rect, 15, 15, Path.Direction.CW);
        c.clipPath(clip);
        boolean th = thin();
        int tw = (int) Math.max(8, g[2] - (th ? 26 : 38));
        // title (up to two lines, 1.12 line height at 20px) centred with the time line; the streamlined guide has one of each
        float tSize = th ? 17f : 20f, tLine = th ? 20f : 24f, sSize = th ? 14f : 16.4f, sLine = th ? 18f : 24.6f;
        int maxLines = th ? 1 : 2;
        StaticLayout tl = layout(a.title, tSize, 500, titleColor, 0, tw, maxLines, 0);
        int lines = tl.getLineCount();
        float titleH = lines * tLine, timeH = sLine, gap = th ? 1f : 3f;
        float top = t + (g[3] - (titleH + gap + timeH)) / 2f;
        float padX = th ? 13f : 19f;
        if (g[2] - 2 * padX > 2) {
        text(c, a.title, l + padX, top - 2f, tSize, 500, titleColor, 0, tw, maxLines, tLine);
        text(c, cell.time, l + padX, top + titleH + gap - 2f, sSize, 500, timeColor, 0, tw, 1, sLine);
        }
        if (live) {
            float pw = (g[2]) * pct(nowSec, cell.from, cell.to) / 100f;
            box(c, l, b - 4, l + pw, b - 1, 0, PROGRESS);
        }
        c.restore();
    }

    // ---- shelves (On Now tab) ---------------------------------------------------------------
    private static final float SHELF1_TOP = 587.3f;
    private static final float POSTER_TOP = 654.3f;
    private float shelf2Top() {
        return nowRow.isEmpty() ? SHELF1_TOP : 1059.7f;
    }

    private float posterX(int i, boolean next) {
        return GUIDE_LEFT + i * ((next ? 172f : 200f) + 26f);
    }

    private void drawShelves(Canvas c) {
        if (nowRow.isEmpty() && !loading) {
            text(c, sEmpty.isEmpty() ? "" : sEmpty, GUIDE_LEFT + 24, SHELF1_TOP + 24, 22, 500, alpha(Color.WHITE, 0.7f), 0, 1600, 2, 30);
            return;
        }
        drawShelf(c, sOnAir, SHELF1_TOP, nowRow, false);
        if (!nextRow.isEmpty()) drawShelf(c, sUpNext, shelf2Top(), nextRow, true);
    }

    private void drawShelf(Canvas c, String title, float top, List<Poster> list, boolean next) {
        text(c, title, GUIDE_LEFT, top, 28, 750, Color.WHITE, 0, 900, 1, 42);
        float py = top + (POSTER_TOP - SHELF1_TOP);
        float w = next ? 172f : 200f;
        float h = w * 1.5f;
        int reg = next ? 3 : 2;
        for (int i = 0; i < list.size(); i++) {
            float x = posterX(i, next);
            if (x - pageScrollX(reg) > 1920 || x + w - pageScrollX(reg) < 0) continue;
            drawPoster(c, list.get(i), x - pageScrollX(reg), py, w, h, next, region == reg && postIdx == i && body.hasFocus());
        }
    }

    private float pageScrollX(int reg) {
        List<Poster> list = reg == 3 ? nextRow : nowRow;
        if (region != reg || list.isEmpty()) return 0f;
        boolean next = reg == 3;
        float x = posterX(postIdx, next);
        float w = next ? 172f : 200f;
        float over = x + w + 60f - 1920f;
        return Math.max(0f, over);
    }

    private void drawPoster(Canvas c, Poster p, float x, float y, float w, float h, boolean next, boolean focused) {
        Air a = p.a >= 0 && p.a < airs.size() ? airs.get(p.a) : new Air();
        boolean live = !next && onAir(a.from, a.to, nowSec);
        c.save();
        if (focused) c.scale(1.07f, 1.07f, x + w / 2f, y + h / 2f);
        // shadow
        box(c, x, y + 12, x + w, y + h + 12, 18, Color.argb(focused ? 70 : 40, 0, 0, 0));
        box(c, x, y, x + w, y + h, 18, Color.rgb(21, 26, 35));
        Bitmap bm = bitmap(a.poster, 320, 480);
        if (bm != null) imageRound(c, bm, new RectF(x, y, x + w, y + h), 18, 0.5f, 0.5f, false);
        else text(c, a.title, x + 20, y + h / 2f - 15, 20, 600, Color.WHITE, 0, (int) (w - 40), 3, 25);
        String chn = a.sub.isEmpty() ? "" : "";
        String num = a.name.isEmpty() ? "" : a.name;
        float badge = 0;
        if (!num.isEmpty()) {
            float bw = Math.max(40f, textWidth(num, 18.4f, 700, 0) + 20f);
            box(c, x + 12, y + 12, x + 12 + bw, y + 12 + 37.2f, 10, Color.argb(184, 0, 0, 0));
            text(c, num, x + 12 + (bw - textWidth(num, 18.4f, 700, 0)) / 2f, y + 12 + 4.8f, 18.4f, 700, Color.WHITE, 0, (int) bw, 1, 27.6f);
        }
        if (live) {
            float bw = 82.2f;
            float bx = x + w - 12 - bw;
            box(c, bx, y + 12, bx + bw, y + 12 + 26.8f, 9, LIVE_RED);
            fill.setColor(Color.WHITE);
            c.drawCircle(bx + 12.4f + 4.8f, y + 12 + 13.4f, 4.8f, fill);
            text(c, sLive.toUpperCase(), bx + 12.4f + 9.6f + 8.4f, y + 12 + (26.8f - 15.6f) / 2f, 15.6f, 700, Color.WHITE, 0.12f, 70, 1, 15.6f);
            float by = y + h - 13 - 6;
            box(c, x + 13, by, x + w - 13, by + 6, 3, alpha(Color.WHITE, 0.28f));
            box(c, x + 13, by, x + 13 + (w - 26) * pct(nowSec, a.from, a.to) / 100f, by + 6, 3, PROGRESS);
        }
        if (focused) outline(c, x - 3, y - 3, x + w + 3, y + h + 3, 21, 3, Color.WHITE);
        c.restore();
        String title = a.title;
        String nameLine = a.sub.isEmpty() ? title : a.sub;
        // On now: channel name; Up next: channel name too (the page sends it as `sub`)
        text(c, a.sub.isEmpty() ? title : a.sub, x, y + h + 9, 20, 600, Color.WHITE, 0, (int) w, 1, 30);
        String time = live ? sMinLeft.replace("{n}", String.valueOf(minLeft(a)))
            : (a.from > 0 ? sStartsAt.replace("{time}", clock(a.from)) : "");
        text(c, time, x, y + h + 9 + 30 + 9 - 7, 17.6f, 500, alpha(Color.WHITE, 0.6f), 0, (int) w, 1, 26.4f);
    }

    // ---- keys ----------------------------------------------------------------------------------
    private boolean key(int code, KeyEvent e, boolean down) {
        boolean left = code == KeyEvent.KEYCODE_DPAD_LEFT, right = code == KeyEvent.KEYCODE_DPAD_RIGHT;
        boolean up = code == KeyEvent.KEYCODE_DPAD_UP, dn = code == KeyEvent.KEYCODE_DPAD_DOWN;
        boolean enter = code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_NUMPAD_ENTER;
        if (!(left || right || up || dn || enter)) return false;
        listener.onActivity();
        if (enter) {
            if (down) {
                // Holding OK on a programme stars its channel (the page tells the free channels from the DVR's).
                if (e.getRepeatCount() == 0) longOk = false;
                else if (!longOk && e.getRepeatCount() >= 1) { longOk = true; favorite(); }
            } else if (longOk) longOk = false;
            else if (System.currentTimeMillis() - openedAt > 600) activate();
            return true;
        }
        if (!down) return true;
        move(left, right, up, dn, e.getRepeatCount());
        body.invalidate();
        return true;
    }

    private boolean longOk;

    private void favorite() {
        int a = -1;
        if (region == 1 && rowIdx < rows.size() && cellIdx < rows.get(rowIdx).cells.size()) a = rows.get(rowIdx).cells.get(cellIdx).a;
        else if (region == 2 && postIdx < nowRow.size()) a = nowRow.get(postIdx).a;
        else if (region == 3 && postIdx < nextRow.size()) a = nextRow.get(postIdx).a;
        if (a >= 0) listener.onKey("lt-fav:" + a);
    }

    private void activate() {
        if (region == 0) {
            listener.onKey("lt-tab:" + tabIds[Math.min(tabIdx, tabIds.length - 1)]);
        } else if (region == 4) {
            if (chipIdx < genres.length) listener.onKey("lt-genre:" + genres[chipIdx]);
        } else if (region == 1) {
            if (rowIdx < rows.size() && cellIdx < rows.get(rowIdx).cells.size()) listener.onKey("lt-open:" + rows.get(rowIdx).cells.get(cellIdx).a);
        } else if (region == 2) {
            if (postIdx < nowRow.size()) listener.onKey("lt-watch:" + nowRow.get(postIdx).a);
        } else if (region == 3) {
            if (postIdx < nextRow.size()) listener.onKey("lt-open:" + nextRow.get(postIdx).a);
        }
    }

    private int cellAt(Row row, long at) {
        for (int i = 0; i < row.cells.size(); i++) {
            Cell c = row.cells.get(i);
            if (c.from <= at && c.to > at) return i;
        }
        for (int i = 0; i < row.cells.size(); i++) if (row.cells.get(i).from >= at) return i;
        return Math.max(0, row.cells.size() - 1);
    }

    private void setHero(int a) {
        if (a < 0 || a >= airs.size() || a == heroA) return;
        heroA = a;
        layouts.clear();
        listener.onKey("lt-focus:" + a);
        ui.removeCallbacks(artSettle);
        ui.postDelayed(artSettle, 180);
    }

    private final Runnable artSettle = new Runnable() {
        @Override
        public void run() {
            heroArtA = heroA;
            body.invalidate();
        }
    };

    private void focusHeroFor() {
        if (region == 1 && rowIdx < rows.size() && cellIdx < rows.get(rowIdx).cells.size()) setHero(rows.get(rowIdx).cells.get(cellIdx).a);
        else if (region == 2 && postIdx < nowRow.size()) setHero(nowRow.get(postIdx).a);
        else if (region == 3 && postIdx < nextRow.size()) setHero(nextRow.get(postIdx).a);
    }

    private void move(boolean left, boolean right, boolean up, boolean dn, int repeat) {
        if (region == 0) {
            if (left) {
                if (tabIdx > 0) tabIdx--;
                else if (repeat == 0) listener.onEdgeLeft();
            } else if (right) {
                if (tabIdx < tabIds.length - 1) tabIdx++;
            } else if (dn) {
                if (genreBar()) {
                    region = 4;
                    chipIdx = Math.max(0, Math.min(chipIdx, genres.length - 1));
                    revealChip();
                } else if (!onNowTab && !rows.isEmpty()) {
                    enterGuide();
                } else if (onNowTab && !nowRow.isEmpty()) {
                    region = 2;
                    postIdx = 0;
                    focusHeroFor();
                }
            }
        } else if (region == 4) {
            if (left) {
                if (chipIdx > 0) chipIdx--;
                else if (repeat == 0) listener.onEdgeLeft();
            } else if (right) {
                if (chipIdx < genres.length - 1) chipIdx++;
            } else if (up) {
                region = 0;
                tabIdx = Math.max(0, java.util.Arrays.asList(tabIds).indexOf(tabId));
            } else if (dn && !rows.isEmpty()) {
                enterGuide();
            }
            revealChip();
        } else if (region == 1) {
            Row row = rows.get(rowIdx);
            if (left) {
                if (cellIdx > 0) cellIdx--;
                else if (repeat == 0) listener.onEdgeLeft();
            } else if (right) {
                if (cellIdx < row.cells.size() - 1) cellIdx++;
            } else if (up || dn) {
                int nr = rowIdx + (up ? -1 : 1);
                if (nr < 0 && genreBar()) {
                    region = 4;
                    chipIdx = Math.max(0, java.util.Arrays.asList(genres).indexOf(genre));
                    revealChip();
                } else if (nr < 0) {
                    region = 0;
                    tabIdx = Math.max(0, java.util.Arrays.asList(tabIds).indexOf(tabId));
                } else if (nr < rows.size()) {
                    Cell cur = row.cells.get(cellIdx);
                    long at = Math.max(gStart, Math.max(Math.max(gStart, cur.from), nowSec));
                    rowIdx = nr;
                    cellIdx = cellAt(rows.get(nr), at);
                    revealRow();
                }
            }
            if (region == 1) focusHeroFor();
        } else {
            List<Poster> list = region == 3 ? nextRow : nowRow;
            if (left) {
                if (postIdx > 0) postIdx--;
                else if (repeat == 0) listener.onEdgeLeft();
            } else if (right) {
                if (postIdx < list.size() - 1) postIdx++;
            } else if (up) {
                if (region == 3 && !nowRow.isEmpty()) {
                    region = 2;
                    postIdx = Math.min(nowRow.size() - 1, (int) Math.round(posterX(postIdx, true) / 226f - GUIDE_LEFT / 226f));
                } else {
                    region = 0;
                    tabIdx = Math.max(0, java.util.Arrays.asList(tabIds).indexOf(tabId));
                }
            } else if (dn) {
                if (region == 2 && !nextRow.isEmpty()) {
                    region = 3;
                    postIdx = Math.min(nextRow.size() - 1, Math.round((posterX(postIdx, false) - GUIDE_LEFT) / 198f));
                }
            }
            if (region >= 2) focusHeroFor();
        }
        if (region == 0) {
            pageScroll = 0;
        } else if (region == 2) {
            pageScroll = 0;
        } else if (region == 3) {
            pageScroll = Math.max(0f, shelf2Top() + 460f - PAGE_H + 60f);
        }
    }

    private void revealRow() {
        float view = rowsViewH();
        float max = Math.max(0f, rows.size() * rowH() - view);
        float target = rowIdx * rowH() - (view - rowH()) / 2f;
        rowScroll = Math.max(0f, Math.min(max, target));
    }
}
