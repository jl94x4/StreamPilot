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

    /** Eight contenders for the bracket: the best of the ranked picks, but spread over genres so a pairing is a real choice. */
    fun contenders(ranked: List<PicksEngine.Pick>, count: Int = 8, seed: Long = 0): List<JSONObject> {
        if (ranked.size <= count) return ranked.map { it.item }.shuffled(java.util.Random(seed))
        val out = ArrayList<JSONObject>()
        val genresUsed = HashMap<String, Int>()
        val pool = ranked.take(40).shuffled(java.util.Random(seed))
        // first pass: at most one title per main genre; second pass: anything left
        for (pass in 0..1) {
            for (p in pool) {
                if (out.size >= count) break
                if (out.any { key(it) == key(p.item) }) continue
                val g = names(p.item, "genres").firstOrNull()?.lowercase().orEmpty()
                if (pass == 0 && g.isNotEmpty() && (genresUsed[g] ?: 0) >= 1) continue
                out.add(p.item); genresUsed[g] = (genresUsed[g] ?: 0) + 1
            }
        }
        return out.shuffled(java.util.Random(seed + 1))
    }

    /** Rounds left in a bracket of [n]: 8 -> 3, 4 -> 2, 2 -> 1. */
    fun rounds(n: Int): Int { var r = 0; var x = n; while (x > 1) { x = (x + 1) / 2; r++ }; return r }
}
