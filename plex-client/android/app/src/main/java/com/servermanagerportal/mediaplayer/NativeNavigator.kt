package com.servermanagerportal.mediaplayer

import com.servermanagerportal.mediaplayer.data.MirroredPlexState
import android.content.Context
import com.servermanagerportal.mediaplayer.data.AppPrefs
import com.servermanagerportal.mediaplayer.data.ItemActions
import com.servermanagerportal.mediaplayer.data.ItemImages
import com.servermanagerportal.mediaplayer.data.Effect
import com.servermanagerportal.mediaplayer.data.EpisodeState
import com.servermanagerportal.mediaplayer.data.ItemPage
import com.servermanagerportal.mediaplayer.data.ItemWrites
import com.servermanagerportal.mediaplayer.data.Js
import com.servermanagerportal.mediaplayer.data.PlayerMemory
import com.servermanagerportal.mediaplayer.data.WriteEvent
import com.servermanagerportal.mediaplayer.data.WriteOp
import com.servermanagerportal.mediaplayer.data.WritesState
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
    private class Entry(val key: String, val serverId: String?, val json: String, val backdrop: String, val actions: JSONObject?, val extras: JSONObject? = null, val person: Boolean = false, val review: JSONObject? = null) {
        /** The last item pressed on this page (a cast member, a poster, a season): Back puts the focus on it again. */
        @Volatile var returnKey: String = ""
    }

    private val stack = ArrayList<Entry>()
    @Volatile private var busy = false

    /** Debug switch (`PlexClient.navEnable`): a press on a Home card opens the title here instead of in the page. */
    @Volatile var homeHook = false
        set(on) {
            field = on
            if (!active) NativeHomePlugin.interceptor = if (on && appContext != null) homeInterceptor(appContext!!) else null
        }
    @Volatile var appContext: Context? = null

    /** A load or save that threw: say so on screen (the press otherwise looks dead); pressing again is the retry. */
    private fun failed(save: Boolean = false) {
        AppToast.show(NativeHomePlugin.instance?.activity,
            if (save) "Couldn't save that. Check your connection and try again." else "Couldn't load that. Check your connection and try again.", true)
    }

    @Volatile private var failRetry: (() -> Unit)? = null
    private val NO_INTERCEPTOR = NativeHomePlugin.Interceptor { _, _, _ -> false }
    private var failPrev: NativeHomePlugin.Interceptor? = null

    /** A title or person that would not load: a full-screen panel with Retry and Close (the same shell as the Manage dialogs). */
    /** Counts pages shown: a slow failure from an older open must not draw its panel over a page that opened since. */
    @Volatile var epoch = 0

    fun failPanel(retry: () -> Unit) {
        failRetry = retry
        // From Home no native page is open, so nothing is listening for the panel's keys yet: listen for them here until it closes.
        if (failPrev == null) failPrev = NativeHomePlugin.interceptor ?: NO_INTERCEPTOR
        NativeHomePlugin.interceptor = NativeHomePlugin.Interceptor { event, _, key ->
            if (event == "manageKey") { failKey(key); true } else false
        }
        val json = JSONObject()
            .put("eyebrow", "Plex")
            .put("focus", "fail-retry")
            .put("title", "Couldn't load this")
            .put("body", JSONObject().put("t", "msg").put("text", "Check your connection and that your Plex server is on, then try again."))
            .put("bar", JSONObject().put("buttons", org.json.JSONArray()
                .put(JSONObject().put("l", "Retry").put("k", "fail-retry").put("p", true))
                .put(JSONObject().put("l", "Close").put("k", "close"))))
        NativeHomePlugin.instance?.showManageJson(json.toString())
    }

    /** Takes the failed panel down (a retry that worked) and gives back the keys it was listening for. */
    fun hideFailPanel() {
        if (failRetry == null && failPrev == null) {
            // Home loading again in the background (a slow server's retry, a stale refresh) must not take down a Manage / confirm dialog the person is using: it shares this view.
            if (!NativeManage.up && !seasonArmed && !deleteArmed) NativeHomePlugin.instance?.showManageJson(null)
            return
        }
        failRetry = null
        failPrev?.let { NativeHomePlugin.interceptor = if (it === NO_INTERCEPTOR) null else it }
        failPrev = null
        NativeHomePlugin.instance?.showManageJson(null)
    }

    private fun failKey(key: String) {
        val retry = failRetry
        failRetry = null
        failPrev?.let { NativeHomePlugin.interceptor = if (it === NO_INTERCEPTOR) null else it }
        failPrev = null
        NativeHomePlugin.instance?.showManageJson(null)
        menuClosedAt = System.currentTimeMillis()
        if (key == "fail-retry" && retry != null) retry()
    }

    /** Where the first page was opened from: Home's last Back brings Home's rows back, a Library grid's gives the remote back to the grid. */
    @Volatile private var fromBrowse = false
    /** The web card that opened the first page (a Person card's `page~...` key): sent back with navBack so the screen refocuses it. */
    @Volatile private var fromCardKey = ""

    private fun homeInterceptor(context: Context) = NativeHomePlugin.Interceptor { event, rowId, key ->
        // the context menu on a held card owns Back and its own picks while it is up
        if (homeMenuPending && (event == "menuBack" || event == "back")) { homeMenuPending = false; homeMenuClose(); return@Interceptor true }
        if (homeMenuPending && event == "menuPick") return@Interceptor true
        if (homeMenuOpen && (event == "menuBack" || event == "back")) { homeMenuClose(); return@Interceptor true }
        if (homeMenuOpen && event == "menuPick") { homeMenuPick(context, rowId.toIntOrNull() ?: -1, key); return@Interceptor true }
        // The no-page side menu (A4) hears its own events first.
        if (NativeChrome.handle(event, rowId, key)) return@Interceptor true
        // The web Person page's cards (page~rail~<key>, page~credit~<key>) open their title here too and return like a grid does.
        // Insights' detail-sheet rows are page~row~<n>~<serverId>:<ratingKey>
        val rowCard = if (event == "railOpen") Regex("""page~row~\d+~([^~:]*):(\d+)""").matchEntire(key) else null
        val personCard = if (event == "railOpen") (Regex("""page~(?:rail|credit)~(\d+)""").matchEntire(key)?.groupValues?.get(1) ?: rowCard?.groupValues?.get(2)) else null
        val rowServer = rowCard?.groupValues?.get(1)?.takeIf { it.isNotEmpty() }
        val browse = event == "browseOpen" || personCard != null
        // The "View More" card at the end of a row: that row's whole list
        if (event == "open" && key.startsWith("more~")) {
            val t = NativeBoot.moreTargets[key]
            val a = NativeHomePlugin.instance?.activity
            if (t != null && a != null) {
                when (t[0]) {
                    "library" -> NativeBrowse.openRecent(a, t[1], t[2], t[3])
                    "watchlist" -> { NativeHomePlugin.instance?.clearBillboardNative(); NativeBrowse.openList(a, "watchlist") }
                    else -> NativeBrowse.openHub(a, t[1], t[2], t[3], t[4] == "1")
                }
                return@Interceptor true
            }
        }
        // Press and hold on a Home Trailers card: Watch trailer / Add to Watchlist
        if (event == "longPress" && !active && key.startsWith("trailer:")) { trailerMenu(context, key); return@Interceptor true }
        // Press and hold on a Home / grid card: the title's context menu over the page it is on (the title is not opened)
        if ((event == "longPress" || event == "browseLongPress") && !active && key.isNotEmpty() && key.all { it.isDigit() }) { homeMenu(context, key, event == "browseLongPress", Regex("continue", RegexOption.IGNORE_CASE).containsMatchIn(rowId)); return@Interceptor true }
        // Settings > Home > On Now: a press on an airing opens Live TV (an airing is not a library title)
        if (event == "open" && rowId.endsWith("home.onnow")) { NativeHomePlugin.instance?.activity?.let { NativeLiveTv.open(it) }; return@Interceptor true }
        // A person in the search results: the person page, back to the results
        if (event == "browseOpen" && key.startsWith("person~") && NativeSearch.open) {
            val id = key.removePrefix("person~")
            if (!active) { fromBrowse = true; fromCardKey = key }
            NativeSearch.personImg[id]?.let { personFallback[id] = it }
            Thread { try { openPerson(context, id, NativeSearch.personName[id].orEmpty(), false, false) } catch (e: Exception) { android.util.Log.w("NativeNav", "person $id failed: ${SpLog.msg(e)}") } }.start()
            return@Interceptor true
        }
        if ((event != "open" && !browse) || key.isEmpty()) return@Interceptor false
        // A Library grid's Retry / studio tiles are not titles: only plain rating keys go to the navigator.
        if (event == "browseOpen" && !key.all { it.isDigit() }) return@Interceptor false
        // Settings > Home > Tap Continue Watching to resume: a press on a Continue Watching card plays it from where it stopped
        if (event == "open" && !active && personCard == null && (rowId.contains("home.continue", true) || com.servermanagerportal.mediaplayer.data.HomeHubs.continueHub(JSONObject().put("identifier", rowId).put("title", "")))
            && NativeSettings(AppPrefs(context)).player().optBoolean("continueWatchingTapResumes", false)) {
            val it = NativeHero.item(key)
            if (it != null && (it.optString("type") == "movie" || it.optString("type") == "episode")) {
                playFromHome(context, key, it.optString("serverId").ifEmpty { null })
                return@Interceptor true
            }
        }
        if (event == "open" && personCard == null && key.startsWith("trailer:")) { playHomeTrailer(context, key); return@Interceptor true }
        val ratingKey = personCard ?: key
        if (!active) { fromBrowse = browse; fromCardKey = if (personCard != null) key else "" }
        Thread {
            var threw = false
            val ok = try { openProgressive(context, ratingKey, rowServer) } catch (e: Exception) { android.util.Log.w("NativeNav", "home open $ratingKey failed: ${SpLog.msg(e)}", e); threw = true; false }
            val raw = if (personCard != null) "railOpen" else if (browse) "browseOpen" else "open"
            if (threw) retryOpen(context, ratingKey, rowServer, browse)
            else if (!ok) android.util.Log.w("NativeNav", "$raw $rowId/$key: the title did not open")
        }.start()
        true
    }

    /** A Home / grid open that failed: the panel's Retry tries again the same way, and the panel comes back (after a beat) if it fails again. */
    private fun retryOpen(context: Context, key: String, serverId: String?, browse: Boolean) {
        val epoch0 = epoch
        failPanel {
            Thread {
                try {
                    if (openProgressive(context, key, serverId)) {
                        hideFailPanel()
                    }
                } catch (e: Exception) {
                    android.util.Log.w("NativeNav", "retry $key failed: ${SpLog.msg(e)}")
                    // An offline failure comes back at once: let the closing panel finish handing the remote back first.
                    try { Thread.sleep(700) } catch (_: InterruptedException) { }
                    if (epoch == epoch0) retryOpen(context, key, serverId, browse)
                }
            }.start()
        }
    }

    /** A side-menu pick from a title page: the title stack is dropped and the picked screen takes over. */
    /** How many title pages are up. */
    val depth: Int get() = synchronized(stack) { stack.size }

    private fun closeAll() {
        NativeProfile.dismiss()
        synchronized(stack) { stack.clear() }
        NativeThemeTune.stop()
        NativeTrailerPreview.stop()
        NativeHomePlugin.instance?.hidePageNative()
        restoreInterceptor()
    }

    val active: Boolean get() = synchronized(stack) { stack.isNotEmpty() }

    /**
     * A web-driven screen (Search results) asks to open a title here: the page keeps its own state and side effects, `cardKey` (the
     * native rail card it was opened from) comes back with navBack so the screen can refocus it. False when the page cannot be built.
     */
    fun openFromScreen(context: Context, key: String, serverId: String?, cardKey: String): Boolean {
        if (key.startsWith("trailer:")) { playHomeTrailer(context, key); return true }
        if (!active) { fromBrowse = true; fromCardKey = cardKey }
        val ok = openProgressive(context, key, serverId)
        return ok
    }

    /** Build the title's page and show it; false when it is not a movie / show or cannot be loaded. */
    fun open(context: Context, key: String, serverId: String?, replace: Boolean = false, focus: String? = null, spotlight: String = "", quick: Boolean = false, refresh: Boolean = false, keepFocus: Boolean = false, silent: Boolean = false, cached: JSONObject? = null, light: Boolean = false): Boolean {
        val fullLoad = !quick && cached == null
        if (fullLoad) fullBuilds[key] = false
        try {
            return openBuilt(context, key, serverId, replace, focus, spotlight, quick, refresh, keepFocus, silent, cached, light)
        } finally {
            // a redraw asked for while this load ran (the server picture) is drawn from what it just built: no second load
            if (fullLoad && fullBuilds.remove(key) == true) redrawCached(context, key, serverId)
        }
    }

    /** Full loads under way, by title: true when a redraw is waiting for one to finish. */
    private val fullBuilds = java.util.concurrent.ConcurrentHashMap<String, Boolean>()

    /** Draws the top page again from its own data (nothing loaded); a full load of it under way takes the redraw instead. */
    private fun redrawCached(context: Context, key: String, serverId: String?) {
        if (fullBuilds.containsKey(key)) { fullBuilds[key] = true; return }
        val still = synchronized(stack) { stack.lastOrNull() } ?: return
        if (still.key != key) return
        val ex = still.extras ?: return
        if (ex.optJSONObject("itemJson") == null) return
        try { open(context, key, serverId, replace = true, refresh = true, cached = JSONObject(ex.toString())) } catch (e: Exception) { android.util.Log.w("NativeNav", "redraw of $key failed: ${SpLog.msg(e)}") }
    }

    /** A show's page opens on its first season (Specials only when there is nothing else), not on Watch. */
    private fun firstSeason(extras: JSONObject): String? {
        val rails = extras.optJSONArray("rails") ?: return null
        for (i in 0 until rails.length()) {
            val rail = rails.optJSONObject(i) ?: continue
            if (!rail.optBoolean("seasons")) continue
            val cards = rail.optJSONArray("cards") ?: continue
            val all = (0 until cards.length()).mapNotNull { cards.optJSONObject(it) }
            val pick = all.firstOrNull { !it.optString("title").trim().equals("Specials", true) } ?: all.firstOrNull() ?: continue
            return "rel~" + pick.optString("key")
        }
        return null
    }

    private fun openBuilt(context: Context, key: String, serverId: String?, replace: Boolean, focus: String?, spotlight: String, quick: Boolean, refresh: Boolean, keepFocus: Boolean, silent: Boolean, cached: JSONObject?, light: Boolean): Boolean {
        val quiet = silent || ghost
        val t0 = System.currentTimeMillis()
        val topAtStart = synchronized(stack) { stack.lastOrNull()?.key } // a same-title rebuild (full build, write) only lands if that page is still the one on top
        val item = cached ?: NativeItemExtras.build(context, key, serverId, skipMore = quick)
        lastWasItem = item != null
        val extras = item ?: NativeHubPage.build(context, key, serverId, spotlight, quick, light) ?: return false
        val prefs = AppPrefs(context)
        val settings = NativeSettings(prefs).player()
        val locale = prefs.get(NativeUserData.dataPrefix() + "discoverUiLocale") ?: "en"
        val strings = Strings.forLocale(context, locale)
        val input = extras.optJSONObject("actionsInput")
        if (input != null) {
            val parsed = ItemActions.fromJson(input)
            extras.put("actions", ItemActions.rows(parsed, key, strings, settings.optBoolean("actionButtonNames", false))).put("actionGap", 4.5)
        }
        withServerIcon(context, extras, key, serverId, settings, warm = cached == null)
        extras.put("glassTabs", settings.optBoolean("glassTabs", true)).put("buttonNames", settings.optBoolean("actionButtonNames", false))
        extras.put("accent", settings.optString("accentColor").let { if (it.matches(Regex("""\d+ \d+ \d+"""))) it else NativeTheme.spaced(NativeTheme.accent) })
        extras.put("focusKey", focus ?: extras.optString("spotlight").takeIf { it.isNotEmpty() }?.let { "ep~$it" } ?: firstSeason(extras) ?: "act~play:$key")
        if (spotlight.isNotEmpty() || (replace && focus != null) || refresh) extras.put("keep", true)
        if (refresh || (spotlight.isNotEmpty() && focus != null && replace && keepFocus)) extras.remove("focusKey")
        drawnSpot = extras.optString("spotlight")
        val json = ItemPage().page(extras).toString()
        android.util.Log.i("NativeNav", "open $key built in ${System.currentTimeMillis() - t0}ms focus=${extras.optString("focusKey")} spotlight=${extras.optString("spotlight")} eps=${extras.optJSONArray("episodes")?.length()}")
        val plugin = NativeHomePlugin.instance ?: return false
        // The build takes seconds (the /more route): when the user has moved on meanwhile (opened a season or episode over this title) the late page must not replace theirs
        if (replace && key == topAtStart && synchronized(stack) { stack.lastOrNull()?.key } != key) { android.util.Log.i("NativeNav", "dropped a late rebuild of $key"); return false }
        epoch += 1
        synchronized(stack) { if (replace && stack.isNotEmpty()) stack.removeAt(stack.size - 1); stack.add(Entry(key, serverId, json, extras.optString("backdrop"), input, extras)) }
        NativeHomePlugin.interceptor = NativeHomePlugin.Interceptor { event, rowId, k -> handle(context, event, rowId, k) }
        if (quiet) return true // a menu's pick on a Home card: the page is built for its actions only, never shown
        NativeChrome.cover(false)
        if (NativeBrowse.open) NativeBrowse.cover()
        plugin.showPageJson(json, false, 0, extras.optString("backdrop"))
        syncTheme(context)
        return true
    }

    /** With two or more servers: the owner's round picture of the server this title is on, just before the three dots (the lookup of the other servers runs once in the background, then the page is drawn again). */
    private fun withServerIcon(context: Context, extras: JSONObject, key: String, serverId: String?, settings: JSONObject, warm: Boolean = false) {
        val item = extras.optJSONObject("itemJson") ?: return
        val srv = serverId ?: item.optString("serverId").takeIf { it != "null" }.orEmpty()
        if (srv.isEmpty() || !settings.optBoolean("showServerIcon", true) || !ServerCopies.multi(context)) return
        val acts = extras.optJSONArray("actions")
        if (acts != null && acts.length() > 0) {
            val av = ServerCopies.avatar(context, srv)
            val row = JSONObject().put("key", "servers:$key").put("primary", false).put("h", 28.34).put("w", 28.34)
                .put("icon", JSONObject().put("v", "server").put("n", av).put("f", av).put("frac", 0.0))
            val out = org.json.JSONArray()
            for (i in 0 until acts.length() - 1) out.put(acts.get(i))
            out.put(row); out.put(acts.get(acts.length() - 1))
            extras.put("actions", out)
        }
        if (warm) ServerCopies.warm(context, item, key, srv) {
            redrawCached(context, key, serverId)
        }
    }

    @Volatile private var srvCopies: List<ServerCopies.Copy> = emptyList()

    /** The server button: every enabled server that has this title (round picture, name, quality); a pick opens that server's copy. */
    private fun serversMenu(context: Context) {
        val top = synchronized(stack) { stack.lastOrNull() } ?: return
        val item = top.extras?.optJSONObject("itemJson") ?: return
        val srv = top.serverId ?: item.optString("serverId").takeIf { it != "null" }.orEmpty()
        Thread {
            try {
                val strings = Strings.forLocale(context, AppPrefs(context).get(NativeUserData.dataPrefix() + "discoverUiLocale") ?: "en")
                var copies = ServerCopies.cached(top.key, srv)
                if (copies == null) {
                    ServerCopies.warm(context, item, top.key, srv) { }
                    val t0 = System.currentTimeMillis()
                    while (copies == null && System.currentTimeMillis() - t0 < 12000) { Thread.sleep(150); copies = ServerCopies.cached(top.key, srv) }
                }
                if (copies == null) return@Thread
                srvCopies = copies
                val items = org.json.JSONArray(); val acts = ArrayList<String>()
                copies.forEachIndexed { i, c -> ServerCopies.menuRows(items, acts, c.server.name, c.avatar, c.server.id == srv, c.info, "srv:$i") }
                menuActs = acts
                menuOpen = true
                NativeHomePlugin.instance?.showMenuJson(JSONObject().put("title", top.extras?.optString("title").orEmpty()).put("server", strings.t("mediaPlayerPage.availableOn")).put("logoUrl", top.extras?.optString("logo").orEmpty()).put("logoData", "").put("items", items).toString())
            } catch (e: Exception) { android.util.Log.w("NativeNav", "servers menu failed: ${SpLog.msg(e)}") }
        }.start()
    }

    private fun openOtherServer(context: Context, index: String) {
        val top = synchronized(stack) { stack.lastOrNull() } ?: return
        val c = srvCopies.getOrNull(index.toIntOrNull() ?: return) ?: return
        if (c.server.id == (top.serverId ?: top.extras?.optJSONObject("itemJson")?.optString("serverId"))) return
        Thread {
            try { open(context, c.ratingKey, c.server.id, replace = true, focus = "act~servers:${c.ratingKey}") }
            catch (e: Exception) { android.util.Log.w("NativeNav", "open on ${c.server.name} failed: ${SpLog.msg(e)}") }
        }.start()
    }

    private fun trailerOf(node: Any?): String? {
        when (node) {
            is JSONObject -> {
                val k = node.optString("key")
                if (k.startsWith("ext~") && node.optBoolean("trailer")) return k.removePrefix("ext~")
                val it = node.keys()
                while (it.hasNext()) trailerOf(node.opt(it.next()))?.let { r -> return r }
            }
            is org.json.JSONArray -> for (i in 0 until node.length()) trailerOf(node.opt(i))?.let { r -> return r }
        }
        return null
    }

    private fun syncTheme(context: Context) {
        val top = synchronized(stack) { stack.lastOrNull() }
        val ps = NativeSettings(AppPrefs(context)).player()
        val mode = if (top == null || top.person) 0 else if (ps.optBoolean("trailerPreview", false)) 1 else if (ps.optBoolean("trailerOnUp", false)) 2 else 0
        NativeTrailerPreview.sync(context, top?.extras?.optJSONObject("itemJson"), if (mode != 0) try { trailerOf(JSONObject(top!!.json)) } catch (_: Exception) { null } else null, top?.serverId, mode)
        val tune = NativeSettings(AppPrefs(context)).player()
        NativeThemeTune.sync(top?.extras?.optJSONObject("itemJson"), top != null && tune.optBoolean("playThemeTunes", true), tune.optString("themeTuneVolume", "medium"))
    }

    /** The activity came back (the player closed): draw the page on top again, with its backdrop; the page keeps its focus. */
    fun redraw() {
        if (ghost || homeMenuPending) return // the page behind a Home menu pick is never on screen
        val top = synchronized(stack) { stack.lastOrNull() } ?: return
        appContext?.let { syncTheme(it) }
        NativeHomePlugin.instance?.showPageJson(top.json, false, 0, if (top.person) "" else top.backdrop)
    }

    /** Movie / show: the page is drawn from the item alone (about a tenth of a second), then built again with the related shelves, extras and on-deck (the `/more` route takes seconds) without moving the remote. */
    @Volatile private var lastWasItem = false

    fun openProgressive(context: Context, key: String, serverId: String?): Boolean {
        if (isAdminCache == null) Thread { try { isAdminCache = NativeItemExtras.routes(context).handle("/api/media-player/me", "GET", "", JSONObject(), setOf("all"))?.optBoolean("isAdmin", true) } catch (ex: Exception) { SpLog.swallowed(ex) } }.start()
        val ok = open(context, key, serverId, quick = true)
        if (!ok || !lastWasItem) return ok
        Thread {
            try {
                val top = synchronized(stack) { stack.lastOrNull() }
                if (top != null && top.key == key) open(context, key, serverId, replace = true, refresh = true)
            } catch (e: Exception) { android.util.Log.w("NativeNav", "full build of $key failed: ${SpLog.msg(e)}") }
        }.start()
        return true
    }

    private fun back() {
        val top: Entry?
        synchronized(stack) {
            if (stack.isNotEmpty()) stack.removeAt(stack.size - 1)
            top = stack.lastOrNull()
        }
        val plugin = NativeHomePlugin.instance ?: return
        appContext?.let { syncTheme(it) }
        if (top != null) {
            // Back lands on the item that was pressed to leave this page, not on the first button
            val rk = top.returnKey
            val json = if (rk.isEmpty()) top.json else try { JSONObject(top.json).put("focus", rk).toString() } catch (_: Exception) { top.json }
            plugin.showPageJson(json, false, 0, top.backdrop)
            NativeProfile.resume(depth)
        } else {
            NativeProfile.resume(0)
            NativeHomePlugin.interceptor = if (homeHook && appContext != null) homeInterceptor(appContext!!) else null
            plugin.hidePageNative()
            NativeChrome.cover(false)
            if (NativeBrowse.open) { NativeBrowse.resume(NativeBrowse.lastCard); return }
            if (NativePicks.shelvesUp) { NativePicks.resume(); return } // What to Watch's shelves are drawn by the Home rows view: put them back, not Home
            if (!fromBrowse) plugin.restoreHome()
        }
    }

    /** Puts the Home card hook back (a screen that borrowed the page container, like the Watch Together lobby, is done). */
    fun restoreInterceptor() { NativeHomePlugin.interceptor = if (homeHook && appContext != null) homeInterceptor(appContext!!) else null }

    /** Watch Together from a title page: the Kotlin lobby ([NativeWatchTogether]) takes the screen; if it cannot, the page's lobby route opens (event navRoute). */
    private fun watchTogether(context: Context, key: String) {
        val top = synchronized(stack) { stack.lastOrNull() } ?: return
        val plugin = NativeHomePlugin.instance ?: return
        val server = top.serverId.orEmpty()
        val path = "/media-player/watch-together/create?ratingKey=" + java.net.URLEncoder.encode(key, "UTF-8") + (if (server.isNotEmpty()) "&server=" + java.net.URLEncoder.encode(server, "UTF-8") else "")
        synchronized(stack) { stack.clear() }
        if (NativeWatchTogether.open(context, key, top.serverId)) return
        NativeHomePlugin.interceptor = if (homeHook && appContext != null) homeInterceptor(appContext!!) else null
        plugin.hidePageNative()
        plugin.restoreHome()
        android.util.Log.w("NativeNav", "Watch Together lobby did not open for $path")
    }

    /** A Continue Watching card with "Tap to resume" on: straight into the player, no title page and no resume question. */
    private fun playFromHome(context: Context, key: String, serverId: String?) {
        val activity = NativeHomePlugin.instance?.activity ?: return
        if (busy) return
        busy = true
        Thread {
            try {
                val intent = PlayerLauncher.intent(context, key, serverId, null, PlayPrompts.chooser(context), true, false, takeQueue(key), null)
                if (intent == null) { android.util.Log.i("NativeNav", "cannot play $key natively"); return@Thread }
                activity.runOnUiThread {
                    PlayerBridge.get().setPlayerForeground(true)
                    activity.startActivity(intent)
                    PlayerLauncher.prefetchRelated(context, intent)
                    activity.overridePendingTransition(0, 0)
                }
            } catch (e: Exception) { android.util.Log.w("NativeNav", "play $key failed: ${SpLog.msg(e)}") } finally { busy = false }
        }.start()
    }

    /** Watch: the same direct launch `playTitle` makes (resume offset and tracks from what Kotlin remembers); shows and seasons are not wired yet. */
    /** Enter on a Home Trailers card: the clip's own stream plays full screen in the player. */
    private fun playHomeTrailer(context: Context, key: String) {
        val activity = NativeHomePlugin.instance?.activity ?: return
        Thread {
            try {
                val (url, title) = NativeHomeTrailers.stream(context, key) ?: return@Thread
                val intent = PlayerLauncher.streamIntent(context, url, title)
                activity.runOnUiThread { PlayerBridge.get().setPlayerForeground(true); activity.startActivity(intent); activity.overridePendingTransition(0, 0) }
            } catch (e: Exception) { android.util.Log.w("NativeNav", "trailer failed: ${SpLog.msg(e)}") }
        }.start()
    }

    private fun play(context: Context, key: String, offsetMs: Long? = null, pick: PlayerLauncher.Picks? = null, ask: Boolean = false) {
        NativeTrailerPreview.stop()
        val activity = NativeHomePlugin.instance?.activity ?: return
        if (busy) return
        busy = true
        Thread {
            try {
                val intent = PlayerLauncher.intent(context, key, stack.lastOrNull()?.serverId, offsetMs, PlayPrompts.chooser(context), true, true, takeQueue(key), pick)
                if (intent == null) { android.util.Log.i("NativeNav", "cannot play $key natively"); return@Thread }
                activity.runOnUiThread {
                    PlayerBridge.get().setPlayerForeground(true)
                    activity.startActivity(intent)
                    PlayerLauncher.prefetchRelated(context, intent)
                    activity.overridePendingTransition(0, 0)
                }
            } catch (e: Exception) {
                android.util.Log.w("NativeNav", "play $key failed: ${SpLog.msg(e)}"); failed()
            } finally { busy = false }
        }.start()
    }

    /** Watched / watchlist toggles: the page-model reducer decides (episode in focus, season confirm, optimistic paint, revert), see [dispatch]. */
    private fun write(context: Context, what: String, focusKey: String? = null) {
        val top = synchronized(stack) { stack.lastOrNull() } ?: return
        dispatch(context, if (what == "watched") WriteEvent.WatchedPressed else WriteEvent.WatchlistPressed, focusKey ?: "act~$what:${top.key}")
    }

    /** The title page's user state as the reducer reads it, from what the page was built from. */
    private fun writesState(top: Entry): WritesState {
        val item = top.extras?.optJSONObject("itemJson") ?: JSONObject()
        val input = top.actions ?: JSONObject()
        fun num(o: JSONObject, f: String) = Js.number(o.opt(f)).let { if (it.isNaN()) 0.0 else it }
        val rows = top.extras?.optJSONArray("episodes")
        val episodes = (0 until (rows?.length() ?: 0)).mapNotNull { rows!!.optJSONObject(it) }.map { EpisodeState(it.optString("key"), it.optBoolean("watched"), if (it.optDouble("progress", 0.0) > 0.0) 1L else 0L) }
        val spot = top.extras?.optString("spotlight").orEmpty()
        val type = item.optString("type")
        return WritesState(
            type = type, key = top.key, watched = if (type == "episode" || type == "season") Js.truthy(item.opt("watched")) else input.optBoolean("watched"),
            viewOffsetMs = num(item, "viewOffsetMs").toLong(), viewedLeafCount = num(item, "viewedLeafCount").toInt(), leafCount = num(item, "leafCount").toInt(),
            watchlisted = input.optBoolean("watchlisted"), userRating = num(item, "userRating").toInt(),
            focusedEpisode = if (spot.isNotEmpty()) episodes.firstOrNull { it.key == spot } else null, episodes = episodes,
        )
    }

    @Volatile private var writesCur: WritesState? = null
    @Volatile private var writeBusy = false

    private fun dispatch(context: Context, event: WriteEvent, focusKey: String) {
        val top = synchronized(stack) { stack.lastOrNull() } ?: return
        if (writeBusy) return
        val before = writesState(top)
        val r = ItemWrites.reduce(before, event)
        writesCur = r.state
        if (r.state != before) repaint(context, top, r.state, focusKey)
        runEffects(context, top, r.effects, focusKey)
    }

    private fun toastFor(context: Context, key: String, error: Boolean) {
        val strings = Strings.forLocale(context, AppPrefs(context).get(NativeUserData.dataPrefix() + "discoverUiLocale") ?: "en")
        AppToast.show(NativeHomePlugin.instance?.activity, strings.t("mediaPlayerPage.$key"), error)
    }

    private fun runEffects(context: Context, top: Entry, effects: List<Effect>, focusKey: String) {
        for (e in effects) when (e) {
            is Effect.Toast -> toastFor(context, e.key, e.error)
            Effect.ConfirmSeason -> seasonConfirm(context)
            is Effect.Write -> {
                writeBusy = true
                Thread {
                    var ok = false
                    try { ok = performWrite(context, top, e.op) } catch (ex: Exception) { android.util.Log.w("NativeNav", "write ${e.op} failed: ${SpLog.msg(ex)}") }
                    try {
                        val cur = writesCur ?: writesState(top)
                        val r = ItemWrites.reduce(cur, if (ok) WriteEvent.Succeeded(e.op) else WriteEvent.Failed(e.op))
                        writesCur = r.state
                        for (f in r.effects) if (f is Effect.Toast) toastFor(context, f.key, f.error)
                        // the page is built again from fresh loads either way: it shows what the server now says
                        val spot = top.extras?.optString("spotlight").orEmpty()
                        val still = synchronized(stack) { stack.lastOrNull() }
                        if (still != null && still.key == top.key) open(context, top.key, top.serverId, replace = true, focus = focusKey, spotlight = spot)
                    } catch (ex: Exception) { android.util.Log.w("NativeNav", "after write failed: ${SpLog.msg(ex)}") } finally { writeBusy = false }
                }.start()
            }
            else -> Unit
        }
    }

    /** One write to Plex through the Kotlin routes (they publish the new state to [com.servermanagerportal.mediaplayer.data.ItemStore]). */
    private fun performWrite(context: Context, top: Entry, op: WriteOp): Boolean {
        val routes = NativeItemExtras.routes(context)
        val server = top.serverId?.let { "server=" + java.net.URLEncoder.encode(it, "UTF-8") } ?: ""
        fun enc(k: String) = java.net.URLEncoder.encode(k, "UTF-8").replace("+", "%20")
        val done = when (op) {
            is WriteOp.Watched -> when (op.scope) {
                WriteOp.Watched.Scope.SEASON -> {
                    val kids = routes.handle("/api/media-player/item/${enc(op.key)}", "GET", server, JSONObject(), setOf("all"))?.optJSONArray("children")
                    var all = kids != null
                    for (i in 0 until (kids?.length() ?: 0)) {
                        val k = Js.str(kids!!.optJSONObject(i)?.opt("ratingKey"))
                        if (k.isNotEmpty() && routes.handle("/api/media-player/" + (if (op.next) "scrobble" else "unscrobble") + "/" + k, "POST", server, JSONObject(), setOf("all")) == null) all = false
                    }
                    if (all) JSONObject() else null
                }
                else -> routes.handle("/api/media-player/" + (if (op.next) "scrobble" else "unscrobble") + "/" + op.key, "POST", server, JSONObject(), setOf("all"))
            }
            is WriteOp.Watchlist -> routes.handle("/api/media-player/watchlist", "POST", "", JSONObject().put("ratingKey", top.key).put("serverId", top.serverId ?: "").put("remove", !op.next), setOf("all"))
            is WriteOp.Rating -> routes.handle("/api/media-player/item/" + enc(top.key) + "/rate", "POST", server, JSONObject().put("rating", op.value), setOf("all"))
        }
        android.util.Log.i("NativeNav", "write $op for ${top.key}: ${done != null}")
        if (done != null && op is WriteOp.Watchlist) {
            NativeItemExtras.setWatchlisted(top.key, op.next)
            if (!op.next) NativeBrowse.watchlistRemoved(context, top.key)
            NativeBoot.watchlistChanged(context, top.key, op.next)
        }
        return done != null
    }

    /** The optimistic paint: the action row (and the episode ticks) from [state], with no load, before the write comes back. */
    private fun repaint(context: Context, top: Entry, state: WritesState, focusKey: String) {
        val ex = top.extras ?: return
        val input = top.actions ?: return
        try {
            val prefs = AppPrefs(context)
            val strings = Strings.forLocale(context, prefs.get(NativeUserData.dataPrefix() + "discoverUiLocale") ?: "en")
            val e2 = JSONObject(ex.toString())
            val in2 = JSONObject(input.toString())
            val item = e2.optJSONObject("itemJson")
            val focusWatched = state.focusedEpisode?.watched ?: state.watched
            in2.put("watched", if (item?.optString("type") == "season" || item?.optString("type") == "episode") focusWatched else state.watched)
                .put("itemWatched", state.watched).put("watchlisted", state.watchlisted).put("viewedLeafCount", state.viewedLeafCount.toLong())
            item?.put("watched", state.watched)?.put("viewedLeafCount", state.viewedLeafCount)?.put("viewOffsetMs", state.viewOffsetMs)?.put("userRating", state.userRating)
            val rows = e2.optJSONArray("episodes")
            for (i in 0 until (rows?.length() ?: 0)) { val row = rows!!.optJSONObject(i) ?: continue; state.episodes.firstOrNull { it.key == row.optString("key") }?.let { row.put("watched", it.watched); if (it.viewOffsetMs == 0L) row.put("progress", 0.0) } }
            e2.put("actions", if (top.review != null) reviewActions(in2, top.key, strings, item?.optString("type").orEmpty(), top.review.optString("reveal")) else ItemActions.rows(ItemActions.fromJson(in2), top.key, strings, NativeSettings(AppPrefs(context)).player().optBoolean("actionButtonNames", false))).put("actionGap", 4.5).put("actionsInput", in2).put("focusKey", focusKey).put("keep", true)
            withServerIcon(context, e2, top.key, top.serverId, NativeSettings(AppPrefs(context)).player())
            val rv = top.review
            if (rv != null) e2.put("buttonNames", true)
            val json = if (rv != null) com.servermanagerportal.mediaplayer.data.ReviewPage.page(rv.getJSONObject("card"), rv.getJSONObject("info"), rv.optString("accent"), e2).toString() else ItemPage().page(e2).toString()
            synchronized(stack) {
                val at = stack.indexOfLast { it === top }
                if (at < 0) return
                stack[at] = Entry(top.key, top.serverId, json, top.backdrop, in2, e2, false, rv)
            }
            NativeHomePlugin.instance?.showPageJson(json, false, 0, top.backdrop)
        } catch (ex: Exception) { android.util.Log.w("NativeNav", "repaint failed: ${SpLog.msg(ex)}") }
    }

    @Volatile private var seasonArmed = false

    /** "Mark this season watched?" (the web's confirm), then the reducer's SeasonConfirmed write. */
    private fun seasonConfirm(context: Context) {
        val top = synchronized(stack) { stack.lastOrNull() } ?: return
        val strings = Strings.forLocale(context, AppPrefs(context).get(NativeUserData.dataPrefix() + "discoverUiLocale") ?: "en")
        val item = top.extras?.optJSONObject("itemJson")
        val count = Js.number(item?.opt("leafCount")).let { if (it.isNaN()) 0 else it.toInt() }
        val body = if (count > 0) strings.t("mediaPlayerPage.markSeasonWatchedBodyCount", mapOf("count" to count)) else strings.t("mediaPlayerPage.markSeasonWatchedBody")
        seasonArmed = true
        val json = JSONObject()
            .put("eyebrow", strings.t("mediaPlayerPage.markSeasonWatchedTitle"))
            .put("focus", "season-yes")
            .put("title", top.extras?.optString("title").orEmpty())
            .put("body", JSONObject().put("t", "msg").put("text", body))
            .put("bar", JSONObject().put("buttons", org.json.JSONArray()
                .put(JSONObject().put("l", strings.t("mediaPlayerPage.cancel")).put("k", "close"))
                .put(JSONObject().put("l", strings.t("mediaPlayerPage.markWatched")).put("k", "season-yes").put("p", true))))
        NativeHomePlugin.instance?.showManageJson(json.toString())
    }

    private fun seasonKey(context: Context, key: String) {
        seasonArmed = false
        NativeHomePlugin.instance?.showManageJson(null)
        menuClosedAt = System.currentTimeMillis()
        if (key != "season-yes") return
        val top = synchronized(stack) { stack.lastOrNull() } ?: return
        val before = writesState(top)
        val r = ItemWrites.reduce(before, WriteEvent.SeasonConfirmed)
        writesCur = r.state
        runEffects(context, top, r.effects, "act~watched:${top.key}")
    }

    /** A season pill (`season:<key>`) swaps the page in place; the Show pill (`show:<key>`) opens the show on top. */
    private fun tab(context: Context, tab: String) {
        val target = tab.substringAfter(":", "")
        if (target.isEmpty() || busy) return
        val replace = tab.startsWith("season:")
        busy = true
        Thread {
            try {
                val server = stack.lastOrNull()?.serverId
                // The page is up at once from the quick build; the full one (related rows, extras) replaces it behind it, as for a card open.
                // Settings > Title pages > Focus next episode: a season pill lands on the first unwatched episode instead of staying on the pill
                val nextEpisode = replace && try { NativeSettings(AppPrefs(context)).player().optBoolean("focusNextEpisode", true) } catch (_: Exception) { true }
                val ok = open(context, target, server, replace = replace, focus = if (nextEpisode) null else "tab~$tab", quick = true)
                if (ok && lastWasItem) Thread {
                    try { if (synchronized(stack) { stack.lastOrNull()?.key } == target) open(context, target, server, replace = true, refresh = true) } catch (e: Exception) { android.util.Log.w("NativeNav", "full build of $target failed: ${SpLog.msg(e)}") }
                }.start()
            } catch (e: Exception) { android.util.Log.w("NativeNav", "tab $tab failed: ${SpLog.msg(e)}"); failed() } finally { busy = false }
        }.start()
    }

    @Volatile private var wantedSpot = ""
    @Volatile private var drawnSpot = ""

    /** Episodes being fetched ahead right now. (What has been fetched is asked of the hold itself: it empties after five minutes and on every watched / progress write.) */
    private val warming = java.util.Collections.synchronizedSet(HashSet<String>())
    /** The episode drawn from the season's list only, waiting for its full answer. */
    @Volatile private var lightSpot = ""

    private fun warmEpisodes(context: Context, episode: String) {
        val top = synchronized(stack) { stack.lastOrNull() } ?: return
        val keys = Regex("\"ep~(\\d+)\"").findAll(top.json).map { it.groupValues[1] }.distinct().toList()
        val at = keys.indexOf(episode)
        if (at < 0) return
        val near = (1..4).flatMap { listOf(at + it, at - it) }.filter { it in keys.indices }.map { keys[it] }.filter { !NativeItemExtras.held(it) && warming.add(it) }
        if (near.isEmpty()) return
        Thread { for (k in near) try { NativeItemExtras.fetchItem(context, k, top.serverId, true) } catch (_: Exception) { } finally { warming.remove(k) } }.start()
    }

    /** The episode rail spotlights as the remote moves: the page is drawn again for the episode in focus, straight away, and again until it has caught up. */
    private fun spotlight(context: Context, episode: String) {
        wantedSpot = episode
        if (!spotRunning.compareAndSet(false, true)) return // the worker running takes this one up when it is done
        Thread {
            var tried = ""
            try {
                // only the newest card is ever built: the ones passed over meanwhile are skipped, and the last one is never lost
                while (wantedSpot != tried) {
                    var waited = 0
                    while (busy && waited < 20_000) { Thread.sleep(40); waited += 40 }
                    val want = wantedSpot
                    tried = want
                    if (busy) { tried = ""; continue } // still not free: this card is still owed its text
                    if (want == drawnSpot && (want != lightSpot || !NativeItemExtras.held(want))) continue
                    val top = synchronized(stack) { stack.lastOrNull() } ?: break
                    if (!top.json.contains("\"ep~$want\"")) continue // another page is up
                    warmEpisodes(context, want)
                    // never wait on the server to change the text: draw what the season's list knows, then again when the episode's answer is in
                    val light = !NativeItemExtras.held(want)
                    lightSpot = if (light) want else ""
                    busy = true
                    try { open(context, top.key, top.serverId, replace = true, focus = "ep~$want", spotlight = want, keepFocus = true, quick = true, light = light) } finally { busy = false }
                    if (light) Thread {
                        try {
                            if (NativeItemExtras.fetchItem(context, want, top.serverId, true) != null && wantedSpot == want) spotlight(context, want)
                        } catch (e: Exception) { android.util.Log.w("NativeNav", "episode $want failed: ${SpLog.msg(e)}") }
                    }.start()
                }
            } catch (e: Exception) { android.util.Log.w("NativeNav", "spotlight $wantedSpot failed: ${SpLog.msg(e)}") }
            finally {
                spotRunning.set(false)
                // it moved, or the full answer came in, as the worker was leaving
                if (wantedSpot != tried || (lightSpot.isNotEmpty() && lightSpot == wantedSpot && NativeItemExtras.held(lightSpot))) spotlight(context, wantedSpot)
            }
        }.start()
    }

    private val spotRunning = java.util.concurrent.atomic.AtomicBoolean(false)

    /** Shuffle a show or season: its episodes in random order as the player's queue (the page's `shuffle` option did the same from its own loads). */
    /** Radio on an artist / album / track: the server's mix (the item's own top tracks, then similar artists') played in order. */
    private fun radio(context: Context, key: String) {
        val activity = NativeHomePlugin.instance?.activity ?: return
        if (busy) return
        busy = true
        val serverId = stack.lastOrNull()?.serverId
        Thread {
            try {
                val q = serverId?.let { "server=" + java.net.URLEncoder.encode(it, "UTF-8") } ?: ""
                val rows = NativeItemExtras.routes(context).handle("/api/media-player/item/" + java.net.URLEncoder.encode(key, "UTF-8") + "/radio", "GET", q, JSONObject(), setOf("all"))?.optJSONArray("items")
                val ids = (0 until (rows?.length() ?: 0)).mapNotNull { com.servermanagerportal.mediaplayer.data.Js.str(rows!!.optJSONObject(it)?.opt("ratingKey")).takeIf { k -> k.isNotEmpty() } }
                if (ids.isEmpty()) { android.util.Log.i("NativeNav", "no radio for $key"); return@Thread }
                val intent = PlayerLauncher.intent(context, ids[0], serverId, 0L, null, true, false, ids) ?: return@Thread
                activity.runOnUiThread {
                    PlayerBridge.get().setPlayerForeground(true)
                    activity.startActivity(intent)
                    activity.overridePendingTransition(0, 0)
                }
            } catch (e: Exception) { android.util.Log.w("NativeNav", "radio $key failed: " + SpLog.msg(e)); failed() }
            finally { busy = false }
        }.start()
    }

    private fun shuffle(context: Context, key: String) {
        val activity = NativeHomePlugin.instance?.activity ?: return
        if (busy) return
        busy = true
        val serverId = stack.lastOrNull()?.serverId
        Thread {
            try {
                val routes = NativeItemExtras.routes(context)
                val q = serverId?.let { "server=" + java.net.URLEncoder.encode(it, "UTF-8") } ?: ""
                fun children(k: String) = routes.handle("/api/media-player/item/" + java.net.URLEncoder.encode(k, "UTF-8"), "GET", q, JSONObject(), setOf("all"))?.optJSONArray("children")
                val episodes = ArrayList<String>()
                fun collect(rows: org.json.JSONArray?) {
                    for (i in 0 until (rows?.length() ?: 0)) {
                        val r = rows!!.optJSONObject(i) ?: continue
                        val id = com.servermanagerportal.mediaplayer.data.Js.str(r.opt("ratingKey"))
                        when (r.optString("type")) {
                            "episode", "track" -> episodes.add(id)
                            "season" -> if (id.isNotEmpty() && com.servermanagerportal.mediaplayer.data.Js.number(r.opt("index")) != -1.0) collect(children(id))
                            "album" -> if (id.isNotEmpty()) collect(children(id))
                        }
                    }
                }
                collect(children(key))
                episodes.shuffle()
                if (episodes.isEmpty()) { android.util.Log.i("NativeNav", "nothing to shuffle in $key"); return@Thread }
                val intent = PlayerLauncher.intent(context, episodes[0], serverId, 0L, null, true, false, episodes)
                if (intent == null) return@Thread
                activity.runOnUiThread {
                    PlayerBridge.get().setPlayerForeground(true)
                    activity.startActivity(intent)
                    PlayerLauncher.prefetchRelated(context, intent)
                    activity.overridePendingTransition(0, 0)
                }
            } catch (e: Exception) { android.util.Log.w("NativeNav", "shuffle $key failed: ${SpLog.msg(e)}") } finally { busy = false }
        }.start()
    }

    /** "Play next": titles queued from the menu; the next title you play takes them as its queue (the player's next / previous follow it). */
    private val playNextQueue = java.util.ArrayList<String>()

    private fun takeQueue(key: String): List<String>? = synchronized(playNextQueue) {
        if (playNextQueue.isEmpty()) null else (listOf(key) + playNextQueue.filter { it != key }).also { playNextQueue.clear() }
    }

    @Volatile private var menuOpen = false
    @Volatile private var menuActs: List<String> = emptyList()
    @Volatile private var isAdminCache: Boolean? = null

    @Volatile private var menuClosedAt = 0L

    private fun closeMenu() {
        menuOpen = false
        menuClosedAt = System.currentTimeMillis()
        NativeHomePlugin.instance?.showMenuJson(null)
    }

    // ---- the context menu on a Home / grid card (press and hold): the title page's ⋯ menu, drawn over the page that is showing ----
    @Volatile private var homeMenuOpen = false
    private var homeMenuActs: List<String> = emptyList()
    private var homeMenuKey = ""
    private var homeMenuServer: String? = null
    private var homeMenuBrowse = false
    private var homeMenuWatchlisted = false
    private var homeMenuPos = intArrayOf(0, 0)
    /** The top of the stack is a page built only to run a menu pick for a card on Home / a grid: nothing of it is on screen. */
    @Volatile private var ghost = false
    /** A Home menu row that needs the title (Manage, Play version...) is being built: the menu stays on screen, rows swap in place once it is ready. */
    @Volatile private var homeMenuPending = false
    /** The Home menu's page work is under way (the focus guard leaves the remote alone meanwhile; the card gets it back at the end). */
    /** The menu is loading or has just closed and the card is about to get the remote back: the guard must not read that gap as lost focus (it opened the side menu). */
    @Volatile private var homeMenuHoldUntil = 0L
    /** A screen that shows its own menu over Home (What to Watch) keeps the focus guard quiet for [ms] while the menu changes. */
    @JvmStatic fun holdFocusGuard(ms: Long) { homeMenuHoldUntil = System.currentTimeMillis() + ms }
    @JvmStatic val ghostBusy: Boolean get() = ghost || homeMenuPending || homeMenuOpen || System.currentTimeMillis() < homeMenuHoldUntil

    private fun homeMenuClose(refocus: Boolean = true) {
        homeMenuOpen = false
        homeMenuHoldUntil = System.currentTimeMillis() + 1500
        NativeHomePlugin.instance?.showMenuJson(null)
        // the remote goes back to the card the menu was opened from (the menu's own close hands it to the title page, which is not showing)
        if (refocus) android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ if (!active) { if (homeMenuBrowse) NativeHomePlugin.instance?.focusBrowseKey(NativeBrowse.lastCard) else NativeHomePlugin.instance?.focusPosNative(homeMenuPos[0], homeMenuPos[1]) } }, 80)
    }

    private fun homeMenu(context: Context, key: String, browse: Boolean, continueWatching: Boolean = false) {
        val server = NativeHero.item(key)?.optString("serverId")?.ifEmpty { null }
        homeMenuPos = NativeHomePlugin.instance?.homePosNative() ?: intArrayOf(0, 0)
        homeMenuHoldUntil = System.currentTimeMillis() + 4000
        Thread {
            try {
                // a movie / show has its page model; an episode or season (Continue Watching, Recently Added) is built from the item itself
                var extras = NativeItemExtras.build(context, key, server, true)
                var input = extras?.optJSONObject("actionsInput")
                if (extras == null || input == null) {
                    val it = NativeItemExtras.fetchItem(context, key, server, false)?.optJSONObject("item") ?: run { android.util.Log.i("NativeNav", "home menu: no item $key"); return@Thread }
                    val type = it.optString("type")
                    if (type != "episode" && type != "season") { android.util.Log.i("NativeNav", "home menu: no menu for $type $key"); return@Thread }
                    val offset = Js.number(it.opt("viewOffsetMs")).let { n -> if (n.isNaN()) 0.0 else n }
                    extras = JSONObject().put("itemJson", it).put("title", it.optString("showTitle").ifEmpty { it.optString("title") })
                        .put("logo", Js.str(it.opt("logo")).let { l -> if (l == "null") "" else l }).put("hasAudio", true)
                    input = JSONObject().put("type", type).put("canPlay", type == "episode").put("resumeOffered", offset > 0).put("watchlisted", false).put("watchTogether", false)
                }
                val ex = extras ?: return@Thread; val inp = input ?: return@Thread
                val prefs = AppPrefs(context)
                val strings = Strings.forLocale(context, prefs.get(NativeUserData.dataPrefix() + "discoverUiLocale") ?: "en")
                val admin = isAdminCache ?: try {
                    NativeItemExtras.routes(context).handle("/api/media-player/me", "GET", "", JSONObject(), setOf("all"))?.optBoolean("isAdmin", true) ?: true
                } catch (_: Exception) { true }.also { isAdminCache = it }
                val player = NativeSettings(prefs).player()
                val built = NativeTitleMenu.build(strings, ex, inp, admin, player.optBoolean("allowMenuDelete", true), player.optJSONArray("spoilerShows"), continueWatching)
                homeMenuActs = built.acts; homeMenuKey = key; homeMenuServer = server; homeMenuBrowse = browse
                homeMenuWatchlisted = inp.optBoolean("watchlisted")
                homeMenuOpen = true
                menuPlex = false // the poster's own list is the classic one: its sub-lists match it
                NativeHomePlugin.instance?.showMenuJson(built.json.toString())
            } catch (e: Exception) { android.util.Log.w("NativeNav", "home menu $key failed: ${SpLog.msg(e)}") }
        }.start()
    }

    /** Press and hold on a Home Trailers card: a small menu over Home (the same panel as a poster's), Watch trailer and Add to / Remove from Watchlist. */
    private fun trailerMenu(context: Context, key: String) {
        homeMenuPos = NativeHomePlugin.instance?.homePosNative() ?: intArrayOf(0, 0)
        homeMenuHoldUntil = System.currentTimeMillis() + 4000
        Thread {
            try {
                val prefs = AppPrefs(context)
                val strings = Strings.forLocale(context, prefs.get(NativeUserData.dataPrefix() + "discoverUiLocale") ?: "en")
                val onList = NativeHomeTrailers.onWatchlist(context, key)
                val items = org.json.JSONArray(); val acts = ArrayList<String>()
                fun row(k: String, label: String, act: String, icon: String) {
                    items.put(JSONObject().put("k", k).put("label", label).put("icon", NativeTitleMenu.icon(icon)).put("chev", false).put("dis", false).put("sub", false).put("cur", false).apply { if (k == "pill") put("primary", true) })
                    acts.add(act)
                }
                row("pill", strings.t("mediaPlayerPage.watchTrailer"), "trailer-play", "play")
                row("row", strings.t(if (onList) "mediaPlayerPage.removeFromWatchlist" else "mediaPlayerPage.addToWatchlist"), "trailer-watchlist", if (onList) "bookmark-check" else "bookmark")
                val title = NativeHomePlugin.instance?.let { _ -> NativeHomeTrailers.title(key) }.orEmpty()
                homeMenuActs = acts; homeMenuKey = key; homeMenuServer = null; homeMenuBrowse = false; homeMenuWatchlisted = onList
                homeMenuOpen = true
                NativeHomePlugin.instance?.showMenuJson(JSONObject().put("title", title).put("server", "").put("logoUrl", "").put("logoData", "").put("items", items).toString())
            } catch (e: Exception) { android.util.Log.w("NativeNav", "trailer menu $key failed: ${SpLog.msg(e)}") }
        }.start()
    }

    private fun trailerMenuPick(context: Context, act: String) {
        val key = homeMenuKey; val add = !homeMenuWatchlisted
        if (act == "trailer-play") { homeMenuClose(refocus = false); playHomeTrailer(context, key); return }
        homeMenuClose()
        Thread {
            try {
                val guid = NativeHomeTrailers.guid(key).ifEmpty { return@Thread }
                val ok = NativeItemExtras.routes(context).handle("/api/media-player/watchlist", "POST", "", JSONObject().put("guid", guid).put("remove", !add), setOf("all")) != null
                if (ok) NativeBoot.watchlistChanged(context, "", add)
                val a = NativeHomePlugin.instance?.activity ?: return@Thread
                val strings = Strings.forLocale(context, AppPrefs(context).get(NativeUserData.dataPrefix() + "discoverUiLocale") ?: "en")
                a.runOnUiThread { AppToast.show(a, strings.t(if (!ok) "mediaPlayerPage.actionError" else if (add) "mediaPlayerPage.addedToWatchlist" else "mediaPlayerPage.removedFromWatchlist"), !ok) }
            } catch (e: Exception) { android.util.Log.w("NativeNav", "trailer watchlist failed: ${SpLog.msg(e)}") }
        }.start()
    }

    /** ⋯ / held poster → Add to Continue Watching: Plex gets the resume point, then Home's row shows the card at once. Off the main thread. */
    private fun addToContinueWatching(context: Context, key: String, server: String?) {
        val done = try {
            val q = server?.let { "server=" + java.net.URLEncoder.encode(it, "UTF-8") } ?: ""
            NativeItemExtras.routes(context).handle("/api/media-player/progress/$key", "POST", q, JSONObject(), setOf("all"))
        } catch (e: Exception) { android.util.Log.w("NativeNav", "add to continue watching $key failed: ${SpLog.msg(e)}"); null }
        if (done != null) NativeBoot.playbackStopped(done.optString("ratingKey"), done.optLong("timeMs"), done.optLong("durationMs"), false, server.orEmpty())
        val a = NativeHomePlugin.instance?.activity ?: return
        val strings = Strings.forLocale(context, AppPrefs(context).get(NativeUserData.dataPrefix() + "discoverUiLocale") ?: "en")
        a.runOnUiThread { AppToast.show(a, strings.t(if (done != null) "mediaPlayerPage.addedToContinueWatching" else "mediaPlayerPage.actionError"), done == null) }
    }

    private fun homeMenuPick(context: Context, row: Int, sub: String) {
        val act = homeMenuActs.getOrNull(row) ?: return
        if (act == "noop") return
        if (act.startsWith("trailer-")) { trailerMenuPick(context, act); return }
        val key = homeMenuKey; val server = homeMenuServer
        // rows that are submenus or need the page (manage, collections, pickers, details...): the title page opens and shows its own menu
        val direct = act == "play" || act == "start-over" || act == "cw-remove" || act == "cw-add" || act == "stars" || act == "watchlist" || act == "watched:1" || act == "watched:0" || act == "play-next" || act.startsWith("open:")
        if (direct) homeMenuClose(refocus = act != "play" && act != "start-over" && !act.startsWith("open:"))
        if (!direct) {
            // the menu stays where it is: what the row opens (a sub-list, a picker, a dialog) takes its place once the title is ready
            homeMenuOpen = false
            homeMenuPending = true
            val browse = homeMenuBrowse; val acts = homeMenuActs; val pos = homeMenuPos
            Thread {
                try {
                    val built = open(context, key, server, quick = true, silent = true)
                    if (!homeMenuPending) { // Back closed the menu while the title was loading
                        if (built) synchronized(stack) { if (stack.isNotEmpty() && stack.last().key == key) stack.removeAt(stack.size - 1) }
                        if (!active) restoreInterceptor()
                        return@Thread
                    }
                    if (!built) { homeMenuPending = false; homeMenuClose(); return@Thread }
                    ghost = true
                    homeMenuPending = false
                    menuActs = acts
                    menuPick(context, row, sub)
                    // the page behind the pick goes once what the pick opened (a list, a dialog, a card) is closed
                    var idle = 0; val t0 = System.currentTimeMillis()
                    while (idle < 3 || System.currentTimeMillis() - t0 < 1500) {
                        Thread.sleep(400)
                        val busyNow = pickerOpen || manageOpen || infoOpen || deleteArmed || seasonArmed || failRetry != null || busy || menuOpen || NativeChrome.menuOpen
                        idle = if (busyNow) 0 else idle + 1
                        if (!ghost) return@Thread
                    }
                    synchronized(stack) { if (ghost && stack.isNotEmpty() && stack.last().key == key) stack.removeAt(stack.size - 1) }
                    ghost = false
                    android.os.Handler(android.os.Looper.getMainLooper()).post {
                        if (!active) restoreInterceptor() // Home's own card hook again (the title page's would ignore everything with no page)
                        if (!active) { if (browse) NativeHomePlugin.instance?.focusBrowseKey(NativeBrowse.lastCard) else NativeHomePlugin.instance?.focusPosNative(pos[0], pos[1]) }
                    }
                } catch (e: Exception) { android.util.Log.w("NativeNav", "home menu act $act on $key failed: ${SpLog.msg(e)}"); ghost = false; if (homeMenuPending) { homeMenuPending = false; homeMenuClose() } }
            }.start()
            return
        }
        val q = server?.let { "server=" + java.net.URLEncoder.encode(it, "UTF-8") } ?: ""
        val enc = java.net.URLEncoder.encode(key, "UTF-8").replace("+", "%20")
        when {
            act == "play" -> playFromHome(context, key, server)
            act == "start-over" -> play(context, key, 0L)
            act == "play-next" -> synchronized(playNextQueue) { playNextQueue.remove(key); playNextQueue.add(0, key) }
            act.startsWith("open:") -> { fromBrowse = homeMenuBrowse; fromCardKey = ""; openTitle(context, act.removePrefix("open:")) }
            else -> Thread {
                try {
                    val routes = NativeItemExtras.routes(context)
                    when {
                        act == "cw-remove" -> {
                            // Plex's own remove (then progress cleared, see PlexWrites.removeProgress); the card leaves the row at once
                            routes.handle("/api/media-player/progress/$enc", "DELETE", q, JSONObject(), setOf("all"))
                            NativeBoot.watchedChanged(key)
                        }
                        act == "cw-add" -> addToContinueWatching(context, key, server)
                        act == "stars" -> routes.handle("/api/media-player/item/$enc/rate", "POST", q, JSONObject().put("rating", if (sub == "clear") 0 else (sub.toIntOrNull() ?: return@Thread) * 2), setOf("all"))
                        act == "watchlist" -> {
                            val add = !homeMenuWatchlisted
                            if (routes.handle("/api/media-player/watchlist", "POST", "", JSONObject().put("ratingKey", key).put("serverId", server ?: "").put("remove", !add), setOf("all")) != null) {
                                NativeItemExtras.setWatchlisted(key, add)
                                if (!add) NativeBrowse.watchlistRemoved(context, key)
                                NativeBoot.watchlistChanged(context, key, add)
                            }
                        }
                        else -> {
                            val on = act.endsWith("1")
                            val page = if (active) synchronized(stack) { stack.lastOrNull() } else null
                            if (page != null) {
                                val st = writesState(page)
                                repaint(context, page, st.copy(episodes = st.episodes.map { e -> if (e.key == key) e.copy(watched = on, viewOffsetMs = 0) else e },
                                    focusedEpisode = st.focusedEpisode?.let { e -> if (e.key == key) e.copy(watched = on, viewOffsetMs = 0) else e }), "")
                            }
                            routes.handle("/api/media-player/" + (if (on) "scrobble" else "unscrobble") + "/" + key, "POST", q, JSONObject(), setOf("all"))
                            if (page != null && synchronized(stack) { stack.lastOrNull()?.key } == page.key) open(context, page.key, page.serverId, replace = true, refresh = true, spotlight = page.extras?.optString("spotlight").orEmpty())
                        }
                    }
                } catch (e: Exception) { android.util.Log.w("NativeNav", "home menu $act on $key failed: ${SpLog.msg(e)}") }
            }.start()
        }
    }

    /** The ⋯ button: the native copy of the web context sheet, its rows built from the page's own state (see [NativeTitleMenu]). */
    private fun menu(context: Context) {
        val top = synchronized(stack) { stack.lastOrNull() } ?: return
        val plugin = NativeHomePlugin.instance ?: return
        val extras = top.extras ?: return
        val input = top.actions ?: return
        Thread {
            try {
                val prefs = AppPrefs(context)
                val locale = prefs.get(NativeUserData.dataPrefix() + "discoverUiLocale") ?: "en"
                val strings = Strings.forLocale(context, locale)
                val admin = isAdminCache ?: try {
                    NativeItemExtras.routes(context).handle("/api/media-player/me", "GET", "", JSONObject(), setOf("all"))?.optBoolean("isAdmin", true) ?: true
                } catch (_: Exception) { true }.also { isAdminCache = it }
                val allowDelete = NativeSettings(prefs).player().optBoolean("allowMenuDelete", true)
                val plex = plexMenu(context)
                val built = NativeTitleMenu.build(strings, extras, input, admin, allowDelete, NativeSettings(prefs).player().optJSONArray("spoilerShows"), plex = plex, versionLabel = if (plex) versionLabel(prefs, extras) else "")
                menuActs = built.acts
                menuOpen = true
                menuPlex = plex
                plugin.showMenuJson(built.json.toString())
            } catch (e: Exception) { android.util.Log.w("NativeNav", "menu failed: ${SpLog.msg(e)}") }
        }.start()
    }

    /** Settings → Plex More Context Menu: the ⋯ list and its sub-lists float like the official Plex app's. */
    private fun plexMenu(context: Context) = NativeSettings(AppPrefs(context)).player().optBoolean("plexMoreMenu", false)

    /** The ⋯ list's sub-lists, in the same look as the list itself. */
    @Volatile private var menuPlex = false

    private fun showSubMenu(context: Context, json: JSONObject) {
        if (menuPlex) json.put("plex", true)
        NativeHomePlugin.instance?.showMenuJson(json.toString())
    }

    /** The version that would play, as the Plex list shows it under "Watch version". */
    private fun versionLabel(prefs: AppPrefs, extras: JSONObject): String {
        val item = extras.optJSONObject("itemJson") ?: return ""
        val versions = item.optJSONArray("versions") ?: return ""
        val at = com.servermanagerportal.mediaplayer.data.PlayerMemory(prefs, NativeUserData.dataPrefix()).readVersionChoice(item.optString("ratingKey"), item.optString("type"), null, versions.length()) ?: 0
        val v = versions.optJSONObject(at) ?: return ""
        return v.optString("label").takeIf { it != "null" }.orEmpty().ifEmpty { v.optString("resolution").takeIf { it != "null" }.orEmpty().uppercase() }
    }

    private fun rateMenu(context: Context) {
        val top = synchronized(stack) { stack.lastOrNull() } ?: return
        val strings = Strings.forLocale(context, AppPrefs(context).get(NativeUserData.dataPrefix() + "discoverUiLocale") ?: "en")
        val built = NativeTitleMenu.rateList(strings, top.extras?.optJSONObject("itemJson")?.optDouble("userRating", 0.0) ?: 0.0)
        menuActs = built.acts
        menuOpen = true
        showSubMenu(context, built.json)
    }

    /** A row of the menu was picked: [row] is its index, [sub] the star ("1".."5" / "clear") for the rating row. */
    private fun menuPick(context: Context, row: Int, sub: String) {
        val act = menuActs.getOrNull(row) ?: return
        val top = synchronized(stack) { stack.lastOrNull() } ?: return
        if (act == "manage") { manageMenu(context); return }
        if (act == "collection") { collectionMenu(context); return }
        if (act == "rate") { rateMenu(context); return }
        if (act == "main") { menu(context); return }
        if (act == "details") { details(context, fromMenu = true); return }
        if (act == "file-info") { fileInfo(context, fromMenu = true); return }
        if (act == "noop") return
        if (act == "close") { closeMenu(); return }
        closeMenu()
        if (act.startsWith("pk:")) { applyPick(context, act.removePrefix("pk:")); return }
        when {
            act == "play" -> play(context, top.key, ask = true)
            act == "start-over" -> play(context, top.key, 0L)
            act == "cw-add" -> {
                // on a season page it is the episode in focus, as with Mark watched
                val target = writesState(top).focusedEpisode?.key ?: top.key
                Thread { addToContinueWatching(context, target, top.serverId) }.start()
            }
            act == "stars" -> rate(context, if (sub == "clear") 0 else (sub.toIntOrNull() ?: return) * 2)
            act == "watchlist" -> write(context, "watchlist", "act~more:${top.key}")
            act == "watched:1" || act == "watched:0" -> setWatched(context, act.endsWith("1"))
            act.startsWith("open:") -> openTitle(context, act.removePrefix("open:"))
            act.startsWith("spoiler:") -> spoiler(context, act.removePrefix("spoiler:"))
            act == "play-next" -> synchronized(playNextQueue) { playNextQueue.remove(top.key); playNextQueue.add(0, top.key); android.util.Log.i("NativeNav", "queued ${top.key} to play next") }
            act == "refresh" -> refresh(context)
            act.startsWith("srv:") -> openOtherServer(context, act.removePrefix("srv:"))
            act.startsWith("coll:") -> addToCollection(context, act.removePrefix("coll:"))
            act == "collnew" -> createCollection(context)
            act == "play-version" -> picker(context, "version")
            act == "audio" -> picker(context, "audio")
            act == "subtitles" -> picker(context, "subtitles")
            act == "manage" -> manageMenu(context)
            act.startsWith("manage-") -> openManage(context, act.removePrefix("manage-"))
            act == "analyze" -> analyze(context)
            act == "delete" -> deleteConfirm(context)
            act == "details" -> details(context)
            act == "file-info" -> fileInfo(context)
            act == "season-watched" -> seasonWatched(context)
            act == "watch-together" -> watchTogether(context, top.key)
            else -> android.util.Log.w("NativeNav", "menu row '$act' has no action")
        }
    }

    @Volatile private var manageOpen = false
    private var manage: NativeManage? = null

    /** Edit metadata / Change artwork / Fix match / Play history: the native Manage dialog over the page; a change reloads the page on close. */
    private fun openManage(context: Context, view: String) {
        val top = synchronized(stack) { stack.lastOrNull() } ?: return
        val item = top.extras?.optJSONObject("itemJson") ?: return
        val m = NativeManage(context, view, top.key.removePrefix("person:"), top.serverId, item, top.extras?.optString("title").orEmpty(), top.extras?.optString("logo").orEmpty()) { changed ->
            manageOpen = false
            manage = null
            menuClosedAt = System.currentTimeMillis()
            if (changed) Thread {
                try {
                    Thread.sleep(if (view == "match") 2500 else 0)
                    open(context, top.key, top.serverId, replace = true, focus = "act~more:${top.key}", spotlight = top.extras?.optString("spotlight").orEmpty())
                } catch (e: Exception) { android.util.Log.w("NativeNav", "reload after manage failed: ${SpLog.msg(e)}") }
            }.start()
        }
        manage = m
        manageOpen = true
        m.open()
    }

    @Volatile private var pickerOpen = false
    @Volatile private var pickerKind = ""
    @Volatile private var pickerOpenedAt = 0L

    private fun closePicker() {
        pickerOpen = false
        NativeHomePlugin.instance?.showDialogJson(null)
    }

    /** Play version / Select Audio / Select Subtitles: a list over the page (the web's dialog), rows from the play route's own answer. */
    private fun picker(context: Context, kind: String) {
        val top = synchronized(stack) { stack.lastOrNull() } ?: return
        Thread {
            try {
                val prefs = AppPrefs(context)
                val strings = Strings.forLocale(context, prefs.get(NativeUserData.dataPrefix() + "discoverUiLocale") ?: "en")
                val q = top.serverId?.let { "server=" + java.net.URLEncoder.encode(it, "UTF-8") } ?: ""
                val play = NativeItemExtras.routes(context).handle("/api/media-player/play/" + top.key, "GET", q, JSONObject(), setOf("all")) ?: return@Thread
                val item = top.extras?.optJSONObject("itemJson")
                val memory = com.servermanagerportal.mediaplayer.data.PlayerMemory(prefs, NativeUserData.dataPrefix())
                val saved = memory.readAvChoice(item?.optString("grandparentRatingKey")?.takeIf { it != "null" }.orEmpty().ifEmpty { item?.optString("parentRatingKey")?.takeIf { it != "null" }.orEmpty() }, top.key)
                val resolved = memory.resolve(saved, com.servermanagerportal.mediaplayer.data.PlayerMemory.tracks(play.optJSONArray("audioTracks")), com.servermanagerportal.mediaplayer.data.PlayerMemory.tracks(play.optJSONArray("subtitles")))
                val items = org.json.JSONArray(); val acts = ArrayList<String>()
                fun row(label: String, act: String, icon: String, cur: Boolean = false) { items.put(JSONObject().put("k", "row").put("label", label).put("icon", if (icon.isEmpty()) "" else NativeTitleMenu.icon(icon)).put("chev", false).put("dis", false).put("sub", false).put("cur", cur).put("tick", cur)); acts.add(act) }
                row(strings.t("mediaPlayerPage.back"), "main", "chevron-left")
                when (kind) {
                    "version" -> { val v = play.optJSONArray("versions") ?: org.json.JSONArray(); for (i in 0 until v.length()) row(v.optJSONObject(i)?.optString("label").orEmpty().ifEmpty { "Version ${i + 1}" }, "pk:v:$i", "") }
                    "audio" -> { val curId = resolved["audioStreamId"] ?: play.optString("audioStreamId"); val a = play.optJSONArray("audioTracks") ?: org.json.JSONArray(); for (i in 0 until a.length()) { val id = a.getJSONObject(i).optString("id"); row(a.getJSONObject(i).optString("label"), "pk:a:$id", "", id == curId) } }
                    else -> { val curId = resolved["subtitleStreamId"] ?: play.optString("subtitleStreamId").ifEmpty { "0" }; row(strings.t("mediaPlayerPage.subtitlesOff"), "pk:s:0", "", curId == "0")
                        val a = play.optJSONArray("subtitles") ?: org.json.JSONArray(); for (i in 0 until a.length()) { val id = a.getJSONObject(i).optString("id"); row(a.getJSONObject(i).optString("label"), "pk:s:$id", "", id == curId) } }
                }
                menuActs = acts
                menuOpen = true
                showSubMenu(context, JSONObject().put("title", top.extras?.optString("title").orEmpty()).put("server", strings.t(if (kind == "audio") "mediaPlayerPage.selectAudio" else if (kind == "subtitles") "mediaPlayerPage.selectSubtitles" else "mediaPlayerPage.playVersion").trimEnd('…')).put("logoUrl", top.extras?.optString("logo").orEmpty()).put("logoData", "").put("items", items))
            } catch (e: Exception) { android.util.Log.w("NativeNav", "picker $kind failed: ${SpLog.msg(e)}") }
        }.start()
    }

    private fun pickerPick(context: Context, key: String) {
        if (!pickerOpen) return
        if (System.currentTimeMillis() - pickerOpenedAt < 600) return // the Select key-up that opened it
        val k = key.removePrefix("pk~")
        closePicker()
        applyPick(context, k)
    }

    /** A version / audio / subtitle row was picked (from the menu sub-list or a dialog): [k] is "v:i", "a:id" or "s:id". */
    private fun applyPick(context: Context, k: String) {
        val top = synchronized(stack) { stack.lastOrNull() } ?: return
        when {
            k == "back" || k == "close" -> Unit
            k.startsWith("v:") -> play(context, top.key, null, PlayerLauncher.Picks(k.removePrefix("v:").toIntOrNull(), null, null))
            k.startsWith("a:") || k.startsWith("s:") -> Thread {
                try {
                    val prefs = AppPrefs(context)
                    val q = top.serverId?.let { "server=" + java.net.URLEncoder.encode(it, "UTF-8") } ?: ""
                    val play = NativeItemExtras.routes(context).handle("/api/media-player/play/" + top.key, "GET", q, JSONObject(), setOf("all")) ?: return@Thread
                    val item = top.extras?.optJSONObject("itemJson")
                    val show = item?.optString("grandparentRatingKey")?.takeIf { it != "null" }.orEmpty().ifEmpty { item?.optString("parentRatingKey")?.takeIf { it != "null" }.orEmpty() }
                    val memory = com.servermanagerportal.mediaplayer.data.PlayerMemory(prefs, NativeUserData.dataPrefix())
                    val aT = com.servermanagerportal.mediaplayer.data.PlayerMemory.tracks(play.optJSONArray("audioTracks"))
                    val sT = com.servermanagerportal.mediaplayer.data.PlayerMemory.tracks(play.optJSONArray("subtitles"))
                    val saved = memory.readAvChoice(show, top.key)
                    val resolved = memory.resolve(saved, aT, sT)
                    val audio = if (k.startsWith("a:")) k.removePrefix("a:") else resolved["audioStreamId"] ?: play.optString("audioStreamId")
                    val sub = if (k.startsWith("s:")) k.removePrefix("s:") else resolved["subtitleStreamId"] ?: play.optString("subtitleStreamId").ifEmpty { "0" }
                    memory.writeAvChoiceFromTracks(show, top.key, audio, sub, aT, sT)
                    android.util.Log.i("NativeNav", "tracks for ${top.key}: audio=$audio sub=$sub")
                    open(context, top.key, top.serverId, replace = true, focus = "act~more:${top.key}", spotlight = top.extras?.optString("spotlight").orEmpty())
                } catch (e: Exception) { android.util.Log.w("NativeNav", "track pick failed: ${SpLog.msg(e)}") }
            }.start()
        }
    }

    /** Manage ›: the web's sub-list (edit metadata, artwork, fix match, refresh, analyze, play history). */
    private fun manageMenu(context: Context) {
        val top = synchronized(stack) { stack.lastOrNull() } ?: return
        val plugin = NativeHomePlugin.instance ?: return
        val strings = Strings.forLocale(context, AppPrefs(context).get(NativeUserData.dataPrefix() + "discoverUiLocale") ?: "en")
        val type = top.actions?.optString("type").orEmpty()
        val items = org.json.JSONArray(); val acts = ArrayList<String>()
        fun row(label: String, act: String, icon: String) { items.put(JSONObject().put("k", "row").put("label", label).put("icon", NativeTitleMenu.icon(icon)).put("chev", false).put("dis", false).put("sub", false).put("cur", false)); acts.add(act) }
        row(strings.t("mediaPlayerPage.back"), "main", "chevron-left")
        row(strings.t("mediaPlayerPage.manageEditMetadata"), "manage-edit", "pencil")
        row(strings.t("mediaPlayerPage.manageChangeArtwork"), "manage-artwork", "image")
        if (type == "movie" || type == "show") row(strings.t("mediaPlayerPage.manageFixMatch"), "manage-match", "link-2")
        row(strings.t("mediaPlayerPage.refreshMetadata"), "refresh", "refresh-cw")
        row(strings.t("mediaPlayerPage.manageAnalyze"), "analyze", "activity")
        row(strings.t("mediaPlayerPage.managePlayHistory"), "manage-history", "history")
        // the Plex list keeps Delete in here
        if (plexMenu(context) && NativeSettings(AppPrefs(context)).player().optBoolean("allowMenuDelete", true)) row(strings.t("mediaPlayerPage.delete"), "delete", "trash-2")
        menuActs = acts
        menuOpen = true
        showSubMenu(context, JSONObject().put("title", top.extras?.optString("title").orEmpty()).put("server", "").put("logoUrl", top.extras?.optString("logo").orEmpty()).put("logoData", "").put("items", items))
    }

    /** A read-only sub-list of the context menu (More details, File Info): a Back row, then caption + text blocks. */
    private fun textMenu(title: String, logo: String, heading: String, blocks: List<Pair<String, String>>, strings: com.servermanagerportal.mediaplayer.data.Strings, fromMenu: Boolean) {
        val plugin = NativeHomePlugin.instance ?: return
        val items = org.json.JSONArray(); val acts = ArrayList<String>()
        items.put(JSONObject().put("k", "row").put("label", strings.t("mediaPlayerPage.back")).put("icon", NativeTitleMenu.icon("chevron-left")).put("chev", false).put("dis", false).put("sub", false).put("cur", false)); acts.add(if (fromMenu) "main" else "close") // opened by its own control (the description, the info button), Back just closes it
        for ((cap, text) in blocks) { items.put(JSONObject().put("k", "text").put("label", cap).put("val", text).put("dis", false)); acts.add("noop") }
        menuActs = acts
        menuOpen = true
        val json = JSONObject().put("title", title).put("server", heading).put("logoUrl", logo).put("logoData", "").put("items", items)
        if (fromMenu && NativeHomePlugin.instance != null && menuPlex) json.put("plex", true)
        plugin.showMenuJson(json.toString())
    }

    /** More details: the full description in a box (the web's dialog: title, tagline, summary, Close). */
    private val NL = String(charArrayOf((10).toChar(), (10).toChar()))

    private fun details(context: Context, fromMenu: Boolean = false) {
        val top = synchronized(stack) { stack.lastOrNull() } ?: return
        val strings = Strings.forLocale(context, AppPrefs(context).get(NativeUserData.dataPrefix() + "discoverUiLocale") ?: "en")
        val item = top.extras?.optJSONObject("itemJson")
        val tagline = item?.optString("tagline")?.takeIf { it != "null" }.orEmpty().trim()
        val summary = item?.optString("summary")?.takeIf { it != "null" }.orEmpty().trim().ifEmpty { strings.t("mediaPlayerPage.noDescription") }
        val body = if (tagline.isNotEmpty()) tagline + NL + summary else summary
        textMenu(top.extras?.optString("title").orEmpty(), top.extras?.optString("logo").orEmpty(), strings.t("mediaPlayerPage.moreDetails"), listOf(Pair("", body)), strings, fromMenu)
    }

    /** A review page's buttons: the title's watchlist / watched ones as icon circles, then the Go to Movie pill. */
    private fun reviewActions(input: JSONObject, key: String, strings: Strings, type: String, reveal: String = ""): org.json.JSONArray {
        val all = ItemActions.rows(ItemActions.fromJson(input), key, strings, true)
        val out = org.json.JSONArray()
        for (i in 0 until all.length()) {
            val a = all.getJSONObject(i)
            val id = a.optString("key").substringBefore(':')
            if (id == "watchlist" || id == "watched" || id == "playlist") { if ("act~" + a.optString("key") != reveal) a.remove("label"); out.put(a) }
        }
        val label = if (type == "show") "Go to Show" else "Go to Movie"
        val goto = JSONObject().put("key", "goto:$key").put("primary", false).put("h", 28.34).put("w", 28.34).put("icon", JSONObject().put("v", "film").put("frac", 0.0))
        if ("act~goto:$key" == reveal) goto.put("label", JSONObject().put("t", label))
        out.put(goto)
        return out
    }

    /** A review of the Ratings & Reviews shelf, on a page of its own (the title's cover art and logo beside it). */
    private fun review(context: Context, id: String) {
        val top = synchronized(stack) { stack.lastOrNull() } ?: return
        val extras = top.extras ?: return
        val prefs = AppPrefs(context)
        val strings = Strings.forLocale(context, prefs.get(NativeUserData.dataPrefix() + "discoverUiLocale") ?: "en")
        val rails = extras.optJSONArray("rails") ?: return
        val card = (0 until rails.length()).mapNotNull { rails.optJSONObject(it)?.takeIf { r -> r.optString("kind") == "review" || r.optString("kind") == "discussion" }?.optJSONArray("cards") }
            .flatMap { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } }.firstOrNull { it.optString("key") == id } ?: return
        val settings = NativeSettings(prefs).player()
        val accent = settings.optString("accentColor").let { if (it.matches(Regex("""\d+ \d+ \d+"""))) it else NativeTheme.spaced(NativeTheme.accent) }
        val rgb = accent.trim().split(" ").mapNotNull { it.toIntOrNull() }.takeIf { it.size >= 3 } ?: listOf(245, 197, 24)
        val item = extras.optJSONObject("itemJson")
        val plugin = NativeHomePlugin.instance ?: return
        Thread {
            // the designed 16:9 cover art Home's Heroes rows use (the title's own, else the lookup those rows make); the page's backdrop only when there is none
            var cover = item?.optString("heroArt")?.takeIf { it != "null" }.orEmpty()
            if (cover.isEmpty()) cover = try {
                NativeItemExtras.routes(context).handle("/api/media-player/hero-art", "GET", "keys=" + java.net.URLEncoder.encode(top.key, "UTF-8") + (top.serverId?.let { "&server=" + java.net.URLEncoder.encode(it, "UTF-8") } ?: ""), JSONObject(), setOf("all"))
                    ?.optJSONObject("art")?.optString(top.key).orEmpty()
            } catch (_: Exception) { "" }
            // what people wrote under it (Plex's Comments), asked of the community service while the cover art is found
            val comments = try {
                val st = MirroredPlexState(prefs)
                com.servermanagerportal.mediaplayer.data.CommunityReviews.fetchComments(id, st.clientId(), st.sessionToken().ifEmpty { st.ownerToken() })
            } catch (_: Exception) { emptyList() }
            val rows = org.json.JSONArray()
            comments.forEach { rows.put(JSONObject().put("name", it.user).put("img", it.avatar).put("when", com.servermanagerportal.mediaplayer.data.CommunityReviews.ago(it.date, strings)).put("text", it.text).put("hearts", it.hearts)) }
            card.put("comments", rows)
            val info = JSONObject().put("title", extras.optString("title")).put("logo", extras.optString("logo")).put("backdrop", extras.optString("backdrop"))
                .put("cover", cover).put("summary", extras.optString("summary"))
                .put("verb", strings.t(if (card.optString("kind") == "discussion") "mediaPlayerPage.startedDiscussion" else "mediaPlayerPage.reviewedVerb"))
                .put("commentsTitle", strings.t("mediaPlayerPage.reviewComments")).put("commentsQuiet", strings.t("mediaPlayerPage.reviewCommentsQuiet"))
            val ex = JSONObject(extras.toString())
            val input = top.actions
            if (input != null) ex.put("actions", reviewActions(input, top.key, strings, item?.optString("type").orEmpty(), "act~goto:${top.key}")).put("actionGap", 4.5)
            ex.put("buttonNames", true).remove("focusKey")
            withServerIcon(context, ex, top.key, top.serverId, NativeSettings(AppPrefs(context)).player())
            info.put("focus", "act~goto:${top.key}")
            val accentHex = String.format("#FF%02X%02X%02X", rgb[0], rgb[1], rgb[2])
            val json = com.servermanagerportal.mediaplayer.data.ReviewPage.page(card, info, accentHex, ex).toString()
            if (synchronized(stack) { stack.lastOrNull() } !== top) return@Thread // Back was pressed while it loaded
            val own = JSONObject().put("card", card).put("info", info).put("accent", accentHex).put("reveal", "act~goto:${top.key}")
            synchronized(stack) { stack.lastOrNull()?.returnKey = "rev~$id"; stack.add(Entry(top.key, top.serverId, json, extras.optString("backdrop"), input, ex, false, own)) }
            plugin.showPageJson(json, false, 0, extras.optString("backdrop"))
        }.start()
    }

    @Volatile private var infoOpen = false

    /** File Info (web PlayerFileInfo): file, size, video, audio and subtitle lines for the chosen version. */
    private fun fileInfo(context: Context, fromMenu: Boolean = false) {
        val top = synchronized(stack) { stack.lastOrNull() } ?: return
        val strings = Strings.forLocale(context, AppPrefs(context).get(NativeUserData.dataPrefix() + "discoverUiLocale") ?: "en")
        val item = top.extras?.optJSONObject("itemJson") ?: return
        textMenu(top.extras?.optString("title").orEmpty(), top.extras?.optString("logo").orEmpty(), strings.t("mediaPlayerPage.fileInfo"), fileInfoBlocks(context, item, top.serverId, strings), strings, fromMenu)
    }

    /** The File Info text blocks (caption, text) for a title: summary, release date, server, then file / size / video / audio / subtitle lines of the chosen version. */
    fun fileInfoBlocks(context: Context, item: JSONObject, serverId: String?, strings: com.servermanagerportal.mediaplayer.data.Strings): List<Pair<String, String>> {
        val infos = item.optJSONArray("mediaInfo") ?: org.json.JSONArray()
        val memory = com.servermanagerportal.mediaplayer.data.PlayerMemory(AppPrefs(context), com.servermanagerportal.mediaplayer.data.NativeUserData.dataPrefix())
        val idx = memory.readVersionChoice(item.optString("ratingKey"), item.optString("type"), null, item.optJSONArray("versions")?.length() ?: 0) ?: 0
        val media = infos.optJSONObject(Math.min(Math.max(0, idx), Math.max(0, infos.length() - 1))) ?: infos.optJSONObject(0)
        fun num(v: Any?) = com.servermanagerportal.mediaplayer.data.Js.number(v).let { if (it.isNaN()) 0.0 else it }
        fun mbps(b: Double) = if (b <= 0) "" else String.format(java.util.Locale.US, "%.1f Mbps", if (b >= 100000) b / 1e6 else b / 1000).replace(".0 Mbps", " Mbps")
        fun mbpsFull(b: Double) = if (b <= 0) "" else String.format(java.util.Locale.US, "%.1f Mbps", if (b >= 100000) b / 1e6 else b / 1000)
        fun bytes(n: Double) = if (n >= 1e9) String.format(java.util.Locale.US, "%.2f GB", n / 1e9) else if (n >= 1e6) "${Math.round(n / 1e6)} MB" else if (n >= 1e3) "${Math.round(n / 1e3)} KB" else if (n > 0) "${n.toLong()} B" else ""
        fun title(v: String) = Regex("""\b\w""").replace(v.trim()) { it.value.uppercase() }
        fun videoLine(v: JSONObject?): String {
            if (v == null) return ""
            val dims = if (num(v.opt("width")) > 0 && num(v.opt("height")) > 0) "${num(v.opt("width")).toInt()}x${num(v.opt("height")).toInt()}" else ""
            val fps = v.optString("frameRate").takeIf { it != "null" }.orEmpty().trim()
            val fpsL = if (fps.isEmpty()) "" else if (Regex("fps|p$", RegexOption.IGNORE_CASE).containsMatchIn(fps)) fps else "$fps fps"
            val codec = listOf(v.optString("codec").takeIf { it != "null" }.orEmpty().uppercase(), v.optString("level").takeIf { it != "null" }.orEmpty(), title(v.optString("profile").takeIf { it != "null" }.orEmpty())).filter { it.isNotEmpty() }.joinToString(" ")
            return listOf(dims, fpsL, mbpsFull(num(v.opt("bitrate"))), codec).filter { it.isNotEmpty() }.joinToString(" · ")
        }
        fun audioLine(a: JSONObject): String {
            val lang = a.optString("language").takeIf { it != "null" }.orEmpty().trim()
            val language = if (lang.isNotEmpty() && !Regex("^[a-z]{2,3}$", RegexOption.IGNORE_CASE).matches(lang)) lang else a.optString("displayTitle").takeIf { it != "null" }.orEmpty().substringBefore("(").trim().ifEmpty { lang }
            val layout = a.optString("channelLayout").takeIf { it != "null" }.orEmpty().trim().replace("(", " (").ifEmpty { if (num(a.opt("channels")) > 0) num(a.opt("channels")).toInt().toString() else "" }
            val n = num(a.opt("bitrate"))
            val kbps = if (n > 0) "${if (n >= 100000) Math.round(n / 1000) else Math.round(n)} kbps" else ""
            val sr = num(a.opt("samplingRate"))
            return listOf(language, a.optString("codec").takeIf { it != "null" }.orEmpty().uppercase(), layout, kbps, if (sr > 0) "${sr.toLong()} kHz" else "").filter { it.isNotEmpty() }.joinToString(" · ")
        }
        val files = org.json.JSONArray()
        val parts = media?.optJSONArray("parts") ?: org.json.JSONArray()
        for (p in 0 until parts.length()) {
            val part = parts.optJSONObject(p) ?: continue
            val lines = org.json.JSONArray()
            fun line(l: String, v: String, sel: Boolean = false) { if (v.isNotEmpty()) lines.put(JSONObject().put("l", l).put("v", v).put("sel", sel).put("selLabel", strings.t("mediaPlayerPage.fileInfoSelected"))) }
            line(strings.t("mediaPlayerPage.file"), part.optString("fileName").takeIf { it != "null" }.orEmpty())
            line(strings.t("mediaPlayerPage.size"), listOf(bytes(num(part.opt("size"))), mbps(num(media?.opt("bitrate"))), (part.optString("container").takeIf { it != "null" && it.isNotEmpty() } ?: media?.optString("container")?.takeIf { it != "null" }.orEmpty()).uppercase()).filter { it.isNotEmpty() }.joinToString(" · "))
            line(strings.t("mediaPlayerPage.video"), videoLine(part.optJSONObject("video")).ifEmpty { videoLine(JSONObject().put("width", media?.opt("width")).put("height", media?.opt("height")).put("bitrate", media?.opt("bitrate")).put("codec", media?.opt("videoCodec"))) })
            val audios = part.optJSONArray("audio") ?: org.json.JSONArray()
            val rows = (0 until audios.length()).mapNotNull { audios.optJSONObject(it) }.sortedByDescending { if (it.optBoolean("selected")) 1 else 0 }
            for (a in rows) line(strings.t("mediaPlayerPage.audio"), audioLine(a).ifEmpty { a.optString("displayTitle").takeIf { it != "null" }.orEmpty() }, rows.size > 1 && a.optBoolean("selected"))
            val subs = part.optJSONArray("subtitles") ?: org.json.JSONArray()
            val sub = (0 until subs.length()).mapNotNull { subs.optJSONObject(it) }.let { r -> r.firstOrNull { it.optBoolean("selected") } ?: r.firstOrNull() }
            lines.put(JSONObject().put("l", strings.t("mediaPlayerPage.subtitles")).put("v", sub?.optString("displayTitle")?.takeIf { it.isNotEmpty() && it != "null" } ?: strings.t("mediaPlayerPage.subtitlesOff")).put("sel", false))
            files.put(lines)
        }
        val avail = item.optString("originallyAvailableAt").takeIf { it != "null" }.orEmpty()
        val released = Regex("^(\\d{4})-(\\d{2})-(\\d{2})").find(avail)?.let {
            val cal = java.util.Calendar.getInstance(); cal.set(it.groupValues[1].toInt(), it.groupValues[2].toInt() - 1, it.groupValues[3].toInt())
            java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM, java.util.Locale.getDefault()).format(cal.time)
        } ?: avail
        val blocks = ArrayList<Pair<String, String>>()
        val summaryText = item.optString("summary").takeIf { it != "null" }.orEmpty()
        if (summaryText.isNotEmpty()) blocks.add(Pair("", summaryText))
        if (released.isNotEmpty()) blocks.add(Pair(strings.t("mediaPlayerPage.released"), released))
        // which server owns the title (web: playerServerNameFor): the one the item came from, else the only server there is
        val serverName = run {
            val servers = MirroredPlexState(AppPrefs(context)).allServers()
            val id = item.optString("serverId").takeIf { it != "null" }.orEmpty().ifEmpty { serverId.orEmpty() }
            servers.firstOrNull { id.isNotEmpty() && it.id == id }?.name ?: servers.map { it.name }.distinct().singleOrNull().orEmpty()
        }.trim()
        if (serverName.isNotEmpty()) blocks.add(Pair(strings.t("mediaPlayerPage.fileInfoServer"), serverName))
        for (f in 0 until files.length()) {
            val lines = files.getJSONArray(f)
            for (n in 0 until lines.length()) {
                val ln = lines.getJSONObject(n)
                blocks.add(Pair(ln.optString("l") + if (ln.optBoolean("sel")) " · " + ln.optString("selLabel") else "", ln.optString("v")))
            }
        }
        return blocks
    }

    /** Add to collection ›: the library's collections (a tick on the ones that already hold the title); picking one adds it. */
    private fun collectionMenu(context: Context) {
        val top = synchronized(stack) { stack.lastOrNull() } ?: return
        val plugin = NativeHomePlugin.instance ?: return
        Thread {
            try {
                val strings = Strings.forLocale(context, AppPrefs(context).get(NativeUserData.dataPrefix() + "discoverUiLocale") ?: "en")
                val q = "ratingKey=" + java.net.URLEncoder.encode(top.key, "UTF-8") + (top.serverId?.let { "&serverId=" + java.net.URLEncoder.encode(it, "UTF-8") } ?: "")
                val targets = NativeItemExtras.routes(context).handle("/api/media-player/collection-targets", "GET", q, JSONObject(), setOf("all"))?.optJSONArray("items") ?: org.json.JSONArray()
                val items = org.json.JSONArray(); val acts = ArrayList<String>()
                fun row(label: String, act: String, icon: String?, tick: Boolean = false) {
                    items.put(JSONObject().put("k", "row").put("label", label).put("icon", icon?.let { NativeTitleMenu.icon(it) } ?: "").put("chev", false).put("dis", false).put("sub", false).put("cur", false).apply { if (tick) put("val", "✓") })
                    acts.add(act)
                }
                row(strings.t("mediaPlayerPage.back"), "main", "chevron-left")
                for (i in 0 until targets.length()) {
                    val t = targets.optJSONObject(i) ?: continue
                    row(t.optString("title"), if (t.optBoolean("hasItem")) "noop" else "coll:" + t.optString("ratingKey"), null, t.optBoolean("hasItem"))
                }
                row(strings.t("mediaPlayerPage.createCollection"), "collnew", "folder-plus")
                menuActs = acts
                menuOpen = true
                showSubMenu(context, JSONObject().put("title", top.extras?.optString("title").orEmpty()).put("server", "").put("logoUrl", top.extras?.optString("logo").orEmpty()).put("logoData", "").put("items", items))
            } catch (e: Exception) { android.util.Log.w("NativeNav", "collections failed: ${SpLog.msg(e)}") }
        }.start()
    }

    /** Create ›: asks for a name (Android's text box and keyboard), then makes the collection holding this title. */
    private fun createCollection(context: Context) {
        val top = synchronized(stack) { stack.lastOrNull() } ?: return
        val activity = NativeHomePlugin.instance?.activity ?: return
        val strings = Strings.forLocale(context, AppPrefs(context).get(NativeUserData.dataPrefix() + "discoverUiLocale") ?: "en")
        activity.runOnUiThread {
            val input = android.widget.EditText(activity)
            input.setSingleLine(true)
            input.hint = strings.t("mediaPlayerPage.collectionName")
            input.setTextColor(android.graphics.Color.WHITE)
            input.setHintTextColor(android.graphics.Color.argb(120, 255, 255, 255))
            val box = android.widget.FrameLayout(activity)
            val pad = (24 * activity.resources.displayMetrics.density).toInt()
            box.setPadding(pad, pad / 2, pad, 0)
            box.addView(input)
            val dlg = android.app.AlertDialog.Builder(activity, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(strings.t("mediaPlayerPage.createCollection"))
                .setView(box)
                .setPositiveButton(strings.t("mediaPlayerPage.createCollection")) { _, _ ->
                    val name = input.text.toString().trim()
                    if (name.isEmpty()) return@setPositiveButton
                    Thread {
                        try {
                            NativeItemExtras.routes(context).handle("/api/media-player/collections", "POST", "", JSONObject().put("title", name).put("ratingKey", top.key).put("serverId", top.serverId ?: ""), setOf("all"))
                            android.util.Log.i("NativeNav", "created collection $name with ${top.key}")
                        } catch (e: Exception) { android.util.Log.w("NativeNav", "create collection failed: ${SpLog.msg(e)}"); failed(true) }
                    }.start()
                }
                .setNegativeButton(strings.t("common.cancel"), null)
                .create()
            dlg.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(0xFF14181F.toInt()))
            dlg.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
            dlg.show()
            input.requestFocus()
        }
    }

    private fun addToCollection(context: Context, collection: String) {
        val top = synchronized(stack) { stack.lastOrNull() } ?: return
        Thread {
            try {
                NativeItemExtras.routes(context).handle("/api/media-player/collections/$collection/items", "POST", "", JSONObject().put("ratingKey", top.key).put("serverId", top.serverId ?: ""), setOf("all"))
                android.util.Log.i("NativeNav", "added ${top.key} to collection $collection")
            } catch (e: Exception) { android.util.Log.w("NativeNav", "add to collection failed: ${SpLog.msg(e)}"); failed(true) }
        }.start()
    }

    @Volatile private var deleteArmed = false

    /** Delete: a full-screen question (the web's confirm: "Delete "Title" from the Plex library? This cannot be undone."), then Plex removes the title and the page closes. */
    private fun deleteConfirm(context: Context) {
        val top = synchronized(stack) { stack.lastOrNull() } ?: return
        val strings = Strings.forLocale(context, AppPrefs(context).get(NativeUserData.dataPrefix() + "discoverUiLocale") ?: "en")
        val title = top.extras?.optJSONObject("itemJson")?.optString("title")?.takeIf { it.isNotEmpty() && it != "null" } ?: top.extras?.optString("title").orEmpty()
        deleteArmed = true
        val json = JSONObject()
            .put("eyebrow", strings.t("mediaPlayerPage.delete"))
            .put("focus", "close")
            .put("title", title)
            .put("body", JSONObject().put("t", "msg").put("text", strings.t("mediaPlayerPage.deleteConfirm", mapOf("title" to title))))
            .put("bar", JSONObject().put("buttons", org.json.JSONArray()
                .put(JSONObject().put("l", strings.t("common.cancel")).put("k", "close"))
                .put(JSONObject().put("l", strings.t("common.delete")).put("k", "delete-yes").put("p", true))))
        NativeHomePlugin.instance?.showManageJson(json.toString())
    }

    private fun deleteKey(context: Context, key: String) {
        deleteArmed = false
        NativeHomePlugin.instance?.showManageJson(null)
        menuClosedAt = System.currentTimeMillis()
        if (key != "delete-yes") return
        val top = synchronized(stack) { stack.lastOrNull() } ?: return
        val strings = Strings.forLocale(context, AppPrefs(context).get(NativeUserData.dataPrefix() + "discoverUiLocale") ?: "en")
        val title = top.extras?.optJSONObject("itemJson")?.optString("title")?.takeIf { it.isNotEmpty() && it != "null" } ?: top.extras?.optString("title").orEmpty()
        Thread {
            try {
                NativeItemExtras.routes(context).handle("/api/media-player/item/" + java.net.URLEncoder.encode(top.key, "UTF-8").replace("+", "%20"), "DELETE", top.serverId?.let { "server=" + java.net.URLEncoder.encode(it, "UTF-8") } ?: "", JSONObject(), setOf("all"))
                android.util.Log.i("NativeNav", "deleted ${top.key}")
                AppToast.show(NativeHomePlugin.instance?.activity, strings.t("mediaPlayerPage.deletedTitle", mapOf("title" to title)), false)
                NativeHomePlugin.instance?.activity?.runOnUiThread { back() }
            } catch (e: Exception) { android.util.Log.w("NativeNav", "delete failed: ${SpLog.msg(e)}"); AppToast.show(NativeHomePlugin.instance?.activity, strings.t("mediaPlayerPage.actionError"), true) }
        }.start()
    }

    private fun analyze(context: Context) {
        val top = synchronized(stack) { stack.lastOrNull() } ?: return
        Thread {
            try {
                NativeItemExtras.routes(context).handle("/api/media-player/item/" + top.key + "/manage/analyze", "POST", "", JSONObject().put("serverId", top.serverId ?: ""), setOf("all"))
                android.util.Log.i("NativeNav", "analyze started for ${top.key}")
            } catch (e: Exception) { android.util.Log.w("NativeNav", "analyze failed: ${SpLog.msg(e)}") }
        }.start()
    }

    /** Rating from the menu's stars (0 clears): the reducer writes it and says so in a toast, then the page is built again. */
    private fun rate(context: Context, rating: Int) {
        val top = synchronized(stack) { stack.lastOrNull() } ?: return
        dispatch(context, WriteEvent.RatePressed(rating / 2), "act~more:${top.key}")
    }

    /** Hide / show spoilers for this show: the same list the web keeps in the player settings, then the page is built again (episode stills and summaries follow it). */
    private fun spoiler(context: Context, show: String) {
        val top = synchronized(stack) { stack.lastOrNull() } ?: return
        if (busy) return
        busy = true
        Thread {
            try {
                val prefs = AppPrefs(context)
                val store = com.servermanagerportal.mediaplayer.data.PlayerSettingsStore(prefs, com.servermanagerportal.mediaplayer.data.NativeUserData.dataPrefix())
                val cur = store.read().optJSONArray("spoilerShows") ?: org.json.JSONArray()
                val list = (0 until cur.length()).map { com.servermanagerportal.mediaplayer.data.Js.str(cur.opt(it)) }.toMutableList()
                if (!list.remove(show)) list.add(show)
                store.update(JSONObject().put("spoilerShows", org.json.JSONArray(list)))
                android.util.Log.i("NativeNav", "spoilers for $show ${if (list.contains(show)) "hidden" else "shown"}")
                open(context, top.key, top.serverId, replace = true, focus = "act~more:${top.key}", spotlight = top.extras?.optString("spotlight").orEmpty())
            } catch (e: Exception) { android.util.Log.w("NativeNav", "spoiler failed: ${SpLog.msg(e)}"); failed(true) } finally { busy = false }
        }.start()
    }

    /** Refresh Metadata: Plex rescans the title, then the page is built again. */
    private fun refresh(context: Context) {
        val top = synchronized(stack) { stack.lastOrNull() } ?: return
        if (busy) return
        busy = true
        Thread {
            try {
                val key = top.key.removePrefix("person:")
                NativeItemExtras.routes(context).handle("/api/media-player/item/" + java.net.URLEncoder.encode(key, "UTF-8").replace("+", "%20") + "/refresh", "POST", "", JSONObject().put("serverId", top.serverId ?: ""), setOf("all"))
                android.util.Log.i("NativeNav", "refreshed $key")
                Thread.sleep(2500)
                open(context, top.key, top.serverId, replace = true, focus = "act~more:${top.key}", spotlight = top.extras?.optString("spotlight").orEmpty())
            } catch (e: Exception) { android.util.Log.w("NativeNav", "refresh failed: ${SpLog.msg(e)}"); failed(true) } finally { busy = false }
        }.start()
    }

    /** "Mark season watched" on an episode page: every episode of its season. */
    private fun seasonWatched(context: Context) {
        val top = synchronized(stack) { stack.lastOrNull() } ?: return
        val season = top.extras?.optJSONObject("itemJson")?.optString("parentRatingKey").orEmpty()
        if (season.isEmpty() || season == "null" || busy) return
        busy = true
        Thread {
            try {
                val routes = NativeItemExtras.routes(context)
                val q = top.serverId?.let { "server=" + java.net.URLEncoder.encode(it, "UTF-8") } ?: ""
                val kids = routes.handle("/api/media-player/item/$season", "GET", q, JSONObject(), setOf("all"))?.optJSONArray("children") ?: return@Thread
                for (i in 0 until kids.length()) {
                    val k = com.servermanagerportal.mediaplayer.data.Js.str(kids.optJSONObject(i)?.opt("ratingKey"))
                    if (k.isNotEmpty()) routes.handle("/api/media-player/scrobble/$k", "POST", q, JSONObject(), setOf("all"))
                }
                android.util.Log.i("NativeNav", "season $season watched (${kids.length()} episodes)")
                open(context, top.key, top.serverId, replace = true, focus = "act~more:${top.key}", spotlight = top.extras?.optString("spotlight").orEmpty())
            } catch (e: Exception) { android.util.Log.w("NativeNav", "season watched failed: ${SpLog.msg(e)}"); failed(true) } finally { busy = false }
        }.start()
    }

    /** Mark watched / unwatched (both stay listed in the menu, so this sets rather than toggles). */
    private fun setWatched(context: Context, on: Boolean) {
        val top = synchronized(stack) { stack.lastOrNull() } ?: return
        dispatch(context, WriteEvent.WatchedSet(on), "act~more:${top.key}")
    }

    private fun openTitle(context: Context, target: String) {
        if (busy) return
        busy = true
        Thread { try { openProgressive(context, target, null) } catch (e: Exception) { android.util.Log.w("NativeNav", "open $target failed: ${SpLog.msg(e)}"); failPanel { openTitle(context, target) } } finally { busy = false } }.start()
    }

    /** A cast card: the person's page, from the name on the card. */
    private fun castOpen(context: Context, id: String) {
        val rails = synchronized(stack) { stack.lastOrNull()?.extras?.optJSONArray("rails") } ?: return
        var name = ""
        for (i in 0 until rails.length()) {
            val cards = rails.optJSONObject(i)?.optJSONArray("cards") ?: continue
            for (j in 0 until cards.length()) if (cards.optJSONObject(j)?.optString("key") == id) { name = cards.getJSONObject(j).optString("title"); personFallback[id] = cards.getJSONObject(j).optString("img") }
        }
        if (name.isEmpty() || busy) return
        busy = true
        personShell(context, name, personFallback[id].orEmpty())
        val startTop = synchronized(stack) { stack.lastOrNull() }
        Thread { try { openPerson(context, id, name, false, false, null, false, startTop) } catch (e: Exception) { android.util.Log.w("NativeNav", "person $id failed: ${SpLog.msg(e)}"); failPanel { castOpen(context, id) } } finally { busy = false } }.start()
    }

    private var bioOpen = false

    /** The person page at once, from what the cast card knows (name and photo), while the titles and the biography load. */
    private fun personShell(context: Context, name: String, photo: String) {
        try {
            val prefs = AppPrefs(context)
            val locale = prefs.get(NativeUserData.dataPrefix() + "discoverUiLocale") ?: "en"
            val strings = Strings.forLocale(context, locale)
            val accent = NativeSettings(prefs).player().optString("accentColor").let { if (it.matches(Regex("""\d+ \d+ \d+"""))) it else NativeTheme.spaced(NativeTheme.accent) }
            val extras = JSONObject().put("photo", photo).put("backdrop", "").put("accent", accent).put("name", name).put("shell", true)
                .put("initials", name.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.let { p -> p.mapIndexed { i, w -> if (i == 0 || i == p.size - 1) w.take(1).uppercase() else "" }.joinToString("") })
            val words = com.servermanagerportal.mediaplayer.data.PersonStrings.forPage(strings, name).toMutableMap().also { it["noBiography"] = ""; it["emptyPerson"] = "" }
            val json = com.servermanagerportal.mediaplayer.data.PersonScreen().page(name, null, emptyList(), emptyList(), words, locale, false, false, extras).toString()
            NativeHomePlugin.instance?.showPageJson(json, false, 0, "")
        } catch (e: Exception) { android.util.Log.w("NativeNav", "person shell failed: ${SpLog.msg(e)}") }
    }
    private var personTab = "about"
    private var personRes = ""
    private var personBundle: Pair<String, JSONObject>? = null
    /** The photo on the cast card that opened a person, for when the person has no thumb of their own. */
    private val personFallback = HashMap<String, String>()
    private fun bio(context: Context) {
        val top = synchronized(stack) { stack.lastOrNull() } ?: return
        if (!top.person || busy) return
        busy = true
        Thread { try { openPerson(context, top.key.removePrefix("person:"), top.extras?.optString("name") ?: "", !bioOpen, true, "person-bio-more", true) } finally { busy = false } }.start()
    }

    /** The person page's own switches: the On this server / About tabs and the 4K / 1080p / 720p chips (the page is drawn again from the loaded person). */
    private fun personSwitch(context: Context, k: String) {
        val top = synchronized(stack) { stack.lastOrNull() } ?: return
        if (!top.person || busy) return
        if (k == "person-tab-server" || k == "person-tab-about") personTab = k.removePrefix("person-tab-")
        else personRes = k.removePrefix("person-res-").let { if (it == "all") "" else it }
        busy = true
        Thread { try { openPerson(context, top.key.removePrefix("person:"), top.extras?.optString("name") ?: "", bioOpen, true, k, true) } finally { busy = false } }.start()
    }

    /** The Person page from Kotlin's own load of the person (items on the server and the profile); no filmography (it comes from TMDB credits). */
    fun openPerson(context: Context, id: String, name: String, expanded: Boolean, replace: Boolean, focus: String? = null, reuse: Boolean = false, expectTop: Any? = null): Boolean {
        if (!reuse) { personTab = "about"; personRes = "" }
        val routes = NativeItemExtras.routes(context)
        val q = "name=" + java.net.URLEncoder.encode(name, "UTF-8")
        val bundle = personBundle?.takeIf { reuse && it.first == id }?.second
            ?: (routes.handle("/api/media-player/person/" + java.net.URLEncoder.encode(id, "UTF-8").replace("+", "%20"), "GET", q, JSONObject(), setOf("all")) ?: return false).also { personBundle = id to it }
        val prefs = AppPrefs(context)
        val settings = NativeSettings(prefs).player()
        val locale = prefs.get(NativeUserData.dataPrefix() + "discoverUiLocale") ?: "en"
        val strings = Strings.forLocale(context, locale)
        val dev = NativeItemExtras.device(context, settings.optBoolean("liteBillboard"))
        val items = bundle.optJSONArray("items") ?: org.json.JSONArray()
        val rows = (0 until items.length()).mapNotNull { items.optJSONObject(it) }
        val profile = bundle.optJSONObject("profile")
        val title = bundle.optJSONObject("person")?.optString("name").orEmpty().ifEmpty { name }
        val map = com.servermanagerportal.mediaplayer.data.PersonStrings.forPage(strings, title)
        val path = if (profile == null || profile.isNull("profilePath")) "" else profile.optString("profilePath").trim()
        val photo = when {
            path.isNotEmpty() -> if (path.startsWith("http")) path else "https://image.tmdb.org/t/p/h632" + (if (path.startsWith("/")) path else "/$path")
            else -> ItemImages.resize(bundle.optJSONObject("person")?.takeIf { !it.isNull("thumb") }?.optString("thumb"), 600, 600, 72)?.takeIf { it.isNotEmpty() } ?: personFallback[id].orEmpty()
        }
        val art = rows.map { com.servermanagerportal.mediaplayer.data.Js.str(it.opt("art")) }.filter { it.isNotEmpty() }.ifEmpty { rows.map { com.servermanagerportal.mediaplayer.data.Js.str(it.opt("thumb")) }.filter { it.isNotEmpty() } }
        val backdrop = art.randomOrNull()?.let { ItemImages.backdrop(it, dev) } ?: ""
        val rail = com.servermanagerportal.mediaplayer.data.PersonScreen.railCards(rows) { r -> ItemImages.resize(r.optString("thumb"), 220, 330, 72) ?: "" }
        val accent = settings.optString("accentColor").let { if (it.matches(Regex("""\d+ \d+ \d+"""))) it else NativeTheme.spaced(NativeTheme.accent) }
        val extras = JSONObject().put("photo", photo).put("backdrop", backdrop).put("accent", accent).put("name", title)
            .put("initials", title.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.let { p -> p.mapIndexed { i, w -> if (i == 0 || i == p.size - 1) w.take(1).uppercase() else "" }.joinToString("") })
            .put("railTitle", strings.t("mediaPlayerPage.onThisServer")).put("railCount", if (rows.isEmpty()) "" else strings.t("person.creditCount", mapOf("count" to rows.size)))
            .put("rail", rail).put("focusKey", focus ?: "").put("tab", personTab).put("res", personRes)
            .put("grid", com.servermanagerportal.mediaplayer.data.BrowseLayout.tvLibrary(NativeSettings(prefs).posterSize(), false,
                settings.optString("textSize").ifEmpty { "medium" }, settings.optString("posterCorners").ifEmpty { "slight" }).toJson())
        val page = com.servermanagerportal.mediaplayer.data.PersonScreen().page(title, profile, rows, emptyList(), map, locale, expanded, false, extras)
        val json = page.toString()
        bioOpen = expanded
        val plugin = NativeHomePlugin.instance ?: return false
        if (expectTop != null && synchronized(stack) { stack.lastOrNull() } !== expectTop) return false // Back was pressed while it loaded
        synchronized(stack) { if (replace && stack.isNotEmpty()) stack.removeAt(stack.size - 1); stack.add(Entry("person:$id", null, json, backdrop, null, extras, true)) }
        NativeHomePlugin.interceptor = NativeHomePlugin.Interceptor { event, rowId, k -> handle(context, event, rowId, k) }
        plugin.showPageJson(json, false, 0, "")
        return true
    }

    private fun handle(context: Context, event: String, rowId: String, key: String): Boolean {
        if (!active) return false
        if (homeMenuPending && (event == "menuBack" || event == "back")) { homeMenuPending = false; homeMenuClose(); return true }
        if (homeMenuPending && event == "menuPick") return true
        if (homeMenuOpen && (event == "menuBack" || event == "back")) { homeMenuClose(refocus = false); return true }
        if (homeMenuOpen && event == "menuPick") { homeMenuPick(context, rowId.toIntOrNull() ?: -1, key); return true }
        // The side menu stays on a title page: Left off the first card opens it, and while it is open it takes the keys
        if (event == "activity" && NativeChrome.menuOpen) NativeChrome.closeMenu() // the page got a key, so it has the remote: the menu goes (Right onto an episode closes it)
        if (event == "edgeLeft") { NativeChrome.openMenu(); return true }
        if (event == "dialogPick" && key.startsWith("exit~")) return NativeChrome.handle(event, rowId, key) // the Exit dialog is the menu code's, even when a title opened over it
        if (NativeChrome.menuOpen || key.startsWith("nav~")) {
            if (event == "railOpen" && key.startsWith("nav~")) { closeAll(); return NativeChrome.handle(event, rowId, key) }
            if (NativeChrome.handle(event, rowId, key)) return true
        }
        when (event) {
            "activity" -> return false
            "menuPick" -> { menuPick(context, rowId.toIntOrNull() ?: -1, key); return true }
            "menuBack" -> { closeMenu(); return true }
            "manageKey" -> { if (seasonArmed) seasonKey(context, key) else if (deleteArmed) deleteKey(context, key) else if (failRetry != null) failKey(key) else manage?.onKey(key); return true }
            "infoClose" -> { infoOpen = false; NativeHomePlugin.instance?.showInfoJson(null); return true }
            "dialogPick" -> { pickerPick(context, key); return true }
            "back" -> if (seasonArmed) seasonKey(context, "close") else if (deleteArmed) deleteKey(context, "close") else if (failRetry != null) failKey("close") else if (manageOpen) manage?.onKey("close") else if (infoOpen) { infoOpen = false; NativeHomePlugin.instance?.showInfoJson(null) } else if (pickerOpen) closePicker() else if (menuOpen) closeMenu() else back()
            "railOpen" -> {
                val k = key.removePrefix("page~")
                if (k.isNotEmpty() && !k.startsWith("nav~")) synchronized(stack) { stack.lastOrNull()?.returnKey = k }
                if (k.startsWith("hold~")) { val rk = k.substringAfter("~", "").substringAfter("~"); if (rk.isNotEmpty() && rk.all { it.isDigit() }) homeMenu(context, rk, false); return true }
                if (k.startsWith("act~play:")) { play(context, k.substringAfter("act~play:"), ask = true); return true }
                if (k.startsWith("act~start-over:")) { play(context, k.substringAfter("act~start-over:"), 0L); return true }
                if (k.startsWith("cast~")) { castOpen(context, k.removePrefix("cast~")); return true }
                if (k.startsWith("rev~")) { review(context, k.removePrefix("rev~")); return true }
                if (k.startsWith("act~goto:")) { return handle(context, "back", "", "") }
                if (k.startsWith("rail~") && stack.lastOrNull()?.person == true) { openTitle(context, k.removePrefix("rail~")); return true }
                if (k == "person-bio-more") { bio(context); return true }
                if (k.startsWith("person-tab-") || k.startsWith("person-res-")) { personSwitch(context, k); return true }
                if (k.startsWith("act~shuffle:")) { shuffle(context, k.substringAfter("act~shuffle:")); return true }
                if (k.startsWith("act~radio:")) { radio(context, k.substringAfter("act~radio:")); return true }
                if (k.startsWith("ext~")) { play(context, k.removePrefix("ext~")); return true }
                if (k.startsWith("act~servers:")) { if (System.currentTimeMillis() - menuClosedAt > 700) serversMenu(context); return true }
                if (k.startsWith("act~more:")) { if (System.currentTimeMillis() - menuClosedAt > 700) menu(context); return true }
                if (k.startsWith("ep~")) { play(context, k.removePrefix("ep~")); return true }
                if (k.startsWith("trk~")) { play(context, k.removePrefix("trk~")); return true }
                if (k.startsWith("tab~")) { tab(context, k.removePrefix("tab~")); return true }
                if (k == "syn~") { if (System.currentTimeMillis() - menuClosedAt > 700) details(context); return true }
                if (k.startsWith("act~info")) { if (System.currentTimeMillis() - menuClosedAt > 700) fileInfo(context); return true }
                if (k.startsWith("act~trailer-label")) {
                    val trailer = Regex(""""ext~(\d+)"""").find(stack.lastOrNull()?.json.orEmpty())?.groupValues?.get(1)
                    if (trailer != null) play(context, trailer) else android.util.Log.i("NativeNav", "no trailer on this page")
                    return true
                }
                if (k.startsWith("act~watch-together:")) { watchTogether(context, k.substringAfter("act~watch-together:")); return true }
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
                        if (!openProgressive(context, target, stack.lastOrNull()?.serverId)) android.util.Log.i("NativeNav", "cannot open $target natively yet (not a movie / show)")
                    } catch (e: Exception) {
                        android.util.Log.w("NativeNav", "open $target failed: ${SpLog.msg(e)}"); failPanel { openTitle(context, target) }
                    } finally { busy = false }
                }.start()
            }
            "railFocus" -> {
                val ep = key.removePrefix("page~").takeIf { it.startsWith("ep~") }?.removePrefix("ep~")
                if (ep != null) spotlight(context, ep)
                val at = key.removePrefix("page~")
                val top = synchronized(stack) { stack.lastOrNull() }
                val rv = top?.review
                if (rv != null && at.startsWith("act~") && rv.optString("reveal") != at) {
                    // a review page's buttons open to their names under the remote and shrink back to icons when it moves on
                    rv.put("reveal", at)
                    repaint(context, top, writesState(top), at)
                }
            }
            else -> Unit
        }
        return true
    }
}
