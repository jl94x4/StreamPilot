package com.servermanagerportal.mediaplayer

import android.app.Activity
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import com.servermanagerportal.mediaplayer.data.BrowseCards
import com.servermanagerportal.mediaplayer.data.CapacitorPrefs
import com.servermanagerportal.mediaplayer.data.Js
import org.json.JSONArray
import org.json.JSONObject

/**
 * The TV screensaver with no web page: after the idle delay (Settings > Screensaver) on Home it cycles artwork from the chosen source
 * through [NativeScreensaverView] (via the plugin's setScreensaver), and any remote key dismisses it. The pool is Home's own titles
 * (Plex data only): Continue Watching, the Watchlist, or the Home row that matches the source.
 */
object NativeScreensaver {
    private val ui = Handler(Looper.getMainLooper())
    @Volatile private var pools: Map<String, List<JSONObject>> = emptyMap()
    @Volatile private var showing = false
    val isShowing: Boolean get() = showing
    @Volatile private var swallowUp = 0
    private var deck: List<JSONObject> = emptyList()
    private var index = 0
    private var gen = 0
    private var activity: Activity? = null

    private val idle = Runnable { start() }
    private val next = Runnable { advance() }

    /** Home calls this with the pools it just built (continue, watchlist, every hub's titles by hub name). */
    fun setPools(p: Map<String, List<JSONObject>>) { pools = p }

    private fun settings(): JSONObject = try { com.servermanagerportal.mediaplayer.data.NativeSettings(CapacitorPrefs(activity!!.applicationContext)).player() } catch (_: Exception) { JSONObject() }

    private fun delayMs(): Long = settings().optInt("screensaverDelayMin", 2) * 60_000L

    /** Every key press in MainActivity: wakes from the screensaver (and eats that key), or restarts the idle timer. */
    @JvmStatic fun onKey(a: Activity, e: KeyEvent): Boolean {
        activity = a
        if (showing) {
            if (e.action == KeyEvent.ACTION_DOWN) {
                val shown = deck.getOrNull(index % maxOf(1, deck.size))
                val key = shown?.let { Js.str(it.opt("ratingKey")) }.orEmpty()
                val opens = shown != null && key.isNotEmpty() && !isClockLook() &&
                    (e.keyCode == KeyEvent.KEYCODE_DPAD_UP || (key.startsWith("trailer:") && e.keyCode == KeyEvent.KEYCODE_DPAD_DOWN))
                stop(); swallowUp = e.keyCode
                // Up opens the title on screen (Down plays a trailer), like the web screensaver.
                // off the main thread: the title is loaded from the server (a network call on the UI thread kills the app)
                if (opens && shown != null) Thread { try { NativeNavigator.openFromScreen(a.applicationContext, key, Js.str(shown.opt("serverId")).ifEmpty { null }, key) } catch (t: Throwable) { android.util.Log.w("NativeNav", "open from screensaver failed: ${SpLog.msg(t)}") } }.start()
            }
            return true
        }
        if (e.action == KeyEvent.ACTION_UP && swallowUp == e.keyCode) { swallowUp = 0; return true }
        rearm()
        return false
    }

    @JvmStatic fun rearm() {
        ui.removeCallbacks(idle)
        if (activity == null) return
        ui.postDelayed(idle, Math.max(30_000L, delayMs()))
    }

    private fun isClockLook() = settings().optString("screensaverStyle", "slideshow") == "clock"

    private fun homeVisible(): Boolean =
        !PlayerBridge.get().isPlayerForeground() && !NativeNavigator.active && !NativeBrowse.open && !NativeSettingsScreen.open

    private fun poolFor(source: String): List<JSONObject> {
        val p = pools
        val all = p["all"].orEmpty()
        val pick: List<JSONObject>? = when (source) {
            "continue_watching" -> p["continue"]
            "watchlist" -> p["watchlist"]
            "trending" -> match(p, "trend")
            "popular" -> match(p, "popular|top")
            "new_releases" -> match(p, "new|release")
            "recently_added" -> match(p, "recent")
            "most_watched" -> match(p, "most")
            "unwatched" -> all.filter { !it.optBoolean("watched") }
            "recommended" -> match(p, "recommend|because")
            else -> all
        }
        return (pick?.takeIf { it.isNotEmpty() } ?: p["continue"]?.takeIf { it.isNotEmpty() } ?: all)
            .filter { art(it).isNotEmpty() }
    }

    private fun match(p: Map<String, List<JSONObject>>, re: String): List<JSONObject>? {
        val rx = Regex(re, RegexOption.IGNORE_CASE)
        return p.filterKeys { it.startsWith("hub:") && rx.containsMatchIn(it) }.values.flatten().takeIf { it.isNotEmpty() }
    }

    private fun art(item: JSONObject): String =
        NativeBoot.absoluteArt(item).ifEmpty { Js.str(item.opt("heroArt")) }.ifEmpty { Js.str(item.opt("thumb")) }.let { if (it == "null") "" else it }

