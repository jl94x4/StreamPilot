package com.servermanagerportal.mediaplayer

import android.app.Activity
import android.graphics.Color
import android.view.ViewGroup
import com.servermanagerportal.mediaplayer.data.AppPrefs
import com.servermanagerportal.mediaplayer.data.NativeUserData
import com.servermanagerportal.mediaplayer.data.Strings
import org.json.JSONArray
import org.json.JSONObject

/**
 * The phone's top bar and slide-in menu, matching the old web app on a phone: a 36 dp strip with the menu button, and the rounded
 * panel with Home, Watchlist, Insights, Live TV, Downloads, Search, a Libraries label, the libraries, Playlists, a rule, then
 * Settings and Switch User (avatar and chevron). Drawn by [NativePhoneMenu]; this object builds its rows and handles its taps.
 * The icons are the Lucide shapes the page used (lucide-react 1.48).
 */
object PhoneChrome {
    private val ICONS: Map<String, List<String>> = mapOf(
        "Home" to listOf("M15 21v-8a1 1 0 0 0-1-1h-4a1 1 0 0 0-1 1v8", "M3 10a2 2 0 0 1 .709-1.528l7-6a2 2 0 0 1 2.582 0l7 6A2 2 0 0 1 21 10v9a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z"),
        "Bookmark" to listOf("M17 3a2 2 0 0 1 2 2v15a1 1 0 0 1-1.496.868l-4.512-2.578a2 2 0 0 0-1.984 0l-4.512 2.578A1 1 0 0 1 5 20V5a2 2 0 0 1 2-2z"),
        "BarChart3" to listOf("M3 3v16a2 2 0 0 0 2 2h16", "M18 17V9", "M13 17V5", "M8 17v-3"),
        "Radio" to listOf("M16.247 7.761a6 6 0 0 1 0 8.478", "M19.075 4.933a10 10 0 0 1 0 14.134", "M4.925 19.067a10 10 0 0 1 0-14.134", "M7.753 16.239a6 6 0 0 1 0-8.478", "M10 12a2 2 0 1 0 4 0a2 2 0 1 0 -4 0"),
        "History" to listOf("M3 12a9 9 0 1 0 9-9 9.75 9.75 0 0 0-6.74 2.74L3 8", "M3 3v5h5", "M12 7v5l4 2"),
        "Download" to listOf("M12 15V3", "M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4", "m7 10 5 5 5-5"),
        "Search" to listOf("m21 21-4.34-4.34", "M3 11a8 8 0 1 0 16 0a8 8 0 1 0 -16 0"),
        "Clapperboard" to listOf("m12.296 3.464 3.02 3.956", "M20.2 6 3 11l-.9-2.4c-.3-1.1.3-2.2 1.3-2.5l13.5-4c1.1-.3 2.2.3 2.5 1.3z", "M3 11h18v8a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z", "m6.18 5.276 3.1 3.899"),
        "TvMinimal" to listOf("M7 21h10", "M4 3h16a2 2 0 0 1 2 2v10a2 2 0 0 1 -2 2h-16a2 2 0 0 1 -2 -2v-10a2 2 0 0 1 2 -2z"),
        "Music" to listOf("M9 18V5l12-2v13", "M3 18a3 3 0 1 0 6 0a3 3 0 1 0 -6 0", "M15 16a3 3 0 1 0 6 0a3 3 0 1 0 -6 0"),
        "Image" to listOf("M5 3h14a2 2 0 0 1 2 2v14a2 2 0 0 1 -2 2h-14a2 2 0 0 1 -2 -2v-14a2 2 0 0 1 2 -2z", "M7 9a2 2 0 1 0 4 0a2 2 0 1 0 -4 0", "m21 15-3.086-3.086a2 2 0 0 0-2.828 0L6 21"),
        "ListMusic" to listOf("M16 5H3", "M11 12H3", "M11 19H3", "M21 16V5", "M15 16a3 3 0 1 0 6 0a3 3 0 1 0 -6 0"),
        "Users" to listOf("M16 21v-2a4 4 0 0 0-4-4H6a4 4 0 0 0-4 4v2", "M16 3.128a4 4 0 0 1 0 7.744", "M22 21v-2a4 4 0 0 0-3-3.87", "M5 7a4 4 0 1 0 8 0a4 4 0 1 0 -8 0"),
        "Settings" to listOf("M9.671 4.136a2.34 2.34 0 0 1 4.659 0 2.34 2.34 0 0 0 3.319 1.915 2.34 2.34 0 0 1 2.33 4.033 2.34 2.34 0 0 0 0 3.831 2.34 2.34 0 0 1-2.33 4.033 2.34 2.34 0 0 0-3.319 1.915 2.34 2.34 0 0 1-4.659 0 2.34 2.34 0 0 0-3.32-1.915 2.34 2.34 0 0 1-2.33-4.033 2.34 2.34 0 0 0 0-3.831A2.34 2.34 0 0 1 6.35 6.051a2.34 2.34 0 0 0 3.319-1.915", "M9 12a3 3 0 1 0 6 0a3 3 0 1 0 -6 0"),
        "ChevronRight" to listOf("m9 18 6-6-6-6"),
        "CircleAlert" to listOf("M2 12a10 10 0 1 0 20 0a10 10 0 1 0 -20 0", "M12 8L12 12", "M12 16L12.01 16")
    )

    private var menu: NativePhoneMenu? = null
    @Volatile var active = "Home"
    private var activityRef: Activity? = null
    /** The Home rows last drawn: Search and Home share one rows view, so going back to Home puts these straight back (no reload wait). */
    @Volatile var homeJson: String? = null

