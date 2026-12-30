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


/**
 * The app's only launcher activity. There is no web page: the native boot ({@link NativeBoot}) signs in and draws
 * Home, and every screen after that is a native view. The native screen hosts (the TV Home host and the phone Home /
 * Details hosts) are plain objects created here; they add their views beside the full-screen [backdrop] view.
 */
public class MainActivity extends AppCompatActivity {
    /** Layout width the TV UI was designed at (1920 units): the density is forced so pixels map to it. */
    private static final int TV_TARGET_CSS_WIDTH = 1920;
    private static final int VOICE_SEARCH_REQUEST = 9173;
    private static final String GMS_SEARCH_ACTION = "com.google.android.gms.actions.SEARCH_ACTION";

    private View backdrop;
    private NativeScreenHost[] hosts = new NativeScreenHost[0];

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
        } catch (Throwable ignored) { SpLog.swallowed(ignored); }
        FrameLayout root = new FrameLayout(this);
        backdrop = new View(this);
        getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(isTelevisionDevice(this) ? NativeTheme.page : NativeTheme.phoneWindow));
        root.addView(backdrop, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        // where the remote rests when no screen holds it (the focus guard hands it straight on from there)
        NativeFocusGuard.addRest(root);
        setContentView(root);
        hosts = new NativeScreenHost[] {
            new NativeHomePlugin(), new NativePhoneHomePlugin(), new NativePhoneDetailsPlugin()
        };
        for (NativeScreenHost host : hosts) host.attach(this, backdrop);
        // Exported user data becomes the native copy only in the native-only build (see NativeUserData).
        try {
            com.servermanagerportal.mediaplayer.data.NativeUserData.INSTANCE.onLaunch(new com.servermanagerportal.mediaplayer.data.AppPrefs(this), com.servermanagerportal.mediaplayer.data.NativeUserData.NATIVE_ONLY);
        } catch (Throwable ignored) { SpLog.swallowed(ignored); }
        // A cold start shows the app's own loading screen at once.
        if (savedInstanceState == null) NativeBootSplash.show(this, appVersionName());
        PlaybackCover.setHost(this);
        registerBackHandler();
        // A recreated activity still holds the launch intent. Do not replay it.
        if (savedInstanceState == null) handleExternalIntent(getIntent());
        NativeBoot.INSTANCE.start(this);
        // a device that upgraded from the WebView app still holds its files (cookies, web image cache): gone, in the background
        if (savedInstanceState == null) WebViewLeftovers.INSTANCE.clearLater(this);
    }

    @Override
    protected void onDestroy() {
        for (NativeScreenHost host : hosts) host.destroy();
        super.onDestroy();
        // Leaving the app (Back / Exit) must end the process: the native boot and navigator keep their state in
        // process-wide objects (NativeBoot.running etc.), so a relaunch into the surviving process would sit on the
        // loading screen and then show an empty page. A rotation / density recreate is not finishing, so it is spared.
        if (isFinishing() && isTelevisionDevice(this)) android.os.Process.killProcess(android.os.Process.myPid());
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
        handleExternalIntent(intent);
    }

    /** Watch Next rows (smpplayer://item/...) open the title; "search for X" from Assistant opens native search. */
    private void handleExternalIntent(@Nullable Intent intent) {
        if (intent == null) return;
        String action = intent.getAction();
        if (Intent.ACTION_SEARCH.equals(action) || GMS_SEARCH_ACTION.equals(action)) {
            String query = intent.getStringExtra(SearchManager.QUERY);
            if (query == null || query.trim().isEmpty()) return;
            NativeBoot.INSTANCE.link(this, "search", query.trim(), null);
        } else if (Intent.ACTION_VIEW.equals(action) && intent.getData() != null) {
            Uri data = intent.getData();
            if (!WatchNext.DEEP_LINK_SCHEME.equals(data.getScheme())
                || !WatchNext.DEEP_LINK_HOST_ITEM.equals(data.getHost())) return;
            String ratingKey = data.getLastPathSegment();
            if (ratingKey == null || ratingKey.trim().isEmpty()) return;
            NativeBoot.INSTANCE.link(this, "item", ratingKey.trim(), data.getQueryParameter("server"));
        }
    }

    /** Hardware / gesture Back: the phone navigator first, else the default (leave the app). */
    /** Phones: a downward drag at the top of a page refreshes it (the page is told the touch is over when the pull takes it). */
    @Override
    public boolean dispatchTouchEvent(android.view.MotionEvent event) {
        if (!isTelevisionDevice(this) && PhonePullRefresh.INSTANCE.touch(this, event, off -> {
            super.dispatchTouchEvent(off);
            return kotlin.Unit.INSTANCE;
        })) return true;
        return super.dispatchTouchEvent(event);
    }

    private void registerBackHandler() {
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            private boolean fading;

            /** A phone screen over Home, which Back is about to close or step back in. */
            /** Back from a title page is at once; the other screens ease away. */
            private boolean titleOnTop() {
                return PhoneNavigator.INSTANCE.getActive() && !PhonePerson.INSTANCE.isOpen() && !PhoneContainer.INSTANCE.isOpen();
            }

            private boolean phoneScreenUp() {
                return PhoneNavigator.INSTANCE.getActive() || PhoneContainer.INSTANCE.isOpen() || PhonePerson.INSTANCE.isOpen()
                    || PhoneSearch.INSTANCE.isOpen() || PhoneLibrary.INSTANCE.isOpen() || PhoneList.INSTANCE.isOpen()
                    || PhoneSettings.INSTANCE.isOpen() || PhoneInsights.INSTANCE.isOpen() || PhoneDownloads.INSTANCE.isOpen() || PhoneLiveTv.INSTANCE.isOpen();
            }

            @Override
            public void handleOnBackPressed() {
                if (!fading && !PhoneSkeleton.INSTANCE.getUp() && !isTelevisionDevice(MainActivity.this) && phoneScreenUp() && !titleOnTop()) {
                    PhoneFade.run(MainActivity.this, true, () -> {
                        fading = true;
                        try { handleOnBackPressed(); } finally { fading = false; }
                    });
                    return;
                }
                if (WhereWasI.backIfOpen()) return;
                if (NativeProfile.backIfOpen()) return;
                if (NativeLibraries.backIfOpen()) return;
                if (NativeWhatsNewView.closeIfOpen(MainActivity.this)) return;
                if (NativeDuelView.closeIfOpen(MainActivity.this) || NativeDuelFilterView.closeIfOpen(MainActivity.this)) return;
                if (PhoneSkeleton.INSTANCE.cancel()) return;
                if (PhoneChrome.INSTANCE.handleBack()) return;
                if (PhoneCardMenu.INSTANCE.handleBack()) return;
                if (NativeWatchTogether.INSTANCE.handleBack()) return;
                if (PhonePerson.INSTANCE.handleBack()) return;
                if (PhoneContainer.INSTANCE.handleBack()) return;
                if (PhoneNavigator.INSTANCE.handleBack()) return;
                if (PhoneSearch.INSTANCE.handleBack()) return;
                if (PhoneLibrary.INSTANCE.handleBack()) return;
                if (PhoneList.INSTANCE.handleBack()) return;
                if (PhoneSettings.INSTANCE.handleBack()) return;
                if (PhoneInsights.INSTANCE.handleBack()) return;
                if (PhoneDownloads.INSTANCE.handleBack()) return;
                if (PhoneLiveTv.INSTANCE.handleBack()) return;
                NativeHomePlugin home = NativeHomePlugin.instance;
                if (isTelevisionDevice(MainActivity.this) && home != null && home.tryBack()) return;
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
        NativeBoot.INSTANCE.liveSoon(this);
        CompanionPresence.resume(this);
        getWindow().getDecorView().postDelayed(() -> NativeChrome.INSTANCE.reclaimFocus(), 250);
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
    protected void onPause() {
        NativeThemeTune.stop();
        NativeTrailerPreview.stop();
        CompanionPresence.pause();
        super.onPause();
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        NativePerfOverlay.onKey(event);
        if (event.getAction() == KeyEvent.ACTION_DOWN) NativeSnowView.lastKey = android.os.SystemClock.uptimeMillis();
        if (NativeMenuView.swallowSelectUp && (event.getKeyCode() == KeyEvent.KEYCODE_DPAD_CENTER || event.getKeyCode() == KeyEvent.KEYCODE_ENTER || event.getKeyCode() == KeyEvent.KEYCODE_NUMPAD_ENTER || event.getKeyCode() == KeyEvent.KEYCODE_BUTTON_A)) {
            if (event.getAction() == KeyEvent.ACTION_DOWN) NativeMenuView.swallowSelectUp = false; // a new press
            else { NativeMenuView.swallowSelectUp = false; return true; }
        }
        if (WhereWasI.onKey(event)) return true; // open, it has the whole remote
        if (NativeTrailerPreview.onKey(event)) return true;
        int code = event.getKeyCode();
        // Play / Pause held, anywhere outside the player: "Where was I?" (with music on, the key belongs to the music)
        if (code == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE && event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 1
            && !PlayerBridge.get().isPlayerForeground()
            && (PlayerBridge.get().activity() == null || PlayerBridge.get().activity().nowPlayingChip() == null)) {
            WhereWasI.show(this);
            return true;
        }
        if (!PlayerBridge.get().isPlayerForeground() && NativeScreensaver.onKey(this, event)) return true;
        if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0 && !PlayerBridge.get().isPlayerForeground()) NativeNavSound.INSTANCE.key(code);
        if (event.getAction() == KeyEvent.ACTION_DOWN
            && (code == KeyEvent.KEYCODE_SEARCH || code == KeyEvent.KEYCODE_VOICE_ASSIST)
            && !PlayerBridge.get().isPlayerForeground()) {
            startVoiceSearch();
            return true;
        }
        // An open native dialog or menu gets the remote first: a dialog that is not focused never sees the D-pad.
        android.view.ViewGroup content = findViewById(android.R.id.content);
        if (content != null) {
            for (int i = content.getChildCount() - 1; i >= 0; i--) {
                android.view.View c = content.getChildAt(i);
                if (c instanceof NativeScreensaverView && c.getVisibility() == android.view.View.VISIBLE) {
                    // the screensaver sits over everything: any key must reach it
                    if (c.dispatchKeyEvent(event)) return true;
                    break;
                }
                if ((c instanceof NativeDialogView || c instanceof NativeMenuView || c instanceof NativeWhatsNewView || c instanceof NativeDuelView || c instanceof NativeDuelFilterView || c instanceof NativeLibrariesView || c instanceof NativeProfileView) && c.getVisibility() == android.view.View.VISIBLE) {
                    if (c.dispatchKeyEvent(event)) return true;
                    break;
                }
            }
        }
        // nothing focused (a hand-off between sections that nobody took): the press puts focus back instead of doing nothing
        if (!PlayerBridge.get().isPlayerForeground()) {
            if (NativeFocusGuard.onKey(this, event)) return true;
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
        } catch (Throwable ignored) { SpLog.swallowed(ignored); }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, @Nullable Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != VOICE_SEARCH_REQUEST || resultCode != Activity.RESULT_OK || data == null) return;
        java.util.ArrayList<String> results = data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
        if (results == null || results.isEmpty()) return;
        String query = results.get(0);
        if (query == null || query.trim().isEmpty()) return;
        NativeBoot.INSTANCE.link(this, "search", query.trim(), null);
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
