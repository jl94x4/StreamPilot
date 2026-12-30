package com.servermanagerportal.mediaplayer.data

import com.servermanagerportal.mediaplayer.NativeTheme
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.util.Locale

/**
 * The rows of a TV Settings tab built from the native settings and the native string source, in the shape
 * `NativeSettingsBridge` scrapes off the web page for `NativeSettingsView` (`h`, `choice`, `toggle`, `input`, `p`).
 * Row keys are the bridge's own (`<tab>|<kind>|<title>`, `#n` for a repeat) so a press can still be forwarded to the web row.
 * Slice S1 of "Settings from the native store": the Screensaver tab only. The values are the exported ones, so they trail
 * a change made in the page by the exporter's delay (see userDataExport.ts).
 */
class SettingsSchema(private val settings: JSONObject, private val strings: Strings) {
    private class Option(val value: String, val label: String)

    /** What one press changes: the page's `updateSettings` patch applied to a copy of the settings, plus the things the page keeps outside them. */
    class Patch(val settings: JSONObject, var cwSeasonPoster: Boolean?, var perf: PerfFlags?) {
        /** A heart: applied at once, not held as a draft (the page writes and saves it on the spot). */
        var immediate = false
        /** The navigation sound to preview as it is picked. */
        var sound: String? = null
    }
    private class Act(val run: (Patch, String) -> Unit, val values: List<String> = emptyList(), val labels: List<String> = emptyList())
    private val acts = HashMap<String, Act>()

    private fun t(key: String, vars: Map<String, Any?> = emptyMap()) = strings.t("mediaPlayerPage.$key", vars)
    private fun options(prefix: String, values: List<String>) = values.map { Option(it, t("${prefix}_$it")) }

    private class Rows(val tab: String, val acts: MutableMap<String, Act>) {
        val out = JSONArray()
        private val seen = HashMap<String, Int>()
        fun key(kind: String, title: String): String {
            val base = "$tab|$kind|$title"
            val n = (seen[base] ?: 0) + 1
            seen[base] = n
            return if (n > 1) "$base#$n" else base
        }
        fun heading(title: String) { out.put(JSONObject().put("k", "h").put("t", title)) }
        /** A sample line drawn the way the player draws subtitles, from the values picked on this tab (TV only). */
        fun subtitlePreview(sample: String, size: Int, color: String, background: String, position: String) {
            out.put(JSONObject().put("k", "subpreview").put("t", sample).put("size", size).put("color", color).put("bg", background).put("pos", position))
        }
        fun note(text: String, err: Boolean = false) { out.put(JSONObject().put("k", "p").put("t", text).put("err", err)) }
        fun choice(title: String, hint: String, value: String, options: List<Option>, act: Act? = null) {
            val key = key("choice", title)
            if (act != null) acts[key] = Act(act.run, options.map { it.value }, options.map { it.label })
            val shown = (options.firstOrNull { it.value == value } ?: options.first()).label
            out.put(JSONObject().put("k", "choice").put("t", title).put("d", hint).put("v", shown)
                .put("keys", JSONArray().put(key)).put("labels", JSONArray().put(title)).put("dis", JSONArray().put(false)))
        }
        fun toggle(title: String, hint: String, on: Boolean, act: Act? = null) {
            val key = key("toggle", title)
            if (act != null) acts[key] = act
            out.put(JSONObject().put("k", "toggle").put("t", title).put("d", hint).put("on", on)
                .put("keys", JSONArray().put(key)).put("labels", JSONArray().put(title)).put("dis", JSONArray().put(false)))
        }
        fun heart(title: String, type: String, on: Boolean, act: Act? = null) {
            val key = key("heart", title)
            if (act != null) acts[key] = act
            out.put(JSONObject().put("k", "heart").put("t", title).put("d", type).put("on", on)
                .put("keys", JSONArray().put(key)).put("labels", JSONArray().put(title)).put("dis", JSONArray().put(false)))
        }
        fun button(label: String, act: Act? = null, style: String = "") {
            val key = key("btn", label)
            if (act != null) acts[key] = act
            out.put(JSONObject().put("k", "btn").put("t", label).put("style", style)
                .put("keys", JSONArray().put(key)).put("labels", JSONArray().put(label)).put("dis", JSONArray().put(false)))
        }
        fun reorder(label: String, n: Int, last: Boolean, up: Act? = null, down: Act? = null) {
            val base = key("reorder", label)
            if (up != null) acts["$base~up"] = up
            if (down != null) acts["$base~down"] = down
            out.put(JSONObject().put("k", "reorder").put("t", label).put("n", n)
                .put("keys", JSONArray().put("$base~up").put("$base~down")).put("labels", JSONArray().put("up").put("down"))
                .put("dis", JSONArray().put(n == 1).put(last)))
        }
        fun input(label: String, value: String, placeholder: String, act: Act? = null) {
            val key = key("input", label)
            if (act != null) acts[key] = act
            out.put(JSONObject().put("k", "input").put("t", label).put("v", value).put("d", placeholder)
                .put("keys", JSONArray().put(key)).put("labels", JSONArray().put(label)).put("dis", JSONArray().put(false)))
        }
    }

    private fun str(key: String, fallback: String) = settings.optString(key, fallback).ifEmpty { fallback }

