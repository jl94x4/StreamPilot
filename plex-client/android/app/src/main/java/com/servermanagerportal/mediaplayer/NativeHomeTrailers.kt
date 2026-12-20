package com.servermanagerportal.mediaplayer

import android.content.Context
import com.servermanagerportal.mediaplayer.data.AppPrefs
import com.servermanagerportal.mediaplayer.data.HttpUrlTransport
import com.servermanagerportal.mediaplayer.data.ItemService
import com.servermanagerportal.mediaplayer.data.Js
import com.servermanagerportal.mediaplayer.data.MirroredPlexState
import com.servermanagerportal.mediaplayer.data.PlexClient
import com.servermanagerportal.mediaplayer.data.PlexHeaders
import com.servermanagerportal.mediaplayer.data.PlexMapping
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap

/**
 * Settings > Home > Trailers row (`loadHomeTrailers` of plexDirect.ts), from Plex's own Discover trailer hubs only: a shuffled mix of
 * trending / new / blockbuster clips as 16:9 cards (Plex's designed cover art, else the backdrop). Enter plays the clip's stream.
 */
object NativeHomeTrailers {
    private const val BASE = "https://discover.provider.plex.tv"
    private const val TTL_MS = 3L * 3600_000L
    private val sourceHubs = mapOf("trending" to "trending-trailers", "new" to "recently-released-trailers", "blockbuster" to "blockbuster-trailers", "watchlist" to "new-trailers", "soon" to "coming-soon")
    private val defaultHubs = listOf("trending-trailers", "recently-released-trailers", "blockbuster-trailers")
    private class Hub(val at: Long, val cards: List<JSONObject>)
    private val hubCache = ConcurrentHashMap<String, Hub>()
    private val owned = ConcurrentHashMap<String, Boolean>()
    /** Cards shown now, by their `trailer:<clip>` key, so Enter can find the stream. */
    private val shown = ConcurrentHashMap<String, JSONObject>()

    private fun token(state: MirroredPlexState) = state.sessionToken().ifEmpty { state.ownerToken() }

    private fun get(state: MirroredPlexState, url: String, token: String): JSONObject? = try {
        HttpUrlTransport().get(ItemService.withPlexQuery(url, token, state.clientId()), PlexHeaders.build(state.clientId(), token), 8000)?.let { JSONObject(it) }
    } catch (_: Exception) { null }

    private fun list(v: Any?): List<JSONObject> = Js.list(v)

    private fun discoverImage(meta: JSONObject, type: String): String {
        // the widest picture of that type (Plex lists several sizes; the first is not always the sharpest)
        val url = Js.str(list(meta.opt("Image")).filter { Js.str(it.opt("type")) == type }.maxByOrNull { it.optInt("width") }?.opt("url")).trim()
        return if (Regex("^https?://", RegexOption.IGNORE_CASE).containsMatchIn(url)) url else ""
    }

