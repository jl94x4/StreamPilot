package com.servermanagerportal.mediaplayer.data

import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/**
 * The derivations of `MediaPlayerPerson` in native code, and the page they make for the shared native page container
 * (`NativePageView`): life facts, the "at a glance" tiles, the biography preview, the "known on this server" line and the
 * filmography grouped by decade. Texts come in as `strings` (the `person.*` keys of the web page, `{count}` style
 * placeholders) so the page never decides a word. Not here yet: portrait, backdrop and the "On this server" rail.
 */
class PersonScreen(private val today: () -> LocalDate = { LocalDate.now(ZoneOffset.UTC) }) {
    data class Credit(val id: String, val title: String, val year: Int?, val tv: Boolean, val role: String, val onServer: Boolean, val ratingKey: String)

    // ---- text and dates ----

    fun fill(template: String, vararg args: Pair<String, Any>): String {
        var out = template
        for ((k, v) in args) out = out.replace("{$k}", v.toString())
        return out
    }

    private val datePattern = Regex("^(\\d{4})-(\\d{2})-(\\d{2})")

    private fun parts(raw: String): Triple<Int, Int, Int>? =
        datePattern.find(raw.trim())?.destructured?.let { (y, m, d) -> Triple(y.toInt(), m.toInt(), d.toInt()) }

    /** `formatPersonDate`: day, short month, year in the locale; the raw text when it is not a date. */
    fun formatDate(raw: String, locale: String): String {
        val p = parts(raw) ?: return raw.trim()
        return try {
            DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(Locale.forLanguageTag(locale.ifEmpty { "en" }))
                .format(LocalDate.of(p.first, p.second, p.third))
        } catch (_: Exception) { raw.trim() }
    }

    /** `personAgeYears`: whole years from the birthday to `until` (a date) or today; null for an unreadable birthday or a negative age. */
    fun ageYears(birthday: String, until: String? = null): Int? {
        val b = parts(birthday) ?: return null
        val e = until?.let { parts(it) } ?: today().let { Triple(it.year, it.monthValue, it.dayOfMonth) }
        var age = e.first - b.first
        if (e.second < b.second || (e.second == b.second && e.third < b.third)) age -= 1
        return if (age >= 0) age else null
    }

    /** `daysUntilNextBirthday`: 0 today, else days to the next one (this year's, or next year's when it has passed). */
    fun daysUntilNextBirthday(birthday: String): Int? {
        val b = parts(birthday) ?: return null
        val now = today()
        fun on(year: Int): LocalDate? = try { LocalDate.of(year, b.second, b.third) } catch (_: Exception) { null }
        var next = on(now.year) ?: return null
        if (next.isBefore(now)) next = on(now.year + 1) ?: return null
        return java.time.temporal.ChronoUnit.DAYS.between(now, next).toInt()
    }

    /** `previewBiography`: the first paragraph when there are several, else the text cut at a sentence near 420 characters. */
    fun bioPreview(bio: String): Triple<String, String, Boolean> {
        val trimmed = bio.trim()
        if (trimmed.isEmpty()) return Triple("", "", false)
        val paragraphs = trimmed.split(Regex("\\n\\s*\\n")).map { it.trim() }.filter { it.isNotEmpty() }
        if (paragraphs.size > 1) return Triple(paragraphs[0], paragraphs.drop(1).joinToString("\n\n"), true)
        if (trimmed.length <= BIO_PREVIEW_CHARS) return Triple(trimmed, "", false)
        val cut = trimmed.substring(0, BIO_PREVIEW_CHARS)
        val end = maxOf(cut.lastIndexOf(". "), cut.lastIndexOf("! "), cut.lastIndexOf("? "), cut.lastIndexOf(' '))
        val preview = (if (end > 160) cut.substring(0, end + (if (cut[end] == ' ') 0 else 1)) else cut).trim()
        return Triple(preview, trimmed.substring(preview.length).trim(), true)
    }

    fun yearOf(raw: Any?): Int? = Regex("\\d{4}").find(Js.str(raw))?.value?.toInt()

    /** The credits as the page shows them: the full filmography, or the on-server titles when there is none. */
    fun credits(filmography: List<JSONObject>, items: List<JSONObject>): List<Credit> {
        if (filmography.isNotEmpty()) return filmography.map {
            Credit(Js.str(it.opt("id")), Js.str(it.opt("title")), yearOf(it.opt("year")), Js.str(it.opt("mediaType")) == "tv",
                Js.str(it.opt("role")), it.optBoolean("onServer", false), Js.str(it.opt("ratingKey")))
        }
        return items.map {
            val key = Js.str(it.opt("ratingKey"))
            Credit(key, Js.str(it.opt("title")), yearOf(it.opt("year")), Js.str(it.opt("type")) == "show", "", true, key)
        }
    }

    data class Tile(val label: String, val value: String, val sub: String = "")

