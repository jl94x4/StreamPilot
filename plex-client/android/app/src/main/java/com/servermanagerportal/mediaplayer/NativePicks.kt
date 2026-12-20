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
import com.servermanagerportal.mediaplayer.data.PicksShelves
import com.servermanagerportal.mediaplayer.data.PlexClient
import com.servermanagerportal.mediaplayer.data.PlexServer
import com.servermanagerportal.mediaplayer.data.WatchInsights
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

/**
 * What to Watch (TV): a page of shelves drawn by the Home rows view, each saying something about the user's own libraries, plus a first
 * "Quick picks" row: a Duel (a bracket of eight titles that share a theme) and one card per mood or length, each opening its own page of
 * shelves. Taste comes from Insights, the clock and the holiday on now ([PicksEngine], [PicksShelves]). Each page asks the server only a
 * few small questions per library, never the whole library, and the answers are kept for 20 minutes.
 */
object NativePicks {
    @Volatile var open = false
        private set

    private const val CACHE_TTL = 20 * 60_000L
    private const val TASTE_TTL = 60 * 60_000L
    private var mode = ""
    private var decade = 1990

    private val cache = HashMap<String, Pair<Long, List<JSONObject>>>()
    private val genreKeys = HashMap<String, List<Pair<String, String>>>()
    @Volatile private var taste: PicksEngine.Taste = PicksEngine.Taste.EMPTY
    @Volatile private var tasteAt = 0L
    @Volatile private var gen = 0

    private fun settings(a: Activity): JSONObject = try { NativeSettings(AppPrefs(a.applicationContext)).player() } catch (_: Exception) { JSONObject() }

    /** A page of shelves is on screen (the landing page or a mood's page): the billboard follows the focused card. */
    @Volatile var shelvesUp = false
        private set
    private var shelvesJson = ""
    private var pageJson = ""
    private var shelfPool: List<JSONObject> = emptyList()
    private var shelfPoolAt = 0L
    private var view = "shelves"
    private val recentDuel = ArrayDeque<String>()

    fun open(activity: Activity) {
        open = true
        mode = "foryou"
        showShelves(activity)
    }

    fun close() { open = false; shelvesUp = false; view = "shelves"; gen++ }

    /** A title page was left: the page comes back as it was. */
    fun resume() {
        val a = NativeHomePlugin.instance?.activity ?: return
        if (pageJson.isEmpty()) { showShelves(a); return }
        NativeHomePlugin.instance?.showRowsJson(pageJson, false)
    }

    private val SHELF_QUERIES = listOf(
        Q(extra = UNW, size = 150), Q(extra = "unwatched=1&sort=addedAt:desc", size = 80), Q(extra = "unwatched=1&sort=addedAt:asc", size = 100), Q(extra = "sort=lastViewedAt:desc", size = 150))

    /** What the billboard says while a Quick picks card is focused (no title behind those cards). */
    private val BLURBS = mapOf(
        "pk~duel" to ("Duel" to "Tell it what you feel like (genre, era, length, rating), then pick between two titles at a time until one is left."),
        "pk~m~laugh" to ("Make me laugh" to "Comedies you have not watched yet, the best match first."),
        "pk~m~feelgood" to ("Feel-good" to "Warm, easy picks: comedy, family, romance and music."),
        "pk~m~date" to ("Date night" to "Romance, comedy and drama for two."),
        "pk~m~family" to ("Family night" to "Family films and animation everyone can sit through."),
        "pk~m~scary" to ("Scary night" to "Horror and thrillers you have not seen."),
        "pk~m~mind" to ("Mind-benders" to "Sci-fi, mystery and thrillers that make you think."),
        "pk~m~doc" to ("Documentary night" to "Documentaries you have not watched."),
        "pk~m~gems" to ("Hidden gems" to "Well rated titles that never got played."),
        "pk~m~comfort" to ("Comfort rewatch" to "Things you have watched before, for when you cannot decide."),
        "pk~m~throwback" to ("Throwback" to "The best of each decade, from the 70s to the 2000s."),
        "pk~m~short" to ("Under 90 minutes" to "Short films and episodes for when time is tight."),
        "pk~m~long" to ("A long one" to "Over two hours. Settle in."))

