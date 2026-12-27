package com.servermanagerportal.mediaplayer.data

import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.util.Locale

/**
 * The cards a native poster grid draws for a list of items: `buildNativeBrowsePayload` of nativeBrowsePayload.ts without
 * its layout numbers (those are the screen's own constants natively). Same artwork choice, captions, progress, watched
 * tick and premiere notice as the web cards. Hero-rail cards are not supported (a Browse grid has none).
 */
object BrowseCards {
    private const val POSTER_QUALITY = 90
    private val musicTypes = setOf("artist", "album", "track")

    fun isMusic(item: JSONObject) = Js.str(item.opt("type")).lowercase() in musicTypes

    // ---- artwork ----

    /** URLSearchParams: the query as an ordered list, form-decoded. */
    private fun parseQuery(raw: String): MutableList<Pair<String, String>> =
        raw.split('&').filter { it.isNotEmpty() }.map {
            val k = it.substringBefore('=')
            val v = it.substringAfter('=', "")
            URLDecoder.decode(k, "UTF-8") to URLDecoder.decode(v, "UTF-8")
        }.toMutableList()

    private fun formQuery(params: List<Pair<String, String>>) =
        params.joinToString("&") { "${URLEncoder.encode(it.first, "UTF-8")}=${URLEncoder.encode(it.second, "UTF-8")}" }

    private fun setParam(params: MutableList<Pair<String, String>>, name: String, value: String) {
        val at = params.indexOfFirst { it.first == name }
        if (at < 0) { params.add(name to value); return }
        params[at] = name to value
        var i = params.size - 1
        while (i > at) { if (params[i].first == name) params.removeAt(i); i-- }
    }

    /** `resizePlexArtUrl`: only Plex transcode and portal image URLs are resized; anything else is left alone. */
    fun resizeArtUrl(url: String?, width: Int, height: Int, quality: Int?): String {
        val value = Js.str(url).trim()
        if (value.isEmpty() || !Regex("/photo/:/transcode|/api/plex/image", RegexOption.IGNORE_CASE).containsMatchIn(value)) return value
        return try {
            val absolute = Regex("^https?:", RegexOption.IGNORE_CASE).containsMatchIn(value)
            val uri = URI(if (absolute) value else "https://plex.local" + (if (value.startsWith("/")) "" else "/") + value)
            val params = parseQuery(uri.rawQuery ?: "")
            setParam(params, "width", width.toString())
            setParam(params, "height", height.toString())
            if (quality != null) setParam(params, "quality", Math.max(1, Math.min(100, quality)).toString())
            val query = formQuery(params)
            if (!absolute) return "${uri.rawPath}?$query"
            val port = uri.port.let { p -> if (p == -1 || (uri.scheme.equals("https", true) && p == 443) || (uri.scheme.equals("http", true) && p == 80)) "" else ":$p" }
            "${uri.scheme.lowercase()}://${uri.host.lowercase()}$port${uri.rawPath ?: ""}?$query${uri.rawFragment?.let { "#$it" } ?: ""}"
        } catch (_: Exception) { value }
    }

    /** `nativeAbsoluteUrl`: relative paths get the app's own origin (a native screen never has relative art in practice). */
    fun absoluteUrl(url: String): String {
        val value = url.trim()
        if (value.isEmpty()) return ""
        if (Regex("^https?://", RegexOption.IGNORE_CASE).containsMatchIn(value)) return value
        return "https://localhost" + (if (value.startsWith("/")) "" else "/") + value
    }

