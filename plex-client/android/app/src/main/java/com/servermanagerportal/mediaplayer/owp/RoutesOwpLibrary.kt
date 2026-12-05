package com.servermanagerportal.mediaplayer.owp

import com.servermanagerportal.mediaplayer.data.PlexRoutes
import org.json.JSONObject
import java.net.URLEncoder

/** [OwpLibrary] over the app's own Plex routes (the same ones the screens use). Blocking: call it off the main thread. */
class RoutesOwpLibrary(private val routes: PlexRoutes) : OwpLibrary {
    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    override fun resolveLocal(guids: List<String>, tmdbId: Long?, year: Int?, title: String?, mediaType: String): JSONObject? {
        val q = ArrayList<String>()
        if (guids.isNotEmpty()) q.add("guids=" + enc(guids.joinToString(",")))
        if (tmdbId != null && tmdbId > 0) q.add("tmdbId=$tmdbId")
        if (year != null && year > 0) q.add("year=$year")
        if (!title.isNullOrEmpty()) q.add("title=" + enc(title))
        q.add("type=" + enc(mediaType))
        val answer = routes.handle("/api/media-player/watch-together/resolve", "GET", q.joinToString("&"), JSONObject(), setOf("all"))
        return answer?.optJSONObject("item")
    }

    override fun page(ratingKey: String, serverId: String?, core: Boolean): JSONObject {
        val q = ArrayList<String>()
        if (core) q.add("core=1")
        if (!serverId.isNullOrEmpty()) q.add("server=" + enc(serverId))
        return routes.handle("/api/media-player/item/" + enc(ratingKey), "GET", q.joinToString("&"), JSONObject(), setOf("all"))
            ?: throw IllegalStateException("no page for $ratingKey")
    }
}
