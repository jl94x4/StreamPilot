package com.servermanagerportal.mediaplayer.data

import com.servermanagerportal.mediaplayer.NativeTheme
import org.json.JSONArray
import org.json.JSONObject

/**
 * The phone Watch Together lobby for the shared native page container (including the join form, whose code field opens a native text prompt).
 * The page keeps the room logic and hands over display-ready text:
 * `{title, subtitle, join:{code}|null, error, canRetry, busy, connecting, stages:[{label,state:done|active|todo}], room:{code, note, noteOk, roster:[{name,thumb,host}], hostLabel}}`.
 * Keys: `wt-code`, `wt-join`, `wt-back`, `wt-retry`, `wt-copy`, `wt-start`. Sizes: 1 unit = 2 css px (`vw` = css width / 2).
 */
class WatchTogetherScreen {
    /** TV: the same page at the web's 1920 x 1080 scale (units of 2 px, so every size is the phone's 1.25 times), narrower columns, back button in a row of its own height. */
    private var tv = false
    private var f = 1.0
    private fun u(v: Double) = v * f
    private fun arr(vararg o: JSONObject) = JSONArray().also { a -> o.forEach { a.put(it) } }
    private val white = "#FFFFFFFF"
    private val muted = "#A6FFFFFF"

    private fun text(t: String, size: Double, weight: Int, color: String, line: Double, top: Double = 0.0, maxLines: Int = 0, align: String = "", spacing: Double = 0.0) =
        JSONObject().put("type", "text").put("text", t).put("size", u(size)).put("weight", weight).put("color", color).put("line", u(line)).put("top", u(top))
            .apply { if (maxLines > 0) put("maxLines", maxLines); if (align.isNotEmpty()) put("align", align); if (spacing != 0.0) put("spacing", spacing) }

    private fun rgb(accent: String): String {
        val p = accent.trim().split(Regex("[ ,]+")).mapNotNull { it.toIntOrNull() }
        val (r, g, b) = if (p.size >= 3) Triple(p[0], p[1], p[2]) else NativeTheme.rgbOf(NativeTheme.gold)
        return String.format("#FF%02X%02X%02X", r, g, b)
    }

    private fun card(vararg kids: JSONObject, top: Double = 12.0, pad: Double = 9.0) =
        JSONObject().put("type", "box").put("pad", u(pad)).put("radius", u(9.0)).put("fill", "#0AFFFFFF").put("border", 0.5).put("borderColor", "#1AFFFFFF").put("top", u(top))
            .put("children", arr(*kids))

