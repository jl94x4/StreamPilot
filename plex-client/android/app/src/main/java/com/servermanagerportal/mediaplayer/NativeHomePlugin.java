package com.servermanagerportal.mediaplayer;

import org.json.JSONArray;
import org.json.JSONObject;
import android.app.Activity;
import android.graphics.Color;
import android.view.View;
import android.view.ViewGroup;

import androidx.activity.ComponentActivity;
import androidx.activity.OnBackPressedCallback;

import com.servermanagerportal.mediaplayer.compat.JSObject;
import com.servermanagerportal.mediaplayer.compat.Plugin;
import com.servermanagerportal.mediaplayer.compat.PluginCall;
import com.servermanagerportal.mediaplayer.compat.PluginMethod;
import com.servermanagerportal.mediaplayer.compat.CapacitorPlugin;

import java.util.List;

/**
 * Hosts the native TV Home (NativeHomeView) BEHIND the WebView. While it is up the WebView is
 * transparent, so the web page keeps drawing the sidebar, clock and billboard details on top of
 * the native backdrop and rows. The web app sends finished rows as JSON, and gets focus / open /
 * long-press / back / left-edge events back; the web app keeps every action.
 */
@CapacitorPlugin(name = "NativeHome")
public class NativeHomePlugin extends Plugin {

    private static final int WEB_BG = 0xFF07080C;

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

