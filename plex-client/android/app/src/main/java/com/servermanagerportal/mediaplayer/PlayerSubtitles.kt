package com.servermanagerportal.mediaplayer

import android.content.Context
import com.servermanagerportal.mediaplayer.data.CapacitorPrefs
import com.servermanagerportal.mediaplayer.data.HttpUrlBodySender
import com.servermanagerportal.mediaplayer.data.HttpUrlPoster
import com.servermanagerportal.mediaplayer.data.HttpUrlSender
import com.servermanagerportal.mediaplayer.data.HttpUrlTransport
import com.servermanagerportal.mediaplayer.data.MirroredPlexState
import com.servermanagerportal.mediaplayer.data.NativeSettings
import com.servermanagerportal.mediaplayer.data.PlexClient
import com.servermanagerportal.mediaplayer.data.PlexRoutes
import org.json.JSONObject
import java.net.URLEncoder

/** The Kotlin route layer for the native player, built from the mirrored app state. */
internal fun playerRoutes(context: Context): PlexRoutes {
    val state = MirroredPlexState(CapacitorPrefs(context))
    val transport = HttpUrlTransport()
    return PlexRoutes(PlexClient(state, transport), state, transport, HttpUrlSender(), HttpUrlBodySender(), HttpUrlPoster(),
        PlexRoutes.PlexTokens(state::sessionToken, state::ownerToken, state::homeUserId, state::portalUrl), { emptySet() },
        NativeSettings(CapacitorPrefs(context)), CapacitorPrefs(context))
}

/**
 * OpenSubtitles search and download for the native player, straight through the Kotlin `/item/{key}/subtitles` routes
 * (the same ones the page's client used to call), so the player menu no longer waits on the WebView. Blocking: call off the UI thread.
 * Both return the route's JSON as text, or null when it failed (the caller then falls back to asking the page).
 */
object PlayerSubtitles {
    private fun routes(context: Context) = playerRoutes(context)

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    /** `{items:[{id,label,url,downloadKey,codec}]}` for the title, in the language the player is set to (English when unset). */
    @JvmStatic
    fun search(context: Context, ratingKey: String, serverId: String?): String? = try {
        val language = NativeSettings(CapacitorPrefs(context)).player().optString("audioLanguage", "").ifBlank { "en" }
        val query = "language=${enc(language)}" + (if (serverId.isNullOrBlank()) "" else "&server=${enc(serverId)}")
        routes(context).handle("/api/media-player/item/${enc(ratingKey)}/subtitles", "GET", query, JSONObject(), setOf("all"))?.toString()
    } catch (e: Exception) {
        null
    }

    /** `{url, codec}` of the sidecar Plex attached for the hit with this download key. */
    @JvmStatic
    fun download(context: Context, ratingKey: String, serverId: String?, downloadKey: String): String? = try {
        val body = JSONObject().put("key", downloadKey).apply { if (!serverId.isNullOrBlank()) put("serverId", serverId) }
        routes(context).handle("/api/media-player/item/${enc(ratingKey)}/subtitles/download", "POST", "", body, setOf("all"))?.toString()
    } catch (e: Exception) {
        null
    }
}
