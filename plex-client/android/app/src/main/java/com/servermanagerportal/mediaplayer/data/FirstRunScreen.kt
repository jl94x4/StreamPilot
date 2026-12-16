package com.servermanagerportal.mediaplayer.data

import com.servermanagerportal.mediaplayer.NativeTheme
import org.json.JSONArray
import org.json.JSONObject

/**
 * The phone first-run setup ("Make Home yours") for the shared native page container: choose the servers to use and heart the libraries
 * that keep their rows on Home. The page (`PlexClientFirstRunSetup`) keeps the state and the saving; it hands over
 * `{loading, servers:[{id,name,enabled}], libs:[{title,sub,type,shown}]}` and the words in `strings`.
 * Keys: `fr-continue`, `fr-all`, `fr-server~<id>`, `fr-lib~<index>`. Sizes: 1 unit = 2 css px (`vw` = css width / 2).
 */
class FirstRunScreen {
    private fun arr(vararg o: JSONObject) = JSONArray().also { a -> o.forEach { a.put(it) } }
    private val white = "#FFFFFFFF"
    private val muted = "#A6FFFFFF"
    private val faint = "#80FFFFFF"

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
        val loading = data.optBoolean("loading")
        val servers = list(data.optJSONArray("servers"))
        val libs = list(data.optJSONArray("libs"))
        val shown = libs.count { it.optBoolean("shown") }
        val blocks = JSONArray()

        blocks.put(text(s("eyebrow").uppercase(), 6.2, 800, accent, 8.0, top = 4.0))
        blocks.put(text(s("headline1"), 21.0, 800, white, 24.0, top = 6.0))
        blocks.put(text(s("headline2"), 21.0, 800, accent, 24.0))
        blocks.put(text(s("lede"), 7.6, 400, muted, 10.5, top = 8.0))
        if (!loading && libs.isNotEmpty()) blocks.put(text("♥  $shown ${s("of")} ${libs.size} ${s("onHome")}", 7.4, 700, white, 10.0, top = 10.0))

        blocks.put(JSONObject().put("type", "box").put("key", "fr-continue").put("pad", 8.0).put("radius", 12.0).put("top", 12.0)
            .put("fill", if (loading) accent.replace("#FF", "#66") else accent)
            .put("children", arr(text(s("continue") + "  →", 9.0, 800, "#FF18181B", 12.0, align = "center"))))
        if (!loading && libs.size > 1) {
            blocks.put(JSONObject().put("type", "box").put("key", "fr-all").put("hug", true).put("pad", 5.0).put("radius", 9.0).put("top", 6.0)
                .put("fill", "#14FFFFFF").put("border", 0.5).put("borderColor", "#26FFFFFF")
                .put("children", arr(text(if (shown < libs.size) s("heartAll") else s("clearAll"), 7.4, 700, white, 10.0))))
        }
        blocks.put(text(s("note"), 6.4, 400, faint, 9.0, top = 8.0))

        if (loading) {
            blocks.put(text(s("loading"), 8.0, 400, muted, 11.0, top = 18.0))
        } else {
            if (servers.size > 1) {
                blocks.put(text(s("servers").uppercase(), 6.0, 800, faint, 8.0, top = 16.0))
                servers.chunked(2).forEachIndexed { i, line ->
                    val cells = JSONArray()
                    line.forEach { sv ->
                        val on = sv.optBoolean("enabled")
                        cells.put(JSONObject().put("type", "box").put("key", "fr-server~${sv.optString("id")}").put("pad", 5.0).put("radius", 10.0)
                            .put("fill", if (on) accent.replace("#FF", "#33") else "#0FFFFFFF").put("border", 0.5).put("borderColor", if (on) accent else "#26FFFFFF")
                            .put("children", arr(text((if (on) "✓  " else "") + sv.optString("name"), 7.4, 700, white, 10.0, maxLines = 1))))
                    }
                    if (line.size == 1) cells.put(JSONObject().put("type", "spacer").put("h", 1.0))
                    blocks.put(JSONObject().put("type", "row").put("cols", 2).put("fixed", true).put("gap", 5.0).put("top", if (i == 0) 5.0 else 5.0).put("children", cells))
                }
            }
            blocks.put(text(s("libraries").uppercase(), 6.0, 800, faint, 8.0, top = 16.0))
            if (libs.isEmpty()) blocks.put(text(s("empty"), 7.6, 400, muted, 10.5, top = 6.0))
            libs.forEachIndexed { i, lib ->
                val on = lib.optBoolean("shown")
                val glyph = when (lib.optString("type")) { "movie" -> "clap"; "show" -> "tv"; else -> "play" }
                val icon = JSONObject().put("type", "icon").put("url", glyph).put("iw", 10.0).put("ih", 10.0).put("color", if (on) accent else muted)
                val label = JSONObject().put("type", "stack").put("gap", 0).put("children", arr(
                    text(lib.optString("title"), 8.0, 700, white, 10.5, maxLines = 1),
                    text(lib.optString("sub"), 6.4, 400, muted, 8.5, top = 1.0, maxLines = 1)))
                val heart = text(if (on) "♥" else "♡", 11.0, 700, if (on) accent else faint, 14.0, align = "center")
                blocks.put(JSONObject().put("type", "box").put("key", "fr-lib~$i").put("pad", 6.0).put("radius", 11.0).put("top", if (i == 0) 6.0 else 5.0)
                    .put("fill", if (on) accent.replace("#FF", "#1A") else "#0DFFFFFF").put("border", 0.5).put("borderColor", if (on) accent else "#1AFFFFFF")
                    .put("children", arr(JSONObject().put("type", "row").put("widths", JSONArray().put(12.0).put(0.0).put(14.0)).put("gap", 8.0).put("vcenter", true)
                        .put("children", arr(icon, label, heart)))))
            }
        }
        return JSONObject().put("vw", vw).put("padL", 10.0).put("padT", 22.0).put("padR", 10.0).put("bottomPad", 60.0).put("gap", 0).put("accent", accent).put("blocks", blocks)
    }
}
