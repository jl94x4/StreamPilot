package com.servermanagerportal.mediaplayer.data.iptv

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** Stream URLs are built, never returned by the API. [server] is `http(s)://host:port` with no trailing slash. */
object XtreamStreams {
    fun base(server: String): String = server.trim().trimEnd('/')
    fun live(server: String, user: String, pass: String, streamId: Long, hls: Boolean): String =
        "${base(server)}/live/${seg(user)}/${seg(pass)}/$streamId.${if (hls) "m3u8" else "ts"}"
    fun movie(server: String, user: String, pass: String, id: Long, ext: String): String =
        "${base(server)}/movie/${seg(user)}/${seg(pass)}/$id.${ext.ifEmpty { "mp4" }}"
    fun episode(server: String, user: String, pass: String, id: Long, ext: String): String =
        "${base(server)}/series/${seg(user)}/${seg(pass)}/$id.${ext.ifEmpty { "mp4" }}"
    /** Catch-up: [startUtcMs] is the programme start; the panel wants `YYYY-MM-DD:HH-mm` and the length in minutes. */
    fun timeshift(server: String, user: String, pass: String, streamId: Long, startUtcMs: Long, minutes: Int): String {
        val f = SimpleDateFormat("yyyy-MM-dd:HH-mm", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
        return "${base(server)}/timeshift/${seg(user)}/${seg(pass)}/$minutes/${f.format(Date(startUtcMs))}/$streamId.ts"
    }

    private fun seg(s: String) = java.net.URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    /** Hides the login wherever a URL could be logged: stream paths and the API query. */
    fun redact(text: String): String = text
        .replace(Regex("/(live|movie|series|timeshift)/[^/\\s\"']+/[^/\\s\"']+/"), "/$1/***/***/")
        .replace(Regex("(?i)(username|password)=[^&\\s\"']*"), "$1=***")
}
