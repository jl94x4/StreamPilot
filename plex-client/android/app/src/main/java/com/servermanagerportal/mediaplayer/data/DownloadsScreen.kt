package com.servermanagerportal.mediaplayer.data

import com.servermanagerportal.mediaplayer.NativeTheme
import org.json.JSONArray
import org.json.JSONObject

/**
 * The phone Downloads page for the shared native page container: the `MediaPlayerDownloads` grouping (shows by season, movies,
 * the TV Shows / Movies tabs) and its layout in one place. The rows come straight from the download store as JSON
 * (`{id, ratingKey, title, type, img, bytes, totalBytes, status, error, meta{...}}`); the view state (`tab`, `openShow`,
 * `openSeason`) and the words (`strings`) come from the page. Keys: `dl-back`, `open~<show>`, `tab~tv|movies`, `season~<index>`,
 * `play~<id>`, `retry~<id>`, `remove~<id>`, `removeshow~<show>`, `removeseason~<index>`, `removeall`.
 * Sizes: 1 unit = 2 css px (the page passes `vw` = css width / 2), measured against the web phone page.
 */
class DownloadsScreen {
    private class Row(val o: JSONObject) {
        val id: String = o.optString("id")
        val title: String = o.optString("title")
        val type: String = o.optString("type")
        val status: String = o.optString("status")
        val meta: JSONObject = o.optJSONObject("meta") ?: JSONObject()
        val bytes: Double = o.optDouble("bytes", 0.0).let { if (it.isNaN()) 0.0 else it }
        val totalBytes: Double = o.optDouble("totalBytes", 0.0).let { if (it.isNaN()) 0.0 else it }
        val episode get() = type == "episode"
        val showKey: String get() = meta.optString("showRatingKey").ifEmpty { meta.optString("showTitle") }.ifEmpty { title }.ifEmpty { o.optString("ratingKey") }
        val showName: String get() = meta.optString("showTitle").ifEmpty { title }.ifEmpty { "Show" }
        val seasonIndex: Int get() = meta.optInt("seasonIndex", 0)
        val episodeIndex: Int get() = meta.optInt("episodeIndex", 0)
        val progress: Int get() = if (totalBytes > 0 && bytes > 0) Math.min(99, Math.round(bytes / totalBytes * 100).toInt()) else if (status == "complete") 100 else 0
    }

    private class Show(val key: String, val title: String, val rows: List<Row>, val cover: String) {
        val bytes get() = rows.sumOf { it.bytes }
        val seasons: List<Season> = rows.groupBy { it.seasonIndex }.toSortedMap().map { (index, list) ->
            Season(index, list.firstNotNullOfOrNull { it.meta.optString("seasonTitle").ifEmpty { null } } ?: if (index > 0) "Season $index" else "Episodes",
                list.sortedBy { it.episodeIndex })
        }
    }

    private class Season(val index: Int, val title: String, val rows: List<Row>)

    fun formatBytes(value: Double): String = when {
        value <= 0 -> ""
        value < 1024 -> "${value.toLong()} B"
        value < 1024 * 1024 -> "${Math.round(value / 1024)} KB"
        value < 1024.0 * 1024 * 1024 -> "${Math.round(value / (1024 * 1024))} MB"
        else -> String.format(java.util.Locale.US, "%.2f GB", value / (1024.0 * 1024 * 1024))
    }

    private fun plural(n: Int, one: String, many: String) = "$n ${if (n == 1) one else many}"

    private fun duration(ms: Double): String {
        if (ms.isNaN() || ms <= 0) return ""
        val m = Math.round(ms / 60000).toInt()
        return if (m >= 60) "${m / 60}h ${m % 60}m" else "${m}m"
    }

    private fun arr(vararg o: JSONObject) = JSONArray().also { a -> o.forEach { a.put(it) } }
    private val white = "#FFFFFFFF"
    private val muted = "#A6FFFFFF"
    private val faint = "#80FFFFFF"

    private fun text(t: String, size: Double, weight: Int, color: String, line: Double, top: Double = 0.0, maxLines: Int = 0, align: String = "") =
        JSONObject().put("type", "text").put("text", t).put("size", size).put("weight", weight).put("color", color).put("line", line).put("top", top)
            .apply { if (maxLines > 0) put("maxLines", maxLines); if (align.isNotEmpty()) put("align", align) }

