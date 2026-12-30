package com.servermanagerportal.mediaplayer

import android.app.Activity
import android.view.View
import android.view.ViewGroup
import com.servermanagerportal.mediaplayer.data.AppPrefs
import com.servermanagerportal.mediaplayer.data.HttpUrlTransport
import com.servermanagerportal.mediaplayer.data.Js
import com.servermanagerportal.mediaplayer.data.LiveTvScreen
import com.servermanagerportal.mediaplayer.data.LiveTvService
import com.servermanagerportal.mediaplayer.data.MirroredPlexState
import com.servermanagerportal.mediaplayer.data.NativeUserData
import com.servermanagerportal.mediaplayer.data.PlexClient
import com.servermanagerportal.mediaplayer.data.FreeTv
import com.servermanagerportal.mediaplayer.data.PlexFreeTv
import com.servermanagerportal.mediaplayer.data.PlutoTv
import com.servermanagerportal.mediaplayer.data.SamsungTv
import com.servermanagerportal.mediaplayer.data.iptv.XtreamSource
import com.servermanagerportal.mediaplayer.sptv.SptvController
import com.servermanagerportal.mediaplayer.data.Strings
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Live TV on the phone: the guide (a timeline grid as on the TV, [PhoneGuideView]) and On Now / Up next posters, laid out by
 * [LiveTvScreen] on the shared page container under the phone bar. Tapping a programme tunes that channel and opens the player.
 */
object PhoneLiveTv {
    @Volatile var isOpen = false
        private set
    private var activity: Activity? = null
    private var backdrop: View? = null
    private var previous: NativeHomePlugin.Interceptor? = null
    private var tab = "guide"
    private var genre = ""
    private var genreList: List<String> = emptyList()
    /** The free services in the guide, one tab each, as on the TV (IPTV has its own page there, so none here either). */
    private var freeGroups: List<JSONObject> = emptyList()
    private val freeIds = setOf(SptvController.SOURCE_ID, PlexFreeTv.SOURCE_ID, PlutoTv.SOURCE_ID, SamsungTv.SOURCE_ID, XtreamSource.SOURCE_ID)
    /** The timeline grid, up while a guide tab (not On Now) has channels to show. */
    private var guideView: PhoneGuideView? = null
    private var images: NativeHomeImages? = null
    /** Set by a new tab or genre: the grid goes back to the first channel and the time now. */
    @Volatile private var reset = false
    private var guideRows: List<JSONObject> = emptyList()
    private var onNowItems: List<JSONObject> = emptyList()
    private var strings: Strings? = null
    private var server = ""
    private var seq = 0
    private var busy = false
    /** The last guide loaded, per profile: shown at once on the next visit while it is read again. */
    private var cacheKey = ""
    @Volatile private var ticket = 0
    @Volatile private var loaded = false
    private var airs = ArrayList<JSONObject>()

