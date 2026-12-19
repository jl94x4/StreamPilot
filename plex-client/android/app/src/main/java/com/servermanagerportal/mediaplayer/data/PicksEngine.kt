package com.servermanagerportal.mediaplayer.data

import com.servermanagerportal.mediaplayer.NativeTheme
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

/**
 * What to Watch: ranks the titles in the user's own libraries for a mood, a time limit, a holiday or their taste. Pure logic: the
 * pool comes in as slim item objects (see [slim]), the taste from Insights, and the date from the caller, so it is testable.
 * Nothing leaves the device and no outside source is read: every signal is a Plex field (genres, rating, runtime, watch state,
 * date added, content rating, text) or the calendar.
 */
object PicksEngine {
    // ---- holidays ----------------------------------------------------------------------------------------------------------

    class Holiday(val id: String, val label: String, val words: List<String>, val genres: List<String> = emptyList(),
                  /** First and last day this year, or null when it is not date-driven (Auto windows come from [NativeTheme]). */
                  val span: ((Int) -> Pair<LocalDate, LocalDate>)? = null)

    private fun d(y: Int, m: Int, day: Int) = LocalDate.of(y, m, day)
    private fun nthThursday(year: Int, month: Int, n: Int): LocalDate {
        var day = d(year, month, 1)
        while (day.dayOfWeek.value != 4) day = day.plusDays(1)
        return day.plusWeeks((n - 1).toLong())
    }
    private fun easterDate(year: Int): LocalDate { val e = NativeTheme.easter(year); return d(year, e / 100, e % 100) }

    val holidays: List<Holiday> = listOf(
        Holiday("christmas", "Christmas", listOf("christmas", "xmas", "santa", "elf", "elves", "grinch", "reindeer", "scrooge", "nutcracker", "polar express", "frosty", "rudolph", "snowman", "jingle", "mistletoe", "holiday", "home alone", "love actually", "carol", "krampus", "north pole", "yuletide"),
            span = { y -> d(y, 11, 25) to d(y, 12, 26) }),
        Holiday("halloween", "Halloween", listOf("halloween", "haunted", "witch", "ghost", "zombie", "vampire", "werewolf", "pumpkin", "trick or treat", "spooky", "frankenstein", "dracula", "poltergeist", "seance", "scream", "slasher", "nightmare"), listOf("horror"),
            span = { y -> d(y, 10, 1) to d(y, 10, 31) }),
        Holiday("easter", "Easter", listOf("easter", "bunny", "rabbit", "egg hunt", "resurrection", "ten commandments", "prince of egypt", "peter rabbit"),
            span = { y -> easterDate(y).minusDays(14) to easterDate(y).plusDays(1) }),
        Holiday("valentines", "Valentine's", listOf("valentine", "romance", "romantic", "wedding", "love", "heart", "soulmate", "proposal"), listOf("romance"),
            span = { y -> d(y, 2, 1) to d(y, 2, 14) }),
        Holiday("stpatricks", "St Patrick's", listOf("irish", "ireland", "leprechaun", "st. patrick", "dublin", "celtic", "belfast", "luck"),
            span = { y -> d(y, 3, 10) to d(y, 3, 17) }),
        Holiday("thanksgiving", "Thanksgiving", listOf("thanksgiving", "turkey", "pilgrim", "family dinner", "planes, trains"),
            span = { y -> nthThursday(y, 11, 4).minusDays(7) to nthThursday(y, 11, 4).plusDays(1) }),
        Holiday("bonfire", "Bonfire Night", listOf("guy fawkes", "gunpowder", "fireworks", "v for vendetta", "remember, remember"),
            span = { y -> d(y, 11, 1) to d(y, 11, 5) }),
        Holiday("july4", "4th of July", listOf("independence day", "patriot", "fourth of july", "4th of july", "revolution", "uncle sam", "top gun", "founding"),
            span = { y -> d(y, 6, 28) to d(y, 7, 4) }),
        Holiday("newyear", "New Year", listOf("new year", "resolution", "countdown", "champagne", "fresh start", "when harry met sally"),
            span = { y -> d(y, 12, 27) to d(y + 1, 1, 2) }),
        Holiday("summer", "Summer", listOf("summer", "beach", "surf", "island", "ocean", "vacation", "tropical", "cruise", "road trip", "pool", "jaws", "paradise"),
            span = { y -> d(y, 6, 21) to d(y, 8, 31) }),
        Holiday("diwali", "Diwali", listOf("diwali", "bollywood", "festival of lights", "mumbai", "delhi", "hindu", "india")),
        Holiday("eid", "Eid", listOf("eid", "ramadan", "muslim", "islam", "mecca", "arabian")),
        Holiday("hanukkah", "Hanukkah", listOf("hanukkah", "chanukah", "menorah", "jewish", "dreidel", "israel")),
        Holiday("lunar", "Lunar New Year", listOf("lunar new year", "chinese new year", "dragon", "kung fu", "china", "samurai", "hong kong", "tokyo"), listOf("anime")),
        Holiday("birthday", "Birthday", listOf("birthday", "party", "celebrat", "cake", "candle", "surprise party"), listOf("comedy", "family")),
    )

