package com.servermanagerportal.mediaplayer

import android.app.ActivityManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import com.servermanagerportal.mediaplayer.data.AppPrefs
import com.servermanagerportal.mediaplayer.data.HttpUrlBodySender
import com.servermanagerportal.mediaplayer.data.HttpUrlPoster
import com.servermanagerportal.mediaplayer.data.HttpUrlSender
import com.servermanagerportal.mediaplayer.data.HttpUrlTransport
import com.servermanagerportal.mediaplayer.data.ItemChips
import com.servermanagerportal.mediaplayer.data.ItemExtras
import com.servermanagerportal.mediaplayer.data.ItemImages
import com.servermanagerportal.mediaplayer.data.Js
import com.servermanagerportal.mediaplayer.data.MirroredPlexState
import com.servermanagerportal.mediaplayer.data.NativeSettings
import com.servermanagerportal.mediaplayer.data.NativeUserData
import com.servermanagerportal.mediaplayer.data.PlexClient
import com.servermanagerportal.mediaplayer.data.PlexRoutes
import com.servermanagerportal.mediaplayer.data.Strings
import org.json.JSONArray
import org.json.JSONObject

/**
 * Page-model stage 4c, first form: a movie / show title page's extras built from Kotlin's own data only (the item and its related
 * shelves from the item routes, the exported settings, the stored UI locale, the device) with nothing handed over by the web page.
 * Used as a second shadow next to the page's facts check; the page still draws until this matches everywhere.
 */
object NativeItemExtras {
    /** Chromium's `navigator.deviceMemory`: total RAM rounded to the nearest power of two, capped at 8 GB. */
    fun approxDeviceMemoryGb(totalMb: Long): Double {
        var lower = 1L
        while (lower * 2 <= totalMb) lower *= 2
        val upper = lower * 2
        val mb = if (totalMb - lower < upper - totalMb) lower else upper
        return Math.min(8.0, mb / 1024.0)
    }

