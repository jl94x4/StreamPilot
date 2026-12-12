package com.servermanagerportal.mediaplayer

import android.content.Context
import org.json.JSONObject
import java.net.URLEncoder
import java.util.UUID

/**
 * The stream rebuild the page used to do when the player menu changes quality, audio, subtitles or version
 * (`onStreamChange` in `MediaPlayerVideo`, Direct Play branch): stop the old transcode, ask the Kotlin `/play` route for a
 * fresh stream at the same place, retry a refused Original, last resort HLS. Blocking: call off the UI thread.
 * `rebuild` returns `{src, sessionId}` as text, or null when nothing could be started (the caller then asks the page).
 */
object PlayerStreamRebuild {
    /** One try at starting the stream: HLS or the default delivery, on a fresh session id or the reused one, after a pause. */
    data class Attempt(val hls: Boolean, val freshSession: Boolean, val waitMs: Long)

    /** The ordered tries for a rebuild, or null for the reasons the page keeps ("seek" keeps the open stream, "tracks" never rebuilds). */
    @JvmStatic
    fun attempts(qualityId: String?, currentlyHls: Boolean, reason: String?): List<Attempt>? {
        if (reason == "seek" || reason == "tracks") return null
        val q = qualityId.orEmpty().trim()
        val wantOriginal = q.isEmpty() || q == "auto" || q == "original"
        val unseekable = reason == "unseekable"
        val forceHls = (currentlyHls && !wantOriginal) || unseekable
        val list = mutableListOf(Attempt(forceHls, currentlyHls && wantOriginal, 0))
        // Original <- transcode sometimes races the stop: retry Direct Play, then remux HLS.
        if (wantOriginal && !unseekable) {
            list += Attempt(false, true, 250)
            list += Attempt(false, true, 600)
        }
        if (wantOriginal) list += Attempt(true, true, 0)
        return list
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
    private fun digits(s: String?) = s.orEmpty().filter { it.isDigit() }

    /** The `/play` query the page sent from the app: same capability flags, the offset, the picked tracks, the session. */
    @JvmStatic
    fun playQuery(offsetMs: Long, qualityId: String?, mediaIndex: Int, audioStreamId: String?, subtitleStreamId: String?,
                  serverId: String?, hls: Boolean, sessionId: String?): String {
        val parts = mutableListOf("client=android", "textSubs=1", "hevc=1", "ac3=1", "audioPassthrough=1")
        parts += "offsetMs=$offsetMs"
        val q = qualityId.orEmpty().trim()
        val safe = if (q.isEmpty() || q == "auto") "original" else q
        parts += "qualityId=${enc(safe)}"
        parts += "mediaIndex=$mediaIndex"
        if (digits(audioStreamId).isNotEmpty()) parts += "audioStreamId=${digits(audioStreamId)}"
        parts += "subtitleStreamId=${digits(subtitleStreamId).ifEmpty { "0" }}"
        if (!serverId.isNullOrBlank()) parts += "server=${enc(serverId)}"
        if (hls) parts += "delivery=hls"
        if (!sessionId.isNullOrBlank()) parts += "sessionId=${enc(sessionId.trim())}"
        parts += listOf("canPlayHevc=1", "canPlayAc3=1", "canPlayNativeHls=1")
        return parts.joinToString("&")
    }

    @JvmStatic
    fun rebuild(context: Context, ratingKey: String, serverId: String?, previousSession: String?, offsetMs: Long, qualityId: String?,
                audioStreamId: String?, subtitleStreamId: String?, mediaIndex: Int, currentlyHls: Boolean, reason: String?): String? = try {
        val plan = attempts(qualityId, currentlyHls, reason)
        if (plan == null || ratingKey.isBlank()) null else {
            val routes = playerRoutes(context)
            val previous = previousSession.orEmpty().trim()
            // Stop the old transcode first, so PMS does not keep the previous decision on the reused id.
            if (previous.isNotEmpty()) {
                val body = JSONObject().put("sessionId", previous).put("ratingKey", ratingKey).apply { if (!serverId.isNullOrBlank()) put("serverId", serverId) }
                try { routes.handle("/api/media-player/livetv/stop", "POST", "", body, setOf("all")) } catch (ex: Exception) { SpLog.swallowed(ex) }
            }
            var found: String? = null
            for (a in plan) {
                if (a.waitMs > 0) Thread.sleep(a.waitMs)
                val session = if (a.freshSession) UUID.randomUUID().toString() else previous.ifEmpty { null }
                val query = playQuery(offsetMs, qualityId, mediaIndex, audioStreamId, subtitleStreamId, serverId, a.hls, session)
                val out = try { routes.handle("/api/media-player/play/${enc(ratingKey)}", "GET", query, JSONObject(), setOf("all")) } catch (_: Exception) { null }
                val src = out?.optString("src", "").orEmpty()
                if (src.isNotEmpty()) {
                    found = JSONObject().put("src", src).put("sessionId", out?.optString("sessionId", "").orEmpty()).toString()
                    break
                }
            }
            found
        }
    } catch (e: Exception) {
        null
    }
}
