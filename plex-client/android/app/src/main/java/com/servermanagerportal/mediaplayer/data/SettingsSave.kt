package com.servermanagerportal.mediaplayer.data

import org.json.JSONObject
import java.net.URI

/**
 * What the Settings page's Save writes, done natively (`handleSave` of MediaPlayerSettings), same keys as the page under [prefix]:
 * the two address inputs (`persistWtRelayUrl`, `persistPortalUrl`: checked first, an invalid one stops the whole save), the player
 * settings (`writePlayerSettings` plus the direct store `PUT /settings`: the whole normalised settings overlaid on what is there), and
 * the hero config (billboard mode, season switch, Continue Watching poster) when any of its three changed.
 * Unused while the WebView owns the settings; it is the native replacement for the day it goes.
 */
class SettingsSave(private val store: KeyValueWriter, private val prefix: String = UserDataImporter.NATIVE_PREFIX) {
    private val players = PlayerSettingsStore(store, prefix)
    private val direct = DirectSettingsStore(store, prefix)

    /** [ok] false: an address was not valid, nothing was written, and [error] is the page's message for it ([field] is "portal" or "relay"). */
    class Result(val ok: Boolean, val field: String = "", val error: String = "", val settings: JSONObject? = null)

    fun save(draft: SettingsDraft): Result {
        // The relay is checked and written first, then the portal, as the page does; a bad one stops before the settings are written.
        val relay = address(draft.wtRelayUrl, draft.wtRelayDirty)
        if (relay is Addr.Bad) return Result(false, "relay", relay.error)
        if (relay is Addr.Ok) { writeKey(KEY_RELAY, relay.url); draft.wtRelaySaved(relay.url) }
        val portal = address(draft.portalUrl, draft.portalDirty)
        if (portal is Addr.Bad) return Result(false, "portal", portal.error)
        if (portal is Addr.Ok) { writeKey(KEY_PORTAL, portal.url); draft.portalSaved(portal.url) }

        val heroChanged = draft.heroDirty
        var out: JSONObject? = null
        if (draft.dirtyPlayer) {
            out = draft.save()
            players.write(out)
            direct.update(out)
        }
        if (heroChanged) {
            val mode = draft.heroMode.let { if (it in PlayerMemory.HERO_MODES) it else PlayerMemory(store, prefix).heroConfig().getString("mode") }
            store.put(prefix + PlayerMemory.HERO_CONFIG, JSONObject().put("mode", mode).put("seasonalInWindowOnly", draft.heroSeasonalOnly)
                .put("continueWatchingSeasonPoster", draft.cwSeasonPoster).toString())
            draft.setHeroMode(mode)
            draft.heroSaved()
        }
        return Result(true, settings = out)
    }

    /** Write one heart (or any press the page saves at once): the settings go out whole, as `saveLibraryPicks` does. */
    fun saveNow(settings: JSONObject): JSONObject {
        val next = PlayerSettingsModel.normalize(settings)
        players.write(next)
        direct.update(next)
        return next
    }

    private fun writeKey(key: String, url: String) { if (url.isEmpty()) store.remove(prefix + key) else store.put(prefix + key, url) }

    private sealed class Addr { object Skip : Addr(); class Ok(val url: String) : Addr(); class Bad(val error: String) : Addr() }

    private fun address(raw: String, dirty: Boolean): Addr {
        if (!dirty) return Addr.Skip
        if (raw.trim().isEmpty()) return Addr.Ok("")
        return normalize(raw)?.let { Addr.Ok(it) } ?: Addr.Bad(invalid(raw))
    }

    companion object {
        const val KEY_PORTAL = "plexClient.portalBaseUrl"
        const val KEY_RELAY = "plexClient.wtRelayUrl"

        /** `normalizePortalBaseUrl` (config.ts): scheme added when missing, http(s) only, host required, trailing slashes dropped; null when not valid. */
        fun normalize(raw: String): String? {
            var v = raw.trim()
            if (v.isEmpty()) return null
            if (!Regex("^https?://", RegexOption.IGNORE_CASE).containsMatchIn(v)) v = "https://$v"
            val u = try { URI(v) } catch (_: Exception) { return null }
            val scheme = u.scheme?.lowercase() ?: return null
            if (scheme != "http" && scheme != "https") return null
            val host = u.host ?: return null
            if (host.isEmpty()) return null
            val path = (u.rawPath ?: "").trimEnd('/')
            val origin = "$scheme://" + (if (u.port >= 0) "$host:${u.port}" else host)
            return (if (path.isNotEmpty()) origin + path else origin).trimEnd('/')
        }

        /** The page's message (config.ts): a missing scheme is never the problem, so it is the URL or the protocol that is wrong. */
        fun invalid(raw: String): String {
            val v = raw.trim().let { if (!Regex("^https?://", RegexOption.IGNORE_CASE).containsMatchIn(it)) "https://$it" else it }
            val u = try { URI(v) } catch (_: Exception) { return "That does not look like a valid URL" }
            val scheme = u.scheme?.lowercase()
            if (scheme != "http" && scheme != "https") return "Use an http:// or https:// portal address"
            return "Missing hostname"
        }
    }
}
