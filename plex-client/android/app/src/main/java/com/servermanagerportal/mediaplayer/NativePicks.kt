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
    private var stage = "mode"
    private var ids: List<String> = emptyList()
    private var mode = ""
    private var holidayId = ""
    private var decade = 0
    private var maxMin = 0
    private var modeLabel = ""

    private val cache = HashMap<String, Pair<Long, List<JSONObject>>>()
    private val genreKeys = HashMap<String, List<Pair<String, String>>>()
    @Volatile private var taste: PicksEngine.Taste = PicksEngine.Taste.EMPTY
    @Volatile private var tasteAt = 0L
    @Volatile private var loading = false
    @Volatile private var cancelled = false

    private fun settings(a: Activity): JSONObject = try { NativeSettings(AppPrefs(a.applicationContext)).player() } catch (_: Exception) { JSONObject() }

    fun open(activity: Activity) {
        open = true
        showModes(activity)
    }

    fun close() { open = false; stage = "mode"; ids = emptyList() }

    private fun row(label: String, value: String = "", chev: Boolean = false) =
        JSONObject().put("k", "row").put("label", label).put("val", value).put("chev", chev).put("dis", false).put("sub", false).put("cur", false)

    private fun show(title: String, rows: List<Pair<String, JSONObject>>) {
        ids = rows.map { it.first }
        val items = JSONArray(); rows.forEach { items.put(it.second) }
        NativeNavigator.holdFocusGuard(5000)
        NativeHomePlugin.instance?.showMenuJson(JSONObject().put("title", title).put("items", items).toString())
    }

    private fun dayLabel(away: Int) = if (away <= 0) "On now" else if (away == 1) "Tomorrow" else "In $away days"

    private fun showModes(a: Activity) {
        stage = "mode"
        val rows = ArrayList<Pair<String, JSONObject>>()
        val season = if (settings(a).optBoolean("picksHolidays", true)) PicksEngine.season(LocalDate.now()) else null
        if (season != null) rows.add("holiday:${season.holiday.id}" to row("${season.holiday.label} picks", dayLabel(season.daysAway)))
        for (m in PicksEngine.modes) rows.add(m.id to row(m.label, m.hint, m.id == "throwback"))
        rows.add("holidays" to row("Holidays and seasons", "", true))
        show("What to Watch", rows)
    }

    private fun showHolidays() {
        stage = "holidays"
        val season = PicksEngine.season(LocalDate.now())
        val list = PicksEngine.holidays.sortedBy { if (season?.holiday?.id == it.id) 0 else 1 }
        show("Holidays and seasons", list.map { h -> "holiday:${h.id}" to row(h.label, if (season?.holiday?.id == h.id) dayLabel(season.daysAway) else "") })
    }

    private fun showDecades() {
        stage = "decade"
        show("Throwback decade", (2020 downTo 1950 step 10).map { "decade:$it" to row("The ${it}s") })
    }

    private fun showTimes() {
        stage = "time"
        show("How long have you got?", PicksEngine.times.map { "time:${it.first}" to row(it.second) })
    }

    private fun showLoading(text: String) {
        stage = "loading"; ids = listOf("")
        NativeNavigator.holdFocusGuard(8000)
        NativeHomePlugin.instance?.showMenuJson(JSONObject().put("title", "What to Watch").put("items", JSONArray().put(row(text).put("dis", true))).toString())
    }

    private fun home() {
        NativeHomePlugin.instance?.showMenuJson(null)
        close()
        NativeChrome.setActive("Home")
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ NativeHomePlugin.instance?.focusRowsNative() }, 120)
    }

    fun handle(event: String, rowId: String, key: String): Boolean {
        if (!open) return false
        val a = NativeHomePlugin.instance?.activity ?: return false
        when (event) {
            "menuBack", "back" -> {
                when (stage) {
                    "loading" -> { cancelled = true; home() }
                    "mode" -> home()
                    "time" -> if (mode == "throwback") showDecades() else showModes(a)
                    else -> showModes(a)
                }
                return true
            }
            "menuPick" -> {
                if (stage == "loading") return true
                val id = ids.getOrNull(rowId.toIntOrNull() ?: -1) ?: return true
                when {
                    id == "holidays" -> showHolidays()
                    id.startsWith("holiday:") -> { mode = "holiday"; holidayId = id.removePrefix("holiday:"); modeLabel = PicksEngine.holiday(holidayId)?.label.orEmpty() + " picks"; showTimes() }
                    id.startsWith("decade:") -> { decade = id.removePrefix("decade:").toIntOrNull() ?: 0; modeLabel = "The ${decade}s"; showTimes() }
                    id.startsWith("time:") -> { maxMin = id.removePrefix("time:").toIntOrNull() ?: 0; run(a) }
                    id == "throwback" -> { mode = id; holidayId = ""; showDecades() }
                    else -> {
                        mode = id; holidayId = ""; decade = 0
                        modeLabel = PicksEngine.modes.firstOrNull { it.id == id }?.label.orEmpty()
                        if (id == "new" || id == "finish") { maxMin = 0; run(a) } else showTimes()
                    }
                }
                return true
            }
        }
        return false
    }

    private fun timeWords(): String = when {
        maxMin == 0 -> ""
        maxMin < 0 -> " · over 2 hours"
        else -> " · " + PicksEngine.times.firstOrNull { it.first == maxMin }?.second?.replaceFirstChar { it.lowercase() }
    }

    /** One small server question: a few genres (resolved to each library's own ids), a sort, maybe a title word. Never a whole library. */
    private class Q(val genres: List<String> = emptyList(), val extra: String = "", val size: Int = 100, val types: String = "both", val title: String = "")

    private val GENRE_WORDS = mapOf(
        "romance" to listOf("romance"), "comedy" to listOf("comedy"), "drama" to listOf("drama"), "family" to listOf("family"), "animation" to listOf("animation"),
        "horror" to listOf("horror"), "thriller" to listOf("thriller"), "scifi" to listOf("science fiction", "sci-fi"), "mystery" to listOf("mystery"),
        "documentary" to listOf("documentary"), "music" to listOf("music"), "adventure" to listOf("adventure"), "fantasy" to listOf("fantasy"), "crime" to listOf("crime"))
    private const val UNW = "unwatched=1&sort=audienceRating:desc"

    private fun plan(m: String, hid: String, dec: Int, season: PicksEngine.Season?): List<Q> {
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

    private fun run(a: Activity) {
        if (loading) return
        loading = true; cancelled = false
        val m = mode; val hid = holidayId; val dec = decade; val mins = maxMin; val label = modeLabel
        val on = settings(a).optBoolean("picksHolidays", true)
        val season = if (on) PicksEngine.season(LocalDate.now()) else null
        showLoading("Looking through your libraries...")
        Thread {
            try {
                ensureTaste(a)
                val pool = gather(a, m, hid, dec, season) { text -> a.runOnUiThread { if (!cancelled && open) showLoading(text) } }
                if (cancelled) return@Thread
                val picks = PicksEngine.rank(pool, taste, LocalDate.now(), java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY),
                    PicksEngine.Options(m, mins, decade = dec, holiday = hid, holidaysOn = on))
                android.util.Log.i("NativeBoot", "picks mode=$m pool=${pool.size} picks=${picks.size}")
                a.runOnUiThread {
                    if (cancelled || !open) return@runOnUiThread
                    if (picks.isEmpty()) { AppToast.show(a, "Nothing in your libraries fits that. Try another mood or a longer time.", false); showModes(a) }
                    else {
                        val items = picks.map { JSONObject(it.item.toString()).put("picksWhy", it.why) }
                        NativeHomePlugin.instance?.showMenuJson(null)
                        close()
                        NativeBrowse.openItems(a, items, label + timeWords(), "What to Watch")
                    }
                }
            } catch (e: Exception) {
                android.util.Log.w("NativeBoot", "picks failed: ${SpLog.msg(e)}")
                a.runOnUiThread { if (!cancelled && open) { AppToast.show(a, "Could not read your libraries.", false); showModes(a) } }
            } finally { loading = false }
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
    private fun gather(a: Activity, m: String, hid: String, dec: Int, season: PicksEngine.Season?, progress: (String) -> Unit): List<JSONObject> {
        val state = MirroredPlexState(AppPrefs(a.applicationContext)); val client = PlexClient(state, HttpUrlTransport()); val browse = LibraryBrowse(client, state)
        val seen = HashSet<String>(); val all = ArrayList<JSONObject>()
        val queries = plan(m, hid, dec, season)
        for (lib in NativeChrome.phoneLibs()) {
            if (cancelled) break
            if (lib.type != "movie" && lib.type != "show") continue
            val (server, section) = browse.splitKey(lib.key)
            if (server == null) continue
            progress("Looking through ${lib.title}...")
            val mapper = com.servermanagerportal.mediaplayer.data.PlexItemMapper(server)
            for (q in queries) {
                if (cancelled) break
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
