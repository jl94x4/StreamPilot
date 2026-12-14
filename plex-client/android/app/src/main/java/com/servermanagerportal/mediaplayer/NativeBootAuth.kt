package com.servermanagerportal.mediaplayer

import android.content.Context
import com.servermanagerportal.mediaplayer.data.CapacitorPrefs
import org.json.JSONArray
import org.json.JSONObject

/**
 * The TV sign-in flow (web AuthScreen) run in Kotlin: "Sign in with Plex" -> plex.tv/link code -> wait -> (Plex Home profile pick) -> done.
 * It draws through [NativeAuthView] and calls the same `auth` routes; the key changes they report are stored here (so the native side is
 * signed in at once) and handed to the page with `bootAuthDone` so its own storage follows.
 */
object NativeBootAuth {
    private enum class Stage { CONNECT, PIN, HOME, SETUP }

    @Volatile private var stage = Stage.CONNECT
    @Volatile private var active = false
    @Volatile private var busy = false
    @Volatile private var generation = 0
    @Volatile private var error = ""
    @Volatile private var homeError = ""
    private var pinCode = ""
    private var ctx: Context? = null
    // First-run "Make Home yours": the saved servers, the libraries that can have a Home row, and the hearts chosen so far.
    @Volatile private var setupLoading = true
    @Volatile private var setupSaving = false
    private var setupServers = JSONArray()
    private var setupLibs = JSONArray()
    private var setupPicks = JSONObject()
    private var users = JSONArray()
    private var homeToken = ""
    private val writes = JSONObject()
    private var previous: NativeHomePlugin.Interceptor? = null
    /** Boot with no web page: called when the flow ends (signed in / profile chosen) instead of telling the page. */
    @Volatile private var onDone: (() -> Unit)? = null
    /** The returning-launch "Who's watching?" picker: a pick signs in as that profile (`home-profiles/switch`), no plex.tv step. */
    @Volatile private var pickerOnly = false

    private fun call(context: Context, path: String, body: JSONObject): JSONObject {
        val answer = NativeItemExtras.routes(context).handle(path, "POST", "", body, setOf("all")) ?: throw IllegalStateException("Sign-in is not available")
        val w = answer.optJSONObject("_writes")
        if (w != null) {
            val prefs = CapacitorPrefs(context)
            for (k in w.keys()) {
                val v = if (w.isNull(k)) null else w.optString(k)
                if (v.isNullOrEmpty()) prefs.remove(k) else prefs.put(k, v)
                writes.put(k, if (v == null) JSONObject.NULL else v)
            }
        }
        answer.remove("_writes")
        return answer
    }

    @JvmOverloads fun start(context: Context, done: (() -> Unit)? = null) {
        if (active) { render(); return }
        onDone = done; pickerOnly = false; ctx = context.applicationContext
        active = true
        previous = NativeHomePlugin.interceptor
        NativeHomePlugin.interceptor = NativeHomePlugin.Interceptor { event, _, key ->
            if (event == "authPick") { pick(context.applicationContext, key); true } else false
        }
        reset()
        render()
    }

    /** The first-run setup again, for a launch that was closed halfway through it (the flag is set when it opens and cleared on Continue). */
    fun startSetup(context: Context, done: () -> Unit) {
        if (active) return
        onDone = done; pickerOnly = false; ctx = context.applicationContext
        active = true
        previous = NativeHomePlugin.interceptor
        NativeHomePlugin.interceptor = NativeHomePlugin.Interceptor { event, _, key ->
            if (event == "authPick") { pick(context.applicationContext, key); true } else false
        }
        reset()
        enterSetup(context.applicationContext)
    }

    private fun memory(context: Context) = com.servermanagerportal.mediaplayer.data.PlayerMemory(CapacitorPrefs(context), com.servermanagerportal.mediaplayer.data.NativeUserData.dataPrefix())

    fun setupPending(context: Context): Boolean = try { memory(context).firstRunSetupPending() } catch (_: Exception) { false }

    /** The picker for a returning launch ([users] as `GET /auth/plex/home-profiles` answers them); [done] runs once a profile is chosen or the picker is dismissed. */
    fun startPicker(context: Context, profiles: JSONArray, done: () -> Unit) {
        if (active) return
        onDone = done; pickerOnly = true
        active = true
        previous = NativeHomePlugin.interceptor
        NativeHomePlugin.interceptor = NativeHomePlugin.Interceptor { event, _, key ->
            if (event == "authPick") { pick(context.applicationContext, key); true } else false
        }
        reset()
        users = profiles; stage = Stage.HOME
        render()
    }

