package com.servermanagerportal.mediaplayer.data

import org.json.JSONObject

/**
 * One answer kept for [ttlMs] and shared: callers that ask while it is being worked out wait for the same answer
 * instead of repeating the work (the Watchlist takes seconds to build and the page and the native grid both want it).
 * Callers get their own copy. A failure is not kept.
 */
class Memo(private val ttlMs: Long = 45_000L, private val now: () -> Long = System::currentTimeMillis) {
    private var key = ""
    private var at = 0L
    private var data: String? = null

    @Synchronized fun get(forKey: String, build: () -> JSONObject): JSONObject {
        val kept = data
        if (kept != null && key == forKey && now() - at <= ttlMs) return JSONObject(kept)
        val fresh = build()
        key = forKey
        at = now()
        data = fresh.toString()
        return JSONObject(data!!)
    }

    @Synchronized fun clear() { data = null }
}
