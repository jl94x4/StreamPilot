package com.servermanagerportal.mediaplayer

import android.app.Activity
import android.os.Handler
import android.os.Looper
import com.servermanagerportal.mediaplayer.data.BrowseCards
import com.servermanagerportal.mediaplayer.data.BrowseLayout
import com.servermanagerportal.mediaplayer.data.CapacitorPrefs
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
        val c = activity.applicationContext
        strings = Strings.forLocale(c, CapacitorPrefs(c).get(NativeUserData.dataPrefix() + "discoverUiLocale") ?: "en")
        NativeHomePlugin.instance?.showBrowseJsonKeepFocus(JSONObject().put("items", JSONArray()).put("layout", layout().toJson()).toString(), 960.0, "6 10 16")
        push()
        ui.postDelayed({ NativeHomePlugin.instance?.focusSearchNative("a") }, 300)
    }

    /** Assistant / system search (no-page boot): the keyboard opens with the words already typed and the results coming. */
    fun openWith(activity: Activity, q: String) {
        open(activity); query = q.take(60); push(); run(++seq)
    }

    fun close() {
        if (!open) return
        open = false; ui.removeCallbacksAndMessages(null)
        NativeHomePlugin.instance?.hideSearchNative()
        NativeHomePlugin.instance?.showBrowseJson(JSONObject().put("items", JSONArray()).put("layout", layout().toJson()).put("hidden", true).toString(), 960.0, "6 10 16")
    }

    fun cover() { if (open) NativeHomePlugin.instance?.hideSearchNative() }
    fun resume(keepCard: Boolean = false) { if (open) { push(); if (!keepCard) ui.postDelayed({ NativeHomePlugin.instance?.focusSearchNative("a") }, 200) } }

    private fun t(key: String) = strings?.t("mediaPlayerPage.$key").orEmpty()
    private fun layout() = BrowseLayout.tvWatchlist(false).copy(cols = 5, padL = 315.0, padT = 21.15)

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
        val data = JSONObject().put("accent", "247 198 0").put("eyebrow", t("searchTitle").ifEmpty { "Search" }).put("query", query)
            .put("placeholder", if (empty) t("searchPlaceholder").ifEmpty { "Search movies, shows and more" } else "").put("empty", empty)
            .put("eyeX", 0).put("eyeY", 0).put("eyeH", 11).put("eyeSize", 7.38).put("qX", 0).put("qY", 21.35).put("qW", PW).put("qH", 31.5).put("qSize", 18.9)
            .put("keySize", 10.8).put("actionSize", 8.28).put("radius", 6.75).put("keys", keys)
        NativeHomePlugin.instance?.showSearchJson(data.toString(), PX.toFloat(), 21.15f, PW.toFloat(), 330f, 960f)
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
                val results: List<JSONObject> = if (q.length < 2) emptyList() else {
                    val c = a.applicationContext
                    val prefs = CapacitorPrefs(c)
                    val state = MirroredPlexState(prefs)
                    byType(Js.list(SearchService(PlexClient(state, HttpUrlTransport()), state).search(q).opt("results")))
                }
                if (mine != seq || !open) return@Thread
                val settings = NativeSettings(CapacitorPrefs(a.applicationContext)).player()
                val cards = BrowseCards.cards(results, square = false, captions = BrowseCards.watchlistCaptions(false, System.currentTimeMillis()),
                    tickPosition = Js.str(settings.opt("watchedTickPosition")).ifEmpty { "bottom-left" })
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
                    if (grp != last) { withHeads.put(JSONObject().put("key", "head~$grp").put("type", "header").put("title", grp).put("top", if (last.isEmpty()) 0 else 8)); last = grp }
                    withHeads.put(cards.getJSONObject(i))
                }
                val data = JSONObject().put("items", withHeads).put("layout", layout().toJson().put("headH", 32.0).put("headRowH", 32.0).put("headSize", 18.0))
                if (cards.length() == 0 && q.length >= 2) data.put("status", JSONObject().put("title", t("searchNoResults").replace("{query}", q).ifEmpty { "No results" }).put("x", 315.0).put("w", 631.5).put("panelY", 21.15).put("panelH", 108).put("maxW", 300).put("titleSize", 11.5).put("titleLine", 15.75))
                NativeBrowse.holdGrid(data.toString())
                NativeHomePlugin.instance?.showBrowseJsonKeepFocus(data.toString(), 960.0, "6 10 16")
                android.util.Log.i("NativeBoot", "search '$q' results=${cards.length()}")
            } catch (e: Exception) { android.util.Log.w("NativeBoot", "search failed: ${e.message}") }
        }.start()
    }

    val personName = java.util.concurrent.ConcurrentHashMap<String, String>()
    val personImg = java.util.concurrent.ConcurrentHashMap<String, String>()

    /** The web's order: movies, shows, people, music (artists, albums, songs), episodes (by show, season, number), anything else. */
    private fun byType(rows: List<JSONObject>): List<JSONObject> {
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
        when (event) {
            "railOpen" -> { if (!key.startsWith("search~")) return false; press(key.removePrefix("search~")); return true }
            "railFocus", "railActivity", "railHoldEnd", "railVertical" -> return key.startsWith("search~") || event == "railActivity"
            "railHandoff" -> {
                if (!key.startsWith("search~")) return false
                if (rowId == "left") NativeChrome.openMenu() else NativeBrowse.focusFirst()
                return true
            }
            // The end of a result row / the top row: the remote must stay on a card or go back to the keyboard, never fall off the screen
            "browseHandoff" -> {
                if (rowId == "up") NativeHomePlugin.instance?.focusSearchNative("a")
                else NativeHomePlugin.instance?.focusBrowseKey(key)
                return true
            }
            "edgeLeft" -> { NativeHomePlugin.instance?.focusSearchNative("a"); return true }
            "back" -> { close(); NativeHomePlugin.instance?.restoreHome(); NativeChrome.setActive("Home"); return true }
        }
        return false
    }
}