    fun holiday(id: String): Holiday? = holidays.firstOrNull { it.id == id }

    /** The holiday on today ("now") or starting within three weeks ("soon"), the earliest in [holidays]' own priority order; null when none. */
    class Season(val holiday: Holiday, val now: Boolean, val daysAway: Int)

    fun season(today: LocalDate): Season? {
        // the user's own birthday and the Auto theme calendar (Diwali, Eid, Lunar New Year) decide those; the rest come from the spans above
        val auto = NativeTheme.scheduled(today.monthValue, today.dayOfMonth, today.year)
        if (auto == "birthday") return holiday("birthday")?.let { Season(it, true, 0) }
        for (id in listOf("easter", "christmas", "halloween", "thanksgiving", "bonfire", "valentines", "stpatricks", "july4", "newyear", "summer")) {
            val h = holiday(id) ?: continue
            val span = h.span ?: continue
            for (year in listOf(today.year, today.year - 1)) {
                val (from, to) = span(year)
                if (!today.isBefore(from) && !today.isAfter(to) && id != "summer") return Season(h, true, 0)
                if (id == "summer" && !today.isBefore(from) && !today.isAfter(to)) return Season(h, true, 0)
            }
            val (from, _) = span(today.year)
            val away = java.time.temporal.ChronoUnit.DAYS.between(today, from).toInt()
            if (away in 1..21 && id != "summer") return Season(h, false, away)
        }
        if (auto == "diwali" || auto == "eid" || auto == "lunar") return holiday(auto)?.let { Season(it, true, 0) }
        return null
    }

    // ---- taste -------------------------------------------------------------------------------------------------------------

    /** What the history says the user likes, each weight 0..1 (the most-watched is 1). */
    class Taste(val genres: Map<String, Double>, val recentGenres: Map<String, Double>, val decades: Map<Int, Double>, val studios: Map<String, Double>) {
        companion object {
            val EMPTY = Taste(emptyMap(), emptyMap(), emptyMap(), emptyMap())

            private fun norm(m: Map<String, Double>): Map<String, Double> {
                val top = m.values.maxOrNull() ?: return emptyMap()
                if (top <= 0) return emptyMap()
                return m.mapValues { Math.sqrt(it.value / top) }
            }

            /** From the Insights numbers: genre by hours, decades, studios, plus the genres of the last titles watched. */
            fun from(insights: WatchInsights): Taste {
                val genres = norm(insights.genres.associate { it.name.lowercase() to it.hours.coerceAtLeast(it.titles.toDouble() * 0.5) })
                val decades = insights.decades.associate { (it.first.filter { c -> c.isDigit() }.toIntOrNull() ?: 0) to it.second.toDouble() }.filterKeys { it > 0 }
                val dTop = decades.values.maxOrNull() ?: 1.0
                val recent = HashMap<String, Double>()
                insights.all.map { it.item }.sortedByDescending { Js.number(it.opt("lastViewedAt")).let { n -> if (n.isNaN()) 0.0 else n } }.take(25).forEach { item ->
                    val gs = item.optJSONArray("genres") ?: return@forEach
                    for (i in 0 until gs.length()) { val g = gs.optString(i).lowercase(); if (g.isNotEmpty()) recent[g] = (recent[g] ?: 0.0) + 1.0 }
                }
                return Taste(genres, norm(recent), decades.mapValues { Math.sqrt(it.value / dTop) }, norm(insights.studios.associate { it.first.lowercase() to it.second.toDouble() }))
            }
        }
    }