    /** A hint the page passes as `description` (empty when the page passes none: the key itself coming back means there is no such string). */
    private fun hint(key: String): String = t(key).let { if (it == "mediaPlayerPage.$key") "" else it }
    private fun Rows.tg(key: String, on: Boolean = settings.optBoolean(key, false), hintKey: String? = "${key}Hint", field: String = key) =
        toggle(t(key), if (hintKey == null) "" else hint(hintKey), on, Act({ p, _ -> p.settings.put(field, !on) }))
    /** A picker row; [field] is the setting it writes (when it is not the string key), [also] writes whatever else the page's onChange sets with it. */
    private fun Rows.ch(key: String, value: String, options: List<Option>, hintKey: String? = "${key}Hint", field: String = key,
                        also: ((Patch, String) -> Unit)? = null) =
        choice(t(key), if (hintKey == null) "" else hint(hintKey), value, options, Act({ p, v ->
            p.settings.put(field, if (p.settings.opt(field) is Number) (v.toDoubleOrNull() ?: 0.0).let { if (it % 1.0 == 0.0) it.toInt() else it } else v)
            also?.invoke(p, v)
        }))
    private fun set(field: String, value: (String) -> Any): Act = Act({ p, v -> p.settings.put(field, value(v)) })
    private fun secondsOf(values: List<Int>) = values.map { Option(it.toString(), t("secondsValue", mapOf("count" to it))) }
    private fun pick(prefix: String, values: List<String>) = options(prefix, values)
    private fun offManualAuto() = listOf(Option("off", t("skipMarkerOff")), Option("manual", t("skipMarkerManual")), Option("auto", t("skipMarkerAuto")))

    private val sortValues = listOf("releaseDate", "plex", "recentlyWatched", "title", "titleDesc", "oldestReleased", "oldestWatched",
        "recentlyAdded", "mostProgress", "leastProgress", "timeLeft", "moviesFirst", "showsFirst")
    private val seriesOrSeason get() = listOf(Option("series", t("posterChoiceSeries")), Option("season", t("posterChoiceSeason")))
    private val trailerSources = listOf("trending", "new", "blockbuster", "watchlist", "soon")

    /** The Home tab on a TV. [cwSeasonPoster] is the Home setting kept on the portal (not in the player settings). */
    fun home(cwSeasonPoster: Boolean): JSONArray {
        val r = Rows("home", acts)
        r.tg("picksHolidays")
        r.ch("homeGreeting", str("homeGreeting", "off"), options("homeGreeting", listOf("off", "greeting", "name")))
        r.heading(t("settingsSectionContinueWatching"))
        r.tg("showContinueWatching")
        r.ch("continueWatchingSort", str("continueWatchingSort", "releaseDate"),
            sortValues.map { Option(it, t("continueWatchingSort" + it.replaceFirstChar { c -> c.uppercase() })) })
        r.choice(t("continueWatchingPosterChoice"), hint("posterChoiceHint"), if (cwSeasonPoster) "season" else "series", seriesOrSeason,
            Act({ p, v -> p.cwSeasonPoster = v == "season" }))
        r.ch("continueWatchingLayout", str("continueWatchingLayout", "poster"),
            listOf(Option("poster", t("continueWatchingLayoutPoster")), Option("title", t("continueWatchingLayoutTitle"))))
        r.tg("continueWatchingTapResumes")
        r.heading(t("settingsSectionHomeRows"))
        r.tg("plexNavigation")
        r.tg("plexHomeTransition")
        r.tg("showWatchlist")
        val trailers = str("homeTrailers", "off")
        r.ch("homeTrailers", trailers, pick("homeTrailers", listOf("off", "tv", "movies", "both")))
        if (trailers != "off") {
            r.ch("homeTrailersArt", str("homeTrailersArt", "tmdb"), pick("homeTrailersArt", listOf("tmdb", "plex")))
            val on = settings.optJSONArray("homeTrailersSources")
            trailerSources.forEachIndexed { i, source ->
                val picked = (0 until (on?.length() ?: 0)).any { on!!.optString(it) == source }
                r.toggle(t("homeTrailerSource_$source"), if (i == 0) hint("homeTrailersSources") else "", picked, Act({ p, _ ->
                    // at least one list stays on
                    val now = p.settings.optJSONArray("homeTrailersSources")
                    val next = trailerSources.filter { other -> if (other == source) !picked else (0 until (now?.length() ?: 0)).any { now!!.optString(it) == other } }
                    if (next.isNotEmpty()) p.settings.put("homeTrailersSources", JSONArray(next))
                }))
            }
            r.tg("homeTrailersHideOwned")
            r.tg("homeTrailersUpcomingOnly")
        }
        r.tg("showBecauseYouWatched")
        r.tg("mixLibraries")
        r.tg("hideWatchedFromRecents", hintKey = "hideWatchedFromRecentsHint")
        r.choice(t("recentlyAddedPosterChoice"), hint("posterChoiceHint"), if (settings.optBoolean("recentlyAddedSeasonPoster", false)) "season" else "series", seriesOrSeason,
            Act({ p, v -> p.settings.put("recentlyAddedSeasonPoster", v == "season") }))
        return r.out
    }

    private val qualityChoices = listOf("original" to "Original", "1080-20" to "1080p · 20 Mbps", "1080-12" to "1080p · 12 Mbps",
        "1080-8" to "1080p · 8 Mbps", "720-4" to "720p · 4 Mbps", "720-2" to "720p · 2 Mbps", "480-1.5" to "480p · 1.5 Mbps", "360-0.7" to "360p · 0.7 Mbps")
    private fun qualityOptions() = listOf(Option("auto", t("qualityAuto")), Option("original", t("qualityOriginal"))) +
        qualityChoices.filter { it.first != "original" }.map { Option(it.first, it.second) }

