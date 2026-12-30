package com.servermanagerportal.mediaplayer

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.servermanagerportal.mediaplayer.data.AppPrefs
import com.servermanagerportal.mediaplayer.data.NativeSettings
import com.servermanagerportal.mediaplayer.data.NativeUserData
import com.servermanagerportal.mediaplayer.data.Strings
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The TV side menu and clock with no web page (A4). The payload is the one `NativeChromeBridge.tsx` measures off the page,
 * captured once from the web boot on the TV emulator (10 Dec, 1920x1080, `assets/native/chrome-template.json`: collapsed rail,
 * expanded panel, one item per kind) and rebuilt here for the user's own libraries: rows sit 27.5 units apart from y 184 inside the
 * scroll window 180..422, More, Settings and Switch User are pinned at the bottom.
 * Events (`edgeLeft` opens it, `railOpen` with `nav~<index>|<title>` presses, `railHandoff` right closes it, Back closes it) arrive
 * through [NativeNavigator]'s Home interceptor, which asks [handle] first.
 */
object NativeChrome {
    class Lib(val key: String, val title: String, val type: String, val serverId: String = "", val serverName: String = "")

    @Volatile var on = false
        private set
    @Volatile private var expanded = false
    /** When the menu was last asked for / put away (uptime): a section that just handed the remote over uses these to tell a real request back from a stale one. */
    @Volatile var openedAt = 0L
        private set
    @Volatile var closedAt = 0L
        private set
    private var template: JSONObject? = null
    private var libs: List<Lib> = emptyList()
    private var userThumb = ""
    private var userInitial = ""
    /** The signed-in profile's name, for the Home greeting. */
    @Volatile var userName = ""
    @Volatile private var active = "Home"
    private var appContext: Context? = null
    private val ui = Handler(Looper.getMainLooper())
    private val clockTick = object : Runnable {
        override fun run() { if (on) { push(); ui.postDelayed(this, 20_000) } }
    }

    /** What a press on an item does; set by [NativeBoot]. */
    @Volatile var open: (String) -> Unit = {}

    fun libraries(): List<Lib> = libs

    /** The phone's menu: libraries and profile for the rows [PhoneChrome] builds (the TV payload is not used there). */
    fun setPhone(context: Context, libraries: List<Lib>, thumb: String, name: String) {
        appContext = context.applicationContext
        libs = libraries; userThumb = thumb; if (name.isNotBlank()) { userInitial = name.trim().take(1).uppercase(); userName = name.trim() }
    }
    /** What the phone menu lists first, in the page's order: Home, Watchlist, Insights, Live TV, Downloads, Search (Settings > Side menu can hide some). */
    fun phoneTitles(): List<String> {
        val hidden = playerSettings().optJSONArray("hiddenNavItems")
        val off = { id: String -> (0 until (hidden?.length() ?: 0)).any { hidden!!.optString(it) == id } }
        return listOf("Home") + listOfNotNull(
            "Watchlist".takeIf { !off("watchlist") }, "Insights".takeIf { !off("history") }, "Live TV".takeIf { !off("livetv") },
            "Downloads".takeIf { !off("downloads") }, "Search".takeIf { !off("search") },
            "History".takeIf { playerSettings().optBoolean("showHistory", true) })
    }
    fun phoneLibs(): List<Lib> = orderedLibs()
    fun phonePlaylists(): Boolean = playlistsOn()
    fun phoneThumb(): String = userThumb
    fun phoneInitial(): String = userInitial

    fun start(context: Context, libraries: List<Lib>, thumb: String, name: String) {
        appContext = context.applicationContext
        if (template == null) template = try {
            JSONObject(context.assets.open("native/chrome-template.json").bufferedReader(Charsets.UTF_8).use { it.readText() })
        } catch (e: Exception) { android.util.Log.w("NativeChrome", "template: ${SpLog.msg(e)}"); null }
        libs = libraries; userThumb = thumb; userInitial = name.trim().take(1).uppercase(); userName = name.trim()
        on = template != null; expanded = false; active = "Home"
        push()
        ui.removeCallbacks(clockTick); ui.postDelayed(clockTick, 20_000)
    }