    /** `nativeCardImage` for a Browse grid: music is square; otherwise the grid's own aspect (2:3 or square). */
    fun cardImage(item: JSONObject, square: Boolean, landscape: Boolean = false): String {
        val resolvedSquare = isMusic(item) || square
        // an episode in a landscape grid draws its own 16:9 still (the web card asks Plex for 426 x 240)
        val still = landscape && !resolvedSquare && Js.str(item.opt("type")) == "episode"
        // a title in a landscape (hero) row draws its widescreen cover art, as the web's hero card does (heroArt, else the backdrop), 960 x 540
        val hero = landscape && !resolvedSquare && !still
        val heroSource = if (hero) Js.str(item.opt("heroArt")).trim().ifEmpty { Js.str(item.opt("art")).trim() } else ""
        val width = if (heroSource.isNotEmpty()) 960 else if (still) 560 else 360
        val height = if (heroSource.isNotEmpty()) 540 else if (resolvedSquare) 360 else if (still) 315 else 540
        // a Continue Watching episode's thumb is its show poster; the episode's own still travels beside it
        val episodeStill = if (still) Js.str(item.opt("episodeThumb")).trim() else ""
        val source = heroSource.ifEmpty { episodeStill.ifEmpty { Js.str(item.opt("thumb")).trim() } }
        if (source.isEmpty()) return ""
        return absoluteUrl(resizeArtUrl(source, width, height, POSTER_QUALITY))
    }

    // ---- captions ----

    /** English premiere strings (the only locale that defines them; the others fall back to it). */
    class PremiereStrings(val today: String = "Premieres Today", val yesterday: String = "Premiered Yesterday",
                          val premieresOn: (String) -> String = { "Premieres $it" }, val premieredOn: (String) -> String = { "Premiered $it" })

    private fun jsDate(y: Int, m: Int, d: Int): LocalDate = LocalDate.of(y, 1, 1).plusMonths((m - 1).toLong()).plusDays((d - 1).toLong())

    /** `newSeasonInfo` + `premiereLineText`: the line under a poster for a new season or a title arriving this week, or "". */
    fun premiereLine(item: JSONObject, now: Long, strings: PremiereStrings = PremiereStrings(), zone: ZoneId = ZoneId.systemDefault(), locale: Locale = Locale.getDefault()): String {
        val type = Js.str(item.opt("type"))
        val episodeOne = type == "episode" && Js.number(item.opt("parentIndex")) >= 2 && Js.number(item.opt("index")) == 1.0
        val laterSeason = type == "season" && Js.number(item.opt("index")) >= 2
        val coming = type == "movie" || type == "show"
        if (!episodeOne && !laterSeason && !coming) return ""
        val m = Regex("^(\\d{4})-(\\d{2})-(\\d{2})").find(Js.str(item.opt("originallyAvailableAt")).trim()) ?: return ""
        val aired = jsDate(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt())
        val today = java.time.Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val days = ChronoUnit.DAYS.between(aired, today)
        if (days > 14 || days < -7) return ""
        if (coming && days > 0) return ""
        val day = DayOfWeek.from(aired).getDisplayName(TextStyle.FULL, locale)
        return when {
            days == 0L -> strings.today
            days == 1L -> strings.yesterday
            days < 0 -> strings.premieresOn(day)
            else -> strings.premieredOn(day)
        }
    }

    // ---- cards ----

    class Captions(val sub: (JSONObject) -> String, val note: (JSONObject) -> String)

    /** A poster's first line, as Plex's own app has it: the film's or the show's name (a season or episode card names its show). */
    fun posterTitle(item: JSONObject): String {
        val type = Js.str(item.opt("type"))
        val show = if (type == "season" || type == "episode") Js.str(item.opt("showTitle")).trim().takeIf { it != "null" }.orEmpty() else ""
        return show.ifEmpty { Js.str(item.opt("title")) }
    }

    /** The line under it: a film's Edition as typed on the server (else its year), a season's name, an episode's number, a show's year. */
    fun posterSub(item: JSONObject): String {
        val type = Js.str(item.opt("type"))
        val named = posterTitle(item) != Js.str(item.opt("title"))
        val own = when (type) {
            "movie" -> Js.str(item.opt("editionTitle")).trim()
            "season" -> if (named) Js.str(item.opt("title")) else ""
            "episode" -> PlayerSessionPayload.episodeCode(item)
            else -> ""
        }
        return own.takeIf { it.isNotEmpty() && it != "null" } ?: if (Js.truthy(item.opt("year"))) Js.str(item.opt("year")) else ""
    }

