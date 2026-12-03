package com.servermanagerportal.mediaplayer.data

import org.json.JSONArray
import org.json.JSONObject

/**
 * Where the server list lives. [write] stores `{servers, enabledIds}` and the primary server under the keys the JS
 * mirrors (`plexClient.plexServers`, `plexClient.plexServer`), exactly as `writeServerList` does.
 */
class ServerStore(private val store: KeyValueWriter) {
    fun write(servers: List<PlexServer>, enabledIds: List<String>) {
        fun json(s: PlexServer) = JSONObject().put("id", s.id).put("name", s.name).put("uri", s.uri).put("accessToken", s.accessToken)
            .also { if (s.local != null) it.put("local", s.local) }
        store.put(MirroredPlexState.KEY_SERVERS, JSONObject().put("servers", JSONArray(servers.map { json(it) })).put("enabledIds", JSONArray(enabledIds)).toString())
        val primary = servers.firstOrNull { enabledIds.isEmpty() || it.id in enabledIds } ?: servers.firstOrNull()
        if (primary == null) store.remove(MirroredPlexState.KEY_SERVER) else store.put(MirroredPlexState.KEY_SERVER, json(primary).toString())
    }
}

/**
 * `handleAuth` of plexDirect.ts: sign in with a Plex PIN, pick a Plex Home profile (with its PIN), tell whether the
 * session still works, and sign out. Writes the same keys the JS does, so a sign-in made here is read by either side.
 * Not used while the WebView owns those writes; it is the native replacement for the day it goes.
 */
