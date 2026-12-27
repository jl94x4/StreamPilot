package com.servermanagerportal.mediaplayer.data

import org.json.JSONArray
import org.json.JSONObject

/**
 * One review on a page of its own (opened from the Ratings & Reviews shelf): on the left the title's 16:9 cover art with its clear logo,
 * facts and description; on the right the review itself, with its reviewer, stars and hearts. Drawn by the shared native page container.
 *
 * card: {key, name, img, when, score ("4.0"), tone ("#RRGGBB"), text, hearts}; title: {title, logo, backdrop, facts, summary}.
 */
object ReviewPage {
    private const val MUTED = "#B3FFFFFF"
    private const val SOFT = "#8CFFFFFF"
    private const val LEFT_W = 330.0

    private fun text(t: String, size: Double, weight: Int, color: String, line: Double, top: Double = 0.0, maxLines: Int = 0, align: String = "", shadow: Boolean = false) =
        JSONObject().put("type", "text").put("text", t).put("size", size).put("weight", weight).put("color", color).put("line", line).put("top", top)
            .apply { if (maxLines > 0) put("maxLines", maxLines); if (align.isNotEmpty()) put("align", align); if (shadow) put("shadow", true) }

    private fun arr(vararg o: JSONObject) = JSONArray().also { a -> o.forEach { a.put(it) } }
    private fun stack(vararg o: JSONObject) = JSONObject().put("type", "stack").put("gap", 0).put("children", arr(*o))

    /** "★★★★☆" for a score of "4.0" (half stars round up). */
    fun starRow(score: String): String {
        val n = Math.round(score.toDoubleOrNull() ?: 0.0).toInt().coerceIn(0, 5)
        return "★".repeat(n) + "☆".repeat(5 - n)
    }

