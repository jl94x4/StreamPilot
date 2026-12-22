package com.servermanagerportal.mediaplayer.data

import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * Watch history, Insights and the Watchlist of plexDirect.ts. History and Insights read each library sorted by
 * last-viewed time (Plex's own play log is owner-only); the Watchlist is Plex Discover's list matched to your libraries.
 */
class ActivityPages(
    private val client: PlexClient,
    private val state: PlexState,
    private val transport: PlexTransport = PlexTransport { _, _, _ -> null },
    /** Account / owner token for Plex Discover (empty when signed out). */
    private val accountToken: () -> String = { "" },
    private val now: () -> Long = System::currentTimeMillis,
) {
    companion object {
        private val watchlistMemo = Memo(300_000L)
        fun clearWatchlist() = watchlistMemo.clear()
        const val HISTORY_PER_SECTION = 60
        const val HISTORY_MAX = 240
        const val INSIGHTS_PAGE = 80
        const val INSIGHTS_QUICK_PAGE = 60
        const val INSIGHTS_PER_SECTION = 900
        const val WATCHLIST_FRIEND_TTL_MS = 10 * 60_000L
        const val WATCHLIST_FRIEND_WAIT_MS = 2500L
        const val DISCOVER_BASE = "https://discover.provider.plex.tv"
        private val pool = Executors.newCachedThreadPool { r -> Thread(r).apply { isDaemon = true } }
        private class Cached(val at: Long, val item: JSONObject?)
        private val friendMatches = ConcurrentHashMap<String, Cached>()
        fun clearCaches() = friendMatches.clear()

        /** `mapPool`: results in input order, at most [limit] running at once. */
        fun <T, R> mapPool(rows: List<T>, limit: Int, run: (T) -> R): List<R> {
            if (rows.isEmpty()) return emptyList()
            val workers = Executors.newFixedThreadPool(minOf(rows.size, maxOf(1, limit)))
            try { return rows.map { row -> workers.submit(Callable { run(row) }) }.map { it.get() } } finally { workers.shutdown() }
        }

        /** `itemGuids`: the primary guid then every tagged guid, without repeats. */
        fun itemGuids(meta: JSONObject?): List<String> {
            val out = ArrayList<String>()
            fun push(v: Any?) { val g = Js.str(v).trim(); if (g.isNotEmpty() && g !in out) out.add(g) }
            push(meta?.opt("guid"))
            Js.list(meta?.opt("Guid")).forEach { push(Js.first(it.opt("id"), it.opt("tag"))) }
            return out
        }
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
    private fun primary(): PlexServer? = enabledOf(state.allServers(), state.enabledIds()).firstOrNull()
    private fun pms(path: String, server: PlexServer, timeoutMs: Int = 8000): JSONObject? =
        try { client.pms(path, server, timeoutMs) } catch (_: Exception) { null }
    private fun mapList(server: PlexServer, data: JSONObject?): List<JSONObject> =
        PlexItemMapper(server).mapList(data).let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
    private fun watchedAt(item: JSONObject): Double = Js.number(item.opt("lastViewedAt")).let { if (it.isNaN()) 0.0 else it }

    // ---- history ----

    fun history(): JSONObject {
        val server = primary() ?: return JSONObject().put("items", JSONArray())
        val sections = client.mapSections(pms("/library/sections", server)).filter { it.type == "movie" || it.type == "show" }
        val lists = mapPool(sections, 2) { section ->
            mapList(server, pms("/library/sections/${enc(section.key)}/all?type=${if (section.type == "show") 2 else 1}&sort=lastViewedAt:desc&X-Plex-Container-Start=0&X-Plex-Container-Size=$HISTORY_PER_SECTION", server, 15000))
        }
        val items = lists.flatten().filter { watchedAt(it) > 0 }.sortedByDescending { watchedAt(it) }.take(HISTORY_MAX)
        return JSONObject().put("items", JSONArray(items))
    }

    // ---- insights ----

    fun insights(quick: Boolean): JSONObject {
        val pageSize = if (quick) INSIGHTS_QUICK_PAGE else INSIGHTS_PAGE
        val limit = if (quick) INSIGHTS_QUICK_PAGE else INSIGHTS_PER_SECTION
        val incomplete = java.util.concurrent.atomic.AtomicBoolean(false)
        val perServer = state.enabledServers().map { server ->
            pool.submit(Callable {
                val raw = pms("/library/sections", server)
                if (raw == null) incomplete.set(true)
                val sections = client.mapSections(raw).filter { it.type == "movie" || it.type == "show" }
                mapPool(sections, if (quick) 4 else 2) { section ->
                    val rows = ArrayList<JSONObject>()
                    var start = 0
                    while (start < limit) {
                        var page: List<JSONObject>? = null
                        var attempt = 0
                        while (attempt < 2 && page == null) {
                            val data = pms("/library/sections/${enc(section.key)}/all?type=${if (section.type == "show") 2 else 1}&sort=lastViewedAt:desc&excludeFields=summary,tagline&X-Plex-Container-Start=$start&X-Plex-Container-Size=$pageSize", server, 30000)
                            if (data != null) page = mapList(server, data)
                            attempt += 1
                        }
                        if (page == null) { incomplete.set(true); break }
                        val watched = page.filter { watchedAt(it) > 0 }
                        rows.addAll(watched)
                        if (page.isEmpty() || watched.size < page.size) break
                        start += page.size
                    }
                    rows as List<JSONObject>
                }.flatten()
            })
        }.map { it.get() }
        return JSONObject().put("items", JSONArray(perServer.flatten())).put("incomplete", incomplete.get())
    }

    // ---- watchlist ----

    private fun discover(url: String, token: String): JSONObject? = try {
        transport.get(ItemService.withPlexQuery(url, token, state.clientId()), PlexHeaders.build(state.clientId(), token), 8000)?.let { JSONObject(it) }
    } catch (_: Exception) { null }

    /** `matchLibraryByGuids`: the library title for a Discover row, by guid and then by exact title / year / kind. */
    fun matchLibraryByGuids(guids: List<String>, title: String, year: String?, type: String, server: PlexServer): JSONObject? {
        val mapper = PlexItemMapper(server)
        for (guid in guids.take(8)) {
            val meta = Js.list(PlexClient.containerOf(pms("/library/all?guid=${enc(guid)}", server, 5000)).opt("Metadata")).firstOrNull()
            if (meta != null) return mapper.mapItem(meta)
        }
        val queryTitle = title.trim()
        if (queryTitle.isEmpty()) return null
        val data = pms("/hubs/search?query=${enc(queryTitle)}&limit=12", server, 6000)
        val rows = Js.list(PlexClient.containerOf(data).opt("Hub")).flatMap { Js.list(it.opt("Metadata")) }
        val wantType = if (Regex("episode", RegexOption.IGNORE_CASE).containsMatchIn(type)) "episode"
        else if (Regex("show|tv|series", RegexOption.IGNORE_CASE).containsMatchIn(type)) "show" else "movie"
        val wantYear = (year ?: "").take(4)
        val want = queryTitle.lowercase()
        val hit = rows.firstOrNull { row ->
            if (mapper.normalizeItemType(row) != wantType) return@firstOrNull false
            if (Js.str(row.opt("title")).trim().lowercase() != want) return@firstOrNull false
            if (wantYear.isEmpty() || wantType == "episode") true else Js.str(row.opt("year")).take(4) == wantYear
        } ?: rows.firstOrNull { row -> mapper.normalizeItemType(row) == wantType && Js.str(row.opt("title")).trim().lowercase() == want }
        return hit?.let { mapper.mapItem(it) }
    }

    /** `GET /watch-together/resolve`: the viewer's playable library copy of a title (guids, then title / year / kind) on the first server that has one, as `{item}`. */
    fun watchTogetherResolve(q: Map<String, String>): JSONObject {
        val guids = q["guids"].orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }.toMutableList()
        val tmdb = q["tmdbId"]?.toDoubleOrNull() ?: 0.0
        if (tmdb > 0) {
            val id = Math.floor(tmdb).toLong()
            if ("tmdb://$id" !in guids) guids.add("tmdb://$id")
            if ("themoviedb://$id" !in guids) guids.add("themoviedb://$id")
        }
        val title = q["title"].orEmpty().trim()
        val type = (q["type"] ?: q["mediaType"]).orEmpty().trim().ifEmpty { "movie" }
        for (server in state.enabledServers()) {
            val local = matchLibraryByGuids(guids, title, q["year"], type, server)
            if (local != null && Js.truthy(local.opt("ratingKey")) && (Js.truthy(local.opt("canPlay")) || local.optString("type") == "movie" || local.optString("type") == "episode")) {
                return JSONObject().put("item", local)
            }
        }
        return JSONObject().put("item", JSONObject.NULL)
    }

    private fun asWatchlisted(row: JSONObject, local: JSONObject?): JSONObject? {
        if (local == null || !Js.truthy(local.opt("ratingKey"))) return null
        val out = JSONObject(local.toString())
        out.put("watchlisted", true)
        out.put("discoverRatingKey", Js.str(row.opt("ratingKey")).ifEmpty { null } ?: JSONObject.NULL)
        return out
    }

    /** The Watchlist, kept 5 minutes and shared (see [Memo]); a Watchlist or watched write empties it ([clearWatchlist]). */
    fun watchlist(): JSONObject {
        val token = accountToken().trim()
        if (token.isEmpty()) return JSONObject().put("items", JSONArray())
        return watchlistMemo.get(token + "|" + state.enabledServers().joinToString(",") { it.id }) { buildWatchlist(token) }
    }

    /**
     * Whether the title with this `plex://` guid is on the Watchlist, from Plex's record of that one title. The Watchlist listing can
     * leave a title out although it is on it (seen 22 Dec), so the listing alone must not decide. Null when it cannot be told.
     */
    fun watchlistState(guid: String): Boolean? {
        val id = Regex("^plex://(?:movie|show)/([a-f0-9]+)", RegexOption.IGNORE_CASE).find(guid)?.groupValues?.get(1) ?: return null
        val token = accountToken().trim()
        if (token.isEmpty()) return null
        val data = discover("https://metadata.provider.plex.tv/library/metadata/$id/userState", token) ?: return null
        val state = Js.list(PlexClient.containerOf(data).opt("UserState")).firstOrNull() ?: return null
        return !Js.isNullish(state.opt("watchlistedAt"))
    }

    /** The Watchlist's keys in order, from one request to Plex's cloud (no server lookups): tells cheaply whether it has changed. Null when it cannot be read. */
    fun watchlistSignature(): String? {
        val token = accountToken().trim()
        if (token.isEmpty()) return null
        val data = discover("$DISCOVER_BASE/library/sections/watchlist/all?includeGuids=1&X-Plex-Container-Size=100", token) ?: return null
        return Js.list(PlexClient.containerOf(data).opt("Metadata")).joinToString(",") { Js.str(Js.first(it.opt("ratingKey"), it.opt("guid"))) }
    }

    private fun buildWatchlist(token: String): JSONObject {
        val data = discover("$DISCOVER_BASE/library/sections/watchlist/all?includeGuids=1&X-Plex-Container-Size=100", token)
        val rows = Js.list(PlexClient.containerOf(data).opt("Metadata"))
        val servers = state.enabledServers()
        fun matchOn(row: JSONObject, server: PlexServer): JSONObject? = try {
            matchLibraryByGuids(itemGuids(row), Js.str(row.opt("title")), if (Js.isNullish(row.opt("year"))) "" else Js.str(row.opt("year")), Js.str(row.opt("type")), server)
        } catch (_: Exception) { null }

        val own = servers.firstOrNull()
        val mapped = arrayOfNulls<JSONObject>(rows.size)
        if (own != null) mapPool(rows, 3) { row -> asWatchlisted(row, matchOn(row, own)) }.forEachIndexed { i, v -> mapped[i] = v }
        val others = servers.drop(1)
        val missing = rows.indices.filter { mapped[it] == null }
        if (others.isNotEmpty() && missing.isNotEmpty()) {
            fun keyOf(row: JSONObject) = Js.str(Js.first(row.opt("ratingKey"), row.opt("guid"), row.opt("title")) ?: "")
            fun lookup(row: JSONObject): JSONObject? {
                val key = keyOf(row)
                for (server in others) {
                    val cacheKey = "${server.id}|$key"
                    val cached = friendMatches[cacheKey]
                    if (cached != null && now() - cached.at < WATCHLIST_FRIEND_TTL_MS) {
                        if (cached.item != null) return cached.item
                        continue
                    }
                    val local = matchOn(row, server)
                    friendMatches[cacheKey] = Cached(now(), if (local != null && Js.truthy(local.opt("ratingKey"))) local else null)
                    if (local != null && Js.truthy(local.opt("ratingKey"))) return local
                }
                return null
            }
            val work: Future<List<JSONObject?>> = pool.submit(Callable { mapPool(missing.map { rows[it] }, 6) { lookup(it) } })
            val done: List<JSONObject?>? = try { work.get(WATCHLIST_FRIEND_WAIT_MS, TimeUnit.MILLISECONDS) } catch (_: TimeoutException) { null }
            missing.forEachIndexed { position, rowIndex ->
                val row = rows[rowIndex]
                var local: JSONObject? = done?.get(position)
                if (done == null) {
                    for (server in others) {
                        val cached = friendMatches["${server.id}|${keyOf(row)}"]
                        if (cached?.item != null) { local = cached.item; break }
                    }
                }
                mapped[rowIndex] = asWatchlisted(row, local)
            }
        }
        val items = ArrayList<JSONObject>()
        val seen = HashSet<String>()
        for (item in mapped) {
            val key = Js.str(item?.opt("ratingKey"))
            if (item == null || key.isEmpty() || !seen.add(key)) continue
            items.add(item)
        }
        return JSONObject().put("items", JSONArray(items))
    }
}