    private fun mapClip(meta: JSONObject): JSONObject? {
        val guid = Js.str(meta.opt("primaryGuid")).ifEmpty { Js.str(meta.opt("parentGuid")) }.trim()
        val kind = if (guid.startsWith("plex://movie/")) "movie" else if (guid.startsWith("plex://show/")) "show" else return null
        val part = list(list(meta.opt("Media")).firstOrNull()?.opt("Part")).firstOrNull()
        val streamKey = Js.str(part?.opt("key")).trim().ifEmpty { return null }
        val parentTitle = Js.str(meta.opt("parentTitle")).trim()
        val title = (parentTitle.ifEmpty { Js.str(meta.opt("title")) }).replace(Regex("\\s*\\((?:19|20)\\d{2}\\)\\s*$"), "").trim().ifEmpty { return null }
        val subtitle = (if (parentTitle.isNotEmpty()) Js.str(meta.opt("title")) else Js.str(meta.opt("tagline"))).trim().let { if (it == title) "" else it }
        val art = discoverImage(meta, "background").ifEmpty { Js.str(meta.opt("art")).ifEmpty { Js.str(meta.opt("parentArt")) }.trim() }
            .ifEmpty { Js.str(meta.opt("thumb")).ifEmpty { Js.str(meta.opt("parentThumb")) }.trim() }
        if (!Regex("^https?://", RegexOption.IGNORE_CASE).containsMatchIn(art)) return null
        val ids = ArrayList<String>().apply { add(guid); list(meta.opt("Guid")).forEach { g -> Js.first(g.opt("id"), g.opt("tag")).let { v -> Js.str(v).trim().takeIf { s -> s.isNotEmpty() }?.let { s -> add(s) } } } }
        return JSONObject().put("clipKey", Js.str(meta.opt("ratingKey"))).put("guid", guid).put("guids", JSONArray(ids)).put("kind", kind).put("title", title)
            .put("subtitle", subtitle).put("year", Js.number(meta.opt("year")).let { if (it.isNaN()) JSONObject.NULL else it.toInt() })
            .put("releaseDate", Js.str(meta.opt("originallyAvailableAt")).ifEmpty { Js.str(meta.opt("nextEpisodeOriginallyAvailableAt")) }.take(10))
            .put("art", art).put("cover", PlexMapping.coverArtUrl(meta)).put("logo", Js.str(PlexMapping.clearLogo(meta)).trim())
            .put("summary", Js.str(meta.opt("parentSummary")).ifEmpty { Js.str(meta.opt("summary")) }.replace(Regex("\\s+"), " ").trim()).put("streamKey", streamKey)
    }

    private fun hubMetas(data: JSONObject?): List<JSONObject> {
        val c = data?.optJSONObject("MediaContainer") ?: return emptyList()
        val direct = list(c.opt("Metadata"))
        return direct + list(c.opt("Hub")).flatMap { list(it.opt("Metadata")) }
    }

    private fun titleTrailer(state: MirroredPlexState, meta: JSONObject, token: String): JSONObject? {
        val id = Js.str(meta.opt("guid")).substringAfterLast('/')
        if (!Regex("^\\w+$").matches(id)) return null
        var extra = Js.str(meta.opt("primaryExtraKey")).trim()
        if (extra.isEmpty()) extra = Js.str(list(get(state, "$BASE/library/metadata/$id", token)?.optJSONObject("MediaContainer")?.opt("Metadata")).firstOrNull()?.opt("primaryExtraKey")).trim()
        if (!extra.startsWith("/library/metadata/")) return null
        val clip = list(get(state, "$BASE$extra?includeGuids=1", token)?.optJSONObject("MediaContainer")?.opt("Metadata")).firstOrNull() ?: return null
        if (!clip.has("primaryGuid") || Js.str(clip.opt("primaryGuid")).isEmpty()) clip.put("primaryGuid", meta.opt("guid"))
        return mapClip(clip)
    }

    private fun loadHub(state: MirroredPlexState, hub: String, token: String): List<JSONObject> {
        hubCache[hub]?.let { if (System.currentTimeMillis() - it.at < TTL_MS) return it.cards }
        val data = get(state, "$BASE/hubs/sections/home/$hub?count=60&includeMeta=1&includeGuids=1", token) ?: return emptyList()
        val metas = hubMetas(data)
        fun hasPart(m: JSONObject) = list(list(m.opt("Media")).firstOrNull()?.opt("Part")).isNotEmpty()
        val clips = metas.filter { hasPart(it) }
        val titles = metas.filter { !hasPart(it) && Regex("^plex://(movie|show)/").containsMatchIn(Js.str(it.opt("guid"))) }.take(40)
        val seen = HashSet<String>(); val cards = ArrayList<JSONObject>()
        fun add(c: JSONObject?) { if (c != null && seen.add(c.optString("guid"))) cards.add(c) }
        clips.forEach { add(mapClip(it)) }
        com.servermanagerportal.mediaplayer.data.ActivityPages.mapPool(titles, 4) { try { titleTrailer(state, it, token) } catch (_: Exception) { null } }.forEach { add(it) }
        if (cards.isNotEmpty()) hubCache[hub] = Hub(System.currentTimeMillis(), cards)
        return cards
    }

