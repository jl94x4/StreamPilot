package com.servermanagerportal.mediaplayer.data

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.util.Locale

/**
 * Page-model stage 4: the meta chips of a movie / show title page (content rating, release date, runtime, show progress,
 * audience rating, Common Sense age, HDR badge), derived here instead of in `MediaPlayerDetails` (`metaChips`).
 * Port of `formatPlayerDate`, `formatPlayerDuration`, `isFuturePlayerDate` and `detectPlayerHdrLabel`.
 * Output: [{l, i, a}] with `i` the icon kind ('cal', 'clock', 'star', 'csm' or '').
 */
object ItemChips {
    /** `strings.t(key, vars)`; [dateFormat] is the Settings -> Titles date format id; [today] and [zone] are injectable for tests. */
    class Env(val t: (String, Map<String, Any?>) -> String, val locale: String, val dateFormat: String, val today: LocalDate = LocalDate.now(), val zone: ZoneId = ZoneId.systemDefault())

    fun duration(ms: Any?): String {
        val totalMin = Math.round(Js.number(ms).let { if (it.isNaN()) 0.0 else it } / 60000.0)
        if (totalMin <= 0) return ""
        if (totalMin < 60) return "${totalMin}m"
        val h = totalMin / 60
        val m = totalMin % 60
        return if (m != 0L) "${h}h ${m}m" else "${h}h"
    }

    private fun parseDate(value: Any?, zone: ZoneId): LocalDate? {
        val raw = Js.strNullish(value)
        if (raw.isEmpty()) return null
        return try {
            if (value is Number || Regex("""^\d+$""").matches(raw)) {
                val stamp = raw.toDouble()
                Instant.ofEpochMilli((stamp * (if (stamp > 1e12) 1 else 1000)).toLong()).atZone(zone).toLocalDate()
            } else if (Regex("""^\d{4}-\d{2}-\d{2}$""").matches(raw)) {
                LocalDate.parse(raw)
            } else {
                runCatching { Instant.parse(raw).atZone(zone).toLocalDate() }.getOrNull()
                    ?: runCatching { LocalDateTime.parse(raw).toLocalDate() }.getOrNull()
                    ?: runCatching { LocalDate.parse(raw.take(10)) }.getOrNull()
            }
        } catch (e: Exception) { null }
    }

    private fun ordinalDay(day: Int): String {
        val tens = day % 100
        if (tens in 11..13) return "${day}th"
        return "$day" + when (day % 10) { 1 -> "st"; 2 -> "nd"; 3 -> "rd"; else -> "th" }
    }

    fun isFuture(value: Any?, env: Env): Boolean = parseDate(value, env.zone)?.isAfter(env.today) ?: false

