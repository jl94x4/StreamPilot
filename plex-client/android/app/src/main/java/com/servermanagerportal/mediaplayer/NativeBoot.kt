package com.servermanagerportal.mediaplayer

import com.servermanagerportal.mediaplayer.data.ServerRepair
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import com.servermanagerportal.mediaplayer.data.BrowseCards
import com.servermanagerportal.mediaplayer.data.AppPrefs
import com.servermanagerportal.mediaplayer.data.HomeHubs
import com.servermanagerportal.mediaplayer.data.HeroShared
import com.servermanagerportal.mediaplayer.data.ItemImages
import com.servermanagerportal.mediaplayer.data.Js
import com.servermanagerportal.mediaplayer.data.MirroredPlexState
import com.servermanagerportal.mediaplayer.data.NativeSettings
import org.json.JSONArray
import org.json.JSONObject

/**
 * Plan item A4: a cold start with no web page. With the switch on (`smp_boot` / `noPage`, set by launching with
 * `--ez noPage true`; debuggable builds only) [MainActivity] points the WebView at a blank page and this object runs the
 * boot the page's `main.tsx` ran: stored session -> (sign-in | returning-launch profile picker) -> Home rows.
 *
 * What it does NOT replace (the web page still owns these, so with the switch on they are unreachable): the side menu and
 * every route behind it (Browse, Search, Live TV, Watchlist, Settings), the Home billboard / hero text, the first-run
 * setup after a fresh sign-in, "What's New", Watch Together. The Home rows built here are the plain hub rows
 * (`GET /home`), not the page's `tvHomeRows` (no per-library split, no Trailers / Watchlist / On Now rows).
 */
object NativeBoot {
    private const val PREFS = "smp_boot"
    private const val KEY = "noPage"

    /** Debug (`--ez forcePicker true`): show the "Who's watching?" picker even when auto sign-in remembers a profile. */
    @Volatile var forcePicker = false

    @Volatile var running = false
        private set