    /** Up to four career tiles, in the web page's order: career span, busiest decade, credit count, next birthday. */
    fun glance(credits: List<Credit>, birthday: String, deceased: Boolean, s: Map<String, String>): List<Tile> {
        val rows = ArrayList<Tile>()
        val years = credits.mapNotNull { it.year }
        if (years.isNotEmpty()) {
            val from = years.min()
            val to = years.max()
            rows.add(Tile(s["careerLabel"].orEmpty(), fill(s["careerSpan"].orEmpty(), "from" to from, "to" to to),
                if (to > from) fill(s["careerYears"].orEmpty(), "count" to (to - from)) else ""))
            val buckets = HashMap<Int, Int>()
            years.forEach { y -> val k = y / 10 * 10; buckets[k] = (buckets[k] ?: 0) + 1 }
            val busiest = buckets.entries.sortedWith(compareByDescending<Map.Entry<Int, Int>> { it.value }.thenByDescending { it.key }).firstOrNull()
            if (busiest != null && buckets.size > 1) {
                rows.add(Tile(s["busiestDecade"].orEmpty(), fill(s["decadeLabel"].orEmpty(), "decade" to busiest.key),
                    fill(s["filmographyCount"].orEmpty(), "count" to busiest.value)))
            }
        }
        if (credits.isNotEmpty()) {
            val movies = credits.count { !it.tv }
            rows.add(Tile(s["creditsLabel"].orEmpty(), credits.size.toString(),
                fill(s["creditsSplit"].orEmpty(), "movies" to movies, "shows" to (credits.size - movies))))
        }
        if (birthday.isNotEmpty() && !deceased) {
            val days = daysUntilNextBirthday(birthday)
            if (days != null) {
                val age = ageYears(birthday)
                rows.add(Tile(s["nextBirthday"].orEmpty(), if (days == 0) s["today"].orEmpty() else fill(s["inDays"].orEmpty(), "count" to days),
                    if (age != null) fill(s["yearsOld"].orEmpty(), "count" to (age + if (days == 0) 0 else 1)) else ""))
            }
        }
        return rows.take(4)
    }

    /** Born, birthplace, died (with the age), place of death: only the ones the profile has. */
    fun lifeFacts(profile: JSONObject?, locale: String, s: Map<String, String>): List<Tile> {
        val birthday = Js.str(profile?.opt("birthday")).trim()
        val deathday = Js.str(profile?.opt("deathday")).trim()
        val age = ageYears(birthday, deathday.ifEmpty { null })
        val rows = ArrayList<Tile>()
        if (birthday.isNotEmpty()) rows.add(Tile(s["bornLabel"].orEmpty(), formatDate(birthday, locale)))
        Js.str(profile?.opt("placeOfBirth")).trim().takeIf { it.isNotEmpty() }?.let { rows.add(Tile(s["birthplaceLabel"].orEmpty(), it)) }
        if (deathday.isNotEmpty()) rows.add(Tile(s["diedLabel"].orEmpty(),
            formatDate(deathday, locale) + (if (age != null) " · " + fill(s["aged"].orEmpty(), "count" to age) else "")))
        Js.str(profile?.opt("placeOfDeath")).trim().takeIf { it.isNotEmpty() }?.let { rows.add(Tile(s["deathplaceLabel"].orEmpty(), it)) }
        return rows
    }

    /** Credits grouped by decade, newest first; those without a year last under "—". */
    fun decades(credits: List<Credit>): List<Pair<String, List<Credit>>> {
        val groups = LinkedHashMap<String, MutableList<Credit>>()
        credits.forEach { groups.getOrPut(it.year?.let { y -> (y / 10 * 10).toString() } ?: "—") { ArrayList() }.add(it) }
        return groups.entries.sortedWith { a, b ->
            when {
                a.key == "—" -> 1
                b.key == "—" -> -1
                else -> b.key.toInt() - a.key.toInt()
            }
        }.map { it.key to it.value.toList() }
    }

    // ---- the page ----

    private fun text(t: String, size: Double, weight: Int, color: String, line: Double, top: Double = 0.0, spacing: Double = 0.0, maxLines: Int = 0) =
        JSONObject().put("type", "text").put("text", t).put("size", size).put("weight", weight).put("color", color).put("line", line)
            .put("top", top).apply { if (spacing != 0.0) put("spacing", spacing); if (maxLines > 0) put("maxLines", maxLines) }

    private fun tileBox(t: Tile, key: String? = null): JSONObject {
        val kids = JSONArray().put(text(t.label.uppercase(), 5.0, 800, "#73FFFFFF", 7.0, spacing = 0.14))
            .put(text(t.value, 9.0, 900, "#FFFFFFFF", 12.0))
        if (t.sub.isNotEmpty()) kids.put(text(t.sub, 6.0, 400, "#80FFFFFF", 8.0))
        return JSONObject().put("type", "box").put("pad", 6).put("radius", 6).put("fill", "#0DFFFFFF").put("border", 0.5)
            .put("borderColor", "#30363D").put("gap", 2).put("children", kids).apply { if (key != null) put("key", key) }
    }

