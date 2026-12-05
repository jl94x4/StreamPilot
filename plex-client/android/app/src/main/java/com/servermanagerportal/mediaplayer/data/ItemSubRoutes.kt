package com.servermanagerportal.mediaplayer.data

import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.net.URLEncoder
import java.text.Collator
import java.util.Locale

/**
 * The read-only `/item/{key}/...` routes of plexDirect.ts: cast, popular tracks, radio, voice activity, subtitle search
 * and "more" (extras, related rails, on deck), plus artist facts (Plex tags and MusicBrainz) and the subtitle download.
 */
class ItemSubRoutes(
    private val client: PlexClient,
    private val state: PlexState,
    private val items: ItemService,
    private val shuffler: (List<JSONObject>) -> List<JSONObject> = { it.shuffled() },
    /** Raw bytes of a part's voice-activity index (the JS client's binary probe); null when unavailable. */
    private val probe: (url: String) -> ByteArray? = { null },
    /** MusicBrainz is fetched through this (plain GET, JSON). */
    private val transport: PlexTransport = PlexTransport { _, _, _ -> null },
    private val sender: PlexSender = HttpUrlSender(),
    private val sleep: (Long) -> Unit = { Thread.sleep(it) },
) {
    companion object {
        private val artistFacts = java.util.concurrent.ConcurrentHashMap<String, JSONObject>()
        fun clearCaches() = artistFacts.clear()
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
    private fun pms(path: String, server: PlexServer, timeoutMs: Int = 8000): JSONObject? =
        try { client.pms(path, server, timeoutMs) } catch (_: Exception) { null }
    private fun meta(key: String, server: PlexServer): JSONObject? = try { items.metadata(key, server) } catch (_: Exception) { null }
    private fun mapList(server: PlexServer, data: JSONObject?): List<JSONObject> =
        PlexItemMapper(server).mapList(data).let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
    private fun wrap(rows: List<JSONObject>) = JSONObject().put("MediaContainer", JSONObject().put("Metadata", JSONArray(rows)))
    private fun nul(v: Any?): Any = v ?: JSONObject.NULL
    private fun s(v: Any?) = Js.str(v)

    // ---- next / previous ----

    /** `nextEpisode`: the siblings either side of an episode or track, rolling on to the next season's first episode at the end of one. */
    fun neighbors(key: String, serverId: String?): JSONObject {
        val none = JSONObject().put("previous", JSONObject.NULL).put("next", JSONObject.NULL)
        val server = items.resolveServer(serverId, key) ?: return none
        val m = items.metadata(key, server)
        val kind = PlexItemMapper(server).normalizeItemType(m)
        val parent = s(m.opt("parentRatingKey"))
        if ((kind != "episode" && kind != "track") || parent.isEmpty()) return none
        val siblings = items.childrenOf(parent, server)
        val index = siblings.indexOfFirst { s(it.opt("ratingKey")) == s(m.opt("ratingKey")) }
        var next: JSONObject? = if (index >= 0) siblings.getOrNull(index + 1) else null
        val previous = if (index > 0) siblings[index - 1] else null
        val grand = s(m.opt("grandparentRatingKey"))
        if (next == null && grand.isNotEmpty()) {
            val seasons = items.childrenOf(grand, server, true).filter { s(it.opt("type")) == "season" }
            val at = seasons.indexOfFirst { s(it.opt("ratingKey")) == parent }
            val nextSeason = if (at >= 0) seasons.getOrNull(at + 1) else null
            val nk = s(nextSeason?.opt("ratingKey"))
            if (nk.isNotEmpty()) next = items.childrenOf(nk, server).firstOrNull()
        }
        return JSONObject().put("previous", nul(previous)).put("next", nul(next))
    }

    fun next(key: String, serverId: String?): JSONObject = JSONObject().put("item", neighbors(key, serverId).opt("next"))

    // ---- queues ----

    private fun queueSource(server: PlexServer) = object : PlayQueue.Source {
        override fun item(key: String): JSONObject? = meta(key, server)?.let { PlexItemMapper(server).mapItem(it) }
        override fun children(key: String, leaves: Boolean): List<JSONObject> =
            if (leaves) mapList(server, pms("/library/metadata/${enc(key)}/allLeaves?includeUserState=1&X-Plex-Container-Size=500", server))
            else try { items.childrenOf(key, server) } catch (_: Exception) { emptyList() }
    }

    /** `/queue/row/:key`: one item as the queue lists it (mapped metadata, nothing else), for a native launch's next / previous. */
    fun queueRow(key: String, serverId: String?): JSONObject? =
        items.resolveServer(serverId, key)?.let { server -> meta(key, server)?.let { PlexItemMapper(server).mapItem(it) } }

    /** `/queue/shuffle/:key`. */
    fun queueShuffle(key: String, serverId: String?): JSONObject =
        items.resolveServer(serverId, key)?.let { JSONObject().put("items", JSONArray(PlayQueue.shuffleQueue(queueSource(it), key))) } ?: JSONObject().put("items", JSONArray())

    /** `/queue/from/:key`. */
    fun queueFrom(key: String, serverId: String?): JSONObject =
        items.resolveServer(serverId, key)?.let { JSONObject().put("items", JSONArray(PlayQueue.queueFrom(queueSource(it), key))) } ?: JSONObject().put("items", JSONArray())

    // ---- cast ----

    fun cast(key: String, serverId: String?): JSONObject {
        val server = items.resolveServer(serverId, key)
        val m = (if (server != null) meta(key, server) else null) ?: return JSONObject().put("cast", JSONArray())
        val mapper = PlexItemMapper(server!!)
        return JSONObject().put("cast", JSONArray(PlexClient.asList(m.opt("Role")).take(100).map { row ->
            JSONObject().put("id", s(Js.first(row.opt("id"), row.opt("tag")) ?: "")).put("name", s(row.opt("tag")))
                .put("role", s(row.opt("role"))).put("thumb", mapper.personThumb(row.opt("thumb")))
        }))
    }

    // ---- popular tracks ----

    private val versionNoise = Regex("\\s*[(\\[][^)\\]]*(remaster|version|edit|mix|explicit|clean|mono|stereo|live)[^)\\]]*[)\\]]")

    fun popularTracks(key: String, serverId: String?): JSONObject {
        val empty = JSONObject().put("tracks", JSONArray())
        val server = items.resolveServer(serverId, key) ?: return empty
        val m = meta(key, server)
        val section = s(m?.opt("librarySectionID"))
        if (m == null || section.isEmpty()) return empty
        fun read(sort: String) = mapList(server, pms("/library/sections/${enc(section)}/all?type=10&artist.id=${enc(key)}&sort=$sort&X-Plex-Container-Start=0&X-Plex-Container-Size=40", server, 8000))
            .filter { s(it.opt("type")) == "track" }
        var tracks = read("ratingCount:desc")
        if (tracks.isEmpty()) tracks = read("viewCount:desc")
        val seen = HashSet<String>()
        val unique = tracks.filter { row ->
            val name = s(row.opt("title")).lowercase().replace(versionNoise, "").replace(Regex("[^a-z0-9]+"), " ").trim()
            name.isNotEmpty() && seen.add(name)
        }
        return JSONObject().put("tracks", JSONArray(unique.take(10)))
    }

    // ---- radio ----

    fun radio(key: String, serverId: String?): JSONObject {
        val empty = JSONObject().put("items", JSONArray())
        val server = items.resolveServer(serverId, key) ?: return empty
        val m = meta(key, server) ?: return empty
        val type = PlexItemMapper(server).normalizeItemType(m)
        val section = s(m.opt("librarySectionID"))
        fun list(p: String) = mapList(server, pms(p, server, 8000))
        fun topTracks(artistKey: String, count: Int) =
            if (section.isEmpty()) emptyList() else list("/library/sections/${enc(section)}/all?type=10&artist.id=${enc(artistKey)}&sort=ratingCount:desc&X-Plex-Container-Start=0&X-Plex-Container-Size=$count").filter { s(it.opt("type")) == "track" }
        var rows: List<JSONObject> = emptyList()
        if (type == "track") {
            val seed = mapList(server, wrap(listOf(m)))
            val near = list("/library/metadata/${enc(key)}/nearest?limit=60&maxDistance=0.3").filter { s(it.opt("type")) == "track" }
            rows = seed + shuffler(near)
        } else if (type == "artist" || type == "album") {
            val artistKey = if (type == "album") s(m.opt("parentRatingKey")) else key
            if (artistKey.isEmpty()) return empty
            val own = topTracks(artistKey, 12)
            val similar = list("/library/metadata/${enc(artistKey)}/similar?count=8")
            val nearest = list("/library/metadata/${enc(artistKey)}/nearest?limit=8&maxDistance=0.3")
            val others = (nearest + similar).filter { s(it.opt("type")) == "artist" && s(it.opt("ratingKey")) != artistKey }
            val seen = HashSet<String>()
            val picks = others.filter { seen.add(s(it.opt("ratingKey"))) }.take(8)
            val theirs = picks.flatMap { topTracks(s(it.opt("ratingKey")), 5) }
            rows = own.take(1) + shuffler(own.drop(1) + theirs)
        }
        val titles = HashSet<String>()
        val out = rows.filter { row ->
            val name = "${s(row.opt("showTitle")).lowercase()}|${s(row.opt("title")).lowercase().replace(Regex("[^a-z0-9]+"), " ").trim()}"
            s(row.opt("ratingKey")).isNotEmpty() && titles.add(name)
        }.take(60)
        return JSONObject().put("items", JSONArray(out))
    }

    // ---- voice activity ----

    private fun startOffset(row: JSONObject): Double =
        Js.number(Js.firstNonNullish(row.opt("startTimeOffset"), row.opt("start"), row.opt("startTimeMs")))

    fun voiceActivity(key: String, serverId: String?): JSONObject {
        fun result(available: Boolean, ms: List<Long>) = JSONObject().put("available", available).put("speechMs", JSONArray(ms))
        val server = items.resolveServer(serverId, key) ?: return result(false, emptyList())
        try {
            val m = items.metadata(key, server)
            val flagged = m.toString().contains("voiceactivity", ignoreCase = true)
            val speech = ArrayList<Long>()
            val bags = listOf(PlexClient.asList(m.opt("Marker")), PlexClient.asList(m.opt("VoiceActivity")), PlexClient.asList(PlexClient.containerOf(m).opt("Marker")))
            for (bag in bags) for (row in bag) {
                val type = s(Js.first(row.opt("type"), row.opt("markerType")) ?: "").lowercase()
                if (type.isNotEmpty() && type != "voice" && type != "voiceactivity" && !type.contains("voice")) continue
                val start = startOffset(row)
                if (start.isFinite() && start >= 0) speech.add(Math.floor(start).toLong())
            }
            val partId = s(PlexClient.asList(PlexClient.asList(m.opt("Media")).firstOrNull()?.opt("Part")).firstOrNull()?.opt("id")).replace(Regex("\\D"), "")
            if (partId.isNotEmpty()) {
                val indexPath = "/library/parts/${enc(partId)}/indexes/voiceActivity"
                val index = pms(indexPath, server, 6000)
                if (index != null) {
                    val intervals = PlexClient.asList(PlexClient.containerOf(index).opt("VoiceActivity")) + PlexClient.asList(index.opt("VoiceActivity")) + PlexClient.asList(PlexClient.containerOf(index).opt("Marker"))
                    for (row in intervals) { val start = startOffset(row); if (start.isFinite() && start >= 0) speech.add(Math.floor(start).toLong()) }
                }
                if (speech.isEmpty()) {
                    val base = if (server.uri.endsWith("/")) server.uri else "${server.uri}/"
                    val buf = try { probe("${base.trimEnd('/')}$indexPath?X-Plex-Token=${enc(server.accessToken ?: "")}") } catch (_: Exception) { null }
                    if (buf != null && buf.size > 64 && buf[0] != 0x3c.toByte() && buf[0] != 0x7b.toByte()) {
                        var prev = false
                        var i = 0
                        while (i < buf.size && speech.size < 400) {
                            val active = (buf[i].toInt() and 0xff) > 0
                            if (active && !prev) speech.add(i * 10L)
                            prev = active
                            i++
                        }
                    }
                }
            }
            val unique = speech.distinct().sorted().take(400)
            return result(flagged || unique.isNotEmpty(), unique)
        } catch (_: Exception) {
            return result(false, emptyList())
        }
    }

    // ---- subtitle search ----

    fun subtitleSearch(key: String, serverId: String?, language: String?): JSONObject {
        val server = items.resolveServer(serverId, key)
        if (server == null || key.isEmpty()) return JSONObject().put("items", JSONArray())
        val lang = (language ?: "").trim().ifEmpty { "en" }
        val data = pms("/library/metadata/${enc(key)}/subtitles?language=${enc(lang)}", server, 12000)
        val c = PlexClient.containerOf(data)
        val streams = PlexClient.asList(c.opt("Stream")) + PlexClient.asList(c.opt("Metadata")).flatMap { PlexClient.asList(it.opt("Stream")) }
        val out = ArrayList<JSONObject>()
        val seen = HashSet<String>()
        for (stream in streams) {
            val keyPath = s(stream.opt("key")).trim()
            if (keyPath.isEmpty()) continue
            val id = s(Js.first(stream.opt("id")) ?: keyPath)
            if (!seen.add(id)) continue
            val langName = s(Js.first(stream.opt("languageCode"), stream.opt("languageTag"), stream.opt("language")) ?: "").trim()
            val title = s(Js.first(stream.opt("title"), stream.opt("displayTitle")) ?: langName.ifEmpty { "Subtitle" }).trim()
            val suffix = if (langName.isNotEmpty() && !title.lowercase().contains(langName.lowercase())) " · $langName" else ""
            out.add(JSONObject().put("id", "os:$id").put("label", "$title$suffix · OpenSubtitles").put("url", "")
                .put("downloadKey", keyPath).put("codec", if (Js.truthy(stream.opt("codec"))) s(stream.opt("codec")) else JSONObject.NULL))
        }
        return JSONObject().put("items", JSONArray(out))
    }

    // ---- more ----

    private fun genreId(row: JSONObject): String {
        val id = s(row.opt("id")).replace(Regex("\\D"), "")
        if (id.isNotEmpty()) return id
        Regex("(?:^|[?&])genre=(\\d+)", RegexOption.IGNORE_CASE).find(s(row.opt("filter")))?.let { return it.groupValues[1] }
        return Regex("(?:genre/)?(\\d+)$", RegexOption.IGNORE_CASE).find(s(row.opt("key")))?.groupValues?.get(1) ?: ""
    }

    private fun genreTags(m: JSONObject): List<Pair<String, String>> {
        val seen = HashSet<String>()
        return PlexClient.asList(m.opt("Genre")).mapNotNull { row ->
            val title = s(Js.first(row.opt("tag"), row.opt("title")) ?: "").trim()
            if (title.isEmpty() || !seen.add(title.lowercase())) null else genreId(row) to title
        }
    }

    private fun coversGenre(hubs: List<JSONObject>, id: String, titleIn: String): Boolean {
        val title = titleIn.trim().lowercase()
        if (title.isEmpty() && id.isEmpty()) return false
        val titleRe = if (title.isNotEmpty()) Regex("^(top\\s+)?${Regex.escape(title)}$", RegexOption.IGNORE_CASE) else null
        return hubs.any { hub ->
            val hubTitle = s(hub.opt("title")).trim().lowercase()
            val hubId = s(hub.opt("identifier")).trim().lowercase()
            (id.isNotEmpty() && (hubId.contains(".genre.$id") || hubId.contains("genre/$id") || hubId.endsWith("genre.$id"))) ||
                (title.isNotEmpty() && hubTitle == title) || (titleRe != null && titleRe.matches(hubTitle))
        }
    }

    /** `mapFilterFacet`: Plex facet Directory rows as `{key, title}`, capped and sorted when there are too many. */
    fun mapFilterFacet(data: JSONObject?, facet: String, cap: Int = 250): List<Pair<String, String>> {
        val param = facet.trim()
        val rows = PlexClient.asList(PlexClient.containerOf(data).opt("Directory")).map { row ->
            val title = s(Js.first(row.opt("title"), row.opt("tag")) ?: "").trim()
            val keyRaw = s(Js.first(row.opt("key"), row.opt("id")) ?: "").trim()
            val fast = s(row.opt("fastKey"))
            val fromFast = if (param.isNotEmpty() && fast.isNotEmpty()) Regex("[?&]$param=([^&]+)", RegexOption.IGNORE_CASE).find(fast) else null
            var key = if (fromFast != null) java.net.URLDecoder.decode(fromFast.groupValues[1].replace("+", "%2B"), "UTF-8")
            else if (keyRaw.isNotEmpty() && !keyRaw.startsWith("/")) keyRaw else ""
            if (key.isEmpty() && param.isNotEmpty()) {
                val m = Regex("(?:$param/)?([^/?&=]+)$", RegexOption.IGNORE_CASE).find(keyRaw)
                key = m?.groupValues?.get(1)?.let { java.net.URLDecoder.decode(it.replace("+", "%2B"), "UTF-8") } ?: ""
            }
            if (key.isEmpty()) key = s(Js.first(row.opt("tag"), title) ?: "").trim()
            key to title.ifEmpty { key }
        }.filter { it.first.isNotEmpty() && it.second.isNotEmpty() }
        val seen = HashSet<String>()
        val unique = rows.filter { seen.add(it.first) }
        if (unique.size <= cap) return unique
        val collator = Collator.getInstance(Locale.ROOT).apply { strength = Collator.PRIMARY }
        return unique.sortedWith { a, b -> collator.compare(a.second, b.second) }.take(cap)
    }

    private fun genreHubs(core: JSONObject, kind: String, exclude: String, existing: List<JSONObject>, many: Boolean, server: PlexServer): List<JSONObject> {
        val section = s(core.opt("librarySectionID")).trim()
        if (section.isEmpty()) return emptyList()
        val plexType = if (kind == "show") "2" else "1"
        val genres = genreTags(core)
        var facet: List<Pair<String, String>>? = null
        val resolved = HashMap<String, String>()
        val hubs = ArrayList<JSONObject>()
        for ((tagId, title) in genres) {
            if (hubs.size >= 3) break
            var id = tagId.trim()
            if (id.isEmpty()) {
                val cached = resolved[title.lowercase()]
                if (cached != null) id = cached else {
                    if (facet == null) facet = mapFilterFacet(pms("/library/sections/${enc(section)}/genre?type=$plexType", server, 6000), "genre")
                    id = facet!!.firstOrNull { it.second.lowercase() == title.trim().lowercase() }?.first ?: ""
                    if (id.isNotEmpty()) resolved[title.lowercase()] = id
                }
            }
            if (id.isEmpty()) continue
            if (coversGenre(existing + hubs, id, title)) continue
            val rows = mapList(server, pms("/library/sections/${enc(section)}/all?type=$plexType&genre=${enc(id)}&sort=audienceRating:desc&X-Plex-Container-Start=0&X-Plex-Container-Size=16&includeGuids=1", server, 8000))
                .filter { Js.truthy(it.opt("ratingKey")) && s(it.opt("ratingKey")) != exclude }.take(16)
            if (rows.size < 2) continue
            val listPath = "/library/sections/${enc(section)}/all?type=$plexType&genre=${enc(id)}&sort=audienceRating:desc"
            hubs.add(JSONObject().put("title", title).put("identifier", "$kind.genre.$id").put("items", JSONArray(rows))
                .put("hubKey", if (many) "${server.id}::$listPath" else listPath)
                .put("collectionRatingKey", JSONObject.NULL).put("playlistRatingKey", JSONObject.NULL).put("serverId", server.id))
        }
        return hubs
    }

    fun more(key: String, serverId: String?): JSONObject {
        val server = items.resolveServer(serverId, key)
        if (server == null) return JSONObject().put("extras", JSONArray()).put("related", JSONArray()).put("onDeck", JSONObject.NULL)
        val extrasFuture = java.util.concurrent.CompletableFuture.supplyAsync { try { items.loadItemExtras(key, server, null) } catch (_: Exception) { emptyList() } }
        val data = pms("/hubs/metadata/${enc(key)}/related?count=16&includeMeta=1", server)
        val many = state.enabledServers().size > 1
        val related = ArrayList<JSONObject>()
        for (hub in PlexClient.asList(PlexClient.containerOf(data).opt("Hub"))) {
            var rows = PlexClient.asList(hub.opt("Metadata"))
            if (rows.isEmpty()) rows = PlexClient.asList(hub.opt("Directory"))
            val rawKey = s(Js.first(hub.opt("key"), hub.opt("hubKey")) ?: "").trim()
            val listPath = if (Regex("^https?://", RegexOption.IGNORE_CASE).containsMatchIn(rawKey))
                try { URI(rawKey).let { "${it.rawPath ?: ""}${if (it.rawQuery != null) "?" + it.rawQuery else ""}" } } catch (_: Exception) { "" }
            else if (rawKey.startsWith("/")) rawKey else ""
            val pathOnly = listPath.substringBefore('?')
            val safeKind = pathOnly.startsWith("/library/") || pathOnly.startsWith("/hubs/")
            if (rows.isEmpty() && safeKind) rows = PlexClient.asList(PlexClient.containerOf(pms(listPath, server)).opt("Metadata"))
            val mapped = mapList(server, wrap(rows))
            if (mapped.isEmpty()) continue
            val identifier = s(Js.first(hub.opt("hubIdentifier"), hub.opt("key"), hub.opt("title")) ?: "related")
            val safeHub = if (safeKind) listPath else ""
            related.add(JSONObject().put("title", s(Js.first(hub.opt("title")) ?: identifier)).put("identifier", identifier)
                .put("items", JSONArray(mapped))
                .put("hubKey", if (safeHub.isNotEmpty()) (if (many) "${server.id}::$safeHub" else safeHub) else JSONObject.NULL)
                .put("serverId", server.id))
        }
        val extras = extrasFuture.get()
        var onDeck: JSONObject? = null
        val core = meta(key, server)
        val kind = if (core != null) s(PlexItemMapper(server).mapItem(core).opt("type")).lowercase() else ""
        if (kind == "show" || kind == "season") onDeck = items.resolvePlayableEpisode(key, server, kind)
        if (core != null && (kind == "show" || kind == "movie")) related.addAll(genreHubs(core, kind, key, related.toList(), many, server))
        return JSONObject().put("extras", JSONArray(extras)).put("related", JSONArray(related)).put("onDeck", nul(onDeck))
    }

    // ---- artist facts ----

    private fun musicBrainzArtist(mbid: String): JSONObject? {
        val url = "https://musicbrainz.org/ws/2/artist/${enc(mbid)}?fmt=json"
        for (attempt in 0 until 2) {
            try {
                return transport.get(url, mapOf("Accept" to "application/json", "User-Agent" to "StreamPilot"), 10000)?.let { JSONObject(it) }
            } catch (e: PlexHttpException) {
                if (e.status != 503) return null
            } catch (_: Exception) { return null }
            sleep(1200)
        }
        return null
    }

    fun artistFacts(key: String, serverId: String?): JSONObject {
        val server = items.resolveServer(serverId, key)
        val cacheKey = "${server?.id ?: ""}|$key"
        artistFacts[cacheKey]?.let { return it }
        val m = if (server != null) PlexClient.asList(PlexClient.containerOf(pms("/library/metadata/${enc(key)}?includeGuids=1", server)).opt("Metadata")).firstOrNull() else null
        if (m == null || PlexItemMapper(server!!).normalizeItemType(m) != "artist") return JSONObject()
        fun tags(v: Any?) = JSONArray(PlexClient.asList(v).map { s(it.opt("tag")).trim() }.filter { it.isNotEmpty() }.take(4))
        val facts = JSONObject().put("styles", tags(m.opt("Style"))).put("moods", tags(m.opt("Mood")))
        val mbid = PlexClient.asList(m.opt("Guid")).map { s(it.opt("id")) }.firstOrNull { it.startsWith("mbid://") }?.substring(7) ?: ""
        val mb = if (mbid.isNotEmpty()) musicBrainzArtist(mbid) else null
        if (mb != null) {
            val kind = s(mb.opt("type"))
            val span = mb.optJSONObject("life-span") ?: JSONObject()
            facts.put("kind", if (kind == "Person") "person" else if (kind == "Group" || kind == "Orchestra" || kind == "Choir") "group" else "")
            if (Js.truthy(span.opt("begin"))) facts.put("begin", s(span.opt("begin")))
            if (Js.truthy(span.opt("end"))) facts.put("end", s(span.opt("end")))
            val area = (Js.first(mb.opt("begin-area"), mb.opt("area")) as? JSONObject)
            if (area != null && Js.truthy(area.opt("name"))) facts.put("beginArea", s(area.opt("name")))
        }
        artistFacts[cacheKey] = facts
        return facts
    }

    // ---- subtitle download ----

    private fun externalSubtitleStreams(key: String, server: PlexServer): List<JSONObject> {
        val m = PlexClient.asList(PlexClient.containerOf(pms("/library/metadata/${enc(key)}", server, 12000)).opt("Metadata")).firstOrNull() ?: JSONObject()
        return PlexClient.asList(m.opt("Media")).flatMap { PlexClient.asList(it.opt("Part")) }.flatMap { PlexClient.asList(it.opt("Stream")) }
            .filter { Js.number(it.opt("streamType")) == 3.0 && Regex("^/library/streams/").containsMatchIn(s(it.opt("key"))) }
    }

    /** `POST /item/{key}/subtitles/download`: have Plex fetch an OpenSubtitles hit, then return the new sidecar's URL. */
    fun downloadSubtitle(key: String, serverId: String?, downloadKey: String): JSONObject {
        val server = items.resolveServer(serverId, key)
        if (server == null || key.isEmpty() || downloadKey.isEmpty()) throw PlexHttpException(0, "Subtitle not available.")
        val base = if (server.uri.endsWith("/")) server.uri else "${server.uri}/"
        val before = externalSubtitleStreams(key, server).map { s(it.opt("id")) }.toSet()
        val put = PlexQuery().apply { set("key", downloadKey); set("X-Plex-Token", server.accessToken) }
        sender.send("PUT", "${base.trimEnd('/')}/library/metadata/${enc(key)}/subtitles?$put", PlexHeaders.build(state.clientId(), server.accessToken), 20000)
        HomeLoader.clearCaches()
        for (attempt in 0 until 8) {
            val added = externalSubtitleStreams(key, server).filter { s(it.opt("id")) !in before }
                .sortedByDescending { Js.number(Js.first(it.opt("id")) ?: 0).let { n -> if (n.isNaN()) 0.0 else n } }.firstOrNull()
            if (added != null) {
                val rooted = s(added.opt("key")).let { if (it.startsWith("/")) it else "/$it" }
                val query = PlexQuery.parse(rooted.substringAfter('?', "")).apply { set("X-Plex-Token", server.accessToken) }
                return JSONObject().put("url", "${base.trimEnd('/')}${rooted.substringBefore('?')}?$query")
                    .put("codec", if (Js.truthy(added.opt("codec"))) s(added.opt("codec")) else JSONObject.NULL)
            }
            sleep(1000)
        }
        throw PlexHttpException(0, "Plex did not add the subtitle.")
    }
}
