package com.servermanagerportal.mediaplayer.data

import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.Callable
import java.util.concurrent.Executors

/**
 * `GET /api/media-player/search?q=`: Plex hub search on every enabled server, people first and then titles, ported
 * from plexDirect.ts. [excludedLibraries] is Settings > Search in (`serverId:sectionId`).
 */
class SearchService(
    private val client: PlexClient,
    private val state: PlexState,
    private val excludedLibraries: () -> Set<String> = { emptySet() },
) {
    companion object {
        private val pool = Executors.newCachedThreadPool { r -> Thread(r).apply { isDaemon = true } }
        private val MEDIA_TYPES = listOf("movie", "show", "episode", "artist", "album", "track", "playlist")
        private val NOT_PEOPLE = listOf("movie", "show", "episode", "season", "artist", "album", "track", "playlist", "collection")
        private val PEOPLE_TYPES = listOf("actor", "person", "director", "writer", "producer")
        private val PEOPLE_ID = Regex("^(actor|person|people|cast|director|writer)(\\.|$)", RegexOption.IGNORE_CASE)
        private val PEOPLE_TITLE = Regex("^(actors?|people|persons?|cast|directors?|writers?)$", RegexOption.IGNORE_CASE)

        fun isPersonHit(meta: JSONObject, hub: JSONObject): Boolean {
            val type = Js.str(meta.opt("type")).trim().lowercase()
            if (type in NOT_PEOPLE) return false
            if (type in PEOPLE_TYPES) return true
            if (Regex("/library/people/", RegexOption.IGNORE_CASE).containsMatchIn(Js.str(meta.opt("key")).lowercase())) return true
            val identifier = Js.str(Js.first(hub.opt("hubIdentifier"), hub.opt("type")) ?: "").trim().lowercase()
            if (PEOPLE_ID.containsMatchIn(identifier)) return true
            return PEOPLE_TITLE.matches(Js.str(hub.opt("title")).trim().lowercase())
        }
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    private fun mapPersonHit(meta: JSONObject, server: PlexServer): JSONObject? {
        val id = Js.str(Js.first(meta.opt("ratingKey"), meta.opt("id")) ?: "").trim()
        val name = Js.str(Js.first(meta.opt("tag"), meta.opt("title"), meta.opt("name")) ?: "").trim()
        if (id.isEmpty() && name.isEmpty()) return null
        return JSONObject()
            .put("ratingKey", id.ifEmpty { name })
            .put("title", name.ifEmpty { id })
            .put("type", "person")
            .put("year", JSONObject.NULL)
            .put("summary", "")
            .put("thumb", PlexImages.imageUrl(server, Js.str(meta.opt("thumb")), 300, 450) ?: JSONObject.NULL)
            .put("art", JSONObject.NULL)
            .put("logo", JSONObject.NULL)
            .put("canPlay", false)
            .put("watched", false)
            .put("viewOffsetMs", 0)
            .put("serverId", server.id)
            .put("personId", id.ifEmpty { name })
            .put("personName", name.ifEmpty { id })
    }

    private fun searchServer(q: String, server: PlexServer, excluded: Set<String>): List<JSONObject> {
        val data = try { client.pms("/hubs/search?query=${enc(q)}&limit=24", server) } catch (_: Exception) { null }
        val hubs = Js.list(PlexClient.containerOf(data).opt("Hub"))
        val needMedia = LinkedHashMap<String, JSONObject>()
        for (hub in hubs) for (meta in Js.list(hub.opt("Metadata"))) {
            val type = Js.str(meta.opt("type"))
            if ((type == "movie" || type == "episode") && Js.truthy(meta.opt("ratingKey")) && Js.list(meta.opt("Media")).isEmpty()) {
                needMedia[Js.str(meta.opt("ratingKey"))] = meta
            }
        }
        if (needMedia.isNotEmpty()) {
            val keys = needMedia.keys.take(40)
            val detail = try { client.pms("/library/metadata/${keys.joinToString(",") { enc(it) }}?includeChildren=0", server, 6000) } catch (_: Exception) { null }
            for (row in Js.list(PlexClient.containerOf(detail).opt("Metadata"))) {
                val target = needMedia[Js.str(row.opt("ratingKey"))]
                if (target != null && Js.truthy(row.opt("Media"))) target.put("Media", row.opt("Media"))
            }
        }
        val mapper = PlexItemMapper(server)
        val people = ArrayList<JSONObject>()
        val media = ArrayList<JSONObject>()
        val seenPeople = HashSet<String>()
        for (hub in hubs) {
            for (meta in Js.list(hub.opt("Metadata")) + Js.list(hub.opt("Directory"))) {
                if (isPersonHit(meta, hub)) {
                    val person = mapPersonHit(meta, server) ?: continue
                    val dedupe = "${person.getString("personId")}|${person.getString("title").lowercase()}"
                    if (seenPeople.add(dedupe)) people.add(person)
                    continue
                }
                if (Js.str(meta.opt("type")) !in MEDIA_TYPES) continue
                if (excluded.isNotEmpty() && !Js.isNullish(meta.opt("librarySectionID")) &&
                    "${server.id}:${Js.str(meta.opt("librarySectionID"))}" in excluded) continue
                val item = mapper.mapItem(meta)
                val key = Js.str(item.opt("ratingKey"))
                if (key.isNotEmpty()) {
                    ItemService.remember(key, server.id)
                    media.add(item)
                }
            }
        }
        return people + media
    }

    fun search(q: String): JSONObject {
        if (q.trim().isEmpty()) return JSONObject().put("results", JSONArray())
        val excluded = excludedLibraries()
        val futures = state.enabledServers().map { server -> pool.submit(Callable { searchServer(q, server, excluded) }) }
        return JSONObject().put("results", JSONArray(futures.flatMap { it.get() }))
    }
}
