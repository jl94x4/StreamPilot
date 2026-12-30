package com.servermanagerportal.mediaplayer;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.Base64;
import android.util.LruCache;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * A library's Browse grid (poster, watched tick, watch bar, title + year caption), drawn natively behind the
 * page. The page keeps its (invisible) copy of the grid for menus, paging and every action, plus the header
 * (tabs, sort, filters) and the A-Z bar. Every size comes from the page's own layout ({@code layout} in the
 * payload, in the page's layout px, scaled to the screen here), so the cards line up with the web ones.
 * Left / Right / Up / Down walk the grid here; the edges are handed back to the page.
 */
final class NativeBrowseGrid extends FrameLayout {

    interface Listener {
        void onOpen(String key);
        void onLongPress(String key);
        /** The focused card changed (index into the list). */
        void onFocus(String key, int index);
        /** Up from the first row, Right from the last column / card: the page runs the key from that card. */
        void onHandoff(String dir, String key);
        void onEdgeLeft();
        void onActivity();
        void onHoldEnd();
        /** The grid scrolled: {@code y} px (page layout px) the content moved up from its start (header sync). */
        void onScroll(float y);
        /** The grid paged by itself: the raw items (JSON array) of the window it added, so the page can open / menu them by key. */
        void onWindow(String itemsJson);
    }

    /** Where the grid gets its next window from (the Kotlin Plex client); runs on a background thread. Returns the page JSON or null. */
    interface PagerSource {
        String fetch(String libraryKey, String queryJson, String stringsJson, int start, int size, String letter);
    }

    private PagerSource pagerSource;
    private String pagerKey = "";
    private String pagerQuery = "";
    private String pagerStrings = "";
    private int pagerOffset;
    private int pagerTotal;
    private int pagerSize;
    private int pagerLead;
    private boolean pagerBusy;
    private int pagerGen;

    void setPagerSource(PagerSource source) {
        pagerSource = source;
    }

    private boolean paging() {
        return pagerSource != null && !pagerKey.isEmpty();
    }

    private AlphaView alpha;
    private String alphaLetter = "";

    /** The A-Z bar's letter jump: the first window from that letter (key "" = All), replacing the list; the grid puts the remote on the first title of that letter. */
    private void jumpLetter(String key) {
        if (!paging() || pagerBusy) return;
        final String letterKey = key.equals(alphaLetter) ? "" : key; // the same letter again = back to All, as on the page
        final int gen = ++pagerGen;
        final String lib = pagerKey, query = pagerQuery, strings = pagerStrings;
        final int size = 80;
        pagerBusy = true;
        new Thread(() -> {
            String answer = null;
            try {
                answer = pagerSource.fetch(lib, query, strings, 0, size, letterKey);
            } catch (Throwable ignored) { SpLog.swallowed(ignored); }
            final String json = answer;
            handler.post(() -> {
                pagerBusy = false;
                if (json == null || gen != pagerGen) return;
                try {
                    JSONObject root = new JSONObject(json);
                    List<Item> batch = parseItems(new JSONObject().put("items", root.optJSONArray("cards")));
                    if (batch.isEmpty()) return;
                    pagerOffset = Math.max(0, root.optInt("offset", 0));
                    pagerTotal = Math.max(batch.size(), root.optInt("total", batch.size()));
                    alphaLetter = letterKey;
                    int target = 0;
                    if (!letterKey.isEmpty() && alpha != null) {
                        String want = alpha.titleOf(letterKey);
                        for (int i = 0; i < batch.size(); i++) {
                            if (want.equals(com.servermanagerportal.mediaplayer.data.LibraryLetters.INSTANCE.letterOf(batch.get(i).title))) { target = i; break; }
                        }
                    }
                    idx = target;
                    idxKey = batch.get(target).key;
                    lastScrollY = -1f;
                    rv.stopScroll();
                    lm.scrollToPositionWithOffset(0, 0);
                    apply(batch, true);
                    JSONArray raw = root.optJSONArray("items");
                    if (raw != null) listener.onWindow(raw.toString());
                    if (alpha != null) alpha.mark(alpha.titleOf(letterKey.isEmpty() ? "" : letterKey));
                    handler.post(() -> focusIndex(idx, true));
                } catch (Throwable ignored) { SpLog.swallowed(ignored); }
            });
        }, "native-grid-letter").start();
    }

    /** Right from the last column: the A-Z bar, on the letter of this title (the grid keeps its place). */
    private boolean enterAlpha(Item at) {
        if (alpha == null || !alpha.shown()) return false;
        alpha.focusLetter(com.servermanagerportal.mediaplayer.data.LibraryLetters.INSTANCE.letterOf(at.title));
        return true;
    }

    /** The focused card is near an end of what is loaded: fetch the next (or previous) window and add it, no page involved. */
    private void maybePage(int at) {
        if (!paging() || pagerBusy || items.isEmpty()) return;
        int ahead = Math.max(1, pagerLead) * Math.max(1, layout.cols);
        boolean append = at >= items.size() - ahead && pagerOffset + items.size() < pagerTotal;
        boolean prepend = !append && at < ahead && pagerOffset > 0;
        if (!append && !prepend) return;
        final int start = append ? pagerOffset + items.size() : Math.max(0, pagerOffset - pagerSize);
        final int size = append ? pagerSize : Math.max(1, pagerOffset - start);
        final int gen = pagerGen;
        final String key = pagerKey, query = pagerQuery, strings = pagerStrings;
        pagerBusy = true;
        new Thread(() -> {
            String answer = null;
            try {
                answer = pagerSource.fetch(key, query, strings, start, size, "");
            } catch (Throwable ignored) { SpLog.swallowed(ignored); }
            final String json = answer;
            handler.post(() -> {
                pagerBusy = false;
                if (json == null || gen != pagerGen) return;
                try {
                    JSONObject root = new JSONObject(json);
                    JSONObject cardsRoot = new JSONObject().put("items", root.optJSONArray("cards"));
                    List<Item> batch = parseItems(cardsRoot);
                    java.util.HashSet<String> have = new java.util.HashSet<>();
                    for (Item it : items) have.add(it.key);
                    List<Item> fresh = new ArrayList<>();
                    for (Item it : batch) if (have.add(it.key)) fresh.add(it);
                    if (fresh.isEmpty()) {
                        if (!append) pagerOffset = 0; // nothing before this: stop asking
                        else pagerTotal = pagerOffset + items.size();
                        return;
                    }
                    List<Item> next = new ArrayList<>(items.size() + fresh.size());
                    if (append) {
                        next.addAll(items);
                        next.addAll(fresh);
                    } else {
                        next.addAll(fresh);
                        next.addAll(items);
                        pagerOffset = Math.max(0, root.optInt("offset", start));
                    }
                    pagerTotal = Math.max(pagerTotal, root.optInt("total", pagerTotal));
                    apply(next, false);
                    JSONArray raw = root.optJSONArray("items");
                    if (raw != null) listener.onWindow(raw.toString());
                } catch (Throwable ignored) { SpLog.swallowed(ignored); }
            });
        }, "native-grid-pager").start();
    }

    static final class Item {
        String key = "";
        String img = "";
        String title = "";
        String sub = "";
        String note = "";
        float progress;
        boolean watched;
        /** An unwatched episode still of a show with spoiler hiding on: drawn blurred and dimmed. */
        boolean spoiler;
        String tick = "bottom-left";
        /** A person (search): the picture is a circle, as on the cast rows. */
        boolean circle;
        /** Picture height over width for this card (0 = the grid's poster shape): 1 square, 0.5625 for a 16:9 still. */
        float ar;
        /** Header only: how many cards this section shows per row (0 = the grid's columns). */
        int cols;
        /** "poster" (default), "tile" (Studios: tinted backdrop + logo) or "header" (a section title). */
        String type = "poster";
        int tint = Color.rgb(44, 79, 134);
        /** Whitened logo as a data URL; wantLogo with no logo yet draws nothing (no flash of the name). */
        String logo = "";
        boolean wantLogo;
        /** Header: extra space above it (layout px). */
        float top;
    }

    static final class Layout {
        int cols = 8;
        float cardW = 200.7f;
        float colGap = 12.5f;
        float rowGap = 12.5f;
        float posterH = 301f;
        float radius = 6f;
        float padL = 136f;
        float padT = 202f;
        float capTop = 11f;
        float capLeft = 0f;
        /** Names and captions centred under the poster (a library's Browse grid). */
        boolean centerCaps;
        int capMode; // 0 names shown, 1 hidden, 2 shown only on the focused poster
        float titleSize = 17f;
        float titleLine = 21.25f;
        float subSize = 14f;
        float subLine = 25f;
        float subTop = 2.5f;
        float bottomPad = 160f;
        boolean square;
        /** Studios: tiles and section headers instead of posters and captions. */
        boolean tile;
        float headH = 60f;
        float headRowH = 40f;
        float headSize = 29f;
        float nameSize = 19f;
    }

    private static final float FOCUS_SCALE = 1.042f;
    private static final int RING_WHITE = Color.rgb(245, 245, 245);

    private final Listener listener;
    private final NativeHomeImages images;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final RecyclerView rv;
    private final GridLayoutManager lm;
    private final Adapter adapter = new Adapter();
    private final Typeface face;

    private List<Item> items = new ArrayList<>();
    private Layout layout = new Layout();
    private float k = 1f; // page layout px -> screen px
    private float parent0() { View p = (View) getParent(); return p != null ? p.getWidth() : 0; }
    private int idx;
    private String idxKey = "";
    private long lastActivityAt;
    private boolean holdPending;
    private long lastReportedScrollAt;
    private float lastScrollY = -1f;
    private int lastPadT;
    private boolean inputBlocked;
    private final Runnable holdTimeout = this::finishHold;