    private fun url(item: JSONObject): String {
        val a = activity ?: return ""
        val src = art(item)
        if (src.isEmpty()) return ""
        return BrowseCards.absoluteUrl(com.servermanagerportal.mediaplayer.data.ItemImages.backdrop(src, NativeItemExtras.device(a.applicationContext, false)).orEmpty())
    }

    private fun start() {
        val a = activity ?: return
        val s = settings()
        if (!homeVisible()) { rearm(); return }
        val items = poolFor(s.optString("screensaverSource", "continue_watching"))
        if (items.isEmpty()) { rearm(); return }
        deck = items.shuffled().distinctBy { Js.str(it.opt("grandparentRatingKey")).ifEmpty { Js.str(it.opt("ratingKey")) } }
        index = 0
        showing = true
        show(s)
    }

    private val factCache = java.util.concurrent.ConcurrentHashMap<String, List<String>>()
    private val factAsked = java.util.Collections.synchronizedSet(HashSet<String>())

    private fun factKey(item: JSONObject): String {
        val movie = Js.str(item.opt("type")) == "movie"
        val title = (if (movie) Js.str(item.opt("title")) else Js.str(item.opt("grandparentTitle")).ifEmpty { Js.str(item.opt("showTitle")) }.ifEmpty { Js.str(item.opt("title")) }).trim()
        return (if (movie) "movie" else "tv") + "|" + title + "|" + (if (movie) Js.str(item.opt("year")).takeIf { it.length == 4 } ?: "" else "")
    }

    /** From Plex's own fields (always there). */
    private fun plexFacts(item: JSONObject): List<String> {
        val out = ArrayList<String>()
        val isShow = Js.str(item.opt("type")).let { it == "episode" || it == "show" || it == "season" }
        val name = (Js.str(item.opt("grandparentTitle")).ifEmpty { Js.str(item.opt("showTitle")) }.ifEmpty { Js.str(item.opt("title")) }).trim()
        fun f(k: String) = Js.str(item.opt(k)).trim().let { if (it == "null") "" else it }
        if (f("studio").isNotEmpty()) out.add(name + " is from " + f("studio") + ".")
        val dirs = Js.list(item.opt("directors")).map { Js.str(it) }.filter { it.isNotEmpty() && it != "null" }
        if (dirs.isNotEmpty()) out.add("Directed by " + dirs.take(2).joinToString(" and ") + ".")
        if (f("year").length == 4) out.add(name + (if (isShow) " first aired" else " was released") + " in " + f("year") + ".")
        if (f("contentRating").isNotEmpty()) out.add(name + " is rated " + f("contentRating") + ".")
        val aud = Js.number(item.opt("audienceRating"))
        if (aud.isFinite() && aud > 0) out.add("Audiences score " + name + " " + String.format(java.util.Locale.US, "%.1f", aud) + " out of 10.")
        return out
    }

    /** One "Did you know?" line for the slide: the extra facts (TMDB / Wikipedia, looked up in the background and kept) mixed with Plex's own. */
    private fun factFor(a: Activity, item: JSONObject, next: JSONObject, s: JSONObject): String {
        if (!s.optBoolean("screensaverShowFacts", true)) return ""
        for (it in listOf(item, next)) {
            val k = factKey(it)
            if (k.split("|")[1].isNotEmpty() && !factCache.containsKey(k) && factAsked.add(k)) Thread {
                factCache[k] = try {
                    val p = k.split("|")
                    val q = "mediaType=" + p[0] + "&mediaId=0&title=" + java.net.URLEncoder.encode(p[1], "UTF-8") + (if (p[2].isNotEmpty()) "&year=" + p[2] else "")
                    val r = NativeItemExtras.routes(a.applicationContext).handle("/api/discovery/fact", "GET", q, JSONObject(), setOf("all"))
                    val rows = Js.list(r?.opt("facts")).map { Js.str(it) }.ifEmpty { listOfNotNull(Js.str(r?.opt("fact")).takeIf { f -> f.isNotEmpty() && f != "null" }) }
                    rows.map { f -> f.trim() }.filter { f -> f.length in 40..230 }
                } catch (_: Throwable) { emptyList() }
            }.start()
        }
        val all = (factCache[factKey(item)].orEmpty() + plexFacts(item))
        return all.randomOrNull().orEmpty()
    }

    /** The picture source shown above the clock ("Continue Watching", "Trending" ...), unless Settings > Screensaver > Show picture source is off. */
    private fun sourceLabel(a: Activity, s: JSONObject): String {
        if (!s.optBoolean("screensaverShowSource", true)) return ""
        val name = when (s.optString("screensaverSource", "continue_watching")) {
            "continue_watching" -> "ContinueWatching"; "watchlist" -> "Watchlist"; "recommended" -> "Recommended"; "trending" -> "Trending"
            "popular" -> "Popular"; "new_releases" -> "NewReleases"; "recently_added" -> "RecentlyAdded"; "most_watched" -> "MostWatched"
            "unwatched" -> "Unwatched"; "trailers" -> "Trailers"; else -> "Random"
        }
        return try { com.servermanagerportal.mediaplayer.data.Strings.forLocale(a.applicationContext, CapacitorPrefs(a.applicationContext).get(com.servermanagerportal.mediaplayer.data.NativeUserData.dataPrefix() + "discoverUiLocale") ?: "en").t("mediaPlayerPage.screensaverSource$name") } catch (_: Exception) { "" }
    }

