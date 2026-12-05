package com.servermanagerportal.mediaplayer

import android.content.Context
import android.content.Intent
import com.servermanagerportal.mediaplayer.data.CapacitorPrefs
import com.servermanagerportal.mediaplayer.data.NativeSettings
import com.servermanagerportal.mediaplayer.data.Js
import com.servermanagerportal.mediaplayer.data.PlayerMemory
import com.servermanagerportal.mediaplayer.data.PlayerSessionPayload
import org.json.JSONObject
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder

/**
 * Starts playback of a title with no page involved: the Kotlin `/play` route picks the stream and the tracks, `PlayerSessionPayload`
 * builds the session, the neighbours come from the Kotlin `/neighbors` route, and the intent is the one the plugin's `open` makes.
 * Gaps against the page's launch (it does the rest of `MediaPlayerVideo`): no Up Next hand-over when the player closes (the player
 * ends instead), no related strip, no cast, no logo / poster pictures, no A/V memory. Timeline reporting is the player's own.
 */
object PlayerLauncher {
    /** Asks the person; blocking, called off the UI thread. */
    interface Chooser {
        /** 0 resume, 1 start over, anything else cancels. */
        fun resume(title: String, offsetMs: Long, durationMs: Long): Int
        /** The index into [labels], or -1 to cancel. */
        fun version(title: String, labels: List<String>): Int
    }

    /** `shouldOfferResume` + `isPlaybackFinished`: a started, unwatched title that is neither at the very start nor nearly done. */
    @JvmStatic
    fun shouldOfferResume(offsetMs: Long, durationMs: Long, watched: Boolean): Boolean {
        if (watched || offsetMs < 5000) return false
        if (durationMs > 0 && (offsetMs >= durationMs * 0.9 || offsetMs > maxOf(0L, durationMs - 15_000))) return false
        return true
    }

