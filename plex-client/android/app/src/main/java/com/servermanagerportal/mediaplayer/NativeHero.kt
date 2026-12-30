package com.servermanagerportal.mediaplayer

import android.content.Context
import com.servermanagerportal.mediaplayer.data.AppPrefs
import com.servermanagerportal.mediaplayer.data.ItemChips
import com.servermanagerportal.mediaplayer.data.PlexRows
import com.servermanagerportal.mediaplayer.data.ItemImages
import com.servermanagerportal.mediaplayer.data.Js
import com.servermanagerportal.mediaplayer.data.NativeSettings
import com.servermanagerportal.mediaplayer.data.NativeUserData
import com.servermanagerportal.mediaplayer.data.Strings
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/**
 * The Home billboard copy with no web page (A4): clear logo, title, tagline, the date / length / rating line, summary and cast,
 * built from the focused card's item the way `NativeBillboardBridge` in MediaPlayerHome.tsx built it. Rating pills (Rotten Tomatoes,
 * IMDb...) and the streaming-service badge are not drawn yet.
 */
object NativeHero {
    private val items = ConcurrentHashMap<String, JSONObject>()
    private var lastKey = ""
    private var lastRow = ""
    private var strings: Strings? = null
    private var dateFormat = "long"
    private var sources: JSONObject? = null

    @Volatile var firstKey = ""
    fun item(key: String): JSONObject? = items[key]
    private val order = java.util.Collections.synchronizedSet(LinkedHashSet<String>())
    // Scores and marks seen before, kept on disk: the next launch draws them at once instead of waiting on the server for every card.
    private val memo = java.util.concurrent.ConcurrentHashMap<String, JSONObject>()
    private val memoFields = listOf("ratings", "commonSenseMedia", "studioLabels", "networkLabels", "studio", "tmdbId", "showTmdbId", "genres")
    @Volatile private var memoSaved = 0L
    /** Titles whose scores have been asked for: an empty answer then means there are none, so the billboard closes the gap. */
    private val settled = java.util.Collections.synchronizedSet(HashSet<String>())
    private fun memoFile() = appContext?.let { java.io.File(it.filesDir, "hero-ratings.json") }
    private fun loadMemo() {
        try {
            val f = memoFile()?.takeIf { it.exists() } ?: return
            val o = JSONObject(f.readText()); val now = System.currentTimeMillis()
            for (k in o.keys()) { val e = o.optJSONObject(k) ?: continue; if (now - e.optLong("at") < 14L * 86_400_000L) memo[k] = e }
        } catch (ex: Throwable) { SpLog.swallowed(ex) }
    }
    private fun remember(key: String, item: JSONObject) {
        if (ItemChips.ratingPills(item.optJSONObject("ratings"), sources).length() == 0) return
        val e = JSONObject().put("at", System.currentTimeMillis())
        for (f in memoFields) if (item.has(f)) e.put(f, item.opt(f))
        PlexRows.resolution(item).takeIf { it.isNotEmpty() }?.let { e.put("fileResolution", it) }
        memo[key] = e
        val now = System.currentTimeMillis()
        if (now - memoSaved < 5000) return
        memoSaved = now
        Thread {
            try {
                Thread.sleep(4000)
                val o = JSONObject()
                for ((k, v) in memo.entries.sortedByDescending { it.value.optLong("at") }.take(400)) o.put(k, v)
                memoFile()?.writeText(o.toString())
            } catch (ex: Throwable) { SpLog.swallowed(ex) }
        }.start()
    }
    private fun recall(key: String, item: JSONObject) {
        val e = memo[key] ?: return
        if (PlexRows.resolution(item).isEmpty()) e.opt("fileResolution")?.let { item.put("fileResolution", it) }
        if (PlexRows.genres(item).isEmpty()) e.opt("genres")?.let { item.put("genres", it) }
        if ((ItemChips.ratingPills(item.optJSONObject("ratings"), sources).length() > 0) && item.has("studioLabels")) return
        for (f in memoFields) if (e.has(f) && !(f == "ratings" && (ItemChips.ratingPills(item.optJSONObject("ratings"), sources).length() > 0))) item.put(f, e.opt(f))
    }

