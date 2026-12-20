package com.servermanagerportal.mediaplayer.data

import com.servermanagerportal.mediaplayer.NativeTheme
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.util.Locale

/**
 * `insightDetails.ts` in Kotlin: what opens when a box on the Insights page is selected (the same data, one level deeper),
 * and the page spec for the shared native page container. Words come in as `strings` (the `mediaPlayerPage.*` keys without the
 * prefix, placeholders as `{name}`).
 */
class InsightDetails(private val strings: Map<String, String>, private val locale: String = "en", private val zone: ZoneId = ZoneId.systemDefault()) {
    data class Row(val id: String, val label: String, val value: String = "", val sub: String = "", val item: JSONObject? = null)
    data class Column(val label: String, val value: Double, val hot: Boolean = false)
    data class Section(val title: String, val rows: List<Row> = emptyList(), val columns: List<Column>? = null)
    data class Detail(val title: String, val lead: String, val stats: List<Pair<String, String>>, val sections: List<Section>)

    private val loc = Locale.forLanguageTag(locale.ifEmpty { "en" })
    private fun num(v: Any?): Double = Js.number(v).let { if (it.isNaN() || it.isInfinite()) 0.0 else it }
    private fun round1(v: Double) = Math.floor(v * 10 + 0.5) / 10
    private fun fmt(v: Double) = WatchInsights.fmt(v)
    private fun p(key: String, vararg vars: Pair<String, Any>): String {
        var out = strings[key].orEmpty()
        for ((k, v) in vars) out = out.replace("{$k}", if (v is Double) fmt(v) else v.toString())
        return out
    }
    private fun hoursText(h: Double) = p("insightsHoursShort", "count" to round1(h))
    private fun episodesText(n: Int) = p("insightsEpisodesShort", "count" to n)
    private fun playsText(n: Int) = p("insightsPlaysShort", "count" to n)
    private fun titlesText(n: Int) = p("insightsTitlesShort", "count" to n)
    private fun dateText(ms: Double) = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(loc).format(Instant.ofEpochMilli(ms.toLong()).atZone(zone))
    private fun runtimeText(ms: Double): String { val m = Math.floor(ms / 60_000 + 0.5).toInt(); return if (m >= 60) "${m / 60}h ${m % 60}m" else "${m}m" }
    private fun yearText(r: WatchInsights.Favourite) = if (num(r.item.opt("year")) != 0.0) Js.str(r.item.opt("year")) else ""

    private fun isShow(r: WatchInsights.Favourite) = Js.str(r.item.opt("type")) == "show"
    private fun isMovie(r: WatchInsights.Favourite) = Js.str(r.item.opt("type")) == "movie"
    private fun recent(r: WatchInsights.Favourite) = num(r.item.opt("lastViewedAt"))
    private fun leaf(r: WatchInsights.Favourite) = num(r.item.opt("leafCount"))
    private fun dur(r: WatchInsights.Favourite) = num(r.item.opt("durationMs"))
    private fun finished(r: WatchInsights.Favourite) = leaf(r) > 0 && r.episodes >= leaf(r)
    private fun list(a: JSONArray?) = if (a == null) emptyList() else (0 until a.length()).map { Js.str(a.opt(it)) }
    private fun List<WatchInsights.Favourite>.byHours() = sortedByDescending { it.hours }
    private fun List<WatchInsights.Favourite>.byRecent() = sortedByDescending { recent(it) }

    private fun row(r: WatchInsights.Favourite, value: String, sub: String = "") =
        Row("${Js.str(r.item.opt("serverId"))}:${Js.str(r.item.opt("ratingKey"))}", Js.str(r.item.opt("title")), value, sub, r.item)
    private fun timeRow(r: WatchInsights.Favourite) = row(r, hoursText(r.hours), if (isShow(r)) episodesText(r.episodes) else playsText(r.plays))

