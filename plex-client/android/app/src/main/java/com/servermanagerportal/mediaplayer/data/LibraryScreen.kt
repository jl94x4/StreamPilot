package com.servermanagerportal.mediaplayer.data

import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/**
 * One window of a library's Browse grid as native cards: the Kotlin library query ([LibraryBrowse]) answered, then the same
 * captions the web page puts on its cards (year, plus the value the grid is sorted by, plus the premiere notice).
 * Stage 1 of the native Library (see native-everything-plan.md): data only, no layout yet.
 */
class LibraryScreen(
    private val browse: (libraryKey: String, query: Map<String, String>) -> JSONObject,
    private val settings: () -> JSONObject,
    private val locale: Locale = Locale.getDefault(),
    /** "{count} play" / "{count} plays" in the UI language. */
    private val playCount: (Int) -> String = { n -> if (n == 1) "$n play" else "$n plays" },
    private val now: () -> Long = { System.currentTimeMillis() },
    private val zone: ZoneId = ZoneId.systemDefault(),
    /** The saved poster size, used when the page does not send its own. */
    private val posterSize: (() -> Double)? = null,
    /** The TV grid's captions (a show's seasons / episodes under its name); the phone keeps the year. */
    private val tvCaptions: Boolean = false,
) {
    companion object {
        fun fileSizeLabel(bytes: Double): String = when {
            !(bytes > 0) -> ""
            bytes >= 1e12 -> String.format(Locale.US, "%.2f TB", bytes / 1e12)
            bytes >= 1e9 -> String.format(Locale.US, "%.1f GB", bytes / 1e9)
            else -> "${Math.max(1, Math.round(bytes / 1e6))} MB"
        }

        fun runtimeLabel(ms: Double): String {
            val minutes = Math.round(ms / 60000.0)
            if (!(minutes > 0)) return ""
            val hours = minutes / 60
            return if (hours > 0) "${hours}h ${minutes % 60}m" else "${minutes}m"
        }
    }

    private fun num(v: Any?): Double = Js.number(v ?: 0).let { if (it.isNaN()) 0.0 else it }

    /** `shortDate`: "3 Dec 2026" (the device's own medium date format); epoch ms or an ISO-ish string. */
    private fun shortDate(v: Any?): String {
        if (v == null || Js.str(v).isEmpty()) return ""
        val ms = when (v) {
            is Number -> v.toLong()
            else -> Js.str(v).toLongOrNull() ?: runCatching { Instant.parse(Js.str(v)).toEpochMilli() }.getOrNull()
                ?: runCatching { java.time.LocalDate.parse(Js.str(v).take(10)).atStartOfDay(zone).toInstant().toEpochMilli() }.getOrNull()
        } ?: return ""
        return DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale).format(Instant.ofEpochMilli(ms).atZone(zone))
    }

    /** `sortCaptionNote`: the value the grid is sorted by, shown after the year. Title and Year sorts add nothing. */
    fun sortNote(sort: String, item: JSONObject): String {
        val media = item.optJSONArray("mediaInfo")?.optJSONObject(0)
        val version = item.optJSONArray("versions")?.optJSONObject(0)
        return when (sort.replace(Regex(":(asc|desc)$"), "")) {
            "mediaBitrate" -> {
                val kbps = num(Js.first(media?.opt("bitrate"), version?.opt("bitrate")).let { if (Js.truthy(media?.opt("bitrate"))) media?.opt("bitrate") else version?.opt("bitrate") })
                if (kbps > 0) String.format(Locale.US, "%.1f Mbps", kbps / 1000) else ""
            }
            "mediaSize" -> {
                val parts = media?.optJSONArray("parts")
                var sum = 0.0
                if (parts != null) for (i in 0 until parts.length()) sum += num(parts.optJSONObject(i)?.opt("size"))
                fileSizeLabel(sum)
            }
            "duration" -> runtimeLabel(if (Js.truthy(item.opt("durationMs"))) num(item.opt("durationMs")) else num(media?.opt("durationMs")))
            "mediaHeight" -> (if (Js.truthy(version?.opt("resolution"))) Js.str(version?.opt("resolution")) else Js.str(media?.opt("videoResolution")))
                .uppercase().replace(Regex("(\\d)P$"), "$1p")
            "audienceRating" -> { val r = num(item.opt("audienceRating")); if (item.has("audienceRating") && !item.isNull("audienceRating") && r > 0) "★ " + String.format(Locale.US, "%.1f", r) else "" }
            "rating" -> item.optJSONObject("ratings")?.optJSONObject("rottenTomatoes")?.let { rt ->
                if (rt.has("percent") && !rt.isNull("percent")) "${Math.round(num(rt.opt("percent")))}%" else ""
            } ?: ""
            "addedAt" -> shortDate(item.opt("addedAt"))
            "lastViewedAt" -> shortDate(item.opt("lastViewedAt"))
            "originallyAvailableAt" -> shortDate(item.opt("originallyAvailableAt"))
            "viewCount" -> if (Js.truthy(item.opt("viewCount"))) playCount(num(item.opt("viewCount")).toInt()) else ""
            else -> ""
        }
    }

    /** `{title, type, total, offset, count, square, cards}` for the window the query names (start / size / sort / filters / letter). */
    fun page(libraryKey: String, query: Map<String, String>, grid: JSONObject? = null): JSONObject {
        val data = browse(libraryKey, query)
        val items = Js.list(data.opt("items"))
        val type = Js.str(data.opt("type"))
        val square = type == "artist"
        val s = settings()
        val sort = query["sort"].orEmpty()
        val showBadge = s.optBoolean("showNewSeasonBadge", false)
        val premiere = BrowseCards.watchlistCaptions(showBadge, now())
        val captions = BrowseCards.Captions(
            sub = { item -> listOf(if (tvCaptions) BrowseCards.browseSub(item) else BrowseCards.posterSub(item), sortNote(sort, item)).filter { it.isNotEmpty() }.joinToString(" · ") },
            note = { item -> if (square || Js.truthy(item.opt("heroCard"))) "" else premiere.note(item) },
        )
        val cards = BrowseCards.cards(items, square, captions, Js.str(s.opt("watchedTickPosition")).ifEmpty { "bottom-left" })
        val out = JSONObject().put("title", Js.str(data.opt("title"))).put("type", type).put("total", data.opt("total") ?: 0)
            .put("offset", data.opt("offset") ?: 0).put("count", cards.length()).put("square", square).put("cards", cards)
            .put("items", org.json.JSONArray(items))
        // The page names its poster size and whether the left menu is open: the grid layout is worked out here (music, being square, uses the same columns with a square picture).
        if (grid != null) {
            val size = if (grid.has("size")) grid.optDouble("size", 9.5) else posterSize?.invoke() ?: NativeSettings.libraryGridSize(s)
            val base = BrowseLayout.tvLibrary(size, grid.optBoolean("menuOpen", false),
                Js.str(s.opt("textSize")).ifEmpty { "medium" }, Js.str(s.opt("posterCorners")).ifEmpty { "slight" })
            // Names and captions are centred under the poster, as Plex does, and grow with the poster once it is bigger than the old default
            // (smaller posters, smaller names: the Compact grid had names as big as Medium's, crowding the posters)
            val grow = size / NativeSettings.DEFAULT_POSTER_SIZE
            val lay = (if (square) base.copy(posterH = base.cardW, square = true) else base).toJson().put("center", true).put("capLeft", 0)
            // a little larger than the poster alone asks for, and a little more air between the poster and its name
            val text = grow * 1.15
            for (k in listOf("titleSize", "titleLine", "subSize", "subLine")) lay.put(k, Js.json(lay.optDouble(k) * text))
            lay.put("capTop", Js.json(lay.optDouble("capTop") + 3.0))
            if (tvCaptions) lay.put("capMode", NativeSettings.libraryTitlesMode(s))
            out.put("layout", lay).put("vw", BrowseLayout.TV_VW)
        }
        return out
    }
}