    fun date(value: Any?, env: Env): String {
        val d = parseDate(value, env.zone) ?: return ""
        val loc = Locale.forLanguageTag(env.locale.ifEmpty { "en" })
        val day = d.dayOfMonth
        val year = d.year
        fun month(style: TextStyle) = d.month.getDisplayName(style, loc)
        fun pad(n: Int) = n.toString().padStart(2, '0')
        return when (env.dateFormat) {
            "longDayFirst" -> "$day ${month(TextStyle.FULL_STANDALONE)} $year"
            "ordinal" -> if (Regex("""^en\b""", RegexOption.IGNORE_CASE).containsMatchIn(env.locale)) "${ordinalDay(day)} ${month(TextStyle.FULL_STANDALONE)} $year" else "$day ${month(TextStyle.FULL_STANDALONE)} $year"
            "weekday" -> DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL).withLocale(loc).format(d)
            "short" -> DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(loc).format(d)
            "shortDayFirst" -> "$day ${month(TextStyle.SHORT_STANDALONE)} $year"
            "numericDMY" -> "${pad(day)}/${pad(d.monthValue)}/$year"
            "numericMDY" -> "${pad(d.monthValue)}/${pad(day)}/$year"
            "iso" -> "$year-${pad(d.monthValue)}-${pad(day)}"
            else -> DateTimeFormatter.ofLocalizedDate(FormatStyle.LONG).withLocale(loc).format(d)
        }
    }

    // ---- HDR badge (hdrBadge.js) ----
    private val priority = mapOf("DV HDR10" to 6, "DV" to 5, "HDR10+" to 4, "HDR10" to 3, "HLG" to 2, "HDR" to 1)
    private fun better(a: String?, b: String?): String? = if (b == null) a else if (a == null) b else if ((priority[b] ?: 0) > (priority[a] ?: 0)) b else a

    private fun truthyDovi(v: Any?): Boolean = v == true || (v is Number && v.toDouble() == 1.0) || Js.str(v).lowercase().let { it == "true" || it == "1" }

    private fun fromStream(video: JSONObject?): String? {
        if (video == null) return null
        val disp = Js.str(video.opt("displayTitle")).lowercase()
        val vdr = Js.str(video.opt("videoDynamicRange")).lowercase()
        val vdrt = Js.str(video.opt("videoDynamicRangeType")).lowercase()
        val trc = Js.str(video.opt("colorTrc")).lowercase()
        val prim = Js.str(video.opt("colorPrimaries")).lowercase()
        val padded = " $disp "
        val hdr10Color = (trc == "smpte2084" || trc == "pq" || trc == "pq_transfer") && prim.contains("bt2020")
        val hasHdr10 = (disp.contains("hdr10") && !disp.contains("hdr10+") && !disp.contains("hdr10plus")) || vdr == "hdr10" || vdrt == "hdr10" || hdr10Color
        val doviProfile = video.opt("DOVIProfile")
        val isDv = truthyDovi(video.opt("DOVIPresent")) ||
            (!Js.isNullish(doviProfile) && Js.strNullish(doviProfile).trim().isNotEmpty()) ||
            disp.contains("dolby vision") || disp.contains("dovi") ||
            Regex("""(?:^|[^a-z0-9])dv(?:[^a-z0-9]|$)""").containsMatchIn(padded.replace(Regex("dvd|dvdr|dvdrip|dremux"), " ")) ||
            vdr.contains("dolby vision") || vdrt.contains("dolby vision")
        if (isDv) return if (hasHdr10) "DV HDR10" else "DV"
        if (disp.contains("hdr10+") || disp.contains("hdr10plus") || vdr == "hdr10+" || vdrt == "hdr10+") return "HDR10+"
        if (disp.contains("hdr10") || vdr == "hdr10" || vdrt == "hdr10" || hdr10Color) return "HDR10"
        if (disp.contains("hlg") || vdr == "hlg" || vdrt == "hlg" || trc == "arib-std-b67" || trc == "hlg") return "HLG"
        if (Regex("""\bhdr\b""").containsMatchIn(disp) || vdr == "hdr" || vdrt == "hdr" || trc == "smpte2084" || trc == "pq") return "HDR"
        return null
    }

    private fun fromFileName(fileName: Any?): String? {
        val name = Js.str(fileName)
        if (name.isEmpty()) return null
        val i = RegexOption.IGNORE_CASE
        val hasSdr = Regex("""(?<![a-z0-9])sdr(?![a-z0-9])""", i).containsMatchIn(name)
        val hasDv = Regex("""(?<![a-z0-9])(?:(?:dv(?!d|dr|drip|dremux|db|bd|br))|dovi|dolby[.\s_\-\[\]\(\)]+vision)(?![a-z0-9])""", i).containsMatchIn(name)
        val hasHdr10Plus = Regex("""(?<![a-z0-9])(?:hdr10\+|hdr10plus)(?![a-z0-9])""", i).containsMatchIn(name)
        val hasHdr10 = Regex("""(?<![a-z0-9])hdr10(?!\+)(?![a-z0-9])""", i).containsMatchIn(name)
        val hasHlg = Regex("""(?<![a-z0-9])hlg(?![a-z0-9])""", i).containsMatchIn(name)
        val hasHdr = Regex("""(?<![a-z0-9])hdr(?!10\+?)(?![a-z0-9])""", i).containsMatchIn(name)
        return when {
            hasDv && hasHdr10 -> "DV HDR10"
            hasDv -> "DV"
            hasHdr10Plus -> "HDR10+"
            hasHdr10 -> "HDR10"
            hasHlg -> "HLG"
            hasHdr && !hasSdr -> "HDR"
            else -> null
        }
    }

    /** `detectPlayerHdrLabel({mediaInfo, mediaIndex})`. */
    fun hdrBadge(mediaInfo: JSONArray?, mediaIndex: Int): String? {
        val list = (0 until (mediaInfo?.length() ?: 0)).mapNotNull { mediaInfo!!.optJSONObject(it) }
        val preferred = list.getOrNull(minOf(maxOf(0, mediaIndex), maxOf(0, list.size - 1))) ?: list.firstOrNull()
        var best: String? = null
        val medias = if (preferred != null) listOf(preferred) else list
        for (m in medias) {
            val parts = m.optJSONArray("parts") ?: continue
            for (i in 0 until parts.length()) {
                val part = parts.optJSONObject(i) ?: continue
                best = better(best, fromStream(part.optJSONObject("video")))
                best = better(best, fromFileName(part.opt("fileName")))
            }
        }
        return best
    }

    /** The chips a movie / show page shows. [item] has type, contentRating, originallyAvailableAt, year, durationMs, leafCount, viewedLeafCount, audienceRating, commonSenseMedia; [hdrMedia] / [mediaIndex] pick the badge. */
    fun derive(item: JSONObject, hdrMedia: JSONArray?, mediaIndex: Int, env: Env): JSONArray {
        val out = JSONArray()
        fun add(label: String, icon: String = "", accent: Boolean = false) { out.put(JSONObject().put("l", label).put("i", icon).put("a", accent)) }
        val type = item.optString("type")
        if (Js.truthy(item.opt("contentRating"))) add(Js.str(item.opt("contentRating")))
        val released = item.opt("originallyAvailableAt")
        val dateText = date(released, env)
        if (dateText.isNotEmpty()) {
            val future = isFuture(released, env)
            add(if (future) env.t("mediaPlayerPage.releasingOn", mapOf("date" to dateText)) else dateText, "cal", future)
        } else if (Js.truthy(item.opt("year"))) add(Js.str(item.opt("year")), "cal")
        if (Js.truthy(item.opt("durationMs"))) duration(item.opt("durationMs")).takeIf { it.isNotEmpty() }?.let { add(it, "clock") }
        val total = Js.number(item.opt("leafCount")).let { if (it.isNaN()) 0.0 else it }
        val watched = Js.number(item.opt("viewedLeafCount")).let { if (it.isNaN()) 0.0 else it }
        if ((type == "show" || type == "season") && total > 0) add(env.t("mediaPlayerPage.episodeProgressValue", mapOf("watched" to watched.toLong(), "total" to total.toLong())))
        if (Js.truthy(item.opt("audienceRating"))) add(Js.str(item.opt("audienceRating")), "star")
        item.optJSONObject("commonSenseMedia")?.takeIf { Js.truthy(it.opt("ageLabel")) }?.let { add(Js.str(it.opt("ageLabel")), "csm") }
        hdrBadge(hdrMedia, mediaIndex)?.let { add(it) }
        return out
    }

    fun diff(kotlin: JSONArray, page: JSONArray?): List<String> {
        val b = page ?: JSONArray()
        val out = ArrayList<String>()
        if (kotlin.length() != b.length()) { out.add("chips kotlin=${(0 until kotlin.length()).map { kotlin.getJSONObject(it).optString("l") }} page=${(0 until b.length()).map { b.getJSONObject(it).optString("l") }}"); return out }
        for (i in 0 until kotlin.length()) {
            val x = kotlin.getJSONObject(i); val y = b.getJSONObject(i)
            for (f in listOf("l", "i")) if (x.optString(f) != y.optString(f)) out.add("chip $i $f kotlin='${x.optString(f)}' page='${y.optString(f)}'")
            if (x.optBoolean("a") != y.optBoolean("a")) out.add("chip $i accent")
        }
        return out
    }

    // ---- rating pills (toCombinedRatings + the pills block of DetailsNativePage) ----

    private fun finite(v: Any?): Boolean = Js.number(v).let { !it.isNaN() && !it.isInfinite() }
    private fun source(sources: JSONObject?, key: String) = sources?.opt(key) != false

    /** Rating pills [{k, s, f?}]: rt, rta, imdb, tmdb, tvdb, for the sources switched on in Settings -> Ratings shown. */
    fun ratingPills(ratings: JSONObject?, sources: JSONObject?, scores: JSONObject? = ratings): JSONArray {
        val out = JSONArray()
        if (ratings == null) return out
        fun pill(k: String, s: String, f: Boolean? = null) { out.put(JSONObject().put("k", k).put("s", s).also { if (f != null) it.put("f", f) }) }
        val critics = if (source(sources, "rtCritics")) ratings.optJSONObject("rottenTomatoes") else null
        val audience = if (source(sources, "rtAudience")) ratings.optJSONObject("popcorn") else null
        fun pct(o: JSONObject?): Any? = o?.opt("percent")?.takeIf { !Js.isNullish(it) }
        if (critics != null || audience != null) {
            val cs = pct(critics)
            val au = pct(audience)
            // Number(undefined) is NaN (no pill); a score that is there is always finite
            if (cs != null && finite(cs)) pill("rt", "${Js.str(Js.json(Js.number(cs)))}%", critics?.opt("fresh") != false)
            if (au != null && finite(au)) pill("rta", "${Js.str(Js.json(Js.number(au)))}%", audience?.opt("fresh") != false)
        }
        val imdbRow = if (source(sources, "imdb")) ratings.optJSONObject("imdb") else null
        if (imdbRow != null) {
            val raw = Js.number(imdbRow.opt("value"))
            val v = if (raw > 10) raw / 10 else raw
            if (!v.isNaN()) pill("imdb", if (v == Math.rint(v)) v.toLong().toString() else String.format(Locale.US, "%.1f", v))
        }
        if (source(sources, "tmdb")) pct(scores?.optJSONObject("tmdb"))?.let { pill("tmdb", "${Js.str(Js.json(Js.number(it)))}%") }
        if (source(sources, "tvdb")) {
            val tv = scores?.optJSONObject("tvdb")
            val value = tv?.opt("value")
            if (tv != null && !Js.isNullish(value)) {
                val n = Js.number(value)
                // Over 10 it is TheTVDB's popularity score (no upper limit), not a rating: "168%" means nothing
                if (n <= 10) pill("tvdb", String.format(Locale.US, "%.1f", n))
            }
        }
        return out
    }

    fun pillsDiff(kotlin: JSONArray, page: JSONArray?): List<String> {
        val b = page ?: JSONArray()
        fun txt(a: JSONArray) = (0 until a.length()).map { a.getJSONObject(it).let { o -> "${o.optString("k")}=${o.optString("s")}${if (o.has("f")) (if (o.optBoolean("f")) "+" else "-") else ""}" } }
        val x = txt(kotlin); val y = txt(b)
        return if (x == y) emptyList() else listOf("pills kotlin=$x page=$y")
    }

    // ---- premiere line (newSeasonInfo + premiereLineText) ----

    /** "Premieres Today" and friends for a movie / show about to arrive or just arrived; "" when none. [dayLocale] is the device locale (the page asks the browser's). */
    fun premiere(item: JSONObject, enabled: Boolean, env: Env, dayLocale: Locale = Locale.getDefault()): String {
        if (!enabled) return ""
        val type = item.optString("type")
        if (type != "movie" && type != "show") return ""
        val m = Regex("""^(\d{4})-(\d{2})-(\d{2})""").find(Js.str(item.opt("originallyAvailableAt")).trim()) ?: return ""
        val aired = runCatching { LocalDate.of(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt()) }.getOrNull() ?: return ""
        val days = java.time.temporal.ChronoUnit.DAYS.between(aired, env.today)
        if (days > 14 || days < -7) return ""
        if (days > 0) return ""
        val day = aired.dayOfWeek.getDisplayName(TextStyle.FULL_STANDALONE, dayLocale)
        return when {
            days == 0L -> env.t("mediaPlayerPage.premieresToday", emptyMap())
            days < 0 -> env.t("mediaPlayerPage.premieresOn", mapOf("day" to day))
            else -> ""
        }
    }
}