    fun blurb(key: String): Pair<String, String>? = BLURBS[key]

    private fun rowsJson(a: Activity, shelves: List<PicksShelves.Shelf>, tools: Boolean): String {
        val hubs = JSONArray()
        shelves.forEach { s -> hubs.put(JSONObject().put("identifier", "pk." + s.id).put("title", s.title).put("items", JSONArray(s.items))) }
        val built = JSONObject(NativeBoot.homeRows(a.applicationContext, JSONObject().put("hubs", hubs).put("libraries", JSONArray()).put("continueWatching", JSONArray()), true))
        val rows = JSONArray()
        if (tools) rows.put(toolsRow())
        val src = built.optJSONArray("rows") ?: JSONArray()
        for (i in 0 until src.length()) rows.put(src.get(i))
        return built.put("rows", rows).toString()
    }

    private fun show(a: Activity, json: String, my: Int, firstKey: String) {
        a.runOnUiThread {
            if (my != gen || !open) return@runOnUiThread
            pageJson = json
            NativeBrowse.close()
            NativeHomePlugin.instance?.showLibHeaderJson(JSONObject().put("vw", 960).put("hidden", true).toString())
            NativeHomePlugin.instance?.showRowsJson(json, false)
            shelvesUp = true
            NativeHero.firstKey = firstKey
            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ if (shelvesUp) NativeHero.showFirst() }, 600)
        }
    }

    private fun showShelves(a: Activity) {
        view = "shelves"; shelvesUp = false
        val my = ++gen
        val fresh = shelvesJson.isNotEmpty() && System.currentTimeMillis() - shelfPoolAt <= CACHE_TTL
        if (fresh) { show(a, shelvesJson, my, "pk~duel"); return }
        Thread {
            try {
                // the page is up at once with the Quick picks row; the shelves join it when the libraries have answered
                show(a, rowsJson(a, emptyList(), true), my, "pk~duel")
                ensureTaste(a)
                val pool = if (shelfPool.isNotEmpty() && System.currentTimeMillis() - shelfPoolAt < CACHE_TTL) shelfPool else gatherQueries(a, SHELF_QUERIES, my, "both").also { if (it.isNotEmpty()) { shelfPool = it; shelfPoolAt = System.currentTimeMillis() } }
                if (my != gen) return@Thread
                val now = System.currentTimeMillis()
                val shelves = PicksShelves.build(pool, historyOf(pool), taste, LocalDate.now(), java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY), now)
                android.util.Log.i("NativeBoot", "picks shelves pool=${pool.size} shelves=${shelves.joinToString { it.id + ":" + it.items.size }}")
                shelvesJson = rowsJson(a, shelves, true)
                show(a, shelvesJson, my, "pk~duel")
            } catch (e: Exception) {
                android.util.Log.w("NativeBoot", "picks shelves failed: ${SpLog.msg(e)}")
                a.runOnUiThread { if (my == gen && open) AppToast.show(a, "Could not read your libraries.", false) }
            }
        }.start()
    }

    private fun historyOf(pool: List<JSONObject>) = pool.filter { it.opt("watched") == true || Js.number(it.opt("viewCount")) > 0 || Js.number(it.opt("viewedLeafCount")) > 0 || Js.number(it.opt("viewOffsetMs")) > 0 }

    /** One mood's (or length's) own page of shelves. */
    private fun showMood(a: Activity, id: String) {
        view = "mood"; shelvesUp = false
        val my = ++gen
        val label = BLURBS["pk~m~$id"]?.first ?: "your picks"
        AppToast.show(a, "Finding $label...", false)
        Thread {
            try {
                ensureTaste(a)
                val on = settings(a).optBoolean("picksHolidays", true)
                val season = if (on) PicksEngine.season(LocalDate.now()) else null
                val hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
                val m = if (id == "short" || id == "long") "foryou" else id
                val mins = if (id == "short") 90 else if (id == "long") -1 else 0
                val now = System.currentTimeMillis()
                val shelves: List<PicksShelves.Shelf> = if (id == "throwback") {
                    listOf(2000, 1990, 1980, 1970).mapNotNull { d ->
                        if (my != gen) return@mapNotNull null
                        val picks = PicksEngine.rank(gatherQueries(a, planMood("throwback", "", d, season), my, "both"), taste, LocalDate.now(), hour, PicksEngine.Options("throwback", decade = d), limit = 20)
                        if (picks.size < PicksShelves.MIN) null else PicksShelves.Shelf("d$d", "The ${d}s", picks.map { it.item }, picks.associate { Js.str(it.item.opt("ratingKey")) to listOf(PicksEngine.runtimeLabel(it.item), it.why).filter { s -> s.isNotEmpty() }.joinToString(" · ") })
                    }
                } else {
                    val pool = gatherQueries(a, planMood(m, "", decade, season), my, "both")
                    val picks = PicksEngine.rank(pool, taste, LocalDate.now(), hour, PicksEngine.Options(m, mins, holidaysOn = on), limit = 80)
                    android.util.Log.i("NativeBoot", "picks mood=$id pool=${pool.size} picks=${picks.size}")
                    PicksShelves.moodShelves(picks, now)
                }
                if (my != gen) return@Thread
                if (shelves.isEmpty()) { a.runOnUiThread { if (my == gen && open) { AppToast.show(a, "Nothing in your libraries fits that yet.", false); showShelves(a) } }; return@Thread }
                show(a, rowsJson(a, shelves, false), my, Js.str(shelves.first().items.first().opt("ratingKey")))
            } catch (e: Exception) {
                android.util.Log.w("NativeBoot", "picks mood failed: ${SpLog.msg(e)}")
                a.runOnUiThread { if (my == gen && open) AppToast.show(a, "Could not read your libraries.", false) }
            }
        }.start()
    }

    /** The Duel's set-up page: chips for what the viewer feels like (show, genre, era, length, rating, "like X"), then the bracket is built from that. */
    private fun duelSetup(a: Activity) {
        if (shelfPool.size < 8) { AppToast.show(a, "Still reading your libraries...", false); return }
        val pool = shelfPool; val history = historyOf(pool)
        val o = PicksShelves.duelOptions(pool, history)
        val options = JSONObject().put("genres", JSONArray(o.genres)).put("decades", JSONArray(o.decades))
            .put("likes", JSONArray(o.likes.map { JSONObject().put("key", it.first).put("title", it.second) }))
        fun filterOf(j: JSONObject) = PicksShelves.DuelFilter(j.optString("type", "both"), j.optString("genre"), j.optString("decade").toIntOrNull() ?: 0, j.optString("length", "any"),
            j.optString("rating").toDoubleOrNull() ?: 0.0, j.optString("like"))
        NativeDuelFilterView.open(a, options, object : NativeDuelFilterView.Host {
            override fun count(filter: JSONObject): Int = PicksShelves.duelPool(pool, history, filterOf(filter)).size
            override fun start(filter: JSONObject, surprise: Boolean) = startDuel(a, if (surprise) PicksShelves.DuelFilter() else filterOf(filter))
        })
    }

    /** The bracket for the chosen filter (or a random theme): drawn at random each time from the page's pool plus a fresh random slice; the winner's title page opens. */
    private fun startDuel(a: Activity, filter: PicksShelves.DuelFilter) {
        val my = gen
        a.runOnUiThread { AppToast.show(a, "Picking your titles...", false) }
        Thread {
            // a random slice on top (from a few libraries, so the wait stays short) of the page's pool, so the same handful of titles does not come round again
            val extra = try { gatherQueries(a, listOf(Q(extra = "unwatched=1&sort=random&r=${System.nanoTime()}", size = 80)), my, "both", 5) } catch (e: Exception) { emptyList() }
            val pool = (shelfPool + extra).distinctBy { Js.str(it.opt("ratingKey")) }
            val duel = PicksShelves.duel(pool, historyOf(pool), taste, java.util.Random(), recentDuel.toSet(), filter)
            if (duel == null) { a.runOnUiThread { AppToast.show(a, "Not enough unwatched titles for that duel.", false) }; return@Thread }
            duel.items.forEach { recentDuel.addLast(Js.str(it.opt("ratingKey"))) }
            while (recentDuel.size > 40) recentDuel.removeFirst()
            val captions = com.servermanagerportal.mediaplayer.data.BrowseCards.Captions(sub = { "" }, note = { "" })
            val cards = com.servermanagerportal.mediaplayer.data.BrowseCards.cards(duel.items, false, captions)
            for (i in 0 until cards.length()) {
                val c = cards.getJSONObject(i); val it = duel.items[i]
                c.put("title", Js.str(it.opt("title")))
                c.put("sub", listOf(Js.str(it.opt("year")), PicksEngine.runtimeLabel(it), names(it)).filter { s -> s.isNotEmpty() }.joinToString(" · "))
                c.put("serverId", Js.str(it.opt("serverId")))
            }
            a.runOnUiThread {
                NativeDuelView.open(a, cards, duel.theme) { w ->
                    Thread { try { NativeNavigator.open(a.applicationContext, w.optString("key"), w.optString("serverId").ifEmpty { null }) } catch (e: Exception) { android.util.Log.w("NativeBoot", "duel open failed: ${SpLog.msg(e)}") } }.start()
                }
            }
        }.start()
    }

    private fun names(item: JSONObject): String = item.optJSONArray("genres")?.let { g -> (0 until Math.min(2, g.length())).joinToString(", ") { g.optString(it) } }.orEmpty()

    /** The first shelf: ways in that are not a title (the duel, a mood, a length). */
    private fun toolsRow(): JSONObject {
        fun card(key: String, label: String) = JSONObject().put("key", key).put("img", "").put("backdrop", JSONObject.NULL).put("viewMore", true).put("label", label)
        return JSONObject().put("id", "pk.tools").put("title", "Quick picks").put("aspect", "16/9").put("captions", false).put("round", false)
            .put("items", JSONArray().put(card("pk~duel", "Duel: pick between two")).also { arr ->
                listOf("laugh", "feelgood", "date", "family", "scary", "mind", "doc", "gems", "comfort", "throwback", "short", "long")
                    .forEach { id -> arr.put(card("pk~m~$id", BLURBS["pk~m~$id"]?.first ?: id)) } })
    }

    fun handle(event: String, rowId: String, key: String): Boolean {
        if (!open) return false
        val a = NativeHomePlugin.instance?.activity ?: return false
        when {
            event == "open" && key.startsWith("pk~") -> {
                if (key == "pk~duel") duelSetup(a) else if (key.startsWith("pk~m~")) showMood(a, key.removePrefix("pk~m~"))
                return true
            }
            event == "back" -> { if (view != "shelves") showShelves(a) else home(); return true }
        }
        return false
    }

    private fun home() {
        close()
        NativeBrowse.close()
        NativeHomePlugin.instance?.restoreHome()
        NativeChrome.setActive("Home")
    }

    /** One small server question: a few genres (resolved to each library's own ids), a sort, maybe a title word. Never a whole library. */
    private class Q(val genres: List<String> = emptyList(), val extra: String = "", val size: Int = 100, val types: String = "both", val title: String = "")

    private val GENRE_WORDS = PicksEngine.genreWords
    private const val UNW = "unwatched=1&sort=audienceRating:desc"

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

    private fun gatherQueries(a: Activity, queries: List<Q>, my: Int, type: String, maxLibs: Int = Int.MAX_VALUE): List<JSONObject> {
        val state = MirroredPlexState(AppPrefs(a.applicationContext)); val client = PlexClient(state, HttpUrlTransport()); val browse = LibraryBrowse(client, state)
        val seen = HashSet<String>(); val all = ArrayList<JSONObject>()
        val libs = NativeChrome.phoneLibs().filter { (it.type == "movie" || it.type == "show") && (type == "both" || it.type == type) }.let { if (it.size > maxLibs) it.shuffled().take(maxLibs) else it }
        for (lib in libs) {
            if (my != gen) break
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