    /** The Playback tab on a TV (Plex-direct mode, as the app always is). */
    fun playback(): JSONArray {
        val r = Rows("playback", acts)
        r.heading(t("settingsSectionPlayer"))
        r.tg("playerInfoChips")
        r.tg("plexPlayerLayout")
        r.tg("skipResumePrompt")
        r.tg("okShowsControls", hintKey = "okShowsControlsHint")
        r.ch("seekBackSec", settings.optInt("seekBackSec", 10).toString(), secondsOf(listOf(5, 10, 15, 30, 60)))
        r.ch("seekForwardSec", settings.optInt("seekForwardSec", 10).toString(), secondsOf(listOf(5, 10, 15, 30, 60)))
        r.ch("controlsTimeoutSec", settings.optInt("controlsTimeoutSec", 5).toString(), secondsOf(listOf(3, 5, 10, 15)))
        r.heading(t("settingsSectionQuality"))
        r.ch("defaultQuality", str("defaultQualityId", "auto"), qualityOptions(), field = "defaultQualityId")
        r.ch("remoteQuality", settings.optString("remoteQualityId", ""), listOf(Option("", t("remoteQualitySame"))) + qualityOptions(), field = "remoteQualityId")
        r.tg("autoQuality")
        r.ch("preferredVersion", str("preferredVersion", "ask"),
            listOf(Option("ask", t("preferredVersionAsk")), Option("best", t("preferredVersionBest")), Option("1080", t("preferredVersion1080"))))
        r.heading(t("settingsSectionUpNext"))
        r.tg("autoplayNext")
        r.tg("upNextButton", hintKey = "upNextButtonHint")
        r.ch("stillWatchingAfter", settings.optInt("stillWatchingAfter", 3).toString(),
            listOf(Option("0", t("stillWatchingAfterOff"))) + listOf(2, 3, 4, 5, 6, 8, 10).map { Option(it.toString(), t("stillWatchingAfterN", mapOf("count" to it))) })
        r.ch("autoSkipIntro", str("skipIntroMode", "manual"), offManualAuto(), field = "skipIntroMode", also = { p, v -> p.settings.put("autoSkipIntro", v == "auto") })
        r.ch("autoSkipCredits", str("skipCreditsMode", "manual"), offManualAuto(), field = "skipCreditsMode", also = { p, v -> p.settings.put("autoSkipCredits", v == "auto") })
        r.ch("cinemaTrailers", settings.optInt("cinemaTrailerCount", 0).toString(),
            (0..5).map { Option(it.toString(), if (it == 0) t("skipMarkerOff") else it.toString()) }, field = "cinemaTrailerCount",
            also = { p, v -> p.settings.put("cinemaTrailerCount", (v.toIntOrNull() ?: 0).coerceIn(0, 5)); p.settings.put("cinemaTrailers", (v.toIntOrNull() ?: 0) > 0) })
        r.heading(t("settingsSectionPicture"))
        r.tg("showChapters")
        r.tg("matchFrameRate")
        val who = if (!settings.optBoolean("whoIsOnScreen", false)) "off" else if (settings.optBoolean("whoIsOnScreenButton", false)) "button" else "auto"
        r.ch("whoIsOnScreen", who, listOf(Option("off", t("whoIsOnScreenOff")), Option("auto", t("whoIsOnScreenAuto")), Option("button", t("whoIsOnScreenButton"))),
            field = "whoIsOnScreen", also = { p, v -> p.settings.put("whoIsOnScreen", v != "off"); p.settings.put("whoIsOnScreenButton", v == "button") })
        return r.out
    }

    private val audioLanguages = listOf("en" to "English", "es" to "Spanish", "fr" to "French", "de" to "German", "it" to "Italian",
        "pt" to "Portuguese", "ja" to "Japanese", "ko" to "Korean", "zh" to "Chinese", "ru" to "Russian", "nl" to "Dutch", "pl" to "Polish",
        "sv" to "Swedish", "no" to "Norwegian", "da" to "Danish", "fi" to "Finnish", "ar" to "Arabic", "hi" to "Hindi", "tr" to "Turkish")

    /** The Audio & Subtitles tab. */
    fun audio(): JSONArray {
        val r = Rows("audio", acts)
        r.heading(t("settingsSectionAudio"))
        r.ch("audioLanguage", settings.optString("audioLanguage", ""), listOf(Option("", t("audioLanguageDefault"))) + audioLanguages.map { Option(it.first, it.second) })
        r.tg("audioPassthrough")
        r.tg("boostDialog")
        r.tg("normalizeLoudness")
        r.tg("nightMode")
        r.heading(t("settingsSectionSubtitles"))
        r.ch("subtitleMode", str("subtitleMode", "forced"), listOf(Option("off", t("subtitleModeOff")), Option("forced", t("subtitleModeForced")), Option("always", t("subtitleModeAlways"))))
        r.subtitlePreview(t("subtitlePreviewSample"), settings.optInt("subtitleSize", 100), str("subtitleColor", "#ffffff"), str("subtitleBackground", "none"), str("subtitlePosition", "bottom"))
        r.ch("subtitleSize", settings.optInt("subtitleSize", 100).toString(), listOf(50, 60, 75, 100, 125, 150, 200).map { Option(it.toString(), "$it%") })
        r.ch("subtitleColor", str("subtitleColor", "#ffffff"), listOf(Option("#ffffff", "White"), Option("#ffe566", "Yellow"), Option("#7dd3fc", "Cyan")))
        r.ch("subtitleBackground", str("subtitleBackground", "none"), listOf(Option("none", t("subtitleBackgroundNone")), Option("dim", t("subtitleBackgroundDim")), Option("solid", t("subtitleBackgroundSolid"))))
        r.ch("subtitlePosition", str("subtitlePosition", "bottom"), listOf(Option("bottom", t("subtitlePositionBottom")), Option("middle", t("subtitlePositionMiddle")), Option("top", t("subtitlePositionTop"))))
        return r.out
    }

