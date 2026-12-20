package com.servermanagerportal.mediaplayer.data

import org.json.JSONObject
import java.time.LocalDate

/**
 * What to Watch's shelves: rows that each say something about the user's own libraries ("Gathering dust since 2023", "Critics got
 * these wrong", "More with an actor you keep watching") instead of one ranked grid. Pure logic over slim items ([PicksEngine.slim])
 * so it is testable; only Plex fields and the calendar are read.
 */
object PicksShelves {
    class Shelf(val id: String, val title: String, val items: List<JSONObject>, val why: Map<String, String>)

    private fun num(v: Any?): Double = Js.number(v).let { if (it.isNaN() || it.isInfinite()) 0.0 else it }
    private fun str(item: JSONObject, k: String) = Js.str(item.opt(k))
    private fun key(item: JSONObject) = str(item, "ratingKey")
    private fun isShow(item: JSONObject) = str(item, "type") == "show"
    private fun names(item: JSONObject, k: String): List<String> {
        val a = item.optJSONArray(k) ?: return emptyList()
        return (0 until a.length()).map { a.optString(it).trim() }.filter { it.isNotEmpty() }
    }
    private fun runMin(item: JSONObject) = num(item.opt("durationMs")) / 60000.0
    private fun total(item: JSONObject) = num(item.opt("leafCount"))
    private fun viewed(item: JSONObject) = num(item.opt("viewedLeafCount"))
    private fun seen(item: JSONObject) = if (isShow(item)) total(item) > 0 && viewed(item) >= total(item) else item.opt("watched") == true || num(item.opt("viewCount")) > 0
    private fun fresh(item: JSONObject) = if (isShow(item)) viewed(item) == 0.0 else !seen(item) && num(item.opt("viewOffsetMs")) == 0.0
    private fun started(item: JSONObject) = if (isShow(item)) viewed(item) > 0 else num(item.opt("viewOffsetMs")) > 0
    private fun audience(item: JSONObject) = num(item.opt("audienceRating"))
    private fun critic(item: JSONObject) = num(item.opt("criticRating"))
    private fun daysSince(ms: Double, nowMs: Long) = if (ms <= 0) 99999.0 else (nowMs - ms) / 86_400_000.0
    private fun one(x: Double) = "%.1f".format(x)

    private fun age(days: Double): String = when {
        days < 60 -> "${days.toInt() / 7} weeks"
        days < 700 -> "${(days / 30).toInt()} months"
        else -> "${(days / 365).toInt()} years"
    }

    /** "1h 48m" / "45m", the first piece of every line under a poster. */
    private fun time(item: JSONObject) = PicksEngine.runtimeLabel(item)
    private fun line(item: JSONObject, why: String) = listOf(time(item), why).filter { it.isNotEmpty() }.joinToString(" · ")

