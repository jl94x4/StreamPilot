package com.servermanagerportal.mediaplayer;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.LinearSmoothScroller;
import androidx.recyclerview.widget.RecyclerView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Native TV Home: the billboard picture (with the same scrims as the web page) and the poster
 * rails, drawn with plain Android views so a D-pad press costs a view property animation instead
 * of a browser layout, paint and composite. It sits BEHIND a transparent WebView that keeps
 * drawing everything else (sidebar, clock, billboard title/details), so those stay identical.
 * All sizes are in dp, which on TV equal the web page's 1920 px layout.
 */
final class NativeHomeView extends FrameLayout {


    interface Listener {
        void onOpen(String rowId, String key);
        void onLongPress(String rowId, String key);
        void onFocus(String rowId, String key);
        /** Left pressed on a row's first poster: the web layer's sidebar takes over. */
        void onEdgeLeft();
        /** Up pressed on the first row: the web layer's header (library tabs) takes over. */
        void onEdgeUp();
        /** Any D-pad press: the web page's idle timer (screensaver) cannot see native keys. */
        void onActivity();
        /** A held Select / Menu finished: the web menu that opened may have the keys now. */
        void onReleaseAfterHold();
        /** Title page: the fade colour taken from its picture ("r g b"), for the page below it to match. */
        default void onDetailsSurface(String rgb) {
        }
    }

    static final class Card {
        String key = "";
        String img = "";
        String backdrop = "";
        float progress;
        boolean watched;
        boolean viewMore;
        boolean spoiler;
        String label = "";
        String name = "";
        String tick = "bottom-left";
    }

    static final class Row {
        String id = "";
        String title = "";
        int aspect; // 0 = 2:3, 1 = 16:9, 2 = square
        final List<Card> cards = new ArrayList<>();
    }

    // Web page geometry (px at 1920 x 1080), measured from the running page.
    private static final float ROWS_TOP = 533f;
    private LayoutParams rowsLpRef;
    /** A library's Recommended page starts its rows under the header; null / negative puts Home's own offset back. */
    void setRowsTopDp(float dp) {
        if (rowsLpRef == null) return;
        rowsLpRef.topMargin = dp(dp < 0 ? ROWS_TOP : dp);
        rowsView.setLayoutParams(rowsLpRef);
    }
    private static final float HEADER_H = 34f;
    private static final float CARDS_TOP = 62f;     // card top inside a row
    private static final float ROW_BELOW = 14f;     // rail padding under the cards
    private static final float ROW_GAP = 17f;
    private static final float CARD_GAP = 24f;
    private static final float RAIL_LEFT = 135f;    // first poster's left edge
    private static final float RAIL_PAD_TOP = 14f;  // room for the focus ring and grow
    /** Settings → Display look, set by the page: poster corner radius (dp), row marker, text scale, View more card. */
    static float radiusDp = 6f;

    /** The poster corner radius in pixels: radiusDp is in layout units (960 across the screen, 2 px each on a 1080p TV), like the Library grids. */
    static float radiusPx(Context c) {
        return radiusDp * c.getResources().getDisplayMetrics().widthPixels / 960f;
    }
    static String rowMarker = "play";
    /** The accent the row markers are drawn in (set with the page). */
    static int rowAccent = 0;
    static float textScale = 1f;
    static String viewMoreStyle = "tile";
    /** Settings: move around the rows like the official Plex app (focus pinned to the left edge, each row remembers its poster). */
    static boolean plexNav = false;
    /** The poster each row last had focus on (by row id): Up / Down returns to it in Plex-style navigation. */
    private final java.util.HashMap<String, Integer> rowMemory = new java.util.HashMap<>();

    /** A refresh while Home is on screen: only a same-shaped Home (same rows, same order) is taken, and only its posters change (new ones slide in). */
    boolean liveBind(List<Row> next) {
        if (rows.isEmpty() || !sameRowLayout(rows, next)) return false;
        bind(next);
        return true;
    }

    /**
     * A late server's rows (or Watchlist, Trailers, On Now arriving after the viewer started moving): every row already on screen stays exactly
     * as it is, in order, and the rows that are new are slipped in. Nothing already drawn is rebound, so the remote does not move. Returns false
     * (nothing changed) when an existing row is missing or reordered, or there is nothing new.
     */
    boolean insertRows(List<Row> next) {
        if (rows.isEmpty()) return false;
        List<Row> merged = new ArrayList<>();
        List<Integer> added = new ArrayList<>();
        int j = 0;
        for (Row n : next) {
            if (j < rows.size() && rows.get(j).id.equals(n.id)) { merged.add(rows.get(j)); j++; }
            else { merged.add(n); added.add(merged.size() - 1); }
        }
        if (added.isEmpty() && j == rows.size()) return false; // the same rows again (a retry with nothing new)
        if (j != rows.size()) {
            StringBuilder o = new StringBuilder(), n2 = new StringBuilder();
            for (Row r : rows) o.append(r.id).append(' ');
            for (Row r : next) n2.append(r.id).append(' ');
            android.util.Log.i("NativeHome", "insertRows declined (matched " + j + "/" + rows.size() + ") old=" + o + "new=" + n2);
            return false;
        }
        int focusRow = lastRow;
        rows = merged;
        for (int idx : added) {
            if (idx <= focusRow) focusRow++; // a row slipped in above the focused one: the focused row moved down a slot
            if (alignTarget >= 0 && idx <= alignTarget) alignTarget++;
            rowAdapter.notifyItemInserted(idx);
        }
        lastRow = focusRow;
        return true;
    }

    /** The page changed the look: redraw rows and cards. */
    void applyLook() {
        rowAdapter.notifyDataSetChanged();
    }
    private static final float FOCUS_SCALE = 1.042f;
    private static final long FOCUS_NOTIFY_MS = 140;
    private static final long BACKDROP_DELAY_MS = 110;
    /** Settings > Home rows > Plex-style row changes. */
    static boolean pageRows = false;
    private static final long HELD_ROW_MS = 220;
    private long rowChangedAt;
    private boolean rowHeld;

    private final Listener listener;
    private final NativeHomeImages images;
    private final float density;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService composer = Executors.newSingleThreadExecutor();

    private final BackdropView backdropView;
    private final RecyclerView rowsView;
    private final RecyclerView.RecycledViewPool cardPool = new RecyclerView.RecycledViewPool();
    private final Typeface titleFace;

    private List<Row> rows = new ArrayList<>();
    private final RowAdapter rowAdapter = new RowAdapter();
    private long lastActivityAt;
    /** When the last step of a held direction key was taken, and the last repeat that was taken (a held key is paced, and its picture preloading waits for it to rest). */
    private long lastStepAt, lastHeldAt;
    private static final long HOLD_STEP_MS = 95, HOLD_ROW_STEP_MS = 190;
    private boolean keyHeld() { return android.os.SystemClock.uptimeMillis() - lastHeldAt < 160; }
    private boolean holdPending;
    private final Runnable holdTimeout = () -> finishHold();
    private LinearLayoutManager rowsLm;
    private int alignTarget = -1;
    private int lastRow;
    private int lastCol;
    private int surface = NativeTheme.surface;
    private boolean surfaceTinted;
    /** Settings: focus ring colour (0 = default) and thickness factor (1 = normal), shared by the native views. */
    static int ringColor = 0;
    static float ringScale = 1f;
    private int accent = NativeTheme.accent;
    private int progressColor = NativeTheme.gold;
    private String shownBackdrop = "";
    private String wantedBackdrop = "";
    private static final String PLAIN = " plain";
    private static final String PLAIN_FAILED = " plain-failed";
    private Card pendingCard;
    private Row pendingRow;
    private int composeGen;

    private final Runnable applyBackdrop = new Runnable() {
        @Override
        public void run() {
            if (pendingCard != null) showBackdrop(pendingCard.backdrop);
        }
    };
    private final Runnable notifyFocus = new Runnable() {
        @Override
        public void run() {
            if (pendingCard != null && pendingRow != null) listener.onFocus(pendingRow.id, pendingCard.key);
        }
    };

    private NativeBillboardView billboard;
    /** The optional line at Home's top left (Settings > Home > Home greeting). */
    private TextView greeting;

    @Override
    protected void onVisibilityChanged(View changed, int visibility) {
        super.onVisibilityChanged(changed, visibility);
        if (changed == this && visibility == VISIBLE) syncGreeting();
    }

    /** Shows or hides the greeting for the current setting, time of day and page (Home itself only). */
    void syncGreeting() {
        if (greeting == null) return;
        String text = NativeChrome.greetingText(getContext());
        greeting.setText(text);
        greeting.setVisibility(text.isEmpty() || browseMode || detailsMode ? GONE : VISIBLE);
    }

    /** The Home billboard copy (JSON from the page), drawn above the backdrop and under the rows. */
    void setBillboard(String json) {
        if (billboard != null) billboard.set(json, accent);
    }

    boolean billboardOnScreen(String key) { return billboard != null && billboard.onScreen(key); }

    void clearBillboard() {
        NativeHero.INSTANCE.forget();
        if (billboard != null) billboard.clear();
    }

