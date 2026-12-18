package com.servermanagerportal.mediaplayer

import android.app.Activity
import com.servermanagerportal.mediaplayer.data.ActivityPages
import com.servermanagerportal.mediaplayer.data.AppPrefs
import com.servermanagerportal.mediaplayer.data.HttpUrlTransport
import com.servermanagerportal.mediaplayer.data.Js
import com.servermanagerportal.mediaplayer.data.LibraryBrowse
import com.servermanagerportal.mediaplayer.data.MirroredPlexState
import com.servermanagerportal.mediaplayer.data.NativeSettings
import com.servermanagerportal.mediaplayer.data.PicksEngine
import com.servermanagerportal.mediaplayer.data.PlexClient
import com.servermanagerportal.mediaplayer.data.PlexServer
import com.servermanagerportal.mediaplayer.data.WatchInsights
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

/**
 * What to Watch (TV): a mood list, then a time list, then a grid of picks from the user's own libraries ranked by [PicksEngine]
 * (taste from Insights, the clock, the holiday on now). The grid is the collection grid, so titles open and return the same way.
 * The lists are the same panel the Home context menu uses, which scrolls. Each mood asks the server only a few small questions
 * (a genre, a sort, a title word) per library, never the whole library, and the answers are kept for 20 minutes.
 */
object NativePicks {
    @Volatile var open = false
        private set

    private const val CACHE_TTL = 20 * 60_000L
    private const val TASTE_TTL = 60 * 60_000L
    private var mode = ""
    private var holidayId = ""
    private var decade = 0
    private var maxMin = 0
    private var modeLabel = ""
    private var fType = "both"; private var fRating = 0; private var fAge = "any"; private var fEra = "any"; private var fGenre = ""; private var fSort = "best"
    private var more = false

    private val cache = HashMap<String, Pair<Long, List<JSONObject>>>()
    private val genreKeys = HashMap<String, List<Pair<String, String>>>()
    @Volatile private var taste: PicksEngine.Taste = PicksEngine.Taste.EMPTY
    @Volatile private var tasteAt = 0L
    @Volatile private var gen = 0
    private var shown: List<JSONObject> = emptyList()

    private fun settings(a: Activity): JSONObject = try { NativeSettings(AppPrefs(a.applicationContext)).player() } catch (_: Exception) { JSONObject() }

    // ---- the page: a heading, a row (or two) of mood chips, a row of length chips, a holiday / decade row when one is chosen, and the picks grid under them ----

    private val SHORT = mapOf("recent" to "More like lately", "doc" to "Documentary night", "throwback" to "Throwback")
    private val GENRE_LABEL = mapOf("scifi" to "Sci-Fi")
    private val TIME_SHORT = mapOf(0 to "Any length", 30 to "30 min", 45 to "45 min", 60 to "1 hour", 90 to "90 min", 120 to "2 hours", 180 to "3 hours", -1 to "Epic (2h+)")

    /** The landing page is a set of shelves (rows drawn by the Home rows view); the mood / length / filter grid is one press away. */
    @Volatile var shelvesUp = false
        private set
    private var shelvesJson = ""
    private var shelfPool: List<JSONObject> = emptyList()
    private var shelfPoolAt = 0L
    private var view = "shelves"

    fun open(activity: Activity) {
        open = true
        mode = "foryou"; holidayId = ""; decade = 1990; maxMin = 0; modeLabel = "For you"; shown = emptyList()
        resetFilters(); more = false
        showShelves(activity)
    }

    fun close() { open = false; shelvesUp = false; view = "shelves"; gen++ }

    /** A title page was left: the shelves come back as they were. */
    fun resume() {
        val a = NativeHomePlugin.instance?.activity ?: return
        if (shelvesJson.isEmpty()) { showShelves(a); return }
        NativeHomePlugin.instance?.showRowsJson(shelvesJson, false)
    }

    private val SHELF_QUERIES = listOf(
        Q(extra = UNW, size = 150), Q(extra = "unwatched=1&sort=addedAt:desc", size = 80), Q(extra = "unwatched=1&sort=addedAt:asc", size = 100), Q(extra = "sort=lastViewedAt:desc", size = 150))