    /**
     * All the shelves the pool supports, in the order they are shown; a shelf with fewer than [MIN] titles is dropped.
     * [pool]: unwatched and started titles from every library; [history]: recently watched titles (for the people the user keeps
     * coming back to). [taste] only breaks ties so two people's shelves differ.
     */
    fun build(pool: List<JSONObject>, history: List<JSONObject>, taste: PicksEngine.Taste, today: LocalDate, hour: Int, nowMs: Long, limit: Int = 20): List<Shelf> {
        val out = ArrayList<Shelf>()
        val used = HashSet<String>() // a title belongs to one shelf where it can: the page should not repeat itself
        fun shelf(id: String, title: String, picks: List<Pair<JSONObject, String>>, min: Int = MIN, claim: Boolean = true) {
            val fresh = picks.filter { claim.not() || key(it.first) !in used }.distinctBy { key(it.first) }.take(limit)
            if (fresh.size < min) return
            if (claim) fresh.forEach { used.add(key(it.first)) }
            out.add(Shelf(id, title, fresh.map { it.first }, fresh.associate { key(it.first) to line(it.first, it.second) }))
        }
        fun tasteOf(item: JSONObject): Double {
            val gs = names(item, "genres").map { it.lowercase() }
            return gs.sumOf { taste.genres[it] ?: 0.0 }.coerceAtMost(1.0)
        }
        val movies = pool.filter { !isShow(it) }

        // 1. the clock
        val weekday = today.dayOfWeek.value
        if (hour >= 22 || hour < 4) {
            shelf("late", "It's late. Short and easy", pool.filter { fresh(it) && runMin(it) in 1.0..50.0 && (audience(it) == 0.0 || audience(it) >= 7.0) }
                .sortedByDescending { audience(it) + tasteOf(it) }.map { it to (if (audience(it) > 0) "Rated ${one(audience(it))}" else "Short") })
        } else if (hour in 17..22 && weekday >= 5) {
            shelf("weekend", if (weekday == 5) "Friday night films" else "Saturday night films", movies.filter { fresh(it) && runMin(it) in 90.0..150.0 && audience(it) >= 7.2 }
                .sortedByDescending { audience(it) + tasteOf(it) * 0.6 }.map { it to "Rated ${one(audience(it))}" })
        } else if (hour in 17..22) {
            shelf("weeknight", "Short enough for a weeknight", pool.filter { fresh(it) && runMin(it) in 1.0..70.0 && audience(it) >= 7.2 }
                .sortedByDescending { audience(it) + tasteOf(it) * 0.6 }.map { it to (if (isShow(it)) "Episodes are short" else "Rated ${one(audience(it))}") })
        } else if (weekday == 7 && hour in 11..17) {
            shelf("sunday", "Lazy Sunday", pool.filter { fresh(it) && audience(it) >= 7.3 && (runMin(it) >= 80 || isShow(it)) }
                .sortedByDescending { audience(it) + tasteOf(it) * 0.6 }.map { it to "Rated ${one(audience(it))}" })
        }

        // 2. so close: shows with a few episodes left, films nearly done
        shelf("finish", "So close to finished", pool.filter { started(it) && !seen(it) }.mapNotNull { item ->
            if (isShow(item)) {
                val left = (total(item) - viewed(item)).toInt()
                if (left in 1..Math.max(3, (total(item) / 4).toInt())) Triple(item, if (left == 1) "1 episode left" else "$left episodes left", left.toDouble()) else null
            } else {
                val off = num(item.opt("viewOffsetMs")); val dur = num(item.opt("durationMs"))
                if (dur > 0 && off / dur >= 0.1) Triple(item, "${Math.round((dur - off) / 60000.0)} min left", (1.0 - off / dur) * 10.0) else null
            }
        }.sortedBy { it.third }.map { it.first to it.second })

        // 3. just landed
        shelf("new", "Just landed", pool.filter { fresh(it) && daysSince(num(it.opt("addedAt")), nowMs) <= 21 }.sortedBy { daysSince(num(it.opt("addedAt")), nowMs) }
            .map { val d = daysSince(num(it.opt("addedAt")), nowMs); it to (if (d < 2) "Added today" else if (d < 14) "Added ${d.toInt()} days ago" else "Added ${(d / 7).toInt()} weeks ago") })

        // 4. the people the user keeps coming back to: lead actors of three or more things they have watched, and a director of two
        val actorSeen = HashMap<String, MutableSet<String>>()
        val directorSeen = HashMap<String, MutableSet<String>>()
        for (h in history) {
            if (!seen(h) && !started(h)) continue
            names(h, "cast").forEach { actorSeen.getOrPut(it) { HashSet() }.add(key(h)) }
            names(h, "directors").take(2).forEach { directorSeen.getOrPut(it) { HashSet() }.add(key(h)) }
        }
        val topActors = actorSeen.filter { it.value.size >= 3 }.entries.sortedByDescending { it.value.size }.take(3)
        for ((name, titles) in topActors) {
            shelf("actor:$name", "More with $name", pool.filter { fresh(it) && name in names(it, "cast") }
                .sortedByDescending { audience(it) + tasteOf(it) * 0.4 }.map { it to "You've watched ${titles.size} with $name" }, min = 2)
        }
        val topDirectors = directorSeen.filter { it.value.size >= 2 && it.key !in actorSeen }.entries.sortedByDescending { it.value.size }.take(2)
        for ((name, titles) in topDirectors) {
            shelf("director:$name", "More from $name", pool.filter { fresh(it) && name in names(it, "directors") }
                .sortedByDescending { audience(it) + tasteOf(it) * 0.4 }.map { it to "${titles.size} of theirs watched" }, min = 2)
        }

        // 5. what has been sitting there: good, never played, added long ago
        shelf("dust", "Gathering dust", pool.filter { fresh(it) && audience(it) >= 7.4 && daysSince(num(it.opt("addedAt")), nowMs) >= 365 }
            .sortedByDescending { audience(it) + tasteOf(it) * 0.5 + Math.min(1.0, daysSince(num(it.opt("addedAt")), nowMs) / 1460.0) * 0.5 }
            .map { it to "Rated ${one(audience(it))}, in the library ${age(daysSince(num(it.opt("addedAt")), nowMs))}" })

        // 6. critics and audiences disagreeing
        shelf("wrong", "Critics got these wrong", pool.filter { fresh(it) && audience(it) >= 7.5 && critic(it) > 0 && audience(it) - critic(it) >= 1.5 }
            .sortedByDescending { audience(it) - critic(it) }.map { it to "Audiences ${one(audience(it))}, critics ${one(critic(it))}" })
        shelf("darlings", "Critics loved them. You skipped them", pool.filter { fresh(it) && critic(it) >= 7.8 && critic(it) - audience(it) >= 0.8 || fresh(it) && critic(it) >= 8.4 }
            .sortedByDescending { critic(it) }.map { it to "Critics ${one(critic(it))}" })

        // 7. a short film that is worth the time
        shelf("quick", "Under 90 minutes, and good", movies.filter { fresh(it) && runMin(it) in 60.0..89.0 && audience(it) >= 7.3 }
            .sortedByDescending { audience(it) + tasteOf(it) * 0.5 }.map { it to "Rated ${one(audience(it))}" })

        // 8. a show left halfway and not touched for a while
        shelf("abandoned", "Left halfway", pool.filter { isShow(it) && started(it) && !seen(it) && viewed(it) / Math.max(1.0, total(it)) in 0.05..0.75 && daysSince(num(it.opt("lastViewedAt")), nowMs) >= 45 }
            .sortedBy { daysSince(num(it.opt("lastViewedAt")), nowMs) }.map { it to "Stopped at ${viewed(it).toInt()} of ${total(it).toInt()}, ${age(daysSince(num(it.opt("lastViewedAt")), nowMs))} ago" })

        // 9. things the user loved, a long time ago (their own rating)
        shelf("rewatch", "You gave these 9 or 10", (pool + history).filter { seen(it) && num(it.opt("userRating")) >= 9 && daysSince(num(it.opt("lastViewedAt")), nowMs) >= 150 }
            .distinctBy { key(it) }.sortedByDescending { num(it.opt("userRating")) }.map { it to "You gave it ${num(it.opt("userRating")).toInt()}/10" }, claim = false)

        return out
    }

