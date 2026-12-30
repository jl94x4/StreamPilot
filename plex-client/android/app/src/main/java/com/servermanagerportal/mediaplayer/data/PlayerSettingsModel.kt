package com.servermanagerportal.mediaplayer.data

import com.servermanagerportal.mediaplayer.NativeTheme
import org.json.JSONArray
import org.json.JSONObject

/**
 * The player settings of `client/media-player/playerSettings.ts`: the defaults and `normalizePlayerSettings`, which turns
 * whatever was stored (older versions, hand edits, odd types) into a complete, valid settings object. Output is a
 * [JSONObject] with the same keys and values the JS produces, checked against recordings of the JS (PlayerSettingsModelTest).
 */
object PlayerSettingsModel {
    private val skipModes = listOf("off", "manual", "auto")
    private val burnModes = listOf("auto", "always", "image")
    private val tickPositions = listOf("top-right", "top-left", "bottom-right", "bottom-left")
    private val homeTrailers = listOf("off", "tv", "movies", "both")
    private val trailerSources = listOf("trending", "new", "blockbuster", "watchlist", "soon")
    private val defaultTrailerSources = listOf("trending", "new", "blockbuster")
    private val cwLayouts = listOf("poster", "title")
    private val cwSorts = listOf(
        "releaseDate", "plex", "recentlyWatched", "title", "titleDesc", "oldestReleased", "oldestWatched", "recentlyAdded",
        "mostProgress", "leastProgress", "timeLeft", "moviesFirst", "showsFirst",
    )
    private val rowMarkers = listOf("play", "bar", "dot", "ring", "diamond", "square", "star", "chevron", "bolt", "none")
    private val accents = listOf("gold", "orange", "red", "pink", "purple", "blue", "teal", "green", "white")
    private val sounds = listOf("off", "soft", "click", "pop", "chime", "retro")
    private val corners = listOf("square", "slight", "rounded")
    private val ringWidths = listOf("thin", "normal", "thick")
    private val textSizes = listOf("small", "medium", "large")
    private val fonts = listOf("default", "inter", "roboto", "circular", "plexsans", "dmsans")
    private val viewMore = listOf("tile", "backdrop", "mosaic", "deck", "minimal")
    private val dateFormats = listOf("long", "longDayFirst", "ordinal", "weekday", "short", "shortDayFirst", "numericDMY", "numericMDY", "iso")
    private val ssStyles = listOf("slideshow", "panZoom", "gallery", "spotlight", "posters", "clock")
    private val ssSources = listOf(
        "continue_watching", "watchlist", "recommended", "trending", "popular", "new_releases", "recently_added",
        "most_watched", "unwatched", "trailers", "random",
    )
    private val ssInfo = listOf("clock", "title", "details")
    private val ssClockPos = listOf("bottomLeft", "bottomRight", "topLeft", "topRight", "center", "off")
    private val ssWeather = listOf("off", "minimal", "glass", "badge", "stacked", "forecast")
    private val ssWeatherPos = listOf("bottomRight", "bottomLeft")
    private val ssWeatherUnits = listOf("auto", "c", "f")
    private val ssClockSizes = listOf("small", "medium", "large")
    private val ssDims = listOf("light", "medium", "dark")
    private val ssTransitions = listOf("fade", "instant")
    private val qualityIds = setOf("auto", "original", "1080-20", "1080-12", "1080-8", "720-4", "720-2", "480-1.5", "360-0.7")
    private val subtitleModes = setOf("off", "forced", "always")
    private val navItems = listOf("picks", "watchlist", "history", "livetv", "downloads", "search")
    private const val SORT_VERSION = 2

    private fun jsonArray(items: List<Any?>) = JSONArray(items)

