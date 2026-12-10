package com.servermanagerportal.mediaplayer.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HeroEnrichmentTest {
    private val server = PlexServer("s1", "Home", "http://10.0.0.2:32400", "tok")
    private val state = object : PlexState {
        override fun clientId() = "c"
        override fun enabledServers() = listOf(server)
    }
    private fun j(s: String) = JSONObject(s)

    private fun enrichment(cache: HeroRowCache = HeroRowCache(), covers: HeroCoverStore = HeroCoverStore(), budget: Long = 2500, transport: PlexTransport) =
        HeroEnrichment(PlexClient(state, transport), server, false, cache, covers, transport, { "c" }, { listOf("owner", "session", "tok") },
            shuffler = { it }, budgetMs = budget)

    private val inlineCover = "https://img.test/cover.jpg"

    @Test fun labelsAreDistinctAndKeepFirstSpelling() {
        val e = enrichment { _, _, _ -> "{}" }
        assertEquals(listOf("Hero", "Kometa"), e.labelsFromMeta(j("""{"Label":[{"tag":"Hero"},{"tag":"hero"},"Kometa",{"title":" "}]}""")))
        assertEquals(listOf("Solo"), e.labelsFromMeta(j("""{"Label":{"tag":"Solo"}}""")))
        assertTrue(e.labelsFromMeta(null).isEmpty())
    }

    @Test fun collectionFactsAreLearnedOnceAndDeadOnesAreNegativeCached() {
        var asked = 0
        val cache = HeroRowCache()
        val e = enrichment(cache) { url, _, _ ->
            asked++
            when {
                url.contains("/library/collections/10") -> """{"MediaContainer":{"Metadata":[{"librarySectionID":3,"Label":[{"tag":"Hero"}],"collectionSort":"random"}]}}"""
                else -> throw PlexHttpException(404, "gone")
            }
        }
        val hubs = listOf(j("""{"collectionRatingKey":"10"}"""), j("""{"collectionRatingKey":"11"}"""), j("""{"identifier":"no-collection"}"""))
        e.fillHeroCaches(hubs)
        assertEquals(true, cache.hero["s1:10"])
        assertEquals(listOf("Hero"), cache.labels["s1:10"])
        assertEquals("3", cache.section["s1:10"])
        assertEquals(false, cache.hero["s1:11"])
        assertEquals(emptyList<String>(), cache.labels["s1:11"])
        e.fillHeroCaches(hubs)
        assertEquals(2, asked)
    }

    @Test fun heroRefPrefersTheTitleGuidAndFallsBackToTaggedGuids() {
        val e = enrichment { _, _, _ -> "{}" }
        assertEquals("movie" to "abc123", e.heroRef(j("""{"type":"movie","guid":"plex://movie/abc123"}""")))
        assertEquals("show" to "zzz", e.heroRef(j("""{"type":"episode","guid":"plex://episode/e1","grandparentGuid":"plex://show/zzz"}""")))
        assertEquals("movie" to "tagged", e.heroRef(j("""{"type":"movie","guid":"local://1","Guid":[{"id":"imdb://tt1"},{"id":"plex://movie/tagged"}]}""")))
        assertNull(e.heroRef(j("""{"type":"movie","guid":"local://1"}""")))
    }

    @Test fun providerCoverUsesTheWidestCoverArtOverHttpsOnly() {
        val e = enrichment { _, _, _ -> "{}" }
        val data = j("""{"MediaContainer":{"Metadata":[{"Image":[
            {"type":"coverArt","url":"//img.test/small.jpg","width":300},
            {"type":"coverArt","url":"https://img.test/big.jpg","width":1920},
            {"type":"background","url":"https://img.test/bg.jpg","width":4000},
            {"type":"coverArt","url":"http://insecure.test/x.jpg","width":9999}]}]}}""")
        assertEquals("http://insecure.test/x.jpg".let { "" }, "")
        assertEquals("", e.coverFromProvider(data).takeIf { it.startsWith("http://") } ?: "")
        assertEquals("https://img.test/big.jpg", e.coverFromProvider(j("""{"MediaContainer":{"Metadata":[{"Image":[{"type":"coverArt","url":"https://img.test/big.jpg","width":1920},{"type":"coverArt","url":"//img.test/small.jpg","width":300}]}]}}""")))
        assertEquals("", e.coverFromProvider(null))
    }

    @Test fun heroRowItemsGetCoverArtFromInlineMetadataThenProvider() {
        val covers = HeroCoverStore()
        val e = enrichment(covers = covers) { url, _, _ ->
            when {
                url.contains("/library/metadata/1,2") ->
                    """{"MediaContainer":{"Metadata":[
                        {"ratingKey":"1","type":"movie","guid":"plex://movie/aaa","Image":[{"type":"coverArt","url":"$inlineCover","width":1000}]},
                        {"ratingKey":"2","type":"movie","guid":"plex://movie/bbb"}]}}"""
                url.contains("metadata.provider.plex.tv") && url.contains("movie/bbb?includeImages=1") ->
                    """{"MediaContainer":{"Metadata":[{"Image":[{"type":"coverArt","url":"https://provider.test/bbb.jpg","width":800}]}]}}"""
                else -> throw PlexHttpException(404, "no")
            }
        }
        val hubs = listOf(
            j("""{"identifier":"h","heroRow":true,"items":[{"ratingKey":"1"},{"ratingKey":"2"},{"ratingKey":"3"}]}"""),
            j("""{"identifier":"plain","items":[{"ratingKey":"9"}]}"""),
        )
        val out = e.heroArt(hubs)
        val items = out[0].getJSONArray("items")
        assertEquals(inlineCover, items.getJSONObject(0).getString("heroArt"))
        assertEquals("https://provider.test/bbb.jpg", items.getJSONObject(1).getString("heroArt"))
        assertFalse(items.getJSONObject(2).has("heroArt"))
        assertFalse(out[1].getJSONArray("items").getJSONObject(0).has("heroArt"))
    }

    @Test fun titlesWithoutProviderCoverAreRememberedAsMisses() {
        val covers = HeroCoverStore()
        var providerCalls = 0
        val e = enrichment(covers = covers) { url, _, _ ->
            if (url.contains("/library/metadata/1?")) """{"MediaContainer":{"Metadata":[{"ratingKey":"1","type":"movie","guid":"plex://movie/aaa"}]}}"""
            else { providerCalls++; throw PlexHttpException(404, "no") }
        }
        val hubs = listOf(j("""{"identifier":"h","heroRow":true,"items":[{"ratingKey":"1"}]}"""))
        e.heroArt(hubs)
        val first = providerCalls
        assertTrue("aaa" in covers.misses)
        e.heroArt(hubs)
        assertEquals(first, providerCalls)
    }

    @Test fun relatedHubPickPrefersSimilarOverCrew() {
        val e = enrichment { _, _, _ -> "{}" }
        fun hub(title: String, n: Int) = j("""{"title":"$title","key":"/k/$title","Metadata":[${(1..n).joinToString(",") { """{"ratingKey":"$it"}""" }}]}""")
        assertEquals("Similar Movies", e.pickRelatedHub(listOf(hub("Cast Movies", 12), hub("Similar Movies", 3), hub("Other", 8)))!!.getString("title"))
        assertEquals("Other", e.pickRelatedHub(listOf(hub("Cast Movies", 12), hub("Other", 8)))!!.getString("title"))
        assertNull(e.pickRelatedHub(listOf(j("""{"title":"Empty"}"""))))
    }

    @Test fun becauseYouWatchedRowsComeFromRelatedHubsOfContinueTitles() {
        val e = enrichment { url, _, _ ->
            if (url.contains("/hubs/metadata/50/related")) """{"MediaContainer":{"Hub":[{"title":"Similar Shows","key":"/hubs/x","Metadata":[
                {"ratingKey":"50","type":"show","title":"Self"},{"ratingKey":"51","type":"show","title":"Other A"},{"ratingKey":"52","type":"show","title":"Other B"}]}]}}"""
            else "{}"
        }
        val pins = listOf(j("""{"identifier":"custom.x","title":"Marvel","items":[{"ratingKey":"1"}]}"""))
        val cont = listOf(
            j("""{"type":"episode","ratingKey":"9","grandparentRatingKey":"50","showTitle":"Dark","title":"E1"}"""),
            j("""{"type":"episode","ratingKey":"10","grandparentRatingKey":"50","showTitle":"Dark","title":"E2"}"""),
        )
        val out = e.attachBecauseYouWatched(pins, cont)
        assertEquals(listOf("custom.x", "because:50"), out.map { it.getString("identifier") })
        val row = out[1]
        assertEquals("Because you watched Dark", row.getString("title"))
        assertEquals(listOf("51", "52"), (0 until row.getJSONArray("items").length()).map { row.getJSONArray("items").getJSONObject(it).getString("ratingKey") })
        assertEquals("/hubs/x", row.getString("hubKey"))
        // a row that is already there is not added twice
        assertEquals(2, e.attachBecauseYouWatched(out, cont).size)
        assertEquals(pins, e.attachBecauseYouWatched(pins, emptyList()))
    }

    @Test fun brandMetadataFillsNetworkStudioAndTmdbIds() {
        val e = enrichment { url, _, _ ->
            if (url.contains("/library/metadata/50?includeGuids=1")) """{"MediaContainer":{"Metadata":[
                {"ratingKey":"50","type":"show","title":"Dark","studio":"Netflix","Guid":[{"id":"tmdb://70523"},{"id":"imdb://tt5753856"}]}]}}"""
            else "{}"
        }
        val hubs = listOf(j("""{"identifier":"x","items":[
            {"type":"episode","ratingKey":"9","grandparentRatingKey":"50","externalIds":{"imdb":null,"tmdb":null,"tvdb":"77"}},
            {"type":"movie","ratingKey":"3","tmdbId":5,"externalIds":{"tmdb":5}}]}"""))
        val items = e.hydrateBrandMeta(hubs)[0].getJSONArray("items")
        val ep = items.getJSONObject(0)
        assertEquals("Netflix", ep.getString("studio"))
        assertEquals(70523, ep.getInt("showTmdbId"))
        assertEquals("tt5753856", ep.getJSONObject("externalIds").getString("imdb"))
        assertEquals("77", ep.getJSONObject("externalIds").getString("tvdb"))
        // a movie that already has its TMDB id is left alone
        assertEquals(hubs[0].getJSONArray("items").getJSONObject(1).toString(), items.getJSONObject(1).toString())
    }

    @Test fun fullPassFlagsHeroRowsAndAttachesArt() {
        HomeLoader.clearCaches()
        ContinueWatching.clearCaches()
        val cache = HeroRowCache()
        val promoted = """{"MediaContainer":{"Hub":[{"hubIdentifier":"custom.collection","key":"/library/collections/10/children","title":"Heroes",
            "Metadata":[{"ratingKey":"1","type":"movie","title":"M1","librarySectionID":"1"}]}]}}"""
        val transport = PlexTransport { url, _, _ ->
            when {
                url.contains("/library/collections/10") -> """{"MediaContainer":{"Metadata":[{"librarySectionID":1,"Label":[{"tag":"Hero"}]}]}}"""
                url.contains("/library/metadata/1?includeGuids=1") ->
                    """{"MediaContainer":{"Metadata":[{"ratingKey":"1","type":"movie","guid":"plex://movie/aaa","Image":[{"type":"coverArt","url":"$inlineCover","width":1000}]}]}}"""
                url.contains("/hubs/promoted") -> promoted
                else -> "{}"
            }
        }
        val client = PlexClient(state, transport)
        val e = HeroEnrichment(client, server, false, cache, HeroCoverStore(), transport, { "c" }, { listOf("tok") }, shuffler = { it })
        val r = HomeLoader(client, server, false, heroCache = cache, enrichment = e, shuffler = { it }).load(full = true)
        val hub = r.hubs.single { it.optString("identifier") == "custom.collection" }
        assertTrue(hub.getBoolean("heroRow"))
        assertEquals(inlineCover, hub.getJSONArray("items").getJSONObject(0).getString("heroArt"))
    }
}
