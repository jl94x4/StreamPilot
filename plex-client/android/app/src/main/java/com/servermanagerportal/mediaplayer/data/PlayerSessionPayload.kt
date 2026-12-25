package com.servermanagerportal.mediaplayer.data

import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale

/**
 * The session the native player is opened with (`buildNativeSession` in `MediaPlayerVideo`, the parts that are only data):
 * the `/play` answer's tracks, versions, markers and source, the title block, the next / previous cards and the player settings.
 * Pass what the page used to hold in [Extras]: cast, related titles, resolved images, the A/V delay memory, the timeline credentials.
 * Output has the keys `NativePlayerSessionPayload` declares, so `PlayerActivity` reads it unchanged.
 */
object PlayerSessionPayload {
    /** Things the `/play` answer does not carry. Missing ones are left out of the payload. */
    class Extras(
        val nextItem: JSONObject? = null,
        val previousItem: JSONObject? = null,
        val related: List<JSONObject> = emptyList(),
        val cast: JSONArray? = null,
        val faceCast: JSONArray? = null,
        val audioDelayMs: Int? = null,
        val autoplayNext: Boolean = false,
        val logoUrl: String = "",
        val posterUrl: String = "",
        val discUrl: String = "",
        val watchNext: JSONObject? = null,
        val timeline: JSONObject? = null,
        val subtitleAutoSyncAvailable: Boolean = false,
        val sidecarSubtitles: List<JSONObject> = emptyList(),
        val live: Boolean = false,
        val liveDebug: String = "",
    )

    private fun s(v: Any?) = Js.str(v)
    private fun list(a: JSONArray?) = (0 until (a?.length() ?: 0)).mapNotNull { a?.optJSONObject(it) }
    private fun nul(v: Any?): Any = if (v == null || v == JSONObject.NULL || (v is String && v.isEmpty())) JSONObject.NULL else v
    private fun num(v: Any?): Double = Js.number(v).let { if (it.isNaN()) 0.0 else it }

    /** `formatEpisodeCode`: "S1 · E8", or nothing without a season and episode number. */
    fun episodeCode(item: JSONObject): String {
        val season = num(item.opt("parentIndex")); val episode = num(item.opt("index"))
        return if (season <= 0 || episode <= 0) "" else "S${season.toInt()} · E${episode.toInt()}"
    }

    /** `formatPlayerDurationLong`: "1 hour 59 minutes". */
    fun durationLong(ms: Double): String {
        val total = Math.round(ms / 60000.0).toInt()
        if (total <= 0) return ""
        if (total < 60) return if (total == 1) "1 minute" else "$total minutes"
        val h = total / 60; val m = total % 60
        val hour = if (h == 1) "1 hour" else "$h hours"
        return if (m == 0) hour else hour + " " + (if (m == 1) "1 minute" else "$m minutes")
    }

    /** `formatPlayerDuration`: "1h 59m". */
    fun durationShort(ms: Double): String {
        val total = Math.round(ms / 60000.0).toInt()
        if (total <= 0) return ""
        if (total < 60) return "${total}m"
        val h = total / 60; val m = total % 60
        return if (m != 0) "${h}h ${m}m" else "${h}h"
    }

    private fun ordinal(d: Int): String {
        val suffix = if (d % 100 in 11..13) "th" else when (d % 10) { 1 -> "st"; 2 -> "nd"; 3 -> "rd"; else -> "th" }
        return "$d$suffix"
    }