    /** `DEFAULT_PLAYER_SETTINGS`. */
    fun defaults(): JSONObject = JSONObject().apply {
        put("mixLibraries", false); put("autoplayNext", true); put("stillWatchingAfter", 3)
        put("showContinueWatching", true); put("continueWatchingLayout", "poster"); put("continueWatchingTapResumes", false)
        put("continueWatchingSort", "plex"); put("continueWatchingSortVersion", SORT_VERSION)
        put("dateFormat", "long"); put("rowMarker", "play"); put("accentColor", "white"); put("theme", "auto"); put("themeDecorations", "full"); put("birthdayMonth", "off"); put("birthdayDay", "1"); put("navigationSound", "off")
        put("posterCorners", "slight"); put("focusRingWidth", "normal")
        put("ratingSources", JSONObject().put("imdb", true).put("rtCritics", true).put("rtAudience", true).put("tmdb", true).put("tvdb", true))
        put("textSize", "medium"); put("navStyle", "labels"); put("navClosedStyle", "blend"); put("navGlass", false); put("viewMoreStyle", "tile")
        put("appFont", "inter"); put("flatRatings", false); put("showClock", true); put("clockBackground", true)
        put("seekBackSec", 10); put("seekForwardSec", 10); put("controlsTimeoutSec", 5)
        put("screensaverDelayMin", 2); put("screensaverStyle", "slideshow"); put("screensaverSlideSec", 14)
        put("showPlaylists", true); put("showHistory", true); put("showBecauseYouWatched", true); put("showWatchlist", true)
        put("showOnNowHome", false); put("showFreeChannels", true); put("showPlutoChannels", true); put("showSamsungChannels", true); put("liveTvThinGuide", false); put("liveTvBestQuality", true); put("homeTrailers", "off"); put("homeTrailersHideOwned", false); put("homeTrailersArt", "tmdb")
        put("homeTrailersSources", jsonArray(defaultTrailerSources)); put("homeTrailersUpcomingOnly", false)
        put("defaultQualityId", "auto"); put("remoteQualityId", ""); put("audioLanguage", ""); put("subtitleMode", "forced")
        put("autoSkipIntro", false); put("autoSkipCredits", false); put("skipIntroMode", "manual"); put("skipCreditsMode", "manual")
        put("okShowsControls", true); put("upNextButton", true); put("rewindOnResumeSec", 0); put("audioBoost", 100); put("burnSubtitles", "auto"); put("subtitleDelayMs", 0)
        put("subtitleAutoSync", false); put("playThemeTunes", true); put("themeTuneVolume", "medium"); put("showServiceBrandLogos", true); put("serviceLogoPlates", true)
        put("showEpisodeFilePills", false); put("episodeOrder", "oldest"); put("focusNextEpisode", true); put("picksHolidays", true); put("homeGreeting", "off"); put("actionButtonNames", false); put("showTitleReviews", true); put("showTitleDiscussions", true); put("showServerIcon", true); put("plexNavigation", false); put("plexHomeTransition", true); put("plexHomeTransitionSwitched", true); put("plexPlayerLayout", false); put("plexMoreMenu", false); put("nativePhoneUi", true); put("nativePhoneUiChosen", false)
        put("cinematicIntro", false); put("showNewSeasonBadge", false); put("watchedTickPosition", "bottom-left")
        put("phoneOverviewPoster", false); put("skipSingleSeason", false)
        put("homeRowOrder", JSONArray()); put("libraryNavOrder", JSONArray()); put("hiddenNavItems", JSONArray().put("picks"))
        put("hideWatchedFromRecents", false); put("recentlyAddedSeasonPoster", false)
        put("screensaverSource", "continue_watching"); put("screensaverShiftClock", false); put("screensaverInfo", "title")
        put("screensaverClockPos", "bottomLeft"); put("screensaverClockSize", "medium"); put("screensaverWeather", "off")
        put("screensaverWeatherUnit", "auto"); put("screensaverWeatherCity", ""); put("screensaverWeatherShowCity", true); put("screensaverWeatherPos", "bottomRight")
        put("screensaverDim", "medium"); put("screensaverTransition", "fade"); put("screensaverShowSource", true)
        put("screensaverShowFacts", true); put("reduceMotion", false); put("liteBillboard", false); put("detailsArtworkTint", true); put("glassTabs", true); put("colourBrandLogos", false)
        put("clock24Hour", true); put("nightMode", false); put("whoIsOnScreen", false); put("whoIsOnScreenButton", false)
        put("allowMenuDelete", true); put("playerInfoChips", true); put("libraryStartTab", "remember"); put("libraryDefaultSort", "remember"); put("libraryGrid", "medium"); put("libraryTitles", "shown")
        put("searchExcludedLibraries", JSONArray()); put("liveTvTabOrder", JSONArray()); put("matchFrameRate", true); put("showChapters", true)
        put("audioPassthrough", false); put("boostDialog", false); put("skipResumePrompt", false); put("preferredVersion", "ask"); put("normalizeLoudness", false)
        put("autoQuality", false); put("trailerPreview", false); put("trailerOnUp", false); put("spoilerShows", JSONArray()); put("homeLibraries", JSONObject())
        put("cinemaTrailers", false); put("cinemaTrailerCount", 0); put("subtitleSize", 100); put("subtitleColor", "#ffffff")
        put("subtitleBackground", "none"); put("subtitlePosition", "bottom")
    }

