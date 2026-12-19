package com.servermanagerportal.mediaplayer.data

import com.servermanagerportal.mediaplayer.NativeTheme
import org.json.JSONArray
import org.json.JSONObject

/**
 * The phone title page's payload built from the page's text data (`NativeTitleText`) plus constants and a geometry profile:
 * a port of `nativePayload.ts` (text, flags, look values), `nativeBuild.ts` (icons, profile geometry, assembly) and
 * `nativeFlow.ts` (block positions). The output is what `NativePhoneDetailsPlugin` draws; it is checked against the JS
 * result recorded on a phone (`phone_title_*.json`).
 */
object PhoneTitlePayload {
    /** Icons as base64 PNGs by name: back, play, startOver, picker, chip:<kind>, dyk, epTick, cardTick, ring:<fraction>, rt:<audience>:<fresh>, castPh, extraPh. */
    fun interface Icons { fun get(name: String): String }

    private const val WHITE92 = "rgba(255, 255, 255, 0.92)"
    private const val WHITE = "rgb(255, 255, 255)"
    private const val WHITE60 = "rgba(255, 255, 255, 0.6)"
    private const val GREY = "rgb(201, 209, 217)"
    private const val MUTED = "rgb(139, 148, 158)"
    private val TICK_BG: String get() = NativeTheme.css(NativeTheme.gold)
    private val ACCENT: String get() = NativeTheme.css(NativeTheme.gold)

    private class PillStyle(val col: String, val mfg: String, val mbg: String)
    private val pillStyle = mapOf(
        "rt-fresh" to PillStyle("rgb(220, 252, 231)", "", ""),
        "rt-rotten" to PillStyle("rgb(254, 226, 226)", "", ""),
        "imdb" to PillStyle("rgb(255, 255, 255)", "rgb(0, 0, 0)", "rgb(245, 197, 24)"),
        "tmdb" to PillStyle("rgb(184, 236, 247)", "rgb(255, 255, 255)", "rgb(1, 180, 228)"),
        "tvdb" to PillStyle("rgb(255, 255, 255)", "rgb(0, 0, 0)", "rgb(108, 211, 160)"),
    )

    private fun obj(vararg p: Pair<String, Any?>): JSONObject = JSONObject().also { o -> p.forEach { (k, v) -> o.put(k, v ?: JSONObject.NULL) } }
    private fun JSONObject.copyOf(): JSONObject = JSONObject(toString())
    /** JS `{...this, ...other}`. */
    private fun JSONObject.merge(other: JSONObject?): JSONObject {
        if (other != null) other.keys().forEach { put(it, other.get(it)) }
        return this
    }
    private fun JSONArray.list(): List<JSONObject> = (0 until length()).map { getJSONObject(it) }
    private fun strings(a: JSONArray?): List<String> = if (a == null) emptyList() else (0 until a.length()).map { a.optString(it) }

    // ---- the text part (nativePayload.ts) -----------------------------------------------------------------

    private fun metaRows(d: JSONObject): JSONArray = JSONArray().also { out ->
        d.getJSONArray("meta").list().forEach { m ->
            out.put(
                if (m.optBoolean("box")) obj("t" to m.getString("t"), "box" to true, "fs" to 13, "bw" to 0, "col" to WHITE92, "bg" to "rgba(0, 0, 0, 0.38)", "bc" to "rgb(229, 231, 235)", "br" to 7.2, "ph" to 8, "pv" to 0.8)
                else obj("t" to m.getString("t"), "box" to false, "fs" to 14, "bw" to 0, "col" to WHITE92, "bg" to "rgba(0, 0, 0, 0)", "bc" to "rgb(229, 231, 235)", "br" to 0, "ph" to 0, "pv" to 0),
            )
        }
    }

