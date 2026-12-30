package com.servermanagerportal.mediaplayer

import android.app.Activity
import android.os.Handler
import android.os.Looper
import com.servermanagerportal.mediaplayer.data.BrowseCards
import com.servermanagerportal.mediaplayer.data.BrowseLayout
import com.servermanagerportal.mediaplayer.data.AppPrefs
import com.servermanagerportal.mediaplayer.data.HttpUrlTransport
import com.servermanagerportal.mediaplayer.data.Js
import com.servermanagerportal.mediaplayer.data.MirroredPlexState
import com.servermanagerportal.mediaplayer.data.NativeSettings
import com.servermanagerportal.mediaplayer.data.PlexClient
import com.servermanagerportal.mediaplayer.data.SearchService
import com.servermanagerportal.mediaplayer.data.Strings
import com.servermanagerportal.mediaplayer.data.NativeUserData
import org.json.JSONArray
import org.json.JSONObject

/**
 * TV Search with no web page (A4). The keyboard is the same NativeSearchView the web page drove, laid out here from the page's CSS
 * (`.player-tv-search`: 25rem panel, 6 columns, 3.05rem keys, 0.45rem gaps; rem = 9 layout units at vw 960). Results are the poster grid
 * to the right of it (title hits only for now: person hits and the hub rails of the web page are not drawn).
 */
object NativeSearch {
    @Volatile var open = false
        private set
    private val ui = Handler(Looper.getMainLooper())
    private var activity: Activity? = null
    private var query = ""
    private var seq = 0
    private var strings: Strings? = null
    private val rows = listOf("abcdef", "ghijkl", "mnopqr", "stuvwx", "yz1234", "567890")
    private const val PX = 60.75; private const val PW = 225.0; private const val KEY_H = 27.45; private const val GAP = 4.05

    fun open(activity: Activity) {
        this.activity = activity; open = true; query = ""
        TvTyping.set("Search", { query }, { q -> if (open) { query = q.take(60); push(); run(++seq) } })
        val c = activity.applicationContext
        strings = Strings.forLocale(c, AppPrefs(c).get(NativeUserData.dataPrefix() + "discoverUiLocale") ?: "en")
        NativeHomePlugin.instance?.showBrowseJsonKeepFocus(JSONObject().put("items", JSONArray()).put("layout", layout().toJson()).toString(), 960.0, NativeTheme.spaced(NativeTheme.surface))
        push()
        showHistory()
        ui.postDelayed({ NativeHomePlugin.instance?.focusSearchNative("a") }, 300)
    }

    /** Assistant / system search (no-page boot): the keyboard opens with the words already typed and the results coming. */
    fun openWith(activity: Activity, q: String) {
        open(activity); query = q.take(60); push(); run(++seq)
    }

    fun close() {
        if (!open) return
        TvTyping.clear()
        open = false; ui.removeCallbacksAndMessages(null); hideHistory()
        if (pickOpen) { pickOpen = false; NativeHomePlugin.instance?.showMenuJson(null) }
        NativeHomePlugin.instance?.hideSearchNative()
        NativeHomePlugin.instance?.showBrowseJson(JSONObject().put("items", JSONArray()).put("layout", layout().toJson()).put("hidden", true).toString(), 960.0, NativeTheme.spaced(NativeTheme.surface))
    }

    fun cover() { if (open) { NativeHomePlugin.instance?.hideSearchNative(); hideHistory() } }
    fun resume(keepCard: Boolean = false) { if (open) { push(); showHistory(); if (!keepCard) ui.postDelayed({ NativeHomePlugin.instance?.focusSearchNative("a") }, 200) } }

    private fun t(key: String) = strings?.t("mediaPlayerPage.$key").orEmpty()
    private fun layout() = BrowseLayout.tvWatchlist(false).copy(cols = 5, padL = 315.0, padT = 21.15, titleSize = 9.0, titleLine = 11.25, subSize = 7.4, subLine = 11.25)