    fun build(kind: String, ins: WatchInsights): Detail {
        val all = ins.all
        val movies = all.filter { isMovie(it) }
        val shows = all.filter { isShow(it) }
        val movieHours = movies.sumOf { it.hours }
        val showHours = shows.sumOf { it.hours }
        fun dayName(day: Int) = java.time.DayOfWeek.of(if (day == 0) 7 else day).getDisplayName(TextStyle.FULL, loc)
        when (kind) {
            "hours" -> return Detail(p("insightsHours"), p("insightsDetHoursLead", "days" to ins.days, "films" to Math.floor(ins.hours / 2 + 0.5).toLong()),
                listOf(p("insightsDetFilms") to hoursText(movieHours), p("insightsDetSeries") to hoursText(showHours),
                    p("insightsDetAveragePerTitle") to if (ins.titles > 0) runtimeText(ins.hours * 3_600_000 / ins.titles) else "-"),
                listOf(Section(p("insightsDetWhereTime"), all.byHours().take(12).map { timeRow(it) })))
            "titles" -> return Detail(p("insightsTitles"), p("insightsDetTitlesLead", "movies" to ins.movies, "shows" to ins.shows),
                listOf(p("insightsMovies") to ins.movies.toString(), p("insightsDetSeries") to ins.shows.toString(),
                    p("insightsShowsFinished") to ins.showsFinished.toString(), p("insightsDetInProgress") to ins.showsInProgress.toString()),
                listOf(Section(p("insightsDetRecentTitles"), all.byRecent().take(12).map { row(it, dateText(recent(it)), yearText(it)) })))
            "episodes" -> {
                val withEps = shows.filter { it.episodes > 0 }
                val avg = if (withEps.isNotEmpty()) Math.floor(ins.episodes.toDouble() / withEps.size + 0.5).toInt() else 0
                return Detail(p("insightsEpisodes"), p("insightsDetEpisodesLead", "shows" to withEps.size, "average" to avg),
                    listOf(p("insightsEpisodes") to ins.episodes.toString(), p("insightsDetSeries") to withEps.size.toString(), p("insightsDetPerSeries") to avg.toString()),
                    listOf(Section(p("insightsDetMostEpisodes"), withEps.sortedByDescending { it.episodes }.take(15)
                        .map { row(it, episodesText(it.episodes), if (leaf(it) > 0) p("insightsDetOfTotal", "count" to fmt(leaf(it))) else "") })))
            }
            "movies" -> {
                val timed = movies.filter { dur(it) > 0 }
                val avg = if (timed.isNotEmpty()) timed.sumOf { dur(it) } / timed.size else 0.0
                return Detail(p("insightsMovies"), p("insightsDetMoviesLead", "count" to ins.movies, "hours" to round1(movieHours)),
                    listOf(p("insightsMovies") to ins.movies.toString(), p("insightsDetTotalTime") to hoursText(movieHours),
                        p("insightsDetAverageRuntime") to if (avg > 0) runtimeText(avg) else "-", p("insightsRewatches") to ins.rewatches.toString()),
                    listOf(Section(p("insightsDetLongest"), timed.sortedByDescending { dur(it) }.take(6).map { row(it, runtimeText(dur(it)), yearText(it)) }),
                        Section(p("insightsDetShortest"), timed.sortedBy { dur(it) }.take(6).map { row(it, runtimeText(dur(it)), yearText(it)) })))
            }
            "showsFinished" -> {
                val done = shows.filter { finished(it) }
                val going = shows.filter { !finished(it) && it.episodes > 0 }
                return Detail(p("insightsShowsFinished"), p("insightsDetFinishedLead", "finished" to done.size, "going" to going.size),
                    listOf(p("insightsShowsFinished") to done.size.toString(), p("insightsDetInProgress") to going.size.toString()),
                    listOf(Section(p("insightsDetFinishedList"), done.byRecent().take(15).map { row(it, episodesText(it.episodes)) }),
                        Section(p("insightsDetStillGoing"), going.byRecent().take(15).map {
                            val total = leaf(it)
                            row(it, if (total > 0) "${it.episodes}/${fmt(total)}" else episodesText(it.episodes), if (total > 0) "${Math.floor(it.episodes / total * 100 + 0.5).toInt()}%" else "")
                        })))
            }
            "rewatches" -> {
                val again = movies.filter { it.plays > 1 }.sortedWith(compareByDescending<WatchInsights.Favourite> { it.plays }.thenByDescending { recent(it) })
                return Detail(p("insightsRewatches"), p("insightsDetRewatchLead", "count" to again.size),
                    listOf(p("insightsRewatches") to again.size.toString(), p("insightsDetExtraPlays") to again.sumOf { it.plays - 1 }.toString()),
                    listOf(Section(p("insightsDetMostRewatched"), again.take(15).map { row(it, playsText(it.plays), yearText(it)) })))
            }
            "genres" -> {
                val map = LinkedHashMap<String, DoubleArray>()
                for (r in all) for (name in list(r.item.optJSONArray("genres"))) { val g = map.getOrPut(name) { DoubleArray(2) }; g[0] += 1.0; g[1] += r.hours }
                val ranked = map.entries.sortedByDescending { it.value[1] }
                val top = ranked.take(3).map { it.key }
                return Detail(p("insightsGenres"), p("insightsDetGenresLead", "count" to ranked.size),
                    listOf(p("insightsDetGenreCount") to ranked.size.toString(), p("insightsDetTopGenre") to (top.firstOrNull() ?: "-")),
                    listOf(Section(p("insightsDetAllGenres"), ranked.take(20).map { Row("g:${it.key}", it.key, hoursText(it.value[1]), titlesText(it.value[0].toInt())) })) +
                        top.map { name -> Section(p("insightsDetMostIn", "name" to name), all.filter { list(it.item.optJSONArray("genres")).contains(name) }.byHours().take(3).map { timeRow(it) }) })
            }
            "decades" -> return Detail(p("insightsDecades"), p("insightsDetDecadesLead", "count" to ins.decades.size),
                ins.decades.sortedByDescending { it.second }.take(4).map { it.first to titlesText(it.second) },
                ins.decades.reversed().take(8).map { d ->
                    val decade = d.first.take(4).toDoubleOrNull() ?: 0.0
                    Section("${d.first} · ${titlesText(d.second)}", all.filter { num(it.item.opt("year")) >= decade && num(it.item.opt("year")) < decade + 10 }.byHours().take(3).map { timeRow(it) })
                })
            "studios" -> return named(p("insightsStudios"), p("insightsDetStudiosLead", "count" to ins.studios.size), ins.studios, all) { Js.str(it.item.opt("studio")).trim() }
            "certificates" -> return named(p("insightsCertificates"), p("insightsDetCertificatesLead", "count" to ins.certificates.size), ins.certificates, all) { Js.str(it.item.opt("contentRating")).trim() }
            "countries" -> return named(p("insightsCountries"), p("insightsDetCountriesLead", "count" to ins.countries.size), ins.countries, all, hasAny = true) { "" }
            "when" -> {
                val parts = listOf(p("insightsMorning"), p("insightsAfternoon"), p("insightsEvening"), p("insightsNight"))
                var busiest = 0
                ins.hourly.forEachIndexed { h, v -> if (v > ins.hourly[busiest]) busiest = h }
                return Detail(p("insightsWhen"), p("insightsWhenNote"),
                    listOf(p("insightsDetBusiestDay") to (ins.peakWeekday?.let { dayName(it) } ?: "-"), p("insightsDetBusiestPart") to (ins.peakPart?.let { parts[it] } ?: "-"),
                        p("insightsDetBusiestHour") to if (ins.hourly[busiest] > 0) String.format("%02d:00", busiest) else "-"),
                    listOf(Section(p("insightsDetByHour"), columns = ins.hourly.mapIndexed { h, v -> Column(h.toString(), v.toDouble(), h == busiest && v > 0) }),
                        Section(p("insightsDetByDay"), ins.weekdays.mapIndexed { d, v -> Row("d:$d", dayName(d), titlesText(v)) }),
                        Section(p("insightsMonths"), ins.months.filter { it.titles > 0 }.reversed().map { Row("m:${it.key}", it.label, titlesText(it.titles)) })))
            }
        }
        // fun facts
        val id = kind.removePrefix("fact:")
        val fact = ins.facts.firstOrNull { it.id == id }
        val title = p("insightsFact_$id")
        val lead = if (fact != null) (if (id == "days") p("insightsFactDays") else fact.value) else ""
        fun one(l: String, section: Section) = Detail(title, if (fact != null) l else "", emptyList(), listOf(section))
        val v = fact?.value.orEmpty(); val d = fact?.detail.orEmpty()
        fun n(s: String) = s.toIntOrNull() ?: 0
        return when (id) {
            "days" -> Detail(title, p("insightsDetHoursLead", "days" to ins.days, "films" to Math.floor(ins.hours / 2 + 0.5).toLong()),
                listOf(p("insightsDetDays") to fmt(ins.days), p("insightsDetHours") to Math.floor(ins.hours + 0.5).toLong().toString(),
                    p("insightsDetMinutes") to Math.floor(ins.hours * 60 + 0.5).toLong().toString()),
                listOf(Section(p("insightsDetWhereTime"), all.byHours().take(5).map { timeRow(it) })))
            "oldest" -> one("$v · $d", Section(p("insightsDetOldestList"), movies.filter { num(it.item.opt("year")) >= 1900 }.sortedBy { num(it.item.opt("year")) }.take(6).map { row(it, Js.str(it.item.opt("year")), playsText(it.plays)) }))
            "longest" -> one("$v · $d", Section(p("insightsDetLongest"), movies.filter { dur(it) > 0 }.sortedByDescending { dur(it) }.take(6).map { row(it, runtimeText(dur(it)), yearText(it)) }))
            "binge" -> one("$v · ${episodesText(n(d))}", Section(p("insightsDetMostEpisodes"), shows.filter { it.episodes > 0 }.sortedByDescending { it.episodes }.take(6).map { row(it, episodesText(it.episodes), hoursText(it.hours)) }))
            "rewatch" -> one("$v · ${playsText(n(d))}", Section(p("insightsDetMostRewatched"), movies.filter { it.plays > 1 }.sortedByDescending { it.plays }.take(6).map { row(it, playsText(it.plays)) }))
            "busiestMonth" -> one("$v · ${titlesText(n(d))}", Section(p("insightsDetThatMonth"), all.filter {
                val at = Instant.ofEpochMilli(recent(it).toLong()).atZone(zone)
                String.format("%04d-%02d", at.year, at.monthValue) == ins.busiestMonthKey
            }.byRecent().take(15).map { row(it, dateText(recent(it))) }))
            "topGenre" -> one("$v · ${titlesText(n(d))}", Section(p("insightsDetMostIn", "name" to v), all.filter { list(it.item.optJSONArray("genres")).contains(v) }.byHours().take(6).map { timeRow(it) }))
            "avgRuntime" -> one("$v · ${titlesText(n(d))}", Section(p("insightsDetLongest"), movies.filter { dur(it) > 0 }.sortedByDescending { dur(it) }.take(6).map { row(it, runtimeText(dur(it)), yearText(it)) }))
            "newest" -> one("$v · $d", Section(p("insightsDetNewestList"), movies.filter { num(it.item.opt("year")) >= 1900 }.sortedByDescending { num(it.item.opt("year")) }.take(6).map { row(it, Js.str(it.item.opt("year")), playsText(it.plays)) }))
            "peakHour" -> one("$v · ${titlesText(n(d))}", Section(p("insightsDetByHour"), columns = ins.hourly.mapIndexed { h, c -> Column(h.toString(), c.toDouble(), String.format("%02d:00", h) == v && c > 0) }))
            "topStudio" -> one("$v · ${titlesText(n(d))}", Section(p("insightsDetMostIn", "name" to v), all.filter { Js.str(it.item.opt("studio")).trim() == v }.byHours().take(6).map { timeRow(it) }))
            "longestShow" -> one("$v · ${hoursText(d.toDoubleOrNull() ?: 0.0)}", Section(p("insightsDetWhereTime"), shows.filter { it.hours > 0 }.byHours().take(6).map { timeRow(it) }))
            "avgRating" -> one("$v · ${titlesText(n(d))}", Section(p("insightsTopRated"), all.filter { num(it.item.opt("userRating")) > 0 }.sortedByDescending { num(it.item.opt("userRating")) }.take(8)
                .map { row(it, String.format(Locale.US, "%.1f/10", num(it.item.opt("userRating")))) }))
            "inProgress" -> one("$v · $d", Section(p("insightsDetStillGoing"), shows.filter { !finished(it) }.byRecent().take(10)
                .map { row(it, episodesText(it.episodes), if (leaf(it) > 0) p("insightsDetOfTotal", "count" to fmt(leaf(it))) else "") }))
            else -> Detail(title, lead, emptyList(), emptyList())
        }
    }

