package com.servermanagerportal.mediaplayer.data

import org.json.JSONArray
import org.json.JSONObject
import java.text.Collator
import java.util.Locale

/** Pure Live TV / DVR mappers, ported from lib/media-player/liveTv.js. */
object LiveTv {
    const val LIVE_AIRING_TYPE = "liveAiring"
    private val nul = JSONObject.NULL

    class Extras(
        val dvrId: String = "",
        val serverId: String = "",
        val channelMappings: List<JSONObject>? = null,
        val deviceIdentifier: String = "",
        val channelKey: String = "",
        val enabled: Boolean? = null,
        val channelId: String = "",
    )

    // ---- small helpers ----

    private fun str(v: Any?) = Js.str(v)
    private fun trimmed(v: Any?) = Js.str(v).trim()
    private fun list(v: Any?) = Js.list(v)
    private fun container(data: JSONObject?) = PlexClient.containerOf(data)
    private fun orEmpty(vararg v: Any?) = Js.str(Js.first(*v) ?: "").trim()
    private fun nullIfEmpty(s: String): Any = if (s.isEmpty()) nul else s
    private fun num(v: Any?) = Js.number(v).let { if (it.isNaN()) 0.0 else it }

    /** ICU-like `localeCompare(..., { numeric: true })`: digit runs compare as numbers, the rest by collation. */
    val numericComparator: Comparator<String> = run {
        val collator = Collator.getInstance(Locale.ENGLISH)
        val chunk = Regex("\\d+|\\D+")
        Comparator { a, b ->
            val x = chunk.findAll(a).map { it.value }.toList()
            val y = chunk.findAll(b).map { it.value }.toList()
            var i = 0
            while (i < x.size && i < y.size) {
                val p = x[i]; val q = y[i]
                val c = if (p[0].isDigit() && q[0].isDigit()) java.math.BigInteger(p).compareTo(java.math.BigInteger(q)) else collator.compare(p, q)
                if (c != 0) return@Comparator c
                i++
            }
            x.size.compareTo(y.size)
        }
    }

    fun unixSeconds(value: Any?): Long {
        if (Js.isNullish(value) || (value is String && value.isEmpty())) return 0
        val n = Js.number(value)
        if (!n.isNaN() && !n.isInfinite() && n > 0) return if (n > 1e12) Math.floor(n / 1000).toLong() else Math.floor(n).toLong()
        val parsed = try { java.time.OffsetDateTime.parse(str(value)).toInstant().toEpochMilli() } catch (_: Exception) {
            try { java.time.Instant.parse(str(value)).toEpochMilli() } catch (_: Exception) { 0L }
        }
        return if (parsed > 0) Math.floor(parsed / 1000.0).toLong() else 0
    }

    fun liveTvGuideWindow(nowMs: Long, hours: Double = 4.0): Pair<Long, Long> {
        val start = Math.floor(Math.floor(nowMs / 1000.0) / 1800).toLong() * 1800
        val h = if (hours.isNaN() || hours == 0.0) 4.0 else hours
        val span = Math.max(1.0, Math.min(12.0, h)).toLong() * 3600
        return start to start + span
    }

    fun liveTvGridQueries(startsAt: Long, endsAt: Long) = listOf(
        "type=1,4&sort=beginsAt&endsAt>=$startsAt&beginsAt<=$endsAt",
        "type=1,4&sort=beginsAt&endsAt>>=$startsAt&beginsAt<<=$endsAt",
        "type=1,4&sort=beginsAt",
        "startsAt=$startsAt&endsAt=$endsAt",
    )

    fun guideHasAirings(rows: List<JSONObject>, startsAt: Long, endsAt: Long) = rows.any { row ->
        list(row.opt("airings")).any { a ->
            val s = num(a.opt("liveStartsAt")); val e = Js.first(a.opt("liveEndsAt"), a.opt("liveStartsAt"))
            s < endsAt && num(e) > startsAt
        }
    }

