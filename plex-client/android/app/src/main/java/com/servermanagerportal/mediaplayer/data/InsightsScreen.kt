package com.servermanagerportal.mediaplayer.data

import com.servermanagerportal.mediaplayer.NativeTheme
import org.json.JSONArray
import org.json.JSONObject

/**
 * The Insights page for the shared native page container: `WatchInsights` numbers laid out like `InsightsPage` (stat tiles,
 * breakdown cards, the "when" charts, facts, favourite rails and the recent history by group). Words come in as `strings`
 * (the `mediaPlayerPage.insights*` keys, `{count}` placeholders). Cards that the web page opens a detail sheet for carry the
 * key `tile~`, `card~` or `fact~` + the detail kind; posters carry `rail~<ratingKey>`.
 * Sizes are measured against the web page on the TV (1px = 0.5 layout unit, 1rem = 9).
 */
class InsightsScreen {
    /** Phone page: one column of breakdown cards, two stat tiles / facts a row, narrower rails. Set per call from `extras.phone`. */
    private var phone = false
    private fun fill(template: String, vararg args: Pair<String, Any>): String {
        var out = template
        for ((k, v) in args) out = out.replace("{$k}", v.toString())
        return out
    }

    private fun rgba(rgb: String, alpha: Double): String {
        val p = rgb.trim().split(Regex("[ ,]+")).mapNotNull { it.toIntOrNull() }
        val (r, g, b) = if (p.size >= 3) Triple(p[0], p[1], p[2]) else NativeTheme.rgbOf(NativeTheme.gold)
        return String.format("#%02X%02X%02X%02X", (alpha * 255).toInt().coerceIn(0, 255), r, g, b)
    }

    /** The phone page sets its words 10% smaller than the TV page (measured against the web phone page). */
    /** The gap above each block: a little tighter on the phone. */
    private val tg get() = if (phone) 11.75 else 13.5
    private val ts get() = if (phone) 0.9 else 1.0

    private fun text(t: String, size: Double, weight: Int, color: String, line: Double, top: Double = 0.0, spacing: Double = 0.0, maxLines: Int = 0, align: String = "") =
        JSONObject().put("type", "text").put("text", t).put("size", size * ts).put("weight", weight).put("color", color).put("line", line * ts).put("top", top)
            .apply { if (spacing != 0.0) put("spacing", spacing); if (maxLines > 0) put("maxLines", maxLines); if (align.isNotEmpty()) put("align", align) }

    private fun arr(vararg o: JSONObject) = JSONArray().also { a -> o.forEach { a.put(it) } }
    private val muted = "#A6FFFFFF"
    private val mutedSoft = "#8CFFFFFF"

    private fun card(key: String?, children: JSONArray, pad: Double = if (phone) 10.0 else 11.25, top: Double = 0.0) =
        JSONObject().put("type", "box").put("pad", pad).put("radius", 9.0).put("fill", "#0AFFFFFF").put("border", 0.5).put("borderColor", "#1AFFFFFF").put("gap", 0)
            .put("top", top).put("children", children).apply { if (key != null) put("key", key) }

    private fun heading(label: String, accent: String, top: Double) =
        JSONObject().put("type", "row").put("widths", JSONArray().put(if (phone) 5.5 else 10.34).put(0.0)).put("gap", if (phone) 3.0 else 6.3).put("vcenter", true).put("top", top).put("children", arr(
            JSONObject().put("type", "icon").put("url", "play").put("iw", if (phone) 5.5 else 10.34).put("ih", if (phone) 5.5 else 10.34).put("color", rgba(accent, 1.0)),
            text(label, if (phone) 7.4 else 13.05, if (phone) 700 else 800, "#FFFFFFFF", if (phone) 10.0 else 15.66, spacing = if (phone) 0.0 else 0.01)))

    private fun bars(rows: List<Triple<String, Double, String>>) = JSONObject().put("type", "bars").put("stacked", true).put("size", 8.25 * ts).put("rowH", if (phone) 22.0 else 24.75).put("barH", if (phone) 4.0 else 4.5)
        .put("rows", JSONArray().also { a -> rows.forEach { (l, v, d) -> a.put(JSONObject().put("label", l).put("value", v).put("display", d)) } })

    private fun section(title: String, key: String, rows: List<Triple<String, Double, String>>, accent: String): JSONObject =
        JSONObject().put("type", "stack").put("gap", 0).put("children", arr(heading(title, accent, 0.0),
            card(key, arr(bars(rows)), top = if (phone) 4.5 else 5.5)))