    fun stop() {
        if (!active) return
        active = false
        generation++
        NativeHomePlugin.interceptor = previous
        NativeHomePlugin.instance?.showAuthJson(null)
    }

    private fun reset() {
        generation++
        stage = Stage.CONNECT; busy = false; error = ""; homeError = ""; pinCode = ""; users = JSONArray(); homeToken = ""
        for (k in writes.keys().asSequence().toList()) writes.remove(k)
    }

    private fun button(k: String, l: String, p: Boolean = false) = JSONObject().put("k", k).put("l", l).put("p", p)

    private fun render() {
        val o = JSONObject()
        when (stage) {
            Stage.HOME -> {
                val list = JSONArray()
                for (i in 0 until users.length()) {
                    val u = users.getJSONObject(i)
                    list.put(JSONObject().put("id", u.optString("id")).put("name", u.optString("title").ifEmpty { u.optString("username").ifEmpty { u.optString("id") } })
                        .put("thumb", u.optString("thumb").takeIf { it != "null" }.orEmpty()).put("prot", u.optBoolean("protected")))
                }
                val none = list.length() == 0
                o.put("stage", "profiles").put("title", if (none) "Account" else "Who’s watching?")
                    .put("subtitle", if (none) "Press Back to stay signed in, or log out of this Plex account." else "Choose a Plex Home profile to continue.").put("error", homeError).put("users", list)
                    .put("buttons", if (pickerOnly) JSONArray().put(button("logout", "Log out")) else JSONArray().put(button("start-over", "Use a different account")))
            }
            Stage.SETUP -> setupJson(o)
            Stage.PIN -> o.put("stage", "text").put("title", "Link this device").put("subtitle", "On any phone or computer, open plex.tv/link and enter the code below.")
                .put("code", pinCode).put("codeHint", "Enter this at plex.tv/link").put("status", "Waiting for Plex").put("error", error)
                .put("buttons", JSONArray().put(button("start-over", "Start over")))
            Stage.CONNECT -> o.put("stage", "text").put("eyebrow", "Your media, every screen").put("title", "Your whole library.").put("titleAccent", "One beautiful app.")
                .put("subtitle", "Films, shows and music from your Plex servers, streamed straight to this device.")
                .put("features", JSONArray().put("4K, HDR and Dolby audio").put("Direct Play from your server").put("Pick up where you left off"))
                .put("note", "Uses your Plex account. Nothing else to set up.").put("error", error)
                .put("buttons", JSONArray().put(button("auth-plex", if (busy) "Connecting…" else "Sign in with Plex", true)))
        }
        NativeHomePlugin.instance?.showAuthJson(o.toString())
    }

    private fun choices(): List<JSONObject> = (0 until setupLibs.length()).mapNotNull { setupLibs.optJSONObject(it) }.filter {
        it.optString("type") in setOf("movie", "show", "artist") && pickKey(it).isNotEmpty()
    }

    private fun pickKey(lib: JSONObject): String {
        val server = lib.optString("serverId"); val section = lib.optString("key").substringAfterLast("::").filter { it.isDigit() }
        return if (server.isNotEmpty() && section.isNotEmpty()) "$server::$section" else ""
    }

    private fun setupJson(o: JSONObject) {
        val list = choices()
        val shown = list.count { setupPicks.optBoolean(pickKey(it), true) }
        val many = (0 until setupServers.length()).count { setupServers.optJSONObject(it)?.optBoolean("enabled") == true } > 1
        val libs = JSONArray()
        for (l in list) {
            val type = l.optString("type")
            val kind = when (type) { "movie" -> "Movies"; "show" -> "TV shows"; else -> "Music" }
            val server = if (many) l.optString("serverName") else ""
            libs.put(JSONObject().put("title", l.optString("title")).put("type", type).put("sub", kind + if (server.isNotEmpty()) " · $server" else "")
                .put("shown", setupPicks.optBoolean(pickKey(l), true)))
        }
        val buttons = JSONArray().put(button("fr-continue", "Continue to Home  →", true))
        if (!setupLoading && list.size > 1) buttons.put(button("fr-all", if (shown < list.size) "Heart all" else "Clear all"))
        o.put("stage", "setup").put("eyebrow", "Almost there").put("title", "Make Home").put("titleAccent", "yours.")
            .put("subtitle", "Heart the libraries you want on Home. Empty a heart to keep that library’s pinned rows out of sight.")
            .put("count", if (!setupLoading && list.isNotEmpty()) "$shown of ${list.size} on Home" else "")
            .put("note", "You can change all of this later in Settings → Home.").put("loading", setupLoading).put("loadingLabel", "Loading your libraries…")
            .put("serversLabel", "Plex servers").put("libsLabel", "Home libraries").put("empty", "No libraries found yet. Continue and add them later in Settings.")
            .put("buttons", buttons).put("servers", setupServers).put("libs", libs)
    }