    /** The row's items (same item shape the other Home rows use); empty when the setting is off or Plex gave nothing. */
    fun items(context: Context): List<JSONObject> {
        val prefs = AppPrefs(context)
        val player = com.servermanagerportal.mediaplayer.data.NativeSettings(prefs).player()
        val mode = player.optString("homeTrailers", "off")
        if (mode == "off") return emptyList()
        val state = MirroredPlexState(prefs)
        val token = token(state).ifEmpty { return emptyList() }
        val sources = (0 until (player.optJSONArray("homeTrailersSources")?.length() ?: 0)).map { player.optJSONArray("homeTrailersSources")!!.optString(it) }
        val hubs = sources.mapNotNull { sourceHubs[it] }.ifEmpty { defaultHubs }
        val pool = hubs.map { h -> Thread.currentThread().let { loadHub(state, h, token) } }.flatten().distinctBy { it.optString("guid") }.shuffled()
        val kind = if (mode == "tv") "show" else if (mode == "movies") "movie" else ""
        val today = java.time.LocalDate.now().toString()
        var cards = pool.filter { (kind.isEmpty() || it.optString("kind") == kind) &&
            (!player.optBoolean("homeTrailersUpcomingOnly", false) || (it.optString("releaseDate").isNotEmpty() && it.optString("releaseDate") > today)) }
        if (player.optBoolean("homeTrailersHideOwned", false)) {
            val servers = state.enabledServers()
            val client = PlexClient(state, HttpUrlTransport())
            val scan = cards.take(36)
            val flags = com.servermanagerportal.mediaplayer.data.ActivityPages.mapPool(scan, 3) { card ->
                servers.any { s -> owned.getOrPut(s.id + "|" + card.optString("guid")) {
                    val gs = card.optJSONArray("guids"); (0 until minOf(4, gs?.length() ?: 0)).any { i ->
                        try { list(client.pms("/library/all?guid=${URLEncoder.encode(gs!!.optString(i), "UTF-8")}&X-Plex-Container-Size=1", s, 5000)?.optJSONObject("MediaContainer")?.opt("Metadata")).isNotEmpty() } catch (_: Exception) { false } } } }
            }
            cards = scan.filterIndexed { i, _ -> !flags[i] }
        }
        shown.clear()
        // Settings > Home > Trailer pictures: TMDB's best textless backdrop (full HD or better) when the person has a TMDB key; else Plex's own pictures.
        val tmdbKey = if (player.optString("homeTrailersArt", "tmdb") == "plex") "" else com.servermanagerportal.mediaplayer.data.NativeSettings(prefs).tmdbApiKey()
        val row = cards.take(24)
        val tmdb = if (tmdbKey.isEmpty()) row.map { "" } else com.servermanagerportal.mediaplayer.data.ActivityPages.mapPool(row, 4) { c -> try { tmdbBackdrop(state, c, token, tmdbKey) } catch (_: Exception) { "" } }
        val where = com.servermanagerportal.mediaplayer.data.ActivityPages.mapPool(row, 4) { c -> try { whereToWatch(state, c, token) } catch (_: Exception) { "" } }
        // A clip rarely carries the film's description or clear logo; the Discover title does.
        val info = com.servermanagerportal.mediaplayer.data.ActivityPages.mapPool(row, 4) { c -> try { titleInfo(state, c, token) } catch (_: Exception) { JSONObject() } }
        return row.mapIndexed { i, c ->
            if (c.optString("summary").isEmpty()) c.put("summary", info[i].optString("summary"))
            if (c.optString("logo").isEmpty()) c.put("logo", info[i].optString("logo"))
            val key = "trailer:" + c.optString("clipKey")
            shown[key] = c
            val big = tmdb[i]
            val cover = if (big.isNotEmpty()) big.replace("/t/p/w1920/", "/t/p/w780/") else c.optString("cover")
            JSONObject().put("ratingKey", key).put("title", c.optString("title")).put("type", c.optString("kind")).put("year", c.opt("year")).put("summary", c.optString("summary"))
                .put("tagline", c.optString("subtitle")).put("thumb", cover.ifEmpty { c.optString("art") }).put("art", big.ifEmpty { c.optString("art") })
                .put("heroArt", cover.ifEmpty { c.optString("art") }).put("logo", c.optString("logo")).put("trailerRow", true).put("originallyAvailableAt", c.optString("releaseDate")).put("trailerWhere", where[i])
        }
    }

