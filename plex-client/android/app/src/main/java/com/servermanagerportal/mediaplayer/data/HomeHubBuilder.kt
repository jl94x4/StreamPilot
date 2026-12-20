package com.servermanagerportal.mediaplayer.data

import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.net.URLDecoder

/**
 * Turns Plex hub JSON into Home rows: `hubsFrom` and the helpers it uses in plexDirect.ts.
 * [seasonPoster] is the `continueWatchingSeasonPoster` Home setting. [shuffler] is injectable for tests.
 */
class HomeHubBuilder(
    private val server: PlexServer,
    private val many: Boolean,
    private val seasonPoster: Boolean = false,
    private val shuffler: (List<JSONObject>) -> List<JSONObject> = { it.shuffled() },
) {
    private val nul = JSONObject.NULL
    private val mapper = PlexItemMapper(server)

    // ---- paths and section ids -------------------------------------------------------------

    /** `plexListPath`: a library / hubs / playlists path out of a Plex pin key or URL, or "". */
    fun plexListPath(value: Any?): String {
        var raw = Js.str(value).trim()
        if (raw.isEmpty()) return ""
        if (Regex("^https?://", RegexOption.IGNORE_CASE).containsMatchIn(raw)) {
            raw = try {
                val u = URI(raw)
                (u.rawPath ?: "") + (u.rawQuery?.let { "?$it" } ?: "")
            } catch (_: Exception) {
                return ""
            }
        }
        val starts = listOf(raw.indexOf("/library/"), raw.indexOf("/hubs/"), raw.lowercase().indexOf("/playlists")).filter { it >= 0 }
        if (starts.isNotEmpty()) raw = raw.substring(starts.min())
        if (!raw.startsWith("/library/") && !raw.startsWith("/hubs/") && !raw.lowercase().startsWith("/playlists")) return ""
        if (raw.contains("..") || raw.contains("\\")) return ""
        return raw
    }

    /** `isRecentListHub`. */
    fun isRecentListHub(hub: JSONObject, path: String = ""): Boolean {
        val blob = "${Js.str(hub.opt("hubIdentifier"))} ${Js.str(hub.opt("key"))} ${Js.str(hub.opt("hubKey"))} ${Js.str(hub.opt("title"))} $path"
        return Regex("recent", RegexOption.IGNORE_CASE).containsMatchIn(blob) &&
            !Regex("continue|ondeck|on[.\\s_-]?deck", RegexOption.IGNORE_CASE).containsMatchIn(blob)
    }

    fun bareSectionId(value: Any?) = Js.str(value).replace(Regex("\\D"), "")

    private fun firstMatch(text: String, vararg patterns: String): String {
        for (p in patterns) Regex(p, RegexOption.IGNORE_CASE).find(text)?.let { return it.groupValues[1] }
        return ""
    }

    fun sectionIdFromHubPath(text: String): String =
        bareSectionId(firstMatch(text, "/library/sections/(\\d+)")).ifEmpty {
            bareSectionId(firstMatch(text, "/hubs/sections/(\\d+)")).ifEmpty {
                bareSectionId(firstMatch(text, "[?&](?:sectionID|sectionId)=(\\d+)")).ifEmpty {
                    bareSectionId(firstMatch(text, "recentlyadded\\.(\\d+)"))
                }
            }
        }

    /** `dominantItemSectionId`: the one section that owns the items (unanimous among tagged, else a strict majority). */
    fun dominantItemSectionId(items: List<JSONObject>): String {
        val counts = LinkedHashMap<String, Int>()
        var tagged = 0
        for (item in items) {
            val id = bareSectionId(item.opt("librarySectionID"))
            if (id.isEmpty()) continue
            tagged += 1
            counts[id] = (counts[id] ?: 0) + 1
        }
        if (tagged == 0) return ""
        var best = ""
        var most = 0
        for ((id, c) in counts) if (c > most) { best = id; most = c }
        return if (best.isNotEmpty() && (most == tagged || most * 2 > items.size)) best else ""
    }

    fun withSectionId(items: List<JSONObject>, sectionId: String): List<JSONObject> {
        val id = bareSectionId(sectionId)
        if (id.isEmpty()) return items
        return items.map { if (bareSectionId(it.opt("librarySectionID")).isNotEmpty()) it else JSONObject(it.toString()).put("librarySectionID", id) }
    }

    /** `stampMappedHubSection`: attach librarySectionID as soon as hubs are mapped so Library order can rank collection pins. */
    fun stampMappedHubSection(hub: JSONObject): JSONObject {
        val items = Js.list(hub.opt("items"))
        val existing = bareSectionId(hub.opt("librarySectionID"))
        val fromPath = sectionIdFromHubPath("${Js.str(hub.opt("hubKey"))} ${Js.str(hub.opt("identifier"))}")
        val sectionId = existing.ifEmpty { fromPath.ifEmpty { dominantItemSectionId(items) } }
        if (sectionId.isEmpty()) return hub
        return JSONObject(hub.toString()).put("librarySectionID", sectionId).put("items", JSONArray(withSectionId(items, sectionId)))
    }

    fun collectionRatingKeyFromHub(hub: JSONObject): String {
        val blob = listOf("key", "hubKey", "hubIdentifier").joinToString(" ") { Js.str(hub.opt(it)) }
        if (!Regex("collection", RegexOption.IGNORE_CASE).containsMatchIn(blob)) return ""
        return firstMatch(blob, "/library/collections/(\\d+)", "collection[./_-](\\d+)")
    }

    /** `isRandomOrderSource`: a hub (or path text) Plex marks as shuffled. */
    fun isRandomOrderSource(value: Any?): Boolean {
        if (value is JSONObject) {
            val ident = Js.str(Js.first(value.opt("hubIdentifier"), value.opt("identifier")))
            if (Regex("(^|[.\\-_])random([.\\-_]|$)", RegexOption.IGNORE_CASE).containsMatchIn(ident)) return true
        }
        var text = if (value is String) value else if (value == null) "" else value.toString()
        repeat(2) {
            val next = try { URLDecoder.decode(text.replace("+", "%2B"), "UTF-8") } catch (_: Exception) { return@repeat }
            if (next == text) return@repeat
            text = next
        }
        return Regex("\\bsort\\W{0,6}random\\b", RegexOption.IGNORE_CASE).containsMatchIn(text) ||
            Regex("\\bcollectionsort\\W{0,6}random\\b", RegexOption.IGNORE_CASE).containsMatchIn(text)
    }

    /** `withPlexSortParam`: add a sort to a (possibly `serverId::`-prefixed) path; random always replaces. */
    fun withPlexSortParam(path: String, sort: String): String {
        val raw = path.trim()
        val want = sort.trim()
        if (raw.isEmpty() || want.isEmpty()) return raw
        val split = Regex("^([^/]+)::(/.+)$").find(raw)
        val prefix = if (split != null) "${split.groupValues[1]}::" else ""
        val rest = if (split != null) split.groupValues[2] else raw
        val q = rest.indexOf('?')
        val pathname = if (q >= 0) rest.substring(0, q) else rest
        val params = PlexQuery.parse(if (q >= 0) rest.substring(q + 1) else "")
        if (want.lowercase() == "random" || params.get("sort").isNullOrEmpty()) params.set("sort", want)
        return "$prefix$pathname?$params"
    }

    // ---- card shaping ------------------------------------------------------------------------

    private fun img(path: String?, w: Int, h: Int): String? = PlexImages.imageUrl(server, path, w, h)

    private fun copy(o: JSONObject) = JSONObject(o.toString())

    /** `asRecentlyAddedItem`: show poster and title on the card, episode key and SxxExx kept so a click opens the episode. */
    fun asRecentlyAddedItem(item: JSONObject): JSONObject {
        val type = Js.str(item.opt("type"))
        if (type != "episode" && type != "season") return item
        val showKey = Js.str(if (type == "season") item.opt("parentRatingKey") else Js.first(item.opt("grandparentRatingKey")) ?: "")
            .replace(Regex("\\D"), "")
        val showName = Js.str(
            if (type == "season") Js.first(item.opt("showTitle"), item.opt("seasonTitle"), item.opt("title"))
            else Js.first(item.opt("showTitle"), item.opt("title")),
        ).trim()
        val episodeTitle = if (type == "episode") Js.str(Js.first(item.opt("episodeTitle"), item.opt("title"))).trim() else ""
        val showThumbPath = if (showKey.isNotEmpty()) {
            PlexImages.libraryImagePath(Js.str(item.opt("grandparentThumbPath"))).ifEmpty { "/library/metadata/$showKey/thumb" }
        } else ""
        val out = copy(item)
        out.put("episodeTitle", episodeTitle.ifEmpty { null } ?: Js.orNull(item.opt("episodeTitle")))
        out.put("title", showName.ifEmpty { null } ?: item.opt("title") ?: nul)
        out.put("showTitle", showName.ifEmpty { null } ?: Js.orNull(item.opt("showTitle")))
        val shown = if (showThumbPath.isNotEmpty()) img(showThumbPath, 360, 540) else null
        out.put("thumb", shown ?: item.opt("thumb") ?: nul)
        out.put("cardAspect", "2/3")
        out.put("dedupeKey", Js.first(item.opt("ratingKey"), showKey) ?: showKey)
        return out
    }

    /** `collapseRecentShows`: Plex combines episodes added as one batch; a later add more than 24h away is a new card. */
    fun collapseRecentShows(items: List<JSONObject>, identifier: String, title: String): List<JSONObject> {
        val blob = "$identifier $title"
        if (!Regex("recent", RegexOption.IGNORE_CASE).containsMatchIn(blob) ||
            Regex("continue|ondeck|on[.\\s_-]?deck", RegexOption.IGNORE_CASE).containsMatchIn(blob)
        ) return items
        val dayMs = 24.0 * 60 * 60 * 1000
        val groups = HashMap<String, MutableList<Double>>()
        val out = mutableListOf<JSONObject>()
        for (item in items) {
            if (Js.str(item.opt("type")) != "episode") { out.add(item); continue }
            val showKey = Js.str(Js.first(item.opt("grandparentRatingKey"), item.opt("showPlexGuid"), item.opt("showTitle"))).trim().lowercase()
            val addedAt = Js.numOr0(item.opt("addedAt"))
            val prior = if (showKey.isNotEmpty()) groups[showKey] ?: mutableListOf() else mutableListOf()
            if (showKey.isNotEmpty() && prior.any { addedAt > 0 && it > 0 && Math.abs(addedAt - it) < dayMs }) continue
            if (showKey.isNotEmpty()) { prior.add(addedAt); groups[showKey] = prior }
            out.add(asRecentlyAddedItem(item))
        }
        return out
    }

    /**
     * `asContinueWatchingItem` (without the refreshed-meta variant): Continue cards use the show (or season)
     * poster, never the episode still, and keep stamped thumb paths so poster swaps show up.
     */
    fun asContinueWatchingItem(item: JSONObject, preferSeasonPoster: Boolean, meta: JSONObject? = null): JSONObject {
        if (Js.str(item.opt("type")) != "episode") {
            return if (preferSeasonPoster) copy(item).put("preferSeasonPoster", true) else item
        }
        val episodeKey = Js.str(item.opt("ratingKey")).replace(Regex("\\D"), "")
        val seasonKey = Js.str(item.opt("parentRatingKey")).replace(Regex("\\D"), "")
        val showKey = Js.str(item.opt("grandparentRatingKey")).replace(Regex("\\D"), "")
        val episodeThumbPath = if (meta != null) {
            PlexMapping.stampedThumbPath(Js.str(meta.opt("ratingKey")), meta.opt("thumb"), meta.opt("updatedAt"))
        } else PlexImages.libraryImagePath(Js.str(item.opt("episodeThumb"))).ifEmpty {
            PlexImages.libraryImagePath(Js.str(item.opt("thumbPath"))).ifEmpty { PlexMapping.stampedThumbPath(episodeKey, null) }
        }
        val seasonPath = if (meta != null) PlexImages.libraryImagePath(Js.str(meta.opt("parentThumb")))
            else if (seasonKey.isNotEmpty()) "/library/metadata/$seasonKey/thumb" else ""
        val showPath = if (meta != null) PlexImages.libraryImagePath(Js.str(meta.opt("grandparentThumb")))
            else if (showKey.isNotEmpty()) "/library/metadata/$showKey/thumb" else ""
        // The card's poster uses the stamped path Plex gave (a bare one is served from the server's old resized copy after the poster is changed); the recorded path fields stay as they were
        val stampedSeason = if (meta == null) PlexImages.libraryImagePath(Js.str(item.opt("parentThumbPath"))).ifEmpty { seasonPath } else seasonPath
        val stampedShow = if (meta == null) PlexImages.libraryImagePath(Js.str(item.opt("grandparentThumbPath"))).ifEmpty { showPath } else showPath
        val posterKey = if (preferSeasonPoster && (seasonPath.isNotEmpty() || seasonKey.isNotEmpty())) seasonKey else showKey.ifEmpty { seasonKey }
        val posterPath = if (preferSeasonPoster) stampedSeason.ifEmpty { stampedShow } else stampedShow.ifEmpty { stampedSeason }
        val stampedPoster = posterPath.ifEmpty { PlexMapping.stampedThumbPath(posterKey, null) }
        val showTitle = Js.str(Js.first(meta?.opt("grandparentTitle"), item.opt("showTitle"))).trim()
        val episodeTitle = Js.str(Js.first(meta?.opt("title"), item.opt("episodeTitle"), item.opt("title"))).trim()
        val stamp = Regex("/thumb/(\\d+)").find(stampedPoster)?.groupValues?.get(1)
        val out = copy(item)
        if (preferSeasonPoster) out.put("preferSeasonPoster", true) else out.remove("preferSeasonPoster")
        out.put("episodeTitle", episodeTitle.ifEmpty { null } ?: Js.orNull(item.opt("episodeTitle")))
        out.put("episodeThumb", img(episodeThumbPath, 560, 315) ?: episodeThumbPath.ifEmpty { null } ?: Js.orNull(item.opt("episodeThumb")))
        out.put("title", showTitle.ifEmpty { null } ?: item.opt("title") ?: nul)
        out.put("showTitle", showTitle.ifEmpty { null } ?: Js.orNull(item.opt("showTitle")))
        out.put("thumb", img(stampedPoster, 360, 540) ?: stampedPoster.ifEmpty { null } ?: item.opt("thumb") ?: nul)
        out.put("thumbUpdatedAt", if (stamp != null) Js.json(stamp.toDouble()) else nul)
        out.put("cardAspect", "2/3")
        out.put("parentThumbPath", seasonPath.ifEmpty { null } ?: Js.orNull(item.opt("parentThumbPath")))
        out.put("grandparentThumbPath", showPath.ifEmpty { null } ?: Js.orNull(item.opt("grandparentThumbPath")))
        return out
    }

    // ---- hubsFrom ------------------------------------------------------------------------------

    private fun hubRows(hub: JSONObject): List<JSONObject> {
        val metadata = Js.list(hub.opt("Metadata"))
        if (metadata.isNotEmpty()) return metadata
        val video = Js.list(hub.opt("Video"))
        if (video.isNotEmpty()) return video
        return Js.list(hub.opt("Directory"))
    }

    /** `hubsFrom`: every Plex hub in a response as a Home row; empty or untitled hubs are dropped. */
    fun hubsFrom(data: JSONObject?): List<JSONObject> {
        val hubs = Js.list(PlexClient.containerOf(data).opt("Hub"))
        return hubs.map { hub ->
            val rows = hubRows(hub)
            val identifier = Js.str(Js.first(hub.opt("hubIdentifier"), hub.opt("key"), hub.opt("title")))
            val title = Js.str(Js.first(hub.opt("title"), identifier, "Hub"))
            val mappedAll = mapper.mapList(JSONObject().put("MediaContainer", JSONObject().put("Metadata", JSONArray(rows))))
            val mapped = collapseRecentShows((0 until mappedAll.length()).map { mappedAll.getJSONObject(it) }, identifier, title)
            val hubKind = Js.str(hub.opt("type")).lowercase()
            val idLower = identifier.lowercase()
            val movieOrShowHub = Regex("^(movie|show|tv)\\.").containsMatchIn(idLower) ||
                Regex("(^|[.\\s_-])(movie|show|tv|film)([.\\s_-]|collection)").containsMatchIn(idLower)
            val musicHub = !movieOrShowHub && (Regex("^(artist|album|track|audio)$").matches(hubKind) ||
                Regex("^(artist|music|album)\\.").containsMatchIn(idLower))
            val isContinue = HomeHubs.continueHub(JSONObject().put("identifier", identifier).put("title", title))
            val items = mapped.map { item ->
                val itemType = Js.str(item.opt("type")).lowercase()
                val movieOrShowItem = Regex("^(movie|show|season|episode|collection)$").matches(itemType)
                val next = if (musicHub && !movieOrShowItem) copy(item).put("cardAspect", "square") else item
                if (!isContinue) next else asContinueWatchingItem(next, isContinue && seasonPoster)
            }
            val listPath = plexListPath(hub.opt("key")).ifEmpty { plexListPath(hub.opt("hubKey")) }
            val pathOnly = listPath.substringBefore('?')
            val random = isRandomOrderSource(hub) || isRandomOrderSource(listPath)
            var hubPath = if (pathOnly.startsWith("/library/") || pathOnly.startsWith("/hubs/") || pathOnly.startsWith("/playlists")) listPath else ""
            if (random && hubPath.isNotEmpty()) hubPath = withPlexSortParam(hubPath, "random")
            val row = JSONObject()
                .put("title", Js.str(Js.first(hub.opt("title"), identifier, "Hub")))
                .put("identifier", identifier)
                .put("items", JSONArray(if (random && items.size > 1) shuffler(items) else items))
                .put("hubKey", if (hubPath.isNotEmpty()) (if (many) "${server.id}::$hubPath" else hubPath) else nul)
                .put("collectionRatingKey", collectionRatingKeyFromHub(hub).ifEmpty { null } ?: nul)
                .put("serverId", server.id)
            if (random) row.put("randomOrder", true)
            stampMappedHubSection(row)
        }.filter { (it.opt("items") as JSONArray).length() > 0 && Js.str(it.opt("title")).isNotEmpty() }
    }
}
