package com.servermanagerportal.mediaplayer.data

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/**
 * A change to what the signed-in user has done with one title. Only the fields that changed are set.
 * `viewOffsetMs` of 0 means "progress cleared".
 */
data class UserStatePatch(
    val watched: Boolean? = null,
    val viewOffsetMs: Long? = null,
    val viewedLeafCount: Int? = null,
    val watchlisted: Boolean? = null,
    val userRating: Int? = null,
)

/** The latest known user state of one title. Null means "not known yet". */
data class UserState(
    val watched: Boolean? = null,
    val viewOffsetMs: Long? = null,
    val viewedLeafCount: Int? = null,
    val watchlisted: Boolean? = null,
    val userRating: Int? = null,
) {
    fun apply(p: UserStatePatch) = UserState(
        watched = p.watched ?: watched,
        viewOffsetMs = p.viewOffsetMs ?: viewOffsetMs,
        viewedLeafCount = p.viewedLeafCount ?: viewedLeafCount,
        watchlisted = p.watchlisted ?: watchlisted,
        userRating = p.userRating ?: userRating,
    )
}

/**
 * Process-wide, in-memory user state per title (stage 0 of native-page-model-design.md). Writes and player progress publish into
 * it; screens will read it so a tick or progress bar is right after Back with no refetch. Nothing reads it yet. Not persisted.
 */
object ItemStore {
    fun interface Listener { fun onChanged(key: String, state: UserState, patch: UserStatePatch) }

    private val states = ConcurrentHashMap<String, UserState>()
    private val listeners = CopyOnWriteArrayList<Listener>()

    /** Keys are the Plex rating key; a server id is added when two servers could share one. */
    fun keyOf(ratingKey: String, serverId: String? = null): String {
        val k = ratingKey.replace(Regex("\\D"), "")
        return if (serverId.isNullOrEmpty()) k else "$serverId/$k"
    }

    fun get(key: String): UserState? = states[key]

    fun publish(key: String, patch: UserStatePatch): UserState? {
        if (key.isEmpty() || key == "/") return null
        val next = states.compute(key) { _, old -> (old ?: UserState()).apply(patch) }!!
        for (l in listeners) try { l.onChanged(key, next, patch) } catch (_: Exception) { /* a bad subscriber must not break a write */ }
        return next
    }

    fun subscribe(l: Listener) { listeners.add(l) }
    fun unsubscribe(l: Listener) { listeners.remove(l) }
    fun clear() { states.clear() }
}
