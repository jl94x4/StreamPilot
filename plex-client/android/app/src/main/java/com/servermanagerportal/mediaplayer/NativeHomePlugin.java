package com.servermanagerportal.mediaplayer;

import org.json.JSONArray;
import org.json.JSONObject;
import android.app.Activity;
import android.graphics.Color;
import android.view.View;
import android.view.ViewGroup;

import androidx.activity.ComponentActivity;
import androidx.activity.OnBackPressedCallback;


import java.util.List;

/**
 * Hosts the native TV Home (NativeHomeView) BEHIND the WebView. While it is up the WebView is
 * transparent, so the web page keeps drawing the sidebar, clock and billboard details on top of
 * the native backdrop and rows. The web app sends finished rows as JSON, and gets focus / open /
 * long-press / back / left-edge events back; the web app keeps every action.
 */
public class NativeHomePlugin extends NativeScreenHost {


    /** The live plugin, so Kotlin can drive the native views without a JS call (see NativeNavigator). */
    static volatile NativeHomePlugin instance;

    /** Native navigation: sees every event before it goes to JS; true = handled, nothing is emitted. */
    interface Interceptor {
        boolean handle(String event, String rowId, String key);
    }

    static volatile Interceptor interceptor;

    @Override
    public void load() {
        instance = this;
        // Home cards open in the native navigator by default (PlexClient.navEnable({on:false}) turns it off)
        NativeNavigator.INSTANCE.setAppContext(getContext().getApplicationContext());
        NativeNavigator.INSTANCE.setHomeHook(true);
    }

    /** A page of the shared native page container, shown now. */
    void showPageJson(final String json, final boolean touch, final int top) {
        showPageJson(json, touch, top, "");
    }

    /** With [backdrop], the picture is drawn behind the page by the native details surface (as the web page asks for with enterDetails). */
    private String lastCinematic = "";

    void showPageJson(final String json, final boolean touch, final int top, final String backdrop) {
        final Activity activity = getActivity();
        if (activity == null) return;
        activity.runOnUiThread(() -> {
            try {
                NativePageView v = ensurePage(activity);
                ensureView(activity);
                // the page covers the screen: Home's native layers (rows, billboard copy) go
                if (settingsView != null) settingsView.clear(); // a page opened by deep link while Settings is up must not draw over it
                if (rail != null) rail.clear();
                for (NativeDetailRail r : detailRails.values()) r.clear();
                if (detailsText != null) detailsText.clear();
                if (detailActions != null) detailActions.clear();
                if (seasonTabs != null) seasonTabs.clear();
                if (view != null) {
                    view.clearBillboard();
                    view.leaveDetails();
                    view.leaveBrowse();
                    view.setVisibility(View.GONE);
                }
                setWebTransparent(false);
                if (backdrop != null && !backdrop.isEmpty() && view != null) {
                    view.animate().cancel();
                    view.setAlpha(1f);
                    view.setVisibility(View.VISIBLE);
                    view.blankIfNewPicture(backdrop); // the page opens at once; the old title's picture is not left on screen while the new one loads
                    // Settings > Title pages > Cinematic intro: the picture drifts in once per opening (not again on each rebuild of the same page)
                    boolean cine = NativeMotion.cinematic && !NativeMotion.reduce && !backdrop.equals(lastCinematic);
                    lastCinematic = backdrop;
                    view.enterDetails(backdrop, "", true, cine);
                    setWebTransparent(true);
                    final NativeHomeView layer = view;
                    layer.setDetailsScroll(0f);
                    v.setScrollListener(px -> { if (layer.getHeight() > 0) layer.setDetailsScroll(-px / layer.getHeight()); }); // the picture (not the page colour) moves with the page, as on the old web page
                } else {
                    v.setScrollListener(null);
                }
                // Back goes to the navigator while its page is up
                if (backCallback != null) backCallback.setEnabled(true);
                v.setTouch(touch);
                android.view.ViewGroup.LayoutParams lp = v.getLayoutParams();
                if (lp instanceof android.widget.FrameLayout.LayoutParams && ((android.widget.FrameLayout.LayoutParams) lp).topMargin != top) {
                    ((android.widget.FrameLayout.LayoutParams) lp).topMargin = top;
                    v.setLayoutParams(lp);
                }
                final boolean wasShown = v.getVisibility() == View.VISIBLE;
                v.setData(new org.json.JSONObject(json));
                if (!wasShown) v.enter(); // a page coming up from Home / a grid settles in; a rebuild or a Back between pages does not replay it
                if (!touch && !NativeChrome.INSTANCE.getMenuOpen() && !v.hasFocusInside() && !overlayHasFocus()) v.requestFocusInside(); // a rebuild landing under the open side menu must not take the remote from it
            } catch (Throwable err) {
                SpLog.swallowed(err);
            }
        });
    }

    /** The remote goes back to the web page. */
    void hidePageNative() {
        lastCinematic = "";
        final Activity activity = getActivity();
        if (activity == null || pageView == null) return;
        activity.runOnUiThread(() -> {
            boolean had = pageView.hasFocusInside();
            pageView.setScrollListener(null);
            pageView.clear();
            if (backCallback != null) backCallback.setEnabled(false);
            if (view != null) {
                view.leaveDetails();
                view.setVisibility(View.GONE);
            }
            setWebTransparent(false);
            if (had) NativeFocusGuard.handBack(activity);
        });
    }

    private NativeHomeView view;

    private OnBackPressedCallback backCallback;
    private NativeHomeImages images;

    /** The rows the web last bound, so the navigator can bring Home back when its last page closes. */
    private volatile String lastRows = "";
    private volatile boolean livePending;

    /** Home again after the navigator's last page: the last rows, shown the way `show` does (focus back on the rows). */
    void restoreHome() {
        final Activity activity = getActivity();
        final String json = lastRows;
        if (activity == null || json.isEmpty()) return;
        activity.runOnUiThread(() -> {
            try {
                ensureView(activity);
                view.setRowsTopDp(-1f);
                view.bind(view.parse(json));
                view.leaveDetails();
                view.leaveBrowse();
                view.animate().cancel();
                view.setAlpha(1f);
                view.setVisibility(View.VISIBLE);
                setWebTransparent(true);
                backCallback.setEnabled(true);
                NativeHero.INSTANCE.restore();
                view.restoreFocus();
            } catch (Throwable t) {
                SpLog.swallowed(t);
            }
        });
    }

    /** Kotlin boot (no web page) puts the Home rows up. */
    void showRowsJson(final String json) { showRowsJson(json, true); }