    /**
     * A later Home load (a second server answered, a retry) brings a different library list: take it without touching the menu's state.
     * [start] collapses the menu and resets the active entry, which pulled the remote away from whatever the viewer was doing.
     */
    fun updateLibs(libraries: List<Lib>, thumb: String, name: String) {
        val same = libs.size == libraries.size && libs.indices.all { libs[it].key == libraries[it].key && libs[it].title == libraries[it].title && libs[it].serverId == libraries[it].serverId } && userThumb == thumb
        if (same) return
        libs = libraries; userThumb = thumb; if (name.isNotBlank()) { userInitial = name.trim().take(1).uppercase(); userName = name.trim() }
        if (on) push()
    }

    fun stop() { on = false; ui.removeCallbacks(clockTick); NativeHomePlugin.instance?.showChromeJson(JSONObject().put("vw", 960).put("hidden", true).toString()) }

    @Volatile private var covered = false
    /** The open menu's row pitch: the page's 27.5 less a little, so the names sit a touch closer (the text and the rows' size are unchanged). */
    private const val STEP = 26.5
    private const val PAGE_STEP = 27.5
    private const val LIBS_BOTTOM = 422.0 // one row short of the page's 449.5: More is pinned below

    /** The library list scrolls inside 180..LIBS_BOTTOM (the page scrolled its own and the scan followed); rows are 27.5 apart from 184. */
    private var scrollY = 0.0
    /** A title page (or another screen) covers the menu: it goes, and comes back with Home. */
    fun cover(on: Boolean) { if (covered == on) return; covered = on; if (this.on) push() }

    fun openMenu() { expand() }

    val menuOpen: Boolean get() = expanded

    /** Closes the menu without moving the remote (a key the page itself handled means the page has the remote). */
    fun closeMenu() { collapse(false) }

    fun refresh() { if (on) push() }

    /** True while the side menu's Home is the screen: Home's billboard may be drawn only then (a late ratings answer must not paint over Search, a grid or a title page). */
    val onHome: Boolean get() = active == "Home"

    val activeTitle: String get() = active