    const val MIN = 4

    // ---- the duel ---------------------------------------------------------------------------------------------------------

    class Duel(val theme: String, val items: List<JSONObject>)

    /** What the viewer asked the Duel for; the defaults ask for nothing in particular. */
    class DuelFilter(val type: String = "both", val genre: String = "", val decade: Int = 0, val length: String = "any", val minRating: Double = 0.0, val like: String = "") {
        val any get() = type == "both" && genre.isEmpty() && decade == 0 && length == "any" && minRating == 0.0 && like.isEmpty()
    }

    class DuelOptions(val genres: List<String>, val decades: List<Int>, val likes: List<Pair<String, String>>)

    /** The chips the Duel set-up offers: genres and decades with enough unwatched titles, and the latest things finished. */
    fun duelOptions(pool: List<JSONObject>, history: List<JSONObject>): DuelOptions {
        val fresh = pool.filter { fresh(it) }.distinctBy { key(it) }
        val genreCount = LinkedHashMap<String, Int>(); val genreName = HashMap<String, String>()
        for (c in fresh) for (g in names(c, "genres")) { val k = g.lowercase(); genreName.putIfAbsent(k, g); genreCount[k] = (genreCount[k] ?: 0) + 1 }
        val genres = genreCount.filter { it.value >= 6 }.entries.sortedByDescending { it.value }.take(16).map { genreName[it.key].orEmpty() }
        val decades = fresh.filter { num(it.opt("year")) >= 1900 }.groupBy { val d = (num(it.opt("year")).toInt() / 10) * 10; if (d < 1980) 1970 else d }
            .filter { it.value.size >= 6 }.keys.sortedDescending()
        val likes = history.filter { seen(it) && names(it, "genres").isNotEmpty() }.distinctBy { key(it) }.sortedByDescending { num(it.opt("lastViewedAt")) }.distinctBy { str(it, "title").lowercase() }.take(6).map { key(it) to str(it, "title") }
        return DuelOptions(genres, decades, likes)
    }

