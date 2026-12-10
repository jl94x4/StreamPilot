package com.servermanagerportal.mediaplayer.data

import org.json.JSONArray
import org.json.JSONObject
import java.net.URLDecoder
import java.util.concurrent.ConcurrentHashMap

/**
 * `GET /api/media-player/libraries/{key}`: one page of a library, ported from plexDirect.ts. Filters and sort go
 * to Plex as query parameters; a letter jump finds where that title-sort letter starts (binary search over the
 * sorted library) and returns the titles around it.
 */
class LibraryBrowse(
    private val client: PlexClient,
    private val state: PlexState,
) {
    companion object {
        private val FACETS = listOf(
            "genre", "decade", "year", "contentRating", "resolution", "studio", "network", "country", "collection",
            "audioLanguage", "subtitleLanguage", "actor", "director", "writer", "producer", "label",
        )
        private val FILTER_STAMP_KEYS = FACETS + listOf(
            "unwatched", "filters", "hdr", "duplicate", "videoCodec", "audioCodec", "audioLayout", "dovi", "hdr10plus", "atmos",
            "mediaBitrate>>", "mediaBitrate<<",
        )

        /** Absolute library index where a title-sort letter begins, per server / section / letter / filters. */
        private val letterOrigin = ConcurrentHashMap<String, Int>()
        fun clearCaches() = letterOrigin.clear()

        /** `sectionAllType`: Plex's /all needs a type; only movie, show and artist lists are safe. */
        fun sectionAllType(type: String) = when (type) { "show" -> "2"; "movie" -> "1"; "artist" -> "8"; else -> "" }

        /** `letterCharOf`: a jump key (a letter, or a char code for symbols) as a character, "" when unusable. */
        fun letterCharOf(raw: String): String {
            val value = raw.trim()
            if (value.isEmpty() || value.length > 8 || Regex("[&=\\s/]").containsMatchIn(value)) return ""
            if (Regex("^\\d+$").matches(value)) {
                val code = value.toLongOrNull() ?: return ""
                return if (code in 32..126) code.toInt().toChar().toString() else ""
            }
            return value
        }

        fun letterRank(letter: String): Int {
            val ch = letter.trim().uppercase().firstOrNull() ?: return 0
            return if (ch in 'A'..'Z') ch - '@' else 0
        }

        /** `sortTitleHead`: "The Matrix" is filed under M. */
        fun sortTitleHead(title: Any?) = Js.str(title).replace(Regex("^(the|a|an)\\s+", RegexOption.IGNORE_CASE), "").trim()

        fun titleLetterRank(title: Any?): Int {
            val head = sortTitleHead(title).firstOrNull()?.uppercaseChar() ?: return 0
            return if (head in 'A'..'Z') head - '@' else 0
        }

        /** `applyLibraryMediaFilters`: codec / channel pass through; "min-max" Mbps becomes mediaBitrate>> / <<. */
        fun applyMediaFilters(params: PlexQuery, query: Map<String, String>) {
            for (key in listOf("videoCodec", "audioCodec", "audioLayout")) {
                val v = (query[key] ?: "").trim()
                if (v.isNotEmpty()) params.set(key, v)
            }
            for (key in listOf("dovi", "hdr10plus", "atmos")) if (query[key] == "1") params.set(key, "1")
            val range = Regex("^(\\d*)-(\\d*)$").find((query["bitrate"] ?: "").trim())
            if (range != null) {
                val (lo, hi) = range.destructured
                val min = lo.toDoubleOrNull() ?: 0.0
                val max = hi.toDoubleOrNull() ?: 0.0
                if (lo.isNotEmpty() && min > 0) params.set("mediaBitrate>>", (min * 1_000_000).toLong().toString())
                if (hi.isNotEmpty() && max > 0) params.set("mediaBitrate<<", (max * 1_000_000).toLong().toString())
            }
        }
    }

    /** `splitLibraryKey`: `serverId::sectionId`, or a bare section id on the primary server. */
    fun splitKey(raw: String): Pair<PlexServer?, String> {
        val key = try { URLDecoder.decode(raw.replace("+", "%2B"), "UTF-8") } catch (_: Exception) { raw }
        val cut = key.indexOf("::")
        val all = state.allServers()
        val primary = enabledOf(all, state.enabledIds()).firstOrNull()
        if (cut <= 0) return primary to key
        val id = key.substring(0, cut)
        return (all.firstOrNull { it.id == id } ?: primary) to key.substring(cut + 2)
    }

    private fun mapList(server: PlexServer?, data: JSONObject?): List<JSONObject> =
        PlexItemMapper(server).mapList(data).let { a -> (0 until a.length()).map { a.getJSONObject(it) } }

    private fun pms(server: PlexServer, path: String, timeoutMs: Int = 8000): JSONObject? =
        try { client.pms(path, server, timeoutMs) } catch (_: Exception) { null }

    private fun enc(s: String) = java.net.URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    fun browse(libraryKey: String, query: Map<String, String>): JSONObject {
        val (server, section) = splitKey(libraryKey)
        server ?: throw PlexHttpException(0, "No Plex server")
        val sections = client.mapSections(client.pms("/library/sections", server))
        val sectionRow = sections.firstOrNull { it.key == section }
        val start = query["start"] ?: "0"
        val size = query["size"] ?: "50"
        val params = PlexQuery()
        params.set("X-Plex-Container-Start", start)
        params.set("X-Plex-Container-Size", size)
        params.set("includeGuids", "1")
        query["sort"]?.takeIf { it.isNotEmpty() }?.let { params.set("sort", it) }
        for (facet in FACETS) {
            val v = (query[facet] ?: "").trim()
            if (v.isNotEmpty()) params.set(facet, v)
        }
        if (query["inProgress"] == "1") params.set("filters", "inProgress=1") else if (query["unwatched"] == "1") params.set("unwatched", "1")
        if (query["hdr"] == "1") params.set("hdr", "1")
        if (query["duplicate"] == "1") params.set("duplicate", "1")
        applyMediaFilters(params, query)
        val letter = letterCharOf(query["letter"] ?: "")
        val pinnedType = sectionAllType(sectionRow?.type ?: "")
        if (pinnedType.isNotEmpty()) params.set("type", pinnedType)
        val listPath = "/library/sections/${enc(section)}/all?"
        var data: JSONObject? = null
        var items: List<JSONObject> = emptyList()
        var windowOffset = maxOf(0, Js.number(start).let { if (it.isNaN()) 0.0 else it }.toInt())

        if (letter.isNotEmpty() && pinnedType.isNotEmpty()) {
            if (params.get("sort").isNullOrEmpty() || params.get("sort") == "titleSort") params.set("sort", "titleSort:asc")
            val pageStart = maxOf(0, Js.number(start).let { if (it.isNaN()) 0.0 else it }.toInt())
            val pageSize = maxOf(1, Js.number(size).let { if (it.isNaN() || it == 0.0) 50.0 else it }.toInt())
            val wantedRank = letterRank(letter)
            val wantedUpper = letter.uppercase()
            val filterStamp = FILTER_STAMP_KEYS.joinToString("|") { params.get(it) ?: "" }
            val cacheKey = "${server.id}:$section:$wantedUpper:$filterStamp"
            fun isWanted(rows: List<JSONObject>): Boolean {
                if (rows.isEmpty()) return false
                val rank = titleLetterRank(rows[0].opt("title"))
                return if (wantedUpper == "#") rank == 0 else rank == wantedRank
            }
            fun loadAt(index: Int, count: Int): JSONObject? {
                val next = PlexQuery.parse(params.toString())
                next.set("X-Plex-Container-Start", maxOf(0, index).toString())
                next.set("X-Plex-Container-Size", maxOf(1, count).toString())
                next.remove("firstCharacter")
                return pms(server, "$listPath$next", 8000)
            }

            var origin: Int? = if (wantedUpper == "#") 0 else letterOrigin[cacheKey]
            var searchable = wantedUpper == "#" || origin != null
            if (origin == null) {
                val probe = loadAt(0, 1)
                val total = Js.number(PlexClient.containerOf(probe).opt("totalSize")).let { if (it.isNaN()) 0.0 else it }
                searchable = total.isFinite() && total > 0
                var lo = 0
                var hi = if (searchable) total.toInt() else 0
                var probes = 0
                while (lo < hi && probes < 18) {
                    val mid = (lo + hi) / 2
                    probes += 1
                    val row = mapList(server, loadAt(mid, 1)).firstOrNull()
                    if (row == null) { hi = mid; continue }
                    if (titleLetterRank(row.opt("title")) < wantedRank) lo = mid + 1 else hi = mid
                }
                origin = lo
                val landed = mapList(server, loadAt(origin, 1))
                if (searchable && landed.isNotEmpty() && !isWanted(landed)) {
                    origin = -1
                } else if (searchable && origin > 0 && isWanted(landed)) {
                    var back: Int = origin
                    var step = 0
                    while (step < 8 && back > 0) {
                        val prevIndex = maxOf(0, back - pageSize)
                        val prevPage = mapList(server, loadAt(prevIndex, pageSize))
                        var firstWanted = -1
                        for (i in prevPage.indices) {
                            val rank = titleLetterRank(prevPage[i].opt("title"))
                            val match = if (wantedUpper == "#") rank == 0 else rank == wantedRank
                            if (match) { if (firstWanted < 0) firstWanted = i } else if (firstWanted >= 0) break
                        }
                        if (firstWanted < 0) break
                        back = prevIndex + firstWanted
                        if (prevIndex == 0) break
                        step += 1
                    }
                    origin = back
                }
                if (searchable && origin >= 0) letterOrigin[cacheKey] = origin
            }
            if (searchable && origin != null && origin >= 0) {
                if (pageStart == 0 && origin > 0) {
                    val beforeCount = minOf(origin, pageSize)
                    val beforeData = loadAt(origin - beforeCount, beforeCount)
                    val atData = loadAt(origin, pageSize)
                    val beforeItems = mapList(server, beforeData)
                    val atItems = mapList(server, atData)
                    items = beforeItems + atItems
                    data = atData ?: beforeData
                    windowOffset = origin - beforeItems.size
                    if (atItems.isNotEmpty() && !isWanted(atItems)) {
                        letterOrigin.remove(cacheKey)
                        data = emptyContainer()
                        items = emptyList()
                        windowOffset = 0
                    }
                } else {
                    data = loadAt(origin + pageStart, pageSize)
                    items = mapList(server, data)
                    windowOffset = origin + pageStart
                    if (pageStart == 0 && items.isNotEmpty() && !isWanted(items)) {
                        letterOrigin.remove(cacheKey)
                        data = emptyContainer()
                        items = emptyList()
                        windowOffset = 0
                    }
                }
            }
            if (data == null) { data = emptyContainer(); items = emptyList(); windowOffset = 0 }
        } else if (letter.isNotEmpty()) {
            data = emptyContainer(); items = emptyList(); windowOffset = 0
        } else {
            data = client.pms("$listPath$params", server)
            items = mapList(server, data)
        }
        val container = PlexClient.containerOf(data)
        val total = Js.first(container.opt("totalSize"), container.opt("size")).let { Js.number(it ?: 0).let { n -> if (n.isNaN()) 0.0 else n } }
        return JSONObject()
            .put("title", sectionRow?.title?.takeIf { it.isNotEmpty() } ?: "Library")
            .put("type", sectionRow?.type?.takeIf { it.isNotEmpty() } ?: "movie")
            .put("total", Js.json(total))
            .put("offset", windowOffset)
            .put("items", JSONArray(items))
    }

    private fun emptyContainer() = JSONObject().put("MediaContainer", JSONObject().put("totalSize", 0))
}
