package com.servermanagerportal.mediaplayer.data

import org.json.JSONArray
import org.json.JSONObject

/**
 * The TV movie page for the shared native page container (stage 1 of the Title page): backdrop, logo or title, meta line,
 * rating pills, synopsis, the action buttons, the technical pills and the cast / related rails. The page's own derivations
 * (chips, ratings, summary, buttons read from its action row, rails) come in as `extras`; the layout is worked out here.
 *
 * extras: {accent, backdrop, logo, title, premiere, tagline, chips:[{l,a}], pills:[{k,s}], summary,
 *          actions:[{key,label,primary}], tech:[label], rails:[{title,kind:"cast"|"poster",cards:[{key,img,title,sub,watched}]}], focusKey}
 * Keys: `act~<action key>`, `cast~<id>`, `rel~<ratingKey>`.
 */
class ItemPage {
    private val muted = "#B3FFFFFF"
    private val soft = "#8CFFFFFF"

    private fun rgba(rgb: String): String {
        val q = rgb.trim().split(Regex("[ ,]+")).mapNotNull { it.toIntOrNull() }
        val (r, g, b) = if (q.size >= 3) Triple(q[0], q[1], q[2]) else Triple(247, 198, 0)
        return String.format("#FF%02X%02X%02X", r, g, b)
    }

    private fun text(t: String, size: Double, weight: Int, color: String, line: Double, top: Double = 0.0, maxLines: Int = 0, align: String = "", spacing: Double = 0.0) =
        JSONObject().put("type", "text").put("text", t).put("size", size).put("weight", weight).put("color", color).put("line", line).put("top", top)
            .apply { if (maxLines > 0) put("maxLines", maxLines); if (align.isNotEmpty()) put("align", align); if (spacing != 0.0) put("spacing", spacing) }

    private fun arr(vararg o: JSONObject) = JSONArray().also { a -> o.forEach { a.put(it) } }
    private fun list(a: JSONArray?) = if (a == null) emptyList() else (0 until a.length()).mapNotNull { a.optJSONObject(it) }

    private fun heading(label: String, accent: String, top: Double) =
        JSONObject().put("type", "row").put("widths", JSONArray().put(9.0).put(0.0)).put("gap", 5.0).put("vcenter", true).put("top", top).put("children", arr(
            JSONObject().put("type", "icon").put("url", "play").put("iw", 9.0).put("ih", 9.0).put("color", accent),
            text(label, 12.5, 900, "#FFFFFFFF", 16.0)))

