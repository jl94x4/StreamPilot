package com.servermanagerportal.mediaplayer.data

import com.servermanagerportal.mediaplayer.NativeTheme
import org.json.JSONArray
import org.json.JSONObject

/**
 * The phone Live TV page for the shared native page container. The page (PlayerLiveTv) does the data and the clock and hands over
 * display-ready rows: `{rows:[{num,name,logo,cells:[{k,title,time,live}]}], now:[{k,title,sub,img,progress}], next:[...]}`; `k` indexes
 * the page's own airing list, so a tap comes back as `air~<k>`. Other keys: `lt-back`, `tab~guide|onnow`.
 * Phone layout: the Guide is a channel list, each channel a sideways row of its programmes (the web grid is a pinned-column grid
 * scrolled together; rows scroll on their own here). Sizes: 1 unit = 2 css px (the page passes `vw` = css width / 2).
 */
class LiveTvScreen {
    private fun arr(vararg o: JSONObject) = JSONArray().also { a -> o.forEach { a.put(it) } }
    private val white = "#FFFFFFFF"
    private val muted = "#A6FFFFFF"

    private fun text(t: String, size: Double, weight: Int, color: String, line: Double, top: Double = 0.0, maxLines: Int = 0, align: String = "") =
        JSONObject().put("type", "text").put("text", t).put("size", size).put("weight", weight).put("color", color).put("line", line).put("top", top)
            .apply { if (maxLines > 0) put("maxLines", maxLines); if (align.isNotEmpty()) put("align", align) }

    private fun rgb(accent: String): String {
        val p = accent.trim().split(Regex("[ ,]+")).mapNotNull { it.toIntOrNull() }
        val (r, g, b) = if (p.size >= 3) Triple(p[0], p[1], p[2]) else NativeTheme.rgbOf(NativeTheme.gold)
        return String.format("#FF%02X%02X%02X", r, g, b)
    }

    private fun list(a: JSONArray?) = (0 until (a?.length() ?: 0)).mapNotNull { a?.optJSONObject(it) }

