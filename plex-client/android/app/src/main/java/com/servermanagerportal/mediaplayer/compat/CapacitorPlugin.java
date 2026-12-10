package com.servermanagerportal.mediaplayer.compat;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;

/** Marker kept from Capacitor (the name is no longer looked up by anything). */
@Retention(RetentionPolicy.RUNTIME)
public @interface CapacitorPlugin {
    String name() default "";
}
