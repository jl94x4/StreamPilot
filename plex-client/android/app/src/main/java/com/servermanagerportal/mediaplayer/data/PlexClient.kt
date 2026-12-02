package com.servermanagerportal.mediaplayer.data

import org.json.JSONArray
import org.json.JSONObject
import java.net.URI

/** Where the client reads its state from (the native store in the end; the JS-held copy during the transition). */
interface PlexState {
    fun clientId(): String

    /** Enabled servers in order (the first is the primary). */
    fun enabledServers(): List<PlexServer>
}

/** Kotlin port of the `/api/media-player` routes in plexDirect.ts, one family at a time. */
class PlexClient(private val state: PlexState, private val transport: PlexTransport) {

    /** `pms()`: GET a PMS path with the token, parsed as JSON; null when guarded, empty or not JSON. */
    fun pms(pathAndQuery: String, server: PlexServer, timeoutMs: Int = 8000): JSONObject? {
        val safe = PlexRequests.guardSectionAll(pathAndQuery) ?: return null
        val path = if (safe.startsWith("/")) safe else "/$safe"
        val base = if (server.uri.endsWith("/")) server.uri else "${server.uri}/"
        val resolved = URI(base).resolve(path).toString().substringBefore('#')
        val query = PlexQuery.parse(if (resolved.contains('?')) resolved.substringAfter('?') else "")
        if (query.get("X-Plex-Token").isNullOrEmpty()) query.set("X-Plex-Token", server.accessToken)
        val url = "${resolved.substringBefore('?')}?$query"
        val body = transport.get(url, PlexHeaders.build(state.clientId(), server.accessToken), timeoutMs) ?: return null
        return try { JSONObject(body) } catch (_: Exception) { null }
    }

    /** `GET /api/media-player/libraries`. */
    fun libraries(): JSONObject {
        val servers = state.enabledServers()
        val many = servers.size > 1
        data class Row(val key: String, val title: String, val type: String, val agent: String, val serverId: String, val serverName: String)
        val rows = servers.flatMap { server ->
            // One retry with a longer wait: PMS often answers on the second try after wake / TLS.
            val raw = runCatching { pms("/library/sections", server, 8000) }.getOrNull()
                ?: runCatching { pms("/library/sections", server, 10000) }.getOrNull()
            mapSections(raw).map { s ->
                Row(if (many) "${server.id}::${s.key}" else s.key, s.title, s.type, s.agent, server.id, server.name)
            }
        }
        val counts = rows.groupingBy { it.title }.eachCount()
        val out = JSONArray()
        rows.forEach { r ->
            val title = if (many && (counts[r.title] ?: 0) > 1) "${r.title} · ${r.serverName}" else r.title
            out.put(
                JSONObject().put("key", r.key).put("title", title).put("type", r.type)
                    .put("agent", r.agent).put("serverId", r.serverId).put("serverName", r.serverName),
            )
        }
        return JSONObject().put("libraries", out)
    }

    data class Section(val key: String, val title: String, val type: String, val agent: String)

    /** `mapSections()`. */
    fun mapSections(data: JSONObject?): List<Section> {
        val dirs = asList(containerOf(data).opt("Directory"))
        return dirs.filter { jsString(it.opt("key")).isNotEmpty() }.map { row ->
            val type = jsString(row.opt("type")).ifEmpty { "movie" }
            val title = jsString(row.opt("title")).trim().ifEmpty { sectionTitleFallback(type) }
            Section(jsString(row.opt("key")), title, type, jsString(row.opt("agent")))
        }
    }

    companion object {
        fun containerOf(data: JSONObject?): JSONObject = data?.optJSONObject("MediaContainer") ?: data ?: JSONObject()

        /** `asList`: a single object or an array, as a list of objects. */
        fun asList(v: Any?): List<JSONObject> = when (v) {
            null, JSONObject.NULL -> emptyList()
            is JSONArray -> (0 until v.length()).mapNotNull { v.optJSONObject(it) }
            is JSONObject -> listOf(v)
            else -> emptyList()
        }

        /** JS `String(x || '')`: null / false / 0 / "" give "". */
        fun jsString(v: Any?): String = when (v) {
            null, JSONObject.NULL, false -> ""
            is Number -> if (v.toDouble() == 0.0) "" else JSONObject.numberToString(v)
            else -> v.toString()
        }

        fun sectionTitleFallback(type: String) = when (type.lowercase()) {
            "show" -> "TV Shows"
            "artist" -> "Music"
            "photo" -> "Photos"
            else -> "Movies"
        }
    }
}
