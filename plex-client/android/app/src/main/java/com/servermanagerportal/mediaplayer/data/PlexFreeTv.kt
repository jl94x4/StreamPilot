package com.servermanagerportal.mediaplayer.data

import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.time.Instant
import java.time.ZoneOffset
import java.util.concurrent.ConcurrentHashMap

/**
 * Plex's free, ad-supported channels (the cloud "Live TV" every Plex account has), as a second Live TV source next to the server
 * DVR. Everything comes from Plex's own EPG provider (`epg.provider.plex.tv`) with the signed-in account token:
 *
 * - `GET /lineups/plex/channels`: the channels for the account's region (the host decides by IP; an empty or refused answer
 *   means the region has none, and the source then simply does not show).
 * - `GET /grid?channelGridKey=<gridKey>&date=<yyyy-MM-dd>`: one channel's airings that day (one channel per call).
 * - `GET /hubs/sections/home/whatsOnNow`: a short curated On Now list.
 * - `GET <channel Part key>.m3u8?X-Plex-Token=`: an HLS playlist (no DRM). Plex stitches the ads into the stream itself, so
 *   the player only plays what it is handed. The variant URLs carry their own session in the query, so no headers are needed
 *   after the first request (and none are sent: the stream's CDN never sees the Plex token).
 *
 * The source is addressed as dvrId [SOURCE_ID] so the DVR's source, guide, On Now and tune plumbing carries it unchanged.
 * Findings and response shapes: docs/development/plex-free-channels.md.
 */
