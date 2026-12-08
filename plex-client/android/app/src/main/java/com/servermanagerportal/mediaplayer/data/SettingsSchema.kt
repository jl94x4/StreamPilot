package com.servermanagerportal.mediaplayer.data

import org.json.JSONArray
import org.json.JSONObject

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
        fun input(label: String, value: String, placeholder: String) {
            val key = key("input", label)
            out.put(JSONObject().put("k", "input").put("t", label).put("v", value).put("d", placeholder)
                .put("keys", JSONArray().put(key)).put("labels", JSONArray().put(label)).put("dis", JSONArray().put(false)))
        }
    }

    private fun str(key: String, fallback: String) = settings.optString(key, fallback).ifEmpty { fallback }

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
}
