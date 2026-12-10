package com.servermanagerportal.mediaplayer.data

import com.servermanagerportal.mediaplayer.PlayerLauncher
import org.json.JSONObject
import java.util.Random

/**
 * Page model stage 3b: the play queues of `lib/media-player/index.js` (`collectPlayableQueue`, `/queue/shuffle`, `/queue/from`) and of
 * `playerUtils.ts` (`sliceQueueToNextUnwatched`, `sliceQueueUnwatchedFromHere`, `filterQueueUnwatched`, `shufflePlayerItems`) in Kotlin.
 * Rows are mapped player items (the shape `PlexItemMapper.mapItem` returns). The slicing is pure; [collect] reads through a [Source].
 */
object PlayQueue {
    /** What [collect] needs from Plex: one mapped title, and the mapped children of a key (`leaves` = every leaf below it). */
    interface Source {
        fun item(key: String): JSONObject?
        fun children(key: String, leaves: Boolean = false): List<JSONObject>
    }

    private val playable = setOf("movie", "episode", "clip", "trailer", "track")

    private fun s(o: JSONObject, k: String) = o.optString(k, "")

    /** `isPlayerItemWatched`: watched, or a show / season whose leaves are all viewed. */
    fun isWatched(row: JSONObject): Boolean {
        if (row.optBoolean("watched", false)) return true
        val leaves = row.optDouble("leafCount", 0.0).takeIf { !it.isNaN() } ?: 0.0
        val viewed = row.optDouble("viewedLeafCount", 0.0).takeIf { !it.isNaN() } ?: 0.0
        return (s(row, "type") == "show" || s(row, "type") == "season") && leaves > 0 && viewed >= leaves
    }

    /** `shouldOfferResume(row)`: a started, unwatched title that is neither at the very start nor nearly done. */
    fun inProgress(row: JSONObject): Boolean =
        PlayerLauncher.shouldOfferResume(row.optLong("viewOffsetMs", 0L), row.optLong("durationMs", 0L), row.optBoolean("watched", false))

    private fun keep(row: JSONObject) = inProgress(row) || !isWatched(row)

    /** `sliceQueueToNextUnwatched`: start at the first unwatched or in-progress row. */
    fun fromNextUnwatched(rows: List<JSONObject>): List<JSONObject> {
        val i = rows.indexOfFirst { keep(it) }
        return if (i <= 0) rows else rows.drop(i)
    }

    /** `sliceQueueUnwatchedFromHere`: the first row stays, later watched rows go. */
    fun unwatchedFromHere(rows: List<JSONObject>): List<JSONObject> =
        if (rows.size <= 1) rows else listOf(rows.first()) + rows.drop(1).filter { keep(it) }

    /** `filterQueueUnwatched`. */
    fun unwatchedOnly(rows: List<JSONObject>): List<JSONObject> = rows.filter { keep(it) }

    /** Fisher-Yates over a copy, same walk as `shuffleQueueItems` / `shufflePlayerItems`. */
    fun shuffled(rows: List<JSONObject>, random: Random = Random()): List<JSONObject> {
        val copy = rows.toMutableList()
        for (i in copy.size - 1 downTo 1) {
            val j = random.nextInt(i + 1)
            val t = copy[i]; copy[i] = copy[j]; copy[j] = t
        }
        return copy
    }

    /** `collectPlayableQueue`: the playable leaves under [key] (a film is itself; an album, season or playlist its children; a show every season's episodes). */
    fun collect(source: Source, key: String, seed: JSONObject? = null): List<JSONObject> {
        val item = seed ?: source.item(key) ?: return emptyList()
        fun only(rows: List<JSONObject>) = rows.filter { s(it, "type") in playable }
        return when (s(item, "type")) {
            "movie", "episode", "clip", "trailer", "track" -> only(listOf(item))
            "album" -> only(source.children(key))
            "artist" -> only(source.children(key, true))
            "season" -> only(source.children(key))
            "show" -> only(source.children(key).filter { s(it, "type") == "season" }.flatMap { source.children(s(it, "ratingKey")) })
            else -> only(source.children(key))
        }
    }

    /** `/queue/shuffle/:key`. */
    fun shuffleQueue(source: Source, key: String, random: Random = Random()): List<JSONObject> = shuffled(collect(source, key), random)

    /**
     * `/queue/from/:key`: the queue from [key] on. An episode is queued from its show (so a finale runs into the next season), a track from its
     * album, anything else from itself; a key that is not in the list returns the whole list.
     */
    fun queueFrom(source: Source, key: String): List<JSONObject> {
        val seed = source.item(key)
        val type = seed?.let { s(it, "type") }.orEmpty()
        val parent = when (type) {
            "track" -> s(seed!!, "parentRatingKey")
            "episode" -> s(seed!!, "grandparentRatingKey").ifEmpty { s(seed, "parentRatingKey") }
            else -> key
        }
        val sourceKey = parent.ifEmpty { key }
        val rows = collect(source, sourceKey, if (type == "track" || type == "episode") null else seed)
        val at = rows.indexOfFirst { s(it, "ratingKey") == key }
        return if (at >= 0) rows.drop(at) else rows
    }

    /** The slicing the page applies after fetching a queue for Play on a show / season, Shuffle unwatched and Play unwatched from here. */
    fun forPlay(rows: List<JSONObject>, shuffle: Boolean, shuffleUnwatched: Boolean, playUnwatchedFromHere: Boolean, playFromHere: Boolean, itemType: String, random: Random = Random()): List<JSONObject> {
        var out = rows
        if (shuffleUnwatched) {
            out = shuffled(unwatchedOnly(out), random)
        } else if (!shuffle && (itemType == "show" || itemType == "season") && !playFromHere && !playUnwatchedFromHere) {
            out = fromNextUnwatched(out)
        }
        if (!shuffle && !shuffleUnwatched && playUnwatchedFromHere) out = unwatchedFromHere(out)
        return out
    }
}