    NativeBrowseGrid(Context context, NativeHomeImages images, Listener listener) {
        super(context);
        this.images = images;
        this.listener = listener;
        this.face = loadFace(context);
        setVisibility(GONE);
        setFocusable(false);

        rv = new RecyclerView(context) {
            @Override
            protected void dispatchDraw(Canvas canvas) {
                NativeGarlandView.scrolled(this, lastScrollY > 0f);
                super.dispatchDraw(canvas);
            }
        };
        lm = new GridLayoutManager(context, 8) {
            @Override
            public boolean requestChildRectangleOnScreen(@NonNull RecyclerView parent, @NonNull View child,
                                                         @NonNull Rect rect, boolean immediate, boolean focusedChildVisible) {
                return false; // scrolled by hand (see ensureVisible)
            }
        };
        lm.setSpanSizeLookup(new GridLayoutManager.SpanSizeLookup() {
            @Override
            public int getSpanSize(int position) {
                return isHeader(position) ? spanTotal() : layout.tile ? spanTotal() / colsAt(position) : 1;
            }
        });
        rv.setLayoutManager(lm);
        rv.setItemAnimator(null);
        rv.setHasFixedSize(false);
        rv.setItemViewCacheSize(8);
        rv.setOverScrollMode(View.OVER_SCROLL_NEVER);
        rv.setClipToPadding(false);
        rv.setClipChildren(false);
        rv.setAdapter(adapter);
        rv.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView r, int dx, int dy) {
                reportScroll();
            }
        });
        addView(rv, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        titleView = new TitleView(context);
        titleView.setVisibility(GONE);
        addView(titleView, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        statusView = new StatusView(context);
        statusView.setVisibility(GONE);
        addView(statusView, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        alpha = new AlphaView(context);
        alpha.setVisibility(GONE);
        addView(alpha, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        skeletonView = new SkeletonView(context);
        skeletonView.setVisibility(GONE);
        addView(skeletonView, 1, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    /** The A-Z bar (sort by Title): All, #, A-Z down the right edge. One focusable view; the focused letter is a white pill. */
    private final class AlphaView extends View {
        private final List<String> keys = new ArrayList<>();
        private final List<String> titles = new ArrayList<>();
        private final android.graphics.Paint fill = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.text.TextPaint text = new android.text.TextPaint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.RectF pill = new android.graphics.RectF();
        private float cx, top, pitch, bw, bh, size, kk = 1f;
        private int cur = -1;
        private String marked = "";

        AlphaView(Context context) {
            super(context);
            setFocusable(true);
            setFocusableInTouchMode(false);
            if (android.os.Build.VERSION.SDK_INT >= 26) setDefaultFocusHighlightEnabled(false);
            text.setTypeface(face);
            text.setTextAlign(android.graphics.Paint.Align.CENTER);
        }

        boolean shown() {
            return getVisibility() == VISIBLE && !keys.isEmpty();
        }

        void bind(JSONObject a, float scale) {
            keys.clear();
            titles.clear();
            if (a == null) {
                setVisibility(GONE);
                return;
            }
            kk = scale > 0 ? scale : kk;
            cx = (float) a.optDouble("cx", 0);
            top = (float) a.optDouble("top", 0);
            pitch = (float) a.optDouble("pitch", 18);
            bw = (float) a.optDouble("w", 19);
            bh = (float) a.optDouble("h", 13.5);
            size = (float) a.optDouble("size", 9);
            JSONArray rows = a.optJSONArray("letters");
            if (rows != null) {
                for (int i = 0; i < rows.length(); i++) {
                    JSONObject r = rows.optJSONObject(i);
                    if (r == null) continue;
                    keys.add(r.optString("key"));
                    titles.add(r.optString("title"));
                }
            }
            setVisibility(keys.isEmpty() ? GONE : VISIBLE);
            if (cur >= keys.size()) cur = keys.size() - 1;
            invalidate();
        }

        /** The bar's title ("A", "#", "All") for a key; "" key = All. */
        String titleOf(String key) {
            if (key.isEmpty()) return "";
            int i = keys.indexOf(key);
            return i >= 0 ? titles.get(i).toUpperCase() : key.toUpperCase();
        }

        void mark(String title) {
            marked = title == null ? "" : title;
        }

        void focusLetter(String title) {
            int at = -1;
            for (int i = 1; i < titles.size(); i++) if (titles.get(i).equalsIgnoreCase(title)) { at = i; break; }
            cur = at >= 0 ? at : Math.min(1, keys.size() - 1);
            requestFocus();
            invalidate();
        }

        @Override
        protected void onFocusChanged(boolean gained, int direction, android.graphics.Rect previously) {
            super.onFocusChanged(gained, direction, previously);
            invalidate();
        }

        boolean handleKey(KeyEvent event) {
            int code = event.getKeyCode();
            boolean confirm = code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER
                || code == KeyEvent.KEYCODE_NUMPAD_ENTER || code == KeyEvent.KEYCODE_BUTTON_A;
            boolean up = code == KeyEvent.KEYCODE_DPAD_UP, down = code == KeyEvent.KEYCODE_DPAD_DOWN;
            boolean left = code == KeyEvent.KEYCODE_DPAD_LEFT, right = code == KeyEvent.KEYCODE_DPAD_RIGHT;
            if (!(confirm || up || down || left || right)) return false;
            if (event.getAction() != KeyEvent.ACTION_DOWN) return true;
            if (event.getEventTime() - lastActivityAt > 250) {
                lastActivityAt = event.getEventTime();
                listener.onActivity();
            }
            if (right) return true;
            if (left) {
                focusIndex(Math.min(idx, items.size() - 1), true);
                return true;
            }
            if (confirm) {
                if (event.getRepeatCount() == 0 && cur >= 0 && cur < keys.size()) jumpLetter(cur == 0 ? "" : keys.get(cur));
                return true;
            }
            cur = Math.max(0, Math.min(keys.size() - 1, cur + (down ? 1 : -1)));
            invalidate();
            return true;
        }

        @Override
        protected void onDraw(Canvas canvas) {
            if (keys.isEmpty()) return;
            float sz = size * kk;
            text.setTextSize(sz);
            boolean focused = hasFocus();
            for (int i = 0; i < titles.size(); i++) {
                float mid = (top + i * pitch + bh / 2f) * kk;
                boolean on = focused && i == cur;
                if (on) {
                    float w = bw * kk * 1.08f, h = bh * kk * 1.08f;
                    pill.set(cx * kk - w / 2f, mid - h / 2f, cx * kk + w / 2f, mid + h / 2f);
                    fill.setColor(Color.WHITE);
                    canvas.drawRoundRect(pill, 3.6f * kk, 3.6f * kk, fill);
                }
                text.setColor(on ? Color.rgb(24, 24, 27) : Color.rgb(244, 244, 245));
                canvas.drawText(titles.get(i), cx * kk, mid - (text.descent() + text.ascent()) / 2f, text);
            }
        }
    }

    private final SkeletonView skeletonView;

    /**
     * The loading placeholder: grey poster boxes with two caption bars in the grid's own positions (payload
     * {@code skeleton}: count, row pitch, colour, radius, bars). The web page's skeleton shimmers; this one is still.
     */
    private final class SkeletonView extends View {
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private JSONObject o;

        SkeletonView(Context context) {
            super(context);
            setFocusable(false);
        }

        void bind(JSONObject skeleton) {
            o = skeleton;
            setVisibility(skeleton == null ? GONE : VISIBLE);
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            if (o == null) return;
            int count = o.optInt("count", 0);
            float pitch = (float) o.optDouble("pitch", layout.posterH + 26f) * k;
            float radius = (float) o.optDouble("radius", 6) * k;
            try {
                fill.setColor(Color.parseColor(o.optString("color", "#1A1D23")));
            } catch (Throwable t) {
                fill.setColor(Color.rgb(26, 29, 35));
            }
            JSONArray bars = o.optJSONArray("bars");
            for (int i = 0; i < count; i++) {
                int col = i % Math.max(1, layout.cols);
                int row = i / Math.max(1, layout.cols);
                float x = (layout.padL + col * (layout.cardW + layout.colGap)) * k;
                float y = layout.padT * k + row * pitch;
                float w = (float) o.optDouble("pw", layout.cardW) * k;
                float h = (float) o.optDouble("ph", layout.posterH) * k;
                if (y > getHeight()) break;
                canvas.drawRoundRect(x, y, x + w, y + h, radius, radius, fill);
                for (int b = 0; bars != null && b < bars.length(); b++) {
                    JSONObject bar = bars.optJSONObject(b);
                    if (bar == null) continue;
                    float by = y + h + (float) bar.optDouble("top", 0) * k;
                    float br = (float) bar.optDouble("radius", 1.5) * k;
                    canvas.drawRoundRect(x, by, x + (float) bar.optDouble("w", 0) * k, by + (float) bar.optDouble("h", 0) * k, br, br, fill);
                }
            }
        }
    }

    private final StatusView statusView;
    private boolean hasExtras;

    /**
     * An empty or failed screen: a centred message and (failed) a Retry button, in the page's layout units. The
     * numbers come from the payload ({@code status}); the Back button is hidden on a TV, so there is none here.
     */
    private final class StatusView extends View {
        private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private JSONObject o;

        StatusView(Context context) {
            super(context);
            setFocusable(false);
            text.setTypeface(NativeHomeView.font(context, 700));
        }

        void bind(JSONObject status) {
            o = status;
            boolean button = status != null && status.optJSONObject("button") != null;
            setFocusable(button);
            setFocusableInTouchMode(button);
            setVisibility(status == null ? GONE : VISIBLE);
            invalidate();
        }

        boolean hasButton() {
            return o != null && o.optJSONObject("button") != null;
        }

        @Override
        protected void onFocusChanged(boolean gainFocus, int direction, Rect previouslyFocusedRect) {
            super.onFocusChanged(gainFocus, direction, previouslyFocusedRect);
            invalidate();
        }

        @Override
        public boolean onKeyUp(int keyCode, KeyEvent event) {
            if (hasButton() && (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER
                || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER || keyCode == KeyEvent.KEYCODE_BUTTON_A)) {
                listener.onOpen("__retry");
                return true;
            }
            return super.onKeyUp(keyCode, event);
        }

        /** Greedy word wrap to {@code maxW} px (the web's {@code max-w-lg} block, text centred). */
        private List<String> wrap(String message, float maxW) {
            List<String> lines = new ArrayList<>();
            StringBuilder cur = new StringBuilder();
            for (String word : message.split("[ \t\n]+")) {
                if (word.isEmpty()) continue;
                String next = cur.length() == 0 ? word : cur + " " + word;
                if (cur.length() > 0 && text.measureText(next) > maxW) {
                    lines.add(cur.toString());
                    cur = new StringBuilder(word);
                } else {
                    cur = new StringBuilder(next);
                }
            }
            if (cur.length() > 0) lines.add(cur.toString());
            if (lines.isEmpty()) lines.add("");
            return lines;
        }

        @Override
        protected void onDraw(Canvas canvas) {
            if (o == null) return;
            float cx = (float) (o.optDouble("x", 0) + o.optDouble("w", 0) / 2.0) * k;
            JSONObject box = o.optJSONObject("box");
            if (box != null) {
                // The plain bordered message box of a headed screen's empty state.
                float left = (float) o.optDouble("x", 0) * k, right = left + (float) o.optDouble("w", 0) * k;
                float top0 = (float) o.optDouble("panelY", 0) * k, bottom = top0 + (float) o.optDouble("panelH", 0) * k;
                left = Math.round(left); right = Math.round(right); top0 = Math.round(top0); bottom = Math.round(bottom); // the web snaps its border to whole pixels
                float rad = (float) box.optDouble("radius", 6.75) * k, bw0 = Math.max(1f, Math.round((float) box.optDouble("border", 0.5) * k));
                try {
                    fill.setStyle(Paint.Style.FILL);
                    fill.setColor(Color.parseColor(box.optString("fill", "#08FFFFFF")));
                    canvas.drawRoundRect(left, top0, right, bottom, rad, rad, fill);
                    fill.setStyle(Paint.Style.STROKE);
                    fill.setStrokeWidth(bw0);
                    fill.setColor(Color.parseColor(box.optString("borderColor", "#30363D")));
                    canvas.drawRoundRect(left + bw0 / 2f, top0 + bw0 / 2f, right - bw0 / 2f, bottom - bw0 / 2f, rad, rad, fill);
                } catch (Throwable ignored) { SpLog.swallowed(ignored); }
                fill.setStyle(Paint.Style.FILL);
            }
            text.setColor(box != null ? Color.parseColor(box.optString("textColor", "#CCFFFFFF")) : Color.WHITE);
            text.setTextSize((float) o.optDouble("titleSize", 11.25) * k);
            text.setTextAlign(Paint.Align.CENTER);
            float line = (float) o.optDouble("titleLine", 15.75) * k;
            List<String> lines = wrap(o.optString("title"), (float) o.optDouble("maxW", 256) * k);
            JSONObject b = o.optJSONObject("button");
            float gap = b != null ? (float) b.optDouble("gap", 9) * k : (float) o.optDouble("extra", 0) * k;
            float bh = b != null ? (float) b.optDouble("h", 22.5) * k : 0f;
            float total = lines.size() * line + gap + bh;
            float top = (float) o.optDouble("panelY", 0) * k + ((float) o.optDouble("panelH", 0) * k - total) / 2f;
            Paint.FontMetrics fm = text.getFontMetrics();
            float nudge = (float) o.optDouble("nudge", 0) * k;
            for (int i = 0; i < lines.size(); i++) {
                canvas.drawText(lines.get(i), cx, top + i * line + (line - (fm.descent - fm.ascent)) / 2f - fm.ascent + nudge, text);
            }
            if (b == null) return;
            text.setTextSize((float) b.optDouble("size", 7.875) * k);
            String label = b.optString("label");
            float bw = text.measureText(label) + 2f * (float) b.optDouble("padX", 11.25) * k;
            float by = top + lines.size() * line + gap;
            float r = (float) b.optDouble("radius", 6.75) * k;
            if (isFocused()) {
                int accent = NativeHomeView.ringColor != 0 ? NativeHomeView.ringColor : NativeTheme.gold;
                fill.setColor(accent);
                fill.setAlpha(102);
                float ring = 2f;
                canvas.drawRoundRect(cx - bw / 2f - ring, by - ring, cx + bw / 2f + ring, by + bh + ring, r + ring, r + ring, fill);
            }
            fill.setColor(NativeTheme.gold);
            canvas.drawRoundRect(cx - bw / 2f, by, cx + bw / 2f, by + bh, r, r, fill);
            text.setColor(Color.rgb(9, 9, 11));
            Paint.FontMetrics bm = text.getFontMetrics();
            canvas.drawText(label, cx, by + (bh - (bm.descent - bm.ascent)) / 2f - bm.ascent, text);
        }
    }

    private final TitleView titleView;

    /** A screen's own heading (the web page draws it for the screens that are not native yet): scrolls away with the grid. */
    private final class TitleView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        String text = "";
        float x, y, size, line, spacing;
        /** Optional small line above the heading (Collection: "COLLECTIONS"): own top, size, spacing and colour. */
        String eyebrow = "";
        float eyeX, eyeY, eyeSize, eyeLine, eyeSpacing;
        final Paint eyePaint = new Paint(Paint.ANTI_ALIAS_FLAG);

        TitleView(Context context) {
            super(context);
            setFocusable(false);
            paint.setColor(Color.WHITE);
        }

        void bind(JSONObject o) {
            if (o == null || o.optString("text").isEmpty()) {
                text = "";
                setVisibility(GONE);
                return;
            }
            text = o.optString("text");
            x = (float) o.optDouble("x", 0);
            y = (float) o.optDouble("y", 0);
            size = (float) o.optDouble("size", 27);
            line = (float) o.optDouble("line", size * 1.3);
            spacing = (float) o.optDouble("spacing", 0);
            JSONObject e = o.optJSONObject("eyebrow");
            eyebrow = e == null ? "" : e.optString("text");
            if (e != null) {
                eyeX = (float) e.optDouble("x", x);
                eyeY = (float) e.optDouble("y", 0);
                eyeSize = (float) e.optDouble("size", 5);
                eyeLine = (float) e.optDouble("line", eyeSize * 1.5);
                eyeSpacing = (float) e.optDouble("spacing", 0);
                try { eyePaint.setColor(Color.parseColor(e.optString("color", NativeTheme.hex(NativeTheme.gold)))); } catch (Throwable t) { eyePaint.setColor(Color.WHITE); }
                eyePaint.setTypeface(NativeHomeView.font(getContext(), (int) e.optDouble("weight", 900)));
            }
            paint.setTypeface(NativeHomeView.font(getContext(), (int) o.optDouble("weight", 900)));
            setVisibility(VISIBLE);
            requestLayout();
            invalidate();
        }

        @Override
        protected void onMeasure(int w, int h) {
            setMeasuredDimension(MeasureSpec.getSize(w), px(y + line));
        }

        @Override
        protected void onDraw(Canvas canvas) {
            paint.setTextSize(px(size));
            paint.setLetterSpacing(size > 0 ? spacing / size : 0f);
            Paint.FontMetrics fm = paint.getFontMetrics();
            float top = y * k;
            float baseline = top + (line * k - (fm.descent - fm.ascent)) / 2f - fm.ascent;
            // Measured against the web heading: Android centres this font a hair lower (one layout unit).
            canvas.drawText(text, x * k, baseline - k, paint);
            if (!eyebrow.isEmpty()) {
                eyePaint.setTextSize(px(eyeSize));
                eyePaint.setLetterSpacing(eyeSize > 0 ? eyeSpacing / eyeSize : 0f);
                Paint.FontMetrics em = eyePaint.getFontMetrics();
                float eb = eyeY * k + (eyeLine * k - (em.descent - em.ascent)) / 2f - em.ascent;
                canvas.drawText(eyebrow, eyeX * k, eb, eyePaint);
            }
        }
    }

    private static Typeface loadFace(Context context) {
        if (NativeFonts.custom()) return NativeFonts.face(context, 500);
        try {
            return Typeface.createFromAsset(context.getAssets(), "native-fonts/creato-500.otf");
        } catch (Throwable t) {
            return NativeHomeView.font(context, 500);
        }
    }

    private int[] secStart = new int[0];

    private boolean isHeader(int i) {
        return i >= 0 && i < items.size() && "header".equals(items.get(i).type);
    }

    /** Studios: for every item, the index of the section header it sits under. */
    private void indexSections() {
        secStart = new int[items.size()];
        int cur = 0;
        for (int i = 0; i < items.size(); i++) {
            if (isHeader(i)) cur = i;
            secStart[i] = cur;
        }
    }

    /** Spans across the grid: Studios / search sections can show a different number of cards per row, so every cell is a share of cols x 4. */
    private int spanTotal() { return Math.max(1, layout.cols) * (layout.tile ? 4 : 1); }

    /** Cards per row in the section holding position i. */
    private int colsAt(int i) {
        if (!layout.tile || i < 0 || i >= items.size() || secStart.length != items.size()) return Math.max(1, layout.cols);
        int c = items.get(secStart[i]).cols;
        int t = spanTotal();
        return c > 0 && t % c == 0 ? c : Math.max(1, layout.cols);
    }

    /** Card width (layout px) in a section of c cards per row: the same total as the grid's own columns. */
    private float cardWAt(int i) {
        int c = colsAt(i);
        return c == layout.cols ? layout.cardW : layout.cols * (layout.cardW + layout.colGap) / c - layout.colGap;
    }

    private int sectionCount(int header) {
        int n = 0;
        for (int i = header + 1; i < items.size() && !isHeader(i); i++) n++;
        return n;
    }

    private int px(float layoutPx) {
        return Math.round(layoutPx * k);
    }

    // ----- data -----------------------------------------------------------------------

    static Layout parseLayout(JSONObject o) {
        Layout l = new Layout();
        if (o == null) return l;
        l.cols = Math.max(1, o.optInt("cols", l.cols));
        l.cardW = (float) o.optDouble("cardW", l.cardW);
        l.colGap = (float) o.optDouble("colGap", l.colGap);
        l.rowGap = (float) o.optDouble("rowGap", l.rowGap);
        l.posterH = (float) o.optDouble("posterH", l.posterH);
        l.radius = (float) o.optDouble("radius", l.radius);
        l.padL = (float) o.optDouble("padL", l.padL);
        l.padT = (float) o.optDouble("padT", l.padT);
        l.capTop = (float) o.optDouble("capTop", l.capTop);
        l.capLeft = (float) o.optDouble("capLeft", l.capLeft);
        l.centerCaps = o.optBoolean("center", false);
        l.capMode = o.optInt("capMode", 0);
        l.titleSize = (float) o.optDouble("titleSize", l.titleSize);
        l.titleLine = (float) o.optDouble("titleLine", l.titleLine);
        l.subSize = (float) o.optDouble("subSize", l.subSize);
        l.subLine = (float) o.optDouble("subLine", l.subLine);
        l.subTop = (float) o.optDouble("subTop", l.subTop);
        l.bottomPad = (float) o.optDouble("bottomPad", l.bottomPad);
        l.square = o.optBoolean("square", false);
        l.tile = o.optBoolean("tile", false);
        l.headH = (float) o.optDouble("headH", l.headH);
        l.headRowH = (float) o.optDouble("headRowH", l.headRowH);
        l.headSize = (float) o.optDouble("headSize", l.headSize);
        l.nameSize = (float) o.optDouble("nameSize", l.nameSize);
        // More air between posters (the focus ring and zoom were crowding the neighbours): the same row width,
        // slightly narrower cards and a wider gap.
        if (l.cardW > 80f) {
            float give = 7f;
            float ratio = (l.cardW - give) / l.cardW;
            l.posterH *= ratio;
            l.cardW -= give;
            l.colGap += give;
            l.rowGap += 4f;
        }
        return l;
    }

    static List<Item> parseItems(JSONObject root) {
        List<Item> out = new ArrayList<>();
        JSONArray arr = root.optJSONArray("items");
        if (arr == null) return out;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            Item it = new Item();
            it.key = o.optString("key");
            it.img = o.optString("img");
            it.title = o.optString("title");
            it.sub = o.optString("sub");
            it.note = o.optString("note");
            it.progress = (float) o.optDouble("progress", 0);
            it.watched = o.optBoolean("watched", false);
            it.spoiler = o.optBoolean("spoiler", false);
            it.tick = o.optString("tick", "bottom-left");
            it.circle = o.optBoolean("circle", false);
            it.ar = (float) o.optDouble("ar", 0);
            it.cols = o.optInt("cols", 0);
            it.type = o.optString("type", "poster");
            String tint = o.optString("tint", "");
            if (!tint.isEmpty()) {
                try {
                    it.tint = Color.parseColor(tint);
                } catch (Throwable ignored) { SpLog.swallowed(ignored); }
            }
            it.logo = o.optString("logo", "");
            it.wantLogo = o.optBoolean("wantLogo", false);
            it.top = (float) o.optDouble("top", 0);
            out.add(it);
        }
        return out;
    }

    private static boolean sameItem(Item a, Item b) {
        return a.key.equals(b.key) && a.img.equals(b.img) && a.title.equals(b.title) && a.sub.equals(b.sub)
            && a.note.equals(b.note) && a.progress == b.progress && a.watched == b.watched && a.spoiler == b.spoiler && a.tick.equals(b.tick)
            && a.type.equals(b.type) && a.tint == b.tint && a.logo.equals(b.logo) && a.wantLogo == b.wantLogo && a.top == b.top && a.ar == b.ar && a.circle == b.circle && a.cols == b.cols;
    }

    private List<Item> stashItems;
    private String stashKey = "", stashQuery = "", stashFocus = "";
    private int stashOffset, stashTotal;

    /** Back from a title: the windows the grid had paged in (and the card it was on) come back after the first window is drawn again. */
    void restoreStash(String json) {
        try {
            if (stashItems == null || stashItems.isEmpty()) return;
            JSONObject pager = new JSONObject(json).optJSONObject("pager");
            if (pager == null || !paging() || !pager.optString("key").equals(stashKey) || !pager.optString("query").equals(stashQuery)) return;
            List<Item> back = stashItems;
            stashItems = null;
            pagerOffset = stashOffset;
            pagerTotal = Math.max(stashTotal, pagerTotal);
            idxKey = stashFocus;
            apply(back, false);
            int at = indexOf(stashFocus);
            idx = at >= 0 ? at : 0;
            if (at >= 0) lm.scrollToPositionWithOffset(at, 0);
        } catch (Throwable t) { SpLog.swallowed(t); }
    }

    /** {@code vw}: the page's layout width (to scale its px to the screen). */
    void setData(String json, float vw, boolean fresh) {
        try {
            JSONObject root = new JSONObject(json);
            Layout next = parseLayout(root.optJSONObject("layout"));
            List<Item> list = parseItems(root);
            JSONObject pager = root.optJSONObject("pager");
            if (pager != null && pagerSource != null) {
                String key = pager.optString("key");
                String query = pager.optString("query");
                boolean same = key.equals(pagerKey) && query.equals(pagerQuery) && !fresh;
                boolean prefix = same && list.size() <= items.size() && !list.isEmpty();
                for (int i = 0; prefix && i < list.size(); i++) if (!list.get(i).key.equals(items.get(i).key)) prefix = false;
                if (prefix) {
                    // A redraw of the first window (a watched tick, a layout change): keep what the grid has paged in after it.
                    List<Item> merged = new ArrayList<>(items);
                    for (int i = 0; i < list.size(); i++) merged.set(i, list.get(i));
                    list = merged;
                } else {
                    pagerGen++;
                    pagerOffset = pager.optInt("offset", 0);
                }
                pagerKey = key;
                pagerQuery = query;
                pagerStrings = pager.optString("strings");
                pagerTotal = pager.optInt("total", 0);
                pagerSize = Math.max(1, pager.optInt("size", 24));
                pagerLead = Math.max(1, pager.optInt("lead", 4));
            } else {
                pagerKey = "";
                pagerGen++;
            }
            titleView.bind(root.optJSONObject("title"));
            statusView.bind(root.optJSONObject("status"));
            skeletonView.bind(root.optJSONObject("skeleton"));
            { JSONObject a = root.optJSONObject("alpha"); if (a == null) { if (alpha != null) alpha.bind(null, k); } else if (alpha != null) { alpha.bind(a, parent0() > 0 && vw > 0 ? parent0() / vw : k); } }
            hasExtras = root.optJSONObject("title") != null || root.optJSONObject("status") != null || root.optJSONObject("skeleton") != null;
            View parent = (View) getParent();
            if (parent != null && vw > 0 && parent.getWidth() > 0) k = parent.getWidth() / vw;
            boolean layoutChanged = layoutDiffers(layout, next);
            layout = next;
            if (layoutChanged) {
                lm.setSpanCount(spanTotal());
                // Equal-width cells: size them to card + gap like the page's grid, not spread over the screen.
                int fill = parent != null ? parent.getWidth() : 0;
                int padR = fill > 0
                    ? Math.max(0, fill - px(layout.padL) - Math.round(layout.cols * (px(layout.cardW) + px(layout.colGap))))
                    : 0;
                rv.setPadding(px(layout.padL), px(layout.padT), padR, px(layout.bottomPad));
                lastPadT = px(layout.padT);
            }
            if (fresh) {
                stashItems = null;
                idx = 0;
                idxKey = "";
                lastScrollY = -1f;
                rv.stopScroll();
                lm.scrollToPositionWithOffset(0, 0);
            }
            apply(list, layoutChanged);
        } catch (Throwable ignored) { SpLog.swallowed(ignored); }
    }

    private static boolean layoutDiffers(Layout a, Layout b) {
        return a.cols != b.cols || a.cardW != b.cardW || a.colGap != b.colGap || a.rowGap != b.rowGap
            || a.posterH != b.posterH || a.padL != b.padL || a.padT != b.padT || a.titleSize != b.titleSize
            || a.centerCaps != b.centerCaps || a.capMode != b.capMode || a.titleLine != b.titleLine || a.subSize != b.subSize || a.subLine != b.subLine
            || a.capTop != b.capTop || a.subTop != b.subTop || a.bottomPad != b.bottomPad || a.radius != b.radius
            || a.tile != b.tile || a.headH != b.headH || a.headRowH != b.headRowH || a.headSize != b.headSize || a.nameSize != b.nameSize;
    }

    private void apply(List<Item> next, boolean relayout) {
        List<Item> old = items;
        items = next;
        indexSections();
        if (next.isEmpty()) {
            adapter.notifyDataSetChanged();
            setVisibility(hasExtras ? VISIBLE : GONE);
            return;
        }
        setVisibility(VISIBLE);
        if (relayout) {
            adapter.notifyDataSetChanged();
            return;
        }
        int oldSize = old.size();
        int newSize = next.size();
        boolean appended = newSize >= oldSize && oldSize > 0;
        for (int i = 0; appended && i < oldSize; i++) {
            if (!old.get(i).key.equals(next.get(i).key)) appended = false;
        }
        if (appended) {
            // Same cards, maybe a changed one (watched, progress), maybe more on the end: leave scroll and focus alone.
            for (int i = 0; i < oldSize; i++) {
                if (!sameItem(old.get(i), next.get(i))) adapter.notifyItemChanged(i);
            }
            if (newSize > oldSize) adapter.notifyItemRangeInserted(oldSize, newSize - oldSize);
            return;
        }
        // Posters came in ahead of the old ones (paged upwards): keep the same card where it is.
        int shift = -1;
        if (oldSize > 0) {
            String first = old.get(0).key;
            for (int i = 0; i < newSize; i++) {
                if (next.get(i).key.equals(first)) {
                    shift = i;
                    break;
                }
            }
        }
        boolean hadFocus = hasFocusInside();
        if (shift > 0) {
            View top = rv.getChildCount() > 0 ? rv.getChildAt(0) : null;
            int topOffset = top != null ? top.getTop() : 0;
            int anchor = top != null ? rv.getChildAdapterPosition(top) : 0;
            adapter.notifyDataSetChanged();
            if (anchor >= 0) lm.scrollToPositionWithOffset(anchor + shift, topOffset);
            idx += shift;
        } else {
            adapter.notifyDataSetChanged();
            int at = indexOf(idxKey);
            idx = at >= 0 ? at : Math.min(idx, newSize - 1);
            if (at < 0) lm.scrollToPositionWithOffset(0, 0);
        }
        if (hadFocus) focusIndex(idx, true);
    }

    private int indexOf(String key) {
        if (key == null || key.isEmpty()) return -1;
        for (int i = 0; i < items.size(); i++) if (items.get(i).key.equals(key)) return i;
        return -1;
    }

    void clear() {
        handler.removeCallbacks(holdTimeout);
        holdPending = false;
        if (paging() && !items.isEmpty() && items.size() > 0) { stashItems = items; stashKey = pagerKey; stashQuery = pagerQuery; stashOffset = pagerOffset; stashTotal = pagerTotal; stashFocus = idxKey; }
        items = new ArrayList<>();
        indexSections();
        idx = 0;
        idxKey = "";
        lastScrollY = -1f;
        adapter.notifyDataSetChanged();
        setVisibility(GONE);
    }

    boolean hasFocusInside() {
        return getVisibility() == VISIBLE && findFocus() != null;
    }

    void setBlocked(boolean blocked) {
        inputBlocked = blocked;
        rv.setDescendantFocusability(blocked ? ViewGroup.FOCUS_BLOCK_DESCENDANTS : ViewGroup.FOCUS_AFTER_DESCENDANTS);
        if (blocked) rv.clearFocus();
    }

    /** The sidebar slid the page right by {@code layoutPx}. */
    void setShift(float layoutPx) {
        // the whole page (grid and A-Z bar) moves with the menu, by Home's amount (dp, as NativeHomeView.setRowsShift: the page
        // scale k moved it twice as far on a 1x TV and left a gap by the menu); moving only the grid left a gap under the header and slid
        // posters under the letters
        animate().cancel();
        animate().translationX(layoutPx * getResources().getDisplayMetrics().density).setDuration(NativeMotion.dur(180)).setInterpolator(new DecelerateInterpolator()).start();
    }

    // ----- focus + scroll -------------------------------------------------------------

    /** The page asks for the remote on this card (its hidden copy got focus). */
    void focusKey(String key) {
        if (items.isEmpty()) return;
        int at = indexOf(key);
        if (at < 0) at = Math.min(idx, items.size() - 1);
        focusIndex(at, true);
    }

    /** A failed screen's Retry button should have the remote and does not yet. */
    boolean needsStatusFocus() {
        return items.isEmpty() && statusView.hasButton() && !statusView.hasFocus();
    }

    void restoreFocus() {
        if (items.isEmpty()) {
            if (statusView.hasButton()) {statusView.requestFocus(); }
            return;
        }
        focusIndex(Math.min(idx, items.size() - 1), true);
    }

    private int nearTries;
    private int lateTries;

    private void focusIndex(int at, boolean instant) {
        if (at < 0 || at >= items.size()) return;
        if (isHeader(at)) at = Math.min(items.size() - 1, at + 1);
        if (isHeader(at)) return;
        final int target = at;
        idx = at;
        idxKey = items.get(at).key;
        RecyclerView.ViewHolder vh = rv.findViewHolderForAdapterPosition(at);
        if (vh == null && layout.tile && nearTries < 2) {
            // Just past the screen edge (next section's first row): nudge by a row, then place it exactly, no jump.
            int first = lm.findFirstVisibleItemPosition();
            int last = lm.findLastVisibleItemPosition();
            int span = layout.cols + 2;
            int step = 0;
            if (at > last && at - last <= span) step = px(280f);
            else if (at < first && first - at <= span) step = -px(280f);
            if (step != 0) {
                nearTries++;
                rv.stopScroll();
                rv.scrollBy(0, step);
                rv.post(() -> {
                    focusIndex(target, true);
                    nearTries = 0;
                });
                return;
            }
        }
        if (vh == null) {
            // Far away (a letter jump, a restored spot): put its row at the top, then focus it.
            rv.stopScroll();
            lm.scrollToPositionWithOffset(at, Math.round(px(24f)));
            lateTries = 0;
            rv.post(new Runnable() {
                @Override
                public void run() {
                    RecyclerView.ViewHolder late = rv.findViewHolderForAdapterPosition(target);
                    if (late != null) {
                        late.itemView.requestFocus();
                        ensureVisible(late.itemView, true);
                    } else if (lateTries++ < 12) {
                        rv.postDelayed(this, 40); // first layout of a fresh page isn't done yet
                    }
                }
            });
            return;
        }
        vh.itemView.requestFocus();
        ensureVisible(vh.itemView, instant);
    }

    /** Scroll just enough to show the card's row (poster and caption), like the page's nearest-scroll. */
    private void ensureVisible(View card, boolean instant) {
        int h = rv.getHeight();
        if (h <= 0) return;
        int top = card.getTop();
        int bottom = card.getBottom();
        int topEdge = px(30f);
        int bottomEdge = h - px(40f);
        // The first rows never scroll past the page's own start (the header stays in view).
        int dy = 0;
        RecyclerView.ViewHolder holder = rv.getChildViewHolder(card);
        int pos = holder != null ? holder.getAdapterPosition() : -1;
        if (layout.tile && pos >= 0 && pos < items.size()) {
            // Studios: the first row of a section scrolls its title into view with it; the very first one goes back to the start.
            int start = secStart[pos];
            if (pos - start - 1 < colsAt(pos)) {
                View head = lm.findViewByPosition(start);
                if (head != null) {
                    if (start == 0) dy = Math.round(head.getTop() - lastPadT);
                    else if (head.getTop() < topEdge) dy = head.getTop() - topEdge;
                    else if (bottom > bottomEdge) dy = bottom - bottomEdge;
                    if (dy == 0) return;
                    if (instant) {
                        rv.stopScroll();
                        rv.scrollBy(0, dy);
                    } else {
                        rv.smoothScrollBy(0, dy, new PathInterpolator(0.22f, 1f, 0.36f, 1f), 170);
                    }
                    return;
                }
                // Its section title has scrolled far out of the list: bring it back, and the row with it.
                rv.stopScroll();
                lm.scrollToPositionWithOffset(start, start == 0 ? 0 : topEdge);
                return;
            }
        }
        if (pos >= 0 && pos < layout.cols && !layout.tile) dy = Math.round(top - lastPadT); // first row: back to the very start
        else if (top < topEdge) dy = top - topEdge;
        else if (bottom > bottomEdge) dy = bottom - bottomEdge;
        if (dy == 0) return;
        if (instant) {
            rv.stopScroll();
            rv.scrollBy(0, dy);
        } else {
            rv.smoothScrollBy(0, dy, new PathInterpolator(0.22f, 1f, 0.36f, 1f), 170);
        }
    }

    private void reportScroll() {
        // Page header sync: how far the content moved up from its start (only while it matters).
        float y;
        View first = rv.getLayoutManager() != null ? lm.findViewByPosition(0) : null;
        if (first != null) y = Math.max(0f, lastPadT - first.getTop());
        else if (items.isEmpty()) y = 0f;
        else y = lastPadT + px(400f); // first row is long gone
        titleView.setTranslationY(-y);
        if (y == lastScrollY) return;
        lastScrollY = y;
        listener.onScroll(y / k);
    }

    // ----- keys -----------------------------------------------------------------------

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (inputBlocked) return false;
        if (getVisibility() == VISIBLE && alpha != null && alpha.hasFocus() && alpha.handleKey(event)) return true;
        if (getVisibility() == VISIBLE && findFocus() != null && handleKey(event)) return true;
        return super.dispatchKeyEvent(event);
    }

    private boolean handleKey(KeyEvent event) {
        int code = event.getKeyCode();
        boolean confirm = code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER
            || code == KeyEvent.KEYCODE_NUMPAD_ENTER || code == KeyEvent.KEYCODE_BUTTON_A;
        if (holdPending && (confirm || code == KeyEvent.KEYCODE_MENU)) {
            if (event.getAction() == KeyEvent.ACTION_UP) finishHold();
            return true;
        }
        if (code == KeyEvent.KEYCODE_MENU) {
            if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                View focused = findFocus();
                if (focused != null) focused.performLongClick();
            }
            return true;
        }
        boolean left = code == KeyEvent.KEYCODE_DPAD_LEFT;
        boolean right = code == KeyEvent.KEYCODE_DPAD_RIGHT;
        boolean up = code == KeyEvent.KEYCODE_DPAD_UP;
        boolean down = code == KeyEvent.KEYCODE_DPAD_DOWN;
        if (!(left || right || up || down)) return false;
        if (event.getAction() != KeyEvent.ACTION_DOWN) return true;
        long now = event.getEventTime();
        if (now - lastActivityAt > 250) {
            lastActivityAt = now;
            listener.onActivity();
        }
        if (items.isEmpty()) {
            if (left && event.getRepeatCount() == 0) listener.onEdgeLeft();
            return true;
        }
        int cols = layout.cols;
        int at = Math.max(0, Math.min(idx, items.size() - 1));
        boolean repeat = event.getRepeatCount() > 0;
        if (layout.tile) {
            if (isHeader(at)) at = Math.min(items.size() - 1, at + 1);
            return navTiles(at, left, right, up, repeat);
        }
        if (left) {
            if (at % cols == 0) {
                if (!repeat) listener.onEdgeLeft();
                return true;
            }
            focusIndex(at - 1, repeat);
            return true;
        }
        if (right) {
            if (at % cols == cols - 1 || at == items.size() - 1) {
                if (!repeat && !enterAlpha(items.get(at))) listener.onHandoff("right", items.get(at).key);
                return true;
            }
            focusIndex(at + 1, repeat);
            return true;
        }
        if (up) {
            if (at < cols) {
                if (!repeat) listener.onHandoff("up", items.get(at).key);
                return true;
            }
            focusIndex(at - cols, repeat);
            return true;
        }
        // Down: the next row (the last, short row takes the last card); nothing below stays put.
        int next = at + cols;
        if (next >= items.size()) {
            int lastRowStart = ((items.size() - 1) / cols) * cols;
            if (at >= lastRowStart) return true;
            next = items.size() - 1;
        }
        focusIndex(next, repeat);
        return true;
    }

    /** Studios: Left / Right / Up / Down across tiles and section headers (headers are skipped). */
    private boolean navTiles(int at, boolean left, boolean right, boolean up, boolean repeat) {
        int start = secStart[at];
        int cols = colsAt(at);
        int pos = at - start - 1;
        int count = sectionCount(start);
        int col = pos % cols;
        String key = items.get(at).key;
        if (left) {
            if (col == 0) {
                if (!repeat) listener.onEdgeLeft();
                return true;
            }
            focusIndex(at - 1, repeat);
            return true;
        }
        if (right) {
            if (col == cols - 1 || pos == count - 1) {
                if (!repeat) listener.onHandoff("right", key);
                return true;
            }
            focusIndex(at + 1, repeat);
            return true;
        }
        if (up) {
            if (pos >= cols) {
                focusIndex(at - cols, repeat);
                return true;
            }
            int prev = -1;
            for (int i = start - 1; i >= 0; i--) {
                if (isHeader(i)) {
                    prev = i;
                    break;
                }
            }
            if (prev < 0) {
                if (!repeat) listener.onHandoff("up", key);
                return true;
            }
            int pc = sectionCount(prev);
            int pcols = colsAt(prev + 1);
            int lastRow = ((pc - 1) / pcols) * pcols;
            focusIndex(prev + 1 + Math.min(pc - 1, lastRow + Math.min(col, pcols - 1)), repeat);
            return true;
        }
        if (pos + cols < count) {
            focusIndex(at + cols, repeat);
            return true;
        }
        int lastRow = ((count - 1) / cols) * cols;
        if (pos < lastRow) {
            focusIndex(start + count, repeat); // short last row: its last tile
            return true;
        }
        int next = start + 1 + count;
        if (next >= items.size()) return true;
        int nc = sectionCount(next);
        focusIndex(next + 1 + Math.min(Math.min(nc - 1, col), colsAt(next + 1) - 1), repeat);
        return true;
    }

    private void startHold() {
        holdPending = true;
        handler.removeCallbacks(holdTimeout);
        handler.postDelayed(holdTimeout, 2500);
    }

    private void finishHold() {
        if (!holdPending) return;
        holdPending = false;
        handler.removeCallbacks(holdTimeout);
        listener.onHoldEnd();
    }

    // ----- cards ----------------------------------------------------------------------

    private final class Adapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
        @Override
        public int getItemViewType(int position) {
            return isHeader(position) ? 1 : 0;
        }

        @NonNull
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            if (viewType == 1) return new HeaderHolder(new HeaderView(parent.getContext()));
            return new Holder(new Cell(parent.getContext()));
        }

        @Override
        public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
            if (holder instanceof HeaderHolder) ((HeaderHolder) holder).header.bind(items.get(position));
            else ((Holder) holder).cell.bind(position, items.get(position));
        }

        @Override
        public int getItemCount() {
            return items.size();
        }
    }

    private static final class Holder extends RecyclerView.ViewHolder {
        final Cell cell;

        Holder(@NonNull Cell cell) {
            super(cell);
            this.cell = cell;
        }
    }

    private static final class HeaderHolder extends RecyclerView.ViewHolder {
        final HeaderView header;

        HeaderHolder(@NonNull HeaderView header) {
            super(header);
            this.header = header;
        }
    }

    /** Studios: a section title (play mark + text), like a Home row header. */
    private final class HeaderView extends View {
        private final Paint mark = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path play = new Path();
        private String title = "";

        HeaderView(Context context) {
            super(context);
            setFocusable(false);
            text.setTypeface(NativeHomeView.font(context, 800));
            text.setColor(Color.WHITE);
            play.moveTo(5, 3);
            play.lineTo(19, 12);
            play.lineTo(5, 21);
            play.close();
        }

        private void shape(String marker) {
            play.reset();
            play.setFillType(Path.FillType.WINDING);
            switch (marker) {
                case "dot": play.addCircle(12, 12, 7, Path.Direction.CW); break;
                case "ring":
                    play.setFillType(Path.FillType.EVEN_ODD);
                    play.addCircle(12, 12, 9, Path.Direction.CW);
                    play.addCircle(12, 12, 4.5f, Path.Direction.CW);
                    break;
                case "diamond": play.moveTo(12, 2); play.lineTo(22, 12); play.lineTo(12, 22); play.lineTo(2, 12); play.close(); break;
                case "square": play.addRoundRect(4, 4, 20, 20, 3, 3, Path.Direction.CW); break;
                case "star":
                    play.moveTo(12, 2); play.lineTo(14.9f, 8.6f); play.lineTo(22, 9.3f); play.lineTo(16.6f, 14);
                    play.lineTo(18.2f, 21); play.lineTo(12, 17.3f); play.lineTo(5.8f, 21); play.lineTo(7.4f, 14);
                    play.lineTo(2, 9.3f); play.lineTo(9.1f, 8.6f); play.close();
                    break;
                case "chevron":
                    play.moveTo(6.5f, 3); play.lineTo(17.5f, 12); play.lineTo(6.5f, 21); play.lineTo(4, 18);
                    play.lineTo(11.3f, 12); play.lineTo(4, 6); play.close();
                    break;
                case "bolt":
                    play.moveTo(14, 2); play.lineTo(4, 14); play.lineTo(11, 14); play.lineTo(9.5f, 22);
                    play.lineTo(20, 9.5f); play.lineTo(13, 9.5f); play.close();
                    break;
                default: play.moveTo(4, 2); play.lineTo(22, 12); play.lineTo(4, 22); play.close();
            }
        }

        void bind(Item item) {
            title = item.title;
            RecyclerView.LayoutParams lp = new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(layout.headH));
            lp.topMargin = px(item.top);
            setLayoutParams(lp);
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int accent = NativeHomeView.rowAccent != 0 ? NativeHomeView.rowAccent : NativeTheme.gold;
            float size = px(layout.headSize);
            float side = size * 0.777f;
            float rowH = px(layout.headRowH);
            text.setTextSize(size);
            mark.setColor(accent);
            mark.setStyle(Paint.Style.FILL_AND_STROKE);
            mark.setStrokeJoin(Paint.Join.ROUND);
            glow.setColor(accent);
            glow.setAlpha(110);
            glow.setStyle(Paint.Style.FILL_AND_STROKE);
            glow.setStrokeWidth(4f);
            glow.setMaskFilter(new android.graphics.BlurMaskFilter(4f, android.graphics.BlurMaskFilter.Blur.NORMAL));
            String marker = NativeHomeView.rowMarker;
            float titleX = side + size * 0.42f;
            if ("none".equals(marker)) {
                titleX = 0f;
            } else if ("bar".equals(marker)) {
                float h = side * 0.95f;
                float top = (rowH - h) / 2f;
                glow.setMaskFilter(null);
                glow.setStyle(Paint.Style.FILL);
                glow.setAlpha(255);
                glow.setShader(new android.graphics.LinearGradient(0, top, 0, top + h, accent, Color.argb(115, Color.red(accent), Color.green(accent), Color.blue(accent)), android.graphics.Shader.TileMode.CLAMP));
                canvas.drawRoundRect(new android.graphics.RectF(0, top, size * 0.24f, top + h), size * 0.12f, size * 0.12f, glow);
                glow.setShader(null);
                titleX = size * 0.24f + size * 0.42f;
            } else {
                shape(marker);
                canvas.save();
                canvas.translate(0f, (rowH - side) / 2f);
                float sc = side / 24f;
                canvas.scale(sc, sc);
                canvas.drawPath(play, glow);
                mark.setStrokeWidth(2f);
                canvas.drawPath(play, mark);
                canvas.restore();
            }
            Paint.FontMetrics fm = text.getFontMetrics();
            float baseline = rowH / 2f - (fm.ascent + fm.descent) / 2f;
            canvas.drawText(title, titleX, baseline, text);
        }
    }

    /** One grid cell: the poster (takes the focus ring and grow) and its caption underneath. */
    private final class Cell extends LinearLayout {
        private final Poster poster;
        private final TextView title;
        private final TextView sub;
        private final TextView note;
        private Item data;

        Cell(Context context) {
            super(context);
            setOrientation(VERTICAL);
            setFocusable(true);
            setClickable(true);
            setLongClickable(true);
            setClipChildren(false);
            setClipToPadding(false);

            poster = new Poster(context);
            addView(poster, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 100));

            title = text(context);
            title.setMaxLines(2);
            title.setEllipsize(TextUtils.TruncateAt.END);
            addView(title, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            sub = text(context);
            sub.setMaxLines(1);
            sub.setEllipsize(TextUtils.TruncateAt.END);
            addView(sub, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            note = text(context);
            note.setMaxLines(1);
            note.setEllipsize(TextUtils.TruncateAt.END);
            note.setTypeface(NativeHomeView.font(context, 700));
            addView(note, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            setOnClickListener(v -> {
                if (data != null) listener.onOpen(data.key);
            });
            setOnLongClickListener(v -> {
                if (data == null || !"poster".equals(data.type)) return false;
                startHold();
                listener.onLongPress(data.key);
                return true;
            });
        }

        private TextView text(Context context) {
            TextView t = new TextView(context);
            t.setTypeface(face);
            t.setIncludeFontPadding(false);
            t.setTextColor(Color.WHITE);
            t.setSingleLine(false);
            return t;
        }

        private void style(TextView t, float sizeLayout, float lineLayout, float topLayout, float leftLayout) {
            t.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, sizeLayout * k);
            Paint.FontMetrics fm = t.getPaint().getFontMetrics();
            float natural = fm.descent - fm.ascent;
            t.setLineSpacing(Math.max(0f, lineLayout * k - natural), 1f);
            LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) t.getLayoutParams();
            lp.topMargin = px(topLayout);
            lp.leftMargin = px(leftLayout);
            t.setLayoutParams(lp);
        }

        void bind(int position, Item item) {
            data = item;
            Layout l = layout;
            int cw = px(cardWAt(position));
            RecyclerView.LayoutParams lp = new RecyclerView.LayoutParams(cw, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = px(l.colGap);
            lp.bottomMargin = px(l.rowGap);
            setLayoutParams(lp);
            LinearLayout.LayoutParams plp = (LinearLayout.LayoutParams) poster.getLayoutParams();
            int ph = item.circle ? cw : item.ar > 0f ? Math.round(cw * item.ar) : px(l.posterH);
            plp.height = ph;
            poster.setLayoutParams(plp);
            poster.bind(item, cw, ph);
            if ("tile".equals(item.type)) {
                title.setVisibility(GONE);
                sub.setVisibility(GONE);
                note.setVisibility(GONE);
                return;
            }
            title.setVisibility(VISIBLE);
            int cap = item.circle || l.centerCaps ? Gravity.CENTER_HORIZONTAL : Gravity.START;
            title.setGravity(cap); sub.setGravity(cap); note.setGravity(cap);
            title.setMaxLines(l.centerCaps ? 1 : 2); // Plex keeps a library's names to one line so every row is the same height
            title.setText(item.title);
            style(title, l.titleSize, l.titleLine, l.capTop, l.capLeft);
            boolean hasSub = !item.sub.isEmpty();
            sub.setText(item.sub);
            sub.setTextColor(Color.argb(255, 255, 255, 255));
            style(sub, l.subSize, l.subLine, l.subTop, l.capLeft);
            boolean hasNote = !item.note.isEmpty();
            applyCaps(hasFocus());
            note.setText(item.note);
            note.setTextColor(NativeTheme.gold);
            style(note, l.subSize, l.subLine, l.subTop, l.capLeft);
        }

        /** Names and captions under the poster: always, never, or (capMode 2) only while it is focused; the space stays so rows do not jump. */
        private void applyCaps(boolean focused) {
            if (data == null || "tile".equals(data.type)) return;
            int mode = layout.capMode;
            int shown = mode == 1 ? GONE : mode == 2 && !focused ? INVISIBLE : VISIBLE;
            title.setVisibility(shown);
            sub.setVisibility(data.sub.isEmpty() ? GONE : shown);
            note.setVisibility(data.note.isEmpty() ? GONE : shown);
        }

        @Override
        protected void onFocusChanged(boolean gained, int direction, Rect previouslyFocusedRect) {
            super.onFocusChanged(gained, direction, previouslyFocusedRect);
            poster.setFocusedLook(gained);
            if (layout.capMode == 2) applyCaps(gained);
            if (gained && data != null) {
                int at = getBindingPos();
                if (at >= 0) {
                    idx = at;
                    idxKey = data.key;
                    listener.onFocus(data.key, at);
                    maybePage(at);
                    if (alpha != null && alpha.shown()) alpha.mark(com.servermanagerportal.mediaplayer.data.LibraryLetters.INSTANCE.letterOf(data.title));
                }
            }
        }

        private int getBindingPos() {
            RecyclerView.ViewHolder vh = rv.getChildViewHolder(this);
            return vh != null ? vh.getBindingAdapterPosition() : -1;
        }
    }

    /** The poster picture with its radius, watch bar, watched tick, and the focus ring + grow. */
    private final class Poster extends FrameLayout {
        private final ImageView image;
        private final View barTrack;
        private final View barFill;
        private final Tick tick;
        private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
        private boolean focusedLook;
        private float radius;
        private boolean circle;
        private final FrameLayout frame;
        private final View wash;
        private final ImageView logoView;
        private final TextView nameView;
        private boolean tileLook;

        Poster(Context context) {
            super(context);
            setWillNotDraw(false);
            setClipChildren(false);
            ring.setStyle(Paint.Style.STROKE);
            frame = new FrameLayout(context);
            frame.setBackgroundColor(Color.rgb(22, 27, 34));
            frame.setOutlineProvider(new ViewOutlineProvider() {
                @Override
                public void getOutline(View view, Outline outline) {
                    if (circle) outline.setOval(0, 0, view.getWidth(), view.getHeight());
                    else outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), radius);
                }
            });
            frame.setClipToOutline(true);
            addView(frame, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            image = new ImageView(context);
            image.setScaleType(ImageView.ScaleType.CENTER_CROP);
            frame.addView(image, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            wash = new View(context);
            wash.setVisibility(GONE);
            frame.addView(wash, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            logoView = new ImageView(context);
            logoView.setScaleType(ImageView.ScaleType.FIT_CENTER);
            logoView.setVisibility(GONE);
            frame.addView(logoView, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            nameView = new TextView(context);
            nameView.setTypeface(NativeHomeView.font(context, 800));
            nameView.setTextColor(Color.WHITE);
            nameView.setGravity(Gravity.CENTER);
            nameView.setIncludeFontPadding(false);
            nameView.setMaxLines(2);
            nameView.setEllipsize(TextUtils.TruncateAt.END);
            nameView.setVisibility(GONE);
            frame.addView(nameView, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            barTrack = new View(context);
            barTrack.setBackgroundColor(Color.argb(179, 0, 0, 0));
            frame.addView(barTrack, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 8, Gravity.BOTTOM));
            barFill = new View(context);
            barFill.setBackgroundColor(NativeTheme.gold);
            frame.addView(barFill, new LayoutParams(0, 8, Gravity.BOTTOM | Gravity.START));
            tick = new Tick(context);
            frame.addView(tick, new LayoutParams(30, 30));
        }

        void bind(Item item, int w, int h) {
            radius = px(layout.radius);
            circle = item.circle;
            FrameLayout.LayoutParams flp = (FrameLayout.LayoutParams) frame.getLayoutParams();
            flp.width = circle ? w : ViewGroup.LayoutParams.MATCH_PARENT;
            flp.height = circle ? w : ViewGroup.LayoutParams.MATCH_PARENT;
            flp.gravity = circle ? Gravity.CENTER : Gravity.NO_GRAVITY;
            frame.setLayoutParams(flp);
            frame.invalidateOutline();
            ((View) image.getParent()).invalidateOutline();
            tileLook = "tile".equals(item.type);
            bindTile(item, w, h);
            if (item.spoiler) images.loadStill(item.img, image, w, h, true);
            else if (item.circle) images.load(item.img, image, w, h, () -> image.setImageBitmap(personPlaceholder(w)));
            else images.load(item.img, image, w, h);
            int barH = px(8f);
            ((LayoutParams) barTrack.getLayoutParams()).height = barH;
            if (item.progress > 0f) {
                barTrack.setVisibility(VISIBLE);
                barFill.setVisibility(VISIBLE);
                LayoutParams plp = (LayoutParams) barFill.getLayoutParams();
                plp.height = barH;
                plp.width = Math.max(1, Math.round(w * Math.min(1f, item.progress)));
                barFill.setLayoutParams(plp);
            } else {
                barTrack.setVisibility(GONE);
                barFill.setVisibility(GONE);
            }
            if (item.watched) {
                LayoutParams tlp = (LayoutParams) tick.getLayoutParams();
                tlp.width = px(14f);
                tlp.height = px(14f);
                boolean top = item.tick.startsWith("top");
                boolean left = item.tick.endsWith("left");
                int edge = px(5f);
                int bottom = px(item.progress > 0f ? 15f : 7.5f);
                tlp.gravity = (top ? Gravity.TOP : Gravity.BOTTOM) | (left ? Gravity.START : Gravity.END);
                tlp.leftMargin = left ? edge : 0;
                tlp.rightMargin = left ? 0 : edge;
                tlp.topMargin = top ? edge : 0;
                tlp.bottomMargin = top ? 0 : bottom;
                tick.setLayoutParams(tlp);
                tick.setVisibility(VISIBLE);
            } else {
                tick.setVisibility(GONE);
            }
            setFocusedLook(getParent() != null && ((View) getParent()).isFocused());
        }

        /** A person with no photo: the web page's head-and-shoulders on the card's dark fill. */
        private Bitmap personPlaceholder(int w) {
            int size = Math.max(8, w);
            Bitmap bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
            Canvas cv = new Canvas(bmp);
            cv.drawColor(Color.rgb(22, 27, 34));
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setStyle(Paint.Style.STROKE); p.setStrokeCap(Paint.Cap.ROUND); p.setStrokeJoin(Paint.Join.ROUND);
            p.setColor(Color.argb(160, 148, 163, 184));
            float sz = size * 0.30f, s = sz / 24f, ox = (size - sz) / 2f, oy = (size - sz) / 2f;
            p.setStrokeWidth(2f * s);
            cv.drawCircle(ox + 9 * s, oy + 7 * s, 4 * s, p);
            Path path = new Path();
            path.moveTo(ox + 2 * s, oy + 21 * s); path.lineTo(ox + 2 * s, oy + 19 * s);
            path.cubicTo(ox + 2 * s, oy + 16.8f * s, ox + 4 * s, oy + 15 * s, ox + 6 * s, oy + 15 * s);
            path.lineTo(ox + 12 * s, oy + 15 * s);
            path.cubicTo(ox + 14 * s, oy + 15 * s, ox + 16 * s, oy + 16.8f * s, ox + 16 * s, oy + 19 * s);
            path.lineTo(ox + 16 * s, oy + 21 * s);
            cv.drawPath(path, p);
            path.reset();
            path.moveTo(ox + 16 * s, oy + 3.1f * s);
            path.cubicTo(ox + 18.3f * s, oy + 3.7f * s, ox + 19.5f * s, oy + 5.2f * s, ox + 19.5f * s, oy + 7 * s);
            path.cubicTo(ox + 19.5f * s, oy + 8.8f * s, ox + 18.3f * s, oy + 10.3f * s, ox + 16 * s, oy + 10.9f * s);
            cv.drawPath(path, p);
            path.reset();
            path.moveTo(ox + 22 * s, oy + 21 * s); path.lineTo(ox + 22 * s, oy + 19 * s);
            path.cubicTo(ox + 22 * s, oy + 17.2f * s, ox + 20.8f * s, oy + 15.6f * s, ox + 19 * s, oy + 15.1f * s);
            cv.drawPath(path, p);
            return bmp;
        }

        /** Studios tile: tinted backdrop, colour wash and the whitened logo (or the name when there is none). */
        private void bindTile(Item item, int w, int h) {
            if (!tileLook) {
                frame.setBackgroundColor(Color.rgb(22, 27, 34));
                image.clearColorFilter();
                wash.setVisibility(GONE);
                logoView.setVisibility(GONE);
                nameView.setVisibility(GONE);
                return;
            }
            frame.setBackgroundColor(item.tint);
            ColorMatrix grey = new ColorMatrix();
            grey.setSaturation(0.65f);
            grey.postConcat(new ColorMatrix(new float[]{0.9f, 0, 0, 0, 0, 0, 0.9f, 0, 0, 0, 0, 0, 0.9f, 0, 0, 0, 0, 0, 1, 0}));
            image.setColorFilter(new ColorMatrixColorFilter(grey));
            wash.setVisibility(VISIBLE);
            wash.setBackgroundColor(item.tint);
            wash.setAlpha(focusedLook ? 0.6f : 0.78f);
            int padX = Math.round(w * 0.16f);
            int padY = Math.round(h * 0.12f);
            Bitmap logo = item.logo.isEmpty() ? null : decodeLogo(item);
            if (logo != null) {
                logoView.setPadding(padX, padY, padX, padY);
                logoView.setImageBitmap(logo);
                logoView.setVisibility(VISIBLE);
                nameView.setVisibility(GONE);
            } else {
                logoView.setVisibility(GONE);
                if (item.wantLogo) {
                    nameView.setVisibility(GONE); // the logo is on its way: no flash of the name
                } else {
                    nameView.setPadding(padX, padY, padX, padY);
                    nameView.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, px(layout.nameSize));
                    nameView.setText(item.title);
                    nameView.setVisibility(VISIBLE);
                }
            }
        }

        void setFocusedLook(boolean on) {
            focusedLook = on;
            if (tileLook) wash.setAlpha(on ? 0.6f : 0.78f);
            float to = on ? FOCUS_SCALE : 1f;
            animate().cancel();
            animate().scaleX(to).scaleY(to).setDuration(NativeMotion.dur(240))
                .setInterpolator(new PathInterpolator(0.22f, 1f, 0.36f, 1f)).start();
            invalidate();
        }

        @Override
        protected void dispatchDraw(Canvas canvas) {
            super.dispatchDraw(canvas);
            if (focusedLook) {
                float scale = NativeHomeView.ringScale;
                ring.setColor(NativeHomeView.ringColor != 0 ? NativeHomeView.ringColor : RING_WHITE);
                // The same thickness as the Home rows' ring: theirs is dp(3) centred on the poster edge with the outer half
                // clipped by the row, so about 1.5dp shows. Using the page-pixel scale here made it thicker on Browse.
                // Measured on the TV emulator (screenshots, 'thin' and 1.0 scales): this drew about 1px less than the Home ring
                // at the same setting (the card's outermost pixel row does not show), so one pixel is added to match it.
                float stroke = getResources().getDisplayMetrics().density * 1.5f * scale + 1f;
                ring.setStrokeWidth(stroke);
                // Grow the ring inward once it would reach the neighbouring poster or title: the gap
                // between cards (less what the focus zoom already takes) is all the room outside.
                // The ring sits just inside the poster edge so it never meets the next poster's picture.
                // the ring runs just OUTSIDE the poster edge (its inner edge on the picture's edge), as in the web version
                float out = stroke / 2f;
                if (circle) canvas.drawCircle(getWidth() / 2f, getHeight() / 2f, Math.min(getWidth(), frame.getWidth()) / 2f + out, ring);
                else canvas.drawRoundRect(-out, -out, getWidth() + out, getHeight() + out, radius + out, radius + out, ring);
            }
            if (NativeTheme.tinsel) {
                // Christmas tinsel; the cell's place in the grid picks its colour so neighbours differ.
                View cell = getParent() instanceof View ? (View) getParent() : this;
                ChristmasDecor.tinsel(canvas, getWidth(), getResources().getDisplayMetrics().density,
                    Math.round(cell.getX() / Math.max(1, cell.getWidth())) + Math.round(cell.getY() / Math.max(1, cell.getHeight())));
            }
        }
    }

    private final LruCache<String, Bitmap> logoCache = new LruCache<>(48);

    private Bitmap decodeLogo(Item item) {
        String ck = item.key + ":" + item.logo.length();
        Bitmap hit = logoCache.get(ck);
        if (hit != null) return hit;
        try {
            int comma = item.logo.indexOf(',');
            byte[] raw = Base64.decode(item.logo.substring(comma + 1), Base64.DEFAULT);
            Bitmap made = BitmapFactory.decodeByteArray(raw, 0, raw.length);
            if (made != null) logoCache.put(ck, made);
            return made;
        } catch (Throwable t) {
            return null;
        }
    }

    /** The watched tick: accent circle with a dark check. */
    private final class Tick extends View {
        private final Paint disc = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint check = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();

        Tick(Context context) {
            super(context);
            disc.setColor(NativeTheme.gold);
            check.setStyle(Paint.Style.STROKE);
            check.setStrokeCap(Paint.Cap.ROUND);
            check.setStrokeJoin(Paint.Join.ROUND);
            check.setColor(Color.rgb(9, 9, 11));
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float w = getWidth();
            float cx = w / 2f;
            float cy = getHeight() / 2f;
            disc.setShadowLayer(px(2f), 0, px(1f), Color.argb(90, 0, 0, 0));
            canvas.drawCircle(cx, cy, w / 2f - px(1f), disc);
            float size = px(7f);
            float s = size / 24f;
            check.setStrokeWidth(2.5f * s);
            path.reset();
            float ox = cx - size / 2f;
            float oy = cy - size / 2f;
            path.moveTo(ox + 20 * s, oy + 6 * s);
            path.lineTo(ox + 9 * s, oy + 17 * s);
            path.lineTo(ox + 4 * s, oy + 12 * s);
            canvas.drawPath(path, check);
        }
    }
}