    private fun railLineStyles(kind: String): List<Triple<Double, Int, String>> = when (kind) {
        "cast" -> listOf(Triple(14.0, 400, WHITE), Triple(13.0, 400, WHITE60))
        "related" -> listOf(Triple(12.8, 500, GREY), Triple(11.52, 400, MUTED))
        else -> listOf(Triple(15.0, 400, GREY), Triple(13.0, 400, WHITE60))
    }

    /** `buildNativeBlocks`: blocks without position or size. [fact] is the Did-you-know card (label, text), null for none. */
    private fun textBlocks(d: JSONObject, fact: JSONObject?): List<JSONObject> {
        val out = ArrayList<JSONObject>()
        if (fact != null) out.add(obj("k" to "dyk", "label" to fact.getString("label").uppercase(), "labelCol" to NativeTheme.css(NativeTheme.gold), "text" to fact.getString("text"), "textCol" to "rgba(201, 209, 217, 0.8)",
            "bg" to "rgba(242, 204, 0, 0.078)", "bc" to "rgba(247, 199, 0, 0.251)", "br" to 12))
        val info = d.getJSONArray("info")
        if (info.length() > 0) out.add(obj("k" to "kv", "rows" to JSONArray().also { a -> info.list().forEach { a.put(obj("l" to it.getString("l"), "v" to it.getString("v"))) } },
            "title" to "", "tfs" to 12, "tcol" to MUTED, "tls" to 2.4, "lup" to false, "lfw" to 400, "lls" to 0, "vfw" to 400,
            "lfs" to 15, "lcol" to WHITE60, "vfs" to 15, "vcol" to WHITE, "colGap" to 8, "rowGap" to 10.4))
        val eps = d.optJSONObject("episodes")
        if (eps != null) {
            out.add(obj("k" to "epshead", "t" to eps.getString("head"), "fs" to 18.4, "fw" to 700, "col" to WHITE, "ls" to -0.184))
            val rows = JSONArray()
            eps.getJSONArray("rows").list().forEachIndexed { i, r ->
                val badge = r.optString("badge")
                val date = r.optString("date")
                val summary = r.optString("summary")
                rows.put(obj("bt" to if (i > 0) 1 else 0, "bc" to if (i > 0) "rgba(255, 255, 255, 0.102)" else "rgba(255, 255, 255, 1.000)", "spoiler" to r.optBoolean("spoiler"),
                    "abr" to 7.2, "abg" to "rgba(0, 0, 0, 0.349)",
                    "badge" to if (badge.isNotEmpty()) obj("t" to badge, "fs" to 12, "fw" to 500, "col" to WHITE, "bg" to "rgba(0, 0, 0, 0.722)") else null,
                    "tick" to if (r.optBoolean("watched")) obj("bg" to NativeTheme.cssA(NativeTheme.gold, "1.000")) else null,
                    "progress" to r.optDouble("progress", 0.0),
                    "title" to r.getString("title"), "tfs" to 15, "tfw" to 500, "tcol" to WHITE, "tlh" to 19.5,
                    "date" to date, "dfs" to 13, "dcol" to if (date.isNotEmpty()) WHITE60 else "", "dlh" to 16.9,
                    "summary" to summary, "sfs" to 13, "scol" to if (summary.isNotEmpty()) WHITE60 else "", "slh" to 16.9, "smt" to if (summary.isNotEmpty()) 0.8 else 0, "sclamp" to 2,
                    "label" to r.getString("title")))
            }
            out.add(obj("k" to "eps", "rows" to rows))
        }
        d.getJSONArray("rails").list().forEach { rail ->
            val kind = rail.getString("kind")
            val styles = railLineStyles(kind)
            val aside = rail.optString("aside")
            val cast = kind == "cast"
            val state = rail.getJSONArray("state")
            val items = JSONArray()
            rail.getJSONArray("items").let { arr ->
                for (i in 0 until arr.length()) {
                    val lines = JSONArray()
                    strings(arr.getJSONArray(i)).forEachIndexed { li, t ->
                        val st = styles[minOf(li, 1)]
                        lines.put(obj("t" to t, "fs" to st.first, "fw" to st.second, "col" to st.third))
                    }
                    val s = state.optJSONObject(i)
                    items.put(obj("spoiler" to false, "round" to cast, "br" to if (cast) 9999 else 12, "lines" to lines,
                        "progress" to (s?.optDouble("progress", 0.0) ?: 0.0), "tick" to if (s?.optBoolean("watched") == true) obj("bg" to TICK_BG) else null))
                }
            }
            out.add(obj("k" to "rail", "header" to obj("t" to rail.getString("head"), "fs" to 18.4, "fw" to 700, "col" to WHITE, "ls" to -0.184, "upper" to false, "aside" to aside,
                "asideCol" to if (aside.isNotEmpty()) (if (cast) "rgba(139, 148, 158, 0.8)" else MUTED) else "", "asideFs" to if (aside.isNotEmpty()) (if (cast) 12 else 12.48) else 12),
                "items" to items))
        }
        return out
    }

