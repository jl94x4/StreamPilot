package com.servermanagerportal.mediaplayer;

import androidx.annotation.Nullable;

import com.servermanagerportal.mediaplayer.compat.JSObject;

import java.lang.ref.WeakReference;

/**
 * Singleton glue between the native navigators and {@link PlayerActivity} (the page-side plugin is gone).
 */
public final class PlayerBridge {
    private static final PlayerBridge INSTANCE = new PlayerBridge();

    private WeakReference<PlayerActivity> activityRef = new WeakReference<>(null);
    private volatile boolean playerForeground;
    private volatile boolean pendingWebViewWake;

    private PlayerBridge() {}

    public static PlayerBridge get() {
        return INSTANCE;
    }

    public void attachActivity(PlayerActivity activity) {
        activityRef = new WeakReference<>(activity);
    }

    public void detachActivity(PlayerActivity activity) {
        PlayerActivity current = activityRef.get();
        if (current == activity) {
            activityRef = new WeakReference<>(null);
        }
    }

    @Nullable
    public PlayerActivity activity() {
        return activityRef.get();
    }

    public void setPlayerForeground(boolean foreground) {
        playerForeground = foreground;
        if (foreground) keepHostWebViewAlive();
    }

    public boolean isPlayerForeground() {
        return playerForeground;
    }

    public void keepHostWebViewAlive() {
        pendingWebViewWake = true;
    }

    public boolean consumePendingWebViewWake() {
        boolean pending = pendingWebViewWake;
        pendingWebViewWake = false;
        return pending;
    }

    public void emit(String event, JSObject data) {
        // No page listens any more.
    }

    public boolean updateSrc(String url, @Nullable String headersJson, long offsetMs) {
        PlayerActivity activity = activityRef.get();
        if (activity == null) return false;
        activity.runOnUiThread(() -> activity.applyUpdateSrc(url, headersJson, offsetMs));
        return true;
    }

    public boolean seekTo(long positionMs) {
        PlayerActivity activity = activityRef.get();
        if (activity == null) return false;
        activity.runOnUiThread(() -> activity.applySeek(positionMs));
        return true;
    }

    public boolean setSpeed(float speed) {
        PlayerActivity activity = activityRef.get();
        if (activity == null) return false;
        activity.runOnUiThread(() -> activity.applySpeed(speed));
        return true;
    }
}