    // JS helpers over loosely typed values.
    private fun isTrue(v: Any?) = v == true
    private fun notFalse(v: Any?) = v != false
    private fun pick(list: List<String>, v: Any?, fallback: String): String = Js.str(v).let { if (it in list) it else fallback }
    private fun pickNumber(v: Any?, allowed: List<Int>, fallback: Int): Int {
        val n = Js.number(v)
        return allowed.firstOrNull { it.toDouble() == n } ?: fallback
    }

    private fun skipMode(modeRaw: Any?, legacy: Any?): String = Js.str(modeRaw).let { if (it in skipModes) it else if (legacy == true) "auto" else "manual" }

    private fun array(v: Any?): List<Any?>? = (v as? JSONArray)?.let { a -> (0 until a.length()).map { a.opt(it) } }

    /** `String(v || '').trim()` over array members. */
    private fun trimmed(v: Any?) = Js.str(v).trim()

    private fun isHomeRowId(id: String) = id in setOf("continueWatching", "onNow", "recents", "playlists", "libraries") ||
        Regex("^recent:[A-Za-z0-9._-]{1,64}$").matches(id)

    private fun isLibraryKey(id: String) = Regex("^[A-Za-z0-9._-]{1,64}$").matches(id) || Regex("^[A-Za-z0-9._-]{1,64}::\\d{1,16}$").matches(id)

    private fun homeRowOrder(raw: Any?): List<String> {
        val list = array(raw) ?: return emptyList()
        val out = LinkedHashSet<String>()
        for (v in list) { val id = trimmed(v); if (isHomeRowId(id)) out.add(id) }
        return out.toList().take(40)
    }

    private fun libraryNavOrder(raw: Any?): List<String> {
        val list = array(raw) ?: return emptyList()
        val out = LinkedHashSet<String>()
        for (v in list) { val id = trimmed(v); if (isLibraryKey(id)) out.add(id) }
        return out.toList().take(40)
    }

    private val mixedRecent = setOf("recent:movie", "recent:show", "recent:artist")

    private fun libraryNavOrderFromHomeRows(raw: Any?): List<String> =
        libraryNavOrder(jsonArray(homeRowOrder(raw).filter { it.startsWith("recent:") && it !in mixedRecent }.map { it.removePrefix("recent:") }))

    private fun collapseHomeRowOrder(raw: Any?): List<String> {
        val out = LinkedHashSet<String>()
        for (r in homeRowOrder(raw)) {
            val id = if (r.startsWith("recent:")) "recents" else if (r == "libraries") "" else r
            if (id.isNotEmpty()) out.add(id)
        }
        return out.toList()
    }

    private fun ratingSources(raw: Any?): JSONObject {
        val row = raw as? JSONObject
        fun on(k: String) = row?.opt(k) != false
        return JSONObject().put("imdb", on("imdb")).put("rtCritics", on("rtCritics")).put("rtAudience", on("rtAudience")).put("tmdb", on("tmdb")).put("tvdb", on("tvdb"))
    }