    /** The unwatched titles that fit [f]. */
    fun duelPool(pool: List<JSONObject>, history: List<JSONObject>, f: DuelFilter): List<JSONObject> {
        var c = pool.filter { fresh(it) }.distinctBy { key(it) }
        if (f.type == "movie") c = c.filter { !isShow(it) } else if (f.type == "show") c = c.filter { isShow(it) }
        if (f.genre.isNotEmpty()) c = c.filter { names(it, "genres").any { g -> g.equals(f.genre, ignoreCase = true) } }
        if (f.decade != 0) c = c.filter { val y = num(it.opt("year")).toInt(); if (f.decade <= 1970) y in 1..1979 else y / 10 * 10 == f.decade }
        if (f.length == "short") c = c.filter { runMin(it) in 1.0..90.0 } else if (f.length == "long") c = c.filter { runMin(it) >= 120.0 }
        if (f.minRating > 0) c = c.filter { audience(it) >= f.minRating }
        if (f.like.isNotEmpty()) {
            val src = history.firstOrNull { key(it) == f.like }
            val gs = src?.let { names(it, "genres").map { g -> g.lowercase() }.toSet() }.orEmpty()
            val need = if (gs.size >= 2) 2 else 1
            c = c.filter { key(it) != f.like && gs.isNotEmpty() && names(it, "genres").count { g -> g.lowercase() in gs } >= need }
        }
        return c
    }

    private fun duelLabel(f: DuelFilter, history: List<JSONObject>): String {
        val parts = ArrayList<String>()
        if (f.like.isNotEmpty()) history.firstOrNull { key(it) == f.like }?.let { parts.add("Because you watched " + str(it, "title")) }
        if (f.genre.isNotEmpty()) parts.add(f.genre)
        if (f.decade != 0) parts.add(if (f.decade <= 1970) "Before 1980" else "The ${f.decade}s")
        if (f.type == "movie") parts.add("Movies") else if (f.type == "show") parts.add("Shows")
        if (f.length == "short") parts.add("Under 90 min") else if (f.length == "long") parts.add("2h+")
        if (f.minRating > 0) parts.add("Rated ${f.minRating.toInt()}+")
        return parts.joinToString(" · ")
    }