    fun open(activity: Activity) {
        close(false)
        this.activity = activity
        isOpen = true; tab = "guide"; loaded = false; genre = ""; reset = true
        val mine = ++seq
        NativePhoneHomePlugin.instance?.hideRows()
        val parent = NativePhoneHomePlugin.parentFor(activity)
        val bd = View(activity); bd.setBackgroundColor(NativeTheme.page); bd.isClickable = true
        parent.addView(bd, 0, ViewGroup.MarginLayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        backdrop = bd
        // turned on its side (or back): the page is measured in the screen's width, so it is laid out again
        bd.addOnLayoutChangeListener { _, l, _, r, _, ol, _, oR, _ ->
            if (oR - ol > 0 && r - l != oR - ol && isOpen) {
                guideView?.let { v -> (v.layoutParams as? ViewGroup.MarginLayoutParams)?.let { it.topMargin = PhoneChrome.barHeight(activity); v.post { v.layoutParams = it } } }
                Thread { if (guideRows.isNotEmpty()) push("", "") }.start()
            }
        }
        previous = NativeHomePlugin.interceptor
        NativeHomePlugin.interceptor = NativeHomePlugin.Interceptor { event, _, key -> handle(event, key) }
        load(activity, mine)
    }

    /** Pull to refresh: the guide is read again; what is showing stays until the new one is in. */
    fun reload() {
        val a = activity ?: return
        if (isOpen) load(a, ++seq)
    }

    private fun load(activity: Activity, mine: Int) {
        Thread {
            try {
                val c = activity.applicationContext
                val prefs = AppPrefs(c)
                strings = Strings.forLocale(c, prefs.get(NativeUserData.dataPrefix() + "discoverUiLocale") ?: "en")
                val key = prefs.get(MirroredPlexState.KEY_HOME_USER).orEmpty()
                if (key != cacheKey) { freeGroups = emptyList(); guideRows = emptyList(); onNowItems = emptyList(); server = ""; cacheKey = key }
                push(if (guideRows.isEmpty()) "loading" else "", "")
                if (guideRows.isEmpty()) ticket = PhoneSkeleton.show(activity, PhoneSkeleton.GUIDE, PhoneChrome.barHeight(activity))
                val state = MirroredPlexState(prefs)
                val service = LiveTvService(PlexClient(state, HttpUrlTransport()), state, free = FreeTv.forApp(prefs))
                fun take(guide: JSONObject) {
                    val groups = Js.list(guide.opt("guides"))
                    guideRows = groups.flatMap { Js.list(it.opt("rows")) }
                    server = groups.firstOrNull()?.optJSONObject("source")?.optString("serverName").orEmpty()
                    freeGroups = groups.mapNotNull { it.optJSONObject("source") }.filter { it.optString("id") in freeIds && it.optString("id") != XtreamSource.SOURCE_ID && it.optString("id") != SptvController.SOURCE_ID }
                    addSptv(c, false) // the owner's own channels: one more tab, with or without a Plex guide
                }
                // Each server and free service shows as it arrives; a cached guide stays until the whole new one is in.
                val cached = guideRows.isNotEmpty()
                take(service.guide(mapOf("hours" to "4")) { if (mine == seq && !cached) { take(it); push("", ""); PhoneSkeleton.hide(ticket) } })
                loaded = true
                if (mine == seq) { push("", if (guideRows.isEmpty()) t("liveTvEmpty") else ""); PhoneSkeleton.hide(ticket) }
                PhonePullRefresh.done()
                // The free services come a first page at a time: the rest follow, as on the TV.
                val from = guideRows.flatMap { Js.list(it.opt("airings")) }.map { it.optLong("liveStartsAt") }.filter { it > 0 }.minOrNull() ?: (System.currentTimeMillis() / 1000)
                for (g in freeGroups) {
                    val sid = g.optString("id"); val total = g.optInt("channelCount")
                    var skip = guideRows.count { dvrOf(it) == sid }
                    var added = false
                    while (skip in 1 until total && mine == seq) {
                        val more = service.freeGuidePage(sid, from, System.currentTimeMillis() / 1000 + 4 * 3600, g.optInt("numberFrom", 1), skip)
                        if (more.isEmpty()) break
                        guideRows = guideRows + more
                        skip += more.size; added = true
                    }
                    if (added && mine == seq) push("", "")
                }
                if (mine == seq && SptvController.hasChannels(c)) { addSptv(c, true); push("", "") } // the guide behind each channel is topped up, then shown
                // On Now comes from the guide; the separate (slow) read is only for a guide with nothing on right now.
                val at = System.currentTimeMillis() / 1000
                if (guideRows.none { row -> Js.list(row.opt("airings")).any { it.optLong("liveStartsAt") <= at && it.optLong("liveEndsAt") > at } }) {
                    onNowItems = try { Js.list(service.onNow(emptyMap()).opt("items")) } catch (_: Exception) { emptyList() }
                    if (mine == seq && onNowItems.isNotEmpty()) push("", "")
                }
            } catch (e: Exception) {
                android.util.Log.w("PhoneLiveTv", "failed: ${SpLog.msg(e)}")
                if (mine == seq) { push("error", e.message ?: t("liveTvError")); PhoneSkeleton.hide(ticket) }
            } finally { PhonePullRefresh.done() }
        }.start()
    }

    /** SPTV (the app's own TV guide) as a tab: its channels' rows and a last row to make a channel. Blocking when [topUp] (network). */
    private fun addSptv(c: android.content.Context, topUp: Boolean) {
        try {
            guideRows = guideRows.filter { dvrOf(it) != SptvController.SOURCE_ID }
            freeGroups = freeGroups.filter { it.optString("id") != SptvController.SOURCE_ID }
            if (topUp) { SptvSyncNet.autoSync(c) { refreshSptv() }; SptvController.topUp(c) }
            val from = System.currentTimeMillis() / 1000 / 1800 * 1800
            val to = from + 4 * 3600
            if (topUp) SptvController.enrich(c, from, to)
            val rows = SptvController.rows(c, from, to) + SptvController.newChannelRow(from, to)
            guideRows = guideRows + rows
            freeGroups = freeGroups + SptvController.tabSource(rows.size)
        } catch (e: Exception) { android.util.Log.w("PhoneLiveTv", "SPTV rows failed: ${SpLog.msg(e)}") }
    }

    /** After a channel was made or changed: the SPTV rows are read again. */
    private fun refreshSptv() {
        val c = activity?.applicationContext ?: return
        Thread { addSptv(c, false); push("", ""); if (SptvController.hasChannels(c)) { addSptv(c, true); push("", "") } }.start()
    }

    private fun t(key: String) = strings?.t("mediaPlayerPage.$key").orEmpty()
    private fun s(v: Any?) = Js.str(v).let { if (it == "null") "" else it }
    private fun clock(unix: Long) = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(unix * 1000))
    private fun dvrOf(row: JSONObject) = Js.str(row.optJSONObject("channel")?.opt("dvrId"))
    private fun genresOf(row: JSONObject): Set<String> = Js.list(row.opt("airings")).flatMap { a ->
        a.optJSONArray("genres")?.let { g -> (0 until g.length()).map { i -> g.opt(i).let { x -> if (x is JSONObject) s(x.opt("tag")) else s(x) } } } ?: emptyList()
    }.filter { it.isNotEmpty() }.toSet()

