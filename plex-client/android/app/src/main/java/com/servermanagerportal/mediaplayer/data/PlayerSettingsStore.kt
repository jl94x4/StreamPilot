package com.servermanagerportal.mediaplayer.data

import org.json.JSONObject

/**
 * `readPlayerSettings` / `writePlayerSettings` of playerSettings.ts on a native store: values are normalised on the way
 * in, a stored copy from before the one-time Continue Watching switch is saved back once it is read, and a stored value
 * that cannot be read gives the defaults. [onChanged] stands in for the `PLAYER_SETTINGS_EVENT` the JS fires.
 * Unused while the WebView owns the settings; it is the native replacement for the day it goes.
 */
class PlayerSettingsStore(
    private val store: KeyValueWriter,
    private val prefix: String = UserDataImporter.NATIVE_PREFIX,
    private val onChanged: () -> Unit = {},
) {
    private val key = prefix + NativeSettings.PLAYER_KEY

    fun read(): JSONObject {
        val raw = store.get(key)
        if (raw.isNullOrEmpty()) return PlayerSettingsModel.defaults()
        return try {
            val parsed = JSONObject(raw)
            val settings = PlayerSettingsModel.normalize(parsed)
            val v = parsed.opt("continueWatchingSortVersion")
            if (!(v is Number && v.toDouble() == settings.getDouble("continueWatchingSortVersion"))) {
                store.put(key, settings.toString())
            }
            settings
        } catch (_: Exception) { PlayerSettingsModel.defaults() }
    }

    fun write(settings: JSONObject) {
        store.put(key, PlayerSettingsModel.normalize(settings).toString())
        onChanged()
    }

    /** Change some settings and keep the rest: read, overlay [patch], write. */
    fun update(patch: JSONObject): JSONObject {
        val next = read().also { s -> patch.keys().forEach { k -> s.put(k, patch.get(k)) } }
        write(next)
        return read()
    }
}

/**
 * The direct-playback store (`plexClient.directSettings`) of plexDirect.ts: `GET /settings` is the defaults overlaid with
 * what is stored (no normalising, as in the JS), `PUT /settings` overlays the body on that and stores the whole result.
 * Unused while the WebView owns the key; it is the native replacement for the day it goes.
 */
class DirectSettingsStore(
    private val store: KeyValueWriter,
    private val prefix: String = UserDataImporter.NATIVE_PREFIX,
) {
    private val key = prefix + NativeSettings.DIRECT_KEY

    fun read(): JSONObject {
        val out = PlayerSettingsModel.defaults()
        val raw = store.get(key)
        if (raw.isNullOrEmpty()) return out
        return try {
            val parsed = JSONObject(raw)
            parsed.keys().forEach { k -> out.put(k, parsed.get(k)) }
            out
        } catch (_: Exception) { PlayerSettingsModel.defaults() }
    }

    fun update(body: JSONObject?): JSONObject {
        val next = read()
        body?.keys()?.forEach { k -> next.put(k, body.get(k)) }
        store.put(key, next.toString())
        return next
    }
}