    private fun threeUp(children: List<JSONObject>, top: Double) =
        if (phone) JSONObject().put("type", "stack").put("gap", 13.5).put("top", top).put("children", JSONArray().also { a -> children.forEach { a.put(it) } })
        else JSONObject().put("type", "row").put("cols", 3).put("fixed", true).put("gap", 11.25).put("top", top + 1.0)
            .put("vcenter", false).put("children", JSONArray().also { a -> children.forEach { a.put(it) } })

    private val railW get() = if (phone) 59.0 else 110.0

    private fun railCards(cards: JSONArray, captions: Boolean): JSONArray {
        val out = JSONArray()
        for (i in 0 until cards.length()) {
            val c = cards.getJSONObject(i)
            val ring = JSONObject().put("type", "box").put("key", "rail~" + c.optString("key")).put("radius", 4.0).put("pad", 0.0).put("children", arr(
                JSONObject().put("type", "image").put("url", c.optString("img")).put("iw", railW).put("ih", railW * 1.5).put("radius", 3.0)
                    .apply { if (c.optBoolean("watched", false)) put("badge", "tick") }))
            val kids = arr(ring)
            if (captions) {
                kids.put(text(c.optString("title"), if (phone) 7.9 else 7.65, if (phone) 700 else 500, "#FFFFFFFF", if (phone) 9.6 else 9.5, top = if (phone) 3.0 else 5.0, maxLines = 2))
                if (c.optString("year").isNotEmpty()) kids.put(text(c.optString("year"), 6.3, if (phone) 600 else 500, "#B3FFFFFF", if (phone) 8.0 else 11.5, top = if (phone) 2.0 else 1.0))
            }
            out.put(JSONObject().put("type", "stack").put("gap", 0).put("children", kids))
        }
        return out
    }

    private fun rail(title: String, cards: JSONArray, accent: String, top: Double, note: String = ""): List<JSONObject> {
        val out = ArrayList<JSONObject>()
        out.add(heading(title, accent, top))
        out.add(JSONObject().put("type", "hscroll").put("colW", railW).put("gap", 10.5).put("top", if (phone) 10.0 else 17.5).apply { if (!phone) put("minH", 212.5) }.put("children", railCards(cards, true)))
        if (note.isNotEmpty()) out.add(text(note, 6.75, 400, mutedSoft, 9.0, top = if (phone) 5.0 else 2.0))
        return out
    }

    private fun cardOf(f: WatchInsights.Favourite, img: String) = JSONObject().put("key", f.item.optString("ratingKey")).put("img", f.item.optString("img"))
        .put("title", f.item.optString("title")).put("year", Js.str(f.item.opt("year"))).put("watched", f.item.optBoolean("watched", false)).also { _ -> img.length }

    /** `groupHistory`: the newest 240 watched titles under Today / Yesterday / This week / This month, then one group per month. */
    fun groupHistory(items: List<JSONObject>, strings: Map<String, String>, locale: String, nowMs: Long, zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): JSONArray {
        val loc = java.util.Locale.forLanguageTag(locale.ifEmpty { "en" })
        val now = java.time.Instant.ofEpochMilli(nowMs).atZone(zone)
        val today = now.toLocalDate().atStartOfDay(zone).toInstant().toEpochMilli()
        val day = 86_400_000L
        val recent = items.filter { Js.number(it.opt("lastViewedAt")).let { v -> !v.isNaN() && v > 0 } }
            .sortedByDescending { Js.number(it.opt("lastViewedAt")) }.take(240)
        val out = JSONArray()
        var lastLabel: String? = null
        var cards = JSONArray()
        for (item in recent) {
            val at = Js.number(item.opt("lastViewedAt")).toLong()
            val d = java.time.Instant.ofEpochMilli(at).atZone(zone)
            val label = when {
                at >= today -> strings["historyToday"].orEmpty()
                at >= today - day -> strings["historyYesterday"].orEmpty()
                at >= today - 6 * day -> strings["historyThisWeek"].orEmpty()
                d.year == now.year && d.monthValue == now.monthValue -> strings["historyThisMonth"].orEmpty()
                else -> java.time.format.DateTimeFormatter.ofPattern("LLLL yyyy", loc).format(d)
            }
            if (label != lastLabel) { cards = JSONArray(); out.put(JSONObject().put("label", label).put("cards", cards)); lastLabel = label }
            cards.put(JSONObject().put("key", item.optString("ratingKey")).put("img", item.optString("img")).put("title", item.optString("title"))
                .put("year", if (item.has("year") && !item.isNull("year")) Js.str(item.opt("year")) else "").put("watched", item.optBoolean("watched", false)))
        }
        return out
    }

