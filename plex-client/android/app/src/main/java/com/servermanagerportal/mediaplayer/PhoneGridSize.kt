package com.servermanagerportal.mediaplayer

import android.content.Context
import com.servermanagerportal.mediaplayer.data.CapacitorPrefs

/** The phone's poster size (the web's `discoveryGridSize.phone.v3`, 4.5 to 18, bigger = larger posters): how many posters a grid row holds. */
object PhoneGridSize {
    private const val KEY = "discoveryGridSize.phone.v3"
    const val MIN = 4.5
    const val MAX = 18.0
    const val DEFAULT = 8.25

    fun scale(c: Context): Double = CapacitorPrefs(c).get(KEY)?.toDoubleOrNull()?.coerceIn(MIN, MAX) ?: DEFAULT

    fun save(c: Context, scale: Double) { CapacitorPrefs(c).put(KEY, scale.toString()) }

    /** Posters per row for the saved size, or 0 when none was chosen (the grid picks its own from the width). */
    @JvmStatic
    fun columns(c: Context): Int {
        val raw = CapacitorPrefs(c).get(KEY)?.toDoubleOrNull() ?: return 0
        return Math.round(24.75 / raw.coerceIn(MIN, MAX)).toInt().coerceIn(2, 6)
    }
}