class PlexAuthService(
    private val store: KeyValueWriter,
    private val transport: PlexTransport,
    private val poster: PlexPoster,
    /** `selectPlexServer`: find and save the servers for [token]; throws when none answers. */
    private val selectServer: (token: String) -> Unit,
    private val now: () -> Long = { System.currentTimeMillis() },
) {
    companion object {
        const val KEY_SESSION = MirroredPlexState.KEY_SESSION_TOKEN
        const val KEY_OWNER = MirroredPlexState.KEY_OWNER_TOKEN
        const val KEY_HOME_USER = MirroredPlexState.KEY_HOME_USER
        const val KEY_AUTO_SIGN_IN = "plexClient.plexHomeAutoSignIn"
        private const val HOME_USERS_TTL_MS = 2 * 60 * 1000L

        /** `extractSwitchToken`: the token in a profile switch reply, JSON or XML. */
        fun extractSwitchToken(raw: String): String {
            val parsed = try { JSONObject(raw) } catch (_: Exception) { null }
            if (parsed != null) {
                val user = parsed.opt("user") as? JSONObject
                val upper = parsed.opt("User") as? JSONObject
                return Js.str(Js.first(parsed.opt("authToken"), parsed.opt("authenticationToken"), user?.opt("authToken"), user?.opt("authenticationToken"),
                    upper?.opt("authToken"), upper?.opt("authenticationToken"))).trim()
            }
            return Regex("\\b(?:authenticationToken|authToken)=\"([^\"]+)\"", RegexOption.IGNORE_CASE).find(raw)?.groupValues?.get(1) ?: ""
        }
    }

    private val state = MirroredPlexState(store)
    private val accounts = AccountService(state, transport, ::sessionToken, ::owner, ::homeUserId)
    private val servers = ServerStore(store)
    private fun fail(message: String): Nothing = throw PlexHttpException(0, message)
    private fun text(key: String) = store.get(key)?.trim().orEmpty()
    private fun write(key: String, value: String) { if (value.isNotEmpty()) store.put(key, value) else store.remove(key) }

    private fun sessionToken() = text(KEY_SESSION)
    private fun owner() = text(KEY_OWNER).ifEmpty { sessionToken() }
    private fun homeUserId() = text(KEY_HOME_USER)

    private class Cached(val token: String, val at: Long, val users: List<HomeUser>)
    private var homeUsersCache: Cached? = null

    private fun homeUsersCached(token: String, fresh: Boolean = false): List<HomeUser> {
        homeUsersCache?.let { if (!fresh && it.token == token && now() - it.at < HOME_USERS_TTL_MS) return it.users }
        val users = accounts.homeUsers(token)
        if (users.isNotEmpty()) homeUsersCache = Cached(token, now(), users)
        return users
    }

    private fun sameUser(user: HomeUser, id: String) = id.trim().let { it.isNotEmpty() && (user.id == it || user.uuid == it) }

    private fun plexTv(path: String, token: String?): JSONObject? {
        val url = ItemService.withPlexQuery("https://plex.tv$path", token.orEmpty(), state.clientId())
        val body = transport.get(url, PlexHeaders.build(state.clientId(), token), 15000) ?: return null
        return try { JSONObject(body) } catch (_: Exception) { null }
    }

    /** `POST /auth/plex/login`: asks plex.tv for a code the person types at plex.tv/link (short) or follows (long). */
    fun login(body: JSONObject): JSONObject {
        val wantLinkCode = body.opt("linkCode") == true || body.opt("strong") == false
        val path = if (wantLinkCode) "/api/v2/pins" else "/api/v2/pins?strong=true"
        val url = ItemService.withPlexQuery("https://plex.tv$path", "", state.clientId())
        val reply = poster.post(url, PlexHeaders.build(state.clientId(), null), 15000)?.let { try { JSONObject(it) } catch (_: Exception) { null } }
        val code = Js.str(reply?.opt("code")).trim().uppercase()
        if (wantLinkCode && code.length > 6) fail("Plex returned a code that plex.tv/link will not accept. Try again.")
        return JSONObject().put("id", reply?.opt("id") ?: JSONObject.NULL).put("code", code).put("oauthState", "direct")
            .put("clientIdentifier", state.clientId()).put("linkCode", wantLinkCode)
    }

    private fun publicUsers(users: List<HomeUser>) = JSONArray(users.map { it.toJson() })

    /** `POST /auth/plex/callback`: has the code been entered yet? Once it has, the token is saved and the servers found. */
    fun callback(body: JSONObject): JSONObject {
        val pinId = Js.str(body.opt("pinId"))
        val data = try {
            plexTv("/api/v2/pins/${AccountService.encodeComponent(pinId)}", null)
        } catch (e: PlexHttpException) {
            // plex.tv answers 404 until the code is entered, and again if a poll races the link.
            if (e.status == 404 || Regex("not found|expired", RegexOption.IGNORE_CASE).containsMatchIn(e.message.orEmpty())) return JSONObject().put("pending", true)
            throw e
        }
        val token = Js.str(data?.opt("authToken")).trim()
        if (token.isEmpty()) return JSONObject().put("pending", true)
        write(KEY_SESSION, token)
        write(KEY_OWNER, token)
        val users = try { homeUsersCached(token, fresh = true) } catch (_: Exception) { emptyList() }
        if (users.size > 1) {
            return JSONObject().put("needsHomeSelect", true).put("users", publicUsers(users)).put("homeSelectToken", "direct")
                .put("rememberUserId", homeUserId().ifEmpty { null } ?: JSONObject.NULL)
        }
        users.firstOrNull()?.let { write(KEY_HOME_USER, it.id) }
        try { selectServer(token) } catch (e: Exception) {
            write(KEY_SESSION, ""); write(KEY_OWNER, "")
            throw e
        }
        return JSONObject().put("sessionToken", token)
    }

    /** `GET /auth/session`: is the saved sign-in still good (offline with a saved server counts as good). */
    fun sessionStatus(): JSONObject {
        val token = sessionToken()
        if (token.isEmpty()) return JSONObject().put("authenticated", false)
        return try {
            val user = plexTv("/api/v2/user", token)
            if (state.primaryServer() == null) selectServer(token)
            JSONObject().put("authenticated", true).put("username", Js.str(Js.first(user?.opt("username"), user?.opt("title"), user?.opt("friendlyName"))))
        } catch (_: Exception) {
            if (state.primaryServer() != null) JSONObject().put("authenticated", true).put("username", "") else JSONObject().put("authenticated", false)
        }
    }

    /** `/auth/logout`: forget the servers and every token. */
    fun logout(): JSONObject {
        servers.write(emptyList(), emptyList())
        write(KEY_SESSION, ""); write(KEY_OWNER, ""); write(KEY_HOME_USER, "")
        homeUsersCache = null
        return JSONObject().put("ok", true)
    }

    /** `GET /auth/plex/home-profiles`: the profiles for the picker, and which one to start on. */
    fun homeProfiles(): JSONObject {
        val owner = owner()
        if (owner.isEmpty()) return JSONObject().put("available", false).put("users", JSONArray()).put("currentUserId", JSONObject.NULL)
        if (text(KEY_OWNER).isEmpty()) write(KEY_OWNER, owner)
        val users = try { homeUsersCached(owner, fresh = true) } catch (_: Exception) { emptyList() }
        val current = homeUserId().ifEmpty { users.firstOrNull { it.admin }?.id.orEmpty() }
        return JSONObject().put("available", users.size > 1).put("users", publicUsers(users))
            .put("currentUserId", current.ifEmpty { null } ?: JSONObject.NULL)
            .put("rememberUserId", if (text(KEY_AUTO_SIGN_IN) == "1") (current.ifEmpty { null } ?: JSONObject.NULL) else JSONObject.NULL)
    }

    /** `POST /auth/plex/home-profiles/switch`: sign in as another Home profile, with its PIN when it has one. */
    fun switchProfile(body: JSONObject): JSONObject {
        val userId = Js.str(body.opt("userId")).trim()
        if (userId.isEmpty()) fail("Select a Plex Home profile.")
        return JSONObject().put("sessionToken", switchHomeProfile(userId, body.opt("pin"))).put("ok", true)
    }

    private fun switchHomeProfile(userId: String, pinRaw: Any?): String {
        val owner = owner()
        if (owner.isEmpty()) fail("Sign in with Plex again to switch profiles.")
        val target = homeUsersCached(owner).firstOrNull { sameUser(it, userId) }
            ?: homeUsersCached(owner, fresh = true).firstOrNull { sameUser(it, userId) }
            ?: fail("That Plex Home profile is no longer available.")
        fun apply(authToken: String): String {
            try { selectServer(authToken) } catch (_: Exception) {
                // Cold first login: discovery can miss every connection before they warm up. The PIN was right, so try again.
                selectServer(authToken)
            }
            write(KEY_HOME_USER, target.id)
            write(KEY_SESSION, authToken)
            return authToken
        }
        val pin = Js.str(pinRaw).trim()
        if (sameUser(target, homeUserId()) && sessionToken().isNotEmpty() && pin.isEmpty()) {
            if (target.admin && sessionToken() == owner) return apply(owner)
        }
        if (target.admin && !target.protected) return apply(owner)
        val qs = if (pin.isNotEmpty()) "?pin=${AccountService.encodeComponent(pin)}" else ""
        val urls = LinkedHashSet<String>().apply {
            if (target.uuid.isNotEmpty()) add("https://plex.tv/api/v2/home/users/${AccountService.encodeComponent(target.uuid)}/switch")
            add("https://plex.tv/api/home/users/${AccountService.encodeComponent(target.id)}/switch")
            if (target.uuid.isNotEmpty() && target.uuid != target.id) add("https://plex.tv/api/v2/home/users/${AccountService.encodeComponent(target.id)}/switch")
        }
        var pinRejected = false
        for (base in urls) {
            val raw = try {
                poster.post("$base$qs", PlexHeaders.build(state.clientId(), owner), 15000).orEmpty()
            } catch (e: PlexHttpException) {
                if (e.status == 401 || e.status == 403) pinRejected = true
                continue
            }
            val authToken = extractSwitchToken(raw)
            if (authToken.isNotEmpty()) return apply(authToken)
        }
        if (pinRejected && pin.isNotEmpty()) fail("Incorrect PIN. Try again.")
        fail(if (pinRejected || target.protected) "Enter the PIN for this profile." else "Could not switch to that Plex Home profile.")
    }
}

/**
 * `POST /servers` of plexDirect.ts: choose which saved servers are on. Unknown ids are dropped, an empty list means all
 * of them, and the primary server key follows the first enabled one. Answers like `GET /servers`. Not routed while the
 * WebView owns these keys; [onChanged] is where the caller empties its caches (the JS clears its GET cache here).
 */
class ServerSelection(private val store: KeyValueWriter, private val onChanged: () -> Unit = {}) {
    fun save(body: JSONObject): JSONObject {
        val state = MirroredPlexState(store)
        val saved = state.allServers()
        val ids = (body.optJSONArray("enabledIds")?.let { a -> (0 until a.length()).map { Js.str(a.opt(it)) } } ?: emptyList())
            .filter { id -> saved.any { it.id == id } }
        onChanged()
        ServerStore(store).write(saved, ids)
        return AccountService(state, { _, _, _ -> null }, { "" }, { "" }, { "" }).servers()
    }
}
