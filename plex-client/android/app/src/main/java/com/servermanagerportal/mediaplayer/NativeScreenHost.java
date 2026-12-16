package com.servermanagerportal.mediaplayer;

import android.app.Activity;
import android.content.Context;
import android.view.View;

/**
 * Base of the three native screen hosts (the TV Home host and the phone Home / Details hosts): the activity, and the
 * backdrop layer their screens are added beside. [MainActivity] creates each host and calls [attach], which calls [load].
 */
public abstract class NativeScreenHost {
    private Activity activity;
    private View backdrop;

    final void attach(Activity activity, View backdrop) {
        this.activity = activity;
        this.backdrop = backdrop;
        load();
    }

    public void load() { }

    protected void handleOnDestroy() { }

    final void destroy() { handleOnDestroy(); }

    public Context getContext() { return activity; }

    public Activity getActivity() { return activity; }

    /** The full-screen backdrop view: the hosts add their screens to its parent at its index, and it paints the page colour under them. */
    View backdrop() { return backdrop; }
}
