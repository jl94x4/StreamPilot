package com.servermanagerportal.mediaplayer.data

import org.json.JSONArray
import org.json.JSONObject
import java.net.URI

/**
 * Samsung TV Plus's free UK channels as a Live TV source. Samsung publishes no API for them, so this reads the community
 * mirror of Samsung's lineup at i.mjh.nz (one JSON file: the region's channels, their logos, groups and the next few hours of
 * programmes) and plays the streams through the mirror's redirector, which hands back Samsung's own HLS address for a
 * channel id. Nothing here needs an account and nothing about the user goes to either host.
 *
 * Channels that are DRM protected (Widevine, they carry a `license_url`) are left out: the player only plays clear streams.
 * Samsung's programmes carry a title and a start, so each one ends where the next begins and the last one in a channel's list
 * (which has no end) is dropped. If the mirror or the redirector go away the source quietly hides itself.
 */
class SamsungTv(
    private val transport: PlexTransport,
    private val enabled: () -> Boolean = { true },
    private val favorites: () -> Set<String> = { emptySet() },
    private val now: () -> Long = System::currentTimeMillis,
) : FreeTvSource {
    override val id = SOURCE_ID
    override val name = SOURCE_NAME

    companion object {
        const val SOURCE_ID = "samsungtv"
        const val SOURCE_NAME = "Samsung"
        private const val LINEUP_URL = "https://i.mjh.nz/SamsungTVPlus/.channels.json"
        private const val STREAM_HOST = "jmp2.uk"
        private const val REGION = "gb"
        private const val TTL_MS = 20 * 60_000L
        private const val EMPTY_RETRY_MS = 5 * 60_000L

        private class Lineup(val at: Long, val channels: List<JSONObject>, val programs: Map<String, JSONArray?>)

        @Volatile private var lineup: Lineup? = null
        fun clearCaches() { lineup = null }

        private fun s(v: Any?) = Js.str(v).let { if (it == "null") "" else it }

        fun forApp(prefs: AppPrefs): SamsungTv =
            SamsungTv(HttpUrlTransport(), { NativeSettings(prefs).player().optBoolean("showSamsungChannels", true) != false }, { PlexFreeTv.readFavorites(prefs) })

        /** The address the redirector sends [channelId] to (Samsung's own HLS playlist, ads stitched in), with the ad-id placeholders it leaves in the query blanked; null when it gives none. */
        fun resolve(channelId: String): String? = try {
            val c = java.net.URL("https://$STREAM_HOST/stvp-$channelId").openConnection() as java.net.HttpURLConnection
            c.instanceFollowRedirects = false; c.connectTimeout = 10000; c.readTimeout = 10000; c.requestMethod = "GET"
            val to = c.getHeaderField("Location")
            c.disconnect()
            to?.takeIf { it.startsWith("https://") }?.replace(Regex("%7B[A-Za-z_]+%7D"), "")
        } catch (_: Exception) { null }

        fun isFreeSrc(src: String): Boolean = try { URI(src).host.orEmpty().let { it == STREAM_HOST || it.endsWith(".$STREAM_HOST") } } catch (_: Exception) { false }

        /** One lineup entry as a channel, or null for one that is DRM protected or has no stream id. */
        fun mapChannel(key: String, raw: JSONObject): JSONObject? {
            if (key.isEmpty() || s(raw.opt("license_url")).isNotEmpty()) return null
            val title = s(raw.opt("name")).trim()
            return JSONObject().put("id", key).put("channelKey", key).put("number", "0")
                .put("callSign", title).put("title", title).put("thumb", s(raw.opt("logo")).ifEmpty { null } ?: JSONObject.NULL)
                .put("summary", s(raw.opt("description"))).put("group", s(raw.opt("group"))).put("chno", raw.optInt("chno", 99999))
                .put("dvrId", SOURCE_ID).put("serverId", SOURCE_ID).put("enabled", true)
        }

        /** A channel's `[[start, title], ...]` as airings: each ends where the next starts. */
        fun mapAirings(channel: JSONObject, programs: JSONArray?): List<JSONObject> {
            if (programs == null) return emptyList()
            val out = ArrayList<JSONObject>()
            for (i in 0 until programs.length() - 1) {
                val a = programs.optJSONArray(i) ?: continue
                val b = programs.optJSONArray(i + 1) ?: continue
                val begins = a.optLong(0); val ends = b.optLong(0)
                val title = s(a.opt(1)).trim()
                if (begins <= 0 || ends <= begins || title.isEmpty()) continue
                val raw = JSONObject().put("beginsAt", begins).put("endsAt", ends)
                    .put("ratingKey", "${s(channel.opt("id"))}:$begins").put("title", title).put("summary", s(channel.opt("summary")))
                val group = s(channel.opt("group"))
                if (group.isNotEmpty()) raw.put("Genre", JSONArray().put(JSONObject().put("tag", group)))
                out.add(LiveTv.mapLiveTvAiring(raw, channel, LiveTv.Extras(dvrId = SOURCE_ID, serverId = SOURCE_ID)))
            }
            return out.filterNotNull()
        }
    }

    fun on(): Boolean = enabled()

    private fun load(): Lineup {
        val cached = lineup
        val ttl = if (cached != null && cached.channels.isEmpty()) EMPTY_RETRY_MS else TTL_MS
        if (cached != null && now() - cached.at < ttl) return cached
        val region = try {
            transport.get(LINEUP_URL, mapOf("Accept" to "application/json"), 30000)?.let { JSONObject(it) }?.optJSONObject("regions")?.optJSONObject(REGION)
        } catch (_: Exception) { null }
        val raw = region?.optJSONObject("channels")
        val rows = ArrayList<Pair<JSONObject, JSONArray?>>()
        if (raw != null) for (key in raw.keys()) {
            val entry = raw.optJSONObject(key) ?: continue
            mapChannel(key, entry)?.let { rows.add(it to entry.optJSONArray("programs")) }
        }
        rows.sortBy { it.first.optInt("chno") }
        rows.forEachIndexed { i, r -> r.first.put("number", (i + 1).toString()) }
        val programs = HashMap<String, JSONArray?>()
        for ((c, p) in rows) programs[s(c.opt("id"))] = p
        // a failed fetch keeps the last good lineup rather than hiding the tab
        val next = if (rows.isEmpty() && cached != null && cached.channels.isNotEmpty()) Lineup(now(), cached.channels, cached.programs) else Lineup(now(), rows.map { it.first }, programs)
        lineup = next
        return next
    }

    override fun channels(numberFrom: Int): List<JSONObject> {
        if (!on()) return emptyList()
        val base = load().channels
        if (base.isEmpty()) return base
        val fav = favorites()
        val key = { c: JSONObject -> FreeTv.favoriteKey(SOURCE_ID, s(c.opt("id"))) }
        val ordered = base.filter { key(it) in fav } + base.filter { key(it) !in fav }
        return ordered.mapIndexed { i, c -> JSONObject(c.toString()).put("number", (numberFrom + i).toString()).put("favorite", key(c) in fav) }
    }

    override fun channelCount(): Int = if (on()) load().channels.size else 0

    override fun source(numberFrom: Int): JSONObject? {
        val channels = channels(numberFrom)
        if (channels.isEmpty()) return null
        return JSONObject().put("id", SOURCE_ID).put("serverId", SOURCE_ID).put("serverName", SOURCE_NAME).put("free", true)
            .put("tuners", JSONObject.NULL).put("epgPrefix", "").put("epgPrefixes", JSONArray())
            .put("channels", JSONArray(channels))
    }

    private fun airingsOf(channel: JSONObject, startsAt: Long, endsAt: Long): List<JSONObject> =
        mapAirings(channel, load().programs[s(channel.opt("id"))])
            .filter { it.optLong("liveStartsAt") < endsAt && it.optLong("liveEndsAt") > startsAt }.sortedBy { it.optLong("liveStartsAt") }

    override fun guideRows(startsAt: Long, endsAt: Long, numberFrom: Int, skip: Int, take: Int): List<JSONObject> =
        channels(numberFrom).drop(skip).take(take).map { JSONObject().put("channel", it).put("airings", JSONArray(airingsOf(it, startsAt, endsAt))) }

    override fun onNow(numberFrom: Int): List<JSONObject> {
        val nowSec = now() / 1000
        return channels(numberFrom).take(16).mapNotNull { c -> airingsOf(c, nowSec, nowSec + 1).firstOrNull { it.optLong("liveStartsAt") <= nowSec && it.optLong("liveEndsAt") > nowSec } }
    }

    override fun tune(body: JSONObject): JSONObject {
        val wanted = listOf(body.opt("channelId"), body.opt("channelKey"), body.optJSONObject("item")?.opt("liveChannelId")).map { s(it).trim() }.firstOrNull { it.isNotEmpty() }
            ?: throw PlexHttpException(0, "Pick a channel.")
        val channel = channels().firstOrNull { s(it.opt("id")) == wanted || s(it.opt("number")) == wanted }
            ?: throw PlexHttpException(0, "That channel is not available in your region.")
        val src = resolve(s(channel.opt("id"))) ?: throw PlexHttpException(0, "This channel is not available right now.")
        val given = body.optJSONObject("item")
        val item = JSONObject(given?.toString() ?: "{}")
        val title = s(Js.first(given?.opt("title"), body.opt("title"))).ifEmpty { s(channel.opt("title")) }
        item.put("ratingKey", "live:$SOURCE_ID:${s(channel.opt("id"))}").put("title", title).put("type", "liveAiring").put("canPlay", true)
            .put("serverId", SOURCE_ID).put("liveDvrId", SOURCE_ID).put("liveChannelId", s(channel.opt("id")))
            .put("liveChannelNumber", s(channel.opt("number"))).put("liveChannelTitle", s(channel.opt("title")))
        if (s(item.opt("thumb")).isEmpty()) item.put("thumb", channel.opt("thumb") ?: JSONObject.NULL)
        return JSONObject().put("sessionId", "").put("item", item).put("src", src).put("offsetMs", 0).put("live", true).put("free", true)
            .put("canDirectPlay", true).put("playbackMode", "direct").put("client", "android").put("qualities", JSONArray())
            .put("liveDebug", "samsung channel ${s(channel.opt("title"))}")
    }
}
