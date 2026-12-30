package com.servermanagerportal.mediaplayer

import android.content.Context
import com.servermanagerportal.mediaplayer.data.AppPrefs
import com.servermanagerportal.mediaplayer.data.NativeSettings

/**
 * Settings, Appearance: what the page's `playerAppearance.ts` pushed to the native screens (ring colour and thickness, poster
 * corners, row marker, text size, View more card, accent, tick position, font) and the theme ([NativeTheme]). The saved settings are applied at boot and
 * again after every save; a changed font rebuilds the native screens (they were drawn in the old one).
 */
object NativeAppearance {
    private val rgb = mapOf(
        "gold" to "247 198 0", "orange" to "249 115 22", "red" to "239 68 68", "pink" to "236 72 153", "purple" to "168 85 247",
        "blue" to "59 130 246", "teal" to "20 184 166", "green" to "34 197 94", "white" to "245 245 245",
    )

    /** The font the screens behind Settings were last built with (a font being tried out is not it). */
    private var builtFont = "inter"

    /**
     * [draft] is an unsaved Settings draft shown live (Discard or leaving Settings applies the saved ones again). A font is shown at once in
     * Settings, which redraws its own text; the other screens are rebuilt in it on Save.
     */
    /**
     * The View more card used to default to a blurred copy of a poster from the row (and every saved Settings holds that default).
     * Once, a saved "backdrop" becomes the accent tile; it can still be chosen again in Settings afterwards.
     */
    private fun moveOffBackdrop(context: Context, p: org.json.JSONObject): org.json.JSONObject {
        return try {
            val prefs = AppPrefs(context)
            val flag = com.servermanagerportal.mediaplayer.data.NativeUserData.dataPrefix() + "viewMoreTile.v1"
            if (!prefs.get(flag).isNullOrEmpty()) return p
            prefs.put(flag, "1")
            if (p.optString("viewMoreStyle") != "backdrop") return p
            com.servermanagerportal.mediaplayer.data.PlayerSettingsStore(prefs, com.servermanagerportal.mediaplayer.data.NativeUserData.dataPrefix())
                .update(org.json.JSONObject().put("viewMoreStyle", "tile"))
        } catch (_: Exception) { p }
    }

    fun apply(context: Context, draft: org.json.JSONObject? = null) {
        var p = draft ?: NativeSettings(AppPrefs(context)).player()
        if (draft == null) p = moveOffBackdrop(context, p)
        val accent = p.optString("accentColor", "white").let { if (it in rgb) it else "white" }
        val entry = rgb.getValue(accent)
        val scale = when (p.optString("focusRingWidth", "normal")) { "thin" -> 1.5f; "thick" -> 3.5f; else -> 2f } / 2f
        NativeHomeView.ringColor = if (accent == "white") 0 else entry.split(" ").let { android.graphics.Color.rgb(it[0].toInt(), it[1].toInt(), it[2].toInt()) }
        NativeHomeView.ringScale = scale
        NativeHomeView.radiusDp = com.servermanagerportal.mediaplayer.data.BrowseLayout.cornerUnits(p.optString("posterCorners", "slight")).toFloat()
        com.servermanagerportal.mediaplayer.data.BrowseLayout.radiusUnits = NativeHomeView.radiusDp.toDouble()
        NativeHomeView.rowMarker = p.optString("rowMarker", "play").ifEmpty { "play" }
        NativeHomeView.textScale = when (p.optString("textSize", "medium")) { "small" -> 0.9f; "large" -> 1.15f; else -> 1f }
        NativeHomeView.viewMoreStyle = p.optString("viewMoreStyle", "tile").ifEmpty { "tile" }
        NativeHomeView.plexNav = p.optBoolean("plexNavigation", false)
        NativeHomeView.pageRows = p.optBoolean("plexHomeTransition", true)
        NativePhoneTheme.setAccent(entry)
        NativePhoneTheme.tickPosition = p.optString("watchedTickPosition", "bottom-left").ifEmpty { "bottom-left" }
        NativeMotion.cinematic = p.optBoolean("cinematicIntro", false)
        NativeMotion.flatRatings = p.optBoolean("flatRatings", false)
        NativeMotion.reduce = p.optBoolean("reduceMotion", false)
        NativeNavSound.style = p.optString("navigationSound", "off")
        NativeFonts.setKey(p.optString("appFont", "inter"))
        val fontChanged = draft == null && NativeFonts.key() != builtFont
        if (draft == null) builtFont = NativeFonts.key()
        // The theme waits for Save: the screens read its colours as they are built, so a change rebuilds them.
        NativeTheme.birthday = p.optString("birthdayMonth", "off").toIntOrNull()?.let { mo -> "%02d-%02d".format(mo, p.optString("birthdayDay", "1").toIntOrNull() ?: 1) } ?: ""
        val themeChanged = draft == null && NativeTheme.apply(p.optString("theme", "auto"), p.optString("themeDecorations", "full"))
        val plugin = NativeHomePlugin.instance
        plugin?.applyLookNative()
        NativeChrome.refresh()
        if (fontChanged || themeChanged) plugin?.fontChangedNative(context)
    }
}