    /**
     * Eight titles for the bracket that share something, so a pairing is a real choice: a genre, a decade, "because you watched X",
     * an actor or director the user keeps coming back to, the best rated, the newest. The theme is picked at random (leaning towards what
     * the user watches most) and the eight are drawn at random from everything that fits, so two duels are never the same. [avoid]
     * holds the titles of recent duels. Null when nothing has eight titles in common.
     */
    fun duel(pool: List<JSONObject>, history: List<JSONObject>, taste: PicksEngine.Taste, rnd: java.util.Random, avoid: Set<String> = emptySet(), filter: DuelFilter = DuelFilter()): Duel? {
        if (!filter.any) {
            val all = duelPool(pool, history, filter)
            val fresh = all.filter { key(it) !in avoid }
            val from = if (fresh.size >= 2) fresh else all
            val n = if (from.size >= 8) 8 else if (from.size >= 4) 4 else if (from.size >= 2) 2 else return null
            val picks = from.map { it to rnd.nextDouble() + audience(it) / 20.0 + tasteOfGenres(it, taste) * 0.25 }.sortedByDescending { it.second }.take(n).map { it.first }
            return Duel(duelLabel(filter, history), picks.shuffled(rnd))
        }
        var cands = pool.filter { fresh(it) && key(it) !in avoid && (audience(it) == 0.0 || audience(it) >= 6.0) }.distinctBy { key(it) }
        if (cands.size < 8) cands = pool.filter { fresh(it) }.distinctBy { key(it) }
        if (cands.size < 8) return null
        class Theme(val label: String, val items: List<JSONObject>, val weight: Double)
        val themes = ArrayList<Theme>()
        fun add(label: String, items: List<JSONObject>, weight: Double) { if (items.size >= 8) themes.add(Theme(label, items, weight)) }
        // genres
        val byGenre = LinkedHashMap<String, MutableList<JSONObject>>(); val genreName = HashMap<String, String>()
        for (c in cands) for (g in names(c, "genres")) { val k = g.lowercase(); genreName.putIfAbsent(k, g); byGenre.getOrPut(k) { ArrayList() }.add(c) }
        for ((g, items) in byGenre) add("${genreName[g]} showdown", items, 1.0 + 3.0 * (taste.genres[g] ?: 0.0))
        // decades
        val byDecade = cands.filter { num(it.opt("year")) >= 1900 }.groupBy { (num(it.opt("year")).toInt() / 10) * 10 }
        for ((d, items) in byDecade) add("The ${d}s", items, 1.0 + 2.0 * (taste.decades[d] ?: 0.0))
        // because you watched: the latest things finished, and what is like them
        val recent = history.filter { seen(it) && names(it, "genres").isNotEmpty() }.distinctBy { key(it) }.sortedByDescending { num(it.opt("lastViewedAt")) }.take(8)
        for (r in recent) {
            val gs = names(r, "genres").map { it.lowercase() }.toSet()
            val need = if (gs.size >= 2) 2 else 1
            add("Because you watched ${str(r, "title")}", cands.filter { key(it) != key(r) && names(it, "genres").count { g -> g.lowercase() in gs } >= need }, 3.0)
        }
        // people the user keeps coming back to
        val actors = HashMap<String, Int>()
        for (h in history) if (seen(h)) names(h, "cast").forEach { actors[it] = (actors[it] ?: 0) + 1 }
        for ((n, c) in actors.filter { it.value >= 2 }.entries.sortedByDescending { it.value }.take(4)) add("More with $n", cands.filter { n in names(it, "cast") }, 2.5 + c * 0.2)
        add("Rated 8 and up", cands.filter { audience(it) >= 8.0 }, 1.5)
        add("Under 95 minutes", cands.filter { runMin(it) in 1.0..95.0 && !isShow(it) }, 1.0)
        add("Just added", cands.filter { num(it.opt("addedAt")) > 0 }.sortedByDescending { num(it.opt("addedAt")) }.take(40), 1.0)
        if (themes.isEmpty()) return Duel("Tonight's picks", cands.shuffled(rnd).take(8))
        var roll = rnd.nextDouble() * themes.sumOf { it.weight }
        var chosen = themes.last()
        for (t in themes) { roll -= t.weight; if (roll <= 0) { chosen = t; break } }
        // eight at random from everything that fits, leaning to the better rated and to the user's taste so it is not a lottery of junk
        val picks = chosen.items.map { it to rnd.nextDouble() + audience(it) / 20.0 + tasteOfGenres(it, taste) * 0.25 }.sortedByDescending { it.second }.take(8).map { it.first }
        return Duel(chosen.label, picks.shuffled(rnd))
    }

    private fun tasteOfGenres(item: JSONObject, taste: PicksEngine.Taste): Double =
        names(item, "genres").map { it.lowercase() }.sumOf { taste.genres[it] ?: 0.0 }.coerceAtMost(1.0)

    /** The shelves of one mood's page: the ranked picks cut a few ways (best match, short, well rated, lately added, older, shows, films). */
    fun moodShelves(ranked: List<PicksEngine.Pick>, nowMs: Long): List<Shelf> {
        val out = ArrayList<Shelf>()
        fun shelf(id: String, title: String, picks: List<PicksEngine.Pick>, why: (PicksEngine.Pick) -> String = { it.why }) {
            val p = picks.distinctBy { key(it.item) }.take(20)
            if (p.size < MIN) return
            out.add(Shelf(id, title, p.map { it.item }, p.associate { key(it.item) to line(it.item, why(it)) }))
        }
        shelf("best", "Best match for you", ranked)
        shelf("short", "Under 100 minutes", ranked.filter { runMin(it.item) in 1.0..100.0 })
        shelf("rated", "Rated 7.5 and up", ranked.filter { audience(it.item) >= 7.5 }.sortedByDescending { audience(it.item) }) { "Rated ${one(audience(it.item))}" }
        shelf("lately", "Added lately", ranked.filter { daysSince(num(it.item.opt("addedAt")), nowMs) <= 120 }.sortedBy { daysSince(num(it.item.opt("addedAt")), nowMs) })
        shelf("older", "From before 2000", ranked.filter { num(it.item.opt("year")) in 1900.0..1999.0 })
        shelf("films", "Films", ranked.filter { !isShow(it.item) })
        shelf("shows", "Shows", ranked.filter { isShow(it.item) })
        return out
    }

    /** Rounds left in a bracket of [n]: 8 -> 3, 4 -> 2, 2 -> 1. */
    fun rounds(n: Int): Int { var r = 0; var x = n; while (x > 1) { x = (x + 1) / 2; r++ }; return r }
}
