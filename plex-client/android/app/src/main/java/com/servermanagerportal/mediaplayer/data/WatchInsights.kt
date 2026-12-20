package com.servermanagerportal.mediaplayer.data

import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * `watchInsights.ts` in Kotlin: the numbers on the Insights page, built from what each watched title says about itself
 * (plays, last watched, run time, genres). One point per title for times of day and months (the title's LAST watch).
 */
class WatchInsights private constructor() {
    data class Row(val name: String, val titles: Int, val hours: Double)
    data class Favourite(val item: JSONObject, val episodes: Int, val plays: Int, val hours: Double)
    data class Fact(val id: String, val value: String, val detail: String)
    data class Month(val key: String, val label: String, val titles: Int)

    var titles = 0; var movies = 0; var shows = 0; var showsFinished = 0; var showsInProgress = 0; var episodes = 0; var rewatches = 0
    var hours = 0.0; var days = 0.0
    var genres: List<Row> = emptyList()
    var decades: List<Pair<String, Int>> = emptyList()
    var studios: List<Pair<String, Int>> = emptyList()
    var certificates: List<Pair<String, Int>> = emptyList()
    var countries: List<Pair<String, Int>> = emptyList()
    var weekdays = IntArray(7)
    var partsOfDay = IntArray(4)
    var months: List<Month> = emptyList()
    var topShows: List<Favourite> = emptyList()
    var topRewatched: List<Favourite> = emptyList()
    var topRated: List<Favourite> = emptyList()
    var facts: List<Fact> = emptyList()
    var peakWeekday: Int? = null
    var peakPart: Int? = null
    var all: List<Favourite> = emptyList()
    var hourly = IntArray(24)
    var busiestMonthKey = ""

    companion object {
        private const val DEFAULT_EPISODE_MS = 45 * 60_000.0
        private const val HOUR_MS = 3_600_000.0

        private fun num(v: Any?): Double = Js.number(v).let { if (it.isNaN() || it.isInfinite()) 0.0 else it }
        private fun str(v: Any?) = Js.str(v)
        private fun isShow(i: JSONObject) = str(i.opt("type")) == "show"
        private fun isMovie(i: JSONObject) = str(i.opt("type")) == "movie"
        private fun round1(v: Double) = Math.floor(v * 10 + 0.5) / 10

        /** A JS number as text: whole numbers without ".0". */
        fun fmt(v: Double): String = if (v == Math.floor(v) && Math.abs(v) < 1e15) v.toLong().toString() else v.toString()

        /** `watchedFor`: episodes, plays and milliseconds for one title. */
        fun watchedFor(item: JSONObject): Triple<Int, Int, Double> {
            if (isShow(item)) {
                val viewed = num(item.opt("viewedLeafCount"))
                val eps = Math.max(0.0, if (viewed != 0.0) viewed else if (item.opt("watched") == true) num(item.opt("leafCount")) else 0.0)
                val each = if (num(item.opt("durationMs")) > 0) num(item.opt("durationMs")) else DEFAULT_EPISODE_MS
                return Triple(eps.toInt(), eps.toInt(), eps * each)
            }
            val vc = num(item.opt("viewCount"))
            val plays = Math.max(1.0, if (vc != 0.0) vc else 1.0)
            return Triple(0, plays.toInt(), plays * num(item.opt("durationMs")))
        }

        private fun partOfDay(h: Int) = if (h in 5..11) 0 else if (h in 12..16) 1 else if (h in 17..21) 2 else 3

        private fun peak(values: IntArray): Int? {
            var best = -1
            var at: Int? = null
            values.forEachIndexed { i, v -> if (v > best) { best = v; at = i } }
            return if (best > 0) at else null
        }

        /** Plex tags some titles with an ISO code ("Gbr") and others with the name ("United Kingdom"): count them as one country. */
        fun countryName(raw: String): String {
            val t = raw.trim()
            if (t.length != 3 || !t.all { it.isLetter() }) return t
            return when (val up = t.uppercase()) {
                "GBR" -> "United Kingdom"
                "USA" -> "United States of America"
                else -> java.util.Locale.getISOCountries().firstOrNull { java.util.Locale("", it).isO3Country == up }?.let { java.util.Locale("", it).getDisplayCountry(java.util.Locale.ENGLISH) } ?: t
            }
        }

        private fun rank(map: Map<String, Int>, count: Int) = map.entries.sortedByDescending { it.value }.take(count).map { it.key to it.value }

        private fun hm(ms: Double): String { val m = Math.floor(ms / 60_000 + 0.5).toInt(); return "${m / 60}h ${m % 60}m" }

        fun build(raw: List<JSONObject>, nowMs: Long = System.currentTimeMillis(), locale: String = "en", zone: ZoneId = ZoneId.systemDefault()): WatchInsights {
            val out = WatchInsights()
            val loc = Locale.forLanguageTag(locale.ifEmpty { "en" })
            val seen = HashSet<String>()
            val items = ArrayList<JSONObject>()
            for (item in raw) {
                if (!(isMovie(item) || isShow(item))) continue
                if (!(num(item.opt("lastViewedAt")) > 0)) continue
                if (!seen.add(str(item.opt("serverId")) + ":" + str(item.opt("ratingKey")))) continue
                items.add(item)
            }
            val genreMap = LinkedHashMap<String, DoubleArray>() // titles, hours
            val decadeMap = HashMap<Int, Int>()
            val studioMap = LinkedHashMap<String, Int>()
            val certMap = LinkedHashMap<String, Int>()
            val countryMap = LinkedHashMap<String, Int>()
            val weekdays = IntArray(7); val parts = IntArray(4); val hourly = IntArray(24)
            val monthCounts = LinkedHashMap<String, Int>()
            val favs = ArrayList<Favourite>()
            var totalMs = 0.0
            for (item in items) {
                val (eps, plays, ms) = watchedFor(item)
                totalMs += ms
                if (isMovie(item)) { out.movies++; if (plays > 1) out.rewatches++ }
                else {
                    out.shows++; out.episodes += eps
                    val total = num(item.opt("leafCount"))
                    if (total > 0 && eps >= total) out.showsFinished++ else out.showsInProgress++
                }
                favs.add(Favourite(item, eps, plays, ms / HOUR_MS))
                val gs = item.optJSONArray("genres")
                if (gs != null) for (i in 0 until gs.length()) {
                    val name = str(gs.opt(i)).trim()
                    if (name.isEmpty()) continue
                    val row = genreMap.getOrPut(name) { DoubleArray(2) }
                    row[0] += 1.0; row[1] += ms / HOUR_MS
                }
                val year = num(item.opt("year"))
                if (year >= 1900) { val d = Math.floor(year / 10).toInt() * 10; decadeMap[d] = (decadeMap[d] ?: 0) + 1 }
                str(item.opt("studio")).trim().takeIf { it.isNotEmpty() }?.let { studioMap[it] = (studioMap[it] ?: 0) + 1 }
                str(item.opt("contentRating")).trim().takeIf { it.isNotEmpty() }?.let { certMap[it] = (certMap[it] ?: 0) + 1 }
                val cs = item.optJSONArray("countries")
                if (cs != null) for (i in 0 until cs.length()) countryName(str(cs.opt(i))).takeIf { it.isNotEmpty() }?.let { countryMap[it] = (countryMap[it] ?: 0) + 1 }
                val at = Instant.ofEpochMilli(num(item.opt("lastViewedAt")).toLong()).atZone(zone)
                weekdays[at.dayOfWeek.value % 7]++
                parts[partOfDay(at.hour)]++
                hourly[at.hour]++
                val mk = String.format("%04d-%02d", at.year, at.monthValue)
                monthCounts[mk] = (monthCounts[mk] ?: 0) + 1
            }
            val base = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate().withDayOfMonth(1)
            out.months = (11 downTo 0).map { back ->
                val d: LocalDate = base.minusMonths(back.toLong())
                val key = String.format("%04d-%02d", d.year, d.monthValue)
                Month(key, DateTimeFormatter.ofPattern("LLL", loc).format(d), monthCounts[key] ?: 0)
            }
            out.genres = genreMap.entries.sortedWith(compareByDescending<Map.Entry<String, DoubleArray>> { it.value[1] }.thenByDescending { it.value[0] })
                .take(6).map { Row(it.key, it.value[0].toInt(), round1(it.value[1])) }
            out.decades = decadeMap.entries.sortedBy { it.key }.map { "${it.key}s" to it.value }
            out.studios = rank(studioMap, 5)
            out.certificates = rank(certMap, 6)
            out.countries = rank(countryMap, 6)
            out.topShows = favs.filter { isShow(it.item) && it.episodes > 0 }.sortedByDescending { it.hours }.take(8)
            out.topRewatched = favs.filter { isMovie(it.item) && it.plays > 1 }
                .sortedWith(compareByDescending<Favourite> { it.plays }.thenByDescending { num(it.item.opt("lastViewedAt")) }).take(8)
            out.topRated = favs.filter { num(it.item.opt("userRating")) > 0 }
                .sortedWith(compareByDescending<Favourite> { num(it.item.opt("userRating")) }.thenByDescending { num(it.item.opt("lastViewedAt")) }).take(8)
            out.titles = items.size
            out.hours = round1(totalMs / HOUR_MS)
            out.days = round1(out.hours / 24)
            out.weekdays = weekdays; out.partsOfDay = parts
            out.all = favs; out.hourly = hourly
            out.peakWeekday = peak(weekdays); out.peakPart = peak(parts)

            val facts = ArrayList<Fact>()
            if (out.hours >= 24) facts.add(Fact("days", fmt(round1(out.hours / 24)), "insightsFactDays"))
            val movieRows = favs.filter { isMovie(it.item) }
            val dated = movieRows.filter { num(it.item.opt("year")) >= 1900 }
            if (dated.isNotEmpty()) {
                val oldest = dated.reduce { a, b -> if (num(b.item.opt("year")) < num(a.item.opt("year"))) b else a }
                facts.add(Fact("oldest", str(oldest.item.opt("year")), str(oldest.item.opt("title"))))
            }
            val timed = movieRows.filter { num(it.item.opt("durationMs")) > 0 }
            if (timed.isNotEmpty()) {
                val longest = timed.reduce { a, b -> if (num(b.item.opt("durationMs")) > num(a.item.opt("durationMs"))) b else a }
                facts.add(Fact("longest", hm(num(longest.item.opt("durationMs"))), str(longest.item.opt("title"))))
            }
            out.topShows.firstOrNull()?.let { facts.add(Fact("binge", str(it.item.opt("title")), it.episodes.toString())) }
            out.topRewatched.firstOrNull()?.let { facts.add(Fact("rewatch", str(it.item.opt("title")), it.plays.toString())) }
            val busiest = monthCounts.entries.sortedByDescending { it.value }.firstOrNull()
            out.busiestMonthKey = busiest?.key ?: ""
            if (busiest != null && busiest.value > 1) {
                val (y, m) = busiest.key.split("-").map { it.toInt() }
                facts.add(Fact("busiestMonth", DateTimeFormatter.ofPattern("LLLL yyyy", loc).format(LocalDate.of(y, m, 1)), busiest.value.toString()))
            }
            out.genres.firstOrNull()?.let { facts.add(Fact("topGenre", it.name, it.titles.toString())) }
            if (timed.isNotEmpty()) {
                val avg = timed.sumOf { num(it.item.opt("durationMs")) } / timed.size
                facts.add(Fact("avgRuntime", hm(avg), timed.size.toString()))
            }
            if (dated.isNotEmpty()) {
                val newest = dated.reduce { a, b -> if (num(b.item.opt("year")) > num(a.item.opt("year"))) b else a }
                facts.add(Fact("newest", str(newest.item.opt("year")), str(newest.item.opt("title"))))
            }
            peak(hourly)?.let { facts.add(Fact("peakHour", String.format("%02d:00", it), hourly[it].toString())) }
            out.studios.firstOrNull()?.let { facts.add(Fact("topStudio", it.first, it.second.toString())) }
            favs.filter { isShow(it.item) && it.hours > 0 }.sortedByDescending { it.hours }.firstOrNull()
                ?.let { facts.add(Fact("longestShow", str(it.item.opt("title")), fmt(round1(it.hours)))) }
            val rated = favs.filter { num(it.item.opt("userRating")) > 0 }
            if (rated.isNotEmpty()) {
                val avg = rated.sumOf { num(it.item.opt("userRating")) } / rated.size
                facts.add(Fact("avgRating", fmt(round1(avg)) + "/10", rated.size.toString()))
            }
            if (out.showsInProgress > 0) {
                val going = favs.filter { isShow(it.item) && !(num(it.item.opt("leafCount")) > 0 && it.episodes >= num(it.item.opt("leafCount"))) }
                    .sortedByDescending { num(it.item.opt("lastViewedAt")) }.firstOrNull()
                facts.add(Fact("inProgress", out.showsInProgress.toString(), str(going?.item?.opt("title"))))
            }
            out.facts = facts
            return out
        }
    }
}
