package com.servermanagerportal.mediaplayer.data

import org.json.JSONArray
import org.json.JSONObject

/**
 * The two detail rows laid out as the official Plex app has them: year (an episode keeps its date), length, genres, the
 * rating in a box, then "rating • resolution" on a chip; underneath, the age-advice pill and IMDb, Rotten Tomatoes, TMDB.
 */
object PlexRows {
    private fun text(v: Any?) = Js.str(v).let { if (it == "null") "" else it.trim() }

    /** The first two genres, "Comedy, Family". */
    fun genres(item: JSONObject): String {
        val a = item.optJSONArray("genres") ?: return ""
        return (0 until a.length()).map { text(a.opt(it)) }.filter { it.isNotEmpty() }.take(2).joinToString(", ")
    }

    /** The file's resolution ("1080P", "4K"): from the item's versions, or as remembered from an earlier visit. */
    fun resolution(item: JSONObject, mediaIndex: Int = 0): String {
        val v = item.optJSONArray("versions")
        val own = text(v?.optJSONObject(mediaIndex.coerceIn(0, maxOf(0, v.length() - 1)))?.opt("resolution"))
        return own.ifEmpty { text(item.opt("fileResolution")) }.uppercase()
    }

    /** "gb/PG" reads "PG" in the box. */
    fun boxed(rating: String) = rating.substringAfterLast('/')

    /** "gb/PG • 1080P", or "" when the file's resolution is not known. */
    fun ratingChip(rating: String, item: JSONObject, mediaIndex: Int = 0): String {
        val res = resolution(item, mediaIndex)
        return if (rating.isEmpty() || res.isEmpty()) "" else "$rating • $res"
    }

    /** IMDb, then Rotten Tomatoes, TMDB, TVDB. */
    fun order(pills: JSONArray, age: String = ""): JSONArray {
        val rank = listOf("age", "imdb", "rt", "rta", "tmdb", "tvdb")
        val out = JSONArray()
        if (age.isNotEmpty()) out.put(JSONObject().put("k", "age").put("s", age))
        (0 until pills.length()).mapNotNull { pills.optJSONObject(it) }.sortedBy { rank.indexOf(it.optString("k")) }.forEach { out.put(it) }
        return out
    }

    /** Rearranges a title page's chips and pills in place. [item] is the page's title, [focus] the episode it describes. */
    fun arrange(extras: JSONObject, item: JSONObject, focus: JSONObject = item, mediaIndex: Int = 0) {
        val chips = extras.optJSONArray("chips") ?: return
        val rating = text(focus.opt("contentRating")).ifEmpty { text(item.opt("contentRating")) }
        val year = if (text(focus.opt("type")) == "episode") "" else text(focus.opt("year"))
        val first = JSONArray()
        val last = ArrayList<JSONObject>()
        var age = ""
        for (i in 0 until chips.length()) {
            val c = chips.optJSONObject(i) ?: continue
            val label = c.optString("l")
            when (c.optString("i")) {
                "csm" -> age = label
                "star" -> {}
                "cal" -> first.put(JSONObject().put("l", if (year.isNotEmpty() && !c.optBoolean("a")) year else label).put("i", "").put("a", c.optBoolean("a")))
                "clock" -> first.put(JSONObject().put("l", label).put("i", "").put("a", false))
                else -> when {
                    label == rating -> {}
                    Regex("4K|HDR|DOLBY|DV", RegexOption.IGNORE_CASE).containsMatchIn(label) -> last.add(c)
                    else -> first.put(c)
                }
            }
        }
        fun add(label: String, icon: String = "") { if (label.isNotEmpty()) first.put(JSONObject().put("l", label).put("i", icon).put("a", false)) }
        add(genres(focus).ifEmpty { genres(item) })
        if (rating.isNotEmpty()) add(boxed(rating), "box")
        add(ratingChip(rating, focus, mediaIndex), "chip")
        last.forEach { first.put(it) }
        extras.put("chips", first).put("pills", order(extras.optJSONArray("pills") ?: JSONArray(), age))
    }
}
