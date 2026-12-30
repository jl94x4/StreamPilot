package com.servermanagerportal.mediaplayer

import android.app.Activity
import com.servermanagerportal.mediaplayer.data.AppPrefs
import com.servermanagerportal.mediaplayer.data.HttpUrlTransport
import com.servermanagerportal.mediaplayer.data.Js
import com.servermanagerportal.mediaplayer.data.LiveTv
import com.servermanagerportal.mediaplayer.data.LiveTvService
import com.servermanagerportal.mediaplayer.data.MirroredPlexState
import com.servermanagerportal.mediaplayer.data.NativeUserData
import com.servermanagerportal.mediaplayer.data.PlexClient
import com.servermanagerportal.mediaplayer.data.FreeTv
import com.servermanagerportal.mediaplayer.data.NativeSettings
import com.servermanagerportal.mediaplayer.data.PlexFreeTv
import com.servermanagerportal.mediaplayer.data.PlutoTv
import com.servermanagerportal.mediaplayer.data.SamsungTv
import com.servermanagerportal.mediaplayer.data.Strings
import com.servermanagerportal.mediaplayer.sptv.SptvController
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The TV Live TV screen with no web page (A4): the guide and On Now from [LiveTvService], turned into the payload
 * `NativeLiveTvView` draws the way `PlayerLiveTv.tsx` built it (`tvAirs`). Tabs and focus work; opening an airing and Watch are not
 * wired yet (they go through the page's airing sheet and the tune / play path).
 */
object NativeLiveTv {
    @Volatile var open = false
        private set
    private var tab = "guide"
    private var activity: Activity? = null
    private var base = JSONObject()
    private var guideRows: List<JSONObject> = emptyList()
    private var onNowItems: List<JSONObject> = emptyList()
    private var strings: Strings? = null
    private var error = ""
    private var airings = ArrayList<JSONObject>()
    private var busy = false
    private var genre = ""

    private var service: LiveTvService? = null
    private var loadGen = 0

    fun open(activity: Activity, startTab: String = "guide") {
        this.activity = activity
        tab = startTab; error = ""; open = true
        load(true)
        // Opened from a Home row (not the side menu) the row can still hold the remote: take it for the first tab, once the screen is up and again a moment later
        for (ms in longArrayOf(250L, 900L)) activity.window.decorView.postDelayed({ if (open) NativeHomePlugin.instance?.focusLiveTvNative() }, ms)
    }

    private fun load(first: Boolean) {
        val activity = activity ?: return
        val gen = ++loadGen
        Thread {
            try {
                val c = activity.applicationContext
                val prefs = AppPrefs(c)
                strings = Strings.forLocale(c, prefs.get(NativeUserData.dataPrefix() + "discoverUiLocale") ?: "en")
                val state = MirroredPlexState(prefs)
                val service = LiveTvService(PlexClient(state, HttpUrlTransport()), state, free = FreeTv.forApp(prefs))
                this.service = service
                if (first) push(loading = true)
                fun apply(guide: JSONObject) {
                    val groups = Js.list(guide.opt("guides"))
                    guideRows = groups.flatMap { Js.list(it.opt("rows")) }
                    freeGroups = groups.mapNotNull { it.optJSONObject("source") }.filter { it.optString("id") in freeIds && it.optString("id") != com.servermanagerportal.mediaplayer.data.iptv.XtreamSource.SOURCE_ID } // IPTV has its own page
                    base = JSONObject().put("start", guide.optLong("startsAt")).put("end", guide.optLong("endsAt"))
                        .put("server", groups.firstOrNull()?.optJSONObject("source")?.optString("serverName").orEmpty())
                }
                // The first source to answer paints the page; the rest join in at the final push (the page used to wait for every source, one after another)
                var early = false
                val guide = service.guide(mapOf("hours" to "4")) { part ->
                    if (!early && gen == loadGen && open) {
                        early = true
                        apply(part)
                        addSptv(activity.applicationContext, topUp = false)
                        push(loading = false)
                    }
                }
                apply(guide)
                if (guideRows.isEmpty()) error = t("liveTvEmpty")
            } catch (e: Exception) { error = e.message ?: t("liveTvError"); guideRows = emptyList() }
            addSptv(activity.applicationContext, topUp = false) // what is saved shows at once; the top-up (network) follows
            push(loading = false)
            // "On now" items are only a stand-in for a guide with no rows (it took longer than the guide itself, and the first paint waited for it)
            if (guideRows.isEmpty() && gen == loadGen && open) {
                onNowItems = try { Js.list(this.service?.onNow(emptyMap())?.opt("items")) } catch (_: Exception) { emptyList() }
                if (gen == loadGen && open && onNowItems.isNotEmpty()) push(loading = false)
            }
            morePages(gen)
            if (gen == loadGen && open && SptvController.hasChannels(activity.applicationContext)) {
                addSptv(activity.applicationContext, topUp = true)
                if (gen == loadGen && open) push(loading = false)
            }
        }.start()
    }

    /** The first page of free channels comes with the guide; the rest load behind it, a page at a time. */
    private fun morePages(gen: Int) {
        val svc = service ?: return
        for (g in freeGroups) {
            val total = g.optInt("channelCount"); val from = g.optInt("numberFrom", 1); val sid = g.optString("id")
            var skip = guideRows.count { Js.str(it.optJSONObject("channel")?.opt("dvrId")) == sid }
            while (skip in 1 until total && gen == loadGen && open) {
                val rows = svc.freeGuidePage(sid, base.optLong("start"), base.optLong("end"), from, skip)
                if (rows.isEmpty()) break
                guideRows = guideRows + rows
                skip += rows.size
            }
        }
        // One push at the end: re-sending the whole guide after every page would stall the remote on a TV.
        if (gen == loadGen && open) push(loading = false)
    }

    /** The owner's SPTV channels (their own TV guide) join the guide as one more tab, in the same rows, with or without a Plex guide. */
    private fun addSptv(c: android.content.Context, topUp: Boolean) {
        try {
            guideRows = guideRows.filter { Js.str(it.optJSONObject("channel")?.opt("dvrId")) != SptvController.SOURCE_ID }
            freeGroups = freeGroups.filter { it.optString("id") != SptvController.SOURCE_ID }
            if (topUp) SptvSyncNet.autoSync(c) { load(false) }
            if (topUp && SptvController.hasChannels(c)) SptvController.topUp(c)
            var from = base.optLong("start"); var to = base.optLong("end")
            if (from <= 0L || to <= from) {
                from = System.currentTimeMillis() / 1000 / 1800 * 1800; to = from + 4 * 3600
                base.put("start", from).put("end", to)
            }
            from += sptvPan; to += sptvPan // slid along by Right / Left at the edge of the SPTV guide
            if (topUp && SptvController.hasChannels(c)) SptvController.enrich(c, from, to) // synopsis, rating, genres and cast for the box
            val rows = SptvController.rows(c, from, to) + SptvController.newChannelRow(from, to) // the last row makes a channel
            guideRows = guideRows + rows
            freeGroups = freeGroups + SptvController.tabSource(rows.size)
            error = ""
        } catch (e: Exception) { android.util.Log.w("NativeLiveTv", "SPTV rows failed: ${SpLog.msg(e)}") }
    }

    private var freeGroups: List<JSONObject> = emptyList()
    private val freeIds = setOf(SptvController.SOURCE_ID, PlexFreeTv.SOURCE_ID, PlutoTv.SOURCE_ID, SamsungTv.SOURCE_ID, com.servermanagerportal.mediaplayer.data.iptv.XtreamSource.SOURCE_ID)

    /** A category chip on the IPTV tab: remember it and load that category's channels. */
    private fun pickCategory(group: JSONObject, name: String) {
        val act = activity ?: return
        val cats = group.optJSONArray("categories") ?: return
        val id = (0 until cats.length()).mapNotNull { cats.optJSONObject(it) }.firstOrNull { it.optString("name") == name }?.optString("id") ?: return
        Thread {
            AppPrefs(act.applicationContext).put(com.servermanagerportal.mediaplayer.data.iptv.XtreamSource.KEY_CATEGORY, id)
            load(false)
        }.start()
    }

    /** Hold-OK on an IPTV channel: favourite, hide, rename, lists. */
    private fun iptvMenu(act: Activity, a: JSONObject) {
        val acc = com.servermanagerportal.mediaplayer.data.iptv.IptvAccounts(AppPrefs(act.applicationContext), com.servermanagerportal.mediaplayer.data.iptv.KeystoreCipher()).active() ?: return
        val cid = Js.str(a.opt("liveChannelId")); val id = cid.toLongOrNull() ?: return
        val name = Js.str(a.opt("liveChannelTitle")).ifEmpty { Js.str(a.opt("title")) }
        val key = FreeTv.favoriteKey(com.servermanagerportal.mediaplayer.data.iptv.XtreamSource.SOURCE_ID, cid)
        val fav = key in PlexFreeTv.readFavorites(AppPrefs(act.applicationContext))
        val cur = genre.removePrefix("\u2605 ").takeIf { genre.startsWith("\u2605 ") }.orEmpty()
        act.runOnUiThread {
            NativeIptvMenu.channel(act, acc.id, id, name, fav, cur, {
                Thread {
                    val on = PlexFreeTv.toggleFavorite(AppPrefs(act.applicationContext), key)
                    act.runOnUiThread { AppToast.show(act, if (on) "Added to favourites" else "Removed from favourites", false) }
                    load(false)
                }.start()
            }, { load(false) })
        }
    }

    private fun favorite(arg: String) {
        val a = airings.getOrNull(arg.toIntOrNull() ?: return) ?: return
        val src = Js.str(a.opt("liveDvrId"))
        if (src !in freeIds) return
        val act = activity ?: return
        if (src == SptvController.SOURCE_ID) {
            val id = Js.str(a.opt("liveChannelId"))
            act.runOnUiThread { if (id == SptvController.NEW_ID) NativeSptvEditor.create(act) { load(false) } else NativeSptvEditor.menu(act, id) { load(false) } }
            return
        }
        if (src == com.servermanagerportal.mediaplayer.data.iptv.XtreamSource.SOURCE_ID) { iptvMenu(act, a); return }
        Thread {
            // Plex's channels keep their bare id (as first shipped); the other services are starred as <service>:<id>
            val id = Js.str(a.opt("liveChannelId")).let { if (src == PlexFreeTv.SOURCE_ID) it else FreeTv.favoriteKey(src, it) }
            val on = PlexFreeTv.toggleFavorite(AppPrefs(act.applicationContext), id)
            act.runOnUiThread { AppToast.show(act, if (on) "Added to favourites" else "Removed from favourites", false) }
            load(false)
        }.start()
    }

    /** Tunes the airing's channel (the DVR's, or a free Plex channel) and opens the native player on it. */
    private fun play(item: JSONObject) {
        val a = activity ?: return
        if (busy) return
        busy = true
        Thread {
            try {
                if (Js.str(item.opt("liveDvrId")) == SptvController.SOURCE_ID) {
                    if (Js.str(item.opt("liveChannelId")) == SptvController.NEW_ID) { a.runOnUiThread { NativeSptvEditor.create(a) { load(false) } }; return@Thread }
                    // an SPTV channel: what is on air on it now, from where it is
                    if (!SptvController.playChannel(a.applicationContext, Js.str(item.opt("liveChannelId")))) a.runOnUiThread { AppToast.show(a, "Could not start that channel.", false) }
                    return@Thread
                }
                val intent = PlayerLauncher.liveIntent(a.applicationContext, item)
                if (intent == null) { a.runOnUiThread { AppToast.show(a, "Could not tune that channel.", false) }; return@Thread }
                a.runOnUiThread {
                    PlayerBridge.get().setPlayerForeground(true)
                    a.startActivity(intent)
                    a.overridePendingTransition(0, 0)
                }
            } catch (e: Exception) {
                android.util.Log.w("NativeLiveTv", "tune failed: ${SpLog.msg(e)}")
                a.runOnUiThread { AppToast.show(a, "Could not tune that channel.", false) }
            } finally { busy = false }
        }.start()
    }

    fun close() { if (!open) return; open = false; NativeHomePlugin.instance?.hideLiveTvNative() }

    private fun t(key: String) = strings?.t("mediaPlayerPage.$key").orEmpty()

    private fun s(v: Any?) = Js.str(v).let { if (it == "null") "" else it }
    private fun clock(unix: Long) = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(unix * 1000))
    private fun channelName(title: String, number: String): String {
        var name = title.trim(); val num = number.trim()
        while (num.isNotEmpty() && name.startsWith("$num ") && name.length > num.length + 1) name = name.substring(num.length + 1).trim()
        return name
    }
    private fun airingTitle(a: JSONObject): String = if (s(a.opt("showTitle")).isNotEmpty() && s(a.opt("episodeTitle")).isNotEmpty()) s(a.opt("showTitle")) else s(a.opt("episodeTitle")).ifEmpty { s(a.opt("title")) }
    private fun resolutionLabel(v: String): String { val n = v.filter { it.isDigit() }.toIntOrNull() ?: 0; return if (n == 0) "" else if (n >= 2000) "4K" else if (n >= 1000) "1080p" else if (n >= 700) "720p" else "SD" }
    private fun lengthLabel(sec: Long): String { if (sec < 60) return ""; val m = Math.round(sec / 60.0).toInt(); val h = m / 60; val r = m % 60; return if (h > 0) "${h}h" + (if (r > 0) " ${r}m" else "") else "${r}m" }

    private fun push(loading: Boolean) {
        if (!open) return
        val nowSec = System.currentTimeMillis() / 1000
        val thin = activity?.let { try { NativeSettings(AppPrefs(it.applicationContext)).player().optBoolean("liveTvThinGuide", false) } catch (_: Exception) { false } } ?: false
        val at = nowSec / 60 * 60
        val start = base.optLong("start"); val end = base.optLong("end")
        fun withCh(a: JSONObject, row: JSONObject): JSONObject {
            val ch = row.getJSONObject("channel"); val o = JSONObject(a.toString())
            for ((k, ck) in listOf("liveChannelId" to "id", "liveChannelNumber" to "number", "liveChannelTitle" to "title", "liveDvrId" to "dvrId", "serverId" to "serverId"))
                if (s(o.opt(k)).isEmpty()) o.put(k, ch.opt(ck))
            return o
        }
        val dvrOf = { row: JSONObject -> Js.str(row.optJSONObject("channel")?.opt("dvrId")) }
        val isFree = { row: JSONObject -> dvrOf(row) in freeIds }
        val hasFree = guideRows.any(isFree); val hasLocal = guideRows.any { !isFree(it) }
        val liveFree = freeGroups.filter { g -> guideRows.any { dvrOf(it) == g.optString("id") } }
        // Your own channels and each free service get a tab (a tab only shows when it has channels); On Now lists them all.
        if (tab == "guide" && !hasLocal && liveFree.isNotEmpty()) tab = liveFree.first().optString("id")
        if (tab in freeIds && liveFree.none { it.optString("id") == tab }) tab = "guide"
        val tabs = JSONArray()
        if (hasLocal || !hasFree) tabs.put(JSONObject().put("id", "guide").put("label", if (hasFree) "Local" else t("liveTvGuide")))
        liveFree.forEach { tabs.put(JSONObject().put("id", it.optString("id")).put("label", it.optString("serverName"))) }
        tabs.put(JSONObject().put("id", "onnow").put("label", t("liveTvOnNow")))
        // the order the viewer dragged the tabs into (hold OK on a tab, then Left / Right): per profile; tabs it does not name keep their place after the named ones
        val saved = activity?.let { try { NativeSettings(AppPrefs(it.applicationContext)).player().optJSONArray("liveTvTabOrder")?.let { a -> (0 until a.length()).map { i -> a.optString(i) } } ?: emptyList<String>() } catch (_: Exception) { emptyList<String>() } } ?: emptyList()
        if (saved.isNotEmpty()) {
            val all = (0 until tabs.length()).map { tabs.getJSONObject(it) }
            val sorted = all.sortedBy { o -> saved.indexOf(o.optString("id")).let { i -> if (i < 0) 1000 + all.indexOf(o) else i } }
            while (tabs.length() > 0) tabs.remove(0)
            sorted.forEach { tabs.put(it) }
        }
        // Genre chips above the Plex guide: a channel carries the genres of what it airs; the commonest ones become chips.
        val genreOf = { row: JSONObject -> Js.list(row.opt("airings")).flatMap { a -> a.optJSONArray("genres")?.let { g -> (0 until g.length()).map { i -> g.opt(i).let { x -> if (x is JSONObject) s(x.opt("tag")) else s(x) } } } ?: emptyList() }.filter { it.isNotEmpty() }.toSet() }
        val freeRows = guideRows.filter { dvrOf(it) == tab }
        // An IPTV account's chips are its categories (one at a time is shown); the other services' are the genres their channels air.
        val iptvInfo = if (tab == com.servermanagerportal.mediaplayer.data.iptv.XtreamSource.SOURCE_ID) freeGroups.firstOrNull { it.optString("id") == tab && it.has("categories") } else null
        val iptvCats = iptvInfo?.optJSONArray("categories")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } } ?: emptyList()
        if (iptvInfo != null) genre = iptvInfo.optString("categoryName")
        val genreList = if (iptvInfo != null) iptvCats.map { it.optString("name") }.take(60) else if (tab !in freeIds) emptyList() else freeRows.flatMap { genreOf(it) }.groupingBy { it }.eachCount().filter { it.value >= 3 }
            .entries.sortedByDescending { it.value }.take(14).map { it.key }
        if (genre.isNotEmpty() && genre !in genreList) genre = ""
        val visible = when (tab) { "guide" -> guideRows.filterNot(isFree); "onnow" -> guideRows.filter { Js.str(it.optJSONObject("channel")?.opt("id")) != SptvController.NEW_ID }; else -> freeRows.filter { iptvInfo != null || genre.isEmpty() || genre in genreOf(it) } }
        val nowRow = visible.mapNotNull { row -> Js.list(row.opt("airings")).firstOrNull { it.optLong("liveStartsAt") <= at && it.optLong("liveEndsAt") > at }?.let { withCh(it, row) } }
            .ifEmpty { onNowItems }
        val nextRow = visible.mapNotNull { row -> Js.list(row.opt("airings")).firstOrNull { it.optLong("liveStartsAt") > at }?.let { withCh(it, row) } }
        val airs = JSONArray()
        airings = ArrayList()
        // the service a channel comes from, named as its tab is: the On Now hub mixes them all
        val localName = if (hasFree) "Local" else t("liveTvGuide")
        val srcName = { dvr: String -> if (dvr in freeIds) freeGroups.firstOrNull { it.optString("id") == dvr }?.optString("serverName").orEmpty() else localName }
        fun add(a: JSONObject): Int {
            airings.add(a)
            val cast = Js.list(a.opt("cast")).take(3).map { s(it.opt("name")) }.filter { it.isNotEmpty() }
            val from = a.optLong("liveStartsAt"); val to = a.optLong("liveEndsAt")
            val isShow = s(a.opt("showTitle")).isNotEmpty() || s(a.opt("episodeTitle")).isNotEmpty()
            val art = s(a.opt("art")).let { u -> if (u.isEmpty() || LiveTv.isLivePosterArtUrl(u, s(a.opt("thumb")))) "" else u }
            val ch = s(a.opt("liveChannelNumber")); val chName = channelName(s(a.opt("liveChannelTitle")), ch)
            val genres = a.optJSONArray("genres")?.let { g -> (0 until g.length()).map { i -> g.opt(i).let { x -> if (x is JSONObject) s(x.opt("tag")) else s(x) } } } ?: emptyList()
            val pills = JSONArray()
            listOf(s(a.opt("contentRating")).replace(Regex("^[a-z]{2}/", RegexOption.IGNORE_CASE), "").trim(),
                if (from > 0) clock(from) + (if (to > 0) " – " + clock(to) else "") else "", lengthLabel(to - from)).plus(genres.take(2)).plus(resolutionLabel(s(a.opt("liveResolution"))))
                .filter { it.isNotEmpty() }.forEach { pills.put(it) }
            airs.put(JSONObject().put("t", airingTitle(a))
                .put("ep", if (isShow) listOf(if (s(a.opt("parentIndex")).isNotEmpty() && s(a.opt("index")).isNotEmpty()) "S${s(a.opt("parentIndex"))} · E${s(a.opt("index"))}" else "", s(a.opt("episodeTitle"))).filter { it.isNotEmpty() }.joinToString(" · ") else "")
                .put("ch", listOf(ch, chName).filter { it.isNotEmpty() }.joinToString(" · ")).put("sum", s(a.opt("summary"))).put("cast", cast.joinToString(", "))
                .put("art", art).put("poster", s(a.opt("thumb"))).put("sub", chName.ifEmpty { airingTitle(a) }).put("name", ch).put("pills", pills).put("src", if (tab == "onnow") srcName(s(a.opt("liveDvrId"))) else "")
                .put("isNew", a.optBoolean("liveIsNew")).put("from", from).put("to", to).put("needArt", art.isEmpty()))
            return airs.length() - 1
        }
        val now = JSONArray(); nowRow.forEach { now.put(add(it)) }
        val next = JSONArray(); nextRow.forEach { next.put(add(it)) }
        // The On Now hub: every tab's channels in shelves (what is on, your favourites, starting soon, new, by genre, your own channels, up next)
        val shelves = JSONArray()
        fun shelf(title: String, isNext: Boolean, items: List<JSONObject>) {
            if (items.isEmpty()) return
            val ix = JSONArray(); items.take(30).forEach { ix.put(add(it)) }
            shelves.put(JSONObject().put("title", title).put("next", isNext).put("items", ix))
        }
        if (tab == "onnow") {
            val onPairs = visible.mapNotNull { row -> Js.list(row.opt("airings")).firstOrNull { it.optLong("liveStartsAt") <= at && it.optLong("liveEndsAt") > at }?.let { row to withCh(it, row) } }
            val airGenres = { a: JSONObject -> a.optJSONArray("genres")?.let { g -> (0 until g.length()).map { i -> g.opt(i).let { x -> if (x is JSONObject) s(x.opt("tag")) else s(x) } } }?.filter { it.isNotEmpty() } ?: emptyList() }
            shelf(t("liveTvOnAir"), false, onPairs.map { it.second })
            shelf("Your favourites", false, onPairs.filter { it.first.optJSONObject("channel")?.optBoolean("favorite") == true }.map { it.second })
            shelf("Starting soon", true, nextRow.filter { it.optLong("liveStartsAt") <= at + 45 * 60 }.sortedBy { it.optLong("liveStartsAt") })
            shelf("New", false, onPairs.map { it.second }.filter { it.optBoolean("liveIsNew") })
            onPairs.flatMap { airGenres(it.second).distinct() }.groupingBy { it }.eachCount().filter { it.value >= 3 }.entries.sortedByDescending { it.value }.take(4)
                .forEach { g -> shelf("${g.key} on now", false, onPairs.map { it.second }.filter { g.key in airGenres(it) }) }
            shelf("Your own channels", false, onPairs.map { it.second }.filter { Js.str(it.opt("liveDvrId")) == SptvController.SOURCE_ID })
            shelf(t("liveTvUpNext"), true, nextRow)
        }
        val rows = JSONArray()
        visible.take(480).forEach { row ->
            val ch = row.getJSONObject("channel")
            val list = Js.list(row.opt("airings")).ifEmpty { listOf(JSONObject().put("title", s(ch.opt("title"))).put("liveStartsAt", start).put("liveEndsAt", end)) }
            val cells = JSONArray()
            list.take(14).forEach { a ->
                val full = withCh(a, row)
                val from = if (a.optLong("liveStartsAt") > 0) a.optLong("liveStartsAt") else start
                val to = if (a.optLong("liveEndsAt") > 0) a.optLong("liveEndsAt") else end
                cells.put(JSONObject().put("a", add(full)).put("from", from).put("to", to).put("time", clock(from) + (if (a.optLong("liveEndsAt") > 0) " – " + clock(to) else "")))
            }
            rows.put(JSONObject().put("num", s(ch.opt("number"))).put("name", (if (ch.optBoolean("favorite")) "★ " else "") + channelName(s(ch.opt("title")), s(ch.opt("number"))).ifEmpty { s(ch.opt("callSign")) })
                .put("logo", s(ch.opt("thumb"))).put("cells", cells))
        }
        val st = JSONObject().put("title", t("liveTv")).put("guide", t("liveTvGuide")).put("onNow", t("liveTvOnNow")).put("live", t("liveTvLive")).put("now", t("liveTvNow"))
            .put("onAir", t("liveTvOnAir")).put("upNext", t("liveTvUpNext")).put("minLeft", t("liveTvMinLeft").replace("{n}", "{n}")).put("startsAt", t("liveTvStartsAt"))
            .put("starring", t("liveTvStarring")).put("isNew", t("liveTvNew")).put("empty", if (tab == "onnow") t("liveTvOnNowEmpty") else t("liveTvEmpty"))
        val data = JSONObject().put("thin", thin).put("tab", tab).put("tabs", tabs).put("genres", JSONArray(if (genreList.isEmpty()) emptyList() else if (iptvInfo != null) genreList else listOf("") + genreList)).put("genre", genre).put("server", if (tab in freeIds) freeGroups.firstOrNull { it.optString("id") == tab }?.optString("serverName").orEmpty() else base.optString("server")).put("loading", loading && guideRows.isEmpty()).put("strings", st)
            .put("accent", NativeTheme.spaced(NativeTheme.accent)).put("start", if (tab == SptvController.SOURCE_ID) start + sptvPan else start).put("end", if (tab == SptvController.SOURCE_ID) end + sptvPan else end).put("at", at)
            .put("hero", if (now.length() > 0) now.getInt(0) else if (next.length() > 0) next.getInt(0) else -1)
            .put("airs", airs).put("rows", rows).put("now", now).put("next", next).put("shelves", shelves)
        NativeHomePlugin.instance?.showLiveTvJson(data.toString())
        android.util.Log.i("NativeBoot", "livetv rows=${rows.length()} now=${now.length()} err=$error")
    }

    /** How far the SPTV guide has slid along from "now", in seconds (two hours a press, up to the channels' twelve-hour horizon). */
    private var sptvPan = 0L

    private fun panGuide(dir: Int) {
        val c = activity?.applicationContext ?: return
        if (tab != SptvController.SOURCE_ID || dir == 0) return
        val next = (sptvPan + dir * 2 * 3600L).coerceIn(0L, 8 * 3600L)
        if (next == sptvPan) { push(false); return }
        sptvPan = next
        Thread { addSptv(c, topUp = false); push(false) }.start()
    }

    private fun saveTabOrder(csv: String) {
        val c = activity?.applicationContext ?: return
        try {
            val cur = NativeSettings(AppPrefs(c)).player()
            cur.put("liveTvTabOrder", JSONArray(csv.split(",").filter { it.isNotEmpty() }))
            com.servermanagerportal.mediaplayer.data.SettingsSave(AppPrefs(c), NativeUserData.dataPrefix()).saveNow(cur)
        } catch (_: Exception) { }
    }

    fun handle(event: String, key: String): Boolean {
        if (!open) return false
        when (event) {
            "liveTvKey" -> {
                val kind = key.substringBefore(':'); val arg = key.substringAfter(':', "")
                if (kind == "lt-genre") {
                    val iptv = freeGroups.firstOrNull { it.optString("id") == tab && it.has("categories") }
                    if (iptv != null) { pickCategory(iptv, arg); return true }
                    genre = arg; push(false)
                }
                else if (kind == "lt-tab") { sptvPan = 0L; tab = if (arg == "onnow" || arg in freeIds) arg else "guide"; genre = ""; push(false) }
                else if (kind == "lt-order") saveTabOrder(arg)
                else if (kind == "lt-pan") panGuide(arg.toIntOrNull() ?: 0)
                else if (kind == "lt-fav") favorite(arg)
                else if (kind == "lt-open" || kind == "lt-watch") airings.getOrNull(arg.toIntOrNull() ?: -1)?.let { play(it) }
                return true
            }
            "back" -> { close(); NativeHomePlugin.instance?.restoreHome(); NativeChrome.setActive("Home"); return true }
        }
        return false
    }
}