    /** Keep = false: the rows are a library's Recommended page, so Back-to-Home still restores the real Home rows. */
    /** A quiet refresh of the rows on screen: same rows, new posters slide in; nothing resets. */
    /** Slip in only the rows that are new (see [NativeHomeView.insertRows]); true when that was done. Blocks the caller (a worker thread) briefly. */
    boolean showRowsInsert(final String json) {
        final Activity activity = getActivity();
        if (activity == null || json == null || json.isEmpty()) return false;
        final boolean[] ok = {false};
        final java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
        activity.runOnUiThread(() -> {
            try {
                if (view == null || view.getVisibility() != View.VISIBLE || view.isDetailsMode() || view.isBrowseMode()) return;
                if (pageView != null && pageView.getVisibility() == View.VISIBLE) return;
                ok[0] = view.insertRows(view.parse(json));
            } catch (Throwable t) {
                SpLog.swallowed(t);
            } finally {
                done.countDown();
            }
        });
        try { done.await(2, java.util.concurrent.TimeUnit.SECONDS); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
        if (ok[0]) lastRows = json;
        return ok[0];
    }

    void showRowsLive(final String json) {
        final Activity activity = getActivity();
        if (activity == null || json == null || json.isEmpty()) return;
        lastRows = json;
        activity.runOnUiThread(() -> {
            try {
                if (view != null && view.onLeaveDetails == null) view.onLeaveDetails = () -> {
                    // Home is back from a title page: rows that changed while it was away (a title just watched) are applied now
                    if (livePending && view != null) { livePending = false; try { java.util.List<NativeHomeView.Row> p = view.parse(lastRows); if (!view.liveBind(p)) view.insertRows(p); } catch (Throwable t) { SpLog.swallowed(t); } }
                };
                if (view == null || view.getVisibility() != View.VISIBLE || view.isDetailsMode() || view.isBrowseMode()) { livePending = true; return; }
                if (pageView != null && pageView.getVisibility() == View.VISIBLE) { livePending = true; return; }
                livePending = false;
                java.util.List<NativeHomeView.Row> parsed = view.parse(json);
                if (!view.liveBind(parsed)) view.insertRows(parsed); // a row that was not there yet (the first Continue Watching card) is slipped in
            } catch (Throwable t) {
                SpLog.swallowed(t);
            }
        });
    }

    void showRowsJson(final String json, final boolean keep) {
        final Activity activity = getActivity();
        if (activity == null || json == null || json.isEmpty()) return;
        if (keep) lastRows = json;
        activity.runOnUiThread(() -> {
            try {
                if (pageView != null && pageView.getVisibility() == View.VISIBLE) return;
                // Home's own rows landing late (a slow server, a retry) while a library page is open: kept for Back to Home, not
                // drawn (they replaced the grid under the library's header, reported 16 Dec)
                if (keep && NativeBrowse.INSTANCE.getOpen()) return;
                ensureView(activity);
                List<NativeHomeView.Row> rows = view.parse(json);
                view.setRowsTopDp(-1f); // a library's Recommended tab lays its rows out as Home does, hero text and all
                view.bind(rows);
                boolean wasHidden = view.getVisibility() != View.VISIBLE || view.isDetailsMode();
                view.leaveDetails();
                view.leaveBrowse();
                view.animate().cancel();
                if (wasHidden) view.setAlpha(0f);
                if (wasHidden) view.beginRestore();
                view.setVisibility(View.VISIBLE);
                view.animate().alpha(1f).setDuration(NativeMotion.dur(wasHidden ? 220 : 0)).start();
                setWebTransparent(true);
                backCallback.setEnabled(true);
                view.restoreFocus();
                view.postDelayed(() -> {
                    if (view == null || view.getVisibility() != View.VISIBLE || view.isDetailsMode() || view.isBrowseMode()) return;
                    if (activity.getCurrentFocus() != null && !NativeFocusGuard.resting(activity.getCurrentFocus())) return;
                    backCallback.setEnabled(true);
                    view.restoreFocus();
                }, 600);
            } catch (Throwable t) {
                SpLog.swallowed(t);
            }
        });
    }


    /**. */
    /**
     * Called off the main thread before a library grid is shown: decodes the first screen of posters (up to {@code maxMs}) so the grid
     * appears with its pictures already in place instead of as empty dark tiles that fill in one by one.
     */
    void preloadPosters(final String json, final long maxMs) {
        final Activity activity = getActivity();
        if (activity == null) return;
        try {
            org.json.JSONObject root = new org.json.JSONObject(json);
            org.json.JSONArray items = root.optJSONArray("items");
            org.json.JSONObject layout = root.optJSONObject("layout");
            if (items == null || layout == null) return;
            if (images == null) images = new NativeHomeImages(activity.getApplicationContext());
            final NativeHomeImages loader = images;
            float k = activity.getResources().getDisplayMetrics().widthPixels / 960f;
            int w = Math.max(1, Math.round((float) layout.optDouble("cardW", 200.7) * k));
            int h = Math.max(1, Math.round((float) layout.optDouble("posterH", 301) * k));
            java.util.ArrayList<String> urls = new java.util.ArrayList<>();
            int want = Math.min(items.length(), Math.max(1, layout.optInt("cols", 8)) * 2);
            for (int i = 0; i < want; i++) {
                String u = items.optJSONObject(i) == null ? "" : items.optJSONObject(i).optString("img");
                if (!u.isEmpty()) { urls.add(u); loader.prefetch(u, w, h); }
            }
            long end = System.currentTimeMillis() + maxMs;
            while (System.currentTimeMillis() < end) {
                boolean all = true;
                for (String u : urls) if (!loader.cached(u)) { all = false; break; }
                if (all) return;
                Thread.sleep(25);
            }
        } catch (Throwable ignored) { SpLog.swallowed(ignored); }
    }

    void showBrowseJson(final String json, final double vw, final String rgb) {
        final Activity activity = getActivity();
        if (activity != null) applyBrowse(activity, json, vw, true, rgb, true);
    }

    /** Back from a title: the grid again, keeping the windows it had paged in and its scroll place (a fresh show would reset it to the first window and card). */
    void resumeBrowseJson(final String json, final double vw, final String rgb) {
        final Activity activity = getActivity();
        if (activity != null) applyBrowse(activity, json, vw, false, rgb, true, true);
    }

    /** The Browse grid replaced without taking the remote (Search keeps it on the keyboard while results change). */
    void showBrowseJsonKeepFocus(final String json, final double vw, final String rgb) {
        final Activity activity = getActivity();
        if (activity != null) applyBrowse(activity, json, vw, true, rgb, false);
    }

    void focusHeaderNative(final String key) {
        final Activity activity = getActivity();
        if (activity == null) return;
        activity.runOnUiThread(() -> { if (libHeader != null) { if (backCallback != null) backCallback.setEnabled(true); libHeader.focusKey(key); } });
    }

    void focusBrowseKey(final String key) {
        final Activity activity = getActivity();
        if (activity == null) return;
        activity.runOnUiThread(() -> { if (browse != null) { if (backCallback != null) backCallback.setEnabled(true); browse.focusKey(key); } });
    }

    /** . */
    void showLibHeaderJson(final String json) {
        final Activity activity = getActivity();
        if (activity == null) return;
        activity.runOnUiThread(() -> {
            try {
                org.json.JSONObject root = new org.json.JSONObject(json);
                // a library's late answer (a sort, a tab, the first window) must not draw its header over a title page opened meanwhile
                if (!root.optBoolean("hidden", false) && pageView != null && pageView.getVisibility() == View.VISIBLE) return;
                NativeBillboardView.headerAbove = !root.optBoolean("hidden", false);
                ensureLibHeader(activity).setData(root);
            } catch (Throwable t) { SpLog.swallowed(t); }
        });
    }

    private void applyBrowse(final Activity activity, final String json, final double vw, final boolean fresh, final String rgb, final boolean focus) {
        applyBrowse(activity, json, vw, fresh, rgb, focus, false);
    }

    private void applyBrowse(final Activity activity, final String json, final double vw, final boolean fresh, final String rgb, final boolean focus, final boolean keepItems) {
        activity.runOnUiThread(() -> {
            try {
                // A grid that finishes loading after a title page opened over it (the user pressed a poster while a sort, a filter or the
                // first window was still coming) used to be drawn on top of the page and take the remote. The caller keeps the data
                // (NativeBrowse.lastData), so Back from the title shows it. Back itself (keepItems) runs after the page is gone.
                if (!keepItems && pageView != null && pageView.getVisibility() == View.VISIBLE) {
                    android.util.Log.i("NativeHome", "grid held back: a title page is up");
                    return;
                }
                ensureView(activity);
                ensureBrowse(activity);
                boolean wasHidden = view.getVisibility() != View.VISIBLE || !view.isBrowseMode();
                view.animate().cancel();
                view.leaveDetails();
                view.enterBrowse(rgb);
                if (wasHidden) view.setAlpha(0f);
                view.setVisibility(View.VISIBLE);
                view.animate().alpha(1f).setDuration(NativeMotion.dur(wasHidden ? 220 : 0)).start();
                setWebTransparent(true);
                browse.setData(json, (float) vw, fresh);
                if (keepItems) browse.restoreStash(json);
                if (focus && (wasHidden || !browse.hasFocusInside() || browse.needsStatusFocus() || NativeFocusGuard.resting(activity.getCurrentFocus()))) {
                    backCallback.setEnabled(true);
                    browse.restoreFocus();
                }
            } catch (Throwable ignored) { SpLog.swallowed(ignored); }
        });
    }

    /** Remove every native overlay so the next show builds fresh ones (new font). */
    private void resetViews(Activity activity) {
        if (menu != null) {
            ViewGroup p = menu.getParent() instanceof ViewGroup ? (ViewGroup) menu.getParent() : null;
            if (p != null) p.removeView(menu);
            menu = null;
        }
        for (NativeDetailRail r : detailRails.values()) {
            r.clear();
            if (r.getParent() instanceof ViewGroup) ((ViewGroup) r.getParent()).removeView(r);
        }
        detailRails.clear();
        if (detailsText != null) {
            detailsText.clear();
            if (detailsText.getParent() instanceof ViewGroup) ((ViewGroup) detailsText.getParent()).removeView(detailsText);
            detailsText = null;
        }
        if (seasonTabs != null) {
            seasonTabs.clear();
            if (seasonTabs.getParent() instanceof ViewGroup) ((ViewGroup) seasonTabs.getParent()).removeView(seasonTabs);
            seasonTabs = null;
        }
        if (detailActions != null) {
            detailActions.clear();
            if (detailActions.getParent() instanceof ViewGroup) ((ViewGroup) detailActions.getParent()).removeView(detailActions);
            detailActions = null;
        }
        if (settingsView != null) {
            settingsView.clear();
            if (settingsView.bgView != null && settingsView.bgView.getParent() instanceof ViewGroup) ((ViewGroup) settingsView.bgView.getParent()).removeView(settingsView.bgView);
            if (settingsView.getParent() instanceof ViewGroup) ((ViewGroup) settingsView.getParent()).removeView(settingsView);
            settingsView = null;
        }
        if (searchView != null) {
            searchView.clear();
            if (searchView.getParent() instanceof ViewGroup) ((ViewGroup) searchView.getParent()).removeView(searchView);
            searchView = null;
        }
        if (libManager != null) {
            libManager.clear();
            if (libManager.getParent() instanceof ViewGroup) ((ViewGroup) libManager.getParent()).removeView(libManager);
            libManager = null;
        }
        if (libHeader != null) {
            libHeader.clear();
            if (libHeader.getParent() instanceof ViewGroup) ((ViewGroup) libHeader.getParent()).removeView(libHeader);
            libHeader = null;
        }
        if (chromeView != null) {
            chromeView.clear();
            if (chromeView.getParent() instanceof ViewGroup) ((ViewGroup) chromeView.getParent()).removeView(chromeView);
            chromeView = null;
        }
        if (rail != null) {
            rail.clear();
            if (rail.getParent() instanceof ViewGroup) ((ViewGroup) rail.getParent()).removeView(rail);
            rail = null;
        }
        browse = null; // lives inside the Home view
        if (view != null) {
            if (view.getParent() instanceof ViewGroup) ((ViewGroup) view.getParent()).removeView(view);
            view = null;
        }
        if (backCallback != null) {
            backCallback.remove();
            backCallback = null;
        }
        setWebTransparent(false);
    }

    /** The look statics were set natively (NativeAppearance): redraw the rows with them. */
    void applyLookNative() {
        final Activity activity = getActivity();
        if (activity == null) return;
        activity.runOnUiThread(() -> {
            NativePhoneTheme.changed();
            try { if (view != null) view.applyLook(); } catch (Throwable ignored) { SpLog.swallowed(ignored); }
        });
    }

    /** The app font changed after a save: the native screens were built in the old one, so they are torn down and Home is drawn again. */
    void fontChangedNative(final android.content.Context context) {
        final Activity activity = getActivity();
        if (activity == null) return;
        activity.runOnUiThread(() -> {
            try { resetViews(activity); } catch (Throwable ignored) { SpLog.swallowed(ignored); }
            NativeGarlandView.sync(activity);
            NativeBoot.INSTANCE.showHome(activity);
        });
    }

    /** Whether the Home billboard copy for [key] is on screen (false before Home exists). */
    boolean billboardOnScreen(String key) { return view != null && view.billboardOnScreen(key); }

    void clearBillboardNative() {
        final Activity activity = getActivity();
        if (activity != null) activity.runOnUiThread(() -> { if (view != null) view.clearBillboard(); });
    }

    /**. */
    void showBillboardJson(final String json) {
        final Activity activity = getActivity();
        final NativeHomeView home = view;
        if (activity == null || home == null) return;
        activity.runOnUiThread(() -> {
            try {
                if (pageView != null && pageView.getVisibility() == View.VISIBLE) return;
                home.setBillboard(json);
            } catch (Throwable err) { SpLog.swallowed(err); }
        });
    }

    private NativeSeasonTabs seasonTabs;

    private NativeDetailActions detailActions;

    private NativeLibHeader libHeader;

    private NativeLibHeader ensureLibHeader(Activity activity) {
        if (libHeader != null) return libHeader;
        ensureView(activity);
        libHeader = new NativeLibHeader(activity, railListener);
        ViewGroup parent = activity.findViewById(android.R.id.content);
        parent.addView(libHeader, new android.widget.FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        if (chromeView != null) chromeView.bringToFront();
        return libHeader;
    }

    private NativeLibManager libManager;

    private NativeLibManager ensureLibManager(Activity activity) {
        if (libManager != null) return libManager;
        ensureView(activity);
        libManager = new NativeLibManager(activity, railListener);
        ViewGroup parent = activity.findViewById(android.R.id.content);
        parent.addView(libManager, new android.widget.FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        if (chromeView != null) chromeView.bringToFront();
        return libManager;
    }

    private NativeChromeView chromeView;

    private NativeChromeView ensureChrome(Activity activity) {
        if (chromeView != null) return chromeView;
        ensureView(activity);
        chromeView = new NativeChromeView(activity, railListener, images);
        ViewGroup parent = activity.findViewById(android.R.id.content);
        parent.addView(chromeView, new android.widget.FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        chromeView.bringToFront();
        return chromeView;
    }

    /**. */
    void showChromeJson(final String json) {
        final Activity activity = getActivity();
        if (activity == null) return;
        activity.runOnUiThread(() -> {
            try { ensureChrome(activity).setData(new org.json.JSONObject(json)); }
            catch (Throwable t) { SpLog.swallowed(t); }
        });
    }

    boolean chromeHoldsFocus() {
        return chromeView != null && chromeView.hasFocusInside() && !chromeView.widgetFocused();
    }

    boolean widgetFocused() {
        return chromeView != null && chromeView.widgetFocused();
    }

    void focusChromeKey(final String key) {
        final Activity activity = getActivity();
        if (activity == null) return;
        activity.runOnUiThread(() -> { if (chromeView != null) chromeView.focusKey(key); });
    }

    /** The rows slide right (menu open) and stop taking focus, or come back. */
    void setRowsShiftNative(final float px, final boolean blocked) {
        final Activity activity = getActivity();
        if (activity == null) return;
        activity.runOnUiThread(() -> {
            if (view != null) { view.setRowsShift(px); view.setBlocked(blocked); }
            // a library page's header (title, tabs, Sort / Filters) moves with its grid
            if (libHeader != null) {
                float hd = libHeader.getVisibility() == View.VISIBLE ? activity.getResources().getDisplayMetrics().density * px : 0f; // Home's amount (dp)
                libHeader.animate().cancel();
                libHeader.animate().translationX(hd).setDuration(NativeMotion.dur(180)).setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
            }
            // a title page slides over with the menu too (it used to sit under it)
            if (pageView != null) {
                float d = pageView.getVisibility() == View.VISIBLE ? activity.getResources().getDisplayMetrics().density * px : 0f;
                pageView.animate().cancel();
                pageView.animate().translationX(d).setDuration(NativeMotion.dur(180)).setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
            }
        });
    }

    /** Focus back on Home's rows (what `focusRows` does for the page). */
    int[] homePosNative() {
        return view != null ? view.focusPos() : new int[] { 0, 0 };
    }

    void focusPosNative(final int r, final int c) {
        final Activity activity = getActivity();
        if (activity == null) return;
        activity.runOnUiThread(() -> {
            if (view != null && view.getVisibility() == View.VISIBLE) { backCallback.setEnabled(true); view.focusPos(r, c); }
        });
    }

    void focusRowsNative() {
        final Activity activity = getActivity();
        if (activity == null) return;
        activity.runOnUiThread(() -> {
            if (view != null && view.getVisibility() == View.VISIBLE) { backCallback.setEnabled(true); view.restoreFocus(); }
        });
    }

    private NativeSearchView searchView;

    private NativeSearchView ensureSearch(Activity activity) {
        if (searchView != null) return searchView;
        ensureView(activity);
        searchView = new NativeSearchView(activity, railListener);
        ViewGroup parent = activity.findViewById(android.R.id.content);
        parent.addView(searchView, new android.widget.FrameLayout.LayoutParams(1, 1));
        searchView.setSuppressed(detailSuppressed);
        return searchView;
    }

    /** The search keyboard; rect in layout units of [vw]. */
    void showSearchJson(final String json, final float x, final float y, final float w, final float h, final float vw) {
        final Activity activity = getActivity();
        if (activity == null) return;
        activity.runOnUiThread(() -> {
            try {
                NativeSearchView v = ensureSearch(activity);
                v.setData(new org.json.JSONObject(json));
                v.setRect(x, y, w, h, vw);
                if (backCallback != null) backCallback.setEnabled(true);
            } catch (Throwable err) { SpLog.swallowed(err); }
        });
    }

    void hideSearchNative() {
        final Activity activity = getActivity();
        if (activity != null && searchView != null) activity.runOnUiThread(() -> searchView.clear());
    }

    void focusSearchNative(final String key) {
        final Activity activity = getActivity();
        if (activity != null && searchView != null) activity.runOnUiThread(() -> searchView.focusKey(key));
    }

    private NativeDialogView dialogView;

    /** A dialog, menu or info card is up and holds the remote: a page rebuilt under it must not take it. */
    private boolean overlayHasFocus() {
        return (dialogView != null && dialogView.hasFocusInside()) || (menu != null && menu.getVisibility() == View.VISIBLE && menu.findFocus() != null) || (infoView != null && infoView.getVisibility() == View.VISIBLE && infoView.findFocus() != null);
    }

    /** (the navigator's menu); [json] null / empty hides it. */
    void showDialogJson(final String json) {
        final Activity activity = getActivity();
        if (activity == null) return;
        activity.runOnUiThread(() -> {
            try {
                if (json == null || json.isEmpty()) {
                    if (dialogView != null) {
                        boolean had = dialogView.hasFocusInside();
                        dialogView.clear();
                        if (had && liveTv != null && liveTv.getVisibility() == View.VISIBLE) liveTv.requestFocusInside();
                        else if (had && pageView != null) pageView.requestFocusInside();
                    }
                    return;
                }
                if (dialogView == null) {
                    dialogView = new NativeDialogView(activity, key -> emit("dialogPick", "", key));
                    ViewGroup parent = activity.findViewById(android.R.id.content);
                    parent.addView(dialogView, new android.widget.FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                }
                dialogView.setData(new org.json.JSONObject(json));
                dialogView.bringToFront();
            } catch (Throwable t) {
                SpLog.swallowed(t);
            }
        });
    }

    private NativeScreensaverView screensaverView;

    /** The native screensaver controller's entry: draw this frame over everything. */
    void showScreensaverNative(final Activity activity, final String json) {
        activity.runOnUiThread(() -> {
            try {
                if (images == null) images = new NativeHomeImages(activity.getApplicationContext());
                if (screensaverView == null) {
                    screensaverView = new NativeScreensaverView(activity, images, key -> { });
                    ViewGroup parent = activity.findViewById(android.R.id.content);
                    parent.addView(screensaverView, new android.widget.FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                }
                screensaverView.setData(new org.json.JSONObject(json));
                screensaverView.bringToFront();
            } catch (Throwable t) {
                SpLog.swallowed(t);
            }
        });
    }

    void hideScreensaverNative() {
        final Activity activity = getActivity();
        if (activity != null && screensaverView != null) activity.runOnUiThread(() -> {
            screensaverView.clear();
            // the screensaver held the remote: give it back to Live TV when that is what is open
            if (liveTv != null && liveTv.getVisibility() == View.VISIBLE && (dialogView == null || !dialogView.hasFocusInside())) liveTv.requestFocusInside();
        });
    }

    private OnBackPressedCallback authBack;

    /** The phone's Back gesture: while the native "Who's watching?" screen is up it goes back (the TV key path handles its own). */
    private void armAuthBack(Activity activity) {
        if (authBack != null || !(activity instanceof androidx.activity.ComponentActivity)) return;
        authBack = new OnBackPressedCallback(false) {
            @Override public void handleOnBackPressed() {
                if (authView != null && authView.showing()) authView.goBack();
            }
        };
        ((androidx.activity.ComponentActivity) activity).getOnBackPressedDispatcher().addCallback(authBack);
    }

    private NativeAuthView authView;

    /** The Kotlin-driven sign-in screen: [json] shows / updates it, null hides it. */
    void showAuthJson(final String json) {
        final Activity activity = getActivity();
        if (activity == null) return;
        activity.runOnUiThread(() -> {
            try {
                if (json == null) {
                    if (authView != null) authView.clear();
                    if (authBack != null) authBack.setEnabled(false);
                    return;
                }
                if (authView == null) {
                    authView = new NativeAuthView(activity, key -> emit("authPick", "", key));
                    ViewGroup parent = activity.findViewById(android.R.id.content);
                    parent.addView(authView, new android.widget.FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                }
                armAuthBack(activity);
                authView.setData(new org.json.JSONObject(json));
                authView.bringToFront();
                if (authBack != null) authBack.setEnabled(true);
            } catch (Throwable t) {
                SpLog.swallowed(t);
            }
        });
    }

    private NativeSettingsView settingsView;

    // ----- Settings > Appearance > Theme: a theme is shown behind Settings while its row is highlighted in the list -----
    private String previewBaseKey, previewBaseLevel;
    private View previewSnow, previewSky;

    /** Show theme [name] at decoration [level] now (garland, side-menu lights and its sky over Settings' backdrop); [endThemePreview] puts the real one back. */
    void previewThemeNative(final String name, final String level) {
        final Activity activity = getActivity();
        if (activity == null) return;
        if (previewBaseKey == null) { previewBaseKey = NativeTheme.key; previewBaseLevel = NativeTheme.strength; }
        NativeTheme.apply(name, level);
        activity.runOnUiThread(() -> {
            try {
                removePreviewViews();
                NativeGarlandView.sync(activity);
                if (settingsView != null && settingsView.bgView != null && settingsView.bgView.getParent() instanceof ViewGroup) {
                    ViewGroup parent = (ViewGroup) settingsView.bgView.getParent();
                    int at = parent.indexOfChild(settingsView.bgView) + 1;
                    ViewGroup.LayoutParams match = new android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
                    if (NativeTheme.snow) { previewSnow = new NativeSnowView(activity, () -> true); parent.addView(previewSnow, at++, match); }
                    if (NativeTheme.sky) { previewSky = new NativeFireworksView(activity, () -> true); parent.addView(previewSky, at, match); }
                }
                NativeChrome.INSTANCE.refresh();
            } catch (Throwable t) { SpLog.swallowed(t); }
        });
    }

    /** Take the previewed theme down. [restore]: also bring back the theme that was on before it (the statics are put back at once, on this thread). */
    void endThemePreview(final boolean restore) {
        final Activity activity = getActivity();
        if (restore && previewBaseKey != null) {
            NativeTheme.apply(previewBaseKey, previewBaseLevel);
            previewBaseKey = null;
            previewBaseLevel = null;
        }
        if (activity == null) return;
        activity.runOnUiThread(() -> {
            try {
                removePreviewViews();
                if (restore) { NativeGarlandView.sync(activity); NativeChrome.INSTANCE.refresh(); }
            } catch (Throwable t) { SpLog.swallowed(t); }
        });
    }

    private void removePreviewViews() {
        for (View v : new View[] {previewSnow, previewSky}) if (v != null && v.getParent() instanceof ViewGroup) ((ViewGroup) v.getParent()).removeView(v);
        previewSnow = null;
        previewSky = null;
    }

    private NativeSettingsView ensureSettings(Activity activity) {
        if (settingsView != null) return settingsView;
        ensureView(activity);
        settingsView = new NativeSettingsView(activity, railListener);
        ViewGroup parent = activity.findViewById(android.R.id.content);
        View settingsBg = new View(activity);
        settingsBg.setBackgroundColor(0xFF1B1D22); // dark grey, not the app's near-black
        settingsBg.setVisibility(View.GONE);
        parent.addView(settingsBg, new android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        settingsView.bgView = settingsBg;
        settingsView.onShown = () -> { if (chromeView != null) chromeView.bringToFront(); };
        parent.addView(settingsView, new android.widget.FrameLayout.LayoutParams(1, 1));
        settingsView.setSuppressed(detailSuppressed);
        return settingsView;
    }

    /**; the Home rows go while it is up. */
    void showSettingsJson(final String json, final float x, final float w, final float vw) {
        final Activity activity = getActivity();
        if (activity == null) return;
        activity.runOnUiThread(() -> {
            try {
                ensureView(activity);
                if (view.getVisibility() == View.VISIBLE) { view.leaveBrowse(); view.setVisibility(View.INVISIBLE); }
                setWebTransparent(true);
                NativeSettingsView sv = ensureSettings(activity);
                sv.setData(new org.json.JSONObject(json));
                sv.setRect(x, 0f, w, 540f, vw);
            } catch (Throwable t) { SpLog.swallowed(t); }
        });
    }

    /** The Home rows go (a full-screen native screen such as the profile picker is next). */
    void hideRowsNative() {
        final Activity activity = getActivity();
        if (activity == null) return;
        activity.runOnUiThread(() -> { if (view != null) { view.leaveBrowse(); view.setVisibility(View.INVISIBLE); } });
    }

    void hideSettingsNative() {
        final Activity activity = getActivity();
        if (activity == null) return;
        activity.runOnUiThread(() -> { if (settingsView != null) settingsView.clear(); });
    }

    void refocusSettingsIfLost() {
        final Activity activity = getActivity();
        if (activity == null) return;
        activity.runOnUiThread(() -> { if (settingsView != null) settingsView.refocusIfLost(); });
    }

    void focusSettingsKey(final String key) {
        final Activity activity = getActivity();
        if (activity == null) return;
        activity.runOnUiThread(() -> { if (settingsView != null) { if (backCallback != null) backCallback.setEnabled(true); settingsView.focusKey(key); } });
    }

    private NativePageView pageView;

    /** A full-screen layer (the trailer preview) just under the title page: above the backdrop, below the page's text and rows. */
    void addUnderPage(final View v) {
        final Activity activity = getActivity();
        if (activity == null) return;
        activity.runOnUiThread(() -> {
            ViewGroup parent = activity.findViewById(android.R.id.content);
            int at = pageView != null ? parent.indexOfChild(pageView) : -1;
            parent.addView(v, at >= 0 ? at : parent.getChildCount(), new android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        });
    }

    /** The page has a selectable description block (Up from the buttons goes there before a trailer). */
    boolean pageHasDescription() {
        return pageView != null && pageView.hasKeyPrefix("syn~");
    }

    /** The title page is scrolled down: Up takes it back to its top first (then Up again plays the trailer). */
    boolean pageScrolledDown() {
        return pageView != null && pageView.getVisibility() == View.VISIBLE && pageView.scrolledDown();
    }

    void pageScrollToTop() {
        if (pageView != null) pageView.scrollToTop();
    }

    String pageFocusedKey() {
        return pageView == null || pageView.getVisibility() != View.VISIBLE || !pageView.hasFocusInside() ? "" : pageView.focusedKeyOrEmpty();
    }

    /** The trailer preview goes full screen (or back): the title page, its native rails / buttons and the side rail get out of its way. */
    void setTitleUiHidden(final boolean on) {
        final Activity activity = getActivity();
        if (activity == null) return;
        detailSuppressed = on;
        activity.runOnUiThread(() -> {
            if (pageView != null) pageView.setSuppressed(on);
            for (NativeDetailRail r : detailRails.values()) r.setSuppressed(on);
            if (detailsText != null) detailsText.setSuppressed(on);
            if (detailActions != null) detailActions.setSuppressed(on);
            if (seasonTabs != null) seasonTabs.setSuppressed(on);
            if (chromeView != null) chromeView.animate().alpha(on ? 0f : 1f).setDuration(200).start();
        });
    }

    void removeLayer(final View v) {
        final Activity activity = getActivity();
        if (activity == null) return;
        activity.runOnUiThread(() -> { if (v.getParent() instanceof ViewGroup) ((ViewGroup) v.getParent()).removeView(v); });
    }

    private NativePageView ensurePage(Activity activity) {
        if (pageView != null) return pageView;
        ensureView(activity);
        if (images == null) images = new NativeHomeImages(activity.getApplicationContext());
        pageView = new NativePageView(activity, images, railListener);
        // on the phone the page sits in the same layer as the phone menu, so the open menu draws over it
        ViewGroup parent = NativePhoneHomePlugin.instance != null ? NativePhoneHomePlugin.parentFor(activity) : activity.findViewById(android.R.id.content);
        parent.addView(pageView, new android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        pageView.setSuppressed(detailSuppressed);
        // the menu panel sits above a page that was added after it (the page's text and rails drew over the open menu)
        if (chromeView != null) chromeView.bringToFront();
        return pageView;
    }

    private NativeLiveTvView liveTv;

    private NativeLiveTvView ensureLiveTv(Activity activity) {
        if (liveTv != null) return liveTv;
        ensureView(activity);
        if (images == null) images = new NativeHomeImages(activity.getApplicationContext());
        liveTv = new NativeLiveTvView(activity, images, new NativeLiveTvView.Listener() {
            @Override
            public void onKey(String key) {
                emit("liveTvKey", "", key);
            }

            @Override
            public void onActivity() {
                emit("activity", "", "");
            }

            @Override
            public void onEdgeLeft() {
                if (backCallback != null) backCallback.setEnabled(false);
                focusWeb();
                emit("edgeLeft", "", "");
            }
        });
        ViewGroup parent = activity.findViewById(android.R.id.content);
        parent.addView(liveTv, new android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        if (chromeView != null) chromeView.bringToFront();
        return liveTv;
    }

    /**; the Home rows go while it is up. */
    void showLiveTvJson(final String json) {
        final Activity activity = getActivity();
        if (activity == null) return;
        activity.runOnUiThread(() -> {
            try {
                ensureView(activity);
                if (view.getVisibility() == View.VISIBLE) { view.leaveBrowse(); view.setVisibility(View.INVISIBLE); }
                setWebTransparent(true);
                NativeLiveTvView v = ensureLiveTv(activity);
                v.setData(new JSONObject(json));
                if (backCallback != null) backCallback.setEnabled(true);
                if (!v.hasFocusInside() && (dialogView == null || !dialogView.hasFocusInside())) v.requestFocusInside();
            } catch (Throwable err) { SpLog.swallowed(err); }
        });
    }

    /** A Kotlin-built screen (the IPTV page): the Home rows go, the screen is added over the content and takes the remote. */
    void showExternalScreen(final View v) {
        final Activity activity = getActivity();
        if (activity == null || v == null) return;
        activity.runOnUiThread(() -> {
            try {
                ensureView(activity);
                if (view.getVisibility() == View.VISIBLE) { view.leaveBrowse(); view.setVisibility(View.INVISIBLE); }
                setWebTransparent(true);
                ViewGroup parent = activity.findViewById(android.R.id.content);
                if (v.getParent() == null) parent.addView(v, new android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                v.setVisibility(View.VISIBLE);
                v.bringToFront();
                if (chromeView != null) chromeView.bringToFront();
                if (backCallback != null) backCallback.setEnabled(true);
            } catch (Throwable err) { SpLog.swallowed(err); }
        });
    }

    void hideLiveTvNative() {
        final Activity activity = getActivity();
        if (activity != null && liveTv != null) activity.runOnUiThread(() -> liveTv.hideLiveTv());
    }

    /** Hands the remote to the Live TV screen (the side menu closed over it). */
    void focusLiveTvNative() {
        final Activity activity = getActivity();
        if (activity != null && liveTv != null) activity.runOnUiThread(() -> liveTv.requestFocusInside());
    }

    /** Gives the remote to the native page (a TV screen drawn by the page container) once the web has stopped taking it back. */
    /** Hands the remote back to the title page (the side menu closed over it). */
    void focusPageNative() {
        final Activity activity = getActivity();
        if (activity != null && pageView != null) activity.runOnUiThread(() -> { if (pageView.getVisibility() == View.VISIBLE) pageView.requestFocusInside(); });
    }

    private OnBackPressedCallback failBack;

    private void disarmFailBack() {
        final Activity activity = getActivity();
        if (activity == null) return;
        activity.runOnUiThread(() -> {
            if (failBack != null) {
                failBack.remove();
                failBack = null;
            }
        });
    }

    private NativeDetailsText detailsText;

    private NativeMenuView menu;

    /** Lets go of the remote (the screen that had it is gone), unless the native menu is up (it keeps the keys until it closes). */
    private void focusWeb() {
        if (menu != null && menu.getVisibility() == View.VISIBLE) return;
        Activity activity = getActivity();
        if (activity != null) NativeFocusGuard.handBack(activity);
    }

    private NativeInfoView infoView;

    /** The navigator's File Info screen: [json] shows it, null / empty hides it and gives the page the remote back. */
    void showInfoJson(final String json) {
        final Activity activity = getActivity();
        if (activity == null) return;
        activity.runOnUiThread(() -> {
            try {
                if (json == null || json.isEmpty()) {
                    if (infoView != null) {
                        infoView.hideInfo();
                        if (pageView != null) pageView.requestFocusInside();
                    }
                    return;
                }
                if (infoView == null) {
                    ensureView(activity);
                    if (images == null) images = new NativeHomeImages(activity.getApplicationContext());
                    infoView = new NativeInfoView(activity, images, () -> emit("infoClose", "", ""));
                    ViewGroup parent = activity.findViewById(android.R.id.content);
                    parent.addView(infoView, new android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                }
                infoView.setData(new org.json.JSONObject(json));
            } catch (Throwable t) {
                SpLog.swallowed(t);
            }
        });
    }

    private NativeManageView manageView;
    private NativeManage standaloneManage;
    private OnBackPressedCallback manageBack;

    /** The navigator's Manage dialogs (artwork, metadata, match, history): [json] shows / updates it, null / empty hides it. */
    void showManageJson(final String json) {
        final Activity activity = getActivity();
        if (activity == null) return;
        activity.runOnUiThread(() -> {
            try {
                if (json == null || json.isEmpty()) {
                    if (manageView != null) {
                        manageView.hideManage();
                        if (pageView != null) pageView.requestFocusInside();
                    }
                    return;
                }
                if (manageView == null) {
                    ensureView(activity);
                    if (images == null) images = new NativeHomeImages(activity.getApplicationContext());
                    manageView = new NativeManageView(activity, images, new NativeManageView.Listener() {
                        @Override
                        public void onKey(String key) {
                            if (standaloneManage != null) {
                                standaloneManage.onKey(key);
                                return;
                            }
                            emit("manageKey", "", key);
                        }

                        @Override
                        public void onActivity() {
                            emit("activity", "", "");
                        }
                    });
                    ViewGroup parent = activity.findViewById(android.R.id.content);
                    parent.addView(manageView, new android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                }
                manageView.setData(new org.json.JSONObject(json));
            } catch (Throwable t) {
                SpLog.swallowed(t);
            }
        });
    }

    private void buildMenu(Activity activity) {
        if (menu != null) return;
        ensureView(activity);
        if (images == null) images = new NativeHomeImages(activity.getApplicationContext());
        menu = new NativeMenuView(activity, images, new NativeMenuView.Listener() {
            @Override
            public void onPick(int index, String sub) {
                emit("menuPick", String.valueOf(index), sub);
            }

            @Override
            public void onBack() {
                emit("menuBack", "", "");
            }

            @Override
            public void onActivity() {
                emit("activity", "", "");
            }

            @Override
            public void onFocusRow(int index) {
                emit("menuFocus", String.valueOf(index), "");
            }
        });
        ViewGroup parent = activity.findViewById(android.R.id.content);
        parent.addView(menu, new android.widget.FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    /** The navigator's title menu: [json] shows it (the native copy of the web context sheet), null / empty hides it and gives the page the remote back. */
    void showMenuJson(final String json) {
        final Activity activity = getActivity();
        if (activity == null) return;
        activity.runOnUiThread(() -> {
            try {
                if (json == null || json.isEmpty()) {
                    if (menu != null) {
                        menu.hideMenu();
                        if (pageView != null) pageView.requestFocusInside();
                    }
                    return;
                }
                buildMenu(activity);
                menu.setData(json);
            } catch (Throwable t) {
                SpLog.swallowed(t);
            }
        });
    }

    // Details overlays are placed from the page's rects. The page scrolls on its own, so each rect carries the scroll
    // it was measured at and the overlay follows the WebView's scroll on the UI thread, in step with the page.
    private interface RectSetter {
        void set(float x, float y, float w, float h, float vw);
    }

    private void place(String id, float x, float y, float w, float h, float vw, float sy, RectSetter setter) {
        setter.set(x, y, w, h, vw);
    }

    /** The layer the web page used to be: screens are added to its parent at its index, and it paints the page colour. */
    private View backdropView() {
        try {
            return backdrop();
        } catch (Throwable t) {
            return null;
        }
    }

    private void hideInternal() {
        if (rail != null) rail.clear();
        if (view != null) {
            view.leaveDetails();
            view.leaveBrowse();
            view.setVisibility(View.GONE);
        }
        if (backCallback != null) backCallback.setEnabled(false);
        setWebTransparent(false);
        Activity activity = getActivity();
        if (activity != null) NativeFocusGuard.handBack(activity);
    }

    private void setWebTransparent(boolean transparent) {
        View layerView = backdropView();
        if (layerView == null) return;
        layerView.setBackgroundColor(transparent ? Color.TRANSPARENT : NativeTheme.page);
    }

    private void ensureView(Activity activity) {
        if (view != null) return;
        if (images == null) images = new NativeHomeImages(activity.getApplicationContext());
        view = new NativeHomeView(activity, images, new NativeHomeView.Listener() {
            @Override
            public void onOpen(String rowId, String key) {
                emit("open", rowId, key);
            }

            @Override
            public void onLongPress(String rowId, String key) {
                emit("longPress", rowId, key);
            }

            @Override
            public void onFocus(String rowId, String key) {
                emit("focus", rowId, key);
            }

            @Override
            public void onReleaseAfterHold() {
                if (backCallback != null) backCallback.setEnabled(false);
                focusWeb();
                emit("holdEnd", "", "");
            }

            @Override
            public void onDetailsSurface(String rgb) {
                emit("detailsSurface", rgb, "");
            }

            @Override
            public void onActivity() {
                emit("activity", "", "");
            }

            @Override
            public void onEdgeUp() {
                // Nothing is above the first row (the web page that used to be is gone): the press stays here, the remote stays on the card.
                // Only the library Recommended page has a header above it, and it hears the event.
                emit("edgeUp", "", "");
            }

            @Override
            public void onEdgeLeft() {
                if (backCallback != null) backCallback.setEnabled(false);
                // Hand the remote to the page right here (no round trip), then tell it to open the sidebar.
                focusWeb();
                emit("edgeLeft", "", "");
            }
        });
        railListener = new NativeEpisodeRail.Listener() {
            @Override
            public void onPageEdgeLeft() {
                emit("edgeLeft", "", "");
            }

            @Override
            public void onOpen(String key) {
                emit("railOpen", "", key);
            }

            @Override
            public void onLongPress(String key) {
                emit("railLongPress", "", key);
            }

            @Override
            public void onFocus(String key) {
                emit("railFocus", "", key);
            }

            @Override
            public void onHandoff(String dir, String key) {
                // The page takes the remote now; it focuses the hidden card, then sends the key back (injectKey).
                focusWeb();
                emit("railHandoff", dir, key);
            }

            @Override
            public void onVertical(String dir, String key) {
                // No focusWeb: the page usually answers by focusing another native row, and the WebView taking
                // the remote first is what made the highlight blink. It releases the remote itself if it cannot.
                emit("railVertical", dir, key);
            }

            @Override
            public void onActivity() {
                emit("railActivity", "", "");
            }

            @Override
            public void onHoldEnd() {
                focusWeb();
                emit("railHoldEnd", "", "");
            }
        };
        view.setVisibility(View.GONE);
        View layerView = backdropView();
        ViewGroup parent = layerView != null && layerView.getParent() instanceof ViewGroup
            ? (ViewGroup) layerView.getParent()
            : activity.findViewById(android.R.id.content);
        // Behind the WebView: the page's own layers draw over the native backdrop and rows.
        int index = layerView != null ? Math.max(0, parent.indexOfChild(layerView)) : 0;
        parent.addView(view, index, new ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        backCallback = new OnBackPressedCallback(false) {
            @Override
            public void handleOnBackPressed() {
                if (NativeProfile.backIfOpen()) return;
                if (NativeLibraries.backIfOpen()) return;
                if (NativeWhatsNewView.closeIfOpen(activity)) return; // the release notes are over the page
                if (NativeDuelView.closeIfOpen(activity) || NativeDuelFilterView.closeIfOpen(activity)) return;
                emit("back", "", "");
            }
        };
        // Registered after MainActivity's own Back handler, so it runs first while enabled.
        ((ComponentActivity) activity).getOnBackPressedDispatcher()
            .addCallback((ComponentActivity) activity, backCallback);
    }

    private NativeBrowseGrid browse;

    private NativeBrowseGrid ensureBrowse(Activity activity) {
        if (browse != null) return browse;
        browse = new NativeBrowseGrid(activity, images, new NativeBrowseGrid.Listener() {
            @Override
            public void onOpen(String key) {
                emit("browseOpen", "", key);
            }

            @Override
            public void onLongPress(String key) {
                emit("browseLongPress", "", key);
            }

            @Override
            public void onFocus(String key, int index) {
                emit("browseFocus", String.valueOf(index), key);
            }

            @Override
            public void onHandoff(String dir, String key) {
                if (backCallback != null) backCallback.setEnabled(false);
                focusWeb();
                emit("browseHandoff", dir, key);
            }

            @Override
            public void onEdgeLeft() {
                if (backCallback != null) backCallback.setEnabled(false);
                focusWeb();
                emit("edgeLeft", "", "");
            }

            @Override
            public void onActivity() {
                emit("activity", "", "");
            }

            @Override
            public void onHoldEnd() {
                if (backCallback != null) backCallback.setEnabled(false);
                focusWeb();
                emit("holdEnd", "", "");
            }

            @Override
            public void onScroll(float y) {
                if (libHeader != null) libHeader.setScroll(y);
                emit("browseScroll", "", String.valueOf(y));
            }

            @Override
            public void onWindow(String itemsJson) {
                emit("browseWindow", "", itemsJson);
            }
        });
        final Activity pagerActivity = activity;
        browse.setPagerSource((libraryKey, queryJson, stringsJson, start, size, letter) ->
            NativeLibraryPager.fetch(pagerActivity.getApplicationContext(), libraryKey, queryJson, stringsJson, start, size, letter));
        view.attachBrowse(browse);
        return browse;
    }

    private NativeEpisodeRail.Listener railListener;
    private NativeEpisodeRail rail;
    private final java.util.Map<String, NativeDetailRail> detailRails = new java.util.HashMap<>();
    private boolean detailSuppressed;

    /** Back when no native view has focus (the plugin's own Back callback is off): the same screens still own it, so it must not fall through and close the app. */
    boolean tryBack() {
        Interceptor hook = interceptor;
        return hook != null && hook.handle("back", "", "");
    }

    private void emit(String event, String rowId, String key) {
        // Home's own Back callback runs before the activity's: "Where was I?" closes first
        if ("back".equals(event) && WhereWasI.backIfOpen()) return;
        if (PlayPrompts.offerTv(event, key)) return;
        Interceptor hook = interceptor;
        if (hook != null && hook.handle(event, rowId, key)) return;
        // nothing else listens (focus moves and the like land here every press, so no log)
    }
}