    fun clipGuideWindow(rows: List<JSONObject>, startsAt: Long, endsAt: Long): List<JSONObject> = rows.map { row ->
        val out = JSONObject(row.toString())
        out.put("airings", JSONArray(list(row.opt("airings")).filter { a ->
            val s = num(a.opt("liveStartsAt"))
            val e = if (Js.truthy(a.opt("liveEndsAt"))) num(a.opt("liveEndsAt")) else s + 1
            s < endsAt && e > startsAt
        }))
        out
    }

    // ---- EPG prefixes ----

    fun epgPrefixFromLineup(lineup: Any?): String {
        val m = Regex("tv\\.plex\\.providers\\.epg\\.[^/:]+(?::[^/]+)?", RegexOption.IGNORE_CASE).find(trimmed(lineup)) ?: return ""
        return "/" + m.value.trimEnd('/')
    }

    fun epgPrefixesFromProviders(data: JSONObject?): List<String> {
        val out = ArrayList<String>()
        fun push(v: Any?) { val p = str(v).trimEnd('/'); if (p.isNotEmpty() && p !in out) out.add(p) }
        for (provider in list(container(data).opt("MediaProvider"))) {
            val id = str(Js.first(provider.opt("identifier"), provider.opt("id")) ?: "")
            val isEpg = Regex("tv\\.plex\\.providers\\.epg", RegexOption.IGNORE_CASE).containsMatchIn(id)
            for (feature in list(provider.opt("Feature"))) {
                Regex("^(/tv\\.plex\\.providers\\.epg\\.[^/]+)", RegexOption.IGNORE_CASE).find(str(feature.opt("key")))?.let { push(it.groupValues[1]) }
            }
            if (isEpg) {
                if (id.contains(':')) push("/$id")
                val key = str(provider.opt("key"))
                if (Regex("^/tv\\.plex\\.providers\\.epg\\.", RegexOption.IGNORE_CASE).containsMatchIn(key)) push(key.substringBefore('?'))
            }
        }
        return out
    }

    fun epgPrefixCandidates(dvr: JSONObject?, providerPrefixes: List<String>): List<String> {
        val out = ArrayList<String>()
        fun push(v: Any?) { val p = str(v).trimEnd('/'); if (p.isNotEmpty() && p !in out) out.add(p) }
        val lineupType = Regex("tv\\.plex\\.providers\\.epg\\.([a-z0-9_-]+)", RegexOption.IGNORE_CASE).find(str(dvr?.opt("lineup")))?.groupValues?.get(1)
        val matching = providerPrefixes.filter { lineupType == null || lineupType.isEmpty() || it.lowercase().contains("epg.${lineupType.lowercase()}") }
        val id = str(dvr?.opt("id"))
        if (id.isNotEmpty()) providerPrefixes.filter { it.endsWith(":$id") }.forEach { push(it) }
        matching.forEach { push(it) }
        if (!lineupType.isNullOrEmpty() && id.isNotEmpty()) push("/tv.plex.providers.epg.$lineupType:$id")
        providerPrefixes.forEach { push(it) }
        if (Js.truthy(dvr?.opt("epgPrefix"))) push(dvr?.opt("epgPrefix"))
        return out
    }

    // ---- DVRs and channels ----

    fun mapLiveTvDvr(raw: JSONObject, server: PlexServer?): JSONObject? {
        val key = orEmpty(raw.opt("key"), raw.opt("uuid"))
        if (key.isEmpty()) return null
        val devices = list(raw.opt("Device"))
        val mappings = devices.flatMap { list(it.opt("ChannelMapping")) }
        fun flag(v: Any?) = !(v == "0" || (v is Number && v.toDouble() == 0.0) || v == false)
        return JSONObject()
            .put("id", key)
            .put("serverId", str(server?.id))
            .put("serverName", str(server?.name))
            .put("uuid", str(raw.opt("uuid")))
            .put("lineup", str(raw.opt("lineup")))
            .put("language", str(raw.opt("language")))
            .put("tuners", num(devices.firstOrNull()?.opt("tuners")).let { if (it == 0.0) nul else Js.json(it) })
            .put("make", str(devices.firstOrNull()?.opt("make")))
            .put("model", str(devices.firstOrNull()?.opt("model")))
            .put("epgPrefix", epgPrefixFromLineup(raw.opt("lineup")))
            .put("channelMappings", JSONArray(mappings.map { row ->
                JSONObject()
                    .put("channelKey", str(Js.first(row.opt("channelKey"), row.opt("key")) ?: ""))
                    .put("deviceIdentifier", str(Js.first(row.opt("deviceIdentifier"), row.opt("channelIdentifier")) ?: ""))
                    .put("enabled", flag(row.opt("enabled")))
            }.filter { Js.truthy(it.opt("deviceIdentifier")) || Js.truthy(it.opt("channelKey")) }))
    }