    /** The Title pages tab on a TV. */
    fun titles(): JSONArray {
        val r = Rows("titles", acts)
        r.heading(t("settingsSectionTitlePage"))
        r.tg("playThemeTunes")
        if (settings.optBoolean("playThemeTunes", true)) r.ch("themeTuneVolume", str("themeTuneVolume", "medium"), options("themeTuneVolume", listOf("quiet", "medium", "loud")))
        r.tg("trailerPreview")
        r.tg("trailerOnUp")
        r.tg("skipSingleSeason")
        r.tg("showEpisodeFilePills")
        r.tg("focusNextEpisode")
        r.ch("episodeOrder", str("episodeOrder", "oldest"), options("episodeOrder", listOf("oldest", "newest")))
        r.tg("plexMoreMenu")
        r.tg("cinematicIntro")
        r.tg("actionButtonNames")
        r.tg("showTitleReviews", settings.optBoolean("showTitleReviews", true))
        r.tg("showTitleDiscussions", settings.optBoolean("showTitleDiscussions", true))
        r.tg("showServerIcon")
        r.heading(t("settingsSectionRatings"))
        val sources = settings.optJSONObject("ratingSources")
        listOf("imdb", "rtCritics", "rtAudience", "tmdb", "tvdb").forEach { key ->
            val on = sources?.optBoolean(key, true) ?: true
            r.toggle(t("ratingSource_$key"), if (key == "imdb") hint("ratingSourcesHint") else "", on, Act({ p, _ ->
                val next = JSONObject(p.settings.optJSONObject("ratingSources")?.toString() ?: "{}")
                p.settings.put("ratingSources", next.put(key, !on))
            }))
        }
        r.tg("flatRatings")
        return r.out
    }

    /** The Screensaver tab's rows, from the first section heading to the last row (the tab bar and Save / Discard are the page's). */
    fun screensaver(): JSONArray {
        val r = Rows("screensaver", acts)
        r.heading(t("settingsSectionScreensaverStart"))
        r.ch("screensaverDelayMin", settings.optInt("screensaverDelayMin", 2).toString(),
            listOf(1, 2, 5, 10, 15, 30).map { Option(it.toString(), t("minutesValue", mapOf("count" to it))) })
        r.heading(t("settingsSectionScreensaverPictures"))
        val sources = listOf("continue_watching" to "ContinueWatching", "watchlist" to "Watchlist", "recommended" to "Recommended",
            "trending" to "Trending", "popular" to "Popular", "new_releases" to "NewReleases", "recently_added" to "RecentlyAdded",
            "most_watched" to "MostWatched", "unwatched" to "Unwatched", "trailers" to "Trailers", "random" to "Random")
        r.ch("screensaverSource", str("screensaverSource", "continue_watching"), sources.map { (value, name) -> Option(value, t("screensaverSource$name")) })
        r.ch("screensaverStyle", str("screensaverStyle", "slideshow"), options("screensaverStyle", listOf("slideshow", "panZoom", "gallery", "spotlight", "posters", "clock")))
        r.ch("screensaverSlideSec", settings.optInt("screensaverSlideSec", 14).toString(),
            listOf(8, 14, 30, 60).map { Option(it.toString(), t("secondsValue", mapOf("count" to it))) })
        r.ch("screensaverTransition", str("screensaverTransition", "fade"), options("screensaverTransition", listOf("fade", "instant")))
        r.ch("screensaverDim", str("screensaverDim", "medium"), options("screensaverDim", listOf("light", "medium", "dark")))
        r.heading(t("settingsSectionScreensaverOnScreen"))
        r.ch("screensaverInfo", str("screensaverInfo", "title"), options("screensaverInfo", listOf("clock", "title", "details")))
        r.tg("screensaverShowSource", settings.optBoolean("screensaverShowSource", true))
        r.tg("screensaverShowFacts", settings.optBoolean("screensaverShowFacts", true))
        r.heading(t("settingsSectionScreensaverClock"))
        r.ch("screensaverClockPos", str("screensaverClockPos", "bottomLeft"), options("screensaverClockPos", listOf("bottomLeft", "bottomRight", "topLeft", "topRight", "center", "off")))
        r.ch("screensaverClockSize", str("screensaverClockSize", "medium"), options("screensaverClockSize", listOf("small", "medium", "large")))
        r.tg("screensaverShiftClock", settings.optBoolean("screensaverShiftClock", false))
        r.heading(t("settingsSectionScreensaverWeather"))
        val weather = str("screensaverWeather", "off")
        r.ch("screensaverWeather", weather, options("screensaverWeather", listOf("off", "minimal", "glass", "badge", "stacked", "forecast")))
        if (weather != "off") {
            r.input(t("screensaverWeatherCity"), settings.optString("screensaverWeatherCity", ""), t("screensaverWeatherCityPlaceholder"), set("screensaverWeatherCity") { it.take(80) })
            r.note(t("screensaverWeatherCityHint"))
            r.ch("screensaverWeatherPos", str("screensaverWeatherPos", "bottomRight"), options("screensaverWeatherPos", listOf("bottomRight", "bottomLeft")))
            r.tg("screensaverWeatherShowCity", settings.optBoolean("screensaverWeatherShowCity", true))
            r.ch("screensaverWeatherUnit", str("screensaverWeatherUnit", "auto"), options("screensaverWeatherUnit", listOf("auto", "c", "f")))
        }
        return r.out
    }