    fun page(items: List<JSONObject>, strings: Map<String, String>, locale: String, extras: JSONObject, nowMs: Long = System.currentTimeMillis(), zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): JSONObject {
        phone = extras.optBoolean("phone", false)
        val s = { k: String -> strings[k].orEmpty() }
        val accent = extras.optString("accent", NativeTheme.spaced(NativeTheme.accent))
        val ins = WatchInsights.build(items, nowMs, locale)
        val blocks = JSONArray()
        when (extras.optString("state")) {
            "loading" -> return wrap(loading(s("navInsights")), extras, accent)
            "failed" -> return wrap(failed(extras.optString("message"), extras.optString("retry")), extras, accent)
        }
        blocks.put(text(s("navInsights"), 13.0, 900, "#FFFFFFFF", 16.0))
        if (ins.titles > 0) blocks.put(text(fill(s("insightsBasedOn"), "count" to ins.titles) + " " + s("insightsSelectHint"), 8.2, 400, muted, 11.0, top = 3.25))
        if (extras.optBoolean("readingMore", false)) blocks.put(text(s("insightsReadingMore"), 7.9, 400, muted, 11.0, top = tg))
        if (extras.optBoolean("incomplete", false) && !extras.optBoolean("readingMore", false)) {
            blocks.put(JSONObject().put("type", "row").put("widths", JSONArray().put(0.0).put(70.0)).put("gap", 8.0).put("vcenter", true).put("top", tg)
                .put("children", arr(text(s("insightsIncomplete"), 7.9, 400, "#FFFEF3C7", 11.0),
                    JSONObject().put("type", "box").put("key", "retry").put("pad", 5.0).put("radius", 6.0).put("fill", "#1AFFFFFF")
                        .put("children", arr(text(s("insightsTryAgain"), 7.9, 700, "#FFFFFFFF", 11.0, align = "center"))))))
        }
        if (ins.titles == 0) {
            blocks.put(text(s("insightsEmpty"), 9.0, 700, muted, 12.0, top = 20.0))
            return wrap(blocks, extras, accent)
        }
        val hoursText = if (ins.hours >= 100) Math.floor(ins.hours + 0.5).toLong().toString() else WatchInsights.fmt(ins.hours)
        fun tile(key: String, value: String, label: String, hint: String = ""): JSONObject {
            val kids = arr(text(value, if (phone) 20.0 else 20.0, 900, "#FFFFFFFF", 20.0).put("tnum", true), text(label, 8.3, 700, "#FFFFFFFF", 11.5, top = 2.25))
            if (hint.isNotEmpty()) kids.put(text(hint, 7.1, 400, "#FFFFFFFF", 9.0, top = 2.25))
            return card("tile~$key", kids)
        }
        blocks.put(JSONObject().put("type", "row").put("cols", if (phone) 2 else 6).put("fixed", true).put("gap", 6.75).put("top", tg).put("children", arr(
            tile("hours", hoursText, s("insightsHours"), s("insightsEstimate")),
            tile("titles", ins.titles.toString(), s("insightsTitles")),
            tile("episodes", ins.episodes.toString(), s("insightsEpisodes")),
            tile("movies", ins.movies.toString(), s("insightsMovies")),
            tile("showsFinished", ins.showsFinished.toString(), s("insightsShowsFinished"), fill(s("insightsShowsStarted"), "count" to ins.showsInProgress)),
            tile("rewatches", ins.rewatches.toString(), s("insightsRewatches")))))

        val three = ArrayList<JSONObject>()
        if (ins.genres.isNotEmpty()) three.add(section(s("insightsGenres"), "card~genres", ins.genres.map { Triple(it.name, it.hours, fill(s("insightsHoursShort"), "count" to WatchInsights.fmt(it.hours))) }, accent))
        if (ins.decades.isNotEmpty()) three.add(section(s("insightsDecades"), "card~decades", ins.decades.map { Triple(it.first, it.second.toDouble(), it.second.toString()) }, accent))
        if (ins.studios.isNotEmpty()) three.add(section(s("insightsStudios"), "card~studios", ins.studios.map { Triple(it.first, it.second.toDouble(), it.second.toString()) }, accent))
        if (three.isNotEmpty()) blocks.put(threeUp(three, tg))
        val more = ArrayList<JSONObject>()
        if (ins.certificates.isNotEmpty()) more.add(section(s("insightsCertificates"), "card~certificates", ins.certificates.map { Triple(it.first, it.second.toDouble(), it.second.toString()) }, accent))
        if (ins.countries.isNotEmpty()) more.add(section(s("insightsCountries"), "card~countries", ins.countries.map { Triple(it.first, it.second.toDouble(), it.second.toString()) }, accent))
        if (more.isNotEmpty()) blocks.put(threeUp(more, tg))

        // when you watch
        fun columns(label: String, rows: List<Triple<String, Double, Boolean>>) = JSONObject().put("type", "stack").put("gap", 0).put("children", arr(
            text(label.uppercase(), 6.75, 900, muted, 9.0, spacing = 0.1),
            JSONObject().put("type", "columns").put("h", 48.0).put("size", 6.3).put("top", 4.5).put("rows", JSONArray().also { a ->
                rows.forEach { (l, v, hot) -> a.put(JSONObject().put("label", l).put("value", v).put("hot", hot)) } })))
        val weekdayNames = (0..6).map { java.time.DayOfWeek.of(if (it == 0) 7 else it).getDisplayName(java.time.format.TextStyle.SHORT, java.util.Locale.forLanguageTag(locale.ifEmpty { "en" })) }
        val partNames = listOf(s("insightsMorning"), s("insightsAfternoon"), s("insightsEvening"), s("insightsNight"))
        val whenCols = threeUp(listOf(
            columns(s("insightsWeekdays"), ins.weekdays.mapIndexed { d, v -> Triple(weekdayNames[d], v.toDouble(), d == ins.peakWeekday) }),
            columns(s("insightsTimeOfDay"), ins.partsOfDay.mapIndexed { p, v -> Triple(partNames[p], v.toDouble(), p == ins.peakPart) }),
            columns(s("insightsMonths"), ins.months.map { Triple(it.label, it.titles.toDouble(), false) })), 0.0).put("gap", 18.0)
        blocks.put(JSONObject().put("type", "stack").put("gap", 0).put("top", if (phone) tg else tg + 1.5).put("children", arr(heading(s("insightsWhen"), accent, 0.0),
            card("card~when", arr(whenCols, text(s("insightsWhenNote"), 6.75, 400, mutedSoft, 9.0, top = 9.0)), top = 4.5))))

        // facts
        if (ins.facts.isNotEmpty()) {
            blocks.put(heading(s("insightsFacts"), accent, tg))
            fun factSub(f: WatchInsights.Fact): String = when (f.id) {
                "days" -> s("insightsFactDays")
                "busiestMonth", "topGenre", "peakHour", "topStudio", "avgRating", "avgRuntime" -> fill(s("insightsTitlesShort"), "count" to f.detail)
                "longestShow" -> fill(s("insightsHoursShort"), "count" to f.detail)
                "binge" -> fill(s("insightsEpisodesShort"), "count" to f.detail)
                "rewatch" -> fill(s("insightsPlaysShort"), "count" to f.detail)
                else -> f.detail
            }
            ins.facts.chunked(if (phone) 2 else 4).forEachIndexed { i, row ->
                blocks.put(JSONObject().put("type", "row").put("cols", if (phone) 2 else 4).put("fixed", true).put("gap", if (phone) 6.75 else 6.5).put("top", if (phone) (if (i == 0) 4.5 else 6.75) else (if (i == 0) 6.0 else 6.5)).put("children",
                    JSONArray().also { a -> row.forEach { f ->
                        a.put(card("fact~" + f.id, arr(text(s("insightsFact_" + f.id).uppercase(), 6.75, 900, if (phone) muted else "#FFFFFFFF", 9.0, spacing = 0.1),
                            text(f.value, 13.5, 900, "#FFFFFFFF", if (phone) 16.0 else 18.0, top = if (phone) 2.25 else 2.5, maxLines = 1), text(factSub(f), if (phone) 7.9 else 7.875, 400, muted, if (phone) 11.0 else 11.25, top = if (phone) 2.25 else 3.0, maxLines = if (phone) 2 else 1))))
                    } }))
            }
        }

        // favourites
        val epsLabel = { f: WatchInsights.Favourite -> fill(s("insightsEpisodesShort"), "count" to f.episodes) }
        val playsLabel = { f: WatchInsights.Favourite -> fill(s("insightsPlaysShort"), "count" to f.plays) }
        val ratedLabel = { f: WatchInsights.Favourite -> String.format("%.1f/10", Js.number(f.item.opt("userRating")).let { if (it.isNaN()) 0.0 else it }) }
        fun fav(title: String, rows: List<WatchInsights.Favourite>, badge: (WatchInsights.Favourite) -> String) {
            if (rows.isEmpty()) return
            val cards = JSONArray().also { a -> rows.forEach { a.put(cardOf(it, "")) } }
            rail(title, cards, accent, tg, rows.take(4).joinToString("   |   ") { it.item.optString("title") + " · " + badge(it) }).forEach { blocks.put(it) }
        }
        fav(s("insightsTopShows"), ins.topShows, epsLabel)
        fav(s("insightsMostRewatched"), ins.topRewatched, playsLabel)
        fav(s("insightsTopRated"), ins.topRated, ratedLabel)

        // recent history, grouped by the page
        val groups = extras.optJSONArray("groups") ?: groupHistory(items, strings, locale, nowMs, zone)
        if (groups != null && groups.length() > 0) {
            blocks.put(text(s("insightsRecent"), 13.5, 900, "#FFFFFFFF", if (phone) 16.0 else 18.0, top = if (phone) 17.0 else 18.5))
            for (g in 0 until groups.length()) {
                val gr = groups.getJSONObject(g)
                rail(gr.optString("label"), gr.getJSONArray("cards"), accent, tg).forEach { blocks.put(it) }
            }
        }
        return wrap(blocks, extras, accent)
    }