    /** `formatPlayerDate` in English for a `yyyy-mm-dd` Plex date; empty when it does not parse. */
    fun date(value: String, format: String): String {
        val d = try { LocalDate.parse(value.trim().take(10)) } catch (_: Exception) { return "" }
        val day = d.dayOfMonth; val year = d.year; val mo = d.monthValue
        val long = d.month.getDisplayName(TextStyle.FULL, Locale.ENGLISH)
        val short = d.month.getDisplayName(TextStyle.SHORT, Locale.ENGLISH)
        fun pad(n: Int) = n.toString().padStart(2, '0')
        return when (format) {
            "longDayFirst" -> "$day $long $year"
            "ordinal" -> "${ordinal(day)} $long $year"
            "weekday" -> "${d.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.ENGLISH)}, $long $day, $year"
            "short" -> "$short $day, $year"
            "shortDayFirst" -> "$day $short $year"
            "numericDMY" -> "${pad(day)}/${pad(mo)}/$year"
            "numericMDY" -> "${pad(mo)}/${pad(day)}/$year"
            "iso" -> "$year-${pad(mo)}-${pad(day)}"
            else -> "$long $day, $year"
        }
    }

    private fun episodeName(item: JSONObject): String {
        val show = s(item.opt("showTitle")).trim()
        val title = s(item.opt("title"))
        return s(Js.first(item.opt("episodeTitle")) ?: "").ifEmpty { if (title.isNotEmpty() && title != show) title else "" }.trim()
    }

    /** `formatNativePlayerMeta` for films and episodes: "S1 · E8 · Episode name · 26 minutes", the date or year on its own line. */
    fun meta(item: JSONObject): String {
        val type = s(item.opt("type"))
        val show = s(item.opt("showTitle")).trim()
        val parts = mutableListOf<String>()
        episodeCode(item).takeIf { it.isNotEmpty() }?.let { parts += it }
        if (type == "episode") {
            val name = episodeName(item)
            if (name.isNotEmpty() && !name.equals(show, ignoreCase = true)) parts += name
        } else {
            val label = s(item.opt("showTitle")).ifEmpty { s(item.opt("seasonTitle")).ifEmpty { s(item.opt("title")) } }.trim()
            if (label.isNotEmpty()) parts += label
        }
        durationLong(num(item.opt("durationMs"))).takeIf { it.isNotEmpty() }?.let { parts += it }
        return parts.joinToString(" · ")
    }

    fun metaWithDate(item: JSONObject, dateFormat: String): String {
        val line = meta(item)
        val type = s(item.opt("type"))
        val when_ = when (type) {
            "episode" -> date(s(item.opt("originallyAvailableAt")), dateFormat)
            "movie" -> s(item.opt("year")).trim()
            else -> ""
        }
        return if (when_.isEmpty()) line else if (line.isEmpty()) when_ else "$line\n$when_"
    }

    /** `formatNativePlayerMetaParts`: null for anything but a film or an episode. */
    fun metaParts(item: JSONObject, dateFormat: String): JSONObject? {
        val type = s(item.opt("type"))
        if (type != "episode" && type != "movie") return null
        val runtime = durationShort(num(item.opt("durationMs")))
        if (type == "movie") {
            val details = listOf(s(item.opt("year")).trim(), runtime, s(item.opt("contentRating")).trim()).filter { it.isNotEmpty() }
            return JSONObject().put("code", "").put("name", "").put("details", JSONArray(details))
        }
        val show = s(item.opt("showTitle")).trim()
        val name = episodeName(item)
        // The user's date format, minus the weekday: this line is compact.
        val when_ = date(s(item.opt("originallyAvailableAt")), if (dateFormat == "weekday") "long" else dateFormat)
        return JSONObject().put("code", episodeCode(item)).put("name", if (name.isNotEmpty() && !name.equals(show, ignoreCase = true)) name else "")
            .put("details", JSONArray(listOf(runtime, when_).filter { it.isNotEmpty() }))
    }

