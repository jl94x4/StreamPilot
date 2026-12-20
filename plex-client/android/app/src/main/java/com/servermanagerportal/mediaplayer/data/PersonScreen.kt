package com.servermanagerportal.mediaplayer.data

import com.servermanagerportal.mediaplayer.NativeTheme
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

    data class Tile(val label: String, val value: String, val sub: String = "", val icon: String = "")

    /** Up to four career tiles, in the web page's order: career span, busiest decade, credit count, next birthday. */
    fun glance(credits: List<Credit>, birthday: String, deceased: Boolean, s: Map<String, String>): List<Tile> {
        val rows = ArrayList<Tile>()
        val years = credits.mapNotNull { it.year }
        if (years.isNotEmpty()) {
            val from = years.min()
            val to = years.max()
            rows.add(Tile(s["careerLabel"].orEmpty(), fill(s["careerSpan"].orEmpty(), "from" to from, "to" to to),
                if (to > from) fill(s["careerYears"].orEmpty(), "count" to (to - from)) else "", "clap"))
            val buckets = HashMap<Int, Int>()
            years.forEach { y -> val k = y / 10 * 10; buckets[k] = (buckets[k] ?: 0) + 1 }
            val busiest = buckets.entries.sortedWith(compareByDescending<Map.Entry<Int, Int>> { it.value }.thenByDescending { it.key }).firstOrNull()
            if (busiest != null && buckets.size > 1) {
                rows.add(Tile(s["busiestDecade"].orEmpty(), fill(s["decadeLabel"].orEmpty(), "decade" to busiest.key),
                    fill(s["filmographyCount"].orEmpty(), "count" to busiest.value), "calendar"))
            }
        }
        if (credits.isNotEmpty()) {
            val movies = credits.count { !it.tv }
            rows.add(Tile(s["creditsLabel"].orEmpty(), credits.size.toString(),
                fill(s["creditsSplit"].orEmpty(), "movies" to movies, "shows" to (credits.size - movies)), "film"))
        }
        if (birthday.isNotEmpty() && !deceased) {
            val days = daysUntilNextBirthday(birthday)
            if (days != null) {
                val age = ageYears(birthday)
                rows.add(Tile(s["nextBirthday"].orEmpty(), if (days == 0) s["today"].orEmpty() else fill(s["inDays"].orEmpty(), "count" to days),
                    if (age != null) fill(s["yearsOld"].orEmpty(), "count" to (age + if (days == 0) 0 else 1)) else "", "cake"))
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
        if (birthday.isNotEmpty()) rows.add(Tile(s["bornLabel"].orEmpty(), formatDate(birthday, locale), "", "calendar"))
        Js.str(profile?.opt("placeOfBirth")).trim().takeIf { it.isNotEmpty() }?.let { rows.add(Tile(s["birthplaceLabel"].orEmpty(), it, "", "pin")) }
        if (deathday.isNotEmpty()) rows.add(Tile(s["diedLabel"].orEmpty(),
            formatDate(deathday, locale) + (if (age != null) " · " + fill(s["aged"].orEmpty(), "count" to age) else ""), "", "calendar"))
        Js.str(profile?.opt("placeOfDeath")).trim().takeIf { it.isNotEmpty() }?.let { rows.add(Tile(s["deathplaceLabel"].orEmpty(), it, "", "pin")) }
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
    // Sizes are the web page's rem values at the TV root (20px, page zoom 0.5): 1rem = 10 layout units, 1px = 0.5.

    private fun rgba(rgb: String, alpha: Double): String {
        val p = rgb.trim().split(Regex("[ ,]+")).mapNotNull { it.toIntOrNull() }
        val (r, g, b) = if (p.size >= 3) Triple(p[0], p[1], p[2]) else NativeTheme.rgbOf(NativeTheme.gold)
        return String.format("#%02X%02X%02X%02X", (alpha * 255).toInt().coerceIn(0, 255), r, g, b)
    }

    /** Phone page (`extras.phone`): one column, narrower rails, words 10% smaller; `extras.vw` is the css width / 2 (1 unit = 2 css px, as on the TV). */
    private var phone = false
    private val ts get() = if (phone) 0.9 else 1.0

    private fun text(t: String, size: Double, weight: Int, color: String, line: Double, top: Double = 0.0, spacing: Double = 0.0, maxLines: Int = 0, align: String = "") =
        JSONObject().put("type", "text").put("text", t).put("size", size * REM * ts).put("weight", weight).put("color", color).put("line", line * REM * ts)
            .put("top", top * REM).apply { if (spacing != 0.0) put("spacing", spacing); if (maxLines > 0) put("maxLines", maxLines); if (align.isNotEmpty()) put("align", align) }

    private fun arr(vararg o: JSONObject) = JSONArray().also { a -> o.forEach { a.put(it) } }

    private fun tileBox(t: Tile, accent: String): JSONObject {
        val label = JSONObject().put("type", "row").put("widths", JSONArray().put(8.0).put(0.0)).put("gap", 3.5).put("vcenter", true).put("children", arr(
            JSONObject().put("type", "icon").put("url", t.icon).put("iw", 8.0).put("ih", 8.0).put("color", rgba(accent, 1.0)),
            text(t.label.uppercase(), 6.0, 700, "#73FFFFFF", 8.0, spacing = 0.14)))
        val kids = arr(label, text(t.value, if (phone) 10.3 else 11.5, 900, "#FFFFFFFF", 13.2, top = 2.5))
        if (t.sub.isNotEmpty()) kids.put(text(t.sub, 7.0, 400, "#80FFFFFF", 9.0, top = 1.0))
        return JSONObject().put("type", "box").put("pad", 7.0).put("radius", 7.65).put("fill", "#0DFFFFFF").put("border", 0.5)
            .put("borderColor", "#17FFFFFF").put("gap", 0).put("children", kids)
    }

    /**
     * Their signature, from Wikimedia Commons (Wikidata's "signature" picture): a small tile under the facts, drawn in white
     * whatever colour the ink is. Only when there is one; the same size on TV and phone.
     */
    private fun signatureBox(profile: JSONObject?, strings: Map<String, String>, accent: String): JSONObject? {
        val url = Js.str(profile?.opt("signature")).trim()
        if (url.isEmpty()) return null
        val label = JSONObject().put("type", "row").put("widths", JSONArray().put(8.0).put(0.0)).put("gap", 3.5).put("vcenter", true).put("children", arr(
            JSONObject().put("type", "icon").put("url", "pencil").put("iw", 8.0).put("ih", 8.0).put("color", rgba(accent, 1.0)),
            text(strings["signature"].orEmpty().ifEmpty { "Signature" }.uppercase(), 6.0, 700, "#73FFFFFF", 8.0, spacing = 0.14)))
        val ink = JSONObject().put("type", "image").put("url", url).put("iw", if (phone) 120.0 else 150.0).put("ih", if (phone) 36.0 else 44.0)
            .put("fit", "contain").put("tint", true).put("top", 4.0)
        val box = JSONObject().put("type", "box").put("pad", 7.0).put("radius", 7.65).put("fill", "#0DFFFFFF").put("border", 0.5)
            .put("borderColor", "#17FFFFFF").put("gap", 0).put("children", arr(label, ink))
        // one tile wide, like the facts above it
        return JSONObject().put("type", "row").put("cols", 2).put("fixed", true).put("gap", 6.75).put("top", 7.5 * REM)
            .put("children", arr(box, JSONObject().put("type", "spacer").put("h", 1.0)))
    }

    private fun tileRow(tiles: List<Tile>, top: Double, accent: String) = JSONObject().put("type", "row").put("cols", 2).put("fixed", true).put("gap", 6.75).put("top", top * REM)
        .put("children", JSONArray().also { a -> tiles.forEach { a.put(tileBox(it, accent)) } })

    /**
     * `name, profile, items, filmography` + `extras` ({photo, backdrop, rail:[{key,img}], accent, railTitle, railCount, initials, loading}) -> the page spec.
     * `items` are the on-server titles; `strings` carry the `person.*` words.
     */
    fun page(name: String, profile: JSONObject?, items: List<JSONObject>, filmography: List<JSONObject>, strings: Map<String, String>,
             locale: String, bioExpanded: Boolean, menuOpen: Boolean, extras: JSONObject = JSONObject()): JSONObject {
        phone = extras.optBoolean("phone", false)
        val accent = extras.optString("accent", NativeTheme.spaced(NativeTheme.accent))
        val accentSoft = rgba(accent, 1.0)
        val birthday = Js.str(profile?.opt("birthday")).trim()
        val deathday = Js.str(profile?.opt("deathday")).trim()
        val deceased = deathday.isNotEmpty()
        val rows = credits(filmography, items)
        val blocks = JSONArray()
        val rail = extras.optJSONArray("rail")
        val hasRail = rail != null && rail.length() > 0
        val tab = if (!hasRail) "about" else extras.optString("tab").ifEmpty { "about" }
        val shell = extras.optBoolean("shell", false) // the page before its data has loaded: the one-line header and a loading line
        val compact = (hasRail && tab == "server") || shell // the titles of theirs on this server come first, under a one-line header
        val resSel = extras.optString("res")

        // hero: round portrait with its ring, the living / deceased pill and the name, centred (the TV viewport is below the web page's lg breakpoint)
        if (phone) blocks.put(JSONObject().put("type", "box").put("key", "person-back").put("hug", true).put("pad", 4.0).put("radius", 6.0).put("top", 0.0)
            .put("children", arr(text("←   " + extras.optString("backLabel", "Back"), 8.0 / REM, 700, "#B3FFFFFF", 10.0 / REM))))
        val photo = extras.optString("photo")
        if (compact) compactHeader(blocks, name, photo, profile, extras, accentSoft) else {
        blocks.put(JSONObject().put("type", "image").put("url", photo).put("iw", if (phone) 90.0 else 130.0).put("ih", if (phone) 90.0 else 130.0).put("circle", true).put("ring", 2.0).put("align", "center")
            .put("text", if (photo.isEmpty()) extras.optString("initials") else "").put("size", if (phone) 32.0 else 45.0).put("top", if (phone) 9.0 else 0.0))
        if (birthday.isNotEmpty() || deceased) {
            val label = (if (deceased) strings["deceased"] else strings["living"]).orEmpty().uppercase()
            blocks.put(JSONObject().put("type", "box").put("hug", true).put("pad", 3.0).put("radius", 11.0).put("align", "center").put("top", 0.0).put("up", 11.5)
                .put("fill", if (deceased) "#FFE4E4E7" else "#FF10B981")
                .put("children", arr(text("●  $label", 6.8, 900, if (deceased) "#FF18181B" else "#FF052E1F", 9.0, spacing = 0.12, align = "center"))))
        }
        blocks.put(text(name, if (phone) 18.0 else 21.5, 900, "#FFFFFFFF", 23.2, top = 11.0 / REM, align = "center").apply { if (!phone) put("maxW", 162.0) })

        }
        if (hasRail) blocks.put(tabsRow(extras, rail!!.length(), tab, accentSoft))
        if (!compact) {
        // copy
        Js.str(profile?.opt("knownForDepartment")).trim().takeIf { it.isNotEmpty() }
            ?.let { blocks.put(text(it.uppercase(), 7.0, 700, if (phone) "#FFFFFFFF" else accentSoft, 9.5, top = if (phone) 14.0 else 20.0, spacing = 0.24, align = if (phone) "center" else "")) }
        val life = lifeFacts(profile, locale, strings)
        if (life.isNotEmpty()) blocks.put(tileRow(life, 5.5, accent))
        val glance = glance(rows, birthday, deceased, strings)
        if (glance.isNotEmpty()) blocks.put(tileRow(glance, if (life.isNotEmpty()) 7.5 else 10.0, accent))
        signatureBox(profile, strings, accent)?.let { blocks.put(it) }
        val bio = Js.str(profile?.opt("biography")).trim()
        val (preview, rest, hasMore) = bioPreview(bio)
        val shown = if (bio.isEmpty()) fill(strings["noBiography"].orEmpty(), "name" to name)
            else if (bioExpanded && hasMore) preview + (if (rest.isNotEmpty()) "\n\n$rest" else "") else preview
        blocks.put(text(shown, if (phone) 9.6 else 11.33, 400, "#C7FFFFFF", if (phone) 14.4 else 16.4, top = 12.5, maxLines = if (bioExpanded) 0 else 3).apply { if (!phone) put("maxW", 835.0) })
        if (hasMore) blocks.put(JSONObject().put("type", "box").put("key", "person-bio-more").put("hug", true).put("pad", 5.0).put("radius", 8.0).put("top", 4.0)
            .put("children", arr(text(if (bioExpanded) strings["showLess"].orEmpty() else strings["more"].orEmpty(), 8.0, 700, accentSoft, 11.0))))
        val known = items.take(3).map { Js.str(it.opt("title")) }.filter { it.isNotEmpty() }
        if (known.isNotEmpty() && phone) {
            blocks.put(text(strings["knownForOnServer"].orEmpty().uppercase(), 6.8, 700, "#80FFFFFF", 9.0, top = 10.0, spacing = 0.2))
            blocks.put(text(known.joinToString(" · "), 9.0, 600, "#FFFFFFFF", 12.0, top = 2.0))
        } else if (known.isNotEmpty()) blocks.put(text(strings["knownForOnServer"].orEmpty().uppercase() + "  ·  " + known.joinToString(" · "), 7.8, 600, "#99FFFFFF", 10.5, top = 10.0))

        }
        if (shell) blocks.put(text(extras.optString("loadingLabel", "Loading…"), 9.0, 600, "#80FFFFFF", 12.0, top = 14.0))
        // On this server: resolution chips, then the posters in a grid with the title, year and quality under each
        if (compact && hasRail) {
            val all = (0 until rail!!.length()).map { rail.getJSONObject(it) }
            val counts = linkedMapOf("4K" to 0, "1080p" to 0, "720p" to 0, "SD" to 0)
            all.forEach { c -> val r = c.optString("res"); if (counts.containsKey(r)) counts[r] = counts[r]!! + 1 }
            val present = counts.filter { it.value > 0 }
            if (present.isNotEmpty()) {
                val chips = JSONArray()
                chips.put(pill("person-res-all", extras.optString("allLabel", "All") + " (" + all.size + ")", resSel.isEmpty(), "", true))
                present.forEach { (k, n) -> chips.put(pill("person-res-$k", "$k ($n)", resSel == k, k, true)) }
                if (phone) blocks.put(JSONObject().put("type", "hscroll").put("gap", 5.0).put("top", 9.0).put("children", chips))
                else blocks.put(centred(chips, 6.0, 10.0))
            }
            val cells = if (resSel.isEmpty()) all else all.filter { it.optString("res") == resSel }
            val count = extras.optString("railCount").let { if (resSel.isEmpty()) it else it.replace(Regex("\\d+"), cells.size.toString()) }
            blocks.put(text(extras.optString("railTitle") + (count.takeIf { it.isNotEmpty() }?.let { "   $it" } ?: ""), 14.0, 800, "#FFFFFFFF", 18.0, top = 14.0))
            // the posters are the library grid's own: its columns, gaps, corner radius and caption sizes (Settings > Appearance), captions in its font weight
            val g = extras.optJSONObject("grid")
            val cols: Int; val cw: Double; val ph: Double; val gx: Double; val gy: Double; val rad: Double
            val tSize: Double; val tLine: Double; val capTop: Double; val capLeft: Double; val sSize: Double; val sLine: Double; val sTop: Double
            if (!phone && g != null) {
                cols = g.optInt("cols"); cw = g.optDouble("cardW"); ph = g.optDouble("posterH"); gx = g.optDouble("colGap"); gy = g.optDouble("rowGap"); rad = g.optDouble("radius")
                tSize = g.optDouble("titleSize"); tLine = g.optDouble("titleLine"); capTop = g.optDouble("capTop"); capLeft = g.optDouble("capLeft")
                sSize = g.optDouble("subSize"); sLine = g.optDouble("subLine"); sTop = g.optDouble("subTop")
            } else {
                cols = 3; gx = 6.0; gy = 8.0; cw = (extras.optDouble("vw", 195.0) - 16.0 - gx * 2) / 3.0; ph = cw * 1.5; rad = BrowseLayout.radiusUnits
                tSize = 7.0; tLine = 9.0; capTop = 3.0; capLeft = 0.0; sSize = 6.2; sLine = 8.0; sTop = 1.0
            }
            fun caption(t: String, size: Double, line: Double, top: Double, lines: Int): JSONObject {
                val node = JSONObject().put("type", "text").put("text", t).put("size", size).put("weight", 500).put("color", "#FFFFFFFF").put("line", line).put("maxLines", lines)
                return if (capLeft > 0.0) JSONObject().put("type", "row").put("widths", JSONArray().put(capLeft).put(0.0)).put("gap", 0.0).put("top", top)
                    .put("children", arr(JSONObject().put("type", "spacer").put("h", 1.0), node)) else node.put("top", top)
            }
            cells.chunked(cols).forEachIndexed { ri, line ->
                val kids = JSONArray()
                line.forEach { c ->
                    // only the poster takes the focus ring (as in the library); the captions sit below it, outside the ring
                    val cap = arrayListOf(caption(c.optString("title"), tSize, tLine, capTop, 2))
                    val sub = listOf(c.optString("sub"), c.optString("res")).filter { it.isNotEmpty() }.joinToString(" · ")
                    if (sub.isNotEmpty()) cap.add(caption(sub, sSize, sLine, sTop, 1))
                    val poster = JSONObject().put("type", "box").put("key", "rail~" + c.optString("key")).put("radius", rad)
                        .put("children", arr(JSONObject().put("type", "image").put("url", c.optString("img")).put("iw", cw).put("ih", ph).put("radius", rad)))
                    kids.put(JSONObject().put("type", "stack").put("gap", 0).put("children", arr(poster, *cap.toTypedArray())))
                }
                for (k in line.size until cols) kids.put(JSONObject().put("type", "spacer").put("h", 1.0))
                blocks.put(JSONObject().put("type", "row").put("cols", cols).put("fixed", true).put("gap", gx).put("top", if (ri == 0) 10.0 else gy).put("children", kids))
            }
        }

        if (rows.isEmpty() && items.isEmpty() && strings["emptyPerson"].orEmpty().isNotEmpty()) blocks.put(text(strings["emptyPerson"].orEmpty(), 9.0, 600, "#B3FFFFFF", 13.0, top = 16.0, align = "center"))

        // filmography by decade
        if (rows.isNotEmpty() && filmography.isNotEmpty() && !compact) {
            blocks.put(text(strings["fullFilmography"].orEmpty() + "   " + fill(strings["filmographyCount"].orEmpty(), "count" to rows.size), 12.5, 800, "#FFFFFFFF", 16.0, top = 20.0))
            decades(rows).forEachIndexed { di, (decade, list) ->
                val label = JSONObject().put("type", "stack").put("children", arr(
                    text(if (decade == "—") "—" else "${decade}s", 16.0, 900, "#FFFFFFFF", 16.0, align = "end"),
                    text(fill(strings["filmographyCount"].orEmpty(), "count" to list.size).uppercase(), 5.8, 700, "#59FFFFFF", 7.5, top = 3.0, spacing = 0.14, align = "end"),
                    JSONObject().put("type", "box").put("fill", rgba(accent, 0.6)).put("radius", 1.0).put("top", 4.0).put("children", arr(JSONObject().put("type", "spacer").put("h", 1.0)))))
                val grid = JSONArray()
                list.chunked(1).forEach { pair ->
                    val kids = JSONArray()
                    pair.forEach { c -> kids.put(creditBox(c, strings, accent)) }
                    grid.put(JSONObject().put("type", "row").put("cols", 1).put("fixed", true).put("gap", 5.0).put("top", 5.0).put("children", kids))
                }
                val gridStack = JSONObject().put("type", "stack").put("gap", 0).put("children", grid)
                if (phone) {
                    blocks.put(text(if (decade == "—") "—" else "${decade}s", 14.0, 900, "#FFFFFFFF", 20.0, top = if (di == 0) 1.2 else 1.6)
                        .put("top", if (di == 0) 10.0 else 14.0))
                    blocks.put(gridStack)
                } else blocks.put(JSONObject().put("type", "row").put("widths", JSONArray().put(65.0).put(0.0)).put("gap", 15.0).put("top", if (di == 0) 12.0 else 15.0)
                    .put("children", arr(label, gridStack)))
            }
        }
        val lib = if (phone) null else extras.optJSONObject("grid")
        val libPadR = lib?.let { BrowseLayout.TV_VW - it.optDouble("padL") - (it.optInt("cols") * it.optDouble("cardW") + (it.optInt("cols") - 1) * it.optDouble("colGap")) }
        val out = JSONObject().put("vw", if (phone) extras.optDouble("vw", 195.0) else BrowseLayout.TV_VW).put("padL", if (phone) 8.0 else lib?.optDouble("padL") ?: if (menuOpen) 178.5 else 61.0)
            .put("padT", if (phone) 24.0 else 23.5).put("padR", if (phone) 8.0 else libPadR ?: 27.0).put("bottomPad", 60.0).put("gap", 0).put("accent", accentSoft).put("blocks", blocks)
        extras.optString("focusKey").takeIf { it.isNotEmpty() }?.let { out.put("focus", it) }
        extras.optString("backdrop").takeIf { it.isNotEmpty() }?.let { out.put("backdrop", JSONObject().put("url", it).put("h", if (phone) 170.0 else 340.0)) }
        return out
    }

    /** One line: a small portrait beside the name and what they are known for (the titles of theirs come right under it). */
    private fun compactHeader(blocks: JSONArray, name: String, photo: String, profile: JSONObject?, extras: JSONObject, accentSoft: String) {
        val d = if (phone) 52.0 else 64.0
        val img = JSONObject().put("type", "image").put("url", photo).put("iw", d).put("ih", d).put("circle", true).put("ring", 1.5)
            .put("text", if (photo.isEmpty()) extras.optString("initials") else "").put("size", if (phone) 20.0 else 24.0)
        val sp = { JSONObject().put("type", "spacer").put("h", 1.0) }
        blocks.put(JSONObject().put("type", "row").put("widths", JSONArray().put(0.0).put(d).put(0.0)).put("gap", 0.0).put("top", if (phone) 6.0 else 0.0).put("children", arr(sp(), img, sp())))
        blocks.put(text(name, if (phone) 15.0 else 18.0, 900, "#FFFFFFFF", if (phone) 19.0 else 22.0, maxLines = 1, top = 5.0, align = "center"))
        Js.str(profile?.opt("knownForDepartment")).trim().takeIf { it.isNotEmpty() }?.let { blocks.put(text(it.uppercase(), 6.6, 700, accentSoft, 9.0, top = 1.0, spacing = 0.2, align = "center")) }
    }

    /** The same flexible empty column on each side of [kids] (fitted to their text): the row sits in the middle of the page. */
    private fun centred(kids: JSONArray, gap: Double, top: Double): JSONObject {
        val all = JSONArray().put(JSONObject().put("type", "spacer").put("h", 1.0))
        val widths = JSONArray().put(0.0)
        for (i in 0 until kids.length()) { all.put(kids.get(i)); widths.put(-2.0) }
        all.put(JSONObject().put("type", "spacer").put("h", 1.0)); widths.put(0.0)
        return JSONObject().put("type", "row").put("widths", widths).put("gap", gap).put("top", top).put("vcenter", true).put("children", all)
    }

    /** "About" and "On this server (99)": the two screens of the page (About first, and the one the page opens on), as the app's own pill buttons, centred. */
    private fun tabsRow(extras: JSONObject, count: Int, tab: String, accentSoft: String): JSONObject {
        val server = extras.optString("railTitle").ifEmpty { "On this server" } + " ($count)"
        val kids = arr(pill("person-tab-about", extras.optString("aboutLabel", "About"), tab == "about", ""), pill("person-tab-server", server, tab == "server", ""))
        return centred(kids, 6.0, 12.0)
    }

    /** A resolution's colours on the title page's pills: (text, tinted fill, border). */
    private fun tone(res: String): Triple<String, String, String>? = when (res) {
        "4K" -> Triple("#FFFDE68A", "#3DF59E0B", "#80FBBF24")
        "1080p" -> Triple("#FFBAE6FD", "#380EA5E9", "#7A38BDF8")
        "720p" -> Triple("#FF99F6E4", "#3314B8A6", "#6B2DD4BF")
        "SD" -> Triple("#FFE2E8F0", "#2E94A3B8", "#5994A3B8")
        else -> null
    }

    /**
     * The app's own pill button (the title page's Watch / action buttons): the same height, font, glass look, white fill with dark text when
     * focused, accent fill when selected. A resolution pill ([res]) keeps that and wears its quality's colours (solid when selected).
     */
    private fun pill(key: String, label: String, on: Boolean, res: String, small: Boolean = false): JSONObject {
        val sc = (if (phone) 0.85 else 1.0) * (if (small) 0.72 else 1.0)
        val box = JSONObject().put("type", "box").put("btn", true).put("key", key).put("primary", on).put("minH", 28.34 * 1.1 * sc).put("bw", 1.0)
            .put("lbl", label).put("lx", 11.34 * 1.1 * sc).put("lsize", 9.45 * 1.1 * sc).put("lweight", 500).put("autoW", true).put("rpad", 11.34 * 1.1 * sc)
        tone(res)?.let { (ink, tint, edge) -> box.put("toneInk", ink).put("toneFill", tint).put("toneEdge", edge) }
        return box
    }

    private fun creditBox(c: Credit, s: Map<String, String>, accent: String): JSONObject {
        val type = if (c.tv) s["showType"].orEmpty() else s["movieType"].orEmpty()
        val copy = JSONObject().put("type", "stack").put("gap", 0).put("children", arr(
            text(c.title, 9.0, 600, "#FFFFFFFF", 12.0, maxLines = 1),
            text(c.role.ifEmpty { type }, 7.2, 400, "#73FFFFFF", 9.5, top = 0.5, maxLines = 1)))
        val kids = JSONArray().put(text(c.year?.toString() ?: "—", 8.2, 700, rgba(accent, 1.0), 11.0))
            .put(JSONObject().put("type", "icon").put("url", if (c.tv) "tv" else "film").put("iw", 8.5).put("ih", 8.5).put("color", "#59FFFFFF"))
            .put(copy)
        val widths = JSONArray().put(26.0).put(8.5).put(0.0)
        if (c.onServer) {
            kids.put(JSONObject().put("type", "box").put("hug", true).put("pad", 2.0).put("radius", 8.0).put("fill", rgba(accent, 0.18)).put("border", 0.5).put("borderColor", rgba(accent, 0.35))
                .put("children", arr(text(s["onServerBadge"].orEmpty().uppercase(), 5.5, 900, rgba(accent, 1.0), 7.5, spacing = 0.04))))
            widths.put(48.0)
        }
        val inner = JSONObject().put("type", "row").put("widths", widths).put("gap", 8.0).put("vcenter", true).put("children", kids)
        return JSONObject().put("type", "box").put("pad", if (phone) 3.5 else 4.5).put("radius", 8.5).put("minH", if (phone) 22.0 else 31.0)
            .put("fill", if (c.onServer) rgba(accent, 0.10) else "#08FFFFFF").put("border", 0.5).put("borderColor", if (c.onServer) rgba(accent, 0.22) else "#0FFFFFFF")
            .put("children", arr(inner)).apply {
                if (c.ratingKey.isEmpty()) return@apply
                put("key", "credit~" + c.ratingKey)
                // the web row's focus (.player-person-credit-row:focus): accent at 18% behind, accent-soft border at 95%, a glow, 4 px to the right (2 units)
                if (!phone) put("focusFill", rgba(accent, 0.18)).put("focusBorder", rgba(accent, 0.95)).put("focusShift", 2.0)
            }
    }

    companion object {
        const val BIO_PREVIEW_CHARS = 420

        /** The best picture quality among a title's versions: "4K", "1080p", "720p" or "SD" (empty for a show, which has no file of its own). */
        fun resOf(item: JSONObject): String {
            val versions = item.optJSONArray("versions") ?: return ""
            var best = 0
            for (i in 0 until versions.length()) {
                val v = versions.optJSONObject(i) ?: continue
                val label = v.optString("resolution").lowercase()
                val h = v.optInt("height", 0)
                val rank = when {
                    label.contains("4k") || label.contains("2160") || h >= 2000 -> 4
                    label.startsWith("1080") || h >= 1000 -> 3
                    label.startsWith("720") || h >= 700 -> 2
                    label.isNotEmpty() && label != "null" || h > 0 -> 1
                    else -> 0
                }
                if (rank > best) best = rank
            }
            return when (best) { 4 -> "4K"; 3 -> "1080p"; 2 -> "720p"; 1 -> "SD"; else -> "" }
        }

        /** The poster cards of the "On this server" grid: key, title, year, picture, best quality. */
        fun railCards(rows: List<JSONObject>, image: (JSONObject) -> String): JSONArray {
            val out = JSONArray()
            rows.forEach { r ->
                out.put(JSONObject().put("key", Js.str(r.opt("ratingKey"))).put("title", r.optString("title"))
                    .put("sub", Js.str(r.opt("year")).let { if (it == "null") "" else it }).put("img", image(r)).put("res", resOf(r)))
            }
            return out
        }

        /** Layout units per web rem on the TV (measured on the emulator against the web page: 9, not the 10 of the library grid). */
        const val REM = 0.9
    }
}