    private val showFields = listOf("showTitle", "summary", "tagline", "ratings", "commonSenseMedia", "contentRating", "cast", "directors", "logo", "studio", "studioLabels", "networkLabels", "showTmdbId", "genres")

    /** A season card (a whole season added at once) is described by its show; true until the show's details are in. */
    private fun needsShow(item: JSONObject) = str(item.opt("type")) == "season" && !item.optBoolean("fromShow") && str(item.opt("parentRatingKey")).isNotEmpty()

    private fun filled(v: Any?) = when (v) { null, JSONObject.NULL -> false; is JSONArray -> v.length() > 0; is JSONObject -> v.length() > 0; else -> str(v).isNotEmpty() }

    /** Puts the show's title, logo, description, scores and cast on a season card, keeping the season's name for the date line. */
    private fun takeShow(c: Context, item: JSONObject) {
        if (!needsShow(item)) return
        val show = NativeItemExtras.fetchLight(c, str(item.opt("parentRatingKey")), item.optString("serverId").ifEmpty { null })?.optJSONObject("item") ?: return
        val showName = str(show.opt("title"))
        val own = str(item.opt("title"))
        val number = Js.number(item.opt("index"))
        item.put("seasonName", if (own.isNotEmpty() && own != showName) own else if (!number.isNaN()) t("common.seasonN", mapOf("number" to number.toInt())).ifEmpty { "Season ${number.toInt()}" } else "")
        if (showName.isNotEmpty()) item.put("showTitle", showName)
        for (f in showFields) if (f != "showTitle" && f != "showTmdbId" && filled(show.opt(f))) item.put(f, show.opt(f))
        if (filled(show.opt("tmdbId"))) item.put("showTmdbId", show.opt("tmdbId"))
        for (f in listOf("year", "originallyAvailableAt", "durationMs")) if (!filled(item.opt(f)) && filled(show.opt(f))) item.put(f, show.opt(f))
        item.put("fromShow", true)
    }

    /** A reload brings the bare season card again: what it took from its show stays, so the block does not flash empty. */
    private fun keepShow(old: JSONObject?, item: JSONObject) {
        if (old == null || !old.optBoolean("fromShow") || !needsShow(item)) return
        for (f in showFields + "seasonName" + "fromShow") if (old.has(f)) item.put(f, old.opt(f))
    }

    fun put(item: JSONObject) { val k = Js.str(item.opt("ratingKey")); if (k.isNotEmpty()) { keepShow(items[k], item); recall(k, item); items[k] = item; order.add(k); if (firstKey.isEmpty()) firstKey = k } }
    /** The first n items put (the top rows), saved so the billboard can be drawn before Home has reloaded. */
    fun snapshot(n: Int): JSONArray { val out = JSONArray(); synchronized(order) { order.take(n).forEach { k -> items[k]?.let { out.put(it) } } }; return out }
    private var current = ""

    private val cardsLock = Any()
    private val unsaved = setOf("mediaInfo", "versions", "writerPeople", "backdropArt", "squareArt", "thumbPath")

    /** An item without what the title block never reads (it was most of the file); cast is kept as names only. */
    private fun slim(item: JSONObject): JSONObject {
        val out = JSONObject()
        for (k in item.keys()) if (k !in unsaved) out.put(k, item.opt(k))
        item.optJSONArray("cast")?.let { cast ->
            out.put("cast", JSONArray().apply { for (i in 0 until minOf(cast.length(), 4)) cast.optJSONObject(i)?.let { put(JSONObject().put("name", it.opt("name"))) } })
        }
        return out
    }
    private fun cardsFile(context: Context, profile: String) = java.io.File(context.filesDir, "home-cards-" + Integer.toHexString(profile.hashCode()) + ".json")

