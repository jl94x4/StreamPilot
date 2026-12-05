package com.servermanagerportal.mediaplayer.owp

import org.json.JSONArray
import org.json.JSONObject

/** The viewer's Plex libraries as the room glue needs them. */
interface OwpLibrary {
    /** The viewer's library copy of a title (the `watch-together/resolve` route), or null. May throw. */
    fun resolveLocal(guids: List<String>, tmdbId: Long?, year: Int?, title: String?, mediaType: String): JSONObject?
    /** One item page (`{item, children}`); [core] asks for the light page. Throws when the item or server is not there. */
    fun page(ratingKey: String, serverId: String?, core: Boolean): JSONObject
}

/** Describing a title for a room and finding the viewer's copy of the room's title (a port of the glue in `owpRoom.ts`). */
object OwpRoomGlue {
    private const val MAX_DURATION_MS = 604_800_000L

    /** JS `Number(v)`: null and "" are 0, unparsable text is NaN. */
    internal fun num(v: Any?): Double = when (v) {
        null, JSONObject.NULL -> 0.0
        is Number -> v.toDouble()
        is Boolean -> if (v) 1.0 else 0.0
        is String -> v.trim().let { if (it.isEmpty()) 0.0 else it.toDoubleOrNull() ?: Double.NaN }
        else -> Double.NaN
    }

    /** `Number(o[k])`: an absent member is `undefined`, so NaN (a null one is 0). */
    private fun numOf(o: JSONObject?, k: String): Double = if (o == null || !o.has(k)) Double.NaN else num(o.get(k))

    private fun str(v: Any?): String = if (v == null || v == JSONObject.NULL) "" else if (v is Number && v.toDouble() == Math.floor(v.toDouble()) && Math.abs(v.toDouble()) < 1e15) v.toLong().toString() else v.toString()
    private fun field(o: JSONObject?, k: String): Any? = o?.let { if (it.has(k) && !it.isNull(k)) it.get(k) else null }
    private fun truthy(v: Any?) = when (v) { null, JSONObject.NULL -> false; is String -> v.isNotEmpty(); is Number -> v.toDouble() != 0.0 && !v.toDouble().isNaN(); is Boolean -> v; else -> true }
    private fun first(vararg v: Any?): Any? = v.firstOrNull { truthy(it) }
    private fun finitePositive(d: Double) = !d.isNaN() && !d.isInfinite() && d > 0

    private val DIRTY = Regex("[\\u0000-\\u001f\\u007f-\\u009f\\u061c\\u200e\\u200f\\u202a-\\u202e\\u2066-\\u2069]")
    private val SPACES = Regex("\\s+")

    /** Control and bidi characters become spaces, runs of white space one space, trimmed, cut to [max] UTF-16 units. */
    fun clean(text: Any?, max: Int = 200): String = str(text).replace(DIRTY, " ").replace(SPACES, " ").trim().take(max)

    fun idsOf(item: JSONObject?, plexGuid: Any? = null, hasPlexGuid: Boolean = false): JSONObject {
        val ids = JSONObject()
        if (item == null) return ids
        val external = field(item, "externalIds") as? JSONObject
        val imdb = str(field(external, "imdb")).removePrefix("imdb://").trim()
        if (Regex("tt\\d+").matches(imdb)) ids.put("imdb", imdb)
        val tmdb = num(first(field(external, "tmdb"), field(item, "tmdbId")))
        if (finitePositive(tmdb) && !tmdb.isInfinite()) ids.put("tmdb", Math.floor(tmdb).toLong().toString())
        val tvdb = str(field(external, "tvdb")).removePrefix("tvdb://").trim()
        if (Regex("\\d+").matches(tvdb)) ids.put("tvdb", tvdb)
        val guid = str(if (hasPlexGuid && plexGuid != null && plexGuid != JSONObject.NULL) plexGuid else field(item, "plexGuid")).trim()
        if (guid.startsWith("plex://")) ids.put("plex", guid)
        return ids
    }

    fun guidsOf(ids: JSONObject?): List<String> {
        val out = ArrayList<String>()
        if (ids == null) return out
        fun id(k: String): String? = if (ids.has(k) && ids.get(k) is String && ids.getString(k).isNotEmpty()) ids.getString(k) else null
        id("plex")?.let { out.add(it) }
        id("imdb")?.let { out.add("imdb://$it") }
        id("tmdb")?.let { out.add("tmdb://$it"); out.add("themoviedb://$it") }
        id("tvdb")?.let { out.add("tvdb://$it"); out.add("thetvdb://$it") }
        return out
    }

