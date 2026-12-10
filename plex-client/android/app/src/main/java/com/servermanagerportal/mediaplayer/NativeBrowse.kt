package com.servermanagerportal.mediaplayer

import android.app.Activity
import android.content.Context
import com.servermanagerportal.mediaplayer.data.CapacitorPrefs
import com.servermanagerportal.mediaplayer.data.HttpUrlTransport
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
    private var lastData = ""
    private var lastHeader = ""

    /** A title page opened over the grid: the header goes with it. Back brings both back, the focus on the card it was opened from. */
    fun resume(cardKey: String) {
        val plugin = NativeHomePlugin.instance ?: return
        plugin.showBrowseJson(lastData, 960.0, "6 10 16")
        plugin.showLibHeaderJson(lastHeader)
        NativeChrome.cover(false)
        NativeSearch.resume()
        if (cardKey.isNotEmpty()) android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ plugin.focusBrowseKey(cardKey) }, 150)
    }

    /** Search's result grid, kept so Back from a title shows it again (no header). */
    fun holdGrid(data: String) { lastData = data; lastHeader = JSONObject().put("vw", 960).put("hidden", true).toString(); open = true }
    fun focusFirst() { NativeHomePlugin.instance?.focusBrowseKey("") }

    fun cover() { NativeSearch.cover(); NativeHomePlugin.instance?.showLibHeaderJson(JSONObject().put("vw", 960).put("hidden", true).toString()) }

    fun open(activity: Activity, key: String, title: String, type: String) {
        Thread {
            try {
                val context = activity.applicationContext
                val state = MirroredPlexState(CapacitorPrefs(context))
                val browse = LibraryBrowse(PlexClient(state, HttpUrlTransport()), state)
                val settings = NativeSettings(CapacitorPrefs(context))
                val screen = LibraryScreen(browse::browse, settings::player)
                val st = LibraryStates.get(key) ?: JSONObject().put("sort", "titleSort").put("media", JSONObject())
                if (!st.has("sort") || st.optString("sort").isEmpty()) st.put("sort", "titleSort")
                val query = HashMap(LibraryQueryState.query(st)); query["start"] = "0"; query["size"] = WINDOW.toString()
                val page = screen.page(key, query, JSONObject().put("menuOpen", false))
                val total = page.optInt("total")
                val data = JSONObject().put("items", page.getJSONArray("cards")).put("layout", page.getJSONObject("layout"))
                    .put("pager", JSONObject().put("key", "$key::3").put("query", st.toString()).put("size", WINDOW).put("lead", 4)
                        .put("strings", "{\"playOne\":\"{count} play\",\"playMany\":\"{count} plays\"}").put("offset", 0).put("total", total))
                    .put("alpha", alpha())
                val plugin = NativeHomePlugin.instance ?: return@Thread
                open = true
                NativeChrome.cover(false); NativeChrome.refresh()
                lastData = data.toString(); lastHeader = header(context, title, total).toString()
                plugin.showBrowseJson(lastData, 960.0, "6 10 16")
                plugin.showLibHeaderJson(lastHeader)
                android.util.Log.i("NativeBoot", "browse $title total=$total")
            } catch (e: Exception) {
                android.util.Log.w("NativeBoot", "browse failed: ${e.message}")
            }
        }.start()
    }

    /** Watchlist (kind "watchlist") or Playlists ("playlists"): the grid, heading and empty / failed panel from [com.servermanagerportal.mediaplayer.data.WatchlistScreen]. */
    fun openList(activity: Activity, kind: String) {
        Thread {
            try {
                val context = activity.applicationContext
                val prefs = CapacitorPrefs(context)
                val strings = com.servermanagerportal.mediaplayer.data.Strings.forLocale(context, prefs.get(com.servermanagerportal.mediaplayer.data.NativeUserData.dataPrefix() + "discoverUiLocale") ?: "en")
                val state = MirroredPlexState(prefs)
                val transport = HttpUrlTransport()
                val settings = NativeSettings(prefs)
                val screen = if (kind == "playlists") {
                    val lists = com.servermanagerportal.mediaplayer.data.Playlists(PlexClient(state, transport), state)
                    com.servermanagerportal.mediaplayer.data.WatchlistScreen(lists::list, { settings.player().put("showNewSeasonBadge", false) })
                } else {
                    val pages = com.servermanagerportal.mediaplayer.data.ActivityPages(PlexClient(state, transport), state, transport,
                        accountToken = { state.sessionToken().ifEmpty { state.ownerToken() } })
                    com.servermanagerportal.mediaplayer.data.WatchlistScreen(pages::watchlist, settings::player)
                }
                val title = strings.t(if (kind == "playlists") "mediaPlayerPage.playlists" else "mediaPlayerPage.navWatchlist")
                val plugin = NativeHomePlugin.instance ?: return@Thread
                open = true; lastCard = ""
                lastHeader = JSONObject().put("vw", 960).put("hidden", true).toString()
                plugin.showLibHeaderJson(lastHeader)
                val out = try {
                    screen.load(false, title, if (kind == "playlists") "No playlists yet" else strings.t("mediaPlayerPage.watchlistEmpty"))
                } catch (e: Exception) { screen.failed(strings.t("mediaPlayerPage.offlineRetry"), strings.t("common.retry"), false) }
                val data = JSONObject().put("items", out.getJSONArray("cards")).put("layout", out.getJSONObject("layout"))
                out.optJSONObject("title")?.let { data.put("title", it) }
                out.optJSONObject("status")?.let { data.put("status", it) }
                lastData = data.toString()
                NativeChrome.cover(false); NativeChrome.refresh()
                plugin.showBrowseJson(lastData, 960.0, "6 10 16")
                android.util.Log.i("NativeBoot", "$kind cards=${out.optInt("count")}")
            } catch (e: Exception) {
                android.util.Log.w("NativeBoot", "$kind failed: ${e.message}")
            }
        }.start()
    }

    fun close() {
        if (!open) return
        open = false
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

    private fun header(context: Context, title: String, total: Int): JSONObject {
        val tw = 113.82 * title.length / 13.0 // title width is only used for placing tabs: ~8.75 units per character at 18.5
        val x0 = 67.5 + tw + 22.5
        val tabs = JSONArray()
        tabs.put(tab("library-tab-home", "Recommended", x0, 97.34, false))
        tabs.put(tab("library-tab-browse", "Browse", x0 + 100.84, 56.81, true))
        tabs.put(tab("library-tab-collections", "Collections", x0 + 161.15, 77.62, false))
        tabs.put(tab("library-tab-studios", "Studios", x0 + 242.27, 57.95, false))
        tabs.put(tab("library-options", "⋯", x0 + 303.71, 26.78, false))
        fun button(k: String, t: String, x: Double, w: Double, lx: Double, lw: Double, ix: Double, iy: Double, iw: Double, sw: Double, paths: List<String>) =
            JSONObject().put("k", k).put("t", t).put("a", false).put("x", x).put("y", 57.5).put("w", w).put("h", 27.5).put("c", -1).put("bg", 268435455)
                .put("s", 10).put("wt", 700).put("lx", lx).put("lw", lw).put("bc", 704643071).put("bw", 0.5)
                .put("sh", JSONArray().put(JSONObject().put("d", JSONArray(paths)).put("x", ix).put("y", iy).put("w", iw).put("h", iw).put("c", -1).put("sw", sw).put("vb", 24)))
        tabs.put(button("library-sort", "Title", 65.5, 57.77, 92.0, 20.27, 76.5, 66.0, 10.5, 2.5, listOf("m5 12 7-7 7 7", "M12 19V5")))
        tabs.put(button("library-filters", "Filters", 126.77, 66.37, 153.77, 28.37, 137.77, 65.75, 11.0, 2.25,
            listOf("M10 5H3", "M12 19H3", "M14 3v4", "M16 17v4", "M21 12h-9", "M21 19h-5", "M21 5h-7", "M8 10v4", "M8 12H3")))
        return JSONObject().put("vw", 960).put("follow", true).put("hidden", false).put("size", 11.5).put("weight", 700).put("sp", 0.02)
            .put("notes", JSONArray().put(JSONObject().put("t", String.format(java.util.Locale.US, "%,d titles", total)).put("x", 203.64).put("y", 63.75).put("w", 50.13).put("h", 15).put("s", 10).put("c", -2130706433)))
            .put("tabs", tabs).put("title", title).put("tx", 67.5).put("ty", 20).put("tw", tw).put("th", 20).put("ts", 18.5)
    }
}
