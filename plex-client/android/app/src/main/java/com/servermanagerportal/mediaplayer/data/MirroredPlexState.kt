package com.servermanagerportal.mediaplayer.data

import android.content.Context
import org.json.JSONObject

/** Read-only string store. In the app it is the `CapacitorStorage` SharedPreferences file (see [AppPrefs]). */
fun interface KeyValueStore {
    fun get(key: String): String?
}

/** A [KeyValueStore] native code may also write (after the WebView is gone, or for its own import bookkeeping). */
interface KeyValueWriter : KeyValueStore {
    fun put(key: String, value: String)
    fun remove(key: String)
}

/**
 * The app's key-value store: the `CapacitorStorage` SharedPreferences file. The file keeps the name the WebView app gave
 * it, so sign-in and the imported settings on upgraded devices are read where they already are.
 */
class AppPrefs(context: Context) : KeyValueWriter {
    private val prefs = context.applicationContext.getSharedPreferences("CapacitorStorage", Context.MODE_PRIVATE)
    override fun get(key: String): String? = prefs.getString(key, null)
    override fun put(key: String, value: String) { prefs.edit().putString(key, value).apply() }
    override fun remove(key: String) { prefs.edit().remove(key).apply() }
}

/**
 * The [PlexState] for the transition: the server list, client id and tokens the JS client mirrors to Capacitor
 * Preferences (`authPersistence.ts`, `AUTH_KEYS`). **Read-only**: the JS owns every write while the WebView exists,
 * because on boot its localStorage copy wins over the mirror. Once the WebView is gone native code writes the same
 * keys to the same file, so sign-in needs no migration.
 */
class MirroredPlexState(private val store: KeyValueStore) : PlexState {
    companion object {
        const val KEY_SERVERS = "plexClient.plexServers"
        const val KEY_SERVER = "plexClient.plexServer"
        const val KEY_CLIENT_ID = "plexClient.plexClientId"
        const val KEY_SESSION_TOKEN = "plexClient.sessionToken"
        const val KEY_OWNER_TOKEN = "plexClient.plexOwnerToken"
        const val KEY_AUTH_MODE = "plexClient.authMode"
        const val KEY_HOME_USER = "plexClient.plexHomeUserId"
        const val KEY_PORTAL = "plexClient.portalBaseUrl"

        /** What the JS `clientId()` returns when storage cannot be read. */
        const val FALLBACK_CLIENT_ID = "streampilot-android"
    }

    private fun text(key: String) = store.get(key)?.trim().orEmpty()

    /** `clientId()`: the stored id (never generated here: the JS creates it on first run and mirrors it). */
    override fun clientId(): String = text(KEY_CLIENT_ID).ifEmpty { FALLBACK_CLIENT_ID }

    private class Saved(val servers: List<PlexServer>, val enabledIds: List<String>)

    private fun server(o: JSONObject?, defaults: Boolean = false): PlexServer? {
        o ?: return null
        val uri = Js.str(o.opt("uri"))
        val token = Js.str(o.opt("accessToken"))
        if (uri.isEmpty() || token.isEmpty()) return null
        val id = Js.str(o.opt("id")).ifEmpty { if (defaults) "default" else return null }
        val name = if (defaults) Js.str(o.opt("name")).ifEmpty { "Plex" } else Js.str(o.opt("name"))
        val local = if (o.has("local") && !o.isNull("local")) o.optBoolean("local") else null
        return PlexServer(id, name, uri, token, local)
    }

    /** `readLegacyServer()`: the single-server key older installs wrote. */
    private fun legacy(): PlexServer? = try {
        server(store.get(KEY_SERVER)?.takeIf { it.isNotEmpty() }?.let { JSONObject(it) }, defaults = true)
    } catch (_: Exception) { null }

    /** `readServerList()`: the saved list (entries need id, uri and token), else the legacy single server. */
    private fun saved(): Saved {
        try {
            val raw = store.get(KEY_SERVERS)
            if (!raw.isNullOrEmpty()) {
                val parsed = JSONObject(raw)
                val servers = Js.list(parsed.opt("servers")).mapNotNull { server(it) }
                if (servers.isNotEmpty()) {
                    val ids = (parsed.optJSONArray("enabledIds")?.let { a -> (0 until a.length()).map { Js.str(a.opt(it)) } }) ?: emptyList()
                    return Saved(servers, ids)
                }
            }
        } catch (_: Exception) { /* fall back to the legacy key, as the JS does */ }
        return Saved(listOfNotNull(legacy()), emptyList())
    }

    override fun allServers(): List<PlexServer> = saved().servers
    override fun enabledIds(): List<String> = saved().enabledIds
    override fun enabledServers(): List<PlexServer> = saved().let { enabledOf(it.servers, it.enabledIds) }

    /** `readServer()`: the primary server. */
    fun primaryServer(): PlexServer? = enabledServers().firstOrNull() ?: legacy()

    fun sessionToken(): String = text(KEY_SESSION_TOKEN)
    fun ownerToken(): String = text(KEY_OWNER_TOKEN)
    fun authMode(): String = text(KEY_AUTH_MODE)
    fun homeUserId(): String = text(KEY_HOME_USER)
    fun portalUrl(): String = text(KEY_PORTAL).trimEnd('/')
    fun signedIn(): Boolean = enabledServers().isNotEmpty() || sessionToken().isNotEmpty() || ownerToken().isNotEmpty()
}
