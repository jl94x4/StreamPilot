package com.servermanagerportal.mediaplayer.data

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

class PlexHttpException(val status: Int, message: String) : Exception(message)

/** Fetches a URL and returns the body text (null for 204). Throws [PlexHttpException] on a non-2xx status. */
fun interface PlexTransport {
    fun get(url: String, headers: Map<String, String>, timeoutMs: Int): String?
}

/** `plexErrorMessage()`: prefer the message Plex put in its JSON error. */
fun plexErrorMessage(status: Int, text: String): String {
    try {
        val j = JSONObject(text)
        val first = j.optJSONArray("errors")?.optJSONObject(0)?.optString("message").orEmpty()
        val msg = first.ifEmpty { j.optString("error").ifEmpty { j.optString("message") } }
        if (msg.isNotEmpty()) return msg
    } catch (_: Exception) { /* plain text */ }
    return text.ifEmpty { "Plex request failed ($status)" }
}

/**
 * Plain http carries the Plex token in the clear, which is fine inside the home (a server on 192.168.x.x has no certificate)
 * and not across the internet. Plain http to anything that is not on a private network is refused unless [allowPublic] is on
 * (the hidden `smp.allowPublicHttp` = 1 setting, for a server that really is reached over plain http).
 */
object PlainHttp {
    @Volatile var allowPublic = false

    fun allowed(url: String): Boolean {
        if (!url.startsWith("http://", ignoreCase = true)) return true
        if (allowPublic) return true
        val host = try { java.net.URI(url).host?.lowercase() } catch (_: Exception) { null } ?: return false
        return isPrivateHost(host)
    }

    fun isPrivateHost(h: String): Boolean {
        val host = h.removePrefix("[").removeSuffix("]")
        val v4 = host.split(".").mapNotNull { it.toIntOrNull() }
        if (v4.size == 4 && host.all { it.isDigit() || it == '.' }) {
            val (a, b) = v4[0] to v4[1]
            return a == 10 || a == 127 || (a == 172 && b in 16..31) || (a == 192 && b == 168) || (a == 169 && b == 254) || (a == 100 && b in 64..127)
        }
        if (host.contains(':')) return host == "::1" || host.startsWith("fe80") || host.startsWith("fc") || host.startsWith("fd")
        return !host.contains('.') || host.endsWith(".local") || host.endsWith(".lan") || host.endsWith(".home.arpa") || host.endsWith(".internal")
    }
}

/** Production transport. */
class HttpUrlTransport : PlexTransport {
    override fun get(url: String, headers: Map<String, String>, timeoutMs: Int): String? {
        if (!PlainHttp.allowed(url)) throw PlexHttpException(0, "Plain http to a public address is blocked: it would send your Plex sign-in unencrypted")
        val c = URL(url).openConnection() as HttpURLConnection
        var reusable = false
        try {
            c.connectTimeout = timeoutMs
            c.readTimeout = timeoutMs
            c.useCaches = false
            headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
            val status = c.responseCode
            if (status !in 200..299) {
                val text = (c.errorStream ?: c.inputStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
                throw PlexHttpException(status, plexErrorMessage(status, text))
            }
            if (status == 204) { c.inputStream?.close(); reusable = true; return null }
            return c.inputStream.bufferedReader().use { it.readText() }.also { reusable = true } // read to the end: the connection is kept for the next request (8 go out at once per server)
        } finally {
            if (!reusable) c.disconnect()
        }
    }
}
