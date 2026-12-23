package com.servermanagerportal.mediaplayer.data

import org.json.JSONArray
import org.json.JSONObject

/**
 * The signed-in profile as Plex's own profile page shows it: name and picture, followers, how much was watched, the latest
 * watch history, the ratings and reviews, the watchlist and who is followed. It comes from Plex's community service (the one the Plex apps use).
 */
object PlexProfile {
    class Title(
        val id: String, val type: String, val name: String, val season: Int, val episode: Int,
        var picture: String, val poster: String, val year: Int = 0,
    ) {
        /** A show's season count, filled in after the page is up. */
        var seasons = 0
        /** The line under the name: "S3 • E2" for an episode, "Season 3" for a season. */
        val detail: String get() = when (type) {
            "episode" -> "S$season • E$episode"
            "season" -> "Season $episode"
            else -> ""
        }
        val guid: String get() = "plex://$type/$id"
    }

    class Person(val name: String, val username: String, val avatar: String)

    class Review(val title: Title, val stars: Float, val date: String, val text: String)

    class Page(
        val name: String, val username: String, val avatar: String, val joined: String,
        val followers: Int?, val following: Int?, val movies: String, val shows: String, val episodes: String,
        val history: List<Title>, val reviews: List<Review>, val watchlist: List<Title>, val follows: List<Person>,
    )

    private const val ITEM = "metadataItem { id type title index parent { title index } grandparent { title } images { coverArt coverPoster thumbnail } year }"

    fun query(uuid: String): String {
        val id = JSONObject.quote(uuid)
        return "{ userV2(user:{id:$id}) { ... on User { followersCount followingCount watchStats { movieAmount movieSuffix showAmount showSuffix episodeAmount episodeSuffix } } } " +
            "user(id:$id) { username displayName avatar createdAt watchHistory(first:20) { nodes { $ITEM } } watchlist(first:30) { nodes { id type title year images { coverPoster thumbnail } } } following(first:50) { nodes { username displayName avatar } } reviews(first:20) { nodes { " +
            "... on ActivityRating { date rating $ITEM } ... on ActivityWatchRating { date rating $ITEM } " +
            "... on ActivityReview { date reviewRating: rating message $ITEM } ... on ActivityWatchReview { date reviewRating: rating message $ITEM } } } } }"
    }

    /** JSON null and a missing field both read as empty. */
    private fun JSONObject.text(k: String) = if (isNull(k)) "" else optString(k)

    private fun nodes(o: JSONObject?, k: String): List<JSONObject> {
        val a = o?.optJSONObject(k)?.optJSONArray("nodes") ?: return emptyList()
        return (0 until a.length()).mapNotNull { a.optJSONObject(it) }
    }

    fun title(m: JSONObject?): Title? {
        if (m == null || m.text("id").isEmpty()) return null
        val type = m.text("type").lowercase()
        val images = m.optJSONObject("images") ?: JSONObject()
        val show = m.optJSONObject("grandparent")?.text("title").orEmpty().ifEmpty { if (type == "season") m.optJSONObject("parent")?.text("title").orEmpty() else "" }
        val poster = images.text("coverPoster").ifEmpty { images.text("thumbnail") }
        return Title(
            m.text("id"), type, show.ifEmpty { m.text("title") },
            m.optJSONObject("parent")?.optInt("index") ?: 0, m.optInt("index"),
            images.text("coverArt").ifEmpty { images.text("thumbnail").ifEmpty { poster } }, poster, m.optInt("year"),
        )
    }

    /** null when the reply holds no profile (a managed profile without a Plex account, or the service refused). */
    fun parse(reply: JSONObject): Page? {
        val data = reply.optJSONObject("data") ?: return null
        val user = data.optJSONObject("user") ?: return null
        val v2 = data.optJSONObject("userV2")
        val stats = v2?.optJSONObject("watchStats")
        fun amount(k: String) = stats?.text("${k}Amount").orEmpty().let { if (it.isEmpty()) "" else it + stats!!.text("${k}Suffix") }
        fun count(k: String) = if (v2 == null || v2.isNull(k)) null else v2.optInt(k)
        return Page(
            user.text("displayName").ifEmpty { user.text("username") }, user.text("username"), user.text("avatar"), user.text("createdAt").take(4),
            count("followersCount"), count("followingCount"), amount("movie"), amount("show"), amount("episode"),
            nodes(user, "watchHistory").mapNotNull { title(it.optJSONObject("metadataItem")) },
            nodes(user, "reviews").mapNotNull { n ->
                val t = title(n.optJSONObject("metadataItem")) ?: return@mapNotNull null
                val score = n.optDouble("reviewRating", n.optDouble("rating", 0.0))
                Review(t, (score / 2.0).toFloat().coerceIn(0f, 5f), n.text("date").take(10), n.text("message"))
            },
            nodes(user, "watchlist").mapNotNull { title(it) },
            nodes(user, "following").map { Person(it.text("displayName").ifEmpty { it.text("username") }, it.text("username"), it.text("avatar")) },
        )
    }

    /** How many seasons each show in the provider's reply has, by id. */
    fun seasons(reply: JSONObject): Map<String, Int> {
        val rows = reply.optJSONObject("MediaContainer")?.optJSONArray("Metadata") ?: return emptyMap()
        return (0 until rows.length()).mapNotNull { rows.optJSONObject(it) }.filter { it.text("type") == "show" && it.optInt("childCount") > 0 }
            .associate { it.text("ratingKey") to it.optInt("childCount") }
    }

    /** Plex hands out account pictures 80 pixels wide (the letter ones blur badly) unless a size is asked for. */
    @JvmStatic fun sharpAvatar(url: String): String =
        if (!AVATAR.containsMatchIn(url)) url else url + (if ('?' in url) "&" else "?") + "s=512"

    private val AVATAR = Regex("""^https://(api\.)?plex\.tv/users/[^/?]+/avatar""")

    /** The provider's own picture for each episode (its still), by id: the community service only gives the poster. */
    fun stills(reply: JSONObject): Map<String, String> {
        val rows: JSONArray = reply.optJSONObject("MediaContainer")?.optJSONArray("Metadata") ?: return emptyMap()
        val out = HashMap<String, String>()
        for (i in 0 until rows.length()) {
            val r = rows.optJSONObject(i) ?: continue
            val art = if (r.text("type") == "episode") r.text("thumb") else r.text("art")
            if (art.startsWith("http")) out[r.text("ratingKey")] = art
        }
        return out
    }
}