    private fun grey(h: Double, top: Double = 0.0) = JSONObject().put("type", "box").put("minH", h).put("radius", 3.0).put("fill", "#1AFFFFFF").put("pad", 0.0)
        .put("top", top).put("children", JSONArray())

    /** The placeholder page while the history is read: the heading and grey boxes where the tiles, cards and charts will be. */
    private fun loading(title: String): JSONArray {
        val blocks = JSONArray()
        blocks.put(text(title, 13.0, 900, "#FFFFFFFF", 16.0))
        blocks.put(JSONObject().put("type", "row").put("cols", 6).put("fixed", true).put("gap", 6.75).put("top", tg).put("children", JSONArray().also { a ->
            repeat(6) { a.put(card(null, arr(grey(16.0), grey(4.0, top = 6.0)))) } }))
        fun bars() = card(null, JSONArray().also { a -> listOf(0.9, 0.7, 0.55, 0.4, 0.3).forEachIndexed { i, _ -> a.put(grey(4.0, top = if (i == 0) 0.0 else 12.0)) } })
        blocks.put(JSONObject().put("type", "row").put("cols", 3).put("fixed", true).put("gap", 11.25).put("top", tg).put("children", arr(bars(), bars(), bars())))
        blocks.put(card(null, arr(grey(48.0)), top = tg))
        return blocks
    }