    fun mapLiveTvDvrs(data: JSONObject?, server: PlexServer?): List<JSONObject> {
        val c = container(data)
        return list(Js.first(c.opt("Dvr"), c.opt("DVR"))).mapNotNull { mapLiveTvDvr(it, server) }
    }

    fun mapLiveTvChannel(raw: JSONObject?, extras: Extras): JSONObject? {
        val number = orEmpty(raw?.opt("channelIdentifier"), raw?.opt("identifier"), raw?.opt("number"), raw?.opt("channelNumber"), raw?.opt("vcn"), extras.deviceIdentifier)
        val key = orEmpty(raw?.opt("key"), raw?.opt("ratingKey"), raw?.opt("gridKey"), raw?.opt("id"), extras.channelKey, number)
        val title = orEmpty(raw?.opt("title"), raw?.opt("tag"), raw?.opt("callSign"), raw?.opt("name"))
        if (key.isEmpty() && number.isEmpty()) return null
        val hd = raw?.opt("hd").let { it == true || (it is Number && it.toDouble() == 1.0) } ||
            Regex("hd", RegexOption.IGNORE_CASE).containsMatchIn(str(raw?.opt("title")))
        return JSONObject()
            .put("id", key.ifEmpty { number })
            .put("channelKey", key.ifEmpty { number })
            .put("number", number)
            .put("callSign", orEmpty(raw?.opt("callSign"), raw?.opt("shortTitle")).ifEmpty { title })
            .put("title", title.ifEmpty { number })
            .put("thumb", nullIfEmpty(orEmpty(raw?.opt("thumb"), raw?.opt("art"), raw?.opt("poster"), raw?.opt("composite"))))
            .put("hd", hd)
            .put("dvrId", extras.dvrId)
            .put("serverId", extras.serverId)
            .put("enabled", extras.enabled != false)
    }

    fun mapLiveTvChannels(data: JSONObject?, extras: Extras): List<JSONObject> {
        val root = container(data)
        val rows = list(Js.first(root.opt("Channel"), root.opt("Directory"), root.opt("Metadata")))
        val mapped = rows.mapNotNull { mapLiveTvChannel(it, extras) }
        if (mapped.isNotEmpty()) return mapped
        return (extras.channelMappings ?: emptyList()).filter { it.opt("enabled") != false }.mapNotNull {
            mapLiveTvChannel(JSONObject().put("identifier", it.opt("deviceIdentifier")).put("key", it.opt("channelKey")), extras)
        }
    }

    // ---- airings ----

    private fun airingPoster(raw: JSONObject?): String? {
        val image = list(raw?.opt("Image")).firstOrNull { Regex("poster", RegexOption.IGNORE_CASE).containsMatchIn(str(it.opt("type"))) && Js.truthy(it.opt("url")) }
        return orEmpty(raw?.opt("thumb"), raw?.opt("grandparentThumb"), raw?.opt("parentThumb"), image?.opt("url")).ifEmpty { null }
    }

    fun isLivePosterArtUrl(url: Any?, posterUrl: Any? = ""): Boolean {
        val value = trimmed(url)
        if (value.isEmpty()) return true
        val poster = trimmed(posterUrl)
        if (poster.isNotEmpty() && value == poster) return true
        return Regex("/artwork/(poster|thumbnail)(/|$|\\?)", RegexOption.IGNORE_CASE).containsMatchIn(value) ||
            Regex("[?&]type=poster\\b", RegexOption.IGNORE_CASE).containsMatchIn(value)
    }