    fun page(data: JSONObject, strings: Map<String, String>, extras: JSONObject): JSONObject {
        val s = { k: String -> strings[k].orEmpty() }
        val accent = rgb(extras.optString("accent", NativeTheme.spaced(NativeTheme.accent)))
        val vw = extras.optDouble("vw", 195.0)
        val tab = if (extras.optString("tab") == "onnow") "onnow" else "guide"
        val state = extras.optString("state")
        val blocks = JSONArray()

        val back = JSONObject().put("type", "box").put("key", "lt-back").put("pad", 4.0).put("radius", 9.0).put("minH", 22.0).put("fill", "#0DFFFFFF").put("border", 0.5)
            .put("borderColor", "#26FFFFFF").put("children", arr(text("←", 10.0, 700, white, 14.0, align = "center")))
        val server = extras.optString("server")
        val head = JSONArray().put(text(s("liveTv").ifEmpty { "Live TV" }, 12.5, 800, white, 15.0, maxLines = 1))
        if (server.isNotEmpty()) head.put(text(server, 7.0, 400, muted, 9.5, top = 1.5, maxLines = 1))
        blocks.put(JSONObject().put("type", "row").put("widths", JSONArray().put(22.0).put(0.0)).put("gap", 7.0).put("top", 4.0)
            .put("children", arr(back, JSONObject().put("type", "stack").put("gap", 0).put("children", head))))

        fun pill(id: String, label: String): JSONObject {
            val on = tab == id
            return JSONObject().put("type", "box").put("key", "tab~$id").put("pad", 4.5).put("radius", 11.0).put("fill", if (on) accent else "#14FFFFFF")
                .put("border", if (on) 0.0 else 0.5).put("borderColor", "#26FFFFFF")
                .put("children", arr(text(label, 7.4, 700, if (on) "#FF18181B" else white, 10.0, align = "center", maxLines = 1)))
        }
        if (state.isEmpty()) {
            blocks.put(JSONObject().put("type", "row").put("widths", JSONArray().put(62.0).put(62.0).put(0.0)).put("gap", 5.0).put("top", 9.0)
                .put("children", arr(pill("guide", s("guide").ifEmpty { "Guide" }), pill("onnow", s("onNow").ifEmpty { "On Now" }), JSONObject().put("type", "spacer").put("h", 1.0))))
        }

        val rows = list(data.optJSONArray("rows"))
        val now = list(data.optJSONArray("now"))
        val next = list(data.optJSONArray("next"))
        when {
            state == "loading" -> blocks.put(text(s("loading").ifEmpty { "Loading…" }, 8.0, 400, muted, 11.0, top = 16.0))
            state == "error" || (tab == "guide" && rows.isEmpty()) || (tab == "onnow" && now.isEmpty() && next.isEmpty()) ->
                blocks.put(emptyBox(extras.optString("message").ifEmpty { s(if (tab == "guide") "empty" else "onNowEmpty") }))
            tab == "onnow" -> {
                if (now.isNotEmpty()) {
                    blocks.put(text(s("onAir").ifEmpty { "On air" }, 9.0, 800, white, 12.0, top = 12.0))
                    blocks.put(posters(now))
                }
                if (next.isNotEmpty()) {
                    blocks.put(text(s("upNext").ifEmpty { "Up next" }, 9.0, 800, white, 12.0, top = 12.0))
                    blocks.put(posters(next))
                }
            }
            else -> rows.forEachIndexed { i, row ->
                val logo = row.optString("logo")
                val label = JSONObject().put("type", "stack").put("gap", 0).put("children", arr(
                    text(row.optString("name").ifEmpty { row.optString("num") }, 7.8, 800, white, 10.0, maxLines = 1),
                    text(row.optString("num"), 6.4, 700, accent, 8.0)))
                val lead = if (logo.isNotEmpty()) JSONObject().put("type", "image").put("url", logo).put("iw", 18.0).put("ih", 18.0).put("radius", 4.0)
                    else JSONObject().put("type", "spacer").put("h", 1.0)
                blocks.put(JSONObject().put("type", "row").put("widths", JSONArray().put(18.0).put(0.0)).put("gap", 6.0).put("vcenter", true).put("top", if (i == 0) 12.0 else 10.0)
                    .put("children", arr(lead, label)))
                val cells = JSONArray()
                list(row.optJSONArray("cells")).forEach { c ->
                    val live = c.optBoolean("live", false)
                    cells.put(JSONObject().put("type", "box").put("key", "air~${c.optInt("k")}").put("pad", 5.0).put("radius", 8.0).put("fill", "#14FFFFFF")
                        .put("border", 0.5).put("borderColor", if (live) accent else "#26FFFFFF")
                        .put("children", arr(text(c.optString("title"), 7.2, 700, white, 9.5, maxLines = 2), text(c.optString("time"), 6.2, 400, if (live) accent else muted, 8.5, top = 2.0, maxLines = 1))))
                }
                blocks.put(JSONObject().put("type", "hscroll").put("colW", 92.0).put("gap", 5.0).put("top", 5.0).put("children", cells))
            }
        }
        return JSONObject().put("vw", vw).put("padL", 8.0).put("padT", 4.0).put("padR", 8.0).put("bottomPad", 60.0).put("gap", 0).put("accent", accent).put("blocks", blocks)
    }

    private fun posters(items: List<JSONObject>): JSONObject {
        val w = 56.0
        val kids = JSONArray()
        items.forEach { p ->
            val pic = JSONObject().put("type", "image").put("url", p.optString("img")).put("iw", w).put("ih", w * 1.5).put("radius", 6.0)
                .apply { if (p.has("progress")) put("progress", p.optDouble("progress")) }
            val poster = JSONObject().put("type", "box").put("key", "air~${p.optInt("k")}").put("pad", 0.0).put("radius", 6.0).put("children", arr(pic))
            kids.put(JSONObject().put("type", "stack").put("gap", 0).put("children", arr(poster,
                text(p.optString("title"), 7.0, 700, white, 9.5, top = 3.0, maxLines = 1), text(p.optString("sub"), 6.2, 400, muted, 8.5, top = 1.0, maxLines = 1))))
        }
        return JSONObject().put("type", "hscroll").put("colW", w).put("gap", 6.0).put("top", 6.0).put("children", kids)
    }

    private fun emptyBox(body: String) =
        JSONObject().put("type", "box").put("pad", 14.0).put("radius", 9.0).put("fill", "#0AFFFFFF").put("border", 0.5).put("borderColor", "#1AFFFFFF").put("top", 12.0)
            .put("children", arr(text(body, 8.0, 600, "#B3FFFFFF", 11.0, top = 4.0, align = "center")))
}
