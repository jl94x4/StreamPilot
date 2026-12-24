package com.servermanagerportal.mediaplayer;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.os.Handler;
import android.os.Looper;
import android.text.Layout;
import android.text.StaticLayout;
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
 * Android TV "All libraries" panel (hearts, reorder arrows): the scrim, the panel, its texts and its buttons are
 * drawn from boxes the page measured off its own (invisible) panel. The page stays the source of truth: a focus
 * move is mirrored onto the matching web button and Enter clicks it, so saving and reordering run as before.
 */
final class NativeLibManager extends FrameLayout {
    static final String PREFIX = "lm~";
    private static final long FOCUS_NOTIFY_MS = 70;

    private static final class Shape {
        Path[] paths = new Path[0];
        float x, y, w, h, stroke = 2f, vbSize = 24f;
        int color = Color.WHITE;
        boolean fill;
    }

    private static final class Txt {
        String t = "";
        float x, y, w, h, size, lh, spacing;
        int weight = 400, color = Color.WHITE;
        boolean upper, clip;
    }

    private static final class Line {
        float x, y, w, h;
        int color;
    }

    private static final class Btn {
        String key = "", text = "";
        float x, y, w, h, rad, bw, op = 1f, size, textX, textW;
        int bg, bc, color = Color.WHITE, weight = 700;
        boolean dis, clip;
        List<Shape> shapes = new ArrayList<>();
    }

    private final NativeEpisodeRail.Listener listener;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final List<Txt> texts = new ArrayList<>();
    private final List<Line> lines = new ArrayList<>();
    private final List<Btn> btns = new ArrayList<>();
    private final Body body;

    private String sig = "";
    private float k = 1f;
    private float px, py, pw, ph, pRad, pBw;
    private int pBg, pBc;
    private boolean hasClip;
    private float cx, cy, cw, ch;
    private int focusIdx = -1;
    private String notifyKey = "";
    private long lastActivityAt;
    private boolean shown;

    private final Runnable notifyFocus = new Runnable() {
        @Override
        public void run() {
            if (!notifyKey.isEmpty() && body.isFocused()) listener.onFocus(PREFIX + notifyKey);
        }
    };

    NativeLibManager(Context context, NativeEpisodeRail.Listener listener) {
        super(context);
        this.listener = listener;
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
        JSONObject p = root.optJSONObject("panel");
        if (p != null) {
            px = (float) p.optDouble("x");
            py = (float) p.optDouble("y");
            pw = (float) p.optDouble("w");
            ph = (float) p.optDouble("h");
            pRad = (float) p.optDouble("rad");
            pBg = p.optInt("bg", Color.rgb(11, 16, 24));
            pBc = p.optInt("bc", 0);
            pBw = (float) p.optDouble("bw");
        }
        JSONObject clip = root.optJSONObject("clip");
        hasClip = clip != null;
        if (clip != null) {
            cx = (float) clip.optDouble("x");
            cy = (float) clip.optDouble("y");
            cw = (float) clip.optDouble("w");
            ch = (float) clip.optDouble("h");
        }
        texts.clear();
        JSONArray ts = root.optJSONArray("texts");
        for (int i = 0; ts != null && i < ts.length(); i++) {
            JSONObject o = ts.optJSONObject(i);
            if (o == null) continue;
            Txt t = new Txt();
            t.t = o.optString("t");
            t.x = (float) o.optDouble("x");
            t.y = (float) o.optDouble("y");
            t.w = (float) o.optDouble("w");
            t.h = (float) o.optDouble("h");
            t.size = (float) o.optDouble("s", 16);
            t.lh = (float) o.optDouble("lh", t.size * 1.25f);
            t.weight = o.optInt("wt", 400);
            t.color = o.optInt("c", Color.WHITE);
            t.spacing = (float) o.optDouble("sp", 0);
            t.upper = o.optBoolean("up", false);
            t.clip = o.optBoolean("cl", false);
            texts.add(t);
        }
        lines.clear();
        JSONArray ls = root.optJSONArray("lines");
        for (int i = 0; ls != null && i < ls.length(); i++) {
            JSONObject o = ls.optJSONObject(i);
            if (o == null) continue;
            Line l = new Line();
            l.x = (float) o.optDouble("x");
            l.y = (float) o.optDouble("y");
            l.w = (float) o.optDouble("w");
            l.h = (float) o.optDouble("h");
            l.color = o.optInt("c", 0);
            lines.add(l);
        }
        String keep = focusIdx >= 0 && focusIdx < btns.size() ? btns.get(focusIdx).key : null;
        btns.clear();
        JSONArray bs = root.optJSONArray("btns");
        for (int i = 0; bs != null && i < bs.length(); i++) {
            JSONObject o = bs.optJSONObject(i);
            if (o == null) continue;
            Btn b = new Btn();
            b.key = o.optString("k");
            b.text = o.optString("t");
            b.x = (float) o.optDouble("x");
            b.y = (float) o.optDouble("y");
            b.w = (float) o.optDouble("w");
            b.h = (float) o.optDouble("h");
            b.rad = (float) o.optDouble("rad");
            b.bw = (float) o.optDouble("bw");
            b.op = (float) o.optDouble("op", 1);
            b.bg = o.optInt("bg", 0);
            b.bc = o.optInt("bc", 0);
            b.color = o.optInt("c", Color.WHITE);
            b.weight = o.optInt("wt", 700);
            b.size = (float) o.optDouble("s", 0);
            b.textX = (float) o.optDouble("lx");
            b.textW = (float) o.optDouble("lw");
            b.dis = o.optBoolean("dis", false);
            b.clip = o.optBoolean("cl", false);
            JSONArray sh = o.optJSONArray("sh");
            for (int j = 0; sh != null && j < sh.length(); j++) {
                JSONObject so = sh.optJSONObject(j);
                if (so == null) continue;
                Shape s = new Shape();
                JSONArray ds = so.optJSONArray("d");
                if (ds != null) {
                    s.paths = new Path[ds.length()];
                    for (int q = 0; q < ds.length(); q++) {
                        try {
                            s.paths[q] = androidx.core.graphics.PathParser.createPathFromPathData(ds.optString(q));
                        } catch (Throwable ignored) {
                            s.paths[q] = null;
                        }
                    }
                }
                s.x = (float) so.optDouble("x");
                s.y = (float) so.optDouble("y");
                s.w = (float) so.optDouble("w");
                s.h = (float) so.optDouble("h");
                s.color = so.optInt("c", Color.WHITE);
                s.stroke = (float) so.optDouble("sw", 2);
                s.vbSize = (float) so.optDouble("vb", 24);
                s.fill = so.optBoolean("fill", false);
                b.shapes.add(s);
            }
            btns.add(b);
        }
        if (keep != null) {
            int at = indexOf(keep);
            focusIdx = at >= 0 ? at : (focusIdx < btns.size() ? focusIdx : -1);
        }
        shown = !btns.isEmpty();
        setVisibility(shown ? VISIBLE : GONE);
        body.invalidate();
    }

