package com.servermanagerportal.mediaplayer.data

import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/** The player settings Home reads (`readPlayerSetting`, `readHeroConfig`), handed in so Home needs no settings store yet. */
data class HomeSettings(
    val continueWatchingSort: String = "plex",
    val homeLibraryPicks: Map<String, Boolean> = emptyMap(),
    val continueWatchingSeasonPoster: Boolean = false,
    /** `document.documentElement.dataset.phone === '1'`: phone links get longer timeouts. */
    val phone: Boolean = false,
    /** Settings library order (`libraryNavOrder`); [LibraryNavOrder] normalises it. */
    val libraryNavOrder: List<String> = emptyList(),
    /** Settings: Mix libraries of the same type. Off (default): Plex's one Recently Added row per type becomes one row per library. */
    val mixLibraries: Boolean = false,
)

/** What earlier loads learned about collections (hero label, random order, labels, library). Filled by the enrichment layer. */
class HeroRowCache {
    val hero = ConcurrentHashMap<String, Boolean>()
    val random = ConcurrentHashMap<String, Boolean>()
    val labels = ConcurrentHashMap<String, List<String>>()
    val section = ConcurrentHashMap<String, String>()

    /** What the cache has learned, as JSON text, so a later run starts with it (the JS kept the same four maps in localStorage). */
    fun toJson(): String {
        val o = JSONObject()
        for ((k, v) in hero) o.put(k, JSONObject().put("hero", v).put("random", random[k] == true).put("labels", org.json.JSONArray(labels[k] ?: emptyList<String>())).put("section", section[k] ?: ""))
        return o.toString()
    }

    /** Loads [toJson] text; entries already learned this run win. Unreadable text changes nothing. */
    fun restore(json: String?) {
        val o = try { JSONObject(json ?: return) } catch (_: Exception) { return }
        for (k in o.keys()) {
            val e = o.optJSONObject(k) ?: continue
            if (hero.containsKey(k)) continue
            val l = e.optJSONArray("labels")
            hero[k] = e.optBoolean("hero"); random[k] = e.optBoolean("random"); section[k] = e.optString("section")
            labels[k] = (0 until (l?.length() ?: 0)).map { l!!.optString(it) }
        }
    }
}

/** The full-pass steps that follow the pins (layer 5): thin Recently Added refill, hero cover art, because-you-watched. */
interface HomeEnrichment {
    fun enrichThinRecentHubs(hubs: List<JSONObject>, sections: List<JSONObject>): List<JSONObject> = hubs
    /** Quick pass: fill thin Recently Added groups from what a full read found earlier (nothing is fetched). */
    fun fillThinRecentFromCache(hubs: List<JSONObject>): List<JSONObject> = hubs
    /** `stampHeroRows` fetching half: learn each collection's labels / order / library into the [HeroRowCache]. */
    fun fillHeroCaches(hubs: List<JSONObject>) {}
    fun heroArt(hubs: List<JSONObject>): List<JSONObject> = hubs
    fun backgroundRows(pinHubs: List<JSONObject>, continueItems: List<JSONObject>, onDone: (List<JSONObject>) -> Unit) {}

    companion object { val None = object : HomeEnrichment {} }
}

class HomeResult(val server: PlexServer, val hubs: List<JSONObject>, val onDeck: List<JSONObject>, val sections: List<JSONObject>, val partial: Boolean) {
    fun toJson(): JSONObject = JSONObject()
        .put("server", JSONObject().put("id", server.id).put("name", server.name).put("uri", server.uri))
        .put("hubs", JSONArray(hubs)).put("onDeck", JSONArray(onDeck)).put("sections", JSONArray(sections))
        .put("recentByLibrary", JSONArray()).put("partial", partial).put("becauseAttached", true)
}