    /** `formatPlayerDate` for the date-format picker's example (21 Oct 2026), in the catalog's language. */
    private fun exampleDate(format: String, locale: Locale): String {
        DateExamples.of(locale.toLanguageTag(), format)?.let { return it }
        val date = LocalDate.of(2026, 10, 21)
        val day = date.dayOfMonth
        val year = date.year
        fun month(style: TextStyle) = date.month.getDisplayName(style, locale)
        fun pad(n: Int) = n.toString().padStart(2, '0')
        fun styled(style: FormatStyle) = DateTimeFormatter.ofLocalizedDate(style).withLocale(locale).format(date)
        return when (format) {
            "longDayFirst" -> "$day ${month(TextStyle.FULL)} $year"
            "ordinal" -> if (locale.language == "en") {
                val tens = day % 100
                val suffix = if (tens in 11..13) "th" else when (day % 10) { 1 -> "st"; 2 -> "nd"; 3 -> "rd"; else -> "th" }
                "$day$suffix ${month(TextStyle.FULL)} $year"
            } else "$day ${month(TextStyle.FULL)} $year"
            "weekday" -> styled(FormatStyle.FULL)
            "short" -> styled(FormatStyle.MEDIUM)
            "shortDayFirst" -> "$day ${month(TextStyle.SHORT)} $year"
            "numericDMY" -> "${pad(day)}/${pad(date.monthValue)}/$year"
            "numericMDY" -> "${pad(date.monthValue)}/${pad(day)}/$year"
            "iso" -> "$year-${pad(date.monthValue)}-${pad(day)}"
            else -> styled(FormatStyle.LONG)
        }
    }

    private val fonts = listOf("inter", "roboto", "circular", "plexsans", "dmsans")

    /** The performance meter's own flags (they live apart from the player settings). */
    class PerfFlags(val overlay: Boolean = false, val noBillboard: Boolean = false, val noFocusFx: Boolean = false)

    /** The Appearance tab on a TV. [locale] is the catalog language (the date examples follow it). */
    fun display(locale: Locale = Locale.ENGLISH, perf: PerfFlags = PerfFlags()): JSONArray {
        val r = Rows("display", acts)
        r.heading(t("settingsSectionColourText"))
        r.ch("theme", str("theme", "auto"), pick("theme", NativeTheme.keys))
        r.ch("themeDecorations", str("themeDecorations", "full"), pick("themeDecorations", NativeTheme.strengths))
        r.ch("birthdayMonth", str("birthdayMonth", "off"), listOf(Option("off", t("birthdayOff"))) + (1..12).map { Option(it.toString(), java.time.Month.of(it).getDisplayName(java.time.format.TextStyle.FULL, locale)) })
        if (str("birthdayMonth", "off") != "off") r.ch("birthdayDay", str("birthdayDay", "1"), (1..31).map { Option(it.toString(), it.toString()) })
        r.ch("accentColor", str("accentColor", "gold"), pick("accentColor", listOf("gold", "orange", "red", "pink", "purple", "blue", "teal", "green", "white")))
        r.ch("appFont", str("appFont", "inter"), pick("appFont", fonts))
        r.ch("textSize", str("textSize", "medium"), pick("textSize", listOf("small", "medium", "large")))
        r.ch("focusRingWidth", str("focusRingWidth", "normal"), pick("focusRingWidth", listOf("thin", "normal", "thick")))
        r.tg("detailsArtworkTint")
        r.tg("glassTabs", settings.optBoolean("glassTabs", true))
        r.tg("colourBrandLogos")
        r.heading(t("settingsSectionPostersRows"))
        r.ch("posterCorners", str("posterCorners", "slight"), pick("posterCorners", listOf("square", "slight", "rounded")))
        r.ch("watchedTickPosition", str("watchedTickPosition", "bottom-left"), listOf(
            Option("top-right", t("watchedTickTopRight")), Option("top-left", t("watchedTickTopLeft")),
            Option("bottom-right", t("watchedTickBottomRight")), Option("bottom-left", t("watchedTickBottomLeft"))))
        r.ch("rowMarker", str("rowMarker", "play"), pick("rowMarker", listOf("play", "bar", "dot", "ring", "diamond", "square", "star", "chevron", "bolt", "none")))
        r.ch("viewMoreStyle", str("viewMoreStyle", "tile"), pick("viewMoreStyle", listOf("tile", "backdrop", "mosaic", "deck", "minimal")))
        r.tg("showServiceBrandLogos")
        r.tg("showNewSeasonBadge")
        r.heading(t("settingsSectionClockDates"))
        val clock = if (!settings.optBoolean("showClock", true)) "off" else if (settings.optBoolean("clockBackground", true)) "on" else "plain"
        r.ch("showClock", clock, listOf(Option("on", t("clockOn")), Option("plain", t("clockOnPlain")), Option("off", t("clockOff"))),
            field = "showClock", also = { p, v -> p.settings.put("showClock", v != "off"); p.settings.put("clockBackground", v != "plain") })
        r.tg("clock24Hour")
        r.choice(t("dateFormat"), hint("dateFormatHint"), str("dateFormat", "long"),
            listOf("long", "longDayFirst", "ordinal", "weekday", "short", "shortDayFirst", "numericDMY", "numericMDY", "iso").map { Option(it, exampleDate(it, locale)) }, set("dateFormat") { it })
        r.heading(t("settingsSectionSoundPerformance"))
        r.ch("navigationSound", str("navigationSound", "off"), pick("navigationSound", listOf("off", "soft", "click", "pop", "chime", "retro")), also = { p, v -> p.sound = v })
        r.tg("reduceMotion")
        r.tg("liteBillboard")
        r.toggle(t("perfOverlay"), hint("perfOverlayHint"), perf.overlay, Act({ p, _ -> p.perf = PerfFlags(!perf.overlay, perf.noBillboard, perf.noFocusFx) }))
        if (perf.overlay) {
            r.toggle(t("perfNoBillboard"), hint("perfNoBillboardHint"), perf.noBillboard, Act({ p, _ -> p.perf = PerfFlags(perf.overlay, !perf.noBillboard, perf.noFocusFx) }))
            r.toggle(t("perfNoFocusFx"), hint("perfNoFocusFxHint"), perf.noFocusFx, Act({ p, _ -> p.perf = PerfFlags(perf.overlay, perf.noBillboard, !perf.noFocusFx) }))
        }
        return r.out
    }