    /**
     * Keeps the details of every card of a saved Home ([rowsJson]) beside it. The cache itself holds only the first 30,
     * so a launch that the server had not answered yet left the previous title up on every other card.
     */
    fun saveCards(context: Context, profile: String, vararg rowsJson: String) {
        val app = context.applicationContext
        Thread {
            try {
                synchronized(cardsLock) {
                    val out = JSONArray()
                    val seen = HashSet<String>()
                    for (json in rowsJson) {
                        val rows = (if (json.isEmpty()) null else JSONObject(json).optJSONArray("rows")) ?: continue
                        for (i in 0 until rows.length()) {
                            val cards = rows.optJSONObject(i)?.optJSONArray("items") ?: continue
                            for (j in 0 until cards.length()) {
                                val key = cards.optJSONObject(j)?.optString("key").orEmpty()
                                if (seen.add(key)) items[key]?.let { out.put(slim(it)) }
                            }
                        }
                    }
                    if (out.length() == 0) return@Thread
                    val file = cardsFile(app, profile)
                    val tmp = java.io.File(file.path + ".tmp")
                    tmp.writeText(out.toString())
                    tmp.renameTo(file)
                }
            } catch (ex: Exception) { SpLog.swallowed(ex) }
        }.start()
    }

    /** Reads them back off the launch path; anything the server has answered for since wins. */
    fun loadCards(context: Context, profile: String) {
        val app = context.applicationContext
        Thread {
            try {
                val file = cardsFile(app, profile)
                if (!file.exists()) return@Thread
                val saved = JSONArray(file.readText())
                for (i in 0 until saved.length()) {
                    val item = saved.optJSONObject(i) ?: continue
                    val key = Js.str(item.opt("ratingKey"))
                    if (key.isEmpty() || items.containsKey(key)) continue
                    recall(key, item)
                    items.putIfAbsent(key, item)
                }
                // the remote may already be resting on one of them
                ui.post { if (current.isNotEmpty() && lastKey.isEmpty()) focus(current) }
            } catch (ex: Exception) { SpLog.swallowed(ex) }
        }.start()
    }

    fun restore() { lastKey = ""; focus(current.ifEmpty { firstKey }) }
    /** The billboard opens on the card that holds focus: the first card of the first row, not whichever title was remembered first. */
    fun firstFromRow(k: String) { if (k.isNotEmpty()) firstKey = if (items.containsKey(k)) k else "" } // a card the billboard has not learned yet shows no text rather than another title's
    fun showFirst() { lastKey = ""; if (firstKey.isNotEmpty()) focus(firstKey) }

    fun init(context: Context) {
        appContext = context.applicationContext
        val prefs = AppPrefs(context)
        strings = Strings.forLocale(context, prefs.get(NativeUserData.dataPrefix() + "discoverUiLocale") ?: "en")
        val player = NativeSettings(prefs).player()
        dateFormat = player.optString("dateFormat", "long").ifEmpty { "long" }
        sources = player.optJSONObject("ratingSources")
        loadMemo()
    }

    private fun t(key: String, vars: Map<String, Any?> = emptyMap()): String {
        var s = strings?.t(key).orEmpty()
        for ((k, v) in vars) s = s.replace("{$k}", v.toString())
        return s
    }

    /** Home, and a library's Recommended tab (its rows are laid out as Home's, with the same title text above them). */
    private fun heroShown() = NativeChrome.onHome || NativeBrowse.recommended || NativePicks.shelvesUp

