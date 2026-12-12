package com.servermanagerportal.mediaplayer.data

import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.Executors

/**
 * Fills Home rows by asking Plex for what the inline hub left out, and pages Recently Added:
 * `fillPlexHomeHub`, `pinnedHubs`, `loadCollapsedRecentlyAdded` and friends in plexDirect.ts.
 */
class HomeHubFiller(
    private val client: PlexClient,
    private val server: PlexServer,
    private val many: Boolean,
    seasonPoster: Boolean = false,
    shuffler: (List<JSONObject>) -> List<JSONObject> = { it.shuffled() },
) {
    private val builder = HomeHubBuilder(server, many, seasonPoster, shuffler)
    private val mapper = PlexItemMapper(server)
    private val shuffle = shuffler
    private val nul = JSONObject.NULL

    companion object {
        const val RECENT_SECTION_MIN = 8
        const val RECENT_ROW_TARGET = 24
        const val RECENT_PAGE_SIZE = 200
        const val RECENT_MAX_ITEMS = 1200
        private const val RECENT_CACHE_MS = 10 * 60 * 1000L
        /** A library's paged Recently Added list from the last full read ("server:section" to when and what), so a quick pass can fill thin rows without paging again. */
        private val recentCache = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, List<JSONObject>>>()
    }

    /** `mapPool`: run [run] over [rows] with at most [limit] in flight, keeping the result order. */
    fun <T, R> mapPool(rows: List<T>, limit: Int, run: (T) -> R): List<R> {
        if (rows.isEmpty()) return emptyList()
        val pool = Executors.newFixedThreadPool(minOf(rows.size, maxOf(1, limit)))
        try {
            return rows.map { row -> pool.submit<R> { run(row) } }.map { it.get() }
        } finally {
            pool.shutdown()
        }
    }

    private fun pms(path: String, timeoutMs: Int): JSONObject? = try { client.pms(path, server, timeoutMs) } catch (_: Exception) { null }

    private fun mapList(data: JSONObject?): List<JSONObject> = mapper.mapList(data).let { a -> (0 until a.length()).map { a.getJSONObject(it) } }

    private fun items(hub: JSONObject): List<JSONObject> = Js.list(hub.opt("items"))

    private fun copy(o: JSONObject) = JSONObject(o.toString())

    // ---- recently added ----------------------------------------------------------------------

    /** `recentGroupsFull`: every section's group already has enough cards. */
    fun recentGroupsFull(items: List<JSONObject>): Boolean {
        if (items.isEmpty()) return false
        val groups = LinkedHashMap<String, Int>()
        for (item in items) {
            val id = builder.bareSectionId(item.opt("librarySectionID"))
            if (id.isEmpty()) return items.size >= RECENT_SECTION_MIN
            groups[id] = (groups[id] ?: 0) + 1
        }
        return groups.values.all { it >= RECENT_SECTION_MIN }
    }

    fun recentShowIdentity(item: JSONObject): String {
        fun title(vararg k: String) = Js.str(Js.first(*k.map { item.opt(it) }.toTypedArray())).trim().lowercase()
        return when (Js.str(item.opt("type"))) {
            "episode" -> builder.bareSectionId(item.opt("grandparentRatingKey")).ifEmpty { title("showTitle", "title") }
            "season" -> builder.bareSectionId(item.opt("parentRatingKey")).ifEmpty { title("showTitle", "title") }
            "show" -> builder.bareSectionId(item.opt("ratingKey")).ifEmpty { title("title") }
            else -> ""
        }
    }

    fun recentSectionIdFromPath(path: String): String {
        for (p in listOf("/library/sections/(\\d+)/recentlyadded", "/hubs/sections/(\\d+)", "[?&](?:sectionID|sectionId)=(\\d+)", "recentlyadded\\.(\\d+)")) {
            Regex(p, RegexOption.IGNORE_CASE).find(path)?.let { return it.groupValues[1] }
        }
        return ""
    }

    fun sectionIdFromRecentTitle(title: String, sections: List<JSONObject>): String {
        val name = Regex("recently added\\s*(?:in|·)\\s+(.+)", RegexOption.IGNORE_CASE).find(title)?.groupValues?.get(1)?.trim()
        if (name.isNullOrEmpty()) return ""
        val hit = sections.firstOrNull { Js.str(it.opt("title")).trim().lowercase() == name.lowercase() } ?: return ""
        return (Js.str(hit.opt("key")).substringAfterLast("::")).replace(Regex("\\D"), "")
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    /** `topUpRecentShows`: fill a thin Recently Added shelf with the library's latest-updated shows. */
    fun topUpRecentShows(sectionId: String, cards: List<JSONObject>): List<JSONObject> {
        if (cards.size >= RECENT_ROW_TARGET) return cards
        val data = pms("/library/sections/${enc(sectionId)}/all?type=2&sort=updatedAt:desc&X-Plex-Container-Start=0&X-Plex-Container-Size=40", 12000)
        val shows = mapList(data).filter { Js.str(it.opt("type")) == "show" && Js.truthy(it.opt("ratingKey")) }
        if (shows.isEmpty()) return cards
        val seen = cards.map { recentShowIdentity(it) }.filter { it.isNotEmpty() }.toHashSet()
        val out = cards.toMutableList()
        for (show in shows) {
            if (out.size >= RECENT_ROW_TARGET) break
            val identity = recentShowIdentity(show)
            if (identity.isEmpty() || !seen.add(identity)) continue
            out.add(show)
        }
        return out
    }

    /** `loadCollapsedRecentlyAdded`: page a library's recently-added list until 24 collapsed cards, or it stops moving. */
    fun loadCollapsedRecentlyAdded(sectionId: String, identifier: String, title: String): List<JSONObject> {
        val list = loadCollapsedRecentlyAddedFresh(sectionId, identifier, title)
        val id = builder.bareSectionId(sectionId)
        if (id.isNotEmpty() && list.isNotEmpty()) recentCache["${server.id}:$id"] = System.currentTimeMillis() to list
        return list
    }

    /** The cards [loadCollapsedRecentlyAdded] last read for a library, when that was recent enough. */
    private fun cachedRecent(sectionId: String): List<JSONObject>? {
        val hit = recentCache["${server.id}:${builder.bareSectionId(sectionId)}"] ?: return null
        return if (System.currentTimeMillis() - hit.first < RECENT_CACHE_MS) hit.second else null
    }

    /**
     * Quick pass: a library that has only a card or two in the merged Recently Added row gets its own list (what Plex shows
     * in that library): the last read when it is recent enough, else a fresh page read, a few libraries at a time.
     */
    fun fillThinRecentFromCache(hubs: List<JSONObject>): List<JSONObject> = hubs.map { hub ->
        val items = items(hub)
        if (!mappedHubIsRecent(hub) || items.isEmpty()) return@map hub
        val groups = LinkedHashMap<String, MutableList<JSONObject>>()
        for (item in items) {
            val id = builder.bareSectionId(item.opt("librarySectionID"))
            if (id.isEmpty()) return@map hub
            groups.getOrPut(id) { mutableListOf() }.add(item)
        }
        val identifier = Js.str(Js.first(hub.opt("identifier"), hub.opt("title"))).ifEmpty { "recentlyAdded" }
        val title = Js.str(hub.opt("title")).ifEmpty { identifier }
        val thin = groups.filter { it.value.size < RECENT_ROW_TARGET }.keys.toList()
        val filled = mapPool(thin, 3) { id -> id to (cachedRecent(id) ?: loadCollapsedRecentlyAdded(id, identifier, title)) }.toMap()
        var changed = false
        val out = mutableListOf<JSONObject>()
        for ((id, prev) in groups) {
            val cached = if (prev.size < RECENT_ROW_TARGET) filled[id] else null
            if (cached != null && cached.size > prev.size) { out.addAll(cached); changed = true } else out.addAll(prev)
        }
        if (changed) copy(hub).put("items", JSONArray(out)) else hub
    }

    private fun loadCollapsedRecentlyAddedFresh(sectionId: String, identifier: String, title: String): List<JSONObject> {
        val id = builder.bareSectionId(sectionId)
        if (id.isEmpty()) return emptyList()
        val raw = mutableListOf<JSONObject>()
        val seenKeys = HashSet<String>()
        var offset = 0
        var stuck = false
        var collapsed: List<JSONObject> = emptyList()
        var previousCards = 0
        var flatPages = 0
        while (raw.size < RECENT_MAX_ITEMS) {
            val size = minOf(RECENT_PAGE_SIZE, RECENT_MAX_ITEMS - raw.size)
            val data = pms("/library/sections/${enc(id)}/recentlyAdded?X-Plex-Container-Start=$offset&X-Plex-Container-Size=$size", 12000)
            val page = mapList(data)
            if (page.isEmpty()) break
            var fresh = 0
            for (item in page) {
                val key = Js.str(item.opt("ratingKey"))
                if (key.isEmpty() || !seenKeys.add(key)) continue
                raw.add(item)
                fresh += 1
            }
            if (fresh == 0) { stuck = true; break }
            collapsed = builder.collapseRecentShows(raw, identifier, title)
            if (collapsed.size >= RECENT_ROW_TARGET) return builder.withSectionId(collapsed.take(RECENT_ROW_TARGET), id)
            if (collapsed.size == previousCards) {
                flatPages += 1
                if (flatPages >= 2) { stuck = true; break }
            } else {
                flatPages = 0
                previousCards = collapsed.size
            }
            if (page.size < size) break
            offset += page.size
        }
        if (collapsed.isEmpty()) collapsed = builder.collapseRecentShows(raw, identifier, title)
        val showLibrary = raw.any { Js.str(it.opt("type")) in setOf("episode", "season", "show") }
        if (showLibrary && collapsed.size < RECENT_SECTION_MIN) collapsed = topUpRecentShows(id, collapsed)
        else if (stuck && showLibrary && collapsed.size < RECENT_ROW_TARGET) collapsed = topUpRecentShows(id, collapsed)
        return builder.withSectionId(collapsed.take(RECENT_ROW_TARGET), id)
    }

    /** `expandRecentSections`: thin per-section groups in a mixed Recently Added row are re-read in full. */
    fun expandRecentSections(items: List<JSONObject>, identifier: String, title: String): List<JSONObject> {
        val groups = LinkedHashMap<String, MutableList<JSONObject>>()
        val loose = mutableListOf<JSONObject>()
        for (item in items) {
            val id = builder.bareSectionId(item.opt("librarySectionID"))
            if (id.isEmpty()) { loose.add(item); continue }
            groups.getOrPut(id) { mutableListOf() }.add(item)
        }
        if (groups.isEmpty()) return items
        val thin = groups.keys.filter { (groups[it]?.size ?: 0) < RECENT_SECTION_MIN }
        if (thin.isEmpty()) return items
        val filled = mapPool(thin, 2) { id -> id to loadCollapsedRecentlyAdded(id, identifier, title) }.toMap()
        val out = mutableListOf<JSONObject>()
        for (id in groups.keys) {
            val next = filled[id]
            val prev = groups[id] ?: mutableListOf()
            out.addAll(if (next != null && next.size > prev.size) next else prev)
        }
        return out + loose
    }

    private fun mappedHubIsRecent(hub: JSONObject) = builder.isRecentListHub(
        JSONObject().put("hubIdentifier", hub.opt("identifier") ?: nul).put("key", hub.opt("hubKey") ?: nul).put("title", hub.opt("title") ?: nul),
    )

    /** `enrichThinRecentHubs`: grow Recently Added rows that are short on cards. */
    fun enrichThinRecentHubs(hubs: List<JSONObject>, sections: List<JSONObject> = emptyList()): List<JSONObject> = mapPool(hubs, 2) { hub ->
        val hubItems = items(hub)
        if (!mappedHubIsRecent(hub) || recentGroupsFull(hubItems)) return@mapPool hub
        val identifier = Js.str(Js.first(hub.opt("identifier"), hub.opt("title"))).ifEmpty { "recentlyAdded" }
        val title = Js.str(Js.first(hub.opt("title"))).ifEmpty { identifier }
        var grown = expandRecentSections(hubItems, identifier, title)
        if (grown.size <= hubItems.size) {
            val sectionIds = hubItems.map { builder.bareSectionId(it.opt("librarySectionID")) }.filter { it.isNotEmpty() }.distinct()
            val sectionId = recentSectionIdFromPath("${Js.str(hub.opt("hubKey"))} ${Js.str(hub.opt("identifier"))}")
                .ifEmpty { if (sectionIds.size == 1) sectionIds[0] else "" }
                .ifEmpty { sectionIdFromRecentTitle(title, sections) }
            if (sectionId.isNotEmpty()) {
                val paged = loadCollapsedRecentlyAdded(sectionId, identifier, title)
                if (paged.size > grown.size) grown = paged
            }
        }
        if (grown.size <= hubItems.size) hub else copy(hub).put("items", JSONArray(grown))
    }

    // ---- fill a hub -----------------------------------------------------------------------------

    private fun sectionAllType(type: String) = when (type) { "show" -> "2"; "movie" -> "1"; "artist" -> "8"; else -> "" }

    /** `fillPlexHomeHub`: one Plex hub as a Home row, asking Plex for the list when the hub came without items. */
    fun fillPlexHomeHub(hub: JSONObject, sectionType: String = ""): JSONObject? {
        val ready = builder.hubsFrom(JSONObject().put("MediaContainer", JSONObject().put("Hub", JSONArray().put(hub)))).firstOrNull()
        val recentHub = builder.isRecentListHub(hub)
        val readyItems = ready?.let { items(it) } ?: emptyList()
        if (!recentHub && readyItems.isNotEmpty()) return ready
        val recentIdentity = Js.str(Js.first(hub.opt("hubIdentifier"), hub.opt("key"), hub.opt("title")))
        val recentTitle = Js.str(Js.first(hub.opt("title"), recentIdentity)).ifEmpty { "Hub" }
        if (recentHub && readyItems.isNotEmpty()) {
            if (recentGroupsFull(readyItems)) return ready
            val expanded = expandRecentSections(readyItems, recentIdentity, recentTitle)
            if (expanded.size > readyItems.size) return copy(ready!!).put("items", JSONArray(expanded))
        }
        fun keepReady() = if (readyItems.isNotEmpty()) ready else null
        var listPath = builder.plexListPath(hub.opt("key")).ifEmpty { builder.plexListPath(hub.opt("hubKey")) }
            .ifEmpty { builder.plexListPath(hub.opt("more")) }.ifEmpty { builder.plexListPath(hub.opt("content")) }
        if (listPath.isEmpty()) {
            val blob = listOf("key", "hubKey", "hubIdentifier").joinToString(" ") { Js.str(hub.opt(it)) }
            val collectionId = Regex("/library/collections/(\\d+)", RegexOption.IGNORE_CASE).find(blob)?.groupValues?.get(1)
                ?: Regex("collection[./_-](\\d+)", RegexOption.IGNORE_CASE).find(blob)?.groupValues?.get(1) ?: ""
            if (collectionId.isNotEmpty()) listPath = "/library/collections/$collectionId/children"
        }
        if (listPath.isEmpty()) return keepReady()
        val path = listPath.substringBefore('?').trimEnd('/')
        if (!path.startsWith("/library/") && !path.startsWith("/hubs/") && !path.startsWith("/playlists")) return keepReady()
        val params = PlexQuery.parse(if (listPath.contains('?')) listPath.substringAfter('?') else "")
        val rowSize = if (recentHub || builder.isRecentListHub(hub, path)) "36" else "24"
        if (builder.isRecentListHub(hub, path) || (params.get("X-Plex-Container-Size").isNullOrEmpty() && params.get("count").isNullOrEmpty())) {
            params.set("X-Plex-Container-Size", rowSize)
            if (builder.isRecentListHub(hub, path)) params.set("count", rowSize)
        }
        if (builder.isRandomOrderSource(hub) && params.get("sort").isNullOrEmpty()) params.set("sort", "random")
        if (Regex("^/library/sections/[^/]+/all$").matches(path) && params.get("type").isNullOrEmpty()) {
            val listType = sectionAllType(Js.str(hub.opt("type")).lowercase()).ifEmpty { sectionAllType(sectionType.lowercase()) }
            if (listType.isNotEmpty()) params.set("type", listType)
        }
        val query = params.toString()
        val storedPath = if (query.isNotEmpty()) "$path?$query" else path
        val data = pms(storedPath, 12000)
        val identifier = Js.str(Js.first(hub.opt("hubIdentifier"), hub.opt("key"), hub.opt("title")))
        val title = Js.str(Js.first(hub.opt("title"), identifier)).ifEmpty { "Hub" }
        var list = builder.collapseRecentShows(mapList(data), identifier, title)
        if (recentHub && !recentGroupsFull(list)) {
            val sectionId = recentSectionIdFromPath(path)
            if (sectionId.isNotEmpty()) {
                val paged = loadCollapsedRecentlyAdded(sectionId, identifier, title)
                if (paged.size > list.size) list = paged
            } else {
                val expanded = expandRecentSections(list, identifier, title)
                if (expanded.size > list.size) list = expanded
            }
        }
        if (readyItems.size > list.size) return ready
        if (list.isEmpty() || title.isEmpty()) return keepReady()
        val random = builder.isRandomOrderSource(hub) || builder.isRandomOrderSource(storedPath)
        val hubKeyPath = if (random) builder.withPlexSortParam(storedPath, "random") else storedPath
        val row = JSONObject()
            .put("title", title)
            .put("identifier", identifier)
            .put("items", JSONArray(if (random && list.size > 1) shuffle(list) else list))
            .put("hubKey", if (many) "${server.id}::$hubKeyPath" else hubKeyPath)
            .put("collectionRatingKey", builder.collectionRatingKeyFromHub(hub).ifEmpty { null } ?: nul)
            .put("serverId", server.id)
        if (random) row.put("randomOrder", true)
        return builder.stampMappedHubSection(row)
    }

    /** `pinnedHubs`: keep every inline hub, then fill the empty pinned shells. */
    fun pinnedHubs(data: JSONObject?, extra: List<JSONObject> = emptyList()): List<JSONObject> {
        val shells = HomeHubs.uniqueHubShells(Js.list(PlexClient.containerOf(data).opt("Hub")), extra)
        if (shells.isEmpty()) return builder.hubsFrom(data)
        val ready = HashMap<String, JSONObject>()
        for (shell in shells) {
            val key = HomeHubs.hubShellKey(shell)
            if (key.isEmpty()) continue
            val mapped = builder.hubsFrom(JSONObject().put("MediaContainer", JSONObject().put("Hub", JSONArray().put(shell)))).firstOrNull()
            if (mapped != null && items(mapped).isNotEmpty()) ready[key] = mapped
        }
        val missing = shells.filter { HomeHubs.hubShellKey(it) !in ready }
        if (missing.isNotEmpty()) {
            mapPool(missing, 8) { shell -> HomeHubs.hubShellKey(shell) to fillPlexHomeHub(shell) }.forEach { (key, hub) ->
                if (key.isEmpty() || hub == null || items(hub).isEmpty() || key in ready) return@forEach
                ready[key] = hub
            }
        }
        return HomeHubs.uniquifyHubs(shells.mapNotNull { ready[HomeHubs.hubShellKey(it)] }.filter { items(it).isNotEmpty() })
    }

    /** `sectionPinnedHubs`: every pinned library hub, including ones Plex listed without inline items. */
    fun sectionPinnedHubs(data: JSONObject?, sectionType: String = ""): List<JSONObject> {
        val shells = Js.list(PlexClient.containerOf(data).opt("Hub"))
        if (shells.isEmpty()) return emptyList()
        val filled = mapPool(shells, 6) { fillPlexHomeHub(it, sectionType) }
        return HomeHubs.uniquifyHubs(filled.filterNotNull().filter { items(it).isNotEmpty() })
    }

    /** `loadRecentFallbackHubs`: Recently Added per library, for when Plex sent no pins. */
    fun loadRecentFallbackHubs(sectionsRaw: JSONObject?): List<JSONObject> {
        val sections = client.mapSections(sectionsRaw).filter { it.type == "movie" || it.type == "show" || it.type == "artist" }.take(6)
        val filled = mapPool(sections, 3) { section ->
            val identifier = "recentlyAdded.${section.key}"
            val title = "Recently Added · ${section.title}"
            val list = loadCollapsedRecentlyAdded(section.key, identifier, title)
            if (list.isEmpty()) return@mapPool null
            builder.stampMappedHubSection(
                JSONObject().put("title", title).put("identifier", identifier).put("items", JSONArray(list))
                    .put("hubKey", if (many) "${server.id}::/library/sections/${section.key}/recentlyAdded" else "/library/sections/${section.key}/recentlyAdded")
                    .put("collectionRatingKey", nul).put("serverId", server.id),
            )
        }
        return filled.filterNotNull()
    }
}
