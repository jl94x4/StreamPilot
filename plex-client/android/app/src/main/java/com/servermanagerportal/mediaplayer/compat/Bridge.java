package com.servermanagerportal.mediaplayer.compat;

import android.view.View;


/**
 * Stands in for Capacitor's Bridge. There is no web page: [getWebView] is a transparent placeholder view in the
 * activity's layout, which the native hosts use only to find the container they add their own views to.
 */
public class Bridge {
    private final View anchor;

    public Bridge(View anchor) { this.anchor = anchor; }

    public View getWebView() { return anchor; }

    public void eval(String js, Object callback) { }
}