    private fun named(title: String, lead: String, rows: List<Pair<String, Int>>, all: List<WatchInsights.Favourite>, hasAny: Boolean = false, field: (WatchInsights.Favourite) -> String): Detail =
        Detail(title, lead, rows.take(4).map { it.first to titlesText(it.second) }, rows.take(6).map { (name, count) ->
            Section("$name · ${titlesText(count)}", all.filter { if (hasAny) list(it.item.optJSONArray("countries")).map { c -> WatchInsights.countryName(c) }.contains(name) else field(it) == name }.byHours().take(3).map { timeRow(it) })
        })

    // ----- the page for the shared native page container ---------------------------------

    private fun rgba(rgb: String): String {
        val q = rgb.trim().split(Regex("[ ,]+")).mapNotNull { it.toIntOrNull() }
        val (r, g, b) = if (q.size >= 3) Triple(q[0], q[1], q[2]) else NativeTheme.rgbOf(NativeTheme.gold)
        return String.format("#FF%02X%02X%02X", r, g, b)
    }
    private fun text(t: String, size: Double, weight: Int, color: String, line: Double, top: Double = 0.0, maxLines: Int = 0, align: String = "", spacing: Double = 0.0) =
        JSONObject().put("type", "text").put("text", t).put("size", size).put("weight", weight).put("color", color).put("line", line).put("top", top)
            .apply { if (maxLines > 0) put("maxLines", maxLines); if (align.isNotEmpty()) put("align", align); if (spacing != 0.0) put("spacing", spacing) }
    private fun arr(vararg o: JSONObject) = JSONArray().also { a -> o.forEach { a.put(it) } }