    private fun tileRow(tiles: List<Tile>, top: Double): JSONObject {
        val kids = JSONArray().also { a -> tiles.forEach { a.put(tileBox(it)) } }
        return JSONObject().put("type", "row").put("cols", 4).put("gap", 8).put("top", top).put("children", kids)
    }

    /**
     * `{profile, items, filmography, name, bioExpanded}` -> the page spec. `items` are the on-server titles; `strings`
     * carry the `person.*` words (`more`, `showLess`, `noBiography`, `fullFilmography`, ...).
     */
    fun page(name: String, profile: JSONObject?, items: List<JSONObject>, filmography: List<JSONObject>, strings: Map<String, String>,
             locale: String, bioExpanded: Boolean, menuOpen: Boolean): JSONObject {
        val birthday = Js.str(profile?.opt("birthday")).trim()
        val deceased = Js.str(profile?.opt("deathday")).trim().isNotEmpty()
        val rows = credits(filmography, items)
        val blocks = JSONArray()
        Js.str(profile?.opt("knownForDepartment")).trim().takeIf { it.isNotEmpty() }
            ?.let { blocks.put(text(it.uppercase(), 5.0, 900, "#F7C600", 7.0, spacing = 0.24)) }
        blocks.put(text(name, 14.0, 900, "#FFFFFFFF", 18.0, top = 2.0))
        val life = lifeFacts(profile, locale, strings)
        if (life.isNotEmpty()) blocks.put(tileRow(life, 8.0))
        val glance = glance(rows, birthday, deceased, strings)
        if (glance.isNotEmpty()) blocks.put(tileRow(glance, if (life.isNotEmpty()) 4.0 else 8.0))
        val bio = Js.str(profile?.opt("biography")).trim()
        val (preview, rest, hasMore) = bioPreview(bio)
        val shown = if (bio.isEmpty()) fill(strings["noBiography"].orEmpty(), "name" to name)
            else if (bioExpanded && hasMore) preview + (if (rest.isNotEmpty()) "\n\n$rest" else "") else preview
        blocks.put(text(shown, 7.0, 400, "#BFFFFFFF", 10.0, top = 10.0, maxLines = if (bioExpanded) 0 else 4))
        if (hasMore) blocks.put(JSONObject().put("type", "box").put("key", "person-bio-more").put("pad", 3).put("radius", 4).put("top", 2)
            .put("children", JSONArray().put(text(if (bioExpanded) strings["showLess"].orEmpty() else strings["more"].orEmpty(), 7.0, 700, "#F7C600", 10.0))))
        val known = items.take(3).map { Js.str(it.opt("title")) }.filter { it.isNotEmpty() }
        if (known.isNotEmpty()) blocks.put(text(strings["knownForOnServer"].orEmpty().uppercase() + "  ·  " + known.joinToString(" · "), 6.5, 600, "#99FFFFFF", 9.0, top = 6.0))
        if (rows.isNotEmpty()) {
            blocks.put(text(strings["fullFilmography"].orEmpty() + "   " + fill(strings["filmographyCount"].orEmpty(), "count" to rows.size), 9.0, 900, "#FFFFFFFF", 12.0, top = 16.0))
            for ((decade, list) in decades(rows)) {
                blocks.put(text((if (decade == "—") "—" else "${decade}s") + "   " + fill(strings["filmographyCount"].orEmpty(), "count" to list.size),
                    7.5, 800, "#FFFFFFFF", 10.0, top = 8.0))
                list.chunked(2).forEach { pair ->
                    val kids = JSONArray()
                    pair.forEach { c -> kids.put(creditBox(c, strings)) }
                    blocks.put(JSONObject().put("type", "row").put("cols", 2).put("gap", 6).put("top", 3).put("children", kids))
                }
            }
        }
        return JSONObject().put("vw", BrowseLayout.TV_VW).put("padL", if (menuOpen) 185.0 else 67.5).put("padT", 40.0).put("padR", 46.0)
            .put("gap", 0).put("accent", "#F7C600").put("blocks", blocks)
    }

    private fun creditBox(c: Credit, s: Map<String, String>): JSONObject {
        val type = if (c.tv) s["showType"].orEmpty() else s["movieType"].orEmpty()
        val title = (c.year?.toString() ?: "—") + "   " + c.title
        val kids = JSONArray().put(text(title, 7.5, 600, "#FFFFFFFF", 10.0, maxLines = 1))
            .put(text(c.role.ifEmpty { type } + if (c.onServer) "   ·   " + s["onServerBadge"].orEmpty() else "", 6.0, 400, "#73FFFFFF", 8.0, maxLines = 1))
        return JSONObject().put("type", "box").put("pad", 5).put("radius", 6).put("fill", if (c.onServer) "#14F7C600" else "#08FFFFFF")
            .put("gap", 1).put("children", kids).apply { if (c.ratingKey.isNotEmpty()) put("key", "credit~" + c.ratingKey) }
    }

    companion object {
        const val BIO_PREVIEW_CHARS = 420
    }
}
