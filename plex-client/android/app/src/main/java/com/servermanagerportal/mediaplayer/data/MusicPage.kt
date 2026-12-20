package com.servermanagerportal.mediaplayer.data

import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * The words and rows of a music artist / album page, ported from `MediaPlayerDetails.tsx` and `MediaPlayerMusicTracks.tsx`:
 * the shortened bio, the facts chips (born / formed / active since), the anniversary line and the track list rows.
 * Pure (no Context) so they are tested against the web's own rules.
 */
object MusicPage {
    private const val SUMMARY_MAX = 520

    /** `shortMusicSummary`: a bio can run to thousands of characters, keep the first few lines and end on a sentence. */
    fun shortSummary(text: String): String {
        val clean = text.replace(Regex("\\s+"), " ").trim()
        if (clean.length <= SUMMARY_MAX) return clean
        val head = clean.substring(0, SUMMARY_MAX)
        val sentenceEnd = maxOf(head.lastIndexOf(". "), head.lastIndexOf("! "), head.lastIndexOf("? "))
        if (sentenceEnd > SUMMARY_MAX * 0.5) return head.substring(0, sentenceEnd + 1)
        val word = head.lastIndexOf(' ')
        return head.substring(0, if (word > 0) word else SUMMARY_MAX).replace(Regex("[,;:\\s]+$"), "") + "…"
    }

    /** `formatPlayerDuration`: "3m", "1h", "1h 4m"; empty for nothing. */
    fun duration(ms: Double): String {
        val total = Math.round(ms / 60000.0)
        if (total <= 0) return ""
        if (total < 60) return "${total}m"
        val h = total / 60
        val m = total % 60
        return if (m > 0L) "${h}h ${m}m" else "${h}h"
    }

    private fun parseDate(v: String): LocalDate? = try {
        when (v.length) {
            4 -> LocalDate.of(v.toInt(), 7, 1)
            7 -> LocalDate.parse("$v-01")
            else -> LocalDate.parse(v.take(10))
        }
    } catch (_: Exception) { null }

    private fun yearsBetween(from: String, to: String? = null, today: LocalDate = LocalDate.now()): Int? {
        val a = parseDate(from) ?: return null
        val b = if (to != null) parseDate(to) ?: return null else today
        var years = b.year - a.year
        if (b.monthValue < a.monthValue || (b.monthValue == a.monthValue && b.dayOfMonth < a.dayOfMonth)) years -= 1
        return if (years >= 0) years else null
    }

    private fun factDate(value: String, locale: Locale): String {
        if (Regex("^\\d{4}$").matches(value)) return value
        val d = parseDate(value) ?: return value
        return if (value.length == 7) d.format(DateTimeFormatter.ofPattern("LLLL yyyy", locale)) else d.format(DateTimeFormatter.ofPattern("d MMMM yyyy", locale))
    }

    /** `artistFactChips`: born (age) / died, or formed / split, and active since. */
    fun factChips(facts: JSONObject, activeSince: Int?, locale: Locale = Locale.ENGLISH, today: LocalDate = LocalDate.now()): List<String> {
        val out = ArrayList<String>()
        val kind = facts.optString("kind")
        val begin = facts.optString("begin")
        val end = facts.optString("end")
        val area = facts.optString("beginArea")
        val where = if (area.isNotEmpty()) " in $area" else ""
        if (kind == "person" && begin.isNotEmpty()) {
            if (end.isNotEmpty()) {
                val age = yearsBetween(begin, end, today)
                out.add("${factDate(begin, locale)} – ${factDate(end, locale)}${if (age != null) " (aged $age)" else ""}")
            } else {
                val age = yearsBetween(begin, null, today)
                out.add("Born ${factDate(begin, locale)}$where${if (age != null) " ($age)" else ""}")
            }
        } else if (kind == "group" && begin.isNotEmpty()) {
            out.add("Formed ${begin.take(4)}$where${if (end.isNotEmpty()) " · split ${end.take(4)}" else ""}")
        }
        // a band's "Formed" year already says when they started; "Active since" is for solo artists and unknowns
        if (activeSince != null && !(kind == "group" && begin.isNotEmpty())) out.add("Active since $activeSince")
        return out
    }

    /** `anniversaryLabel`: an album a round number of years old this year (10, 15, 20 ...); the biggest wins. */
    fun anniversary(albums: List<JSONObject>, own: Boolean = false, today: LocalDate = LocalDate.now(), locale: Locale = Locale.ENGLISH): String? {
        var best: Triple<Int, String, LocalDate?>? = null
        for (album in albums) {
            val raw = Js.str(album.opt("originallyAvailableAt"))
            val year = raw.take(4).toIntOrNull() ?: Js.number(album.opt("year")).let { if (it.isNaN()) 0 else it.toInt() }
            val age = today.year - year
            if (year == 0 || age < 10 || age % 5 != 0) continue
            val date = if (Regex("^\\d{4}-\\d{2}-\\d{2}.*").matches(raw)) try { LocalDate.of(today.year, raw.substring(5, 7).toInt(), raw.substring(8, 10).toInt()) } catch (_: Exception) { null } else null
            if (best == null || age > best.first) best = Triple(age, Js.str(album.opt("title")), date)
        }
        val b = best ?: return null
        val subject = if (own) "Turns" else "${b.second} turns"
        val date = b.third ?: return "$subject ${b.first} this year"
        val when_ = date.format(DateTimeFormatter.ofPattern("d MMMM", locale))
        val passed = date.isBefore(today.minusDays(1))
        if (passed) return "${if (own) "Turned" else "${b.second} turned"} ${b.first} on $when_"
        return "$subject ${b.first} on $when_"
    }

    private fun num(o: JSONObject, f: String) = Js.number(o.opt(f)).let { if (it.isNaN()) 0.0 else it }

    /**
     * The rows of a track list: number (the track's own, or the rank in a "Known For" list), title, the album under it in a ranked list,
     * play count and length; a multi-disc album gets a "Disc n" heading ahead of the first track of each disc.
     */
    fun trackRows(tracks: List<JSONObject>, ranked: Boolean, t: (String, Map<String, Any?>) -> String): JSONArray {
        val out = JSONArray()
        val discs = tracks.map { num(it, "parentIndex").let { d -> if (d > 0) d.toInt() else 1 } }.toSet()
        val showDiscs = !ranked && discs.size > 1
        var lastDisc = -1
        tracks.forEachIndexed { i, row ->
            val disc = num(row, "parentIndex").let { d -> if (d > 0) d.toInt() else 1 }
            val plays = num(row, "viewCount").toInt()
            val c = JSONObject().put("key", Js.str(row.opt("ratingKey"))).put("title", Js.str(row.opt("title")))
                .put("num", if (ranked) (i + 1).toString() else (num(row, "index").let { n -> if (n > 0) n.toInt() else i + 1 }).toString())
                .put("sub", if (ranked) Js.str(row.opt("seasonTitle")) else "")
                .put("plays", if (plays > 0) t(if (plays == 1) "mediaPlayerPage.playCount" else "mediaPlayerPage.playCount_plural", mapOf("count" to plays)) else "")
                .put("time", duration(num(row, "durationMs")))
            if (showDiscs && disc != lastDisc) c.put("disc", t("mediaPlayerPage.discNumber", mapOf("number" to disc)))
            lastDisc = disc
            out.put(c)
        }
        return out
    }
}
