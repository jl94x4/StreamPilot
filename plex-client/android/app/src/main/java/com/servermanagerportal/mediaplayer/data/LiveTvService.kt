package com.servermanagerportal.mediaplayer.data

import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap

/**
 * The Live TV read routes of plexDirect.ts: `/livetv/sources`, `/livetv/guide` and `/livetv/onnow`. Tuning and
 * stopping a channel belong to playback and are not here. The TMDB / Discover backdrop lookup is not either.
 */
class LiveTvService(
    private val client: PlexClient,
    private val state: PlexState,
    private val now: () -> Long = System::currentTimeMillis,
    /** The free services (Plex, Pluto ...), shown after the DVR's, one tab each; empty when this caller has none. */
    private val free: List<FreeTvSource> = emptyList(),
) {
    companion object {
        private class Hit(val prefix: String, val query: Int)
        private val guideHits = ConcurrentHashMap<String, Hit>()
        fun clearCaches() = guideHits.clear()
    }

    private val activity = ActivityPages(client, state)
    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
    private fun pms(path: String, server: PlexServer, timeoutMs: Int): JSONObject? =
        try { client.pms(path, server, timeoutMs) } catch (_: Exception) { null }
    private fun img(server: PlexServer, path: Any?, w: Int, h: Int): Any? = PlexImages.imageUrl(server, Js.str(path), w, h)

    // ---- sources ----

    fun loadLiveTvForServer(server: PlexServer): List<JSONObject> {
        val dvrs = LiveTv.mapLiveTvDvrs(pms("/livetv/dvrs", server, 12000), server)
        if (dvrs.isEmpty()) return emptyList()
        val providerPrefixes = LiveTv.epgPrefixesFromProviders(pms("/media/providers", server, 12000))
        val sources = ArrayList<JSONObject>()
        for (dvr in dvrs) {
            val dvrId = dvr.getString("id")
            val detail = pms("/livetv/dvrs/${enc(dvrId)}", server, 12000)
            val detailed = LiveTv.mapLiveTvDvrs(detail, server).firstOrNull() ?: dvr
            val prefixes = LiveTv.epgPrefixCandidates(JSONObject(detailed.toString()).put("id", dvrId), providerPrefixes)
            val mappings = Js.list(detailed.opt("channelMappings"))
            val extras = LiveTv.Extras(dvrId = dvrId, serverId = server.id, channelMappings = mappings)
            var epg = prefixes.firstOrNull() ?: ""
            var channels: List<JSONObject> = emptyList()
            for (prefix in prefixes) {
                channels = LiveTv.mapLiveTvChannels(pms("$prefix/lineups/dvr/channels", server, 12000), extras)
                if (channels.any { Js.truthy(it.opt("title")) && Js.str(it.opt("title")) != Js.str(it.opt("number")) }) { epg = prefix; break }
            }
            if (channels.isEmpty()) channels = LiveTv.mapLiveTvChannels(pms("/livetv/epg/channels", server, 12000), extras)
            if (channels.isEmpty()) channels = LiveTv.mapLiveTvChannels(JSONObject(), extras)
            channels = channels.sortedWith { a, b -> LiveTv.numericComparator.compare(Js.str(a.opt("number")), Js.str(b.opt("number"))) }
            val source = JSONObject(detailed.toString())
            source.put("epgPrefix", epg)
            source.put("epgPrefixes", JSONArray((listOf(epg) + prefixes.filter { it != epg }).filter { it.isNotEmpty() }))
            source.put("channels", JSONArray(channels.map { ch ->
                val out = JSONObject(ch.toString())
                out.put("thumb", img(server, ch.opt("thumb"), 120, 120) ?: ch.opt("thumb") ?: JSONObject.NULL)
                out
            }))
            sources.add(source)
        }
        return sources
    }

    fun sources(): JSONObject {
        val dvrs = state.enabledServers().flatMap { server -> try { loadLiveTvForServer(server) } catch (_: Exception) { emptyList() } }
        val all = dvrs + freeSources(numberAfter(dvrs))
        return JSONObject().put("sources", JSONArray(all))
            .put("available", all.any { Js.list(it.opt("channels")).isNotEmpty() })
    }

    private fun freeSources(from: Int): List<JSONObject> {
        var n = from
        val out = ArrayList<JSONObject>()
        for (f in free) {
            val src = try { f.source(n) } catch (_: Exception) { null } ?: continue
            out.add(src)
            n += Js.list(src.opt("channels")).size
        }
        return out
    }

    /** The first channel number each free service takes: they follow the DVR's and each other, so no number repeats. */
    private fun freeStarts(dvrSources: List<JSONObject>): Map<String, Int> {
        var n = numberAfter(dvrSources)
        val out = LinkedHashMap<String, Int>()
        for (f in free) { out[f.id] = n; n += try { f.channelCount() } catch (_: Exception) { 0 } }
        return out
    }

    /** The first number the free channels take: one past the highest numeric DVR channel, so the two lists never repeat a number. */
    private fun numberAfter(dvrSources: List<JSONObject>): Int =
        (dvrSources.flatMap { Js.list(it.opt("channels")) }.mapNotNull { Js.str(it.opt("number")).trim().toIntOrNull() }.maxOrNull() ?: 0) + 1

    /** More free guide rows, behind the first page: channels [skip] on. */
    fun freeGuidePage(sourceId: String, startsAt: Long, endsAt: Long, numberFrom: Int, skip: Int): List<JSONObject> =
        try { free.firstOrNull { it.id == sourceId }?.guideRows(startsAt, endsAt, numberFrom, skip, PlexFreeTv.GUIDE_PAGE) ?: emptyList() } catch (_: Exception) { emptyList() }

    private fun freeWanted(query: Map<String, String>, id: String): Boolean { val w = query["server"].orEmpty(); return w.isEmpty() || w == id }

    // ---- guide ----

    /** `loadLiveGuide`: the guide for one DVR and window, trying the known grid query forms. */
    fun loadLiveGuide(server: PlexServer, source: JSONObject, startsAt: Long, endsAt: Long): List<JSONObject> {
        val extras = LiveTv.Extras(dvrId = Js.str(source.opt("id")), serverId = server.id)
        val channels = Js.list(source.opt("channels"))
        val empty = LiveTv.mapLiveTvGuide(null, channels, extras)
        val listed = (source.opt("epgPrefixes") as? JSONArray)?.let { a -> (0 until a.length()).map { Js.str(a.get(it)) } } ?: emptyList()
        val prefixes = if (listed.isNotEmpty()) listed else Js.str(source.opt("epgPrefix")).let { if (it.isNotEmpty()) listOf(it) else emptyList() }
        if (prefixes.isEmpty()) return empty
        val hitKey = "${server.id}|${Js.str(source.opt("id"))}"
        val queries = LiveTv.liveTvGridQueries(startsAt, endsAt)
        val attempts = ArrayList<Pair<String, Int>>()
        guideHits[hitKey]?.let { if (it.prefix in prefixes) attempts.add(it.prefix to it.query) }
        for (prefix in prefixes) queries.indices.forEach { q -> if (attempts.none { it.first == prefix && it.second == q }) attempts.add(prefix to q) }
        for ((prefix, q) in attempts) {
            val grid = pms("$prefix/grid?${queries[q].replace(">", "%3E").replace("<", "%3C")}", server, 15000) ?: continue
            val mapped = LiveTv.mapLiveTvGuide(grid, channels, extras)
            if (LiveTv.guideHasAirings(mapped, startsAt, endsAt)) {
                guideHits[hitKey] = Hit(prefix, q)
                return LiveTv.clipGuideWindow(mapped, startsAt, endsAt)
            }
        }
        return empty
    }

    /**
     * `GET /livetv/guide?hours=&startsAt=&endsAt=&server=`. Servers are read side by side, so one that is slow or offline does
     * not hold up the others. [onPartial] gets the guide so far (same shape) each time another part of it is ready.
     */
    fun guide(query: Map<String, String>, onPartial: ((JSONObject) -> Unit)? = null): JSONObject {
        val hours = Js.number(Js.first(query["hours"]) ?: 4).let { if (it.isNaN()) 4.0 else it }
        val window = LiveTv.liveTvGuideWindow(now(), hours)
        val startsAt = Js.number(Js.first(query["startsAt"]) ?: window.first).toLong()
        val endsAt = Js.number(Js.first(query["endsAt"]) ?: window.second).toLong()
        val wanted = query["server"] ?: ""
        val servers = state.enabledServers().filter { wanted.isEmpty() || wanted == it.id }
        val dvrParts = arrayOfNulls<Pair<List<JSONObject>, List<JSONObject>>>(servers.size) // sources, guides
        val guides = ArrayList<JSONObject>()
        fun result() = JSONObject().put("startsAt", startsAt).put("endsAt", endsAt).put("guides", JSONArray(guides))
        fun dvrGuides() = dvrParts.flatMap { it?.second ?: emptyList() }
        val lock = Any()
        servers.mapIndexed { i, server ->
            Thread {
                val part = try { serverGuide(server, startsAt, endsAt) } catch (_: Exception) { emptyList<JSONObject>() to emptyList<JSONObject>() }
                synchronized(lock) {
                    dvrParts[i] = part
                    if (part.second.isNotEmpty() && onPartial != null) { guides.clear(); guides.addAll(dvrGuides()); onPartial(result()) }
                }
            }.apply { start() }
        }.forEach { it.join() }
        guides.clear(); guides.addAll(dvrGuides())
        val dvrSources = dvrParts.flatMap { it?.first ?: emptyList() }
        val starts = freeStarts(dvrSources)
        for (f in free) {
            if (!freeWanted(query, f.id)) continue
            val numberFrom = starts[f.id] ?: 1
            val rows = try { f.guideRows(startsAt, endsAt, numberFrom, 0, PlexFreeTv.GUIDE_CHANNELS) } catch (_: Exception) { emptyList() }
            if (rows.isNotEmpty()) guides.add(JSONObject()
                .put("source", JSONObject().put("numberFrom", numberFrom).put("channelCount", try { f.channelCount() } catch (_: Exception) { 0 }).put("id", f.id).put("serverId", f.id).put("serverName", f.name).put("tuners", JSONObject.NULL)
                    .also { s -> (f as? com.servermanagerportal.mediaplayer.data.iptv.XtreamSource)?.categoryInfo()?.let { ci -> ci.keys().forEach { k -> s.put(k, ci.get(k)) } } })
                .put("startsAt", startsAt).put("endsAt", endsAt).put("rows", JSONArray(rows)))
            if (rows.isNotEmpty()) onPartial?.invoke(result())
        }
        return result()
    }

    /** One server's DVRs and their guides. */
    private fun serverGuide(server: PlexServer, startsAt: Long, endsAt: Long): Pair<List<JSONObject>, List<JSONObject>> {
        val sources = loadLiveTvForServer(server)
        return sources to sources.map { source ->
            val rows = loadLiveGuide(server, source, startsAt, endsAt)
            JSONObject()
                .put("source", JSONObject().put("id", source.opt("id")).put("serverId", server.id).put("serverName", source.opt("serverName")).put("tuners", source.opt("tuners")))
                .put("startsAt", startsAt).put("endsAt", endsAt)
                .put("rows", JSONArray(rows.map { row ->
                    val channel = JSONObject(row.getJSONObject("channel").toString())
                    channel.put("thumb", img(server, channel.opt("thumb"), 120, 120) ?: channel.opt("thumb") ?: JSONObject.NULL)
                    JSONObject().put("channel", channel).put("airings", JSONArray(Js.list(row.opt("airings")).map { airing ->
                        val a = JSONObject(airing.toString())
                        a.put("thumb", img(server, a.opt("thumb"), 360, 540) ?: a.opt("thumb") ?: JSONObject.NULL)
                        a.put("art", img(server, a.opt("art"), 1280, 720) ?: a.opt("art") ?: JSONObject.NULL)
                        a
                    }))
                }))
        }
    }

    /**
     * `GET /livetv/nownext?dvrId=&channelId=`: one channel with what is on it now and what follows (the channel banner in the
     * player). Answers `{channel, airings}` with the airings of the next few hours in order, or an empty object.
     */
    fun nowNext(query: Map<String, String>): JSONObject {
        val dvrId = query["dvrId"].orEmpty(); val channelId = query["channelId"].orEmpty()
        if (dvrId.isEmpty() || channelId.isEmpty()) return JSONObject()
        val from = now() / 1000; val to = from + 4 * 3600
        val servers = state.enabledServers()
        val dvrSources = ArrayList<JSONObject>()
        val perServer = servers.map { server -> server to (try { loadLiveTvForServer(server) } catch (_: Exception) { emptyList() }).also { dvrSources.addAll(it) } }
        val f = free.firstOrNull { it.id == dvrId }
        if (f != null) {
            val numberFrom = freeStarts(dvrSources)[f.id] ?: 1
            val index = f.channels(numberFrom).indexOfFirst { Js.str(it.opt("id")) == channelId }
            if (index < 0) return JSONObject()
            val row = f.guideRows(from, to, numberFrom, index, 1).firstOrNull() ?: return JSONObject()
            return JSONObject().put("channel", row.opt("channel")).put("airings", row.opt("airings") ?: JSONArray())
        }
        for ((server, sources) in perServer) for (source in sources) {
            if (Js.str(source.opt("id")) != dvrId) continue
            val row = loadLiveGuide(server, source, from, to).firstOrNull { Js.str(it.optJSONObject("channel")?.opt("id")) == channelId } ?: continue
            val channel = JSONObject(row.getJSONObject("channel").toString())
            channel.put("thumb", img(server, channel.opt("thumb"), 120, 120) ?: channel.opt("thumb") ?: JSONObject.NULL)
            return JSONObject().put("channel", channel).put("airings", JSONArray(Js.list(row.opt("airings"))))
        }
        return JSONObject()
    }

    // ---- on now ----

    private fun libraryArtForLiveTitle(title: String, year: Any?, preferShow: Boolean, server: PlexServer): String? {
        if (title.trim().isEmpty()) return null
        val yearKey = if (!Js.isNullish(year) && Js.str(year).trim().isNotEmpty()) Js.str(year) else null
        for (type in if (preferShow) listOf("show", "movie") else listOf("movie", "show")) {
            val hit = activity.matchLibraryByGuids(emptyList(), title.trim(), yearKey, type, server)
            val art = Js.first(hit?.opt("backdropArt"), hit?.opt("art"))
            if (art != null) return Js.str(art)
        }
        return null
    }

    private fun titleOf(item: JSONObject): Pair<String, String> {
        val episode = Js.str(item.opt("episodeTitle")).trim()
        val title = Js.str(if (episode.isNotEmpty()) Js.first(item.opt("showTitle"), item.opt("title")) ?: "" else item.opt("title")).trim()
        return episode to title
    }

    /** `enrichLiveAiringsWithLibraryArt`: borrow the library's show or movie backdrop when the guide only has a poster. */
    fun enrichWithLibraryArt(items: List<JSONObject>, server: PlexServer): List<JSONObject> {
        if (items.isEmpty()) return items
        val lookups = LinkedHashMap<String, Triple<String, Any?, Boolean>>()
        for (item in items) {
            if (!LiveTv.liveAiringNeedsLibraryArt(item)) continue
            val (episode, title) = titleOf(item)
            if (title.isEmpty()) continue
            val key = title.lowercase()
            if (key in lookups) continue
            lookups[key] = Triple(title, item.opt("year"), episode.isNotEmpty())
        }
        if (lookups.isEmpty()) return items
        val art = HashMap<String, String?>()
        ActivityPages.mapPool(lookups.entries.toList(), 3) { (key, meta) -> key to libraryArtForLiveTitle(meta.first, meta.second, meta.third, server) }
            .forEach { (k, v) -> art[k] = v }
        return items.map { item ->
            if (!LiveTv.liveAiringNeedsLibraryArt(item)) return@map item
            val (_, title) = titleOf(item)
            if (title.isEmpty()) return@map item
            val found = art[title.lowercase()] ?: return@map item
            JSONObject(item.toString()).put("art", img(server, found, 1280, 720) ?: found)
        }
    }

    /** `GET /livetv/onnow`: what is airing on every channel right now. */
    fun onNow(query: Map<String, String>): JSONObject {
        val nowSec = Math.floor(now() / 1000.0).toLong()
        val window = LiveTv.liveTvGuideWindow(now(), 2.0)
        val items = ArrayList<JSONObject>()
        val dvrSeen = ArrayList<JSONObject>()
        for (server in state.enabledServers()) {
            val wanted = query["server"] ?: ""
            if (wanted.isNotEmpty() && wanted != server.id) continue
            val sources = try { loadLiveTvForServer(server) } catch (_: Exception) { emptyList() }
            dvrSeen.addAll(sources)
            for (source in sources) {
                var mapped: List<JSONObject> = emptyList()
                val epg = Js.str(source.opt("epgPrefix"))
                if (epg.isNotEmpty()) {
                    val watch = pms("$epg/watchnow/all", server, 12000)
                    mapped = LiveTv.mapLiveTvGuide(watch, Js.list(source.opt("channels")), LiveTv.Extras(dvrId = Js.str(source.opt("id")), serverId = server.id))
                }
                if (mapped.none { Js.list(it.opt("airings")).isNotEmpty() }) mapped = loadLiveGuide(server, source, window.first, window.second)
                val airings = LiveTv.onNowFromGuide(mapped, nowSec).map { airing ->
                    JSONObject(airing.toString())
                        .put("thumb", img(server, airing.opt("thumb"), 360, 540) ?: airing.opt("thumb") ?: JSONObject.NULL)
                        .put("art", img(server, airing.opt("art"), 1280, 720) ?: airing.opt("art") ?: JSONObject.NULL)
                }
                items.addAll(enrichWithLibraryArt(airings, server))
            }
        }
        val onNowStarts = freeStarts(dvrSeen)
        for (f in free) if (freeWanted(query, f.id)) items.addAll(try { f.onNow(onNowStarts[f.id] ?: 1) } catch (_: Exception) { emptyList() })
        return JSONObject().put("items", JSONArray(items))
    }
}