    private fun button(key: String, label: String, accent: String?, top: Double = 0.0, pad: Double = 5.0) =
        JSONObject().put("type", "box").put("key", key).put("hug", true).put("pad", pad).put("radius", 8.0).put("top", top)
            .put("fill", accent ?: "#14FFFFFF").put("border", if (accent == null) 0.5 else 0.0).put("borderColor", "#26FFFFFF")
            .put("children", arr(text(label, 7.0, 700, if (accent == null) white else "#FF18181B", 9.0)))

    private fun rgb(accent: String): String {
        val p = accent.trim().split(Regex("[ ,]+")).mapNotNull { it.toIntOrNull() }
        val (r, g, b) = if (p.size >= 3) Triple(p[0], p[1], p[2]) else NativeTheme.rgbOf(NativeTheme.gold)
        return String.format("#FF%02X%02X%02X", r, g, b)
    }

    fun page(rows: List<JSONObject>, strings: Map<String, String>, extras: JSONObject): JSONObject {
        val s = { k: String -> strings[k].orEmpty() }
        val accent = rgb(extras.optString("accent", NativeTheme.spaced(NativeTheme.accent)))
        val vw = extras.optDouble("vw", 195.0)
        val state = extras.optString("state")
        val all = rows.map { Row(it) }
        val shows = all.filter { it.episode }.groupBy { it.showKey }.map { (key, list) ->
            Show(key, list.first().showName, list, list.firstOrNull { it.meta.optString("showPoster").isNotEmpty() }?.meta?.optString("showPoster") ?: list.first().o.optString("img"))
        }.sortedBy { it.title.lowercase() }
        val movies = all.filter { !it.episode }.sortedBy { it.title.lowercase() }
        val group = extras.optString("openShow").takeIf { it.isNotEmpty() }?.let { k -> shows.firstOrNull { it.key == k } }
        val blocks = JSONArray()

        // header: back button, title, hint
        val hint = if (group != null) listOf(plural(group.seasons.size, "season", "seasons"), plural(group.rows.size, "episode", "episodes"), formatBytes(group.bytes)).filter { it.isNotEmpty() }.joinToString(" · ")
            else if (all.isNotEmpty()) listOfNotNull(shows.size.takeIf { it > 0 }?.let { plural(it, "show", "shows") }, movies.size.takeIf { it > 0 }?.let { plural(it, "movie", "movies") },
                formatBytes(all.sumOf { it.bytes }).takeIf { it.isNotEmpty() }).joinToString(" · ")
            else s("downloadsHint")
        val back = JSONObject().put("type", "box").put("key", "dl-back").put("pad", 4.0).put("radius", 9.0).put("minH", 22.0).put("fill", "#0DFFFFFF").put("border", 0.5)
            .put("borderColor", "#26FFFFFF").put("children", arr(text("←", 10.0, 700, white, 14.0, align = "center")))
        blocks.put(JSONObject().put("type", "row").put("widths", JSONArray().put(22.0).put(0.0)).put("gap", 7.0).put("top", 4.0).put("children", arr(back,
            JSONObject().put("type", "stack").put("gap", 0).put("children", arr(text(group?.title ?: s("navDownloads"), 12.5, 800, white, 15.0, maxLines = 1),
                text(hint, 7.0, 400, muted, 9.5, top = 1.5, maxLines = 1))))))
        if (group != null) blocks.put(button("removeall", s("removeAll").ifEmpty { "Remove all" }, null, top = 8.0))

        val cell = (vw - 16.0 - 12.0) / 3.0
        when {
            state == "loading" -> blocks.put(text(s("loading"), 8.0, 400, muted, 11.0, top = 16.0))
            state == "unavailable" -> blocks.put(emptyBox(s("downloadsUnavailable"), ""))
            all.isEmpty() -> blocks.put(emptyBox(s("downloadsEmpty"), s("downloadsEmptyHint")))
            group != null -> {
                val season = group.seasons.firstOrNull { it.index == extras.optInt("openSeason", Int.MIN_VALUE) } ?: group.seasons.first()
                if (group.seasons.size > 1) {
                    val chips = JSONArray()
                    group.seasons.forEach { se ->
                        val on = se.index == season.index
                        chips.put(JSONObject().put("type", "box").put("key", "season~${se.index}").put("pad", 4.5).put("radius", 11.0).put("fill", if (on) accent else "#14FFFFFF")
                            .put("border", if (on) 0.0 else 0.5).put("borderColor", "#26FFFFFF")
                            .put("children", arr(text(se.title, 7.4, 700, if (on) "#FF18181B" else white, 10.0, maxLines = 1, align = "center"))))
                    }
                    blocks.put(JSONObject().put("type", "hscroll").put("colW", 62.0).put("gap", 5.0).put("top", 9.0).put("children", chips))
                }
                blocks.put(text(season.title + "   " + plural(season.rows.size, "episode", "episodes") + season.rows.sumOf { it.bytes }.let { b -> if (b > 0) " · " + formatBytes(b) else "" }, 8.5, 800, white, 11.0, top = 11.0))
                blocks.put(button("removeseason~${season.index}", s("removeSeason").ifEmpty { "Remove season" }, null, top = 4.0, pad = 4.0))
                season.rows.forEachIndexed { i, r -> blocks.put(rowBox(r, true, strings, accent, top = if (i == 0) 8.0 else 6.0)) }
            }
            else -> {
                val tab = extras.optString("tab").let { if (it == "tv" && shows.isNotEmpty()) "tv" else if (it == "movies" && movies.isNotEmpty()) "movies" else if (shows.isNotEmpty()) "tv" else "movies" }
                if (shows.isNotEmpty() && movies.isNotEmpty()) {
                    fun pill(id: String, label: String, n: Int): JSONObject {
                        val on = tab == id
                        return JSONObject().put("type", "box").put("key", "tab~$id").put("pad", 4.5).put("radius", 11.0).put("fill", if (on) accent else "#14FFFFFF")
                            .put("border", if (on) 0.0 else 0.5).put("borderColor", "#26FFFFFF")
                            .put("children", arr(text("$label  $n", 7.4, 700, if (on) "#FF18181B" else white, 10.0, align = "center")))
                    }
                    blocks.put(JSONObject().put("type", "row").put("widths", JSONArray().put(62.0).put(62.0).put(0.0)).put("gap", 5.0).put("top", 9.0)
                        .put("children", arr(pill("tv", "TV Shows", shows.size), pill("movies", "Movies", movies.size), JSONObject().put("type", "spacer").put("h", 1.0))))
                }
                val cards = ArrayList<JSONObject>()
                if (tab == "tv") shows.forEach { sh ->
                    val done = sh.rows.count { it.status == "complete" }
                    val active = sh.rows.size - done
                    cards.add(posterCard("open~${sh.key}", sh.cover, cell, sh.title, listOf(plural(done, "episode", "episodes"), if (active > 0) "$active downloading" else "", formatBytes(sh.bytes)).filter { it.isNotEmpty() }.joinToString(" · "),
                        null, false, "removeshow~${sh.key}", s("downloadRemove")))
                } else movies.forEach { r ->
                    val running = r.status == "downloading" || r.status == "queued"
                    val failed = r.status == "error"
                    val sub = if (failed) r.o.optString("error").ifEmpty { s("downloadError") } else if (running) r.o.optString("error").ifEmpty { fill(s("downloadProgress"), r.progress) }
                        else listOf(r.meta.optInt("year", 0).takeIf { it > 0 }?.toString().orEmpty(), r.meta.optString("quality"), formatBytes(r.bytes)).filter { it.isNotEmpty() }.joinToString(" · ")
                    cards.add(posterCard(if (failed) "retry~${r.id}" else if (r.status == "complete") "play~${r.id}" else "dl-none", r.o.optString("img"), cell, r.title, sub,
                        if (running) r.progress / 100f else null, failed, "remove~${r.id}", s("downloadRemove")))
                }
                cards.chunked(3).forEachIndexed { i, line ->
                    blocks.put(JSONObject().put("type", "row").put("cols", 3).put("fixed", true).put("gap", 6.0).put("top", if (i == 0) 10.0 else 8.0)
                        .put("children", JSONArray().also { a -> line.forEach { a.put(it) } }))
                }
            }
        }
        return JSONObject().put("vw", vw).put("padL", 8.0).put("padT", 4.0).put("padR", 8.0).put("bottomPad", 60.0).put("gap", 0).put("accent", accent).put("blocks", blocks)
    }

