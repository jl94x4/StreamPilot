package com.servermanagerportal.mediaplayer.data

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder
import java.text.Collator
import java.util.Locale

/** Sends a non-GET request (PUT, POST, DELETE). Throws [PlexHttpException] on a non-2xx status. */
fun interface PlexSender {
    fun send(method: String, url: String, headers: Map<String, String>, timeoutMs: Int)
}

class HttpUrlSender : PlexSender {
    override fun send(method: String, url: String, headers: Map<String, String>, timeoutMs: Int) {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = method
            c.connectTimeout = timeoutMs
            c.readTimeout = timeoutMs
            c.useCaches = false
            headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
            val status = c.responseCode
            if (status !in 200..299) {
                val text = (c.errorStream ?: c.inputStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
                throw PlexHttpException(status, plexErrorMessage(status, text))
            }
        } finally {
            c.disconnect()
        }
    }
}

/**
 * The write routes of plexDirect.ts: playback timeline, watched / unwatched, rating, remove from Continue Watching,
 * library scan, metadata refresh, collections and the Watchlist. Each builds the same Plex request the JS client does.
 */
class PlexWrites(
    private val client: PlexClient,
    private val state: PlexState,
    private val transport: PlexTransport,
    private val sender: PlexSender,
    /** Account / owner token for Plex Discover (empty when signed out). */
    private val accountToken: () -> String = { "" },
) {
    private val items = ItemService(client, state, transport, { emptyList() })
    private val browse = LibraryBrowse(client, state)
    private val ok get() = JSONObject().put("ok", true)

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
    private fun base(server: PlexServer) = if (server.uri.endsWith("/")) server.uri else "${server.uri}/"
    private fun noServer(): Nothing = throw PlexHttpException(0, "No Plex server selected")
    private fun digits(v: Any?) = Js.str(v).replace(Regex("\\D"), "")
    private fun clearCaches() { HomeLoader.clearCaches() }
    private fun number(v: Any?) = Js.number(v).let { if (it.isNaN()) 0.0 else it }

    /** `new URL(path, base)` with the token appended as the last query parameter. */
    private fun tokenUrl(server: PlexServer, pathAndQuery: String): String {
        val path = if (pathAndQuery.startsWith("/")) pathAndQuery else "/$pathAndQuery"
        val query = PlexQuery.parse(path.substringAfter('?', ""))
        if (query.get("X-Plex-Token").isNullOrEmpty()) query.set("X-Plex-Token", server.accessToken)
        return "${base(server).trimEnd('/')}${path.substringBefore('?')}?$query"
    }

    private fun headers(server: PlexServer, extra: Map<String, String> = emptyMap()) =
        PlexHeaders.build(state.clientId(), server.accessToken) + extra

    /**
     * Put a title on Continue Watching: a film or episode gets a resume point, a show or season gives it to its next
     * unwatched episode. A title already part way keeps its own place (sending it again only brings it back).
     */
    fun addToContinueWatching(rawKey: String, serverId: String?): JSONObject {
        var key = digits(rawKey)
        if (key.isEmpty()) throw PlexHttpException(0, "Invalid title.")
        val server = items.resolveServer(serverId, key) ?: noServer()
        fun meta(k: String) = client.pms("/library/metadata/${enc(k)}?includeUserState=1", server)
            ?.optJSONObject("MediaContainer")?.optJSONArray("Metadata")?.optJSONObject(0)
            ?: throw PlexHttpException(0, "Plex does not have this title.")
        var item = meta(key)
        val type = item.optString("type")
        if (type == "show" || type == "season") {
            key = items.resolvePlayableEpisode(key, server, type)?.optString("ratingKey").orEmpty()
            if (key.isEmpty()) throw PlexHttpException(0, "No episode to add.")
            item = meta(key)
        }
        val duration = item.optLong("duration", 0L)
        val saved = item.optLong("viewOffset", 0L)
        val mark = com.servermanagerportal.mediaplayer.PlayerLauncher.ADDED_MARK_MS
        // on anything shorter the mark would count as watched
        if (saved <= 0 && duration < mark * 2) throw PlexHttpException(0, "Too short for Continue Watching.")
        val time = if (saved > 0) saved else mark
        sender.send("GET", tokenUrl(server, "/:/progress?identifier=com.plexapp.plugins.library&key=${enc(key)}&time=$time&state=stopped"), headers(server), 20000)
        clearCaches()
        ItemStore.publish(ItemStore.keyOf(key), UserStatePatch(viewOffsetMs = time))
        return ok.put("ratingKey", key).put("timeMs", time).put("durationMs", duration)
    }

    // ---- timeline ----

    /** `POST /timeline`: tell Plex where playback is. Failures are swallowed, as in the JS. */
    fun timeline(body: JSONObject): JSONObject {
        val rawState = Js.str(body.opt("state")).trim().lowercase()
        val playState = if (rawState == "paused" || rawState == "stopped" || rawState == "buffering") rawState else "playing"
        val key = Js.str(body.opt("ratingKey"))
        if (key.isEmpty()) return ok
        val time = Math.max(0.0, Math.floor(number(body.opt("timeMs")))).toLong().toString()
        val sessionId = Js.str(body.opt("sessionId")).trim()
        val safeSession = if (Regex("^[\\w.-]{6,80}$").matches(sessionId)) sessionId else ""
        val params = PlexQuery()
        params.set("ratingKey", key)
        params.set("key", "/library/metadata/$key")
        params.set("identifier", "com.plexapp.plugins.library")
        params.set("state", playState)
        params.set("time", time)
        params.set("playbackTime", time)
        params.set("duration", Math.max(0.0, Math.floor(number(body.opt("durationMs")))).toLong().toString())
        params.set("type", "video")
        params.set("hasMDE", "1")
        if (safeSession.isNotEmpty()) params.set("X-Plex-Session-Identifier", safeSession)
        val audioId = digits(body.opt("audioStreamId"))
        if (audioId.isNotEmpty()) params.set("audioStreamID", audioId)
        params.set("subtitleStreamID", digits(body.opt("subtitleStreamId")).ifEmpty { "0" })
        val server = items.resolveServer(Js.str(body.opt("serverId")), key)
        if (server != null) {
            for ((header, value) in PlexHeaders.build(state.clientId(), server.accessToken)) {
                if (header == "Accept" || value.isEmpty()) continue
                if (params.get(header) == null) params.set(header, value)
            }
            try {
                val extra = if (safeSession.isNotEmpty()) mapOf("X-Plex-Session-Identifier" to safeSession) else emptyMap()
                val url = "${base(server).trimEnd('/')}/:/timeline?$params"
                transport.get(url, headers(server, extra), 8000)
            } catch (_: Exception) { /* a missed timeline must not interrupt playback */ }
        }
        ItemStore.publish(ItemStore.keyOf(key), UserStatePatch(viewOffsetMs = time.toLong()))
        return ok
    }

    // ---- watched, rating ----

    /** `POST /scrobble/{key}` and `/unscrobble/{key}`. */
    fun scrobble(kind: String, rawKey: String, serverId: String?): JSONObject {
        val key = URLDecoder.decode(rawKey.replace("+", "%2B"), "UTF-8")
        val server = items.resolveServer(serverId, key) ?: noServer()
        client.pms("/:/$kind?identifier=com.plexapp.plugins.library&key=${enc(key)}", server)
        clearCaches()
        ItemStore.publish(ItemStore.keyOf(key), UserStatePatch(watched = kind == "scrobble", viewOffsetMs = 0))
        WatchedHook.listener?.invoke(key, kind == "scrobble")
        return ok
    }

    /** `POST /item/{key}/rate`: 1-10, and 0 clears the rating (Plex takes -1 for none). */
    fun rate(rawKey: String, body: JSONObject, serverQuery: String?): JSONObject {
        val key = URLDecoder.decode(rawKey.replace("+", "%2B"), "UTF-8")
        val rating = Math.max(0.0, Math.min(10.0, Js.round(number(body.opt("rating"))))).toInt()
        val server = items.resolveServer(Js.str(Js.first(serverQuery, body.opt("serverId")) ?: ""), key) ?: noServer()
        client.pms("/:/rate?identifier=com.plexapp.plugins.library&key=${enc(key)}&rating=${if (rating > 0) rating else -1}", server)
        ItemStore.publish(ItemStore.keyOf(key), UserStatePatch(userRating = rating))
        return ok.put("rating", rating)
    }

    /** `DELETE /progress/{key}`: Plex's own "remove from Continue Watching", then clearing the progress. */
    fun removeProgress(rawKey: String, serverId: String?): JSONObject {
        val key = digits(URLDecoder.decode(rawKey.replace("+", "%2B"), "UTF-8"))
        if (key.isEmpty()) throw PlexHttpException(0, "Invalid title.")
        val server = items.resolveServer(serverId, key) ?: noServer()
        fun attempt(method: String, path: String) = try {
            sender.send(method, tokenUrl(server, path), headers(server), 20000); true
        } catch (_: Exception) { false }
        val removed = attempt("PUT", "/actions/removeFromContinueWatching?ratingKey=${enc(key)}") ||
            attempt("DELETE", "/:/progress?identifier=com.plexapp.plugins.library&key=${enc(key)}")
        clearCaches()
        if (!removed) throw PlexHttpException(0, "Plex would not remove this from Continue Watching.")
        ItemStore.publish(ItemStore.keyOf(key), UserStatePatch(viewOffsetMs = 0))
        return ok
    }

    // ---- library ----

    /** `POST /library/{key}/scan`: scan for new files, or with [refresh] force a metadata refresh. */
    fun scanLibrary(libraryKey: String, refresh: Boolean): JSONObject {
        val (server, section) = browse.splitKey(libraryKey)
        val sectionId = digits(section.substringAfterLast("::"))
        if (server == null || sectionId.isEmpty()) throw PlexHttpException(0, "Library not found.")
        val query = PlexQuery()
        if (refresh) query.set("force", "1")
        query.set("X-Plex-Token", server.accessToken)
        transport.get("${base(server).trimEnd('/')}/library/sections/${enc(sectionId)}/refresh?$query", headers(server), 20000)
        clearCaches()
        return ok
    }

    /** `POST /item/{key}/refresh`. */
    fun refreshItem(rawKey: String, serverId: String?): JSONObject {
        val key = digits(URLDecoder.decode(rawKey.replace("+", "%2B"), "UTF-8").replace(Regex("^\\d+::"), ""))
        if (key.isEmpty()) throw PlexHttpException(0, "Invalid title.")
        val server = items.resolveServer(serverId, key) ?: noServer()
        sender.send("PUT", tokenUrl(server, "/library/metadata/${enc(key)}/refresh"), headers(server), 20000)
        clearCaches()
        return ok
    }

    /** Deletes a title from the Plex library (the web's `DELETE /item/:key`): Plex removes the metadata and, when the server allows it, the files. */
    fun deleteItem(rawKey: String, serverId: String?): JSONObject {
        val key = digits(URLDecoder.decode(rawKey.replace("+", "%2B"), "UTF-8").replace(Regex("^\\d+::"), ""))
        if (key.isEmpty()) throw PlexHttpException(0, "Invalid title.")
        val server = items.resolveServer(serverId, key) ?: noServer()
        sender.send("DELETE", tokenUrl(server, "/library/metadata/${enc(key)}"), headers(server), 20000)
        clearCaches()
        return ok
    }

    // ---- collections ----

    private fun collectionItemUri(server: PlexServer, ratingKey: String) =
        "server://${server.id}/com.plexapp.plugins.library/library/metadata/${enc(ratingKey)}"

    private class CollectionMeta(val meta: JSONObject, val section: String)
    private fun readCollectionMeta(server: PlexServer, ratingKey: String): CollectionMeta {
        val data = try { client.pms("/library/metadata/${enc(ratingKey)}", server, 15000) } catch (_: Exception) { null }
        val meta = Js.list(PlexClient.containerOf(data).opt("Metadata")).firstOrNull() ?: JSONObject()
        return CollectionMeta(meta, digits(meta.opt("librarySectionID")))
    }

    /** `GET /collection-targets`: the hand-made collections a title could be added to. */
    fun collectionTargets(ratingKey: String, serverId: String?): JSONObject {
        val key = ratingKey.trim()
        val server = items.resolveServer(serverId, key)
        if (server == null || key.isEmpty()) return JSONObject().put("items", JSONArray())
        val (meta, section) = readCollectionMeta(server, key).let { it.meta to it.section }
        if (section.isEmpty()) return JSONObject().put("items", JSONArray())
        val inside = Js.list(meta.opt("Collection")).map { Js.str(it.opt("tag")).trim().lowercase() }.toSet()
        val listed = try { client.pms("/library/sections/${enc(section)}/collections?X-Plex-Container-Size=300", server, 15000) } catch (_: Exception) { null }
        val collator = Collator.getInstance(Locale.ENGLISH).apply { strength = Collator.PRIMARY }
        val rows = Js.list(PlexClient.containerOf(listed).opt("Metadata"))
            .filter { Js.truthy(it.opt("ratingKey")) && Js.str(it.opt("smart")) != "1" }
            .map { row ->
                JSONObject().put("ratingKey", Js.str(row.opt("ratingKey"))).put("title", Js.str(row.opt("title")))
                    .put("hasItem", Js.str(row.opt("title")).trim().lowercase() in inside)
            }
            .sortedWith { a, b -> collator.compare(a.getString("title"), b.getString("title")) }
        return JSONObject().put("items", JSONArray(rows))
    }

    /** `POST /collections`: a new collection holding the title. */
    fun createCollection(body: JSONObject): JSONObject {
        val title = Js.str(body.opt("title")).trim()
        val ratingKey = Js.str(body.opt("ratingKey")).trim()
        val server = items.resolveServer(Js.str(body.opt("serverId")), ratingKey)
        if (server == null || title.isEmpty() || ratingKey.isEmpty()) throw PlexHttpException(0, "Missing collection details")
        val (meta, section) = readCollectionMeta(server, ratingKey).let { it.meta to it.section }
        val typeId = when (Js.str(meta.opt("type"))) { "show" -> 2; "movie" -> 1; else -> 0 }
        if (section.isEmpty() || typeId == 0) throw PlexHttpException(0, "This title cannot go in a collection")
        val params = PlexQuery()
        params.set("type", typeId.toString())
        params.set("title", title)
        params.set("smart", "0")
        params.set("sectionId", section)
        params.set("uri", collectionItemUri(server, ratingKey))
        sender.send("POST", tokenUrl(server, "/library/collections?$params"), headers(server) + ("Accept" to "application/json"), 20000)
        clearCaches()
        return ok.put("title", title)
    }

    /** `POST /collections/{key}/items`. */
    fun addToCollection(rawCollectionKey: String, body: JSONObject): JSONObject {
        val collectionKey = digits(URLDecoder.decode(rawCollectionKey.replace("+", "%2B"), "UTF-8"))
        val ratingKey = Js.str(body.opt("ratingKey")).trim()
        val server = items.resolveServer(Js.str(body.opt("serverId")), ratingKey)
        if (server == null || collectionKey.isEmpty() || ratingKey.isEmpty()) throw PlexHttpException(0, "Missing collection details")
        val params = PlexQuery()
        params.set("uri", collectionItemUri(server, ratingKey))
        sender.send("PUT", tokenUrl(server, "/library/collections/$collectionKey/items?$params"), headers(server) + ("Accept" to "application/json"), 20000)
        clearCaches()
        return ok
    }

    // ---- watchlist ----

    private val plexGuid = Regex("^plex://(?:movie|show|season|episode)/([a-f0-9]+)", RegexOption.IGNORE_CASE)

    /** `POST|PUT|DELETE /watchlist`: add or remove a title on the Plex Discover Watchlist. */
    fun watchlistChange(method: String, body: JSONObject, query: Map<String, String>): JSONObject {
        val action = if (method.uppercase() == "DELETE" || Js.truthy(body.opt("remove"))) "removeFromWatchlist" else "addToWatchlist"
        var guid = Js.str(Js.first(body.opt("guid"), query["guid"]) ?: "")
        val discoverKey = Js.str(body.opt("discoverRatingKey")).trim()
        val libraryKey = Js.str(Js.first(body.opt("ratingKey"), query["ratingKey"]) ?: "").trim()
        var fromGuid = plexGuid.find(guid)
        var ratingKey = discoverKey.ifEmpty { fromGuid?.groupValues?.get(1) ?: "" }
        if (ratingKey.isEmpty() && fromGuid == null && libraryKey.isNotEmpty()) {
            val server = items.resolveServer(Js.str(Js.first(query["server"], body.opt("serverId")) ?: ""), libraryKey)
            if (server != null) {
                val meta = try { items.metadata(libraryKey, server) } catch (_: Exception) { null }
                val type = Js.str(meta?.opt("type")).lowercase()
                val preferred = if (type == "episode" || type == "season") Js.str(Js.first(meta?.opt("grandparentGuid"), meta?.opt("parentGuid"), meta?.opt("guid")) ?: "")
                else Js.str(meta?.opt("guid"))
                if (preferred.isNotEmpty()) guid = preferred
                fromGuid = plexGuid.find(guid)
                ratingKey = fromGuid?.groupValues?.get(1) ?: ""
            }
        }
        if (ratingKey.isEmpty() && guid.isEmpty()) throw PlexHttpException(0, "Missing watchlist id")
        val token = accountToken().trim()
        if (token.isEmpty()) throw PlexHttpException(0, "Not signed in to Plex")
        val params = PlexQuery()
        if (ratingKey.isNotEmpty()) params.set("ratingKey", ratingKey)
        if (guid.isNotEmpty()) params.set("guid", guid)
        val url = ItemService.withPlexQuery("${ActivityPages.DISCOVER_BASE}/actions/$action?$params", token, state.clientId())
        sender.send("PUT", url, PlexHeaders.build(state.clientId(), token), 20000)
        if (libraryKey.isNotEmpty()) ItemStore.publish(ItemStore.keyOf(libraryKey), UserStatePatch(watchlisted = action == "addToWatchlist"))
        return ok
    }
}

/** Told after every mark watched / unwatched has been written to Plex (the app uses it to update Continue Watching at once). */
object WatchedHook {
    @Volatile var listener: ((String, Boolean) -> Unit)? = null
}