    void clear() {
        allowFocus(false);
        handler.removeCallbacks(notifyFocus);
        texts.clear();
        lines.clear();
        btns.clear();
        sig = "";
        focusIdx = -1;
        shown = false;
        setVisibility(GONE);
    }

    // ----- focus + keys ---------------------------------------------------------------

    private void allowFocus(boolean on) {
        setDescendantFocusability(on ? FOCUS_AFTER_DESCENDANTS : FOCUS_BLOCK_DESCENDANTS);
    }

    private int indexOf(String key) {
        if (key == null) return -1;
        String kk = key.startsWith(PREFIX) ? key.substring(PREFIX.length()) : key;
        for (int i = 0; i < btns.size(); i++) if (btns.get(i).key.equals(kk)) return i;
        return -1;
    }

    boolean hasKey(String key) {
        return key != null && key.startsWith(PREFIX) && indexOf(key) >= 0;
    }

    boolean hasFocusInside() {
        return getVisibility() == VISIBLE && body.isFocused();
    }

    void focusKey(String key) {
        if (btns.isEmpty()) return;
        int at = indexOf(key);
        if (at < 0 || btns.get(at).dis) at = firstEnabled();
        if (at < 0) return;
        focusIdx = at;
        allowFocus(true);
        body.requestFocus();
        body.invalidate();
        scheduleNotify();
    }

    private int firstEnabled() {
        for (int i = 0; i < btns.size(); i++) if (!btns.get(i).dis) return i;
        return -1;
    }

    private void scheduleNotify() {
        if (focusIdx < 0 || focusIdx >= btns.size()) return;
        notifyKey = btns.get(focusIdx).key;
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
        if (!(left || right || up || down || ok)) return false; // Back goes to the page, which closes the panel
        if (focusIdx < 0 || focusIdx >= btns.size()) {
            // the list changed under the remote: back onto something real, never a press swallowed for good
            if (btns.isEmpty()) return false;
            focusIdx = focusIdx < 0 ? 0 : btns.size() - 1;
            body.invalidate();
            scheduleNotify();
            return true;
        }
        if (ok) {
            if (event.getAction() == KeyEvent.ACTION_UP && event.getRepeatCount() == 0 && !btns.get(focusIdx).dis) {
                listener.onOpen(PREFIX + btns.get(focusIdx).key);
            }
            return true;
        }
        if (event.getAction() == KeyEvent.ACTION_UP) return true;
        long now = event.getEventTime();
        if (now - lastActivityAt > 250) {
            lastActivityAt = now;
            listener.onActivity();
        }
        int i = neighbour(left ? "left" : right ? "right" : up ? "up" : "down");
        if (i >= 0) {
            focusIdx = i;
            body.invalidate();
            scheduleNotify();
        }
        return true;
    }

