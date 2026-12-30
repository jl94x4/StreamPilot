package com.servermanagerportal.mediaplayer

import android.app.Activity
import android.content.Context
import com.servermanagerportal.mediaplayer.data.AppPrefs
import com.servermanagerportal.mediaplayer.data.HttpUrlTransport
import com.servermanagerportal.mediaplayer.data.Js
import com.servermanagerportal.mediaplayer.data.LibraryBrowse
import com.servermanagerportal.mediaplayer.data.LibraryQueryState
import com.servermanagerportal.mediaplayer.data.LibraryScreen
import com.servermanagerportal.mediaplayer.data.LibraryStates
import com.servermanagerportal.mediaplayer.data.MirroredPlexState
import com.servermanagerportal.mediaplayer.data.NativeSettings
import com.servermanagerportal.mediaplayer.data.PlexClient
import org.json.JSONArray
import org.json.JSONObject

/**
 * A library's Browse tab with no web page (A4): the grid from [LibraryScreen.page] with the layout numbers, pager and A-Z bar the
 * page used to send, plus the header (title and tabs, Sort and Filters buttons) in the numbers measured from the web page on
 * 1920x1080 (10 Dec). Sort / Filters / the other tabs draw but are not wired yet.
 */
object NativeBrowse {
    @Volatile var open = false
        private set
    private const val WINDOW = 63
    @Volatile var lastCard = ""
    private var listKind = ""                 // "watchlist" while the Watchlist grid is the screen (kept for Back from a title)
    private var lastData = ""
    private var lastHeader = ""

