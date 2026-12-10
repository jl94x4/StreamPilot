package com.servermanagerportal.mediaplayer;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.os.SystemClock;
import android.text.TextUtils;
import android.view.View;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Music: time-synced lyrics (Plex's LRC lyrics) under the CD. The line being sung is large and bright, the one
 * before and the next two are dimmed; lines glide up as the song moves on. Polls the player position itself.
 */
final class LyricsView extends View {
    interface Position {
        long ms();
    }

    private static final long POLL_MS = 120;
    private static final long GLIDE_MS = 320;
    private static final Pattern STAMP = Pattern.compile("\\[(\\d{1,2}):(\\d{2})(?:[.:](\\d{1,3}))?]");

    private final List<Long> times = new ArrayList<>();
    private final List<String> lines = new ArrayList<>();
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private Position position;
    private int current = -1;
    private long changedAt;
    private boolean running;

    private final Runnable poll = new Runnable() {
        @Override
        public void run() {
            if (!running) return;
            tick();
            postDelayed(this, POLL_MS);
        }
    };

    LyricsView(Context context) {
        super(context);
        setFocusable(false);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTypeface(NativeHomeView.font(context, 700));
    }

    void setPosition(Position source) {
        position = source;
    }

    /** True when the text had time stamps (only synced lyrics are shown). */
    boolean setLrc(String lrc) {
        times.clear();
        lines.clear();
        current = -1;
        if (lrc != null) {
            List<long[]> order = new ArrayList<>();
            List<String> texts = new ArrayList<>();
            for (String raw : lrc.split("\\r?\\n")) {
                Matcher m = STAMP.matcher(raw);
                List<Long> stamps = new ArrayList<>();
                int end = 0;
                while (m.find()) {
                    long min = Long.parseLong(m.group(1));
                    long sec = Long.parseLong(m.group(2));
                    String frac = m.group(3);
                    long ms = 0;
                    if (frac != null) {
                        ms = Long.parseLong(frac);
                        if (frac.length() == 1) ms *= 100;
                        else if (frac.length() == 2) ms *= 10;
                    }
                    stamps.add(min * 60_000L + sec * 1000L + ms);
                    end = m.end();
                }
                if (stamps.isEmpty()) continue;
                String text = raw.substring(end).trim();
                for (Long at : stamps) {
                    order.add(new long[]{at, texts.size()});
                    texts.add(text);
                }
            }
            Collections.sort(order, (a, b) -> Long.compare(a[0], b[0]));
            for (long[] row : order) {
                times.add(row[0]);
                lines.add(texts.get((int) row[1]));
            }
        }
        boolean any = false;
        for (String line : lines) if (!line.isEmpty()) { any = true; break; }
        if (!any) {
            times.clear();
            lines.clear();
        }
        invalidate();
        return any;
    }

    boolean hasLyrics() {
        return !lines.isEmpty();
    }

    void start() {
        if (running) return;
        running = true;
        removeCallbacks(poll);
        post(poll);
    }

    void stop() {
        running = false;
        removeCallbacks(poll);
    }

    private void tick() {
        if (position == null || times.isEmpty()) return;
        long now = position.ms();
        int at = -1;
        for (int i = 0; i < times.size(); i++) {
            if (times.get(i) <= now + 150) at = i;
            else break;
        }
        if (at != current) {
            current = at;
            changedAt = SystemClock.uptimeMillis();
            postInvalidateOnAnimation();
        }
    }

    private float sp(float v) {
        return v * getResources().getDisplayMetrics().scaledDensity;
    }

    @Override
    protected void onDetachedFromWindow() {
        stop();
        super.onDetachedFromWindow();
    }

    @Override
    protected void onDraw(Canvas c) {
        if (lines.isEmpty()) return;
        float w = getWidth();
        float h = getHeight();
        float cx = w / 2f;
        float big = sp(27);
        float small = sp(18);
        float gap = sp(14);
        float maxW = w * 0.86f;
        float glide = Math.min(1f, (SystemClock.uptimeMillis() - changedAt) / (float) GLIDE_MS);
        float ease = 1f - (1f - glide) * (1f - glide);
        // The rows slide up one line as the current line changes.
        float slide = (1f - ease) * (big + gap);
        float baseY = big * 1.1f + slide;
        // The line being sung, then the next two (the line just sung fades out above as the rows slide up).
        for (int offset = -1; offset <= 2; offset++) {
            if (offset == -1 && ease >= 1f) continue;
            int i = current + offset;
            if (i < 0 || i >= lines.size()) continue;
            String text = lines.get(i);
            if (text.isEmpty()) text = "♪";
            boolean now = offset == 0;
            float size = now ? small + (big - small) * ease : small;
            paint.setTextSize(size);
            int alpha = now ? 255 : offset == -1 ? Math.round(110 * (1f - ease)) : offset == 1 ? 140 : 80;
            paint.setColor(Color.argb(alpha, 255, 255, 255));
            paint.setShadowLayer(sp(6), 0, sp(1), Color.argb(170, 0, 0, 0));
            String shown = TextUtils.ellipsize(text, new android.text.TextPaint(paint), maxW, TextUtils.TruncateAt.END).toString();
            float y = baseY + offset * (big + gap) - (offset > 0 ? (big - small) * 0.6f : 0f);
            c.drawText(shown, cx, y, paint);
        }
        if (glide < 1f) postInvalidateOnAnimation();
    }
}