    // ---- pool --------------------------------------------------------------------------------------------------------------

    /** Only the fields ranking and the cards need: a library of thousands stays small in memory. */
    fun slim(item: JSONObject): JSONObject {
        val o = JSONObject()
        for (k in listOf("ratingKey", "serverId", "type", "title", "year", "durationMs", "genres", "contentRating", "audienceRating", "userRating", "viewCount",
            "watched", "viewOffsetMs", "lastViewedAt", "addedAt", "leafCount", "viewedLeafCount", "tagline", "thumb", "studio", "originallyAvailableAt", "criticRating", "art")) {
            if (item.has(k)) o.put(k, item.opt(k))
        }
        // the lead actors and the director, as plain names (a list response carries three of each): the actor and director shelves
        for (k in listOf("directors")) item.optJSONArray(k)?.let { a -> if (a.length() > 0) o.put(k, a) }
        item.optJSONArray("cast")?.let { a ->
            val names = JSONArray()
            for (i in 0 until Math.min(3, a.length())) a.optJSONObject(i)?.optString("name")?.takeIf { it.isNotEmpty() }?.let { names.put(it) }
            if (names.length() > 0) o.put("cast", names)
        }
        val summary = Js.str(item.opt("summary"))
        if (summary.isNotEmpty()) o.put("summary", if (summary.length > 320) summary.substring(0, 320) else summary)
        return o
    }

    // ---- modes -------------------------------------------------------------------------------------------------------------

    class Mode(val id: String, val label: String, val hint: String = "")

    /** The main list, in the order the picker shows it. `holiday` (the one on now) is added by the caller when there is one. */
    val modes: List<Mode> = listOf(
        Mode("foryou", "For you"),
        Mode("recent", "More like what you've watched lately"),
        Mode("new", "Just added"),
        Mode("finish", "Almost finished"),
        Mode("gems", "Hidden gems"),
        Mode("comfort", "Comfort rewatch"),
        Mode("movie", "Movie night"),
        Mode("binge", "Binge a series"),
        Mode("date", "Date night"),
        Mode("family", "Family night"),
        Mode("laugh", "Make me laugh"),
        Mode("feelgood", "Feel-good"),
        Mode("scary", "Scary night"),
        Mode("mind", "Mind-benders"),
        Mode("doc", "Documentary night"),
        Mode("throwback", "Throwback decade"),
    )

    val times: List<Pair<Int, String>> = listOf(0 to "Any length", 30 to "Up to 30 minutes", 45 to "Up to 45 minutes", 60 to "Up to 1 hour", 90 to "Up to 90 minutes", 120 to "Up to 2 hours", 180 to "Up to 3 hours", -1 to "Long and epic (over 2 hours)")

    /** Extra filters on top of any mood: type, lowest rating, age (family / up to teens / adults), release era, one genre, and the order. */
    class Options(val mode: String, val maxMin: Int = 0, val types: String = "both", val decade: Int = 0, val holiday: String = "", val holidaysOn: Boolean = true,
                  val minRating: Double = 0.0, val age: String = "any", val era: String = "any", val genre: String = "", val sort: String = "best")

    /** The genres the page offers (key, label) and the words each matches in a title's genre tags. */
    val genreWords: Map<String, List<String>> = linkedMapOf("action" to listOf("action"), "adventure" to listOf("adventure"), "animation" to listOf("animation"), "comedy" to listOf("comedy"),
        "crime" to listOf("crime"), "documentary" to listOf("documentary"), "drama" to listOf("drama"), "family" to listOf("family"), "fantasy" to listOf("fantasy"), "history" to listOf("history"),
        "horror" to listOf("horror"), "music" to listOf("music"), "mystery" to listOf("mystery"), "romance" to listOf("romance"), "scifi" to listOf("science fiction", "sci-fi"),
        "thriller" to listOf("thriller"), "war" to listOf("war"), "western" to listOf("western"))
    class Pick(val item: JSONObject, val score: Double, val why: String)