    // ---- assembly (nativeBuild.ts) ------------------------------------------------------------------------

    /** Null when the profile lacks the sizes this page needs (the caller keeps the scrape), like `buildNativePayload`. */
    fun build(data: JSONObject, profile: JSONObject, fact: JSONObject?, surface: String, tint: Boolean, icons: Icons): JSONObject? {
        val urls = data.getJSONObject("urls")
        if (urls.optBoolean("posterMode")) return null
        val logoUrl = urls.optString("logo")
        val logoGeo = profile.optJSONObject("logo")
        if (logoGeo == null && logoUrl.isNotEmpty()) return null
        val railProfile = profile.optJSONObject("rails") ?: JSONObject()
        val rails = data.getJSONArray("rails").list()
        for (r in rails) if (!railProfile.has(r.getString("kind"))) return null
        val epsData = data.optJSONObject("episodes")
        val epsProfile = profile.optJSONObject("eps")
        if (epsData != null && epsProfile == null) return null

        val play = data.optJSONObject("play")
        val pillsData = data.getJSONArray("pills").list()
        val pills = JSONArray()
        pillsData.forEach { p ->
            val st = pillStyle.getValue(p.getString("kind"))
            val mark = p.optString("mark")
            val icon = if (mark.isEmpty()) icons.get("rt:${p.optBoolean("audience")}:${p.getString("kind") == "rt-fresh"}") else ""
            pills.put(obj("text" to p.getString("text"), "fs" to 10.5, "col" to st.col, "is" to 15.2, "mark" to mark,
                "mfs" to if (mark.isNotEmpty()) 8.5 else 0, "mfg" to st.mfg, "mbg" to st.mbg, "mbr" to if (mark.isNotEmpty()) 4 else 0, "icon" to icon))
        }
        val date = data.optString("date")
        val tagline = data.optString("tagline")
        val ring = play?.optDouble("ring", 0.0) ?: 0.0
        val ringIcon = if (play != null && ring > 0) icons.get("ring:$ring") else icons.get("play")

        val blocks = textBlocks(data, fact)
        // also for photos that are listed but fail to load, so the icon is ready whenever one is needed
        val castPh = if (rails.any { it.getString("kind") == "cast" }) icons.get("castPh") else ""
        val extraPh = if (rails.any { it.getString("kind") == "extras" && strings(it.getJSONArray("imgs")).any { u -> u.isEmpty() } }) icons.get("extraPh") else ""
        var railIdx = 0
        val outBlocks = JSONArray()
        for (b in blocks) {
            when (b.getString("k")) {
                "dyk" -> outBlocks.put(b.merge(obj("icon" to icons.get("dyk"), "iconBg" to "rgba(248, 201, 0, 0.149)")))
                "kv" -> outBlocks.put(b.merge(obj("lw" to if (profile.optDouble("kvLw", 0.0) != 0.0) profile.optDouble("kvLw") else 116)))
                "eps" -> {
                    val geo = epsProfile!!
                    val rows = JSONArray()
                    val epRows = epsData?.getJSONArray("rows") ?: JSONArray()
                    b.getJSONArray("rows").list().forEachIndexed { i, r ->
                        val bt = r.getDouble("bt")
                        val badge = r.optJSONObject("badge")
                        val tick = r.optJSONObject("tick")
                        val row = r.copyOf().merge(obj("img" to epRows.getJSONObject(i).optString("img"))).merge(geo.getJSONObject("row"))
                        row.put("ay", geo.getJSONObject("row").getDouble("ay") + bt)
                        row.put("badge", if (badge != null) badge.copyOf().merge(geo.getJSONObject("badge")).put("y", geo.getJSONObject("badge").getDouble("y") + bt) else JSONObject.NULL)
                        row.put("tick", if (tick != null) tick.copyOf().merge(obj("x" to geo.getJSONObject("tick").get("x"), "y" to geo.getJSONObject("tick").getDouble("y") + bt, "s" to geo.getJSONObject("tick").get("s"), "icon" to icons.get("epTick"))) else JSONObject.NULL)
                        rows.put(row)
                    }
                    outBlocks.put(b.copyOf().put("rows", rows))
                }
                "rail" -> {
                    val rail = rails[railIdx]
                    val kind = rail.getString("kind")
                    val geo = railProfile.getJSONObject(kind)
                    val item = geo.getJSONObject("item")
                    val imgs = strings(rail.getJSONArray("imgs"))
                    val idx = railIdx
                    railIdx += 1
                    val header = b.getJSONObject("header").copyOf().merge(obj("mark" to "", "markSize" to 0, "h" to if (kind == "related") 22.08 else 24))
                    val items = JSONArray()
                    b.getJSONArray("items").list().forEachIndexed { i, it ->
                        val img = imgs.getOrNull(i).orEmpty()
                        val n = it.copyOf().merge(item).put("img", img)
                        if (kind == "cast") n.put("ph", castPh).put("phSize", 48)
                        if (img.isEmpty() && kind == "extras") n.put("ph", extraPh).put("phSize", 32)
                        val tick = it.optJSONObject("tick")
                        val tickGeo = item.optJSONObject("tick")
                        n.put("tick", if (tick != null && tickGeo != null) tick.copyOf().merge(tickGeo).put("icon", icons.get("cardTick")) else JSONObject.NULL)
                        items.put(n)
                    }
                    outBlocks.put(b.copyOf().put("idx", idx).put("header", header).put("gap", geo.get("gap")).put("left", geo.get("left")).put("items", items))
                }
                else -> outBlocks.put(b)
            }
        }

        val chips = JSONArray()
        data.getJSONArray("chips").list().forEach { c -> chips.put(obj("key" to c.getString("key"), "label" to c.getString("label"), "icon" to icons.get("chip:" + c.getString("key").substringBefore(':')))) }
        val picker = if (data.isNull("picker")) "" else data.optString("picker")
        val page = obj(
            "surface" to surface.ifEmpty { NativeTheme.spaced(NativeTheme.page) }, "tint" to tint, "title" to data.getString("title"), "backIcon" to icons.get("back"),
            "backdrop" to urls.optString("backdrop"),
            "logo" to if (logoUrl.isNotEmpty() && logoGeo != null) obj("url" to logoUrl).merge(logoGeo) else null,
            "tagline" to tagline, "taglineColor" to if (tagline.isNotEmpty()) "rgba(255, 255, 255, 0.85)" else "",
            "date" to date, "dateColor" to if (date.isNotEmpty()) (if (data.optBoolean("dateFuture")) ACCENT else "rgba(255, 255, 255, 0.85)") else "",
            "meta" to metaRows(data), "pills" to pills,
            "play" to if (play != null) obj("label" to play.getString("label"), "disabled" to play.getBoolean("disabled"), "ring" to play.get("ring"), "icon" to ringIcon) else null,
            "startOver" to if (data.optBoolean("startOver")) obj("w" to 44, "h" to 44, "disabled" to (play?.optBoolean("disabled") == true), "bg" to "rgba(255, 255, 255, 0.161)", "bc" to "rgba(255, 255, 255, 1.000)", "br" to 999, "icon" to icons.get("startOver")) else null,
            "picker" to if (picker.isNotEmpty()) obj("label" to picker, "icon" to icons.get("picker")) else null,
            "chips" to chips, "summary" to data.getString("summary"), "directed" to data.getString("directed"), "directedBottom" to 0, "blocks" to outBlocks,
        )
        return flowify(page)
    }

