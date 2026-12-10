package com.servermanagerportal.mediaplayer.data

import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Callable
import java.util.concurrent.Executors

/**
 * `GET /libraries/{key}/studios`: the Library's Studios tab, ported from plexDirect.ts (`pickStudioBrowseCards`,
 * `fillStudioBrowseArt`, studioBrowse.js). Every studio / network tag of the section is matched against the brand
 * catalogue ([StudioLogos]); the big brands (in the catalogue's own order) become one card each, with a sample title's
 * art, and the tags that share a brand ride along as `alts`.
 */
class LibraryStudios(private val client: PlexClient, private val state: PlexState, private val sub: ItemSubRoutes) {
    companion object {
        const val STUDIO_FACET_FETCH = 5000
        const val STUDIO_BROWSE_MIN = 12
        const val STUDIO_BROWSE_CAP = 24
        const val ART_CONCURRENCY = 4
        private val pool = Executors.newCachedThreadPool { r -> Thread(r).apply { isDaemon = true } }
    }

    private class Card(val key: String, val title: String) {
        var art: String? = null
        var thumb: String? = null
        var alts: List<String> = emptyList()
        var facet: String? = null
        fun toJson(): JSONObject = JSONObject().put("key", key).put("title", title)
            .put("art", art ?: JSONObject.NULL).put("thumb", thumb ?: JSONObject.NULL)
            .also { o -> if (alts.isNotEmpty()) o.put("alts", JSONArray(alts)); facet?.let { o.put("facet", it) } }
    }

    private class Best(val row: Pair<String, String>, val named: Boolean, val index: Int, var keys: List<String>)

    private fun enc(s: String) = java.net.URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    /** `pickStudioBrowseCards`. */
    private fun pick(facet: List<Pair<String, String>>, major: List<StudioCatalog.Company>, extra: List<StudioCatalog.Company>): List<Card> {
        val catalog = major + extra
        val rank = HashMap<String, Int>().also { m -> catalog.forEachIndexed { i, c -> m[c.logoPath] = i } }
        val might = StudioLogos.matchScreen(catalog)
        val best = LinkedHashMap<String, Best>()
        val rows = facet.map { it.first.trim() to it.second.trim() }.filter { it.first.isNotEmpty() && it.second.isNotEmpty() }.take(STUDIO_FACET_FETCH)
        for (row in rows) {
            if (!might(row.second)) continue
            val hit = StudioLogos.match(row.second, catalog) ?: continue
            if (hit.logoPath.isEmpty()) continue
            val brandWord = hit.name.lowercase().split(Regex("[^a-z0-9]+")).firstOrNull { it.isNotEmpty() } ?: ""
            val named = brandWord.isNotEmpty() && row.second.lowercase().contains(brandWord)
            val prev = best[hit.logoPath]
            val keys = (prev?.keys ?: emptyList()) + row.first
            if (prev != null && (prev.named || !named)) { prev.keys = keys; continue }
            best[hit.logoPath] = Best(row, named, rank[hit.logoPath] ?: catalog.size, keys)
        }
        val ordered = best.values.sortedBy { it.index }
        val majors = ordered.filter { it.index < major.size }
        val fill = ordered.filter { it.index >= major.size }.take(maxOf(0, STUDIO_BROWSE_MIN - majors.size))
        return (majors + fill).take(STUDIO_BROWSE_CAP).map { entry ->
            Card(entry.row.first, entry.row.second).also { it.alts = entry.keys.filter { k -> k != entry.row.first }.take(LibraryPages.STUDIO_BRAND_TAGS - 1) }
        }
    }

    fun load(libraryKey: String): JSONObject {
        val (server, section) = LibraryBrowse(client, state).splitKey(libraryKey)
        server ?: throw PlexHttpException(0, "No Plex server")
        val sectionRow = client.mapSections(try { client.pms("/library/sections", server, 8000) } catch (_: Exception) { null }).firstOrNull { it.key == section }
        val sectionType = sectionRow?.type ?: ""
        if (sectionType == "artist") return JSONObject().put("networks", JSONArray()).put("studios", JSONArray())
        val pinned = LibraryBrowse.sectionAllType(sectionType)
        val typeQs = if (pinned.isNotEmpty()) "type=${enc(pinned)}&" else ""
        fun facetOnce(name: String) = sub.mapFilterFacet(client.pms("/library/sections/${enc(section)}/$name?${typeQs}X-Plex-Container-Size=$STUDIO_FACET_FETCH", server, 25000), name, STUDIO_FACET_FETCH)
        fun facet(name: String): List<Pair<String, String>> = try { facetOnce(name) } catch (_: Exception) { facetOnce(name) }
        // A failed studio list must surface (the page shows a retry panel), not read as "no studios".
        val studioFacet = facet("studio")
        val networkFacet = if (sectionType == "show") try { facet("network") } catch (_: Exception) { emptyList() } else emptyList()
        var studios = pick(studioFacet, StudioCatalog.DISCOVER_STUDIOS, StudioCatalog.DISCOVER_STUDIOS_EXTRA)
        var networks = pick(networkFacet, StudioCatalog.DISCOVER_NETWORKS, StudioCatalog.DISCOVER_NETWORKS_EXTRA)
        var networkParam = "network"
        if (networks.isEmpty()) {
            // Movies have no network tags; Netflix, Prime Video, Apple ... are filed as studios.
            networkParam = "studio"
            networks = pick(studioFacet.filter { StudioLogos.isStreamingBrandLabel(it.second) }, StudioCatalog.DISCOVER_NETWORKS, StudioCatalog.DISCOVER_NETWORKS_EXTRA)
                .onEach { it.facet = "studio" }
            val streamers = networks.map { it.key }.toSet()
            studios = studios.filter { it.key !in streamers }
        }
        val mapper = PlexItemMapper(server)
        fun fill(cards: List<Card>, param: String) {
            cards.chunked(ART_CONCURRENCY).forEach { chunk ->
                chunk.map { card ->
                    pool.submit(Callable {
                        if (card.art != null || card.thumb != null) return@Callable
                        try {
                            val data = client.pms("/library/sections/${enc(section)}/all?${typeQs}${enc(param)}=${enc(card.key)}&sort=audienceRating:desc&X-Plex-Container-Start=0&X-Plex-Container-Size=1", server, 8000)
                            val meta = PlexClient.asList(PlexClient.containerOf(data).opt("Metadata")).firstOrNull() ?: return@Callable
                            val item = mapper.mapItem(meta)
                            Js.str(item.opt("art")).takeIf { it.isNotEmpty() }?.let { card.art = it }
                            Js.str(item.opt("thumb")).takeIf { it.isNotEmpty() }?.let { card.thumb = it }
                        } catch (_: Exception) { /* leave a blank plate */ }
                    })
                }.forEach { it.get() }
            }
        }
        val a = pool.submit { fill(networks, networkParam) }
        val b = pool.submit { fill(studios, "studio") }
        a.get(); b.get()
        return JSONObject().put("networks", JSONArray(networks.map { it.toJson() })).put("studios", JSONArray(studios.map { it.toJson() }))
    }
}