    private val kidRatings = setOf("G", "PG", "TV-Y", "TV-Y7", "TV-Y7-FV", "TV-G", "TV-PG", "U", "UC", "NR-KIDS", "C", "E")
    private val adultRatings = setOf("R", "NC-17", "TV-MA", "18", "15", "X", "MA15+", "R18+")
    private fun isKid(item: JSONObject, genres: Set<String>): Boolean =
        Js.str(item.opt("contentRating")).uppercase().removePrefix("GB/").removePrefix("GB:").trim() in kidRatings || genres.any { it == "kids" || it == "children" || it == "family" || it == "animation" }
    private fun isAdultOnly(item: JSONObject) = Js.str(item.opt("contentRating")).uppercase().removePrefix("GB/").removePrefix("GB:").trim() in adultRatings

    private fun num(v: Any?): Double = Js.number(v).let { if (it.isNaN() || it.isInfinite()) 0.0 else it }
    private fun genresOf(item: JSONObject): Set<String> {
        val a = item.optJSONArray("genres") ?: return emptySet()
        return (0 until a.length()).map { a.optString(it).lowercase().trim() }.filter { it.isNotEmpty() }.toSet()
    }
    private fun has(genres: Set<String>, vararg names: String) = names.any { n -> genres.any { it == n || it.contains(n) } }

    /** How many of the holiday's words the title (3 each), its tagline and summary (1 each) and genre carry, as a 0..~6 score. */
    fun holidayScore(h: Holiday, item: JSONObject, genres: Set<String>): Double {
        val title = Js.str(item.opt("title")).lowercase()
        val text = (Js.str(item.opt("tagline")) + " " + Js.str(item.opt("summary"))).lowercase()
        var s = 0.0
        for (w in h.words) {
            val pat = Regex("\\b" + Regex.escape(w) + "\\w*")
            if (pat.containsMatchIn(title)) s += 3.0
            if (pat.containsMatchIn(text)) s += 1.0
        }
        if (h.genres.any { g -> genres.any { it.contains(g) } }) s += 1.0
        // generic words (party, summer, holiday, america...) must not carry a title alone
        return Math.min(6.0, s)
    }

    private fun runMin(item: JSONObject) = num(item.opt("durationMs")) / 60000.0
    private fun remaining(item: JSONObject) = (num(item.opt("leafCount")) - num(item.opt("viewedLeafCount"))).toInt()
    private fun isShow(item: JSONObject) = Js.str(item.opt("type")) == "show"
    private fun started(item: JSONObject) = if (isShow(item)) num(item.opt("viewedLeafCount")) > 0 else num(item.opt("viewOffsetMs")) > 0
    private fun seen(item: JSONObject) = if (isShow(item)) num(item.opt("leafCount")) > 0 && num(item.opt("viewedLeafCount")) >= num(item.opt("leafCount")) else item.opt("watched") == true || num(item.opt("viewCount")) > 0
    private fun fresh(item: JSONObject) = if (isShow(item)) num(item.opt("viewedLeafCount")) == 0.0 else !seen(item) && num(item.opt("viewOffsetMs")) == 0.0

    private fun jitter(item: JSONObject, seed: Long): Double {
        val h = (Js.str(item.opt("ratingKey")).hashCode().toLong() * 31 + seed * 17).let { Math.abs(it % 1000) }
        return h / 1000.0 * 0.16
    }

    private fun taste(t: Taste, genres: Set<String>, item: JSONObject, recent: Boolean = false): Pair<Double, String> {
        val src = if (recent && t.recentGenres.isNotEmpty()) t.recentGenres else t.genres
        var best = 0.0; var bestName = ""; var sum = 0.0
        for (g in genres) { val w = src[g] ?: continue; sum += w; if (w > best) { best = w; bestName = g } }
        val dec = (num(item.opt("year")) / 10).toInt() * 10
        val d = t.decades[dec] ?: 0.0
        val st = t.studios[Js.str(item.opt("studio")).lowercase()] ?: 0.0
        val score = Math.min(1.0, sum * 0.55) + d * 0.25 + st * 0.2
        return score to bestName
    }