    private fun push() {
        val keys = JSONArray()
        val colW = (PW - 5 * GAP) / 6
        val top = 63.2
        rows.forEachIndexed { r, line -> line.forEachIndexed { c, ch ->
            keys.put(JSONObject().put("k", ch.toString()).put("l", ch.toString()).put("a", false).put("r", r).put("x", c * (colW + GAP)).put("y", top + r * (KEY_H + GAP)).put("w", colW).put("h", KEY_H))
        } }
        val actW = 2 * colW + GAP
        val ay = top + 6 * (KEY_H + GAP) + 2.7
        listOf("space" to t("searchSpace").ifEmpty { "Space" }, "backspace" to "⌫", "clear" to t("searchClear").ifEmpty { "Clear" }).forEachIndexed { i, (k, l) ->
            keys.put(JSONObject().put("k", k).put("l", l).put("a", true).put("r", 6).put("x", i * (actW + GAP)).put("y", ay).put("w", actW).put("h", KEY_H))
        }
        val empty = query.trim().isEmpty()
        val data = JSONObject().put("accent", NativeTheme.spaced(NativeTheme.accent)).put("eyebrow", t("searchTitle").ifEmpty { "Search" }).put("query", query)
            .put("placeholder", if (empty) t("searchPlaceholder").ifEmpty { "Search movies, shows and more" } else "").put("empty", empty)
            .put("eyeX", 0).put("eyeY", 0).put("eyeH", 11).put("eyeSize", 7.38).put("qX", 0).put("qY", 21.35).put("qW", PW).put("qH", 31.5).put("qSize", 18.9)
            .put("keySize", 10.8).put("actionSize", 8.28).put("radius", 6.75).put("keys", keys)
        NativeHomePlugin.instance?.showSearchJson(data.toString(), PX.toFloat(), 21.15f, PW.toFloat(), 330f, 960f)
    }

    // ----- recent searches (shown under the keyboard's results panel while nothing is typed) -----
    private var historyView: android.view.View? = null
    private var focusAfter = false

    private fun memory(a: Activity) = com.servermanagerportal.mediaplayer.data.PlayerMemory(AppPrefs(a.applicationContext), NativeUserData.dataPrefix())

    private fun hideHistory() {
        val v = historyView ?: return
        historyView = null
        // opened from a worker thread (a title opening over the results): the view is removed on the main thread
        if (Looper.myLooper() == Looper.getMainLooper()) (v.parent as? android.view.ViewGroup)?.removeView(v)
        else ui.post { (v.parent as? android.view.ViewGroup)?.removeView(v) }
    }

    /** True when the list is on screen with something to focus. */
    fun historyFocus(): Boolean {
        val v = historyView as? android.view.ViewGroup ?: return false
        val first = (v.getChildAt(0) as? android.view.ViewGroup)?.let { col -> (0 until col.childCount).map { col.getChildAt(it) }.firstOrNull { it.isFocusable } } ?: return false
        return first.requestFocus()
    }

