package com.servermanagerportal.mediaplayer.data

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

    private fun t(key: String, vars: Map<String, Any?> = emptyMap()) = strings.t("mediaPlayerPage.$key", vars)
    private fun options(prefix: String, values: List<String>) = values.map { Option(it, t("${prefix}_$it")) }

    private class Rows(val tab: String) {
        val out = JSONArray()
        private val seen = HashMap<String, Int>()
        fun key(kind: String, title: String): String {
            val base = "$tab|$kind|$title"
            val n = (seen[base] ?: 0) + 1
            seen[base] = n
            return if (n > 1) "$base#$n" else base
        }
        fun heading(title: String) { out.put(JSONObject().put("k", "h").put("t", title)) }
        fun note(text: String) { out.put(JSONObject().put("k", "p").put("t", text).put("err", false)) }
        fun choice(title: String, hint: String, value: String, options: List<Option>) {
            val key = key("choice", title)
            val shown = (options.firstOrNull { it.value == value } ?: options.first()).label
            out.put(JSONObject().put("k", "choice").put("t", title).put("d", hint).put("v", shown)
                .put("keys", JSONArray().put(key)).put("labels", JSONArray().put(title)).put("dis", JSONArray().put(false)))
        }
        fun toggle(title: String, hint: String, on: Boolean) {
            val key = key("toggle", title)
            out.put(JSONObject().put("k", "toggle").put("t", title).put("d", hint).put("on", on)
                .put("keys", JSONArray().put(key)).put("labels", JSONArray().put(title)).put("dis", JSONArray().put(false)))
        }
        fun heart(title: String, type: String, on: Boolean) {
            val key = key("heart", title)
            out.put(JSONObject().put("k", "heart").put("t", title).put("d", type).put("on", on)
                .put("keys", JSONArray().put(key)).put("labels", JSONArray().put(title)).put("dis", JSONArray().put(false)))
        }
        fun button(label: String) {
            val key = key("btn", label)
            out.put(JSONObject().put("k", "btn").put("t", label).put("style", "")
                .put("keys", JSONArray().put(key)).put("labels", JSONArray().put(label)).put("dis", JSONArray().put(false)))
        }
        fun reorder(label: String, n: Int, last: Boolean) {
            val base = key("reorder", label)
            out.put(JSONObject().put("k", "reorder").put("t", label).put("n", n)
                .put("keys", JSONArray().put("$base~up").put("$base~down")).put("labels", JSONArray().put("up").put("down"))
                .put("dis", JSONArray().put(n == 1).put(last)))
        }
        fun input(label: String, value: String, placeholder: String) {
            val key = key("input", label)
            out.put(JSONObject().put("k", "input").put("t", label).put("v", value).put("d", placeholder)
                .put("keys", JSONArray().put(key)).put("labels", JSONArray().put(label)).put("dis", JSONArray().put(false)))
        }
    }

    private fun str(key: String, fallback: String) = settings.optString(key, fallback).ifEmpty { fallback }

    /** A hint the page passes as `description` (empty when the page passes none: the key itself coming back means there is no such string). */
    private fun hint(key: String): String = t(key).let { if (it == "mediaPlayerPage.$key") "" else it }
    private fun Rows.tg(key: String, on: Boolean = settings.optBoolean(key, false), hintKey: String? = "${key}Hint") =
        toggle(t(key), if (hintKey == null) "" else hint(hintKey), on)
    private fun Rows.ch(key: String, value: String, options: List<Option>, hintKey: String? = "${key}Hint") =
        choice(t(key), if (hintKey == null) "" else hint(hintKey), value, options)
    private fun secondsOf(values: List<Int>) = values.map { Option(it.toString(), t("secondsValue", mapOf("count" to it))) }
    private fun pick(prefix: String, values: List<String>) = options(prefix, values)
    private fun offManualAuto() = listOf(Option("off", t("skipMarkerOff")), Option("manual", t("skipMarkerManual")), Option("auto", t("skipMarkerAuto")))

    private val sortValues = listOf("releaseDate", "plex", "recentlyWatched", "title", "titleDesc", "oldestReleased", "oldestWatched",
        "recentlyAdded", "mostProgress", "leastProgress", "timeLeft", "moviesFirst", "showsFirst")
    private val seriesOrSeason get() = listOf(Option("series", t("posterChoiceSeries")), Option("season", t("posterChoiceSeason")))
    private val trailerSources = listOf("trending", "new", "blockbuster", "watchlist", "soon")

    /** The Home tab on a TV. [cwSeasonPoster] is the Home setting kept on the portal (not in the player settings). */
    fun home(cwSeasonPoster: Boolean): JSONArray {
        val r = Rows("home")
        r.heading(t("settingsSectionContinueWatching"))
        r.tg("showContinueWatching")
        r.ch("continueWatchingSort", str("continueWatchingSort", "releaseDate"),
            sortValues.map { Option(it, t("continueWatchingSort" + it.replaceFirstChar { c -> c.uppercase() })) })
        r.choice(t("continueWatchingPosterChoice"), hint("posterChoiceHint"), if (cwSeasonPoster) "season" else "series", seriesOrSeason)
        r.tg("continueWatchingTapResumes")
        r.heading(t("settingsSectionHomeRows"))
        r.tg("plexNavigation")
        r.tg("showWatchlist")
        r.tg("showOnNowHome")
        val trailers = str("homeTrailers", "off")
        r.ch("homeTrailers", trailers, pick("homeTrailers", listOf("off", "tv", "movies", "both")))
        if (trailers != "off") {
            r.ch("homeTrailersArt", str("homeTrailersArt", "tmdb"), pick("homeTrailersArt", listOf("tmdb", "plex")))
            val on = settings.optJSONArray("homeTrailersSources")
            trailerSources.forEachIndexed { i, source ->
                val picked = (0 until (on?.length() ?: 0)).any { on!!.optString(it) == source }
                r.toggle(t("homeTrailerSource_$source"), if (i == 0) hint("homeTrailersSources") else "", picked)
            }
            r.tg("homeTrailersHideOwned")
            r.tg("homeTrailersUpcomingOnly")
        }
        r.tg("showBecauseYouWatched")
        r.tg("hideWatchedFromRecents", hintKey = "hideWatchedFromRecentsHint")
        r.choice(t("recentlyAddedPosterChoice"), hint("posterChoiceHint"), if (settings.optBoolean("recentlyAddedSeasonPoster", false)) "season" else "series", seriesOrSeason)
        return r.out
    }

    private val qualityChoices = listOf("original" to "Original", "1080-20" to "1080p · 20 Mbps", "1080-12" to "1080p · 12 Mbps",
        "1080-8" to "1080p · 8 Mbps", "720-4" to "720p · 4 Mbps", "720-2" to "720p · 2 Mbps", "480-1.5" to "480p · 1.5 Mbps", "360-0.7" to "360p · 0.7 Mbps")
    private fun qualityOptions() = listOf(Option("auto", t("qualityAuto")), Option("original", t("qualityOriginal"))) +
        qualityChoices.filter { it.first != "original" }.map { Option(it.first, it.second) }

    /** The Playback tab on a TV (Plex-direct mode, as the app always is). */
    fun playback(): JSONArray {
        val r = Rows("playback")
        r.heading(t("settingsSectionPlayer"))
        r.tg("playerInfoChips")
        r.tg("skipResumePrompt")
        r.ch("seekBackSec", settings.optInt("seekBackSec", 10).toString(), secondsOf(listOf(5, 10, 15, 30, 60)))
        r.ch("seekForwardSec", settings.optInt("seekForwardSec", 10).toString(), secondsOf(listOf(5, 10, 15, 30, 60)))
        r.ch("controlsTimeoutSec", settings.optInt("controlsTimeoutSec", 5).toString(), secondsOf(listOf(3, 5, 10, 15)))
        r.heading(t("settingsSectionQuality"))
        r.ch("defaultQuality", str("defaultQualityId", "auto"), qualityOptions())
        r.ch("remoteQuality", settings.optString("remoteQualityId", ""), listOf(Option("", t("remoteQualitySame"))) + qualityOptions())
        r.tg("autoQuality")
        r.heading(t("settingsSectionUpNext"))
        r.tg("autoplayNext")
        r.ch("stillWatchingAfter", settings.optInt("stillWatchingAfter", 3).toString(),
            listOf(Option("0", t("stillWatchingAfterOff"))) + listOf(2, 3, 4, 5, 6, 8, 10).map { Option(it.toString(), t("stillWatchingAfterN", mapOf("count" to it))) })
        r.ch("autoSkipIntro", str("skipIntroMode", "manual"), offManualAuto())
        r.ch("autoSkipCredits", str("skipCreditsMode", "manual"), offManualAuto())
        r.ch("cinemaTrailers", settings.optInt("cinemaTrailerCount", 0).toString(),
            (0..5).map { Option(it.toString(), if (it == 0) t("skipMarkerOff") else it.toString()) })
        r.heading(t("settingsSectionPicture"))
        r.tg("showChapters")
        r.tg("matchFrameRate")
        val who = if (!settings.optBoolean("whoIsOnScreen", false)) "off" else if (settings.optBoolean("whoIsOnScreenButton", false)) "button" else "auto"
        r.ch("whoIsOnScreen", who, listOf(Option("off", t("whoIsOnScreenOff")), Option("auto", t("whoIsOnScreenAuto")), Option("button", t("whoIsOnScreenButton"))))
        return r.out
    }

    private val audioLanguages = listOf("en" to "English", "es" to "Spanish", "fr" to "French", "de" to "German", "it" to "Italian",
        "pt" to "Portuguese", "ja" to "Japanese", "ko" to "Korean", "zh" to "Chinese", "ru" to "Russian", "nl" to "Dutch", "pl" to "Polish",
        "sv" to "Swedish", "no" to "Norwegian", "da" to "Danish", "fi" to "Finnish", "ar" to "Arabic", "hi" to "Hindi", "tr" to "Turkish")

    /** The Audio & Subtitles tab. */
    fun audio(): JSONArray {
        val r = Rows("audio")
        r.heading(t("settingsSectionAudio"))
        r.ch("audioLanguage", settings.optString("audioLanguage", ""), listOf(Option("", t("audioLanguageDefault"))) + audioLanguages.map { Option(it.first, it.second) })
        r.tg("audioPassthrough")
        r.tg("boostDialog")
        r.tg("normalizeLoudness")
        r.tg("nightMode")
        r.heading(t("settingsSectionSubtitles"))
        r.ch("subtitleMode", str("subtitleMode", "forced"), listOf(Option("off", t("subtitleModeOff")), Option("forced", t("subtitleModeForced")), Option("always", t("subtitleModeAlways"))))
        r.ch("subtitleSize", settings.optInt("subtitleSize", 100).toString(), listOf(50, 60, 75, 100, 125, 150, 200).map { Option(it.toString(), "$it%") })
        r.ch("subtitleColor", str("subtitleColor", "#ffffff"), listOf(Option("#ffffff", "White"), Option("#ffe566", "Yellow"), Option("#7dd3fc", "Cyan")))
        r.ch("subtitleBackground", str("subtitleBackground", "none"), listOf(Option("none", t("subtitleBackgroundNone")), Option("dim", t("subtitleBackgroundDim")), Option("solid", t("subtitleBackgroundSolid"))))
        r.ch("subtitlePosition", str("subtitlePosition", "bottom"), listOf(Option("bottom", t("subtitlePositionBottom")), Option("middle", t("subtitlePositionMiddle")), Option("top", t("subtitlePositionTop"))))
        return r.out
    }

    /** The Title pages tab on a TV. */
    fun titles(): JSONArray {
        val r = Rows("titles")
        r.heading(t("settingsSectionTitlePage"))
        r.tg("playThemeTunes")
        r.tg("trailerPreview")
        r.tg("skipSingleSeason")
        r.tg("showEpisodeFilePills")
        r.tg("cinematicIntro")
        r.tg("actionButtonNames")
        r.heading(t("settingsSectionRatings"))
        val sources = settings.optJSONObject("ratingSources")
        listOf("imdb", "rtCritics", "rtAudience", "tmdb", "tvdb").forEach { key ->
            r.toggle(t("ratingSource_$key"), if (key == "imdb") hint("ratingSourcesHint") else "", sources?.optBoolean(key, true) ?: true)
        }
        r.tg("flatRatings")
        return r.out
    }

    /** The Screensaver tab's rows, from the first section heading to the last row (the tab bar and Save / Discard are the page's). */
    fun screensaver(): JSONArray {
        val r = Rows("screensaver")
        r.heading(t("settingsSectionScreensaverStart"))
        r.choice(t("screensaverDelayMin"), t("screensaverDelayMinHint"), settings.optInt("screensaverDelayMin", 2).toString(),
            listOf(1, 2, 5, 10, 15, 30).map { Option(it.toString(), t("minutesValue", mapOf("count" to it))) })
        r.heading(t("settingsSectionScreensaverPictures"))
        val sources = listOf("continue_watching" to "ContinueWatching", "watchlist" to "Watchlist", "recommended" to "Recommended",
            "trending" to "Trending", "popular" to "Popular", "new_releases" to "NewReleases", "recently_added" to "RecentlyAdded",
            "most_watched" to "MostWatched", "unwatched" to "Unwatched", "trailers" to "Trailers", "random" to "Random")
        r.choice(t("screensaverSource"), t("screensaverSourceHint"), str("screensaverSource", "continue_watching"),
            sources.map { (value, name) -> Option(value, t("screensaverSource$name")) })
        r.choice(t("screensaverStyle"), t("screensaverStyleHint"), str("screensaverStyle", "slideshow"),
            options("screensaverStyle", listOf("slideshow", "panZoom", "gallery", "spotlight", "posters", "clock")))
        r.choice(t("screensaverSlideSec"), t("screensaverSlideSecHint"), settings.optInt("screensaverSlideSec", 14).toString(),
            listOf(8, 14, 30, 60).map { Option(it.toString(), t("secondsValue", mapOf("count" to it))) })
        r.choice(t("screensaverTransition"), t("screensaverTransitionHint"), str("screensaverTransition", "fade"),
            options("screensaverTransition", listOf("fade", "instant")))
        r.choice(t("screensaverDim"), t("screensaverDimHint"), str("screensaverDim", "medium"),
            options("screensaverDim", listOf("light", "medium", "dark")))
        r.heading(t("settingsSectionScreensaverOnScreen"))
        r.choice(t("screensaverInfo"), t("screensaverInfoHint"), str("screensaverInfo", "title"),
            options("screensaverInfo", listOf("clock", "title", "details")))
        r.toggle(t("screensaverShowSource"), t("screensaverShowSourceHint"), settings.optBoolean("screensaverShowSource", true))
        r.toggle(t("screensaverShowFacts"), t("screensaverShowFactsHint"), settings.optBoolean("screensaverShowFacts", true))
        r.heading(t("settingsSectionScreensaverClock"))
        r.choice(t("screensaverClockPos"), t("screensaverClockPosHint"), str("screensaverClockPos", "bottomLeft"),
            options("screensaverClockPos", listOf("bottomLeft", "bottomRight", "topLeft", "topRight", "center", "off")))
        r.choice(t("screensaverClockSize"), t("screensaverClockSizeHint"), str("screensaverClockSize", "medium"),
            options("screensaverClockSize", listOf("small", "medium", "large")))
        r.toggle(t("screensaverShiftClock"), t("screensaverShiftClockHint"), settings.optBoolean("screensaverShiftClock", false))
        r.heading(t("settingsSectionScreensaverWeather"))
        val weather = str("screensaverWeather", "off")
        r.choice(t("screensaverWeather"), t("screensaverWeatherHint"), weather,
            options("screensaverWeather", listOf("off", "minimal", "glass", "badge", "stacked", "forecast")))
        if (weather != "off") {
            r.input(t("screensaverWeatherCity"), settings.optString("screensaverWeatherCity", ""), t("screensaverWeatherCityPlaceholder"))
            r.note(t("screensaverWeatherCityHint"))
            r.choice(t("screensaverWeatherPos"), t("screensaverWeatherPosHint"), str("screensaverWeatherPos", "bottomRight"),
                options("screensaverWeatherPos", listOf("bottomRight", "bottomLeft")))
            r.choice(t("screensaverWeatherUnit"), t("screensaverWeatherUnitHint"), str("screensaverWeatherUnit", "auto"),
                options("screensaverWeatherUnit", listOf("auto", "c", "f")))
        }
        return r.out
    }

    /** `formatPlayerDate` for the date-format picker's example (21 Oct 2026), in the catalog's language. */
    private fun exampleDate(format: String, locale: Locale): String {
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

    private val fonts = listOf("default", "switzer", "circular", "inter", "roboto", "nunito", "montserrat", "lexend", "lora", "playfair", "slab", "mono",
        "oswald", "comfortaa", "orbitron", "caveat", "cinzel", "merriweather", "script", "fredoka", "typewriter", "marker", "comic", "creato",
        "liberation", "altone", "codec", "justsans", "romance")

    /** The performance meter's own flags (they live apart from the player settings). */
    class PerfFlags(val overlay: Boolean = false, val noBillboard: Boolean = false, val noFocusFx: Boolean = false)

    /** The Appearance tab on a TV. [locale] is the catalog language (the date examples follow it). */
    fun display(locale: Locale = Locale.ENGLISH, perf: PerfFlags = PerfFlags()): JSONArray {
        val r = Rows("display")
        r.heading(t("settingsSectionColourText"))
        r.ch("accentColor", str("accentColor", "gold"), pick("accentColor", listOf("gold", "orange", "red", "pink", "purple", "blue", "teal", "green", "white")))
        r.ch("appFont", str("appFont", "default"), pick("appFont", fonts))
        r.ch("textSize", str("textSize", "medium"), pick("textSize", listOf("small", "medium", "large")))
        r.ch("focusRingWidth", str("focusRingWidth", "normal"), pick("focusRingWidth", listOf("thin", "normal", "thick")))
        r.tg("detailsArtworkTint")
        r.heading(t("settingsSectionPostersRows"))
        r.ch("posterCorners", str("posterCorners", "slight"), pick("posterCorners", listOf("square", "slight", "rounded")))
        r.ch("watchedTickPosition", str("watchedTickPosition", "bottom-left"), listOf(
            Option("top-right", t("watchedTickTopRight")), Option("top-left", t("watchedTickTopLeft")),
            Option("bottom-right", t("watchedTickBottomRight")), Option("bottom-left", t("watchedTickBottomLeft"))))
        r.ch("rowMarker", str("rowMarker", "play"), pick("rowMarker", listOf("play", "bar", "dot", "ring", "diamond", "square", "star", "chevron", "bolt", "none")))
        r.ch("viewMoreStyle", str("viewMoreStyle", "backdrop"), pick("viewMoreStyle", listOf("backdrop", "mosaic", "deck", "minimal")))
        r.tg("showServiceBrandLogos")
        r.tg("serviceLogoPlates")
        r.tg("showNewSeasonBadge")
        r.heading(t("settingsSectionClockDates"))
        val clock = if (!settings.optBoolean("showClock", true)) "off" else if (settings.optBoolean("clockBackground", true)) "on" else "plain"
        r.ch("showClock", clock, listOf(Option("on", t("clockOn")), Option("plain", t("clockOnPlain")), Option("off", t("clockOff"))))
        r.tg("clock24Hour")
        r.choice(t("dateFormat"), hint("dateFormatHint"), str("dateFormat", "long"),
            listOf("long", "longDayFirst", "ordinal", "weekday", "short", "shortDayFirst", "numericDMY", "numericMDY", "iso").map { Option(it, exampleDate(it, locale)) })
        r.heading(t("settingsSectionSoundPerformance"))
        r.ch("navigationSound", str("navigationSound", "off"), pick("navigationSound", listOf("off", "soft", "click", "pop", "chime", "retro")))
        r.tg("reduceMotion")
        r.tg("liteBillboard")
        r.toggle(t("perfOverlay"), hint("perfOverlayHint"), perf.overlay)
        if (perf.overlay) {
            r.toggle(t("perfNoBillboard"), hint("perfNoBillboardHint"), perf.noBillboard)
            r.toggle(t("perfNoFocusFx"), hint("perfNoFocusFxHint"), perf.noFocusFx)
        }
        return r.out
    }

    /** One library of the account as the page lists it (already in the page's order: `applyLibraryNavOrder`). */
    class Library(val key: String, val title: String, val type: String, val serverId: String, val serverName: String)

    private fun Rows.reorderList(title: String, description: String, labels: List<String>, hasOrder: Boolean) {
        if (labels.isEmpty()) return
        heading(title)
        if (description.isNotEmpty()) note(description)
        if (hasOrder) button(t("homeRowReset"))
        labels.forEachIndexed { i, label -> reorder(label, i + 1, i == labels.size - 1) }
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

    /** The Menu & libraries tab on a TV. [libraries] are the account's libraries as the page lists them (the saved order is applied here, to the order list only). */
    fun layout(libraries: List<Library>): JSONArray {
        val r = Rows("layout")
        r.heading(t("settingsSectionSideMenu"))
        val hidden = settings.optJSONArray("hiddenNavItems")
        val isHidden = { item: String -> (0 until (hidden?.length() ?: 0)).any { hidden!!.optString(it) == item } }
        listOf("watchlist" to "navWatchlist", "history" to "navInsights", "livetv" to "navLiveTv", "search" to "navSearch").forEach { (item, label) ->
            r.toggle(t("sidebarItemShow", mapOf("name" to t(label))), hint("sidebarItemsHint"), !isHidden(item))
        }
        r.tg("showPlaylists")
        r.tg("showHistory")
        r.ch("navStyle", str("navStyle", "labels"), pick("navStyle", listOf("labels", "icons")))
        r.ch("navClosedStyle", str("navClosedStyle", "blend"), pick("navClosedStyle", listOf("blend", "panel")))
        r.heading(t("settingsSectionOrder"))
        r.reorderList(t("libraryNavOrder"), hint("libraryNavOrderHint"), inNavOrder(libraries).map { it.title }, (settings.optJSONArray("libraryNavOrder")?.length() ?: 0) > 0)
        val rowLabels = mapOf("continueWatching" to t("continueWatching"), "onNow" to t("liveTvOnNow"), "recents" to t("recents"))
        r.reorderList(t("homeRowOrder"), hint("homeRowOrderHint"), homeRows().map { rowLabels[it] ?: it }, (settings.optJSONArray("homeRowOrder")?.length() ?: 0) > 0)
        r.heading(t("settingsSectionLibraryPages"))
        r.ch("libraryStartTab", str("libraryStartTab", "remember"), listOf(Option("remember", t("libraryRemember")), Option("recommended", t("libraryTabRecommended")), Option("browse", t("libraryTabBrowse"))))
        r.ch("libraryDefaultSort", str("libraryDefaultSort", "remember"), listOf(Option("remember", t("libraryRemember")), Option("addedAt:desc", t("sortAdded")),
            Option("titleSort", t("sortTitle")), Option("year:desc", t("sortYear")), Option("originallyAvailableAt:desc", t("sortReleased")),
            Option("audienceRating:desc", t("sortRating")), Option("lastViewedAt:desc", t("sortLastPlayed"))))
        r.tg("allowMenuDelete", on = settings.optBoolean("allowMenuDelete", true))
        val kinds = setOf("movie", "show", "artist")
        if (libraries.size > 1) {
            r.heading(t("settingsSectionSearchLibraries"))
            val excluded = settings.optJSONArray("searchExcludedLibraries")
            val many = libraries.map { it.serverId }.toSet().size > 1
            libraries.filter { it.type in kinds }.forEach { lib ->
                val id = "${lib.serverId}:${lib.key}"
                val off = (0 until (excluded?.length() ?: 0)).any { excluded!!.optString(it) == id }
                r.toggle(if (many && lib.serverName.isNotEmpty()) "${lib.title} · ${lib.serverName}" else lib.title, "", !off)
            }
        }
        r.heading(t("homeLibraries"))
        r.note(t("homeLibrariesHint"))
        val picks = settings.optJSONObject("homeLibraries")
        val choices = libraries.filter { it.type in kinds && it.serverId.isNotEmpty() && it.key.filter { c -> c.isDigit() }.isNotEmpty() }
        val groups = LinkedHashMap<String, MutableList<Library>>()
        choices.forEach { groups.getOrPut(it.serverId) { ArrayList() }.add(it) }
        groups.forEach { (serverId, rows) ->
            if (groups.size > 1) r.heading(rows.first().serverName.ifEmpty { serverId })
            rows.forEach { lib ->
                val pick = "$serverId::" + lib.key.substringAfterLast("::").filter { it.isDigit() }
                val typeLabel = when (lib.type) { "movie" -> t("homeLibraryMovies"); "show" -> t("homeLibraryShows"); else -> t("homeLibraryMusic") }
                r.heart(lib.title, typeLabel, picks?.optBoolean(pick, true) != false)
            }
        }
        return r.out
    }
}