    private fun fill(t: String, percent: Int) = t.replace("{percent}", percent.toString())

    private fun emptyBox(title: String, body: String): JSONObject {
        val kids = arr(text(title, 9.5, 800, "#B3FFFFFF", 12.0, top = 6.0, align = "center"))
        if (body.isNotEmpty()) kids.put(text(body, 7.5, 400, muted, 10.5, top = 3.0, align = "center"))
        return JSONObject().put("type", "box").put("pad", 14.0).put("radius", 9.0).put("fill", "#0AFFFFFF").put("border", 0.5).put("borderColor", "#1AFFFFFF").put("top", 12.0).put("children", kids)
    }

    private fun posterCard(key: String, img: String, w: Double, title: String, sub: String, progress: Float?, failed: Boolean, removeKey: String, removeLabel: String): JSONObject {
        val pic = JSONObject().put("type", "image").put("url", img).put("iw", w).put("ih", w * 1.5).put("radius", 6.0)
            .apply { if (progress != null) put("progress", progress.toDouble()) }
        val poster = JSONObject().put("type", "box").put("key", key).put("pad", 0.0).put("radius", 6.0).put("children", arr(pic))
        val kids = arr(poster, text(if (failed) "↻  $title" else title, 7.4, 700, white, 10.0, top = 3.0, maxLines = 1), text(sub, 6.4, 400, muted, 8.5, top = 1.0, maxLines = 2))
        kids.put(JSONObject().put("type", "box").put("key", removeKey).put("hug", true).put("pad", 3.0).put("radius", 6.0).put("top", 2.0)
            .put("children", arr(text(removeLabel.ifEmpty { "Remove" }, 6.4, 700, faint, 8.0))))
        return JSONObject().put("type", "stack").put("gap", 0).put("children", kids)
    }

