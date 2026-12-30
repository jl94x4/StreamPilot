package com.servermanagerportal.mediaplayer.sptv

import org.json.JSONArray
import org.json.JSONObject

/** What the Live TV box shows about a programme besides its name: the synopsis, age rating, genres and cast. All from the owner's own Plex. */
class Details(val summary: String = "", val rating: String = "", val genres: List<String> = emptyList(), val cast: List<String> = emptyList()) {
    fun json(): JSONObject = JSONObject().put("s", summary).put("r", rating).put("g", JSONArray(genres)).put("c", JSONArray(cast))

    companion object {
        fun from(o: JSONObject): Details {
            fun list(k: String) = o.optJSONArray(k)?.let { a -> (0 until a.length()).map { a.optString(it) }.filter { it.isNotEmpty() } } ?: emptyList()
            return Details(o.optString("s"), o.optString("r"), list("g"), list("c"))
        }

        private fun metadata(data: JSONObject?): JSONObject? = (data?.optJSONObject("MediaContainer") ?: data)?.optJSONArray("Metadata")?.optJSONObject(0)

        private fun tags(m: JSONObject, key: String, tag: String = "tag", max: Int): List<String> =
            m.optJSONArray(key)?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it)?.optString(tag)?.takeIf { s -> s.isNotEmpty() } }.take(max) } ?: emptyList()

        /** Reads a film's or episode's own metadata. [showKey] is the show an episode belongs to, whose genres and cast it borrows. */
        fun parse(data: JSONObject?): Pair<Details, String>? {
            val m = metadata(data) ?: return null
            val d = Details(m.optString("summary"), m.optString("contentRating").replace(Regex("^[a-z]{2}/", RegexOption.IGNORE_CASE), "").trim(), tags(m, "Genre", max = 2), tags(m, "Role", max = 3))
            return d to m.optString("grandparentRatingKey")
        }
    }
}

/** Finds and remembers [Details] for the programmes in the guide, a few at a time. Needs a server answer only for what is not saved yet. */
class SptvDetails(private val api: SptvPlexApi, private val blobs: SptvBlobs, private val scope: String, private val pause: () -> Unit = { Thread.sleep(120) }) {
    private fun name(serverId: String, key: String) = "$scope:detail:$serverId:$key"

    fun cached(serverId: String, key: String): Details? = try { blobs.read(name(serverId, key))?.let { Details.from(JSONObject(it)) } } catch (_: Exception) { null }

    /** Fetches what is missing for up to [max] of [wanted] (server id, rating key). Returns how many were fetched. */
    fun fill(wanted: List<Pair<String, String>>, max: Int = 16): Int {
        var got = 0
        for ((server, key) in wanted.distinct()) {
            if (got >= max) break
            if (cached(server, key) != null) continue
            if (got > 0) pause()
            val (own, showKey) = Details.parse(api.get(server, "/library/metadata/$key")) ?: continue
            var d = own
            if (showKey.isNotEmpty()) {
                // an episode: the show gives the genres and cast (and the synopsis when the episode has none)
                val show = cached(server, "show-$showKey") ?: Details.parse(api.get(server, "/library/metadata/$showKey"))?.first?.also { blobs.write(name(server, "show-$showKey"), it.json().toString()) }
                if (show != null) d = Details(own.summary.ifEmpty { show.summary }, own.rating.ifEmpty { show.rating }, show.genres, show.cast)
            }
            blobs.write(name(server, key), d.json().toString())
            got++
        }
        return got
    }
}
