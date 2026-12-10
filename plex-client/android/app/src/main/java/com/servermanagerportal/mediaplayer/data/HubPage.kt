package com.servermanagerportal.mediaplayer.data

import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

/**
 * The "View more" page's list: `GET /api/media-player/hub` of plexDirect.ts. A hub's full list (Recently Added collapsed like Home,
 * random rows shuffled once, everything else in Plex order), a window at a time: `{title, items, hasMore, nextStart, random?}`.
 * Query keys as the JS: `path` (`serverId::/hubs/...`), `title`, `identifier`, `limit`, `start`, `size`.
 */
class HubPage(
    private val client: PlexClient,
    private val state: PlexState,
    private val shuffler: (List<JSONObject>) -> List<JSONObject> = { it.shuffled() },
) {
    private val browse = LibraryBrowse(client, state)

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    private fun pms(path: String, server: PlexServer, timeoutMs: Int): JSONObject? =
        try { client.pms(path, server, timeoutMs) } catch (_: Exception) { null }

    private fun mapList(server: PlexServer, data: JSONObject?): List<JSONObject> =
        PlexItemMapper(server).mapList(data).let { a -> (0 until a.length()).map { a.getJSONObject(it) } }

    private fun int(v: String?): Int = Math.floor(v?.toDoubleOrNull() ?: 0.0).toInt()

    fun hub(query: Map<String, String>): JSONObject {
        val (server, hubPath) = browse.splitKey(query["path"] ?: "")
        val title = query["title"] ?: ""
        if (server == null || hubPath.isEmpty()) return JSONObject().put("title", title).put("items", JSONArray())
        val identifier = query["identifier"] ?: query["id"] ?: ""
        val wantLimit = int(query["limit"])
        val pageStart = maxOf(0, int(query["start"]))
        val pageCount = minOf(300, maxOf(0, int(query["size"])))
        val paged = pageCount > 0
        val builder = HomeHubBuilder(server, false, false, shuffler)
        val filler = HomeHubFiller(client, server, false, false, shuffler)

        val hubMeta = JSONObject().put("hubIdentifier", identifier).put("title", title)
        if (builder.isRecentListHub(hubMeta, hubPath)) {
            var sectionId = filler.recentSectionIdFromPath(hubPath)
            if (sectionId.isEmpty()) {
                val sections = client.mapSections(pms("/library/sections", server, 8000)).map {
                    JSONObject().put("title", it.title).put("key", it.key)
                }
                sectionId = filler.sectionIdFromRecentTitle(title, sections)
            }
            if (sectionId.isNotEmpty()) {
                val recentLimit = if (paged) pageCount else minOf(HomeHubFiller.RECENT_MAX_ITEMS, maxOf(HomeHubFiller.RECENT_PAGE_SIZE, wantLimit))
                val data = pms("/library/sections/${enc(sectionId)}/recentlyAdded?X-Plex-Container-Start=$pageStart&X-Plex-Container-Size=$recentLimit",
                    server, if (wantLimit > HomeHubFiller.RECENT_PAGE_SIZE) 30000 else 15000)
                val raw = mapList(server, data)
                val recent = builder.collapseRecentShows(raw, identifier, title)
                if (recent.isNotEmpty()) {
                    return JSONObject().put("title", title).put("items", JSONArray(recent))
                        .put("hasMore", if (paged) raw.size >= recentLimit else raw.size >= recentLimit && recentLimit < HomeHubFiller.RECENT_MAX_ITEMS)
                        .put("nextStart", pageStart + raw.size)
                }
            }
        }
        val random = builder.isRandomOrderSource(hubPath) ||
            builder.isRandomOrderSource(JSONObject().put("hubIdentifier", identifier).put("key", hubPath))
        val fetchPath = if (random) builder.withPlexSortParam(hubPath, "random") else hubPath
        val basePageSize = if (Regex("recentadded", RegexOption.IGNORE_CASE).containsMatchIn(fetchPath)) 500 else 80
        val pageSize = if (paged) pageCount else minOf(2000, maxOf(basePageSize, wantLimit))
        val q = fetchPath.indexOf('?')
        val pathname = if (q >= 0) fetchPath.substring(0, q) else fetchPath
        val params = PlexQuery.parse(if (q >= 0) fetchPath.substring(q + 1) else "")
        params.remove("count")
        params.set("X-Plex-Container-Size", pageSize.toString())
        params.set("X-Plex-Container-Start", pageStart.toString())
        val items = mapList(server, pms("$pathname?$params", server, 8000))
        val out = JSONObject().put("title", title)
            .put("items", JSONArray(if (random && items.size > 1) shuffler(items) else items))
            .put("hasMore", if (random) items.size >= pageSize && pageSize < 2000 else items.size >= pageSize && (paged || pageSize < 2000))
            .put("nextStart", pageStart + items.size)
        if (random) out.put("random", true)
        return out
    }
}