    /** One library of the account as the page lists it (already in the page's order: `applyLibraryNavOrder`). */
    class Library(val key: String, val title: String, val type: String, val serverId: String, val serverName: String)

    /** `moveHomeRow`: swap one entry with its neighbour (no change at an end). */
    private fun moved(ids: List<String>, index: Int, delta: Int): JSONArray {
        val next = ids.toMutableList()
        val target = index + delta
        if (index in next.indices && target in next.indices) { val a = next[index]; next[index] = next[target]; next[target] = a }
        return JSONArray(next)
    }

    private fun Rows.reorderList(title: String, description: String, ids: List<String>, labels: List<String>, field: String) {
        if (labels.isEmpty()) return
        heading(title)
        if (description.isNotEmpty()) note(description)
        if ((settings.optJSONArray(field)?.length() ?: 0) > 0) button(t("homeRowReset"), Act({ p, _ -> p.settings.put(field, JSONArray()) }))
        labels.forEachIndexed { i, label ->
            reorder(label, i + 1, i == labels.size - 1,
                Act({ p, _ -> p.settings.put(field, moved(ids, i, -1)) }), Act({ p, _ -> p.settings.put(field, moved(ids, i, 1)) }))
        }
    }

    /** `applyHomeRowOrder(defaultHomeRowIds(), order)`: the saved order first, then whatever it leaves out. */
    private fun homeRows(): List<String> {
        val defaults = listOf("continueWatching", "onNow", "recents")
        val saved = settings.optJSONArray("homeRowOrder")
        val out = ArrayList<String>()
        for (i in 0 until (saved?.length() ?: 0)) saved!!.optString(i).let { if (it in defaults && it !in out) out.add(it) }
        defaults.forEach { if (it !in out) out.add(it) }
        return out
    }

    /** `applyLibraryNavOrder`: the saved order first (matched by key, or by the section number alone), then the libraries it leaves out. */
    private fun inNavOrder(libraries: List<Library>): List<Library> {
        val list = libraries.filter { it.key.trim().isNotEmpty() }
        val byKey = LinkedHashMap<String, Library>()
        list.forEach { if (it.key !in byKey) byKey[it.key] = it }
        fun bare(key: String) = key.substringAfterLast("::").filter { c -> c.isDigit() }
        val byBare = HashMap<String, Library>()
        list.forEach { val b = bare(it.key); if (b.isNotEmpty() && b !in byBare) byBare[b] = it }
        val seen = HashSet<String>()
        val out = ArrayList<Library>()
        val order = settings.optJSONArray("libraryNavOrder")
        for (i in 0 until (order?.length() ?: 0)) {
            val key = order!!.optString(i)
            val row = byKey[key] ?: bare(key).takeIf { it.isNotEmpty() }?.let { byBare[it] } ?: continue
            if (seen.add(row.key)) out.add(row)
        }
        list.forEach { if (seen.add(it.key)) out.add(it) }
        return out
    }

    /** The Live TV tab on a TV: which channels show and how the guide looks. */
    fun liveTv(): JSONArray {
        val r = Rows("livetv", acts)
        r.heading(t("settingsSectionLiveTvChannels"))
        r.tg("showOnNowHome")
        r.tg("showFreeChannels", on = settings.optBoolean("showFreeChannels", true))
        r.tg("showPlutoChannels", on = settings.optBoolean("showPlutoChannels", true))
        r.tg("showSamsungChannels", on = settings.optBoolean("showSamsungChannels", true))
        r.heading(t("settingsSectionLiveTvGuide"))
        r.tg("liveTvThinGuide", on = settings.optBoolean("liveTvThinGuide", false))
        r.heading(t("settingsSectionLiveTvPlayback"))
        r.tg("liveTvBestQuality", on = settings.optBoolean("liveTvBestQuality", true))
        return r.out
    }

    /** The rows of any covered tab (null for one that is not built). */
    fun rows(tab: String, libraries: List<Library> = emptyList(), cwSeasonPoster: Boolean = false, locale: Locale = Locale.ENGLISH, perf: PerfFlags = PerfFlags()): JSONArray? = when (tab) {
        "home" -> home(cwSeasonPoster)
        "livetv" -> liveTv()
        "layout" -> layout(libraries)
        "playback" -> playback()
        "audio" -> audio()
        "titles" -> titles()
        "display" -> display(locale, perf)
        "screensaver" -> screensaver()
        else -> null
    }

    /**
     * One press on a row of [tab]: [value] is the picked option (a choice) or the typed text (an input); a toggle, heart, arrow or button takes none.
     * Returns the changed copy of the settings (normalised like `updateSettings`) and what the page keeps outside them, or null when the row has no action.
     */
    fun press(tab: String, rowKey: String, value: String = "", libraries: List<Library> = emptyList(), cwSeasonPoster: Boolean = false,
              perf: PerfFlags = PerfFlags(), locale: Locale = Locale.ENGLISH): Patch? {
        acts.clear()
        rows(tab, libraries, cwSeasonPoster, locale, perf) ?: return null
        val act = acts[rowKey] ?: return null
        val patch = Patch(JSONObject(settings.toString()), null, null)
        act.run(patch, value)
        return Patch(PlayerSettingsModel.normalize(patch.settings), patch.cwSeasonPoster, patch.perf).also { it.immediate = patch.immediate; it.sound = patch.sound }
    }

