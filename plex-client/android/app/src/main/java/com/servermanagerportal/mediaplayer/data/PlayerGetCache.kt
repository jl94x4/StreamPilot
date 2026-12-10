package com.servermanagerportal.mediaplayer.data

import org.json.JSONObject

/**
 * The 45 second cache the JS client keeps in front of a few GET routes (`/home` without `full=1`, `/home-hero`,
 * `/libraries`, a library's `/studios`), at most 40 entries, oldest dropped first. Any write whose path mentions
 * watched, timeline, home-hero-config or servers empties it. Answers are copied in and out so callers cannot change them.
 */
class PlayerGetCache(private val now: () -> Long = System::currentTimeMillis) {
    private class Row(val at: Long, val data: String)

    private val rows = LinkedHashMap<String, Row>()

    fun cacheable(path: String, method: String, query: Map<String, String>): Boolean {
        if (!method.equals("GET", true)) return false
        val rest = path.removePrefix("/api/media-player")
        return (rest == "/home" && query["full"] != "1") || rest == "/home-hero" || rest == "/libraries" ||
            Regex("^/libraries/[^/]+/studios$").matches(rest)
    }

    /** True when a write at [path] must empty the cache. */
    fun clears(path: String, method: String) = !method.equals("GET", true) &&
        listOf("watched", "timeline", "home-hero-config", "servers").any { path.contains(it) }

    @Synchronized fun clear() = rows.clear()

    @Synchronized fun read(key: String): JSONObject? {
        val row = rows[key] ?: return null
        if (now() - row.at > TTL_MS) { rows.remove(key); return null }
        return JSONObject(row.data)
    }

    @Synchronized fun write(key: String, data: JSONObject) {
        rows.remove(key)
        rows[key] = Row(now(), data.toString())
        if (rows.size > MAX_ROWS) rows.remove(rows.keys.first())
    }

    companion object {
        const val TTL_MS = 45_000L
        const val MAX_ROWS = 40
        fun key(path: String, rawQuery: String) = "$path?${rawQuery.removePrefix("?")}"
    }
}