    fun setActive(title: String) {
        active = title; if (on) push()
        // Screens hand Home back by restoring its cards first and calling this after: the billboard's focus update in between was dropped as "not on Home" and nothing drew it again, so the old logo, ratings and summary stayed for good.
        if (title == "Home") android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ NativeHero.restore() }, 150)
    }

    private fun clone(o: JSONObject) = JSONObject(o.toString())

    private fun playerSettings(): JSONObject {
        val c = appContext ?: return JSONObject()
        return try { NativeSettings(AppPrefs(c)).player() } catch (_: Exception) { JSONObject() }
    }

    /** Settings > Side menu: the top entries in order, with the ones switched off left out (Home always stays; History sits last). */
    private fun topTitles(): List<String> {
        val st = playerSettings()
        val hidden = st.optJSONArray("hiddenNavItems")
        val off = { id: String -> (0 until (hidden?.length() ?: 0)).any { hidden!!.optString(it) == id } }
        val out = ArrayList<String>()
        out.add("Home")
        if (!off("picks")) out.add(PICKS)
        if (!off("watchlist")) out.add("Watchlist")
        if (!off("history")) out.add("Insights")
        if (!off("livetv")) out.add("Live TV")
        if (appContext?.let { com.servermanagerportal.mediaplayer.data.iptv.DevMode(AppPrefs(it)).enabled() } == true) out.add("IPTV") // developer mode
        if (!off("search")) out.add("Search")
        if (st.optBoolean("showHistory", true)) out.add("History")
        if (somethingPlayed()) out.add(WhereWasI.TITLE)
        return out
    }
    @Volatile private var playedSeen = false
    @Volatile private var playedCheckedAt = 0L
    /** Something played here in the last day (re-read at most every few seconds: the menu is drawn often). */
    private fun somethingPlayed(): Boolean {
        val c = appContext ?: return false
        val now = android.os.SystemClock.uptimeMillis()
        if (now - playedCheckedAt > 5_000) { playedCheckedAt = now; playedSeen = com.servermanagerportal.mediaplayer.data.PlayLog.read(AppPrefs(c)).isNotEmpty() }
        return playedSeen
    }
    private fun playlistsOn(): Boolean = playerSettings().optBoolean("showPlaylists", true)

    /** The libraries in the saved sidebar order (Settings > Menu & libraries > Library order); the ones it leaves out follow. */
    private fun orderedLibs(): List<Lib> {
        // Settings > Menu & libraries hearts: an un-hearted library is left out of the menu (the settings list itself still has it)
        val picks = com.servermanagerportal.mediaplayer.data.HomeLibraries.normalizePicks(playerSettings().optJSONObject("homeLibraries"))
        val on = try { appContext?.let { com.servermanagerportal.mediaplayer.data.MirroredPlexState(AppPrefs(it)).enabledIds().toSet() } ?: emptySet() } catch (_: Exception) { emptySet<String>() }
        return inSavedOrder().filter { (on.isEmpty() || it.serverId.isEmpty() || it.serverId in on) && com.servermanagerportal.mediaplayer.data.HomeLibraries.shown(picks, it.serverId, it.key) }
    }

    private fun inSavedOrder(): List<Lib> {
        val order = playerSettings().optJSONArray("libraryNavOrder") ?: return libs
        fun bare(k: String) = k.substringAfterLast("::").filter { it.isDigit() }
        val left = libs.toMutableList(); val out = ArrayList<Lib>()
        for (i in 0 until order.length()) {
            val k = order.optString(i)
            val hit = left.firstOrNull { it.key == k } ?: left.firstOrNull { bare(k).isNotEmpty() && bare(it.key) == bare(k) } ?: continue
            out.add(hit); left.remove(hit)
        }
        out.addAll(left)
        return out
    }

    private val HISTORY_ICON = listOf("M3 12a9 9 0 1 0 9-9 9.75 9.75 0 0 0-6.74 2.74L3 8", "M3 3v5h5", "M12 7v5l4 2")
    const val PICKS = "What to Watch"
    private val PICKS_ICON = listOf("M9.937 15.5A2 2 0 0 0 8.5 14.063l-6.135-1.582a.5.5 0 0 1 0-.962L8.5 9.936A2 2 0 0 0 9.937 8.5l1.582-6.135a.5.5 0 0 1 .963 0L14.063 8.5A2 2 0 0 0 15.5 9.937l6.135 1.581a.5.5 0 0 1 0 .964L15.5 14.063a2 2 0 0 0-1.437 1.437l-1.582 6.135a.5.5 0 0 1-.963 0z", "M20 3v4", "M22 5h-4", "M4 17v2", "M5 18H3")
    private val WHERE_ICON = listOf("M12 2a10 10 0 1 0 0 20 10 10 0 0 0 0-20z", "M12 7v5l3 3")
    private val IPTV_ICON = listOf("M2 9a2 2 0 0 1 2-2h16a2 2 0 0 1 2 2v11a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2z", "M17 2l-5 5-5-5")

    /** An item cloned from the template's sixth-slot shape with its own label and icon (History, and IPTV in developer mode). */
    private fun historyItem(src: JSONObject, y: Double, label: String = "History", icon: List<String> = HISTORY_ICON): JSONObject {
        val o = clone(src)
        o.put("l", if (src.optString("l").isEmpty()) "" else label).put("y", y).put("a", active == label).put("lw", if (src.optString("l").isEmpty()) 0.0 else if (label == "History") 32.0 else if (label == PICKS || label == WhereWasI.TITLE) 66.0 else 30.0)
        val sh = o.optJSONArray("sh")
        if (sh != null && sh.length() > 0) sh.getJSONObject(0).put("y", y + 7.5).put("d", JSONArray(icon))
        return o
    }

    private fun shiftY(o: JSONObject, dy: Double) {
        o.put("y", o.optDouble("y") + dy)
        val sh = o.optJSONArray("sh")
        if (sh != null) for (i in 0 until sh.length()) sh.getJSONObject(i).let { it.put("y", it.optDouble("y") + dy) }
        if (o.optDouble("avw", 0.0) > 0) o.put("avy", o.optDouble("avy") + dy)
    }

    private fun item(t: JSONObject, index: Int, title: String, y: Double, icon: JSONObject? = null): JSONObject {
        val o = clone(t)
        o.put("k", "$index|$title").put("l", title).put("a", title == active).put("y", y)
        val sh = o.optJSONArray("sh")
        if (sh != null && sh.length() > 0) sh.getJSONObject(0).put("y", y + 7.5)
        return o
    }

    /** The Home greeting line for Settings > Home > Home greeting (empty when off): Good morning / afternoon / evening, and the profile name when chosen. */
    @JvmStatic fun greetingText(context: Context): String {
        val mode = try { NativeSettings(AppPrefs(context.applicationContext)).player().optString("homeGreeting", "off") } catch (_: Exception) { "off" }
        if (mode != "greeting" && mode != "name") return ""
        val strings = Strings.forLocale(context, "en")
        val hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
        val line = strings.t(if (hour < 12) "mediaPlayerPage.greetingMorning" else if (hour < 17) "mediaPlayerPage.greetingAfternoon" else "mediaPlayerPage.greetingEvening")
        return if (mode == "name" && userName.isNotEmpty()) "$line, $userName" else line
    }

    private fun settingsStr(key: String): String {
        val c = appContext ?: return ""
        return try { NativeSettings(AppPrefs(c)).player().optString(key) } catch (_: Exception) { "" }
    }

    /** Settings > Side menu > Icons only: the open menu keeps the rail's width, with no names, and the page stays where it is. */
    fun iconsOnly(): Boolean = settingsStr("navStyle") == "icons"

    private fun iconsOnlyNav(tpl: JSONObject, nav: JSONObject, items: JSONArray) {
        nav.put("w", 41.25).put("labels", JSONArray()).put("rules", JSONArray())
        val collapsed = tpl.getJSONObject("collapsed").getJSONArray("items")
        val cSwitch = (0 until collapsed.length()).map { collapsed.getJSONObject(it) }.firstOrNull { it.getString("k").endsWith("|Switch User") }
        for (i in 0 until items.length()) {
            val it = items.getJSONObject(i)
            it.put("x", 13.75).put("w", 27.5).put("l", "").put("lw", 0.0)
            if (it.getString("k").endsWith("|Switch User")) {
                it.put("sh", JSONArray())
                if (cSwitch != null) {
                    val dy = it.getDouble("y") - cSwitch.getDouble("y")
                    it.put("avx", cSwitch.optDouble("avx") ).put("avy", cSwitch.optDouble("avy") + dy).put("avw", cSwitch.optDouble("avw"))
                }
            }
        }
    }

    fun payload(expand: Boolean): JSONObject {
        val tpl = template ?: return JSONObject()
        val root = JSONObject().put("vw", tpl.optDouble("vw", 960.0)).put("accent", tpl.optString("accent", NativeTheme.spaced(NativeTheme.accent))).put("hidden", covered).put("dim", false)
        val nav: JSONObject
        if (!expand) {
            nav = clone(tpl.getJSONObject("collapsed"))
            val items = nav.getJSONArray("items")
            for (i in 0 until items.length()) {
                val it = items.getJSONObject(i)
                val title = it.getString("k").substringAfter('|')
                it.put("a", title == active)
                if (title == "Switch User") { it.put("av", userThumb); if (userThumb.isEmpty()) it.put("in", userInitial) }
            }
            run {
                val src = nav.getJSONArray("items").let { arr -> (0 until arr.length()).map { arr.getJSONObject(it) } }
                val titles = topTitles()
                val y0 = src[0].getDouble("y"); val step = src[1].getDouble("y") - src[0].getDouble("y")
                val out = JSONArray()
                titles.forEachIndexed { n, t ->
                    val y = y0 + n * step
                    val o = if (t == "History") historyItem(src[2], y) else if (t == PICKS) historyItem(src[2], y, PICKS, PICKS_ICON) else if (t == "IPTV") historyItem(src[2], y, "IPTV", IPTV_ICON) else if (t == WhereWasI.TITLE) historyItem(src[2], y, WhereWasI.TITLE, WHERE_ICON) else src.first { it.getString("k").substringAfter('|') == t }.also { shiftY(it, y - it.getDouble("y")) }
                    out.put(o)
                }
                val delta = (titles.size - 5) * step
                for (i in 5 until src.size) { shiftY(src[i], delta); out.put(src[i]) }
                for (i in 0 until out.length()) out.getJSONObject(i).let { o -> o.put("k", "$i|${o.getString("k").substringAfter('|')}") }
                nav.put("items", out).put("h", nav.optDouble("h") + delta)
                val rules = nav.optJSONArray("rules")
                if (rules != null) for (i in 0 until rules.length()) rules.getJSONObject(i).let { it.put("y", it.optDouble("y") + delta) }
            }
        } else {
            nav = clone(tpl.getJSONObject("expanded"))
            val items = JSONArray()
            var index = 0
            val top = tpl.getJSONArray("top")
            val titles = topTitles()
            val ty0 = top.getJSONObject(0).getDouble("y"); val tstep = STEP
            titles.forEachIndexed { n, title ->
                val y = ty0 + n * tstep
                if (title == "History") items.put(historyItem(top.getJSONObject(2), y).also { it.put("k", "${index++}|History") })
                else if (title == PICKS) items.put(historyItem(top.getJSONObject(2), y, PICKS, PICKS_ICON).also { it.put("k", "${index++}|$PICKS") })
                else if (title == "IPTV") items.put(historyItem(top.getJSONObject(2), y, "IPTV", IPTV_ICON).also { it.put("k", "${index++}|IPTV") })
                else if (title == WhereWasI.TITLE) items.put(historyItem(top.getJSONObject(2), y, WhereWasI.TITLE, WHERE_ICON).also { it.put("k", "${index++}|${WhereWasI.TITLE}") })
                else { val t = (0 until top.length()).map { top.getJSONObject(it) }.first { it.getString("l") == title }; items.put(item(t, index, title, y)); index++ }
            }
            val hist = titles.size > 5
            val hOff = titles.size * STEP - 5 * PAGE_STEP
            val libT = tpl.getJSONObject("libs")
            var y = 184.0 + hOff - scrollY
            for (lib in orderedLibs()) {
                val t = libT.optJSONObject(lib.type) ?: libT.getJSONObject("movie")
                items.put(item(t, index, lib.title, y).also { it.put("ct", 180.0 + hOff).put("cb", LIBS_BOTTOM) }); index++
                y += STEP
            }
            val more = tpl.getJSONObject("more"); val pl = tpl.getJSONObject("playlists")
            if (playlistsOn()) items.put(item(pl, index++, "Playlists", y).also { it.put("ct", 180.0 + hOff).put("cb", LIBS_BOTTOM) })
            val settings = tpl.getJSONObject("settings"); val sw = tpl.getJSONObject("switch")
            // More stays put directly above Settings, however long the library list is
            items.put(item(more, index++, "More", settings.getDouble("y") - STEP).also { it.put("ct", -1).put("cb", -1) })
            items.put(item(settings, index++, "Settings", settings.getDouble("y")))
            // the profile button: the avatar fills the row's right-hand cap (twice the size it was), no chevron
            items.put(item(sw, index++, "Switch User", sw.getDouble("y")).also {
                it.put("av", userThumb); if (userThumb.isEmpty()) it.put("in", userInitial)
                val ry = it.getDouble("y"); val rh = it.getDouble("h")
                it.put("avw", rh - 3.0).put("avx", it.getDouble("x") + 1.5).put("avy", ry + 1.5).put("lx", 41.25).put("sh", JSONArray())
            })
            nav.put("items", items).put("labels", JSONArray(tpl.getJSONArray("labels").toString())).put("rules", JSONArray(tpl.getJSONArray("rules").toString()))
            if (hOff != 0.0) {
                val lab = nav.getJSONArray("labels"); for (i in 0 until lab.length()) lab.getJSONObject(i).let { it.put("y", it.optDouble("y") + hOff) }
                val rl = nav.getJSONArray("rules"); for (i in 0 until rl.length()) rl.getJSONObject(i).let { it.put("y", it.optDouble("y") + hOff) }
            }
            if (iconsOnly()) iconsOnlyNav(tpl, nav, items)
            else nav.getJSONArray("rules").put(JSONObject().put("x", 20.0).put("y", 430.0).put("w", 130.0).put("h", 0.5).put("c", 452984831)) // a line above More, in the gap under the last library
        }
        if (!expand && settingsStr("navClosedStyle") == "panel") nav.put("panel", tpl.getJSONObject("expanded").optInt("panel"))
        nav.put("glass", playerSettings().optBoolean("navGlass", false))
        root.put("nav", nav)
        if (!NativeBrowse.open) clockJson(tpl)?.let { root.put("clock", it) }
        chipJson()?.let { np ->
            root.put("np", np)
            // a title page covers the menu and the clock, not the widget
            if (covered) { root.put("hidden", false); root.remove("nav"); root.remove("clock") }
        }
        return root
    }

    /** The now-playing widget beside the clock (10 units to the old page's rem). */
    private fun chipJson(): JSONObject? {
        val np = PlayerBridge.get().activity()?.nowPlayingChip() ?: return null
        // centred on the clock
        fun button(name: String, x: Double, w: Double) = JSONObject().put("k", "np|$name").put("n", name).put("x", x).put("y", 5.0).put("w", w).put("h", 34.0)
        return np.put("ts", 9.0).put("as", 7.6).put("ax", 598.5).put("ay", 8.5).put("aw", 27.0)
            .put("items", JSONArray().put(button("open", 595.0, 200.0)).put(button("pause", 800.0, 34.0)).put(button("next", 839.0, 34.0)))
    }

    /** Up with nothing above, on any screen: the now-playing widget, when there is one. */
    fun focusWidget(): Boolean {
        if (expanded || PlayerBridge.get().activity()?.nowPlayingChip() == null) return false
        NativeHomePlugin.instance?.focusChromeKey(NativeChromeView.PREFIX + "np|open")
        return true
    }

    private fun openPlayer() {
        val a = NativeHomePlugin.instance?.activity ?: return
        a.startActivity(android.content.Intent(a, PlayerActivity::class.java).addFlags(android.content.Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP))
    }

    private fun chipEvent(event: String, key: String): Boolean {
        val player = PlayerBridge.get().activity()
        when (event) {
            "railOpen" -> when (key.substringAfter('|')) {
                "pause" -> player?.toggleFromChip()
                "next" -> player?.skipNextFromPlugin()
                else -> openPlayer()
            }
            "railHandoff" -> focusPage()
        }
        return true
    }

    /** The clock as Settings > Appearance asks: shown or not, with or without its pill, 24 or 12 hour. */
    private fun clockJson(tpl: JSONObject): JSONObject? {
        val st = try { NativeSettings(AppPrefs(appContext ?: return null)).player() } catch (_: Exception) { JSONObject() }
        if (!st.optBoolean("showClock", true)) return null
        val h24 = st.optBoolean("clock24Hour", true)
        val c = clone(tpl.getJSONObject("clock"))
        c.put("t", SimpleDateFormat(if (h24) "HH:mm" else "h:mm a", Locale.getDefault()).format(Date()))
        if (!h24) { val right = c.optDouble("x") + c.optDouble("w"); c.put("w", 70.0).put("x", right - 70.0) }
        if (!st.optBoolean("clockBackground", true)) c.put("bg", 0)
        return c
    }

    private fun push() {
        NativeHomePlugin.instance?.showChromeJson(payload(expanded).toString())
    }

    private fun expand() {
        if (!on) return
        openedAt = android.os.SystemClock.uptimeMillis()
        if (expanded) {
            // Already open by our count but asked again (the page has just let go of the remote): put the focus on it, or
            // nothing holds focus and every Left after that does nothing.
            push()
            val k = payload(true).getJSONObject("nav").getJSONArray("items").let { a -> (0 until a.length()).map { a.getJSONObject(it) }.firstOrNull { it.optBoolean("a") } ?: a.getJSONObject(0) }.getString("k")
            ui.postDelayed({ NativeHomePlugin.instance?.focusChromeKey(k) }, 60)
            return
        }
        expanded = true; scrollY = 0.0
        push()
        NativeSettingsScreen.menu(true)
        // The liquid glass menu floats over the page (it shows what is behind it); the plain panel pushes the page right (a library
        // page's header, grid and A-Z bar all move together).
        NativeHomePlugin.instance?.setRowsShiftNative(if (iconsOnly() || playerSettings().optBoolean("navGlass", false)) 0f else 235f, true)
        NativeProfile.shift(if (iconsOnly() || playerSettings().optBoolean("navGlass", false)) 0f else 235f)
        val key = payload(true).getJSONObject("nav").getJSONArray("items").let { a -> (0 until a.length()).map { a.getJSONObject(it) }.firstOrNull { it.optBoolean("a") } ?: a.getJSONObject(0) }.getString("k")
        ui.postDelayed({ NativeHomePlugin.instance?.focusChromeKey(key) }, 60)
    }

    private fun collapse(focusRows: Boolean = true) {
        if (!expanded) return
        NativeLibraries.dismiss()
        expanded = false
        closedAt = android.os.SystemClock.uptimeMillis()
        push()
        NativeSettingsScreen.menu(false)
        NativeHomePlugin.instance?.setRowsShiftNative(0f, false)
        NativeProfile.shift(0f)
        NativeProfile.menuClosed()
        // All Libraries changed a heart or the order: Home's rows are fetched again, once, as the menu leaves
        if (homeStale && active == "Home") { homeStale = false; NativeHomePlugin.instance?.activity?.let { NativeBoot.showHome(it) } }
        if (focusRows) focusPage()
    }

    /** Back from the player: the remote must be on the screen, not on the closed menu's layer or nowhere. */
    fun reclaimFocus() {
        if (!on || expanded || exitShown) return
        val pl = NativeHomePlugin.instance ?: return
        val a = pl.activity ?: return
        if (a.currentFocus == null || pl.chromeHoldsFocus()) focusPage()
    }

    /** The remote goes back to whatever screen is up. */
    private fun focusPage() {
            val pl = NativeHomePlugin.instance
            if (NativeProfile.showing) NativeProfile.focus()
            else if (NativeNavigator.active) pl?.focusPageNative()
            else if (NativeLiveTv.open) pl?.focusLiveTvNative()
            else if (NativeIptvVod.open) NativeIptvVod.focus()
            else if (NativeSettingsScreen.open) pl?.focusSettingsKey("tab:" + NativeSettingsScreen.currentTab())
            else if (NativeBrowse.open) pl?.focusBrowseKey(NativeBrowse.lastCard)
            else pl?.focusRowsNative()
    }

    @Volatile private var exitShown = false
    private fun showExit() {
        val a = NativeHomePlugin.instance?.activity ?: return
        val s = Strings.forLocale(a.applicationContext, AppPrefs(a.applicationContext).get(NativeUserData.dataPrefix() + "discoverUiLocale") ?: "en")
        exitShown = true
        NativeHomePlugin.instance?.showDialogJson(JSONObject().put("title", s.t("mediaPlayerPage.exitTitle")).put("body", s.t("mediaPlayerPage.exitBody")).put("accent", NativeTheme.spaced(NativeTheme.accent))
            .put("buttons", JSONArray().put(JSONObject().put("l", s.t("mediaPlayerPage.exitConfirm")).put("k", "exit~ok")).put(JSONObject().put("l", s.t("mediaPlayerPage.exitCancel")).put("k", "exit~cancel"))).put("focus", "exit~cancel").toString())
    }
    private fun hideExit() { exitShown = false; NativeHomePlugin.instance?.showDialogJson(null); NativeHomePlugin.instance?.focusRowsNative() }

    /** Leave whatever screen is up for the menu entry [title], then [go]. */
    private var profileKey = ""
    fun focusProfileRow() { if (profileKey.isNotEmpty()) NativeHomePlugin.instance?.focusChromeKey(profileKey) }

    /** Back on the profile page: the menu opens on the profile row, over the screen it was opened from. */
    fun restoreFocus() { expand(); ui.postDelayed({ focusProfileRow() }, 60) }

    fun openScreen(title: String, go: () -> Unit) {
        NativeProfile.dismiss()
        collapse(false)
        val settingsChanged = NativeSettingsScreen.takeChanged()
        NativeBrowse.close()
        NativeSettingsScreen.close()
        NativeLiveTv.close()
        NativeIptvVod.close()
        NativeInsights.close()
        NativePicks.close()
        NativeSearch.close()
        active = title
        go()
        if (settingsChanged && title == "Home") NativeHomePlugin.instance?.activity?.let { NativeBoot.showHome(it) }
    }

    /** A library picked in All Libraries (by the library itself: two servers can share a title). */
    fun openLibrary(activity: android.app.Activity, lib: Lib) = openScreen(lib.title) { NativeBrowse.open(activity, lib.key, lib.title, lib.type) }

    @Volatile private var moreKey = ""
    @Volatile private var homeStale = false
    fun homeNeedsReload() { homeStale = true }

    /** All Libraries closed: the remote goes back to "More", which may have moved as hearts changed the list above it. */
    fun backToMore() {
        val items = payload(true).optJSONObject("nav")?.optJSONArray("items") ?: return
        val key = (0 until items.length()).map { items.getJSONObject(it).optString("k") }.firstOrNull { it.endsWith("|More") } ?: moreKey.removePrefix("nav~")
        push()
        ui.postDelayed({ NativeHomePlugin.instance?.focusChromeKey(key) }, 60)
    }

    /** Every library of the menu's servers, hearted or not, in the saved order. */
    fun savedOrderLibs(): List<Lib> {
        val on = try { appContext?.let { com.servermanagerportal.mediaplayer.data.MirroredPlexState(AppPrefs(it)).enabledIds().toSet() } ?: emptySet() } catch (_: Exception) { emptySet<String>() }
        return inSavedOrder().filter { on.isEmpty() || it.serverId.isEmpty() || it.serverId in on }
    }

    /** True when the event was the menu's. */
    fun handle(event: String, rowId: String, key: String): Boolean {
        if (key.startsWith(NativeChromeView.PREFIX + "np|")) return chipEvent(event, key)
        if (event == "back" && NativeHomePlugin.instance?.widgetFocused() == true) { openPlayer(); return true }
        if (NativeProfile.handle(event, rowId)) return true
        if (event == "focus") NativeHero.focus(key)
        if (NativeSettingsScreen.open && NativeSettingsScreen.handle(event, rowId, key)) return true
        if (NativePicks.open && NativePicks.handle(event, rowId, key)) return true
        if (NativeBrowse.open && NativeBrowse.handle(event, key, rowId)) return true
        if (NativeSearch.open && NativeSearch.handle(event, rowId, key)) return true
        if (NativeInsights.open && NativeInsights.handle(event)) return true
        if (NativePicks.open && NativePicks.handle(event, rowId, key)) return true
        if (NativeLiveTv.open && NativeLiveTv.handle(event, key)) return true
        if (NativeIptvVod.open && NativeIptvVod.handle(event, key)) return true
        if (!on) return false
        // Up with nothing above reaches the widget
        if (event == "edgeUp" && focusWidget()) return true
        when (event) {
            "dialogPick" -> { if (!exitShown) return false; hideExit(); if (key == "exit~ok") NativeHomePlugin.instance?.activity?.finish(); return true }
            "browseOpen" -> { NativeBrowse.lastCard = key; return false }
            "edgeLeft" -> { expand(); return true }
            "railFocus" -> {
                if (!key.startsWith("nav~")) return false
                val idx = key.removePrefix("nav~").substringBefore('|').toIntOrNull() ?: return true
                val first = topTitles().size; val last = first + orderedLibs().size + (if (playlistsOn()) 1 else 0) - 1 // libraries, Playlists
                val hOff = first * STEP - 5 * PAGE_STEP
                if (expanded && idx in first..last) {
                    val base = 184.0 + hOff + (idx - first) * STEP
                    val top = base - scrollY; val bottom = top + 25.0
                    val next = if (top < 184.0 + hOff) base - 184.0 - hOff else if (bottom > LIBS_BOTTOM) base + 25.0 - LIBS_BOTTOM else scrollY
                    if (next != scrollY) { scrollY = next.coerceAtLeast(0.0); push() }
                } else if (expanded && idx < first && scrollY != 0.0) { scrollY = 0.0; push() }
                return true
            }
            "railActivity", "railHoldEnd", "railLongPress", "railVertical" -> return key.startsWith("nav~") || event == "railActivity" && expanded
            "railHandoff" -> { if (!key.startsWith("nav~")) return false; collapse(); return true }
            "railOpen" -> {
                if (!key.startsWith("nav~")) return false
                val title = key.removePrefix("nav~").substringAfter('|')
                // "More" opens beside the menu: nothing behind it closes
                // the profile row asks first: its own page, or the profile picker
                if (title == "Switch User") { NativeHomePlugin.instance?.activity?.let { profileKey = key; NativeProfile.showPopup(it) }; return true }
                if (title == WhereWasI.TITLE) { NativeHomePlugin.instance?.activity?.let { WhereWasI.show(it) }; return true }
                if (title == "More") { NativeHomePlugin.instance?.activity?.let { moreKey = key; NativeLibraries.open(it) }; return true }
                openScreen(title) { open(title) }
                return true
            }
            "back" -> {
                if (exitShown) { hideExit(); return true }
                if (NativeBrowse.open && !expanded) { NativeBrowse.close(); NativeHomePlugin.instance?.restoreHome(); setActive("Home"); return true }
                if (expanded) { collapse(); return true }
                if (NativeNavigator.active) return false
                showExit(); return true
            }
        }
        return false
    }
}
