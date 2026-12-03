package com.servermanagerportal.mediaplayer

import com.getcapacitor.JSObject
import com.getcapacitor.Plugin
import com.getcapacitor.PluginCall
import com.getcapacitor.PluginMethod
import com.getcapacitor.annotation.CapacitorPlugin
import com.servermanagerportal.mediaplayer.data.CapacitorPrefs
import com.servermanagerportal.mediaplayer.data.HeroCoverStore
import com.servermanagerportal.mediaplayer.data.HeroEnrichment
import com.servermanagerportal.mediaplayer.data.HeroRowCache
import com.servermanagerportal.mediaplayer.data.HomeLibraries
import com.servermanagerportal.mediaplayer.data.HomeService
import com.servermanagerportal.mediaplayer.data.HomeSettings
import com.servermanagerportal.mediaplayer.data.HttpUrlTransport
import com.servermanagerportal.mediaplayer.data.MirroredPlexState
import com.servermanagerportal.mediaplayer.data.PlexClient

/**
 * The Kotlin Plex client, offered to the web layer while the WebView still exists. Sign-in state is read from the
 * JS-mirrored Capacitor Preferences (read-only). So far it is only used to shadow-compare Home with the JS client.
 */
@CapacitorPlugin(name = "PlexClient")
class PlexClientPlugin : Plugin() {
    private companion object {
        /** What earlier Home loads learned, kept for the life of the process (the JS kept it in localStorage). */
        val heroCache = HeroRowCache()
        val heroCovers = HeroCoverStore()
    }

    /** {full?: bool, sort?: string, picks?: object, seasonPoster?: bool, phone?: bool} -> {json: "<the /home payload>"}. */
    @PluginMethod
    fun home(call: PluginCall) {
        Thread {
            try {
                val state = MirroredPlexState(CapacitorPrefs(context))
                val client = PlexClient(state, HttpUrlTransport())
                val settings = HomeSettings(
                    continueWatchingSort = call.getString("sort", "plex") ?: "plex",
                    homeLibraryPicks = HomeLibraries.normalizePicks(call.getObject("picks")),
                    continueWatchingSeasonPoster = call.getBoolean("seasonPoster", false) == true,
                    phone = call.getBoolean("phone", false) == true,
                    libraryNavOrder = call.getArray("libraryNavOrder")?.toList<Any?>()?.map { it.toString() } ?: emptyList(),
                )
                val servers = state.enabledServers()
                val transport = HttpUrlTransport()
                val seasonPoster = settings.continueWatchingSeasonPoster
                val enrichmentFor = { server: com.servermanagerportal.mediaplayer.data.PlexServer ->
                    HeroEnrichment(client, server, servers.size > 1, heroCache, heroCovers, transport, state::clientId,
                        { listOf(state.ownerToken(), state.sessionToken(), server.accessToken) }, seasonPoster)
                }
                val payload = HomeService(client, servers, settings, heroCache, enrichmentFor).load(call.getBoolean("full", false) == true)
                call.resolve(JSObject().put("json", payload.toString()))
            } catch (e: Exception) {
                call.reject(e.message ?: "home failed")
            }
        }.start()
    }
}
