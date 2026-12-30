package com.servermanagerportal.mediaplayer.data

import org.json.JSONObject

/**
 * The user's settings as the native side sees them: the two WebView stores, exported to Capacitor Preferences by
 * `userDataExport.ts` as `smp.export.v1.<key>` ([UserDataManifest.exportKey]). Read-only while the WebView exists
 * (JS owns the writes); after it goes native code writes the same keys.
 */
class NativeSettings(private val store: KeyValueStore, private val prefix: String = NativeUserData.dataPrefix()) {
    companion object {
        const val PLAYER_KEY = "portal-media-player-settings"
        const val DIRECT_KEY = "plexClient.directSettings"
        const val POSTER_SIZE_KEY = "discoveryGridSize.v2"
        const val POSTER_SIZE_PHONE_KEY = "discoveryGridSize.phone.v3"
        const val DEFAULT_POSTER_SIZE = 9.5
        /** A TV library's Browse grid: six posters across, as big as the Home rows' (Plex's own library screen). */
        const val LIBRARY_POSTER_SIZE = 12.0
        /** Settings > Library pages > Library grid (TV Browse): Large is six across, Medium eight (the default), Compact ten (at the menu closed; an open menu takes a column or so). */
        fun libraryGridSize(player: org.json.JSONObject?): Double = when (player?.optString("libraryGrid")) { "large" -> LIBRARY_POSTER_SIZE; "compact" -> 7.5; else -> 9.5 }
        /** Names and captions under Browse posters: 0 shown, 1 hidden, 2 only on the focused poster. */
        fun libraryTitlesMode(player: org.json.JSONObject?): Int = when (player?.optString("libraryTitles")) { "hidden" -> 1; "focus" -> 2; else -> 0 }
        const val DEFAULT_POSTER_SIZE_PHONE = 8.25

        /** `parsePosterGridValue` (portalLayout.ts) for a stored string: a number clamps to 4.5-18 in 0.25 steps, the old names map to 5 / 7 / 9.5 / 13, anything else is the default. */
        fun parsePosterSize(raw: String?): Double {
            val t = raw?.trim().orEmpty()
            when (t) { "small" -> return 5.0; "medium" -> return 7.0; "large" -> return 9.5; "xlarge" -> return 13.0 }
            val n = if (t.isEmpty()) null else t.toDoubleOrNull()?.takeIf { it.isFinite() }
            if (n == null) return DEFAULT_POSTER_SIZE
            val stepped = Math.round(n / 0.25) * 0.25
            return Math.round(Math.min(18.0, Math.max(4.5, stepped)) * 100) / 100.0
        }
    }

    private fun blob(key: String): JSONObject? {
        val text = store.get(prefix + key) ?: return null
        if (text.isEmpty()) return null
        return try { JSONObject(text) } catch (_: Exception) { null }
    }

    /** True once the exporter has completed a pass: before that, "no value" means "not exported yet", not "default". */
    fun exported(): Boolean =
        !store.get(if (prefix == UserDataImporter.NATIVE_PREFIX) UserDataImporter.IMPORTED_KEY else UserDataManifest.EXPORT_DONE_KEY).isNullOrEmpty()

    /** The poster size slider (Discover / Library grids): the exported value, else the default (the phone has its own key and default). */
    fun posterSize(phone: Boolean = false): Double {
        val raw = store.get(prefix + (if (phone) POSTER_SIZE_PHONE_KEY else POSTER_SIZE_KEY))
        return if (raw.isNullOrEmpty()) (if (phone) DEFAULT_POSTER_SIZE_PHONE else DEFAULT_POSTER_SIZE) else parsePosterSize(raw)
    }

    /** `readPlayerSettings()`: the normalised player settings (the defaults when nothing is stored or it cannot be read). */
    fun player(): JSONObject = blob(PLAYER_KEY)?.let { PlayerSettingsModel.normalize(it) } ?: PlayerSettingsModel.defaults()

    /** `readHeroConfig()` of plexDirect.ts: the Home billboard's source and two switches (unreadable or unknown values read as the defaults). */
    fun heroConfig(): JSONObject {
        val parsed = blob(PlayerMemory.HERO_CONFIG)
        val mode = Js.str(parsed?.opt("mode")).let { if (it in PlayerMemory.HERO_MODES) it else "trending_week" }
        return JSONObject().put("mode", mode).put("seasonalInWindowOnly", parsed?.opt("seasonalInWindowOnly") == true)
            .put("continueWatchingSeasonPoster", parsed?.opt("continueWatchingSeasonPoster") == true)
    }

    /**
     * `writeHeroConfig(body)` of plexDirect.ts: the mode is kept when the body names an unknown one, the two switches are
     * true only when the body says `true`. Returns the answer (`saved: true`) and, under `_writes`, the one key the web
     * layer stores (the exported copy this class reads follows its next export).
     */
    fun writeHeroConfig(body: JSONObject): JSONObject {
        val current = heroConfig()
        val asked = Js.str(body.opt("mode"))
        val next = JSONObject().put("mode", if (asked in PlayerMemory.HERO_MODES) asked else current.getString("mode"))
            .put("seasonalInWindowOnly", body.opt("seasonalInWindowOnly") == true)
            .put("continueWatchingSeasonPoster", body.opt("continueWatchingSeasonPoster") == true)
        return JSONObject(next.toString()).put("saved", true)
            .put("_writes", JSONObject().put(PlayerMemory.HERO_CONFIG, next.toString()))
    }

    /** `readTmdbApiKey` (the stored part): the person's own TMDB key; empty when unset or only the masked placeholder. */
    fun tmdbApiKey(): String = (store.get(prefix + PlayerMemory.TMDB_API_KEY) ?: "").trim().let { if (it == "********") "" else it }
        .ifEmpty { com.servermanagerportal.mediaplayer.BuildConfig.TMDB_FALLBACK_KEY }

    /** `readSettings()` of plexDirect.ts: the defaults overlaid with the direct-playback store. */
    fun direct(): JSONObject = PlayerSettingsModel.defaults().also { d -> blob(DIRECT_KEY)?.let { o -> o.keys().forEach { k -> d.put(k, o.get(k)) } } }

    private val fromPlayerSettings = listOf("burnSubtitles", "audioBoost", "audioPassthrough", "boostDialog", "normalizeLoudness")

    /**
     * What `/play` reads: [direct] (quality, language, subtitle mode), with burn-in, audio boost, passthrough, dialog
     * boost and loudness taken from the player settings, as the JS `/play` reads them.
     */
    fun forPlay(): JSONObject = direct().also { m ->
        val stored = blob(PLAYER_KEY) ?: return@also
        fromPlayerSettings.forEach { k -> if (stored.has(k)) m.put(k, stored.get(k)) }
    }
}
