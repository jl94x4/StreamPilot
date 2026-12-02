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

/** Production transport. */
class HttpUrlTransport : PlexTransport {
    override fun get(url: String, headers: Map<String, String>, timeoutMs: Int): String? {
        val c = URL(url).openConnection() as HttpURLConnection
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
            if (status == 204) return null
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally {
            c.disconnect()
        }
    }
}