    /** A What to Watch Quick picks card has no title behind it: the billboard says what the card does. */
    private fun blurb(key: String, text: Pair<String, String>) {
        if (!heroShown() || NativeNavigator.active) return
        lastKey = key; current = key
        ui.removeCallbacksAndMessages("hero")
        try {
            NativeHomePlugin.instance?.showBillboardJson(JSONObject().put("key", key).put("dir", "").put("logo", "").put("title", text.first).put("tagline", text.second)
                .put("watched", false).put("meta", JSONArray()).put("pillsDone", true).put("csm", "").put("svc", "").put("svcData", "").put("svcColor", true).toString())
        } catch (e: Exception) { android.util.Log.w("NativeBoot", "hero blurb failed: ${SpLog.msg(e)}") }
    }

    /** The billboard was emptied (a page opened, a library tab without a hero): the card the remote rests on must be drawn again when it comes back. */
    fun forget() { lastKey = "" }

    /** Would [key] get a billboard copy now (its title, a Quick picks blurb, or the blank held for a title not learned yet)? */
    fun shouldShow(key: String): Boolean {
        if (key.isEmpty() || !heroShown() || NativeNavigator.active) return false
        return NativePicks.blurb(key) != null || items.containsKey(key) || isTitleKey(key)
    }

    /** Draws [key] again even though it is the one drawn last (the billboard did not follow the remote). */
    fun refocus(key: String) { lastKey = ""; focus(key) }

    /** The title block on screen is drawn again the next time a card is focused (its picture or logo changed). */
    fun forgetDrawn() { lastKey = "" }

    /** A card that stands for a title (a library id or a Home trailer), as opposed to a View more / person card that has no copy of its own. */
    private fun isTitleKey(key: String) = key.isNotEmpty() && (key.all { it.isDigit() } || key.startsWith("trailer:"))

    private var healed = 0
    private var healedKey = ""

    /**
     * Whatever the cause (a copy parked behind a picture that never arrived, a fade that did not finish, a rebuild that dropped it), the title
     * block must not stay blank under a focused card. A moment after the remote rests on a title, if its copy is not on screen, it is drawn again.
     */
    private fun watch(key: String) {
        ui.removeCallbacksAndMessages("heal")
        if (key.isEmpty()) return
        ui.postAtTime({ heal(key) }, "heal", android.os.SystemClock.uptimeMillis() + 1500)
    }

    private fun heal(key: String) {
        if (key != current || !heroShown() || NativeNavigator.active) return
        if (NativePicks.blurb(key) == null && !items.containsKey(key)) return
        val plugin = NativeHomePlugin.instance ?: return
        if (plugin.billboardOnScreen(key)) { healed = 0; return }
        if (key != healedKey) { healedKey = key; healed = 0 }
        if (healed >= 3) return
        healed++
        android.util.Log.w("NativeBoot", "hero was blank under the focused card ($key): drawing it again ($healed)")
        lastKey = ""
        focus(key)
    }

    fun focus(key: String) {
        watch(key)
        if (key == lastKey) return
        NativePicks.blurb(key)?.let { blurb(key, it); return }
        val item = items[key]
        if (item == null) {
            // a title not learned yet: no text rather than the last card's (a trailer too: its copy used to stay on the previous show's)
            if (isTitleKey(key) && heroShown() && !NativeNavigator.active) {
                current = key; lastKey = ""
                NativeHomePlugin.instance?.showBillboardJson(JSONObject().put("key", key).put("dir", "").put("logo", "").put("title", "").put("tagline", "")
                    .put("watched", false).put("meta", JSONArray()).put("pillsDone", true).put("csm", "").put("svc", "").put("svcData", "").put("svcColor", true).toString())
            }
            return
        }
        if (!heroShown() || NativeNavigator.active) return
        lastKey = key; current = key
        // resting on a card for a moment: its item is fetched now, so Enter opens the title page without waiting for the server
        val ctx = appContext
        if (ctx != null) {
            ui.removeCallbacksAndMessages("prefetch")
            ui.postAtTime({ NativeItemExtras.prefetch(ctx, key, item.optString("serverId").ifEmpty { null }) }, "prefetch", android.os.SystemClock.uptimeMillis() + 400)
        }
        val plugin = NativeHomePlugin.instance ?: return
        // A failed build must not count as drawn, or the next focus on this card is skipped and the previous title stays up.
        try { plugin.showBillboardJson(payload(item).toString()) } catch (e: Exception) { lastKey = ""; android.util.Log.w("NativeBoot", "hero failed: ${SpLog.msg(e)}") }
        if ((ItemChips.ratingPills(item.optJSONObject("ratings"), sources).length() == 0 || !item.has("studioLabels") || needsShow(item) || bare(item)) && !fetched.contains(key)) {
            ui.removeCallbacksAndMessages("hero")
            ui.postAtTime({ hydrate(key) }, "hero", android.os.SystemClock.uptimeMillis() + 80)
        }
    }

