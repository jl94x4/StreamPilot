package com.servermanagerportal.mediaplayer.data

import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Callable
import java.util.concurrent.Executors

/** A Plex Home profile, as `normalizeHomeUser` of plexDirect.ts makes it. */
data class HomeUser(
    val id: String, val uuid: String, val title: String, val username: String, val thumb: String?,
    val restricted: Boolean, val admin: Boolean, val protected: Boolean,
) {
    fun toJson(): JSONObject = JSONObject().put("id", id).put("uuid", uuid).put("title", title).put("username", username)
        .put("thumb", thumb ?: JSONObject.NULL).put("restricted", restricted).put("admin", admin).put("protected", protected)
}

/**
 * The account side of plexDirect.ts: who is signed in (`/me`), the Plex Home profile list, which servers are saved and
 * on (`GET /servers`) and whether they answer (`/servers/status`). Reads only: the server list and tokens are written by
 * the JS while the WebView exists. Finding the servers in the first place is [ServerDiscovery].
 */
class AccountService(
    private val state: PlexState,
    private val transport: PlexTransport,
    private val sessionToken: () -> String,
    private val ownerToken: () -> String,
    private val homeUserId: () -> String,
    private val pool: java.util.concurrent.ExecutorService = Executors.newCachedThreadPool { r -> Thread(r).apply { isDaemon = true } },
) {
    companion object {
        private val xmlUser = Regex("<user\\b([^>]*)/?>", RegexOption.IGNORE_CASE)
        private val xmlAttr = Regex("([A-Za-z_:][\\w:.-]*)\\s*=\\s*\"([^\"]*)\"")
        private val truthyText = Regex("^(1|true|yes)$", RegexOption.IGNORE_CASE)

        /** encodeURIComponent. */
        fun encodeComponent(s: String): String {
            val out = StringBuilder()
            for (b in s.toByteArray(Charsets.UTF_8)) {
                val c = (b.toInt() and 0xff).toChar()
                if (c.isLetterOrDigit() && c.code < 128 || c in "-_.!~*'()") out.append(c) else out.append('%').append("%02X".format(b.toInt() and 0xff))
            }
            return out.toString()
        }

        private fun truthy(v: Any?): Boolean = v == true || Js.str(v).trim().let { truthyText.matches(it) }

        fun homeUserThumb(raw: JSONObject): String? {
            var value = Js.str(Js.first(raw.opt("thumb"), raw.opt("avatar"))).trim()
            if (value.startsWith("//")) value = "https:$value"
            if (value.startsWith("/users/")) value = "https://plex.tv$value"
            if (Regex("^https?://", RegexOption.IGNORE_CASE).containsMatchIn(value)) return value
            val uuid = Js.str(raw.opt("uuid")).trim()
            val id = Js.str(Js.first(raw.opt("id"), raw.opt("userID"), raw.opt("userId"))).trim()
            if (uuid.isNotEmpty()) return "https://plex.tv/users/${encodeComponent(uuid)}/avatar?s=150"
            if (id.isNotEmpty()) return "https://plex.tv/users/${encodeComponent(id)}/avatar?s=150"
            return value.ifEmpty { null }
        }

        fun normalizeHomeUser(raw: JSONObject?): HomeUser? {
            raw ?: return null
            // The Plex Home container ({ id, name: "X's home", users: [...] }) is never a profile.
            if (!Js.isNullish(raw.opt("users")) || !Js.isNullish(raw.opt("User"))) return null
            val id = Js.str(Js.first(raw.opt("id"), raw.opt("userID"), raw.opt("userId"), raw.opt("uuid"))).trim()
            if (id.isEmpty()) return null
            val friendly = Js.str(raw.opt("friendlyName")).trim()
            val title = Js.str(raw.opt("title")).trim()
            val username = Js.str(raw.opt("username")).trim()
            return HomeUser(
                id, Js.str(raw.opt("uuid")).trim(), friendly.ifEmpty { title.ifEmpty { username.ifEmpty { "Plex User" } } }, username,
                homeUserThumb(raw), truthy(raw.opt("restricted")), truthy(raw.opt("admin")), truthy(raw.opt("protected")),
            )
        }

        private fun expandCandidate(candidate: Any?): List<JSONObject> {
            if (Js.isNullish(candidate)) return emptyList()
            if (candidate is JSONArray) return (0 until candidate.length()).mapNotNull { candidate.opt(it) as? JSONObject }
            if (candidate !is JSONObject) return emptyList()
            for (k in listOf("user", "User")) {
                val v = candidate.opt(k)
                if (v is JSONArray) return (0 until v.length()).mapNotNull { v.opt(it) as? JSONObject }
                if (v is JSONObject) return listOf(v)
            }
            if (!Js.isNullish(candidate.opt("id")) || !Js.isNullish(candidate.opt("uuid"))) return listOf(candidate)
            return emptyList()
        }

        /** `parseHomeUsers`: an array of users, or an object holding the list under one of several names. */
        fun parseHomeUsers(payload: Any?): List<HomeUser> {
            if (payload is JSONArray) return (0 until payload.length()).mapNotNull { normalizeHomeUser(payload.opt(it) as? JSONObject) }
            if (payload !is JSONObject) return emptyList()
            val container = payload.optJSONObject("MediaContainer")
            val lists = listOf(
                payload.opt("users"), payload.opt("user"), payload.opt("User"),
                container?.opt("User"), container?.opt("user"), container?.opt("users"),
                payload.optJSONObject("mediaContainer")?.opt("User"),
            )
            for (candidate in lists) {
                if (Js.isNullish(candidate)) continue
                val users = expandCandidate(candidate).mapNotNull { normalizeHomeUser(it) }
                if (users.isNotEmpty()) return users
            }
            return emptyList()
        }

        fun parseHomeUsersXml(xml: String): List<HomeUser> = xmlUser.findAll(xml).mapNotNull { m ->
            val attrs = JSONObject()
            xmlAttr.findAll(m.groupValues[1]).forEach { a -> attrs.put(a.groupValues[1], a.groupValues[2]) }
            normalizeHomeUser(attrs)
        }.toList()
    }

    private val tv = "https://plex.tv"

    /** `plexFetch` against plex.tv: JSON when the body is JSON, else the text; null for no content; throws on a non-2xx. */
    private fun plexTv(path: String, token: String, accept: String? = null): Any? {
        val headers = LinkedHashMap(PlexHeaders.build(state.clientId(), token))
        if (accept != null) headers["Accept"] = accept
        val body = transport.get(ItemService.withPlexQuery("$tv$path", token, state.clientId()), headers, 15000) ?: return null
        val t = body.trim()
        return try {
            when {
                t.startsWith("{") -> JSONObject(t)
                t.startsWith("[") -> JSONArray(t)
                else -> body
            }
        } catch (_: Exception) { body }
    }

    /** `fetchHomeUsers`: the v2 list as JSON, then as XML, then the v1 list the same way. */
    fun homeUsers(token: String): List<HomeUser> {
        fun load(path: String, json: Boolean): List<HomeUser> = try {
            when (val data = plexTv(path, token, if (json) null else "application/xml")) {
                null -> emptyList()
                is String -> parseHomeUsersXml(data)
                else -> parseHomeUsers(data)
            }
        } catch (_: Exception) { emptyList() }
        for ((path, json) in listOf("/api/v2/home/users" to true, "/api/v2/home/users" to false, "/api/home/users" to true)) {
            val users = load(path, json)
            if (users.isNotEmpty()) return users
        }
        return load("/api/home/users", false)
    }

    fun me(): JSONObject {
        val token = sessionToken()
        val user = if (token.isNotEmpty()) try { plexTv("/api/v2/user", token) as? JSONObject } catch (_: Exception) { null } else null
        val server = state.enabledServers().firstOrNull()
        val homeId = homeUserId()
        val owner = ownerToken()
        val homeUser = if (homeId.isNotEmpty() && owner.isNotEmpty()) homeUsers(owner).firstOrNull { it.id == homeId || it.uuid == homeId } else null
        val name = Js.str(Js.first(homeUser?.title, user?.opt("friendlyName"), user?.opt("username"), user?.opt("title"), server?.name)).ifEmpty { "Plex" }
        val thumb = Js.first(homeUser?.thumb, user?.opt("thumb"))
        return JSONObject().put("username", name).put("thumb", thumb ?: JSONObject.NULL).put("isAdmin", homeUser?.admin ?: true)
    }

    /** `GET /servers`: every saved server and whether it is switched on. */
    fun servers(): JSONObject {
        val ids = state.enabledIds()
        return JSONObject().put("servers", JSONArray(state.allServers().map {
            JSONObject().put("id", it.id).put("name", it.name).put("enabled", ids.isEmpty() || it.id in ids)
        }))
    }

    /** `probe`: `/identity` answers, once quickly and once more patiently (a sleeping server often answers the second time). */
    fun probe(uri: String, token: String): Boolean = probeOnce(uri, token, 4500) || probeOnce(uri, token, 6000)

    fun probeOnce(uri: String, token: String, timeoutMs: Int): Boolean = try {
        transport.get("${uri.trimEnd('/')}/identity", PlexHeaders.build(state.clientId(), token), timeoutMs)
        true
    } catch (_: Exception) { false }

    /** `GET /servers/status`: every enabled server probed at once. */
    fun serversStatus(): JSONObject {
        val servers = state.enabledServers()
        val jobs = servers.map { s -> pool.submit(Callable { probe(s.uri, s.accessToken ?: "") }) }
        return JSONObject().put("servers", JSONArray(servers.mapIndexed { i, s ->
            JSONObject().put("id", s.id).put("name", s.name).put("online", jobs[i].get())
        }))
    }
}