    /** On by default on a TV; `--ez noPage false` (stored) goes back to the web page, `--ez noPage true` forces it on elsewhere. */
    fun noPage(context: Context): Boolean = try {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.contains(KEY)) prefs.getBoolean(KEY, false) else isTv(context)
    } catch (_: Throwable) { false }

    private fun isTv(context: Context): Boolean {
        val pm = context.packageManager
        return pm.hasSystemFeature(PackageManager.FEATURE_LEANBACK) || pm.hasSystemFeature("android.software.leanback")
    }

    private fun dismissSplash(activity: Activity) = activity.runOnUiThread { NativeBootSplash.dismiss() }

    fun start(activity: Activity) {
        if (running) return
        running = true
        val context = activity.applicationContext
        appCtx = context
        com.servermanagerportal.mediaplayer.data.WatchedHook.listener = { key, watched -> watchedChanged(key, watched) }
        Thread {
            try {
                val routes = NativeItemExtras.routes(context)
                val all = setOf("all")
                val session = try { routes.handle("/api/auth/session", "GET", "", JSONObject(), all) } catch (_: Exception) { null }
                val token = MirroredPlexState(AppPrefs(context)).sessionToken()
                val authed = session?.optBoolean("authenticated") == true || (session == null && token.isNotEmpty())
                android.util.Log.i("NativeBoot", "session authed=$authed tv=${isTv(context)}")
                if (!authed) {
                    dismissSplash(activity)
                    NativeBootAuth.start(context) { afterAuth(activity, true) }
                } else if (isTv(context) && NativeBootAuth.setupPending(context)) {
                    // signed in, but the app was closed before "Make Home yours" was finished
                    dismissSplash(activity)
                    NativeBootAuth.startSetup(context) { afterAuth(activity, true) }
                } else afterAuth(activity, false)
            } catch (e: Exception) {
                android.util.Log.w("NativeBoot", "boot failed: ${SpLog.msg(e)}")
                NativeAppLog.add("server", "Could not reach the server: " + e.message)
                dismissSplash(activity)
                NativeNavigator.failPanel { start2(activity) }
            }
        }.start()
    }

    private fun start2(activity: Activity) { running = false; start(activity) }

    @Volatile private var homeReady = false
    @Volatile private var pendingLink: (() -> Unit)? = null

    /** A Watch Next card (`item`) or a system "search for X" (`search`) with no page: waits for Home, then opens it natively. */
    fun link(activity: Activity, kind: String, arg: String, server: String?) {
        val go = {
            activity.runOnUiThread {
                if (kind == "search") { NativeHomePlugin.instance?.clearBillboardNative(); NativeChrome.setActive("Search"); NativeSearch.openWith(activity, arg) }
                else Thread { try { NativeNavigator.open(activity.applicationContext, arg, server?.takeIf { it.isNotEmpty() }) } catch (e: Exception) { android.util.Log.w("NativeBoot", "link $arg failed: ${SpLog.msg(e)}") } }.start()
            }
            Unit
        }
        if (homeReady) go() else pendingLink = go
    }

    private fun afterAuth(activity: Activity, fresh: Boolean) {
        val context = activity.applicationContext
        // After a fresh sign-in the sign-in screens are gone and the first Home takes a while to load: the splash covers that wait (no black screen)
        if (fresh) activity.runOnUiThread { try { NativeBootSplash.show(activity, try { activity.packageManager.getPackageInfo(activity.packageName, 0).versionName.orEmpty() } catch (_: Exception) { "" }) } catch (_: Throwable) { } }
        Thread {
            try {
                if (!fresh && isTv(context)) {
                    val profiles = try { NativeItemExtras.routes(context).handle("/api/auth/plex/home-profiles", "GET", "", JSONObject(), setOf("all")) } catch (_: Exception) { null }
                    val users = profiles?.optJSONArray("users") ?: JSONArray()
                    val list = (0 until users.length()).mapNotNull { users.optJSONObject(it) }.filter { it.optString("id").isNotEmpty() }
                    val remembered = profiles?.optString("rememberUserId").orEmpty()
                    val rememberedHere = remembered.isNotEmpty() && list.any { it.optString("id") == remembered || it.optString("uuid") == remembered }
                    if (profiles?.optBoolean("available") == true && list.size > 1 && (!rememberedHere || forcePicker)) {
                        dismissSplash(activity)
                        NativeBootAuth.startPicker(context, JSONArray(list)) { showHome(activity) }
                        return@Thread
                    }
                }
                showHome(activity)
            } catch (e: Exception) {
                android.util.Log.w("NativeBoot", "after auth failed: ${SpLog.msg(e)}")
                showHome(activity)
            }
        }.start()
    }

    /** Loads `GET /home` and puts the rows up; a failure shows the same Retry panel a title that would not load shows. */
    private val homeLoading = java.util.concurrent.atomic.AtomicBoolean(false)

    @Volatile private var partialRetries = 0
    @Volatile private var bestHubs = 0
    /** The card at the end of a Recently Added row ("more~<library>") to the library it opens: library key, title, type. */
    /** A random-order row's order once it has been shown: kept until the next Home load, so a refresh, retry or late row never reshuffles the row you are on. */
    private val frozenOrder = java.util.concurrent.ConcurrentHashMap<String, List<String>>()

    private fun frozen(id: String, list: List<JSONObject>): List<JSONObject> {
        val keys = list.map { Js.str(it.opt("ratingKey")) }
        val saved = frozenOrder[id]
        if (saved == null) { frozenOrder[id] = keys; return list }
        val at = HashMap<String, Int>(); saved.forEachIndexed { i, k -> at.putIfAbsent(k, i) }
        // titles already shown keep their place; any new ones go on the end
        val out = list.sortedBy { at[Js.str(it.opt("ratingKey"))] ?: Int.MAX_VALUE }
        frozenOrder[id] = out.map { Js.str(it.opt("ratingKey")) }
        return out
    }

    internal val moreTargets = java.util.concurrent.ConcurrentHashMap<String, Array<String>>()
    /** ratingKey -> the 16:9 cover a hero row card got, kept so a later Home load (before its own covers come back) does not draw the plain backdrop over it. */
    private val heroArtMemo = java.util.concurrent.ConcurrentHashMap<String, Any>()

    private fun rememberHeroArt(hubs: Collection<JSONObject>) {
        for (h in hubs) { val a = h.optJSONArray("items") ?: continue; for (i in 0 until a.length()) { val it = a.optJSONObject(i) ?: continue; val k = Js.str(it.opt("ratingKey")); val art = it.opt("heroArt"); if (k.isNotEmpty() && art != null && art != JSONObject.NULL && Js.str(art).isNotEmpty()) heroArtMemo[k] = art } }
    }

    private fun applyHeroMemo(home: JSONObject) {
        if (heroArtMemo.isEmpty()) return
        val hubs = home.optJSONArray("hubs") ?: return
        for (h in 0 until hubs.length()) { val hub = hubs.optJSONObject(h) ?: continue; if (!Js.truthy(hub.opt("heroRow"))) continue
            val a = hub.optJSONArray("items") ?: continue
            for (i in 0 until a.length()) { val it = a.optJSONObject(i) ?: continue; if (Js.str(it.opt("heroArt")).isNotEmpty()) continue; heroArtMemo[Js.str(it.opt("ratingKey"))]?.let { art -> it.put("heroArt", art) } } }
    }
    @Volatile private var noPinServers: Set<String> = emptySet()

    private fun scheduleHomeRetry(activity: Activity) {
        if (partialRetries >= 4) return
        partialRetries++
        // backing off (5, 10, 15, 20 s): a slow server is given room, not hammered
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ retrying = true; showHome(activity) }, 5000L * partialRetries)
    }

    /** Home is incomplete: a server answered late (partial), or one of several enabled servers has no pinned rows in it yet. */
    private fun needsMore(context: Context, home: JSONObject): Boolean {
        val prefs = AppPrefs(context)
        val servers = MirroredPlexState(prefs).enabledServers().map { it.id }.toSet()
        if (servers.size < 2) return home.optBoolean("partial")
        // a server whose libraries are not in yet answered late; ("partial" stays set for good once a late server is remembered, so it is not asked)
        val libs = home.optJSONArray("libraries")
        val haveLibs = (0 until (libs?.length() ?: 0)).mapNotNull { libs?.optJSONObject(it)?.optString("serverId") }.toSet()
        if (servers.any { it !in haveLibs }) return true
        val hubs = home.optJSONArray("hubs") ?: return true
        val withPins = (0 until hubs.length()).mapNotNull { hubs.optJSONObject(it) }.filter { com.servermanagerportal.mediaplayer.data.HomeHubs.realPinnedHub(it) }.map { it.optString("serverId") }.toSet()
        // a server that never gets pinned rows (it has none) is asked for a few times, then left alone until the next launch
        val none = noPinServers
        val lacking = servers.filter { it !in withPins && it !in none }
        if (lacking.isEmpty()) return false
        if (partialRetries >= 4) { noPinServers = none + lacking; return false } // for this run only: a flaky server is tried again next launch
        return true
    }
    @Volatile private var retrying = false

    fun showHome(activity: Activity) {
        val context = activity.applicationContext
        // Two callers at start-up used to load Home twice at once (rows drawn, then drawn again): one load at a time
        if (!homeLoading.compareAndSet(false, true)) { android.util.Log.i("NativeBoot", "home load already running"); return }
        val wasRetry = retrying
        if (!wasRetry) { partialRetries = 0; bestHubs = 0 }
        retrying = false
        Thread {
            try {
                NativeAppearance.apply(context)
                com.servermanagerportal.mediaplayer.data.PlainHttp.allowPublic = AppPrefs(context).get("smp.allowPublicHttp") == "1"
                activity.runOnUiThread { NativeGarlandView.sync(activity) }
                // The last Home this profile saw goes up at once while the fresh one loads (the rows are replaced when it lands).
                if (!homeReady) {
                    if (isTv(context)) paintCachedHome(activity, context) else paintCachedPhoneHome(activity, context)
                    checkServerAddresses(context)
                    continueFirst(context)
                }
                // The first Home of a run has no pinned rows remembered yet, so a quick pass would draw only Recently Added and the rest would follow seconds later: ask for everything at once.
                var home = loadHome(context, !homeReady)
                // The pinned rows come from a slower server answer than Recently Added: when it timed out the first pass has none of them.
                // Ask again, patiently, rather than draw (or keep) a Home that is only Recently Added.
                if (!hasPinnedRows(home)) {
                    android.util.Log.i("NativeBoot", "home came back without pinned rows: asking again")
                    val again = try { loadHome(context, true) } catch (e: Exception) { null }
                    if (again != null && hasPinnedRows(again)) home = again
                }
                lastHome = home
                // A later load must never show less than an earlier one did (a server that answered thin this time): ask again instead of drawing it
                applyHeroMemo(home)
                val nHubs = home.optJSONArray("hubs")?.length() ?: 0
                if (wasRetry && nHubs < bestHubs && partialRetries < 4) { android.util.Log.i("NativeBoot", "home came back thinner ($nHubs < $bestHubs): asking again"); scheduleHomeRetry(activity); return@Thread }
                val gained = nHubs > bestHubs
                if (gained) bestHubs = nHubs
                val json = homeRows(context, home)
                if (JSONObject(json).optJSONArray("rows")?.length() == 0) throw IllegalStateException("Home has no rows")
                android.util.Log.i("NativeBoot", "home rows=" + JSONObject(json).optJSONArray("rows")?.length() + " plugin=" + (NativeHomePlugin.instance != null))
                NativeItemExtras.warmWatchlist(context)
                heroCovers(context, home)
                watchlistRow(context, home)
                trailersRow(context, home)
                onNowRow(context, home)
                NativeAppLog.add("home", "Home loaded: " + JSONObject(json).optJSONArray("rows")?.length() + " rows")
                if (isTv(context)) {
                    saveHomeCache(context, home, json)
                    drawRows(context, json, !wasRetry)
                    android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ if (!wasRetry) NativeHero.showFirst() }, 700) // a retry must not snap the billboard back to the first poster
                    val libs = (0 until (home.optJSONArray("libraries")?.length() ?: 0)).mapNotNull { home.optJSONArray("libraries")?.optJSONObject(it) }
                        .map { NativeChrome.Lib(Js.str(it.opt("key")), Js.str(it.opt("title")), Js.str(it.opt("type")), Js.str(it.opt("serverId")), Js.str(it.opt("serverName"))) }
                    NativeChrome.open = { title -> menuOpen(activity, title) }
                    if (chromeFromCache) { chromeFromCache = false } else {
                    val me = try { NativeItemExtras.routes(context).handle("/api/media-player/me", "GET", "", JSONObject(), setOf("all")) } catch (_: Exception) { null }
                    NativeHero.init(context)
                    val meThumb = me?.optString("thumb")?.takeIf { it != "null" }.orEmpty(); val meName = me?.optString("username").orEmpty()
                    if (wasRetry && NativeChrome.on) NativeChrome.updateLibs(libs, meThumb, meName) else NativeChrome.start(context, libs, meThumb, meName)
                    }
                }
                else {
                    val libs = (0 until (home.optJSONArray("libraries")?.length() ?: 0)).mapNotNull { home.optJSONArray("libraries")?.optJSONObject(it) }
                        .map { NativeChrome.Lib(Js.str(it.opt("key")), Js.str(it.opt("title")), Js.str(it.opt("type")), Js.str(it.opt("serverId")), Js.str(it.opt("serverName"))) }
                    val me = try { NativeItemExtras.routes(context).handle("/api/media-player/me", "GET", "", JSONObject(), setOf("all")) } catch (_: Exception) { null }
                    val meThumb = me?.optString("thumb")?.takeIf { it != "null" }.orEmpty(); val meName = me?.optString("username").orEmpty()
                    saveHomeCache(context, home, json)
                    val same = json == lastDrawn // the saved Home is already up and nothing changed: no redraw (it would reset the scroll)
                    lastDrawn = json
                    activity.runOnUiThread {
                        PhoneChrome.show(activity, libs, meThumb, meName)
                        PhoneChrome.homeJson = json
                        // the rows start under the bar (the web page's own bar sat there)
                        // over another screen they are only kept: going Home draws them
                        if (!same && !PhoneChrome.covered()) NativePhoneHomePlugin.instance?.showRowsJson(json, PhoneChrome.barHeight(activity))
                    }
                }
                dismissSplash(activity)
                NativeNavigator.hideFailPanel()
                homeReady = true
                startLive(activity)
                // the release notes, once per set (after the splash has gone and the rows are up)
                android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ NativeWhatsNewView.maybeShow(activity) }, 1200)
                if (isTv(context)) {
                    ServerCopies.warmAvatars(context); NativeHero.warmBrands()
                    Thread {
                        try { if (NativeItemExtras.routes(context).preferLocalConnections(AppPrefs(context))) NativeAppLog.add("server", "Using the home network address") }
                        catch (e: Exception) { SpLog.swallowed(e) }
                    }.start()
                }
                // A server that was slow to answer (its libraries are missing from the side menu): ask again a few times, it is kept once it has answered
                if (isTv(context) && needsMore(context, home)) scheduleHomeRetry(activity)
                pendingLink?.let { pendingLink = null; android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ it() }, 900) }
            } catch (e: Exception) {
                android.util.Log.w("NativeBoot", "home failed: ${SpLog.msg(e)}")
                NativeAppLog.add("home", "Home failed: " + e.message)
                dismissSplash(activity)
                NativeNavigator.failPanel { showHome(activity) }
            } finally { homeLoading.set(false); PhonePullRefresh.done() }
        }.start()
    }

    /** A press in the phone's menu. Home is the rows already on screen; the other screens are drawn for the phone one by one. */
    fun phoneMenuOpen(activity: Activity, title: String) {
        android.util.Log.i("NativeBoot", "phone menu $title")
        PhoneChrome.active = title
        if (title == "Search") { activity.runOnUiThread { PhoneList.close(false); PhoneContainer.close(false); PhoneLibrary.close(false); PhoneSearch.open(activity) }; return }
        if (PhoneContainer.isOpen) activity.runOnUiThread { PhoneContainer.close(false) }
        if (NativeWatchTogether.active) NativeWatchTogether.closeForMenu()
        if (PhoneSearch.isOpen) activity.runOnUiThread { PhoneSearch.close() }
        if (PhoneLibrary.isOpen) activity.runOnUiThread { PhoneLibrary.close(false) }
        if (PhoneList.isOpen) activity.runOnUiThread { PhoneList.close(false) }
        if (PhoneSettings.isOpen) activity.runOnUiThread { PhoneSettings.close(false) }
        if (PhoneInsights.isOpen) activity.runOnUiThread { PhoneInsights.close(false) }
        if (PhoneDownloads.isOpen) activity.runOnUiThread { PhoneDownloads.close(false) }
        if (PhoneLiveTv.isOpen) activity.runOnUiThread { PhoneLiveTv.close(false) }
        if (title == "Home") { activity.runOnUiThread { PhoneChrome.restoreHome(activity) }; NativePhoneHomePlugin.instance?.let { activity.runOnUiThread { showHome(activity) } }; return }
        if (title == "Insights") { activity.runOnUiThread { PhoneInsights.open(activity) }; return }
        if (title == "Live TV") { activity.runOnUiThread { PhoneLiveTv.open(activity) }; return }
        if (title == "Downloads") { activity.runOnUiThread { PhoneDownloads.open(activity) }; return }
        if (title == "Switch User") { PhoneChrome.active = "Home"; switchUser(activity); return }
        if (title == "Settings") { activity.runOnUiThread { PhoneSettings.open(activity) }; return }
        if (title == "Watchlist") { activity.runOnUiThread { PhoneList.open(activity, "watchlist") }; return }
        if (title == "Playlists") { activity.runOnUiThread { PhoneList.open(activity, "playlists") }; return }
        if (title == "History") { activity.runOnUiThread { PhoneList.open(activity, "history") }; return }
        val lib = NativeChrome.libraries().firstOrNull { it.title == title }
        if (lib != null) { activity.runOnUiThread { PhoneLibrary.open(activity, lib.key, lib.title, lib.type) }; return }
        activity.runOnUiThread { AppToast.show(activity, "$title is not on the phone yet.", false) }
        PhoneChrome.active = "Home"
    }

    /** A press in the side menu. Home puts the rows back; a library opens Browse; the rest are not native yet. */
    private fun menuOpen(activity: Activity, title: String) {
        android.util.Log.i("NativeBoot", "menu $title")
        if (title == "Home") { frozenOrder.clear(); NativeHomePlugin.instance?.restoreHome(); showHome(activity); return } // each Home press refreshes once
        // a library keeps Home's logo and description on screen until its own page is ready (NativeBrowse.open clears them as it appears)
        if (title != "Home" && NativeChrome.libraries().none { it.title == title }) NativeHomePlugin.instance?.clearBillboardNative()
        if (title == "Search") { NativeSearch.open(activity); return }
        if (title == "Insights") { NativeInsights.open(activity); return }
        if (title == NativeChrome.PICKS) { NativePicks.open(activity); return }
        if (title == "Live TV") { NativeLiveTv.open(activity); return }
        if (title == "IPTV") {
            // with an account: the IPTV channels (their own tab in Live TV); without one: the screen to add it
            // with an account: the IPTV page (Live / Movies / Series); without one: the screen to add it
            NativeIptvVod.open(activity)
            return
        }
        if (title == "History") { NativeBrowse.openList(activity, "history"); return }
        if (title == "Switch User") { switchUser(activity); return }
        if (title == "Watchlist") { NativeBrowse.openList(activity, "watchlist"); return }
        if (title == "Playlists") { NativeBrowse.openList(activity, "playlists"); return }
        if (title == "Settings") { NativeSettingsScreen.open(activity, NativeChrome.libraries()); return }
        if (title == "More") { NativeSettingsScreen.open(activity, NativeChrome.libraries(), "layout"); return }
        val lib = NativeChrome.libraries().firstOrNull { it.title == title }
        if (lib != null) { NativeBrowse.open(activity, lib.key, lib.title, lib.type); return }
        AppToast.show(activity, "$title is not available without the web page yet.", false)
        NativeChrome.setActive("Home")
        NativeHomePlugin.instance?.focusRowsNative()
    }

    /** Switch User: the profile picker over everything; a pick (and its PIN) switches the session, then Home loads again for the new user. */
    private fun switchUser(activity: Activity) {
        val context = activity.applicationContext
        Thread {
            try {
                val profiles = NativeItemExtras.routes(context).handle("/api/auth/plex/home-profiles", "GET", "", JSONObject(), setOf("all"))
                val users = profiles?.optJSONArray("users") ?: JSONArray()
                val list = (0 until users.length()).mapNotNull { users.optJSONObject(it) }.filter { it.optString("id").isNotEmpty() }
                // a single profile or a plain account still gets the screen: it carries Log out
                NativeBrowse.close(); NativeSettingsScreen.close(); NativeChrome.stop()
                NativeHomePlugin.instance?.hideRowsNative()
                NativeBootAuth.startPicker(context, JSONArray(if (profiles?.optBoolean("available") == true) list else emptyList<JSONObject>())) { NativeChrome.setActive("Home"); homeReady = false; showHome(activity) }
            } catch (e: Exception) { android.util.Log.w("NativeBoot", "switch user failed: ${SpLog.msg(e)}") }
        }.start()
    }

    /** `GET /home` the way `PlexClientPlugin.home` answers it (the route table has no `/home`; the page asked the plugin). */
    @Volatile private var chromeFromCache = false
    @Volatile private var lastDrawn = ""

    /** Redraw Home's rows only when they differ from what is on screen: a redraw that changes nothing used to rebind everything mid-scroll. */
    /**
     * While Home is on screen, every 2 minutes ask for Continue Watching and Recently Added again: a new or finished title slides in or out of
     * its row, nothing else moves (Home stays frozen otherwise). It waits while a page, the player or the screensaver is up.
     */
    private var liveOn = false
    private fun startLive(activity: Activity) {
        if (liveOn) return
        liveOn = true
        val ui = android.os.Handler(android.os.Looper.getMainLooper())
        val tick = object : Runnable {
            override fun run() { try { liveCheck(activity) } catch (ex: Exception) { SpLog.swallowed(ex) }; ui.postDelayed(this, 120_000L) }
        }
        ui.postDelayed(tick, 120_000L)
    }

    @Volatile private var playedAt = 0L
    @Volatile private var playedKey = ""
    @Volatile private var playedFraction = 0.0 // -1: finished, so it should be gone

    @Volatile private var appCtx: Context? = null

    /**
     * A title was marked watched or unwatched (menu, title page, phone card). Finished ([remove]), it leaves Continue Watching at once; marked
     * unwatched it stays and only loses its progress bar (it goes when "Remove from Continue Watching" is picked). The server's own row follows.
     */
    fun watchedChanged(key: String, remove: Boolean = true) {
        if (key.isEmpty()) return
        liveUi.post {
            try {
                val old = JSONObject(lastDrawn.ifEmpty { return@post })
                val rows = old.optJSONArray("rows") ?: return@post
                var changed = false
                for (i in 0 until rows.length()) {
                    val r = rows.optJSONObject(i) ?: continue
                    if (!Regex("continue", RegexOption.IGNORE_CASE).containsMatchIn(r.optString("id") + " " + r.optString("title"))) continue
                    val items = r.optJSONArray("items") ?: continue
                    fun hit(o: JSONObject?): Boolean = o != null && (o.optString("key") == key || o.optJSONArray("rel")?.let { a -> (0 until a.length()).any { a.optString(it) == key } } == true)
                    if (!remove) {
                        for (j in 0 until items.length()) items.optJSONObject(j)?.takeIf { it.optString("key") == key && it.optDouble("progress", 0.0) > 0.0 }?.let { it.put("progress", 0); changed = true }
                        continue
                    }
                    if ((0 until items.length()).none { hit(items.optJSONObject(it)) }) continue
                    val next = JSONArray()
                    for (j in 0 until items.length()) if (!hit(items.optJSONObject(j))) next.put(items.get(j))
                    r.put("items", next)
                    changed = true
                }
                if (changed) {
                    val json = old.toString()
                    lastDrawn = json
                    pushLive(json)
                }
                (NativeHomePlugin.instance?.activity ?: NativePhoneHomePlugin.instance?.activity)?.let { liveSoon(it) }
            } catch (ex: Exception) { SpLog.swallowed(ex) }
        }
    }

    /** The title just played is not in the Continue Watching on screen: ask the server for it, build its card and put it first (the row too, if there was none). */
    private fun addPlayed(key: String, serverId: String, positionMs: Long, durationMs: Long) {
        val context = appCtx ?: return
        Thread {
            try {
                val prefs = AppPrefs(context)
                val state = MirroredPlexState(prefs)
                val client = com.servermanagerportal.mediaplayer.data.PlexClient(state, com.servermanagerportal.mediaplayer.data.HttpUrlTransport())
                val servers = state.enabledServers().sortedByDescending { it.id == serverId }
                val seasonPoster = NativeSettings(prefs).heroConfig().optBoolean("continueWatchingSeasonPoster", false)
                var item: JSONObject? = null
                for (s in servers) {
                    item = com.servermanagerportal.mediaplayer.data.ContinueWatching(client, s, servers.size > 1, seasonPoster).itemFor(key)
                    if (item != null) break
                }
                item ?: return@Thread
                item.put("viewOffset", positionMs)
                if (durationMs > 0) item.put("duration", durationMs)
                val built = JSONObject(homeRows(context, JSONObject().put("hubs", JSONArray()).put("continueWatching", JSONArray().put(item)), true))
                val row = built.optJSONArray("rows")?.optJSONObject(0) ?: return@Thread
                val card = row.optJSONArray("items")?.optJSONObject(0) ?: return@Thread
                if (durationMs > 0) card.put("progress", Math.min(1.0, positionMs.toDouble() / durationMs))
                liveUi.post {
                    try {
                        val old = JSONObject(lastDrawn.ifEmpty { return@post })
                        val rows = old.optJSONArray("rows") ?: return@post
                        val mine = Regex("continue", RegexOption.IGNORE_CASE)
                        val at = (0 until rows.length()).firstOrNull { mine.containsMatchIn(rows.getJSONObject(it).optString("id") + " " + rows.getJSONObject(it).optString("title")) }
                        val next = JSONArray()
                        if (at == null) { next.put(row); for (j in 0 until rows.length()) next.put(rows.get(j)) }
                        else {
                            val cwRow = rows.getJSONObject(at)
                            val items = cwRow.optJSONArray("items") ?: JSONArray()
                            if ((0 until items.length()).any { items.optJSONObject(it)?.optString("key") == key }) return@post // the server's own list has it by now
                            val cards = JSONArray().put(card)
                            for (j in 0 until items.length()) cards.put(items.get(j))
                            cwRow.put("items", cards)
                            for (j in 0 until rows.length()) next.put(rows.get(j))
                        }
                        val json = old.put("rows", next).toString()
                        lastDrawn = json
                        pushLive(json)
                    } catch (ex: Exception) { SpLog.swallowed(ex) }
                }
            } catch (ex: Exception) { android.util.Log.w("NativeBoot", "played card failed: ${SpLog.msg(ex)}") }
        }.start()
    }

    /**
     * The saved Home is up but its Continue Watching is as old as the last run: ask each server for just that row (one quick request,
     * well before the full Home lands) and swap it in at once.
     */
    /**
     * Every start: ask each saved server address whether it still answers, before Home asks it for anything. A server whose IP changed (or whose
     * address is otherwise stale) is found again through plex.tv and the new address saved, instead of the app trusting the old one for ever.
     */
    private fun checkServerAddresses(context: Context) {
        try {
            val prefs = AppPrefs(context)
            ServerRepair.hook = { NativeItemExtras.routes(context).preferLocalConnections(prefs) }
            val state = MirroredPlexState(prefs)
            val http = com.servermanagerportal.mediaplayer.data.HttpUrlTransport()
            val t0 = android.os.SystemClock.uptimeMillis()
            val changed = ServerRepair.preflight(state.enabledServers()) { sv, timeout ->
                http.get(sv.uri.trimEnd('/') + "/identity", com.servermanagerportal.mediaplayer.data.PlexHeaders.build(state.clientId(), sv.accessToken), timeout); true
            }
            android.util.Log.i("NativeBoot", "server addresses checked in ${android.os.SystemClock.uptimeMillis() - t0}ms" + if (changed) ", an address was replaced" else "")
            if (changed) NativeAppLog.add("server", "A server's address had changed: now using one that works")
        } catch (ex: Exception) { SpLog.swallowed(ex) }
    }

    private fun continueFirst(context: Context) {
        if (lastDrawn.isEmpty()) return
        Thread {
            try {
                val t0 = android.os.SystemClock.uptimeMillis()
                val prefs = AppPrefs(context)
                val state = MirroredPlexState(prefs)
                val client = com.servermanagerportal.mediaplayer.data.PlexClient(state, com.servermanagerportal.mediaplayer.data.HttpUrlTransport())
                val servers = state.enabledServers()
                if (servers.isEmpty()) return@Thread
                val player = NativeSettings(prefs).player()
                val seasonPoster = NativeSettings(prefs).heroConfig().optBoolean("continueWatchingSeasonPoster", false)
                val pool = java.util.concurrent.Executors.newFixedThreadPool(servers.size)
                val missed = java.util.concurrent.atomic.AtomicBoolean(false)
                val futures = servers.map { first -> pool.submit<List<JSONObject>> {
                    var sv = first
                    val ts = android.os.SystemClock.uptimeMillis()
                    val path = com.servermanagerportal.mediaplayer.data.ContinueWatching.PATH
                    // A server that is up answers in well under a second. One that has not answered in 8 s is at a dead saved address, not slow:
                    // look for one that works (home network, then another direct address, then Plex's relay) and ask again, patiently, there.
                    var raw = try { client.pms(path, sv, 8000) } catch (ex: Exception) { android.util.Log.i("NativeBoot", "continue watching: ${sv.name} did not answer in ${android.os.SystemClock.uptimeMillis() - ts}ms: ${SpLog.msg(ex)}"); null }
                    if (raw == null) {
                        ServerRepair.attempt()
                        sv = MirroredPlexState(prefs).enabledServers().firstOrNull { it.id == first.id } ?: first
                        raw = try { client.pms(path, sv, 20000) } catch (ex: Exception) { android.util.Log.i("NativeBoot", "continue watching: ${sv.name} failed after ${android.os.SystemClock.uptimeMillis() - ts}ms: ${SpLog.msg(ex)}"); null }
                    }
                    if (raw == null) { missed.set(true); return@submit emptyList() }
                    android.util.Log.i("NativeBoot", "continue watching: ${sv.name} answered in ${android.os.SystemClock.uptimeMillis() - ts}ms")
                    val cw = com.servermanagerportal.mediaplayer.data.ContinueWatching(client, sv, servers.size > 1, seasonPoster)
                    val list = cw.plexContinueWatchingItems(raw)
                    val within = com.servermanagerportal.mediaplayer.data.ContinueWatching.withinOnDeckWeeks(list, cw.onDeckWeeks(), System.currentTimeMillis())
                    try { cw.stampShowLatestAired(within, player.optString("continueWatchingSort", "plex"), false) } catch (_: Exception) { within }
                } }
                val seen = HashSet<String>()
                val items = ArrayList<JSONObject>()
                for (f in futures) for (it in (try { f.get() } catch (_: Exception) { missed.set(true); emptyList<JSONObject>() })) {
                    val type = it.optString("type")
                    if (type == "track" || type == "album" || type == "artist") continue
                    val k = if (type == "episode" && it.optString("grandparentRatingKey").isNotEmpty()) "show:" + it.optString("grandparentRatingKey")
                        else if (type == "season" && it.optString("parentRatingKey").isNotEmpty()) "show:" + it.optString("parentRatingKey") else "item:" + it.optString("ratingKey")
                    if (it.optString("ratingKey").isEmpty() || !seen.add(k)) continue
                    items.add(it)
                }
                pool.shutdown()
                // The live row is always what shows first, however long a server takes (up to 20 s): one that never answered leaves its titles out until the full Home fills them in
                if (missed.get()) android.util.Log.i("NativeBoot", "continue watching: a server did not answer, its titles follow with the full Home")
                if (items.isEmpty()) return@Thread
                val built = JSONObject(homeRows(context, JSONObject().put("hubs", JSONArray()).put("continueWatching", JSONArray(items)), true))
                val row = built.optJSONArray("rows")?.optJSONObject(0) ?: return@Thread
                val fresh = row.optJSONArray("items") ?: return@Thread
                liveUi.post {
                    try {
                        if (homeReady) return@post // the full Home already landed with its own fresh row
                        val old = JSONObject(lastDrawn.ifEmpty { return@post })
                        val rows = old.optJSONArray("rows") ?: return@post
                        val mine = Regex("continue", RegexOption.IGNORE_CASE)
                        val at = (0 until rows.length()).firstOrNull { mine.containsMatchIn(rows.getJSONObject(it).optString("id") + " " + rows.getJSONObject(it).optString("title")) }
                        if (at != null) rows.getJSONObject(at).put("items", fresh)
                        else { // the saved row was left out: the fresh one goes in first
                            val next = JSONArray(); next.put(row); for (i in 0 until rows.length()) next.put(rows.get(i))
                            old.put("rows", next)
                        }
                        val json = old.toString()
                        if (json == lastDrawn) return@post
                        lastDrawn = json
                        val a = NativePhoneHomePlugin.instance?.activity
                        if (at == null && (a == null || isTv(a.applicationContext))) { NativeHomePlugin.instance?.showRowsJson(json); NativeHero.firstFromRow(fresh.optJSONObject(0)?.optString("key").orEmpty()); NativeHero.showFirst() }
                        else pushLive(json)
                        android.util.Log.i("NativeBoot", "continue watching refreshed first in ${android.os.SystemClock.uptimeMillis() - t0}ms")
                    } catch (ex: Exception) { SpLog.swallowed(ex) }
                }
            } catch (ex: Exception) { android.util.Log.w("NativeBoot", "continue first failed: ${SpLog.msg(ex)}") }
        }.start()
    }

    /** Home's rows without the Continue Watching row. */
    private fun withoutContinue(rowsJson: String): String = try {
        val o = JSONObject(rowsJson); val rows = o.optJSONArray("rows") ?: return rowsJson
        val keep = JSONArray()
        for (i in 0 until rows.length()) { val r = rows.getJSONObject(i); if (!Regex("continue", RegexOption.IGNORE_CASE).containsMatchIn(r.optString("id") + " " + r.optString("title"))) keep.put(r) }
        if (keep.length() == rows.length()) rowsJson else o.put("rows", keep).toString()
    } catch (_: Exception) { rowsJson }

    /** Plex has not recorded the stop yet: its Continue Watching still lacks the title, shows it less far on, or still holds a finished one. */
    private fun staleAfterPlay(fresh: JSONObject): Boolean {
        if (playedKey.isEmpty() || android.os.SystemClock.uptimeMillis() - playedAt > 120_000L) return false
        val rows = fresh.optJSONArray("rows") ?: return false
        for (i in 0 until rows.length()) {
            val r = rows.optJSONObject(i) ?: continue
            if (!Regex("continue", RegexOption.IGNORE_CASE).containsMatchIn(r.optString("id") + " " + r.optString("title"))) continue
            val items = r.optJSONArray("items") ?: continue
            val card = (0 until items.length()).mapNotNull { items.optJSONObject(it) }.firstOrNull { it.optString("key") == playedKey }
            return if (playedFraction < 0) card != null else card == null || card.optDouble("progress", 0.0) < playedFraction - 0.02
        }
        return false
    }
    private val liveUi = android.os.Handler(android.os.Looper.getMainLooper())

    /**
     * The player closed on [key]: its card in Continue Watching is updated at once from what we know (progress bar, first place, gone when
     * finished), without waiting for Plex. The server's own answer then follows (liveSoon) and replaces it.
     */
    fun playbackStopped(key: String, positionMs: Long, durationMs: Long, ended: Boolean, serverId: String = "") {
        playedAt = android.os.SystemClock.uptimeMillis()
        if (key.isEmpty()) return
        if (key.startsWith("iptv:")) { NativeIptvVod.onPlayed(key, positionMs, ended || (durationMs > 0 && positionMs >= durationMs * 0.95)); return } // an IPTV film or episode: kept on this device only
        val done0 = ended || (durationMs > 0 && positionMs >= durationMs * 0.95)
        playedKey = key; playedFraction = if (done0) -1.0 else if (durationMs > 0) positionMs.toDouble() / durationMs else 0.0
        liveUi.post {
            try {
                val old = JSONObject(lastDrawn.ifEmpty { return@post })
                val rows = old.optJSONArray("rows") ?: return@post
                var changed = false
                var seen = false
                for (i in 0 until rows.length()) {
                    val r = rows.optJSONObject(i) ?: continue
                    if (!Regex("continue", RegexOption.IGNORE_CASE).containsMatchIn(r.optString("id") + " " + r.optString("title"))) continue
                    val items = r.optJSONArray("items") ?: continue
                    val at = (0 until items.length()).firstOrNull { items.optJSONObject(it)?.optString("key") == key } ?: continue
                    seen = true
                    val card = items.getJSONObject(at)
                    val done = ended || (durationMs > 0 && positionMs >= durationMs * 0.95)
                    val next = JSONArray()
                    if (!done) {
                        if (durationMs > 0) card.put("progress", Math.min(1.0, positionMs.toDouble() / durationMs))
                        next.put(card)
                    }
                    for (j in 0 until items.length()) if (j != at) next.put(items.get(j))
                    r.put("items", next)
                    changed = true
                }
                // A title that was never in Continue Watching (a first play of a show or film): its card is made from the server's own record of it
                if (!seen && !done0) { addPlayed(key, serverId, positionMs, durationMs); return@post }
                if (!changed) return@post
                val json = old.toString()
                lastDrawn = json
                pushLive(json)
            } catch (ex: Exception) { SpLog.swallowed(ex) }
        }
    }

    /**
     * Back from the player (or another page): check Continue Watching again and again until Plex's answer differs from what is shown. After a
     * play it keeps trying for about 90 s (a stop is recorded a moment later, a slow server later still); a busy or unfocused moment just tries again.
     */
    fun liveSoon(activity: Activity) {
        if (!liveOn) return
        val afterPlay = android.os.SystemClock.uptimeMillis() - playedAt < 30_000L
        val delays = if (afterPlay) longArrayOf(1_500L, 4_000L, 8_000L, 13_000L, 20_000L, 30_000L, 45_000L, 65_000L, 90_000L) else longArrayOf(3_000L, 12_000L)
        var step = 0
        val gen = ++liveGen
        fun next() {
            if (step >= delays.size || gen != liveGen) return
            val d = delays[step] - (if (step > 0) delays[step - 1] else 0L)
            step++
            liveUi.postDelayed({
                if (gen != liveGen) return@postDelayed
                try { liveCheck(activity, true) { changed -> if (!changed) liveUi.post { next() } } } catch (ex: Exception) { SpLog.swallowed(ex); next() }
            }, d)
        }
        next()
    }
    @Volatile private var liveGen = 0

    /** Fresh Home rows reach whichever Home is drawn: the TV's rows slide in place, the phone's rebind under whatever page is on top. */
    private fun pushLive(json: String) {
        val a = NativePhoneHomePlugin.instance?.activity
        if (a != null && !isTv(a.applicationContext)) {
            PhoneChrome.homeJson = json
            NativePhoneHomePlugin.instance?.showRowsJson(json, PhoneChrome.barHeight(a))
        } else NativeHomePlugin.instance?.showRowsLive(json)
    }

    /** A poster, background or logo was just changed in Manage: what was held about the title is dropped and every card of it on Home takes the new picture now. */
    fun artworkChanged(context: Context, key: String, serverId: String?) {
        NativeItemExtras.forgetAnswers()
        com.servermanagerportal.mediaplayer.data.HomeLoader.clearCaches()
        NativeHero.forgetDrawn()
        Thread {
            try {
                val item = NativeItemExtras.fetchItem(context, key, serverId, false)?.optJSONObject("item") ?: return@Thread
                NativeHero.put(item) // its clear logo and background for the title block
                val captions = BrowseCards.Captions(sub = { "" }, note = { "" })
                val img = BrowseCards.cards(listOf(item), false, captions, "bottom-left", false, null).optJSONObject(0)?.optString("img").orEmpty()
                val backdrop = BrowseCards.absoluteUrl(ItemImages.backdrop(absoluteArt(item), NativeItemExtras.device(context, false)).orEmpty())
                val old = JSONObject(lastDrawn.ifEmpty { return@Thread })
                val rows = old.optJSONArray("rows") ?: return@Thread
                var hit = 0
                for (i in 0 until rows.length()) {
                    val row = rows.getJSONObject(i)
                    val items = row.optJSONArray("items") ?: continue
                    for (j in 0 until items.length()) {
                        val c = items.optJSONObject(j) ?: continue
                        if (c.optString("key") != key) continue
                        if (img.isNotEmpty() && row.optString("aspect") == "2/3" && item.optString("type") != "episode") c.put("img", img) // an episode's own picture is a still, not the poster its card shows
                        if (backdrop.isNotEmpty()) c.put("backdrop", backdrop)
                        hit++
                    }
                }
                val json = old.toString()
                if (hit == 0 || json == lastDrawn) return@Thread
                lastDrawn = json
                pushLive(json)
                updateCachedRows(context, json)
            } catch (e: Exception) { android.util.Log.w("NativeBoot", "artwork refresh failed: ${SpLog.msg(e)}") }
        }.start()
    }

    /** [done] is told whether the rows changed; false also when this moment was no good (busy, no focus, not on Home), so the caller may try again. */
    private fun liveCheck(activity: Activity, now: Boolean = false, done: ((Boolean) -> Unit)? = null) {
        val context = activity.applicationContext
        if (!homeReady || homeLoading.get() || !activity.hasWindowFocus() || NativeScreensaver.isShowing) { done?.invoke(false); return }
        if (!now && android.os.SystemClock.uptimeMillis() - lastMoveAt < 10_000L) { done?.invoke(false); return } // never while the remote is being used; the next check picks it up
        // a page on top does not stop the refresh any more: the rows are kept and applied when Home is back (showRowsLive holds them)
        if (isTv(context) && !NativeChrome.onHome && !NativeNavigator.active) { done?.invoke(false); return }
        Thread {
            var changedRows = false
            try {
                if (!homeLoading.compareAndSet(false, true)) return@Thread
                val home = try { loadHome(context) } finally { homeLoading.set(false) }
                applyHeroMemo(home)
                try { checkWatchlist(context) } catch (e: Exception) { SpLog.swallowed(e) }
                val fresh = JSONObject(homeRows(context, home))
                if (staleAfterPlay(fresh)) return@Thread // not yet: asked again soon
                val old = JSONObject(lastDrawn.ifEmpty { return@Thread })
                val oldRows = old.optJSONArray("rows") ?: return@Thread
                val oldById = (0 until oldRows.length()).associate { oldRows.getJSONObject(it).optString("id") to oldRows.getJSONObject(it) }
                val mine = Regex("recent|continue|watchlist", RegexOption.IGNORE_CASE)
                val next = JSONArray()
                val freshRows = fresh.optJSONArray("rows") ?: return@Thread
                for (i in 0 until freshRows.length()) {
                    val r = freshRows.getJSONObject(i)
                    val id = r.optString("id")
                    next.put(if (mine.containsMatchIn(id + " " + r.optString("title"))) r else (oldById[id] ?: r))
                }
                val json = old.put("rows", next).toString()
                if (json == lastDrawn) return@Thread
                lastHome = home
                lastDrawn = json
                pushLive(json)
                updateCachedRows(context, json)
                changedRows = true
            } catch (e: Exception) { android.util.Log.w("NativeBoot", "live refresh failed: ${SpLog.msg(e)}") }
            finally { done?.invoke(changedRows) }
        }.start()
    }

    /** Home is frozen once the user has moved on it: late answers (retries, covers, Watchlist, trailers) wait for the next Home press or launch. */
    @Volatile private var moved = false
    @Volatile private var deferred = false
    @Volatile private var lastMoveAt = 0L
    fun userMoved() { moved = true; lastMoveAt = android.os.SystemClock.uptimeMillis() }

    private fun drawRows(context: Context, json: String, force: Boolean = false) {
        if (force) { moved = false; deferred = false }
        // before the unchanged check: a launch whose fresh Home matches the saved one must still keep its cards' details
        NativeHero.saveCards(context, homeCacheKey(), json, lastDrawn)
        if (json == lastDrawn) return
        if (!force && moved) {
            // The remote is in use: rows that are new (a second server answering late) are slipped in without touching what is drawn; anything else waits
            if (NativeHomePlugin.instance?.showRowsInsert(json) == true) { lastDrawn = json; android.util.Log.i("NativeBoot", "late rows slipped in without a redraw") } else deferred = true
            updateCachedRows(context, json); return
        }
        lastDrawn = json
        NativeHomePlugin.instance?.showRowsJson(json)
        updateCachedRows(context, json)
    }

    private fun updateCachedRows(context: Context, json: String) {
        try {
            val prefs = AppPrefs(context)
            val old = JSONObject(prefs.get(homeCacheKey()) ?: return)
            val oldRows = try { JSONObject(old.optString("rows")).optJSONArray("rows")?.length() ?: 0 } catch (_: Exception) { 0 }
            val newRows = JSONObject(json).optJSONArray("rows")?.length() ?: 0
            if (newRows < oldRows - 1) return
            prefs.put(homeCacheKey(), old.put("at", System.currentTimeMillis()).put("rows", json).toString())
            if (isTv(context)) NativeHero.saveCards(context, homeCacheKey(), json)
        } catch (ex: Exception) { SpLog.swallowed(ex) }
    }
    /** How many cards the Continue Watching row of a drawn Home holds. */
    private fun cwCount(rowsJson: String): Int = try {
        val rows = JSONObject(rowsJson).optJSONArray("rows")
        (0 until (rows?.length() ?: 0)).map { rows!!.getJSONObject(it) }.firstOrNull { Regex("continue", RegexOption.IGNORE_CASE).containsMatchIn(it.optString("id") + " " + it.optString("title")) }?.optJSONArray("items")?.length() ?: 0
    } catch (_: Exception) { 0 }
    /** The phone remote's Continue Watching row: the cards this profile's Home last drew, nothing fetched. */
    fun recentForRemote(context: Context): List<JSONObject> = try {
        val rows = JSONObject(JSONObject(AppPrefs(context).get(homeCacheKey()) ?: return emptyList()).getString("rows")).optJSONArray("rows") ?: return emptyList()
        val row = (0 until rows.length()).mapNotNull { rows.optJSONObject(it) }.firstOrNull { it.optString("id").contains("ontinue") }
        val items = row?.optJSONArray("items")
        (0 until (items?.length() ?: 0)).mapNotNull { items?.optJSONObject(it) }.filter { it.optString("key").all { c -> c.isDigit() } && it.optString("key").isNotEmpty() }.take(20)
    } catch (_: Exception) { emptyList() }

    private fun homeCacheKey() = "smp.native.homeCache.v1:" + com.servermanagerportal.mediaplayer.data.NativeUserData.dataPrefix()

    private fun saveHomeCache(context: Context, home: JSONObject, json: String) {
        try {
            // A slow pinned-rows answer gives a thinner Home (only Recently Added): it must not replace a fuller saved one.
            val old = try { JSONObject(AppPrefs(context).get(homeCacheKey()) ?: "") } catch (_: Exception) { null }
            val oldRows = old?.optString("rows")?.let { try { JSONObject(it).optJSONArray("rows")?.length() ?: 0 } catch (_: Exception) { 0 } } ?: 0
            val newRows = JSONObject(json).optJSONArray("rows")?.length() ?: 0
            val fresh = System.currentTimeMillis() - (old?.optLong("at", 0L) ?: 0L) < 24L * 3600_000L
            // a Home with a server missing (it answered late) would drop that server's Continue Watching from what is shown first next time
            if (old != null && fresh && home.optBoolean("partial") && cwCount(json) < cwCount(old.optString("rows"))) { if (old.optJSONArray("hero") == null) AppPrefs(context).put(homeCacheKey(), old.put("hero", NativeHero.snapshot(30)).toString()); return }
            if (old != null && fresh && newRows < oldRows - 1) { if (old.optJSONArray("hero") == null) AppPrefs(context).put(homeCacheKey(), old.put("hero", NativeHero.snapshot(30)).toString()); return }
            val libs = home.optJSONArray("libraries") ?: JSONArray()
            val me = try { NativeItemExtras.routes(context).handle("/api/media-player/me", "GET", "", JSONObject(), setOf("all")) } catch (_: Exception) { null }
            AppPrefs(context).put(homeCacheKey(), JSONObject().put("at", System.currentTimeMillis()).put("rows", json).put("hero", NativeHero.snapshot(30)).put("libs", libs).put("thumb", me?.optString("thumb")?.takeIf { it != "null" }.orEmpty()).put("name", me?.optString("username").orEmpty()).toString())
            // The rows just saved are what the next launch draws: their cards' details are saved with them, or those show no text until the server answers.
            if (isTv(context)) NativeHero.saveCards(context, homeCacheKey(), json)
        } catch (e: Exception) { android.util.Log.w("NativeBoot", "home cache save: ${SpLog.msg(e)}") }
    }

    /** Phone: the last Home this profile saw goes up at once (bar, menu and rows) while the fresh one loads. */
    private fun paintCachedPhoneHome(activity: Activity, context: Context) {
        try {
            val saved = JSONObject(AppPrefs(context).get(homeCacheKey()) ?: return)
            val rows = saved.getString("rows")
            if (JSONObject(rows).optJSONArray("rows")?.length() == 0) return
            val libs = (0 until (saved.optJSONArray("libs")?.length() ?: 0)).mapNotNull { saved.optJSONArray("libs")?.optJSONObject(it) }
                .map { NativeChrome.Lib(Js.str(it.opt("key")), Js.str(it.opt("title")), Js.str(it.opt("type")), Js.str(it.opt("serverId")), Js.str(it.opt("serverName"))) }
            val shown = withoutContinue(rows)
            lastDrawn = shown
            activity.runOnUiThread {
                PhoneChrome.show(activity, libs, saved.optString("thumb"), saved.optString("name"))
                PhoneChrome.homeJson = shown
                NativePhoneHomePlugin.instance?.showRowsJson(shown, PhoneChrome.barHeight(activity))
            }
            dismissSplash(activity)
            android.util.Log.i("NativeBoot", "phone home painted from cache")
        } catch (e: Exception) { android.util.Log.w("NativeBoot", "phone home cache paint: ${SpLog.msg(e)}") }
    }

    private fun paintCachedHome(activity: Activity, context: Context) {
        try {
            val saved = JSONObject(AppPrefs(context).get(homeCacheKey()) ?: return)
            val plugin = NativeHomePlugin.instance ?: return
            val libs = (0 until (saved.optJSONArray("libs")?.length() ?: 0)).mapNotNull { saved.optJSONArray("libs")?.optJSONObject(it) }
                .map { NativeChrome.Lib(Js.str(it.opt("key")), Js.str(it.opt("title")), Js.str(it.opt("type")), Js.str(it.opt("serverId")), Js.str(it.opt("serverName"))) }
            lastDrawn = withoutContinue(saved.getString("rows")) // the saved Continue Watching is as old as the last run: it is never shown, the fresh row is put in as soon as it is read
            // the saved Home is what you see first: random-order rows keep that order when the fresh Home arrives (until the next Home press)
            try {
                val savedRows = JSONObject(lastDrawn).optJSONArray("rows")
                for (i in 0 until (savedRows?.length() ?: 0)) {
                    val r = savedRows!!.optJSONObject(i) ?: continue
                    val its = r.optJSONArray("items") ?: continue
                    frozenOrder.putIfAbsent(r.optString("id"), (0 until its.length()).mapNotNull { its.optJSONObject(it) }.filter { !it.optBoolean("viewMore") }.map { it.optString("key") })
                }
            } catch (ex: Exception) { SpLog.swallowed(ex) }
            saved.optJSONArray("hero")?.let { a -> for (i in 0 until a.length()) a.optJSONObject(i)?.let { NativeHero.put(it) } }
            try {
                val r0 = JSONObject(lastDrawn).optJSONArray("rows")?.optJSONObject(0)?.optJSONArray("items")
                if (r0 != null) for (i in 0 until r0.length()) { val c = r0.optJSONObject(i) ?: continue; if (!c.optBoolean("viewMore")) { NativeHero.firstFromRow(c.optString("key")); break } }
            } catch (ex: Exception) { SpLog.swallowed(ex) }
            NativeHero.init(context)
            NativeHero.loadCards(context, homeCacheKey())
            plugin.showRowsJson(lastDrawn)
            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ NativeHero.showFirst() }, 500)
            // the release notes as soon as the saved Home is up, not after every server has answered (that could take a while)
            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ NativeWhatsNewView.maybeShow(activity) }, 900)
            NativeChrome.open = { title -> menuOpen(activity, title) }
            NativeChrome.start(context, libs, saved.optString("thumb"), saved.optString("name"))
            chromeFromCache = true
            dismissSplash(activity)
            android.util.Log.i("NativeBoot", "home painted from cache")
        } catch (e: Exception) { android.util.Log.w("NativeBoot", "home cache paint: ${SpLog.msg(e)}") }
    }

    private fun hasPinnedRows(home: JSONObject): Boolean {
        val hubs = home.optJSONArray("hubs") ?: return false
        return (0 until hubs.length()).any { hubs.optJSONObject(it)?.let { h -> com.servermanagerportal.mediaplayer.data.HomeHubs.realPinnedHub(h) } == true }
    }

    private fun loadHome(context: Context, full: Boolean = false): JSONObject {
        val state = MirroredPlexState(AppPrefs(context))
        val transport = com.servermanagerportal.mediaplayer.data.HttpUrlTransport()
        val client = com.servermanagerportal.mediaplayer.data.PlexClient(state, transport)
        val player = NativeSettings(AppPrefs(context)).player()
        val hero = NativeSettings(AppPrefs(context)).heroConfig()
        val seasonPoster = hero.optBoolean("continueWatchingSeasonPoster", false)
        val nav = player.optJSONArray("libraryNavOrder")
        val settings = com.servermanagerportal.mediaplayer.data.HomeSettings(
            continueWatchingSort = player.optString("continueWatchingSort", "plex"),
            homeLibraryPicks = com.servermanagerportal.mediaplayer.data.HomeLibraries.normalizePicks(player.optJSONObject("homeLibraries")),
            continueWatchingSeasonPoster = seasonPoster,
            phone = !isTv(context),
            libraryNavOrder = (0 until (nav?.length() ?: 0)).map { nav!!.optString(it) },
            mixLibraries = player.optBoolean("mixLibraries", false),
        )
        val servers = state.enabledServers()
        if (servers.isEmpty()) throw IllegalStateException("No Plex server")
        val enrichmentFor = { server: com.servermanagerportal.mediaplayer.data.PlexServer ->
            com.servermanagerportal.mediaplayer.data.HeroEnrichment(client, server, servers.size > 1, HeroShared.cache, HeroShared.covers, transport, state::clientId,
                { listOf(state.ownerToken(), state.sessionToken(), server.accessToken) }, seasonPoster)
        }
        HeroShared.restoreOnce(context)
        val payload = com.servermanagerportal.mediaplayer.data.HomeService(client, servers, settings, HeroShared.cache, enrichmentFor).load(full)
        HeroShared.saveIfLearned(context)
        return payload
    }

    /**
     * Plex's own widescreen cover art for the "Heroes" rows. The first Home pass skips the provider lookup (it would hold the rows back),
     * so it runs here, after Home is up, and the rows are drawn again with the covers (the view only redraws the pictures that changed).
     */
    /** The Watchlist row (Settings > Home > Watchlist): fetched once Home is up, then Home is drawn again with it. */
    @Volatile private var onNowItems: List<JSONObject>? = null

    /** Settings > Home > Live TV On Now: what is airing now, as a row after the Watchlist (Plex Live TV only). */
    private fun onNowRow(context: Context, home: JSONObject) {
        if (!isTv(context) || !NativeSettings(AppPrefs(context)).player().optBoolean("showOnNowHome", false)) { onNowItems = null; return }
        Thread {
            try {
                val res = NativeItemExtras.routes(context).handle("/api/media-player/livetv/onnow", "GET", "", JSONObject(), setOf("all"))?.optJSONArray("items")
                val list = (0 until (res?.length() ?: 0)).mapNotNull { res!!.optJSONObject(it) }.filter { Js.str(it.opt("ratingKey")).isNotEmpty() }
                onNowItems = list
                android.util.Log.i("NativeBoot", "on now row " + list.size)
                if (list.isNotEmpty()) drawRows(context, homeRows(context, home))
            } catch (e: Exception) { android.util.Log.w("NativeBoot", "on now row failed: ${SpLog.msg(e)}") }
        }.start()
    }

    private fun watchlistRow(context: Context, home: JSONObject) {
        if (!isTv(context) || !NativeSettings(AppPrefs(context)).player().optBoolean("showWatchlist", true)) return
        Thread {
            try {
                watchlistSig = watchlistSignature(context)
                val list = fetchWatchlist(context)
                if (list.isEmpty() && watchlistItems == null) return@Thread
                watchlistItems = list
                android.util.Log.i("NativeBoot", "watchlist row " + list.size)
                drawRows(context, homeRows(context, home))
            } catch (e: Exception) { android.util.Log.w("NativeBoot", "watchlist row failed: ${SpLog.msg(e)}") }
        }.start()
    }

    private fun heroCovers(context: Context, home: JSONObject) {
        if (!isTv(context)) return
        Thread {
            try {
                val hubs = (0 until (home.optJSONArray("hubs")?.length() ?: 0)).mapNotNull { home.optJSONArray("hubs")?.optJSONObject(it) }
                android.util.Log.i("NativeBoot", "hero hubs: " + hubs.filter { Js.truthy(it.opt("heroRow")) }.joinToString { it.optString("title") + "@" + it.optString("serverId") + "#" + (it.optJSONArray("items")?.length() ?: 0) } + " of " + hubs.size)
                if (hubs.none { Js.truthy(it.opt("heroRow")) }) return@Thread
                val state = MirroredPlexState(AppPrefs(context))
                val transport = com.servermanagerportal.mediaplayer.data.HttpUrlTransport()
                val client = com.servermanagerportal.mediaplayer.data.PlexClient(state, transport)
                val servers = state.enabledServers()
                val seasonPoster = NativeSettings(AppPrefs(context)).player().optBoolean("continueWatchingSeasonPoster", false)
                val done = HashMap<JSONObject, JSONObject>()
                for (server in servers) {
                    val mine = hubs.filter { Js.truthy(it.opt("heroRow")) && (it.optString("serverId").isEmpty() || it.optString("serverId") == server.id) }
                    if (mine.isEmpty()) continue
                    val enrich = com.servermanagerportal.mediaplayer.data.HeroEnrichment(client, server, servers.size > 1, HeroShared.cache, HeroShared.covers, transport, state::clientId,
                        { listOf(state.ownerToken(), state.sessionToken(), server.accessToken) }, seasonPoster)
                    val out = enrich.heroArt(mine)
                    mine.indices.forEach { done[mine[it]] = out[it] }
                }
                android.util.Log.i("NativeBoot", "hero covers: hubs=" + done.size + " withArt=" + done.values.sumOf { v -> (0 until (v.optJSONArray("items")?.length() ?: 0)).count { Js.str(v.optJSONArray("items")?.optJSONObject(it)?.opt("heroArt")).isNotEmpty() } })
                rememberHeroArt(done.values)
                if (done.isEmpty() || done.all { (k, v) -> k.toString() == v.toString() }) return@Thread
                val next = JSONObject(home.toString())
                val arr = JSONArray()
                for (h in hubs) arr.put(done[h] ?: h)
                next.put("hubs", arr)
                val json = homeRows(context, next)
                android.util.Log.i("NativeBoot", "hero covers applied")
                drawRows(context, json)
            } catch (e: Exception) { android.util.Log.w("NativeBoot", "hero covers failed: ${SpLog.msg(e)}") }
        }.start()
    }

    /** The plain hub rows as the native Home draws them (`buildNativeHomePayload` of nativeHomePayload.ts, with the card choices of `BrowseCards`). */
    /** The Watchlist's titles, fetched after Home is up (the account's Watchlist is a request to Plex's cloud). */
    @Volatile private var watchlistItems: List<JSONObject>? = null
    @Volatile private var lastHome: JSONObject? = null
    @Volatile private var watchlistSig = ""

    private fun fetchWatchlist(context: Context): List<JSONObject> {
        val wl = NativeItemExtras.routes(context).handle("/api/media-player/watchlist", "GET", "", JSONObject(), setOf("all"))?.optJSONArray("items")
        return (0 until (wl?.length() ?: 0)).mapNotNull { wl!!.optJSONObject(it) }.filter { Js.str(it.opt("ratingKey")).isNotEmpty() }
    }

    private fun watchlistSignature(context: Context): String =
        NativeItemExtras.routes(context).handle("/api/media-player/watchlist/signature", "GET", "", JSONObject(), setOf("all"))?.optString("sig").orEmpty()

    /**
     * Titles added on another device: the full list is only rebuilt (a lookup on the server per title) when its keys have changed.
     * An answer that cannot be read leaves the row as it is.
     */
    private fun checkWatchlist(context: Context) {
        if (!isTv(context) || !NativeSettings(AppPrefs(context)).player().optBoolean("showWatchlist", true)) return
        val sig = watchlistSignature(context)
        if (sig.isEmpty() || sig == watchlistSig) return
        com.servermanagerportal.mediaplayer.data.ActivityPages.clearWatchlist()
        val list = fetchWatchlist(context)
        if (list.isEmpty()) return
        watchlistItems = list
        watchlistSig = sig
    }

    /** Only the Watchlist row changes, sliding in place as a live refresh does (held until Home is back when a page is on top). */
    private fun pushWatchlist(context: Context, home: JSONObject) {
        val fresh = JSONObject(homeRows(context, home)).optJSONArray("rows") ?: return
        val old = JSONObject(lastDrawn.ifEmpty { return })
        val oldRows = old.optJSONArray("rows") ?: return
        val oldById = (0 until oldRows.length()).associate { oldRows.getJSONObject(it).optString("id") to oldRows.getJSONObject(it) }
        val next = JSONArray()
        for (i in 0 until fresh.length()) {
            val r = fresh.getJSONObject(i)
            val id = r.optString("id")
            next.put(if (id == "home.watchlist") r else (oldById[id] ?: r))
        }
        val json = old.put("rows", next).toString()
        if (json == lastDrawn) return
        lastDrawn = json
        pushLive(json)
        updateCachedRows(context, json)
    }

    /**
     * A title was added to or removed from the Watchlist: the Home row follows at once. A removal needs no request; an add (or a change
     * without a library key, from a trailer card) fetches the new list, and once more shortly after in case Plex had not caught up.
     */
    fun watchlistChanged(context: Context, key: String, on: Boolean) {
        val home = lastHome ?: return
        if (on || key.isEmpty()) {
            Thread {
                try {
                    for (wait in longArrayOf(0L, 5_000L)) {
                        Thread.sleep(wait)
                        com.servermanagerportal.mediaplayer.data.ActivityPages.clearWatchlist()
                        val list = fetchWatchlist(context)
                        if (list.isEmpty()) continue
                        watchlistItems = list
                        pushWatchlist(context, lastHome ?: home)
                    }
                } catch (e: Exception) { android.util.Log.w("NativeBoot", "watchlist update failed: ${SpLog.msg(e)}") }
            }.start()
            return
        }
        val cur = watchlistItems ?: return
        watchlistItems = cur.filter { Js.str(it.opt("ratingKey")) != key }
        try { drawRows(context, homeRows(context, home), true) } catch (e: Exception) { android.util.Log.w("NativeBoot", "watchlist redraw failed: ${SpLog.msg(e)}") }
    }
    @Volatile private var trailerItems: List<JSONObject>? = null

    /** Settings > Home > Trailers: Plex's trailer hubs as a 16:9 row under Continue Watching, fetched after Home is up. */
    /** The trailers picked for this run, kept (with the settings that chose them) so Home's redraws do not shuffle them again. */
    @Volatile private var frozenTrailers: List<JSONObject>? = null
    @Volatile private var frozenSig = ""

    private fun trailersRow(context: Context, home: JSONObject) {
        if (!isTv(context)) return
        Thread {
            try {
                val p = NativeSettings(AppPrefs(context)).player()
                val sig = listOf("homeTrailers", "homeTrailersSources", "homeTrailersUpcomingOnly", "homeTrailersHideOwned", "homeTrailersArt").joinToString("|") { p.opt(it)?.toString().orEmpty() }
                val kept = frozenTrailers
                val list = if (kept != null && sig == frozenSig && kept.isNotEmpty() && NativeHomeTrailers.stillShown()) kept else NativeHomeTrailers.items(context).also { if (it.isNotEmpty()) { frozenTrailers = it; frozenSig = sig } }
                trailerItems = list
                android.util.Log.i("NativeBoot", "trailers row " + list.size)
                if (list.isNotEmpty()) drawRows(context, homeRows(context, home))
            } catch (e: Exception) { android.util.Log.w("NativeBoot", "trailers row failed: ${SpLog.msg(e)}") }
        }.start()
    }

    /** An item's backdrop path as a full address: a bare /library path (Continue Watching items) borrows the server and token of the item's poster address. */
    internal fun absoluteArt(item: JSONObject): String {
        val art = Js.str(item.opt("art")).trim()
        val thumb = Js.str(item.opt("thumb")).trim()
        if (art.isEmpty()) return Js.str(item.opt("heroArt")).ifEmpty { thumb }
        if (Regex("^https?://", RegexOption.IGNORE_CASE).containsMatchIn(art) || !art.startsWith("/") ) return art
        if (thumb.contains("/photo/:/transcode") && thumb.contains("url=")) return thumb.replace(Regex("url=[^&]*"), "url=" + java.net.URLEncoder.encode(art, "UTF-8"))
        val hero = Js.str(item.opt("heroArt"))
        return if (hero.startsWith("http")) hero else art
    }

    internal fun homeRows(context: Context, home: JSONObject, library: Boolean = false): String {
        applyHeroMemo(home) // every redraw (watchlist, trailers, retries) keeps the covers the hero rows already got
        val settings = NativeSettings(AppPrefs(context))
        val player = settings.player()
        val device = NativeItemExtras.device(context, false)
        val spoilerShows = player.optJSONArray("spoilerShows")
        val tv = isTv(context)
        val captions = BrowseCards.Captions(sub = { if (tv) "" else BrowseCards.posterSub(it) }, note = { "" })
        fun items(a: JSONArray?) = (0 until (a?.length() ?: 0)).mapNotNull { a?.optJSONObject(it) }.filter { Js.str(it.opt("ratingKey")).isNotEmpty() }
        fun row(id: String, title: String, list: List<JSONObject>, landscape: Boolean): JSONObject? {
            if (list.isEmpty()) return null
            val music = list.all { BrowseCards.isMusic(it) }
            list.take(40).forEach { NativeHero.put(it) }
            val cards = BrowseCards.cards(list.take(40), music, captions, "bottom-left", landscape, spoilerShows)
            for (i in 0 until cards.length()) {
                val item = list[i]
                if (!tv && cards.getJSONObject(i).optString("title").isEmpty()) cards.getJSONObject(i).put("title", Js.str(item.opt("title")))
                // Home's posters carry no watched tick (the hero's Watched chip says it); a library's hub rows keep theirs.
                if (!library) cards.getJSONObject(i).put("watched", false)
                cards.getJSONObject(i).put("rel", JSONArray().put(Js.str(item.opt("parentRatingKey"))).put(Js.str(item.opt("grandparentRatingKey"))))
                val art = absoluteArt(item)
                // a playlist has no backdrop: its square mosaic blown up behind the title looked smeared, so the billboard stays plain
                if (Js.str(item.opt("type")).lowercase() == "playlist") cards.getJSONObject(i).put("backdrop", "") else
                    cards.getJSONObject(i).put("backdrop", BrowseCards.absoluteUrl(ItemImages.backdrop(art, device).orEmpty()))
            }
            return JSONObject().put("id", id).put("title", title).put("aspect", if (landscape) "16/9" else if (music || list.all { Js.str(it.opt("type")).lowercase() == "playlist" }) "square" else "2/3") // a playlist's picture is a square mosaic: shown whole, not cropped into a portrait card
                .put("captions", !tv).put("round", false).put("items", cards)
        }
        val rows = JSONArray()
        val hubs = (0 until (home.optJSONArray("hubs")?.length() ?: 0)).mapNotNull { home.optJSONArray("hubs")?.optJSONObject(it) }
        val cwHub = hubs.firstOrNull { HomeHubs.continueHub(it) }
        val cw = items(cwHub?.optJSONArray("items")).ifEmpty { items(home.optJSONArray("continueWatching")) }.filter { !BrowseCards.isMusic(it) }
        // Settings > Home > Continue Watching layout: "title" draws wide cards (the episode's still, a film's cover art)
        val wide = player.optString("continueWatchingLayout") == "title"
        val cwCards = if (!wide) cw else cw.map { if (Js.str(it.opt("type")) == "episode" || Js.str(it.opt("heroArt")).isNotEmpty()) it else JSONObject(it.toString()).put("heroArt", absoluteArt(it)) }
        if (player.optBoolean("showContinueWatching", true)) row(cwHub?.optString("identifier").orEmpty().ifEmpty { "home.continueWatching" }, cwHub?.optString("title").orEmpty().ifEmpty { "Continue Watching" }, cwCards, wide)?.let { rows.put(it) }
        if (!library && player.optString("homeTrailers", "off") != "off") trailerItems?.takeIf { it.isNotEmpty() }?.let { tr ->
            val s = com.servermanagerportal.mediaplayer.data.Strings.forLocale(context, AppPrefs(context).get(com.servermanagerportal.mediaplayer.data.NativeUserData.dataPrefix() + "discoverUiLocale") ?: "en")
            row("home.trailers", s.t("mediaPlayerPage.homeTrailersTitle").takeIf { !it.startsWith("mediaPlayerPage.") } ?: "Trailers", tr, true)?.let { rows.put(it) }
        }
        if (!library && player.optBoolean("showWatchlist", true)) watchlistItems?.takeIf { it.isNotEmpty() }?.let { wl ->
            val s = com.servermanagerportal.mediaplayer.data.Strings.forLocale(context, AppPrefs(context).get(com.servermanagerportal.mediaplayer.data.NativeUserData.dataPrefix() + "discoverUiLocale") ?: "en")
            row("home.watchlist", s.t("mediaPlayerPage.navWatchlist").takeIf { !it.startsWith("mediaPlayerPage.") } ?: "Watchlist", wl.filter { !BrowseCards.isMusic(it) }, false)?.let { pushViewMore(context, it, arrayOf("watchlist")); rows.put(it) }
        }
        if (!library && player.optBoolean("showOnNowHome", false)) onNowItems?.takeIf { it.isNotEmpty() }?.let { now ->
            val s = com.servermanagerportal.mediaplayer.data.Strings.forLocale(context, AppPrefs(context).get(com.servermanagerportal.mediaplayer.data.NativeUserData.dataPrefix() + "discoverUiLocale") ?: "en")
            row("home.onnow", s.t("mediaPlayerPage.liveTvOnNow").takeIf { !it.startsWith("mediaPlayerPage.") } ?: "On Now", now, false)?.let { rows.put(it) }
        }
        val showBecause = player.optBoolean("showBecauseYouWatched", true)
        val showPlaylists = player.optBoolean("showPlaylists", true)
        val hideWatched = player.optBoolean("hideWatchedFromRecents", false)
        val seasonRecent = player.optBoolean("recentlyAddedSeasonPoster", false)
        for (hub in hubs) {
            if (HomeHubs.continueHub(hub)) continue
            val kind = com.servermanagerportal.mediaplayer.data.LibraryNavOrder.classify(hub)
            if (!showBecause && kind == "becauseYouWatched") continue
            if (!showPlaylists && kind == "playlist") continue
            var list = items(hub.optJSONArray("items"))
            if (Js.truthy(hub.opt("randomOrder")) && list.size > 1) list = frozen(hub.optString("identifier").ifEmpty { "hub:" + hub.optString("title") }, list)
            if (hideWatched && Regex("recent", RegexOption.IGNORE_CASE).containsMatchIn(hub.optString("identifier") + " " + hub.optString("title"))) list = list.filter { !it.optBoolean("watched") }
            // Settings > Home > Recently Added poster: an episode shows its season's poster instead of the series poster
            if (seasonRecent && Regex("recent", RegexOption.IGNORE_CASE).containsMatchIn(hub.optString("identifier") + " " + hub.optString("title"))) list = list.map { seasonPosterOf(it) }
            val hero = Js.truthy(hub.opt("heroRow"))
            val built = row(hub.optString("identifier").ifEmpty { "hub:" + hub.optString("title") }, hub.optString("title"), list, hero)
            if (built != null) { addViewMore(context, hub, home.optJSONArray("libraries"), built); rows.put(built) }
        }
        val orderedRows = if (library) rows else orderedHomeRows(player.optJSONArray("homeRowOrder"), rows, cwHub?.optString("identifier").orEmpty().ifEmpty { "home.continueWatching" })
        // the hero text starts on the first poster actually shown (not the first one ever loaded: Continue Watching may be off or moved)
        if (!library) orderedRows.optJSONObject(0)?.optJSONArray("items")?.optJSONObject(0)?.optString("key")?.takeIf { it.isNotEmpty() }?.let { NativeHero.firstKey = it }
        run {
            val pools = HashMap<String, List<JSONObject>>()
            pools["continue"] = cw
            pools["watchlist"] = watchlistItems.orEmpty()
            for (hub in hubs) pools["hub:" + hub.optString("identifier") + " " + hub.optString("title")] = items(hub.optJSONArray("items"))
            pools["all"] = pools.values.flatten().filter { !BrowseCards.isMusic(it) }
            if (!library) NativeScreensaver.setPools(pools) // a library page must not replace the screensaver pictures
        }
        return JSONObject().put("fresh", false).put("surface", NativeTheme.spaced(NativeTheme.page)).put("accent", NativeTheme.spaced(NativeTheme.accent))
            .put("tint", player.optBoolean("detailsArtworkTint", true)).put("rows", orderedRows).toString()
    }

    /**
     * A single library's Recently Added row ends in a "View More" card that opens that library newest-added first, as far back as
     * the library goes (the web version's tile). Rows that mix libraries (Mix libraries on) have no one library to open, so no card.
     */
    private fun addViewMore(context: Context, hub: JSONObject, libraries: JSONArray?, row: JSONObject) {
        val blob = hub.optString("identifier") + " " + hub.optString("hubKey") + " " + hub.optString("title")
        if (Regex("continue|ondeck|on[.\\s_-]?deck", RegexOption.IGNORE_CASE).containsMatchIn(blob)) return
        val serverId = hub.optString("serverId")
        val recent = Regex("recent", RegexOption.IGNORE_CASE).containsMatchIn(blob) && !Regex("playlist", RegexOption.IGNORE_CASE).containsMatchIn(blob)
        var target: Array<String>? = null
        if (recent) {
            val id = Regex("/sections/(\\d+)/recent", RegexOption.IGNORE_CASE).find(hub.optString("hubKey"))?.groupValues?.get(1)
                ?: Regex("recentlyadded\\.(\\d+)", RegexOption.IGNORE_CASE).find(hub.optString("identifier"))?.groupValues?.get(1)
            var lib: JSONObject? = null
            for (i in 0 until (libraries?.length() ?: 0)) {
                val l = libraries!!.optJSONObject(i) ?: continue
                if (id != null && l.optString("key").substringAfterLast("::") == id && (serverId.isEmpty() || l.optString("serverId").let { it.isEmpty() || it == serverId })) { lib = l; break }
            }
            if (lib != null) target = arrayOf("library", lib.optString("key"), lib.optString("title"), lib.optString("type"))
        }
        if (target == null) {
            // any other row with a list behind it (a collection, Trending, Music, Because you watched, a playlist): its full list
            var path = hub.optString("hubKey").takeIf { it.isNotEmpty() && it != "null" } ?: return
            if (!path.contains("::") && serverId.isNotEmpty()) path = "$serverId::$path"
            target = arrayOf("hub", path, hub.optString("title"), hub.optString("identifier"), if (Js.truthy(hub.opt("heroRow"))) "1" else "0")
        }
        pushViewMore(context, row, target!!)
    }

    /** Adds the "View More" card to [row]; pressing it opens [target] (kind "library" / "hub" / "watchlist" first). */
    private fun pushViewMore(context: Context, row: JSONObject, target: Array<String>) {
        val items = row.optJSONArray("items") ?: return
        val key = "more~" + row.optString("id")
        moreTargets[key] = target
        val label = com.servermanagerportal.mediaplayer.data.Strings.forLocale(context, AppPrefs(context).get(com.servermanagerportal.mediaplayer.data.NativeUserData.dataPrefix() + "discoverUiLocale") ?: "en").t("common.viewMore")
        items.put(JSONObject().put("key", key).put("img", "").put("backdrop", JSONObject.NULL).put("viewMore", true).put("label", label.takeIf { !it.startsWith("common.") } ?: "View More"))
    }

    /** The episode with its poster swapped from the series' to its season's (the image address names the metadata key). */
    private fun seasonPosterOf(item: JSONObject): JSONObject {
        if (Js.str(item.opt("type")) != "episode") return item
        val show = Js.str(item.opt("grandparentRatingKey")).filter { it.isDigit() }
        val season = Js.str(item.opt("parentRatingKey")).filter { it.isDigit() }
        val thumb = Js.str(item.opt("thumb"))
        if (show.isEmpty() || season.isEmpty() || thumb.isEmpty() || thumb == "null") return item
        val swapped = thumb.replace("metadata/$show/thumb", "metadata/$season/thumb").replace("metadata%2F$show%2Fthumb", "metadata%2F$season%2Fthumb")
        return if (swapped == thumb) item else JSONObject(item.toString()).put("thumb", swapped)
    }

    /** Settings > Home > Home row order: Continue Watching (with the trailers and Watchlist rows tucked under it), On Now and the Recently Added hubs, in the saved order. */
    private fun orderedHomeRows(saved: JSONArray?, rows: JSONArray, cwId: String): JSONArray {
        val order = ArrayList<String>()
        for (i in 0 until (saved?.length() ?: 0)) saved!!.optString(i).let { if (it in setOf("continueWatching", "onNow", "recents") && it !in order) order.add(it) }
        listOf("continueWatching", "onNow", "recents").forEach { if (it !in order) order.add(it) }
        val groups = hashMapOf("continueWatching" to ArrayList<JSONObject>(), "onNow" to ArrayList<JSONObject>(), "recents" to ArrayList<JSONObject>())
        for (i in 0 until rows.length()) {
            val r = rows.getJSONObject(i)
            val id = r.optString("id")
            val key = when (id) { cwId, "home.continueWatching", "home.trailers", "home.watchlist" -> "continueWatching"; "home.onnow" -> "onNow"; else -> "recents" }
            groups.getValue(key).add(r)
        }
        val out = JSONArray()
        for (k in order) groups.getValue(k).forEach { out.put(it) }
        return out
    }
}
