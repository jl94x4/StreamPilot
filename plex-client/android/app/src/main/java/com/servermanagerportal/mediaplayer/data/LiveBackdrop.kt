package com.servermanagerportal.mediaplayer.data

import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap

/**
 * `GET /livetv/backdrop`: a wide picture for a title that is on now. Plex Discover first (the signed-in account, no
 * keys), then the user's Portal. The optional TMDB-key step stays in the web layer, so a title neither source knows
 * answers null here ("not handled") and the JS carries on. Found pictures are remembered for the life of the process.
 */
class LiveBackdrop(
    private val transport: PlexTransport,
    private val clientId: () -> String,
    private val accountToken: () -> String,
    private val portal: PortalClient,
) {
    companion object {
        const val TMDB_BASE = "https://image.tmdb.org/t/p/w1280"
        private const val DISCOVER = "https://discover.provider.plex.tv"
        private val found = ConcurrentHashMap<String, String>()
        fun clearCaches() = found.clear()
    }

    private fun form(s: String) = URLEncoder.encode(s, "UTF-8")

    /** `collectDiscoverMetadata`: every object with a string title and type, a few levels down. */
    private fun collect(node: Any?, out: MutableList<JSONObject> = ArrayList(), depth: Int = 0): MutableList<JSONObject> {
        if (node == null || depth > 6) return out
        if (node is JSONArray) { for (i in 0 until node.length()) collect(node.opt(i), out, depth + 1); return out }
        if (node !is JSONObject) return out
        if (node.opt("title") is String && node.opt("type") is String) out.add(node)
        for (k in node.keys()) node.opt(k).let { if (it is JSONObject || it is JSONArray) collect(it, out, depth + 1) }
        return out
    }

    /** TMDB "original" images are several MB; 1280 wide is enough. */
    private fun sized(url: String) = url.replace("/t/p/original/", "/t/p/w1280/")

    private fun discover(title: String, show: Boolean, year: String): String? {
        val token = accountToken()
        if (token.isEmpty()) return null
        val params = listOf("query" to title, "limit" to "10", "searchTypes" to if (show) "tv" else "movies", "searchProviders" to "discover", "includeMetadata" to "1")
            .joinToString("&") { "${form(it.first)}=${form(it.second)}" }
        val data = try {
            transport.get(ItemService.withPlexQuery("$DISCOVER/library/search?$params", token, clientId()), PlexHeaders.build(clientId(), token), 15000)?.let { JSONObject(it) }
        } catch (_: Exception) { null } ?: return null
        val wantedType = if (show) "show" else "movie"
        val wanted = title.trim().lowercase()
        val rows = collect(data).filter { Js.str(it.opt("type")) == wantedType && Regex("^https?://").containsMatchIn(Js.str(it.opt("art"))) }
        val sameTitle = rows.filter { Js.str(it.opt("title")).trim().lowercase() == wanted }
        val sameYear = sameTitle.filter { !Regex("^[0-9]{4}$").matches(year) || Js.str(it.opt("year")) == year }
        val pick = sameYear.firstOrNull() ?: sameTitle.firstOrNull() ?: rows.firstOrNull()
        return pick?.let { sized(Js.str(it.opt("art"))) }
    }

    /** `pickTmdbBackdrop`: the best row with a backdrop: same name and type, same name, same type. */
    fun pickTmdbBackdrop(results: Any?, title: String, mediaType: String): String? {
        val rows = (results as? JSONArray)?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } } ?: emptyList()
        val wanted = title.trim().lowercase()
        fun nameOf(r: JSONObject) = Js.str(Js.first(r.opt("name"), r.opt("title"), r.opt("original_name"), r.opt("originalName")) ?: "").trim().lowercase()
        fun typeOf(r: JSONObject) = Js.str(Js.first(r.opt("media_type"), r.opt("mediaType")) ?: mediaType)
        fun backdropOf(r: JSONObject) = Js.str(Js.first(r.opt("backdrop_path"), r.opt("backdropPath")) ?: "").trim()
        val usable = rows.filter { backdropOf(it).isNotEmpty() && (typeOf(it) == "tv" || typeOf(it) == "movie") }
        val ordered = usable.filter { nameOf(it) == wanted && typeOf(it) == mediaType } + usable.filter { nameOf(it) == wanted } + usable.filter { typeOf(it) == mediaType }
        val path = ordered.firstOrNull()?.let { backdropOf(it) } ?: return null
        return TMDB_BASE + (if (path.startsWith("/")) "" else "/") + path
    }

    private fun lookup(title: String, show: Boolean, year: String): String? {
        discover(title, show, year)?.let { return it }
        return pickTmdbBackdrop(portal.search(title)?.opt("results"), title, if (show) "tv" else "movie")
    }

    /** The route's answer, or null when neither source has a picture (the web layer then tries its TMDB key). */
    fun backdrop(query: Map<String, String>): JSONObject? {
        val title = (query["title"] ?: "").trim()
        if (title.isEmpty()) return JSONObject().put("url", JSONObject.NULL)
        val show = query["show"] == "1"
        val key = "${if (show) "tv" else "movie"}:${title.lowercase()}"
        found[key]?.let { return JSONObject().put("url", it) }
        val url = try { lookup(title, show, (query["year"] ?: "").trim()) } catch (_: Exception) { null } ?: return null
        found[key] = url
        return JSONObject().put("url", url)
    }
}