    /** After Home is drawn: the marks of the first titles are looked up and drawn one by one in the background, so they are there when the remote lands on a card. */
    fun warmBrands() {
        val c = appContext ?: return
        val list = snapshot(80)
        Thread {
            for (i in 0 until list.length()) {
                try {
                    val item = list.getJSONObject(i)
                    if (complete(c, item)) Thread.sleep(60)
                    BrandLogo.data(c, item)
                } catch (ex: Throwable) { SpLog.swallowed(ex) }
            }
        }.start()
    }

    /** A film or episode card without its file's details: asked once, for the resolution beside the rating. */
    private fun bare(item: JSONObject) = str(item.opt("type")).let { it == "movie" || it == "episode" } &&
        (PlexRows.resolution(item).isEmpty() || (str(item.opt("type")) == "episode" && PlexRows.genres(item).isEmpty()))

    /** An episode carries no genres of its own: the show's stand in. */
    private fun showGenres(c: Context, item: JSONObject) {
        if (str(item.opt("type")) != "episode" || PlexRows.genres(item).isNotEmpty()) return
        val show = str(item.opt("grandparentRatingKey")).ifEmpty { return }
        NativeItemExtras.fetchLight(c, show, item.optString("serverId").ifEmpty { null })?.optJSONObject("item")?.optJSONArray("genres")?.let { item.put("genres", it) }
    }

    /** Fetches what a hub card lacks (scores, studio and network); false when it had it all. */
    private fun complete(c: Context, item: JSONObject): Boolean {
        // a film or episode card without its file's details is asked once, for the resolution beside the rating
        if (!(bare(item) && !settled.contains(str(item.opt("ratingKey")))) && !needsShow(item) && item.has("studioLabels") && ItemChips.ratingPills(item.optJSONObject("ratings"), sources).length() > 0) return false
        val key = str(item.opt("ratingKey"))
        val full = NativeItemExtras.fetchLight(c, key, item.optString("serverId").ifEmpty { null })?.optJSONObject("item") // also held for the title page, so opening it finds the item ready
        if (full != null) { full.optJSONObject("ratings")?.let { item.put("ratings", it) }; if (full.has("commonSenseMedia")) item.put("commonSenseMedia", full.opt("commonSenseMedia")); for (f in listOf("tmdbId", "tvdbId", "imdbId", "showTmdbId", "studio", "studioLabels", "networkLabels", "genres", "versions")) if (full.has(f)) item.put(f, full.opt(f)); if (!item.has("studioLabels")) item.put("studioLabels", JSONArray()) }
        takeShow(c, item); showGenres(c, item)
        remember(key, item); settled.add(key)
        return true
    }

    private val warmer = java.util.concurrent.Executors.newSingleThreadExecutor()
    @Volatile private var warmTurn = 0

