package com.servermanagerportal.mediaplayer.data.iptv

import com.servermanagerportal.mediaplayer.data.PlexHttpException
import com.servermanagerportal.mediaplayer.data.PlexTransport
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

/** Every server of the account failed (or the login was refused). The message never carries the login. */
class XtreamException(message: String, val refused: Boolean = false) : Exception(message)

/**
 * Xtream Codes `player_api.php` client with backup-server failover. Transient failures (no connection, timeouts, 5xx) move to the
 * next server; a refused login or an expired account does not (every server shares the account). The server that answered is
 * remembered, and the primary is tried again every [RETRY_PRIMARY_MS].
 */
class XtreamClient(
    val account: XtreamAccount,
    private val transport: PlexTransport,
    private val now: () -> Long = System::currentTimeMillis,
) {
    companion object { const val RETRY_PRIMARY_MS = 3 * 60_000L; const val CONNECT_MS = 6000 }

    @Volatile var current = 0; private set
    @Volatile private var movedAt = 0L

    private fun login(server: Int): Pair<String, String> = account.altLogins[server] ?: (account.username to account.password)
    private fun headers(): Map<String, String> =
        mapOf("User-Agent" to account.userAgent.ifEmpty { "Mozilla/5.0 (Linux; Android 11) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Safari/537.36" })

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    private fun apiUrl(server: Int, action: String, params: Map<String, String>): String {
        val (u, p) = login(server)
        val sb = StringBuilder(XtreamStreams.base(account.servers[server])).append("/player_api.php?username=").append(enc(u)).append("&password=").append(enc(p))
        if (action.isNotEmpty()) sb.append("&action=").append(action)
        for ((k, v) in params) sb.append('&').append(k).append('=').append(enc(v))
        return sb.toString()
    }

    /** Tries servers starting with the one that last worked (or the primary once its retry time has come). */
    private fun <T> over(block: (Int) -> T): T {
        val n = account.servers.size
        if (n == 0) throw XtreamException("No server address")
        val start = if (current != 0 && now() - movedAt >= RETRY_PRIMARY_MS) 0 else current
        var failure: Exception? = null
        for (k in 0 until n) {
            val idx = (start + k) % n
            try {
                val out = block(idx)
                if (idx != current) { current = idx; movedAt = now() }
                return out
            } catch (e: XtreamException) { throw e }
            catch (e: PlexHttpException) {
                if (e.status in 400..499 && e.status != 408 && e.status != 429) throw XtreamException("The server refused the request (${e.status})", refused = true)
                failure = e
            } catch (e: Exception) { failure = e }
        }
        throw XtreamException("Could not reach the server" + if (n > 1) "s" else "" + (failure?.message?.let { ": " + XtreamStreams.redact(it) } ?: ""))
    }

    private fun raw(action: String, params: Map<String, String> = emptyMap(), server: Int? = null): String {
        if (account.isPlaylist) return ""
        val body = if (server != null) {
            transport.get(apiUrl(server, action, params), headers(), if (action.isEmpty()) CONNECT_MS else account.timeoutSec * 1000)
        } else over { transport.get(apiUrl(it, action, params), headers(), if (action.isEmpty()) CONNECT_MS else account.timeoutSec * 1000) }
        return body ?: ""
    }

    /** The server that is used for stream URLs right now. */
    fun streamServer(): String = account.servers.getOrElse(current) { account.servers.first() }
    fun streamLogin(): Pair<String, String> = login(current)

    /** Login check; with [server] only that server is asked (the Test connection button checks each one). */
    fun status(server: Int? = null): XtreamStatus {
        if (account.isPlaylist) { val pl = playlist(); return XtreamStatus(true, "Active", 0, 0, 0, false, pl.channels.size.toString() + " channels", emptyList(), 0) }
        val text = if (server != null) raw("", server = server) else raw("")
        val used = if (server != null) server else current
        val j = try { JSONObject(text) } catch (_: Exception) { throw XtreamException("The server did not answer like an Xtream Codes panel") }
        val u = j.optJSONObject("user_info") ?: throw XtreamException("The server did not answer like an Xtream Codes panel")
        val auth = X.i(u.opt("auth"))
        val formats = u.optJSONArray("allowed_output_formats")?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: emptyList()
        val s = XtreamStatus(auth == 1, X.s(u.opt("status")), X.l(u.opt("exp_date")), X.i(u.opt("max_connections")), X.i(u.opt("active_cons")), X.b(u.opt("is_trial")), X.s(u.opt("message")), formats, used)
        return s
    }

    private fun array(action: String, params: Map<String, String> = emptyMap()): JSONArray {
        val t = raw(action, params).trim()
        if (t.isEmpty()) return JSONArray()
        return try { if (t.startsWith("[")) JSONArray(t) else JSONArray() } catch (_: Exception) { JSONArray() } // panels answer {} or false when a section is empty
    }

    private inline fun <T> JSONArray.mapObjects(f: (JSONObject) -> T?): List<T> {
        val out = ArrayList<T>(length())
        for (i in 0 until length()) optJSONObject(i)?.let { f(it)?.let(out::add) }
        return out
    }

    // ---- Playlist (M3U) accounts: the same lists, read from one file ----
    @Volatile private var playlistCache: Pair<Long, M3uPlaylist>? = null

    /** The playlist, cached for a minute so the categories and channels calls read one download. */
    fun playlist(): M3uPlaylist {
        playlistCache?.let { if (now() - it.first < 60_000L) return it.second }
        var failure: Exception? = null
        for (s in account.servers) {
            try {
                val text = transport.get(s, headers(), account.timeoutSec * 1000)
                if (!text.isNullOrBlank() && text.contains("#EXT", true)) return M3uParser.parse(text).also { playlistCache = now() to it }
                failure = XtreamException("That address is not a playlist (no #EXTM3U)")
            } catch (e: Exception) { failure = e }
        }
        throw XtreamException("Could not read the playlist" + (failure?.message?.let { ": " + XtreamStreams.redact(it) } ?: ""))
    }

    /** Where this account's XMLTV guide is, or empty. */
    fun guideUrl(): String {
        if (account.epgUrl.isNotEmpty()) return account.epgUrl
        if (account.isPlaylist) return try { playlist().epgUrl } catch (_: Exception) { "" }
        val (u, p) = streamLogin()
        return streamServer().trimEnd('/') + "/xmltv.php?username=" + enc(u) + "&password=" + enc(p)
    }

    fun liveCategories(): List<LiveCategory> = if (account.isPlaylist) playlist().categories else array("get_live_categories").mapObjects { LiveCategory(X.s(it.opt("category_id")), X.s(it.opt("category_name"))) }

    fun liveChannels(categoryId: String? = null): List<LiveChannel> =
        if (account.isPlaylist) playlist().channels.filter { categoryId == null || it.categoryId == categoryId } else array("get_live_streams", if (categoryId == null) emptyMap() else mapOf("category_id" to categoryId)).mapObjects {
            val id = X.l(it.opt("stream_id")); if (id == 0L) null
            else LiveChannel(id, X.i(it.opt("num")), X.s(it.opt("name")), X.s(it.opt("stream_icon")), X.s(it.opt("epg_channel_id")), X.s(it.opt("category_id")), X.b(it.opt("tv_archive")), X.i(it.opt("tv_archive_duration")))
        }

    fun movieCategories() = array("get_vod_categories").mapObjects { LiveCategory(X.s(it.opt("category_id")), X.s(it.opt("category_name"))) }
    fun movies(categoryId: String? = null): List<Movie> =
        array("get_vod_streams", if (categoryId == null) emptyMap() else mapOf("category_id" to categoryId)).mapObjects {
            val id = X.l(it.opt("stream_id")); if (id == 0L) null
            else Movie(id, X.s(it.opt("name")), X.s(it.opt("stream_icon")), X.s(it.opt("rating")), X.s(it.opt("category_id")), X.s(it.opt("container_extension")))
        }

    fun seriesCategories() = array("get_series_categories").mapObjects { LiveCategory(X.s(it.opt("category_id")), X.s(it.opt("category_name"))) }
    fun series(categoryId: String? = null): List<SeriesItem> =
        array("get_series", if (categoryId == null) emptyMap() else mapOf("category_id" to categoryId)).mapObjects {
            val id = X.l(it.opt("series_id")); if (id == 0L) null
            else SeriesItem(id, X.s(it.opt("name")), X.s(it.opt("cover")), X.s(it.opt("plot")), X.s(it.opt("rating")), X.s(it.opt("category_id")))
        }

    /** `get_vod_info` as the panel sent it (empty text when it failed). */
    fun vodInfoRaw(id: Long): String = try { raw("get_vod_info", mapOf("vod_id" to id.toString())) } catch (_: Exception) { "" }

    /** Seasons map to their episodes; the panel keys `episodes` by season number and sometimes sends an array instead. */
    fun episodes(seriesId: Long): List<Episode> {
        val j = try { JSONObject(raw("get_series_info", mapOf("series_id" to seriesId.toString()))) } catch (_: Exception) { return emptyList() }
        val eps = j.opt("episodes")
        val groups = ArrayList<JSONArray>()
        if (eps is JSONObject) eps.keys().forEach { k -> eps.optJSONArray(k)?.let(groups::add) } else if (eps is JSONArray) for (i in 0 until eps.length()) eps.optJSONArray(i)?.let(groups::add)
        val out = ArrayList<Episode>()
        for (g in groups) for (i in 0 until g.length()) {
            val it = g.optJSONObject(i) ?: continue
            val info = it.optJSONObject("info")
            val id = X.l(it.opt("id")); if (id == 0L) continue
            out.add(Episode(id, X.i(it.opt("season")), X.i(it.opt("episode_num")), X.s(it.opt("title")), X.s(it.opt("container_extension")), X.i(info?.opt("duration_secs")), X.s(info?.opt("plot"))))
        }
        return out.sortedWith(compareBy({ it.season }, { it.number }))
    }

    /** Short EPG for one channel. Titles and descriptions arrive base64 encoded. */
    fun shortEpg(streamId: Long, limit: Int = 4): List<EpgEntry> {
        if (account.isPlaylist) return emptyList()
        val j = try { JSONObject(raw("get_short_epg", mapOf("stream_id" to streamId.toString(), "limit" to limit.toString()))) } catch (_: Exception) { return emptyList() }
        val a = j.optJSONArray("epg_listings") ?: return emptyList()
        return a.mapObjects {
            val start = X.l(it.opt("start_timestamp")); val end = X.l(it.opt("stop_timestamp"))
            if (start == 0L || end <= start) null else EpgEntry(unb64(X.s(it.opt("title"))), unb64(X.s(it.opt("description"))), start, end)
        }
    }

    /**
     * Past programmes of a channel that the provider still holds (catch-up): the full guide table, newest first, limited to those that have
     * ended, started within [days] days and (when the provider says) are archived. Playlist accounts have no catch-up.
     */
    fun archiveEpg(streamId: Long, days: Int, nowSec: Long = System.currentTimeMillis() / 1000): List<EpgEntry> {
        if (account.isPlaylist || days <= 0) return emptyList()
        val j = try { JSONObject(raw("get_simple_data_table", mapOf("stream_id" to streamId.toString()))) } catch (_: Exception) { return emptyList() }
        val a = j.optJSONArray("epg_listings") ?: return emptyList()
        val from = nowSec - days * 86400L
        return a.mapObjects {
            val start = X.l(it.opt("start_timestamp")); val end = X.l(it.opt("stop_timestamp"))
            val flag = it.opt("has_archive")
            if (start == 0L || end <= start || end > nowSec || start < from || (flag != null && !X.b(flag))) null else EpgEntry(unb64(X.s(it.opt("title"))), unb64(X.s(it.opt("description"))), start, end)
        }.sortedByDescending { it.start }
    }

    /** The catch-up address for a past programme (the panel wants the length in whole minutes, rounded up). */
    fun timeshiftUrl(streamId: Long, e: EpgEntry): String {
        val (u, p) = streamLogin()
        return XtreamStreams.timeshift(streamServer(), u, p, streamId, e.start * 1000, ((e.end - e.start + 59) / 60).toInt())
    }

    /** Plain base64 (own decoder: android.util.Base64 is not available to the JVM tests and java.util.Base64 needs API 26). */
    private fun unb64(s: String): String {
        if (s.isEmpty()) return ""
        val tbl = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
        val out = java.io.ByteArrayOutputStream(); var acc = 0; var bits = 0
        for (ch in s) {
            if (ch == '=') break
            val v = tbl.indexOf(ch); if (v < 0) { if (ch.isWhitespace()) continue; return s } // not base64: show it as it came
            acc = (acc shl 6) or v; bits += 6
            if (bits >= 8) { bits -= 8; out.write((acc shr bits) and 0xFF) }
        }
        return String(out.toByteArray(), Charsets.UTF_8)
    }

    fun liveUrl(c: LiveChannel): String { if (account.isPlaylist) return playlist().urls[c.streamId] ?: throw XtreamException("That channel is no longer in the playlist"); val (u, p) = streamLogin(); return XtreamStreams.live(streamServer(), u, p, c.streamId, account.preferHls) }
    fun movieUrl(m: Movie): String { val (u, p) = streamLogin(); return XtreamStreams.movie(streamServer(), u, p, m.streamId, m.ext) }
    fun episodeUrl(e: Episode): String { val (u, p) = streamLogin(); return XtreamStreams.episode(streamServer(), u, p, e.id, e.ext) }
}