    private fun loadSetup(context: Context, servers: Boolean) {
        val routes = NativeItemExtras.routes(context)
        try {
            if (servers) setupServers = routes.handle("/api/media-player/servers", "GET", "", JSONObject(), setOf("all"))?.optJSONArray("servers") ?: JSONArray()
            val data = routes.handle("/api/media-player/libraries", "GET", "", JSONObject(), setOf("all"))
            setupLibs = data?.optJSONArray("libraries") ?: JSONArray()
        } catch (e: Exception) { android.util.Log.w("NativeBoot", "setup lists failed: ${SpLog.msg(e)}") }
    }

    /** After a fresh sign-in (no page to do it): choose the servers and the libraries that keep rows on Home, then on to Home. */
    private fun enterSetup(context: Context) {
        stage = Stage.SETUP; setupLoading = true; setupSaving = false; busy = false
        try { memory(context).setFirstRunSetupPending(true) } catch (_: Exception) { }
        val store = com.servermanagerportal.mediaplayer.data.PlayerSettingsStore(CapacitorPrefs(context), com.servermanagerportal.mediaplayer.data.NativeUserData.dataPrefix())
        setupPicks = JSONObject(store.read().optJSONObject("homeLibraries")?.toString() ?: "{}")
        render()
        val gen = generation
        Thread {
            loadSetup(context, true)
            if (gen != generation) return@Thread
            setupLoading = false
            render()
        }.start()
    }

    private fun setupPress(context: Context, key: String) {
        val list = choices()
        when {
            key == "fr-continue" -> if (!setupLoading && !setupSaving) {
                for (l in list) { val k = pickKey(l); if (!setupPicks.has(k)) setupPicks.put(k, true) }
                try {
                    com.servermanagerportal.mediaplayer.data.PlayerSettingsStore(CapacitorPrefs(context), com.servermanagerportal.mediaplayer.data.NativeUserData.dataPrefix())
                        .update(JSONObject().put("homeLibraries", setupPicks))
                } catch (e: Exception) { android.util.Log.w("NativeBoot", "could not save the Home libraries: ${SpLog.msg(e)}") }
                try { memory(context).setFirstRunSetupPending(false) } catch (_: Exception) { }
                complete()
            }
            key == "fr-all" -> {
                val on = list.count { setupPicks.optBoolean(pickKey(it), true) } < list.size
                for (l in list) setupPicks.put(pickKey(l), on)
                render()
            }
            key.startsWith("fr-lib~") -> {
                val l = list.getOrNull(key.removePrefix("fr-lib~").toIntOrNull() ?: -1) ?: return
                for (x in list) { val k = pickKey(x); if (!setupPicks.has(k)) setupPicks.put(k, true) }
                setupPicks.put(pickKey(l), !setupPicks.optBoolean(pickKey(l), true))
                render()
            }
            key.startsWith("fr-server~") -> if (!setupSaving) {
                val id = key.removePrefix("fr-server~")
                val next = (0 until setupServers.length()).mapNotNull { setupServers.optJSONObject(it) }.map { Pair(it.optString("id"), if (it.optString("id") == id) !it.optBoolean("enabled") else it.optBoolean("enabled")) }
                val ids = next.filter { it.second }.map { it.first }
                if (ids.isEmpty()) return
                setupSaving = true
                val gen = generation
                Thread {
                    try { call(context, "/api/media-player/servers", JSONObject().put("enabledIds", JSONArray(ids))) } catch (e: Exception) { android.util.Log.w("NativeBoot", "server pick failed: ${SpLog.msg(e)}") }
                    loadSetup(context, true)
                    setupSaving = false
                    if (gen == generation) render()
                }.start()
            }
        }
    }