    private fun channelName(title: String, number: String): String {
        var name = title.trim(); val num = number.trim()
        while (num.isNotEmpty() && name.startsWith("$num ") && name.length > num.length + 1) name = name.substring(num.length + 1).trim()
        return name
    }
    private fun airingTitle(a: JSONObject): String =
        if (s(a.opt("showTitle")).isNotEmpty() && s(a.opt("episodeTitle")).isNotEmpty()) s(a.opt("showTitle")) else s(a.opt("episodeTitle")).ifEmpty { s(a.opt("title")) }.ifEmpty { s(a.opt("showTitle")) }

    private fun withCh(a: JSONObject, row: JSONObject): JSONObject {
        val ch = row.getJSONObject("channel"); val o = JSONObject(a.toString())
        for ((k, ck) in listOf("liveChannelId" to "id", "liveChannelNumber" to "number", "liveChannelTitle" to "title", "liveDvrId" to "dvrId", "serverId" to "serverId"))
            if (s(o.opt(k)).isEmpty()) o.put(k, ch.opt(ck))
        return o
    }

    private fun push(state: String, message: String) {
        val a = activity ?: return
        if (!isOpen) return
        val nowSec = System.currentTimeMillis() / 1000
        val at = nowSec / 60 * 60
        airs = ArrayList()
        fun reg(o: JSONObject): Int { airs.add(o); return airs.size - 1 }
        fun poster(it: JSONObject, upNext: Boolean): JSONObject {
            val from = it.optLong("liveStartsAt"); val to = it.optLong("liveEndsAt")
            val chName = channelName(s(it.opt("liveChannelTitle")), s(it.opt("liveChannelNumber")))
            val p = JSONObject().put("k", reg(it)).put("title", airingTitle(it))
                .put("sub", (if (upNext && from > 0) clock(from) + " · " else "") + listOf(s(it.opt("liveChannelNumber")), chName).filter { x -> x.isNotEmpty() }.joinToString(" · "))
                .put("img", s(it.opt("thumb")).ifEmpty { s(it.opt("art")) })
            if (!upNext && to > from && from > 0) p.put("progress", ((at - from).toDouble() / (to - from)).coerceIn(0.0, 1.0))
            return p
        }
        val nowRow = guideRows.mapNotNull { row -> Js.list(row.opt("airings")).firstOrNull { it.optLong("liveStartsAt") <= at && it.optLong("liveEndsAt") > at }?.let { withCh(it, row) } }.ifEmpty { onNowItems }
        val nextRow = guideRows.mapNotNull { row -> Js.list(row.opt("airings")).firstOrNull { it.optLong("liveStartsAt") > at }?.let { withCh(it, row) } }
        val now = JSONArray().also { arr -> nowRow.take(40).forEach { arr.put(poster(it, false)) } }
        val next = JSONArray().also { arr -> nextRow.take(40).forEach { arr.put(poster(it, true)) } }
        val hasFree = guideRows.any { dvrOf(it) in freeIds }
        val hasLocal = guideRows.any { dvrOf(it) !in freeIds }
        val liveFree = freeGroups.filter { g -> guideRows.any { dvrOf(it) == g.optString("id") } }
        if (tab == "guide" && !hasLocal && liveFree.isNotEmpty()) tab = liveFree.first().optString("id")
        if (tab != "guide" && tab != "onnow" && liveFree.none { it.optString("id") == tab }) tab = "guide"
        val tabs = JSONArray()
        if (liveFree.isNotEmpty()) {
            if (hasLocal) tabs.put(JSONObject().put("id", "guide").put("label", "Local"))
            liveFree.forEach { tabs.put(JSONObject().put("id", it.optString("id")).put("label", it.optString("serverName"))) }
            tabs.put(JSONObject().put("id", "onnow").put("label", t("liveTvOnNow")))
        }
        val tabRows = if (tab == "guide") guideRows.filterNot { dvrOf(it) in freeIds } else guideRows.filter { dvrOf(it) == tab }
        // A free service's commonest genres become chips, as on the TV
        val common = if (tab !in freeIds) emptyList() else tabRows.flatMap { genresOf(it) }.groupingBy { it }.eachCount().filter { it.value >= 3 }.entries.sortedByDescending { it.value }.take(14).map { it.key }
        genreList = if (common.isEmpty()) emptyList() else listOf("") + common
        if (genre.isNotEmpty() && genre !in genreList) genre = ""
        val visible = if (genre.isEmpty()) tabRows else tabRows.filter { genre in genresOf(it) }
        val rows = JSONArray()
        val grid = ArrayList<PhoneGuideView.Row>()
        visible.take(250).forEach { row ->
            val ch = row.getJSONObject("channel")
            val cells = Js.list(row.opt("airings")).filter { it.optLong("liveEndsAt") == 0L || it.optLong("liveEndsAt") > at }.take(40).map { air ->
                PhoneGuideView.Cell(reg(withCh(air, row)), airingTitle(air), air.optLong("liveStartsAt"), air.optLong("liveEndsAt"), s(air.opt("summary")), s(air.opt("art")).ifEmpty { s(air.opt("thumb")) })
            }
            grid.add(PhoneGuideView.Row(dvrOf(row) + "/" + s(ch.opt("id")) + "/" + s(ch.opt("number")), s(ch.opt("number")),
                (if (ch.optBoolean("favorite")) "★ " else "") + channelName(s(ch.opt("title")), s(ch.opt("number"))).ifEmpty { s(ch.opt("callSign")) }, s(ch.opt("thumb")), cells))
        }
        val serverName = if (tab in freeIds) liveFree.firstOrNull { it.optString("id") == tab }?.optString("serverName").orEmpty() else server
        val top = PhoneChrome.barHeight(a)
        if (tab != "onnow" && state.isEmpty() && grid.isNotEmpty()) {
            val pills = (if (tabs.length() > 0) Js.list(tabs).map { PhoneGuideView.Tab(it.optString("id"), it.optString("label")) }
                else listOf(PhoneGuideView.Tab("guide", t("liveTvGuide").ifEmpty { "Guide" }), PhoneGuideView.Tab("onnow", t("liveTvOnNow").ifEmpty { "On Now" })))
            val chosen = tab
            val genres = genreList
            val picked = genre
            val left = t("liveTvMinLeft")
            val watchText = t("watch")
            a.runOnUiThread {
                if (!isOpen) return@runOnUiThread
                val view = guideView ?: showGuide(a, top)
                view.bind(serverName, pills, chosen, genres, picked, grid, left, watchText, reset)
                reset = false
                PhoneChrome.bringBarToFront()
            }
            return
        }
        val words = mapOf("liveTv" to t("liveTv"), "guide" to t("liveTvGuide"), "onNow" to t("liveTvOnNow"), "onAir" to t("liveTvOnAir"), "upNext" to t("liveTvUpNext"),
            "minLeft" to t("liveTvMinLeft"), "empty" to t("liveTvEmpty"), "onNowEmpty" to t("liveTvOnNowEmpty"), "loading" to t("loading"))
        val dm = a.resources.displayMetrics
        val extras = JSONObject().put("accent", NativeTheme.spaced(NativeTheme.accent)).put("vw", dm.widthPixels / dm.density / 2.0).put("tab", tab).put("tabs", tabs).put("genres", JSONArray(genreList)).put("genre", genre).put("server", serverName).put("state", state).put("message", message)
        val json = LiveTvScreen().page(JSONObject().put("now", now).put("next", next), words, extras)
        a.runOnUiThread {
            if (!isOpen) return@runOnUiThread
            hideGuide()
            NativeHomePlugin.instance?.showPageJson(json.toString(), true, top)
            PhoneChrome.bringBarToFront()
        }
    }

