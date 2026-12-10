package com.servermanagerportal.mediaplayer.data

import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Callable
import java.util.concurrent.Executors

/**
 * `GET /libraries/{key}/home` (a library's Recommended page), ported from plexDirect.ts: the library's own pinned hubs
 * (`/hubs/sections/{id}`, with the plain request as the fallback), Continue Watching narrowed to this library from Plex's
 * merged hub (else the section On Deck, else the pin's own continue hub), and a collapsed Recently Added when the library
 * pinned nothing. `fast=1` skips the hero labels, cover art and brand lookups (the app asks again for the full answer).
 * Built from the same pieces as Home: [HomeHubFiller], [ContinueWatching], [HeroEnrichment] and [HomeLoader.applyHeroRowFlags].
 */
class LibraryHome(
    private val client: PlexClient,
    private val server: PlexServer,
    private val many: Boolean,
    private val settings: HomeSettings,
    private val heroCache: HeroRowCache,
    private val enrichment: HeroEnrichment,
    private val now: () -> Long = System::currentTimeMillis,
    private val shuffler: (List<JSONObject>) -> List<JSONObject> = { it.shuffled() },
) {
    companion object {
        private const val HUBS_TIMEOUT_MS = 40_000
        private val pool = Executors.newCachedThreadPool { r -> Thread(r).apply { isDaemon = true } }
    }

    private val seasonPoster = settings.continueWatchingSeasonPoster
    private val builder = HomeHubBuilder(server, many, seasonPoster, shuffler)
    private val filler = HomeHubFiller(client, server, many, seasonPoster, shuffler)
    private val cw = ContinueWatching(client, server, many, seasonPoster, now)
    private val mapper = PlexItemMapper(server)
    private val flags = HomeLoader(client, server, many, settings, heroCache, HomeEnrichment.None, now, shuffler)

    private class Answer(val data: JSONObject?, val answered: Boolean)

    private fun enc(s: String) = java.net.URLEncoder.encode(s, "UTF-8").replace("+", "%20")
    private fun ask(path: String, timeoutMs: Int): Answer = try { Answer(client.pms(path, server, timeoutMs), true) } catch (_: Exception) { Answer(null, false) }
    private fun pms(path: String, timeoutMs: Int): JSONObject? = try { client.pms(path, server, timeoutMs) } catch (_: Exception) { null }
    private fun items(hub: JSONObject) = Js.list(hub.opt("items"))
    private fun listPath(section: String, tail: String) = if (many) "${server.id}::/library/sections/$section/$tail" else "/library/sections/$section/$tail"

    fun load(section: String, fast: Boolean): JSONObject {
        val sectionsF = pool.submit(Callable { pms("/library/sections", 8000) })
        val requestedF = pool.submit(Callable { ask("/hubs/sections/${enc(section)}?includeMeta=1&includeGuids=1&count=18", HUBS_TIMEOUT_MS) })
        val onDeckF = pool.submit(Callable { pms("/library/sections/${enc(section)}/onDeck?X-Plex-Container-Size=24", 8000) })
        val plexContinueF = pool.submit(Callable { pms(ContinueWatching.PATH, 8000) })
        val sectionRow = client.mapSections(sectionsF.get()).firstOrNull { it.key == section }
        val title = sectionRow?.title ?: "Library"
        val type = sectionRow?.type ?: "movie"
        fun answer(hubs: List<JSONObject>, fastFlag: Boolean = false) = JSONObject().put("title", title).put("type", type).also { if (fastFlag) it.put("fast", true) }.put("hubs", JSONArray(hubs))

        val requested = requestedF.get()
        var hubs = if (requested.answered) filler.sectionPinnedHubs(requested.data, type) else emptyList()
        if (hubs.none { HomeHubs.contentHomeHub(it) } && !requested.answered) {
            val plain = ask("/hubs/sections/${enc(section)}?includeGuids=1&count=18", HUBS_TIMEOUT_MS)
            if (plain.answered) {
                val retry = filler.sectionPinnedHubs(plain.data, type)
                if (retry.any { HomeHubs.contentHomeHub(it) } || retry.size > hubs.size) hubs = retry
            }
        }
        val metaAnswered = requested.answered
        val onDeckData = onDeckF.get()
        val pinnedType = LibraryBrowse.sectionAllType(sectionRow?.type ?: "")
        if (metaAnswered && hubs.none { HomeHubs.contentHomeHub(it) } && pinnedType.isNotEmpty()) {
            val recent = filler.loadCollapsedRecentlyAdded(section, "recentlyAdded", "Recently Added")
            if (recent.isNotEmpty()) hubs = HomeHubs.uniquifyHubs(hubs + recentHub(section, recent))
        }
        val plexContinue = cw.plexContinueWatchingItems(plexContinueF.get())
        val onDeckRows = mapper.mapList(onDeckData)
        val onDeckItems = (0 until onDeckRows.length()).map { builder.asContinueWatchingItem(onDeckRows.getJSONObject(it), seasonPoster) }
        val sectionCw = hubs.filter { HomeHubs.continueHub(it) }
        val otherHubs = hubs.filter { !HomeHubs.continueHub(it) }
        val sectionId = builder.bareSectionId(section)
        val weeks = cw.onDeckWeeks()
        val continueItems = ContinueWatching.withinOnDeckWeeks(
            if (plexContinue.isNotEmpty()) plexContinue.filter { builder.bareSectionId(it.opt("librarySectionID")) == sectionId }
            else if (onDeckItems.isNotEmpty()) onDeckItems
            else sectionCw.firstOrNull { items(it).isNotEmpty() }?.let { items(it) } ?: emptyList(),
            weeks, now(),
        )
        hubs = otherHubs
        if (continueItems.isNotEmpty()) {
            val primary = sectionCw.firstOrNull()
            val row = JSONObject()
                .put("title", Js.first(primary?.opt("title"))?.let { Js.str(it) } ?: "Continue Watching")
                .put("identifier", Js.first(primary?.opt("identifier"))?.let { Js.str(it) } ?: "continueWatching")
                .put("items", JSONArray(continueItems))
                .put("hubKey", Js.first(primary?.opt("hubKey"))?.let { Js.str(it) } ?: listPath(section, "onDeck"))
                .put("collectionRatingKey", JSONObject.NULL)
                .put("serverId", server.id)
            hubs = listOf(row) + hubs
        }
        if (hubs.isNotEmpty() && fast) {
            return answer(HomeHubs.mergeSameTitleHubs(HomeHubs.mergeSameLabelHubs(flags.applyHeroRowFlags(hubs), shuffler), shuffler), true)
        }
        if (hubs.isNotEmpty()) {
            val next = hubs.map { hub ->
                if (!HomeHubs.continueHub(hub)) hub
                else JSONObject(hub.toString()).put("items", JSONArray(try { cw.refreshContinueEpisodeThumbs(items(hub), seasonPoster) } catch (_: Exception) { items(hub) }))
            }
            enrichment.fillHeroCaches(next)
            val stamped = enrichment.heroArt(flags.applyHeroRowFlags(next))
            return answer(enrichment.hydrateBrandMeta(HomeHubs.mergeSameTitleHubs(HomeHubs.mergeSameLabelHubs(stamped, shuffler), shuffler)))
        }
        if (!metaAnswered || pinnedType.isEmpty()) return answer(emptyList())
        val recent = filler.loadCollapsedRecentlyAdded(section, "recentlyAdded", "Recently Added")
        return answer(enrichment.hydrateBrandMeta(if (recent.isEmpty()) emptyList() else listOf(recentHub(section, recent, false))))
    }

    private fun recentHub(section: String, recent: List<JSONObject>, full: Boolean = true): JSONObject {
        val row = JSONObject().put("title", "Recently Added").put("identifier", "recentlyAdded").put("items", JSONArray(recent))
            .put("hubKey", listPath(section, "recentlyAdded"))
        if (full) row.put("collectionRatingKey", JSONObject.NULL).put("serverId", server.id)
        return row
    }
}
