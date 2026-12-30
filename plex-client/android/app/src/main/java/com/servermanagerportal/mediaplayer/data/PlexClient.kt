package com.servermanagerportal.mediaplayer.data

import org.json.JSONArray
import org.json.JSONObject
import java.net.URI

/** Where the client reads its state from (the native store in the end; the JS-held copy during the transition). */
interface PlexState {
    fun clientId(): String

    /** Enabled servers in order (the first is the primary). */
    fun enabledServers(): List<PlexServer>

    /** Every saved server, enabled or not. */
    fun allServers(): List<PlexServer> = enabledServers()

    /** Ids the user switched on; empty means all. */
    fun enabledIds(): List<String> = emptyList()

    fun setEnabledIds(ids: List<String>) {}
}

/** `enabledServers()` in plexDirect.ts: the picked servers, or all of them when none match. */
fun enabledOf(all: List<PlexServer>, enabledIds: List<String>): List<PlexServer> {
    if (enabledIds.isEmpty()) return all
    val picked = all.filter { it.id in enabledIds }
    return if (picked.isEmpty()) all else picked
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
        // The WebView sent the phone's language and Plex names tracks in it ("German Forced (SRT)"); without it Plex answers in each track's own language ("Deutsch Forced (SRT)").
        val headers = PlexHeaders.build(state.clientId(), server.accessToken).toMutableMap()
        java.util.Locale.getDefault().toLanguageTag().takeIf { it.isNotEmpty() && it != "und" }?.let { headers["Accept-Language"] = it }
        val body = try { transport.get(url, headers, timeoutMs) } catch (e: Exception) {
            // The saved address may be stale (the server's IP changed): find one that works and ask again there, once.
            if (!ServerRepair.unreachable(e)) throw e
            val now = freshServer(server)
            val next = if (now != null && now.uri != server.uri) now else if (ServerRepair.attempt()) freshServer(server)?.takeIf { it.uri != server.uri } else null
            if (next == null) throw e
            return pms(pathAndQuery, next, Math.min(timeoutMs, 10000))
        } ?: return null
        return try { JSONObject(body) } catch (_: Exception) { null }
    }

    private fun freshServer(server: PlexServer): PlexServer? = state.allServers().firstOrNull { it.id == server.id }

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

    /** `GET` / `POST /api/media-player/servers`: the saved servers and which are on. POST first sets the enabled ids. */
    fun servers(setEnabledIds: List<String>? = null): JSONObject {
        if (setEnabledIds != null) {
            val known = state.allServers().map { it.id }
            state.setEnabledIds(setEnabledIds.filter { it in known })
        }
        val ids = state.enabledIds()
        val out = JSONArray()
        state.allServers().forEach { s ->
            out.put(JSONObject().put("id", s.id).put("name", s.name).put("enabled", ids.isEmpty() || s.id in ids))
        }
        return JSONObject().put("servers", out)
    }

    /** `probe()`: is the server answering? Two tries, the second more patient (PMS often wakes on the second). */
    fun probe(server: PlexServer): Boolean = probeOnce(server, 4500) || probeOnce(server, 6000)

    private fun probeOnce(server: PlexServer, timeoutMs: Int): Boolean = try {
        transport.get("${server.uri.trimEnd('/')}/identity", PlexHeaders.build(state.clientId(), server.accessToken), timeoutMs)
        true
    } catch (_: Exception) {
        false
    }

    /** `GET /api/media-player/servers/status`: each enabled server and whether it is online (probed in parallel). */
    fun serversStatus(): JSONObject {
        val servers = state.enabledServers()
        val pool = java.util.concurrent.Executors.newFixedThreadPool(Math.max(1, servers.size))
        try {
            val results = servers.map { s -> pool.submit<Boolean> { probe(s) } }
            val out = JSONArray()
            servers.forEachIndexed { i, s ->
                out.put(JSONObject().put("id", s.id).put("name", s.name).put("online", results[i].get()))
            }
            return JSONObject().put("servers", out)
        } finally {
            pool.shutdown()
        }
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