    /** The Up Next / previous card: key, title, thumb, "S2 · E5 · 42m" and a short synopsis. */
    fun card(item: JSONObject?): JSONObject {
        if (item == null || s(item.opt("ratingKey")).isEmpty()) return JSONObject().put("ratingKey", "").put("title", "").put("thumb", "")
        val minutes = Math.round(num(item.opt("durationMs")) / 60000.0).toInt()
        val runtime = if (minutes >= 60) "${minutes / 60}h ${minutes % 60}m" else if (minutes > 0) "${minutes}m" else ""
        val code = if (s(item.opt("type")) == "episode" && !item.isNull("parentIndex") && !item.isNull("index") && item.has("parentIndex") && item.has("index"))
            "S${num(item.opt("parentIndex")).toInt()} · E${num(item.opt("index")).toInt()}"
        else s(item.opt("year"))
        return JSONObject().put("ratingKey", s(item.opt("ratingKey"))).put("title", s(item.opt("title"))).put("thumb", s(item.opt("thumb")))
            .put("meta", listOf(code, runtime).filter { it.isNotEmpty() }.joinToString(" · ")).put("summary", s(item.opt("summary")).trim().take(260))
    }

    private fun tracks(rows: List<JSONObject>, withUrl: Boolean) = JSONArray(rows.map { r ->
        val lang = Js.first(r.opt("language"), r.opt("languageTag"))
        val tag = Js.first(r.opt("languageTag"), r.opt("language"))
        JSONObject().put("id", s(r.opt("id"))).put("label", s(r.opt("label")))
            .put("language", nul(lang)).put("languageTag", nul(tag)).put("codec", nul(Js.first(r.opt("codec"))))
            .apply {
                if (withUrl) { put("embeddedOrdinal", nul(r.opt("embeddedOrdinal"))); s(r.opt("url")).takeIf { it.isNotEmpty() }?.let { put("url", it) } }
                else put("channels", nul(r.opt("channels")))
            }
    })