    private fun airingArt(raw: JSONObject?, posterUrl: String?): String? {
        val image = list(raw?.opt("Image")).firstOrNull {
            Regex("^(background|art|fanart|landscape|banner)$", RegexOption.IGNORE_CASE).matches(str(it.opt("type"))) &&
                (Js.truthy(it.opt("url")) || Js.truthy(it.opt("path")))
        }
        for (candidate in listOf(Js.first(image?.opt("url"), image?.opt("path")), raw?.opt("grandparentArt"), raw?.opt("parentArt"), raw?.opt("art"))) {
            val value = trimmed(candidate)
            if (value.isNotEmpty() && !isLivePosterArtUrl(value, posterUrl)) return value
        }
        return null
    }

    fun liveAiringNeedsLibraryArt(item: JSONObject): Boolean {
        val art = orEmpty(item.opt("art"), item.opt("backdropArt"))
        val thumb = trimmed(item.opt("thumb"))
        return art.isEmpty() || isLivePosterArtUrl(art, thumb)
    }

    fun mapLiveTvAiring(raw: JSONObject, channel: JSONObject?, extras: Extras): JSONObject {
        val startsAt = unixSeconds(Js.firstNonNullish(raw.opt("beginsAt"), raw.opt("startTimeOffset"), raw.opt("originallyAvailableAt"), raw.opt("startTime"), raw.opt("start")))
        val endsRaw = unixSeconds(Js.firstNonNullish(raw.opt("endsAt"), raw.opt("endTimeOffset"), raw.opt("stopTime"), raw.opt("stop")))
        val endsAt = if (endsRaw != 0L) endsRaw else if (startsAt != 0L) startsAt + 1800 else 0L
        val title = orEmpty(raw.opt("grandparentTitle"), raw.opt("title"), channel?.opt("title")).ifEmpty { "Live" }
        val episode = if (Js.truthy(raw.opt("title")) && Js.truthy(raw.opt("grandparentTitle"))) trimmed(raw.opt("title")) else ""
        val ratingKey = orEmpty(raw.opt("ratingKey"), raw.opt("key")).ifEmpty { "${str(channel?.opt("id")).ifEmpty { "ch" }}:$startsAt" }
        val poster = airingPoster(raw) ?: Js.str(channel?.opt("thumb")).ifEmpty { null }
        val isEpisode = episode.isNotEmpty() && title != episode
        val outTitle = if (isEpisode) title else title.ifEmpty { episode.ifEmpty { orEmpty(channel?.opt("callSign")).ifEmpty { "Live" } } }
        val parentIndex = num(raw.opt("parentIndex"))
        val index = num(raw.opt("index"))
        val premiere = raw.opt("premiere").let { it == "1" || (it is Number && it.toDouble() == 1.0) || it == true }
        return JSONObject()
            .put("ratingKey", ratingKey)
            .put("title", outTitle)
            .put("showTitle", if (isEpisode) title else (Js.first(channel?.opt("title")) ?: nul))
            .put("episodeTitle", if (isEpisode) episode else nul)
            .put("type", LIVE_AIRING_TYPE)
            .put("summary", orEmpty(raw.opt("summary"), raw.opt("tagline")))
            .put("thumb", poster ?: nul)
            .put("art", airingArt(raw, poster) ?: nul)
            .put("year", if (Js.truthy(raw.opt("year"))) Js.json(num(raw.opt("year"))) else nul)
            .put("contentRating", nullIfEmpty(trimmed(raw.opt("contentRating"))))
            .put("index", if (index > 0 && episode.isNotEmpty()) Js.json(index) else nul)
            .put("parentIndex", if (parentIndex > 0 && episode.isNotEmpty()) Js.json(parentIndex) else nul)
            .put("genres", JSONArray(list(raw.opt("Genre")).map { trimmed(it.opt("tag")) }.filter { it.isNotEmpty() }.take(3)))
            .put("cast", JSONArray(list(raw.opt("Role")).mapIndexed { i, row ->
                JSONObject().put("id", str(Js.first(row.opt("id")) ?: "role-$i")).put("name", trimmed(row.opt("tag"))).put("role", trimmed(row.opt("role")))
            }.filter { it.getString("name").isNotEmpty() }.take(6)))
            .put("writers", JSONArray(list(raw.opt("Writer")).map { trimmed(it.opt("tag")) }.filter { it.isNotEmpty() }.take(3)))
            .put("liveIsNew", premiere)
            .put("liveResolution", nullIfEmpty(trimmed(raw.opt("videoResolution"))))
            .put("durationMs", if (startsAt != 0L && endsAt != 0L) Js.json(Math.max(0.0, (endsAt - startsAt) * 1000.0)) else nul)
            .put("viewOffsetMs", 0)
            .put("canPlay", true)
            .put("serverId", str(Js.first(extras.serverId.ifEmpty { null }, channel?.opt("serverId")) ?: ""))
            .put("liveChannelId", str(Js.first(channel?.opt("id"), extras.channelId.ifEmpty { null }) ?: ""))
            .put("liveChannelNumber", str(channel?.opt("number")))
            .put("liveChannelTitle", str(Js.first(channel?.opt("title"), channel?.opt("callSign")) ?: ""))
            .put("liveDvrId", str(Js.first(channel?.opt("dvrId"), extras.dvrId.ifEmpty { null }) ?: ""))
            .put("liveStartsAt", startsAt)
            .put("liveEndsAt", endsAt)
    }