    /** `setPage` without a PluginCall: a page of the shared native page container, shown now. */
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
                    v.setScrollListener(px -> { if (layer.getHeight() > 0) layer.setDetailsScroll(-px / layer.getHeight()); }); // the picture (not the page colour) moves with the page, as on the web page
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
                if (!touch && !NativeChrome.INSTANCE.getMenuOpen() && !v.hasFocusInside()) v.requestFocusInside(); // a rebuild landing under the open side menu must not take the remote from it
            } catch (Throwable err) {
                android.util.Log.w("SPSwallowed", "NativeHomePlugin:showPageJson", err);
            }
        });
    }

    /** `hidePage` without a PluginCall; the remote goes back to the web page. */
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
            if (had) {
                View web = web();
                if (web != null) focusWebView(web);
            }
        });
    }

    /** True (and the call answered) while the native navigator owns the screen: the web page underneath keeps re-publishing its own backdrop, logo, rails and buttons and must not paint over the native title. */
    private boolean webSilenced(PluginCall call) {
        if (!NativeNavigator.INSTANCE.getActive()) return false;
        call.resolve();
        return true;
    }

    private NativeHomeView view;

    private OnBackPressedCallback backCallback;
    private NativeHomeImages images;

    /** The search keyboard's mic key: the same voice input as the remote's mic button. */
    @PluginMethod
    public void startVoiceSearch(PluginCall call) {
        final Activity activity = getActivity();
        if (activity instanceof MainActivity) activity.runOnUiThread(((MainActivity) activity)::startVoiceSearch);
        call.resolve();
    }

    @PluginMethod
    public void isAvailable(PluginCall call) {
        JSObject ret = new JSObject();
        ret.put("value", true);
        call.resolve(ret);
    }

    /** {rows: "<json>", focus?: bool}: bind the rows and bring the native Home up. */
    /** The rows the web last bound, so the navigator can bring Home back when its last page closes. */
    private volatile String lastRows = "";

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
                android.util.Log.w("SPSwallowed", "NativeHomePlugin:restoreHome", t);
            }
        });
    }

    /** `show` without a PluginCall: Kotlin boot (no web page) puts the Home rows up. */
    void showRowsJson(final String json) { showRowsJson(json, true); }

    /** keep = false: the rows are a library's Recommended page, so Back-to-Home still restores the real Home rows. */
    /** A quiet refresh of the rows on screen: same rows, new posters slide in; nothing resets. */
    void showRowsLive(final String json) {
        final Activity activity = getActivity();
        if (activity == null || json == null || json.isEmpty()) return;
        lastRows = json;
        activity.runOnUiThread(() -> {
            try {
                if (view == null || view.getVisibility() != View.VISIBLE || view.isDetailsMode() || view.isBrowseMode()) return;
                if (pageView != null && pageView.getVisibility() == View.VISIBLE) return;
                view.liveBind(view.parse(json));
            } catch (Throwable t) {
                android.util.Log.w("SPSwallowed", "NativeHomePlugin:showRowsLive " + t.getClass().getSimpleName());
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
                ensureView(activity);
                List<NativeHomeView.Row> rows = view.parse(json);
                view.setRowsTopDp(keep ? -1f : 125f);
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
                    if (activity.getCurrentFocus() != null && activity.getCurrentFocus() != web()) return;
                    backCallback.setEnabled(true);
                    view.restoreFocus();
                }, 600);
            } catch (Throwable t) {
                android.util.Log.w("SPSwallowed", "NativeHomePlugin:showRowsJson " + t.getClass().getSimpleName());
            }
        });
    }

    @PluginMethod
    public void show(PluginCall call) {
        final String json = call.getString("rows", "");
        if (!json.isEmpty()) lastRows = json;
        final boolean focus = !Boolean.FALSE.equals(call.getBoolean("focus", true));
        final Activity activity = getActivity();
        if (activity == null) {
            call.reject("no activity");
            return;
        }
        activity.runOnUiThread(() -> {
            try {
                // The navigator's page is up (rows finished loading behind it): keep the rows for restoreHome(), but do not
                // bring Home's layers back over the page.
                if (pageView != null && pageView.getVisibility() == View.VISIBLE) {
                    call.resolve();
                    return;
                }
                ensureView(activity);
                List<NativeHomeView.Row> rows = view.parse(json);
                view.bind(rows);
                boolean wasHidden = view.getVisibility() != View.VISIBLE || view.isDetailsMode();
                view.leaveDetails();
                view.leaveBrowse();
                view.animate().cancel();
                if (pendingHide != null) {
                    pendingHide.resolve();
                    pendingHide = null;
                }
                if (wasHidden) view.setAlpha(0f);
                if (wasHidden) view.beginRestore();
                view.setVisibility(View.VISIBLE);
                view.animate().alpha(1f).setDuration(NativeMotion.dur(wasHidden ? 220 : 0)).start();
                setWebTransparent(true);
                if (focus && (wasHidden || !view.hasFocusInside() || (web() != null && web().isFocused()))) {
                    backCallback.setEnabled(true);
                    view.restoreFocus();
                    // Safety net: back on Home and nothing at all holds the remote (a title page's views let go after
                    // the rows were focused, or the rows were not ready): put it back on the rows.
                    view.postDelayed(() -> {
                        if (view == null || view.getVisibility() != View.VISIBLE || view.isDetailsMode() || view.isBrowseMode()) return;
                        if (activity.getCurrentFocus() != null && activity.getCurrentFocus() != web()) return;
                        if (web() != null && web().isFocused()) return;
                        backCallback.setEnabled(true);
                        view.restoreFocus();
                    }, 600);
                }
                JSObject ret = new JSObject();
                ret.put("rows", rows.size());
                call.resolve(ret);
            } catch (Throwable t) {
                call.reject(String.valueOf(t.getMessage()));
            }
        });
    }

    @PluginMethod
    public void hide(PluginCall call) {
        final Activity activity = getActivity();
        if (activity == null) {
            call.resolve();
            return;
        }
        activity.runOnUiThread(() -> {
            if (view == null || view.getVisibility() != View.VISIBLE) {
                hideInternal();
                call.resolve();
                return;
            }
            // Fade out instead of cutting: the page opening on top (details) shows through while the Home
            // backdrop dissolves, so there is no flash of an empty screen while it loads its own.
            if (backCallback != null) backCallback.setEnabled(false);
            view.animate().cancel();
            pendingHide = call;
            view.animate().alpha(0f).setDuration(NativeMotion.dur(280)).withEndAction(() -> {
                if (pendingHide != call) return; // something was shown again meanwhile: leave it
                hideInternal();
                view.setAlpha(1f);
                if (pendingHide == call) pendingHide = null;
                call.resolve();
            }).start();
        });
    }

    private PluginCall pendingHide;

    /** Movie / show page: keep the native backdrop (the picture), hide the rows. */
    @PluginMethod
    public void enterDetails(PluginCall call) {
        if (webSilenced(call)) return;
        final String url = call.getString("url", "");
        final String rgb = call.getString("rgb", "");
        final boolean tint = !Boolean.FALSE.equals(call.getBoolean("tint", true));
        // false: only the backdrop changes (another episode took the spotlight). The remote stays where it is: taking it
        // for the WebView here pulled focus off the native episode rail and the page dropped it on the "Show" tab.
        final boolean takeFocus = !Boolean.FALSE.equals(call.getBoolean("focus", true));
        final boolean cinematic = Boolean.TRUE.equals(call.getBoolean("cinematic", false));
        final Activity activity = getActivity();
        if (activity == null) {
            call.reject("no activity");
            return;
        }
        activity.runOnUiThread(() -> {
            try {
                ensureView(activity);
                view.animate().cancel();
                if (pendingHide != null) {
                    pendingHide.resolve();
                    pendingHide = null;
                }
                view.setAlpha(1f);
                if (pendingHide != null) {
                    pendingHide.resolve();
                    pendingHide = null;
                }
                view.setVisibility(View.VISIBLE);
                view.enterDetails(url, rgb, tint, cinematic);
                setWebTransparent(true);
                if (takeFocus) {
                    if (backCallback != null) backCallback.setEnabled(false);
                    focusWeb();
                }
                call.resolve();
            } catch (Throwable t) {
                call.reject(String.valueOf(t.getMessage()));
            }
        });
    }

    @PluginMethod
    public void setDetailsScroll(PluginCall call) {
        if (webSilenced(call)) return;
        final double y = call.getDouble("y", 0.0);
        final double h = call.getDouble("h", 0.0);
        final double vw = call.getDouble("vw", 0.0);
        final double sy = call.getDouble("sy", -1.0);
        final Activity activity = getActivity();
        if (activity != null && view != null) {
            activity.runOnUiThread(() -> {
                if (view == null) return;
                if (h > 0 && vw > 0 && sy >= 0) {
                    // Follow the WebView's own scroll on the UI thread (like the rails), not a bridge call a frame or two late:
                    // the backdrop lagging the page made every row move judder.
                    final float hh = (float) h;
                    place("backdrop", 0f, (float) (y * h), (float) vw, hh, (float) vw, (float) sy,
                        (rx, ry, rw, rh, rvw) -> { if (view != null) view.setDetailsScroll(ry / hh); });
                } else {
                    view.setDetailsScroll((float) y);
                }
            });
        }
        call.resolve();
    }

    /** {rail: "<json>", x, y, w, h, vw}: the episode rail's cards and where the web rail sits. */
    @PluginMethod
    public void setRail(PluginCall call) {
        final String json = call.getString("rail", "");
        final String focus = call.getString("focus", "");
        final Activity activity = getActivity();
        if (activity == null) {
            call.resolve();
            return;
        }
        activity.runOnUiThread(() -> {
            try {
                ensureView(activity);
                ensureRail(activity).setItems(NativeEpisodeRail.parse(json), focus);
            } catch (Throwable ignored) { android.util.Log.w("SPSwallowed", "NativeHomePlugin:201" + " " + ignored.getClass().getSimpleName()); }
            call.resolve();
        });
    }

    @PluginMethod
    public void setRailRect(PluginCall call) {
        final double x = call.getDouble("x", 0.0);
        final double y = call.getDouble("y", 0.0);
        final double w = call.getDouble("w", 0.0);
        final double h = call.getDouble("h", 0.0);
        final double vw = call.getDouble("vw", 0.0);
        final Activity activity = getActivity();
        // rail is read on the UI thread: setRail may still be queued there (it creates the rail)
        if (activity != null) {
            activity.runOnUiThread(() -> {
                if (rail != null) rail.setRect((float) x, (float) y, (float) w, (float) h, (float) vw);
            });
        }
        call.resolve();
    }

    @PluginMethod
    public void hideRail(PluginCall call) {
        final Activity activity = getActivity();
        if (activity != null && rail != null) {
            activity.runOnUiThread(() -> {
                boolean had = rail.hasFocusInside();
                rail.clear();
                if (had) {
                    View web = web();
                    if (web != null) focusWebView(web);
                }
                call.resolve();
            });
        } else {
            call.resolve();
        }
    }

    @PluginMethod
    public void setRailSuppressed(PluginCall call) {
        final boolean on = Boolean.TRUE.equals(call.getBoolean("on", false));
        final Activity activity = getActivity();
        if (activity != null) activity.runOnUiThread(() -> {
            if (rail != null) rail.setSuppressed(on);
        });
        call.resolve();
    }

    /** The page's focus landed on a hidden episode card: the native rail takes the remote on that episode. */
    @PluginMethod
    public void focusRail(PluginCall call) {
        final String key = call.getString("key", "");
        final Activity activity = getActivity();
        if (activity != null) {
            activity.runOnUiThread(() -> {
                if (rail != null) rail.focusKey(key);
                call.resolve();
            });
        } else {
            call.resolve();
        }
    }

    /** {id, data: "<json>", focus}: one cast / related rail of a details page (cards + the layout measured off the web ones). */
    @PluginMethod
    public void setDetailRail(PluginCall call) {
        if (webSilenced(call)) return;
        final String id = call.getString("id", "");
        final String json = call.getString("data", "");
        final String focus = call.getString("focus", "");
        final Activity activity = getActivity();
        if (activity == null || id.isEmpty()) {
            call.resolve();
            return;
        }
        activity.runOnUiThread(() -> {
            try {
                ensureView(activity);
                ensureDetailRail(activity, id).setData(new org.json.JSONObject(json), focus);
            } catch (Throwable ignored) { android.util.Log.w("SPSwallowed", "NativeHomePlugin:283" + " " + ignored.getClass().getSimpleName()); }
            call.resolve();
        });
    }

    @PluginMethod
    public void setDetailRailRect(PluginCall call) {
        if (webSilenced(call)) return;
        final String id = call.getString("id", "");
        final double x = call.getDouble("x", 0.0);
        final double y = call.getDouble("y", 0.0);
        final double w = call.getDouble("w", 0.0);
        final double h = call.getDouble("h", 0.0);
        final double vw = call.getDouble("vw", 0.0);
        final double sy = call.getDouble("sy", -1.0);
        final Activity activity = getActivity();
        if (activity != null) {
            activity.runOnUiThread(() -> { // looked up here: setDetailRail may still be queued (it creates the rail)
                NativeDetailRail target = detailRails.get(id);
                place("rail~" + id, (float) x, (float) y, (float) w, (float) h, (float) vw, (float) sy, (rx, ry, rw, rh, rvw) -> { NativeDetailRail t = detailRails.get(id); if (t != null) t.setRect(rx, ry, rw, rh, rvw); });
            });
        }
        call.resolve();
    }

    @PluginMethod
    public void hideDetailRail(PluginCall call) {
        final String id = call.getString("id", "");
        final Activity activity = getActivity();
        final NativeDetailRail target = detailRails.get(id);
        if (activity != null && target != null) {
            activity.runOnUiThread(() -> {
                boolean had = target.hasFocusInside();
                target.clear();
                if (had) {
                    View web = web();
                    if (web != null) focusWebView(web);
                }
                call.resolve();
            });
        } else {
            call.resolve();
        }
    }

    @PluginMethod
    public void setDetailRailSuppressed(PluginCall call) {
        final boolean on = Boolean.TRUE.equals(call.getBoolean("on", false));
        final Activity activity = getActivity();
        detailSuppressed = on;
        if (activity != null) {
            activity.runOnUiThread(() -> {
                for (NativeDetailRail r : detailRails.values()) r.setSuppressed(on);
                if (detailsText != null) detailsText.setSuppressed(on);
                if (detailActions != null) detailActions.setSuppressed(on);
                if (settingsView != null) settingsView.setSuppressed(on);
                if (searchView != null) searchView.setSuppressed(on);
                if (seasonTabs != null) seasonTabs.setSuppressed(on);
            });
        }
        call.resolve();
    }

    /** The page's focus landed on a hidden cast / related card: the native rail that has it takes the remote. */
    @PluginMethod
    public void focusDetailRail(PluginCall call) {
        final String key = call.getString("key", "");
        final Activity activity = getActivity();
        if (activity == null) {
            call.resolve();
            return;
        }
        activity.runOnUiThread(() -> {
            boolean found = false;
            if (detailActions != null && detailActions.hasKey(key)) {
                detailActions.focusKey(key);
                found = true;
            }
            if (!found && settingsView != null && settingsView.hasKey(key)) {
                settingsView.focusKey(key);
                found = true;
            }
            if (!found && searchView != null && searchView.hasKey(key)) {
                searchView.focusKey(key);
                found = true;
            }
            if (!found && chromeView != null && chromeView.hasKey(key)) {
                chromeView.focusKey(key);
                found = true;
            }
            if (!found && libManager != null && libManager.hasKey(key)) {
                libManager.focusKey(key);
                found = true;
            }
            if (!found && libHeader != null && libHeader.hasKey(key)) {
                libHeader.focusKey(key);
                found = true;
            }
            if (!found && seasonTabs != null && seasonTabs.hasKey(key)) {
                seasonTabs.focusKey(key);
                found = true;
            }
            for (NativeDetailRail r : detailRails.values()) {
                if (found) break;
                if (r.hasKey(key)) {
                    r.focusKey(key);
                    found = true;
                    break;
                }
            }
            JSObject res = new JSObject();
            res.put("found", found);
            call.resolve(res);
        });
    }

    /** {data: "<json>", vw, fresh, rgb, focus}: a library's Browse grid (cards + the page's layout numbers). */
    @PluginMethod
    public void setBrowse(PluginCall call) {
        final String json = call.getString("data", "");
        final double vw = call.getDouble("vw", 0.0);
        final boolean fresh = Boolean.TRUE.equals(call.getBoolean("fresh", false));
        final String rgb = call.getString("rgb", "");
        final boolean focus = !Boolean.FALSE.equals(call.getBoolean("focus", true));
        final Activity activity = getActivity();
        if (activity == null) {
            call.resolve();
            return;
        }
        applyBrowse(activity, json, vw, fresh, rgb, focus, call);
    }

    /** `setBrowse` without a PluginCall (Kotlin Browse, no web page). */
    void showBrowseJson(final String json, final double vw, final String rgb) {
        final Activity activity = getActivity();
        if (activity != null) applyBrowse(activity, json, vw, true, rgb, true, null);
    }

    /** The Browse grid replaced without taking the remote (Search keeps it on the keyboard while results change). */
    void showBrowseJsonKeepFocus(final String json, final double vw, final String rgb) {
        final Activity activity = getActivity();
        if (activity != null) applyBrowse(activity, json, vw, true, rgb, false, null);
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

    /** `setLibHeader` without a PluginCall. */
    void showLibHeaderJson(final String json) {
        final Activity activity = getActivity();
        if (activity == null) return;
        activity.runOnUiThread(() -> {
            try {
                org.json.JSONObject root = new org.json.JSONObject(json);
                NativeBillboardView.headerAbove = !root.optBoolean("hidden", false);
                ensureLibHeader(activity).setData(root);
            } catch (Throwable t) { android.util.Log.w("SPSwallowed", "NativeHomePlugin:showLibHeaderJson " + t.getClass().getSimpleName()); }
        });
    }

    private void applyBrowse(final Activity activity, final String json, final double vw, final boolean fresh, final String rgb, final boolean focus, final PluginCall call) {
        activity.runOnUiThread(() -> {
            try {
                ensureView(activity);
                ensureBrowse(activity);
                boolean wasHidden = view.getVisibility() != View.VISIBLE || !view.isBrowseMode();
                view.animate().cancel();
                if (pendingHide != null) {
                    pendingHide.resolve();
                    pendingHide = null;
                }
                if (pendingHide != null) {
                    pendingHide.resolve();
                    pendingHide = null;
                }
                view.leaveDetails();
                view.enterBrowse(rgb);
                if (wasHidden) view.setAlpha(0f);
                view.setVisibility(View.VISIBLE);
                view.animate().alpha(1f).setDuration(NativeMotion.dur(wasHidden ? 220 : 0)).start();
                setWebTransparent(true);
                browse.setData(json, (float) vw, fresh);
                if (focus && (wasHidden || !browse.hasFocusInside() || browse.needsStatusFocus() || (web() != null && web().isFocused()))) {
                    backCallback.setEnabled(true);
                    browse.restoreFocus();
                }
            } catch (Throwable ignored) { android.util.Log.w("SPSwallowed", "NativeHomePlugin:434" + " " + ignored.getClass().getSimpleName()); }
            if (call != null) call.resolve();
        });
    }

    /** The page's hidden copy of this card got focus (back from the header / A-Z bar): the grid takes the remote. */
    @PluginMethod
    public void focusBrowse(PluginCall call) {
        final String key = call.getString("key", "");
        final Activity activity = getActivity();
        if (activity != null && browse != null) {
            activity.runOnUiThread(() -> {
                if (backCallback != null) backCallback.setEnabled(true);
                browse.focusKey(key);
                call.resolve();
            });
        } else {
            call.resolve();
        }
    }

    /** Run a D-pad key through the web page ("up" | "down" | "left" | "right") after a rail hand-off. */
    @PluginMethod
    public void injectKey(PluginCall call) {
        final String dir = call.getString("dir", "");
        final Activity activity = getActivity();
        final View web = web();
        if (activity == null || web == null) {
            call.resolve();
            return;
        }
        int code = "up".equals(dir) ? android.view.KeyEvent.KEYCODE_DPAD_UP
            : "down".equals(dir) ? android.view.KeyEvent.KEYCODE_DPAD_DOWN
            : "left".equals(dir) ? android.view.KeyEvent.KEYCODE_DPAD_LEFT
            : "right".equals(dir) ? android.view.KeyEvent.KEYCODE_DPAD_RIGHT
            : "shift".equals(dir) ? android.view.KeyEvent.KEYCODE_SHIFT_LEFT : 0;
        final int keyCode = code;
        activity.runOnUiThread(() -> {
            if (keyCode == 0) {
                call.resolve();
                return;
            }
            focusWebView(web);
            // The page needs a beat to take window focus before it accepts keys.
            web.postDelayed(() -> {
                long t = android.os.SystemClock.uptimeMillis();
                web.dispatchKeyEvent(new android.view.KeyEvent(t, t, android.view.KeyEvent.ACTION_DOWN, keyCode, 0));
                web.postDelayed(() -> {
                    long u = android.os.SystemClock.uptimeMillis();
                    web.dispatchKeyEvent(new android.view.KeyEvent(t, u, android.view.KeyEvent.ACTION_UP, keyCode, 0));
                }, 40);
                call.resolve();
            }, 90);
        });
    }

    /** Give the keys back to the web page (sidebar). */
    @PluginMethod
    public void releaseFocus(PluginCall call) {
        final Activity activity = getActivity();
        if (activity != null) {
            activity.runOnUiThread(() -> {
                if (backCallback != null) backCallback.setEnabled(false);
                // The page asked for the remote for good (a web row): no native highlight may linger.
                NativeDetailRail.releaseHeldLooks();
                focusWeb();
                call.resolve();
            });
        } else {
            call.resolve();
        }
    }

    /** The billboard fade colour changed with the artwork ("r g b"). */
    @PluginMethod
    public void setSurface(PluginCall call) {
        final String rgb = call.getString("rgb", "");
        final Activity activity = getActivity();
        if (activity != null && view != null) {
            activity.runOnUiThread(() -> view.setSurfaceColor(rgb));
        }
        call.resolve();
    }

    /** Settings: focus ring colour ("r g b", empty = default) and thickness factor. */
    /** Settings: the app font for the native screens. A change drops the native views so they are rebuilt in it. */
    @PluginMethod
    public void setFont(PluginCall call) {
        final String key = call.getString("key", "default");
        final Activity activity = getActivity();
        if (!NativeFonts.setKey(key)) {
            call.resolve();
            return;
        }
        if (activity == null) {
            call.resolve();
            return;
        }
        activity.runOnUiThread(() -> {
            // Any native screen showing now was built with the old font: tell the page, which reloads so every screen is
            // rebuilt (tearing them down alone left the current screen blank - it looked like a crash).
            boolean had = view != null || settingsView != null || detailActions != null || detailsText != null
                || seasonTabs != null || libHeader != null || libManager != null || chromeView != null || searchView != null || rail != null
                || !detailRails.isEmpty() || menu != null;
            try {
                resetViews(activity);
            } catch (Throwable ignored) { android.util.Log.w("SPSwallowed", "NativeHomePlugin:542" + " " + ignored.getClass().getSimpleName()); }
            JSObject res = new JSObject();
            res.put("reset", had);
            call.resolve(res);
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
        pendingHide = null;
        setWebTransparent(false);
    }

    @PluginMethod
    public void setRing(PluginCall call) {
        final String rgb = call.getString("rgb", "");
        final double scale = call.getDouble("scale", 1.0);
        int color = 0;
        try {
            String[] p = rgb.trim().split("\s+");
            if (p.length >= 3) color = android.graphics.Color.rgb(Integer.parseInt(p[0]), Integer.parseInt(p[1]), Integer.parseInt(p[2]));
        } catch (Exception ignored) { android.util.Log.w("SPSwallowed", "NativeHomePlugin:624" + " " + ignored.getClass().getSimpleName()); }
        NativeHomeView.ringColor = color;
        NativeHomeView.ringScale = (float) Math.max(0.5, Math.min(3.0, scale));
        call.resolve();
    }

    /** The look statics were set natively (NativeAppearance): redraw the rows with them. */
    void applyLookNative() {
        final Activity activity = getActivity();
        if (activity == null) return;
        activity.runOnUiThread(() -> {
            NativePhoneTheme.changed();
            try { if (view != null) view.applyLook(); } catch (Throwable ignored) { android.util.Log.w("SPSwallowed", "NativeHomePlugin:applyLookNative " + ignored.getClass().getSimpleName()); }
        });
    }

    /** The app font changed after a save: the native screens were built in the old one, so they are torn down and Home is drawn again. */
    void fontChangedNative(final android.content.Context context) {
        final Activity activity = getActivity();
        if (activity == null) return;
        activity.runOnUiThread(() -> {
            try { resetViews(activity); } catch (Throwable ignored) { android.util.Log.w("SPSwallowed", "NativeHomePlugin:fontChangedNative " + ignored.getClass().getSimpleName()); }
            NativeBoot.INSTANCE.showHome(activity);
        });
    }

    /** Settings -> Display look: poster corner radius (dp), row marker, text scale, View more card style. */
    @PluginMethod
    public void setLook(PluginCall call) {
        NativeHomeView.radiusDp = (float) Math.max(0.0, Math.min(24.0, call.getDouble("radius", 6.0)));
        NativeHomeView.rowMarker = call.getString("marker", "play");
        NativeHomeView.textScale = (float) Math.max(0.5, Math.min(2.0, call.getDouble("textScale", 1.0)));
        NativeHomeView.viewMoreStyle = call.getString("viewMore", "backdrop");
        NativeHomeView.plexNav = call.getBoolean("plexNav", false);
        NativePhoneTheme.setAccent(call.getString("accent", ""));
        NativePhoneTheme.tickPosition = call.getString("tick", "bottom-left");
        final Activity themeActivity = getActivity();
        if (themeActivity != null) themeActivity.runOnUiThread(NativePhoneTheme::changed);
        final Activity activity = getActivity();
        final NativeHomeView home = view;
        if (activity == null || home == null) {
            call.resolve();
            return;
        }
        activity.runOnUiThread(() -> {
            try {
                home.applyLook();
            } catch (Throwable ignored) { android.util.Log.w("SPSwallowed", "NativeHomePlugin:646" + " " + ignored.getClass().getSimpleName()); }
            call.resolve();
        });
    }

    /** {data: "<json>"}: the Home billboard copy, drawn natively; clearBillboard when the page owns it again. */
    @PluginMethod
    public void setBillboard(PluginCall call) {
        final String json = call.getString("data", "");
        final Activity activity = getActivity();
        final NativeHomeView home = view;
        if (activity == null || home == null) {
            call.resolve();
            return;
        }
        activity.runOnUiThread(() -> {
            try {
                // A late billboard from the web's Home must not draw over the navigator's page.
                if (pageView != null && pageView.getVisibility() == View.VISIBLE) {
                    call.resolve();
                    return;
                }
                home.setBillboard(json);
            } catch (Throwable ignored) { android.util.Log.w("SPSwallowed", "NativeHomePlugin:666" + " " + ignored.getClass().getSimpleName()); }
            call.resolve();
        });
    }

    void clearBillboardNative() {
        final Activity activity = getActivity();
        if (activity != null) activity.runOnUiThread(() -> { if (view != null) view.clearBillboard(); });
    }

    /** `setBillboard` without a PluginCall (Kotlin Home, no web page). */
    void showBillboardJson(final String json) {
        final Activity activity = getActivity();
        final NativeHomeView home = view;
        if (activity == null || home == null) return;
        activity.runOnUiThread(() -> {
            try {
                if (pageView != null && pageView.getVisibility() == View.VISIBLE) return;
                home.setBillboard(json);
            } catch (Throwable err) { android.util.Log.w("SPSwallowed", "showBillboardJson " + err); }
        });
    }

    @PluginMethod
    public void clearBillboard(PluginCall call) {
        final Activity activity = getActivity();
        final NativeHomeView home = view;
        if (activity == null || home == null) {
            call.resolve();
            return;
        }
        activity.runOnUiThread(() -> {
            try {
                home.clearBillboard();
            } catch (Throwable ignored) { android.util.Log.w("SPSwallowed", "NativeHomePlugin:684" + " " + ignored.getClass().getSimpleName()); }
            call.resolve();
        });
    }

    private NativeSeasonTabs seasonTabs;

    private NativeSeasonTabs ensureSeasonTabs(Activity activity) {
        if (seasonTabs != null) return seasonTabs;
        ensureView(activity);
        seasonTabs = new NativeSeasonTabs(activity, railListener);
        ViewGroup parent = activity.findViewById(android.R.id.content);
        parent.addView(seasonTabs, new android.widget.FrameLayout.LayoutParams(1, 1));
        seasonTabs.setSuppressed(detailSuppressed);
        return seasonTabs;
    }

    @PluginMethod
    public void setSeasonTabs(PluginCall call) {
        final String json = call.getString("data", "");
        final Activity activity = getActivity();
        if (activity == null) {
            call.resolve();
            return;
        }
        activity.runOnUiThread(() -> {
            try {
                ensureSeasonTabs(activity).setData(new org.json.JSONObject(json));
            } catch (Throwable ignored) { android.util.Log.w("SPSwallowed", "NativeHomePlugin:714" + " " + ignored.getClass().getSimpleName()); }
            call.resolve();
        });
    }

    @PluginMethod
    public void setSeasonTabsRect(PluginCall call) {
        final double x = call.getDouble("x", 0.0);
        final double y = call.getDouble("y", 0.0);
        final double w = call.getDouble("w", 0.0);
        final double h = call.getDouble("h", 0.0);
        final double vw = call.getDouble("vw", 0.0);
        final double sy = call.getDouble("sy", -1.0);
        final Activity activity = getActivity();
        if (activity != null) {
            activity.runOnUiThread(() -> {
                place("tabs", (float) x, (float) y, (float) w, (float) h, (float) vw, (float) sy, (rx, ry, rw, rh, rvw) -> { if (seasonTabs != null) seasonTabs.setRect(rx, ry, rw, rh, rvw); });
            });
        }
        call.resolve();
    }

    @PluginMethod
    public void hideSeasonTabs(PluginCall call) {
        final Activity activity = getActivity();
        if (activity != null && seasonTabs != null) {
            activity.runOnUiThread(() -> {
                boolean had = seasonTabs.hasFocusInside();
                seasonTabs.clear();
                if (had) {
                    View web = web();
                    if (web != null) focusWebView(web);
                }
                call.resolve();
            });
        } else {
            call.resolve();
        }
    }

    private NativeDetailActions detailActions;

    private NativeDetailActions ensureDetailActions(Activity activity) {
        if (detailActions != null) return detailActions;
        ensureView(activity);
        detailActions = new NativeDetailActions(activity, railListener);
        ViewGroup parent = activity.findViewById(android.R.id.content);
        parent.addView(detailActions, new android.widget.FrameLayout.LayoutParams(1, 1));
        detailActions.setSuppressed(detailSuppressed);
        return detailActions;
    }

    /** {data: "<json>"}: the action buttons row of a details page (measured off the web buttons). */
    @PluginMethod
    public void setDetailActions(PluginCall call) {
        if (webSilenced(call)) return;
        final String json = call.getString("data", "");
        final Activity activity = getActivity();
        if (activity == null) {
            call.resolve();
            return;
        }
        activity.runOnUiThread(() -> {
            try {
                ensureDetailActions(activity).setData(new org.json.JSONObject(json));
            } catch (Throwable ignored) { android.util.Log.w("SPSwallowed", "NativeHomePlugin:780" + " " + ignored.getClass().getSimpleName()); }
            call.resolve();
        });
    }

    @PluginMethod
    public void setDetailActionsRect(PluginCall call) {
        if (webSilenced(call)) return;
        final double x = call.getDouble("x", 0.0);
        final double y = call.getDouble("y", 0.0);
        final double w = call.getDouble("w", 0.0);
        final double h = call.getDouble("h", 0.0);
        final double vw = call.getDouble("vw", 0.0);
        final double sy = call.getDouble("sy", -1.0);
        final Activity activity = getActivity();
        if (activity != null) {
            activity.runOnUiThread(() -> {
                place("actions", (float) x, (float) y, (float) w, (float) h, (float) vw, (float) sy, (rx, ry, rw, rh, rvw) -> { if (detailActions != null) detailActions.setRect(rx, ry, rw, rh, rvw); });
            });
        }
        call.resolve();
    }

    @PluginMethod
    public void hideDetailActions(PluginCall call) {
        final Activity activity = getActivity();
        if (activity != null && detailActions != null) {
            activity.runOnUiThread(() -> {
                boolean had = detailActions.hasFocusInside();
                detailActions.clear();
                if (had) {
                    View web = web();
                    if (web != null) focusWebView(web);
                }
                call.resolve();
            });
        } else {
            call.resolve();
        }
    }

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

    /** {data: "<json>"}: a library page's title and tabs, measured off the web page. */
    @PluginMethod
    public void setLibHeader(PluginCall call) {
        final String json = call.getString("data", "");
        final Activity activity = getActivity();
        if (activity == null) {
            call.resolve();
            return;
        }
        activity.runOnUiThread(() -> {
            try {
                org.json.JSONObject root = new org.json.JSONObject(json);
                NativeBillboardView.headerAbove = !root.optBoolean("hidden", false);
                ensureLibHeader(activity).setData(root);
            } catch (Throwable ignored) { android.util.Log.w("SPSwallowed", "NativeHomePlugin:847" + " " + ignored.getClass().getSimpleName()); }
            call.resolve();
        });
    }

    @PluginMethod
    public void hideLibHeader(PluginCall call) {
        final Activity activity = getActivity();
        if (activity != null && libHeader != null) {
            activity.runOnUiThread(() -> {
                NativeBillboardView.headerAbove = false;
                boolean had = libHeader.hasFocusInside();
                libHeader.clear();
                if (had) {
                    View web = web();
                    if (web != null) focusWebView(web);
                }
                call.resolve();
            });
        } else {
            call.resolve();
        }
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

    /** {data: "<json>"}: the "All libraries" panel (boxes, texts, buttons), measured off the web panel. */
    @PluginMethod
    public void setLibManager(PluginCall call) {
        final String json = call.getString("data", "");
        final Activity activity = getActivity();
        if (activity == null) {
            call.resolve();
            return;
        }
        activity.runOnUiThread(() -> {
            try {
                ensureLibManager(activity).setData(new org.json.JSONObject(json));
            } catch (Throwable err) { android.util.Log.w("SPSwallowed", "NativeHomePlugin:setLibManager", err); }
            call.resolve();
        });
    }

    @PluginMethod
    public void hideLibManager(PluginCall call) {
        final Activity activity = getActivity();
        if (activity != null && libManager != null) {
            activity.runOnUiThread(() -> {
                boolean had = libManager.hasFocusInside();
                libManager.clear();
                if (had) {
                    View web = web();
                    if (web != null) focusWebView(web);
                }
                call.resolve();
            });
        } else {
            call.resolve();
        }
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

    /** {data: "<json>"}: the side menu and the clock, measured off the web page. */
    @PluginMethod
    public void setChrome(PluginCall call) {
        final String json = call.getString("data", "");
        final Activity activity = getActivity();
        if (activity == null) {
            call.resolve();
            return;
        }
        activity.runOnUiThread(() -> {
            boolean ok = true;
            try {
                ensureChrome(activity).setData(new org.json.JSONObject(json));
            } catch (Throwable ignored) {
                ok = false;
                android.util.Log.w("SPSwallowed", "NativeHomePlugin:setChrome " + ignored.getClass().getSimpleName(), ignored);
            }
            // The page hides its own side menu and clock only while this view really draws them.
            JSObject ret = new JSObject();
            ret.put("ok", ok);
            call.resolve(ret);
        });
    }

    /** `setChrome` without a PluginCall (Kotlin side menu, no web page). */
    void showChromeJson(final String json) {
        final Activity activity = getActivity();
        if (activity == null) return;
        activity.runOnUiThread(() -> {
            try { ensureChrome(activity).setData(new org.json.JSONObject(json)); }
            catch (Throwable t) { android.util.Log.w("SPSwallowed", "NativeHomePlugin:showChromeJson " + t.getClass().getSimpleName()); }
        });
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
            // a title page slides over with the menu too (it used to sit under it)
            if (pageView != null) {
                float d = pageView.getVisibility() == View.VISIBLE ? activity.getResources().getDisplayMetrics().density * px : 0f;
                pageView.animate().cancel();
                pageView.animate().translationX(d).setDuration(NativeMotion.dur(180)).setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
            }
        });
    }

    /** Focus back on Home's rows (what `focusRows` does for the page). */
    void focusRowsNative() {
        final Activity activity = getActivity();
        if (activity == null) return;
        activity.runOnUiThread(() -> {
            if (view != null && view.getVisibility() == View.VISIBLE) { backCallback.setEnabled(true); view.restoreFocus(); }
        });
    }

    @PluginMethod
    public void hideChrome(PluginCall call) {
        final Activity activity = getActivity();
        if (activity != null && chromeView != null) {
            activity.runOnUiThread(() -> {
                boolean had = chromeView.hasFocusInside();
                chromeView.clear();
                if (had) {
                    View web = web();
                    if (web != null) focusWebView(web);
                }
                call.resolve();
            });
        } else {
            call.resolve();
        }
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

    /** {data: "<json>"}: the search panel (title, typed text, keyboard) measured off the web page. */
    @PluginMethod
    public void setSearch(PluginCall call) {
        final String json = call.getString("data", "");
        final Activity activity = getActivity();
        if (activity == null) {
            call.resolve();
            return;
        }
        activity.runOnUiThread(() -> {
            try {
                ensureSearch(activity).setData(new org.json.JSONObject(json));
            } catch (Throwable ignored) { android.util.Log.w("SPSwallowed", "NativeHomePlugin:946" + " " + ignored.getClass().getSimpleName()); }
            call.resolve();
        });
    }

    /** The search keyboard without a PluginCall (Kotlin search, no web page); rect in layout units of [vw]. */
    void showSearchJson(final String json, final float x, final float y, final float w, final float h, final float vw) {
        final Activity activity = getActivity();
        if (activity == null) return;
        activity.runOnUiThread(() -> {
            try {
                NativeSearchView v = ensureSearch(activity);
                v.setData(new org.json.JSONObject(json));
                v.setRect(x, y, w, h, vw);
                if (backCallback != null) backCallback.setEnabled(true);
            } catch (Throwable err) { android.util.Log.w("SPSwallowed", "showSearchJson " + err); }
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

    @PluginMethod
    public void setSearchRect(PluginCall call) {
        final double x = call.getDouble("x", 0.0);
        final double y = call.getDouble("y", 0.0);
        final double w = call.getDouble("w", 0.0);
        final double h = call.getDouble("h", 0.0);
        final double vw = call.getDouble("vw", 0.0);
        final Activity activity = getActivity();
        if (activity != null) {
            activity.runOnUiThread(() -> {
                if (searchView != null) searchView.setRect((float) x, (float) y, (float) w, (float) h, (float) vw);
            });
        }
        call.resolve();
    }

    @PluginMethod
    public void hideSearch(PluginCall call) {
        final Activity activity = getActivity();
        if (activity != null && searchView != null) {
            activity.runOnUiThread(() -> {
                boolean had = searchView.hasFocusInside();
                searchView.clear();
                if (had) {
                    View web = web();
                    if (web != null) focusWebView(web);
                }
                call.resolve();
            });
        } else {
            call.resolve();
        }
    }

    private NativeDialogView dialogView;

    /** `setDialog` without a PluginCall (the navigator's menu); [json] null / empty hides it. */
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
                android.util.Log.w("SPSwallowed", "NativeHomePlugin:showDialogJson " + t.getClass().getSimpleName());
            }
        });
    }

    /** {data: "<json>"}: a centred confirm box (exit, still watching). Pressed keys come back as dialogPick. */
    @PluginMethod
    public void setDialog(PluginCall call) {
        final String json = call.getString("data", "");
        final Activity activity = getActivity();
        if (activity == null) {
            call.resolve();
            return;
        }
        activity.runOnUiThread(() -> {
            try {
                if (dialogView == null) {
                    dialogView = new NativeDialogView(activity, key -> emit("dialogPick", "", key));
                    ViewGroup parent = activity.findViewById(android.R.id.content);
                    parent.addView(dialogView, new android.widget.FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                }
                dialogView.setData(new org.json.JSONObject(json));
                dialogView.bringToFront();
            } catch (Throwable t) {
                android.util.Log.w("SPSwallowed", "NativeHomePlugin:setDialog " + t.getClass().getSimpleName());
            }
            call.resolve();
        });
    }

    @PluginMethod
    public void hideDialog(PluginCall call) {
        final Activity activity = getActivity();
        if (activity != null && dialogView != null) {
            activity.runOnUiThread(() -> {
                boolean had = dialogView.hasFocusInside();
                dialogView.clear();
                if (had && liveTv != null && liveTv.getVisibility() == View.VISIBLE) {
                    liveTv.requestFocusInside();
                } else if (had) {
                    View web = web();
                    if (web != null) focusWebView(web);
                }
                call.resolve();
            });
        } else {
            call.resolve();
        }
    }

    /** {on, flags}: the TV frame meter from Settings → Display → Diagnostics. `flags` is the line under the numbers. */
    @PluginMethod
    public void setPerfOverlay(PluginCall call) {
        NativePerfOverlay.set(getActivity(), call.getBoolean("on", false), call.getString("flags", ""));
        call.resolve();
    }

    private NativeScreensaverView screensaverView;

    /** {data: "<json>"}: the TV screensaver, drawn over everything. Any key comes back as screensaverPick (dismiss / up). */
    @PluginMethod
    public void setScreensaver(PluginCall call) {
        final String json = call.getString("data", "");
        final Activity activity = getActivity();
        if (activity == null) {
            call.resolve();
            return;
        }
        activity.runOnUiThread(() -> {
            try {
                if (images == null) images = new NativeHomeImages(activity.getApplicationContext());
                if (screensaverView == null) {
                    screensaverView = new NativeScreensaverView(activity, images, key -> emit("screensaverPick", "", key));
                    ViewGroup parent = activity.findViewById(android.R.id.content);
                    parent.addView(screensaverView, new android.widget.FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                }
                screensaverView.setData(new org.json.JSONObject(json));
                screensaverView.bringToFront();
            } catch (Throwable t) {
                android.util.Log.w("SPSwallowed", "NativeHomePlugin:setScreensaver " + t.getClass().getSimpleName());
            }
            call.resolve();
        });
    }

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
                android.util.Log.w("SPSwallowed", "NativeHomePlugin:showScreensaverNative " + t.getClass().getSimpleName());
            }
        });
    }

    void hideScreensaverNative() {
        final Activity activity = getActivity();
        if (activity != null && screensaverView != null) activity.runOnUiThread(() -> screensaverView.clear());
    }

    @PluginMethod
    public void hideScreensaver(PluginCall call) {
        final Activity activity = getActivity();
        if (activity != null && screensaverView != null) {
            activity.runOnUiThread(() -> {
                boolean had = screensaverView.isShowing();
                screensaverView.clear();
                if (had) {
                    View web = web();
                    if (web != null) focusWebView(web);
                }
                call.resolve();
            });
        } else {
            call.resolve();
        }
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

    /** {data: "<json>"}: the sign-in / "Who's watching?" screen, drawn over the page. Pressed keys come back as authPick. */
    @PluginMethod
    public void setAuth(PluginCall call) {
        final String json = call.getString("data", "");
        final Activity activity = getActivity();
        if (activity == null) {
            call.resolve();
            return;
        }
        activity.runOnUiThread(() -> {
            try {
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
                android.util.Log.w("SPSwallowed", "NativeHomePlugin:setAuth " + t.getClass().getSimpleName());
            }
            call.resolve();
        });
    }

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
                android.util.Log.w("SPSwallowed", "NativeHomePlugin:showAuthJson " + t.getClass().getSimpleName());
            }
        });
    }

    /** Starts the Kotlin sign-in flow; the page hears `bootAuthDone` (key = the stored key changes as JSON) when it finishes. */
    @PluginMethod
    public void bootAuthStart(PluginCall call) {
        NativeBootAuth.INSTANCE.start(getContext());
        call.resolve();
    }

    @PluginMethod
    public void bootAuthStop(PluginCall call) {
        NativeBootAuth.INSTANCE.stop();
        call.resolve();
    }

    @PluginMethod
    public void hideAuth(PluginCall call) {
        final Activity activity = getActivity();
        if (activity != null && authView != null) {
            activity.runOnUiThread(() -> {
                boolean had = authView.hasFocusInside();
                authView.clear();
                if (authBack != null) authBack.setEnabled(false);
                if (had) {
                    View web = web();
                    if (web != null) focusWebView(web);
                }
                call.resolve();
            });
        } else {
            call.resolve();
        }
    }

    private NativeSettingsView settingsView;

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

    /** {data: "<json>"}: the Settings screen (tabs, rows, Save) scraped off the web page. */
    @PluginMethod
    public void setSettings(PluginCall call) {
        final String json = call.getString("data", "");
        final Activity activity = getActivity();
        if (activity == null) {
            call.resolve();
            return;
        }
        activity.runOnUiThread(() -> {
            try {
                ensureSettings(activity).setData(new org.json.JSONObject(json));
            } catch (Throwable err) {
                android.util.Log.w("SPSwallowed", "NativeHomePlugin:setSettings", err);
                // Reaches Settings > Logs on the device, so a TV that falls back to the web page says why.
                StackTraceElement at = err.getStackTrace().length > 0 ? err.getStackTrace()[0] : null;
                call.reject(err.getClass().getSimpleName() + ": " + err.getMessage()
                    + (at != null ? " at " + at.getFileName() + ":" + at.getLineNumber() : ""));
                return;
            }
            call.resolve();
        });
    }

    /** `setSettings` + `setSettingsRect` without a PluginCall (Kotlin Settings, no web page); the Home rows go while it is up. */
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
            } catch (Throwable t) { android.util.Log.w("SPSwallowed", "NativeHomePlugin:showSettingsJson " + t.getClass().getSimpleName() + " " + t.getMessage()); }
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

    @PluginMethod
    public void setSettingsRect(PluginCall call) {
        final double x = call.getDouble("x", 0.0);
        final double y = call.getDouble("y", 0.0);
        final double w = call.getDouble("w", 0.0);
        final double h = call.getDouble("h", 0.0);
        final double vw = call.getDouble("vw", 0.0);
        final Activity activity = getActivity();
        if (activity != null) {
            activity.runOnUiThread(() -> {
                if (settingsView != null) settingsView.setRect((float) x, (float) y, (float) w, (float) h, (float) vw);
            });
        }
        call.resolve();
    }

    /** The page has something to show: take the native loading screen away. */
    @PluginMethod
    public void hideBootSplash(PluginCall call) {
        final Activity activity = getActivity();
        if (activity != null) activity.runOnUiThread(NativeBootSplash::dismiss);
        call.resolve();
    }

    @PluginMethod
    public void showToast(PluginCall call) {
        final String text = call.getString("text", "");
        // The app's own toast (AppToast), not Android's system one.
        AppToast.show(getActivity(), text, "error".equals(call.getString("kind", "")));
        call.resolve();
    }

    @PluginMethod
    public void showBanner(PluginCall call) {
        AppBanner.show(getActivity(), call.getString("title", ""), call.getString("sub", ""), call.getString("retrying", ""));
        call.resolve();
    }

    @PluginMethod
    public void hideBanner(PluginCall call) {
        AppBanner.hide(getActivity());
        call.resolve();
    }

    @PluginMethod
    public void hideSettings(PluginCall call) {
        final Activity activity = getActivity();
        if (activity != null && settingsView != null) {
            activity.runOnUiThread(() -> {
                boolean had = settingsView.hasFocusInside();
                settingsView.clear();
                if (had) {
                    View web = web();
                    if (web != null) focusWebView(web);
                }
                call.resolve();
            });
        } else {
            call.resolve();
        }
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
        ViewGroup parent = activity.findViewById(android.R.id.content);
        parent.addView(pageView, new android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        pageView.setSuppressed(detailSuppressed);
        // the menu panel sits above a page that was added after it (the page's text and rails drew over the open menu)
        if (chromeView != null) chromeView.bringToFront();
        return pageView;
    }

    /** {data: "<json>", touch?: bool, top?: px}: a page of the shared native page container (see NativePageView for the spec). `touch` is the phone: the page answers fingers and sits `top` px down, below the web header. */
    @PluginMethod
    public void setPage(PluginCall call) {
        final String json = call.getString("data", "");
        final boolean touch = Boolean.TRUE.equals(call.getBoolean("touch", false));
        final int top = Math.max(0, call.getInt("top", 0));
        final Activity activity = getActivity();
        // A title opened by the native navigator owns the screen: the web page underneath (it re-publishes its own page every 30 s) must not paint over it.
        if (!touch && NativeNavigator.INSTANCE.getActive()) {
            call.resolve();
            return;
        }
        if (activity == null) {
            call.resolve();
            return;
        }
        activity.runOnUiThread(() -> {
            try {
                NativePageView v = ensurePage(activity);
                v.setTouch(touch);
                android.view.ViewGroup.LayoutParams lp = v.getLayoutParams();
                if (lp instanceof android.widget.FrameLayout.LayoutParams && ((android.widget.FrameLayout.LayoutParams) lp).topMargin != top) {
                    ((android.widget.FrameLayout.LayoutParams) lp).topMargin = top;
                    v.setLayoutParams(lp);
                }
                v.setData(new org.json.JSONObject(json));
                if (!touch && !NativeChrome.INSTANCE.getMenuOpen() && !v.hasFocusInside()) v.requestFocusInside(); // a rebuild landing under the open side menu must not take the remote from it
            } catch (Throwable err) {
                android.util.Log.w("SPSwallowed", "NativeHomePlugin:setPage", err);
                call.reject(err.getClass().getSimpleName() + ": " + err.getMessage());
                return;
            }
            call.resolve();
        });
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

    /** {data: "<json>"}: the TV Live TV screen (see NativeLiveTvView). Keys come back as liveTvKey events. */
    @PluginMethod
    public void setLiveTv(PluginCall call) {
        final String json = call.getString("data", "");
        final Activity activity = getActivity();
        if (activity == null) {
            call.resolve();
            return;
        }
        activity.runOnUiThread(() -> {
            try {
                NativeLiveTvView v = ensureLiveTv(activity);
                v.setData(new JSONObject(json));
                if (!v.hasFocusInside() && (dialogView == null || !dialogView.hasFocusInside())) v.requestFocusInside();
            } catch (Throwable err) {
                android.util.Log.w("SPSwallowed", "NativeHomePlugin:setLiveTv", err);
            }
            call.resolve();
        });
    }

    /** `setLiveTv` without a PluginCall (Kotlin Live TV, no web page); the Home rows go while it is up. */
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
            } catch (Throwable err) { android.util.Log.w("SPSwallowed", "NativeHomePlugin:showLiveTvJson " + err.getClass().getSimpleName() + " " + err.getMessage()); }
        });
    }

    void hideLiveTvNative() {
        final Activity activity = getActivity();
        if (activity != null && liveTv != null) activity.runOnUiThread(() -> liveTv.hideLiveTv());
    }

    @PluginMethod
    public void setLiveTvArt(PluginCall call) {
        final int a = call.getInt("a", -1);
        final String url = call.getString("url", "");
        final Activity activity = getActivity();
        if (activity != null && liveTv != null) activity.runOnUiThread(() -> liveTv.setArt(a, url));
        call.resolve();
    }

    /** Gives the remote to the native page (a TV screen drawn by the page container) once the web has stopped taking it back. */
    /** Hands the remote back to the title page (the side menu closed over it). */
    void focusPageNative() {
        final Activity activity = getActivity();
        if (activity != null && pageView != null) activity.runOnUiThread(() -> { if (pageView.getVisibility() == View.VISIBLE) pageView.requestFocusInside(); });
    }

    @PluginMethod
    public void focusPage(PluginCall call) {
        final Activity activity = getActivity();
        if (activity != null && pageView != null) activity.runOnUiThread(() -> { if (pageView.getVisibility() == View.VISIBLE && !pageView.hasFocusInside()) pageView.requestFocusInside(); });
        call.resolve();
    }

    @PluginMethod
    public void focusLiveTv(PluginCall call) {
        final Activity activity = getActivity();
        if (activity != null && liveTv != null) activity.runOnUiThread(() -> liveTv.requestFocusInside());
        call.resolve();
    }

    @PluginMethod
    public void hideLiveTv(PluginCall call) {
        final Activity activity = getActivity();
        if (activity != null && liveTv != null) {
            activity.runOnUiThread(() -> {
                boolean had = liveTv.hasFocusInside();
                liveTv.hideLiveTv();
                if (had) {
                    View web = web();
                    if (web != null) focusWebView(web);
                }
                call.resolve();
            });
        } else {
            call.resolve();
        }
    }

    /** A full-screen "couldn't load" panel (title, message, Retry, Close) for the web-driven screens; keys come back as manageKey events ("fail-retry", "close"). */
    @PluginMethod
    public void showFailPanel(PluginCall call) {
        try {
            JSONObject o = new JSONObject();
            o.put("eyebrow", call.getString("eyebrow", "Plex"));
            o.put("focus", "fail-retry");
            o.put("title", call.getString("title", ""));
            o.put("body", new JSONObject().put("t", "msg").put("text", call.getString("message", "")));
            JSONArray bs = new JSONArray();
            bs.put(new JSONObject().put("l", call.getString("retry", "Retry")).put("k", "fail-retry").put("p", true));
            bs.put(new JSONObject().put("l", call.getString("close", "Close")).put("k", "close"));
            o.put("bar", new JSONObject().put("buttons", bs));
            showManageJson(o.toString());
            armFailBack();
        } catch (Exception ignored) {
            /* no panel */
        }
        call.resolve();
    }

    private OnBackPressedCallback failBack;

    /** Phone: the system Back closes the fail panel (TV gets Back as a key inside the panel). */
    private void armFailBack() {
        final Activity activity = getActivity();
        if (activity == null || !(activity instanceof androidx.activity.ComponentActivity)) return;
        if ((activity.getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_TYPE_MASK) == android.content.res.Configuration.UI_MODE_TYPE_TELEVISION) return;
        activity.runOnUiThread(() -> {
            if (failBack != null) return;
            failBack = new OnBackPressedCallback(true) {
                @Override
                public void handleOnBackPressed() {
                    disarmFailBack();
                    showManageJson(null);
                    emit("manageKey", "", "close");
                }
            };
            ((androidx.activity.ComponentActivity) activity).getOnBackPressedDispatcher().addCallback((androidx.activity.ComponentActivity) activity, failBack);
        });
    }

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

    @PluginMethod
    public void hideFailPanel(PluginCall call) {
        disarmFailBack();
        showManageJson(null);
        call.resolve();
    }

    @PluginMethod
    public void hidePage(PluginCall call) {
        final Activity activity = getActivity();
        if (activity != null && pageView != null) {
            activity.runOnUiThread(() -> {
                boolean had = pageView.hasFocusInside();
                pageView.clear();
                if (had) {
                    View web = web();
                    if (web != null) focusWebView(web);
                }
                call.resolve();
            });
        } else {
            call.resolve();
        }
    }

    private NativeDetailsText detailsText;

    private NativeDetailsText ensureDetailsText(Activity activity) {
        if (detailsText != null) return detailsText;
        ensureView(activity);
        if (images == null) images = new NativeHomeImages(activity.getApplicationContext());
        detailsText = new NativeDetailsText(activity, images);
        ViewGroup parent = activity.findViewById(android.R.id.content);
        parent.addView(detailsText, new android.widget.FrameLayout.LayoutParams(1, 1));
        detailsText.setSuppressed(detailSuppressed);
        if (chromeView != null) chromeView.bringToFront();
        return detailsText;
    }

    /** {data: "<json>"}: the movie / show page's text blocks (identity, meta chips + ratings, synopsis). */
    @PluginMethod
    public void setDetailsText(PluginCall call) {
        if (webSilenced(call)) return;
        final String json = call.getString("data", "");
        final Activity activity = getActivity();
        if (activity == null) {
            call.resolve();
            return;
        }
        activity.runOnUiThread(() -> {
            try {
                ensureDetailsText(activity).setData(new org.json.JSONObject(json));
            } catch (Throwable ignored) { android.util.Log.w("SPSwallowed", "NativeHomePlugin:1077" + " " + ignored.getClass().getSimpleName()); }
            call.resolve();
        });
    }

    @PluginMethod
    public void setDetailsTextRect(PluginCall call) {
        if (webSilenced(call)) return;
        final double x = call.getDouble("x", 0.0);
        final double y = call.getDouble("y", 0.0);
        final double w = call.getDouble("w", 0.0);
        final double h = call.getDouble("h", 0.0);
        final double vw = call.getDouble("vw", 0.0);
        final double sy = call.getDouble("sy", -1.0);
        final Activity activity = getActivity();
        if (activity != null) {
            activity.runOnUiThread(() -> {
                place("text", (float) x, (float) y, (float) w, (float) h, (float) vw, (float) sy, (rx, ry, rw, rh, rvw) -> { if (detailsText != null) detailsText.setRect(rx, ry, rw, rh, rvw); });
            });
        }
        call.resolve();
    }

    @PluginMethod
    public void hideDetailsText(PluginCall call) {
        final Activity activity = getActivity();
        if (activity != null) {
            activity.runOnUiThread(() -> {
                if (detailsText != null) detailsText.clear();
                call.resolve();
            });
        } else {
            call.resolve();
        }
    }

    private NativeMenuView menu;

    /** Hands the remote to the page, unless the native menu is up (it keeps the keys until it closes). */
    private void focusWeb() {
        if (menu != null && menu.getVisibility() == View.VISIBLE) return;
        View web = web();
        if (web != null) focusWebView(web);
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
                android.util.Log.w("SPSwallowed", "NativeHomePlugin:showInfoJson " + t.getClass().getSimpleName());
            }
        });
    }

    private NativeManageView manageView;
    private NativeManage standaloneManage;
    private OnBackPressedCallback manageBack;

    /** The phone page's Manage dialogs: the navigator's native ones, opened from JS. {view, key, serverId, item (json), title, logo}; 'manageClosed' follows (key "1" = changed). */
    @PluginMethod
    public void openManage(final PluginCall call) {
        final Activity activity = getActivity();
        if (activity == null) {
            call.reject("no activity");
            return;
        }
        activity.runOnUiThread(() -> {
        try {
            final org.json.JSONObject item = new org.json.JSONObject(call.getString("item", "{}"));
            // The phone's Back gesture / button closes the dialog (and does not also leave the title page behind it).
            if (manageBack != null) manageBack.remove();
            if (activity instanceof androidx.activity.ComponentActivity) {
                manageBack = new OnBackPressedCallback(true) {
                    @Override
                    public void handleOnBackPressed() {
                        NativeManage m = standaloneManage;
                        if (m != null) m.onKey("close");
                    }
                };
                ((androidx.activity.ComponentActivity) activity).getOnBackPressedDispatcher().addCallback((androidx.activity.ComponentActivity) activity, manageBack);
            }
            standaloneManage = new NativeManage(activity, call.getString("view", "edit"), call.getString("key", ""), call.getString("serverId", ""), item,
                call.getString("title", ""), call.getString("logo", ""), changed -> {
                    standaloneManage = null;
                    activity.runOnUiThread(() -> {
                        if (manageBack != null) {
                            manageBack.remove();
                            manageBack = null;
                        }
                    });
                    emitRaw("manageClosed", "", changed ? "1" : "0");
                    return kotlin.Unit.INSTANCE;
                });
            standaloneManage.open();
            call.resolve();
        } catch (Throwable t) {
            standaloneManage = null;
            call.reject(String.valueOf(t.getMessage()));
        }
        });
    }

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
                android.util.Log.w("SPSwallowed", "NativeHomePlugin:showManageJson " + t.getClass().getSimpleName() + " " + t.getMessage());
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
                android.util.Log.w("SPSwallowed", "NativeHomePlugin:showMenuJson " + t.getClass().getSimpleName());
            }
        });
    }

    /** {data: "<json>"}: the title context menu, drawn above the page. Called again when its rows change. */
    @PluginMethod
    public void setMenu(PluginCall call) {
        final String json = call.getString("data", "");
        final Activity activity = getActivity();
        if (activity == null) {
            call.resolve();
            return;
        }
        activity.runOnUiThread(() -> {
            try {
                buildMenu(activity);
                menu.setData(json);
            } catch (Throwable ignored) { android.util.Log.w("SPSwallowed", "NativeHomePlugin:1158" + " " + ignored.getClass().getSimpleName()); }
            call.resolve();
        });
    }

    /** The menu closed: remove it and give the remote back to the page. */
    @PluginMethod
    public void hideMenu(PluginCall call) {
        final boolean focusWeb = !Boolean.FALSE.equals(call.getBoolean("focusWeb", true));
        final Activity activity = getActivity();
        if (activity == null) {
            call.resolve();
            return;
        }
        activity.runOnUiThread(() -> {
            // The rows may already have taken the remote back while the menu was closing: do not pull it away again.
            boolean rowsHaveIt = view != null && view.getVisibility() == View.VISIBLE && view.hasFocusInside();
            if (menu != null) menu.hideMenu();
            View web = web();
            if (focusWeb && web != null && !rowsHaveIt) focusWebView(web);
            call.resolve();
        });
    }

    /** {on}: the black "starting next episode" cover over the whole app (see PlaybackCover). */
    @PluginMethod
    public void setPlaybackCover(PluginCall call) {
        if (Boolean.TRUE.equals(call.getBoolean("on", false))) PlaybackCover.show();
        else PlaybackCover.hide();
        call.resolve();
    }

    /** The sidebar opened (true) or closed (false) over the rows. */
    @PluginMethod
    public void setBlocked(PluginCall call) {
        final boolean blocked = Boolean.TRUE.equals(call.getBoolean("blocked", false));
        final Activity activity = getActivity();
        if (activity != null && view != null) {
            activity.runOnUiThread(() -> {
                view.setBlocked(blocked);
                if (blocked) {
                    if (backCallback != null) backCallback.setEnabled(false);
                    View web = web();
                    if (web != null) focusWebView(web);
                }
                call.resolve();
            });
        } else {
            call.resolve();
        }
    }

    /** Sidebar open: the web page shifts right by this many px (1920 layout); the native rows follow. */
    @PluginMethod
    public void setRowsShift(PluginCall call) {
        final double px = call.getDouble("px", 0.0);
        final Activity activity = getActivity();
        if (activity != null && view != null) activity.runOnUiThread(() -> view.setRowsShift((float) px));
        call.resolve();
    }

    /** The web page handed focus back to the rows (Right from the sidebar). */
    @PluginMethod
    public void focusRows(PluginCall call) {
        final Activity activity = getActivity();
        if (activity != null) {
            activity.runOnUiThread(() -> {
                View web = web();
                boolean pageHasIt = web != null && web.isFocused();
                if (view != null && pendingHide == null && view.getVisibility() == View.VISIBLE && (pageHasIt || !view.hasFocusInside())) {
                    backCallback.setEnabled(true);
                    view.restoreFocus();
                }
                call.resolve();
            });
        } else {
            call.resolve();
        }
    }

    /** The web app had nothing to do for Back on Home: leave the app like the old Home did. */
    @PluginMethod
    public void exitApp(PluginCall call) {
        final Activity activity = getActivity();
        if (activity != null) activity.runOnUiThread(activity::finish);
        call.resolve();
    }

    // Details overlays are placed from the page's rects. The page scrolls on its own, so each rect carries the scroll
    // it was measured at and the overlay follows the WebView's scroll on the UI thread, in step with the page.
    private interface RectSetter {
        void set(float x, float y, float w, float h, float vw);
    }

    private final java.util.Map<String, Runnable> anchored = new java.util.HashMap<>();
    private boolean scrollHooked;
    private boolean scrollSeen;

    private void place(String id, float x, float y, float w, float h, float vw, float sy, RectSetter setter) {
        Runnable apply = () -> {
            View web = web();
            float k = web != null && vw > 0 ? web.getWidth() / vw : 0f;
            float dy = 0f;
            if (sy >= 0f && scrollSeen && k > 0f) dy = web.getScrollY() / k - sy;
            setter.set(x, y - dy, w, h, vw);
        };
        anchored.put(id, apply);
        apply.run();
        View web = web();
        if (!scrollHooked && web != null && sy > 0f) {
            scrollHooked = true;
            web.setOnScrollChangeListener((v, sx, sY, ox, oY) -> {
                if (sY != 0) scrollSeen = true;
                for (Runnable r : new java.util.ArrayList<>(anchored.values())) r.run();
            });
        }
    }

    /**
     * Give the WebView the remote without a direction. A plain requestFocus() is FOCUS_DOWN, and Chromium answers a
     * directional focus with its initial-focus walk over the whole page (100ms+ on a title page, every Up / Down that
     * hands the remote to the page) and lands on the page's first button, which then has to be put right.
     */
    static void focusWebView(View web) {
        if (web == null) return;
        if (!web.requestFocus(0, null)) web.requestFocus();
    }

    private View web() {
        try {
            return getBridge() == null ? null : getBridge().getWebView();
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
        View web = web();
        if (web != null) focusWebView(web);
    }

    private void setWebTransparent(boolean transparent) {
        View web = web();
        if (web == null) return;
        web.setBackgroundColor(transparent ? Color.TRANSPARENT : WEB_BG);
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
        View web = web();
        ViewGroup parent = web != null && web.getParent() instanceof ViewGroup
            ? (ViewGroup) web.getParent()
            : activity.findViewById(android.R.id.content);
        // Behind the WebView: the page's own layers draw over the native backdrop and rows.
        int index = web != null ? Math.max(0, parent.indexOfChild(web)) : 0;
        parent.addView(view, index, new ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        backCallback = new OnBackPressedCallback(false) {
            @Override
            public void handleOnBackPressed() {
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

    private NativeDetailRail ensureDetailRail(Activity activity, String id) {
        NativeDetailRail existing = detailRails.get(id);
        if (existing != null) return existing;
        ensureView(activity);
        if (images == null) images = new NativeHomeImages(activity.getApplicationContext());
        NativeDetailRail made = new NativeDetailRail(activity, id, images, railListener);
        ViewGroup parent = activity.findViewById(android.R.id.content);
        parent.addView(made, new android.widget.FrameLayout.LayoutParams(1, 1));
        made.setSuppressed(detailSuppressed);
        detailRails.put(id, made);
        return made;
    }

    /** The episode rail sits ABOVE the WebView (the page's scrims would darken it behind). */
    private NativeEpisodeRail ensureRail(Activity activity) {
        if (rail != null) return rail;
        ensureView(activity);
        if (images == null) images = new NativeHomeImages(activity.getApplicationContext());
        rail = new NativeEpisodeRail(activity, images, railListener);
        ViewGroup parent = activity.findViewById(android.R.id.content); // a FrameLayout over everything
        parent.addView(rail, new android.widget.FrameLayout.LayoutParams(1, 1));
        return rail;
    }

    /** Back when no native view has focus (the plugin's own Back callback is off): the same screens still own it, so it must not fall through and close the app. */
    boolean tryBack() {
        Interceptor hook = interceptor;
        return hook != null && hook.handle("back", "", "");
    }

    private void emit(String event, String rowId, String key) {
        if (PlayPrompts.offerTv(event, key)) return;
        Interceptor hook = interceptor;
        if (hook != null && hook.handle(event, rowId, key)) return;
        emitRaw(event, rowId, key);
    }

    /** An event straight to JS, past the navigator's interceptor (a press it could not handle itself). */
    void emitRaw(String event, String rowId, String key) {
        JSObject data = new JSObject();
        data.put("rowId", rowId);
        data.put("key", key);
        notifyListeners(event, data);
    }
}