    private fun cap(s: String) = s.split(" ").joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } }

    private fun ago(ms: Double, now: Long): String {
        val days = ((now - ms) / 86_400_000.0).toInt()
        return when { days < 1 -> "today"; days == 1 -> "yesterday"; days < 14 -> "$days days ago"; days < 60 -> "${days / 7} weeks ago"; days < 730 -> "${days / 30} months ago"; else -> "${days / 365} years ago" }
    }

    /** The time line a card shows: "1h 48m", or "45m episodes" for a series. */
    fun runtimeLabel(item: JSONObject): String {
        val m = Math.round(runMin(item)).toInt()
        if (m <= 0) return ""
        val t = if (m >= 60) "${m / 60}h ${m % 60}m".replace(" 0m", "") else "${m}m"
        return if (isShow(item)) "$t episodes" else t
    }

    fun rank(pool: List<JSONObject>, taste: Taste, today: LocalDate, hour: Int, o: Options, nowMs: Long = System.currentTimeMillis(), limit: Int = 60): List<Pick> {
        val season = if (o.holidaysOn) season(today) else null
        val hol = if (o.mode == "holiday") holiday(o.holiday) else null
        val seed = (today.year * 400 + today.dayOfYear).toLong()
        val weekday = today.dayOfWeek.value
        val out = ArrayList<Pick>()
        val holidayHits = ArrayList<Pick>()
        for (item in pool) {
            val type = Js.str(item.opt("type"))
            if (type != "movie" && type != "show") continue
            if (o.types == "movie" && type != "movie") continue
            if (o.types == "show" && type != "show") continue
            val g = genresOf(item)
            if (o.genre.isNotEmpty() && !has(g, *(genreWords[o.genre] ?: listOf(o.genre)).toTypedArray())) continue
            val minutes = runMin(item)
            if (o.maxMin > 0 && (minutes <= 0 || minutes > o.maxMin)) continue
            if (o.maxMin < 0 && (type != "movie" || minutes < 120)) continue
            val rating = num(item.opt("audienceRating")).let { if (it <= 0) 0.0 else it }
            if (o.minRating > 0 && rating < o.minRating) continue
            when (o.age) { "family" -> if (!isKid(item, g)) continue; "teen" -> if (isAdultOnly(item)) continue; "adult" -> if (!isAdultOnly(item)) continue }
            val yr = num(item.opt("year"))
            when (o.era) { "recent3" -> if (yr <= 0 || yr < today.year - 2) continue; "recent10" -> if (yr <= 0 || yr < today.year - 9) continue; "classic" -> if (yr <= 0 || yr >= 2000) continue }
            val quality = if (rating > 0) rating / 10.0 else 0.55
            val mine = num(item.opt("userRating")).let { if (it > 0) it / 10.0 else 0.0 }
            val addedMs = num(item.opt("addedAt"))
            val addedDays = if (addedMs > 0) (nowMs - addedMs) / 86_400_000.0 else 9999.0
            val (tasteScore, tasteName) = taste(taste, g, item, o.mode == "recent")
            val rt = runtimeLabel(item)
            fun line(why: String) = listOf(rt, why).filter { it.isNotEmpty() }.joinToString(" · ")
            var score: Double; var why: String

            when (o.mode) {
                "foryou", "recent" -> {
                    if (seen(item) || (isShow(item) && started(item))) continue
                    score = quality * 1.0 + tasteScore * 1.4 + jitter(item, seed)
                    why = if (tasteName.isNotEmpty()) "Because you watch ${cap(tasteName)}" else if (rating >= 7.5) "Rated ${"%.1f".format(rating)}" else "In your library"
                    if (season != null) {
                        val hs = holidayScore(season.holiday, item, g)
                        if (hs >= 2.0) { holidayHits.add(Pick(item, hs * 0.5 + quality + tasteScore * 0.4 + jitter(item, seed), line(if (season.now) "${season.holiday.label} pick" else "${season.holiday.label} in ${season.daysAway} days"))) }
                    }
                    // the clock: late night wants something short, a weekend evening a film, a weekday evening something quick
                    val late = hour >= 22 || hour < 4
                    if (late) { if (minutes in 1.0..50.0) score += 0.35 else if (minutes > 110) score -= 0.3 }
                    else if (hour in 17..22) {
                        if (weekday >= 5 && type == "movie") score += 0.25
                        if (weekday < 5 && minutes in 1.0..65.0) score += 0.2
                    } else if (weekday == 7 && hour in 12..17 && isKid(item, g)) score += 0.2
                }
                "new" -> {
                    if (addedDays > 60 || !fresh(item)) continue
                    score = Math.max(0.0, 1.2 - addedDays / 60.0) + quality * 0.5 + tasteScore * 0.5
                    why = "Added ${ago(addedMs, nowMs)}"
                }
                "finish" -> {
                    val left = remaining(item)
                    if (isShow(item)) {
                        val total = num(item.opt("leafCount")).toInt()
                        if (!started(item) || left <= 0 || left > Math.max(3, total / 4)) continue
                        score = 1.5 - left * 0.1 + quality * 0.4
                        why = if (left == 1) "1 episode left" else "$left episodes left"
                    } else {
                        val off = num(item.opt("viewOffsetMs")); val dur = num(item.opt("durationMs"))
                        if (dur <= 0 || off / dur < 0.1 || seen(item)) continue
                        score = 1.0 + off / dur + quality * 0.3
                        why = "${Math.round((dur - off) / 60000.0)} min left"
                    }
                }
                "gems" -> {
                    if (!fresh(item) || rating < 7.4 || addedDays < 90) continue
                    score = rating / 10.0 * 2.0 + tasteScore * 0.8 + jitter(item, seed)
                    why = "Rated ${"%.1f".format(rating)} and still unwatched"
                }
                "comfort" -> {
                    val plays = num(item.opt("viewCount"))
                    val lv = num(item.opt("lastViewedAt"))
                    val gap = if (lv > 0) (nowMs - lv) / 86_400_000.0 else 0.0
                    val eligible = seen(item) && (plays >= 2 || mine >= 0.8 || rating >= 7.8)
                    if (!eligible || gap < 90) continue
                    score = mine * 1.5 + Math.min(plays, 5.0) * 0.25 + Math.min(1.0, gap / 720.0) + tasteScore * 0.6 + jitter(item, seed)
                    why = if (plays >= 2) "Seen ${plays.toInt()} times" else "Last watched ${ago(lv, nowMs)}"
                }
                "movie" -> {
                    if (type != "movie" || !fresh(item) || minutes < 75) continue
                    score = quality * 1.3 + tasteScore * 1.1 + (if (minutes in 95.0..140.0) 0.2 else 0.0) + jitter(item, seed)
                    why = if (tasteName.isNotEmpty()) "Because you watch ${cap(tasteName)}" else "Rated ${"%.1f".format(rating)}"
                }
                "binge" -> {
                    if (!isShow(item) || num(item.opt("leafCount")) < 8 || num(item.opt("viewedLeafCount")) > num(item.opt("leafCount")) * 0.2) continue
                    score = quality * 1.2 + tasteScore * 1.0 + Math.log(num(item.opt("leafCount")) + 1.0) * 0.12 + jitter(item, seed)
                    why = "${num(item.opt("leafCount")).toInt()} episodes"
                }
                "date" -> {
                    if (!fresh(item) || has(g, "horror", "documentary", "animation", "kids", "children", "reality") || isKid(item, g) && !has(g, "romance")) continue
                    if (!has(g, "romance", "comedy", "drama")) continue
                    if (rating in 0.1..6.4) continue
                    score = quality + tasteScore * 0.7 + (if (has(g, "romance")) 0.7 else 0.0) + (if (has(g, "comedy")) 0.3 else 0.0) + (if (type == "movie") 0.2 else 0.0) + jitter(item, seed)
                    why = if (has(g, "romance")) "Romance" else if (has(g, "comedy")) "Comedy" else "Drama"
                }
                "family" -> {
                    if (!fresh(item) || has(g, "horror") || isAdultOnly(item)) continue
                    if (!isKid(item, g) && !has(g, "animation", "adventure", "fantasy")) continue
                    if (Js.str(item.opt("contentRating")).isNotEmpty() && !isKid(item, g) && !has(g, "animation")) continue
                    score = quality + tasteScore * 0.5 + (if (has(g, "family", "animation")) 0.4 else 0.0) + jitter(item, seed)
                    why = Js.str(item.opt("contentRating")).let { if (it.isNotEmpty()) "Rated $it" else "Family" }
                }
                "laugh" -> {
                    if (!fresh(item) || !has(g, "comedy") || has(g, "horror", "documentary")) continue
                    score = quality + tasteScore * 0.8 + jitter(item, seed)
                    why = "Comedy"
                }
                "feelgood" -> {
                    if (!fresh(item) || !has(g, "comedy", "family", "romance", "music", "animation", "adventure") || has(g, "horror", "crime", "war", "documentary") || rating in 0.1..6.9) continue
                    score = quality * 1.2 + tasteScore * 0.6 + jitter(item, seed)
                    why = "Feel-good · ${cap(g.firstOrNull { it in setOf("comedy", "family", "romance", "music", "animation", "adventure") } ?: "comedy")}"
                }
                "scary" -> {
                    if (!fresh(item) || !has(g, "horror", "thriller") || isKid(item, g) && !has(g, "horror")) continue
                    score = quality + tasteScore * 0.7 + (if (has(g, "horror")) 0.5 else 0.0) + jitter(item, seed)
                    why = if (has(g, "horror")) "Horror" else "Thriller"
                }
                "mind" -> {
                    if (!fresh(item) || !has(g, "science fiction", "sci-fi", "mystery", "thriller") || has(g, "kids", "children")) continue
                    score = quality * 1.2 + tasteScore * 0.8 + jitter(item, seed)
                    why = cap(g.firstOrNull { it.contains("science") || it.contains("sci-fi") || it == "mystery" || it == "thriller" } ?: "mystery")
                }
                "doc" -> {
                    if (!fresh(item) || !has(g, "documentary")) continue
                    score = quality + tasteScore + jitter(item, seed)
                    why = "Documentary"
                }
                "throwback" -> {
                    val dec = (num(item.opt("year")) / 10).toInt() * 10
                    if (o.decade <= 0 || dec != o.decade || (!fresh(item) && !(seen(item) && quality >= 0.75))) continue
                    score = quality * 1.2 + tasteScore * 0.6 + (if (fresh(item)) 0.3 else 0.0) + jitter(item, seed)
                    why = "From the ${o.decade}s"
                }
                "holiday" -> {
                    val h = hol ?: continue
                    val hs = holidayScore(h, item, g)
                    if (hs < 2.0) continue
                    score = hs * 0.5 + quality * 0.6 + (if (fresh(item)) 0.6 else 0.0) + tasteScore * 0.4 + jitter(item, seed)
                    why = if (seen(item)) "A ${h.label} rewatch" else "${h.label} pick"
                }
                else -> continue
            }
            out.add(Pick(item, score, line(why)))
        }
        out.sortByDescending { it.score }
        when (o.sort) {
            "rating" -> out.sortByDescending { num(it.item.opt("audienceRating")) }
            "added" -> out.sortByDescending { num(it.item.opt("addedAt")) }
            "short" -> out.sortBy { runMin(it.item).let { m -> if (m <= 0) 1e9 else m } }
        }
        if (o.sort == "best" && holidayHits.isNotEmpty() && (o.mode == "foryou" || o.mode == "recent")) {
            // the holiday on now is mixed through the list (every third place, ten at most), not allowed to take it over
            holidayHits.sortByDescending { it.score }
            val hit = holidayHits.take(10); val used = hit.map { Js.str(it.item.opt("ratingKey")) }.toSet()
            val rest = out.filter { Js.str(it.item.opt("ratingKey")) !in used }
            val mixed = ArrayList<Pick>(); var hi = 0; var ri = 0
            while (mixed.size < limit && (hi < hit.size || ri < rest.size)) {
                if (mixed.size % 3 == 0 && hi < hit.size) mixed.add(hit[hi++]) else if (ri < rest.size) mixed.add(rest[ri++]) else mixed.add(hit[hi++])
            }
            return mixed
        }
        return out.take(limit)
    }
}
