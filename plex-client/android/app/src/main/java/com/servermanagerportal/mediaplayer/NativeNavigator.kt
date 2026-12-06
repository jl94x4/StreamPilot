package com.servermanagerportal.mediaplayer

import android.content.Context
import com.servermanagerportal.mediaplayer.data.CapacitorPrefs
import com.servermanagerportal.mediaplayer.data.ItemActions
import com.servermanagerportal.mediaplayer.data.ItemPage
import com.servermanagerportal.mediaplayer.data.NativeSettings
import com.servermanagerportal.mediaplayer.data.NativeUserData
import com.servermanagerportal.mediaplayer.data.Strings
import org.json.JSONObject

/**
 * Page-model stage 5, first form: opens a movie / show page with no page involved (extras from [NativeItemExtras], the action row from
 * `ItemActions`, drawn by the shared native page container through [NativeHomePlugin.showPageJson]) and keeps a back stack of the
 * pages it opened. While a page of its own is up it takes the native page's events: opening a card opens that title (movie / show only
 * for now), Back goes to the page before, and the last Back hands the remote to the web page again. Buttons are not wired yet (ignored).
 */
object NativeNavigator {
    private class Entry(val key: String, val serverId: String?, val json: String, val backdrop: String, val actions: JSONObject?)

    private val stack = ArrayList<Entry>()
    @Volatile private var busy = false

    /** Debug switch (`PlexClient.navEnable`): a press on a Home card opens the title here instead of in the page. */
    @Volatile var homeHook = false
        set(on) {
            field = on
            if (!active) NativeHomePlugin.interceptor = if (on && appContext != null) homeInterceptor(appContext!!) else null
        }
    @Volatile var appContext: Context? = null

    private fun homeInterceptor(context: Context) = NativeHomePlugin.Interceptor { event, rowId, key ->
        if (event != "open" || key.isEmpty()) return@Interceptor false
        Thread {
            val ok = try { open(context, key, null) } catch (e: Exception) { android.util.Log.w("NativeNav", "home open $key failed: ${e.message}"); false }
            if (!ok) NativeHomePlugin.instance?.emitRaw("open", rowId, key)
        }.start()
        true
    }

    val active: Boolean get() = synchronized(stack) { stack.isNotEmpty() }

    /** Build the title's page and show it; false when it is not a movie / show or cannot be loaded. */
    fun open(context: Context, key: String, serverId: String?, replace: Boolean = false, focus: String? = null, spotlight: String = ""): Boolean {
        val extras = NativeItemExtras.build(context, key, serverId) ?: NativeHubPage.build(context, key, serverId, spotlight) ?: return false
        val prefs = CapacitorPrefs(context)
        val settings = NativeSettings(prefs).player()
        val locale = prefs.get(NativeUserData.dataPrefix() + "discoverUiLocale") ?: "en"
        val strings = Strings.forLocale(context, locale)
        val input = extras.optJSONObject("actionsInput")
        if (input != null) {
            val parsed = ItemActions.fromJson(input)
            extras.put("actions", ItemActions.rows(parsed, key, strings)).put("actionGap", 4.5)
        }
        extras.put("accent", settings.optString("accentColor").let { if (it.matches(Regex("""\d+ \d+ \d+"""))) it else "247 198 0" })
        extras.put("focusKey", focus ?: extras.optString("spotlight").takeIf { it.isNotEmpty() }?.let { "ep~$it" } ?: "act~play:$key")
        if (spotlight.isNotEmpty()) extras.put("keep", true)
        drawnSpot = extras.optString("spotlight")
        val json = ItemPage().page(extras).toString()
        android.util.Log.i("NativeNav", "open $key focus=${extras.optString("focusKey")} spotlight=${extras.optString("spotlight")} eps=${extras.optJSONArray("episodes")?.length()}")
        val plugin = NativeHomePlugin.instance ?: return false
        synchronized(stack) { if (replace && stack.isNotEmpty()) stack.removeAt(stack.size - 1); stack.add(Entry(key, serverId, json, extras.optString("backdrop"), input)) }
        NativeHomePlugin.interceptor = NativeHomePlugin.Interceptor { event, rowId, k -> handle(context, event, rowId, k) }
        plugin.showPageJson(json, false, 0, extras.optString("backdrop"))
        return true
    }

    private fun back() {
        val top: Entry?
        synchronized(stack) {
            if (stack.isNotEmpty()) stack.removeAt(stack.size - 1)
            top = stack.lastOrNull()
        }
        val plugin = NativeHomePlugin.instance ?: return
        if (top != null) plugin.showPageJson(top.json, false, 0, top.backdrop)
        else {
            NativeHomePlugin.interceptor = if (homeHook && appContext != null) homeInterceptor(appContext!!) else null
            plugin.hidePageNative()
            plugin.restoreHome()
        }
    }