    fun page(card: JSONObject, title: JSONObject, accent: String, ex: JSONObject): JSONObject {
        val tone = card.optString("tone", "#F5A524")
        val hearts = card.optInt("hearts")
        val left = ArrayList<JSONObject>()
        // the 16:9 cover art, in the poster corners the user chose; the page's own backdrop stands in when there is no cover
        val art = title.optString("cover").ifEmpty { title.optString("backdrop") }
        if (art.isNotEmpty()) left.add(JSONObject().put("type", "box").put("pad", 0.0).put("radius", 6.0).put("homeRadius", true).put("border", 1.6).put("borderColor", "#D9FFFFFF").put("children", arr(
            JSONObject().put("type", "image").put("url", art).put("iw", LEFT_W).put("ih", LEFT_W * 9 / 16).put("radius", 6.0).put("homeRadius", true).put("fit", "cover"))))
        val logo = title.optString("logo")
        if (logo.isNotEmpty()) left.add(JSONObject().put("type", "image").put("url", logo).put("iw", LEFT_W).put("ih", 64.0).put("radius", 0.0).put("fit", "contain").put("top", 16.0))
        else left.add(text(title.optString("title"), 20.0, 800, "#FFFFFFFF", 24.0, top = 14.0, maxLines = 2, shadow = true))
        ItemPage().chipsBlock(ex, 8.0)?.let { left.add(it) }
        title.optString("summary").takeIf { it.isNotEmpty() }?.let { left.add(text(it, 10.2, 400, "#C7FFFFFF", 13.4, top = 7.0, maxLines = 4, shadow = true)) }
        // the title's own buttons (watchlist, watched ...), each opening to its name when the remote is on it, then "Go to Movie"
        ItemPage().actionRow(ex, 14.0)?.let { left.add(it) }

        val who = stack(
            text(card.optString("name") + " " + title.optString("verb", "reviewed"), 13.0, 700, "#FFFFFFFF", 16.0, maxLines = 1),
            text(title.optString("title"), 10.4, 500, MUTED, 13.0, top = 1.0, maxLines = 1),
            text(card.optString("when"), 8.8, 500, SOFT, 11.0, top = 1.0, maxLines = 1))
        val head = JSONObject().put("type", "row").put("widths", JSONArray().put(34.0).put(0.0)).put("gap", 9.0).put("vcenter", true).put("children", arr(
            JSONObject().put("type", "image").put("url", card.optString("img")).put("iw", 34.0).put("ih", 34.0).put("radius", 0.0).put("circle", true).put("align", "center"), who))
        val rated = card.optString("score").isNotEmpty()
        val score = JSONObject().put("type", "row").put("widths", JSONArray().put(0.0).put(-2.0).put(0.0)).put("gap", 8.0).put("vcenter", true).put("top", 14.0).put("children", arr(
            JSONObject().put("type", "spacer").put("h", 1.0),
            text(starRow(card.optString("score")) + "  " + card.optString("score"), 16.0, 700, tone, 20.0, maxLines = 1, align = "center"),
            JSONObject().put("type", "spacer").put("h", 1.0)))
        val body = arrayListOf(head)
        if (rated) body.add(score)
        // a discussion has a title of its own over what its author wrote
        card.optString("heading").takeIf { it.isNotEmpty() }?.let { body.add(text(it, 14.0, 700, "#FFFFFFFF", 18.0, top = 12.0)) }
        if (card.optString("text").isNotEmpty()) body.add(text(card.optString("text"), 11.6, 400, "#FFFFFFFF", 15.6, top = 10.0))
        if (hearts > 0) body.add(text("♥ $hearts", 10.4, 700, "#FFFF5C7A", 13.0, top = 12.0, align = "right"))
        val right = JSONObject().put("type", "box").put("radius", 10.0).put("pad", 14.0).put("fill", "#D9000000").put("border", 0.5).put("borderColor", "#26FFFFFF").put("children", arr(*body.toTypedArray()))

        // the comments under it, or a quiet note when there are none
        val comments = ArrayList<JSONObject>()
        comments.add(right)
        comments.add(text(title.optString("commentsTitle", "Comments"), 13.0, 700, "#FFFFFFFF", 16.0, top = 16.0, shadow = true))
        val list = card.optJSONArray("comments")
        if (list == null || list.length() == 0) comments.add(text(title.optString("commentsQuiet", "It's looking a little quiet here…"), 10.4, 500, MUTED, 14.0, top = 10.0, align = "center", shadow = true))
        else for (i in 0 until list.length()) {
            val c = list.optJSONObject(i) ?: continue
            val h = c.optInt("hearts")
            val meta = stack(text(c.optString("name"), 9.8, 600, "#FFFFFFFF", 12.0, maxLines = 1),
                text(c.optString("when") + if (h > 0) "  ♥ $h" else "", 8.2, 500, SOFT, 10.0, top = 0.5, maxLines = 1))
            val who2 = JSONObject().put("type", "row").put("widths", JSONArray().put(22.0).put(0.0)).put("gap", 7.0).put("vcenter", true).put("children", arr(
                JSONObject().put("type", "image").put("url", c.optString("img")).put("iw", 22.0).put("ih", 22.0).put("radius", 0.0).put("circle", true).put("align", "center"), meta))
            comments.add(JSONObject().put("type", "box").put("radius", 8.0).put("pad", 9.0).put("top", 7.0).put("fill", "#B3000000").put("children", arr(who2, text(c.optString("text"), 10.6, 400, "#F2FFFFFF", 14.2, top = 6.0))))
        }
        val row = JSONObject().put("type", "row").put("widths", JSONArray().put(LEFT_W).put(0.0)).put("gap", 28.0).put("vcenter", false).put("top", 0.0)
            .put("children", arr(JSONObject().put("type", "stack").put("gap", 0).put("children", JSONArray(left)), JSONObject().put("type", "stack").put("gap", 0).put("children", JSONArray(comments))))
        return JSONObject().put("vw", BrowseLayout.TV_VW).put("padL", 61.0).put("padT", 0.0).put("padR", 27.0).put("bottomPad", 60.0).put("gap", 0)
            .put("accent", accent).put("reset", true).put("focus", ex.optString("focusKey").ifEmpty { title.optString("focus") })
            .put("blocks", arr(JSONObject().put("type", "spacer").put("h", 26.0), row))
    }
}
