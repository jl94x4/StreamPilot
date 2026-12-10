package com.servermanagerportal.mediaplayer.compat;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;

/** Marker kept from Capacitor so the old plugin methods read the same; nothing calls them by name any more. */
@Retention(RetentionPolicy.RUNTIME)
public @interface PluginMethod {
    String returnType() default "promise";
}
