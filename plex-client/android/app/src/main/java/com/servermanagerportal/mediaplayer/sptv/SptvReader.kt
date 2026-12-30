package com.servermanagerportal.mediaplayer.sptv

import com.servermanagerportal.mediaplayer.data.PlexClient
import com.servermanagerportal.mediaplayer.data.PlexServer
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

/** How the reader asks a Plex server for a path: JSON back, or null when the server did not answer. */
interface SptvPlexApi {
    fun get(serverId: String, pathAndQuery: String): JSONObject?
}

/** The real thing: the app's own Plex client (tokens, headers and the server-protection rules of [com.servermanagerportal.mediaplayer.data.PlexRequests] included). */
class PlexSptvApi(private val client: PlexClient, private val servers: () -> List<PlexServer>) : SptvPlexApi {
    override fun get(serverId: String, pathAndQuery: String): JSONObject? {
        val server = servers().firstOrNull { it.id == serverId } ?: return null
        return try { client.pms(pathAndQuery, server, 12000) } catch (_: Exception) { null }
    }
}

/** Turns Plex answers into [Item]s. Pure, so it is tested on JSON of the shape Plex sends. */
object SptvParse {
    private fun metadata(data: JSONObject?): List<JSONObject> {
        val a = (data?.optJSONObject("MediaContainer") ?: data)?.optJSONArray("Metadata") ?: return emptyList()
        return (0 until a.length()).mapNotNull { a.optJSONObject(it) }
    }

    fun total(data: JSONObject?): Int = (data?.optJSONObject("MediaContainer") ?: data)?.let { it.optInt("totalSize", it.optInt("size", 0)) } ?: 0
    fun size(data: JSONObject?): Int = metadata(data).size

    private fun base(m: JSONObject, serverId: String, show: String, season: Int, episode: Int) = Item(
        key = m.optString("ratingKey"), serverId = serverId, title = m.optString("title"), showTitle = show, season = season, episode = episode,
        durationMs = m.optLong("duration"), addedAtMs = m.optLong("addedAt") * 1000L, watched = m.optInt("viewCount", 0) > 0,
        released = m.optString("originallyAvailableAt").ifEmpty { m.optInt("year", 0).takeIf { it > 0 }?.let { "$it-01-01" } ?: "" },
        rating = if (m.has("audienceRating")) m.optDouble("audienceRating", 0.0) else m.optDouble("rating", 0.0),
        // an episode shows its show's poster and background (its own still is a frame of the episode)
        thumb = m.optString("grandparentThumb").ifEmpty { m.optString("thumb") }, art = m.optString("grandparentArt").ifEmpty { m.optString("art") },
    )

    /** A show's episodes in season and episode order; specials (season 0) and entries with no length or key are left out. */
    fun episodes(data: JSONObject?, serverId: String): List<Item> = metadata(data)
        .filter { it.optString("type") == "episode" && it.optInt("parentIndex", 0) >= 1 && it.optLong("duration") > 0 && it.optString("ratingKey").isNotEmpty() }
        .map { base(it, serverId, it.optString("grandparentTitle"), it.optInt("parentIndex"), it.optInt("index")) }
        .sortedWith(compareBy<Item> { it.season }.thenBy { it.episode }.thenBy { it.key })

    /** A pool of films (a section list, a collection or a playlist); a playlist or collection may hold other types, which are skipped. */
    fun movies(data: JSONObject?, serverId: String): List<Item> = metadata(data)
        .filter { it.optString("type") == "movie" && it.optLong("duration") > 0 && it.optString("ratingKey").isNotEmpty() }
        .map { base(it, serverId, it.optString("title"), 0, 0) }

    /** A playlist's titles in the playlist's own order: films and episodes (an episode keeps its show and numbers); other things are skipped. */
    fun playlist(data: JSONObject?, serverId: String): List<Item> = metadata(data).mapNotNull {
        when {
            it.optLong("duration") <= 0 || it.optString("ratingKey").isEmpty() -> null
            it.optString("type") == "movie" -> base(it, serverId, it.optString("title"), 0, 0)
            it.optString("type") == "episode" -> base(it, serverId, it.optString("grandparentTitle"), maxOf(1, it.optInt("parentIndex", 1)), it.optInt("index"))
            else -> null
        }
    }

    /** Trailers and clips attached to a title. */
    fun extras(data: JSONObject?, serverId: String): List<Item> = metadata(data)
        .filter { (it.optString("type") == "clip" || it.optString("type") == "trailer") && it.optLong("duration") > 0 && it.optString("ratingKey").isNotEmpty() }
        .map { base(it, serverId, it.optString("title"), 0, 0) }

    /** The shows in a list of titles, as sources ready to become tracks. */
    fun shows(data: JSONObject?, serverId: String): List<SourceRef> = metadata(data)
        .filter { it.optString("type") == "show" && it.optString("ratingKey").isNotEmpty() }
        .map { SourceRef(SourceKind.SHOW, serverId, it.optString("ratingKey"), it.optString("title"), thumb = it.optString("thumb")) }

    /** Keys of the movie libraries on a server. */
    fun movieSections(data: JSONObject?): List<String> {
        val a = (data?.optJSONObject("MediaContainer") ?: data)?.optJSONArray("Directory") ?: return emptyList()
        return (0 until a.length()).mapNotNull { a.optJSONObject(it) }.filter { it.optString("type") == "movie" }.map { it.optString("key") }
    }

    fun keys(data: JSONObject?): List<String> = metadata(data).map { it.optString("ratingKey") }.filter { it.isNotEmpty() }
}

