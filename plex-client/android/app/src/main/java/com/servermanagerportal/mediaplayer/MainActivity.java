package com.servermanagerportal.mediaplayer;

import android.app.Activity;
import android.app.SearchManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.speech.RecognizerIntent;
import android.util.DisplayMetrics;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;

import androidx.activity.OnBackPressedCallback;
import androidx.annotation.Nullable;

import com.getcapacitor.BridgeActivity;
import com.getcapacitor.BridgeWebViewClient;

import org.json.JSONObject;

import java.util.ArrayList;

public class MainActivity extends BridgeActivity {
    /** Desktop-like CSS layout width on leanback (phone density makes TV look zoomed-in). */
    private static final int TV_TARGET_CSS_WIDTH = 1920;
    private static final int VOICE_SEARCH_REQUEST = 9173;
    private static final String GMS_SEARCH_ACTION = "com.google.android.gms.actions.SEARCH_ACTION";
    /** ~40s: covers a cold WebView boot plus server sign-in on a slow TV stick. */
    private static final int EXTERNAL_INTENT_MAX_ATTEMPTS = 80;
    private static final long EXTERNAL_INTENT_RETRY_MS = 500;
    private int externalIntentGeneration;

    @Override
    protected void attachBaseContext(Context newBase) {
        super.attachBaseContext(applyTvDensity(newBase));
    }

    @Override
    public void onCreate(Bundle savedInstanceState) {
        registerPlugin(NativeMediaPlayerPlugin.class);
        registerPlugin(MediaDownloadsPlugin.class);
        registerPlugin(DeviceUiPlugin.class);
        registerPlugin(WatchTogetherHostPlugin.class);
        registerPlugin(NativeHomePlugin.class);
        registerPlugin(PlexClientPlugin.class);
        registerPlugin(NativePhoneHomePlugin.class);
        registerPlugin(NativePhoneDetailsPlugin.class);
        registerPlugin(NativePhoneSettingsPlugin.class);
        registerPlugin(NativePhoneMenuPlugin.class);
        registerPlugin(NativePhoneDialogPlugin.class);
        // Debug switch (A4): `am start ... --ez noPage true` boots with no web page, `--ez noPage false` goes back.
        try {
            Intent launch = getIntent();
            if (launch != null) NativeBoot.INSTANCE.setForcePicker(launch.getBooleanExtra("forcePicker", false));
            if (launch != null && launch.hasExtra("noPage")) NativeBoot.INSTANCE.setNoPage(this, launch.getBooleanExtra("noPage", false));
        } catch (Throwable ignored) { android.util.Log.w("SPSwallowed", "MainActivity:noPageSwitch " + ignored.getClass().getSimpleName()); }
        super.onCreate(savedInstanceState);
        // Exported user data becomes the native copy only in a build without the WebView (off until then).
        try {
            com.servermanagerportal.mediaplayer.data.NativeUserData.INSTANCE.onLaunch(new com.servermanagerportal.mediaplayer.data.CapacitorPrefs(this), com.servermanagerportal.mediaplayer.data.NativeUserData.NATIVE_ONLY);
        } catch (Throwable ignored) { android.util.Log.w("SPSwallowed", "MainActivity:importUserData " + ignored.getClass().getSimpleName()); }
        // A cold start shows the app's own loading screen at once, natively: the WebView behind it takes seconds.
        if (savedInstanceState == null) NativeBootSplash.show(this, appVersionName());
        PlaybackCover.setHost(this);
        installImageCache();
        applyWebViewDisplayFixes();
        scheduleAppVersion();
        scheduleTvMark();
        schedulePhoneMark();
        registerSpaBackHandler();
        // A recreated activity still holds the launch intent. Do not replay it.
        if (savedInstanceState == null) handleExternalIntent(getIntent());
        if (NativeBoot.INSTANCE.noPage(this)) NativeBoot.INSTANCE.start(this);
    }

