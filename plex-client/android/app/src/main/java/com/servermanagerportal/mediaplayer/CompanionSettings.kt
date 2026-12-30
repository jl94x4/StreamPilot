package com.servermanagerportal.mediaplayer

import android.content.Context
import com.servermanagerportal.mediaplayer.data.AppPrefs
import com.servermanagerportal.mediaplayer.data.NativeSettings
import com.servermanagerportal.mediaplayer.data.SettingsSave
import com.servermanagerportal.mediaplayer.data.NativeUserData
import org.json.JSONObject

/**
 * "Sync my settings": one button on the Companion screen copies the look, Home layout and playback choices
 * between a paired phone and TV (same profile). Only when pressed, never as settings change; nothing about the
 * account, servers, portal or pairing travels, and neither does anything tied to one device's screen or speakers.
 */
object CompanionSettings {
    private val KEYS = listOf(
        // look
        "theme", "themeDecorations", "accentColor", "appFont", "posterCorners", "focusRingWidth", "dateFormat", "rowMarker", "clock24Hour",
        "birthdayMonth", "birthdayDay", "watchedTickPosition", "showNewSeasonBadge", "flatRatings", "ratingSources", "colourBrandLogos",
        "showServiceBrandLogos", "serviceLogoPlates", "detailsArtworkTint", "reduceMotion",
        // home
        "homeRowOrder", "libraryNavOrder", "hiddenNavItems", "homeLibraries", "mixLibraries", "searchExcludedLibraries",
        "showContinueWatching", "continueWatchingLayout", "continueWatchingTapResumes", "continueWatchingSort", "continueWatchingSortVersion",
        "hideWatchedFromRecents", "recentlyAddedSeasonPoster", "showPlaylists", "showHistory", "showBecauseYouWatched", "showWatchlist",
        "libraryStartTab", "libraryGrid", "libraryTitles", "libraryDefaultSort", "episodeOrder", "spoilerShows", "skipSingleSeason", "homeGreeting",
        // playback
        "autoplayNext", "stillWatchingAfter", "audioLanguage", "subtitleMode", "subtitleSize", "subtitleColor", "subtitleBackground", "subtitlePosition",
        "skipIntroMode", "skipCreditsMode", "autoSkipIntro", "autoSkipCredits", "seekBackSec", "seekForwardSec", "defaultQualityId", "preferredVersion",
        "playThemeTunes", "themeTuneVolume",
    )

    fun export(c: Context): JSONObject {
        val p = NativeSettings(AppPrefs(c)).player()
        val out = JSONObject()
        KEYS.forEach { k -> if (p.has(k)) out.put(k, p.get(k)) }
        return out
    }

    /** Puts [incoming] over this device's settings (only the keys above) and refreshes the look. Returns how many were set. */
    fun import(c: Context, incoming: JSONObject): Int {
        val cur = NativeSettings(AppPrefs(c)).player()
        var n = 0
        KEYS.forEach { k -> if (incoming.has(k)) { cur.put(k, incoming.get(k)); n++ } }
        if (n == 0) return 0
        SettingsSave(AppPrefs(c), NativeUserData.dataPrefix()).saveNow(cur)
        try { NativeAppearance.apply(c); NativeChrome.refresh() } catch (_: Exception) { }
        return n
    }
}