    private fun pick(context: Context, key: String) {
        if (stage == Stage.SETUP) { if (key.startsWith("fr-")) setupPress(context, key); return } // Back does nothing here: you are already signed in
        when {
            key == "auth-plex" -> if (!busy) login(context)
            pickerOnly && key == "back" -> finish()
            pickerOnly && key == "logout" -> if (!busy) {
                // The WebView app's "Log out": forget the servers and tokens, then the same sign-in screen a first launch shows.
                busy = true; render()
                Thread {
                    try { call(context, "/api/auth/logout", JSONObject()) } catch (e: Exception) { android.util.Log.w("NativeBoot", "logout failed: ${SpLog.msg(e)}") }
                    NativeAppLog.add("auth", "Logged out")
                    pickerOnly = false; reset(); render()
                }.start()
            }
            key == "start-over" || key == "back" -> if (stage != Stage.CONNECT) { reset(); render() }
            key.startsWith("user:") -> {
                val parts = key.split(":")
                val id = parts.getOrNull(1).orEmpty()
                if (!busy) confirm(context, id, parts.getOrNull(2)?.takeIf { it.isNotEmpty() })
            }
        }
    }

    private fun login(context: Context) {
        error = ""; busy = true; generation++
        val gen = generation
        render()
        Thread {
            try {
                val data = call(context, "/api/auth/plex/login", JSONObject().put("linkCode", true))
                val id = data.opt("id")?.toString().orEmpty()
                val code = data.optString("code").trim().uppercase()
                if (id.isEmpty() || code.isEmpty()) throw IllegalStateException("Plex did not return a link code")
                if (code.length > 6) throw IllegalStateException("Plex returned a code that plex.tv/link will not accept. Try again.")
                if (gen != generation) return@Thread
                pinCode = code; stage = Stage.PIN
                render()
                poll(context, gen, id, data.optString("oauthState", "direct").ifEmpty { "direct" })
            } catch (e: Exception) {
                if (gen != generation) return@Thread
                error = e.message ?: "Failed to start Plex login"; busy = false; render()
            }
        }.start()
    }

    private fun poll(context: Context, gen: Int, pinId: String, state: String) {
        while (gen == generation && active) {
            try {
                val data = call(context, "/api/auth/plex/callback", JSONObject().put("pinId", pinId).put("oauthState", state))
                if (gen != generation) return
                if (data.optBoolean("pending")) { Thread.sleep(2000); continue }
                if (data.optString("sessionToken").isNotEmpty()) { finish(); return }
                if (data.optBoolean("needsHomeSelect") && data.optJSONArray("users") != null) {
                    users = data.getJSONArray("users"); homeToken = data.optString("homeSelectToken"); homeError = ""; error = ""; busy = false; stage = Stage.HOME
                    render(); return
                }
                Thread.sleep(2000)
            } catch (e: Exception) {
                val m = e.message.orEmpty()
                if (Regex("Waiting for Plex|sign-in did not complete|CSRF|not found or expired", RegexOption.IGNORE_CASE).containsMatchIn(m)) { Thread.sleep(2000); continue }
                if (gen != generation) return
                error = m.ifEmpty { "Login failed" }; busy = false; stage = Stage.CONNECT; render(); return
            }
        }
    }

    private fun confirm(context: Context, id: String, pin: String?) {
        if (id.isEmpty()) { homeError = "Select a Plex Home profile"; render(); return }
        if (homeToken.isEmpty() && !pickerOnly) { homeError = "Home selection expired. Start sign-in again."; render(); return }
        busy = true; homeError = ""; error = ""
        Thread {
            try {
                val body = JSONObject().put("userId", id).put("remember", true)
                if (!pickerOnly) body.put("homeSelectToken", homeToken)
                if (pin != null) body.put("pin", pin)
                val data = call(context, if (pickerOnly) "/api/auth/plex/home-profiles/switch" else "/api/auth/plex/home-switch", body)
                if (pickerOnly || data.optString("sessionToken").isNotEmpty()) finish()
                else throw IllegalStateException("Could not start this Plex Home profile")
            } catch (e: Exception) { homeError = e.message ?: "Could not switch Plex Home profile"; busy = false; render() }
        }.start()
    }

    private fun finish() {
        val c = ctx
        // A fresh sign-in has not chosen its servers and libraries yet (the old page did this): do it here before Home.
        if (!pickerOnly && onDone != null && c != null && stage != Stage.SETUP) { enterSetup(c); return }
        complete()
    }

    private fun complete() {
        val handed = writes.toString()
        active = false; generation++
        NativeHomePlugin.interceptor = previous
        NativeHomePlugin.instance?.showAuthJson(null)
        val done = onDone; onDone = null
        if (done != null) done() else NativeHomePlugin.instance?.emitRaw("bootAuthDone", "", handed)
    }
}
