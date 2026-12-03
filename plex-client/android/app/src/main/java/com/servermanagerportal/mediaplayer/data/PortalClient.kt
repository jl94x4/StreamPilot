package com.servermanagerportal.mediaplayer.data

import org.json.JSONObject

/**
 * The calls plexDirect.ts makes to the user's own StreamPilot Portal server, when a Portal address is saved: the
 * public service-logo and trending-week endpoints (no sign-in) and the signed-in `/api/discovery/proxy/...` pass-through.
 * Every call answers null when there is no Portal address, the Portal does not answer, or the answer is not JSON, so a
 * caller can fall through to its next source exactly as the JS does. Only the Portal legs live here: the optional TMDB
 * key legs stay with the caller.
 */
class PortalClient(
    private val portalUrl: () -> String,
    private val sessionToken: () -> String,
    private val transport: PlexTransport,
    private val timeoutMs: Int = 15000,
) {
    private fun base() = portalUrl().trim().trimEnd('/')

    private fun enc(s: String) = AccountService.encodeComponent(s)

    private fun fetch(path: String, signedIn: Boolean, bearerOptional: Boolean = false): JSONObject? {
        val base = base()
        if (base.isEmpty()) return null
        val headers = linkedMapOf("Accept" to "application/json")
        if (signedIn) {
            headers["X-Requested-With"] = "ServerManagerPortal"
            val token = sessionToken().trim()
            if (token.isNotEmpty()) headers["Authorization"] = "Bearer $token"
            else if (!bearerOptional) return null
        }
        return try { transport.get(base + path, headers, timeoutMs)?.let { JSONObject(it) } } catch (_: Exception) { null }
    }

    /** `tmdbCall`: a Portal-proxied TMDB call; needs a Portal address and a session token. */
    fun proxy(path: String, params: Map<String, String> = emptyMap()): JSONObject? {
        val qs = params.entries.joinToString("&") { "${enc(it.key)}=${enc(it.value)}" }
        return fetch("/api/discovery/proxy/$path" + if (qs.isEmpty()) "" else "?$qs", signedIn = true)
    }

    /** The proxied search the Live TV backdrop uses. */
    fun search(query: String): JSONObject? = fetch("/api/discovery/proxy/search?query=${enc(query)}", signedIn = true)

    /** IMDB (or other external) id to TMDB ids; the session token is optional here, as in the JS. */
    fun find(externalId: String, source: String): JSONObject? =
        fetch("/api/discovery/proxy/find/${enc(externalId)}?external_source=${enc(source.ifBlank { "imdb_id" })}", signedIn = true, bearerOptional = true)

    /** `/api/public/media-player/trending-week`: the list under `items`. */
    fun trendingWeek(): List<JSONObject> = fetch("/api/public/media-player/trending-week", signedIn = false)
        ?.let { Js.list(it.opt("items")) } ?: emptyList()

    /**
     * Service logos for a title: the public endpoint first (unless the Portal has no TMDB key), then the signed-in
     * detail pass-through (token optional). Null when neither answers.
     */
    fun serviceLogos(mediaType: String, tmdbId: String): JSONObject? {
        fetch("/api/public/media-player/service-logos?mediaType=${enc(mediaType)}&tmdbId=${enc(tmdbId)}", signedIn = false)
            ?.takeIf { Js.str(it.opt("reason")) != "missing-tmdb-key" }?.let { return it }
        return fetch("/api/discovery/proxy/$mediaType/${enc(tmdbId)}", signedIn = true, bearerOptional = true)
    }
}
