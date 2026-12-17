package com.servermanagerportal.mediaplayer.data

import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.time.Instant
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Pluto TV's free channels as a Live TV source. Nothing here needs an account:
 *
 * - `GET boot.pluto.tv/v4/start?...` starts an anonymous web session: a JWT, the stitcher host and the stitcher query. The
 *   caller's IP decides the region, and a region without Pluto (or a refused / VPN session) answers with no channels, so the
 *   source then does not show.
 * - `GET service-channels.clusters.pluto.tv/v2/guide/channels` (Bearer JWT): the channels.
 * - `GET .../v2/guide/timelines?start=<iso>&channelIds=<ids>&duration=<min>`: the airings, several channels per call.
 * - `GET <stitcher>/v2/stitch/hls/channel/<id>/master.m3u8?<stitcher query>&jwt=<JWT>`: an HLS playlist with the ads stitched
 *   in server-side, so the player only plays what it is handed. The address carries its own session, so no headers go with it.
 *
 * The session's IP and location never go anywhere but Pluto, and the Plex token is never used. This is Pluto's web player API,
 * not a published one: if it changes the source quietly hides itself.
 */
class PlutoTv(
    private val transport: PlexTransport,
    private val enabled: () -> Boolean = { true },
    private val favorites: () -> Set<String> = { emptySet() },
    private val now: () -> Long = System::currentTimeMillis,
) : FreeTvSource {
    override val id = SOURCE_ID
    override val name = SOURCE_NAME

    companion object {
        const val SOURCE_ID = "plutotv"
        const val SOURCE_NAME = "Pluto"
        private const val BOOT = "https://boot.pluto.tv/v4/start"
        private const val SESSION_TTL_MS = 50 * 60_000L
        private const val CHANNEL_TTL_MS = 6 * 3600_000L
        private const val EMPTY_RETRY_MS = 5 * 60_000L
        private const val TIMELINE_TTL_MS = 15 * 60_000L
        private const val TIMELINE_BATCH = 20

        private class Session(val at: Long, val token: String, val stitcher: String, val params: String, val channelsHost: String)
        private class Lineup(val at: Long, val channels: List<JSONObject>)
        private class Timeline(val at: Long, val airings: List<JSONObject>)

        @Volatile private var session: Session? = null
        @Volatile private var lineup: Lineup? = null
        private val timelines = ConcurrentHashMap<String, Timeline>()
        private val deviceId: String by lazy { UUID.randomUUID().toString() }
        fun clearCaches() { session = null; lineup = null; timelines.clear() }

        private fun s(v: Any?) = Js.str(v).let { if (it == "null") "" else it }
        private fun enc(v: String) = java.net.URLEncoder.encode(v, "UTF-8").replace("+", "%20")

        fun forApp(prefs: AppPrefs): PlutoTv =
            PlutoTv(HttpUrlTransport(), { NativeSettings(prefs).player().optBoolean("showPlutoChannels", true) != false }, { PlexFreeTv.readFavorites(prefs) })

        fun isFreeSrc(src: String): Boolean = try { URI(src).host.orEmpty().endsWith(".pluto.tv") } catch (_: Exception) { false }

        private fun seconds(iso: String): Long = try { Instant.parse(iso).epochSecond } catch (_: Exception) { 0L }

        /** One channel from the guide's channel list; [number] is where it sits in the combined list. */
        fun mapChannel(raw: JSONObject, number: Int): JSONObject? {
            val id = s(raw.opt("id")).trim()
            val path = s(raw.optJSONObject("stitched")?.opt("path")).trim()
            if (id.isEmpty() || path.isEmpty() || !raw.optBoolean("isStitched", true)) return null
            val images = Js.list(raw.opt("images"))
            val logo = listOf("colorLogoPNG", "solidLogoPNG", "colorLogoSVG").firstNotNullOfOrNull { t -> images.firstOrNull { s(it.opt("type")) == t }?.let { s(it.opt("url")) }?.ifEmpty { null } }
            val title = s(raw.opt("name")).trim()
            return JSONObject().put("id", id).put("channelKey", id).put("streamPath", path)
                .put("number", number.toString()).put("callSign", title).put("title", title)
                .put("thumb", logo ?: JSONObject.NULL).put("summary", s(raw.opt("summary")))
                .put("featured", raw.optBoolean("featured", false)).put("featuredOrder", raw.optInt("featuredOrder", 9999))
                .put("dvrId", SOURCE_ID).put("serverId", SOURCE_ID).put("enabled", true)
        }

        /** One timeline entry as an airing (the shape [LiveTv.mapLiveTvAiring] makes). */
        fun mapAiring(t: JSONObject, channel: JSONObject): JSONObject? {
            val begins = seconds(s(t.opt("start"))); val ends = seconds(s(t.opt("stop")))
            if (begins <= 0 || ends <= begins) return null
            val e = t.optJSONObject("episode") ?: JSONObject()
            val series = e.optJSONObject("series")
            val isShow = series != null && s(series.opt("type")) != "film" && s(series.opt("name")).isNotEmpty() && s(e.opt("name")) != s(series.opt("name"))
            val poster = s(e.optJSONObject("poster")?.opt("path")).ifEmpty { s(series?.optJSONObject("tile")?.opt("path")) }.ifEmpty { s(e.optJSONObject("thumbnail")?.opt("path")) }
            val art = s(e.optJSONObject("featuredImage")?.opt("path")).ifEmpty { s(e.optJSONObject("poster16_9")?.opt("path")) }
            val raw = JSONObject().put("beginsAt", begins).put("endsAt", ends)
                .put("ratingKey", "${s(t.opt("_id"))}:${s(channel.opt("id"))}:$begins")
                .put("title", s(t.opt("title")).ifEmpty { s(e.opt("name")) })
                .put("summary", s(e.opt("description")).ifEmpty { s(series?.opt("description")) })
            // some Pluto series are named per season ("CSI: Crime Scene Investigation - Season 11"): show the series name
            if (isShow) raw.put("grandparentTitle", s(series?.opt("name")).replace(Regex("\\s*[-:]\\s*Season \\d+.*$", RegexOption.IGNORE_CASE), "")).put("parentIndex", e.optInt("season", 0)).put("index", e.optInt("number", 0))
            if (poster.isNotEmpty()) raw.put("thumb", poster)
            if (art.isNotEmpty()) raw.put("art", art)
            val rating = s(e.opt("rating")).replace("+", "").let { if (it.isEmpty() || it.equals("Not Rated", true)) "" else it }
            if (rating.isNotEmpty()) raw.put("contentRating", rating)
            val genre = s(e.opt("genre"))
            if (genre.isNotEmpty()) raw.put("Genre", JSONArray().put(JSONObject().put("tag", genre)))
            val actors = e.optJSONObject("clip")?.optJSONArray("actors")
            if (actors != null && actors.length() > 0) raw.put("Role", JSONArray((0 until actors.length()).map { JSONObject().put("tag", actors.optString(it)) }))
            e.optJSONObject("clip")?.optString("originalReleaseDate")?.take(4)?.toIntOrNull()?.let { if (!isShow) raw.put("year", it) }
            return LiveTv.mapLiveTvAiring(raw, channel, LiveTv.Extras(dvrId = SOURCE_ID, serverId = SOURCE_ID))
        }
    }

    private fun get(url: String, headers: Map<String, String>, timeoutMs: Int): JSONObject? =
        try { transport.get(url, headers + ("Accept" to "application/json"), timeoutMs)?.let { JSONObject(it) } } catch (_: Exception) { null }

    /** The anonymous session; null when Pluto refuses this connection. */
    private fun session(): Session? {
        val cached = session
        if (cached != null && now() - cached.at < SESSION_TTL_MS) return cached
        val url = "$BOOT?appName=web&appVersion=8.0.0&deviceVersion=1.0.0&deviceModel=web&deviceMake=chrome&deviceType=web" +
            "&clientID=${enc(deviceId)}&clientModelNumber=1.0.0&serverSideAds=true&constraints=&drmCapabilities=&blockingMode="
        val boot = get(url, emptyMap(), 15000) ?: return null
        val token = s(boot.opt("sessionToken"))
        val servers = boot.optJSONObject("servers") ?: return null
        val stitcher = s(servers.opt("stitcher")); val channelsHost = s(servers.opt("channels"))
        if (token.isEmpty() || stitcher.isEmpty() || channelsHost.isEmpty() || boot.optBoolean("isSuspicious", false)) return null
        return Session(now(), token, stitcher, s(boot.opt("stitcherParams")), channelsHost).also { session = it }
    }

    private fun auth(sess: Session) = mapOf("Authorization" to "Bearer ${sess.token}")

    fun on(): Boolean = enabled()

    /** The region's channels in Pluto's own order, featured ones first. */
    private fun lineupChannels(): List<JSONObject> {
        if (!on()) return emptyList()
        val cached = lineup
        val ttl = if (cached != null && cached.channels.isEmpty()) EMPTY_RETRY_MS else CHANNEL_TTL_MS
        if (cached != null && now() - cached.at < ttl) return cached.channels
        val sess = session()
        val rows = if (sess == null) emptyList() else Js.list(get("${sess.channelsHost}/v2/guide/channels?limit=1000&sort=number%3Aasc", auth(sess), 20000)?.opt("data"))
        var n = 0
        val mapped = rows.mapNotNull { mapChannel(it, n + 1)?.also { n++ } }
        val ordered = mapped.filter { it.optBoolean("featured") }.sortedBy { it.optInt("featuredOrder") } + mapped.filter { !it.optBoolean("featured") }
        lineup = Lineup(now(), ordered)
        return ordered
    }

    override fun channels(numberFrom: Int): List<JSONObject> {
        val base = lineupChannels()
        if (base.isEmpty()) return base
        val fav = favorites()
        val key = { c: JSONObject -> FreeTv.favoriteKey(SOURCE_ID, s(c.opt("id"))) }
        val ordered = base.filter { key(it) in fav } + base.filter { key(it) !in fav }
        return ordered.mapIndexed { i, c -> JSONObject(c.toString()).put("number", (numberFrom + i).toString()).put("favorite", key(c) in fav) }
    }

    override fun channelCount(): Int = lineupChannels().size

    override fun source(numberFrom: Int): JSONObject? {
        val channels = channels(numberFrom)
        if (channels.isEmpty()) return null
        return JSONObject().put("id", SOURCE_ID).put("serverId", SOURCE_ID).put("serverName", SOURCE_NAME).put("free", true)
            .put("tuners", JSONObject.NULL).put("epgPrefix", "").put("epgPrefixes", JSONArray())
            .put("channels", JSONArray(channels))
    }

    /** The airings of [batch] channels covering about [hours] from [fromSec]; filled into the cache a batch at a time. */
    private fun loadTimelines(batch: List<JSONObject>, fromSec: Long) {
        val sess = session() ?: return
        val stale = batch.filter { c -> timelines[s(c.opt("id"))]?.let { now() - it.at >= TIMELINE_TTL_MS } ?: true }
        if (stale.isEmpty()) return
        val start = Instant.ofEpochSecond(fromSec - 6 * 3600).toString().let { if (it.length == 20) it.dropLast(1) + ".000Z" else it }
        val ids = stale.joinToString(",") { s(it.opt("id")) }
        val data = get("${sess.channelsHost}/v2/guide/timelines?start=${enc(start)}&channelIds=${enc(ids)}&duration=720", auth(sess), 25000) ?: return
        for (row in Js.list(data.opt("data"))) {
            val channel = stale.firstOrNull { s(it.opt("id")) == s(row.opt("channelId")) } ?: continue
            val airings = Js.list(row.opt("timelines")).mapNotNull { mapAiring(it, channel) }
            timelines[s(channel.opt("id"))] = Timeline(now(), airings)
        }
    }

    private fun airingsOf(channel: JSONObject, startsAt: Long, endsAt: Long): List<JSONObject> =
        (timelines[s(channel.opt("id"))]?.airings ?: emptyList())
            .filter { it.optLong("liveStartsAt") < endsAt && it.optLong("liveEndsAt") > startsAt }.sortedBy { it.optLong("liveStartsAt") }

    override fun guideRows(startsAt: Long, endsAt: Long, numberFrom: Int, skip: Int, take: Int): List<JSONObject> {
        val head = channels(numberFrom).drop(skip).take(take)
        if (head.isEmpty()) return emptyList()
        val batches = head.chunked(TIMELINE_BATCH)
        ActivityPages.mapPool(batches, 4) { loadTimelines(it, startsAt); it }
        return head.map { JSONObject().put("channel", it).put("airings", JSONArray(airingsOf(it, startsAt, endsAt))) }
    }

    /** What is on now across the first channels (the featured ones). */
    override fun onNow(numberFrom: Int): List<JSONObject> {
        val head = channels(numberFrom).take(16)
        if (head.isEmpty()) return emptyList()
        val nowSec = now() / 1000
        loadTimelines(head, nowSec)
        return head.mapNotNull { c -> airingsOf(c, nowSec, nowSec + 1).firstOrNull { it.optLong("liveStartsAt") <= nowSec && it.optLong("liveEndsAt") > nowSec } }
    }

    override fun tune(body: JSONObject): JSONObject {
        val wanted = listOf(body.opt("channelId"), body.opt("channelKey"), body.optJSONObject("item")?.opt("liveChannelId")).map { s(it).trim() }.firstOrNull { it.isNotEmpty() }
            ?: throw PlexHttpException(0, "Pick a channel.")
        val channel = channels().firstOrNull { s(it.opt("id")) == wanted || s(it.opt("number")) == wanted }
            ?: throw PlexHttpException(0, "That channel is not available in your region.")
        val sess = session() ?: throw PlexHttpException(0, "Pluto TV is not available here.")
        val src = "${sess.stitcher}/v2${s(channel.opt("streamPath"))}?${sess.params}&jwt=${sess.token}&masterJWTPassthrough=true"
        val given = body.optJSONObject("item")
        val item = JSONObject(given?.toString() ?: "{}")
        val title = s(Js.first(given?.opt("title"), body.opt("title"))).ifEmpty { s(channel.opt("title")) }
        item.put("ratingKey", "live:$SOURCE_ID:${s(channel.opt("id"))}").put("title", title).put("type", "liveAiring").put("canPlay", true)
            .put("serverId", SOURCE_ID).put("liveDvrId", SOURCE_ID).put("liveChannelId", s(channel.opt("id")))
            .put("liveChannelNumber", s(channel.opt("number"))).put("liveChannelTitle", s(channel.opt("title")))
        if (s(item.opt("thumb")).isEmpty()) item.put("thumb", channel.opt("thumb") ?: JSONObject.NULL)
        return JSONObject().put("sessionId", "").put("item", item).put("src", src).put("offsetMs", 0).put("live", true).put("free", true)
            .put("canDirectPlay", true).put("playbackMode", "direct").put("client", "android").put("qualities", JSONArray())
            .put("liveDebug", "pluto channel ${s(channel.opt("title"))}")
    }
}
