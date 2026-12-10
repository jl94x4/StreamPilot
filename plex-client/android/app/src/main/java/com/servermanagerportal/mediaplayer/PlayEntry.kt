package com.servermanagerportal.mediaplayer

import android.content.Context
import android.content.Intent
import com.servermanagerportal.mediaplayer.data.CapacitorPrefs
import com.servermanagerportal.mediaplayer.data.Js
import com.servermanagerportal.mediaplayer.data.NativeSettings
import com.servermanagerportal.mediaplayer.data.PlayQueue
import com.servermanagerportal.mediaplayer.data.PlayerMemory
import com.servermanagerportal.mediaplayer.data.NativeUserData
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

/**
 * The whole play entry with no page: what the web's `playItem` + `startPlayback` decided (queue for a show / season / album,
 * shuffle and play-from-here slices, the resume and version questions, cinema trailers) ending in a `PlayerLauncher` intent.
 * Called by `PlexClient.playEntry` (any web screen that still has a Play button) and shaped so the navigators can use the same pieces.
 */
object PlayEntry {
    enum class Result { STARTED, CANCELLED, WEB }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    private fun isTrailer(row: JSONObject): Boolean {
        val extra = Js.str(row.opt("extraType")).lowercase()
        val sub = Js.str(row.opt("extraSubtype")).lowercase()
        return extra == "1" || extra == "trailer" || sub.contains("trailer")
    }

    /** What to do with a request, blocking (off the UI thread). Returns the intent to start, or why not. */
    class Plan(val result: Result, val intent: Intent? = null, val swapKey: String? = null, val swapQueue: List<String>? = null)

