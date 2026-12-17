package com.servermanagerportal.mediaplayer.data.iptv

import com.servermanagerportal.mediaplayer.data.KeyValueWriter

/**
 * Developer mode: unlocked by pressing Settings > Logs > Build number five times (each press within [WINDOW_MS] of the last,
 * like Android's own). It only gates hidden features (the IPTV section); nothing else reads it.
 */
class DevMode(private val store: KeyValueWriter, private val clock: () -> Long = System::currentTimeMillis) {
    companion object {
        const val KEY = "iptv.devMode"
        const val PRESSES = 5
        const val WINDOW_MS = 3000L
    }

    sealed class Result {
        object AlreadyOn : Result()
        object Unlocked : Result()
        /** Presses left to unlock; only worth telling the user from the second press on. */
        data class Counting(val left: Int, val announce: Boolean) : Result()
    }

    private var count = 0
    private var last = 0L

    fun enabled(): Boolean = store.get(KEY) == "1"

    fun set(on: Boolean) {
        if (on) store.put(KEY, "1") else store.remove(KEY)
        count = 0
    }

    fun press(): Result {
        if (enabled()) return Result.AlreadyOn
        val t = clock()
        count = if (count > 0 && t - last <= WINDOW_MS) count + 1 else 1
        last = t
        if (count >= PRESSES) { set(true); return Result.Unlocked }
        return Result.Counting(PRESSES - count, count >= 2)
    }
}