    fun page(extras: JSONObject): JSONObject {
        val accent = rgba(extras.optString("accent", "247 198 0"))
        val blocks = JSONArray()
        // hero: a gap so the identity sits low on the backdrop like the web page
        blocks.put(JSONObject().put("type", "spacer").put("h", 120.0))
        val logo = extras.optString("logo")
        val title = extras.optString("title")
        if (logo.isNotEmpty()) blocks.put(JSONObject().put("type", "image").put("url", logo).put("iw", 160.0).put("ih", 60.0).put("radius", 0.0).put("fit", "contain"))
        else blocks.put(text(title, 24.0, 900, "#FFFFFFFF", 28.0, maxLines = 2))
        val chips = list(extras.optJSONArray("chips")).map { it.optString("l") }.filter { it.isNotEmpty() }
        if (chips.isNotEmpty()) blocks.put(text(chips.joinToString("   ·   "), 8.5, 700, "#E6FFFFFF", 11.0, top = 8.0, maxLines = 1))
        val pills = list(extras.optJSONArray("pills"))
        if (pills.isNotEmpty()) {
            val names = mapOf("rt" to "RT", "rta" to "RT audience", "imdb" to "IMDb", "tmdb" to "TMDB", "tvdb" to "TVDB")
            blocks.put(text(pills.joinToString("     ") { (names[it.optString("k")] ?: it.optString("k")) + " " + it.optString("s") }, 8.5, 800, accent, 11.0, top = 5.0, maxLines = 1))
        }
        extras.optString("premiere").takeIf { it.isNotEmpty() }?.let { blocks.put(text(it, 8.0, 700, accent, 11.0, top = 5.0, maxLines = 1)) }
        extras.optString("tagline").takeIf { it.isNotEmpty() }?.let { blocks.put(text(it, 8.5, 500, muted, 11.5, top = 6.0, maxLines = 2)) }
        extras.optString("summary").takeIf { it.isNotEmpty() }?.let { blocks.put(text(it, 8.5, 400, "#E6FFFFFF", 12.0, top = 8.0, maxLines = 4)) }

        val actions = list(extras.optJSONArray("actions"))
        if (actions.isNotEmpty()) {
            val widths = JSONArray().also { w -> actions.forEach { a -> w.put(Math.min(150.0, 22.0 + a.optString("label").length * 5.2)) }; w.put(0.0) }
            blocks.put(JSONObject().put("type", "row").put("widths", widths).put("gap", 6.0).put("vcenter", true).put("top", 14.0).put("children", JSONArray().also { a ->
                actions.forEach { act ->
                    val primary = act.optBoolean("primary", false)
                    a.put(JSONObject().put("type", "box").put("key", "act~" + act.optString("key")).put("pad", 7.0).put("radius", 8.0)
                        .put("fill", if (primary) "#FFFFFFFF" else "#26FFFFFF")
                        .put("children", arr(text(act.optString("label"), 8.5, 800, if (primary) "#FF111111" else "#FFFFFFFF", 11.0, maxLines = 1, align = "center"))))
                }
                a.put(JSONObject().put("type", "spacer").put("h", 1.0))
            }))
        }
        val tech = extras.optJSONArray("tech")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty().filter { it.isNotEmpty() }
        if (tech.isNotEmpty()) blocks.put(text(tech.joinToString("   "), 7.5, 800, soft, 10.0, top = 8.0, maxLines = 1, spacing = 0.04))

        for (rail in list(extras.optJSONArray("rails"))) {
            val cards = list(rail.optJSONArray("cards"))
            if (cards.isEmpty()) continue
            val cast = rail.optString("kind") == "cast"
            blocks.put(heading(rail.optString("title"), accent, 20.0))
            val kids = JSONArray()
            for (c in cards) {
                val key = (if (cast) "cast~" else "rel~") + c.optString("key")
                val image = JSONObject().put("type", "image").put("url", c.optString("img")).put("iw", if (cast) 70.0 else 95.0).put("ih", if (cast) 70.0 else 142.5)
                    .put("radius", if (cast) 0.0 else 4.0).apply { if (cast) put("circle", true); if (!cast && c.optBoolean("watched", false)) put("badge", "tick") }
                val box = JSONObject().put("type", "box").put("key", key).put("radius", if (cast) 40.0 else 6.0).put("pad", 0.0).put("children", arr(image))
                val stack = arr(box, text(c.optString("title"), 7.9, 700, "#FFFFFFFF", 9.6, top = 4.0, maxLines = 2, align = if (cast) "center" else ""))
                if (c.optString("sub").isNotEmpty()) stack.put(text(c.optString("sub"), 6.5, 500, muted, 8.0, top = 1.5, maxLines = 1, align = if (cast) "center" else ""))
                kids.put(JSONObject().put("type", "stack").put("gap", 0).put("children", stack))
            }
            blocks.put(JSONObject().put("type", "hscroll").put("colW", if (cast) 80.0 else 95.0).put("gap", 10.5).put("top", 10.0).put("children", kids))
        }
        val out = JSONObject().put("vw", BrowseLayout.TV_VW).put("padL", 61.0).put("padT", 0.0).put("padR", 27.0).put("bottomPad", 60.0).put("gap", 0)
            .put("accent", accent).put("blocks", blocks).put("reset", true)
        extras.optString("backdrop").takeIf { it.isNotEmpty() }?.let { out.put("backdrop", JSONObject().put("url", it).put("h", 420.0)) }
        extras.optString("focusKey").takeIf { it.isNotEmpty() }?.let { out.put("focus", it) }
        return out
    }
}
