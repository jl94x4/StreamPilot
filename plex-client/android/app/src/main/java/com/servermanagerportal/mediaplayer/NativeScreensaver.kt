package com.servermanagerportal.mediaplayer

import android.app.Activity
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import com.servermanagerportal.mediaplayer.data.BrowseCards
import com.servermanagerportal.mediaplayer.data.AppPrefs
import com.servermanagerportal.mediaplayer.data.Js
import org.json.JSONArray
import org.json.JSONObject

/**
 * The TV screensaver with no web page: after the idle delay (Settings > Screensaver) on Home, or over a paused video, it cycles artwork
 * from the chosen source through [NativeScreensaverView], and any remote key dismisses it. The pool is Home's own titles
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

    /** The screensaver is a TV feature: a phone never idles into it. */
    private fun tv(a: Activity?): Boolean = a != null && (a.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_LEANBACK) ||
        (a.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_TYPE_MASK) == android.content.res.Configuration.UI_MODE_TYPE_TELEVISION)

    private val idle = Runnable { start() }
    private val playerIdle = Runnable { startOverPlayer() }
    /** The paused player the screensaver belongs to (the player is its own window, so it gets its own view). */
    private var host: Activity? = null
    private var stillPaused: () -> Boolean = { false }
    private var hostView: NativeScreensaverView? = null
    private var hostFocus: java.lang.ref.WeakReference<android.view.View>? = null
    private val next = Runnable { advance() }

    /** Home calls this with the pools it just built (continue, watchlist, every hub's titles by hub name). */
    fun setPools(p: Map<String, List<JSONObject>>) { pools = p; if (!tv(activity)) return; ui.post { warmSource(); ui.postDelayed({ try { warmFacts() } catch (_: Throwable) { } }, 20_000L) } }

    private fun settings(): JSONObject = try { com.servermanagerportal.mediaplayer.data.NativeSettings(AppPrefs(activity!!.applicationContext)).player() } catch (_: Exception) { JSONObject() }

    private fun delayMs(): Long = settings().optInt("screensaverDelayMin", 2) * 60_000L

    /** Every key press in MainActivity: wakes from the screensaver (and eats that key), or restarts the idle timer. */
    @JvmStatic fun onKey(a: Activity, e: KeyEvent): Boolean {
        activity = a
        if (!tv(a)) return false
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

    /** A command from the paired phone: wakes the screensaver (if up) and starts the idle timer again. */
    @JvmStatic fun wakeFromRemote() { ui.post { if (showing) stop(); rearm() } }

    @JvmStatic fun rearm() {
        ui.removeCallbacks(idle)
        if (!tv(activity)) return
        if (!showing) warmSource()
        if (activity == null) return
        ui.postDelayed(idle, Math.max(30_000L, delayMs()))
    }

    /** The player calls this on pause, on every key press while paused, and when its window gets focus back. */
    fun playerPaused(p: Activity, paused: () -> Boolean) {
        if (!tv(p)) return
        if (!paused()) { playerGone(p); return }
        if (showing) return
        if (activity == null) activity = p
        host = p
        stillPaused = paused
        warmSource()
        ui.removeCallbacks(playerIdle)
        ui.postDelayed(playerIdle, Math.max(30_000L, delayMs()))
    }

    /** Playing again, or the player is leaving: no screensaver over it. */
    fun playerGone(p: Activity) {
        if (host !== p) return
        ui.removeCallbacks(playerIdle)
        if (showing) stop()
        host = null
        stillPaused = { false }
    }

    /** Back arrives through the dispatcher, not as a key, on newer Android: true when it only woke the screensaver. */
    fun wake(p: Activity): Boolean {
        if (!showing || host !== p) return false
        stop()
        playerPaused(p, stillPaused)
        return true
    }

    /**
     * A key in the player. While the screensaver is up it only wakes it (so Back does not leave the film and OK does not
     * press a hidden button), except the play / pause keys, which also do their job.
     */
    fun playerKey(p: Activity, e: KeyEvent): Boolean {
        if (e.action == KeyEvent.ACTION_UP && swallowUp == e.keyCode) { swallowUp = 0; return true }
        if (showing && host === p) {
            // Back wakes on release, or through [wake]: newer Android reports it to the dispatcher after the key went down, and a
            // screensaver already gone by then would let that same press leave the film.
            if (e.keyCode == KeyEvent.KEYCODE_BACK || e.keyCode == KeyEvent.KEYCODE_ESCAPE) {
                if (e.action == KeyEvent.ACTION_UP) wake(p)
                return true
            }
            if (e.action != KeyEvent.ACTION_DOWN) return true
            stop()
            playerPaused(p, stillPaused)
            if (e.keyCode == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE || e.keyCode == KeyEvent.KEYCODE_MEDIA_PLAY || e.keyCode == KeyEvent.KEYCODE_MEDIA_PAUSE) return false
            swallowUp = e.keyCode
            return true
        }
        if (e.action == KeyEvent.ACTION_DOWN && host === p) playerPaused(p, stillPaused)
        return false
    }

    private fun startOverPlayer() {
        val p = host ?: return
        if (showing || p.isFinishing || !stillPaused()) return
        // a menu or dialog over the player holds window focus: wait for it to close
        if (!p.hasWindowFocus() || !begin()) ui.postDelayed(playerIdle, Math.max(30_000L, delayMs()))
    }

    private fun isClockLook() = settings().optString("screensaverStyle", "slideshow") == "clock"

    private fun homeVisible(): Boolean =
        !PlayerBridge.get().isPlayerForeground() && !NativeNavigator.active && !NativeBrowse.open && !NativeSettingsScreen.open

    /** What each picture source asks the libraries for (the web's /screensaver pools): sort, and whether only unwatched titles. */
    private val libraryQueries = mapOf(
        "recently_added" to "sort=addedAt:desc", "new_releases" to "sort=originallyAvailableAt:desc", "popular" to "sort=audienceRating:desc",
        "most_watched" to "sort=viewCount:desc", "unwatched" to "sort=audienceRating:desc&unwatched=1", "recommended" to "sort=audienceRating:desc&unwatched=1",
        "random" to "sort=random", "trending" to "sort=viewCount:desc", "trailers" to "sort=random")
    private val remote = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, List<JSONObject>>>()
    private val remoteAsked = java.util.Collections.synchronizedSet(HashSet<String>())

    /** Fetches the chosen source's pictures from the libraries in the background (kept 30 minutes), so the screensaver has them when it starts. */
    private fun warmSource() {
        val a = activity ?: return
        val source = settings().optString("screensaverSource", "continue_watching")
        val query = libraryQueries[source] ?: return
        val held = remote[source]
        if ((held != null && System.currentTimeMillis() - held.first < 30 * 60_000L) || !remoteAsked.add(source)) return
        Thread {
            try {
                val routes = NativeItemExtras.routes(a.applicationContext)
                val libs = routes.handle("/api/media-player/libraries", "GET", "", JSONObject(), setOf("all"))?.optJSONArray("libraries") ?: return@Thread
                val out = ArrayList<JSONObject>()
                val today = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())
                for (i in 0 until minOf(libs.length(), 8)) {
                    val lib = libs.optJSONObject(i) ?: continue
                    val type = lib.optString("type")
                    if (type != "movie" && type != "show") continue
                    val items = routes.handle("/api/media-player/libraries/" + java.net.URLEncoder.encode(lib.optString("key"), "UTF-8").replace("+", "%20"), "GET", "size=30&$query", JSONObject(), setOf("all"))?.optJSONArray("items") ?: continue
                    for (j in 0 until items.length()) {
                        val it = items.optJSONObject(j) ?: continue
                        // a new release has come out already: not a listed-ahead date
                        if (source == "new_releases" && it.optString("originallyAvailableAt").let { d -> d.isNotEmpty() && d > today }) continue
                        out.add(it)
                    }
                }
                if (out.isNotEmpty()) remote[source] = System.currentTimeMillis() to out
            } catch (ex: Throwable) { SpLog.swallowed(ex) }
            finally { remoteAsked.remove(source) }
        }.start()
    }

    private fun poolFor(source: String): List<JSONObject> {
        val p = pools
        val all = p["all"].orEmpty()
        val pick: List<JSONObject>? = when (source) {
            "continue_watching" -> p["continue"]
            "watchlist" -> p["watchlist"]
            "trending" -> match(p, "trend") ?: remote[source]?.second
            "recommended" -> match(p, "recommend|because") ?: remote[source]?.second
            else -> remote[source]?.second
        }
        // a chosen source with nothing yet (still loading, or none) shows whatever Home holds, not always Continue Watching
        val fallback = if (source == "continue_watching" || source == "watchlist") p["continue"] else null
        return (pick?.takeIf { it.isNotEmpty() } ?: fallback?.takeIf { it.isNotEmpty() } ?: all.takeIf { it.isNotEmpty() } ?: p["continue"].orEmpty())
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
        if (activity == null || showing) return
        if (!homeVisible() || !begin()) rearm()
    }

    /** Puts the first slide up; false when there is nothing to show yet. */
    private fun begin(): Boolean {
        val s = settings()
        val items = poolFor(s.optString("screensaverSource", "continue_watching"))
        warmSource()
        if (items.isEmpty()) return false
        deck = items.shuffled().distinctBy { Js.str(it.opt("grandparentRatingKey")).ifEmpty { Js.str(it.opt("ratingKey")) } }
        index = 0
        showing = true
        show(s)
        return true
    }

    private val factCache = java.util.concurrent.ConcurrentHashMap<String, List<String>>()
    /** Lines from the fan wiki's own Trivia sections: hand-written by fans, so they rank above anything derived. */
    private val triviaLines: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()
    /** MovieMistakes trivia (a small boost: it still has to read as surprising), famous quotes (always worth a slide) and OhMyFacts general film facts (only for a title with nothing of its own). */
    private val siteLines: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()
    private val quoteLines: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()
    private val generalLines: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()
    private val factAsked = java.util.Collections.synchronizedSet(HashSet<String>())

    private fun factKey(item: JSONObject): String {
        val movie = Js.str(item.opt("type")) == "movie"
        val title = (if (movie) Js.str(item.opt("title")) else Js.str(item.opt("grandparentTitle")).ifEmpty { Js.str(item.opt("showTitle")) }.ifEmpty { Js.str(item.opt("title")) }).trim()
        return (if (movie) "movie" else "tv") + "|" + title + "|" + (if (movie) Js.str(item.opt("year")).takeIf { it.length == 4 } ?: "" else "")
    }

    /** From Plex's own fields (always there). */
    /** Dates, running times, ratings, who made or aired it, how many seasons: nobody wants these as a "Did you know?". What is left is the stuff worth reading (budgets, where it was filmed, what it is based on, awards, behind-the-scenes lines from the article). */
    private val dullFact = Regex(
        "\\b(first aired|finished airing|still in production|usually runs|runs \\d+h|is filed under|out of 10|rating (on|from)|was produced by|comes from|originally made in|originally broadcast|aired on|ended in|ran for \\d+ season|was distributed by|was directed by|was created by|directed by|\\bstars\\b|is rated|plays .{1,40} in|guest stars|premiered|premiere[sd]? (on|in)|(was|were) released|released (on|in)|renewed|cancell?ed|(is|are|was) (an?|the) .{0,60}(television series|tv series|film|sitcom|miniseries|drama series|web series|documentary series)|(season|series) of \\d+ episodes|episodes? (were|was) (ordered|broadcast|aired)|is from )",
        RegexOption.IGNORE_CASE)

    /** How surprising a line reads: behind-the-scenes mishaps, improvisation, records, near-misses and big numbers score high; plain description scores nothing. */
    private val juicy = Regex("improvis|ad-lib|unscripted|banned|censor|controvers|lawsuit|sued|record|first ever|never before|almost|nearly|originally|initially|intended|cut from|deleted|real-life|true story|actually|secretly|cameo|uncredited|rejected|turned down|stunt|injur|accident|hospital|weeks|hand-drawn|practical effects|prosthetic|reportedly|nickname|coincidence|inspired by|shot in|filmed in|built|replaced|fired|walked out|feud|prank|real |lost money|flop|made back|times its budget|bomb|cult|oscar|emmy|bafta|world record|only (film|show|series|actor)", RegexOption.IGNORE_CASE)
    private val needsContext = Regex("^((he|she|it|they|his|her|its|their|this|these|those|however|also|additionally|then|later|subsequently|meanwhile|in addition|according|but|and|so|thus)\\b|in \\d{4},)", RegexOption.IGNORE_CASE)

    private fun factScore(f: String): Int {
        var s = juicy.findAll(f).map { it.value.lowercase() }.distinct().count() * 3
        if (Regex("\\$\\d|\\b\\d+(\\.\\d+)? (million|billion)").containsMatchIn(f)) s += 2
        if (Regex("\\d").containsMatchIn(f)) s += 1
        if (f.length > 210) s -= 2
        if (f in triviaLines || f in quoteLines) s += 6
        if (f in siteLines) s += 2
        if (Regex(" was only \\d+ when | years old when ").containsMatchIn(f)) s += 5
        return s
    }

    /** Looked-up facts are slow (several sites), so they are asked for well ahead of the slide: two at a time, and a title asked for once is not asked again. */
    private val factPool = java.util.concurrent.Executors.newFixedThreadPool(2) { r -> Thread(r, "sp-facts").also { it.isDaemon = true } }
    private val factRetry = java.util.concurrent.Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "sp-facts-retry").also { it.isDaemon = true } }

    @Volatile private var shownFact = ""
    @Volatile private var shownAt = 0L

    /** Titles whose lookup was cut short by a busy site: what came back is shown, and they are asked about again. */
    private val thinFacts: MutableSet<String> = java.util.Collections.synchronizedSet(HashSet<String>())

    private fun p0(k: String) = k.split("|").getOrElse(1) { k }

    private fun askFact(context: android.content.Context, it: JSONObject) {
        val k = factKey(it)
        if (k.split("|")[1].isNotEmpty() && (!factCache.containsKey(k) || k in thinFacts) && factAsked.add(k)) factPool.execute {
                val got = try {
                    val p = k.split("|")
                    val q = "mediaType=" + p[0] + "&mediaId=0&title=" + java.net.URLEncoder.encode(p[1], "UTF-8") + (if (p[2].isNotEmpty()) "&year=" + p[2] else "")
                    val r = NativeItemExtras.routes(context).handle("/api/discovery/fact", "GET", q, JSONObject(), setOf("all"))
                    val rows = (r?.optJSONArray("facts")?.let { arr -> (0 until arr.length()).map { i -> arr.optString(i) } } ?: emptyList()).filter { f -> f.isNotBlank() && f != "null" }.ifEmpty { listOfNotNull(Js.str(r?.opt("fact")).takeIf { f -> f.isNotEmpty() && f != "null" }) }
                    if (r?.optBoolean("partial") == true) thinFacts.add(k) else thinFacts.remove(k)
                    val fan = (r?.optJSONObject("sources")?.optInt("fandom", 0) ?: 0)
                    val src = r?.optJSONObject("sources")
                    val mistakes = src?.optInt("mistakes", 0) ?: 0; val quotes = src?.optInt("quotes", 0) ?: 0; val general = src?.optInt("general", 0) ?: 0
                    rows.take(fan).forEach { f -> triviaLines.add(f.trim()) }
                    rows.drop(fan).take(mistakes).forEach { f -> siteLines.add(f.trim()) }
                    rows.drop(fan + mistakes).take(quotes).forEach { f -> quoteLines.add(f.trim()) }
                    if (general > 0) rows.takeLast(general).forEach { f -> generalLines.add(f.trim()) }
                    android.util.Log.i("Facts", "${p0(k)}: ${rows.size} lines, sources=${src}, partial=${r?.optBoolean("partial")}")
                    rows.map { f -> f.trim() }.filter { f -> f.length in 40..230 }
                } catch (e: Throwable) { android.util.Log.w("Facts", "${p0(k)} failed: ${SpLog.msg(e as? Exception ?: Exception(e))}"); emptyList() }
                // an empty answer is usually a rate limit or a slow site: ask again in a minute and a half, not never
                if (got.isEmpty() || k in thinFacts) factRetry.schedule({ factAsked.remove(k) }, 90, java.util.concurrent.TimeUnit.SECONDS)
                if (got.isNotEmpty()) {
                factCache[k] = got
                // the slide on screen was drawn before this answer came and has no fact: draw it again with one (only early in the slide, never mid-read)
                ui.post { try { if (showing && shownFact.isEmpty() && deck.isNotEmpty() && factKey(deck[index % deck.size]) == k && android.os.SystemClock.uptimeMillis() - shownAt < 8_000L) show(settings()) } catch (_: Throwable) { } }
            }
            }
    }

    /** The titles the screensaver is likely to show are looked up in the background before it starts (Home idle), so the first slides already have a fact. */
    private fun warmFacts() {
        val a = activity ?: return
        val s = settings()
        if (!s.optBoolean("screensaverShowFacts", true)) return
        val c = a.applicationContext
        poolFor(s.optString("screensaverSource", "continue_watching")).shuffled().take(12).forEach { askFact(c, it) }
    }

    /** One "Did you know?" line for the slide: the extra facts (TMDB / Wikipedia, looked up in the background and kept) mixed with Plex's own. */
    private fun factFor(a: Activity, item: JSONObject, next: JSONObject, s: JSONObject): String {
        if (!s.optBoolean("screensaverShowFacts", true)) return ""
        askFact(a.applicationContext, item)
        for (i in 1..8) askFact(a.applicationContext, deck[(index + i) % deck.size]) // well ahead: a lookup takes longer than a slide
        // Plex's own lines (studio, year, rating) are all of the dull kind: no fact at all beats one nobody wants
        val all = factCache[factKey(item)].orEmpty()
        val never = Regex("\\b(runs \\d+h|usually runs|runs about \\d+ min)", RegexOption.IGNORE_CASE)
        val good = all.filter { !never.containsMatchIn(it) && it !in generalLines && !needsContext.containsMatchIn(it) && (it in triviaLines || it in siteLines || it in quoteLines || !dullFact.containsMatchIn(it)) }
        // the juiciest few, not just any: a line with something surprising in it beats a plain description
        val ranked = good.sortedByDescending { factScore(it) }
        val pick = ranked.take(maxOf(2, ranked.size / 5)).filter { factScore(it) >= 4 || ranked.size <= 3 }.randomOrNull()
            ?: ranked.take(3).randomOrNull() // nothing surprising, but still a real line about this title
        // nothing of the title's own: a general "did you know" about films beats an empty slide
        return pick ?: all.filter { it in generalLines }.randomOrNull().orEmpty()
    }

    /** The picture source shown above the clock ("Continue Watching", "Trending" ...), unless Settings > Screensaver > Show picture source is off. */
    private fun sourceLabel(a: Activity, s: JSONObject): String {
        if (!s.optBoolean("screensaverShowSource", true)) return ""
        val name = when (s.optString("screensaverSource", "continue_watching")) {
            "continue_watching" -> "ContinueWatching"; "watchlist" -> "Watchlist"; "recommended" -> "Recommended"; "trending" -> "Trending"
            "popular" -> "Popular"; "new_releases" -> "NewReleases"; "recently_added" -> "RecentlyAdded"; "most_watched" -> "MostWatched"
            "unwatched" -> "Unwatched"; "trailers" -> "Trailers"; else -> "Random"
        }
        return try { com.servermanagerportal.mediaplayer.data.Strings.forLocale(a.applicationContext, AppPrefs(a.applicationContext).get(com.servermanagerportal.mediaplayer.data.NativeUserData.dataPrefix() + "discoverUiLocale") ?: "en").t("mediaPlayerPage.screensaverSource$name") } catch (_: Exception) { "" }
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
            .put("nudge", if (s.optBoolean("screensaverShiftClock", false)) JSONObject().put("x", (-18..18).random()).put("y", (-12..12).random()) else JSONObject.NULL).put("fact", factFor(a, item, nextItem, s).also { shownFact = it; shownAt = android.os.SystemClock.uptimeMillis() }).put("canOpen", host == null && key.isNotEmpty()).put("trailer", host == null && key.startsWith("trailer:")).put("weather", weather ?: JSONObject.NULL)
        val p = host
        if (p == null) NativeHomePlugin.instance?.showScreensaverNative(a, o.toString()) else showOverPlayer(p, o)
        ui.removeCallbacks(next)
        ui.postDelayed(next, s.optInt("screensaverSlideSec", 14) * 1000L)
    }

    private fun showOverPlayer(p: Activity, o: JSONObject) {
        try {
            val view = hostView ?: NativeScreensaverView(p, NativeHomeImages(p.applicationContext)) { _ -> stop(); playerPaused(p, stillPaused) }.also {
                hostView = it
                hostFocus = java.lang.ref.WeakReference(p.currentFocus)
                p.findViewById<android.view.ViewGroup>(android.R.id.content).addView(it, android.view.ViewGroup.LayoutParams(-1, -1))
            }
            view.setData(o)
            view.bringToFront()
        } catch (t: Throwable) { SpLog.swallowed(t) }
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
        val view = hostView
        if (view != null) {
            hostView = null
            view.clear()
            (view.parent as? android.view.ViewGroup)?.removeView(view)
            hostFocus?.get()?.takeIf { it.isShown }?.requestFocus()
            hostFocus = null
        } else NativeHomePlugin.instance?.hideScreensaverNative()
        rearm()
    }
}
