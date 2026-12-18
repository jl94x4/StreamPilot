package com.servermanagerportal.mediaplayer.data

import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.text.Collator
import java.text.Normalizer
import java.util.Locale
import java.util.concurrent.Callable
import java.util.concurrent.Executors

/**
 * The studio / network page, collection page and person page of plexDirect.ts. The person's biography and dates come
 * from Plex Discover and Wikipedia, which are not Plex library data: [profileFor] is the seam for them (null = no profile).
 */
class LibraryPages(
    private val client: PlexClient,
    private val state: PlexState,
    private val shuffler: (List<JSONObject>) -> List<JSONObject> = { it.shuffled() },
    private val profileFor: (name: String) -> JSONObject? = { null },
) {
    companion object {
        const val STUDIO_BRAND_TAGS = 12
        private val pool = Executors.newCachedThreadPool { r -> Thread(r).apply { isDaemon = true } }

        /** `collectionRatingKey`. */
        fun collectionRatingKey(meta: JSONObject): String {
            val direct = Js.str(meta.opt("ratingKey")).replace(Regex("\\D"), "")
            if (direct.isNotEmpty()) return direct
            val key = Js.str(meta.opt("key"))
            Regex("/collections/(\\d+)", RegexOption.IGNORE_CASE).find(key)?.let { return it.groupValues[1] }
            if (Regex("^\\d+$").matches(key)) return key
            return Js.str(meta.opt("id")).replace(Regex("\\D"), "")
        }

        /** `foldLoose`: accents and punctuation dropped, lower case. */
        fun foldLoose(value: String) = Normalizer.normalize(value, Normalizer.Form.NFD)
            .replace(Regex("[\\u0300-\\u036f]"), "").lowercase().replace(Regex("[^a-z0-9]+"), " ").trim()

        /** `pickPersonTmdbId`: tmdb://person/123 out of a people row's guids. */
        fun pickPersonTmdbId(meta: JSONObject): Int? {
            val values = ArrayList<String>()
            fun push(v: Any?) { val raw = Js.str(v).trim(); if (raw.isNotEmpty()) values.add(raw) }
            val guid = meta.opt("Guid")
            if (guid is JSONArray) for (i in 0 until guid.length()) {
                val e = guid.opt(i)
                push(if (e is JSONObject) (if (Js.truthy(e.opt("id"))) e.opt("id") else e) else e)
            }
            push(meta.opt("guid")); push(meta.opt("key"))
            val re = Regex("(?:tmdb|themoviedb)://(?:person/)?(\\d+)", RegexOption.IGNORE_CASE)
            for (raw in values) {
                val id = re.find(raw)?.groupValues?.get(1)?.toLongOrNull() ?: continue
                if (id > 0) return id.toInt()
            }
            return null
        }
    }

    private val browse = LibraryBrowse(client, state)
    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
    private fun pms(path: String, server: PlexServer, timeoutMs: Int = 8000): JSONObject? =
        try { client.pms(path, server, timeoutMs) } catch (_: Exception) { null }
    private fun mapList(server: PlexServer, data: JSONObject?): List<JSONObject> =
        PlexItemMapper(server).mapList(data).let { a -> (0 until a.length()).map { a.getJSONObject(it) } }

    // ---- studio / network ----

    fun studio(studioKey: String, query: Map<String, String>, alt: List<String> = emptyList()): JSONObject {
        val name = (query["name"] ?: "").trim().ifEmpty { studioKey }
        val mediaType = when (query["type"]) { "show" -> "show"; "movie" -> "movie"; else -> "" }
        val studio = JSONObject().put("key", studioKey).put("name", name)
        val (server, section) = browse.splitKey(query["section"] ?: "")
        if (server == null || section.isEmpty() || studioKey.isEmpty()) return JSONObject().put("studio", studio).put("items", JSONArray())
        val sectionType = client.mapSections(pms("/library/sections", server)).firstOrNull { it.key == section }?.type?.ifEmpty { null } ?: mediaType
        val pinned = LibraryBrowse.sectionAllType(sectionType)
        val typeQs = if (pinned.isNotEmpty()) "type=${enc(pinned)}&" else ""
        val params = if (sectionType == "show") listOf("network", "studio") else listOf("studio", "network")
        fun tagItems(tag: String): List<JSONObject> {
            for (param in params) {
                val data = pms("/library/sections/${enc(section)}/all?$typeQs$param=${enc(tag)}&sort=titleSort:asc&includeGuids=1&X-Plex-Container-Start=0&X-Plex-Container-Size=500", server, 15000)
                val items = mapList(server, data)
                if (items.isNotEmpty()) return items
            }
            return emptyList()
        }
        val all = (listOf(studioKey) + alt).map { it.trim() }
        val tags = all.filterIndexed { i, t -> t.isNotEmpty() && all.indexOf(t) == i }.take(STUDIO_BRAND_TAGS)
        val limited = Executors.newFixedThreadPool(2)
        val lists = try { tags.map { tag -> limited.submit(Callable { tagItems(tag) }) }.map { it.get() } } finally { limited.shutdown() }
        val seen = HashSet<String>()
        val items = lists.flatten().filter { val k = Js.str(it.opt("ratingKey")); k.isNotEmpty() && seen.add(k) }.toMutableList()
        if (lists.size > 1) {
            val collator = Collator.getInstance(Locale.ENGLISH).apply { strength = Collator.PRIMARY }
            items.sortWith { a, b ->
                collator.compare(Js.str(Js.first(a.opt("titleSort"), a.opt("title")) ?: ""), Js.str(Js.first(b.opt("titleSort"), b.opt("title")) ?: ""))
            }
        }
        return JSONObject().put("studio", studio).put("items", JSONArray(items))
    }

    // ---- collection ----

    fun collection(rawKey: String, query: Map<String, String>): JSONObject {
        val key = rawKey.replace(Regex("\\D"), "")
        val hinted = browse.splitKey(query["section"] ?: "").first
        val explicit = query["server"] ?: hinted?.id
        val server = ItemService(client, state, PlexTransport { _, _, _ -> null }, { emptyList() }).resolveServer(explicit, key) ?: hinted
        val empty = JSONObject().put("item", JSONObject.NULL).put("children", JSONArray()).put("extras", JSONArray()).put("related", JSONArray()).put("onDeck", JSONObject.NULL)
        if (server == null || key.isEmpty()) return empty
        val mapper = PlexItemMapper(server)
        val meta = pms("/library/collections/${enc(key)}?includeChildren=1", server, 12000)
            ?: pms("/library/metadata/${enc(key)}?includeChildren=1", server, 12000)
        val c = PlexClient.containerOf(meta)
        val row = Js.list(c.opt("Metadata")).firstOrNull() ?: Js.list(c.opt("Directory")).firstOrNull()
        val ratingKey = if (row != null) collectionRatingKey(row).ifEmpty { key } else key
        val item = if (row != null) mapper.mapItem(JSONObject(row.toString()).put("ratingKey", ratingKey).put("type", "collection"))
        else mapper.mapItem(JSONObject().put("ratingKey", key).put("title", "Collection").put("type", "collection"))
        item.put("type", "collection").put("canPlay", false)
        val random = HomeHubBuilder(server, false, false, { it }).isRandomOrderSource(row)
        val childQs = if (random) "sort=random&X-Plex-Container-Size=200" else "X-Plex-Container-Size=200"
        val inline = Js.list(row?.opt("Children")) + Js.list(row?.opt("Metadata"))
        var children = mapList(server, JSONObject().put("MediaContainer", JSONObject().put("Metadata", JSONArray(inline))))
            .filter { Js.str(it.opt("ratingKey")) != ratingKey && Js.str(it.opt("type")) != "collection" }
        if (children.isEmpty()) children = mapList(server, pms("/library/collections/${enc(key)}/children?$childQs", server, 15000))
        if (children.isEmpty()) children = mapList(server, pms("/library/metadata/${enc(key)}/children?$childQs", server, 15000))
        if (random && children.size > 1) children = shuffler(children)
        return JSONObject().put("item", item).put("children", JSONArray(children)).put("extras", JSONArray()).put("related", JSONArray()).put("onDeck", JSONObject.NULL)
    }

    // ---- person ----

    fun person(actorId: String, query: Map<String, String>): JSONObject {
        val name = (query["name"] ?: "").trim()
        val raw = listOf(actorId, name).map { it.trim() }
        val filters = raw.filterIndexed { i, v -> v.isNotEmpty() && raw.indexOfFirst { it.equals(v, true) } == i }
        val servers = state.enabledServers()
        // the biography (Plex Discover / Wikipedia) is fetched while the library is searched, not after it
        val earlyProfile = if (name.isNotEmpty()) pool.submit(Callable<JSONObject?> { try { profileFor(name) } catch (_: Exception) { null } }) else null
        val groups = servers.map { server ->
            pool.submit(Callable {
                val sections = client.mapSections(pms("/library/sections", server)).filter { it.type == "movie" || it.type == "show" }
                val found = sections.map { section ->
                    pool.submit(Callable {
                        val pinned = LibraryBrowse.sectionAllType(section.type)
                        if (pinned.isEmpty()) return@Callable emptyList<JSONObject>()
                        for (filter in filters) {
                            val rows = mapList(server, pms("/library/sections/${enc(section.key)}/all?type=$pinned&actor=${enc(filter)}&X-Plex-Container-Start=0&X-Plex-Container-Size=40", server))
                            if (rows.isNotEmpty()) return@Callable rows
                        }
                        emptyList<JSONObject>()
                    })
                }.map { it.get() }
                found.flatten().map { item -> showFor(server, item) }
            })
        }.map { it.get() }
        val seen = HashSet<String>()
        val items = groups.flatten().filter {
            val id = "${Js.str(it.opt("serverId"))}:${Js.str(it.opt("ratingKey"))}"
            Js.truthy(it.opt("ratingKey")) && seen.add(id)
        }.take(100)
        val fromCast = items.flatMap { Js.list(it.opt("cast")) }.firstOrNull {
            Js.str(it.opt("id")) == actorId || (name.isNotEmpty() && foldLoose(Js.str(it.opt("name"))) == foldLoose(name))
        }
        var personName = name.ifEmpty { Js.str(fromCast?.opt("name")).trim() }
        var plexTmdbId: Int? = null
        if (Regex("^\\d+$").matches(actorId)) {
            for (server in servers) {
                val c = PlexClient.containerOf(pms("/library/people/${enc(actorId)}", server))
                val meta = Js.list(c.opt("Directory")).firstOrNull() ?: Js.list(c.opt("Metadata")).firstOrNull() ?: continue
                plexTmdbId = pickPersonTmdbId(meta)
                val peopleName = Js.str(Js.first(meta.opt("title"), meta.opt("tag")) ?: "").trim()
                if (peopleName.isNotEmpty() && personName.isEmpty()) personName = peopleName
                if (plexTmdbId != null) break
            }
        }
        val profile = if (personName.isEmpty()) null else if (earlyProfile != null && personName == name) earlyProfile.get() else profileFor(personName)
        if (profile != null && plexTmdbId != null && !Js.truthy(profile.opt("tmdbId"))) profile.put("tmdbId", plexTmdbId)
        val resolved: JSONObject? = profile ?: plexTmdbId?.let {
            JSONObject().put("name", personName.ifEmpty { name.ifEmpty { actorId } }).put("biography", JSONObject.NULL).put("birthday", JSONObject.NULL)
                .put("deathday", JSONObject.NULL).put("knownForDepartment", JSONObject.NULL).put("placeOfBirth", JSONObject.NULL)
                .put("placeOfDeath", JSONObject.NULL).put("profilePath", JSONObject.NULL).put("tmdbId", it)
        }
        val thumb = query["thumb"] ?: ""
        return JSONObject()
            .put("person", JSONObject().put("id", actorId)
                .put("name", Js.first(resolved?.opt("name"), personName, name, actorId) ?: actorId)
                .put("thumb", if (thumb.isNotEmpty()) thumb else JSONObject.NULL))
            .put("items", JSONArray(items))
            .put("profile", resolved ?: JSONObject.NULL)
    }

    /** An episode or season a person appears in is shown as its show. */
    private fun showFor(server: PlexServer, item: JSONObject): JSONObject {
        val type = Js.str(item.opt("type"))
        if (type != "episode" && type != "season") return item
        val showKey = Js.str(if (type == "season") item.opt("parentRatingKey") else item.opt("grandparentRatingKey")).replace(Regex("\\D"), "")
        if (showKey.isEmpty()) return item
        ItemService.remember(showKey, server.id)
        val out = JSONObject(item.toString())
        out.put("ratingKey", showKey)
        out.put("title", Js.str(Js.first(item.opt("showTitle"), item.opt("title")) ?: ""))
        out.put("showTitle", JSONObject.NULL).put("seasonTitle", JSONObject.NULL).put("type", "show")
        out.put("thumb", PlexImages.imageUrl(server, "/library/metadata/$showKey/thumb", 360, 540) ?: item.opt("thumb") ?: JSONObject.NULL)
        out.put("index", JSONObject.NULL).put("parentIndex", JSONObject.NULL).put("parentRatingKey", JSONObject.NULL)
            .put("grandparentRatingKey", JSONObject.NULL).put("viewOffsetMs", 0).put("canPlay", false)
        return out
    }
}