class PlexFreeTv(
    private val transport: PlexTransport,
    private val clientId: () -> String,
    private val token: () -> String,
    /** Settings > Live TV: show the free channels (on by default). */
    private val enabled: () -> Boolean = { true },
    /** Channel ids the person starred (hold OK on a channel in the guide); they sort first. */
    private val favorites: () -> Set<String> = { emptySet() },
    private val now: () -> Long = System::currentTimeMillis,
) : FreeTvSource {
    override val id = SOURCE_ID
    override val name = SOURCE_NAME

    companion object {
        const val SOURCE_ID = "plexfree"
        const val HOST = "https://epg.provider.plex.tv"
        const val SOURCE_NAME = "Plex"

        /** How many channels get real guide rows (the guide is one request per channel and day; the rest stay tunable). */
        const val GUIDE_CHANNELS = 60

        /** How many more channels each background page of the guide adds. */
        const val GUIDE_PAGE = 60

        const val FAVORITES_KEY = "freeChannelFavorites"

        private fun favoritesKey() = NativeUserData.dataPrefix() + FAVORITES_KEY
        fun readFavorites(prefs: KeyValueStore): Set<String> =
            try { JSONArray(prefs.get(favoritesKey()) ?: "[]").let { a -> (0 until a.length()).map { a.optString(it) }.filter { it.isNotEmpty() }.toSet() } } catch (_: Exception) { emptySet() }

        /** Stars or un-stars a channel; true when it is a favourite now. */
        fun toggleFavorite(prefs: KeyValueWriter, channelId: String): Boolean {
            val now = readFavorites(prefs).toMutableSet()
            val added = now.add(channelId)
            if (!added) now.remove(channelId)
            prefs.put(favoritesKey(), JSONArray(now.toList()).toString())
            return added
        }
        private const val CHANNEL_TTL_MS = 6 * 3600_000L
        private const val DAY_TTL_MS = 15 * 60_000L
        private const val EMPTY_RETRY_MS = 5 * 60_000L

        private class Lineup(val at: Long, val token: String, val channels: List<JSONObject>)
        private class Day(val at: Long, val metas: List<JSONObject>)

        @Volatile private var lineup: Lineup? = null
        private val days = ConcurrentHashMap<String, Day>()
        fun clearCaches() { lineup = null; days.clear() }

        private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
        private fun s(v: Any?) = Js.str(v).let { if (it == "null") "" else it }

        /** The free source for a caller that has the app's mirrored state; the switch is Settings > Live TV. */
        fun create(transport: PlexTransport, clientId: () -> String, token: () -> String, favorites: () -> Set<String> = { emptySet() }, settings: () -> NativeSettings?) =
            PlexFreeTv(transport, clientId, token, { settings()?.player()?.optBoolean("showFreeChannels", true) != false }, favorites)

        fun forApp(prefs: AppPrefs): PlexFreeTv {
            val state = MirroredPlexState(prefs)
            return create(HttpUrlTransport(), state::clientId, { state.sessionToken().ifEmpty { state.ownerToken() } }, { readFavorites(prefs) }) { NativeSettings(prefs) }
        }

        fun isFreeSrc(src: String) = src.startsWith("$HOST/")

        /** `Channel` from the lineup, numbered by its place in the list (the lineup's own `vcn` is "000" for every channel). */
        fun mapChannel(raw: JSONObject, number: Int): JSONObject? {
            val id = s(raw.opt("id")).trim()
            val part = Js.list(Js.list(raw.opt("Media")).firstOrNull()?.opt("Part")).firstOrNull()
            val partKey = s(part?.opt("key")).trim()
            if (id.isEmpty() || partKey.isEmpty() || raw.optBoolean("hidden", false)) return null
            val title = s(raw.opt("title")).trim().ifEmpty { s(raw.opt("shortTitle")) }
            return JSONObject()
                .put("id", id).put("channelKey", id).put("gridKey", s(raw.opt("gridKey"))).put("partKey", partKey)
                .put("number", number.toString()).put("callSign", s(raw.opt("callSign")).ifEmpty { title }).put("title", title)
                .put("thumb", s(raw.opt("thumb")).ifEmpty { JSONObject.NULL }).put("summary", s(raw.opt("summary")))
                .put("hd", raw.optBoolean("isHd", false)).put("dvrId", SOURCE_ID).put("serverId", SOURCE_ID).put("enabled", true)
        }

        /** The UTC days a window touches, plus the one before it (an airing that began last night is still on). */
        fun gridDays(startsAt: Long, endsAt: Long): List<String> {
            fun day(sec: Long) = Instant.ofEpochSecond(sec).atZone(ZoneOffset.UTC).toLocalDate().toString()
            return listOf(day(startsAt - 6 * 3600), day(endsAt)).distinct()
        }

        /** One grid / hub entry as an airing (the shape [LiveTv.mapLiveTvAiring] makes), with the times taken from its `Media`. */
        fun mapAiring(meta: JSONObject, channel: JSONObject): JSONObject? {
            val media = Js.list(meta.opt("Media")).firstOrNull() ?: return null
            val begins = media.optLong("beginsAt", 0); val ends = media.optLong("endsAt", 0)
            if (begins <= 0 || ends <= begins) return null
            val raw = JSONObject(meta.toString())
            raw.put("beginsAt", begins).put("endsAt", ends).put("premiere", media.optBoolean("premiere", false))
                .put("videoResolution", s(media.opt("videoResolution")))
                .put("ratingKey", "${s(meta.opt("ratingKey"))}:${s(channel.opt("id"))}:$begins")
            // Plex's `thumb` here is a 16:9 still. The 2:3 poster is the `coverPoster` image (or the show's thumb), and the wide
            // picture for the header is the background / cover art, so say so instead of letting the still stand in as the poster.
            val images = Js.list(meta.opt("Image")).associate { s(it.opt("type")) to s(it.opt("url")) }
            val poster = listOf(images["coverPoster"], s(meta.opt("grandparentThumb")), s(meta.opt("thumb"))).firstOrNull { !it.isNullOrEmpty() }
            val art = listOf(images["background"], images["coverArt"], s(meta.opt("grandparentArt")), s(meta.opt("art"))).firstOrNull { !it.isNullOrEmpty() }
            if (poster != null) raw.put("thumb", poster)
            if (art != null) raw.put("art", art)
            return LiveTv.mapLiveTvAiring(raw, channel, LiveTv.Extras(dvrId = SOURCE_ID, serverId = SOURCE_ID))
        }
    }

    private fun tokenNow() = token().trim()

    private fun get(path: String, timeoutMs: Int): JSONObject? {
        val t = tokenNow()
        if (t.isEmpty()) return null
        val headers = PlexHeaders.build(clientId(), t) + ("Accept" to "application/json")
        return try { transport.get("$HOST$path", headers, timeoutMs)?.let { JSONObject(it) } } catch (_: Exception) { null }
    }

    /** Whether the source is switched on and the signed-in account has a token to ask with. */
    fun on(): Boolean = enabled() && tokenNow().isNotEmpty()

    /**
     * The region's channels, featured ones first, numbered 1..n. Empty when the region has none (or Plex refused the account),
     * so the source hides itself; a failed lookup is retried after a few minutes rather than on every screen.
     */
    override fun channels(numberFrom: Int): List<JSONObject> {
        val base = lineupChannels()
        if (base.isEmpty()) return base
        val fav = favorites()
        val ordered = base.filter { s(it.opt("id")) in fav } + base.filter { s(it.opt("id")) !in fav }
        return ordered.mapIndexed { i, c -> JSONObject(c.toString()).put("number", (numberFrom + i).toString()).put("favorite", s(c.opt("id")) in fav) }
    }

    /** The lineup in Plex's order (featured first), cached; the numbers here are placeholders. */
    private fun lineupChannels(): List<JSONObject> {
        if (!on()) return emptyList()
        val t = tokenNow()
        val cached = lineup
        val ttl = if (cached != null && cached.channels.isEmpty()) EMPTY_RETRY_MS else CHANNEL_TTL_MS
        if (cached != null && cached.token == t && now() - cached.at < ttl) return cached.channels
        val rows = Js.list(PlexClient.containerOf(get("/lineups/plex/channels", 15000)).opt("Channel"))
        val featured = Js.list(PlexClient.containerOf(get("/lineups/plex/channels/featured", 10000)).opt("Channel")).map { s(it.opt("id")) }.toSet()
        val ordered = rows.filter { s(it.opt("id")) in featured } + rows.filter { s(it.opt("id")) !in featured }
        var n = 0
        val mapped = ordered.mapNotNull { mapChannel(it, n + 1)?.also { n++ } }
        lineup = Lineup(now(), t, mapped)
        return mapped
    }

    /** The source as `/livetv/sources` lists a DVR; null when there are no channels. */
    override fun source(numberFrom: Int): JSONObject? {
        val channels = channels(numberFrom)
        if (channels.isEmpty()) return null
        return JSONObject().put("id", SOURCE_ID).put("serverId", SOURCE_ID).put("serverName", SOURCE_NAME).put("free", true)
            .put("tuners", JSONObject.NULL).put("epgPrefix", "").put("epgPrefixes", JSONArray())
            .put("channels", JSONArray(channels))
    }

    private fun dayAirings(channel: JSONObject, day: String): List<JSONObject> {
        val key = "${s(channel.opt("id"))}|$day"
        days[key]?.let { if (now() - it.at < DAY_TTL_MS) return it.metas.mapNotNull { m -> mapAiring(m, channel) } }
        val data = get("/grid?channelGridKey=${enc(s(channel.opt("gridKey")))}&date=$day", 15000) ?: return days[key]?.metas?.mapNotNull { m -> mapAiring(m, channel) } ?: emptyList()
        val metas = Js.list(PlexClient.containerOf(data).opt("Metadata"))
        days[key] = Day(now(), metas)
        return metas.mapNotNull { mapAiring(it, channel) }
    }

    override fun channelCount(): Int = lineupChannels().size

    /** Guide rows for channels [skip] until [skip] + [take] (the first page comes with the guide, the rest load behind it). */
    override fun guideRows(startsAt: Long, endsAt: Long, numberFrom: Int, skip: Int, take: Int): List<JSONObject> {
        val all = channels(numberFrom)
        if (all.isEmpty()) return emptyList()
        val dayKeys = gridDays(startsAt, endsAt)
        val head = all.drop(skip).take(take)
        val loaded = ActivityPages.mapPool(head, 6) { channel ->
            val airings = dayKeys.flatMap { dayAirings(channel, it) }.distinctBy { it.optString("ratingKey") }
                .filter { it.optLong("liveStartsAt") < endsAt && it.optLong("liveEndsAt") > startsAt }
                .sortedBy { it.optLong("liveStartsAt") }
            JSONObject().put("channel", channel).put("airings", JSONArray(airings))
        }
        return loaded
    }

    /** What the curated "What's On Now" hub lists, as airings on their channels. */
    override fun onNow(numberFrom: Int): List<JSONObject> {
        val byId = channels(numberFrom).associateBy { s(it.opt("id")) }
        if (byId.isEmpty()) return emptyList()
        val rows = Js.list(PlexClient.containerOf(get("/hubs/sections/home/whatsOnNow", 12000)).opt("Metadata"))
        return rows.mapNotNull { meta ->
            val id = s(Js.list(meta.opt("Media")).firstOrNull()?.opt("channelIdentifier"))
            val channel = byId[id] ?: return@mapNotNull null
            mapAiring(meta, channel)
        }
    }

    /**
     * `POST /livetv/tune` for a free channel: the playlist address with the account token in the query, and the item the player
     * shows. There is no session to start or stop on any server, and nothing is reported back while it plays.
     */
    override fun tune(body: JSONObject): JSONObject {
        val wanted = listOf(body.opt("channelId"), body.opt("channelKey"), body.optJSONObject("item")?.opt("liveChannelId")).map { s(it).trim() }.firstOrNull { it.isNotEmpty() }
            ?: throw PlexHttpException(0, "Pick a channel.")
        val channel = channels().firstOrNull { s(it.opt("id")) == wanted || s(it.opt("number")) == wanted }
            ?: throw PlexHttpException(0, "That channel is not available in your region.")
        val t = tokenNow()
        val src = "$HOST${s(channel.opt("partKey"))}?X-Plex-Token=${enc(t)}&X-Plex-Client-Identifier=${enc(clientId())}" +
            "&X-Plex-Product=StreamPilot&X-Plex-Platform=Android&X-Plex-Device=${enc("Android TV")}&X-Plex-Advertising-DoNotTrack=1"
        val given = body.optJSONObject("item")
        val item = JSONObject(given?.toString() ?: "{}")
        val title = s(Js.first(given?.opt("title"), body.opt("title"))).ifEmpty { s(channel.opt("title")) }
        item.put("ratingKey", "live:$SOURCE_ID:${s(channel.opt("id"))}").put("title", title).put("type", "liveAiring").put("canPlay", true)
            .put("serverId", SOURCE_ID).put("liveDvrId", SOURCE_ID).put("liveChannelId", s(channel.opt("id")))
            .put("liveChannelNumber", s(channel.opt("number"))).put("liveChannelTitle", s(channel.opt("title")))
        if (s(item.opt("thumb")).isEmpty()) item.put("thumb", channel.opt("thumb") ?: JSONObject.NULL)
        return JSONObject().put("sessionId", "").put("item", item).put("src", src).put("offsetMs", 0).put("live", true).put("free", true)
            .put("canDirectPlay", true).put("playbackMode", "direct").put("client", "android").put("qualities", JSONArray())
            .put("liveDebug", "plex free channel ${s(channel.opt("title"))}")
    }
}
