package com.servermanagerportal.mediaplayer.compat;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;

/**
 * What is left of Capacitor's Plugin base class: the native screen hosts (NativeHomePlugin, the phone Home and
 * Details hosts) keep their activity / context accessors and their `load()` hook; the page-facing parts are inert.
 * The activity creates each host and calls [attach], which calls [load].
 */
public class Plugin {
    private Activity activity;
    private Bridge bridge;

    public final void attach(Activity activity, Bridge bridge) {
        this.activity = activity;
        this.bridge = bridge;
        load();
    }

    public void load() { }

    protected void handleOnDestroy() { }

    public final void destroy() { handleOnDestroy(); }

    public Context getContext() { return activity; }

    public Activity getActivity() { return activity; }

    public Bridge getBridge() { return bridge; }

    protected void notifyListeners(String event, JSObject data) { }

    protected void notifyListeners(String event, JSObject data, boolean retain) { }

    protected void startActivityForResult(PluginCall call, Intent intent, String callbackName) {
        call.reject("not supported without a page");
    }
}