    // ---- guide ----

    private fun isFlatGrid(rows: List<JSONObject>) = rows.any { row ->
        list(row.opt("Media")).any { m -> !Js.isNullish(m.opt("beginsAt")) || !Js.isNullish(m.opt("channelIdentifier")) || !Js.isNullish(m.opt("channelVcn")) }
    }

    private fun channelKeysOf(channel: JSONObject) =
        listOf("id", "channelKey", "number", "identifier", "callSign", "title").map { channel.opt(it) }.filter { Js.truthy(it) }.map { str(it).trim().lowercase() }

    private fun mediaChannelKeys(media: JSONObject) =
        listOf("channelIdentifier", "channelVcn", "channelCallSign", "channelShortTitle", "channelTitle").map { media.opt(it) }
            .filter { !Js.isNullish(it) && str(it).trim().isNotEmpty() }.map { str(it).trim().lowercase() }

    private class GridRow(var channel: JSONObject, val airings: MutableList<JSONObject> = ArrayList())

    fun mapLiveTvGridFlat(rows: List<JSONObject>, channels: List<JSONObject>, extras: Extras): List<JSONObject> {
        val known = HashMap<String, JSONObject>()
        for (channel in channels) for (key in channelKeysOf(channel)) if (key !in known) known[key] = channel
        val byChannel = LinkedHashMap<String, GridRow>()
        val order = ArrayList<String>()
        for (raw in rows) for (media in list(raw.opt("Media"))) {
            val keys = mediaChannelKeys(media)
            val base = keys.firstNotNullOfOrNull { known[it] }
            val identifier = orEmpty(media.opt("channelIdentifier"), media.opt("channelVcn"), base?.opt("number"))
            val id = orEmpty(base?.opt("id"), identifier, keys.firstOrNull())
            if (id.isEmpty()) continue
            if (id !in byChannel) {
                val seed = base ?: mapLiveTvChannel(JSONObject().put("identifier", identifier).put("key", identifier), extras) ?: JSONObject()
                val channel = JSONObject(seed.toString())
                channel.put("id", id)
                channel.put("channelKey", orEmpty(base?.opt("channelKey"), identifier).ifEmpty { id })
                channel.put("number", orEmpty(media.opt("channelVcn"), base?.opt("number"), identifier))
                channel.put("identifier", identifier)
                channel.put("title", orEmpty(media.opt("channelTitle"), base?.opt("title"), media.opt("channelCallSign"), identifier))
                channel.put("callSign", orEmpty(media.opt("channelCallSign"), media.opt("channelShortTitle"), base?.opt("callSign")))
                channel.put("thumb", trimmed(media.opt("channelThumb")).ifEmpty { null } ?: (Js.first(base?.opt("thumb")) ?: nul))
                channel.put("dvrId", str(Js.first(base?.opt("dvrId"), extras.dvrId.ifEmpty { null }) ?: ""))
                channel.put("serverId", str(Js.first(base?.opt("serverId"), extras.serverId.ifEmpty { null }) ?: ""))
                byChannel[id] = GridRow(channel)
                order.add(id)
            }
            val row = byChannel.getValue(id)
            val merged = JSONObject(raw.toString())
            merged.put("beginsAt", Js.firstNonNullish(media.opt("beginsAt"), raw.opt("beginsAt")) ?: nul)
            merged.put("endsAt", Js.firstNonNullish(media.opt("endsAt"), raw.opt("endsAt")) ?: nul)
            merged.put("premiere", Js.firstNonNullish(media.opt("premiere"), raw.opt("premiere")) ?: nul)
            merged.put("videoResolution", Js.firstNonNullish(media.opt("videoResolution"), raw.opt("videoResolution")) ?: nul)
            merged.put("ratingKey", "${str(Js.first(raw.opt("ratingKey"), raw.opt("key"), raw.opt("title")) ?: "")}:$id:${str(Js.firstNonNullish(media.opt("beginsAt")) ?: "")}")
            val airing = mapLiveTvAiring(merged, row.channel, extras)
            if (airing.getLong("liveStartsAt") == 0L) continue
            airing.put("liveChannelId", identifier.ifEmpty { str(row.channel.opt("id")) })
            row.airings.add(airing)
        }
        for (channel in channels) {
            val mine = channelKeysOf(channel)
            if (byChannel.values.none { r -> channelKeysOf(r.channel).any { it in mine } }) {
                byChannel[str(channel.opt("id"))] = GridRow(channel)
                order.add(str(channel.opt("id")))
            }
        }
        val out = order.mapNotNull { byChannel[it] }
        for (row in out) row.airings.sortBy { it.getLong("liveStartsAt") }
        val sorted = out.sortedWith { a, b ->
            numericComparator.compare(str(Js.first(a.channel.opt("number"), a.channel.opt("title")) ?: ""), str(Js.first(b.channel.opt("number"), b.channel.opt("title")) ?: ""))
        }
        return sorted.map { JSONObject().put("channel", it.channel).put("airings", JSONArray(it.airings)) }
    }