    private fun showShelves(a: Activity) {
        view = "shelves"; shelvesUp = false
        val my = ++gen
        if (shelvesJson.isEmpty() || System.currentTimeMillis() - shelfPoolAt > CACHE_TTL) AppToast.show(a, "Finding picks for tonight...", false)
        Thread {
            try {
                ensureTaste(a)
                val pool = if (shelfPool.isNotEmpty() && System.currentTimeMillis() - shelfPoolAt < CACHE_TTL) shelfPool else gatherQueries(a, SHELF_QUERIES, my, "both").also { if (it.isNotEmpty()) { shelfPool = it; shelfPoolAt = System.currentTimeMillis() } }
                if (my != gen) return@Thread
                val now = System.currentTimeMillis()
                val history = pool.filter { it.opt("watched") == true || Js.number(it.opt("viewCount")) > 0 || Js.number(it.opt("viewedLeafCount")) > 0 || Js.number(it.opt("viewOffsetMs")) > 0 }
                val shelves = com.servermanagerportal.mediaplayer.data.PicksShelves.build(pool, history, taste, LocalDate.now(), java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY), now)
                android.util.Log.i("NativeBoot", "picks shelves pool=${pool.size} shelves=${shelves.joinToString { it.id + ":" + it.items.size }}")
                val hubs = JSONArray()
                shelves.forEach { s -> hubs.put(JSONObject().put("identifier", "pk." + s.id).put("title", s.title).put("items", JSONArray(s.items))) }
                val built = JSONObject(NativeBoot.homeRows(a.applicationContext, JSONObject().put("hubs", hubs).put("libraries", JSONArray()).put("continueWatching", JSONArray()), true))
                val rows = JSONArray()
                rows.put(toolsRow())
                val src = built.optJSONArray("rows") ?: JSONArray()
                for (i in 0 until src.length()) rows.put(src.get(i))
                shelvesJson = built.put("rows", rows).toString()
                a.runOnUiThread {
                    if (my != gen || !open) return@runOnUiThread
                    NativeBrowse.close()
                    NativeHomePlugin.instance?.showLibHeaderJson(JSONObject().put("vw", 960).put("hidden", true).toString())
                    NativeHomePlugin.instance?.showRowsJson(shelvesJson, false)
                    shelvesUp = true
                    shelves.firstOrNull()?.items?.firstOrNull()?.let { NativeHero.firstKey = Js.str(it.opt("ratingKey")); android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ if (shelvesUp) NativeHero.showFirst() }, 600) }
                }
            } catch (e: Exception) {
                android.util.Log.w("NativeBoot", "picks shelves failed: ${SpLog.msg(e)}")
                a.runOnUiThread { if (my == gen && open) AppToast.show(a, "Could not read your libraries.", false) }
            }
        }.start()
    }

    /** Eight picks that differ in genre, as a bracket; the winner's title page opens. */
    /** The press came from a shelf card: the page below is a different one now, so focus goes to its mood chip rather than staying in (or falling back to) the side menu. */
    private fun focusChip(id: String) {
        val h = android.os.Handler(android.os.Looper.getMainLooper())
        for (delay in longArrayOf(250, 900)) h.postDelayed({ if (open && view == "grid") NativeHomePlugin.instance?.focusHeaderNative("lh~pk-m-$id") }, delay)
    }

    private fun startDuel(a: Activity) {
        val pool = shelfPool
        if (pool.size < 8) { AppToast.show(a, "Still reading your libraries...", false); return }
        Thread {
            val ranked = PicksEngine.rank(pool, taste, LocalDate.now(), java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY), PicksEngine.Options("foryou"), limit = 60)
            val picks = com.servermanagerportal.mediaplayer.data.PicksShelves.contenders(ranked, 8, System.currentTimeMillis())
            val captions = com.servermanagerportal.mediaplayer.data.BrowseCards.Captions(sub = { "" }, note = { "" })
            val cards = com.servermanagerportal.mediaplayer.data.BrowseCards.cards(picks, false, captions)
            for (i in 0 until cards.length()) {
                val c = cards.getJSONObject(i); val it = picks[i]
                c.put("title", Js.str(it.opt("title")))
                c.put("sub", listOf(Js.str(it.opt("year")), PicksEngine.runtimeLabel(it), names(it)).filter { s -> s.isNotEmpty() }.joinToString(" · "))
                c.put("serverId", Js.str(it.opt("serverId")))
            }
            a.runOnUiThread {
                NativeDuelView.open(a, cards) { w ->
                    Thread { try { NativeNavigator.open(a.applicationContext, w.optString("key"), w.optString("serverId").ifEmpty { null }) } catch (e: Exception) { android.util.Log.w("NativeBoot", "duel open failed: ${SpLog.msg(e)}") } }.start()
                }
            }
        }.start()
    }

    private fun names(item: JSONObject): String = item.optJSONArray("genres")?.let { g -> (0 until Math.min(2, g.length())).joinToString(", ") { g.optString(it) } }.orEmpty()

    /** The first shelf: ways in that are not a title (the mood and filter grid, the duel). */
    private fun toolsRow(): JSONObject {
        fun card(key: String, label: String) = JSONObject().put("key", key).put("img", "").put("backdrop", JSONObject.NULL).put("viewMore", true).put("label", label)
        return JSONObject().put("id", "pk.tools").put("title", "Quick picks").put("aspect", "16/9").put("captions", false).put("round", false)
            .put("items", JSONArray().put(card("pk~duel", "Duel: pick between two")).put(card("pk~mood", "Pick by mood, length or filters")).also { a ->
                listOf("laugh" to "Make me laugh", "feelgood" to "Feel-good", "date" to "Date night", "family" to "Family night", "scary" to "Scary night",
                    "mind" to "Mind-benders", "doc" to "Documentary night", "gems" to "Hidden gems", "comfort" to "Comfort rewatch", "throwback" to "Throwback")
                    .forEach { (id, label) -> a.put(card("pk~m~$id", label)) } })
    }

    private fun resetFilters() { fType = "both"; fRating = 0; fAge = "any"; fEra = "any"; fGenre = ""; fSort = "best" }
    private fun activeFilters() = listOf(fType != "both", fRating > 0, fAge != "any", fEra != "any", fGenre.isNotEmpty(), fSort != "best").count { it }

    private fun chipWidth(a: Activity, text: String): Double {
        val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        p.typeface = NativeHomeView.font(a, 700); p.textSize = 10.5f
        return p.measureText(text).toDouble() + 20.0
    }

    /** Chips flowed left to right and wrapped at the screen edge; returns the y under the last row. */
    private fun flow(a: Activity, tabs: JSONArray, chips: List<Triple<String, String, Boolean>>, y0: Double, label: String = "", notes: JSONArray? = null): Double {
        val x0 = if (label.isEmpty()) 67.5 else 67.5 + 82.0
        if (label.isNotEmpty()) notes?.put(JSONObject().put("t", label.uppercase()).put("x", 67.5).put("y", y0).put("w", 76).put("h", 22).put("s", 8.5).put("c", 0x99FFFFFF.toInt()))
        var x = x0; var y = y0
        for ((k, t, on) in chips) {
            val w = chipWidth(a, t)
            if (x + w > 914.0 && x > x0) { x = x0; y += 28.0 }
            tabs.put(JSONObject().put("k", k).put("t", t).put("a", on).put("x", x).put("y", y).put("w", w).put("h", 22).put("s", 10.5).put("wt", 700)
                .put("c", if (on) 0xFF0B0F19.toInt() else 0xE6FFFFFF.toInt()).put("bg", if (on) NativeTheme.accent else 0x1FFFFFFF))
            x += w + 6.0
        }
        return y + 22.0
    }

    private fun season(a: Activity) = if (settings(a).optBoolean("picksHolidays", true)) PicksEngine.season(LocalDate.now()) else null

    /** Draws the page for the current choices; `items` is the grid (the previous picks stay up while new ones are looked up). */
    private fun refresh(a: Activity, items: List<JSONObject> = shown, busy: Boolean = true, focusKey: String? = null) {
        val tabs = JSONArray()
        var y = flow(a, tabs, PicksEngine.modes.map { m -> Triple("pk-m-" + m.id, SHORT[m.id] ?: m.label, mode == m.id) } +
            listOf(Triple("pk-m-holiday", "Holidays and seasons", mode == "holiday")), 50.0) + 12.0
        val notes = JSONArray()
        val nAct = activeFilters()
        y = flow(a, tabs, PicksEngine.times.map { t -> Triple("pk-t-" + t.first, TIME_SHORT[t.first] ?: t.second, maxMin == t.first) } +
            listOf(Triple("pk-more", if (more) "Fewer filters" else if (nAct > 0) "More filters ($nAct)" else "More filters", false)), y) + 12.0
        if (more) {
            y = flow(a, tabs, listOf("both" to "Movies and shows", "movie" to "Movies", "show" to "Shows").map { Triple("pk-f-type-" + it.first, it.second, fType == it.first) }, y, "Show", notes) + 10.0
            y = flow(a, tabs, listOf(0 to "Any rating", 7 to "7+", 8 to "8+").map { Triple("pk-f-rate-" + it.first, it.second, fRating == it.first) }, y, "Rated", notes) + 10.0
            y = flow(a, tabs, listOf("any" to "Any age", "family" to "Family", "teen" to "Up to teens", "adult" to "Adults").map { Triple("pk-f-age-" + it.first, it.second, fAge == it.first) }, y, "Age", notes) + 10.0
            y = flow(a, tabs, listOf("any" to "Any year", "recent3" to "Last 3 years", "recent10" to "Last 10 years", "classic" to "Before 2000").map { Triple("pk-f-era-" + it.first, it.second, fEra == it.first) }, y, "Released", notes) + 10.0
            y = flow(a, tabs, listOf(Triple("pk-f-genre-", "Any genre", fGenre.isEmpty())) + PicksEngine.genreWords.keys.map { Triple("pk-f-genre-$it", GENRE_LABEL[it] ?: it.replaceFirstChar { c -> c.uppercase() }, fGenre == it) }, y, "Genre", notes) + 10.0
            y = flow(a, tabs, listOf("best" to "Best match", "rating" to "Top rated", "added" to "Recently added", "short" to "Shortest first").map { Triple("pk-f-sort-" + it.first, it.second, fSort == it.first) } +
                (if (nAct > 0) listOf(Triple("pk-f-reset", "Reset filters", false)) else emptyList()), y, "Order", notes) + 12.0
        }
        if (mode == "holiday") {
            val now = season(a)
            val list = PicksEngine.holidays.sortedBy { if (now?.holiday?.id == it.id) 0 else 1 }
            y = flow(a, tabs, list.map { h -> Triple("pk-h-" + h.id, h.label + (if (now?.holiday?.id == h.id) " · " + dayLabel(now.daysAway).lowercase() else ""), holidayId == h.id) }, y) + 12.0
        } else if (mode == "throwback") {
            y = flow(a, tabs, (2020 downTo 1950 step 10).map { d -> Triple("pk-d-$d", "The ${d}s", decade == d) }, y) + 12.0
        }
        val header = JSONObject().put("vw", 960).put("follow", true).put("hidden", false).put("size", 10.5).put("weight", 700).put("sp", 0.0)
            .put("notes", notes).put("tabs", tabs).put("title", "")
        val label = if (busy) "Finding picks..." else modeLabel + timeWords()
        NativeBrowse.openItems(a, items, label, "What to Watch", header.toString(), y + 4.0, focusKey)
    }

    private fun dayLabel(away: Int) = if (away <= 0) "On now" else if (away == 1) "Tomorrow" else "In $away days"

    fun handle(event: String, rowId: String, key: String): Boolean {
        if (!open) return false
        val a = NativeHomePlugin.instance?.activity ?: return false
        when {
            event == "browseHandoff" && rowId == "up" -> { NativeHomePlugin.instance?.focusHeaderNative("lh~pk-m-$mode"); return true }
            event == "railHandoff" && rowId == "down" && key.startsWith("lh~") -> { NativeHomePlugin.instance?.focusBrowseKey(NativeBrowse.lastCard); return true }
            event == "railHandoff" && rowId == "left" && key.startsWith("lh~") -> { NativeChrome.openMenu(); return true }
            event == "open" && key.startsWith("pk~") -> {
                when (key) {
                    "pk~mood" -> { view = "grid"; shelvesUp = false; refresh(a); run(a, null); focusChip("foryou") }
                    "pk~duel" -> startDuel(a)
                    else -> if (key.startsWith("pk~m~")) {
                        val id = key.removePrefix("pk~m~"); mode = id; holidayId = ""; maxMin = 0; resetFilters(); more = false
                        modeLabel = PicksEngine.modes.firstOrNull { it.id == id }?.label.orEmpty()
                        view = "grid"; shelvesUp = false; refresh(a); run(a, null); focusChip(id)
                    }
                }
                return true
            }
            event == "back" -> { if (view == "grid") showShelves(a) else home(); return true }
            event == "railOpen" && key.startsWith("lh~pk-") -> {
                val k = key.removePrefix("lh~")
                when {
                    k.startsWith("pk-m-") -> {
                        val id = k.removePrefix("pk-m-"); mode = id
                        modeLabel = if (id == "holiday") "Holidays" else PicksEngine.modes.firstOrNull { it.id == id }?.label.orEmpty()
                        if (id == "holiday") { holidayId = season(a)?.holiday?.id ?: "christmas"; modeLabel = PicksEngine.holiday(holidayId)?.label.orEmpty() + " picks" } else holidayId = ""
                    }
                    k.startsWith("pk-t-") -> maxMin = k.removePrefix("pk-t-").toIntOrNull() ?: 0
                    k == "pk-more" -> { more = !more; refresh(a, focusKey = key, busy = false); return true }
                    k == "pk-f-reset" -> resetFilters()
                    k.startsWith("pk-f-type-") -> fType = k.removePrefix("pk-f-type-")
                    k.startsWith("pk-f-rate-") -> fRating = k.removePrefix("pk-f-rate-").toIntOrNull() ?: 0
                    k.startsWith("pk-f-age-") -> fAge = k.removePrefix("pk-f-age-")
                    k.startsWith("pk-f-era-") -> fEra = k.removePrefix("pk-f-era-")
                    k.startsWith("pk-f-genre-") -> fGenre = k.removePrefix("pk-f-genre-")
                    k.startsWith("pk-f-sort-") -> fSort = k.removePrefix("pk-f-sort-")
                    k.startsWith("pk-h-") -> { holidayId = k.removePrefix("pk-h-"); modeLabel = PicksEngine.holiday(holidayId)?.label.orEmpty() + " picks" }
                    k.startsWith("pk-d-") -> { decade = k.removePrefix("pk-d-").toIntOrNull() ?: 1990; modeLabel = "The ${decade}s" }
                }
                refresh(a, focusKey = key)
                run(a, key)
                return true
            }
        }
        return false
    }

    private fun home() {
        close()
        NativeBrowse.close()
        NativeHomePlugin.instance?.restoreHome()
        NativeChrome.setActive("Home")
    }

    private fun timeWords(): String = when {
        maxMin == 0 -> ""
        maxMin < 0 -> " · over 2 hours"
        else -> " · " + PicksEngine.times.firstOrNull { it.first == maxMin }?.second?.replaceFirstChar { it.lowercase() }
    }

    /** One small server question: a few genres (resolved to each library's own ids), a sort, maybe a title word. Never a whole library. */
    private class Q(val genres: List<String> = emptyList(), val extra: String = "", val size: Int = 100, val types: String = "both", val title: String = "")

    private val GENRE_WORDS = PicksEngine.genreWords
    private const val UNW = "unwatched=1&sort=audienceRating:desc"

    private fun plan(m: String, hid: String, dec: Int, season: PicksEngine.Season?, genre: String): List<Q> {
        val chosen = if (genre.isEmpty()) emptyList() else if (m == "finish" || m == "comfort") listOf(Q(genres = listOf(genre), extra = "sort=lastViewedAt:desc", size = 120))
            else listOf(Q(genres = listOf(genre), extra = UNW, size = 100), Q(genres = listOf(genre), extra = "unwatched=1&sort=addedAt:desc", size = 60))
        return chosen + planMood(m, hid, dec, season)
    }

    private fun planMood(m: String, hid: String, dec: Int, season: PicksEngine.Season?): List<Q> {
        fun g(vararg names: String, size: Int = 80) = names.map { Q(genres = listOf(it), extra = UNW, size = size) }
        return when (m) {
            "foryou", "recent" -> {
                val src = (if (m == "recent" && taste.recentGenres.isNotEmpty()) taste.recentGenres else taste.genres).entries.sortedByDescending { it.value }.map { it.key }
                val mine = src.mapNotNull { name -> GENRE_WORDS.entries.firstOrNull { e -> e.value.any { name.contains(it) } }?.key }.distinct().take(3)
                val out = ArrayList<Q>()
                mine.forEach { out.addAll(g(it, size = 70)) }
                out.add(Q(extra = "unwatched=1&sort=addedAt:desc", size = 60))
                if (mine.isEmpty()) out.add(Q(extra = UNW, size = 120))
                if (season != null) out.addAll(holidayPlan(season.holiday))
                out
            }
            "new" -> listOf(Q(extra = "unwatched=1&sort=addedAt:desc", size = 120))
            "finish" -> listOf(Q(extra = "sort=lastViewedAt:desc", size = 150))
            "comfort" -> listOf(Q(extra = "sort=lastViewedAt:desc", size = 200), Q(extra = "sort=viewCount:desc", size = 100))
            "gems" -> listOf(Q(extra = UNW, size = 150))
            "movie" -> listOf(Q(extra = UNW, size = 120, types = "movie"), Q(extra = "unwatched=1&sort=addedAt:desc", size = 50, types = "movie"))
            "binge" -> listOf(Q(extra = UNW, size = 120, types = "show"))
            "date" -> g("romance", "comedy", "drama", size = 70)
            "family" -> g("family", "animation", size = 90)
            "laugh" -> g("comedy", size = 150)
            "feelgood" -> g("comedy", "family", "romance", "music", size = 60)
            "scary" -> g("horror", size = 100) + g("thriller", size = 70)
            "mind" -> g("scifi", "mystery", "thriller", size = 70)
            "doc" -> g("documentary", size = 150)
            "throwback" -> listOf(Q(extra = "decade=$dec&sort=audienceRating:desc", size = 150))
            "holiday" -> PicksEngine.holiday(hid)?.let { holidayPlan(it) } ?: emptyList()
            else -> emptyList()
        }
    }

    /** A holiday's own words as title searches (a few, each small), plus its genre when it has one (Halloween: horror). */
    private fun holidayPlan(h: PicksEngine.Holiday): List<Q> {
        val out = ArrayList<Q>()
        h.words.filter { it.length >= 3 }.take(14).forEach { out.add(Q(title = it, size = 40)) }
        h.genres.forEach { gn -> GENRE_WORDS.entries.firstOrNull { e -> e.value.any { gn.contains(it) } }?.key?.let { out.add(Q(genres = listOf(it), extra = UNW, size = 60)) } }
        return out
    }

    private fun enc(s: String) = java.net.URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    private fun run(a: Activity, focusKey: String?) {
        val my = ++gen
        val m = mode; val hid = holidayId; val dec = decade; val mins = maxMin
        val ft = fType; val fr = fRating.toDouble(); val fa = fAge; val fe = fEra; val fg = fGenre; val fs = fSort
        val on = settings(a).optBoolean("picksHolidays", true)
        val season = if (on) PicksEngine.season(LocalDate.now()) else null
        Thread {
            try {
                ensureTaste(a)
                val pool = gather(a, m, hid, dec, season, my, fg, ft)
                if (my != gen) return@Thread
                val picks = PicksEngine.rank(pool, taste, LocalDate.now(), java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY),
                    PicksEngine.Options(m, mins, types = ft, decade = dec, holiday = hid, holidaysOn = on, minRating = fr, age = fa, era = fe, genre = fg, sort = fs))
                android.util.Log.i("NativeBoot", "picks mode=$m pool=${pool.size} picks=${picks.size}")
                val items = picks.map { JSONObject(it.item.toString()).put("picksWhy", it.why) }
                a.runOnUiThread {
                    if (my != gen || !open) return@runOnUiThread
                    shown = items
                    refresh(a, items, busy = false, focusKey = focusKey)
                }
            } catch (e: Exception) {
                android.util.Log.w("NativeBoot", "picks failed: ${SpLog.msg(e)}")
                a.runOnUiThread { if (my == gen && open) { AppToast.show(a, "Could not read your libraries.", false); refresh(a, shown, busy = false, focusKey = focusKey) } }
            }
        }.start()
    }

    private fun ensureTaste(a: Activity) {
        if (System.currentTimeMillis() - tasteAt < TASTE_TTL) return
        val prefs = AppPrefs(a.applicationContext); val state = MirroredPlexState(prefs); val transport = HttpUrlTransport()
        taste = try {
            val pages = ActivityPages(PlexClient(state, transport), state, transport, accountToken = { state.sessionToken().ifEmpty { state.ownerToken() } })
            val hist = Js.list(pages.insights(true).opt("items"))
            if (hist.isEmpty()) PicksEngine.Taste.EMPTY else PicksEngine.Taste.from(WatchInsights.build(hist))
        } catch (e: Exception) { android.util.Log.w("NativeBoot", "picks taste: ${SpLog.msg(e)}"); PicksEngine.Taste.EMPTY }
        tasteAt = System.currentTimeMillis()
    }

    private fun genreIds(client: PlexClient, server: PlexServer, libKey: String, section: String): List<Pair<String, String>> =
        synchronized(genreKeys) { genreKeys[libKey] } ?: try {
            val data = client.pms("/library/sections/$section/genre", server, 12000)
            val dirs = PlexClient.containerOf(data).optJSONArray("Directory") ?: JSONArray()
            (0 until dirs.length()).map { dirs.getJSONObject(it) }.map { it.optString("title").lowercase() to it.optString("key") }.filter { it.second.isNotEmpty() }
                .also { synchronized(genreKeys) { genreKeys[libKey] = it } }
        } catch (e: Exception) { emptyList() }

    /** The candidates for one mood: the plan's few small queries against each movie / show library, kept 20 minutes. */
    private fun gather(a: Activity, m: String, hid: String, dec: Int, season: PicksEngine.Season?, my: Int, genre: String, type: String): List<JSONObject> {
        return gatherQueries(a, plan(m, hid, dec, season, genre), my, type)
    }

    private fun gatherQueries(a: Activity, queries: List<Q>, my: Int, type: String): List<JSONObject> {
        val state = MirroredPlexState(AppPrefs(a.applicationContext)); val client = PlexClient(state, HttpUrlTransport()); val browse = LibraryBrowse(client, state)
        val seen = HashSet<String>(); val all = ArrayList<JSONObject>()
        for (lib in NativeChrome.phoneLibs()) {
            if (my != gen) break
            if (lib.type != "movie" && lib.type != "show") continue
            if (type != "both" && lib.type != type) continue
            val (server, section) = browse.splitKey(lib.key)
            if (server == null) continue
            val mapper = com.servermanagerportal.mediaplayer.data.PlexItemMapper(server)
            for (q in queries) {
                if (my != gen) break
                if (q.types != "both" && q.types != lib.type) continue
                var path = "/library/sections/$section/all?type=${if (lib.type == "show") "2" else "1"}"
                if (q.extra.isNotEmpty()) path += "&" + q.extra
                if (q.genres.isNotEmpty()) {
                    val have = genreIds(client, server, lib.key, section)
                    val keys = q.genres.flatMap { gn -> val words = GENRE_WORDS[gn] ?: listOf(gn); have.filter { (title, _) -> words.any { title.contains(it) } }.map { it.second } }.distinct()
                    if (keys.isEmpty()) continue
                    path += "&genre=" + keys.joinToString(",")
                }
                if (q.title.isNotEmpty()) path += "&title=" + enc(q.title)
                path += "&X-Plex-Container-Start=0&X-Plex-Container-Size=${q.size}"
                val hit = synchronized(cache) { cache[server.id + path]?.takeIf { System.currentTimeMillis() - it.first < CACHE_TTL }?.second }
                val items = hit ?: try {
                    val t0 = System.currentTimeMillis()
                    val arr = mapper.mapList(client.pms(path, server, 25000))
                    val got = (0 until arr.length()).map { PicksEngine.slim(arr.getJSONObject(it)) }
                    android.util.Log.i("NativeBoot", "picks ${lib.title} ${q.extra.ifEmpty { q.title }} g=${q.genres} -> ${got.size} in ${System.currentTimeMillis() - t0}ms")
                    synchronized(cache) { cache[server.id + path] = System.currentTimeMillis() to got }
                    got
                } catch (e: Exception) { android.util.Log.w("NativeBoot", "picks ${lib.title}: ${SpLog.msg(e)}"); continue }
                for (it in items) { val k = Js.str(it.opt("ratingKey")); if (k.isNotEmpty() && seen.add(k)) all.add(it) }
                Thread.sleep(60)
            }
        }
        return all
    }
}
