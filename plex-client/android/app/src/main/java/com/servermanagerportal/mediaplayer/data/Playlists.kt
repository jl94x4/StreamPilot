package com.servermanagerportal.mediaplayer.data

import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

/** The playlist read routes of plexDirect.ts: `/playlists` (video playlists) and `/playlists/{key}`, on the primary server. */
class Playlists(private val client: PlexClient, private val state: PlexState) {
    private fun primary(): PlexServer? = enabledOf(state.allServers(), state.enabledIds()).firstOrNull()
    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
    private fun items(path: String): JSONArray {
        val server = primary() ?: return JSONArray()
        val data = try { client.pms(path, server) } catch (_: Exception) { null }
        return PlexItemMapper(server).mapList(data)
    }

    fun list(): JSONObject = JSONObject().put("items", items("/playlists?playlistType=video"))

    fun playlist(key: String): JSONObject {
        val rows = items("/playlists/${enc(key)}/items")
        return JSONObject()
            .put("item", JSONObject().put("ratingKey", key).put("title", "Playlist").put("type", "playlist"))
            .put("children", rows).put("items", JSONArray(rows.toString()))
    }
}
