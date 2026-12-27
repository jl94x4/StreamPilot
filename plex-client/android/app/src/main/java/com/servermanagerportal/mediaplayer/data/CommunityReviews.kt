package com.servermanagerportal.mediaplayer.data

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

/**
 * The "Ratings & Reviews" shelf of a movie / show page: what people wrote about the title on Plex's community service
 * (`metadataReviewsV2`, keyed by the title's Plex id, the last part of its `plex://movie/<id>` guid).
 *
 * Plex scores run 0 to 10 and are shown out of five (8 reads 4.0), as Plex itself shows them.
 */
object CommunityReviews {
    class Review(val id: String, val user: String, val avatar: String, val score: Double, val text: String, val date: String, val hearts: Int)

    private const val API = "https://community.plex.tv/api"
    private const val HOLD_MS = 10 * 60_000L
    private val held = ConcurrentHashMap<String, Pair<Long, List<Review>>>()

    /** The id Plex's community service knows a title by, from its guid (`plex://movie/5d77...`); empty when there is none. */
    fun metadataId(guid: String): String = guid.substringAfterLast('/').takeIf { Regex("^[0-9a-f]{24}$").matches(it) }.orEmpty()

    fun query(id: String, count: Int = 12): String {
        val q = JSONObject.quote(id)
        val user = "userV2 { username displayName avatar }"
        return "{ metadataReviewsV2(first:$count, metadata:{id:$q}, type:RECENT) { nodes { " +
            "... on ActivityReview { id date reviewRating: rating message reactionsCount $user } " +
            "... on ActivityWatchReview { id date reviewRating: rating message reactionsCount $user } } } }"
    }

    private fun JSONObject.text(k: String) = if (isNull(k)) "" else optString(k)

    fun parse(reply: JSONObject): List<Review> {
        val nodes = reply.optJSONObject("data")?.optJSONObject("metadataReviewsV2")?.optJSONArray("nodes") ?: return emptyList()
        return (0 until nodes.length()).mapNotNull { nodes.optJSONObject(it) }.mapNotNull { n ->
            val text = n.text("message").trim()
            if (n.text("id").isEmpty() || text.isEmpty()) return@mapNotNull null
            val user = n.optJSONObject("userV2")
            Review(
                n.text("id"), user?.text("displayName")?.ifEmpty { user.text("username") }.orEmpty().ifEmpty { "Plex user" },
                PlexProfile.sharpAvatar(user?.text("avatar").orEmpty()), n.optDouble("reviewRating", 0.0), text, n.text("date"), n.optInt("reactionsCount"),
            )
        }
    }

    /** The reviews of [guid]'s title, held ten minutes. Blocking: call from a worker thread. Empty on any failure. */
    fun fetch(guid: String, clientId: String, token: String): List<Review> {
        val id = metadataId(guid)
        if (id.isEmpty() || token.isEmpty()) return emptyList()
        held[id]?.let { if (System.currentTimeMillis() - it.first < HOLD_MS) return it.second }
        val list = try {
            val c = URL(API).openConnection() as HttpURLConnection
            try {
                c.connectTimeout = 4_000; c.readTimeout = 4_000; c.useCaches = false
                PlexHeaders.build(clientId, token).forEach { (k, v) -> c.setRequestProperty(k, v) }
                c.requestMethod = "POST"; c.doOutput = true
                c.setRequestProperty("content-type", "application/json")
                c.outputStream.use { it.write(JSONObject().put("query", query(id)).toString().toByteArray()) }
                parse(JSONObject(c.inputStream.bufferedReader().use { it.readText() }))
            } finally { c.disconnect() }
        } catch (_: Exception) { return emptyList() }
        held[id] = Pair(System.currentTimeMillis(), list)
        return list
    }

    /** 8 reads 4.0 (a half-star is the smallest step). */
    fun stars(score: Double): String = String.format(java.util.Locale.US, "%.1f", (score / 2.0).coerceIn(0.0, 5.0))

    /** Red for a poor score, amber in the middle, green for a good one: the shelf's own touch on Plex's plain gold. */
    fun tone(score: Double): String = when {
        score < 5.0 -> "#E5484D"
        score < 7.0 -> "#F5A524"
        else -> "#46C37B"
    }

    /** "3h ago", "1d ago", "2mo ago". */
    fun ago(iso: String, now: Long = System.currentTimeMillis()): String {
        val then = try { java.time.Instant.parse(iso).toEpochMilli() } catch (_: Exception) { return "" }
        val s = Math.max(0L, (now - then) / 1000)
        return when {
            s < 3600 -> "${Math.max(1, s / 60)}m ago"
            s < 86400 -> "${s / 3600}h ago"
            s < 86400L * 30 -> "${s / 86400}d ago"
            s < 86400L * 365 -> "${s / (86400L * 30)}mo ago"
            else -> "${s / (86400L * 365)}y ago"
        }
    }

    /** The page's shelf for [reviews]: {title, kind:"review", cards:[{key, name, img, when, score, tone, text, hearts}]}, or null when there are none. */
    fun rail(reviews: List<Review>, title: String): JSONObject? {
        if (reviews.isEmpty()) return null
        val cards = JSONArray()
        reviews.forEach { r ->
            cards.put(JSONObject().put("key", r.id).put("name", r.user).put("img", r.avatar).put("when", ago(r.date)).put("score", stars(r.score))
                .put("tone", tone(r.score)).put("text", r.text).put("hearts", r.hearts))
        }
        return JSONObject().put("title", title).put("kind", "review").put("cards", cards)
    }
}
