package com.servermanagerportal.mediaplayer;

import android.app.Activity;
import android.app.SearchManager;
import android.content.Context;
import android.content.Intent;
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
import android.widget.FrameLayout;

import androidx.activity.OnBackPressedCallback;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;

import com.servermanagerportal.mediaplayer.compat.Bridge;
import com.servermanagerportal.mediaplayer.compat.Plugin;

/**
 * The app's only launcher activity. There is no web page: the native boot ({@link NativeBoot}) signs in and draws
 * Home, and every screen after that is a native view. The native screen hosts (the TV Home host and the phone Home /
 * Details hosts) are plain objects created here; they add their views to the parent of the transparent
 * [anchor] view, which is where the web page used to sit.
 */
public class MainActivity extends AppCompatActivity {
    /** Layout width the TV UI was designed at (1920 units): the density is forced so pixels map to it. */
    private static final int TV_TARGET_CSS_WIDTH = 1920;
    private static final int VOICE_SEARCH_REQUEST = 9173;
    private static final String GMS_SEARCH_ACTION = "com.google.android.gms.actions.SEARCH_ACTION";
    /** A cold start gets its deep link only once Home is up. */
    private static final long COLD_INTENT_DELAY_MS = 4000;

    private View anchor;
    private Plugin[] hosts = new Plugin[0];

    @Override
    protected void attachBaseContext(Context newBase) {
        super.attachBaseContext(applyTvDensity(newBase));
    }

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        try {
            Intent launch = getIntent();
            if (launch != null) NativeBoot.INSTANCE.setForcePicker(launch.getBooleanExtra("forcePicker", false));
        } catch (Throwable ignored) { android.util.Log.w("SPSwallowed", "MainActivity:forcePicker " + ignored.getClass().getSimpleName()); }
        FrameLayout root = new FrameLayout(this);
        anchor = new View(this);
        getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(isTelevisionDevice(this) ? 0xFF07080C : 0xFF242830));
        anchor.setFocusable(true);
        anchor.setFocusableInTouchMode(true);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            anchor.setDefaultFocusHighlightEnabled(false);
            anchor.setFocusedByDefault(true);
        }
        root.addView(anchor, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        setContentView(root);
        Bridge bridge = new Bridge(anchor);
        hosts = new Plugin[] {
            new NativeHomePlugin(), new NativePhoneHomePlugin(), new NativePhoneDetailsPlugin()
        };
        for (Plugin host : hosts) host.attach(this, bridge);
        // Exported user data becomes the native copy only in the native-only build (see NativeUserData).
        try {
            com.servermanagerportal.mediaplayer.data.NativeUserData.INSTANCE.onLaunch(new com.servermanagerportal.mediaplayer.data.CapacitorPrefs(this), com.servermanagerportal.mediaplayer.data.NativeUserData.NATIVE_ONLY);
        } catch (Throwable ignored) { android.util.Log.w("SPSwallowed", "MainActivity:importUserData " + ignored.getClass().getSimpleName()); }
        // A cold start shows the app's own loading screen at once.
        if (savedInstanceState == null) NativeBootSplash.show(this, appVersionName());
        PlaybackCover.setHost(this);
        registerBackHandler();
        // A recreated activity still holds the launch intent. Do not replay it.
        if (savedInstanceState == null) handleExternalIntent(getIntent(), true);
        NativeBoot.INSTANCE.start(this);
    }

    @Override
    protected void onDestroy() {
        for (Plugin host : hosts) host.destroy();
        super.onDestroy();
    }

    private String appVersionName() {
        try {
            String name = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
            return name == null ? "" : name;
        } catch (Throwable ignored) {
            return "";
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleExternalIntent(intent, false);
    }

    /** Watch Next rows (smpplayer://item/...) open the title; "search for X" from Assistant opens native search. */
    private void handleExternalIntent(@Nullable Intent intent, boolean cold) {
        if (intent == null) return;
        String action = intent.getAction();
        final Runnable run;
        if (Intent.ACTION_SEARCH.equals(action) || GMS_SEARCH_ACTION.equals(action)) {
            String query = intent.getStringExtra(SearchManager.QUERY);
            if (query == null || query.trim().isEmpty()) return;
            run = () -> NativeSearch.INSTANCE.open(this);
        } else if (Intent.ACTION_VIEW.equals(action) && intent.getData() != null) {
            Uri data = intent.getData();
            if (!WatchNext.DEEP_LINK_SCHEME.equals(data.getScheme())
                || !WatchNext.DEEP_LINK_HOST_ITEM.equals(data.getHost())) return;
            String ratingKey = data.getLastPathSegment();
            if (ratingKey == null || ratingKey.trim().isEmpty()) return;
            String server = data.getQueryParameter("server");
            final String key = ratingKey.trim();
            final String serverId = server == null || server.trim().isEmpty() ? null : server.trim();
            run = () -> {
                try { NativeNavigator.INSTANCE.open(this, key, serverId, false, null, "", false, false); }
                catch (Throwable t) { android.util.Log.w("SPSwallowed", "MainActivity:openItem " + t.getClass().getSimpleName()); }
            };
        } else {
            return;
        }
        getWindow().getDecorView().postDelayed(run, cold ? COLD_INTENT_DELAY_MS : 0);
    }

    /** Hardware / gesture Back: the phone navigator first, else the default (leave the app). */
    private void registerBackHandler() {
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (PhoneNavigator.INSTANCE.handleBack()) return;
                setEnabled(false);
                try {
                    getOnBackPressedDispatcher().onBackPressed();
                } finally {
                    setEnabled(true);
                }
            }
        });
    }

    @Override
    public void onResume() {
        super.onResume();
        if (NativeNavigator.INSTANCE.getActive()) getWindow().getDecorView().postDelayed(() -> NativeNavigator.INSTANCE.redraw(), 300);
        if (NativeWatchTogether.INSTANCE.getActive()) getWindow().getDecorView().postDelayed(() -> NativeWatchTogether.INSTANCE.redraw(), 300);
    }

    /**
     * Force a density so widthPixels maps to ~1920 layout units. The native TV screens are measured in those units.
     * units ≈ widthPixels * 160 / densityDpi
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
        // An open native dialog gets the remote first: a dialog that is not focused never sees the D-pad.
        android.view.ViewGroup content = findViewById(android.R.id.content);
        if (content != null) {
            for (int i = content.getChildCount() - 1; i >= 0; i--) {
                android.view.View c = content.getChildAt(i);
                if (c instanceof NativeScreensaverView && c.getVisibility() == android.view.View.VISIBLE) {
                    // the screensaver sits over everything: any key must reach it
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
        try {
            Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
            intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
            intent.putExtra(RecognizerIntent.EXTRA_PROMPT, getString(R.string.player_voice_search));
            intent.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1);
            startActivityForResult(intent, VOICE_SEARCH_REQUEST);
        } catch (Throwable ignored) { android.util.Log.w("SPSwallowed", "MainActivity:voice " + ignored.getClass().getSimpleName()); }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, @Nullable Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != VOICE_SEARCH_REQUEST || resultCode != Activity.RESULT_OK || data == null) return;
        java.util.ArrayList<String> results = data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
        if (results == null || results.isEmpty()) return;
        String query = results.get(0);
        if (query == null || query.trim().isEmpty()) return;
        NativeSearch.INSTANCE.open(this);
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