    /** `extras` ({phone, vw, backLabel}) switches to the phone page: no centred panel, a Back box (`detail-back`), two tiles a row, the sub line under the label. */
    fun page(detail: Detail, accent: String, extras: JSONObject = JSONObject()): JSONObject {
        val phone = extras.optBoolean("phone", false)
        val muted = "#A6FFFFFF"
        val blocks = JSONArray()
        if (phone) blocks.put(JSONObject().put("type", "box").put("key", "detail-back").put("hug", true).put("pad", 4.0).put("radius", 6.0).put("top", 0.0)
            .put("children", arr(text("←   " + extras.optString("backLabel", "Back"), 8.9, 700, "#B3FFFFFF", 11.0))))
        blocks.put(text(detail.title, 13.5, 900, "#FFFFFFFF", 17.0, maxLines = if (phone) 2 else 1))
        if (detail.lead.isNotEmpty()) blocks.put(text(detail.lead, 7.9, 400, muted, 11.0, top = 2.25, maxLines = if (phone) 4 else 2))
        if (detail.stats.isNotEmpty() && phone) {
            detail.stats.chunked(2).forEachIndexed { i, line ->
                val kids = JSONArray()
                line.forEach { (label, value) ->
                    kids.put(JSONObject().put("type", "box").put("pad", 8.0).put("radius", 6.0).put("fill", "#0AFFFFFF").put("border", 0.5).put("borderColor", "#1AFFFFFF").put("children",
                        arr(text(value, 13.5, 900, "#FFFFFFFF", 16.0, maxLines = 1), text(label, 6.75, 700, muted, 9.0, top = 1.5, maxLines = 1))))
                }
                if (line.size == 1) kids.put(JSONObject().put("type", "spacer").put("h", 1.0))
                blocks.put(JSONObject().put("type", "row").put("cols", 2).put("fixed", true).put("gap", 6.0).put("top", if (i == 0) 9.0 else 6.0).put("children", kids))
            }
        } else if (detail.stats.isNotEmpty()) {
            // hugging tiles like the web sheet: a fixed width each, then the rest of the row empty
            val widths = JSONArray().also { w -> detail.stats.forEach { _ -> w.put(84.0) }; w.put(0.0) }
            blocks.put(JSONObject().put("type", "row").put("widths", widths).put("gap", 6.0).put("top", 9.0).put("children", JSONArray().also { a ->
                detail.stats.forEach { (label, value) ->
                    a.put(JSONObject().put("type", "box").put("pad", 8.0).put("radius", 6.0).put("fill", "#0AFFFFFF").put("border", 0.5).put("borderColor", "#1AFFFFFF").put("children",
                        arr(text(value, 13.5, 900, "#FFFFFFFF", 16.0, maxLines = 1), text(label, 6.75, 700, muted, 9.0, top = 1.5, maxLines = 1))))
                }
                a.put(JSONObject().put("type", "spacer").put("h", 1.0))
            }))
        }
        detail.sections.forEachIndexed { si, s ->
            blocks.put(text(s.title.uppercase(), 6.75, 900, muted, 9.0, top = if (si == 0) 12.0 else 10.0, maxLines = 1, spacing = 0.1))
            s.columns?.let { cols ->
                blocks.put(JSONObject().put("type", "box").put("key", "cols~$si").put("pad", 6.0).put("radius", 5.0).put("top", 2.5).put("children", arr(
                    JSONObject().put("type", "columns").put("h", 36.0).put("size", 5.4).put("rows", JSONArray().also { a ->
                        cols.forEach { c -> a.put(JSONObject().put("label", c.label).put("value", c.value).put("hot", c.hot)) } }))))
            }
            val hasSub = s.rows.any { it.sub.isNotEmpty() }
            s.rows.forEachIndexed { ri, r ->
                val widths = JSONArray().put(0.0); if (hasSub && !phone) widths.put(70.0); widths.put(if (phone) 52.0 else 60.0)
                val kids = JSONArray()
                if (phone) kids.put(JSONObject().put("type", "stack").put("gap", 0).put("children", arr(text(r.label, 9.0, 700, "#FFFFFFFF", 12.0, maxLines = 1)).also { a ->
                    if (r.sub.isNotEmpty()) a.put(text(r.sub, 7.2, 400, muted, 9.5, top = 0.5, maxLines = 1)) }))
                else kids.put(text(r.label, 9.0, 700, "#FFFFFFFF", 12.0, maxLines = 1))
                if (hasSub && !phone) kids.put(text(r.sub, 7.5, 400, muted, 12.0, maxLines = 1))
                kids.put(text(r.value, 9.0, 400, "#E6FFFFFF", 12.0, maxLines = 1, align = "end"))
                val key = if (r.item != null) "row~$si~${r.id}" else "info~$si~$ri"
                blocks.put(JSONObject().put("type", "box").put("key", key).put("pad", 8.5).put("radius", 5.0).put("top", if (ri == 0 && s.columns == null) 2.5 else 0.0).put("children", arr(
                    JSONObject().put("type", "row").put("widths", widths).put("gap", 8.0).put("vcenter", true).put("children", kids))))
            }
        }
        // the web sheet is a centred dialog (about 1150px wide on the TV): one rounded panel holds everything
        if (phone) return JSONObject().put("vw", extras.optDouble("vw", 195.0)).put("padL", 8.0).put("padT", 0.5).put("padR", 8.0).put("bottomPad", 60.0).put("gap", 0)
            .put("accent", rgba(accent)).put("blocks", blocks).put("reset", true)
        val panel = JSONObject().put("type", "box").put("pad", 14.0).put("radius", 12.0).put("fill", "#FF0B1018").put("border", 0.5).put("borderColor", "#1AFFFFFF")
            .put("children", blocks)
        return JSONObject().put("vw", BrowseLayout.TV_VW).put("padL", 192.5).put("padT", 28.0).put("padR", 192.5).put("bottomPad", 40.0).put("gap", 0)
            .put("accent", rgba(accent)).put("blocks", arr(panel)).put("reset", true)
    }
}