    fun mapLiveTvGuide(data: JSONObject?, channels: List<JSONObject>, extras: Extras): List<JSONObject> {
        val c = container(data)
        val flat = list(c.opt("Metadata"))
        if (flat.isNotEmpty() && isFlatGrid(flat)) return mapLiveTvGridFlat(flat, channels, extras)
        val byId = HashMap<String, JSONObject>()
        for (channel in channels) for (key in listOf("id", "channelKey", "number").map { channel.opt(it) }.filter { Js.truthy(it) }) byId[str(key)] = channel
        val rows = list(Js.first(c.opt("Channel"), c.opt("Metadata")))
        val out = ArrayList<JSONObject>()
        val seen = HashSet<String>()
        for (row in rows) {
            val channel = byId[str(Js.first(row.opt("key"), row.opt("ratingKey"), row.opt("identifier"), row.opt("channelIdentifier")) ?: "")]
                ?: mapLiveTvChannel(row, extras) ?: continue
            val airings = list(Js.first(row.opt("Video"), row.opt("Metadata"), row.opt("Grabber"), row.opt("Broadcast")))
                .map { mapLiveTvAiring(it, channel, extras) }.filter { it.getLong("liveStartsAt") != 0L }
            val id = str(channel.opt("id"))
            if (!seen.add(id)) continue
            out.add(JSONObject().put("channel", channel).put("airings", JSONArray(airings)))
        }
        if (out.isNotEmpty()) return out
        return channels.map { JSONObject().put("channel", it).put("airings", JSONArray()) }
    }

    fun onNowFromGuide(guide: List<JSONObject>, nowSec: Long): List<JSONObject> = guide.mapNotNull { row ->
        list(row.opt("airings")).firstOrNull { a ->
            num(a.opt("liveStartsAt")) <= nowSec && (!Js.truthy(a.opt("liveEndsAt")) || num(a.opt("liveEndsAt")) > nowSec)
        }
    }
}