    /** The values a picker row offers, in order (empty for a row that is not a choice). */
    fun choices(tab: String, rowKey: String, libraries: List<Library> = emptyList(), cwSeasonPoster: Boolean = false, perf: PerfFlags = PerfFlags(), locale: Locale = Locale.ENGLISH): List<String> {
        acts.clear()
        rows(tab, libraries, cwSeasonPoster, locale, perf)
        return acts[rowKey]?.values ?: emptyList()
    }

    /** What a picker row shows for each of its [choices] (same order). */
    fun choiceLabels(tab: String, rowKey: String, libraries: List<Library> = emptyList(), cwSeasonPoster: Boolean = false, perf: PerfFlags = PerfFlags(), locale: Locale = Locale.ENGLISH): List<String> {
        acts.clear()
        rows(tab, libraries, cwSeasonPoster, locale, perf)
        return acts[rowKey]?.labels ?: emptyList()
    }

    /** One Plex server of the account (Settings > Account). */
    class Server(val id: String, val name: String, val enabled: Boolean)

    /** What the Account tab shows that is not a player setting: the page's own device state. */
    class AccountInfo(val showAutoSignIn: Boolean, val autoSignIn: Boolean, val servers: List<Server>, val showPortal: Boolean,
                      val portalUrl: String, val portalSaved: Boolean, val portalError: String, val joinAvailable: Boolean,
                      /** The device's allow-plain-http-to-public-addresses flag; null hides the row (the web page has no such switch). */
                      val allowPublicHttp: Boolean? = null)

    /**
     * The Account tab on a TV: auto sign-in, the server list (more than one server) and the connection block (portal address, Watch Together join).
     * These write at once (device stores and the server list), not through the draft, so the rows carry no actions here.
     */
    fun account(a: AccountInfo): JSONArray {
        val r = Rows("account", acts)
        if (a.showAutoSignIn) r.tg("homeAutoSignIn", on = a.autoSignIn)
        if (a.allowPublicHttp != null) r.tg("settingsAllowPublicHttp", on = a.allowPublicHttp)
        if (a.servers.size > 1) {
            r.heading(t("plexServers"))
            r.note(t("plexServersHint"))
            a.servers.forEach { r.toggle(it.name, "", it.enabled) }
        }
        if (a.showPortal) {
            r.input(t("settingsPortalUrl"), a.portalUrl, t("settingsPortalUrlPlaceholder"))
            if (a.portalError.isNotEmpty()) r.note(a.portalError, err = true)
            else r.note(if (a.portalSaved) t("settingsPortalUrlSaved") else t("settingsPortalUrlOptionalHint"))
            if (a.portalUrl.isNotEmpty() || a.portalSaved) r.button(t("settingsPortalUrlClear"))
        }
        if (a.joinAvailable) {
            if (a.showPortal) r.note(t("settingsWatchTogetherJoinHint"))
            r.button(t("settingsWatchTogetherJoin"), style = "accent")
        }
        return r.out
    }

    /**
     * What a press on an Account row does (these write at once, not through the draft). [autoSignIn]: the new device flag; [serverIds]: the enabled
     * servers to save (`toggleServer`: the last enabled server cannot be switched off, so a press that would do that gives null effects); [clearPortal]:
     * the portal draft is emptied (not saved until Save); [navigate]: the route to open (Watch Together join). All null when the row has no action.
     */
    class AccountEffect(val allowPublicHttp: Boolean? = null, val autoSignIn: Boolean? = null, val serverIds: List<String>? = null, val clearPortal: Boolean = false, val navigate: String? = null)

    fun accountPress(a: AccountInfo, rowKey: String): AccountEffect? {
        val rows = account(a)
        for (i in 0 until rows.length()) {
            val row = rows.getJSONObject(i)
            val keys = row.optJSONArray("keys") ?: continue
            if ((0 until keys.length()).none { keys.getString(it) == rowKey }) continue
            val title = row.optString("t")
            return when (row.optString("k")) {
                "toggle" -> when {
                    a.showAutoSignIn && title == t("homeAutoSignIn") -> AccountEffect(autoSignIn = !a.autoSignIn)
                    a.allowPublicHttp != null && title == t("settingsAllowPublicHttp") -> AccountEffect(allowPublicHttp = !a.allowPublicHttp)
                    else -> {
                        val server = a.servers.firstOrNull { it.name == title } ?: return null
                        val next = a.servers.map { if (it.id == server.id) !it.enabled else it.enabled }
                        if (next.none { it }) AccountEffect() else AccountEffect(serverIds = a.servers.filterIndexed { n, _ -> next[n] }.map { it.id })
                    }
                }
                "btn" -> if (title == t("settingsPortalUrlClear")) AccountEffect(clearPortal = true) else AccountEffect(navigate = "/media-player/watch-together/join")
                else -> null
            }
        }
        return null
    }