    /** How a title is described to a room, or null when it can't be (no length, or not a movie/episode/video). */
    fun describe(item: JSONObject, library: OwpLibrary): JSONObject? {
        val d = num(field(item, "durationMs")).let { if (it.isNaN()) 0.0 else it }
        val durationMs = Math.floor(d).toLong()
        if (durationMs < 1 || durationMs > MAX_DURATION_MS) return null
        val type = str(field(item, "type")).lowercase()
        val kind = if (type == "episode") "episode" else if (type == "movie") "movie" else "video"
        val title = clean(if (kind == "episode") first(field(item, "episodeTitle"), field(item, "title")) else field(item, "title")).ifEmpty { "Untitled" }
        val yearNum = num(field(item, "year"))
        val year = if (yearNum > 0) Math.floor(yearNum).toLong() else null
        if (kind != "episode") {
            val m = JSONObject().put("kind", kind).put("title", title)
            if (kind == "movie" && year != null) m.put("year", year)
            if (kind == "movie") m.put("ids", idsOf(item))
            return m.put("durationMs", durationMs)
        }
        var showItem: JSONObject? = null
        val showKey = str(field(item, "grandparentRatingKey")).trim()
        if (showKey.isNotEmpty()) {
            showItem = try { library.page(showKey, str(field(item, "serverId")).ifEmpty { null }, true).optJSONObject("item") } catch (e: Exception) { null }
        }
        val showTitle = clean(first(field(showItem, "title"), field(item, "showTitle"))).ifEmpty { "Unknown show" }
        val showYearNum = num(field(showItem, "year"))
        val series = JSONObject().put("title", showTitle)
        if (showYearNum > 0) series.put("year", Math.floor(showYearNum).toLong())
        val showGuid = field(item, "showPlexGuid").let { if (truthy(it)) it else field(showItem, "plexGuid") }
        series.put("ids", idsOf(showItem, showGuid, true))
        val m = JSONObject().put("kind", "episode").put("title", title).put("series", series)
        val season = numOf(item, "parentIndex"); val episode = numOf(item, "index")
        if (!season.isNaN() && !season.isInfinite() && season >= 0) m.put("season", Math.floor(season).toLong())
        if (!episode.isNaN() && !episode.isInfinite() && episode >= 0) m.put("episode", Math.floor(episode).toLong())
        return m.put("durationMs", durationMs)
    }

    private fun usable(item: JSONObject?): Boolean {
        if (item == null || !truthy(field(item, "ratingKey"))) return false
        val type = field(item, "type")
        return truthy(field(item, "canPlay")) || type == "movie" || type == "episode" || type == "video"
    }

    private fun candidateOf(item: JSONObject): Candidate {
        val d = num(field(item, "durationMs"))
        return Candidate(durationMs = if (d > 0) Math.floor(d) else null, tag = item, id = "${str(field(item, "serverId"))}:${str(field(item, "ratingKey"))}")
    }

    private fun children(page: JSONObject): List<JSONObject> = (page.optJSONArray("children") ?: JSONArray()).let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } }

    /** The viewer's copy of the room's title, as candidates (none on any failure). Blocking: call it off the main thread. */
    fun candidates(media: JSONObject, library: OwpLibrary): List<Candidate> {
        try {
            if (media.optString("kind") == "episode") {
                val series = media.optJSONObject("series")
                if (series == null || !media.has("season") || media.isNull("season") || !media.has("episode") || media.isNull("episode")) return emptyList()
                val sids = series.optJSONObject("ids")
                val tmdb = if (sids != null && truthy(field(sids, "tmdb"))) num(field(sids, "tmdb")) else null
                val found = library.resolveLocal(
                    guidsOf(sids), tmdb?.takeIf { !it.isNaN() }?.toLong(), if (series.has("year") && !series.isNull("year")) num(series.get("year")).toInt() else null,
                    series.optString("title"), "show")
                val show = found ?: return emptyList()
                if (!truthy(field(show, "ratingKey"))) return emptyList()
                val showServer = str(field(show, "serverId")).ifEmpty { null }
                val showPage = library.page(str(field(show, "ratingKey")), showServer, false)
                val seasonNo = num(media.get("season"))
                val season = children(showPage).firstOrNull { numOf(it, "index") == seasonNo }
                if (season == null || !truthy(field(season, "ratingKey"))) return emptyList()
                val seasonPage = library.page(str(field(season, "ratingKey")), showServer ?: str(field(season, "serverId")).ifEmpty { null }, false)
                val episodeNo = num(media.get("episode"))
                val episode = children(seasonPage).firstOrNull { numOf(it, "index") == episodeNo }
                return if (usable(episode)) listOf(candidateOf(episode!!)) else emptyList()
            }
            val ids = media.optJSONObject("ids")
            val tmdb = if (ids != null && truthy(field(ids, "tmdb"))) num(field(ids, "tmdb")) else null
            val type = if (media.optString("kind") == "movie") "movie" else "video"
            val found = library.resolveLocal(
                guidsOf(ids), tmdb?.takeIf { !it.isNaN() }?.toLong(), if (media.has("year") && !media.isNull("year")) num(media.get("year")).toInt() else null,
                media.optString("title"), type)
            return if (usable(found)) listOf(candidateOf(found!!)) else emptyList()
        } catch (e: Exception) {
            return emptyList()
        }
    }
}

/** [OwpResolver] over the viewer's libraries. [executor] runs the lookup (a thread by default; tests run it inline). */
class OwpLibraryResolver(
    private val library: OwpLibrary,
    private val executor: (() -> Unit) -> Unit = { work -> Thread(work, "owp-resolve").apply { isDaemon = true; start() } },
) : OwpResolver {
    override fun resolve(media: JSONObject, signal: OwpSignal, done: (List<Candidate>?, Throwable?) -> Unit) {
        executor {
            val found = OwpRoomGlue.candidates(media, library)
            if (!signal.aborted) done(found, null)
        }
    }
}