    /**
     * The cards the remote can reach next: their title logo and studio / network mark are got ready, so the title
     * block arrives whole. Waits for the remote to rest, and a newer focus drops what has not started.
     */
    fun warmCards(keys: List<String>, logo: java.util.function.Consumer<String>) {
        val turn = ++warmTurn
        ui.removeCallbacksAndMessages("warm")
        ui.postAtTime({
            val c = appContext ?: return@postAtTime
            warmer.execute {
                // the logos first: they are plain pictures, the marks may need the server
                for (key in keys) items[key]?.let { item -> ItemImages.logo(str(item.opt("logo")))?.takeIf { it.isNotEmpty() }?.let { logo.accept(it) } }
                for (key in keys) {
                    if (turn != warmTurn) return@execute
                    val item = items[key] ?: continue
                    // a trailer's id is not the server's: nothing to fetch for it, and a failure there must not cost it the mark
                    if (key.all { it.isDigit() }) try { complete(c, item) } catch (ex: Throwable) { SpLog.swallowed(ex) }
                    try { BrandLogo.data(c, item) } catch (ex: Throwable) { SpLog.swallowed(ex) }
                }
            }
        }, "warm", android.os.SystemClock.uptimeMillis() + 250)
    }

    private val ui = android.os.Handler(android.os.Looper.getMainLooper())
    private val fetched = java.util.Collections.synchronizedSet(HashSet<String>())
    @Volatile private var appContext: Context? = null

    /** The ratings (Rotten Tomatoes / IMDb / TMDB) come with the full item: fetched once for the card the remote rests on, then the copy is drawn again. */
    private fun hydrate(key: String) {
        android.util.Log.i("NativeBoot", "hero hydrate start $key ctx=${appContext != null} cur=$current")
        val c = appContext ?: return
        if (key != current || !fetched.add(key)) return
        Thread {
            try {
                val item = items[key] ?: return@Thread
                val q = item.optString("serverId").let { if (it.isNotEmpty()) "serverId=$it" else "" }
                val full = NativeItemExtras.fetchLight(c, key, item.optString("serverId").ifEmpty { null })?.optJSONObject("item") ?: run { android.util.Log.i("NativeBoot", "hero hydrate null"); return@Thread }
                // what the studio / network mark needs (a hub card carries none of it)
                for (f in listOf("tmdbId", "showTmdbId", "studio", "studioLabels", "networkLabels", "genres", "versions")) if (full.has(f)) item.put(f, full.opt(f))
                if (!item.has("studioLabels")) item.put("studioLabels", JSONArray())
                val ratings = full.optJSONObject("ratings") ?: JSONObject()
                item.put("ratings", ratings)
                if (str(item.opt("summary")).isEmpty() && full.optString("summary").isNotEmpty()) item.put("summary", full.optString("summary"))
                if (full.has("commonSenseMedia")) item.put("commonSenseMedia", full.opt("commonSenseMedia"))
                takeShow(c, item); showGenres(c, item)
                remember(key, item)
            } catch (e: Exception) { android.util.Log.w("NativeBoot", "hero ratings failed: ${SpLog.msg(e)}") }
            // Drawn on the main thread and only if the remote is still on this card: a slow answer for a card already scrolled past used to land after the next card's copy and leave the previous logo, ratings and summary on screen.
            finally { settled.add(key); ui.post { if (key == current && heroShown() && !NativeNavigator.active) items[key]?.let { try { NativeHomePlugin.instance?.showBillboardJson(payload(it).toString()) } catch (e: Exception) { android.util.Log.w("NativeBoot", "hero redraw failed: ${SpLog.msg(e)}") } } } }
        }.start()
    }

    private fun str(v: Any?) = Js.str(v).let { if (it == "null") "" else it }

