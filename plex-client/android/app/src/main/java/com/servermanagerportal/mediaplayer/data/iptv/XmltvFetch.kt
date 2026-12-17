package com.servermanagerportal.mediaplayer.data.iptv

import java.io.InputStream
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.GZIPInputStream

/** Streams an XMLTV file (plain or gzip, by header or by `.gz` in the address) straight into [XmltvGuide.parse]; the file is never held whole in memory. */
object XmltvFetch {
    fun load(url: String, userAgent: String, timeoutMs: Int, from: Long, to: Long): XmltvGuide? {
        if (!url.startsWith("http", true)) return null
        val c = (URL(url).openConnection() as HttpURLConnection)
        return try {
            c.connectTimeout = 8000; c.readTimeout = timeoutMs; c.instanceFollowRedirects = true
            c.setRequestProperty("User-Agent", userAgent.ifEmpty { "Mozilla/5.0 (Linux; Android 11)" }); c.setRequestProperty("Accept-Encoding", "gzip")
            if (c.responseCode !in 200..299) return null
            var s: InputStream = c.inputStream
            val gz = c.contentEncoding.equals("gzip", true) || url.substringBefore('?').endsWith(".gz", true)
            if (gz) s = try { GZIPInputStream(s) } catch (_: Exception) { s }
            InputStreamReader(s, Charsets.UTF_8).use { XmltvGuide.parse(it, from, to) }
        } finally { c.disconnect() }
    }
}