    private fun homeLibraries(raw: Any?): JSONObject {
        val out = JSONObject()
        val src = raw as? JSONObject ?: return out
        val keys = src.keys().asSequence().toList().take(400)
        for (k in keys) if (Regex("^[^:\\s]+::\\d+$").matches(k) && src.opt(k) is Boolean) out.put(k, src.opt(k))
        return out
    }

    private fun lang(v: Any?) = Js.str(v).trim().lowercase().replace('_', '-')

    private fun num(d: Double): Any = Js.json(d)

    fun normalize(raw: JSONObject?): JSONObject {
        fun g(k: String): Any? = raw?.opt(k)
        val out = JSONObject()
        val quality = Js.str(g("defaultQualityId")).ifEmpty { "auto" }
        val audioLanguage = lang(g("audioLanguage"))
        val subtitleMode = Js.str(g("subtitleMode")).ifEmpty { "forced" }
        out.put("mixLibraries", isTrue(g("mixLibraries")))
        out.put("autoplayNext", notFalse(g("autoplayNext")))
        out.put("stillWatchingAfter", Js.number(g("stillWatchingAfter")).let { if (it.isNaN() || it.isInfinite()) 3L else Math.min(20.0, Math.max(0.0, Math.floor(it))).toLong() })
        out.put("showContinueWatching", notFalse(g("showContinueWatching")))
        out.put("continueWatchingTapResumes", isTrue(g("continueWatchingTapResumes")))
        out.put("continueWatchingLayout", pick(cwLayouts, g("continueWatchingLayout"), "poster"))
        val sortVersion = g("continueWatchingSortVersion")
        out.put("continueWatchingSort", if (sortVersion is Number && sortVersion.toDouble() == SORT_VERSION.toDouble() && Js.str(g("continueWatchingSort")) in cwSorts) Js.str(g("continueWatchingSort")) else "plex")
        out.put("continueWatchingSortVersion", SORT_VERSION)
        out.put("dateFormat", pick(dateFormats, g("dateFormat"), "long"))
        out.put("rowMarker", pick(rowMarkers, g("rowMarker"), "play"))
        out.put("accentColor", pick(accents, g("accentColor"), "white"))
        out.put("theme", pick(NativeTheme.keys, g("theme"), "auto"))
        out.put("themeDecorations", pick(NativeTheme.strengths, g("themeDecorations"), "full"))
        out.put("birthdayMonth", pick(listOf("off") + (1..12).map { it.toString() }, g("birthdayMonth"), "off"))
        out.put("birthdayDay", pick((1..31).map { it.toString() }, g("birthdayDay"), "1"))
        out.put("navigationSound", pick(sounds, g("navigationSound"), "off"))
        out.put("posterCorners", pick(corners, g("posterCorners"), "slight"))
        out.put("focusRingWidth", pick(ringWidths, g("focusRingWidth"), "normal"))
        out.put("ratingSources", ratingSources(g("ratingSources")))
        out.put("textSize", pick(textSizes, g("textSize"), "medium"))
        out.put("navStyle", g("navStyle").let { if (it == "labels" || it == "icons") it else "labels" })
        out.put("navGlass", g("navGlass") == true)
        out.put("navClosedStyle", g("navClosedStyle").let { if (it == "blend" || it == "panel") it else "blend" })
        // `includes(value)` without String(): only the exact strings count.
        out.put("viewMoreStyle", g("viewMoreStyle").let { if (it is String && it in viewMore) it else "tile" })
        out.put("appFont", g("appFont").let { if (it is String && it != "default" && it in fonts) it else "inter" })
        out.put("flatRatings", isTrue(g("flatRatings")))
        out.put("showClock", notFalse(g("showClock")))
        out.put("clockBackground", notFalse(g("clockBackground")))
        out.put("seekBackSec", pickNumber(g("seekBackSec"), listOf(5, 10, 15, 30, 60), 10))
        out.put("seekForwardSec", pickNumber(g("seekForwardSec"), listOf(5, 10, 15, 30, 60), 10))
        out.put("controlsTimeoutSec", pickNumber(g("controlsTimeoutSec"), listOf(3, 5, 10, 15), 5))
        out.put("screensaverDelayMin", pickNumber(g("screensaverDelayMin"), listOf(1, 2, 5, 10, 15, 30), 2))
        out.put("screensaverStyle", pick(ssStyles, g("screensaverStyle"), "slideshow"))
        out.put("screensaverSlideSec", pickNumber(g("screensaverSlideSec"), listOf(8, 14, 30, 60), 14))
        out.put("showPlaylists", notFalse(g("showPlaylists")))
        out.put("showHistory", notFalse(g("showHistory")))
        out.put("showBecauseYouWatched", notFalse(g("showBecauseYouWatched")))
        out.put("showWatchlist", notFalse(g("showWatchlist")))
        out.put("showOnNowHome", isTrue(g("showOnNowHome")))
        out.put("showFreeChannels", notFalse(g("showFreeChannels")))
        out.put("showPlutoChannels", notFalse(g("showPlutoChannels")))
        out.put("showSamsungChannels", notFalse(g("showSamsungChannels")))
        out.put("liveTvThinGuide", isTrue(g("liveTvThinGuide")))
        out.put("liveTvBestQuality", notFalse(g("liveTvBestQuality")))
        out.put("homeTrailers", pick(homeTrailers, g("homeTrailers"), "off"))
        out.put("homeTrailersHideOwned", isTrue(g("homeTrailersHideOwned")))
        out.put("homeTrailersArt", if (g("homeTrailersArt") == "plex") "plex" else "tmdb")
        val picked = (array(g("homeTrailersSources")) ?: emptyList()).filter { it is String && it in trailerSources }
        out.put("homeTrailersSources", jsonArray(if (picked.isNotEmpty()) trailerSources.filter { it in picked } else defaultTrailerSources))
        out.put("homeTrailersUpcomingOnly", isTrue(g("homeTrailersUpcomingOnly")))
        out.put("defaultQualityId", if (quality in qualityIds) quality else "auto")
        out.put("remoteQualityId", Js.str(g("remoteQualityId")).let { if (it in qualityIds) it else "" })
        out.put("audioLanguage", if (Regex("^[a-z]{2}(?:-[a-z]{2})?$").matches(audioLanguage)) audioLanguage else "")
        out.put("subtitleMode", if (subtitleMode in subtitleModes) subtitleMode else "forced")
        val introMode = skipMode(g("skipIntroMode"), g("autoSkipIntro"))
        val creditsMode = skipMode(g("skipCreditsMode"), g("autoSkipCredits"))
        out.put("autoSkipIntro", introMode == "auto")
        out.put("autoSkipCredits", creditsMode == "auto")
        out.put("skipIntroMode", introMode)
        out.put("skipCreditsMode", creditsMode)
        out.put("rewindOnResumeSec", pickNumber(g("rewindOnResumeSec"), listOf(0, 5, 10, 15, 20, 30), 0))
        out.put("audioBoost", Js.number(g("audioBoost")).let { if (it == 200.0 || it == 300.0) it.toInt() else 100 })
        out.put("burnSubtitles", g("burnSubtitles").let { v -> Js.str(v).let { if (it in burnModes) it else "auto" } })
        out.put("subtitleDelayMs", run {
            val n = Js.round(Js.numOr0(g("subtitleDelayMs")))
            val stepped = Js.round(n / 500.0) * 500.0
            num(Math.min(5000.0, Math.max(-5000.0, stepped)) + 0.0)
        })
        out.put("subtitleAutoSync", isTrue(g("subtitleAutoSync")))
        out.put("playThemeTunes", notFalse(g("playThemeTunes")))
        out.put("themeTuneVolume", pick(listOf("quiet", "medium", "loud"), g("themeTuneVolume"), "medium"))
        out.put("showServiceBrandLogos", notFalse(g("showServiceBrandLogos")))
        out.put("serviceLogoPlates", notFalse(g("serviceLogoPlates")))
        out.put("showEpisodeFilePills", g("showEpisodeFilePills") == true)
        out.put("homeGreeting", pick(listOf("off", "greeting", "name"), g("homeGreeting"), "off"))
        out.put("focusNextEpisode", notFalse(g("focusNextEpisode")))
        out.put("picksHolidays", notFalse(g("picksHolidays")))
        out.put("episodeOrder", pick(listOf("oldest", "newest"), g("episodeOrder"), "oldest"))
        out.put("actionButtonNames", isTrue(g("actionButtonNames")))
        out.put("showTitleReviews", notFalse(g("showTitleReviews")))
        out.put("showTitleDiscussions", notFalse(g("showTitleDiscussions")))
        out.put("showServerIcon", notFalse(g("showServerIcon")))
        out.put("plexNavigation", isTrue(g("plexNavigation")))
        // Row changes became the default: an "off" saved before that is switched on once; one chosen since stays.
        out.put("plexHomeTransition", g("plexHomeTransitionSwitched") != true || notFalse(g("plexHomeTransition")))
        out.put("plexHomeTransitionSwitched", true)
        out.put("plexPlayerLayout", isTrue(g("plexPlayerLayout")))
        out.put("plexMoreMenu", isTrue(g("plexMoreMenu")))
        out.put("nativePhoneUiChosen", isTrue(g("nativePhoneUiChosen")))
        out.put("nativePhoneUi", if (isTrue(g("nativePhoneUiChosen"))) isTrue(g("nativePhoneUi")) else true)
        out.put("cinematicIntro", isTrue(g("cinematicIntro")))
        out.put("showNewSeasonBadge", isTrue(g("showNewSeasonBadge")))
        out.put("watchedTickPosition", pick(tickPositions, g("watchedTickPosition"), "bottom-left"))
        out.put("phoneOverviewPoster", isTrue(g("phoneOverviewPoster")))
        out.put("skipSingleSeason", isTrue(g("skipSingleSeason")))
        out.put("homeRowOrder", jsonArray(collapseHomeRowOrder(g("homeRowOrder"))))
        val navOrder = array(g("libraryNavOrder"))
        out.put("libraryNavOrder", jsonArray(libraryNavOrder(if (navOrder != null && navOrder.isNotEmpty()) g("libraryNavOrder") else jsonArray(libraryNavOrderFromHomeRows(g("homeRowOrder"))))))
        val hidden = (array(g("hiddenNavItems")) ?: emptyList()).map { Js.strNullish(it).let { s -> if (it == JSONObject.NULL) "null" else s } }.toSet()
        out.put("hiddenNavItems", jsonArray(navItems.filter { it in hidden }))
        out.put("hideWatchedFromRecents", isTrue(g("hideWatchedFromRecents")))
        out.put("recentlyAddedSeasonPoster", isTrue(g("recentlyAddedSeasonPoster")))
        out.put("screensaverSource", pick(ssSources, g("screensaverSource"), "continue_watching"))
        out.put("screensaverShiftClock", isTrue(g("screensaverShiftClock")))
        out.put("screensaverInfo", pick(ssInfo, g("screensaverInfo"), "title"))
        out.put("screensaverClockPos", pick(ssClockPos, g("screensaverClockPos"), "bottomLeft"))
        out.put("screensaverClockSize", pick(ssClockSizes, g("screensaverClockSize"), "medium"))
        out.put("screensaverWeather", pick(ssWeather, g("screensaverWeather"), "off"))
        out.put("screensaverWeatherUnit", pick(ssWeatherUnits, g("screensaverWeatherUnit"), "auto"))
        out.put("screensaverWeatherCity", Js.str(g("screensaverWeatherCity")).trim().take(80))
        out.put("screensaverWeatherShowCity", notFalse(g("screensaverWeatherShowCity")))
        out.put("screensaverWeatherPos", pick(ssWeatherPos, g("screensaverWeatherPos"), "bottomRight"))
        out.put("screensaverDim", pick(ssDims, g("screensaverDim"), "medium"))
        out.put("screensaverTransition", pick(ssTransitions, g("screensaverTransition"), "fade"))
        out.put("screensaverShowSource", notFalse(g("screensaverShowSource")))
        out.put("screensaverShowFacts", notFalse(g("screensaverShowFacts")))
        out.put("reduceMotion", isTrue(g("reduceMotion")))
        out.put("liteBillboard", isTrue(g("liteBillboard")))
        out.put("detailsArtworkTint", notFalse(g("detailsArtworkTint")))
        out.put("glassTabs", notFalse(g("glassTabs")))
        out.put("colourBrandLogos", isTrue(g("colourBrandLogos")))
        out.put("clock24Hour", notFalse(g("clock24Hour")))
        out.put("nightMode", isTrue(g("nightMode")))
        out.put("whoIsOnScreen", isTrue(g("whoIsOnScreen")))
        out.put("whoIsOnScreenButton", isTrue(g("whoIsOnScreenButton")))
        out.put("allowMenuDelete", notFalse(g("allowMenuDelete")))
        out.put("playerInfoChips", notFalse(g("playerInfoChips")))
        out.put("libraryStartTab", g("libraryStartTab").let { if (it == "recommended" || it == "browse") it else "remember" })
        out.put("libraryGrid", g("libraryGrid").let { if (it == "large" || it == "compact") it else "medium" })
        out.put("libraryTitles", g("libraryTitles").let { if (it == "hidden" || it == "focus") it else "shown" })
        out.put("libraryDefaultSort", g("libraryDefaultSort").let { if (it is String && it.isNotEmpty()) it else "remember" })
        out.put("liveTvTabOrder", jsonArray((array(g("liveTvTabOrder")) ?: emptyList()).map { Js.strNullish(it) }.filter { it.isNotEmpty() }.take(20)))
        out.put("searchExcludedLibraries", jsonArray((array(g("searchExcludedLibraries")) ?: emptyList())
            .map { if (it == JSONObject.NULL) "null" else Js.strNullish(it) }.filter { it.isNotEmpty() }.take(200)))
        out.put("matchFrameRate", notFalse(g("matchFrameRate")))
        out.put("showChapters", notFalse(g("showChapters")))
        out.put("audioPassthrough", isTrue(g("audioPassthrough")))
        out.put("boostDialog", isTrue(g("boostDialog")))
        out.put("skipResumePrompt", isTrue(g("skipResumePrompt")))
        out.put("preferredVersion", pick(listOf("ask", "best", "1080"), g("preferredVersion"), "ask"))
        out.put("normalizeLoudness", isTrue(g("normalizeLoudness")))
        out.put("autoQuality", isTrue(g("autoQuality")))
        out.put("trailerPreview", isTrue(g("trailerPreview")))
        out.put("trailerOnUp", isTrue(g("trailerOnUp")))
        out.put("spoilerShows", jsonArray((array(g("spoilerShows")) ?: emptyList()).map { trimmed(it) }.filter { it.isNotEmpty() }.distinct().take(500)))
        out.put("homeLibraries", homeLibraries(g("homeLibraries")))
        val trailerCount = Js.number(g("cinemaTrailerCount"))
        out.put("cinemaTrailers", if (!trailerCount.isNaN() && !trailerCount.isInfinite()) trailerCount > 0 else isTrue(g("cinemaTrailers")))
        out.put("cinemaTrailerCount", if (!trailerCount.isNaN() && !trailerCount.isInfinite()) Math.min(5.0, Math.max(0.0, Math.floor(trailerCount))).toLong() else if (isTrue(g("cinemaTrailers"))) 2L else 0L)
        out.put("subtitleSize", num(Math.min(200.0, Math.max(50.0, Js.number(g("subtitleSize")).let { if (it.isNaN() || it == 0.0) 100.0 else it }))))
        out.put("subtitleColor", Js.str(g("subtitleColor")).let { if (Regex("^#[0-9a-fA-F]{6}$").matches(it)) it else "#ffffff" })
        out.put("subtitleBackground", Js.str(g("subtitleBackground")).let { if (it in listOf("none", "dim", "solid")) it else "none" })
        out.put("subtitlePosition", Js.str(g("subtitlePosition")).let { if (it in listOf("bottom", "middle", "top")) it else "bottom" })
        return out
    }
}