    /** Home again after a screen that used the rows view; false when Home was never drawn (it then loads as usual). */
    fun restoreHome(activity: Activity): Boolean {
        val json = homeJson ?: return false
        NativePhoneHomePlugin.instance?.showRowsJson(json, barHeight(activity))
        return true
    }

    /** Height of the bar in px, so the screens under it start below it. */
    fun barHeight(activity: Activity): Int = NativePhoneMenu(activity, activity.findViewById(android.R.id.content), NativePhoneMenu.Listener { }).barHeight()

    /** Puts the bar up (once) and keeps the menu's libraries and profile current. Main thread. */
    fun show(activity: Activity, libs: List<NativeChrome.Lib>, thumb: String, name: String) {
        NativeChrome.setPhone(activity.applicationContext, libs, thumb, name)
        activityRef = activity
        if (menu == null) {
            val parent = NativePhoneHomePlugin.parentFor(activity)
            menu = NativePhoneMenu(activity, parent) { id -> onAction(id) }
        }
        menu!!.showBar()
        // Home can finish loading after a title page was opened: that page stays over the bar
        if (PhoneNavigator.active) NativePhoneDetailsPlugin.instance?.raise()
    }

    /** Another phone screen is up over Home. */
    fun covered(): Boolean = PhoneNavigator.active || PhoneContainer.isOpen || PhonePerson.isOpen || PhoneSearch.isOpen || PhoneLibrary.isOpen ||
        PhoneList.isOpen || PhoneSettings.isOpen || PhoneInsights.isOpen || PhoneDownloads.isOpen || PhoneLiveTv.isOpen

    fun bringBarToFront() { menu?.bringBarToFront() }

    fun hide() { menu?.hide(); menu?.hideBar() }

    /** Back closes an open menu first. */
    fun handleBack(): Boolean {
        val m = menu ?: return false
        if (!m.isOpen) return false
        m.hide()
        return true
    }

    private fun onAction(id: String) {
        val activity = activityRef ?: return
        when {
            id == "bar:menu" -> try { menu?.show(spec(activity)) } catch (e: Exception) { SpLog.swallowed(e) }
            id == "close" -> menu?.hide()
            id.startsWith("item:") -> {
                menu?.hide()
                val title = id.removePrefix("item:").substringAfter('|')
                PhoneFade.run(activity, false) { NativeBoot.phoneMenuOpen(activity, title) }
            }
        }
    }

    private fun shape(name: String, color: Int): JSONObject =
        JSONObject().put("d", JSONArray(ICONS[name] ?: emptyList<String>())).put("c", color).put("sw", 2).put("vb", 24)

    private const val WHITE80 = 0xCCFFFFFF.toInt()
    private const val ZINC900 = 0xFF18181B.toInt()
    private const val WHITE40 = 0x66FFFFFF
    private const val AMBER = 0xFFFBBF24.toInt()

    /** The rows the old page scanned off its own menu, in the same order. */
    fun spec(activity: Activity): JSONObject {
        val context = activity.applicationContext
        val s = Strings.forLocale(context, AppPrefs(context).get(NativeUserData.dataPrefix() + "discoverUiLocale") ?: "en")
        val rows = JSONArray()
        var n = 0
        fun item(title: String, icon: String, isActive: Boolean, extra: List<JSONObject> = emptyList(), av: String = "", initial: String = ""): JSONObject {
            val o = JSONObject().put("t", "item").put("k", "${n++}|$title").put("l", title).put("a", isActive).put("badge", "").put("av", av).put("in", initial)
            val sh = JSONArray()
            if (av.isEmpty() && initial.isEmpty()) sh.put(shape(icon, if (isActive) ZINC900 else WHITE80))
            extra.forEach { sh.put(it) }
            o.put("sh", sh)
            rows.put(o)
            return o
        }
        for (title in NativeChrome.phoneTitles()) {
            val (label, icon) = when (title) {
                "Home" -> s.t("mediaPlayerPage.navHome") to "Home"
                "Watchlist" -> s.t("mediaPlayerPage.navWatchlist") to "Bookmark"
                "Insights" -> s.t("mediaPlayerPage.navInsights") to "BarChart3"
                "Live TV" -> s.t("mediaPlayerPage.navLiveTv") to "Radio"
                "Downloads" -> s.t("mediaPlayerPage.navDownloads") to "Download"
                "History" -> s.t("mediaPlayerPage.navHistory") to "History"
                else -> s.t("mediaPlayerPage.navSearch") to "Search"
            }
            item(label, icon, active == title).put("k", "${n - 1}|$title")
        }
        val libs = NativeChrome.phoneLibs()
        if (libs.isNotEmpty()) rows.put(JSONObject().put("t", "label").put("l", s.t("mediaPlayerPage.navLibraries")))
        for (lib in libs) {
            val icon = when (lib.type) { "show" -> "TvMinimal"; "artist" -> "Music"; "photo" -> "Image"; else -> "Clapperboard" }
            item(lib.title, icon, active == lib.title)
        }
        if (NativeChrome.phonePlaylists()) item(s.t("mediaPlayerPage.playlists"), "ListMusic", active == "Playlists").put("k", "${n - 1}|Playlists")
        rows.put(JSONObject().put("t", "rule"))
        item(s.t("mediaPlayerPage.navSettings"), "Settings", active == "Settings").put("k", "${n - 1}|Settings")
        val thumb = NativeChrome.phoneThumb()
        val initial = NativeChrome.phoneInitial().ifEmpty { "?" }
        item(s.t("mediaPlayerPage.switchUser"), "ChevronRight", false, listOf(shape("ChevronRight", WHITE40)), thumb, if (thumb.isEmpty()) initial else "").put("k", "${n - 1}|Switch User")
        return JSONObject().put("accent", NativeTheme.spaced(NativeTheme.accent)).put("rows", rows)
    }
}