    fun device(context: Context, liteSetting: Boolean): ItemImages.Device {
        val tv = (context.resources.configuration.uiMode and Configuration.UI_MODE_TYPE_MASK) == Configuration.UI_MODE_TYPE_TELEVISION
        val info = ActivityManager.MemoryInfo()
        (context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(info)
        val memory = approxDeviceMemoryGb(info.totalMem / (1024 * 1024))
        val fireTv = Build.MODEL.startsWith("AFT") || Build.MANUFACTURER.equals("Amazon", true)
        val drawn = context.resources.displayMetrics.widthPixels.toDouble()
        return ItemImages.Device(tv, !tv, tv && liteSetting, drawn, memory, fireTv || (memory > 0 && memory <= 1))
    }

    internal fun routes(context: Context): PlexRoutes {
        val state = MirroredPlexState(AppPrefs(context))
        val transport = HttpUrlTransport()
        return PlexRoutes(PlexClient(state, transport), state, transport, HttpUrlSender(), HttpUrlBodySender(), HttpUrlPoster(),
            PlexRoutes.PlexTokens(state::sessionToken, state::ownerToken, state::homeUserId, state::portalUrl), { emptySet() }, NativeSettings(AppPrefs(context)), AppPrefs(context))
    }

    /** The extras Kotlin derives for [key] (movie / show), or null when the title is not one of those or cannot be loaded. */
    /** Rating keys on the Watchlist as of the last full build or [warmWatchlist]; the quick first draw reads this and never waits for plex.tv. */
    @Volatile private var watchlistKeys: Set<String>? = null

    /** A Watchlist write just landed: the quick first draw of a title page must not read the old keys. */
    fun watchlisted(key: String): Boolean = confirmed[key] ?: (watchlistKeys?.contains(key) == true)

    /** What Plex said about single titles (or a write just made): it outranks the listing, which can leave a title out. */
    private val confirmed = java.util.concurrent.ConcurrentHashMap<String, Boolean>()

    fun setWatchlisted(key: String, on: Boolean) { confirmed[key] = on; watchlistKeys = watchlistKeys?.let { if (on) it + key else it - key } }

    /** Loads the Watchlist keys in the background (Home is up) so the first title opened already knows. */
    fun warmWatchlist(context: Context) {
        if (watchlistKeys != null) return
        Thread {
            try {
                val wl = routes(context).handle("/api/media-player/watchlist", "GET", "", JSONObject(), setOf("all"))?.optJSONArray("items")
                watchlistKeys = (0 until (wl?.length() ?: 0)).mapNotNull { Js.str(wl!!.optJSONObject(it)?.opt("ratingKey")).takeIf { k -> k.isNotEmpty() } }.toSet()
            } catch (ex: Exception) { SpLog.swallowed(ex) }
        }.start()
    }

    // The item answer of a title the remote has rested on in Home (45 s): the quick first draw of that title then needs no request at all.
    private val answers = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, String>>()
    init {
        // watched, unwatched, progress or a rating written: nothing held may be drawn again
        com.servermanagerportal.mediaplayer.data.ItemStore.subscribe { _, _, _ -> answers.clear(); lightAnswers.clear() }
    }
    private fun cachedAnswer(key: String, maxAgeMs: Long = 45_000L): JSONObject? {
        val e = answers[key] ?: return null
        if (System.currentTimeMillis() - e.first > maxAgeMs) return null
        return try { JSONObject(e.second) } catch (_: Exception) { null }
    }
    /** Drops every held item answer (a picture or a field was changed: the next draw asks Plex again). */
    fun forgetAnswers() { answers.clear(); lightAnswers.clear() }

    /** Whether [key]'s full item answer is held, so a redraw of it needs no request. */
    fun held(key: String): Boolean = cachedAnswer(key, 300_000L) != null

    private fun itemQuery(serverId: String?) = if (serverId.isNullOrEmpty()) "" else "server=" + java.net.URLEncoder.encode(serverId, "UTF-8")

    /** One item answer: from the hold when [cache] (the quick first draw, up to 45 s old) or when fetched under 4 s ago, and always stored. */
    fun fetchItem(context: Context, key: String, serverId: String?, cache: Boolean): JSONObject? {
        // the full build only reuses an answer fetched a moment ago (the page type check just made it); the quick draw takes anything held
        cachedAnswer(key, if (cache) 300_000L else 4_000L)?.let { return it }
        val enc = java.net.URLEncoder.encode(key, "UTF-8").replace("+", "%20")
        val a = routes(context).handle("/api/media-player/item/$enc", "GET", itemQuery(serverId), JSONObject(), setOf("all")) ?: return null
        answers[key] = Pair(System.currentTimeMillis(), a.toString())
        return a
    }

    private val lightAnswers = java.util.concurrent.ConcurrentHashMap<String, JSONObject>()

    /** Scores and marks only (no children, extras or next-up): a fraction of the full answer, for a billboard. Held for the session. */
    fun fetchLight(context: Context, key: String, serverId: String?): JSONObject? {
        cachedAnswer(key)?.let { return it }
        lightAnswers[key]?.let { return it }
        val enc = java.net.URLEncoder.encode(key, "UTF-8").replace("+", "%20")
        val q = itemQuery(serverId).let { if (it.isEmpty()) "light=1" else "$it&light=1" }
        val a = routes(context).handle("/api/media-player/item/$enc", "GET", q, JSONObject(), setOf("all")) ?: return null
        lightAnswers[key] = a
        return a
    }

    /** Fetches [key]'s item (and, for an episode, its show and season) in the background so opening it from Home draws at once. */
    fun prefetch(context: Context, key: String, serverId: String?) {
        if (key.isEmpty() || cachedAnswer(key) != null) return
        Thread {
            try {
                val a = fetchItem(context, key, serverId, false) ?: return@Thread
                val item = a.optJSONObject("item") ?: return@Thread
                if (item.optString("type") == "episode") {
                    val show = Js.str(item.opt("grandparentRatingKey")); val season = Js.str(item.opt("parentRatingKey"))
                    if (show.isNotEmpty() && cachedAnswer(show) == null) fetchItem(context, show, serverId, false)
                    if (season.isNotEmpty() && cachedAnswer(season) == null) fetchItem(context, season, serverId, false)
                }
            } catch (ex: Exception) { SpLog.swallowed(ex) }
        }.start()
    }

    fun build(context: Context, key: String, serverId: String?, skipMore: Boolean = false): JSONObject? {
        val routes = routes(context)
        val q = if (serverId.isNullOrEmpty()) "" else "server=" + java.net.URLEncoder.encode(serverId, "UTF-8")
        val enc = java.net.URLEncoder.encode(key, "UTF-8").replace("+", "%20")
        val groups = setOf("all")
        val tA = System.currentTimeMillis()
        val answer = fetchItem(context, key, serverId, skipMore) ?: return null
        val item = answer.optJSONObject("item") ?: return null
        val type = item.optString("type")
        // a song (from Search) opens the album it is on
        if (type == "track" && Js.truthy(item.opt("parentRatingKey")) && Js.str(item.opt("parentRatingKey")) != key) return build(context, Js.str(item.opt("parentRatingKey")), serverId, skipMore)
        if (type == "artist" || type == "album") return buildMusic(context, key, serverId, answer, item, type)
        if (type != "movie" && type != "show") return null
        val tB = System.currentTimeMillis()
        val more = if (skipMore) null else routes.handle("/api/media-player/item/$enc/more", "GET", q, JSONObject(), groups)
        val tC = System.currentTimeMillis()
        val relatedRows = more?.optJSONArray("related") ?: JSONArray()
        val prefs = AppPrefs(context)
        val settings = NativeSettings(prefs).player()
        val locale = prefs.get(NativeUserData.dataPrefix() + "discoverUiLocale") ?: "en"
        val strings = Strings.forLocale(context, locale)
        val code = Strings.match(locale)
        val dev = device(context, settings.optBoolean("liteBillboard"))
        // Ratings & Reviews: asked of Plex's community service while the rest of the page is built, and added at the end (Settings > Title page)
        val reviewGot = arrayOfNulls<List<com.servermanagerportal.mediaplayer.data.CommunityReviews.Review>>(1)
        val reviewThread = if (skipMore || !settings.optBoolean("showTitleReviews", true)) null else Thread {
            try {
                val st = MirroredPlexState(prefs)
                reviewGot[0] = com.servermanagerportal.mediaplayer.data.CommunityReviews.fetch(Js.str(item.opt("plexGuid")), st.clientId(), st.sessionToken().ifEmpty { st.ownerToken() })
            } catch (ex: Exception) { SpLog.swallowed(ex) }
        }.also { it.start() }
        val discussionGot = arrayOfNulls<List<com.servermanagerportal.mediaplayer.data.CommunityReviews.Discussion>>(1)
        val discussionThread = if (skipMore || !settings.optBoolean("showTitleDiscussions", true)) null else Thread {
            try {
                val st = MirroredPlexState(prefs)
                discussionGot[0] = com.servermanagerportal.mediaplayer.data.CommunityReviews.fetchDiscussions(Js.str(item.opt("plexGuid")), st.clientId(), st.sessionToken().ifEmpty { st.ownerToken() })
            } catch (ex: Exception) { SpLog.swallowed(ex) }
        }.also { it.start() }
        // a show's seasons are a shelf of their own, ahead of Plex's related shelves (the page's `seasonChildren`)
        val related = JSONArray()
        if (type == "show") {
            val kids = answer.optJSONArray("children") ?: JSONArray()
            val seasons = (0 until kids.length()).mapNotNull { kids.optJSONObject(it) }.filter {
                it.optString("type") == "season" && !(com.servermanagerportal.mediaplayer.data.Js.number(it.opt("index")) == -1.0 || Regex("""^all\s+episodes$""", RegexOption.IGNORE_CASE).matches(it.optString("title").trim()))
            }.map { row ->
                JSONObject(row.toString()).also { r ->
                    if (!com.servermanagerportal.mediaplayer.data.Js.truthy(r.opt("thumb"))) r.put("thumb", item.opt("thumb"))
                }
            }
            if (seasons.isNotEmpty()) related.put(JSONObject().put("identifier", "seasons")
                .put("title", strings.t("common.seasonCount", mapOf("count" to seasons.size))).put("items", JSONArray(seasons)))
        }
        for (i in 0 until relatedRows.length()) related.put(relatedRows.get(i))
        val directedBy = strings.t("mediaPlayerPage.directedByNames", mapOf("names" to "{names}"))
        val extras = ItemExtras.derive(item, related, strings.t("mediaPlayerPage.castAndCrew"), "", device = dev)
        BrandLogo.data(context, item).takeIf { it.isNotEmpty() }?.let { extras.put("svc", JSONObject().put("url", "").put("data", it).put("color", true)) }
        val env = ItemChips.Env({ k, v -> strings.t(k, v) }, code, settings.optString("dateFormat", "long"))
        val onDeck = more?.optJSONObject("onDeck")
        val hdr = (if ((onDeck?.optJSONArray("mediaInfo")?.length() ?: 0) > 0) onDeck else item)?.optJSONArray("mediaInfo")
        val extraRows = answer.optJSONArray("extras") ?: more?.optJSONArray("extras") ?: JSONArray()
        extraRail(extraRows, strings)?.let { rail ->
            val rails = extras.optJSONArray("rails") ?: JSONArray()
            val at = (0 until rails.length()).firstOrNull { rails.getJSONObject(it).optString("kind") == "cast" }?.plus(1)
                ?: (0 until rails.length()).count { rails.getJSONObject(it).optBoolean("seasons") }
            val merged = JSONArray()
            for (i in 0 until rails.length()) { if (i == at) merged.put(rail); merged.put(rails.get(i)) }
            if (at >= rails.length()) merged.put(rail)
            extras.put("rails", merged)
        }
        // the page also marks a title that is on the Watchlist (its own request, same route). The first request after launch asks
        // plex.tv and took 4 s on the emulator: the quick first draw only reads what is already known, and the full build (which
        // follows at once) fetches and refreshes it, so a title never waits for plex.tv to appear.
        val onWatchlist = if (skipMore) watchlisted(key) else try {
            val guid = listOf("showPlexGuid", "plexGuid").map { Js.str(item.opt(it)) }.firstOrNull { it.startsWith("plex://") }.orEmpty()
            val own = if (guid.isEmpty()) null else routes.handle("/api/media-player/watchlist/state", "GET", "guid=" + java.net.URLEncoder.encode(guid, "UTF-8"), JSONObject(), groups)
                ?.takeIf { it.has("on") }?.optBoolean("on")
            if (own != null) { confirmed[key] = own; own } else {
            val wl = routes.handle("/api/media-player/watchlist", "GET", "", JSONObject(), groups)?.optJSONArray("items")
            val keys = (0 until (wl?.length() ?: 0)).mapNotNull { Js.str(wl!!.optJSONObject(it)?.opt("ratingKey")).takeIf { k -> k.isNotEmpty() } }.toSet()
            watchlistKeys = keys
            keys.contains(key) }
        } catch (_: Exception) { false }
        if (onWatchlist) item.put("watchlisted", true)
        android.util.Log.i("NativeNav", "build $key item=${tB - tA}ms more=${tC - tB}ms watchlist+rest=${System.currentTimeMillis() - tC}ms")
        extras.put("actionsInput", actionInput(item, answer.optJSONObject("onDeck") ?: onDeck, extraRows.length() > 0, settings, code))
        extras.put("chips", ItemChips.derive(item, hdr, 0, env))
        extras.put("pills", ItemChips.ratingPills(item.optJSONObject("ratings"), settings.optJSONObject("ratingSources")))
        com.servermanagerportal.mediaplayer.data.PlexRows.arrange(extras, item)
        extras.put("premiere", ItemChips.premiere(item, settings.optBoolean("showNewSeasonBadge"), env))
        val memory = com.servermanagerportal.mediaplayer.data.PlayerMemory(prefs, NativeUserData.dataPrefix())
        val versions = item.optJSONArray("versions")?.length() ?: 0
        val mediaIndex = memory.readVersionChoice(item.optString("ratingKey"), type, null, versions) ?: 0
        val (audio, sub) = selectedTracks(item, mediaIndex, settings, memory)
        extras.put("techSpec", ItemExtras.techSpec(item, audio, sub))
        extras.put("itemJson", item).put("hasAudio", audio != null)
        try { reviewThread?.join(2500) } catch (_: InterruptedException) { }
        try { discussionThread?.join(1500) } catch (_: InterruptedException) { }
        // reviews, then discussions: after the cast and the extras, ahead of the "more like this" shelves (a show's seasons stay first)
        val community = listOfNotNull(
            com.servermanagerportal.mediaplayer.data.CommunityReviews.rail(reviewGot[0].orEmpty(), strings.t("mediaPlayerPage.ratingsReviews"), strings),
            com.servermanagerportal.mediaplayer.data.CommunityReviews.discussionRail(discussionGot[0].orEmpty(), strings.t("mediaPlayerPage.discussions"), strings))
        if (community.isNotEmpty()) {
            val rails = extras.optJSONArray("rails") ?: JSONArray()
            val at = (0 until rails.length()).lastOrNull { rails.getJSONObject(it).optString("kind").let { k -> k == "cast" || k == "extra" } }?.plus(1)
                ?: (0 until rails.length()).count { rails.getJSONObject(it).optBoolean("seasons") }
            val merged = JSONArray()
            for (i in 0 until rails.length()) { if (i == at) community.forEach { merged.put(it) }; merged.put(rails.get(i)) }
            if (at >= rails.length()) community.forEach { merged.put(it) }
            extras.put("rails", merged)
        }
        return extras
    }

    /** An artist's or an album's page (the old page's music layout): art, facts and bio, a track list, and the albums as a square shelf. */
    private fun buildMusic(context: Context, key: String, serverId: String?, answer: JSONObject, item: JSONObject, type: String): JSONObject {
        val routes = routes(context)
        val q = if (serverId.isNullOrEmpty()) "" else "server=" + java.net.URLEncoder.encode(serverId, "UTF-8")
        val enc = java.net.URLEncoder.encode(key, "UTF-8").replace("+", "%20")
        val prefs = AppPrefs(context)
        val settings = NativeSettings(prefs).player()
        val locale = prefs.get(NativeUserData.dataPrefix() + "discoverUiLocale") ?: "en"
        val strings = Strings.forLocale(context, locale)
        val dev = device(context, settings.optBoolean("liteBillboard"))
        val t = { k: String, v: Map<String, Any?> -> strings.t(k, v) }
        val extras = JSONObject()
        // the backdrop is the artist's own art; an album's square cover would only be stretched, so an album without art shows none
        ItemImages.backdrop(Js.str(item.opt("art")), dev)?.takeIf { it.isNotEmpty() }?.let { extras.put("backdrop", it) }
        extras.put("title", Js.str(item.opt("title")))
        extras.put("summary", com.servermanagerportal.mediaplayer.data.MusicPage.shortSummary(Js.str(item.opt("summary"))))
        if (type == "album") Js.str(item.opt("parentTitle")).takeIf { it.isNotEmpty() }?.let { extras.put("heading", it) }
        val kids = answer.optJSONArray("children") ?: JSONArray()
        val children = (0 until kids.length()).mapNotNull { kids.optJSONObject(it) }
        val chips = ArrayList<String>()
        val rails = JSONArray()
        if (type == "artist") {
            val albums = children.filter { it.optString("type") == "album" }
            if (albums.isNotEmpty()) chips.add(t(if (albums.size == 1) "mediaPlayerPage.albumCount" else "mediaPlayerPage.albumCount_plural", mapOf("count" to albums.size)))
            com.servermanagerportal.mediaplayer.data.MusicPage.anniversary(albums)?.let { chips.add(it) }
            val facts = try { routes.handle("/api/media-player/item/$enc/artist-facts", "GET", q, JSONObject(), setOf("all")) ?: JSONObject() } catch (_: Exception) { JSONObject() }
            val first = albums.map { Js.number(it.opt("year")) }.filter { !it.isNaN() && it > 1900 }.minOrNull()?.toInt()
            chips.addAll(com.servermanagerportal.mediaplayer.data.MusicPage.factChips(facts, first))
            for (f in listOf("styles", "moods")) { val a = facts.optJSONArray(f); for (i in 0 until (a?.length() ?: 0)) chips.add(a!!.optString(i)) }
            val popular = try { routes.handle("/api/media-player/item/$enc/popular-tracks", "GET", q, JSONObject(), setOf("all"))?.optJSONArray("tracks") } catch (_: Exception) { null }
            val rows = (0 until (popular?.length() ?: 0)).mapNotNull { popular!!.optJSONObject(it) }
            if (rows.isNotEmpty()) extras.put("tracks", com.servermanagerportal.mediaplayer.data.MusicPage.trackRows(rows, true, t)).put("tracksTitle", strings.t("mediaPlayerPage.popularTracks"))
            if (albums.isNotEmpty()) rails.put(JSONObject().put("title", strings.t("mediaPlayerPage.albums")).put("kind", "poster").put("square", true).put("cards", JSONArray(albums.map { a ->
                JSONObject().put("key", Js.str(a.opt("ratingKey"))).put("title", Js.str(a.opt("title"))).put("sub", if (Js.truthy(a.opt("year"))) Js.str(a.opt("year")) else "")
                    .put("img", ItemImages.card(a) ?: "").put("watched", false) })))
        } else {
            val tracks = children.filter { it.optString("type") == "track" }
            if (Js.truthy(item.opt("year"))) chips.add(Js.str(item.opt("year")))
            val len = com.servermanagerportal.mediaplayer.data.MusicPage.duration(tracks.sumOf { Js.number(it.opt("durationMs")).let { d -> if (d.isNaN()) 0.0 else d } })
            if (len.isNotEmpty()) chips.add(len)
            if (tracks.isNotEmpty()) chips.add(t(if (tracks.size == 1) "mediaPlayerPage.trackCount" else "mediaPlayerPage.trackCount_plural", mapOf("count" to tracks.size)))
            com.servermanagerportal.mediaplayer.data.MusicPage.anniversary(listOf(item), own = true)?.let { chips.add(it) }
            if (tracks.isNotEmpty()) extras.put("tracks", com.servermanagerportal.mediaplayer.data.MusicPage.trackRows(tracks, false, t)).put("tracksTitle", strings.t("mediaPlayerPage.tracks"))
        }
        extras.put("rails", rails)
        extras.put("chips", JSONArray(chips.map { JSONObject().put("l", it) }))
        extras.put("pills", JSONArray())
        extras.put("actionsInput", actionInput(item, null, false, settings, Strings.match(locale)))
        extras.put("itemJson", item)
        return extras
    }

    /** The phone title page's text data for a movie / show, from Kotlin's own loads (null for other types). */
    fun phoneData(context: Context, key: String, serverId: String?): JSONObject? =
        phoneInputs(context, key, serverId)?.let { com.servermanagerportal.mediaplayer.data.PhoneTitleData.derive(it) }

    /** What the phone title page is derived from (see `PhoneTitleData`), or null for a type it does not draw. */
    fun phoneInputs(context: Context, key: String, serverId: String?, skipMore: Boolean = false): com.servermanagerportal.mediaplayer.data.PhoneTitleData.Inputs? {
        val routes = routes(context)
        val q = if (serverId.isNullOrEmpty()) "" else "server=" + java.net.URLEncoder.encode(serverId, "UTF-8")
        val enc = java.net.URLEncoder.encode(key, "UTF-8").replace("+", "%20")
        val groups = setOf("all")
        // the page's two answers are asked together: the title, and the related / extras shelves
        var moreAnswer: JSONObject? = null
        val p0 = System.currentTimeMillis()
        val moreThread = Thread { moreAnswer = try { routes.handle("/api/media-player/item/$enc/more", "GET", q, JSONObject(), groups) } catch (_: Exception) { null }; android.util.Log.i("PhoneNav", "more route ${System.currentTimeMillis() - p0}ms") }
        if (!skipMore) moreThread.start()
        val answer = routes.handle("/api/media-player/item/$enc", "GET", q, JSONObject(), groups)
        android.util.Log.i("PhoneNav", "item route ${System.currentTimeMillis() - p0}ms")
        val item = answer?.optJSONObject("item")
        val type = item?.optString("type").orEmpty()
        if (answer == null || item == null || (type != "movie" && type != "show" && type != "season" && type != "episode")) return null
        if (!skipMore) moreThread.join()
        val more = moreAnswer
        val prefs = AppPrefs(context)
        val settings = NativeSettings(prefs).player()
        val locale = prefs.get(NativeUserData.dataPrefix() + "discoverUiLocale") ?: "en"
        val strings = Strings.forLocale(context, locale)
        val state = MirroredPlexState(prefs)
        val memory = com.servermanagerportal.mediaplayer.data.PlayerMemory(prefs, NativeUserData.dataPrefix())
        val mediaIndex = memory.readVersionChoice(item.optString("ratingKey"), type, null, item.optJSONArray("versions")?.length() ?: 0) ?: 0
        val (audio, sub) = selectedTracks(item, mediaIndex, settings, memory)
        val kids = answer.optJSONArray("children") ?: JSONArray()
        val seasons = if (type == "show") (0 until kids.length()).mapNotNull { kids.optJSONObject(it) }.filter {
            it.optString("type") == "season" && !(Js.number(it.opt("index")) == -1.0 || Regex("""^all\s+episodes$""", RegexOption.IGNORE_CASE).matches(it.optString("title").trim()))
        }.map { row -> JSONObject(row.toString()).also { r -> if (!Js.truthy(r.opt("thumb"))) r.put("thumb", item.opt("thumb")) } } else emptyList()
        val onDeck = answer.optJSONObject("onDeck") ?: more?.optJSONObject("onDeck")
        // a season lists its episodes; a show with a single season (and "skip single season" on) lists that season's episodes
        fun episodesOf(a: JSONObject?) = (0 until (a?.optJSONArray("children")?.length() ?: 0)).mapNotNull { a!!.optJSONArray("children")!!.optJSONObject(it) }.filter { it.optString("type") == "episode" }
        var episodes = if (type == "season") episodesOf(answer) else emptyList()
        if (type == "show" && settings.optBoolean("skipSingleSeason") && seasons.size == 1 && seasons[0].optString("ratingKey").isNotEmpty()) {
            val sk = java.net.URLEncoder.encode(seasons[0].optString("ratingKey"), "UTF-8").replace("+", "%20")
            episodes = episodesOf(routes.handle("/api/media-player/item/$sk", "GET", q, JSONObject(), groups))
        }
        val long = { o: JSONObject, f: String -> Js.number(o.opt(f)).let { if (it.isNaN()) 0L else it.toLong() } }
        val offer = com.servermanagerportal.mediaplayer.PlayerLauncher.shouldOfferResume(long(item, "viewOffsetMs"), long(item, "durationMs"), Js.truthy(item.opt("watched")))
        val inputs = com.servermanagerportal.mediaplayer.data.PhoneTitleData.Inputs(
            item, onDeck, more?.optJSONArray("related") ?: JSONArray(), (answer.optJSONArray("extras")?.takeIf { it.length() > 0 } ?: more?.optJSONArray("extras") ?: JSONArray()), seasons, settings, strings,
            ItemChips.Env({ k, v -> strings.t(k, v) }, Strings.match(locale), settings.optString("dateFormat", "long")),
            device(context, settings.optBoolean("liteBillboard")), state.allServers(), audio, sub, mediaIndex, offer, if (settings.optString("episodeOrder", "oldest") == "newest") episodes.reversed() else episodes)
        return inputs
    }

    /** The "Extras" shelf (trailers and the like) of a movie / show page: `extraCards` of the page. */
    fun extraRail(rows: JSONArray, strings: Strings): JSONObject? {
        val cards = JSONArray()
        for (i in 0 until rows.length()) {
            val x = rows.optJSONObject(i) ?: continue
            val kind = com.servermanagerportal.mediaplayer.data.Js.str(x.opt("extraType")).lowercase().let { e -> e == "1" || e == "trailer" } ||
                com.servermanagerportal.mediaplayer.data.Js.str(x.opt("extraSubtype")).lowercase().contains("trailer")
            val label = if (kind) strings.t("mediaPlayerPage.trailer") else com.servermanagerportal.mediaplayer.data.Js.str(if (com.servermanagerportal.mediaplayer.data.Js.truthy(x.opt("extraSubtype"))) x.opt("extraSubtype") else x.opt("type"))
            val dur = if (com.servermanagerportal.mediaplayer.data.Js.truthy(x.opt("durationMs"))) com.servermanagerportal.mediaplayer.data.ItemChips.duration(x.opt("durationMs")).let { if (it.isEmpty()) "" else " · $it" } else ""
            cards.put(JSONObject().put("key", com.servermanagerportal.mediaplayer.data.Js.str(x.opt("ratingKey")))
                .put("img", ItemImages.person(com.servermanagerportal.mediaplayer.data.Js.str(x.opt("thumb"))) ?: "")
                .put("title", com.servermanagerportal.mediaplayer.data.Js.str(x.opt("title"))).put("sub", label + dur).put("trailer", kind))
        }
        return if (cards.length() == 0) null else JSONObject().put("title", "Extras").put("kind", "extra").put("cards", cards)
    }

    /** The facts `ItemActions.actionsFor` needs for a movie / show page, from Kotlin's own data (the page's `shadowActionsInput`). */
    fun actionInput(item: JSONObject, onDeck: JSONObject?, hasExtras: Boolean, settings: JSONObject, locale: String): JSONObject {
        val type = item.optString("type")
        val watchedLeaves = Js.number(item.opt("viewedLeafCount")).let { if (it.isNaN()) 0.0 else it }
        val totalLeaves = Js.number(item.opt("leafCount")).let { if (it.isNaN()) 0.0 else it }
        val showFullyWatched = Js.truthy(item.opt("watched")) || (totalLeaves > 0 && watchedLeaves >= totalLeaves)
        val target = onDeck ?: item
        fun long(o: JSONObject, f: String) = Js.number(o.opt(f)).let { if (it.isNaN()) 0L else it.toLong() }
        val resume = if (type == "show" || type == "season") !showFullyWatched && watchedLeaves > 0
            else com.servermanagerportal.mediaplayer.PlayerLauncher.shouldOfferResume(long(item, "viewOffsetMs"), long(item, "durationMs"), Js.truthy(item.opt("watched")))
        return JSONObject().put("type", type).put("canPlay", Js.truthy(item.opt("canPlay"))).put("onDeck", onDeck != null)
            .put("watched", Js.truthy(item.opt("watched"))).put("watchlisted", Js.truthy(item.opt("watchlisted")))
            .put("viewedLeafCount", watchedLeaves.toLong()).put("leafCount", totalLeaves.toLong()).put("itemWatched", Js.truthy(item.opt("watched")))
            .put("resumeOffered", resume).put("playTargetDurationMs", long(target, "durationMs")).put("playTargetViewOffsetMs", long(target, "viewOffsetMs"))
            .put("hasTrailer", hasExtras).put("showPlaylists", settings.optBoolean("showPlaylists"))
            .put("watchTogetherAvailable", type != "album" && type != "artist" && type != "track").put("busy", false).put("tv", true).put("locale", locale)
    }

    private fun subtitleDefault(rows: List<JSONObject>, mode: String, burn: String): JSONObject? {
        val value = mode.ifEmpty { "forced" }
        if (value == "off" || rows.isEmpty()) return null
        val text = rows.filter { !com.servermanagerportal.mediaplayer.data.PlayService.subtitleCodecNeedsBurn(it.opt("codec"), burn.ifEmpty { "auto" }, native = true) }
        fun forced(r: JSONObject) = r.optBoolean("forced")
        if (value == "forced") return text.firstOrNull { forced(it) } ?: rows.firstOrNull { forced(it) }
        return text.firstOrNull { !forced(it) } ?: rows.firstOrNull { !forced(it) } ?: text.firstOrNull() ?: rows.firstOrNull()
    }

    /** The audio / subtitle track the movie page's chips describe: the saved choice for this title, else Plex's pick, else the Subtitles setting (the page's `useEffect`). */
    fun selectedTracks(item: JSONObject, mediaIndex: Int, settings: JSONObject, memory: com.servermanagerportal.mediaplayer.data.PlayerMemory): Pair<JSONObject?, JSONObject?> {
        val infos = item.optJSONArray("mediaInfo") ?: JSONArray()
        if (infos.length() == 0) return null to null
        val media = infos.optJSONObject(Math.min(Math.max(0, mediaIndex), infos.length() - 1)) ?: infos.optJSONObject(0)
        val part = media?.optJSONArray("parts")?.optJSONObject(0) ?: return null to null
        fun rows(name: String): List<JSONObject> = part.optJSONArray(name)?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } }.orEmpty()
            .filter { com.servermanagerportal.mediaplayer.data.Js.truthy(it.opt("id")) }
        val audioRows = rows("audio")
        val subRows = rows("subtitles")
        val preferredAudio = audioRows.firstOrNull { it.optBoolean("selected") } ?: audioRows.firstOrNull()
        val preferredSub = subRows.firstOrNull { it.optBoolean("selected") } ?: subtitleDefault(subRows, settings.optString("subtitleMode", "forced"), settings.optString("burnSubtitles", "auto"))
        val saved = memory.readAvChoice(item.optString("grandparentRatingKey").ifEmpty { item.optString("parentRatingKey") }, item.optString("ratingKey"))
        val resolved = memory.resolve(saved, com.servermanagerportal.mediaplayer.data.PlayerMemory.tracks(JSONArray(audioRows)), com.servermanagerportal.mediaplayer.data.PlayerMemory.tracks(JSONArray(subRows)))
        val audioId = resolved["audioStreamId"]?.takeIf { it.isNotEmpty() } ?: preferredAudio?.opt("id")?.let { com.servermanagerportal.mediaplayer.data.Js.str(it) }.orEmpty()
        val subId = resolved["subtitleStreamId"] ?: preferredSub?.opt("id")?.let { com.servermanagerportal.mediaplayer.data.Js.str(it) }.orEmpty()
        val audio = audioRows.firstOrNull { com.servermanagerportal.mediaplayer.data.Js.str(it.opt("id")) == audioId } ?: audioRows.firstOrNull()
        val sub = subRows.firstOrNull { com.servermanagerportal.mediaplayer.data.Js.str(it.opt("id")) == subId }
        return audio to sub
    }

    /** Differences between the self-built extras and the page's, one short line each. */
    fun diff(own: JSONObject, page: JSONObject): List<String> {
        val ownRails = own.optJSONArray("rails") ?: JSONArray()
        val ownExtra = (0 until ownRails.length()).mapNotNull { ownRails.optJSONObject(it) }.firstOrNull { it.optString("kind") == "extra" }
        val ownPlain = JSONObject(own.toString()).also { o -> o.put("rails", JSONArray((0 until ownRails.length()).map { ownRails.get(it) }.filter { (it as JSONObject).optString("kind") != "extra" })) }
        val out = ArrayList<String>(ItemExtras.diff(ownPlain, page))
        val pageRails = page.optJSONArray("rails") ?: JSONArray()
        val pageExtra = (0 until pageRails.length()).mapNotNull { pageRails.optJSONObject(it) }.firstOrNull { it.optString("kind") == "extra" }
        fun cardsText(r: JSONObject?) = (0 until (r?.optJSONArray("cards")?.length() ?: 0)).map { r!!.getJSONArray("cards").getJSONObject(it).let { c -> "${c.optString("key")}|${c.optString("title")}|${c.optString("sub")}|${c.optString("img")}" } }
        if (cardsText(ownExtra) != cardsText(pageExtra)) out.add("extras shelf own=${cardsText(ownExtra).take(2)} page=${cardsText(pageExtra).take(2)}")
        val ownIn = own.optJSONObject("actionsInput"); val pageIn = page.optJSONObject("actionsInput")
        if (ownIn != null && pageIn != null) for (f in listOf("type", "canPlay", "onDeck", "watched", "watchlisted", "viewedLeafCount", "leafCount", "itemWatched", "resumeOffered", "playTargetDurationMs", "playTargetViewOffsetMs", "hasTrailer", "showPlaylists", "watchTogetherAvailable"))
            if (ownIn.opt(f).toString() != pageIn.opt(f).toString()) out.add("action input $f own=${ownIn.opt(f)} page=${pageIn.opt(f)}")
        out.addAll(ItemChips.diff(own.optJSONArray("chips") ?: JSONArray(), page.optJSONArray("chips")))
        out.addAll(ItemChips.pillsDiff(own.optJSONArray("pills") ?: JSONArray(), page.optJSONArray("pills")))
        if (own.optString("premiere") != page.optString("premiere")) out.add("premiere own='${own.optString("premiere")}' page='${page.optString("premiere")}'")
        out.addAll(ItemExtras.techDiff(own.optJSONObject("techSpec") ?: JSONObject(), page.optJSONObject("techSpec")))
        return out
    }

}