    @JvmStatic
    fun plan(context: Context, item: JSONObject, opts: JSONObject, musicRunning: Boolean): Plan {
        val type = item.optString("type")
        val key = Js.str(item.opt("ratingKey"))
        val serverId = Js.str(item.opt("serverId")).ifEmpty { null }
        // Left to the page: a playlist opens its page, Live TV tunes through `playLive`, Watch Together and a download play from the page's own session.
        if (key.isEmpty() || type == "playlist" || type == "liveAiring" || item.has("liveChannelId") && !item.isNull("liveChannelId")
            || opts.optBoolean("watchTogether") || opts.optBoolean("offlineLocal")) return Plan(Result.WEB)
        val routes = NativeItemExtras.routes(context)
        val q = if (serverId == null) "" else "server=" + enc(serverId)
        val settings = NativeSettings(CapacitorPrefs(context)).player()
        val shuffle = opts.optBoolean("shuffle"); val shuffleUnwatched = opts.optBoolean("shuffleUnwatched")
        val fromHere = opts.optBoolean("playFromHere"); val unwatchedFromHere = opts.optBoolean("playUnwatchedFromHere")
        var skipResume = opts.optBoolean("skipResume")
        var offset: Long? = if (opts.has("offsetMs") && !opts.isNull("offsetMs")) opts.optLong("offsetMs") else null
        var target = key
        var targetItem: JSONObject? = item
        var queue: List<String>? = null
        val given = opts.optJSONArray("queue")
        if (given != null && given.length() > 0) {
            val keys = (0 until given.length()).mapNotNull { i -> given.opt(i).let { v -> if (v is JSONObject) Js.str(v.opt("ratingKey")) else Js.str(v) } }.filter { it.isNotEmpty() }
            if (keys.isEmpty()) return Plan(Result.CANCELLED)
            queue = keys; target = keys[0]; targetItem = null
        } else if (shuffle || shuffleUnwatched || fromHere || unwatchedFromHere || type in setOf("show", "season", "album", "artist", "track")) {
            val path = if (shuffle && !shuffleUnwatched) "/api/media-player/queue/shuffle/${enc(key)}" else "/api/media-player/queue/from/${enc(key)}"
            val rows = routes.handle(path, "GET", q, JSONObject(), setOf("all"))?.optJSONArray("items")
            val list = (0 until (rows?.length() ?: 0)).mapNotNull { rows!!.optJSONObject(it) }.filter { Js.str(it.opt("ratingKey")).isNotEmpty() }
            val sliced = PlayQueue.forPlay(list, shuffle, shuffleUnwatched, unwatchedFromHere, fromHere, type)
            if (sliced.isEmpty()) return Plan(Result.CANCELLED)
            queue = sliced.map { Js.str(it.opt("ratingKey")) }; target = queue[0]; targetItem = sliced[0]
            if (shuffle || shuffleUnwatched || unwatchedFromHere) { skipResume = true; offset = 0L }
        }
        // A song while a native song is already playing (even minimised): swap to it inside that player.
        if (musicRunning && (targetItem?.optString("type") == "track" || type == "track")) return Plan(Result.STARTED, null, target, queue)
        val memory = PlayerMemory(CapacitorPrefs(context), NativeUserData.dataPrefix())
        val inner = PlayPrompts.chooser(context)
        var closed = false // the person closed a question: that is a "no", not "cannot play natively"
        val chooser = object : PlayerLauncher.Chooser {
            override fun resume(title: String, offsetMs: Long, durationMs: Long) = inner.resume(title, offsetMs, durationMs)
            override fun version(title: String, labels: List<String>) = inner.version(title, labels)
            override fun resumeItem(item: JSONObject?, offsetMs: Long, durationMs: Long) = inner.resumeItem(item, offsetMs, durationMs).also { if (it < 0) closed = true }
            override fun versionItem(item: JSONObject?, versions: JSONArray, current: Int?) = inner.versionItem(item, versions, current).also { if (it < 0) closed = true }
        }
        // "Play version…": always asks, whatever was remembered.
        var pick: PlayerLauncher.Picks? = if (opts.has("mediaIndex") && !opts.isNull("mediaIndex")) PlayerLauncher.Picks(opts.optInt("mediaIndex"), nz(opts, "audioStreamId"), nz(opts, "subtitleStreamId")) else null
        val versions = item.optJSONArray("versions")
        if (opts.optBoolean("pickVersion") && target == key && versions != null && versions.length() > 1 && type in setOf("movie", "episode")) {
            val current = memory.readVersionChoice(key, type, Js.str(item.opt("grandparentRatingKey")), versions.length())
            val picked = chooser.versionItem(item, versions, current)
            if (picked < 0) return Plan(Result.CANCELLED)
            pick = PlayerLauncher.Picks(picked, nz(opts, "audioStreamId"), nz(opts, "subtitleStreamId"))
        } else if (pick == null && (opts.has("audioStreamId") || opts.has("subtitleStreamId"))) {
            pick = PlayerLauncher.Picks(null, nz(opts, "audioStreamId"), nz(opts, "subtitleStreamId"))
        }
        // Cinema trailers: a film from the start, when no resume question is coming.
        val offered = !skipResume && !settings.optBoolean("skipResumePrompt", false) && targetItem != null &&
            PlayerLauncher.shouldOfferResume(offset ?: Js.number(targetItem.opt("viewOffsetMs")).let { if (it.isNaN()) 0L else it.toLong() }, Js.number(targetItem.opt("durationMs")).let { if (it.isNaN()) 0L else it.toLong() }, targetItem.optBoolean("watched"))
        val trailerCount = Math.min(5, Math.max(0, settings.optInt("cinemaTrailerCount", 0)))
        if (trailerCount > 0 && queue == null && type == "movie" && (offset ?: 0L) <= 0L && !offered && !isTrailer(item) && !opts.optBoolean("fromAutoplay")) {
            val extras = routes.handle("/api/media-player/item/${enc(key)}/more", "GET", q, JSONObject(), setOf("all"))?.optJSONArray("extras")
            val trailers = (0 until (extras?.length() ?: 0)).mapNotNull { extras!!.optJSONObject(it) }.filter { isTrailer(it) && Js.str(it.opt("ratingKey")).isNotEmpty() }.take(trailerCount)
            if (trailers.isNotEmpty()) {
                queue = trailers.map { Js.str(it.opt("ratingKey")) } + key
                target = queue[0]; skipResume = true; offset = 0L; pick = null
            }
        }
        val intent = PlayerLauncher.intent(context, target, serverId, offset, chooser, true, !skipResume, queue, pick)
            ?: return Plan(if (closed) Result.CANCELLED else Result.WEB)
        return Plan(Result.STARTED, intent)
    }

    private fun nz(o: JSONObject, k: String): String? = if (o.has(k) && !o.isNull(k)) Js.str(o.opt(k)).let { v -> if (k == "subtitleStreamId") (v.filter { it.isDigit() }.ifEmpty { "0" }) else v.ifEmpty { null } } else null

    @JvmStatic
    fun json(items: JSONArray?): List<String> = (0 until (items?.length() ?: 0)).map { Js.str(items!!.opt(it)) }
}