/**
 * Reads what SPTV needs from Plex, in few and small requests: a show's episodes through `allLeaves` (the metadata path, never a section-wide
 * episode list, which has crashed the server), a section list with the filters the owner chose, a collection's or playlist's children, and
 * a title's extras. Pages of [PAGE] with a pause between requests, and a hard ceiling per read. A read that fails part way returns null,
 * never a half list.
 */
class SptvReader(private val api: SptvPlexApi, private val random: java.util.Random = java.util.Random(), private val pause: () -> Unit = { Thread.sleep(150) }) {
    companion object {
        const val PAGE = 80
        const val EPISODE_PAGE = 500
        const val MAX_POOL = 800
        const val MAX_EPISODES = 3000
        private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
    }

    private fun <T> paged(page: Int, cap: Int, path: (Int) -> String, serverId: String, preloaded: JSONObject? = null, parse: (JSONObject?) -> List<T>): List<T>? {
        val out = ArrayList<T>()
        var start = 0
        while (start < cap) {
            if (start > 0) pause()
            val data = (if (start == 0) preloaded else null) ?: api.get(serverId, path(start)) ?: return null
            out.addAll(parse(data))
            val got = SptvParse.size(data)
            val total = SptvParse.total(data)
            start += got
            if (got == 0 || got < page || (total > 0 && start >= total)) break
        }
        return out
    }

    /**
     * Like [paged], but a list longer than [cap] is sampled: instead of the first [cap] titles (the alphabet's start), [cap] / [page] pages
     * are read from random places across the whole list. A pool this big gets a different spread each time it is refreshed.
     */
    private fun <T> sampled(page: Int, cap: Int, path: (Int) -> String, serverId: String, parse: (JSONObject?) -> List<T>): List<T>? {
        val first = api.get(serverId, path(0)) ?: return null
        val total = SptvParse.total(first)
        if (total <= cap) return paged(page, cap, path, serverId, first, parse)
        val pages = (0 until (total + page - 1) / page).toMutableList()
        pages.shuffle(random)
        val out = ArrayList<T>()
        for ((n, p) in pages.take(maxOf(1, cap / page)).withIndex()) {
            if (n > 0) pause()
            val data = api.get(serverId, path(p * page)) ?: return null
            out.addAll(parse(data))
        }
        return out
    }

    /** Every regular episode of a show, in order. Null when the server did not answer. */
    fun episodes(serverId: String, showKey: String): List<Item>? = paged(EPISODE_PAGE, MAX_EPISODES,
        { "/library/metadata/${enc(showKey)}/allLeaves?includeUserState=1&X-Plex-Container-Start=$it&X-Plex-Container-Size=$EPISODE_PAGE" }, serverId) { SptvParse.episodes(it, serverId) }
        ?.sortedWith(compareBy<Item> { it.season }.thenBy { it.episode }.thenBy { it.key })

    /** The films of a source: a filtered section, a collection or a playlist. Null when the server did not answer. */
    fun movies(ref: SourceRef): List<Item>? = when (ref.kind) {
        SourceKind.MOVIE_FILTER -> sampled(PAGE, MAX_POOL,
            { "/library/sections/${enc(ref.key)}/all?type=1${if (ref.query.isNotEmpty()) "&${ref.query}" else ""}&includeUserState=1&X-Plex-Container-Start=$it&X-Plex-Container-Size=$PAGE" }, ref.serverId) { SptvParse.movies(it, ref.serverId) }
        SourceKind.COLLECTION -> paged(PAGE, MAX_POOL,
            { "/library/collections/${enc(ref.key)}/children?includeUserState=1&X-Plex-Container-Start=$it&X-Plex-Container-Size=$PAGE" }, ref.serverId) { SptvParse.movies(it, ref.serverId) }
        SourceKind.PLAYLIST -> paged(PAGE, MAX_POOL,
            { "/playlists/${enc(ref.key)}/items?includeUserState=1&X-Plex-Container-Start=$it&X-Plex-Container-Size=$PAGE" }, ref.serverId) { SptvParse.playlist(it, ref.serverId) }
        SourceKind.SHOW -> null
    }

    /** The shows in a collection or a filtered show section, one source each (they become one track apiece). Null when the server did not answer. */
    fun showsIn(ref: SourceRef): List<SourceRef>? = when (ref.kind) {
        SourceKind.MOVIE_FILTER -> sampled(PAGE, MAX_POOL,
            { "/library/sections/${enc(ref.key)}/all?type=2${if (ref.query.isNotEmpty()) "&${ref.query}" else ""}&X-Plex-Container-Start=$it&X-Plex-Container-Size=$PAGE" }, ref.serverId) { SptvParse.shows(it, ref.serverId) }
        SourceKind.COLLECTION -> paged(PAGE, MAX_POOL,
            { "/library/collections/${enc(ref.key)}/children?X-Plex-Container-Start=$it&X-Plex-Container-Size=$PAGE" }, ref.serverId) { SptvParse.shows(it, ref.serverId) }
        else -> null
    }

    /** The keys of the movie libraries on a server. */
    fun movieSections(serverId: String): List<String>? = api.get(serverId, "/library/sections")?.let { SptvParse.movieSections(it) }

    /** A handful of film keys picked by the server at random (used to find trailers). */
    fun randomMovies(serverId: String, sectionKey: String, count: Int): List<String>? =
        api.get(serverId, "/library/sections/${enc(sectionKey)}/all?type=1&sort=random&X-Plex-Container-Start=0&X-Plex-Container-Size=$count")?.let { SptvParse.keys(it) }

    /** Trailers and clips attached to one title. */
    fun extras(serverId: String, key: String): List<Item>? =
        api.get(serverId, "/library/metadata/${enc(key)}/extras")?.let { SptvParse.extras(it, serverId) }
}