    /** Watch: the same direct launch `playTitle` makes (resume offset and tracks from what Kotlin remembers); shows and seasons are not wired yet. */
    private fun play(context: Context, key: String, offsetMs: Long? = null) {
        val activity = NativeHomePlugin.instance?.activity ?: return
        if (busy) return
        busy = true
        Thread {
            try {
                val intent = PlayerLauncher.intent(context, key, stack.lastOrNull()?.serverId, offsetMs, null, true, false)
                if (intent == null) { android.util.Log.i("NativeNav", "cannot play $key natively"); return@Thread }
                activity.runOnUiThread {
                    PlayerBridge.get().setPlayerForeground(true)
                    activity.startActivity(intent)
                    PlayerLauncher.prefetchRelated(context, intent)
                    activity.overridePendingTransition(0, 0)
                }
            } catch (e: Exception) {
                android.util.Log.w("NativeNav", "play $key failed: ${e.message}")
            } finally { busy = false }
        }.start()
    }

    /** Watched / watchlist toggles through the Kotlin write routes (the same Plex calls the page made), then the page is built again from fresh loads. */
    private fun write(context: Context, what: String) {
        val top = synchronized(stack) { stack.lastOrNull() } ?: return
        if (busy) return
        busy = true
        Thread {
            try {
                val routes = NativeItemExtras.routes(context)
                val server = top.serverId?.let { "?server=" + java.net.URLEncoder.encode(it, "UTF-8") } ?: ""
                val on = top.actions?.optBoolean(what) ?: false
                val done = when (what) {
                    "watched" -> routes.handle("/api/media-player/" + (if (on) "unscrobble" else "scrobble") + "/" + top.key, "POST", server.removePrefix("?"), JSONObject(), setOf("all"))
                    else -> routes.handle("/api/media-player/watchlist", "POST", "", JSONObject().put("ratingKey", top.key).put("serverId", top.serverId ?: "").put("remove", on), setOf("all"))
                }
                android.util.Log.i("NativeNav", "$what ${if (on) "off" else "on"} for ${top.key}: ${done != null}")
                open(context, top.key, top.serverId, replace = true, focus = "act~$what:${top.key}")
            } catch (e: Exception) {
                android.util.Log.w("NativeNav", "$what failed: ${e.message}")
            } finally { busy = false }
        }.start()
    }

    /** A season pill (`season:<key>`) swaps the page in place; the Show pill (`show:<key>`) opens the show on top. */
    private fun tab(context: Context, tab: String) {
        val target = tab.substringAfter(":", "")
        if (target.isEmpty() || busy) return
        val replace = tab.startsWith("season:")
        busy = true
        Thread {
            try { open(context, target, stack.lastOrNull()?.serverId, replace = replace, focus = "tab~$tab") } catch (e: Exception) { android.util.Log.w("NativeNav", "tab $tab failed: ${e.message}") } finally { busy = false }
        }.start()
    }

    @Volatile private var wantedSpot = ""
    @Volatile private var drawnSpot = ""

    /** The episode rail spotlights as the remote moves: the page is built again for that episode once the remote rests on it (about a third of a second). */
    private fun spotlight(context: Context, episode: String) {
        wantedSpot = episode
        Thread {
            try {
                Thread.sleep(350)
                if (wantedSpot != episode || drawnSpot == episode || busy) return@Thread
                val top = synchronized(stack) { stack.lastOrNull() } ?: return@Thread
                busy = true
                try {
                    drawnSpot = episode
                    open(context, top.key, top.serverId, replace = true, focus = "ep~$episode", spotlight = episode)
                } finally { busy = false }
            } catch (e: Exception) { android.util.Log.w("NativeNav", "spotlight $episode failed: ${e.message}") }
        }.start()
    }

    private fun handle(context: Context, event: String, rowId: String, key: String): Boolean {
        if (!active) return false
        when (event) {
            "back" -> back()
            "railOpen" -> {
                val k = key.removePrefix("page~"); if (k.startsWith("act~play:")) { play(context, k.substringAfter("act~play:")); return true }
                if (k.startsWith("act~start-over:")) { play(context, k.substringAfter("act~start-over:"), 0L); return true }
                if (k.startsWith("ep~")) { play(context, k.removePrefix("ep~")); return true }
                if (k.startsWith("tab~")) { tab(context, k.removePrefix("tab~")); return true }
                if (k.startsWith("act~watched:")) { write(context, "watched"); return true }
                if (k.startsWith("act~watchlist:")) { write(context, "watchlist"); return true }
                val target = k.substringAfter("rel~", "")
                if (target.isEmpty()) {
                    android.util.Log.i("NativeNav", "ignored press on '$key' (buttons, cast, tabs are not wired yet)")
                    return true
                }
                if (busy) return true
                busy = true
                Thread {
                    try {
                        if (!open(context, target, stack.lastOrNull()?.serverId)) android.util.Log.i("NativeNav", "cannot open $target natively yet (not a movie / show)")
                    } catch (e: Exception) {
                        android.util.Log.w("NativeNav", "open $target failed: ${e.message}")
                    } finally { busy = false }
                }.start()
            }
            "railFocus" -> {
                val ep = key.removePrefix("page~").takeIf { it.startsWith("ep~") }?.removePrefix("ep~")
                if (ep != null) spotlight(context, ep)
            }
            else -> Unit
        }
        return true
    }
}