    private val infoMemo = ConcurrentHashMap<String, JSONObject>()

    private fun titleInfo(state: MirroredPlexState, c: JSONObject, token: String): JSONObject {
        if (c.optString("summary").isNotEmpty() && c.optString("logo").isNotEmpty()) return JSONObject()
        val guid = c.optString("guid")
        infoMemo[guid]?.let { return it }
        val id = guid.substringAfterLast('/')
        if (!Regex("^\\w+$").matches(id)) return JSONObject()
        val meta = list(get(state, "$BASE/library/metadata/$id", token)?.optJSONObject("MediaContainer")?.opt("Metadata")).firstOrNull() ?: return JSONObject()
        val out = JSONObject().put("summary", Js.str(meta.opt("summary")).replace(Regex("\\s+"), " ").trim())
            .put("logo", Js.str(PlexMapping.clearLogo(meta)).trim().let { if (Regex("^https?://", RegexOption.IGNORE_CASE).containsMatchIn(it)) it else "" })
        infoMemo[guid] = out
        return out
    }

    private val whereMemo = ConcurrentHashMap<String, String>()

    /** Where the title can be watched: the streaming service Plex lists for it (ad tiers folded in), else "In cinemas" for a film out in the last ~100 days or still to come. */
    private fun whereToWatch(state: MirroredPlexState, c: JSONObject, token: String): String {
        val guid = c.optString("guid")
        whereMemo[guid]?.let { return it }
        val id = guid.substringAfterLast('/')
        var service = ""
        if (Regex("^\\w+$").matches(id)) {
            val offers = list(get(state, "$BASE/library/metadata/$id/availabilities", token)?.optJSONObject("MediaContainer")?.opt("Availability"))
                .filter { Js.str(it.opt("offerType")).lowercase() in listOf("subscription", "free", "ads") }
            val best = offers.firstOrNull { !Regex("with ads", RegexOption.IGNORE_CASE).containsMatchIn(Js.str(it.opt("title"))) } ?: offers.firstOrNull()
            service = Js.str(best?.opt("title")).replace(Regex("\\s+(basic\\s+)?with\\s+ads$", RegexOption.IGNORE_CASE), "").trim()
        }
        val since = java.time.LocalDate.now().minusDays(100).toString()
        val out = if (service.isNotEmpty()) service else if (c.optString("kind") == "movie" && c.optString("releaseDate").isNotEmpty() && c.optString("releaseDate") > since) "In cinemas" else ""
        whereMemo[guid] = out
        return out
    }

    private val tmdbMemo = ConcurrentHashMap<String, String>()

