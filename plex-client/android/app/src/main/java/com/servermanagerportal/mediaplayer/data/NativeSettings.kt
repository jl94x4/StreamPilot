package com.servermanagerportal.mediaplayer.data

import org.json.JSONObject

/**
 * The user's settings as the native side sees them: the two WebView stores, exported to Capacitor Preferences by
 * `userDataExport.ts` as `smp.export.v1.<key>` ([UserDataManifest.exportKey]). Read-only while the WebView exists
 * (JS owns the writes); after it goes native code writes the same keys.
 */
class NativeSettings(private val store: KeyValueStore) {
    companion object {
        const val PLAYER_KEY = "portal-media-player-settings"
        const val DIRECT_KEY = "plexClient.directSettings"
    }

    private fun blob(key: String): JSONObject? {
        val text = store.get(UserDataManifest.exportKey(key)) ?: return null
        if (text.isEmpty()) return null
        return try { JSONObject(text) } catch (_: Exception) { null }
    }

    /** True once the exporter has completed a pass: before that, "no value" means "not exported yet", not "default". */
    fun exported(): Boolean = !store.get(UserDataManifest.EXPORT_DONE_KEY).isNullOrEmpty()

    /** `readPlayerSettings()`: the normalised player settings (the defaults when nothing is stored or it cannot be read). */
    fun player(): JSONObject = blob(PLAYER_KEY)?.let { PlayerSettingsModel.normalize(it) } ?: PlayerSettingsModel.defaults()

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