    /** The enabled button to move to: same row for Left / Right, the nearest row (then nearest column) for Up / Down. */
    private int neighbour(String dir) {
        Btn cur = btns.get(focusIdx);
        float cxm = cur.x + cur.w / 2f;
        float cym = cur.y + cur.h / 2f;
        boolean horiz = dir.equals("left") || dir.equals("right");
        int best = -1;
        float bestScore = Float.MAX_VALUE;
        for (int i = 0; i < btns.size(); i++) {
            if (i == focusIdx) continue;
            Btn t = btns.get(i);
            if (t.dis) continue;
            float tx = t.x + t.w / 2f;
            float ty = t.y + t.h / 2f;
            float score;
            if (horiz) {
                if (Math.abs(ty - cym) > Math.max(cur.h, t.h) * 0.5f) continue;
                float dx = dir.equals("left") ? cxm - tx : tx - cxm;
                if (dx <= 0f) continue;
                score = dx;
            } else {
                float dy = dir.equals("up") ? cym - ty : ty - cym;
                if (dy <= Math.max(cur.h, t.h) * 0.5f) continue;
                score = dy * 1000f + Math.abs(tx - cxm);
            }
            if (score < bestScore) {
                bestScore = score;
                best = i;
            }
        }
        return best;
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
            if (android.os.Build.VERSION.SDK_INT >= 26) setDefaultFocusHighlightEnabled(false);
        }

        @Override
        protected void onFocusChanged(boolean gainFocus, int direction, android.graphics.Rect previouslyFocusedRect) {
            super.onFocusChanged(gainFocus, direction, previouslyFocusedRect);
            if (gainFocus && (focusIdx < 0 || focusIdx >= btns.size() || btns.get(focusIdx).dis)) focusIdx = firstEnabled();
            invalidate();
            if (gainFocus) scheduleNotify();
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            if (!shown) return false;
            float x = e.getX() / k;
            float y = e.getY() / k;
            boolean inPanel = x >= px && x <= px + pw && y >= py && y <= py + ph;
            for (int i = 0; i < btns.size(); i++) {
                Btn t = btns.get(i);
                if (t.dis) continue;
                if (t.clip && hasClip && (y < cy || y > cy + ch)) continue;
                if (x >= t.x && x <= t.x + t.w && y >= t.y && y <= t.y + t.h) {
                    if (e.getActionMasked() == MotionEvent.ACTION_UP) {
                        focusIdx = i;
                        listener.onOpen(PREFIX + t.key);
                    }
                    return true;
                }
            }
            // A tap on the scrim closes the panel, as on the page.
            if (!inPanel && e.getActionMasked() == MotionEvent.ACTION_UP) {
                for (Btn t : btns) {
                    if (t.key.equals("lib-manager-close")) {
                        listener.onOpen(PREFIX + t.key);
                        break;
                    }
                }
            }
            return true;
        }

        private int fade(int color, float op) {
            if (op >= 0.999f) return color;
            return Color.argb(Math.round(Color.alpha(color) * op), Color.red(color), Color.green(color), Color.blue(color));
        }

        private void text(Canvas c, String s, float x, float cyy, float size, int weight, int color, float spacing, float maxW, boolean center) {
            tp.setTypeface(NativeHomeView.font(getContext(), weight));
            tp.setTextSize(size * k);
            tp.setColor(color);
            tp.setLetterSpacing(spacing);
            String out = maxW > 0 ? TextUtils.ellipsize(s, tp, maxW, TextUtils.TruncateAt.END).toString() : s;
            float w = tp.measureText(out);
            Paint.FontMetrics fm = tp.getFontMetrics();
            c.drawText(out, center ? x - w / 2f : x, cyy - (fm.ascent + fm.descent) / 2f - 1f, tp);
        }

        private void drawShape(Canvas c, Shape sh, int color) {
            float sc = Math.min(sh.w, sh.h) / sh.vbSize * k;
            paint.setStyle(sh.fill ? Paint.Style.FILL_AND_STROKE : Paint.Style.STROKE);
            paint.setStrokeWidth(Math.max(1f, sh.stroke * sc));
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
            paint.setColor(color);
            for (Path p : sh.paths) {
                if (p == null) continue;
                matrix.reset();
                matrix.setScale(sc, sc);
                matrix.postTranslate(sh.x * k, sh.y * k);
                scaled.reset();
                p.transform(matrix, scaled);
                c.drawPath(scaled, paint);
            }
            paint.setStyle(Paint.Style.FILL);
        }