    /** The widest textless TMDB backdrop (>= 1920 wide, best voted) for a clip's title, or "" (no TMDB id / key rejected / none that large). */
    private fun tmdbBackdrop(state: MirroredPlexState, c: JSONObject, token: String, key: String): String {
        val guid = c.optString("guid")
        tmdbMemo[guid]?.let { return it }
        val ids = ArrayList<String>(); c.optJSONArray("guids")?.let { a -> for (i in 0 until a.length()) ids.add(a.optString(i)) }
        var tmdbId = ids.firstNotNullOfOrNull { Regex("^tmdb://(\\d+)").find(it)?.groupValues?.get(1) }
        if (tmdbId == null) {
            val id = guid.substringAfterLast('/')
            if (Regex("^\\w+$").matches(id)) {
                val meta = list(get(state, "$BASE/library/metadata/$id?includeGuids=1", token)?.optJSONObject("MediaContainer")?.opt("Metadata")).firstOrNull()
                tmdbId = list(meta?.opt("Guid")).firstNotNullOfOrNull { Regex("^tmdb://(\\d+)").find(Js.str(Js.first(it.opt("id"), it.opt("tag"))))?.groupValues?.get(1) }
            }
        }
        if (tmdbId == null) return ""
        val path = if (c.optString("kind") == "movie") "movie" else "tv"
        val body = HttpUrlTransport().get("https://api.themoviedb.org/3/$path/$tmdbId/images?api_key=${URLEncoder.encode(key, "UTF-8")}&include_image_language=en,null", emptyMap(), 8000) ?: return ""
        val all = list(JSONObject(body).opt("backdrops")).filter { it.optDouble("width") / maxOf(1.0, it.optDouble("height")) >= 1.7 }
        fun textless(o: JSONObject) = Js.str(o.opt("iso_639_1")).let { l -> l.isEmpty() || l == "null" }
        val rank = compareBy<JSONObject>({ it.optInt("width") >= 3000 }, { it.optDouble("vote_average") }, { it.optInt("width") })
        // Best first: a textless full-HD picture; else any full-HD one (English title art is still sharp); else the widest there is.
        val best = all.filter { textless(it) && it.optInt("width") >= 1920 }.maxWithOrNull(rank)
            ?: all.filter { it.optInt("width") >= 1920 }.maxWithOrNull(rank)
            ?: all.maxByOrNull { it.optInt("width") }
        val url = best?.optString("file_path")?.takeIf { it.isNotEmpty() }?.let { "https://image.tmdb.org/t/p/w1920$it" } ?: ""
        tmdbMemo[guid] = url
        return url
    }

    /** True while the cards of the last built row can still be played (their stream keys are remembered). */
    fun stillShown(): Boolean = shown.isNotEmpty()

    /** The title's Plex guid for a shown card ("plex://movie/..."), or "". */
    fun title(key: String): String = shown[key]?.optString("title").orEmpty()

    fun guid(key: String): String = shown[key]?.optString("guid").orEmpty()

    /** Whether the card's title is on the person's Plex Watchlist now (one Discover request; false when it cannot be read). Call off the UI thread. */
    fun onWatchlist(context: Context, key: String): Boolean {
        val guid = guid(key).ifEmpty { return false }
        val state = MirroredPlexState(AppPrefs(context))
        val token = token(state).ifEmpty { return false }
        val data = get(state, "$BASE/library/sections/watchlist/all?includeGuids=1&X-Plex-Container-Size=500", token) ?: return false
        return list(data.optJSONObject("MediaContainer")?.opt("Metadata")).any { m ->
            Js.str(m.opt("guid")) == guid || list(m.opt("Guid")).any { g -> Js.str(Js.first(g.opt("id"), g.opt("tag"))) == guid }
        }
    }

    /** The clip's stream address and title for a shown card, or null. */
    fun stream(context: Context, key: String): Pair<String, String>? {
        val c = shown[key] ?: return null
        val state = MirroredPlexState(AppPrefs(context))
        val token = token(state).ifEmpty { return null }
        val sk = c.optString("streamKey")
        if (!Regex("^/library/metadata/[\\w-]+/extras/[\\w-]+/parts/[\\w.-]+$").matches(sk)) return null
        return "$BASE$sk?X-Plex-Token=${URLEncoder.encode(token, "UTF-8")}" to c.optString("title")
    }
}
