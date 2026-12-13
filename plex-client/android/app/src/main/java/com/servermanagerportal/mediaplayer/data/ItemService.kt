package com.servermanagerportal.mediaplayer.data

import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * `GET /api/media-player/item/{key}`: one title with the show art it borrows, its children, extras and next-up
 * episode, ported from plexDirect.ts. Provider lookups (ratings, age rating, remote extras) need the account tokens.
 */
class ItemService(
    private val client: PlexClient,
    private val state: PlexState,
    private val transport: PlexTransport,
    /** Tokens to try against metadata.provider.plex.tv, in order (owner, account, server). */
    private val providerTokens: (PlexServer) -> List<String>,
    /** The signed-in account token (falls back to the server's own) for remote extras. */
    private val accountToken: (PlexServer) -> String = { it.accessToken ?: "" },
    private val providerTimeoutMs: Int = 4000,
    /** The person's own TMDB key (Settings); empty when none. */
    private val tmdbKey: () -> String = { "" },
) {
    companion object {
        /** `itemOwners`: which server a title was last seen on, so later calls without `server` find it. */
        private val owners = ConcurrentHashMap<String, String>()
        private val providerRatings = ConcurrentHashMap<String, JSONObject?>()
        private val pool = Executors.newCachedThreadPool { r -> Thread(r).apply { isDaemon = true } }
        fun clearCaches() { owners.clear(); providerRatings.clear() }

        private fun formEncode(s: String) = URLEncoder.encode(s, "UTF-8")

        fun withPlexQuery(url: String, token: String, clientId: String): String {
            val host = try { java.net.URI(url).host?.lowercase() ?: "" } catch (_: Exception) { return url }
            if (host != "plex.tv" && !host.endsWith(".plex.tv")) return url
            val existing = PlexQuery.parse(url.substringAfter('?', ""))
            val sb = StringBuilder(url)
            var sep = if (url.contains('?')) "&" else "?"
            for ((k, v) in PlexHeaders.build(clientId, token)) {
                if (k.equals("accept", true) || existing.get(k) != null) continue
                sb.append(sep).append(formEncode(k)).append('=').append(formEncode(v))
                sep = "&"
            }
            return sb.toString()
        }
        fun remember(ratingKey: String, serverId: String) { if (ratingKey.isNotEmpty() && serverId.isNotEmpty()) owners[ratingKey] = serverId }

        fun isAllEpisodesSeason(row: JSONObject): Boolean {
            if (Js.str(row.opt("type")) != "season") return false
            if (Js.number(row.opt("index")) == -1.0) return true
            return Regex("^all\\s+episodes$", RegexOption.IGNORE_CASE).matches(Js.str(row.opt("title")).trim())
        }

        fun plexMetadataGuidKey(meta: JSONObject): String {
            val candidates = listOf(Js.str(meta.opt("guid")).trim()) + Js.list(meta.opt("Guid")).map { Js.str(it.opt("id")).trim() }
            for (guid in candidates) {
                if (!guid.startsWith("plex://")) continue
                val id = guid.substringAfterLast('/')
                if (id.isNotEmpty()) return id
            }
            return ""
        }

        private val guidRatingKey = Regex("^plex://(?:movie|show|season|episode)/([a-f0-9]+)", RegexOption.IGNORE_CASE)
        fun plexGuidRatingKey(meta: JSONObject?): String {
            if (meta == null) return ""
            guidRatingKey.find(Js.str(meta.opt("guid")))?.let { return it.groupValues[1] }
            for (row in Js.list(meta.opt("Guid"))) {
                guidRatingKey.find(Js.str(Js.first(row.opt("id"), row.opt("tag")) ?: ""))?.let { return it.groupValues[1] }
            }
            return ""
        }

        fun isExtraMeta(meta: JSONObject): Boolean {
            val type = Js.strNullish(meta.opt("type")).trim().lowercase()
            return type == "clip" || type == "trailer" || type == "5" || type == "12" ||
                !Js.isNullish(meta.opt("extraType")) || Js.str(meta.opt("subtype")).trim().isNotEmpty()
        }

        fun extractExtraMetas(data: JSONObject?): List<JSONObject> {
            val c = PlexClient.containerOf(data)
            val top = Js.list(c.opt("Metadata")) + Js.list(c.opt("Video"))
            val nested = top.flatMap { row ->
                val extras = row.optJSONObject("Extras")
                Js.list(extras?.opt("Metadata")) + Js.list(extras?.opt("Video"))
            }
            if (nested.isNotEmpty()) return nested.filter { isExtraMeta(it) }
            return top.filter { isExtraMeta(it) }
        }
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    private fun serverById(id: String): PlexServer? = state.allServers().firstOrNull { it.id == id }

    /** `resolveServer`: the asked-for server, else the one the title was seen on, else the primary. */
    fun resolveServer(explicit: String?, ratingKey: String): PlexServer? {
        val wanted = (explicit ?: "").trim()
        if (wanted.isNotEmpty()) serverById(wanted)?.let { return it }
        owners[ratingKey]?.let { id -> serverById(id)?.let { return it } }
        return enabledOf(state.allServers(), state.enabledIds()).firstOrNull()
    }

    private fun pms(path: String, server: PlexServer, timeoutMs: Int = 8000): JSONObject? =
        try { client.pms(path, server, timeoutMs) } catch (_: Exception) { null }

    private fun provider(url: String, token: String): JSONObject? = try {
        transport.get(withPlexQuery(url, token), PlexHeaders.build(state.clientId(), token), providerTimeoutMs)?.let { JSONObject(it) }
    } catch (_: Exception) { null }

    /** `withPlexQuery`: plex.tv hosts also want the client headers as query parameters. */
    fun withPlexQuery(url: String, token: String): String = withPlexQuery(url, token, state.clientId())

    fun metadata(ratingKey: String, server: PlexServer): JSONObject {
        val data = client.pms("/library/metadata/${enc(ratingKey)}?includeGuids=1&includeImages=1&includeMarkers=1&includeChapters=1&includeOnDeck=1&includeUserState=1&includeBandwidths=1", server)
        return Js.list(PlexClient.containerOf(data).opt("Metadata")).firstOrNull() ?: throw PlexHttpException(0, "Title not found")
    }

    private fun mapList(server: PlexServer, data: JSONObject?): List<JSONObject> =
        PlexItemMapper(server).mapList(data).let { a -> (0 until a.length()).map { a.getJSONObject(it) } }

    fun childrenOf(ratingKey: String, server: PlexServer, excludeAllLeaves: Boolean = false): List<JSONObject> {
        val qs = listOf(if (excludeAllLeaves) "excludeAllLeaves=1" else "", "includeUserState=1", "X-Plex-Container-Size=500").filter { it.isNotEmpty() }.joinToString("&")
        var items = mapList(server, pms("/library/metadata/${enc(ratingKey)}/children?$qs", server))
        if (excludeAllLeaves) items = items.filter { !isAllEpisodesSeason(it) }
        if (items.isNotEmpty()) return items
        return mapList(server, pms("/playlists/${enc(ratingKey)}/items?includeUserState=1&X-Plex-Container-Size=500", server))
    }

    /** `mapExtrasList`: provider / library extras as `clip` items, without the parent or repeats. */
    fun mapExtrasList(server: PlexServer, rows: List<JSONObject>, parentKey: String = ""): List<JSONObject> {
        val mapper = PlexItemMapper(server)
        val seen = HashSet<String>()
        return rows.map { meta ->
            val key = mapper.extraRatingKey(meta)
            val copy = JSONObject(meta.toString())
            copy.put("ratingKey", key)
            copy.put("type", "clip")
            val rawType = Js.str(meta.opt("type")).lowercase()
            copy.put("extraType",
                if (!Js.isNullish(meta.opt("extraType"))) meta.opt("extraType")
                else if (rawType == "trailer" || Js.str(meta.opt("type")) == "5") 1 else meta.opt("extraType") ?: JSONObject.NULL)
            copy.put("subtype", if (Js.truthy(meta.opt("subtype"))) meta.opt("subtype") else if (rawType == "trailer") "trailer" else meta.opt("subtype") ?: JSONObject.NULL)
            mapper.mapItem(copy)
        }.filter { item ->
            val key = Js.str(item.opt("ratingKey"))
            if (key.isEmpty() || key == parentKey || !seen.add(key)) false else true
        }
    }

    fun loadItemExtras(ratingKey: String, server: PlexServer, parentMeta: JSONObject?): List<JSONObject> {
        var rows = extractExtraMetas(pms("/library/metadata/${enc(ratingKey)}/extras?includeGuids=1", server, 8000))
        var seed = parentMeta
        if (rows.isEmpty()) {
            val withExtras = pms("/library/metadata/${enc(ratingKey)}?includeExtras=1&includeGuids=1", server, 8000)
            rows = extractExtraMetas(withExtras)
            seed = seed ?: Js.list(PlexClient.containerOf(withExtras).opt("Metadata")).firstOrNull()
        }
        if (rows.isEmpty() && seed != null) {
            rows = extractExtraMetas(JSONObject().put("MediaContainer", JSONObject().put("Metadata", JSONArray().put(seed))))
        }
        if (rows.isEmpty()) {
            val guidKey = plexGuidRatingKey(seed)
            if (guidKey.isNotEmpty()) {
                val token = accountToken(server).trim()
                if (token.isNotEmpty()) {
                    rows = extractExtraMetas(provider("https://metadata.provider.plex.tv/library/metadata/${enc(guidKey)}/extras?includeGuids=1", token))
                }
            }
        }
        return mapExtrasList(server, rows, ratingKey)
    }

    /** `resolvePlayableEpisode`: the next unwatched episode of a show / season, else its first. */
    fun resolvePlayableEpisode(ratingKey: String, server: PlexServer, seedType: String): JSONObject? {
        if (seedType.isNotEmpty() && seedType != "show" && seedType != "season") return null
        val next = mapList(server, pms("/library/metadata/${enc(ratingKey)}/allLeaves?unwatched=1&includeUserState=1&X-Plex-Container-Start=0&X-Plex-Container-Size=1", server)).firstOrNull()
        if (next != null && next.optString("type") == "episode") return next
        val row = mapList(server, pms("/library/metadata/${enc(ratingKey)}/allLeaves?includeUserState=1&X-Plex-Container-Start=0&X-Plex-Container-Size=1", server)).firstOrNull()
        return if (row != null && row.optString("type") == "episode") row else null
    }

    /** `enrichProviderRatings`: IMDb / Rotten Tomatoes scores from Plex's metadata service, cached per title. */
    fun enrichProviderRatings(meta: JSONObject, server: PlexServer): JSONObject? {
        val guidKey = plexMetadataGuidKey(meta)
        if (guidKey.isEmpty()) return null
        if (providerRatings.containsKey(guidKey)) return providerRatings[guidKey]
        var found: JSONObject? = null
        for (token in providerTokens(server).map { it.trim() }.filter { it.isNotEmpty() }.distinct()) {
            val row = Js.list(PlexClient.containerOf(provider("https://metadata.provider.plex.tv/library/metadata/${enc(guidKey)}", token)).opt("Metadata")).firstOrNull() ?: continue
            val copy = JSONObject(row.toString()).put("type", meta.opt("type") ?: JSONObject.NULL)
            val ratings = PlexMapping.mapRatings(copy).getJSONObject("ratings")
            if (ratings.keys().asSequence().any { Js.truthy(ratings.opt(it)) }) { found = ratings; break }
        }
        providerRatings[guidKey] = found
        return found
    }

    /** `enrichCommonSenseMedia`: embedded age rating, then the PMS tag key, then metadata.provider. */
    fun enrichCommonSenseMedia(meta: JSONObject, server: PlexServer): JSONObject? {
        val local = PlexMapping.mapCommonSenseMedia(meta)
        if (local != null && Js.truthy(local.opt("ageLabel"))) return local
        val csm = meta.opt("CommonSenseMedia")
        val root = Js.list(csm).firstOrNull() ?: (csm as? JSONObject)
        val csmKey = Js.str(root?.opt("key")).trim()
        if (csmKey.startsWith("/")) {
            val data = try { client.pms(csmKey, server, 4000) } catch (_: Exception) { null }
            val c = PlexClient.containerOf(data)
            val node = Js.list(c.opt("CommonSenseMedia")).firstOrNull()
                ?: Js.list(data?.opt("CommonSenseMedia")).firstOrNull()
                ?: (if (data != null && data.has("AgeRating")) data else null)
                ?: root
            val fromKey = PlexMapping.mapCommonSenseMediaRoot(node)
            if (fromKey != null && Js.truthy(fromKey.opt("ageLabel"))) return fromKey
        }
        val guidKey = plexMetadataGuidKey(meta)
        if (guidKey.isEmpty()) return local
        for (token in providerTokens(server).map { it.trim() }.filter { it.isNotEmpty() }.distinct()) {
            val data = provider("https://metadata.provider.plex.tv/library/metadata/${enc(guidKey)}/commonsensemedia", token)
            val c = PlexClient.containerOf(data)
            val node = Js.list(c.opt("CommonSenseMedia")).firstOrNull() ?: Js.list(data?.opt("CommonSenseMedia")).firstOrNull() ?: data
            val fromProvider = PlexMapping.mapCommonSenseMediaRoot(node)
            if (fromProvider != null && Js.truthy(fromProvider.opt("ageLabel"))) return fromProvider
        }
        return local
    }

    private val tmdbScores = java.util.concurrent.ConcurrentHashMap<String, JSONObject>()
    private val tmdbNone = java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap<String, Boolean>())

    /** {value, percent} from TMDB's vote average (needs a few votes); null when there is no key or no score. Kept for the session. */
    private fun tmdbScore(kind: String, id: String): JSONObject? {
        val k = "$kind/$id"
        tmdbScores[k]?.let { return it }
        if (k in tmdbNone) return null
        val key = tmdbKey().trim()
        if (key.isEmpty()) return null
        val found = try {
            transport.get("https://api.themoviedb.org/3/$k?api_key=${java.net.URLEncoder.encode(key, "UTF-8")}", emptyMap(), 3000)?.let { JSONObject(it) }
        } catch (_: Exception) { return null }
        val v = found?.optDouble("vote_average", 0.0) ?: 0.0
        if (found == null || v <= 0.0 || found.optInt("vote_count", 0) < 5) { tmdbNone.add(k); return null }
        return JSONObject().put("value", Math.round(v * 10) / 10.0).put("percent", Math.round(v * 10).toInt()).also { tmdbScores[k] = it }
    }

    private fun <T> later(block: () -> T): java.util.concurrent.Future<T> = pool.submit(Callable { block() })

    private fun nonEmpty(v: Any?) = v is JSONArray && v.length() > 0
    private fun nul(v: Any?): Any = v ?: JSONObject.NULL

    /** [light]: only what a billboard needs (scores, studio marks, age rating): no children, extras or next-up. */
    fun item(key: String, serverId: String?, light: Boolean = false): JSONObject {
        val server = resolveServer(serverId, key) ?: throw PlexHttpException(0, "No Plex server")
        val mapper = PlexItemMapper(server)
        val meta = metadata(key, server)
        val item = mapper.mapItem(meta)
        val ownKey = Js.str(item.opt("ratingKey"))
        if (ownKey.isNotEmpty()) owners[ownKey] = server.id
        val type = Js.str(item.opt("type"))
        // every slow lookup starts now, side by side: the provider scores (IMDb / Rotten Tomatoes), the show, its children, the age rating
        val providerF = later { if ((type == "episode" || type == "movie" || type == "show") && Js.truthy(item.optJSONObject("ratings")?.opt("imdb")).not() && Js.truthy(item.optJSONObject("ratings")?.opt("rottenTomatoes")).not()) try { enrichProviderRatings(meta, server) } catch (_: Exception) { null } else null }
        val showKey = when (type) { "season" -> Js.str(item.opt("parentRatingKey")); "episode" -> Js.str(item.opt("grandparentRatingKey")); else -> "" }

        val showMetaF = later { if (showKey.isNotEmpty() && (type == "season" || type == "episode")) try { metadata(showKey, server) } catch (_: Exception) { null } else null }
        val childrenF = later {
            if (light) emptyList() else when {
                type == "show" || type == "artist" -> childrenOf(key, server, excludeAllLeaves = true)
                type == "season" || type == "album" -> childrenOf(key, server)
                type == "track" && Js.truthy(item.opt("parentRatingKey")) -> childrenOf(Js.str(item.opt("parentRatingKey")), server)
                else -> emptyList()
            }
        }
        val extrasF = later { if (!light && (type == "movie" || type == "show")) try { loadItemExtras(key, server, meta) } catch (_: Exception) { emptyList() } else emptyList() }
        val onDeckF = later { if (!light && (type == "show" || type == "season")) resolvePlayableEpisode(key, server, type) else null }

        val csmF = later { if (type == "movie" || type == "show" || type == "season" || type == "episode") { val csmMeta = if (type == "movie" || type == "show") meta else (showMetaF.get() ?: meta); try { enrichCommonSenseMedia(csmMeta, server) } catch (_: Exception) { null } } else null }
        if (type == "episode" || type == "movie" || type == "show") {
            val ratings0 = item.optJSONObject("ratings")
            if (ratings0?.opt("imdb").let { !Js.truthy(it) } && ratings0?.opt("rottenTomatoes").let { !Js.truthy(it) }) {
                val extra = try { providerF.get() } catch (_: Exception) { null }
                if (extra != null) {
                    val merged = JSONObject(ratings0?.toString() ?: "{}")
                    for (name in extra.keys().asSequence().toList()) {
                        val value = extra.opt(name)
                        if (Js.truthy(value) && !Js.truthy(merged.opt(name))) merged.put(name, value)
                    }
                    item.put("ratings", merged)
                }
            }
        }
        val ratingsNow = item.optJSONObject("ratings")
        val ratingsEmpty = ratingsNow == null || ratingsNow.keys().asSequence().none { Js.truthy(ratingsNow.opt(it)) }
        val showMeta = showMetaF.get()
        if (showMeta != null) {
            val showItem = mapper.mapItem(showMeta)
            if (!Js.truthy(item.opt("showTitle"))) item.put("showTitle", Js.orNull(showItem.opt("title")))
            if (!Js.truthy(item.opt("logo")) && Js.truthy(showItem.opt("logo"))) item.put("logo", showItem.opt("logo"))
            if (!Js.truthy(item.opt("art")) && Js.truthy(showItem.opt("art"))) item.put("art", showItem.opt("art"))
            if (Js.truthy(showItem.opt("studio"))) item.put("studio", showItem.opt("studio"))
            if (nonEmpty(showItem.opt("studioLabels"))) item.put("studioLabels", showItem.opt("studioLabels"))
            if (nonEmpty(showItem.opt("networkLabels"))) item.put("networkLabels", showItem.opt("networkLabels"))
            if (!Js.truthy(item.optJSONObject("commonSenseMedia")?.opt("ageLabel")) && Js.truthy(showItem.optJSONObject("commonSenseMedia")?.opt("ageLabel"))) {
                item.put("commonSenseMedia", showItem.opt("commonSenseMedia"))
            }
            if (ratingsEmpty && Js.truthy(showItem.opt("ratings"))) item.put("ratings", showItem.opt("ratings"))
            // an episode / season has only some of the scores (IMDb, say): the sources it lacks show the series' own
            else if (Js.truthy(showItem.opt("ratings")) && (type == "episode" || type == "season")) {
                val own = item.optJSONObject("ratings") ?: JSONObject().also { item.put("ratings", it) }
                val up = showItem.optJSONObject("ratings")
                if (up != null) for (k in up.keys()) if (!Js.truthy(own.opt(k)) && Js.truthy(up.opt(k))) own.put(k, up.opt(k))
            }
            val ie = item.optJSONObject("externalIds")
            val se = showItem.optJSONObject("externalIds")
            if (Js.truthy(showItem.opt("tmdbId"))) {
                item.put("showTmdbId", showItem.opt("tmdbId"))
                item.put("tmdbId", showItem.opt("tmdbId"))
                item.put("externalIds", JSONObject()
                    .put("imdb", Js.first(ie?.opt("imdb"), se?.opt("imdb")) ?: JSONObject.NULL)
                    .put("tmdb", showItem.opt("tmdbId"))
                    .put("tvdb", Js.first(ie?.opt("tvdb"), se?.opt("tvdb")) ?: JSONObject.NULL))
            } else if (!Js.truthy(ie?.opt("imdb")) && !Js.truthy(ie?.opt("tmdb")) && !Js.truthy(ie?.opt("tvdb"))) {
                item.put("externalIds", nul(showItem.opt("externalIds")))
                item.put("tmdbId", nul(showItem.opt("tmdbId")))
            }
        }
        // Plex gave no TMDB score (a show or episode it has no rating tags for): TMDB's own vote average, of the show for an episode / season
        if (type == "movie" || type == "show" || type == "season" || type == "episode") {
            val have = item.optJSONObject("ratings")?.opt("tmdb")
            val tid = Js.str(item.opt("tmdbId"))
            if (!Js.truthy(have) && tid.isNotEmpty() && tid.all { it.isDigit() }) tmdbScore(if (type == "movie") "movie" else "tv", tid)?.let { score ->
                val r = item.optJSONObject("ratings") ?: JSONObject().also { item.put("ratings", it) }
                r.put("tmdb", score)
            }
        }
        csmF.get()?.let { csm -> if (Js.truthy(csm.opt("ageLabel"))) item.put("commonSenseMedia", csm) }
        val children = childrenF.get()
        val extras = try { extrasF.get() } catch (_: Exception) { emptyList() }
        val onDeck = onDeckF.get()
        listOf(children, extras).flatten().plus(listOfNotNull(onDeck)).forEach { row ->
            val k = Js.str(row.opt("ratingKey"))
            if (k.isNotEmpty()) owners[k] = server.id
        }
        return JSONObject()
            .put("item", item)
            .put("children", JSONArray(children))
            .put("extras", JSONArray(extras))
            .put("related", JSONArray())
            .put("onDeck", onDeck ?: JSONObject.NULL)
    }
}