    private fun showHistory() {
        val a = activity ?: return
        hideHistory()
        val recent = try { memory(a).readRecentSearches() } catch (e: Exception) { emptyList() }
        val k = a.resources.displayMetrics.widthPixels / 960f
        val ctx: android.content.Context = a
        val col = android.widget.LinearLayout(ctx).apply { orientation = android.widget.LinearLayout.VERTICAL }
        fun label(text: String, size: Float, color: Int, weight: Int) = android.widget.TextView(ctx).apply {
            this.text = text; setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, size * k); setTextColor(color)
            typeface = NativeFonts.face(ctx, weight); includeFontPadding = false
        }
        fun row(text: String, icon: Boolean, onPick: () -> Unit) = android.widget.TextView(ctx).apply {
            this.text = text; setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, 9.2f * k); setTextColor(0xE6FFFFFF.toInt())
            typeface = NativeFonts.face(ctx, 600); includeFontPadding = false
            gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding((8 * k).toInt(), (6 * k).toInt(), (8 * k).toInt(), (6 * k).toInt())
            if (icon) { compoundDrawablePadding = (6 * k).toInt(); setCompoundDrawablesWithIntrinsicBounds(android.R.drawable.ic_menu_recent_history, 0, 0, 0); compoundDrawables[0]?.setTint(0xB3FFFFFF.toInt()) }
            isFocusable = true; isClickable = true
            val bg = android.graphics.drawable.GradientDrawable().apply { cornerRadius = 6 * k; setColor(0x00000000) }
            background = bg
            setOnFocusChangeListener { _, f -> bg.setColor(if (f) 0x33FFFFFF else 0x00000000) }
            setOnClickListener { onPick() }
            setOnKeyListener { _, code, ev ->
                if (ev.action != android.view.KeyEvent.ACTION_DOWN) false
                else if (code == android.view.KeyEvent.KEYCODE_DPAD_LEFT) { NativeHomePlugin.instance?.focusSearchNative("a"); true }
                else if (code == android.view.KeyEvent.KEYCODE_DPAD_RIGHT) { NativeBrowse.focusFirst(); true }
                else if (code == android.view.KeyEvent.KEYCODE_DPAD_UP && col.indexOfChild(this) <= 1) { NativeHomePlugin.instance?.focusSearchNative("space"); true }
                else false
            }
        }
        if (recent.isEmpty()) {
            return
        } else {
            col.addView(label((t("searchRecent").ifEmpty { "Recent searches" }).uppercase(), 7.4f, NativeTheme.gold, 800).apply { letterSpacing = 0.12f; setPadding((8 * k).toInt(), 0, 0, (6 * k).toInt()) })
            recent.take(7).forEach { q -> col.addView(row(q, true) { pick(q) }, android.widget.LinearLayout.LayoutParams(-1, -2)) }
            col.addView(row(t("searchClearHistory").ifEmpty { "Clear search history" }, false) {
                try { memory(a).clearRecentSearches() } catch (ex: Exception) { SpLog.swallowed(ex) }
                showHistory(); NativeHomePlugin.instance?.focusSearchNative("a")
            }, android.widget.LinearLayout.LayoutParams(-1, -2).apply { topMargin = (6 * k).toInt() })
        }
        val frame = android.widget.FrameLayout(ctx)
        frame.addView(col, android.widget.FrameLayout.LayoutParams((PW * k).toInt(), -2))
        val parent = a.findViewById<android.view.ViewGroup>(android.R.id.content)
        parent.addView(frame, android.widget.FrameLayout.LayoutParams(-1, -1).apply { leftMargin = (PX * k).toInt(); topMargin = (318 * k).toInt() })
        historyView = frame
    }

    private fun pick(q: String) {
        query = q.take(60); focusAfter = true
        push(); run(++seq)
    }

    private fun remember(q: String, mine: Int) {
        val a = activity ?: return
        ui.postDelayed({ if (open && mine == seq) { try { memory(a).rememberRecentSearch(q) } catch (ex: Exception) { SpLog.swallowed(ex) }; if (historyView?.findFocus() == null) showHistory() } }, 900)
    }

    private fun press(key: String) {
        query = when (key) {
            "space" -> if (query.isNotEmpty() && !query.endsWith(" ")) "$query " else query
            "backspace" -> query.dropLast(1)
            "clear" -> ""
            else -> if (query.length < 60) query + key else query
        }
        push()
        val mine = ++seq
        ui.removeCallbacksAndMessages("search")
        ui.postAtTime({ run(mine) }, "search", android.os.SystemClock.uptimeMillis() + 450)
    }

    private fun run(mine: Int) {
        val q = query.trim(); val a = activity ?: return
        Thread {
            try {
                val found = HashMap<String, List<Pair<String, String>>>()
                val results: List<JSONObject> = if (q.length < 2) emptyList() else {
                    val c = a.applicationContext
                    val prefs = AppPrefs(c)
                    val state = MirroredPlexState(prefs)
                    mergeServers(byType(Js.list(SearchService(PlexClient(state, HttpUrlTransport()), state, { com.servermanagerportal.mediaplayer.data.NativeSettings(prefs).player().optJSONArray("searchExcludedLibraries")?.let { arr -> (0 until arr.length()).map { arr.optString(it) }.toSet() } ?: emptySet() }).search(q).opt("results"))), found)
                }
                if (mine != seq || !open) return@Thread
                copies.clear(); copies.putAll(found)
                val settings = NativeSettings(AppPrefs(a.applicationContext)).player()
                // each kind keeps its own shape: posters 2:3, music square, episodes 16:9
                val cards = JSONArray()
                fun shape(o: JSONObject) = when (o.optString("type")) { "artist", "album", "track" -> "sq"; "episode" -> "ls"; "person" -> "sq"; else -> "po" }
                var from = 0
                while (from < results.size) {
                    var to = from + 1
                    while (to < results.size && shape(results[to]) == shape(results[from])) to++
                    val sh = shape(results[from])
                    val part = BrowseCards.cards(results.subList(from, to), square = sh == "sq", captions = BrowseCards.watchlistCaptions(false, System.currentTimeMillis()),
                        tickPosition = Js.str(settings.opt("watchedTickPosition")).ifEmpty { "bottom-left" }, landscape = sh == "ls")
                    for (i in 0 until part.length()) cards.put(part.getJSONObject(i).put("ar", when (sh) { "sq" -> 1.0; "ls" -> 0.5625; else -> 0.0 }))
                    from = to
                }
                titles.clear(); typeOf.clear(); for (r in results) { titles[r.optString("ratingKey")] = r.optString("title"); typeOf[r.optString("ratingKey")] = r.optString("type") }
                for (i in 0 until cards.length()) {
                    val n = copies[results.getOrNull(i)?.optString("ratingKey").orEmpty()]?.size ?: 0
                    if (n > 1) { val cc = cards.getJSONObject(i); cc.put("sub", listOf(cc.optString("sub"), if (n == 2) "2 servers" else "$n servers").filter { it.isNotEmpty() }.joinToString(" · ")) }
                }
                for (i in 0 until cards.length()) if (results.getOrNull(i)?.optString("type") == "person") {
                    val c = cards.getJSONObject(i)
                    val id = c.optString("key")
                    personName[id] = c.optString("title"); personImg[id] = c.optString("img")
                    c.put("key", "person~$id").put("circle", true)
                }
                // a heading before each kind of result, its cards on their own rows beneath it
                val withHeads = JSONArray()
                var last = ""
                for (i in 0 until cards.length()) {
                    val ty = results.getOrNull(i)?.optString("type").orEmpty()
                    val grp = when (ty) { "movie" -> "Movies"; "show" -> "TV"; "person" -> "Actors"; "artist", "album", "track" -> "Music"; "episode" -> "Episodes"; else -> "More" }
                    if (grp != last) { withHeads.put(JSONObject().put("key", "head~$grp").put("type", "header").put("cols", if (grp == "Episodes") 4 else 5).put("title", grp).put("top", if (last.isEmpty()) 0 else 8)); last = grp }
                    withHeads.put(cards.getJSONObject(i))
                }
                val data = JSONObject().put("items", withHeads).put("layout", layout().toJson().put("tile", true).put("headH", 32.0).put("headRowH", 32.0).put("headSize", 18.0))
                if (cards.length() == 0 && q.length >= 2) data.put("status", JSONObject().put("title", t("searchNoResults").replace("{query}", q).ifEmpty { "No results" }).put("x", 315.0).put("w", 631.5).put("panelY", 21.15).put("panelH", 108).put("maxW", 300).put("titleSize", 11.5).put("titleLine", 15.75))
                NativeBrowse.holdGrid(data.toString())
                NativeHomePlugin.instance?.showBrowseJsonKeepFocus(data.toString(), 960.0, NativeTheme.spaced(NativeTheme.surface))
                android.util.Log.i("NativeBoot", "search '$q' results=${cards.length()}")
                if (cards.length() > 0) { remember(q, mine); if (focusAfter) { focusAfter = false; ui.postDelayed({ NativeBrowse.focusFirst() }, 250) } }
            } catch (e: Exception) { android.util.Log.w("NativeBoot", "search failed: ${SpLog.msg(e)}") }
        }.start()
    }

    /** ratingKey of the shown card -> every server's copy of that title (same Plex guid), when more than one server has it. */
    private val copies = java.util.concurrent.ConcurrentHashMap<String, List<Pair<String, String>>>()
    @Volatile private var pickActs: List<Pair<String, String>> = emptyList()
    @Volatile private var pickOpen = false
    @Volatile private var bypass = ""

    /** One card per title: the same movie / show / episode found on several servers keeps the first hit and remembers the others. */
    internal fun mergeServers(rows: List<JSONObject>, local: MutableMap<String, List<Pair<String, String>>>): List<JSONObject> {
        val first = HashMap<String, JSONObject>()
        val out = ArrayList<JSONObject>()
        for (r in rows) {
            val type = r.optString("type"); val guid = r.optString("plexGuid").takeIf { it != "null" }.orEmpty(); val sid = r.optString("serverId").takeIf { it != "null" }.orEmpty()
            if (guid.isEmpty() || sid.isEmpty() || type !in listOf("movie", "show", "episode")) { out.add(r); continue }
            val k = "$type|$guid"
            val head = first[k]
            if (head == null) { first[k] = r; out.add(r); local[r.optString("ratingKey")] = listOf(sid to r.optString("ratingKey")); continue }
            val hk = head.optString("ratingKey")
            val cur = local[hk].orEmpty()
            if (cur.none { it.first == sid }) local[hk] = cur + (sid to r.optString("ratingKey"))
        }
        local.entries.removeIf { it.value.size < 2 }
        return out
    }

    private fun pickMenu(key: String): Boolean {
        val list = copies[key] ?: return false
        val a = activity ?: return false
        val c = a.applicationContext
        Thread {
            try {
                val names = MirroredPlexState(AppPrefs(c)).enabledServers().associate { it.id to it.name }
                val items = JSONArray()
                val acts = ArrayList<Pair<String, String>>()
                val state = MirroredPlexState(AppPrefs(c))
                val client = PlexClient(state, HttpUrlTransport())
                val servers = state.enabledServers().associateBy { it.id }
                val type = typeOf[key].orEmpty()
                for ((sid, rk) in list) {
                    val srv = servers[sid]
                    val info = if (srv != null) ServerCopies.infoFor(client, srv, rk, type) else emptyList()
                    val tmp = ArrayList<String>()
                    ServerCopies.menuRows(items, tmp, names[sid] ?: sid, ServerCopies.avatarNow(c, sid), false, info, "x")
                    for (k in tmp.indices) acts.add(if (k == 0) (sid to rk) else ("" to ""))
                }
                pickActs = acts; pickOpen = true
                NativeHomePlugin.instance?.showMenuJson(JSONObject().put("title", personTitle(key)).put("server", t("availableOn").ifEmpty { "Available on" }).put("logoUrl", list.firstNotNullOfOrNull { ServerCopies.logos[it.second] }.orEmpty()).put("logoData", "").put("items", items).toString())
            } catch (e: Exception) { android.util.Log.w("NativeBoot", "search server menu failed: ${SpLog.msg(e)}") }
        }.start()
        return true
    }
    private fun personTitle(key: String) = titles[key].orEmpty()
    private val titles = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val typeOf = java.util.concurrent.ConcurrentHashMap<String, String>()

    val personName = java.util.concurrent.ConcurrentHashMap<String, String>()
    val personImg = java.util.concurrent.ConcurrentHashMap<String, String>()

    /** The web's order: movies, shows, people, music (artists, albums, songs), episodes (by show, season, number), anything else. */
    internal fun byType(rows: List<JSONObject>): List<JSONObject> {
        val order = listOf("movie", "show", "person", "artist", "album", "track", "episode")
        fun rank(o: JSONObject) = order.indexOf(o.optString("type")).let { if (it < 0) order.size else it }
        fun n(o: JSONObject, f: String) = o.optDouble(f, Double.NaN).let { if (it.isNaN() || it <= 0) 9999.0 else it }
        return rows.withIndex().sortedWith(compareBy<IndexedValue<JSONObject>>({ rank(it.value) }).thenComparator { a, b ->
            if (a.value.optString("type") != "episode" || b.value.optString("type") != "episode") 0 else {
                val sa = a.value.optString("showTitle").lowercase(); val sb = b.value.optString("showTitle").lowercase()
                if (sa != sb) sa.compareTo(sb) else n(a.value, "parentIndex").compareTo(n(b.value, "parentIndex")).takeIf { it != 0 } ?: n(a.value, "index").compareTo(n(b.value, "index"))
            }
        }.thenBy { it.index }).map { it.value }
    }

    fun handle(event: String, rowId: String, key: String): Boolean {
        if (!open) return false
        // Back (or any menu back) while the server menu is up closes only the menu
        if (pickOpen && (event == "back" || event == "menuBack")) { pickOpen = false; NativeHomePlugin.instance?.showMenuJson(null); return true }
        when (event) {
            "browseOpen" -> {
                if (key == bypass) { bypass = ""; return false }
                if (copies.containsKey(key)) return pickMenu(key)
                return false
            }
            "menuPick" -> {
                if (!pickOpen) return false
                val p = pickActs.getOrNull(rowId.toIntOrNull() ?: -1) ?: return true
                if (p.first.isEmpty()) return true
                pickOpen = false; NativeHomePlugin.instance?.showMenuJson(null)
                com.servermanagerportal.mediaplayer.data.ItemService.remember(p.second, p.first)
                bypass = p.second
                NativeHomePlugin.interceptor?.handle("browseOpen", "", p.second)
                return true
            }
            "menuBack" -> { if (!pickOpen) return false; pickOpen = false; NativeHomePlugin.instance?.showMenuJson(null); return true }
            "railOpen" -> { if (!key.startsWith("search~")) return false; press(key.removePrefix("search~")); return true }
            "railFocus", "railActivity", "railHoldEnd", "railVertical" -> return key.startsWith("search~") || event == "railActivity"
            "railHandoff" -> {
                if (!key.startsWith("search~")) return false
                when (rowId) { "left" -> NativeChrome.openMenu(); "down" -> if (!historyFocus()) NativeHomePlugin.instance?.focusSearchNative(key.removePrefix("search~")); else -> NativeBrowse.focusFirst() }
                return true
            }
            // The end of a result row / the top row: the remote must stay on a card or go back to the keyboard, never fall off the screen
            "browseHandoff" -> {
                if (rowId == "up") { /* the top of the results stays put; Left goes back to the keyboard */ }
                else NativeHomePlugin.instance?.focusBrowseKey(key)
                return true
            }
            "edgeLeft" -> { NativeHomePlugin.instance?.focusSearchNative("a"); return true }
            "back" -> { close(); NativeHomePlugin.instance?.restoreHome(); NativeChrome.setActive("Home"); return true }
        }
        return false
    }
}
