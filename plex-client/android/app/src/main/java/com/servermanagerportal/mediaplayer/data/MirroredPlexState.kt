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

    override fun get(key: String): String? {
        val v = prefs.getString(key, null) ?: return null
        if (!v.startsWith(SecretBox.PREFIX)) {
            // saved before secrets were kept encrypted: sealed now, on first read
            if (sensitive(key) && v.isNotEmpty()) SecretBox.seal(v)?.let { prefs.edit().putString(key, it).apply() }
            return v
        }
        return SecretBox.open(v)
    }

    override fun put(key: String, value: String) {
        val stored = if (sensitive(key) && value.isNotEmpty()) SecretBox.seal(value) ?: value else value
        prefs.edit().putString(key, stored).apply()
    }

    override fun remove(key: String) { prefs.edit().remove(key).apply() }

    companion object {
        /** Sign-in tokens, the server list (it holds each server's access token) and the paired devices' keys. */
        fun sensitive(key: String): Boolean =
            key == "plexClient.plexServers" || key == "plexClient.plexServer" || key.contains("oken") || key.contains("ecret") || key.endsWith(":peers")
    }
}

/** Keeps a value encrypted with an Android Keystore key (AES-GCM) that never leaves the secure hardware or the system's key service. */
internal object SecretBox {
    const val PREFIX = "enc1:"
    private const val ALIAS = "streampilot.prefs.v1"

    private fun key(): javax.crypto.SecretKey? = try {
        val ks = java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? javax.crypto.SecretKey) ?: javax.crypto.KeyGenerator.getInstance("AES", "AndroidKeyStore").run {
            init(android.security.keystore.KeyGenParameterSpec.Builder(ALIAS, android.security.keystore.KeyProperties.PURPOSE_ENCRYPT or android.security.keystore.KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(android.security.keystore.KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(android.security.keystore.KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build())
            generateKey()
        }
    } catch (_: Exception) { null }

    /** Null when the Keystore is not usable: the caller then keeps the plain value (never loses a sign-in). */
    fun seal(plain: String): String? = try {
        val c = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding").apply { init(javax.crypto.Cipher.ENCRYPT_MODE, key() ?: return null) }
        PREFIX + android.util.Base64.encodeToString(c.iv + c.doFinal(plain.toByteArray(Charsets.UTF_8)), android.util.Base64.NO_WRAP)
    } catch (_: Exception) { null }

    /** Null when it cannot be read (the key is gone): the person signs in again. */
    fun open(sealed: String): String? = try {
        val all = android.util.Base64.decode(sealed.removePrefix(PREFIX), android.util.Base64.NO_WRAP)
        val c = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding").apply { init(javax.crypto.Cipher.DECRYPT_MODE, key() ?: return null, javax.crypto.spec.GCMParameterSpec(128, all.copyOfRange(0, 12))) }
        String(c.doFinal(all, 12, all.size - 12), Charsets.UTF_8)
    } catch (_: Exception) { null }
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