    private fun rowBox(r: Row, episode: Boolean, strings: Map<String, String>, accent: String, top: Double): JSONObject {
        val tw = if (episode) 56.0 else 28.0
        val th = if (episode) 32.0 else 40.0
        val pic = JSONObject().put("type", "image").put("url", r.o.optString("img")).put("iw", tw).put("ih", th).put("radius", 4.0)
            .apply { if (r.status == "downloading" || r.status == "queued") put("progress", Math.max(4, r.progress) / 100.0) }
        val size = if (r.status == "complete") formatBytes(r.bytes) else if (r.totalBytes > 0) formatBytes(r.bytes) + " / " + formatBytes(r.totalBytes) else formatBytes(r.bytes)
        val sub = listOf(if (!episode && r.meta.optInt("year", 0) > 0) r.meta.optInt("year").toString() else "", duration(r.meta.optDouble("durationMs", 0.0)), r.meta.optString("quality"), size).filter { it.isNotEmpty() }.joinToString(" · ")
        val line = when (r.status) {
            "complete" -> sub
            "error" -> r.o.optString("error").ifEmpty { strings["downloadError"].orEmpty() }
            "queued" -> "Waiting for the previous download" + if (sub.isNotEmpty()) " · $sub" else ""
            else -> r.o.optString("error").ifEmpty { fill(strings["downloadProgress"].orEmpty(), r.progress) + if (sub.isNotEmpty()) " · $sub" else "" }
        }
        val heading = if (episode) (if (r.episodeIndex > 0) "${r.episodeIndex}. " else "") + r.meta.optString("episodeTitle").ifEmpty { r.title } else r.title
        val copy = JSONObject().put("type", "stack").put("gap", 0).put("children", arr(text(heading, 8.0, 700, white, 10.5, maxLines = 1), text(line, 6.8, 400, "#B3A1A1AA", 9.0, top = 1.0, maxLines = 2)))
        if (episode && r.meta.optString("summary").isNotEmpty() && r.status == "complete") copy.getJSONArray("children").put(text(r.meta.optString("summary"), 6.4, 400, faint, 8.5, top = 2.0, maxLines = 2))
        val actions = JSONArray()
        if (r.status == "error") actions.put(button("retry~${r.id}", "Retry", accent, pad = 4.5))
        if (r.status == "complete") actions.put(button("play~${r.id}", "Play", accent, pad = 4.5))
        actions.put(button("remove~${r.id}", strings["downloadRemove"].orEmpty().ifEmpty { "Remove" }, null, top = if (actions.length() > 0) 3.0 else 0.0, pad = 4.5))
        val inner = JSONObject().put("type", "row").put("widths", JSONArray().put(tw).put(0.0).put(44.0)).put("gap", 6.0).put("vcenter", true)
            .put("children", arr(pic, copy, JSONObject().put("type", "stack").put("gap", 0).put("children", actions)))
        return JSONObject().put("type", "box").put("pad", 5.0).put("radius", 9.0).put("fill", "#0AFFFFFF").put("border", 0.5).put("borderColor", "#1AFFFFFF").put("top", top).put("children", arr(inner))
    }
}