    /** The failed state: the message and a Try again box (the same `retry` key the incomplete banner uses). */
    private fun failed(message: String, retry: String): JSONArray = arr(
        text(message, 11.0, 700, "#FFFFFFFF", 14.0, top = 70.0, align = "center"),
        JSONObject().put("type", "box").put("key", "retry").put("pad", 8.0).put("radius", 6.0).put("fill", NativeTheme.hexA(NativeTheme.gold)).put("hug", true).put("align", "center").put("top", 12.0)
            .put("children", arr(text(retry, 8.5, 700, "#FF111111", 11.0, align = "center"))))

    private fun wrap(blocks: JSONArray, extras: JSONObject, accent: String): JSONObject {
        // Phone: the web page's Back link, as a box on top of the page (`insights-back`).
        if (phone) {
            val head = JSONArray().put(JSONObject().put("type", "box").put("key", "insights-back").put("hug", true).put("pad", 4.0).put("radius", 6.0).put("top", 0.0)
                .put("children", arr(text("←   " + extras.optString("backLabel", "Back"), 8.9, 700, "#B3FFFFFF", 11.0))))
            for (i in 0 until blocks.length()) head.put(blocks.get(i))
            return wrapBlocks(head, extras, accent)
        }
        return wrapBlocks(blocks, extras, accent)
    }

    private fun wrapBlocks(blocks: JSONArray, extras: JSONObject, accent: String) =
        JSONObject().put("vw", if (phone) extras.optDouble("vw", 195.0) else BrowseLayout.TV_VW).put("padL", if (phone) 8.0 else if (extras.optBoolean("menuOpen", false)) 178.5 else 61.0).put("padT", if (phone) 0.5 else 14.0).put("padR", if (phone) 8.0 else 14.0)
            .put("bottomPad", if (phone) 60.0 else 40.0).put("gap", 0).put("accent", rgba(accent, 1.0)).put("blocks", blocks)
            .apply { extras.optString("focusKey", "").takeIf { it.isNotEmpty() }?.let { put("focus", it) } }
}