    NativeHomeView(Context context, NativeHomeImages images, Listener listener) {
        super(context);
        this.images = images;
        this.listener = listener;
        this.density = context.getResources().getDisplayMetrics().density;
        titleFace = font(context, 800);
        setBackgroundColor(surface);
        cardPool.setMaxRecycledViews(0, 30);

        backdropView = new BackdropView(context);
        addView(backdropView, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        if (NativeTheme.snow) {
            // Over the backdrop, under the copy and rows: Home and the title pages drawn over it, not Browse.
            addView(new NativeSnowView(context, () -> !browseMode),
                new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }
        if (NativeTheme.sky) { // a seasonal theme's bunting and its sky (fireworks, bats, embers, hearts, blossom)
            // New Year: fireworks, confetti and the bunting, in the same layer as the snow
            addView(new NativeFireworksView(context, () -> !browseMode),
                new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }

        billboard = new NativeBillboardView(context, images);
        billboard.gate = key -> {
            // Hold the copy only while Home's own picture for this very title is still on its way.
            Card c = pendingCard;
            if (detailsMode || browseMode || c == null || key == null || !key.equals(c.key)) return true;
            if (c.backdrop == null || c.backdrop.isEmpty()) return true;
            return c.backdrop.equals(shownBackdrop) || PLAIN_FAILED.equals(wantedBackdrop);
        };
        addView(billboard, NativeBillboardView.slot(density));

        greeting = new TextView(context);
        greeting.setTextColor(0xCCFFFFFF);
        greeting.setTypeface(font(context, 600));
        greeting.setIncludeFontPadding(false);
        greeting.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, 24f * density);
        greeting.setShadowLayer(6f * density, 0f, 1f * density, 0x99000000);
        FrameLayout.LayoutParams greetingLp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        greetingLp.leftMargin = Math.round(135f * density);
        greetingLp.topMargin = Math.round(40f * density);
        addView(greeting, greetingLp);
        syncGreeting();

        rowsView = new RecyclerView(context);
        // Rows are aligned by hand (see alignRow), so the default keep-it-visible scroll is off.
        rowsLm = new LinearLayoutManager(context, RecyclerView.VERTICAL, false) {
            @Override
            public boolean requestChildRectangleOnScreen(@NonNull RecyclerView parent, @NonNull View child,
                                                         @NonNull Rect rect, boolean immediate, boolean focusedChildVisible) {
                return false;
            }
        };
        rowsView.setLayoutManager(rowsLm);
        rowsView.setItemAnimator(null);
        rowsView.setHasFixedSize(true);
        rowsView.setItemViewCacheSize(3);
        rowsView.setOverScrollMode(View.OVER_SCROLL_NEVER);
        // Room under the last row: without it the list ends early, so the last row could not reach the top like
        // the others and the row above it stayed in view. Never seen (rows only move by alignRow, which snaps).
        rowsView.setClipToPadding(false);
        rowsView.addOnLayoutChangeListener((v, l, t, r, btm, ol, ot, or, ob) -> {
            int pad = Math.max(0, (btm - t) - dp(120));
            if (rowsView.getPaddingBottom() != pad) rowsView.post(() -> rowsView.setPadding(0, 0, 0, pad));
        });
        rowsView.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
        // Fast presses can scroll the focused poster away before its successor is laid out: Android then leaves the focus on the
        // list itself, where nothing is highlighted. Whenever a list ends up with it, the poster the remote is on takes it back.
        getViewTreeObserver().addOnGlobalFocusChangeListener((was, now) -> {
            if (!(now instanceof RecyclerView)) return;
            handler.removeCallbacks(rescueFocus);
            handler.postDelayed(rescueFocus, 80);
        });
        rowsView.setAdapter(rowAdapter);
        // A scroll that was cut short (data refreshed or focus moved mid-flight) must not leave the focused row
        // half hidden under the billboard: once things settle, snap it to the top.
        rowsView.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView recyclerView, int dx, int dy) {
                // Home always keeps the theme's tinsel, lights and banner, whichever row is focused (other pages let them step
                // aside while scrolled down, see NativeGarlandView.scrolled); this also brings them back if a page hid them
                NativeGarlandView.scrolled(recyclerView, false);
            }

            @Override
            public void onScrollStateChanged(@NonNull RecyclerView recyclerView, int newState) {
                if (newState != RecyclerView.SCROLL_STATE_IDLE || detailsMode || browseMode || rows.isEmpty()) return;
                if (findFocus() == null || lastRow < 0 || lastRow >= rows.size()) return;
                View v = rowsLm.findViewByPosition(lastRow);
                if (v != null && v.getTop() != 0) post(() -> alignRow(lastRow, false));
            }
        });
        LayoutParams rowsLp = new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        rowsLp.topMargin = dp(ROWS_TOP);
        rowsLpRef = rowsLp;
        addView(rowsView, rowsLp);
        setFocusable(false);
    }


    static Typeface font(Context context, int weight) {
        return NativeFonts.face(context, weight);
    }

    int dp(float value) {
        return Math.round(value * density);
    }

    // ----- data -----------------------------------------------------------------------

    /** {"surface":"6 10 16","accent":"247 198 0","rows":[{id,title,aspect,items:[{key,img,backdrop,progress,watched}]}]}. */
    List<Row> parse(String json) {
        List<Row> out = new ArrayList<>();
        try {
            JSONObject root = new JSONObject(json);
            // "Coloured fade" (detailsArtworkTint) also covers Home: off, Home fades into the page's dark floor.
            boolean tint = root.optBoolean("tint", true);
            boolean tintChanged = tint != homeTint;
            homeTint = tint;
            if (!homeTint && !detailsMode && !browseMode) {
                surface = rgb(root.optString("surface"), surface);
                surfaceTinted = true;
                post(() -> setBackgroundColor(surface));
            } else if (!surfaceTinted) {
                surface = rgb(root.optString("surface"), surface);
            }
            if (tintChanged && !detailsMode && !browseMode) {
                // Recompose the picture on screen with (or without) its own colour.
                final String current = shownBackdrop;
                post(() -> {
                    if (detailsMode || browseMode || current == null || current.isEmpty()) return;
                    wantedBackdrop = "";
                    showBackdrop(current);
                });
            }
            accent = rgb(root.optString("accent"), accent);
            rowAccent = accent;
            if (root.optBoolean("fresh", false)) {
                // A different screen's rows (a library after Home): nothing to remember.
                lastRowId = "";
                lastKey = "";
                pinRowId = "";
                pinKey = "";
                lastRow = 0;
                lastCol = 0;
            }
            JSONArray arr = root.optJSONArray("rows");
            if (arr == null) return out;
            for (int i = 0; i < arr.length(); i++) {
                JSONObject ro = arr.getJSONObject(i);
                Row row = new Row();
                row.id = ro.optString("id");
                row.title = ro.optString("title");
                String aspect = ro.optString("aspect", "2/3");
                row.aspect = "16/9".equals(aspect) ? 1 : "square".equals(aspect) ? 2 : 0;
                JSONArray items = ro.optJSONArray("items");
                if (items != null) {
                    for (int j = 0; j < items.length(); j++) {
                        JSONObject co = items.getJSONObject(j);
                        Card c = new Card();
                        c.key = co.optString("key");
                        c.img = co.optString("img");
                        c.backdrop = co.isNull("backdrop") ? "" : co.optString("backdrop");
                        c.progress = (float) co.optDouble("progress", 0);
                        c.watched = co.optBoolean("watched", false);
                        c.viewMore = co.optBoolean("viewMore", false);
                        c.spoiler = co.optBoolean("spoiler", false);
                        c.label = co.optString("label");
                        c.name = co.isNull("title") ? "" : co.optString("title");
                        c.tick = co.optString("tick", "bottom-left");
                        row.cards.add(c);
                    }
                }
                if (!row.cards.isEmpty()) out.add(row);
            }
        } catch (Throwable ignored) { SpLog.swallowed(ignored); }
        return out;
    }

    private static int rgb(String triple, int fallback) {
        try {
            String[] p = triple.trim().split("\\s+");
            if (p.length < 3) return fallback;
            return Color.rgb(Integer.parseInt(p[0]), Integer.parseInt(p[1]), Integer.parseInt(p[2]));
        } catch (Throwable t) {
            return fallback;
        }
    }

    private boolean restoringFocus;
    private final Runnable rescueFocus = () -> {
        if (!NativeHomeView.this.inputBlocked && findFocus() instanceof RecyclerView) restoreFocus();
    };
    private String lastRowId = "";
    private String lastKey = "";
    private String pinRowId = "";
    private String pinKey = "";
    private final Runnable restoreDone = () -> restoringFocus = false;

    void bind(List<Row> next) {
        if (sameRows(rows, next)) return;
        // A live refresh (Plex reported a scan or a playback change) usually changes a card or two. Same rows in the
        // same order: update just those rows in place. Rebuilding every row redrew every poster, which flashed Home.
        if (sameRowLayout(rows, next) && !rows.isEmpty()) {
            List<Row> before = rows;
            final boolean hadFocusNow = hasFocusInside();
            rows = next;
            for (int i = 0; i < next.size(); i++) {
                if (!sameRow(before.get(i), next.get(i))) rowAdapter.notifyItemChanged(i);
            }
            keepFocusedPoster(hadFocusNow);
            return;
        }
        boolean hadFocus = hasFocusInside();
        int keepRow = lastRow;
        int keepCol = lastCol;
        rows = next;
        setBackgroundColor(surface);
        if (!rows.isEmpty()) {
            // Rebuilding the lists drops the focused card, and Android then hands focus to whichever card it
            // finds first (another row: the random jump). Remember the spot, ignore those strays, put focus back.
            // Same poster by id when the lists changed shape (a new item ahead of it, a row added above).
            // A row can be missing for a moment (Home redraws with Watchlist still loading): keep wanting the poster
            // that was open (pinned) instead of taking whatever now sits at its index, until its row is back or the
            // user moves.
            String wantRow = !pinRowId.isEmpty() ? pinRowId : lastRowId;
            String wantKey = !pinRowId.isEmpty() ? pinKey : lastKey;
            if (!wantRow.isEmpty()) {
                boolean found = false;
                for (int i = 0; i < rows.size(); i++) {
                    if (!rows.get(i).id.equals(wantRow)) continue;
                    found = true;
                    keepRow = i;
                    List<Card> cs = rows.get(i).cards;
                    for (int j = 0; j < cs.size(); j++) {
                        if (cs.get(j).key.equals(wantKey)) {
                            // first in the row and something new came in front of it: stay first (see keepFocusedPoster)
                            if (hadFocus && lastCol == 0 && j > 0 && pinRowId.isEmpty()) { wantKey = cs.get(0).key; j = 0; }
                            keepCol = j;
                            break;
                        }
                    }
                    break;
                }
                if (found) {
                    pinRowId = "";
                    pinKey = "";
                    lastRowId = wantRow;
                    lastKey = wantKey;
                } else {
                    pinRowId = wantRow;
                    pinKey = wantKey;
                }
            }
            keepRow = Math.min(keepRow, rows.size() - 1);
            keepCol = Math.min(keepCol, rows.get(keepRow).cards.size() - 1);
            lastRow = keepRow;
            lastCol = keepCol;
            if (hadFocus) {
                restoringFocus = true;
                handler.removeCallbacks(restoreDone);
                handler.postDelayed(restoreDone, 1200);
            }
        }
        rowAdapter.notifyDataSetChanged();
        if (rows.isEmpty()) return;
        showBackdrop(rows.get(lastRow).cards.get(lastCol).backdrop);
        if (hadFocus) {
            focusAt(keepRow, keepCol);
        } else if (!detailsMode && !browseMode) {
            // Not focused right now (Home still coming back), but a row may have been added above the remembered
            // one: keep that row lined up so it is on screen when focus lands.
            final int alignTo = keepRow;
            rowsView.post(() -> alignRow(alignTo, false));
        }
    }

    /**
     * A refresh updated posters in place (Continue Watching gained an item at the front, one was watched and dropped):
     * the slot that had focus now shows another poster, or is gone. Follow the focused poster by id so focus stays on it;
     * if it left the row, stay on the same slot (clamped). Runs once per refresh, never on a key press.
     */
    private void keepFocusedPoster(boolean hadFocus) {
        if (!hadFocus || rows.isEmpty() || detailsMode || browseMode) return;
        int r = Math.max(0, Math.min(lastRow, rows.size() - 1));
        List<Card> cs = rows.get(r).cards;
        if (cs.isEmpty()) return;
        int at = -1;
        if (!lastKey.isEmpty() && rows.get(r).id.equals(lastRowId)) {
            for (int j = 0; j < cs.size(); j++) {
                if (cs.get(j).key.equals(lastKey)) { at = j; break; }
            }
        }
        // Resting on the row's first card as a new title slides in ahead of it: the remote stays first, on the new one.
        final boolean front = lastCol == 0 && at > 0;
        if (front) { at = 0; lastKey = cs.get(0).key; }
        int c = at >= 0 ? at : Math.max(0, Math.min(lastCol, cs.size() - 1));
        final boolean moved = front || r != lastRow || c != lastCol;
        lastRow = r;
        lastCol = c;
        if (at < 0 && c < cs.size()) lastKey = cs.get(c).key;
        final int fr = r;
        final int fc = c;
        // Once the rows have re-laid out: if the poster moved slot, or focus fell off with a removed poster, put it back.
        rowsView.post(() -> {
            if (detailsMode || browseMode || rows.isEmpty() || fr >= rows.size()) return;
            if (!moved && findFocus() != null) {
                rowsView.removeCallbacks(syncFocused);
                rowsView.postDelayed(syncFocused, SYNC_MS);
                return;
            }
            restoringFocus = true;
            handler.removeCallbacks(restoreDone);
            handler.postDelayed(restoreDone, 1200);
            focusAt(fr, fc);
            rowsView.removeCallbacks(syncFocused);
            rowsView.postDelayed(syncFocused, SYNC_MS);
        });
    }

    /** After the cards have re-laid out. */
    private static final long SYNC_MS = 400;

    /**
     * A refresh can put a different title in the card the remote is on without any focus event, which left the old
     * title's logo, description and picture up: read what the focused card shows now and follow it.
     */
    private final Runnable syncFocused = this::followFocusedCard;

    private void followFocusedCard() {
        View f = findFocus();
        if (!(f instanceof CardView) || detailsMode || browseMode || rows.isEmpty()) return;
        CardView view = (CardView) f;
        if (!(view.getParent() instanceof RecyclerView) || view.row == null) return;
        RecyclerView rail = (RecyclerView) view.getParent();
        int col = rail.getChildAdapterPosition(view);
        for (Row row : rows) {
            if (!row.id.equals(view.row.id) || col < 0 || col >= row.cards.size()) continue;
            Card card = row.cards.get(col);
            if (pendingCard != null && card.key.equals(pendingCard.key) && java.util.Objects.equals(card.backdrop, pendingCard.backdrop)) return;
            onCardFocused(rows.indexOf(row), col, row, card, (View) rail.getParent());
            return;
        }
    }

    /** Same rows (ids, titles, shapes) in the same order; the cards in them may differ. */
    private static boolean sameRowLayout(List<Row> a, List<Row> b) {
        if (a.size() != b.size()) return false;
        for (int i = 0; i < a.size(); i++) {
            Row x = a.get(i);
            Row y = b.get(i);
            if (!x.id.equals(y.id) || !x.title.equals(y.title) || x.aspect != y.aspect) return false;
        }
        return true;
    }

    private static boolean sameCard(Card c, Card d) {
        return c.key.equals(d.key) && c.img.equals(d.img) && c.progress == d.progress
            && c.viewMore == d.viewMore && c.spoiler == d.spoiler && c.label.equals(d.label)
            && c.watched == d.watched && c.tick.equals(d.tick);
    }

    private static boolean sameRow(Row x, Row y) {
        if (x.cards.size() != y.cards.size()) return false;
        for (int j = 0; j < x.cards.size(); j++) {
            if (!sameCard(x.cards.get(j), y.cards.get(j))) return false;
        }
        return true;
    }

    private static boolean sameRows(List<Row> a, List<Row> b) {
        if (a.size() != b.size()) return false;
        for (int i = 0; i < a.size(); i++) {
            Row x = a.get(i);
            Row y = b.get(i);
            if (!x.id.equals(y.id) || !x.title.equals(y.title) || x.aspect != y.aspect || x.cards.size() != y.cards.size()) return false;
            for (int j = 0; j < x.cards.size(); j++) {
                Card c = x.cards.get(j);
                Card d = y.cards.get(j);
                if (!c.key.equals(d.key) || !c.img.equals(d.img) || c.progress != d.progress
                    || c.viewMore != d.viewMore || c.spoiler != d.spoiler || !c.label.equals(d.label)
                    || c.watched != d.watched || !c.tick.equals(d.tick)) return false;
            }
        }
        return true;
    }

    /** Put focus back where it was (or on the first poster). */
    void restoreFocus() {
        if (rows.isEmpty()) return;
        // A title page / Browse is showing: the rows are hidden behind it. Focusing a hidden poster stole the remote
        // from that page (and moved the spot Home comes back to).
        if (detailsMode || browseMode || rowsView.getVisibility() != VISIBLE) return;
        // The rows may have changed while a title was open (Continue Watching after watching): stay in range.
        int r = Math.max(0, Math.min(lastRow, rows.size() - 1));
        int n = rows.get(r).cards.size();
        int c = n > 0 ? Math.max(0, Math.min(lastCol, n - 1)) : 0;
        focusNow(r, c);
        focusAt(r, c);
    }

    /**
     * The card is normally still there when Home comes back: give it the remote before the first frame, ring and size
     * in place. Waiting for {@link #focusAt} drew it bare for a moment and then grew the ring in again, a visible blink.
     */
    private void focusNow(int r, int c) {
        RecyclerView.ViewHolder vh = rowsView.findViewHolderForAdapterPosition(r);
        if (!(vh instanceof RowHolder)) return;
        RecyclerView.ViewHolder card = ((RowHolder) vh).cards.findViewHolderForAdapterPosition(c);
        if (card == null || !card.itemView.requestFocus()) return;
        card.itemView.animate().cancel();
        card.itemView.setScaleX(FOCUS_SCALE);
        card.itemView.setScaleY(FOCUS_SCALE);
    }

    /** Where the remote is: {row, column}. */
    int[] focusPos() {
        return new int[] { lastRow, lastCol };
    }

    /** Put the remote on (r, c) again (a menu over Home closed). */
    void focusPos(int r, int c) {
        if (rows.isEmpty() || detailsMode || browseMode || rowsView.getVisibility() != VISIBLE) return;
        r = Math.max(0, Math.min(r, rows.size() - 1));
        int n = rows.get(r).cards.size();
        // focusAt reads the remembered spot, which the focus falling back to the first poster while the menu was up has overwritten
        lastRow = r;
        lastCol = n > 0 ? Math.max(0, Math.min(c, n - 1)) : 0;
        if (n > 0) { lastKey = rows.get(r).cards.get(lastCol).key; lastRowId = rows.get(r).id; }
        restoringFocus = true; // a stray focus on the first poster while we move must not overwrite the spot
        focusAt(r, n > 0 ? Math.max(0, Math.min(c, n - 1)) : 0);
    }

    boolean hasFocusInside() {
        return findFocus() != null;
    }

    private void focusAt(int r, int c) {
        focusAt(r, c, 12, focusGen);
    }

    /** Bumped when the user moves: a focus put-back still waiting to land must not undo that move. */
    private int focusGen;

    private void focusAt(int r0, int c0, int tries) {
        focusAt(r0, c0, tries, focusGen);
    }

    /**
     * Coming back from a title the rows may not be laid out yet (they were hidden): the row / card holder is not there
     * on the first pass. Try again for a moment instead of giving up, which left nothing focused at all on Home.
     */
    private void focusAt(int r0, int c0, int tries, int gen) {
        if (gen != focusGen) return;
        rowsView.scrollToPosition(r0);
        rowsView.post(() -> {
            if (gen != focusGen) return;
            // The rows can be rebuilt between the request and now (Watchlist arriving moves every row below it):
            // aim at the remembered poster as it stands now, not the row number from when this was asked.
            if (rows.isEmpty()) return;
            final int r = Math.max(0, Math.min(lastRow, rows.size() - 1));
            final int n = rows.get(r).cards.size();
            final int c = n > 0 ? Math.max(0, Math.min(lastCol, n - 1)) : 0;
            if (r != r0) rowsView.scrollToPosition(r);
            RecyclerView.ViewHolder vh = rowsView.findViewHolderForAdapterPosition(r);
            if (!(vh instanceof RowHolder)) {
                if (tries > 0) rowsView.postDelayed(() -> focusAt(r, c, tries - 1, gen), 50);
                return;
            }
            RowHolder holder = (RowHolder) vh;
            scrollCardsTo(holder.cards, c);
            holder.cards.post(() -> {
                if (gen != focusGen) return;
                RecyclerView.ViewHolder card = holder.cards.findViewHolderForAdapterPosition(c);
                if (card == null && tries > 0) {
                    rowsView.postDelayed(() -> focusAt(r, c, tries - 1, gen), 50);
                    return;
                }
                if (card != null) {
                    // Back from a title the poster can still hold focus from before (it kept it while hidden): a
                    // requestFocus is then a no-op, so its ring and the billboard text never came back. Re-apply them.
                    if (card.itemView.isFocused() && card.itemView instanceof CardView) ((CardView) card.itemView).reassertFocus();
                    else card.itemView.requestFocus();
                }
                alignRow(r, false);
                // The rows may still be re-laying out (a row just came back above): line it up again once they have.
                rowsView.post(() -> alignRow(r, false));
                rowsView.postDelayed(() -> { if (lastRow == r) alignRow(r, false); }, 160);
                restoringFocus = false;
                // Tell the page again once it has settled: its billboard may have mounted after the first report and
                // would otherwise show the row's first title.
                handler.postDelayed(notifyFocus, 650);
            });
        });
    }

    /** New fade colour from the web page: repaint the backdrop with it. */
    void setSurfaceColor(String triple) {
        // A title page with the tint on takes its colour from its own picture (and tells the page): ignore the page's guess.
        if (detailsMode && detailsTint) return;
        int next = rgb(triple, surface);
        if (next == surface && surfaceTinted) return;
        surfaceTinted = true;
        surface = next;
        setBackgroundColor(surface);
        String url = wantedBackdrop;
        if (url == null || url.isEmpty()) return;
        wantedBackdrop = "";
        showBackdrop(url);
    }

    // ----- details backdrop -----------------------------------------------------------

    private boolean detailsMode;
    private boolean detailsFade;
    private boolean detailsTint = true;
    /** Home's fade takes the picture's colour (the "Coloured fade" setting); off keeps the dark floor. */
    private boolean homeTint = true;

    /** The rows are about to come back: ignore focus Android hands out by itself until our poster has it. */
    void beginRestore() {
        restoringFocus = true;
        handler.removeCallbacks(restoreDone);
        handler.postDelayed(restoreDone, 1500);
    }

    private boolean inputBlocked;
    private NativeBrowseGrid browse;
    private boolean browseMode;

    /** The library Browse grid lives in this view (behind the page, like the rows). */
    void attachBrowse(NativeBrowseGrid grid) {
        browse = grid;
        addView(grid, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    boolean isBrowseMode() {
        return browseMode;
    }

    /** Browse page: the page colour and the grid, no rows and no backdrop picture. */
    void enterBrowse(String triple) {
        browseMode = true;
        detailsMode = false;
        syncGreeting();
        composeGen++; // a details backdrop still loading must not land on the grid
        rowsView.setVisibility(INVISIBLE);
        backdropView.setTranslationY(0);
        backdropView.setImage(null, false);
        wantedBackdrop = "";
        shownBackdrop = "";
        surface = rgb(triple, surface);
        surfaceTinted = true;
        setBackgroundColor(surface);
    }

    /** Back to Home's rows (or away): the grid is emptied. */
    void leaveBrowse() {
        if (!browseMode) return;
        browseMode = false;
        syncGreeting();
        if (browse != null) browse.clear();
        rowsView.setVisibility(VISIBLE);
    }

    /** How far the sidebar has slid the page right (dp); the rows only take focus with it closed, so any focus resets it. */
    private float rowsShift;

    /** Sidebar open: no focus inside the rows, keys go elsewhere. */
    void setBlocked(boolean blocked) {
        inputBlocked = blocked;
        if (browse != null) browse.setBlocked(blocked);
        rowsView.setDescendantFocusability(blocked ? ViewGroup.FOCUS_BLOCK_DESCENDANTS : ViewGroup.FOCUS_AFTER_DESCENDANTS);
        if (blocked) rowsView.clearFocus();
    }

    /** The sidebar slid the page right by {@code px} (web: rail left 6.75rem -> 18.5rem): the rows follow it. */
    void setRowsShift(float px) {
        rowsShift = px;
        if (browse != null) browse.setShift(px);
        if (billboard != null) billboard.setShift(px);
        if (greeting != null) greeting.animate().translationX(dp(px)).setDuration(NativeMotion.dur(180)).setInterpolator(new DecelerateInterpolator()).start();
        rowsView.animate().cancel();
        rowsView.animate().translationX(dp(px)).setDuration(NativeMotion.dur(180)).setInterpolator(new DecelerateInterpolator()).start();
    }

    boolean isDetailsMode() {
        return detailsMode;
    }

    /** Movie / show page: just the picture (the page's own scrims draw over it) on the page colour, no rows. */
    void enterDetails(String url, String triple) {
        enterDetails(url, triple, true);
    }

    /** {@code cinematic}: on a fresh entry the picture drifts in (a slow settle from slightly zoomed) and the text fades up. */
    void enterDetails(String url, String triple, boolean tint, boolean cinematic) {
        boolean already = detailsMode;
        enterDetails(url, triple, tint);
        if (cinematic && !already) {
            NativeDetailsText.introNext = true;
            // A slow push-in from the picture as it already is (Home's, mid-dissolve): starting zoomed made the whole picture jump
            // outwards the moment the page opened, right after it had dissolved in.
            backdropView.animate().cancel();
            backdropView.setScaleX(1f);
            backdropView.setScaleY(1f);
            backdropView.animate().scaleX(1.06f).scaleY(1.06f).setDuration(9000)
                .setInterpolator(new android.view.animation.DecelerateInterpolator(1.6f)).start();
        }
    }

    /** {@code tint}: fade into the picture's own colour like Home ("Match page colour to artwork"); off fades into the page's dark floor. */
    void enterDetails(String url, String triple, boolean tint) {
        detailsTint = tint;
        leaveBrowse();
        boolean already = detailsMode;
        // Coming from Home's own picture: dissolve into the page's version instead of a hard swap.
        detailsFade = already || !shownBackdrop.isEmpty();
        detailsMode = true;
        syncGreeting();
        rowsView.setVisibility(INVISIBLE);
        if (!already) backdropView.setTranslationY(0);
        int next = rgb(triple, surface);
        surface = next;
        surfaceTinted = true;
        setBackgroundColor(surface);
        wantedBackdrop = "";
        showBackdrop(url);
    }

    /** A title page about to show a different picture: drop the previous one (page colour) so it never shows under the new page. */
    void blankIfNewPicture(String url) {
        if (!detailsMode) return; // from Home the billboard's picture stays and dissolves into the page's (enterDetails fades), no dark gap
        if (url == null || url.equals(shownBackdrop)) return;
        composeGen++;
        wantedBackdrop = "";
        shownBackdrop = "";
        Bitmap plain = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888);
        plain.eraseColor(surface);
        backdropView.setImage(plain, false);
    }

    /** Page scrolled: the picture follows. {@code screens} is its top edge in screen heights (negative = up). */
    void setDetailsScroll(float screens) {
        if (detailsMode) backdropView.setTranslationY(screens * getHeight());
    }

    /** Back to Home's rows and fade. */
    void leaveDetails() {
        if (!detailsMode) return;
        detailsMode = false;
        syncGreeting();
        NativeDetailsText.introNext = false;
        backdropView.animate().cancel();
        // eased back rather than snapped, so Home's picture does not jump when the page closes
        if (backdropView.getScaleX() != 1f) backdropView.animate().scaleX(1f).scaleY(1f).setDuration(NativeMotion.dur(220)).start();
        beginRestore();
        rowsView.setVisibility(VISIBLE);
        backdropView.setTranslationY(0);
        wantedBackdrop = "";
        if (!rows.isEmpty() && lastRow < rows.size() && lastCol < rows.get(lastRow).cards.size()) {
            showBackdrop(rows.get(lastRow).cards.get(lastCol).backdrop);
        }
        if (onLeaveDetails != null) onLeaveDetails.run();
    }

    /** Run when Home is back from a title page: rows refreshed while it was away are applied then. */
    Runnable onLeaveDetails;

    // ----- backdrop -------------------------------------------------------------------

    /** A row has just changed with "Plex-style row changes" on: the picture crossfades along with the move. */
    private boolean pageChange() {
        return pageRows && !detailsMode && !browseMode && !NativeMotion.reduce && android.os.SystemClock.uptimeMillis() - rowChangedAt < 600L;
    }

    private void showBackdrop(String url) {
        if (url == null || url.isEmpty()) {
            showPlainBackdrop(0xFF1B1B1E, PLAIN);
            return;
        }
        showBackdropImage(url);
    }

    /** A solid colour in place of a picture; the key keeps repeat calls from redrawing it. */
    private void showPlainBackdrop(final int color, String key) {
        {
            if (key.equals(wantedBackdrop)) return;
            wantedBackdrop = key;
            shownBackdrop = "";
            final int gen = ++composeGen;
            final int w = getWidth() > 0 ? getWidth() : dp(1920);
            final int h = getHeight() > 0 ? getHeight() : dp(1080);
            final boolean fadeNow = detailsMode && detailsFade || pageChange();
            composer.execute(() -> {
                Bitmap plain = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                plain.eraseColor(color);
                post(() -> {
                    if (gen != composeGen) return;
                    backdropView.setImage(plain, fadeNow, detailsMode ? 450 : (int) NativeBillboardView.PAGE_MS);
                });
            });
        }
    }

    private void showBackdropImage(String url) {
        if (url.equals(wantedBackdrop)) return;
        wantedBackdrop = url;
        final int gen = ++composeGen;
        final int w = getWidth() > 0 ? getWidth() : dp(1920);
        final int h = getHeight() > 0 ? getHeight() : dp(1080);
        images.get(url, w, h, bitmap -> {
            if (bitmap == null) {
                // A failed load must not block the next try for this picture.
                if (gen == composeGen && url.equals(wantedBackdrop)) {
                    // A picture that will not load: plain black, not the previous title's picture.
                    showPlainBackdrop(0xFF000000, PLAIN_FAILED);
                    if (billboard != null && pendingCard != null) billboard.release(pendingCard.key);
                }
                return;
            }
            if (gen != composeGen) return;
            final int surfaceNow = surface;
            // Title pages get Home's fade too: same gradients, colour taken from the picture (not raw + page colour).
            final boolean detailsNow = detailsMode;
            final boolean pickNow = detailsMode ? detailsTint : homeTint;
            final boolean fadeNow = detailsMode && detailsFade || pageChange();
            composer.execute(() -> {
                final int[] tone = new int[]{surfaceNow};
                Bitmap composed = BackdropView.compose(bitmap, w, h, surfaceNow, false, tone, pickNow);
                post(() -> {
                    if (gen != composeGen) return;
                    shownBackdrop = url;
                    // The copy's shadow takes a deep shade of the colour this picture fades into (not black).
                    PageShade.setSurface(tone[0]);
                    if (detailsNow && detailsMode) {
                        // The page below the picture (and the native view behind it as the page scrolls) in the same colour.
                        surface = tone[0];
                        surfaceTinted = true;
                        setBackgroundColor(surface);
                        listener.onDetailsSurface(Color.red(surface) + " " + Color.green(surface) + " " + Color.blue(surface));
                    }
                    backdropView.setImage(composed, fadeNow, detailsMode ? 450 : (int) NativeBillboardView.PAGE_MS);
                    if (billboard != null && pendingCard != null && url.equals(pendingCard.backdrop)) billboard.release(pendingCard.key);
                });
            });
        });
    }

    // ----- focus ----------------------------------------------------------------------

    private static final long HERO_SETTLE_MS = 800;
    private int settleTries;
    /** The billboard copy is checked against the focused card once the remote has rested: if it still shows another title, it is redrawn (a few tries). */
    private final Runnable heroSettle = this::settleHero;

    private void settleHero() {
        Card c = pendingCard;
        if (billboard == null || c == null || detailsMode || browseMode || getVisibility() != VISIBLE) return;
        if (!NativeHero.INSTANCE.shouldShow(c.key) || billboard.showing(c.key)) { settleTries = 0; return; }
        android.util.Log.w("NativeBoot", "hero settle: billboard was not showing " + c.key + ", redrawn (try " + (settleTries + 1) + ")");
        NativeHero.INSTANCE.refocus(c.key);
        if (++settleTries < 4) handler.postDelayed(heroSettle, 600);
    }

    private void onCardFocused(int boundRowIndex, int col, Row row, Card card, View rowView) {
        // The row's number as it is now: a row slipped in above it (insertRows) leaves cards that were bound earlier holding the old number
        int rowIndex = rows.indexOf(row);
        if (rowIndex < 0) rowIndex = boundRowIndex;
        // The rows hold focus, so the sidebar is shut: if the page is still slid over for it (the sidebar's close never
        // reached us), bring it back instead of leaving the picture and rows pushed across the screen.
        if (rowsShift != 0f && !inputBlocked && !detailsMode && !browseMode) setRowsShift(0f);
        if (restoringFocus && (rowIndex != lastRow || col != lastCol)) return;
        boolean rowChanged = rowIndex != lastRow;
        // not rowChanged: a press moved by moveTo() has already recorded the new row's number
        if (billboard != null && !restoringFocus && !card.key.equals(lastKey)) billboard.moved();
        if (!row.id.equals(lastRowId)) {
            int from = -1;
            for (int i = 0; i < rows.size(); i++) if (rows.get(i).id.equals(lastRowId)) { from = i; break; }
            long now = android.os.SystemClock.uptimeMillis();
            rowHeld = now - rowChangedAt < HELD_ROW_MS;
            rowChangedAt = now;
            // the title block goes with the row it belonged to (a restore after a redraw is not a press)
            if (pageRows && !restoringFocus && !detailsMode && !browseMode && billboard != null && from >= 0 && !card.key.equals(lastKey)) billboard.leave(rowIndex > from);
        }
        lastRowId = row.id;
        rowMemory.put(row.id, col);
        lastKey = card.key;
        lastRow = rowIndex;
        lastCol = col;
        pendingCard = card;
        pendingRow = row;
        handler.removeCallbacks(applyBackdrop);
        // A picture that is already decoded needs no settling delay: it changes with the focus.
        handler.postDelayed(applyBackdrop, images.cached(card.backdrop) ? 0 : BACKDROP_DELAY_MS);
        handler.removeCallbacks(notifyFocus);
        handler.postDelayed(notifyFocus, FOCUS_NOTIFY_MS);
        // Whatever happened to the copy on the way (parked, dropped, a late redraw), it must end up showing this card.
        settleTries = 0;
        handler.removeCallbacks(heroSettle);
        handler.postDelayed(heroSettle, HERO_SETTLE_MS);
        // the title block does not wait for the remote to rest: held or fast presses would leave it blank
        if (!detailsMode && !restoringFocus) NativeHero.INSTANCE.focus(card.key);
        if (rowChanged || rowView.getTop() != 0) alignRow(rowIndex, true);
        // Warm the next posters so Right never waits on the network. A held key moves on every few milliseconds: warm once it rests.
        if (keyHeld()) {
            warmRow = row; warmCol = col; warmRowIndex = rowIndex;
            handler.removeCallbacks(warmLater);
            handler.postDelayed(warmLater, 180);
        } else {
            handler.removeCallbacks(warmLater);
            warmAround(row, rowIndex, col);
        }
    }

    private Row warmRow;
    private int warmCol, warmRowIndex;
    private final Runnable warmLater = new Runnable() {
        @Override
        public void run() {
            if (warmRow != null && !detailsMode && !browseMode) warmAround(warmRow, rows.indexOf(warmRow) >= 0 ? rows.indexOf(warmRow) : warmRowIndex, warmCol);
        }
    };

    private void warmAround(Row row, int rowIndex, int col) {
        images.cancelWarm();
        int[] size = cardSize(row.aspect);
        // the next five and the previous five in this row, and the first five of the row above and below, so nothing pops in as it scrolls on
        // wide (16:9) pictures are bigger, so they are warmed further ahead
        int reach = row.aspect == 1 ? 10 : 6;
        for (int d = 1; d <= reach; d++) {
            if (col + d < row.cards.size()) images.prefetch(row.cards.get(col + d).img, size[0], size[1]);
            if (d <= 5 && col - d >= 0) images.prefetch(row.cards.get(col - d).img, size[0], size[1]);
        }
        for (int near = -1; near <= 1; near += 2) {
            int nr = rowIndex + near;
            if (nr < 0 || nr >= rows.size()) continue;
            Row other = rows.get(nr);
            int[] os = cardSize(other.aspect);
            for (int i = 0; i < 5 && i < other.cards.size(); i++) images.prefetch(other.cards.get(i).img, os[0], os[1]);
        }
        // And the backdrops of the posters next to this one, so stepping along a row swaps the picture at once.
        int bw = getWidth() > 0 ? getWidth() : dp(1920);
        int bh = getHeight() > 0 ? getHeight() : dp(1080);
        // Home: the card Up or Down would land on has its picture, title logo and studio mark ready before the press.
        if (!detailsMode && !browseMode && billboard != null) {
            List<String> soon = new ArrayList<>();
            for (int step : new int[]{1, -1, 2}) {
                int nr = rowIndex + step;
                if (nr < 0 || nr >= rows.size()) continue;
                Row other = rows.get(nr);
                if (other.cards.isEmpty()) continue;
                Integer held = rowMemory.get(other.id);
                Card landing = other.cards.get(Math.max(0, Math.min(held == null ? 0 : held, other.cards.size() - 1)));
                if (step != 2) images.prefetch(landing.backdrop, bw, bh);
                soon.add(landing.key);
            }
            for (int d = 1; d <= 4; d++) if (col + d < row.cards.size()) soon.add(row.cards.get(col + d).key);
            if (col > 0) soon.add(row.cards.get(col - 1).key);
            NativeHero.INSTANCE.warmCards(soon, billboard::warmLogo);
        }
        int back = 2;
        int ahead = 3;
        for (int i = col - back; i <= col + ahead; i++) {
            if (i == col || i < 0 || i >= row.cards.size()) continue;
            images.prefetch(row.cards.get(i).backdrop, bw, bh);
        }
    }

    /** Keep the focused row at the top of the rails area. */
    private void alignRow(int position, boolean animate) {
        if (rowsLm == null || position < 0) return;
        if (!animate) {
            alignTarget = position;
            // A smooth scroll still running towards another row (an earlier, wrong spot) would carry on past this.
            rowsView.stopScroll();
            rowsLm.scrollToPositionWithOffset(position, 0);
            return;
        }
        // Same row already on its way: leave the running scroll alone (re-targeting mid-flight is what bounced).
        if (position == alignTarget && rowsView.getScrollState() != RecyclerView.SCROLL_STATE_IDLE) return;
        alignTarget = position;
        // Plex-style row changes: one eased move, the same length as the title block's. A held key keeps the quick scroll below.
        View target = pageRows && !rowHeld && !NativeMotion.reduce ? rowsLm.findViewByPosition(position) : null;
        if (target != null) {
            rowsView.stopScroll();
            rowsView.smoothScrollBy(0, target.getTop() - rowsView.getPaddingTop(), new android.view.animation.AccelerateDecelerateInterpolator(), (int) NativeBillboardView.PAGE_MS);
            return;
        }
        LinearSmoothScroller scroller = new LinearSmoothScroller(rowsView.getContext()) {
            @Override
            protected int getVerticalSnapPreference() {
                return SNAP_TO_START;
            }

            @Override
            protected int calculateTimeForDeceleration(int dx) {
                return 170;
            }

            @Override
            protected int calculateTimeForScrolling(int dx) {
                return 170;
            }
        };
        scroller.setTargetPosition(position);
        rowsLm.startSmoothScroll(scroller);
    }

    /** Card size in px (dp): portrait 220 x 330, landscape 23.5rem wide at 16:9, square 275. */
    int[] cardSize(int aspect) {
        if (aspect == 1) return new int[]{dp(470), dp(264.4f)};
        if (aspect == 2) return new int[]{dp(275), dp(275)};
        return new int[]{dp(220), dp(330)};
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (inputBlocked) return false;
        if (browseMode && browse != null) return browse.dispatchKeyEvent(event);
        int code = event.getKeyCode();
        // Rows rebuilt under the user (the full Home arriving after the fast one on a slow box): their own
        // Left / Right / Up / Down wins. Waiting out the put-back ignored these presses and then jumped focus back.
        if (restoringFocus && event.getAction() == KeyEvent.ACTION_DOWN && findFocus() != null
            && (code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT
                || code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_DOWN)) {
            focusGen++;
            restoringFocus = false;
            handler.removeCallbacks(restoreDone);
        }
        boolean confirmKey = code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER
            || code == KeyEvent.KEYCODE_NUMPAD_ENTER || code == KeyEvent.KEYCODE_BUTTON_A;
        if (holdPending && (confirmKey || code == KeyEvent.KEYCODE_MENU)) {
            // The menu is opening on the web side: this press stays here until it is let go, so its
            // release (or repeats) cannot press anything inside that menu.
            if (event.getAction() == KeyEvent.ACTION_UP) finishHold();
            return true;
        }
        if (code == KeyEvent.KEYCODE_MENU) {
            // Menu key = the long-press menu, like the web poster.
            View focused = findFocus();
            if (focused instanceof CardView) {
                if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) focused.performLongClick();
                return true;
            }
        }
        boolean dpad = code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT
            || code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_DOWN;
        if (dpad && event.getAction() == KeyEvent.ACTION_DOWN && !rows.isEmpty()) NativeBoot.INSTANCE.userMoved(); // from here Home stays as drawn
        if (!dpad || rows.isEmpty() || findFocus() == null) return super.dispatchKeyEvent(event);
        if (event.getAction() != KeyEvent.ACTION_DOWN) return true;
        // A held key repeats faster than a poster or a row can slide: take the steps at the pace the slide can show,
        // so the motion stays even instead of restarting every few milliseconds.
        long tNow = android.os.SystemClock.uptimeMillis();
        boolean repeating = event.getRepeatCount() > 0;
        if (repeating) {
            boolean sideways = code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT;
            if (tNow - lastStepAt < (sideways ? HOLD_STEP_MS : HOLD_ROW_STEP_MS)) return true;
            lastHeldAt = tNow;
        }
        lastStepAt = tNow;
        long now = event.getEventTime();
        if (now - lastActivityAt > 250) {
            lastActivityAt = now;
            listener.onActivity();
        }
        // Our own grid walk: Android's focus search guesses neighbours from screen geometry and
        // loses the plot on recycled rows and held keys. Row and column are tracked explicitly.
        int r = Math.max(0, Math.min(lastRow, rows.size() - 1));
        int c = Math.max(0, Math.min(lastCol, rows.get(r).cards.size() - 1));
        switch (code) {
            case KeyEvent.KEYCODE_DPAD_LEFT:
                if (c == 0) {
                    if (event.getRepeatCount() == 0) listener.onEdgeLeft();
                    return true;
                }
                c--;
                break;
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                if (c >= rows.get(r).cards.size() - 1) return true;
                c++;
                break;
            case KeyEvent.KEYCODE_DPAD_UP:
                if (r == 0) {
                    if (event.getRepeatCount() == 0) listener.onEdgeUp();
                    return true;
                }
                r--;
                c = plexNav ? rememberedCol(r) : columnUnder(r, c);
                break;
            default:
                if (r >= rows.size() - 1) return true;
                r++;
                c = plexNav ? rememberedCol(r) : columnUnder(r, c);
                break;
        }
        moveTo(r, c);
        return true;
    }

    /** Bring poster c into a row that is not showing it: Plex-style puts it at the row's left edge, otherwise just on screen. */
    private void scrollCardsTo(RecyclerView cards, int c) {
        RecyclerView.LayoutManager lm = cards.getLayoutManager();
        if (plexNav && lm instanceof LinearLayoutManager) ((LinearLayoutManager) lm).scrollToPositionWithOffset(c, 0);
        else cards.scrollToPosition(c);
    }

    /**
     * Up / Down like the web page (tvSpatial): the poster in the next row that sits under the focused one on screen
     * (most horizontal overlap), or the row's leftmost visible poster when none is under it. The same index was wrong
     * as soon as the rows were scrolled differently. Only looks at the few posters laid out in that row.
     */
    private int columnUnder(int r, int c) {
        int keep = Math.min(c, rows.get(r).cards.size() - 1);
        View from = findFocus();
        RecyclerView.ViewHolder vh = rowsView.findViewHolderForAdapterPosition(r);
        if (from == null || !(vh instanceof RowHolder)) return keep;
        RecyclerView list = ((RowHolder) vh).cards;
        int[] loc = new int[2];
        from.getLocationInWindow(loc);
        float fl = loc[0];
        float fr = fl + from.getWidth() * from.getScaleX();
        int best = -1;
        float bestOverlap = 0;
        int leftmost = -1;
        float leftmostX = Float.MAX_VALUE;
        for (int i = 0; i < list.getChildCount(); i++) {
            View v = list.getChildAt(i);
            int pos = list.getChildAdapterPosition(v);
            if (pos < 0 || pos >= rows.get(r).cards.size()) continue;
            v.getLocationInWindow(loc);
            float l = loc[0];
            float rr = l + v.getWidth();
            if (rr <= 0 || l >= getWidth()) continue;
            float overlap = Math.min(fr, rr) - Math.max(fl, l);
            if (overlap > bestOverlap) { bestOverlap = overlap; best = pos; }
            if (l < leftmostX) { leftmostX = l; leftmost = pos; }
        }
        if (best >= 0) return best;
        return leftmost >= 0 ? leftmost : keep;
    }

    /** Plex-style Up / Down: the poster this row last had focus on (the first one for a row not visited yet). */
    private int rememberedCol(int r) {
        Row row = rows.get(r);
        Integer m = rowMemory.get(row.id);
        return m == null ? 0 : Math.max(0, Math.min(m, row.cards.size() - 1));
    }

    /** Plex-style Left / Right: slide the row so the focused poster sits at its left edge (it stops at the row's end). */
    private void plexScroll(RecyclerView cards, int c) {
        RecyclerView.LayoutManager lm = cards.getLayoutManager();
        if (lm == null) return;
        final boolean held = keyHeld();
        LinearSmoothScroller scroller = new LinearSmoothScroller(cards.getContext()) {
            @Override
            protected int getHorizontalSnapPreference() {
                return SNAP_TO_START;
            }

            @Override
            protected void onTargetFound(View targetView, RecyclerView.State state, Action action) {
                int dx = calculateDxToMakeVisible(targetView, getHorizontalSnapPreference());
                // held: one even slide that ends as the next step begins; a press: eased
                if (dx != 0) action.update(-dx, 0, held ? (int) HOLD_STEP_MS : 130, held ? (android.view.animation.Interpolator) new android.view.animation.LinearInterpolator() : (android.view.animation.Interpolator) new android.view.animation.DecelerateInterpolator());
            }

            @Override
            protected int calculateTimeForDeceleration(int dx) {
                return 130;
            }

            @Override
            protected int calculateTimeForScrolling(int dx) {
                return 130;
            }
        };
        scroller.setTargetPosition(c);
        lm.startSmoothScroll(scroller);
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
        listener.onReleaseAfterHold();
    }

    /** Select (r, c): scroll it into place if needed, then give it focus. */
    private void moveTo(int r, int c) {
        // The user moved: a poster waiting for its row to come back is no longer wanted.
        pinRowId = "";
        pinKey = "";
        lastRow = r;
        lastCol = c;
        RecyclerView.ViewHolder vh = rowsView.findViewHolderForAdapterPosition(r);
        if (vh instanceof RowHolder) {
            RowHolder holder = (RowHolder) vh;
            RecyclerView.ViewHolder card = holder.cards.findViewHolderForAdapterPosition(c);
            if (card != null) {
                card.itemView.requestFocus();
                if (plexNav) plexScroll(holder.cards, c);
                return;
            }
            scrollCardsTo(holder.cards, c);
            holder.cards.post(() -> {
                RecyclerView.ViewHolder late = holder.cards.findViewHolderForAdapterPosition(c);
                if (late != null) late.itemView.requestFocus();
            });
            return;
        }
        focusAt(r, c);
    }

    // ----- backdrop view ----------------------------------------------------------------

    /** One pre-composed bitmap (picture + the page's four scrims), so each frame draws a single image. */
    private static final class BackdropView extends View {
        private Bitmap image;
        private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);

        BackdropView(Context context) {
            super(context);
        }

        private Bitmap previous;
        private float mix = 1f;
        private android.animation.ValueAnimator fader;

        void setImage(Bitmap bitmap) {
            setImage(bitmap, false);
        }

        /** {@code fade}: dissolve from the picture on screen to the new one (the page's own hub art does the same). */
        void setImage(Bitmap bitmap, boolean fade) {
            setImage(bitmap, fade, 450);
        }

        void setImage(Bitmap bitmap, boolean fade, int fadeMs) {
            if (fader != null) fader.cancel();
            if (fade && image != null) {
                previous = image;
                image = bitmap;
                mix = 0f;
                fader = android.animation.ValueAnimator.ofFloat(0f, 1f);
                fader.setDuration(NativeMotion.dur(fadeMs));
                fader.addUpdateListener(a -> {
                    mix = (float) a.getAnimatedValue();
                    if (mix >= 1f) previous = null;
                    invalidate();
                });
                fader.start();
                return;
            }
            previous = null;
            mix = 1f;
            image = bitmap;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            if (previous != null) canvas.drawBitmap(previous, 0, 0, paint);
            if (image != null) {
                paint.setAlpha(Math.round(255 * mix));
                canvas.drawBitmap(image, 0, 0, paint);
                paint.setAlpha(255);
            }
        }

        /**
         * The web page's flat billboard: the picture covers the screen, pushed to 82% across and lifted
         * 10% of the screen height, under four gradients tinted with the surface colour.
         */
        private static final float BACKDROP_ZOOM = 0.9f;
        private static final float BACKDROP_NUDGE = 0.03f;

        static Bitmap compose(Bitmap original, int w, int h, int surface, boolean raw) {
            return compose(original, w, h, surface, raw, null);
        }

        /** {@code outSurface[0]} receives the fade colour the picture was blended into. */
        static Bitmap compose(Bitmap original, int w, int h, int surface, boolean raw, int[] outSurface) {
            return compose(original, w, h, surface, raw, outSurface, true);
        }

        /** {@code pick}: take the fade colour from the picture; false keeps {@code surface} (a title page with the tint off). */
        static Bitmap compose(Bitmap original, int w, int h, int surface, boolean raw, int[] outSurface, boolean pick) {
            // Letterboxed artwork (black bars baked into the picture) shows as a hard line: crop the bars off first.
            Bitmap src = trimBars(original);
            try {
                return composeFrom(src, w, h, surface, raw, outSurface, pick);
            } finally {
                if (src != original) src.recycle();
            }
        }

        /** The picture without any pure-black bars along its edges (or the picture itself when it has none). */
        static Bitmap trimBars(Bitmap src) {
            try {
                int gw = 96;
                int gh = Math.max(8, Math.round(gw * src.getHeight() / (float) src.getWidth()));
                Bitmap t = Bitmap.createScaledBitmap(src, gw, gh, true);
                int maxV = Math.max(1, Math.round(gh * 0.12f));
                int maxH = Math.max(1, Math.round(gw * 0.12f));
                int top = 0;
                while (top < maxV && lineDark(t, top, true, gw, gh)) top++;
                int bottom = 0;
                while (bottom < maxV && lineDark(t, gh - 1 - bottom, true, gw, gh)) bottom++;
                int left = 0;
                while (left < maxH && lineDark(t, left, false, gw, gh)) left++;
                int right = 0;
                while (right < maxH && lineDark(t, gw - 1 - right, false, gw, gh)) right++;
                if (t != src) t.recycle(); // createScaledBitmap hands back the picture itself when it is already that size: recycling it broke the shared, cached backdrop
                if (top + bottom + left + right == 0) return src;
                // One extra cell each side: the scaled-down edge blends the bar with the picture.
                float sy = src.getHeight() / (float) gh;
                float sx = src.getWidth() / (float) gw;
                int y0 = top > 0 ? Math.round((top + 1) * sy) : 0;
                int y1 = bottom > 0 ? src.getHeight() - Math.round((bottom + 1) * sy) : src.getHeight();
                int x0 = left > 0 ? Math.round((left + 1) * sx) : 0;
                int x1 = right > 0 ? src.getWidth() - Math.round((right + 1) * sx) : src.getWidth();
                if (x1 - x0 < src.getWidth() / 2 || y1 - y0 < src.getHeight() / 2) return src;
                return Bitmap.createBitmap(src, x0, y0, x1 - x0, y1 - y0);
            } catch (Throwable e) {
                return src;
            }
        }

        /** A whole row (or column) of near-black pixels: a letterbox bar, not a dark scene. */
        private static boolean lineDark(Bitmap t, int at, boolean row, int gw, int gh) {
            int n = row ? gw : gh;
            for (int i = 0; i < n; i++) {
                int c = row ? t.getPixel(i, at) : t.getPixel(at, i);
                if (Math.max(Color.red(c), Math.max(Color.green(c), Color.blue(c))) > 10) return false;
            }
            return true;
        }

        private static Bitmap composeFrom(Bitmap src, int w, int h, int surface, boolean raw, int[] outSurface, boolean pick) {
            // Details pages blend into the web page's own colour below the picture, so only Home matches the picture.
            Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(out);
            // A little smaller than "cover" so more of the picture shows; the strip this leaves on the left and at the
            // bottom sits under the fades.
            float scale = Math.max((float) w / src.getWidth(), (float) h / src.getHeight()) * BACKDROP_ZOOM;
            float dw = src.getWidth() * scale;
            float dh = src.getHeight() * scale;
            float x = dw < w ? w - dw : (w - dw) * 0.82f; // right edge flush, the content-aware slide below places it
            // Content-aware: when the people / the busiest part of the picture would sit under the left scrim,
            // slide the picture right (the gap that opens is hidden by that same scrim) so they land in view.
            float[] span = focusSpan(src);
            if (span != null) {
                float a = span[0] * dw;
                float b = span[1] * dw;
                float centre = x + (a + b) / 2f;
                if (centre < w * 0.52f || centre > w * 0.86f) {
                    float want = w * 0.64f - (a + b) / 2f;
                    want = Math.min(want, w * 0.30f);
                    want = Math.min(want, w * 0.94f - b);
                    want = Math.max(want, w - dw);
                    x = want;
                }
                // Empty space to the right of the group (several people sitting left of centre-right): slide the whole
                // group right until its right edge is near the screen edge - the gap this opens is blended in.
                float contentRight = span.length >= 6 ? span[5] * dw : b;
                if (x + contentRight < w * 0.88f && b - a < 0.62f * dw) {
                    float want = w * 0.96f - contentRight;
                    want = Math.max(want, w * 0.34f - a); // never let the group's left side sink under the scrim
                    want = Math.min(want, w * 0.99f - b);
                    want = Math.min(want, w * 0.46f);
                    if (want > x) x = want;
                }
                // A face still under the description text (left edge of the subject left of ~44% of the screen):
                // nudge the picture right, as far as the subject's right edge allows.
                if (x + a < w * 0.44f) {
                    float want = Math.min(w * 0.44f - a, w * 0.99f - b);
                    want = Math.min(want, w * 0.46f);
                    if (want > x) x = want;
                }
            }
            float y = 0f;
            // Lift: only when the top of the picture is wasted (plain sky / wall above the subject) - raise the
            // picture by that room; the strip this opens at the bottom is stretched over below.
            if (span != null && span.length >= 6) {
                float emptyTop = span[4] * dh;
                if (emptyTop > h * 0.10f) y = -Math.min(emptyTop - h * 0.05f, h * 0.18f);
            }
            // A touch further right (crops that much off the picture's right edge) - never into the subject.
            float nudge = w * BACKDROP_NUDGE;
            if (span != null) {
                float edge = x + span[1] * dw;
                if (edge + nudge > w * 0.97f) nudge = Math.max(0f, w * 0.97f - edge);
            }
            x += nudge;
            if (span != null && x + span[1] * dw > w * 0.97f) {
                // A face against the right edge: pan the picture left a little (the gap is filled below).
                x -= Math.min(x + span[1] * dw - w * 0.97f, w * 0.06f);
            }
            // Everything sits a little further left than the rules above put it (more of the right-hand subject stays in
            // view). Never more than a small gap at the right edge, and never so far the subject sinks under the scrim.
            {
                float floor = w - dw - w * 0.05f; // any gap this would open is closed again just below
                if (span != null) floor = Math.max(floor, w * 0.56f - (span[0] + span[1]) * dw / 2f); // the group's middle stays right of centre
                float shifted = Math.max(x - w * 0.06f, floor);
                if (shifted < x) x = shifted;
            }
            // Never slide so far left that a gap opens at the right edge: filling it by stretching the picture's last
            // column smeared whatever was there (hands, faces) into streaks. The subject sits a touch further right.
            // A picture narrower than the screen is pinned to the right edge too: any gap then falls on the left, where the
            // picture already melts into the page colour.
            if (x + dw < w) x = w - dw;
            if (!raw && pick) {
                // The fade colour comes from the picture itself (never a colour left over from another title).
                int flat = matchEdge(src);
                surface = NativeTheme.festiveFade(flat != 0 ? tone(flat) : fadeColor(src, scale, x, w, h, surface));
            }
            if (outSurface != null && outSurface.length > 0) outSurface[0] = surface;
            canvas.drawColor(surface);
            if (x > 1f) {
                // Slid right: the gap takes the colour of the picture's left part (a wide strip averaged down, not its
                // single edge column, which a thin border or a dark edge made the wrong tone), and the picture's own
                // left edge is feathered into it, so no hard line shows where the picture begins.
                float feather = Math.min(w * 0.14f, dw * 0.25f);
                try {
                    int sw = Math.max(2, Math.min(src.getWidth(), Math.round(src.getWidth() * 0.05f)));
                    Bitmap col = Bitmap.createBitmap(src, 0, 0, sw, src.getHeight());
                    Bitmap blur = Bitmap.createScaledBitmap(col, 1, 18, true);
                    canvas.drawBitmap(blur, null, new RectF(0, y, x + feather, y + dh), new Paint(Paint.FILTER_BITMAP_FLAG));
                    blur.recycle();
                    col.recycle();
                } catch (Throwable ignored) { SpLog.swallowed(ignored); }
                float mx = (float) Math.floor(x) - 2f; // whole pixels: a part-covered first column leaked through as a 1px line
                int layer = canvas.saveLayer(mx, 0, Math.min(w, x + dw), h, null);
                canvas.drawBitmap(src, null, new RectF(x, y, x + dw, y + dh), new Paint(Paint.FILTER_BITMAP_FLAG));
                Paint mask = new Paint();
                mask.setXfermode(new android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.DST_IN));
                mask.setShader(new LinearGradient(x, 0, x + feather, 0, 0x00000000, 0xFF000000, Shader.TileMode.CLAMP));
                canvas.drawRect(mx, 0, x + feather, h, mask);
                canvas.restoreToCount(layer);
            } else {
                canvas.drawBitmap(src, null, new RectF(x, y, x + dw, y + dh), new Paint(Paint.FILTER_BITMAP_FLAG));
            }
            if (y < 0f && y + dh < h - 0.5f) {
                try {
                    Bitmap row = Bitmap.createBitmap(src, 0, Math.max(0, src.getHeight() - 2), src.getWidth(), Math.min(2, src.getHeight()));
                    Bitmap blur = Bitmap.createScaledBitmap(row, 24, 1, true);
                    canvas.drawBitmap(blur, null, new RectF(x, y + dh - 1f, x + dw, h), new Paint(Paint.FILTER_BITMAP_FLAG));
                    blur.recycle();
                    row.recycle();
                } catch (Throwable ignored) { SpLog.swallowed(ignored); }
            }
            if (x > 1f) {
                // The picture slid right: melt its left edge into the page colour so no hard line shows.
                // First the picture's own left edge, blurred and stretched across the gap (so the colour carries on
                // instead of a flat strip), then a long eased melt into the page colour.
                // As long as the slide is far: a picture slid well right needs a long melt or its edge shows as a line, a small
                // slide only needs the seam hidden (a long melt there stacked on the left scrim washed the left out).
                float fade = Math.min(Math.min(Math.max(x * 1.6f, w * 0.32f), w * 0.65f), dw * 0.70f);
                int sr = Color.red(surface);
                int sg = Color.green(surface);
                int sb = Color.blue(surface);
                float[] ea = {.9f, .84f, .72f, .56f, .38f, .22f, .09f, 0f};
                int[] ec = new int[ea.length];
                for (int i = 0; i < ea.length; i++) ec[i] = Color.argb(Math.round(ea[i] * 255f), sr, sg, sb);
                Paint edge = new Paint();
                edge.setShader(new LinearGradient(x, 0, x + fade, 0, ec, new float[]{0f, .08f, .2f, .36f, .54f, .72f, .88f, 1f}, Shader.TileMode.CLAMP));
                // The stretched edge gets the melt's starting strength, so there is no step where the picture begins.
                Paint lead = new Paint();
                lead.setColor(Color.argb(Math.round(ea[0] * 255f), sr, sg, sb));
                canvas.drawRect(0, 0, x, h, lead);
                canvas.drawRect(x, 0, x + fade, h, edge);
            }
            if (raw) {
                // Details: the two vertical fades are baked in, so they scroll in lockstep with the picture (the page
                // only adds the left scrim); a web-drawn fade lagged the native picture and let it flicker through.
                gradient(canvas, w, h, surface, false, new float[]{0f, .40f, .56f, .70f, .82f, 1f},
                    new float[]{0f, .06f, .40f, .80f, .96f, 1f});
                gradient(canvas, w, h, surface, false, new float[]{0f, .12f, .34f, .50f, .64f, .78f, 1f},
                    new float[]{.20f, .04f, .04f, .48f, .80f, .95f, 1f});
                return out;
            }
            // The movie overview's fade (the reference): art top-anchored, then the page-colour layer
            // (::before), the vertical scrim and the left scrim (::after), over the full screen height.
            // The fade starts lower than the web page's, since the picture is drawn a little smaller.
            gradient(canvas, w, h, surface, false, new float[]{0f, .46f, .64f, .78f, .90f, 1f},
                new float[]{0f, .06f, .40f, .80f, .96f, 1f});
            gradient(canvas, w, h, surface, false, new float[]{0f, .12f, .45f, .64f, .78f, .90f, 1f},
                new float[]{0f, 0f, 0f, .30f, .70f, .95f, 1f}); // no veil across the top, a lighter one where it meets the rows
            // The left scrim: the picture runs this far left before it fades (Home and title pages share it).
            gradient(canvas, w, h, surface, true, new float[]{0f, .10f, .20f, .30f, .38f, .44f, .48f, .52f, .55f},
                new float[]{.90f, .86f, .80f, .70f, .52f, .29f, .13f, .04f, 0f}); // only behind the text: none over the picture, which a coloured veil washed out
            return out;
        }

        /**
         * Where the subject is, as the left / right edge of its span across the picture (0..1): the faces the
         * platform finds, else the columns with the most detail. Null when nothing stands out.
         */
        static float[] focusSpan(Bitmap src) {
            try {
                int sw = 320;
                int sh = Math.max(2, Math.round(src.getHeight() * (sw / (float) src.getWidth())));
                Bitmap small = Bitmap.createScaledBitmap(src, sw, sh, true);
                float lo = 1f;
                float hi = 0f;
                float ylo = 1f;
                float yhi = 0f;
                int found = 0;
                try {
                    Bitmap f565 = small.copy(Bitmap.Config.RGB_565, false);
                    if (f565 != null) {
                        android.media.FaceDetector detector = new android.media.FaceDetector(sw, sh, 8);
                        android.media.FaceDetector.Face[] faces = new android.media.FaceDetector.Face[8];
                        int n = detector.findFaces(f565, faces);
                        android.graphics.PointF mid = new android.graphics.PointF();
                        for (int i = 0; i < n; i++) {
                            if (faces[i] == null || faces[i].confidence() < 0.4f) continue;
                            faces[i].getMidPoint(mid);
                            float half = Math.max(faces[i].eyesDistance() * 1.4f, 4f);
                            lo = Math.min(lo, (mid.x - half) / sw);
                            hi = Math.max(hi, (mid.x + half) / sw);
                            ylo = Math.min(ylo, (mid.y - half) / sh);
                            yhi = Math.max(yhi, (mid.y + half) / sh);
                            found++;
                        }
                        f565.recycle();
                    }
                } catch (Throwable ignored) {
                    found = 0;
                }
                float faceLo = found > 0 ? Math.max(0f, lo) : -1f;
                float faceHi = found > 0 ? Math.min(1f, hi) : -1f;
                float faceYLo = found > 0 ? Math.max(0f, ylo) : -1f;
                float faceYHi = found > 0 ? Math.min(1f, yhi) : -1f;
                // Where the detail is (edges), ignoring flat sky / dark areas. With faces it widens the span to the
                // whole group (the face finder often sees only one or two of several people).
                int[] px = new int[sw * sh];
                small.getPixels(px, 0, sw, 0, 0, sw, sh);
                if (small != src) small.recycle(); // createScaledBitmap hands back the picture itself when it is already that size: recycling it broke the shared, cached backdrop
                float[] col = new float[sw];
                float[] rowE = new float[sh];
                int[] strong = new int[sh];
                float total = 0f;
                for (int y = 0; y < sh - 1; y++) {
                    for (int x = 0; x < sw - 1; x++) {
                        int p = px[y * sw + x];
                        int r = px[y * sw + x + 1];
                        int d = px[(y + 1) * sw + x];
                        float g = lum(p);
                        float e = Math.abs(g - lum(r)) + Math.abs(g - lum(d));
                        col[x] += e;
                        rowE[y] += e;
                        if (e > 28f) strong[y]++;
                        total += e;
                    }
                }
                if (total <= 0f) return found > 0 ? new float[]{faceLo, faceHi, faceYLo, faceYHi, faceYLo, faceHi} : null;
                float acc = 0f;
                float from = -1f;
                float to = 0f;
                for (int x = 0; x < sw; x++) {
                    acc += col[x];
                    if (from < 0f && acc >= total * 0.15f) from = x;
                    if (acc <= total * 0.85f) to = x;
                }
                // Where the detail sits from top to bottom (the middle 70% of the picture's edge energy).
                float yAcc = 0f;
                float yFrom = -1f;
                float yTo = 0f;
                for (int y = 0; y < sh; y++) {
                    yAcc += rowE[y];
                    if (yFrom < 0f && yAcc >= total * 0.15f) yFrom = y;
                    if (yAcc <= total * 0.85f) yTo = y;
                }
                if (yFrom < 0f || yTo <= yFrom) {
                    yFrom = 0f;
                    yTo = sh;
                }
                // Where the content really starts / ends (the first and last 4% of the energy): empty top / right room.
                float topC = 0f;
                float rightC = 1f;
                float a2 = 0f;
                for (int y = 0; y < sh; y++) {
                    a2 += rowE[y];
                    if (a2 >= total * 0.04f) {
                        topC = y / (float) sh;
                        break;
                    }
                }
                a2 = 0f;
                for (int x = 0; x < sw; x++) {
                    a2 += col[x];
                    if (a2 >= total * 0.96f) {
                        rightC = (x + 1) / (float) sw;
                        break;
                    }
                }
                // A head against a plain sky has little detail next to busy trees / grass, so the 4% mark above can sit
                // below it, and the lift then pushed the head off the top. The first row with real, sharp edges across a
                // few columns (hair against sky) is the top of the content too.
                int need = Math.max(3, Math.round(sw * 0.01f));
                for (int y = 0; y < sh; y++) {
                    if (strong[y] >= need) {
                        topC = Math.min(topC, y / (float) sh);
                        break;
                    }
                }
                if (found > 0) {
                    topC = Math.min(topC, faceYLo);
                    rightC = Math.max(rightC, faceHi);
                }
                if (from < 0f || to <= from) return found > 0 ? new float[]{faceLo, faceHi, faceYLo, faceYHi, topC, rightC} : null;
                if (found > 0) {
                    return new float[]{Math.min(faceLo, from / sw), Math.max(faceHi, to / sw),
                        Math.min(faceYLo, yFrom / sh), Math.max(faceYHi, yTo / sh), topC, rightC};
                }
                return new float[]{from / sw, to / sw, yFrom / sh, yTo / sh, topC, rightC};
            } catch (Throwable t) {
                return null;
            }
        }

        /**
         * A picture on a plain coloured backdrop (studio grey, a flat red...): fade into THAT colour instead of the
         * page colour, so the fade is invisible. Taken from the picture's left edge, only when it is uniform;
         * kept dark enough for the white text.
         */
        static int matchEdge(Bitmap src) {
            try {
                Bitmap t = Bitmap.createScaledBitmap(src, 48, 27, true);
                // The top-left of the picture: where the title text sits and the fade begins.
                int cols = 8;
                int rows = 14;
                int n = cols * rows;
                int[] rs = new int[n];
                int[] gs = new int[n];
                int[] bs = new int[n];
                int k = 0;
                for (int y = 0; y < rows; y++) {
                    for (int x = 0; x < cols; x++) {
                        int c = t.getPixel(x, y);
                        rs[k] = Color.red(c);
                        gs[k] = Color.green(c);
                        bs[k] = Color.blue(c);
                        k++;
                    }
                }
                if (t != src) t.recycle(); // createScaledBitmap hands back the picture itself when it is already that size: recycling it broke the shared, cached backdrop
                java.util.Arrays.sort(rs);
                java.util.Arrays.sort(gs);
                java.util.Arrays.sort(bs);
                float r = rs[n / 2];
                float g = gs[n / 2];
                float b = bs[n / 2];
                // How tight the patch is around its median colour (10th..90th percentile spread, per channel).
                float spread = (rs[n * 9 / 10] - rs[n / 10] + gs[n * 9 / 10] - gs[n / 10] + bs[n * 9 / 10] - bs[n / 10]) / 3f;
                if (spread > 40f) return 0; // busy corner: the colour is read from the picture instead
                float l = 0.299f * r + 0.587f * g + 0.114f * b;
                if (l < 24f) return 0;
                float cap = l > 130f ? 130f / l : 1f;
                return Color.rgb(Math.round(r * cap), Math.round(g * cap), Math.round(b * cap));
            } catch (Throwable e) {
                return 0;
            }
        }

        /**
         * The picture's own colour under the fades: the average of what sits under the left scrim and along the
         * bottom (where the rows start), so a blue sky fades into blue and a warm room into warm - not a stale tint.
         */
        static int fadeColor(Bitmap src, float scale, float x, int w, int h, int fallback) {
            try {
                int gw = 64;
                int gh = Math.max(8, Math.round(gw * src.getHeight() / (float) src.getWidth()));
                Bitmap t = Bitmap.createScaledBitmap(src, gw, gh, true);
                // Source columns that are on screen under the left scrim (0 .. 45% of the screen).
                float s0 = Math.max(0f, -x / scale);
                float s1 = Math.min(src.getWidth(), (w * 0.45f - x) / scale);
                if (s1 <= s0 + 1f) s1 = Math.min(src.getWidth(), s0 + src.getWidth() * 0.3f);
                int c0 = Math.max(0, Math.min(gw - 1, Math.round(s0 / src.getWidth() * gw)));
                int c1 = Math.max(c0 + 1, Math.min(gw, Math.round(s1 / src.getWidth() * gw)));
                // The DOMINANT colour, not the average: averaging a blue sky with orange skin gives a muddy brown that
                // is in neither. Pixels are binned (4 levels per channel) and the heaviest bin wins.
                double[] bw = new double[64];
                double[] br = new double[64];
                double[] bg = new double[64];
                double[] bb = new double[64];
                for (int yy = 0; yy < gh; yy++) {
                    boolean bottom = yy > gh * 0.6f;
                    for (int xx = 0; xx < gw; xx++) {
                        boolean left = xx >= c0 && xx < c1;
                        if (!left && !bottom) continue;
                        int c = t.getPixel(xx, yy);
                        int pr = Color.red(c);
                        int pg = Color.green(c);
                        int pb = Color.blue(c);
                        float l = 0.299f * pr + 0.587f * pg + 0.114f * pb;
                        if (l < 8f) continue; // pure black bars / crush say nothing about the picture's colour
                        float hi = Math.max(pr, Math.max(pg, pb));
                        float lo = Math.min(pr, Math.min(pg, pb));
                        float chroma = hi > 0f ? (hi - lo) / hi : 0f;
                        int bin = (pr >> 6) * 16 + (pg >> 6) * 4 + (pb >> 6);
                        // Coloured pixels count a little more than grey ones (a grey is rarely "the colour").
                        double weight = (left ? 1.0 : 0.6) * (0.6 + chroma);
                        bw[bin] += weight;
                        br[bin] += pr * weight;
                        bg[bin] += pg * weight;
                        bb[bin] += pb * weight;
                    }
                }
                if (t != src) t.recycle(); // createScaledBitmap hands back the picture itself when it is already that size: recycling it broke the shared, cached backdrop
                int best = -1;
                for (int i = 0; i < 64; i++) if (best < 0 || bw[i] > bw[best]) best = i;
                if (best < 0 || bw[best] <= 0) return NativeTheme.surface;
                float fr = (float) (br[best] / bw[best]);
                float fg = (float) (bg[best] / bw[best]);
                float fb = (float) (bb[best] / bw[best]);
                float l = 0.299f * fr + 0.587f * fg + 0.114f * fb;
                if (l < 6f) return NativeTheme.surface;
                // A pale cast stays neutral; a clearly coloured one (red poster, blue sky) keeps its colour.
                float hiC = Math.max(fr, Math.max(fg, fb));
                float loC = Math.min(fr, Math.min(fg, fb));
                float chroma = hiC > 0f ? (hiC - loC) / hiC : 0f;
                float keep = Math.min(1f, (chroma / 0.2f) * (chroma / 0.2f));
                fr = l + (fr - l) * keep;
                fg = l + (fg - l) * keep;
                fb = l + (fb - l) * keep;
                // The same rule for every picture: that colour at about three quarters of its brightness, so a yellow
                // picture fades into yellow (a dark olive looked nothing like it); the copy's shadow keeps it readable.
                float target = Math.max(11f, Math.min(118f, l * 0.75f));
                float k = target / Math.max(1f, l);
                return Color.rgb(clamp255(fr * k), clamp255(fg * k), clamp255(fb * k));
            } catch (Throwable e) {
                return fallback;
            }
        }

        private static int clamp255(float v) {
            return Math.max(0, Math.min(255, Math.round(v)));
        }

        /** Vivid fills keep their colour (a touch less saturated and dimmed), capped so white text still reads. */
        static int tone(int c) {
            if (c == 0) return NativeTheme.surface;
            float r = Color.red(c);
            float g = Color.green(c);
            float b = Color.blue(c);
            float l = 0.299f * r + 0.587f * g + 0.114f * b;
            float hi = Math.max(r, Math.max(g, b));
            float lo = Math.min(r, Math.min(g, b));
            float sat = hi > 0f ? (hi - lo) / hi : 0f;
            float mix = 0.12f * sat;
            r += (l - r) * mix;
            g += (l - g) * mix;
            b += (l - b) * mix;
            float dim = 1f - 0.08f * sat;
            float cap = l > 118f ? 118f / l : 1f;
            return Color.rgb(Math.round(r * cap * dim), Math.round(g * cap * dim), Math.round(b * cap * dim));
        }

        private static float lum(int c) {
            return 0.299f * Color.red(c) + 0.587f * Color.green(c) + 0.114f * Color.blue(c);
        }

        private static void gradient(Canvas canvas, int w, int h, int surface, boolean horizontal,
                                     float[] stops, float[] alphas) {
            int[] colors = new int[alphas.length];
            for (int i = 0; i < alphas.length; i++) {
                colors[i] = Color.argb(Math.round(alphas[i] * 255f), Color.red(surface), Color.green(surface), Color.blue(surface));
            }
            float gh = h;
            Paint p = new Paint();
            p.setShader(horizontal
                ? new LinearGradient(0, 0, w, 0, colors, stops, Shader.TileMode.CLAMP)
                : new LinearGradient(0, 0, 0, gh, colors, stops, Shader.TileMode.CLAMP));
            canvas.drawRect(0, 0, w, h, p);
        }
    }

    // ----- rows -----------------------------------------------------------------------

    private final class RowAdapter extends RecyclerView.Adapter<RowHolder> {
        @NonNull
        @Override
        public RowHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            return new RowHolder(new RowView(parent.getContext()));
        }

        @Override
        public void onBindViewHolder(@NonNull RowHolder holder, int position) {
            holder.bind(position, rows.get(position));
        }

        @Override
        public int getItemCount() {
            return rows.size();
        }
    }

    /** One rail: header (play mark + title) and the horizontal posters. */
    private final class RowView extends FrameLayout {
        private final Paint iconPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path play = new Path();
        String title = "";

        RowView(Context context) {
            super(context);
            setWillNotDraw(false);
            setClipChildren(false);
            textPaint.setTypeface(titleFace);
            textPaint.setColor(Color.WHITE);
        }

        void setTitle(String value) {
            title = value == null ? "" : value;
            invalidate();
        }

        /** The Settings → Row marker shape on a 24 grid (the same shapes as the page's RowHeaderMark). */
        private void buildMark(String marker) {
            play.reset();
            play.setFillType(Path.FillType.WINDING);
            switch (marker) {
                case "dot":
                    play.addCircle(12, 12, 7, Path.Direction.CW);
                    break;
                case "ring":
                    play.setFillType(Path.FillType.EVEN_ODD);
                    play.addCircle(12, 12, 9, Path.Direction.CW);
                    play.addCircle(12, 12, 4.5f, Path.Direction.CW);
                    break;
                case "diamond":
                    play.moveTo(12, 2); play.lineTo(22, 12); play.lineTo(12, 22); play.lineTo(2, 12); play.close();
                    break;
                case "square":
                    play.addRoundRect(4, 4, 20, 20, 3, 3, Path.Direction.CW);
                    break;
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
                default: // play: polygon 4 2, 22 12, 4 22
                    play.moveTo(4, 2); play.lineTo(22, 12); play.lineTo(4, 22); play.close();
            }
        }

        @Override
        protected void onDraw(Canvas canvas) {
            final String marker = rowMarker;
            final float scale = textScale;
            textPaint.setTextSize(29.6f * density * scale);
            float titleX = dp(172f);
            if (marker.equals("none")) {
                titleX = dp(RAIL_LEFT + 1);
            } else if (marker.equals("bar")) {
                // The original slim gradient strip hugging the title.
                float h = dp(23f * scale);
                float left = dp(RAIL_LEFT + 1);
                float top = dp(HEADER_H) / 2f - h / 2f;
                RectF bar = new RectF(left, top, left + dp(5.6f), top + h);
                glowPaint.setMaskFilter(null);
                glowPaint.setStyle(Paint.Style.FILL);
                glowPaint.setShader(new LinearGradient(0, top, 0, top + h, accent, Color.argb(115, Color.red(accent), Color.green(accent), Color.blue(accent)), Shader.TileMode.CLAMP));
                glowPaint.setAlpha(255);
                canvas.drawRoundRect(bar, dp(3), dp(3), glowPaint);
                glowPaint.setShader(null);
                titleX = dp(RAIL_LEFT + 1 + 5.6f - 6f + 14f);
            } else {
                buildMark(marker);
                iconPaint.setColor(accent);
                iconPaint.setStyle(Paint.Style.FILL_AND_STROKE);
                iconPaint.setStrokeJoin(Paint.Join.ROUND);
                canvas.save();
                float size = dp(23f * scale);
                canvas.translate(dp(RAIL_LEFT + 1), dp(HEADER_H) / 2f - size / 2f);
                float k = size / 24f;
                canvas.scale(k, k);
                glowPaint.setShader(null);
                glowPaint.setColor(accent);
                glowPaint.setAlpha(110);
                glowPaint.setStyle(Paint.Style.FILL_AND_STROKE);
                glowPaint.setStrokeWidth(4f);
                glowPaint.setMaskFilter(new android.graphics.BlurMaskFilter(4f, android.graphics.BlurMaskFilter.Blur.NORMAL));
                canvas.drawPath(play, glowPaint);
                iconPaint.setStrokeWidth(2f);
                canvas.drawPath(play, iconPaint);
                canvas.restore();
                titleX = dp(RAIL_LEFT + 1 + 23f * scale + 13f);
            }
            Paint.FontMetrics fm = textPaint.getFontMetrics();
            float baseline = dp(HEADER_H) / 2f - (fm.ascent + fm.descent) / 2f;
            canvas.drawText(title, titleX, baseline, textPaint);
        }
    }

    private final class RowHolder extends RecyclerView.ViewHolder {
        final RowView rowView;
        final RecyclerView cards;
        final CardAdapter adapter = new CardAdapter();

        RowHolder(@NonNull RowView root) {
            super(root);
            rowView = root;
            Context context = root.getContext();
            cards = new RecyclerView(context);
            cards.setLayoutManager(new LinearLayoutManager(context, RecyclerView.HORIZONTAL, false) {
                @Override
                public boolean requestChildRectangleOnScreen(@NonNull RecyclerView parent, @NonNull View child,
                                                             @NonNull Rect rect, boolean immediate, boolean focusedChildVisible) {
                    // Plex-style: the row is moved by plexScroll (focused poster to the left edge), not by the default nudge.
                    if (plexNav && !restoringFocus) return false;
                    return super.requestChildRectangleOnScreen(parent, child, rect, immediate, focusedChildVisible);
                }
            });
            cards.setRecycledViewPool(cardPool);
            androidx.recyclerview.widget.DefaultItemAnimator slide = new androidx.recyclerview.widget.DefaultItemAnimator();
            slide.setSupportsChangeAnimations(false); // a changed poster is just redrawn; only a new / finished title slides
            slide.setAddDuration(NativeMotion.dur(320));
            slide.setRemoveDuration(NativeMotion.dur(260));
            slide.setMoveDuration(NativeMotion.dur(320));
            cards.setItemAnimator(slide);
            cards.setItemViewCacheSize(4);
            cards.setClipToPadding(false);
            cards.setClipChildren(false); // the focus ring and grow draw outside the card
            // Posters stop at the rail's left edge (not behind the nav); room above and below for the ring.
            cards.addOnLayoutChangeListener((v, l, t, r, bt, ol, ot, or, ob) ->
                v.setClipBounds(new Rect(Math.max(0, dp(27f - CARD_GAP + 2f)), -dp(40), r - l, (bt - t) + dp(40)))); // the scroller starts 27 left of the first poster: the previous card ends 24 before the focused one, so 3 of it would peek in; start the clip past that, the ring still has room
            cards.setOverScrollMode(View.OVER_SCROLL_NEVER);
            cards.setAdapter(adapter);
            root.addView(cards);
        }

        void bind(int position, Row row) {
            int[] size = cardSize(row.aspect);
            float cardH = size[1] / density;
            int rowH = dp(CARDS_TOP + cardH + ROW_BELOW + ROW_GAP);
            rowView.setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, rowH));
            rowView.setTitle(row.title);
            // The scroller starts 27 px left of the first poster (web: 54 css) so a focused poster's ring is not clipped.
            int top = dp(CARDS_TOP - RAIL_PAD_TOP);
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                size[1] + dp(RAIL_PAD_TOP * 2));
            lp.topMargin = top;
            lp.leftMargin = dp(RAIL_LEFT - 27f);
            cards.setLayoutParams(lp);
            cards.setPadding(dp(27f), dp(RAIL_PAD_TOP), dp(30f), dp(RAIL_PAD_TOP));
            adapter.set(position, row);
        }
    }

    private final class CardAdapter extends RecyclerView.Adapter<CardHolder> {
        private int rowIndex;
        private Row row;

        void set(int rowIndex, Row row) {
            Row before = this.row;
            this.rowIndex = rowIndex;
            this.row = row;
            // The same row refreshed: only the posters that changed are redrawn (no flash across the whole rail).
            if (before != null && before.id.equals(row.id)) {
                if (slideDiff(before.cards, row.cards)) return;
                int shared = Math.min(before.cards.size(), row.cards.size());
                for (int j = 0; j < shared; j++) {
                    if (!sameCard(before.cards.get(j), row.cards.get(j))) notifyItemChanged(j);
                }
                if (row.cards.size() > shared) notifyItemRangeInserted(shared, row.cards.size() - shared);
                else if (before.cards.size() > shared) notifyItemRangeRemoved(shared, before.cards.size() - shared);
                return;
            }
            notifyDataSetChanged();
        }

        private RecyclerView rail;

        @Override
        public void onAttachedToRecyclerView(@NonNull RecyclerView recyclerView) { rail = recyclerView; }

        @Override
        public void onDetachedFromRecyclerView(@NonNull RecyclerView recyclerView) { if (rail == recyclerView) rail = null; }

        private String ck(Card c) { return c.viewMore ? "~more" : c.key; }

        /** A title that appeared slides in, one that left slides out, the others stay (same order, no duplicates); false = reshuffled, redraw the rail. */
        private boolean slideDiff(List<Card> a, List<Card> b) {
            java.util.ArrayList<String> cur = new java.util.ArrayList<>();
            java.util.HashMap<String, Card> old = new java.util.HashMap<>();
            for (Card c : a) { if (old.put(ck(c), c) != null) return false; cur.add(ck(c)); }
            java.util.HashSet<String> now = new java.util.HashSet<>();
            for (Card c : b) if (!now.add(ck(c))) return false;
            int k = 0;
            java.util.ArrayList<String> kept = new java.util.ArrayList<>();
            for (String key : cur) if (now.contains(key)) kept.add(key);
            for (Card c : b) if (old.containsKey(ck(c))) { if (k >= kept.size() || !kept.get(k).equals(ck(c))) return false; k++; }
            boolean atStart = true;
            if (rail != null && rail.getLayoutManager() instanceof LinearLayoutManager) atStart = ((LinearLayoutManager) rail.getLayoutManager()).findFirstVisibleItemPosition() <= 0;
            boolean front = false;
            for (int i = cur.size() - 1; i >= 0; i--) if (!now.contains(cur.get(i))) { cur.remove(i); notifyItemRemoved(i); }
            for (int j = 0; j < b.size(); j++) {
                String key = ck(b.get(j));
                if (j >= cur.size() || !cur.get(j).equals(key)) { cur.add(j, key); notifyItemInserted(j); if (j == 0) front = true; }
                else if (!sameCard(old.get(key), b.get(j))) notifyItemChanged(j);
            }
            if (front && atStart && rail != null) rail.scrollToPosition(0); // a title that arrived at the front is seen arriving, not left off-screen
            return true;
        }

        @NonNull
        @Override
        public CardHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            return new CardHolder(new CardView(parent.getContext()));
        }

        @Override
        public void onBindViewHolder(@NonNull CardHolder holder, int position) {
            holder.card.bind(rowIndex, position, row, row.cards.get(position));
        }

        @Override
        public int getItemCount() {
            return row == null ? 0 : row.cards.size();
        }
    }

    private static final class CardHolder extends RecyclerView.ViewHolder {
        final CardView card;

        CardHolder(@NonNull CardView card) {
            super(card);
            this.card = card;
        }
    }

    /** One poster: picture, watch bar, and on focus the web page's grow plus 3 px white ring. */
    private final class CardView extends FrameLayout {
        private final FrameLayout frame;
        private final ImageView image;
        private final View barTrack;
        private final View barFill;
        private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
        private Row row;
        private float cornerRadius = radiusPx(getContext());
        private ViewMoreFace face;
        private FrameLayout art;
        private final ImageView[] artImgs = new ImageView[4];
        private TickView tickView;
        private TextView nameView; // a card with no picture shows its name on a tint, not an empty dark box
        private Card data;
        private int rowIndex;
        int col;

        CardView(Context context) {
            super(context);
            setFocusable(true);
            setClickable(true);
            setLongClickable(true);
            setWillNotDraw(false);
            setClipChildren(false);
            ring.setStyle(Paint.Style.STROKE);
            ring.setColor(Color.rgb(245, 245, 245));
            ring.setStrokeWidth(dp(3));

            frame = new FrameLayout(context);
            frame.setBackgroundColor(Color.rgb(22, 27, 34));
            frame.setOutlineProvider(new ViewOutlineProvider() {
                @Override
                public void getOutline(View view, Outline outline) {
                    outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), cornerRadius);
                }
            });
            frame.setClipToOutline(true);
            addView(frame, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

            image = new ImageView(context);
            image.setScaleType(ImageView.ScaleType.CENTER_CROP);
            frame.addView(image, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

            barTrack = new View(context);
            barTrack.setBackgroundColor(Color.argb(179, 0, 0, 0));
            frame.addView(barTrack, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(8), android.view.Gravity.BOTTOM));
            barFill = new View(context);
            barFill.setBackgroundColor(progressColor);
            frame.addView(barFill, new LayoutParams(0, dp(8), android.view.Gravity.BOTTOM | android.view.Gravity.START));

            setOnClickListener(v -> {
                if (data != null) listener.onOpen(row.id, data.key);
            });
            setOnLongClickListener(v -> {
                if (data == null || data.viewMore) return false;
                startHold();
                listener.onLongPress(row.id, data.key);
                return true;
            });
        }

        /** The title this card showed before this bind (to keep its picture up while a new one loads). */
        private String boundKey;

        void bind(int rowIndex, int col, Row row, Card card) {
            boundKey = data != null ? data.key : null;
            this.rowIndex = rowIndex;
            this.col = col;
            this.row = row;
            this.data = card;
            int[] size = cardSize(row.aspect);
            RecyclerView.LayoutParams lp = new RecyclerView.LayoutParams(size[0], size[1]);
            lp.rightMargin = dp(CARD_GAP);
            setLayoutParams(lp);
            float wantRadius = radiusPx(getContext()); // View more is the same shape as a poster
            if (wantRadius != cornerRadius) {
                cornerRadius = wantRadius;
                frame.invalidateOutline();
            }
            if (card.viewMore) {
                if (face == null) {
                    art = new FrameLayout(getContext());
                    for (int i = 0; i < artImgs.length; i++) {
                        artImgs[i] = new ImageView(getContext());
                        artImgs[i].setScaleType(ImageView.ScaleType.CENTER_CROP);
                        art.addView(artImgs[i], new LayoutParams(1, 1));
                    }
                    frame.addView(art, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                    face = new ViewMoreFace(getContext());
                    frame.addView(face, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                }
                String style = viewMoreStyle;
                boolean hasArt = bindArt(size[0], size[1], style);
                face.setVisibility(VISIBLE);
                art.setVisibility(hasArt ? VISIBLE : GONE);
                face.setup(card.label, row.id.equals("pk.tools") ? "" : row.title, cornerRadius, style, hasArt); // the What to Watch tools row has no row name to repeat under every card
                images.load("", image, size[0], size[1]);
            } else {
                if (face != null) face.setVisibility(GONE);
                if (art != null) art.setVisibility(GONE);
                boolean sameTitle = boundKey != null && boundKey.equals(card.key);
                if (sameTitle && !card.spoiler) images.loadKeep(card.img, image, size[0], size[1]);
                else images.loadStill(card.img, image, size[0], size[1], card.spoiler);
            }
            if (!card.viewMore && (card.img == null || card.img.isEmpty()) && !card.name.isEmpty()) {
                if (nameView == null) {
                    nameView = new TextView(getContext());
                    nameView.setGravity(android.view.Gravity.CENTER);
                    nameView.setTextColor(0xE6FFFFFF);
                    nameView.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
                    nameView.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, dp(24f));
                    nameView.setMaxLines(5);
                    nameView.setEllipsize(android.text.TextUtils.TruncateAt.END);
                    nameView.setPadding(dp(18f), dp(18f), dp(18f), dp(18f));
                    int[] tints = {0xFF3A2A5C, 0xFF1F4E5F, 0xFF5C2A3A, 0xFF2E4F2E, 0xFF5B4720, 0xFF2A3F63};
                    nameView.setBackgroundColor(tints[Math.abs(card.key.hashCode()) % tints.length]);
                    frame.addView(nameView, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                }
                nameView.setText(card.name);
                nameView.setVisibility(VISIBLE);
            } else if (nameView != null) nameView.setVisibility(GONE);
            if (card.watched && !card.viewMore) {
                if (tickView == null) {
                    tickView = new TickView(getContext());
                    frame.addView(tickView, new LayoutParams(dp(30), dp(30)));
                }
                LayoutParams tlp = (LayoutParams) tickView.getLayoutParams();
                boolean top = card.tick.startsWith("top");
                boolean left = card.tick.endsWith("left");
                int edge = dp(7.5f);
                int bottom = dp(card.progress > 0f ? 15f : 7.5f);
                tlp.gravity = (top ? android.view.Gravity.TOP : android.view.Gravity.BOTTOM)
                    | (left ? android.view.Gravity.START : android.view.Gravity.END);
                tlp.leftMargin = left ? edge : 0;
                tlp.rightMargin = left ? 0 : edge;
                tlp.topMargin = top ? edge : 0;
                tlp.bottomMargin = top ? 0 : bottom;
                tickView.setLayoutParams(tlp);
                tickView.setVisibility(VISIBLE);
            } else if (tickView != null) {
                tickView.setVisibility(GONE);
            }
            if (card.progress > 0f && !card.viewMore) {
                barTrack.setVisibility(VISIBLE);
                barFill.setVisibility(VISIBLE);
                LayoutParams plp = (LayoutParams) barFill.getLayoutParams();
                plp.width = Math.max(1, Math.round(size[0] * Math.min(1f, card.progress)));
                barFill.setLayoutParams(plp);
            } else {
                barTrack.setVisibility(GONE);
                barFill.setVisibility(GONE);
            }
            setScaleX(1f);
            setScaleY(1f);
        }

        /** The Settings -> View more card art: the row's last posters, laid out like the page's backdrop / mosaic / deck. */
        private boolean bindArt(int w, int h, String style) {
            int need = style.equals("mosaic") ? 4 : style.equals("deck") ? 3 : style.equals("backdrop") ? 1 : 0;
            List<String> urls = new ArrayList<>();
            for (int i = row.cards.size() - 1; i >= 0 && urls.size() < need; i--) {
                Card c = row.cards.get(i);
                if (!c.viewMore && c.img != null && !c.img.isEmpty()) urls.add(0, c.img);
            }
            boolean any = need > 0 && !urls.isEmpty();
            final float tileRadius = cornerRadius * 0.6f;
            for (int i = 0; i < artImgs.length; i++) {
                ImageView img = artImgs[i];
                boolean used = any && i < urls.size();
                img.setVisibility(used ? VISIBLE : GONE);
                img.setScaleX(1f);
                img.setScaleY(1f);
                img.clearColorFilter();
                img.setClipToOutline(false);
                if (android.os.Build.VERSION.SDK_INT >= 31) img.setRenderEffect(null);
                if (!used) {
                    images.load("", img, 1, 1);
                    continue;
                }
                LayoutParams lp = new LayoutParams(w, h, android.view.Gravity.TOP | android.view.Gravity.START);
                int shade = 255;
                if (style.equals("backdrop")) {
                    shade = 158;
                    img.setScaleX(1.3f);
                    img.setScaleY(1.3f);
                    if (android.os.Build.VERSION.SDK_INT >= 31) {
                        img.setRenderEffect(android.graphics.RenderEffect.createBlurEffect(dp(10), dp(10), Shader.TileMode.CLAMP));
                    }
                } else if (style.equals("mosaic")) {
                    int gap = Math.round(w * 0.04f);
                    int tw = Math.round((w * 0.9f - gap) / 2f);
                    int th = Math.round((h * 0.9f - gap) / 2f);
                    lp = new LayoutParams(tw, th, android.view.Gravity.TOP | android.view.Gravity.START);
                    lp.leftMargin = Math.round(w * 0.05f) + (i % 2) * (tw + gap);
                    lp.topMargin = Math.round(h * 0.05f) + (i / 2) * (th + gap);
                    shade = 217;
                } else { // deck: oldest at the back, offset down and right
                    int tw = Math.round(w * 0.52f);
                    lp = new LayoutParams(tw, Math.round(tw * 1.5f), android.view.Gravity.TOP | android.view.Gravity.START);
                    float[] left = {0.10f, 0.24f, 0.38f};
                    float[] top = {0.07f, 0.11f, 0.15f};
                    int[] lum = {128, 179, 235};
                    int slot = i + (3 - urls.size());
                    lp.leftMargin = Math.round(w * left[slot]);
                    lp.topMargin = Math.round(h * top[slot]);
                    shade = lum[slot];
                }
                if (!style.equals("backdrop")) {
                    img.setOutlineProvider(new ViewOutlineProvider() {
                        @Override
                        public void getOutline(View view, Outline outline) {
                            outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), tileRadius);
                        }
                    });
                    img.setClipToOutline(true);
                }
                img.setLayoutParams(lp);
                img.setColorFilter(Color.rgb(shade, shade, shade), android.graphics.PorterDuff.Mode.MULTIPLY);
                images.load(urls.get(i), img, w, h);
            }
            return any;
        }

        @Override
        protected void dispatchDraw(Canvas canvas) {
            super.dispatchDraw(canvas);
            if (isFocused()) {
                ring.setColor(ringColor != 0 ? ringColor : Color.rgb(245, 245, 245));
                ring.setStrokeWidth(dp(3) * ringScale);
                float inset = dp(1.5f) * ringScale;
                canvas.drawRoundRect(-inset, -inset, getWidth() + inset, getHeight() + inset,
                    cornerRadius + inset, cornerRadius + inset, ring);
            }
            // tinsel goes over the focus ring
            if (NativeTheme.tinsel && face == null) ChristmasDecor.tinsel(canvas, getWidth(), density, rowIndex + col);
        }

        /** Already focused (kept through a title page): show it as focused again and tell the page, as a new focus would. */
        void reassertFocus() {
            animate().cancel();
            animate().scaleX(FOCUS_SCALE).scaleY(FOCUS_SCALE).setDuration(NativeMotion.dur(240))
                .setInterpolator(new PathInterpolator(0.22f, 1f, 0.36f, 1f)).start();
            invalidate();
            if (face != null) face.invalidate();
            if (data != null && getParent() != null && getParent().getParent() != null) {
                onCardFocused(rowIndex, col, row, data, (View) getParent().getParent());
            }
        }

        @Override
        protected void onFocusChanged(boolean gained, int direction, Rect previouslyFocusedRect) {
            super.onFocusChanged(gained, direction, previouslyFocusedRect);
            float to = gained ? FOCUS_SCALE : 1f;
            animate().cancel();
            animate().scaleX(to).scaleY(to).setDuration(NativeMotion.dur(240))
                .setInterpolator(new PathInterpolator(0.22f, 1f, 0.36f, 1f)).start();
            invalidate();
            if (face != null) face.invalidate();
            if (gained && data != null) {
                // card -> row's horizontal list -> row view (the vertical list's item)
                View rowView = (View) getParent().getParent();
                onCardFocused(rowIndex, col, row, data, rowView);
            }
        }
    }

    /** The row's end "View more" card: dark gradient, round chevron button, label and row title. */
    private final class ViewMoreFace extends View {
        private final Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint disc = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint chev = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint subPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path chevPath = new Path();
        private String label = "View More";
        private String sub = "";
        private float radius;
        private String style = "tile";
        private boolean hasArt;

        ViewMoreFace(Context context) {
            super(context);
            line.setStyle(Paint.Style.STROKE);
            line.setStrokeWidth(dp(1));
            chev.setStyle(Paint.Style.STROKE);
            chev.setStrokeCap(Paint.Cap.ROUND);
            chev.setStrokeJoin(Paint.Join.ROUND);
            labelPaint.setTypeface(font(context, 700));
            labelPaint.setColor(Color.WHITE);
            labelPaint.setTextAlign(Paint.Align.CENTER);
            labelPaint.setTextSize(dp(17.5f));
            subPaint.setTypeface(font(context, 600));
            subPaint.setColor(Color.argb(178, 255, 255, 255));
            subPaint.setTextAlign(Paint.Align.CENTER);
            subPaint.setTextSize(dp(13.5f));
        }

        void setup(String label, String sub, float radius, String style, boolean hasArt) {
            this.label = label == null || label.isEmpty() ? "View More" : label;
            this.sub = sub == null ? "" : sub;
            this.radius = radius;
            this.style = style == null ? "tile" : style;
            this.hasArt = hasArt;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int w = getWidth();
            int h = getHeight();
            final boolean tiles = hasArt && (style.equals("mosaic") || style.equals("deck"));
            if (style.equals("tile")) {
                // Tile: no picture at all (the row's own posters are behind you). A dark card with the accent colour glowing from a corner and
                // large faint chevrons running off the right edge, so it reads as "keep going" rather than as another title.
                int ac = progressColor;
                bg.setShader(new LinearGradient(0, 0, w * 0.6f, h,
                    new int[]{Color.rgb(0x1b, 0x1b, 0x20), Color.rgb(0x0e, 0x0e, 0x11), Color.rgb(0x08, 0x08, 0x0a)},
                    new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
                canvas.drawRoundRect(0, 0, w, h, radius, radius, bg);
                bg.setShader(new android.graphics.RadialGradient(w * 0.92f, h * 0.08f, Math.max(w, h) * 0.85f,
                    new int[]{Color.argb(86, Color.red(ac), Color.green(ac), Color.blue(ac)), Color.argb(0, Color.red(ac), Color.green(ac), Color.blue(ac))}, null, Shader.TileMode.CLAMP));
                canvas.drawRoundRect(0, 0, w, h, radius, radius, bg);
                chev.setColor(Color.argb(34, Color.red(ac), Color.green(ac), Color.blue(ac)));
                chev.setStrokeWidth(dp(9));
                float cw = h * 0.20f;
                for (int i = 0; i < 2; i++) {
                    float cxx = w - cw * (0.35f + i * 0.9f);
                    chev.setAlpha(i == 0 ? 52 : 26);
                    chevPath.reset();
                    chevPath.moveTo(cxx - cw, h * 0.5f - cw * 1.7f);
                    chevPath.lineTo(cxx, h * 0.5f);
                    chevPath.lineTo(cxx - cw, h * 0.5f + cw * 1.7f);
                    canvas.save();
                    canvas.clipRect(0, 0, w, h);
                    canvas.drawPath(chevPath, chev);
                    canvas.restore();
                }
            } else if (!hasArt && style.equals("minimal")) {
                // Minimal: no art, a quiet glass card.
                bg.setShader(null);
                bg.setColor(Color.rgb(0x11, 0x11, 0x14));
                canvas.drawRoundRect(0, 0, w, h, radius, radius, bg);
                bg.setShader(new LinearGradient(w * 0.2f, 0, w * 0.8f, h,
                    new int[]{Color.argb(23, 255, 255, 255), Color.argb(8, 255, 255, 255)}, null, Shader.TileMode.CLAMP));
                canvas.drawRoundRect(0, 0, w, h, radius, radius, bg);
            } else if (!hasArt) {
                bg.setShader(new LinearGradient(w * 0.35f, 0, w * 0.65f, h,
                    new int[]{Color.rgb(0x23, 0x23, 0x27), Color.rgb(0x14, 0x14, 0x17), Color.rgb(0x09, 0x09, 0x0b)},
                    new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
                canvas.drawRoundRect(0, 0, w, h, radius, radius, bg);
            } else if (style.equals("backdrop")) {
                bg.setShader(new android.graphics.RadialGradient(w / 2f, h * 0.45f, Math.max(w, h) * 0.6f,
                    new int[]{Color.argb(26, 0, 0, 0), Color.argb(115, 0, 0, 0)}, null, Shader.TileMode.CLAMP));
                canvas.drawRoundRect(0, 0, w, h, radius, radius, bg);
            } else {
                boolean mosaic = style.equals("mosaic");
                float from = mosaic ? 0.30f : 0.45f;
                float mid = mosaic ? 0.62f : 0.72f;
                bg.setShader(new LinearGradient(0, 0, 0, h,
                    new int[]{Color.TRANSPARENT, Color.TRANSPARENT, Color.argb(mosaic ? 191 : 217, 9, 9, 11), Color.argb(mosaic ? 245 : 247, 9, 9, 11)},
                    new float[]{0f, from, mid, 1f}, Shader.TileMode.CLAMP));
                canvas.drawRoundRect(0, 0, w, h, radius, radius, bg);
            }
            line.setColor(Color.argb(20, 255, 255, 255));
            canvas.drawRoundRect(dp(0.5f), dp(0.5f), w - dp(0.5f), h - dp(0.5f), radius, radius, line);
            boolean focused = getParent() != null && getParent().getParent() != null
                && ((View) getParent().getParent()).isFocused();
            float discD = dp(tiles ? 50 : 65);
            float glyph = dp(tiles ? 27 : 35);
            float gap = dp(12);
            float labelH = dp(22);
            float subH = sub.isEmpty() ? 0 : dp(20);
            float total = discD + gap + labelH + (subH > 0 ? dp(6) + subH : 0);
            float top = tiles ? h - h * 0.09f - total : (h - total) / 2f;
            float cx = w / 2f;
            float cy = top + discD / 2f;
            final boolean tile = style.equals("tile");
            final int acc = progressColor;
            disc.setColor(focused ? (tile ? acc : Color.WHITE) : (tile ? Color.argb(46, Color.red(acc), Color.green(acc), Color.blue(acc)) : Color.argb(31, 255, 255, 255)));
            canvas.drawCircle(cx, cy, discD / 2f, disc);
            if (!focused) {
                line.setColor(tile ? Color.argb(150, Color.red(acc), Color.green(acc), Color.blue(acc)) : Color.argb(56, 255, 255, 255));
                canvas.drawCircle(cx, cy, discD / 2f - dp(0.5f), line);
            }
            // Lucide chevron-right (m9 18 6-6-6-6 on a 24 grid) at 35 px.
            float s = glyph / 24f;
            chev.setColor(focused ? Color.rgb(17, 17, 17) : Color.WHITE);
            chev.setStrokeWidth(2.25f * s);
            chevPath.reset();
            float ox = cx - glyph / 2f;
            float oy = cy - glyph / 2f;
            chevPath.moveTo(ox + 9 * s, oy + 18 * s);
            chevPath.lineTo(ox + 15 * s, oy + 12 * s);
            chevPath.lineTo(ox + 9 * s, oy + 6 * s);
            canvas.drawPath(chevPath, chev);
            float base = top + discD + gap + dp(16);
            canvas.drawText(label, cx, base, labelPaint);
            if (subH > 0) {
                String shown = sub;
                float max = w * 0.86f;
                while (shown.length() > 1 && subPaint.measureText(shown) > max) shown = shown.substring(0, shown.length() - 1);
                if (!shown.equals(sub)) shown = shown.trim() + "...";
                canvas.drawText(shown, cx, base + dp(26), subPaint);
            }
        }
    }

    /** The watched tick: accent circle with a dark check, in the corner the Settings chose. */
    private final class TickView extends View {
        private final Paint disc = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint check = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();

        TickView(Context context) {
            super(context);
            disc.setColor(progressColor);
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
            disc.setShadowLayer(dp(3), 0, dp(1.5f), Color.argb(90, 0, 0, 0));
            canvas.drawCircle(cx, cy, w / 2f - dp(2), disc);
            // Lucide check (M20 6 9 17l-5-5 on a 24 grid) at 15 px.
            float size = dp(15);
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