    /** `formatClock`: 5:07 or 1:05:07. */
    @JvmStatic
    fun clock(ms: Long): String {
        val total = maxOf(0L, ms / 1000)
        val h = total / 3600; val m = (total % 3600) / 60; val s = total % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    /** The `/play` query for a first start: the app's capability flags, the server, and the resume point unless an offset is asked for. */
    @JvmStatic
    fun playQuery(serverId: String?, offsetMs: Long?, sessionId: String?): String {
        val parts = mutableListOf("client=android", "textSubs=1", "hevc=1", "ac3=1", "audioPassthrough=1", "canPlayHevc=1", "canPlayAc3=1", "canPlayNativeHls=1")
        if (offsetMs != null) parts += "offsetMs=$offsetMs"
        if (!serverId.isNullOrBlank()) parts += "server=${enc(serverId)}"
        if (!sessionId.isNullOrBlank()) parts += "sessionId=${enc(sessionId)}"
        return parts.joinToString("&")
    }

    /** `timelineFromPlaybackUrl`: the direct PMS credentials the player reports Now Playing with; null for a portal URL or no token. */
    @JvmStatic
    fun timeline(src: String, fallbackSession: String, clientIdFallback: String): JSONObject? = try {
        val uri = URI(src)
        if (uri.path.orEmpty().contains("/api/media-player/")) null else {
            val q = (uri.rawQuery ?: "").split('&').filter { it.contains('=') }.associate {
                URLDecoder.decode(it.substringBefore('='), "UTF-8") to URLDecoder.decode(it.substringAfter('='), "UTF-8")
            }
            val token = q["X-Plex-Token"].orEmpty().ifEmpty { q["access_token"].orEmpty() }
            if (token.isEmpty()) null else JSONObject()
                .put("origin", "${uri.scheme}://${uri.authority}").put("token", token)
                .put("clientId", q["X-Plex-Client-Identifier"].orEmpty().ifEmpty { clientIdFallback })
                .put("product", q["X-Plex-Product"] ?: "StreamPilot").put("version", q["X-Plex-Version"] ?: "1.0.0")
                .put("platform", q["X-Plex-Platform"] ?: "Android").put("device", q["X-Plex-Device"] ?: "Android TV")
                .put("deviceName", q["X-Plex-Device-Name"] ?: "StreamPilot")
                .put("sessionId", q["X-Plex-Session-Identifier"].orEmpty().ifEmpty { q["session"].orEmpty() }.ifEmpty { fallbackSession })
        }
    } catch (e: Exception) {
        null
    }

    /** The headers `absoluteWithAuth` gave a direct PMS URL. */
    @JvmStatic
    fun headers(src: String, clientId: String): JSONObject {
        val token = Regex("[?&](?:X-Plex-Token|access_token)=([^&]+)").find(src)?.groupValues?.get(1)?.let { URLDecoder.decode(it, "UTF-8") }.orEmpty()
        return JSONObject().put("X-Plex-Product", "StreamPilot").put("X-Plex-Platform", "Android").put("X-Plex-Device", "Android TV")
            .put("X-Plex-Client-Identifier", clientId).apply { if (token.isNotEmpty()) put("X-Plex-Token", token) }
    }

    /** Builds the launch intent (blocking, network): null when the title cannot be played from a direct server. */
    @JvmStatic
    fun intent(context: Context, ratingKey: String, serverId: String?, offsetMs: Long?, chooser: Chooser? = null, pickVersion: Boolean = true): Intent? {
        val routes = playerRoutes(context)
        val settings = NativeSettings(CapacitorPrefs(context)).player()
        // While the page exists it owns the choices; the exporter keeps a copy under this prefix (the native prefix takes over after the WebView).
        val memory = PlayerMemory(CapacitorPrefs(context), com.servermanagerportal.mediaplayer.data.UserDataManifest.EXPORT_PREFIX)
        var play = routes.handle("/api/media-player/play/${enc(ratingKey)}", "GET", playQuery(serverId, offsetMs, null), JSONObject(), setOf("all")) ?: return null
        // What was chosen last time (version per show, audio / subtitle per show, matched by language), as the page did before it started a stream.
        val item0 = play.optJSONObject("item")
        val saved = memory.readAvChoice(Js.str(item0?.opt("grandparentRatingKey")).ifEmpty { Js.str(item0?.opt("parentRatingKey")) }, Js.str(item0?.opt("ratingKey")))
        val versions = play.optJSONArray("versions")?.length() ?: 0
        val wantVersion = memory.readVersionChoice(Js.str(item0?.opt("ratingKey")), Js.str(item0?.opt("type")), Js.str(item0?.opt("grandparentRatingKey")), versions)
        val resolved = memory.resolve(saved, PlayerMemory.tracks(play.optJSONArray("audioTracks")), PlayerMemory.tracks(play.optJSONArray("subtitles")))
        val nextAudio = resolved["audioStreamId"] ?: play.optString("audioStreamId", "")
        val nextSub = resolved["subtitleStreamId"] ?: play.optString("subtitleStreamId", "")
        val audioDiff = nextAudio.isNotEmpty() && nextAudio != play.optString("audioStreamId", "")
        val subDiff = resolved.containsKey("subtitleStreamId") && nextSub != play.optString("subtitleStreamId", "").ifEmpty { "0" } && nextSub != play.optString("subtitleStreamId", "")
        var chosenVersion: Int? = wantVersion
        var chosenOffset: Long? = null
        val title = item0?.optString("title", "").orEmpty()
        // Several versions and none remembered: ask which (the page's version picker).
        if (chooser != null && pickVersion && wantVersion == null && versions > 1) {
            val labels = (0 until versions).map { play.optJSONArray("versions")!!.optJSONObject(it)?.optString("label", "").orEmpty().ifEmpty { "Version ${it + 1}" } }
            val picked = chooser.version(title, labels)
            if (picked < 0) return null
            chosenVersion = picked
        }
        // A title left part way: resume or start over (skipped when the caller gave an offset or the setting says so).
        val resumeAt = play.optLong("offsetMs", 0L)
        if (chooser != null && offsetMs == null && !settings.optBoolean("skipResumePrompt", false) &&
            shouldOfferResume(resumeAt, item0?.optLong("durationMs", 0L) ?: 0L, item0?.optBoolean("watched", false) ?: false)) {
            when (chooser.resume(title, resumeAt, item0?.optLong("durationMs", 0L) ?: 0L)) {
                0 -> Unit
                1 -> chosenOffset = 0L
                else -> return null
            }
        }
        val versionDiff = chosenVersion != null && chosenVersion != play.optInt("mediaIndex", 0)
        if (audioDiff || subDiff || versionDiff || chosenOffset != null) {
            // Start again with those choices on the same session id, the way the page did (it stopped the first decision first).
            val firstSession = play.optString("sessionId", "")
            val query = playQuery(serverId, chosenOffset ?: play.optLong("offsetMs", 0L), firstSession) + "&mediaIndex=${chosenVersion ?: play.optInt("mediaIndex", 0)}" +
                (if (nextAudio.isNotEmpty()) "&audioStreamId=${nextAudio.filter { it.isDigit() }}" else "") +
                "&subtitleStreamId=${nextSub.filter { it.isDigit() }.ifEmpty { "0" }}"
            routes.handle("/api/media-player/play/${enc(ratingKey)}", "GET", query, JSONObject(), setOf("all"))?.let { play = it }
        }
        val src = play.optString("src", "")
        if (src.isEmpty() || src.contains("/api/media-player/")) return null
        val neighbors = try {
            routes.handle("/api/media-player/neighbors/${enc(ratingKey)}", "GET", if (serverId.isNullOrBlank()) "" else "server=${enc(serverId)}", JSONObject(), setOf("all"))
        } catch (e: Exception) { null }
        val clientId = CapacitorPrefs(context).get("plexClient.plexClientId")?.takeIf { it.isNotEmpty() } ?: "streampilot-android"
        val sessionId = play.optString("sessionId", "")
        val session = PlayerSessionPayload.build(play, settings, PlayerSessionPayload.Extras(
            nextItem = neighbors?.optJSONObject("next"), previousItem = neighbors?.optJSONObject("previous"),
            autoplayNext = settings.optBoolean("autoplayNext", true), audioDelayMs = saved?.audioDelayMs?.toInt(), timeline = timeline(src, sessionId, clientId)))
        val item = play.optJSONObject("item")
        return Intent(context, PlayerActivity::class.java).apply {
            putExtra(PlayerActivity.EXTRA_URL, src)
            putExtra(PlayerActivity.EXTRA_TITLE, item?.optString("title", "").orEmpty())
            putExtra(PlayerActivity.EXTRA_LOGO_URL, "")
            putExtra(PlayerActivity.EXTRA_OFFSET_MS, play.optLong("offsetMs", 0L).toInt())
            putExtra(PlayerActivity.EXTRA_HEADERS_JSON, headers(src, clientId).toString())
            putExtra(PlayerActivity.EXTRA_SESSION_JSON, session.toString())
            putExtra(PlayerActivity.EXTRA_SPEED, 1f)
            putExtra(PlayerActivity.EXTRA_AUTOPLAY_NEXT, settings.optBoolean("autoplayNext", true))
            putExtra(PlayerActivity.EXTRA_AUTO_SKIP_INTRO, settings.optString("skipIntroMode") == "auto")
            putExtra(PlayerActivity.EXTRA_AUTO_SKIP_CREDITS, settings.optString("skipCreditsMode") == "auto")
            putExtra(PlayerActivity.EXTRA_ACCENT, settings.optString("accent", "gold"))
            putExtra(PlayerActivity.EXTRA_SEEK_BACK_SEC, settings.optInt("seekBackSec", 10))
            putExtra(PlayerActivity.EXTRA_SEEK_FORWARD_SEC, settings.optInt("seekForwardSec", 10))
            putExtra(PlayerActivity.EXTRA_CONTROLS_TIMEOUT_SEC, settings.optInt("controlsTimeoutSec", 5))
            putExtra(PlayerActivity.EXTRA_SHOW_CLOCK, settings.optBoolean("showClock", true))
            putExtra(PlayerActivity.EXTRA_NATIVE_LAUNCH, true)
        }
    }

    /** Starts the next or previous title when a native launch closes into one. Builds on a worker; a title that cannot be started leaves the app showing. */
    @JvmStatic
    fun chain(context: Context, ratingKey: String) {
        Thread {
            val intent = try { intent(context, ratingKey, null, 0L) } catch (e: Exception) { null }
            if (intent != null) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                PlayerBridge.get().setPlayerForeground(true)
                context.startActivity(intent)
            } else {
                try { context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) { }
            }
        }.start()
    }
}