    /** [play] is the `/play` route's answer, [settings] the normalised player settings. */
    fun build(play: JSONObject, settings: JSONObject, extras: Extras = Extras()): JSONObject {
        val item = play.optJSONObject("item") ?: JSONObject()
        val type = s(item.opt("type"))
        val music = type == "track" || s(item.opt("mediaType")) == "music"
        val dateFormat = settings.optString("dateFormat", "long")
        val skipIntro = settings.optString("skipIntroMode", "manual")
        val skipCredits = settings.optString("skipCreditsMode", "manual")
        val out = JSONObject()
        out.put("ratingKey", s(item.opt("ratingKey")))
        out.put("showKey", s(item.opt("grandparentRatingKey")).ifEmpty { s(item.opt("parentRatingKey")) })
        out.put("qualityId", s(play.opt("qualityId")))
        out.put("audioStreamId", s(play.opt("audioStreamId")))
        out.put("subtitleStreamId", s(play.opt("subtitleStreamId")))
        out.put("mediaIndex", num(play.opt("mediaIndex")).toInt())
        out.put("durationMs", num(item.opt("durationMs")).toLong())
        out.put("qualities", JSONArray(list(play.optJSONArray("qualities")).map { JSONObject().put("id", s(it.opt("id"))).put("label", s(it.opt("label"))) }))
        out.put("audioTracks", tracks(list(play.optJSONArray("audioTracks")), false))
        val subs = tracks(list(play.optJSONArray("subtitles")), true)
        extras.sidecarSubtitles.forEach { subs.put(it) }
        out.put("subtitles", subs)
        out.put("versions", JSONArray(list(play.optJSONArray("versions")).map {
            JSONObject().put("id", num(it.opt("mediaIndex")).toInt().toString()).put("label", s(it.opt("label"))).put("mediaIndex", num(it.opt("mediaIndex")).toInt())
        }))
        out.put("markers", play.optJSONObject("markers") ?: JSONObject().put("intro", JSONObject.NULL).put("credits", JSONObject.NULL))
        extras.cast?.let { out.put("cast", it) } ?: out.put("cast", JSONArray())
        extras.faceCast?.let { out.put("faceCast", it) } ?: out.put("faceCast", JSONArray())
        out.put("nextItem", card(extras.nextItem))
        out.put("previousItem", card(extras.previousItem))
        out.put("relatedItems", JSONArray(extras.related.take(5).map {
            JSONObject().put("ratingKey", s(it.opt("ratingKey"))).put("title", s(it.opt("title"))).apply { s(it.opt("thumb")).takeIf { t -> t.isNotEmpty() }?.let { t -> put("thumb", t) } }
        }))
        extras.audioDelayMs?.let { out.put("audioDelayMs", it) }
        out.put("playbackMode", s(play.opt("playbackMode")))
        out.put("source", nul(play.opt("source")))
        out.put("autoplayNext", extras.autoplayNext)
        out.put("autoSkipIntro", skipIntro == "auto")
        out.put("autoSkipCredits", skipCredits == "auto")
        out.put("skipIntroMode", skipIntro)
        out.put("skipCreditsMode", skipCredits)
        for (k in listOf("rewindOnResumeSec", "audioBoost", "burnSubtitles", "subtitleDelayMs", "subtitleAutoSync", "audioPassthrough", "autoQuality", "cinemaTrailerCount", "okShowsControls", "upNextButton"))
            if (settings.has(k)) out.put(k, settings.get(k))
        out.put("subtitleAutoSyncAvailable", extras.subtitleAutoSyncAvailable)
        out.put("title", s(item.opt("title")))
        out.put("subtitle", s(item.opt("showTitle")).ifEmpty { s(item.opt("seasonTitle")) })
        out.put("meta", if (music) "" else metaWithDate(item, dateFormat))
        out.put("metaParts", if (music) JSONObject.NULL else metaParts(item, dateFormat) ?: JSONObject.NULL)
        out.put("logoUrl", if (music) "" else extras.logoUrl)
        out.put("posterUrl", if (music) extras.posterUrl else "")
        out.put("watchNext", if (music) JSONObject.NULL else extras.watchNext ?: JSONObject.NULL)
        out.put("music", music)
        if (music) {
            val track = num(item.opt("index")).toInt(); val disc = num(item.opt("parentIndex")).toInt()
            out.put("trackLine", listOf(if (track > 0) "Track $track" else "", if (disc > 1) "Disc $disc" else "").filter { it.isNotEmpty() }.joinToString(" · "))
            out.put("loved", num(item.opt("userRating")) >= 10)
            out.put("albumKey", s(item.opt("parentRatingKey")))
            out.put("discUrl", extras.discUrl)
        } else {
            out.put("trackLine", ""); out.put("loved", false); out.put("albumKey", ""); out.put("discUrl", "")
        }
        out.put("live", extras.live)
        out.put("liveDebug", extras.liveDebug)
        out.put("chapters", JSONArray(list(item.optJSONArray("chapters")).map { JSONObject().put("startMs", num(it.opt("startMs")).toLong()).put("title", s(it.opt("title"))) }))
        out.put("previewThumbTemplate", nul(play.opt("previewThumbTemplate")))
        out.put("frameRate", nul(item.opt("frameRate")))
        out.put("nightMode", settings.optBoolean("nightMode"))
        out.put("whoIsOnScreen", settings.optBoolean("whoIsOnScreen"))
        out.put("whoIsOnScreenManual", settings.optBoolean("whoIsOnScreen") && settings.optBoolean("whoIsOnScreenButton"))
        out.put("infoChips", settings.optBoolean("playerInfoChips"))
        out.put("matchFrameRate", settings.optBoolean("matchFrameRate"))
        out.put("showChapters", settings.optBoolean("showChapters"))
        out.put("subtitleStyle", JSONObject().put("size", settings.opt("subtitleSize")).put("color", settings.opt("subtitleColor"))
            .put("background", settings.opt("subtitleBackground")).put("position", settings.opt("subtitlePosition")))
        extras.timeline?.let { out.put("timeline", it) }
        return out
    }
}
