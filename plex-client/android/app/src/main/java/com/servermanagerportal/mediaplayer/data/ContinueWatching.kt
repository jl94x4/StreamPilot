package com.servermanagerportal.mediaplayer.data

import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Continue Watching beyond the single-card mapper, ported from plexDirect.ts:
 * Plex's own continue hub, the "weeks to consider" setting, the latest-aired stamp and the
 * fresh-artwork refresh. [now] is injected so the clocks can be tested.
 */
class ContinueWatching(
    private val client: PlexClient,
    private val server: PlexServer,
    many: Boolean,
    private val seasonPoster: Boolean = false,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val builder = HomeHubBuilder(server, many, seasonPoster)
    private val mapper = PlexItemMapper(server)
    private val nul = JSONObject.NULL

    companion object {
        const val PATH = "/hubs/continueWatching/items?X-Plex-Container-Size=24&includeGuids=1"
        const val SHOW_LATEST_AIRED_TTL_MS = 30 * 60_000L
        const val ON_DECK_WEEKS_TTL_MS = 60 * 60_000L

        private val onDeckCache = ConcurrentHashMap<String, Pair<Long, Double?>>()
        private val latestAiredCache = ConcurrentHashMap<String, Pair<Long, Long>>()

        fun clearCaches() { onDeckCache.clear(); latestAiredCache.clear() }

        /** `OnDeckWeeks` out of `/:/prefs`: a positive number, else null. */
        fun parseOnDeckWeeks(data: JSONObject?): Double? {
            val row = PlexClient.asList(PlexClient.containerOf(data).opt("Setting"))
                .firstOrNull { Js.str(it.opt("id")) == "OnDeckWeeks" } ?: return null
            // `row.value ?? row.default`: only null / missing falls through
            val weeks = Js.number(if (!Js.isNullish(row.opt("value"))) row.opt("value") else row.opt("default"))
            return if (weeks.isFinite() && weeks > 0) weeks else null
        }

        /** `withinOnDeckWeeks`: drop titles last watched longer ago than [weeks]; never-played Next Up stays. */
        fun withinOnDeckWeeks(items: List<JSONObject>, weeks: Double?, now: Long): List<JSONObject> {
            if (weeks == null || weeks == 0.0) return items
            val cutoff = now - weeks * 7 * 86_400_000.0
            return items.filter { item ->
                val viewed = Js.numOr0(item.opt("lastViewedAt"))
                viewed == 0.0 || viewed >= cutoff
            }
        }

        /** `airedMs`: an `originallyAvailableAt` date as epoch ms (UTC midnight), 0 when unreadable. */
        fun airedMs(value: Any?): Long {
            val text = Js.str(value).trim()
            return try { LocalDate.parse(text.take(10)).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli() } catch (_: Exception) { 0L }
        }
    }

    private fun pms(path: String, timeoutMs: Int): JSONObject? = try { client.pms(path, server, timeoutMs) } catch (_: Exception) { null }

    private fun digits(v: Any?) = Js.str(v).replace(Regex("\\D"), "")

    // ---- Plex's continue hub ---------------------------------------------------------------------

    /**
     * `plexContinueWatchingItems`: Plex's merged hub (in-progress + Next Up). Some servers wrap the items in a Hub.
     * Never-played Next Up cards get a sort-only `continueWatchingViewedAt` just beside the nearest watched neighbour.
     */
    fun plexContinueWatchingItems(data: JSONObject?): List<JSONObject> {
        val hub = PlexClient.asList(PlexClient.containerOf(data).opt("Hub")).firstOrNull()
        val source = if (hub != null) JSONObject().put("MediaContainer", hub) else data
        val rows = mapper.mapList(source)
        val items = (0 until rows.length()).map { builder.asContinueWatchingItem(rows.getJSONObject(it), seasonPoster) }
        val known = items.map { Js.numOr0(it.opt("lastViewedAt")) }
        if (known.none { it != 0.0 }) return items
        return items.mapIndexed { index, item ->
            if (known[index] != 0.0) return@mapIndexed item
            for (back in index - 1 downTo 0) {
                if (known[back] != 0.0) return@mapIndexed JSONObject(item.toString()).put("continueWatchingViewedAt", Js.json(known[back] - (index - back) * 1000.0))
            }
            for (ahead in index + 1 until known.size) {
                if (known[ahead] != 0.0) return@mapIndexed JSONObject(item.toString()).put("continueWatchingViewedAt", Js.json(known[ahead] + (ahead - index) * 1000.0))
            }
            item
        }
    }

    /** One title as a Continue Watching card, straight from the server's record of it (a title just played that Plex has not listed yet). */
    fun itemFor(ratingKey: String): JSONObject? {
        val id = digits(ratingKey).ifEmpty { return null }
        return plexContinueWatchingItems(pms("/library/metadata/$id?includeGuids=1", 6000)).firstOrNull()
    }

    // ---- weeks to consider ----------------------------------------------------------------------

    /** `onDeckWeeks`: cached for an hour per server; never holds Home more than 1.5 s (the answer is kept for next time). */
    fun onDeckWeeks(): Double? {
        onDeckCache[server.id]?.let { (at, weeks) -> if (now() - at < ON_DECK_WEEKS_TTL_MS) return weeks }
        val pool = Executors.newSingleThreadExecutor()
        return try {
            val load = pool.submit<Double?> {
                val value = parseOnDeckWeeks(pms("/:/prefs", 6000))
                onDeckCache[server.id] = now() to value
                value
            }
            try { load.get(1500, TimeUnit.MILLISECONDS) } catch (_: Exception) { null }
        } finally {
            pool.shutdown()
        }
    }

    // ---- latest aired ---------------------------------------------------------------------------

    /** `fetchShowLatestAiredMs`: newest aired episode (not in the future) of the newest season and of Specials. */
    fun fetchShowLatestAiredMs(showKey: String): Long {
        val cacheKey = "${server.id}:$showKey"
        return try {
            val seasons = PlexClient.asList(PlexClient.containerOf(pms("/library/metadata/$showKey/children?excludeAllLeaves=1", 8000)).opt("Metadata"))
            val regular = seasons.filter { Js.number(it.opt("index")) > 0 }.sortedByDescending { Js.number(it.opt("index")) }.firstOrNull()
            val specials = seasons.firstOrNull { Js.number(it.opt("index")) == 0.0 }
            val latestAllowed = now() + 36L * 60 * 60 * 1000
            fun tail(season: JSONObject?): Long {
                val key = digits(season?.opt("ratingKey"))
                if (key.isEmpty()) return 0L
                val count = Js.numOr0(season?.opt("leafCount")).toInt()
                val size = 4
                val start = maxOf(0, count - size)
                val data = pms("/library/metadata/$key/children?X-Plex-Container-Start=$start&X-Plex-Container-Size=$size", 8000)
                return PlexClient.asList(PlexClient.containerOf(data).opt("Metadata")).fold(0L) { best, ep ->
                    val ms = airedMs(ep.opt("originallyAvailableAt"))
                    if (ms != 0L && ms <= latestAllowed && ms > best) ms else best
                }
            }
            val ms = maxOf(tail(regular), tail(specials))
            latestAiredCache[cacheKey] = now() to ms
            ms
        } catch (_: Exception) { 0L }
    }

    /**
     * `stampShowLatestAired`: only when the sort is "releaseDate". Cached values are used straight away; with [wait]
     * the rest are fetched first, otherwise they are fetched in the background for next time.
     */
    fun stampShowLatestAired(items: List<JSONObject>, sort: String, wait: Boolean): List<JSONObject> {
        if (sort != "releaseDate") return items
        fun showOf(item: JSONObject) = digits(when (Js.str(item.opt("type"))) {
            "episode" -> Js.first(item.opt("grandparentRatingKey")) ?: ""
            "season" -> Js.first(item.opt("parentRatingKey")) ?: ""
            else -> ""
        })
        val shows = items.map { showOf(it) }.filter { it.isNotEmpty() }.distinct().take(24)
        if (shows.isEmpty()) return items
        val known = HashMap<String, Long>()
        val missing = mutableListOf<String>()
        for (show in shows) {
            val hit = latestAiredCache["${server.id}:$show"]
            if (hit != null && now() - hit.first < SHOW_LATEST_AIRED_TTL_MS) known[show] = hit.second else missing.add(show)
        }
        if (missing.isNotEmpty()) {
            val pool = Executors.newFixedThreadPool(minOf(missing.size, 8))
            val jobs = missing.map { show -> pool.submit<Pair<String, Long>> { show to fetchShowLatestAiredMs(show) } }
            pool.shutdown()
            if (wait) jobs.forEach { val (show, ms) = it.get(); known[show] = ms }
        }
        return items.map { item ->
            val ms = known[showOf(item)] ?: 0L
            if (ms != 0L) JSONObject(item.toString()).put("showLatestAiredAt", Js.json(ms.toDouble())) else item
        }
    }

    // ---- fresh artwork ----------------------------------------------------------------------------

    private fun currentBackdropPath(meta: JSONObject?, key: String): String {
        if (meta == null || key.isEmpty()) return ""
        val art = Js.str(meta.opt("art")).trim()
        return PlexMapping.stampedArtPath(key, meta.opt("updatedAt"), art.ifEmpty { PlexMapping.taggedBackground(meta) })
    }

    private fun withCurrentBackdrop(item: JSONObject, path: String): JSONObject =
        if (path.isEmpty()) item else JSONObject(item.toString()).put("art", path).put("backdropArt", path)

    private fun metadataById(ids: Collection<String>): Map<String, JSONObject> {
        val out = HashMap<String, JSONObject>()
        if (ids.isEmpty()) return out
        val data = pms("/library/metadata/${ids.joinToString(",")}?includeGuids=0", 8000)
        for (meta in PlexClient.asList(PlexClient.containerOf(data).opt("Metadata"))) {
            val id = digits(meta.opt("ratingKey"))
            if (id.isNotEmpty()) out[id] = meta
        }
        return out
    }

    /**
     * `refreshContinueEpisodeThumbs`: re-read current show / season / episode artwork, since stamped paths in hub
     * rows stay frozen at old posters. Only a fresh show / season fetch is trusted for thumb paths.
     */
    fun refreshContinueEpisodeThumbs(items: List<JSONObject>, preferSeasonPoster: Boolean = seasonPoster): List<JSONObject> {
        fun prefer(item: JSONObject) = preferSeasonPoster || Js.truthy(item.opt("preferSeasonPoster"))
        fun type(item: JSONObject) = Js.str(item.opt("type"))
        val ids = items.filter { type(it) == "episode" }.map { digits(it.opt("ratingKey")) }.filter { it.isNotEmpty() }.distinct()
        val ownerIds = LinkedHashSet<String>()
        for (item in items) {
            val t = type(item)
            if (t == "movie" || t == "show") digits(item.opt("ratingKey")).takeIf { it.isNotEmpty() }?.let { ownerIds.add(it) }
            if (t == "episode" || t == "season") {
                val show = digits(if (t == "season") item.opt("parentRatingKey") else Js.first(item.opt("grandparentRatingKey")) ?: "")
                val season = digits(item.opt("parentRatingKey"))
                if (show.isNotEmpty()) ownerIds.add(show)
                if (t == "episode" && season.isNotEmpty()) ownerIds.add(season)
            }
        }
        val fresh = if (ids.isNotEmpty()) metadataById(ids) else emptyMap()
        for (meta in fresh.values) {
            val show = digits(meta.opt("grandparentRatingKey"))
            val season = digits(meta.opt("parentRatingKey"))
            if (show.isNotEmpty()) ownerIds.add(show)
            if (season.isNotEmpty()) ownerIds.add(season)
        }
        val parentFresh = if (ownerIds.isNotEmpty()) metadataById(ownerIds) else emptyMap()
        if (ids.isEmpty() && parentFresh.isEmpty()) return items.map { builder.asContinueWatchingItem(it, prefer(it)) }
        return items.map { item ->
            val t = type(item)
            if (t == "movie" || t == "show") {
                val key = digits(item.opt("ratingKey"))
                val next = builder.asContinueWatchingItem(item, prefer(item))
                return@map withCurrentBackdrop(next, currentBackdropPath(if (key.isNotEmpty()) parentFresh[key] else null, key))
            }
            if (t != "episode") return@map builder.asContinueWatchingItem(item, prefer(item))
            val meta = fresh[digits(item.opt("ratingKey"))] ?: return@map builder.asContinueWatchingItem(item, prefer(item))
            val showKey = digits(Js.first(meta.opt("grandparentRatingKey"), item.opt("grandparentRatingKey")) ?: "")
            val seasonKey = digits(Js.first(meta.opt("parentRatingKey"), item.opt("parentRatingKey")) ?: "")
            val showMeta = if (showKey.isNotEmpty()) parentFresh[showKey] else null
            val seasonMeta = if (seasonKey.isNotEmpty()) parentFresh[seasonKey] else null
            val enriched = JSONObject(meta.toString())
            enriched.put(
                "grandparentThumb",
                if (showMeta != null) PlexMapping.stampedThumbPath(showKey, showMeta.opt("thumb"), showMeta.opt("updatedAt")).ifEmpty { "/library/metadata/$showKey/thumb" }
                else if (showKey.isNotEmpty()) "/library/metadata/$showKey/thumb" else meta.opt("grandparentThumb") ?: nul,
            )
            enriched.put(
                "parentThumb",
                if (seasonMeta != null) PlexMapping.stampedThumbPath(seasonKey, seasonMeta.opt("thumb"), seasonMeta.opt("updatedAt")).ifEmpty { "/library/metadata/$seasonKey/thumb" }
                else if (seasonKey.isNotEmpty()) "/library/metadata/$seasonKey/thumb" else meta.opt("parentThumb") ?: nul,
            )
            val next = builder.asContinueWatchingItem(item, prefer(item), enriched)
            withCurrentBackdrop(next, currentBackdropPath(showMeta, showKey))
        }
    }
}