    private fun payload(item: JSONObject): JSONObject {
        val episode = str(item.opt("type")) == "episode"
        val seasonCard = str(item.opt("type")) == "season"
        val title = if (episode || seasonCard) str(item.opt("showTitle")).ifEmpty { str(item.opt("title")) } else str(item.opt("title"))
        val season = Js.number(item.opt("parentIndex")).let { if (it.isNaN()) 0.0 else it }
        val ep = Js.number(item.opt("index")).let { if (it.isNaN()) 0.0 else it }
        val epCode = if (episode && season > 0 && ep > 0) "S${season.toInt()} E${ep.toInt()}" else ""
        val epTitle = if (!episode) "" else str(item.opt("episodeTitle")).ifEmpty { if (str(item.opt("showTitle")).isNotEmpty() && str(item.opt("title")).isNotEmpty() && str(item.opt("title")) != str(item.opt("showTitle"))) str(item.opt("title")) else "" }.trim()
        // The long formats take the short month here ("24 Dec 2026"): the line has a lot to carry.
        val shortFormat = if (dateFormat in setOf("long", "longDayFirst", "ordinal", "weekday")) "shortDayFirst" else dateFormat
        val env = ItemChips.Env({ k, v -> t(k, v) }, "en", shortFormat)
        val dateText = try { ItemChips.date(item.opt("originallyAvailableAt"), env) } catch (_: Exception) { "" }
        val year = if (episode) "" else str(item.opt("year"))
        val parts = JSONArray()
        fun part(text: String, k: String = "") { if (text.isNotEmpty()) parts.put(JSONObject().put("t", text).put("k", k)) }
        val trailer = item.optBoolean("trailerRow")
        part(if (seasonCard) str(item.opt("seasonName")) else epCode); val upcoming = str(item.opt("originallyAvailableAt")).take(10) > java.time.LocalDate.now().toString()
        part(if (year.isNotEmpty() && !trailer && !upcoming) year else dateText.ifEmpty { year }, if (trailer && dateText.isNotEmpty()) "orange" else ""); part(str(item.opt("trailerWhere")), "orange")
        part(ItemChips.duration(item.opt("durationMs"))); part(PlexRows.genres(item))
        val rating = str(item.opt("contentRating")).trim()
        // the rating shows once, in its box; the chip beside it is the resolution alone
        part(PlexRows.boxed(rating), "box"); if (rating.isNotEmpty()) part(PlexRows.resolution(item), "chip")
        val directors = item.optJSONArray("directors")?.let { a -> (0 until a.length()).map { str(a.opt(it)) }.filter { it.isNotEmpty() } } ?: emptyList()
        val cast = item.optJSONArray("cast")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let { o -> str(o.opt("name")) } }.filter { it.isNotEmpty() } } ?: emptyList()
        val castText = listOf(if (directors.isNotEmpty()) t("mediaPlayerPage.directedByNames", mapOf("names" to directors.take(2).joinToString(", "))) else "", cast.take(4).joinToString(", ")).filter { it.isNotEmpty() }.joinToString("\n")
        return JSONObject().put("key", str(item.opt("ratingKey"))).put("dir", "").put("logo", ItemImages.logo(str(item.opt("logo"))) ?: "").put("title", title)
            .put("episode", epTitle)
            .put("tagline", if (!seasonCard && epCode.isEmpty() && epTitle.isEmpty()) str(item.opt("tagline")).trim() else "").put("watched", item.optBoolean("watched"))
            .put("meta", parts).put("pillsDone", settled.contains(str(item.opt("ratingKey"))) || memo.containsKey(str(item.opt("ratingKey")))).put("csm", item.optJSONObject("commonSenseMedia")?.optString("ageLabel").orEmpty().let { if (it == "null") "" else it }).put("pills", try { PlexRows.order(ItemChips.ratingPills(item.optJSONObject("ratings"), sources)) } catch (_: Exception) { JSONArray() }).put("summary", str(item.opt("summary")).trim()).put("cast", castText)
            .put("svc", "").put("svcData", try { appContext?.let { BrandLogo.data(it, item, false) { ui.post { if (current == Js.str(item.opt("ratingKey"))) { lastKey = ""; focus(current) } } } }.orEmpty() } catch (_: Throwable) { "" }).put("svcColor", true)
    }
}