    private fun show(s: JSONObject) {
        val a = activity ?: return
        val item = deck[index % deck.size]
        val nextItem = deck[(index + 1) % deck.size]
        val title = Js.str(item.opt("grandparentTitle")).ifEmpty { Js.str(item.opt("showTitle")) }.ifEmpty { Js.str(item.opt("title")) }
        val look = s.optString("screensaverStyle", "slideshow")
        val info = s.optString("screensaverInfo", "title")
        val rawPos = s.optString("screensaverClockPos", "bottomLeft")
        val isClock = look == "clock"
        // Same corner rules as the web screensaver: the clock look keeps to four corners; gallery / spotlight move a bottom-left clock to the top right.
        val pos = if (isClock) (if (rawPos == "topLeft" || rawPos == "topRight" || rawPos == "bottomRight") rawPos else "bottomLeft")
            else if ((look == "gallery" || look == "spotlight") && rawPos == "bottomLeft") "topRight" else rawPos
        val key = Js.str(item.opt("ratingKey"))
        val weather = try { NativeScreensaverWeather.payload(a.applicationContext, s, pos, isClock) { ui.post { if (showing) show(settings()) } } } catch (_: Exception) { null }
        val o = JSONObject()
            .put("look", look).put("dim", s.optString("screensaverDim", "medium")).put("size", s.optString("screensaverClockSize", "medium"))
            .put("transition", if (NativeMotion.reduce) "instant" else s.optString("screensaverTransition", "fade"))
            .put("slideMs", s.optInt("screensaverSlideSec", 14) * 1000).put("gen", ++gen)
            .put("art", url(item)).put("nextArt", url(nextItem)).put("logo", ItemImagesLogo(item))
            .put("title", title).put("meta", "").put("summary", Js.str(item.opt("summary")).take(320).let { if (it == "null") "" else it })
            .put("details", info == "details" || look == "spotlight").put("showTitle", !isClock && look != "posters" && info != "clock")
            .put("posters", JSONArray(if (look == "posters") deck.map { BrowseCards.cardImage(it, false) }.filter { it.isNotEmpty() } else emptyList<String>())).put("rows", 3)
            .put("clockPos", pos).put("showClock", isClock || pos != "off").put("watermark", sourceLabel(a, s))
            .put("nudge", if (s.optBoolean("screensaverShiftClock", false)) JSONObject().put("x", (-18..18).random()).put("y", (-12..12).random()) else JSONObject.NULL).put("fact", factFor(a, item, nextItem, s)).put("canOpen", key.isNotEmpty()).put("trailer", key.startsWith("trailer:")).put("weather", weather ?: JSONObject.NULL)
        NativeHomePlugin.instance?.showScreensaverNative(a, o.toString())
        ui.removeCallbacks(next)
        ui.postDelayed(next, s.optInt("screensaverSlideSec", 14) * 1000L)
    }

    @Suppress("FunctionName")
    private fun ItemImagesLogo(item: JSONObject): String {
        val have = com.servermanagerportal.mediaplayer.data.ItemImages.logo(Js.str(item.opt("logo"))) ?: ""
        if (have.isEmpty()) fetchLogo(item)
        return have
    }

    private val logoTried = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    /** Home cards often carry no clear logo; ask the server for the title's own (the billboard does the same), then redraw if this slide is still up. */
    private fun fetchLogo(item: JSONObject) {
        val c = activity?.applicationContext ?: return
        val key = Js.str(item.opt("grandparentRatingKey")).ifEmpty { Js.str(item.opt("ratingKey")) }
        if (key.isEmpty() || !logoTried.add(key)) return
        val g = gen
        Thread {
            try {
                val q = Js.str(item.opt("serverId")).let { if (it.isNotEmpty()) "serverId=$it" else "" }
                val full = NativeItemExtras.routes(c).handle("/api/media-player/item/$key", "GET", q, JSONObject(), setOf("all"))?.optJSONObject("item") ?: return@Thread
                val logo = com.servermanagerportal.mediaplayer.data.ItemImages.logo(Js.str(full.opt("logo"))) ?: ""
                if (logo.isEmpty()) return@Thread
                item.put("logo", logo)
                ui.post { if (showing && g == gen && deck[index % deck.size] === item) show(settings()) }
            } catch (ex: Exception) { SpLog.swallowed(ex) }
        }.start()
    }

    private fun advance() {
        if (!showing) return
        index++
        show(settings())
    }

    private fun stop() {
        showing = false
        ui.removeCallbacks(next)
        NativeHomePlugin.instance?.hideScreensaverNative()
        rearm()
    }
}
