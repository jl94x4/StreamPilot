package com.servermanagerportal.mediaplayer.owp

import org.json.JSONObject

/** A file the app could play for the room's title: what it knows about it, and how to learn more (a port of `matching.js`). */
class Candidate(
    val durationMs: Double? = null, val sizeBytes: Double? = null, val oshash: String? = null, val name: String? = null,
    val hasProbe: Boolean = false, val tag: Any? = null,
    /** The app's `id` for the file (the party's own media has id ""). */
    val id: String = "",
    /** Learns the file's duration: calls back with the duration, or null / an error. Cancelled through its signal. */
    val probe: ((OwpSignal, (Double?, Throwable?) -> Unit) -> Unit)? = null,
) {
    /** The app's value that reopens the file; the party follows a player attached with the same ref. */
    val ref: Any? get() = tag
}

object OwpMatching {
    private val NAMESPACES = listOf("imdb", "tmdb", "tvdb", "plex", "anilist", "anidb", "kitsu", "mal")

    /** The largest duration difference that is still `matched`. */
    const val MATCH_TOLERANCE_MS = 1500L
    private const val MAX_PROBES = 4
    private const val PROBE_BUDGET_MS = 60_000L

    private fun str(o: JSONObject?, k: String): String? = if (o != null && o.has(k) && o.get(k) is String) o.getString(k) else null
    private fun sub(o: JSONObject, k: String): JSONObject? = if (o.has(k)) o.get(k) as? JSONObject else null

    private fun sharesId(a: JSONObject?, b: JSONObject?): Boolean {
        if (a == null || b == null) return false
        return NAMESPACES.any { ns -> str(a, ns).let { it != null && it.isNotEmpty() && it == str(b, ns) } }
    }

    private fun differsId(a: JSONObject?, b: JSONObject?): Boolean {
        if (a == null || b == null) return false
        return NAMESPACES.any { ns ->
            val x = str(a, ns); val y = str(b, ns)
            x != null && x.isNotEmpty() && y != null && y.isNotEmpty() && x != y
        }
    }

    private fun fold(s: String) = buildString { for (c in s) append(if (c in 'A'..'Z') c + 32 else c) }
    private fun foldEqual(a: String?, b: String?) = !a.isNullOrEmpty() && !b.isNullOrEmpty() && fold(a) == fold(b)
    private fun sameSize(a: Double?, b: Double?) = a != null && a == b

    /** Whether a candidate's `durationMs` or a probe's answer is a duration: an integer from 1 to 604800000. */
    fun durationCounts(d: Double?) = d != null && OwpJson.isInt(d) && d >= 1 && d <= OwpMedia.MAX_DURATION_MS

    private fun sameFile(a: JSONObject?, b: JSONObject?): Boolean {
        if (a == null || b == null) return false
        val sa = if (a.has("sizeBytes") && a.get("sizeBytes") is Number) a.getDouble("sizeBytes") else null
        val sb = if (b.has("sizeBytes") && b.get("sizeBytes") is Number) b.getDouble("sizeBytes") else null
        return foldEqual(str(a, "oshash"), str(b, "oshash")) || (sameSize(sa, sb) && foldEqual(str(a, "name"), str(b, "name")))
    }

    /** Whether two descriptors name the same title (SDK.md 9.3). */
    fun sameTitle(a: JSONObject, b: JSONObject): Boolean {
        val kind = a.opt("kind")
        if (kind != b.opt("kind")) return false
        return when (kind) {
            "movie" -> sharesId(sub(a, "ids"), sub(b, "ids"))
            "episode" -> {
                if (sharesId(sub(a, "ids"), sub(b, "ids"))) return true
                val sa = sub(a, "series"); val sb = sub(b, "series")
                // Differing episode IDs beat equal numbers: the two sides may number the series differently.
                !differsId(sub(a, "ids"), sub(b, "ids")) && sa != null && sb != null && sharesId(sub(sa, "ids"), sub(sb, "ids")) &&
                    a.opt("season") is Number && num(a, "season") == num(b, "season") &&
                    a.opt("episode") is Number && num(a, "episode") == num(b, "episode")
            }
            "video" -> sameFile(sub(a, "file"), sub(b, "file"))
            else -> false
        }
    }

    private fun num(o: JSONObject, k: String): Double? = (o.opt(k) as? Number)?.toDouble()

    /** Orders candidates (SDK.md 9.4): equal oshash, equal size, equal name, known duration by smallest difference, unknown. Ties keep the resolver's order. */
    fun rank(media: JSONObject, candidates: List<Candidate>): List<Candidate> {
        val file = sub(media, "file")
        val fsize = if (file != null && file.has("sizeBytes") && file.get("sizeBytes") is Number) file.getDouble("sizeBytes") else null
        val mdur = media.getDouble("durationMs")
        fun key(c: Candidate): List<Double> {
            val known = durationCounts(c.durationMs)
            return listOf(
                if (foldEqual(c.oshash, str(file, "oshash"))) 0.0 else 1.0,
                if (sameSize(c.sizeBytes, fsize)) 0.0 else 1.0,
                if (foldEqual(c.name, str(file, "name"))) 0.0 else 1.0,
                if (known) 0.0 else 1.0,
                if (known) Math.abs(c.durationMs!! - mdur) else 0.0,
            )
        }
        return candidates.map { it to key(it) }.sortedWith { x, y ->
            for (i in x.second.indices) { val d = x.second[i] - y.second[i]; if (d != 0.0) return@sortedWith if (d < 0) -1 else 1 }
            0
        }.map { it.first }
    }

    sealed class Probe { class Took(val durationMs: Double?, val tookMs: Long) : Probe(); object Missed : Probe() }
    class Walk(val probed: List<Candidate>, val result: String, val choice: Candidate?, val deltaMs: Long?)

    /** The matching walk over ranked candidates (SDK.md 9.5). [learned] hears each candidate's delta as it becomes known, by index. */
    fun walk(media: JSONObject, ranked: List<Candidate>, runProbe: (Candidate, Long) -> Probe, learned: ((Int, Long) -> Unit)? = null): Walk {
        val probed = ArrayList<Candidate>()
        var result = "unavailable"; var choice: Candidate? = null; var deltaMs: Long? = null
        var probes = 0; var spent = 0L; var budgetGone = false
        val mdur = media.getDouble("durationMs")
        for ((index, c) in ranked.withIndex()) {
            var duration: Double? = null
            if (durationCounts(c.durationMs)) duration = c.durationMs
            else if (c.hasProbe) {
                if (probes == MAX_PROBES || budgetGone) continue
                when (val outcome = runProbe(c, PROBE_BUDGET_MS - spent)) {
                    is Probe.Missed -> { budgetGone = true; continue }
                    is Probe.Took -> {
                        spent += outcome.tookMs; probes++; probed.add(c)
                        duration = if (durationCounts(outcome.durationMs)) outcome.durationMs else null
                    }
                }
            }
            if (duration == null) continue
            val delta = (duration - mdur).toLong()
            learned?.invoke(index, delta)
            if (Math.abs(delta) <= MATCH_TOLERANCE_MS) return Walk(probed, "matched", c, delta)
            if (deltaMs == null || Math.abs(delta) < Math.abs(deltaMs)) { result = "mismatch"; choice = c; deltaMs = delta }
        }
        return Walk(probed, result, choice, deltaMs)
    }
}