/** `loadServerHome`: one server's Home rows. Everything time- or setting-dependent is passed in, so it can be tested. */
class HomeLoader(
    private val client: PlexClient,
    private val server: PlexServer,
    private val many: Boolean,
    private val settings: HomeSettings = HomeSettings(),
    private val heroCache: HeroRowCache = HeroRowCache(),
    private val enrichment: HomeEnrichment = HomeEnrichment.None,
    private val now: () -> Long = System::currentTimeMillis,
    private val shuffler: (List<JSONObject>) -> List<JSONObject> = { it.shuffled() },
) {
    companion object {
        const val HOME_PIN_CACHE_MS = 3 * 60_000L
        private val pinCache = ConcurrentHashMap<String, Pair<Long, List<JSONObject>>>()
        fun clearCaches() = pinCache.clear()
        private val heroLabelRe = Regex("^(hero|heros|heroes)$", RegexOption.IGNORE_CASE)
    }

    private val seasonPoster = settings.continueWatchingSeasonPoster
    private val builder = HomeHubBuilder(server, many, seasonPoster, shuffler)
    private val filler = HomeHubFiller(client, server, many, seasonPoster, shuffler)
    private val cw = ContinueWatching(client, server, many, seasonPoster, now)
    private val mapper = PlexItemMapper(server)

    private class Answer(val data: JSONObject?, val answered: Boolean)

    private fun pms(path: String, timeoutMs: Int): JSONObject? = try { client.pms(path, server, timeoutMs) } catch (_: Exception) { null }
    private fun ask(path: String, timeoutMs: Int): Answer = try { Answer(client.pms(path, server, timeoutMs), true) } catch (_: Exception) { Answer(null, false) }
    private fun hubsOf(a: Answer): List<JSONObject> = if (a.answered) Js.list(PlexClient.containerOf(a.data).opt("Hub")) else emptyList()
    private fun items(hub: JSONObject) = Js.list(hub.opt("items"))
    private fun hubsData(hubs: List<JSONObject>) = JSONObject().put("MediaContainer", JSONObject().put("Hub", JSONArray(hubs)))

    // ---- hero row flags (applyHeroRowFlags) -----------------------------------------------------------

    private fun stampItemsWithSection(items: List<JSONObject>, sectionId: String): List<JSONObject> {
        if (sectionId.isEmpty() || items.isEmpty()) return items
        return items.map { item ->
            if (builder.bareSectionId(item.opt("librarySectionID")).isNotEmpty()) item
            else JSONObject(item.toString()).put("librarySectionID", sectionId)
        }
    }

    fun applyHeroRowFlags(hubs: List<JSONObject>): List<JSONObject> = hubs.map { hub ->
        val id = Js.str(hub.opt("collectionRatingKey"))
        val cacheKey = if (id.isNotEmpty()) "${server.id}:$id" else ""
        val labels = if (cacheKey.isNotEmpty()) heroCache.labels[cacheKey] else null
        val sectionId = (if (cacheKey.isNotEmpty()) heroCache.section[cacheKey] else null)?.ifEmpty { null }
            ?: builder.bareSectionId(hub.opt("librarySectionID"))
        val hero = cacheKey.isNotEmpty() && (heroCache.hero[cacheKey] == true || (labels ?: emptyList()).any { heroLabelRe.matches(it.trim()) })
        val random = Js.truthy(hub.opt("randomOrder")) || (cacheKey.isNotEmpty() && heroCache.random[cacheKey] == true)
        if (!hero && !random && labels.isNullOrEmpty() && sectionId.isEmpty()) return@map hub
        val next = JSONObject(hub.toString())
        if (!labels.isNullOrEmpty()) next.put("labels", JSONArray(labels))
        if (sectionId.isNotEmpty()) next.put("librarySectionID", sectionId)
        val before = items(hub)
        val stamped = stampItemsWithSection(before, sectionId)
        if (hub.opt("items") is JSONArray && stamped.indices.any { stamped[it] !== before[it] }) next.put("items", JSONArray(stamped))
        if (hero) next.put("heroRow", true)
        if (random) next.put("randomOrder", true)
        if (random && Js.truthy(next.opt("hubKey"))) next.put("hubKey", builder.withPlexSortParam(Js.str(next.opt("hubKey")), "random"))
        val its = items(next)
        if (random && its.size > 1) next.put("items", JSONArray(shuffler(its)))
        next
    }

    // ---- the load --------------------------------------------------------------------------------------

    fun load(full: Boolean = false): HomeResult {
        val shellQuery = "count=40&includeGuids=1"
        val metaQuery = "count=24&includeMeta=1&includeGuids=1"
        val phone = settings.phone
        val pinMs = if (full) 45000 else if (phone) 8000 else 3500
        val pool = Executors.newFixedThreadPool(8)
        val shellPromoted: Answer
        val shellHome: Answer
        val metaPromoted: Answer
        val metaHome: Answer
        val onDeckData: JSONObject?
        val sectionsRaw: JSONObject?
        val plexContinueData: JSONObject?
        val allHubsFuture: java.util.concurrent.Future<Answer>
        try {
            allHubsFuture = pool.submit<Answer> { ask("/hubs?$shellQuery", pinMs) }
            val f1 = pool.submit<Answer> { ask("/hubs/promoted?$shellQuery", pinMs) }
            val f2 = pool.submit<Answer> { ask("/hubs/home?$shellQuery", pinMs) }
            val f3 = pool.submit<Answer> { ask("/hubs/promoted?$metaQuery", pinMs) }
            val f4 = pool.submit<Answer> { ask("/hubs/home?$metaQuery", pinMs) }
            val f5 = pool.submit<JSONObject?> { pms("/library/onDeck?X-Plex-Container-Size=24", if (phone) 15000 else 8000) }
            val f6 = pool.submit<JSONObject?> { pms("/library/sections", if (full) 8000 else 4000) }
            val f7 = pool.submit<JSONObject?> { pms(ContinueWatching.PATH, if (full) 20000 else if (phone) 15000 else 8000) }
            shellPromoted = f1.get(); shellHome = f2.get(); metaPromoted = f3.get(); metaHome = f4.get()
            onDeckData = f5.get(); sectionsRaw = f6.get(); plexContinueData = f7.get()
        } finally {
            pool.shutdown()
        }

        val primaryShells = HomeHubs.uniqueHubShells(hubsOf(metaPromoted), hubsOf(metaHome), hubsOf(shellPromoted), hubsOf(shellHome))
        fun isPinShell(hub: JSONObject): Boolean {
            val identity = JSONObject().put("identifier", Js.str(Js.first(hub.opt("hubIdentifier"), hub.opt("key")))).put("title", Js.str(hub.opt("title")))
            return !HomeHubs.continueHub(identity) && !HomeHubs.becauseHub(identity)
        }
        val primaryHasPins = primaryShells.any { isPinShell(it) }
        val allHubs = if (primaryHasPins) Answer(null, false) else allHubsFuture.get()
        val pinShells = if (primaryHasPins) primaryShells else HomeHubs.uniqueHubShells(primaryShells, hubsOf(allHubs))
        val pinDirectoryAnswered = shellPromoted.answered || shellHome.answered || metaPromoted.answered || metaHome.answered || allHubs.answered

        var hubs: List<JSONObject> = emptyList()
        val pinHit = if (full) null else pinCache[server.id]
        if (pinHit != null && now() - pinHit.first < HOME_PIN_CACHE_MS && pinHit.second.any { HomeHubs.realPinnedHub(it) }) {
            hubs = pinHit.second
        } else if (!full) {
            hubs = builder.hubsFrom(hubsData(pinShells))
        } else if (pinShells.isNotEmpty()) {
            hubs = filler.pinnedHubs(hubsData(pinShells))
            if (hubs.any { HomeHubs.realPinnedHub(it) }) pinCache[server.id] = now() to hubs
        }
        if (full && pinDirectoryAnswered && !hubs.any { HomeHubs.contentHomeHub(it) }) {
            hubs = HomeHubs.mergeHomeHubs(hubs, filler.loadRecentFallbackHubs(sectionsRaw))
        } else if (!full && !pinDirectoryAnswered && pinHit == null && !hubs.any { HomeHubs.contentHomeHub(it) }) {
            hubs = try { HomeHubs.mergeHomeHubs(hubs, filler.loadRecentFallbackHubs(sectionsRaw)) } catch (_: Exception) { hubs }
        }
        hubs = HomeHubs.uniquifyHubs(hubs)
        hubs = HomeLibraries.apply(hubs, settings.homeLibraryPicks, server.id)
        hubs = applyHeroRowFlags(hubs)

        val onDeckRows = mapper.mapList(onDeckData)
        val onDeck = (0 until onDeckRows.length()).map { builder.asContinueWatchingItem(onDeckRows.getJSONObject(it), seasonPoster) }
        val watchingHubs = hubs.filter { HomeHubs.continueHub(it) }
        fun label(h: JSONObject) = "${Js.str(h.opt("identifier"))} ${Js.str(h.opt("title"))}"
        val continueRe = Regex("continue", RegexOption.IGNORE_CASE)
        val onDeckRe = Regex("ondeck|on\\s*deck", RegexOption.IGNORE_CASE)
        val primary = watchingHubs.firstOrNull { continueRe.containsMatchIn(label(it)) && !onDeckRe.containsMatchIn(label(it)) }
            ?: watchingHubs.firstOrNull()
        fun digits(v: Any?) = Js.str(v).replace(Regex("\\D"), "")
        fun showKey(item: JSONObject): String {
            val type = Js.str(item.opt("type"))
            if (type == "episode") digits(item.opt("grandparentRatingKey")).takeIf { it.isNotEmpty() }?.let { return "show:$it" }
            if (type == "season") digits(item.opt("parentRatingKey")).takeIf { it.isNotEmpty() }?.let { return "show:$it" }
            return "item:${Js.str(item.opt("ratingKey"))}"
        }
        val plexContinue = cw.plexContinueWatchingItems(plexContinueData)
        val refreshed = mutableListOf<List<JSONObject>>()
        if (plexContinue.isNotEmpty()) refreshed.add(plexContinue)
        else watchingHubs.map { items(it) }.filter { it.isNotEmpty() }.forEach { refreshed.add(it) }
        if (plexContinue.isEmpty() && onDeck.isNotEmpty()) refreshed.add(onDeck)
        val seen = HashSet<String>()
        val weeks = cw.onDeckWeeks()
        val watchingList = ContinueWatching.withinOnDeckWeeks(refreshed.flatten(), weeks, now()).filter { item ->
            val key = showKey(item)
            val type = Js.str(item.opt("type"))
            if (type == "track" || type == "album" || type == "artist") return@filter false
            if (!Js.truthy(item.opt("ratingKey")) || key in seen) return@filter false
            seen.add(key)
            true
        }
        val merged = cw.stampShowLatestAired(watchingList, settings.continueWatchingSort, full)
        val continueRaw = if (merged.isNotEmpty()) merged else ContinueWatching.withinOnDeckWeeks(onDeck, weeks, now())
        val continueItems = if (full && continueRaw.isNotEmpty()) {
            try { cw.refreshContinueEpisodeThumbs(continueRaw) } catch (_: Exception) { continueRaw }
        } else continueRaw
        hubs = hubs.filter { !HomeHubs.continueHub(it) }
        if (continueItems.isNotEmpty()) {
            val hubKey = if (plexContinue.isNotEmpty()) {
                if (many) "${server.id}::/hubs/continueWatching/items" else "/hubs/continueWatching/items"
            } else {
                Js.first(primary?.opt("hubKey"))?.let { Js.str(it) } ?: (if (many) "${server.id}::/library/onDeck" else "/library/onDeck")
            }
            val row = JSONObject()
                .put("title", Js.first(primary?.opt("title"))?.let { Js.str(it) } ?: "Continue Watching")
                .put("identifier", Js.first(primary?.opt("identifier"))?.let { Js.str(it) } ?: "home.continue")
                .put("items", JSONArray(continueItems))
                .put("hubKey", hubKey)
                .put("collectionRatingKey", JSONObject.NULL)
                .put("serverId", server.id)
            hubs = listOf(row) + hubs
        }
        val sections = client.mapSections(sectionsRaw).map { s ->
            JSONObject().put("key", if (many) "${server.id}::${s.key}" else s.key).put("title", s.title).put("type", s.type)
                .put("agent", s.agent).put("serverId", server.id).put("serverName", server.name)
        }
        val hydratedContinue = hubs.firstOrNull { HomeHubs.continueHub(it) }?.let { items(it) } ?: continueItems
        if (!full) {
            try { hubs = enrichment.fillThinRecentFromCache(hubs) } catch (ex: Exception) { com.servermanagerportal.mediaplayer.SpLog.swallowed(ex) }
        }
        if (full) {
            try { hubs = enrichment.enrichThinRecentHubs(hubs, sections) } catch (ex: Exception) { com.servermanagerportal.mediaplayer.SpLog.swallowed(ex) }
            try {
                enrichment.fillHeroCaches(hubs)
                hubs = enrichment.heroArt(applyHeroRowFlags(hubs))
            } catch (ex: Exception) { com.servermanagerportal.mediaplayer.SpLog.swallowed(ex) }
            if (hubs.any { HomeHubs.realPinnedHub(it) }) pinCache[server.id] = now() to hubs
            enrichment.backgroundRows(hubs, continueItems) { next -> pinCache[server.id] = now() to next }
        }
        return HomeResult(server, hubs, hydratedContinue, sections, !full)
    }
}