    private fun showGuide(a: Activity, top: Int): PhoneGuideView {
        val loader = images ?: NativeHomeImages(a.applicationContext).also { images = it }
        val view = PhoneGuideView(a, loader, object : PhoneGuideView.Listener {
            override fun onBack() { handleBack() }
            override fun onTab(id: String) = pickTab(id)
            override fun onGenre(index: Int) { genre = genreList.getOrNull(index).orEmpty(); reset = true; Thread { push("", "") }.start() }
            override fun onWatch(k: Int) { airs.getOrNull(k)?.let { play(a, it) } }
            override fun onMenu(k: Int) {
                val item = airs.getOrNull(k) ?: return
                if (s(item.opt("liveDvrId")) != SptvController.SOURCE_ID) return
                val id = s(item.opt("liveChannelId"))
                if (id == SptvController.NEW_ID) NativeSptvEditor.create(a) { refreshSptv() } else NativeSptvEditor.menu(a, id) { refreshSptv() }
            }
        })
        NativePhoneHomePlugin.parentFor(a).addView(view, ViewGroup.MarginLayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT).apply { topMargin = top })
        if (!NativeMotion.reduce) { view.alpha = 0f; view.animate().alpha(1f).setDuration(180).start() }
        guideView = view
        return view
    }

    private fun hideGuide() {
        guideView?.let { (it.parent as? ViewGroup)?.removeView(it) }
        guideView = null
    }

    private fun pickTab(id: String) {
        tab = id; genre = ""; reset = true
        Thread { if (guideRows.isNotEmpty()) push("", "") else push(if (loaded) "" else "loading", if (loaded) t("liveTvEmpty") else "") }.start()
    }

    private fun handle(event: String, key: String): Boolean {
        if (!isOpen) return false
        if (event == "back") { handleBack(); return true }
        if (event != "railOpen") return event == "railFocus" || event == "railActivity" || event == "railLongPress"
        val a = activity ?: return true
        val id = key.removePrefix("page~")
        when {
            id == "lt-back" -> handleBack()
            id.startsWith("tab~") -> pickTab(id.substringAfter('~'))
            id.startsWith("air~") -> airs.getOrNull(id.substringAfter('~').toIntOrNull() ?: -1)?.let { play(a, it) }
        }
        return true
    }

    private fun play(a: Activity, item: JSONObject) {
        if (busy) return
        if (s(item.opt("liveDvrId")) == SptvController.SOURCE_ID) { // SPTV never goes through Plex's tuner
            val id = s(item.opt("liveChannelId"))
            if (id == SptvController.NEW_ID) { NativeSptvEditor.create(a) { refreshSptv() }; return }
            busy = true
            AppToast.show(a, "Starting " + channelName(s(item.opt("liveChannelTitle")), s(item.opt("liveChannelNumber"))).ifEmpty { airingTitle(item) } + "…", false)
            Thread {
                try { if (!SptvController.playChannel(a.applicationContext, id)) a.runOnUiThread { AppToast.show(a, "Could not start that channel.", false) } }
                catch (e: Exception) { android.util.Log.w("PhoneLiveTv", "SPTV play failed: ${SpLog.msg(e)}") }
                finally { busy = false }
            }.start()
            return
        }
        busy = true
        // Tuning takes several seconds: say the tap landed.
        AppToast.show(a, "Tuning " + channelName(s(item.opt("liveChannelTitle")), s(item.opt("liveChannelNumber"))).ifEmpty { airingTitle(item) } + "…", false)
        Thread {
            try {
                val intent = PlayerLauncher.liveIntent(a.applicationContext, item)
                if (intent == null) { a.runOnUiThread { AppToast.show(a, "Could not tune that channel.", false) }; return@Thread }
                a.runOnUiThread {
                    PlayerBridge.get().setPlayerForeground(true)
                    a.startActivity(intent)
                    a.overridePendingTransition(0, 0)
                }
            } catch (e: Exception) {
                android.util.Log.w("PhoneLiveTv", "tune failed: ${SpLog.msg(e)}")
                a.runOnUiThread { AppToast.show(a, "Could not tune that channel.", false) }
            } finally { busy = false }
        }.start()
    }

    fun close(restoreHome: Boolean) {
        if (!isOpen && backdrop == null) return
        isOpen = false; seq++
        PhoneSkeleton.hide(ticket)
        NativeHomePlugin.interceptor = previous; previous = null
        hideGuide()
        NativeHomePlugin.instance?.hidePageNative()
        backdrop?.let { (it.parent as? ViewGroup)?.removeView(it) }
        backdrop = null
        val a = activity
        if (restoreHome && a != null && !PhoneChrome.restoreHome(a)) NativeBoot.showHome(a)
    }

    fun handleBack(): Boolean {
        if (!isOpen) return false
        close(true)
        PhoneChrome.active = "Home"
        return true
    }
}
