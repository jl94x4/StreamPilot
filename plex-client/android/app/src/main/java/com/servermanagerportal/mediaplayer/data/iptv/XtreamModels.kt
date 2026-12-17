package com.servermanagerportal.mediaplayer.data.iptv

import org.json.JSONObject

/** One Xtream Codes account: a primary server, optional backups (tried in order), and the login. */
data class XtreamAccount(
    val id: String,
    val name: String,
    val servers: List<String>,
    val username: String,
    val password: String,
    /** Backups may have their own login: server index (1-based into [servers]) -> user/password. */
    val altLogins: Map<Int, Pair<String, String>> = emptyMap(),
    val userAgent: String = "",
    val preferHls: Boolean = true,
    val timeoutSec: Int = 15,
    /** "xtream" (a panel) or "m3u" (a playlist address in [servers]; the login is not used). */
    val kind: String = "xtream",
    /** Where the guide (XMLTV) comes from when the playlist or panel has none of its own; empty uses the panel's xmltv.php or the playlist's url-tvg. */
    val epgUrl: String = "",
) { val isPlaylist get() = kind == "m3u" }

data class XtreamStatus(
    val ok: Boolean,
    val status: String,
    val expires: Long,
    val maxConnections: Int,
    val activeConnections: Int,
    val trial: Boolean,
    val message: String,
    val formats: List<String>,
    /** Index into the account's servers that answered. */
    val server: Int,
)

data class LiveCategory(val id: String, val name: String)
data class LiveChannel(val streamId: Long, val num: Int, val name: String, val icon: String, val epgId: String, val categoryId: String, val archive: Boolean, val archiveDays: Int)
data class Movie(val streamId: Long, val name: String, val icon: String, val rating: String, val categoryId: String, val ext: String)
data class SeriesItem(val seriesId: Long, val name: String, val cover: String, val plot: String, val rating: String, val categoryId: String)
data class Episode(val id: Long, val season: Int, val number: Int, val title: String, val ext: String, val durationSec: Int, val plot: String)
data class EpgEntry(val title: String, val description: String, val start: Long, val end: Long)

/** Lenient readers: panels send numbers as strings, strings as numbers, and null as "". */
internal object X {
    fun s(v: Any?): String = if (v == null || v === JSONObject.NULL) "" else v.toString().trim()
    fun l(v: Any?): Long = s(v).toDoubleOrNull()?.toLong() ?: 0L
    fun i(v: Any?): Int = s(v).toDoubleOrNull()?.toInt() ?: 0
    fun b(v: Any?): Boolean = s(v).let { it == "1" || it.equals("true", true) }
}