    /** A title page opened over the grid: the header goes with it. Back brings both back, the focus on the card it was opened from. */
    fun resume(cardKey: String) {
        val plugin = NativeHomePlugin.instance ?: return
        plugin.resumeBrowseJson(lastData, 960.0, NativeTheme.spaced(NativeTheme.surface))
        plugin.showLibHeaderJson(lastHeader)
        NativeChrome.cover(false)
        NativeSearch.resume(cardKey.isNotEmpty())
        if (cardKey.isNotEmpty()) android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ plugin.focusBrowseKey(cardKey) }, 150)
    }

    /** Search's result grid, kept so Back from a title shows it again (no header). */
    fun holdGrid(data: String) { listKind = ""; lastData = data; lastHeader = JSONObject().put("vw", 960).put("hidden", true).toString(); open = true }
    fun focusFirst() { NativeHomePlugin.instance?.focusBrowseKey("") }

    fun cover() { NativeSearch.cover(); NativeHomePlugin.instance?.showLibHeaderJson(JSONObject().put("vw", 960).put("hidden", true).toString()) }

    private var curKey = ""; private var curTitle = ""; private var curType = ""; private var curSort = "titleSort"
    private var tabMode = "browse"            // browse | collections | studios
    private var subName = ""                  // a collection / studio opened from its tab ("" = the tab's own grid)
    private var tabData = ""                  // the tab's own grid, kept for Back out of a collection / studio
    private var curLayout: JSONObject? = null
    private var studioMeta: Map<String, JSONObject> = emptyMap()
    private var host: Activity? = null

    private fun sortIds(type: String): List<String> {
        val ids = mutableListOf("titleSort", "addedAt:desc")
        if (type == "show") ids.add("episode.addedAt:desc")
        ids.addAll(listOf("year:desc", "originallyAvailableAt:desc", "audienceRating:desc", "rating:desc", "lastViewedAt:desc", "viewCount:desc", "duration:desc", "mediaHeight:desc"))
        if (type == "movie") ids.addAll(listOf("mediaBitrate:desc", "mediaSize:desc"))
        return ids
    }
    private fun sortLabel(c: Context, id: String): String {
        val s = com.servermanagerportal.mediaplayer.data.Strings.forLocale(c, AppPrefs(c).get(com.servermanagerportal.mediaplayer.data.NativeUserData.dataPrefix() + "discoverUiLocale") ?: "en")
        val k = when (id.removeSuffix(":desc").removeSuffix(":asc")) {
            "addedAt" -> "sortAdded"; "episode.addedAt" -> "sortEpisodeAdded"; "titleSort" -> "sortTitle"; "year" -> "sortYear"; "originallyAvailableAt" -> "sortReleased"
            "audienceRating" -> "sortRating"; "rating" -> "sortCriticRating"; "lastViewedAt" -> "sortLastPlayed"; "viewCount" -> "sortPlayCount"; "duration" -> "sortDuration"
            "mediaHeight" -> "sortResolution"; "mediaBitrate" -> "sortBitrate"; "mediaSize" -> "sortFileSize"; else -> ""
        }
        return if (k.isEmpty()) id else s.t("mediaPlayerPage.$k")
    }

    /** Header presses: Sort opens the list of sorts (the selected one again flips direction, as on the web page); the rest do nothing yet. */
    fun handle(event: String, key: String, rowId: String = ""): Boolean {
        if (!open || curKey.isEmpty() || NativeSearch.open) return false
        if (event == "browseHandoff" && rowId == "up") { NativeHomePlugin.instance?.focusHeaderNative(if (tabMode == "browse") "lh~library-sort" else "lh~library-tab-$tabMode"); return true }
        if (event == "railHandoff" && rowId == "down" && key.startsWith("lh~")) { NativeHomePlugin.instance?.focusBrowseKey(lastCard); return true }
        // Left off the header's first control opens the side menu (unhandled, the focus fell to whatever card Android picked,
        // often half way down the grid)
        if (event == "railHandoff" && rowId == "left" && key.startsWith("lh~")) { NativeChrome.openMenu(); return true }
        val a = host ?: return false
        if (listMenuEvent(event, rowId)) return true
        if (event == "browseOpen" && key == "__retry" && listKind.isEmpty() && tabMode == "browse") { open(a, curKey, curTitle, curType); return true }
        if (event == "edgeUp" && tabMode == "home") { NativeHomePlugin.instance?.focusHeaderNative("lh~library-tab-home"); return true }
        if (event == "back" && subName.isNotEmpty()) { upFromSub(a); return true }
        if (event == "back" && tabMode != "browse") { openTab(a, "browse"); return true }
        if (event == "railOpen" && key == "lh~library-filters") { openFilters(a); return true }
        if (event == "railOpen" && key == "lh~library-options") { openOptions(a); return true }
        if (event == "railOpen" && key.startsWith("lh~library-tab-")) { openTab(a, key.removePrefix("lh~library-tab-")); return true }
        if (event == "browseOpen" && tabMode != "browse" && subName.isEmpty() && key.isNotEmpty()) { openSub(a, key); return true }
        if ((event == "railOpen") && key == "lh~library-sort") {
            val c = a.applicationContext
            val ids = sortIds(curType)
            val picks = ids.map { id -> { applySort(a, id) } }
            showListMenu(a, "Sort", ids.map { sortLabel(c, it) }, ids.indexOf(curSort), "lh~library-sort", null, picks)
            return true
        }
        return false
    }

    /** A sort was picked: the one already on flips direction (as on the web page), any other starts ascending/default. */
    private fun applySort(a: Activity, id: String) {
        val base = { v: String -> v.replace(Regex(":(asc|desc)$"), "") }
        var next = id
        if (base(id) == base(curSort)) next = if (curSort.endsWith(":desc")) (if (base(curSort) == "titleSort") "titleSort" else base(curSort) + ":asc") else base(curSort) + ":desc"
        val st = LibraryStates.get(curKey) ?: JSONObject().put("media", JSONObject())
        st.put("sort", next); LibraryStates.put(curKey, st)
        open(a, curKey, curTitle, curType)
    }

    private var recentLib = ""
    private var recentPrev: JSONObject? = null

    /** A library newest-added first (a show library by its latest episode), the grid behind a Recently Added row's View More card. The library's own remembered sort comes back when the grid closes. */
    fun openRecent(activity: Activity, key: String, title: String, type: String) {
        restoreRecent()
        NativeHomePlugin.instance?.clearBillboardNative()
        recentLib = key; recentPrev = LibraryStates.get(key)
        LibraryStates.put(key, JSONObject().put("sort", if (type == "show") "episode.addedAt:desc" else "addedAt:desc").put("media", JSONObject()))
        open(activity, key, title, type, false)
    }

    /**
     * A row's whole list (a collection, Trending, a playlist...) as a grid of cards: 16:9 cards when the row was 16:9, posters otherwise.
     * Read a window at a time from the hub's own address (HubPage) until the list ends or 600 titles are in.
     */
    fun openHub(activity: Activity, path: String, title: String, identifier: String, landscape: Boolean) {
        NativeHomePlugin.instance?.clearBillboardNative()
        Thread {
            try {
                val context = activity.applicationContext
                val prefs = AppPrefs(context)
                val state = MirroredPlexState(prefs)
                val pager = com.servermanagerportal.mediaplayer.data.HubPage(PlexClient(state, HttpUrlTransport()), state)
                val items = ArrayList<JSONObject>()
                var start = 0
                while (items.size < 600) {
                    val page = pager.hub(mapOf("path" to path, "title" to title, "identifier" to identifier, "start" to start.toString(), "size" to "120"))
                    val got = Js.list(page.opt("items"))
                    items.addAll(got)
                    if (got.isEmpty() || !page.optBoolean("hasMore")) break
                    start = page.optInt("nextStart", start + got.size)
                }
                // A 16:9 list draws the same widescreen cover art its Home row does (the hero cover, else the backdrop)
                if (landscape && items.isNotEmpty()) try {
                    val transport = HttpUrlTransport()
                    val servers = state.enabledServers()
                    val serverId = path.substringBefore("::", "")
                    val server = servers.firstOrNull { it.id == serverId } ?: servers.firstOrNull()
                    if (server != null) {
                        val enrich = com.servermanagerportal.mediaplayer.data.HeroEnrichment(PlexClient(state, transport), server, servers.size > 1,
                            com.servermanagerportal.mediaplayer.data.HeroShared.cache, com.servermanagerportal.mediaplayer.data.HeroShared.covers, transport, state::clientId,
                            { listOf(state.ownerToken(), state.sessionToken(), server.accessToken) },
                            NativeSettings(prefs).player().optBoolean("continueWatchingSeasonPoster", false))
                        val hub = JSONObject().put("heroRow", true).put("items", JSONArray(items))
                        val covered = Js.list(enrich.heroArt(listOf(hub))[0].opt("items"))
                        if (covered.size == items.size) { items.clear(); items.addAll(covered) }
                    }
                } catch (e: Exception) { SpLog.swallowed(e) }
                val s = NativeSettings(prefs).player()
                val strings = com.servermanagerportal.mediaplayer.data.Strings.forLocale(context, prefs.get(com.servermanagerportal.mediaplayer.data.NativeUserData.dataPrefix() + "discoverUiLocale") ?: "en")
                val cards = com.servermanagerportal.mediaplayer.data.BrowseCards.cards(items, false,
                    com.servermanagerportal.mediaplayer.data.BrowseCards.watchlistCaptions(s.optBoolean("showNewSeasonBadge", false)),
                    Js.str(s.opt("watchedTickPosition")).ifEmpty { "bottom-left" }, landscape, s.optJSONArray("spoilerShows"))
                val eyebrow = strings.t("common.viewMore").takeIf { !it.startsWith("common.") } ?: "View More"
                val data = JSONObject().put("items", cards)
                    .put("layout", com.servermanagerportal.mediaplayer.data.BrowseLayout.tvCollection(false, landscape).let { if (landscape) it.copy(cols = 4, cardW = 209.0, posterH = 117.6) else it.copy(cols = 6, cardW = 137.5, posterH = 206.0) }.toJson())
                    .put("title", com.servermanagerportal.mediaplayer.data.BrowseLayout.tvCollectionTitle(title, eyebrow, false))
                val plugin = NativeHomePlugin.instance ?: return@Thread
                open = true; lastCard = ""; listKind = "hub"
                lastHeader = JSONObject().put("vw", 960).put("hidden", true).toString()
                plugin.showLibHeaderJson(lastHeader)
                lastData = data.toString()
                NativeChrome.cover(false); NativeChrome.refresh()
                plugin.showBrowseJson(lastData, 960.0, NativeTheme.spaced(NativeTheme.surface))
                android.util.Log.i("NativeBoot", "hub '$title' cards=${cards.length()}")
            } catch (e: Exception) {
                android.util.Log.w("NativeBoot", "hub failed: ${SpLog.msg(e)}")
            }
        }.start()
    }

    private fun restoreRecent() {
        if (recentLib.isEmpty()) return
        val prev = recentPrev
        if (prev != null) LibraryStates.put(recentLib, prev) else LibraryStates.remove(recentLib)
        recentLib = ""; recentPrev = null
    }

    fun open(activity: Activity, key: String, title: String, type: String, startTab: Boolean = true) {
        // a library opened from the side menu answers the press at once (its title, tabs and placeholder boxes) while the first
        // window is fetched: it took a second or more with nothing happening on screen. A sort / filter change keeps the grid it has.
        val fresh = !(open && curKey == key && tabMode == "browse" && listKind.isEmpty())
        host = activity; curKey = key; curTitle = title; curType = type; tabMode = "browse"; subName = ""; listKind = ""
        LibraryStates.attach(activity.applicationContext)
        if (fresh) {
            // the boxes use the grid's own layout (poster size, text size, corners from Settings), not an empty one: bare, they drew huge
            val ps = NativeSettings(AppPrefs(activity.applicationContext)).player()
            val skelBase = com.servermanagerportal.mediaplayer.data.BrowseLayout.tvLibrary(NativeSettings.libraryGridSize(ps), false,
                ps.optString("textSize").ifEmpty { "medium" }, ps.optString("posterCorners").ifEmpty { "slight" })
            // box size and row pitch from the grid's own numbers (the skeleton's web defaults are the Watchlist's bigger cards)
            val skel = com.servermanagerportal.mediaplayer.data.BrowseLayout.tvSkeleton().also { it.remove("pw"); it.remove("ph"); it.put("pitch", skelBase.posterH + 35.0) }
            lastData = JSONObject().put("items", JSONArray()).put("layout", skelBase.toJson()).put("skeleton", skel).toString()
            lastHeader = header(activity.applicationContext, title, -1, "Title").toString(); lastCard = ""
            open = true
            activity.runOnUiThread {
                val p = NativeHomePlugin.instance
                p?.clearBillboardNative() // Home's hero title and text must not show above the boxes
                p?.showBrowseJson(lastData, 960.0, NativeTheme.spaced(NativeTheme.surface))
                p?.showLibHeaderJson(lastHeader)
            }
        }
        Thread {
            try {
                val context = activity.applicationContext
                val state = MirroredPlexState(AppPrefs(context))
                val browse = LibraryBrowse(PlexClient(state, HttpUrlTransport()), state)
                val settings = NativeSettings(AppPrefs(context))
                val screen = LibraryScreen(browse::browse, settings::player, tvCaptions = true)
                // Settings > Library default sort: a fresh visit opens with it (unless "remember", which keeps the last one used)
                val fixedSort = settings.player().optString("libraryDefaultSort", "remember").let { if (it.isEmpty() || it == "remember") "" else it }
                val st = LibraryStates.get(key) ?: JSONObject().put("sort", fixedSort.ifEmpty { "titleSort" }).put("media", JSONObject())
                if (!st.has("sort") || st.optString("sort").isEmpty()) st.put("sort", fixedSort.ifEmpty { "titleSort" })
                curSort = st.optString("sort")
                val query = HashMap(LibraryQueryState.query(st)); query["start"] = "0"; query["size"] = WINDOW.toString()
                val page = screen.page(key, query, JSONObject().put("menuOpen", false))
                val total = page.optInt("total")
                curLayout = page.getJSONObject("layout")
                val data = JSONObject().put("items", page.getJSONArray("cards")).put("layout", page.getJSONObject("layout"))
                    .put("pager", JSONObject().put("key", key) // the library itself: a suffix here made every later window read another section (or a bogus "section::3" on several servers).put("query", st.toString()).put("size", WINDOW).put("lead", 4)
                        .put("strings", "{\"playOne\":\"{count} play\",\"playMany\":\"{count} plays\"}").put("offset", 0).put("total", total))
                val alphaOn = curSort == "titleSort" // a letter jump searches a title-sorted list; any other sort (date added, rating, Z-A...) has no A-Z bar
                if (alphaOn) data.put("alpha", alpha())
                val plugin = NativeHomePlugin.instance ?: return@Thread
                open = true
                NativeChrome.cover(false); NativeChrome.refresh()
                lastData = data.toString(); lastHeader = header(context, title, total, sortLabel(context, curSort)).toString()
                // the first screen of posters is decoded before the page appears, so it does not flash up as empty dark tiles
                plugin.preloadPosters(lastData, 700)
                plugin.clearBillboardNative()
                plugin.showBrowseJson(lastData, 960.0, NativeTheme.spaced(NativeTheme.surface))
                plugin.showLibHeaderJson(lastHeader)
                android.util.Log.i("NativeBoot", "browse $title total=$total")
                if (startTab) warmRecommended(activity, key)
                // Settings > Menu & libraries > Library opens on: Recommended
                if (startTab && settings.player().optString("libraryStartTab") == "recommended") openRecommended(activity)
            } catch (e: Exception) {
                android.util.Log.w("NativeBoot", "browse failed: ${SpLog.msg(e)}")
                if (fresh) showLoadFailed(activity)
            }
        }.start()
    }

    /** The placeholder boxes must not stay up for good: the failed panel with Retry (the key __retry reopens the library). */
    private fun showLoadFailed(a: Activity) {
        try {
            val c = a.applicationContext
            val strings = com.servermanagerportal.mediaplayer.data.Strings.forLocale(c, AppPrefs(c).get(com.servermanagerportal.mediaplayer.data.NativeUserData.dataPrefix() + "discoverUiLocale") ?: "en")
            val out = com.servermanagerportal.mediaplayer.data.WatchlistScreen({ JSONObject() }, { JSONObject() }).failed(strings.t("mediaPlayerPage.offlineRetry"), strings.t("common.retry"), false)
            val data = JSONObject().put("items", JSONArray()).put("layout", out.getJSONObject("layout"))
            out.optJSONObject("status")?.let { data.put("status", it.put("panelY", 100.0)) } // a library keeps its heading and tabs above: the panel starts under them, not over them
            lastData = data.toString()
            a.runOnUiThread { NativeHomePlugin.instance?.showBrowseJson(lastData, 960.0, NativeTheme.spaced(NativeTheme.surface)) }
        } catch (e: Exception) { SpLog.swallowed(e) }
    }

    /** A title left the Watchlist while its grid is kept behind a title page: Back shows the grid without it (an emptied one shows its empty panel). */
    fun watchlistRemoved(context: Context, key: String) {
        if (!open || listKind != "watchlist" || lastData.isEmpty()) return
        try {
            val data = JSONObject(lastData)
            val items = data.optJSONArray("items") ?: return
            val kept = JSONArray()
            for (i in 0 until items.length()) { val c = items.optJSONObject(i) ?: continue; if (c.optString("key") != key) kept.put(c) }
            if (kept.length() == items.length()) return
            data.put("items", kept)
            if (kept.length() == 0) {
                val strings = com.servermanagerportal.mediaplayer.data.Strings.forLocale(context, AppPrefs(context).get(com.servermanagerportal.mediaplayer.data.NativeUserData.dataPrefix() + "discoverUiLocale") ?: "en")
                val out = com.servermanagerportal.mediaplayer.data.WatchlistScreen({ JSONObject() }, { JSONObject() })
                    .empty(false, strings.t("mediaPlayerPage.navWatchlist"), strings.t("mediaPlayerPage.watchlistEmpty"))
                data.put("layout", out.getJSONObject("layout"))
                out.optJSONObject("title")?.let { data.put("title", it) }
                out.optJSONObject("status")?.let { data.put("status", it) }
            }
            lastData = data.toString()
        } catch (e: Exception) { android.util.Log.w("NativeBoot", "watchlist grid update failed: ${SpLog.msg(e)}") }
    }

    /** Watchlist (kind "watchlist") or Playlists ("playlists"): the grid, heading and empty / failed panel from [com.servermanagerportal.mediaplayer.data.WatchlistScreen]. */
    fun openList(activity: Activity, kind: String) {
        Thread {
            try {
                val context = activity.applicationContext
                val prefs = AppPrefs(context)
                val strings = com.servermanagerportal.mediaplayer.data.Strings.forLocale(context, prefs.get(com.servermanagerportal.mediaplayer.data.NativeUserData.dataPrefix() + "discoverUiLocale") ?: "en")
                val state = MirroredPlexState(prefs)
                val transport = HttpUrlTransport()
                val settings = NativeSettings(prefs)
                val screen = if (kind == "history") {
                    val pages = com.servermanagerportal.mediaplayer.data.ActivityPages(PlexClient(state, transport), state, transport,
                        accountToken = { state.sessionToken().ifEmpty { state.ownerToken() } })
                    com.servermanagerportal.mediaplayer.data.WatchlistScreen(pages::history, { settings.player().put("showNewSeasonBadge", false) }, history = true)
                } else if (kind == "playlists") {
                    val lists = com.servermanagerportal.mediaplayer.data.Playlists(PlexClient(state, transport), state)
                    com.servermanagerportal.mediaplayer.data.WatchlistScreen(lists::list, { settings.player().put("showNewSeasonBadge", false) })
                } else {
                    val pages = com.servermanagerportal.mediaplayer.data.ActivityPages(PlexClient(state, transport), state, transport,
                        accountToken = { state.sessionToken().ifEmpty { state.ownerToken() } })
                    com.servermanagerportal.mediaplayer.data.WatchlistScreen(pages::watchlist, settings::player)
                }
                val title = strings.t(if (kind == "playlists") "mediaPlayerPage.playlists" else if (kind == "history") "mediaPlayerPage.navHistory" else "mediaPlayerPage.navWatchlist")
                val plugin = NativeHomePlugin.instance ?: return@Thread
                open = true; lastCard = ""; listKind = kind
                lastHeader = JSONObject().put("vw", 960).put("hidden", true).toString()
                plugin.showLibHeaderJson(lastHeader)
                val out = try {
                    screen.load(false, title, if (kind == "playlists") "No playlists yet" else if (kind == "history") "Nothing watched yet" else strings.t("mediaPlayerPage.watchlistEmpty"))
                } catch (e: Exception) { screen.failed(strings.t("mediaPlayerPage.offlineRetry"), strings.t("common.retry"), false) }
                val data = JSONObject().put("items", out.getJSONArray("cards")).put("layout", out.getJSONObject("layout"))
                out.optJSONObject("title")?.let { data.put("title", it) }
                out.optJSONObject("status")?.let { data.put("status", it) }
                lastData = data.toString()
                NativeChrome.cover(false); NativeChrome.refresh()
                plugin.showBrowseJson(lastData, 960.0, NativeTheme.spaced(NativeTheme.surface))
                android.util.Log.i("NativeBoot", "$kind cards=${out.optInt("count")}")
            } catch (e: Exception) {
                android.util.Log.w("NativeBoot", "$kind failed: ${SpLog.msg(e)}")
            }
        }.start()
    }

    /** The "..." tab: Scan library files / Refresh all metadata (the page's library options sheet). Both start a Plex scan, so they ask the server owner's rights of the server. */
    private fun openOptions(a: Activity) {
        val c = a.applicationContext
        val s = com.servermanagerportal.mediaplayer.data.Strings.forLocale(c, AppPrefs(c).get(com.servermanagerportal.mediaplayer.data.NativeUserData.dataPrefix() + "discoverUiLocale") ?: "en")
        val scan = s.t("mediaPlayerPage.libraryScanFiles"); val refresh = s.t("mediaPlayerPage.libraryRefreshMeta")
        fun run(doRefresh: Boolean) {
            Thread {
                val msg = try {
                    routes(a).handle("/api/media-player/library/" + java.net.URLEncoder.encode(curKey, "UTF-8") + "/scan", "POST", "", JSONObject().put("refresh", doRefresh), setOf("all"))
                    s.t(if (doRefresh) "mediaPlayerPage.libraryRefreshStarted" else "mediaPlayerPage.libraryScanStarted", mapOf("name" to curTitle))
                } catch (e: Exception) { android.util.Log.w("NativeBoot", "library scan failed: ${SpLog.msg(e)}"); s.t("mediaPlayerPage.libraryScanFailed") }
                a.runOnUiThread { android.widget.Toast.makeText(a, msg, android.widget.Toast.LENGTH_LONG).show() }
            }.start()
        }
        showListMenu(a, curTitle.ifEmpty { s.t("mediaPlayerPage.libraryOptions") }, listOf(scan, refresh), -1, "lh~library-options", null, listOf({ run(false) }, { run(true) }))
    }

    // ---- the list menu: the same panel as the context menu on a held Home poster, for every popup a library opens ----
    private var menuPicks: List<() -> Unit> = emptyList()
    private var menuOnBack: (() -> Unit)? = null
    private var menuReturnKey = ""
    private var menuBackAt = 0L
    @Volatile private var menuHold = false

    /** Shows [labels] as the held-poster context menu. [cur] gets the tick (-1 none); [chev] marks rows that open another list. Back runs [onBack] (a parent list) or closes it. */
    private fun showListMenu(a: Activity, title: String, labels: List<String>, cur: Int, returnKey: String, onBack: (() -> Unit)?, picks: List<() -> Unit>, chev: Set<Int> = emptySet()) {
        val items = JSONArray()
        labels.forEachIndexed { i, l ->
            items.put(JSONObject().put("k", "row").put("label", l).put("chev", i in chev).put("dis", false).put("sub", false).put("cur", i == cur).put("tick", i == cur))
        }
        menuPicks = picks; menuOnBack = onBack; menuReturnKey = returnKey
        NativeHomePlugin.instance?.showMenuJson(JSONObject().put("title", title).put("server", "").put("logoUrl", "").put("logoData", "").put("items", items).toString())
    }

    private fun closeListMenu() {
        menuPicks = emptyList(); menuOnBack = null
        NativeHomePlugin.instance?.showMenuJson(null)
        val key = menuReturnKey
        if (key.isNotEmpty()) android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ NativeHomePlugin.instance?.focusHeaderNative(key) }, 120)
    }

    /** menuPick / menuBack of a list menu a library opened. */
    private fun listMenuEvent(event: String, rowId: String): Boolean {
        if (menuPicks.isEmpty()) return false
        if (event == "menuBack" || event == "back") {
            // one press of Back arrives as both events: only the first counts (the second would close the parent list the first just opened)
            val now = System.currentTimeMillis()
            if (now - menuBackAt < 500) return true
            menuBackAt = now
            val b = menuOnBack; if (b != null) { b() } else closeListMenu()
            return true
        }
        if (event != "menuPick") return false
        val pick = menuPicks.getOrNull(rowId.toIntOrNull() ?: -1) ?: return true
        val before = menuPicks
        menuHold = false
        pick()
        if (menuPicks === before && !menuHold) closeListMenu() // the row opened no other list: this one is done (menuHold: its list is still being read, the menu stays)
        return true
    }

    // ---- Filters: a list of switches and groups, then a group's values (stock Android lists, D-pad scrollable) ----
    private val facetLabels = listOf("genre" to "Genre", "decade" to "Decade", "year" to "Year", "contentRating" to "Content rating", "resolution" to "Resolution",
        "studio" to "Studio", "network" to "Network", "country" to "Country", "collection" to "Collection", "audioLanguage" to "Audio language",
        "subtitleLanguage" to "Subtitle language", "actor" to "Actor", "director" to "Director", "writer" to "Writer", "producer" to "Producer", "label" to "Label",
        "videoCodec" to "Video codec", "audioCodec" to "Audio codec", "audioLayout" to "Audio channels")
    private fun plural(g: String) = when (g) { "country" -> "countries"; else -> g + "s" }
    /** Option lists already fetched, "libraryKey|facet" -> rows. */
    private val facetCache = HashMap<String, JSONArray>()
    private fun facetsHere() = facetLabels.filter { (g, _) ->
        when (g) {
            "network" -> curType == "show"
            "videoCodec", "audioCodec", "audioLayout" -> curType == "movie"
            "actor", "director", "writer", "producer", "label" -> curType == "movie" || curType == "show"
            else -> true
        }
    }

    private fun curState(): JSONObject = LibraryStates.get(curKey) ?: JSONObject().put("sort", "titleSort").put("media", JSONObject())
    private fun facetValue(st: JSONObject, g: String) = if (g == "videoCodec" || g == "audioCodec" || g == "audioLayout") st.optJSONObject("media")?.optString(g).orEmpty() else st.optString(g)

    /** One facet's rows from the cache or the server (one request), null when it could not be read. Call off the UI thread. */
    private fun facetRows(a: Activity, g: String): JSONArray? {
        val ck = "$curKey|$g"
        facetCache[ck]?.let { return it }
        return try {
            val out = routes(a).handle("/api/media-player/libraries/" + java.net.URLEncoder.encode(curKey, "UTF-8") + "/filters/" + g, "GET", "", JSONObject(), setOf("all"))
            out?.optJSONArray("rows")?.also { facetCache[ck] = it }
        } catch (e: Exception) { android.util.Log.w("NativeBoot", "filter $g failed: ${SpLog.msg(e)}"); null }
    }

    private fun openFilters(a: Activity) = showFilterMain(a)

    /** The Filters list draws at once from what is known; no Plex request stands between the press and the menu. A facet that is on shows its value's name once that facet's list has been read (in the background, only for the ones in use). */
    private fun showFilterMain(a: Activity) {
        val st = curState()
        val labels = ArrayList<String>(); val picks = ArrayList<() -> Unit>(); val chev = HashSet<Int>()
        fun sw(id: String, label: String, on: Boolean) { labels.add((if (on) "✓  " else "") + label); picks.add { applyFilter(a, JSONObject().put("kind", "toggle").put("id", id)) } }
        if (curType == "movie" || curType == "show") {
            sw("unwatched", "Unwatched", st.optBoolean("unwatched")); sw("inProgress", "In progress", st.optBoolean("inProgress"))
            sw("hdr", "HDR", st.optBoolean("hdr")); sw("duplicate", "Duplicates", st.optBoolean("duplicate"))
        }
        val missing = ArrayList<String>()
        for ((g, label) in facetsHere()) {
            val cur = facetValue(st, g)
            var shown = label
            if (cur.isNotEmpty()) {
                val rows = facetCache["$curKey|$g"]
                val title = rows?.let { r -> (0 until r.length()).map { r.getJSONObject(it) }.firstOrNull { it.optString("key") == cur }?.optString("title") }
                if (rows == null) missing.add(g)
                shown = "$label: ${title ?: cur}"
            }
            labels.add(shown); chev.add(labels.size - 1)
            picks.add { showFilterValues(a, g) }
        }
        labels.add("Clear all"); picks.add { applyFilter(a, JSONObject().put("kind", "clear")) }
        showListMenu(a, "Filters", labels, -1, "lh~library-filters", null, picks, chev)
        if (missing.isNotEmpty()) {
            val mine = menuPicks
            Thread {
                for (g in missing) facetRows(a, g)
                a.runOnUiThread { if (menuPicks === mine && menuOnBack == null) showFilterMain(a) } // still the same list: redraw with the names
            }.start()
        }
    }

    private fun showFilterValues(a: Activity, g: String) {
        val title = facetLabels.firstOrNull { it.first == g }?.second ?: g
        val cached = facetCache["$curKey|$g"]
        if (cached != null) { renderFilterValues(a, g, title, cached); return }
        // the list is read now, one request: the toast says so, and a Back before it arrives drops it
        val mine = menuPicks
        menuHold = true
        a.runOnUiThread { AppToast.show(a, "Loading $title…", false) }
        Thread {
            val rows = facetRows(a, g)
            a.runOnUiThread {
                if (menuPicks !== mine) return@runOnUiThread // the user went back / closed meanwhile
                if (rows == null) AppToast.show(a, "Could not load $title", true) else renderFilterValues(a, g, title, rows)
            }
        }.start()
    }

    private fun renderFilterValues(a: Activity, g: String, title: String, rows: JSONArray) {
        val cur = facetValue(curState(), g)
        val labels = ArrayList<String>(); val picks = ArrayList<() -> Unit>()
        var curIdx = if (cur.isEmpty()) 0 else -1
        labels.add("All"); picks.add { applyFilter(a, JSONObject().put("kind", "pick").put("id", g).put("value", "")) }
        for (i in 0 until minOf(rows.length(), 500)) {
            val r = rows.getJSONObject(i); val k = r.optString("key")
            if (k == cur) curIdx = labels.size
            labels.add(r.optString("title")); picks.add { applyFilter(a, JSONObject().put("kind", "pick").put("id", g).put("value", k)) }
        }
        // Back goes up to the Filters list, not out of the popup
        showListMenu(a, title, labels, curIdx, "lh~library-filters", { showFilterMain(a) }, picks)
    }

    private fun applyFilter(a: Activity, action: JSONObject) {
        LibraryStates.put(curKey, com.servermanagerportal.mediaplayer.data.LibraryFilterLogic.apply(curState(), action))
        open(a, curKey, curTitle, curType)
    }

    private fun routes(a: Activity) = NativeItemExtras.routes(a.applicationContext)
    private fun cardsOf(a: Activity, items: List<JSONObject>): JSONArray {
        val st = NativeSettings(AppPrefs(a.applicationContext)).player()
        return com.servermanagerportal.mediaplayer.data.BrowseCards.cards(items, false,
            com.servermanagerportal.mediaplayer.data.BrowseCards.watchlistCaptions(st.optBoolean("showNewSeasonBadge", false)),
            Js.str(st.opt("watchedTickPosition")).ifEmpty { "bottom-left" })
    }
    private fun show(a: Activity, cards: JSONArray, active: String) {
        val plugin = NativeHomePlugin.instance ?: return
        val data = JSONObject().put("items", cards).put("layout", curLayout ?: JSONObject())
        lastData = data.toString(); lastHeader = header(a.applicationContext, curTitle, 0, "", active).toString(); lastCard = ""
        // the Recommended billboard (title, logo, blurb) must not show through behind the Collections / Studios grid
        a.runOnUiThread { plugin.clearBillboardNative(); plugin.showBrowseJson(lastData, 960.0, NativeTheme.spaced(NativeTheme.surface)); plugin.showLibHeaderJson(lastHeader) }
    }

    /** The header's Browse / Collections / Studios tabs (Recommended is not wired yet). */
    fun openTab(a: Activity, which: String) {
        if (which == "browse") { open(a, curKey, curTitle, curType, false); return }
        if (which == "home") { openRecommended(a); return }
        if (which != "collections" && which != "studios") return
        tabMode = which; subName = ""
        Thread {
            try {
                val data = routes(a).handle("/api/media-player/libraries/" + java.net.URLEncoder.encode(curKey, "UTF-8") + "/" + which, "GET", "", JSONObject(), setOf("all")) ?: throw Exception("no answer")
                val items = ArrayList<JSONObject>()
                if (which == "collections") items.addAll(Js.list(data.opt("items")))
                else {
                    val meta = HashMap<String, JSONObject>()
                    for (group in listOf("networks", "studios")) for (e in Js.list(data.opt(group))) {
                        val k = Js.str(e.opt("key")); if (k.isEmpty()) continue
                        meta[k] = e
                        val img = Js.str(e.opt("thumb")).ifEmpty { Js.str(e.opt("art")) }
                        items.add(JSONObject().put("ratingKey", k).put("title", Js.str(e.opt("title"))).put("type", "collection").put("canPlay", false).put("thumb", if (img.isEmpty()) JSONObject.NULL else img))
                    }
                    studioMeta = meta
                }
                show(a, cardsOf(a, items), which)
                tabData = lastData
                android.util.Log.i("NativeBoot", "browse tab $which count=${items.size}")
            } catch (e: Exception) { android.util.Log.w("NativeBoot", "browse tab $which failed: ${SpLog.msg(e)}") }
        }.start()
    }

    /** The Recommended tab is the library's hub rows (`/libraries/<key>/home`) drawn by the Home rows view, with no hero text. */
    val recommended: Boolean get() = open && tabMode == "home"

    private var recKey = ""; private var recJson = ""; private var recAt = 0L

    private fun fetchRecommended(a: Activity, key: String): String {
        val home = routes(a).handle("/api/media-player/libraries/" + java.net.URLEncoder.encode(key, "UTF-8") + "/home", "GET", "", JSONObject(), setOf("all")) ?: throw Exception("no answer")
        return NativeBoot.homeRows(a.applicationContext, home, true).also { recKey = key; recJson = it; recAt = System.currentTimeMillis() }
    }

    /** A library has just opened: its Recommended rows are fetched quietly now, so pressing the tab shows them at once. */
    private fun warmRecommended(a: Activity, key: String) {
        if (recKey == key && System.currentTimeMillis() - recAt < 120_000) return
        Thread { try { val t0 = System.currentTimeMillis(); fetchRecommended(a, key); android.util.Log.i("NativeBoot", "recommended warmed in ${System.currentTimeMillis() - t0}ms") } catch (e: Exception) { android.util.Log.w("NativeBoot", "recommended warm failed: ${SpLog.msg(e)}") } }.start()
    }

    private fun openRecommended(a: Activity) {
        tabMode = "home"; subName = ""
        val t0 = System.currentTimeMillis()
        val have = recKey == curKey && recJson.isNotEmpty()
        val ready = have && System.currentTimeMillis() - recAt < 120_000
        // the tab answers the press at once: rows from the last visit (refreshed behind them) or, with none, placeholder boxes, never a black page
        if (!have) {
            val plugin = NativeHomePlugin.instance
            lastData = JSONObject().put("items", JSONArray()).put("layout", curLayout ?: JSONObject()).put("skeleton", com.servermanagerportal.mediaplayer.data.BrowseLayout.tvSkeleton()).toString()
            lastHeader = header(a.applicationContext, curTitle, 0, "", "home").toString(); lastCard = ""
            a.runOnUiThread { plugin?.showBrowseJson(lastData, 960.0, NativeTheme.spaced(NativeTheme.surface)); plugin?.showLibHeaderJson(lastHeader) }
        }
        Thread {
            try {
                val json = if (have) recJson else fetchRecommended(a, curKey)
                if (have && !ready) Thread { try { fetchRecommended(a, curKey) } catch (e: Exception) { android.util.Log.w("NativeBoot", "recommended refresh failed: ${SpLog.msg(e)}") } }.start()
                if (tabMode != "home") return@Thread
                val plugin = NativeHomePlugin.instance ?: return@Thread
                lastHeader = header(a.applicationContext, curTitle, 0, "", "home").toString()
                a.runOnUiThread {
                    plugin.clearBillboardNative()
                    plugin.showLibHeaderJson(lastHeader)
                    plugin.showRowsJson(json, false)
                }
                android.util.Log.i("NativeBoot", "browse tab home rows=" + JSONObject(json).optJSONArray("rows")?.length() + " in ${System.currentTimeMillis() - t0}ms" + if (have) " (cached)" else "")
            } catch (e: Exception) { android.util.Log.w("NativeBoot", "browse tab home failed: ${SpLog.msg(e)}") }
        }.start()
    }

    /** A collection or studio from its tab: its titles as the same poster grid; Back returns to the tab's own grid. */
    private fun openSub(a: Activity, key: String) {
        Thread {
            try {
                val items: List<JSONObject>
                if (tabMode == "collections") {
                    val state = MirroredPlexState(AppPrefs(a.applicationContext))
                    val pages = com.servermanagerportal.mediaplayer.data.LibraryPages(PlexClient(state, HttpUrlTransport()), state)
                    items = Js.list(pages.collection(key, mapOf("section" to curKey)).opt("children"))
                } else {
                    val m = studioMeta[key]
                    val state = MirroredPlexState(AppPrefs(a.applicationContext))
                    val pages = com.servermanagerportal.mediaplayer.data.LibraryPages(PlexClient(state, HttpUrlTransport()), state)
                    val alts = m?.optJSONArray("alts")?.let { arr -> (0 until arr.length()).map { arr.optString(it) } } ?: emptyList()
                    items = Js.list(pages.studio(key, mapOf("name" to Js.str(m?.opt("title")), "section" to curKey, "type" to curType), alts).opt("items"))
                }
                subName = key
                show(a, cardsOf(a, items), tabMode)
                android.util.Log.i("NativeBoot", "browse sub $key count=${items.size}")
            } catch (e: Exception) { android.util.Log.w("NativeBoot", "browse sub failed: ${SpLog.msg(e)}") }
        }.start()
    }

    private fun upFromSub(a: Activity) {
        subName = ""
        val plugin = NativeHomePlugin.instance ?: return
        lastData = tabData
        plugin.showBrowseJson(lastData, 960.0, NativeTheme.spaced(NativeTheme.surface))
    }

    fun close() {
        if (!open) return
        open = false
        restoreRecent()
        NativeChrome.refresh()
        NativeHomePlugin.instance?.showLibHeaderJson(JSONObject().put("vw", 960).put("hidden", true).toString())
    }

    private fun alpha(): JSONObject {
        val letters = JSONArray().put(JSONObject().put("key", "").put("title", "All")).put(JSONObject().put("key", "#").put("title", "#"))
        for (c in 'A'..'Z') letters.put(JSONObject().put("key", c.toString()).put("title", c.toString()))
        return JSONObject().put("cx", 942.75).put("top", 19).put("pitch", 18.03).put("w", 21.11).put("h", 15).put("size", 10).put("letters", letters)
    }

    private fun tab(k: String, t: String, x: Double, w: Double, active: Boolean) = JSONObject().put("k", k).put("t", t).put("a", active)
        .put("x", x).put("y", 19.5).put("w", w).put("h", 26).put("c", if (active) -1 else -1929379841L.toInt()).put("bg", 0)

    private fun header(context: Context, title: String, total: Int, sort: String = "Title", active: String = "browse"): JSONObject {
        // Measured in the font the header draws with (layout units, as NativeLibHeader draws them): a per-character guess was
        // tuned for the old font and cut wider fonts off ("Movi...", "8,959 titl...").
        fun width(text: String, size: Float, weight: Int, spacing: Float): Double {
            val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
            p.typeface = NativeHomeView.font(context, weight); p.textSize = size; p.letterSpacing = spacing
            return p.measureText(text).toDouble()
        }
        val tw = width(title, 18.5f, 800, -0.02f)
        val countText = String.format(java.util.Locale.US, "%,d titles", total)
        val countW = width(countText, 10f, 500, 0f)
        val x0 = 67.5 + tw + 22.5
        val tabs = JSONArray()
        tabs.put(tab("library-tab-home", "Recommended", x0, 97.34, active == "home"))
        tabs.put(tab("library-tab-browse", "Browse", x0 + 100.84, 56.81, active == "browse"))
        tabs.put(tab("library-tab-collections", "Collections", x0 + 161.15, 77.62, active == "collections"))
        tabs.put(tab("library-tab-studios", "Studios", x0 + 242.27, 57.95, active == "studios"))
        tabs.put(tab("library-options", "⋯", x0 + 303.71, 26.78, false))
        fun button(k: String, t: String, x: Double, w: Double, lx: Double, lw: Double, ix: Double, iy: Double, iw: Double, sw: Double, paths: List<String>) =
            JSONObject().put("k", k).put("t", t).put("a", false).put("x", x).put("y", 57.5).put("w", w).put("h", 27.5).put("c", -1).put("bg", 268435455)
                .put("s", 10).put("wt", 700).put("lx", lx).put("lw", lw).put("bc", 704643071).put("bw", 0.5)
                .put("sh", JSONArray().put(JSONObject().put("d", JSONArray(paths)).put("x", ix).put("y", iy).put("w", iw).put("h", iw).put("c", -1).put("sw", sw).put("vb", 24)))
        // The two buttons are sized from their text in the font the header draws with (as the title and count are): their labels were cut
        // off ("Filte…") wherever that font is wider than the one the fixed widths were measured in. Heights, icon spots and the web
        // numbers for a 5-letter label ("Title") are kept: only the text width moves.
        val sortW = width(sort, 10f, 700, 0.02f) + 1.0
        val filtersW = width("Filters", 10f, 700, 0.02f) + 1.0
        val dx = sortW - 20.27 // how much wider than the web's "Title" the sort label is
        val fdx = dx + (filtersW - 28.37)
        if (active == "browse") tabs.put(button("library-sort", sort, 65.5, 57.77 + dx, 92.0, sortW, 76.5, 66.0, 10.5, 2.5, listOf("m5 12 7-7 7 7", "M12 19V5")))
        if (active == "browse") tabs.put(button("library-filters", "Filters", 126.77 + dx, 66.37 + (filtersW - 28.37), 153.77 + dx, filtersW, 137.77 + dx, 65.75, 11.0, 2.25,
            listOf("M10 5H3", "M12 19H3", "M14 3v4", "M16 17v4", "M21 12h-9", "M21 19h-5", "M21 5h-7", "M8 10v4", "M8 12H3")))
        return JSONObject().put("vw", 960).put("follow", true).put("hidden", false).put("size", 11.5).put("weight", 500).put("sp", 0.02)
            .put("notes", if (active != "browse" || total < 0) JSONArray() else JSONArray().put(JSONObject().put("t", countText).put("x", 203.64 + fdx).put("y", 63.75).put("w", countW + 2.0).put("h", 15).put("s", 10).put("c", -1426063361).put("pill", true)))
            .put("tabs", tabs).put("title", title).put("tx", 67.5).put("ty", 20).put("tw", tw + 8).put("th", 20).put("ts", 18.5)
    }
}