    /** With the A4 switch on the WebView loads a blank page from the app's files instead of the app. */
    @Override
    protected void load() {
        if (NativeBoot.INSTANCE.noPage(this)) {
            try {
                java.io.File dir = new java.io.File(getFilesDir(), "nopage");
                //noinspection ResultOfMethodCallIgnored
                dir.mkdirs();
                java.io.File index = new java.io.File(dir, "index.html");
                try (java.io.FileOutputStream out = new java.io.FileOutputStream(index)) {
                    out.write("<!doctype html><html><head><meta charset=\"utf-8\"><style>html,body{background:transparent;margin:0}</style></head><body></body></html>".getBytes("UTF-8"));
                }
                bridgeBuilder.setServerPath(new com.getcapacitor.ServerPath(com.getcapacitor.ServerPath.PathType.BASE_PATH, dir.getAbsolutePath()));
            } catch (Throwable t) {
                android.util.Log.w("SPSwallowed", "MainActivity:noPageLoad " + t.getClass().getSimpleName());
            }
        }
        super.load();
    }

    private String appVersionName() {
        try {
            String name = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
            return name == null ? "" : name;
        } catch (Throwable ignored) {
            return "";
        }
    }

    /**
     * Plex artwork goes through an on-device cache (see PlexImageCache), like the official
     * app's, so images already seen on Home are instant on title pages and after restarts.
     * Everything else still goes through Capacitor's own client.
     */
    private void installImageCache() {
        if (bridge == null) return;
        final PlexImageCache imageCache = new PlexImageCache(this);
        bridge.setWebViewClient(new BridgeWebViewClient(bridge) {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                if (imageCache.handles(request)) {
                    WebResourceResponse cached = imageCache.serve(request);
                    if (cached != null) return cached;
                }
                return super.shouldInterceptRequest(view, request);
            }
        });
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleExternalIntent(intent);
    }

    /**
     * Watch Next rows (smpplayer://item/...) and "search for X" from Assistant /
     * system search. The SPA may still be booting or signing in, so delivery waits
     * until the dashboard registers its handler.
     */
    private void handleExternalIntent(@Nullable Intent intent) {
        if (intent == null) return;
        String action = intent.getAction();
        String script = null;
        if (Intent.ACTION_SEARCH.equals(action) || GMS_SEARCH_ACTION.equals(action)) {
            String query = intent.getStringExtra(SearchManager.QUERY);
            if (query == null || query.trim().isEmpty()) return;
            if (NativeBoot.INSTANCE.noPage(this)) { NativeBoot.INSTANCE.link(this, "search", query.trim(), null); return; }
            script = "(function(){try{if(typeof window.__SMP_SEARCH_FOR__!=='function')return false;"
                + "window.__SMP_SEARCH_FOR__(" + JSONObject.quote(query.trim()) + ");return true;}catch(e){return false;}})()";
        } else if (Intent.ACTION_VIEW.equals(action) && intent.getData() != null) {
            Uri data = intent.getData();
            if (!WatchNext.DEEP_LINK_SCHEME.equals(data.getScheme())
                || !WatchNext.DEEP_LINK_HOST_ITEM.equals(data.getHost())) return;
            String ratingKey = data.getLastPathSegment();
            if (ratingKey == null || ratingKey.trim().isEmpty()) return;
            String server = data.getQueryParameter("server");
            if (NativeBoot.INSTANCE.noPage(this)) { NativeBoot.INSTANCE.link(this, "item", ratingKey.trim(), server); return; }
            script = "(function(){try{if(typeof window.__SMP_OPEN_ITEM__!=='function')return false;"
                + "window.__SMP_OPEN_ITEM__(" + JSONObject.quote(ratingKey.trim()) + ","
                + JSONObject.quote(server == null ? "" : server.trim()) + ");return true;}catch(e){return false;}})()";
        }
        if (script == null) return;
        externalIntentGeneration += 1;
        deliverExternalIntent(script, externalIntentGeneration, 0);
    }

    private void deliverExternalIntent(String script, int generation, int attempt) {
        if (generation != externalIntentGeneration || attempt > EXTERNAL_INTENT_MAX_ATTEMPTS) return;
        if (bridge == null || bridge.getWebView() == null) {
            getWindow().getDecorView().postDelayed(
                () -> deliverExternalIntent(script, generation, attempt + 1),
                EXTERNAL_INTENT_RETRY_MS
            );
            return;
        }
        WebView webView = bridge.getWebView();
        webView.post(() -> webView.evaluateJavascript(script, value -> {
            if (value != null && value.contains("true")) return;
            webView.postDelayed(() -> deliverExternalIntent(script, generation, attempt + 1), EXTERNAL_INTENT_RETRY_MS);
        }));
    }

    /**
     * SPA pushState does not update WebView.canGoBack(), so Capacitor finishes the
     * Activity on hardware Back. Route Back into the JS history handler first.
     */
    private void registerSpaBackHandler() {
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (PhoneNavigator.INSTANCE.handleBack()) return;
                if (bridge == null || bridge.getWebView() == null) {
                    finishIfUnhandled(this);
                    return;
                }
                bridge.getWebView().evaluateJavascript(
                    "(function(){try{return !!(window.__SMP_HANDLE_BACK__&&window.__SMP_HANDLE_BACK__());}catch(e){return false;}})()",
                    value -> {
                        boolean handled = value != null && value.contains("true");
                        if (!handled) {
                            finishIfUnhandled(this);
                        }
                    }
                );
            }
        });
    }

    private void finishIfUnhandled(OnBackPressedCallback callback) {
        runOnUiThread(() -> {
            callback.setEnabled(false);
            try {
                getOnBackPressedDispatcher().onBackPressed();
            } finally {
                callback.setEnabled(true);
            }
        });
    }

    @Override
    public void onStart() {
        super.onStart();
        applyWebViewDisplayFixes();
        scheduleAppVersion();
        scheduleTvMark();
        schedulePhoneMark();
    }

    @Override
    public void onResume() {
        super.onResume();
        if (NativeNavigator.INSTANCE.getActive()) getWindow().getDecorView().postDelayed(() -> NativeNavigator.INSTANCE.redraw(), 300);
        if (NativeWatchTogether.INSTANCE.getActive()) getWindow().getDecorView().postDelayed(() -> NativeWatchTogether.INSTANCE.redraw(), 300);
        wakeWebViewAfterNativePlayer();
    }

    @Override
    public void onPause() {
        super.onPause();
        keepWebViewAliveForNativePlayer();
    }

    @Override
    public void onStop() {
        super.onStop();
        keepWebViewAliveForNativePlayer();
    }

    private void keepWebViewAliveForNativePlayer() {
        if (!PlayerBridge.get().isPlayerForeground()) return;
        resumeHostWebView();
    }

    private void wakeWebViewAfterNativePlayer() {
        resumeHostWebView();
        boolean fromPlayer = PlayerBridge.get().consumePendingWebViewWake();
        if (bridge == null || bridge.getWebView() == null) return;
        WebView webView = bridge.getWebView();
        webView.post(() -> {
            resumeHostWebView();
            try {
                webView.invalidate();
                webView.requestLayout();
                webView.requestFocus();
            } catch (Throwable ignored) { android.util.Log.w("SPSwallowed", "MainActivity:220" + " " + ignored.getClass().getSimpleName()); }
            if (!fromPlayer) return;
            // Leanback Chromium often keeps a black surface until visibility flips.
            try {
                webView.setVisibility(View.INVISIBLE);
            } catch (Throwable ignored) { android.util.Log.w("SPSwallowed", "MainActivity:227" + " " + ignored.getClass().getSimpleName()); }
            webView.post(() -> {
                try {
                    webView.setVisibility(View.VISIBLE);
                    resumeHostWebView();
                    webView.invalidate();
                    webView.requestLayout();
                    webView.requestFocus();
                    webView.evaluateJavascript(
                        "(function(){try{"
                            + "window.dispatchEvent(new Event('smp-native-player-returned'));"
                            + "var r=document.documentElement;"
                            + "r.style.transform='translateZ(0)';"
                            + "void r.offsetHeight;"
                            + "r.style.transform='';"
                            + "}catch(e){}})();",
                        null
                    );
                } catch (Throwable ignored) { android.util.Log.w("SPSwallowed", "MainActivity:247" + " " + ignored.getClass().getSimpleName()); }
            });
        });
    }

    private void resumeHostWebView() {
        if (bridge == null || bridge.getWebView() == null) return;
        try {
            WebView webView = bridge.getWebView();
            webView.onResume();
            webView.resumeTimers();
            webView.invalidate();
        } catch (Throwable ignored) { android.util.Log.w("SPSwallowed", "MainActivity:261" + " " + ignored.getClass().getSimpleName()); }
    }

    /**
     * Force a density so widthPixels maps to ~1920 CSS px without CSS zoom/transform.
     * cssWidth ≈ widthPixels * 160 / densityDpi
     */
    private static Context applyTvDensity(Context base) {
        if (base == null || !isTelevisionDevice(base)) return base;
        try {
            DisplayMetrics metrics = base.getResources().getDisplayMetrics();
            int widthPx = Math.max(metrics.widthPixels, metrics.heightPixels);
            if (widthPx < 720) return base;
            int densityDpi = Math.round(160f * widthPx / (float) TV_TARGET_CSS_WIDTH);
            densityDpi = Math.max(120, Math.min(640, densityDpi));
            Configuration config = new Configuration(base.getResources().getConfiguration());
            if (config.densityDpi == densityDpi) return base;
            config.densityDpi = densityDpi;
            return base.createConfigurationContext(config);
        } catch (Throwable ignored) {
            return base;
        }
    }

    private void applyWebViewDisplayFixes() {
        if (bridge == null || bridge.getWebView() == null) {
            return;
        }
        WebView webView = bridge.getWebView();
        webView.setBackgroundColor(isTelevisionDevice(this) ? 0xFF07080C : 0xFF242830);
        // TV: nothing here is a form to autofill or content for the system to capture. Each time focus moves between the
        // page and the native rows, those services walk the whole page from the renderer (100ms+ stalls mid-scroll).
        if (isTelevisionDevice(this)) {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                webView.setImportantForAutofill(android.view.View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
            }
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
                webView.setImportantForContentCapture(android.view.View.IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS);
            }
        }
        WebSettings settings = webView.getSettings();
        // Every WebView.requestFocus (the page taking the remote back from a native row) otherwise makes Chromium walk
        // the whole page to focus its first element: a 100ms+ stall mid-scroll, landing on Resume. The page sets its own focus.
        if (isTelevisionDevice(this)) settings.setNeedInitialFocus(false);
        boolean debuggable = (getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0;
        settings.setCacheMode(debuggable ? WebSettings.LOAD_NO_CACHE : WebSettings.LOAD_DEFAULT);
        if (debuggable) {
            webView.clearCache(true);
        }
        settings.setTextZoom(100);
        settings.setSupportZoom(false);
        settings.setBuiltInZoomControls(false);
        settings.setDisplayZoomControls(false);
        settings.setUseWideViewPort(true);
        // Overview mode lays out at ~980px then scales — phone media queries never match.
        settings.setLoadWithOverviewMode(false);
        settings.setNeedInitialFocus(true);

        webView.setFocusable(true);
        webView.setFocusableInTouchMode(true);
        webView.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
        // System / WebView chrome scrollbars ignore CSS on many Android WebViews
        // (phone and TV). Keep overflow scrolling; just hide the chrome.
        webView.setVerticalScrollBarEnabled(false);
        webView.setHorizontalScrollBarEnabled(false);
        webView.setScrollBarStyle(View.SCROLLBARS_INSIDE_OVERLAY);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                webView.setVerticalScrollbarThumbDrawable(null);
                webView.setHorizontalScrollbarThumbDrawable(null);
            } catch (Throwable ignored) { android.util.Log.w("SPSwallowed", "MainActivity:333" + " " + ignored.getClass().getSimpleName()); }
        }
        // No edge glow on any device (on phones it drew a glow down the right edge during sideways swipes).
        webView.setOverScrollMode(View.OVER_SCROLL_NEVER);
        if (isTelevisionDevice(this)) {
            webView.setOverScrollMode(View.OVER_SCROLL_NEVER);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                webView.setDefaultFocusHighlightEnabled(false);
                webView.setFocusedByDefault(true);
                // waivedWhenNotVisible=true lets Chromium drop the compositor while
                // PlayerActivity is in front — returning then paints a black WebView.
                webView.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false);
            }
            webView.post(() -> webView.requestFocus(View.FOCUS_DOWN));
        }
    }

    /** What the screen and the app's own drawing surface measure, so "is the UI really 4K?" can be answered on the device. */
    private String readDisplayInfo() {
        try {
            android.util.DisplayMetrics app = getResources().getDisplayMetrics();
            android.graphics.Point real = new android.graphics.Point();
            android.view.Display display = getWindowManager().getDefaultDisplay();
            display.getRealSize(real);
            android.view.Display.Mode mode = display.getMode();
            return "Drawing surface " + app.widthPixels + "x" + app.heightPixels + " px (" + app.densityDpi + " dpi)"
                + " - display mode " + mode.getPhysicalWidth() + "x" + mode.getPhysicalHeight() + " @ " + Math.round(mode.getRefreshRate()) + " Hz"
                + " - window " + real.x + "x" + real.y
                + readWebViewVersion();
        } catch (Exception e) {
            return "";
        }
    }

    /** Old WebViews (before Chromium 128) measure zoomed pages differently, so the version matters for layout reports. */
    private static String readWebViewVersion() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                PackageInfo pkg = WebView.getCurrentWebViewPackage();
                if (pkg != null && pkg.versionName != null) return " - WebView " + pkg.versionName;
            }
        } catch (Throwable ignored) { /* not available */ }
        return "";
    }

    private boolean displayBridgeAdded;

    private void scheduleAppVersion() {
        if (bridge == null || bridge.getWebView() == null) return;
        if (!displayBridgeAdded) {
            displayBridgeAdded = true;
            // A JS interface survives page loads (a plain global would be wiped by the next load): window.SmpDisplay.info().
            bridge.getWebView().addJavascriptInterface(new Object() {
                @android.webkit.JavascriptInterface
                public String info() {
                    return readDisplayInfo();
                }
            }, "SmpDisplay");
        }
        final String versionName = readInstalledVersionName();
        if (versionName.isEmpty()) return;
        bridge.getWebView().post(() -> {
            if (bridge == null || bridge.getWebView() == null) return;
            bridge.getWebView().evaluateJavascript(
                "(function(){"
                    + "window.__PLEX_CLIENT__=Object.assign({},window.__PLEX_CLIENT__||{},{appVersion:"
                    + jsString(versionName)
                    + "});"
                    + "})();",
                null
            );
        });
    }

    private String readInstalledVersionName() {
        try {
            PackageInfo info;
            if (Build.VERSION.SDK_INT >= 33) {
                info = getPackageManager().getPackageInfo(getPackageName(), PackageManager.PackageInfoFlags.of(0));
            } else {
                info = getPackageManager().getPackageInfo(getPackageName(), 0);
            }
            if (info == null || info.versionName == null) return "";
            return info.versionName.trim();
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static String jsString(String value) {
        if (value == null) return "\"\"";
        return "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\"";
    }

    private void scheduleTvMark() {
        if (!isTelevisionDevice(this)) return;
        if (bridge == null || bridge.getWebView() == null) return;
        // Mark leanback + apply CSS zoom density (WebView ignores Activity densityDpi).
        sendTvMark(0);
        bridge.getWebView().postDelayed(() -> {
            if (bridge == null || bridge.getWebView() == null) return;
            bridge.getWebView().evaluateJavascript(
                "(function(){if(typeof window.__SMP_APPLY_TV_SCALE__==='function'){window.__SMP_APPLY_TV_SCALE__();}})();",
                null
            );
        }, 900);
    }

    /**
     * Mark the page as a TV, retrying until the page's own marker has run. A cold first start on a slow
     * stick loads the page seconds after onCreate; a single early mark was lost there and the app drew
     * its phone layout (tiny pages, no side menu, no remote).
     */
    private void sendTvMark(int attempt) {
        if (bridge == null || bridge.getWebView() == null || attempt > 60) return;
        bridge.getWebView().postDelayed(() -> {
            if (bridge == null || bridge.getWebView() == null) return;
            bridge.getWebView().evaluateJavascript(
                "(function(){"
                    + "if(typeof window.__SMP_MARK_TV__!=='function')return 'wait';"
                    + "window.__SMP_MARK_TV__();return 'ok';"
                    + "})();",
                (result) -> {
                    if (result == null || !result.contains("ok")) sendTvMark(attempt + 1);
                }
            );
        }, attempt == 0 ? 300 : 500);
    }

    private void schedulePhoneMark() {
        if (isTelevisionDevice(this)) return;
        if (bridge == null || bridge.getWebView() == null) return;
        bridge.getWebView().post(() -> {
            if (bridge == null || bridge.getWebView() == null) return;
            bridge.getWebView().evaluateJavascript(
                "(function(){"
                    + "if(document.documentElement.dataset.tv==='1')return;"
                    + "document.documentElement.dataset.phoneNative='1';"
                    + "document.documentElement.dataset.phone='1';"
                    + "if(typeof window.__SMP_MARK_PHONE__==='function'){window.__SMP_MARK_PHONE__();}"
                    + "})();",
                null
            );
        });
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        NativePerfOverlay.onKey(event);
        int code = event.getKeyCode();
        if (event.getAction() == KeyEvent.ACTION_DOWN
            && (code == KeyEvent.KEYCODE_SEARCH || code == KeyEvent.KEYCODE_VOICE_ASSIST)
            && !PlayerBridge.get().isPlayerForeground()) {
            startVoiceSearch();
            return true;
        }
        // An open native dialog gets the remote first: the page can hand focus back to the WebView behind it a moment
        // after it opens (a menu closing, a focus restore), and a dialog that is not focused never sees the D-pad.
        android.view.ViewGroup content = findViewById(android.R.id.content);
        if (content != null) {
            for (int i = content.getChildCount() - 1; i >= 0; i--) {
                android.view.View c = content.getChildAt(i);
                if (c instanceof NativeScreensaverView && c.getVisibility() == android.view.View.VISIBLE) {
                    // the screensaver sits over everything: any key must reach it even when the page or WebView holds the focus
                    if (c.dispatchKeyEvent(event)) return true;
                    break;
                }
                if (c instanceof NativeDialogView && c.getVisibility() == android.view.View.VISIBLE) {
                    if (c.dispatchKeyEvent(event)) return true;
                    break;
                }
            }
        }
        return super.dispatchKeyEvent(event);
    }

    void startVoiceSearch() {
        evalJs(
            "(function(){try{"
                + "if(typeof window.__SMP_OPEN_SEARCH__==='function'){window.__SMP_OPEN_SEARCH__();}"
                + "else{window.dispatchEvent(new Event('smp-player-search-open'));}"
                + "}catch(e){}})();"
        );
        try {
            Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
            intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
            intent.putExtra(RecognizerIntent.EXTRA_PROMPT, getString(R.string.player_voice_search));
            intent.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1);
            startActivityForResult(intent, VOICE_SEARCH_REQUEST);
        } catch (Throwable ignored) { android.util.Log.w("SPSwallowed", "MainActivity:455" + " " + ignored.getClass().getSimpleName()); }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, @Nullable Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != VOICE_SEARCH_REQUEST || resultCode != Activity.RESULT_OK || data == null) return;
        ArrayList<String> results = data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
        if (results == null || results.isEmpty()) return;
        String query = results.get(0);
        if (query == null || query.trim().isEmpty()) return;
        evalJs(
            "(function(){try{window.dispatchEvent(new CustomEvent('smp-player-voice-result',{detail:"
                + JSONObject.quote(query.trim())
                + "}));}catch(e){}})();"
        );
    }

    private void evalJs(String script) {
        if (bridge == null || bridge.getWebView() == null) return;
        bridge.getWebView().post(() -> {
            if (bridge == null || bridge.getWebView() == null) return;
            bridge.getWebView().evaluateJavascript(script, null);
        });
    }

    private static boolean isTelevisionDevice(Context context) {
        if (context == null) return false;
        PackageManager pm = context.getPackageManager();
        if (pm != null && (
            pm.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
            || pm.hasSystemFeature("android.software.leanback")
        )) {
            return true;
        }
        int uiMode = context.getResources().getConfiguration().uiMode & Configuration.UI_MODE_TYPE_MASK;
        return uiMode == Configuration.UI_MODE_TYPE_TELEVISION;
    }
}
