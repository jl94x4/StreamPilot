package com.servermanagerportal.mediaplayer.data.iptv

import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.GZIPInputStream

/**
 * Gets an XMLTV file (plain or gzip, by header or by `.gz` in the address) into [XmltvGuide.parse]; the file is never held whole in memory.
 * The download is kept in the app's cache folder for 1 hour, so opening the app again does not ask the provider for the whole file again
 * (many providers refuse a second download within minutes, which used to leave the guide, and so Sports, empty). When a download fails
 * and an older copy exists, the older copy is used.
 */
object XmltvFetch {
    /** Set by the app to its cache folder; null (tests) streams straight from the address. */
    @Volatile var cacheDir: File? = null
    /** How old the saved guide file may be before it is downloaded again (Settings > IPTV: Refresh). */
    @Volatile var freshMs = 3600_000L

    fun load(url: String, userAgent: String, timeoutMs: Int, from: Long, to: Long): XmltvGuide? {
        if (!url.startsWith("http", true)) return null
        val dir = cacheDir ?: return stream(url, userAgent, timeoutMs, from, to)
        val f = File(dir, "xmltv-" + Integer.toHexString(url.hashCode()) + ".bin")
        if (f.exists() && System.currentTimeMillis() - f.lastModified() < freshMs) fromFile(f, from, to)?.let { return it }
        val ok = try { download(url, userAgent, timeoutMs, f) } catch (e: Exception) { log("download failed: $e"); false }
        if (!ok && f.exists()) log("using the older saved copy")
        return if (f.exists()) fromFile(f, from, to) else null
    }

    /** Deletes the saved copies (Settings > IPTV > Clear cached lists and guide). */
    fun clear() { try { cacheDir?.listFiles { f -> f.name.startsWith("xmltv-") }?.forEach { it.delete() } } catch (ex: Exception) { com.servermanagerportal.mediaplayer.SpLog.swallowed(ex) } }

    private fun log(m: String) { try { android.util.Log.w("XmltvFetch", m) } catch (_: Throwable) {} }

    private fun open(url: String, userAgent: String, timeoutMs: Int): HttpURLConnection = (URL(url).openConnection() as HttpURLConnection).also { c ->
        c.connectTimeout = 8000; c.readTimeout = timeoutMs; c.instanceFollowRedirects = true
        c.setRequestProperty("User-Agent", userAgent.ifEmpty { "Mozilla/5.0 (Linux; Android 11)" }); c.setRequestProperty("Accept-Encoding", "gzip")
    }

    private fun download(url: String, userAgent: String, timeoutMs: Int, f: File): Boolean {
        val c = open(url, userAgent, timeoutMs)
        try {
            if (c.responseCode !in 200..299) { log("the guide address answered " + c.responseCode); return false }
            f.parentFile?.mkdirs()
            val tmp = File(f.path + ".part")
            c.inputStream.use { i -> tmp.outputStream().use { o -> i.copyTo(o, 64 * 1024) } }
            if (tmp.length() < 200) { tmp.delete(); log("the guide file was empty"); return false }
            f.delete(); return tmp.renameTo(f)
        } finally { c.disconnect() }
    }

    private fun fromFile(f: File, from: Long, to: Long): XmltvGuide? = try {
        val gz = FileInputStream(f).use { it.read() == 0x1f && it.read() == 0x8b }
        var s: InputStream = FileInputStream(f)
        if (gz) s = GZIPInputStream(s)
        InputStreamReader(s, Charsets.UTF_8).use { XmltvGuide.parse(it, from, to) }
    } catch (e: Exception) { log("saved copy unreadable: $e"); null }

    private fun stream(url: String, userAgent: String, timeoutMs: Int, from: Long, to: Long): XmltvGuide? {
        val c = open(url, userAgent, timeoutMs)
        return try {
            if (c.responseCode !in 200..299) return null
            var s: InputStream = c.inputStream
            val gz = c.contentEncoding.equals("gzip", true) || url.substringBefore('?').endsWith(".gz", true)
            if (gz) s = try { GZIPInputStream(s) } catch (_: Exception) { s }
            InputStreamReader(s, Charsets.UTF_8).use { XmltvGuide.parse(it, from, to) }
        } finally { c.disconnect() }
    }
}