    /** The Menu & libraries tab on a TV. [libraries] are the account's libraries as the page lists them (the saved order is applied here, to the order list only). */
    fun layout(libraries: List<Library>): JSONArray {
        val r = Rows("layout", acts)
        r.heading(t("settingsSectionSideMenu"))
        val hidden = settings.optJSONArray("hiddenNavItems")
        val isHidden = { item: String -> (0 until (hidden?.length() ?: 0)).any { hidden!!.optString(it) == item } }
        listOf("picks" to "navPicks", "watchlist" to "navWatchlist", "history" to "navInsights", "livetv" to "navLiveTv", "search" to "navSearch").forEach { (item, label) ->
            r.toggle(t("sidebarItemShow", mapOf("name" to t(label))), hint("sidebarItemsHint"), !isHidden(item), Act({ p, _ ->
                val rest = (0 until (hidden?.length() ?: 0)).map { hidden!!.optString(it) }.filter { it != item }
                p.settings.put("hiddenNavItems", JSONArray(if (isHidden(item)) rest else rest + item))
            }))
        }
        r.tg("showPlaylists")
        r.tg("showHistory")
        r.ch("navStyle", str("navStyle", "labels"), pick("navStyle", listOf("labels", "icons")))
        r.ch("navClosedStyle", str("navClosedStyle", "blend"), pick("navClosedStyle", listOf("blend", "panel")))
        r.tg("navGlass")
        r.heading(t("settingsSectionLibraryPages"))
        r.ch("libraryStartTab", str("libraryStartTab", "remember"), listOf(Option("remember", t("libraryRemember")), Option("recommended", t("libraryTabRecommended")), Option("browse", t("libraryTabBrowse"))))
        r.choice("Library grid", "How many posters across on a TV library's Browse page: Large 6, Medium 8 (default), Compact 10 (a little fewer while the menu is open).", str("libraryGrid", "medium"),
            listOf(Option("large", "Large (6 across)"), Option("medium", "Medium (8 across)"), Option("compact", "Compact (10 across)")), Act({ p, v -> p.settings.put("libraryGrid", v) }))
        r.choice("Browse titles", "The names and captions under each poster: always shown, hidden, or only on the poster you are on.", str("libraryTitles", "shown"),
            listOf(Option("shown", "Shown"), Option("hidden", "Hidden"), Option("focus", "Only on focus")), Act({ p, v -> p.settings.put("libraryTitles", v) }))
        r.ch("libraryDefaultSort", str("libraryDefaultSort", "remember"), listOf(Option("remember", t("libraryRemember")), Option("addedAt:desc", t("sortAdded")),
            Option("titleSort", t("sortTitle")), Option("year:desc", t("sortYear")), Option("originallyAvailableAt:desc", t("sortReleased")),
            Option("audienceRating:desc", t("sortRating")), Option("lastViewedAt:desc", t("sortLastPlayed"))))
        r.tg("allowMenuDelete", on = settings.optBoolean("allowMenuDelete", true))
        r.heading(t("settingsSectionOrder"))
        val ordered = inNavOrder(libraries)
        r.reorderList(t("libraryNavOrder"), hint("libraryNavOrderHint"), ordered.map { it.key }, ordered.map { it.title }, "libraryNavOrder")
        val rowLabels = mapOf("continueWatching" to t("continueWatching"), "onNow" to t("liveTvOnNow"), "recents" to t("recents"))
        r.reorderList(t("homeRowOrder"), hint("homeRowOrderHint"), homeRows(), homeRows().map { rowLabels[it] ?: it }, "homeRowOrder")
        val kinds = setOf("movie", "show", "artist")
        if (libraries.size > 1) {
            r.heading(t("settingsSectionSearchLibraries"))
            val excluded = settings.optJSONArray("searchExcludedLibraries")
            val many = libraries.map { it.serverId }.toSet().size > 1
            libraries.filter { it.type in kinds }.forEach { lib ->
                val id = "${lib.serverId}:${lib.key}"
                val off = (0 until (excluded?.length() ?: 0)).any { excluded!!.optString(it) == id }
                r.toggle(if (many && lib.serverName.isNotEmpty()) "${lib.title} · ${lib.serverName}" else lib.title, "", !off, Act({ p, _ ->
                    val now = (0 until (excluded?.length() ?: 0)).map { excluded!!.optString(it) }
                    p.settings.put("searchExcludedLibraries", JSONArray(if (off) now.filter { it != id } else now + id))
                }))
            }
        }
        r.heading(t("homeLibraries"))
        r.note(t("homeLibrariesHint"))
        val picks = settings.optJSONObject("homeLibraries")
        val choices = libraries.filter { it.type in kinds && it.serverId.isNotEmpty() && it.key.filter { c -> c.isDigit() }.isNotEmpty() }
        if (choices.isEmpty()) r.note(t("homeLibrariesEmpty"))
        val groups = LinkedHashMap<String, MutableList<Library>>()
        choices.forEach { groups.getOrPut(it.serverId) { ArrayList() }.add(it) }
        groups.forEach { (serverId, rows) ->
            if (groups.size > 1) r.heading(rows.first().serverName.ifEmpty { serverId })
            rows.forEach { lib ->
                val pick = "$serverId::" + lib.key.substringAfterLast("::").filter { it.isDigit() }
                val typeLabel = when (lib.type) { "movie" -> t("homeLibraryMovies"); "show" -> t("homeLibraryShows"); else -> t("homeLibraryMusic") }
                val shown = picks?.optBoolean(pick, true) != false
                r.heart(lib.title, typeLabel, shown, Act({ p, _ ->
                    // `toggleHomeLibraryPick`: write every listed library, so the choice is complete from now on
                    val next = JSONObject(p.settings.optJSONObject("homeLibraries")?.toString() ?: "{}")
                    choices.forEach { row ->
                        val k = "${row.serverId}::" + row.key.substringAfterLast("::").filter { it.isDigit() }
                        if (!next.has(k)) next.put(k, true)
                    }
                    p.settings.put("homeLibraries", next.put(pick, !shown))
                    p.immediate = true
                }))
            }
        }
        return r.out
    }
}
