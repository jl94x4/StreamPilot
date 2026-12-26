package com.servermanagerportal.mediaplayer.data

import org.json.JSONArray
import org.json.JSONObject

/**
 * What played on this TV in the last 24 hours, for "Where was I?": someone who fell asleep while episodes ran on
 * needs to see which ones they actually used the remote in. Kept on the device only, one list per profile.
 */
object PlayLog {
    const val KEEP_MS = 24L * 60 * 60 * 1000
    private const val LIMIT = 30
    private const val KEY = "plexClient.playLog-v1"

    /** [usedAt] / [usedPositionMs]: the last time the remote was used while this played; 0 = it ran on its own. */
    data class Entry(
        val ratingKey: String, val serverId: String, val show: String, val title: String, val code: String,
        val positionMs: Long, val playedAt: Long, val usedAt: Long = 0L, val usedPositionMs: Long = 0L,
    )

    /** [entry] merged into [list]: newest played first, nothing older than a day, a remote use is never forgotten. */
    fun record(list: List<Entry>, entry: Entry, now: Long): List<Entry> {
        val old = list.firstOrNull { it.ratingKey == entry.ratingKey && it.serverId == entry.serverId }
        val kept = if (entry.usedAt == 0L && old != null) entry.copy(usedAt = old.usedAt, usedPositionMs = old.usedPositionMs) else entry
        return (listOf(kept) + list.filter { it !== old }).filter { now - it.playedAt < KEEP_MS }.take(LIMIT)
    }

    /** The one the remote was used in most recently: "you were here". */
    fun lastUsed(list: List<Entry>): Entry? = list.filter { it.usedAt > 0 }.maxByOrNull { it.usedAt }

    private fun key(store: KeyValueStore) = KEY + ":" + (store.get(MirroredPlexState.KEY_HOME_USER) ?: "")

    fun read(store: KeyValueStore, now: Long = System.currentTimeMillis()): List<Entry> = try {
        val rows = JSONArray(store.get(key(store)) ?: "[]")
        (0 until rows.length()).map { rows.getJSONObject(it) }.map { o ->
            Entry(o.getString("key"), o.optString("server"), o.optString("show"), o.optString("title"), o.optString("code"),
                o.optLong("pos"), o.optLong("at"), o.optLong("usedAt"), o.optLong("usedPos"))
        }.filter { now - it.playedAt < KEEP_MS }
    } catch (_: Exception) { emptyList() }

    fun save(store: KeyValueWriter, entry: Entry, now: Long = System.currentTimeMillis()) {
        val rows = record(read(store, now), entry, now).map { e ->
            JSONObject().put("key", e.ratingKey).put("server", e.serverId).put("show", e.show).put("title", e.title).put("code", e.code)
                .put("pos", e.positionMs).put("at", e.playedAt).put("usedAt", e.usedAt).put("usedPos", e.usedPositionMs)
        }
        store.put(key(store), JSONArray(rows).toString())
    }
}