        @Override
        protected void onDraw(Canvas c) {
            if (!shown) return;
            // The scrim over the page (the side menu is drawn above this view, so it stays clear of it).
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Color.argb(140, 0, 0, 0));
            c.drawRect(0, 0, getWidth(), getHeight(), paint);
            // The panel.
            box.set(px * k, py * k, (px + pw) * k, (py + ph) * k);
            float r = pRad * k;
            paint.setColor(pBg);
            c.drawRoundRect(box, r, r, paint);
            if (pBw > 0f && Color.alpha(pBc) > 0) {
                float bw = Math.max(1f, pBw * k);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(bw);
                paint.setColor(pBc);
                box.inset(bw / 2f, bw / 2f);
                c.drawRoundRect(box, r, r, paint);
                paint.setStyle(Paint.Style.FILL);
            }
            // Texts.
            for (Txt t : texts) {
                c.save();
                if (t.clip && hasClip) c.clipRect(cx * k, cy * k, (cx + cw) * k, (cy + ch) * k);
                String s = t.upper ? t.t.toUpperCase() : t.t;
                tp.setTypeface(NativeHomeView.font(getContext(), t.weight));
                tp.setTextSize(t.size * k);
                tp.setColor(t.color);
                tp.setLetterSpacing(t.spacing);
                int width = Math.max(1, Math.round((t.w + 2f) * k));
                Paint.FontMetrics tfm = tp.getFontMetrics();
                float natural = tfm.descent - tfm.ascent;
                float extra = Math.max(0f, t.lh * k - natural);
                StaticLayout sl = StaticLayout.Builder.obtain(s, 0, s.length(), tp, width)
                    .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                    .setLineSpacing(extra, 1f)
                    .setIncludePad(false)
                    .build();
                // CSS puts half the extra leading above each line; StaticLayout puts it all below.
                c.translate(t.x * k, t.y * k + extra / 2f - 1f);
                sl.draw(c);
                c.restore();
            }
            // Rules.
            for (Line l : lines) {
                if (Color.alpha(l.color) == 0) continue;
                c.save();
                if (hasClip) c.clipRect(cx * k, cy * k, (cx + cw) * k, (cy + ch) * k);
                paint.setColor(l.color);
                c.drawRect(l.x * k, l.y * k, (l.x + l.w) * k, (l.y + l.h) * k, paint);
                c.restore();
            }
            // Buttons.
            boolean focused = isFocused();
            for (int i = 0; i < btns.size(); i++) {
                Btn t = btns.get(i);
                c.save();
                if (t.clip && hasClip) c.clipRect(cx * k, cy * k, (cx + cw) * k, (cy + ch) * k);
                boolean focus = focused && i == focusIdx && !t.dis;
                float op = t.dis ? t.op : 1f;
                box.set(t.x * k, t.y * k, (t.x + t.w) * k, (t.y + t.h) * k);
                float rr = Math.min(t.rad * k, Math.min(box.width(), box.height()) / 2f);
                if (focus) {
                    paint.setStyle(Paint.Style.FILL);
                    paint.setColor(Color.WHITE);
                    c.drawRoundRect(box, rr, rr, paint);
                } else if (Color.alpha(t.bg) > 0) {
                    paint.setStyle(Paint.Style.FILL);
                    paint.setColor(fade(t.bg, op));
                    c.drawRoundRect(box, rr, rr, paint);
                }
                if (!focus && t.bw > 0f && Color.alpha(t.bc) > 0) {
                    float bw = Math.max(1f, t.bw * k);
                    paint.setStyle(Paint.Style.STROKE);
                    paint.setStrokeWidth(bw);
                    paint.setColor(fade(t.bc, op));
                    box.inset(bw / 2f, bw / 2f);
                    c.drawRoundRect(box, rr, rr, paint);
                    paint.setStyle(Paint.Style.FILL);
                }
                int ink = focus ? Color.rgb(11, 15, 25) : fade(t.color, op);
                for (Shape sh : t.shapes) drawShape(c, sh, focus ? ink : fade(sh.color, op));
                if (!t.text.isEmpty() && t.size > 0f) {
                    text(c, t.text, t.textX * k, (t.y + t.h / 2f) * k, t.size, t.weight, ink, 0f, (t.textW + 3f) * k, false);
                }
                c.restore();
            }
        }
    }
}