    // ---- block positions (nativeFlow.ts) ------------------------------------------------------------------

    private const val AFTER_DIRECTED = 12.8
    private const val DYK_TO_KV = 16.8
    private const val DYK_TO_HEAD = 14.5
    private const val KV_TO_HEAD = 36.0
    private const val HEAD_TO_RAIL = 8.0
    private const val HEAD_TO_EPS = 8.0
    private const val RAIL_TO_HEAD = 32.0
    private const val LINE_TO_HEAD = 24.0

    fun flowify(page: JSONObject): JSONObject {
        val blocks = page.optJSONArray("blocks") ?: JSONArray()
        val out = JSONArray()
        var cursor = 0.0
        var prev = "directed"
        fun place(kind: String, gap: Double, h: Double): Double { cursor += gap; val top = cursor; cursor += h; prev = kind; return top }
        for (b in blocks.list()) {
            when (b.getString("k")) {
                "dyk" -> out.put(b.copyOf().put("top", place("dyk", AFTER_DIRECTED, 0.0)).put("h", 0).put("minH", 84))
                "kv" -> out.put(b.copyOf().put("top", place("kv", if (prev == "dyk") DYK_TO_KV else AFTER_DIRECTED, 0.0)).put("h", 0))
                "epshead" -> {
                    val gap = when (prev) { "dyk" -> DYK_TO_HEAD; "kv" -> KV_TO_HEAD; else -> AFTER_DIRECTED }
                    val h = b.optDouble("h", 0.0).takeIf { it != 0.0 } ?: 24.0
                    out.put(b.copyOf().put("top", place("head", gap, h)).put("h", h))
                }
                "eps" -> {
                    val rows = JSONArray()
                    (b.optJSONArray("rows") ?: JSONArray()).list().forEach { rows.put(it.copyOf().put("top", 0).put("h", 0)) }
                    out.put(b.copyOf().put("top", place("eps", HEAD_TO_EPS, 0.0)).put("h", 0).put("rows", rows))
                }
                "line" -> out.put(b.copyOf().put("top", place("line", RAIL_TO_HEAD, 1.0)).put("h", 1))
                "rail" -> {
                    val head = b.optJSONObject("header")?.copyOf()
                    if (head != null) {
                        val gap = when (prev) { "dyk" -> DYK_TO_HEAD; "kv" -> KV_TO_HEAD; "line" -> LINE_TO_HEAD; "rail" -> RAIL_TO_HEAD; else -> AFTER_DIRECTED }
                        val hh = head.optDouble("h", 0.0).takeIf { it != 0.0 } ?: 24.0
                        head.put("top", place("head", gap, hh))
                    }
                    val first = b.optJSONArray("items")?.optJSONObject(0) ?: JSONObject()
                    val tail = if (first.optBoolean("round")) 0.0 else if (first.optDouble("w", 0.0) > 200) 7.0 else 13.0
                    val r = b.copyOf()
                    if (head != null) r.put("header", head)
                    r.put("top", place("rail", if (head != null) HEAD_TO_RAIL else AFTER_DIRECTED, 0.0)).put("h", 0)
                    out.put(r)
                    cursor += tail
                }
                else -> out.put(b)
            }
        }
        return page.copyOf().put("directedBottom", 0).put("blocks", out)
    }
}