    fun page(data: JSONObject, strings: Map<String, String>, extras: JSONObject): JSONObject {
        val s = { k: String -> strings[k].orEmpty() }
        val accent = rgb(extras.optString("accent", NativeTheme.spaced(NativeTheme.accent)))
        tv = extras.optBoolean("tv", false)
        f = if (tv) 1.25 else 1.0
        val vw = extras.optDouble("vw", if (tv) 960.0 else 195.0)
        val blocks = JSONArray()

        val back = JSONObject().put("type", "box").put("key", "wt-back").put("pad", u(4.0)).put("radius", u(9.0)).put("minH", u(22.0)).put("fill", "#0DFFFFFF").put("border", 0.5)
            .put("borderColor", "#26FFFFFF").put("children", arr(text("←", 10.0, 700, white, 14.0, align = "center")))
        val head = JSONArray().put(text(s("watchTogether").uppercase(), if (tv) 5.5 else 6.2, 800, accent, 8.0, maxLines = 1, spacing = if (tv) 0.2 else 0.0))
            .put(text(data.optString("title"), 11.5, 800, white, 14.0, top = 1.0, maxLines = 1))
        // TV: the subtitle sits under the title inside the same block and the back button is centred on all three lines.
        if (tv) data.optString("subtitle").takeIf { it.isNotEmpty() }?.let { head.put(text(it, 7.0, 400, "#FFA1A1AA", 9.5, top = 3.0, maxLines = 2)) }
        blocks.put(JSONObject().put("type", "row").put("widths", JSONArray().put(u(22.0)).put(0.0)).put("gap", u(if (tv) 6.0 else 7.0)).put("top", if (tv) 0.0 else u(4.0)).put("vcenter", tv)
            .put("children", arr(back, JSONObject().put("type", "stack").put("gap", 0).put("children", head))))
        if (!tv) data.optString("subtitle").takeIf { it.isNotEmpty() }?.let { blocks.put(text(it, 7.0, 400, muted, 9.5, top = 7.0, maxLines = 4)) }

        data.optString("error").takeIf { it.isNotEmpty() }?.let { err ->
            val kids = arrayListOf(text(err, 7.6, 600, "#FFFECACA", 10.5))
            if (data.optBoolean("canRetry", false)) kids.add(
                JSONObject().put("type", "box").put("key", "wt-retry").put("hug", true).put("pad", u(5.0)).put("radius", u(8.0)).put("top", u(6.0)).put("fill", "#14FFFFFF")
                    .put("border", 0.5).put("borderColor", "#26FFFFFF").put("children", arr(text("↻  " + s("tryAgain").ifEmpty { "Try again" }, 7.2, 700, white, 9.5))))
            blocks.put(JSONObject().put("type", "box").put("pad", u(9.0)).put("radius", u(9.0)).put("fill", "#33450A0A").put("border", 0.5).put("borderColor", "#4DEF4444").put("top", u(12.0))
                .put("children", arr(*kids.toTypedArray())))
        }

        val join = data.optJSONObject("join")
        if (join != null) {
            val code = join.optString("code")
            val shownCode = code.ifEmpty { s("codeHint") }
            blocks.put(text(s("inviteCode").uppercase(), 6.0, 800, if (tv) "#FF71717A" else "#80FFFFFF", 8.0, top = 14.0, spacing = if (tv) 0.05 else 0.0))
            blocks.put(JSONObject().put("type", "box").put("key", "wt-code").put("pad", u(if (tv) 5.0 else 8.0)).put("radius", u(9.0)).put("top", u(if (tv) 4.0 else 5.0)).put("fill", "#66000000").put("border", 0.5)
                .put("borderColor", "#26FFFFFF")
                .put("children", arr(text(shownCode, if (tv) (if (code.length > 8) 7.2 else 8.2) else if (code.length > 8) 9.0 else 13.0, if (tv) 500 else 800, if (code.isEmpty()) (if (tv) "#80A1A1AA" else "#40FFFFFF") else white, if (code.length > 8) 12.0 else if (tv) 10.5 else 16.0, maxLines = 2, spacing = if (tv) (if (code.length > 8) 0.12 else 0.35) else 0.0))))
            blocks.put(JSONObject().put("type", "box").put("key", "wt-join").put("pad", u(if (tv) 6.0 else 7.0)).put("radius", u(9.0)).put("top", u(if (tv) 6.0 else 10.0))
                .put("fill", if (data.optBoolean("busy")) accent.replace("#FF", "#80") else accent)
                .put("children", arr(text(s("join"), 8.0, 800, "#FF18181B", 11.0, align = "center"))))
        }

        val room = data.optJSONObject("room")
        if (room != null) {
            val code = room.optString("code")
            val kids = arrayListOf(
                text(s("inviteCode").uppercase(), 6.0, 800, "#80FFFFFF", 8.0),
                text(code, if (code.length > 8) 9.0 else 15.0, 900, white, if (code.length > 8) 12.0 else 18.0, top = 4.0, maxLines = 3, spacing = if (tv) (if (code.length > 8) 0.12 else 0.35) else 0.0),
                JSONObject().put("type", "box").put("key", "wt-copy").put("hug", true).put("pad", u(5.0)).put("radius", u(8.0)).put("top", u(6.0)).put("fill", "#14FFFFFF")
                    .put("border", 0.5).put("borderColor", "#26FFFFFF").put("children", arr(text(s("copyCode").ifEmpty { "Copy code" }, 7.2, 700, white, 9.5))))
            room.optString("note").takeIf { it.isNotEmpty() }?.let { kids.add(text(it, 6.8, 400, if (room.optBoolean("noteOk")) "#FF6EE7B7" else "#FFFCD34D", 9.5, top = 6.0)) }
            blocks.put(card(*kids.toTypedArray()))

            val roster = (0 until (room.optJSONArray("roster")?.length() ?: 0)).mapNotNull { room.optJSONArray("roster")?.optJSONObject(it) }
            blocks.put(text(s("roster").uppercase() + " (" + roster.size + ")", 6.0, 800, "#80FFFFFF", 8.0, top = 14.0))
            roster.forEachIndexed { i, p ->
                val name = p.optString("name")
                val thumb = p.optString("thumb")
                val avatar = if (thumb.startsWith("http")) JSONObject().put("type", "image").put("url", thumb).put("iw", u(18.0)).put("ih", u(18.0)).put("radius", u(9.0))
                    else JSONObject().put("type", "box").put("pad", u(3.0)).put("radius", u(9.0)).put("minH", u(18.0)).put("fill", accent.replace("#FF", "#33"))
                        .put("children", arr(text(name.take(1).uppercase().ifEmpty { "?" }, 8.0, 800, accent, 12.0, align = "center")))
                val label = JSONObject().put("type", "stack").put("gap", 0).put("children",
                    JSONArray().put(text(name, 7.8, 700, white, 10.0, maxLines = 1)).apply {
                        if (p.optBoolean("host")) put(text(s("host").uppercase(), 5.6, 800, accent, 7.5))
                    })
                blocks.put(JSONObject().put("type", "box").put("pad", u(5.0)).put("radius", u(8.0)).put("fill", "#4D000000").put("border", 0.5).put("borderColor", "#1AFFFFFF").put("top", u(if (i == 0) 5.0 else 4.0))
                    .put("children", arr(JSONObject().put("type", "row").put("widths", JSONArray().put(u(18.0)).put(0.0)).put("gap", u(7.0)).put("vcenter", true).put("children", arr(avatar, label)))))
            }
            val offer = data.optJSONObject("offer")
            if (offer != null) {
                val btn = { key: String, label: String, fill: String, ink: String ->
                    JSONObject().put("type", "box").put("key", key).put("pad", u(6.0)).put("radius", u(8.0)).put("fill", fill).put("border", 0.5).put("borderColor", "#26FFFFFF")
                        .put("children", arr(text(label, 7.4, 800, ink, 10.0, align = "center")))
                }
                blocks.put(card(
                    text(offer.optString("text"), 7.4, 600, "#FFFCD34D", 10.5),
                    JSONObject().put("type", "row").put("widths", JSONArray().put(0.0).put(0.0)).put("gap", u(6.0)).put("top", u(8.0))
                        .put("children", arr(btn("wt-offer-yes", s("offerYes"), accent, "#FF18181B"), btn("wt-offer-no", s("offerNo"), "#14FFFFFF", white))), top = 14.0))
            }
            val start = if (offer != null || data.optBoolean("declined")) null else JSONObject().put("type", "box").put("key", "wt-start").put("pad", u(7.0)).put("radius", u(9.0)).put("top", u(14.0))
                .put("fill", if (data.optBoolean("busy")) accent.replace("#FF", "#80") else accent)
                .put("children", arr(text(s("start").ifEmpty { "Start watching" }, 8.0, 800, "#FF18181B", 11.0, align = "center")))
            if (data.optBoolean("declined")) blocks.put(card(text(s("declined"), 7.4, 600, muted, 10.5), top = 14.0))
            if (start != null) blocks.put(start)
        } else if (join == null && data.optBoolean("busy") && data.optString("error").isEmpty()) {
            val kids = arrayListOf(text(data.optString("busyTitle"), 8.6, 800, white, 11.0))
            val stages = data.optJSONArray("stages")
            if (stages != null && stages.length() > 0) {
                for (i in 0 until stages.length()) {
                    val st = stages.getJSONObject(i)
                    val mark = when (st.optString("state")) { "done" -> "✓  "; "active" -> "●  "; else -> "○  " }
                    val color = when (st.optString("state")) { "done" -> "#FFD4D4D8"; "active" -> white; else -> "#FF52525B" }
                    kids.add(text(mark + st.optString("label"), 7.2, 500, color, 10.0, top = if (i == 0) 8.0 else 5.0))
                }
            } else kids.add(text(data.optString("connecting"), 7.2, 400, muted, 10.0, top = 5.0))
            blocks.put(card(*kids.toTypedArray(), pad = 11.0))
        }
        // TV column widths (units): join form 280 (max-w-md), room / error 360 (max-w-xl), start 240 (max-w-sm), setting-up card 420 (max-w-2xl)
        if (tv) for (i in 0 until blocks.length()) {
            val b = blocks.getJSONObject(i)
            if (b.optString("type") != "box" || b.has("hug")) continue
            val cap = when (b.optString("key")) { "wt-code", "wt-join" -> 280.0; "wt-start" -> 240.0; else -> if (data.optBoolean("busy") && data.optJSONObject("room") == null) 420.0 else 360.0 }
            b.put("maxW", cap)
        }
        val root = JSONObject().put("focus", if (tv) extras.optString("focus").ifEmpty { "wt-back" } else "").put("vw", vw).put("padL", if (tv) 87.5 else 8.0).put("padT", if (tv) 27.5 else 4.0).put("padR", if (tv) 87.5 else 8.0).put("bottomPad", if (tv) 40.0 else 60.0).put("gap", 0).put("accent", accent).put("blocks", blocks)
        extras.optString("backdrop").takeIf { tv && it.isNotEmpty() }?.let { root.put("backdrop", JSONObject().put("url", it)) }
        return root
    }
}
