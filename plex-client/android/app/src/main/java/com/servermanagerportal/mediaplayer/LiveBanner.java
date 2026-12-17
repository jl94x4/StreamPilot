package com.servermanagerportal.mediaplayer;

import android.app.Activity;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.DateFormat;
import java.util.Date;

/**
 * The cable-TV style channel banner of the Live TV player: a long strip along the bottom with the channel's logo and number,
 * what is on now (with a progress bar and the time left) and what comes next. It shows for a few seconds on a channel change
 * (first as "changing channel", then with the new channel's details) and slides away again.
 */
final class LiveBanner extends View {
    private static final long SHOW_MS = 7000L;
    private static NativeHomeImages images;

    /** What the strip shows; empty fields are left out. */
    static final class Info {
        String number = "", name = "", logo = "";
        String nowTitle = "", nowSub = "", nextTitle = "", laterTitle = "";
        long nowFrom, nowTo, nextFrom, nextTo, laterFrom;
        boolean loading;
        long at;
    }

    private final float u;
    private final TextPaint text = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private Info info = new Info();
    private Bitmap logo;
    private String logoUrl = "";
    private final DateFormat clock;

    private LiveBanner(Context context) {
        super(context);
        u = context.getResources().getDisplayMetrics().widthPixels / 1920f;
        clock = new java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault()); // the guide's 24-hour times
        setTag(LiveBanner.class);
    }

    // ---- showing -------------------------------------------------------------------------------

    /** The banner while a channel change is under way. */
    static void changing(Activity activity, int direction) {
        Info i = new Info();
        i.loading = true;
        i.name = activity.getString(direction > 0 ? R.string.player_channel_up : R.string.player_channel_down);
        show(activity, i, 10_000L);
    }

    static void show(Activity activity, Info info) { show(activity, info, SHOW_MS); }

    static void show(Activity activity, Info info, long hideAfter) {
        if (activity == null || activity.isFinishing()) return;
        activity.runOnUiThread(() -> {
            try {
                ViewGroup root = activity.findViewById(android.R.id.content);
                if (root == null) return;
                LiveBanner b = (LiveBanner) root.findViewWithTag(LiveBanner.class);
                boolean fresh = b == null;
                if (fresh) {
                    b = new LiveBanner(activity);
                    float u = b.u;
                    FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(Math.round(1824 * u), Math.round(176 * u), Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
                    lp.bottomMargin = Math.round(56 * u);
                    root.addView(b, lp);
                    b.setTranslationZ(900f);
                    b.setAlpha(0f);
                    b.setTranslationY(40 * u);
                }
                b.bringToFront();
                b.set(info);
                b.animate().cancel();
                b.animate().alpha(1f).translationY(0f).setDuration(220).start();
                final LiveBanner banner = b;
                b.removeCallbacks(banner.hide);
                b.postDelayed(banner.hide, hideAfter);
            } catch (Throwable ignored) { SpLog.swallowed(ignored); }
        });
    }

    /** Takes the banner away at once (the player closing). */
    static void dismiss(Activity activity) {
        if (activity == null) return;
        try {
            ViewGroup root = activity.findViewById(android.R.id.content);
            View b = root == null ? null : root.findViewWithTag(LiveBanner.class);
            if (b != null) root.removeView(b);
        } catch (Throwable ignored) { SpLog.swallowed(ignored); }
    }

    private final Runnable hide = new Runnable() {
        @Override public void run() {
            animate().alpha(0f).translationY(24 * u).setDuration(260).withEndAction(() -> {
                if (getParent() instanceof ViewGroup) ((ViewGroup) getParent()).removeView(LiveBanner.this);
            }).start();
        }
    };

    /** Builds the banner's details from a channel's `/livetv/nownext` answer; null when it has no channel. */
    static Info infoFrom(JSONObject answer, long nowSec) {
        JSONObject channel = answer == null ? null : answer.optJSONObject("channel");
        if (channel == null) return null;
        Info i = new Info();
        i.at = nowSec;
        i.number = str(channel.opt("number"));
        i.name = str(channel.opt("title"));
        if (i.name.isEmpty()) i.name = str(channel.opt("callSign"));
        i.logo = str(channel.opt("thumb"));
        JSONArray list = answer.optJSONArray("airings");
        JSONObject now = null, next = null, later = null;
        for (int k = 0; list != null && k < list.length(); k++) {
            JSONObject a = list.optJSONObject(k);
            if (a == null) continue;
            long from = a.optLong("liveStartsAt"), to = a.optLong("liveEndsAt");
            if (now == null && from <= nowSec && to > nowSec) now = a;
            else if (now != null && next == null && from >= now.optLong("liveEndsAt") - 1) next = a;
            else if (next != null && later == null && from >= next.optLong("liveEndsAt") - 1) later = a;
            else if (now == null && next == null && from > nowSec) next = a;
        }
        if (now != null) {
            String episode = str(now.opt("episodeTitle"));
            i.nowTitle = episode.isEmpty() ? str(now.opt("title")) : str(now.opt("showTitle"));
            i.nowSub = episode;
            i.nowFrom = now.optLong("liveStartsAt"); i.nowTo = now.optLong("liveEndsAt");
        }
        if (next != null) { i.nextTitle = airTitle(next); i.nextFrom = next.optLong("liveStartsAt"); i.nextTo = next.optLong("liveEndsAt"); }
        if (later != null) { i.laterTitle = airTitle(later); i.laterFrom = later.optLong("liveStartsAt"); }
        return i;
    }

    private static String airTitle(JSONObject a) {
        // a programme with an episode title is shown by its series name; otherwise showTitle is only the channel's name
        return str(a.opt("episodeTitle")).isEmpty() ? str(a.opt("title")) : str(a.opt("showTitle"));
    }

    private static String str(Object o) { return o == null || o == JSONObject.NULL ? "" : String.valueOf(o).trim(); }

    // ---- drawing -------------------------------------------------------------------------------

    private void set(Info next) {
        info = next;
        if (!next.logo.equals(logoUrl)) {
            logoUrl = next.logo;
            logo = null;
            if (!logoUrl.isEmpty()) {
                if (images == null) images = new NativeHomeImages(getContext().getApplicationContext());
                final String url = logoUrl;
                images.get(url, 160, 160, bmp -> { if (bmp != null && url.equals(logoUrl)) { logo = bmp; invalidate(); } });
            }
        }
        invalidate();
    }

    private void label(Canvas c, String s, float x, float y, float size, int weight, int color, float maxW, float spacing) {
        if (s.isEmpty()) return;
        text.setTypeface(NativeFonts.face(getContext(), weight));
        text.setTextSize(size * u);
        text.setColor(color);
        text.setLetterSpacing(spacing);
        CharSequence t = TextUtils.ellipsize(s, text, maxW * u, TextUtils.TruncateAt.END);
        c.drawText(t, 0, t.length(), x * u, y * u, text);
    }

    private String range(long from, long to) {
        return clock.format(new Date(from * 1000)) + " – " + clock.format(new Date(to * 1000));
    }

    @Override
    protected void onDraw(Canvas c) {
        float w = getWidth() / u, h = getHeight() / u;
        rect.set(0, 0, getWidth(), getHeight());
        fill.setStyle(Paint.Style.FILL);
        fill.setColor(Color.argb(244, 12, 15, 22));
        c.drawRoundRect(rect, 30 * u, 30 * u, fill);
        fill.setStyle(Paint.Style.STROKE);
        fill.setStrokeWidth(Math.max(1f, 1.5f * u));
        fill.setColor(Color.argb(30, 255, 255, 255));
        rect.inset(u, u);
        c.drawRoundRect(rect, 30 * u, 30 * u, fill);
        fill.setStyle(Paint.Style.FILL);
        int gold = NativeTheme.gold, white = Color.WHITE, muted = Color.argb(150, 255, 255, 255);

        if (info.loading) {
            label(c, "▲▼", 44, h / 2f + 9, 26, 700, gold, 80, 0f);
            label(c, info.name, 110, h / 2f + 11, 32, 600, white, 900, 0f);
            return;
        }
        // channel: logo, number, name
        float lx = 30, ly = (h - 108) / 2f;
        fill.setColor(Color.argb(20, 255, 255, 255));
        rect.set(lx * u, ly * u, (lx + 108) * u, (ly + 108) * u);
        c.drawRoundRect(rect, 20 * u, 20 * u, fill);
        if (logo != null) {
            float bw = logo.getWidth(), bh = logo.getHeight();
            float sc = Math.min((92 * u) / bw, (92 * u) / bh);
            float dw = bw * sc, dh = bh * sc;
            float ox = rect.left + (rect.width() - dw) / 2f, oy = rect.top + (rect.height() - dh) / 2f;
            android.graphics.Matrix m = new android.graphics.Matrix();
            m.setScale(sc, sc);
            m.postTranslate(ox, oy);
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
            c.drawBitmap(logo, m, p);
        }
        label(c, info.number, 166, h / 2f + 2, 52, 800, gold, 240, 0f);
        label(c, info.name, 166, h / 2f + 38, 21, 500, muted, 240, 0f);
        divider(c, 430, h);

        // now
        float nx = 462, nw = 780;
        label(c, "NOW", nx, 46, 16, 800, gold, 100, 0.18f);
        if (info.nowTitle.isEmpty()) {
            label(c, "No programme information", nx, 98, 30, 600, muted, nw, 0f);
        } else {
            label(c, info.nowTitle, nx, 88, 34, 800, white, nw, 0f);
            if (!info.nowSub.isEmpty()) label(c, info.nowSub, nx, 120, 21, 500, muted, nw, 0f);
            float by = info.nowSub.isEmpty() ? 116 : 146;
            label(c, range(info.nowFrom, info.nowTo), nx, by + 6, 19, 600, white, 220, 0f);
            long nowSec = System.currentTimeMillis() / 1000;
            float pct = info.nowTo > info.nowFrom ? Math.max(0f, Math.min(1f, (nowSec - info.nowFrom) / (float) (info.nowTo - info.nowFrom))) : 0f;
            float bx = nx + 220, bw = 300;
            fill.setColor(Color.argb(40, 255, 255, 255));
            rect.set(bx * u, (by - 6) * u, (bx + bw) * u, (by + 2) * u);
            c.drawRoundRect(rect, 4 * u, 4 * u, fill);
            fill.setColor(gold);
            rect.set(bx * u, (by - 6) * u, (bx + bw * pct) * u, (by + 2) * u);
            c.drawRoundRect(rect, 4 * u, 4 * u, fill);
            long left = Math.max(0, (info.nowTo - nowSec + 59) / 60);
            label(c, left + " min left", bx + bw + 18, by + 6, 19, 500, muted, 160, 0f);
        }
        divider(c, 1262, h);

        // next
        float xx = 1294, xw = w - xx - 30;
        label(c, "NEXT", xx, 46, 16, 800, muted, 100, 0.18f);
        if (info.nextTitle.isEmpty()) {
            label(c, "Nothing listed", xx, 92, 24, 600, muted, xw, 0f);
        } else {
            label(c, info.nextTitle, xx, 86, 28, 700, white, xw, 0f);
            label(c, range(info.nextFrom, info.nextTo), xx, 118, 19, 500, muted, xw, 0f);
            if (!info.laterTitle.isEmpty()) label(c, "Then  " + clock.format(new Date(info.laterFrom * 1000)) + "  " + info.laterTitle, xx, 152, 18, 500, Color.argb(115, 255, 255, 255), xw, 0f);
        }
    }

    private void divider(Canvas c, float x, float h) {
        fill.setColor(Color.argb(28, 255, 255, 255));
        c.drawRect(x * u, 28 * u, (x + 1.5f) * u, (h - 28) * u, fill);
    }
}