    /** A TV library grid's line under a title, as Plex's library screen writes it: a show's seasons (or its episodes when it has the one season), else as [posterSub]. */
    fun browseSub(item: JSONObject): String {
        if (Js.str(item.opt("type")) == "show") {
            val seasons = Js.numOr0(item.opt("childCount")).toInt()
            val episodes = Js.numOr0(item.opt("leafCount")).toInt()
            if (seasons > 1) return "$seasons Seasons"
            if (seasons == 1 && episodes > 0) return if (episodes == 1) "1 Episode" else "$episodes Episodes"
        }
        return posterSub(item)
    }

    /** An episode card's two caption lines as `PlayerPosterCard` writes them: "S1 · E1 · name" (or the show / title) over the show name. */
    fun episodeLines(item: JSONObject): Pair<String, String> {
        val title = Js.str(item.opt("title"))
        val show = Js.str(item.opt("showTitle")).trim()
        val epName = Js.str(item.opt("episodeTitle")).trim().ifEmpty { if (show.isNotEmpty() && title.isNotEmpty() && title != show) title.trim() else "" }
        val heading = listOf(PlayerSessionPayload.episodeCode(item), epName).filter { it.isNotEmpty() }.joinToString(" · ")
        val primary = heading.ifEmpty { show.ifEmpty { title } }
        val secondary = if (heading.isNotEmpty() && show.isNotEmpty() && show != epName) show else ""
        return primary to secondary
    }

    /** The Watchlist's captions: the year, and the premiere notice when the setting is on. */
    fun watchlistCaptions(showNewSeasonBadge: Boolean, now: Long = System.currentTimeMillis()) = Captions(
        sub = { item -> posterSub(item) },
        note = { item -> if (showNewSeasonBadge) premiereLine(item, now) else "" },
    )

    /** History's captions: the year, then when it was last watched ("3 days ago", the device's own wording; older than a week is the date). */
    fun historyCaptions(now: Long = System.currentTimeMillis()) = Captions(
        sub = { item ->
            val year = posterSub(item)
            val at = Js.number(item.opt("lastViewedAt")).let { if (it.isNaN()) 0L else it.toLong() }
            val ago = if (at <= 0L) "" else try {
                android.text.format.DateUtils.getRelativeTimeSpanString(at, now, android.text.format.DateUtils.MINUTE_IN_MILLIS, android.text.format.DateUtils.FORMAT_ABBREV_RELATIVE).toString()
            } catch (_: Throwable) { "" }
            listOf(year, ago).filter { it.isNotEmpty() }.joinToString(" · ")
        },
        note = { "" },
    )

    /** `buildNativeBrowsePayload`'s `items`. */
    fun cards(items: List<JSONObject>, square: Boolean, captions: Captions, tickPosition: String = "bottom-left", landscape: Boolean = false, spoilerShows: JSONArray? = null): JSONArray = JSONArray(items.map { item ->
        val music = isMusic(item)
        val still = landscape && Js.str(item.opt("type")) == "episode"
        val lines = if (still) episodeLines(item) else null
        val duration = Js.number(item.opt("durationMs")).let { if (it.isNaN()) 0.0 else it }
        val offset = Js.number(item.opt("viewOffsetMs")).let { if (it.isNaN()) 0.0 else it }
        val percent = if (duration <= 0 || offset <= 0) 0.0 else Math.min(100.0, Math.max(2.0, offset / duration * 100))
        JSONObject()
            .put("key", Js.str(item.opt("ratingKey")))
            .put("img", cardImage(item, square, landscape))
            .put("title", lines?.first ?: posterTitle(item))
            .put("sub", if (lines != null) lines.second else captions.sub(item))
            .put("note", captions.note(item))
            .put("progress", if (music) 0 else Js.json(Js.round(percent) / 100))
            .put("watched", item.opt("watched") == true && !music)
            .put("tick", if (Js.str(item.opt("type")) == "episode") "top-right" else tickPosition)
            // a landscape episode still of an unwatched episode of a show with spoiler hiding on is drawn blurred
            .apply { if (still && ItemHub.hideSpoilers(spoilerShows, item)) put("spoiler", true) }
    })
}
