package com.servermanagerportal.mediaplayer.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class HomeLoaderTest {
    private val server = PlexServer("s1", "Home", "http://10.0.0.2:32400", "tok")
    private val state = object : PlexState {
        override fun clientId() = "c"
        override fun enabledServers() = listOf(server)
    }
    private val clock = 1_800_000_000_000L

    @Before fun reset() {
        HomeLoader.clearCaches()
        ContinueWatching.clearCaches()
    }

    private fun j(s: String) = JSONObject(s)
    private fun movie(key: Int, extra: String = "") = """{"ratingKey":"$key","type":"movie","title":"M$key","librarySectionID":"1"$extra}"""
    private fun container(vararg rows: String, field: String = "Metadata") = """{"MediaContainer":{"$field":[${rows.joinToString(",")}]}}"""
    private fun hub(id: String, title: String, vararg movies: String) =
        """{"hubIdentifier":"$id","key":"/hubs/$id","title":"$title","Metadata":[${movies.joinToString(",")}]}"""

    private fun loader(settings: HomeSettings = HomeSettings(), many: Boolean = false, transport: PlexTransport) =
        HomeLoader(PlexClient(state, transport), server, many, settings, now = { clock }, shuffler = { it })

    private val sections = """{"MediaContainer":{"Directory":[{"key":"1","type":"movie","title":"Films","agent":"x"}]}}"""

    @Test fun fastPassBuildsContinueRowThenPinnedRowsAndSections() {
        val promoted = """{"MediaContainer":{"Hub":[${hub("custom.collection", "Marvel", movie(1), movie(2))}]}}"""
        val cont = container(movie(7, ""","viewOffset":5000,"lastViewedAt":1790000000"""))
        val l = loader { url, _, _ ->
            when {
                url.contains("/hubs/continueWatching") -> cont
                url.contains("/hubs/promoted") -> promoted
                url.contains("/library/sections") -> sections
                url.contains("/:/prefs") -> """{"MediaContainer":{"Setting":[{"id":"OnDeckWeeks","value":52}]}}"""
                else -> "{}"
            }
        }
        val r = l.load(full = false)
        assertTrue(r.partial)
        assertEquals(listOf("home.continue", "custom.collection"), r.hubs.map { it.getString("identifier") })
        assertEquals("/hubs/continueWatching/items", r.hubs[0].getString("hubKey"))
        assertEquals(listOf("7"), r.onDeck.map { it.getString("ratingKey") })
        assertEquals("Films", r.sections[0].getString("title"))
        assertEquals("s1", r.sections[0].getString("serverId"))
        assertEquals("Home", r.sections[0].getString("serverName"))
    }

    @Test fun manyServersPrefixKeys() {
        val l = loader(many = true) { url, _, _ ->
            when {
                url.contains("/hubs/continueWatching") -> container(movie(7))
                url.contains("/library/sections") -> sections
                else -> "{}"
            }
        }
        val r = l.load()
        assertEquals("s1::/hubs/continueWatching/items", r.hubs[0].getString("hubKey"))
        assertEquals("s1::1", r.sections[0].getString("key"))
    }

    @Test fun onDeckFillsInWhenPlexHasNoContinueHub() {
        val l = loader { url, _, _ ->
            when {
                url.contains("/library/onDeck") -> container(movie(9))
                else -> "{}"
            }
        }
        val r = l.load()
        assertEquals(listOf("9"), r.onDeck.map { it.getString("ratingKey") })
        assertEquals("/library/onDeck", r.hubs[0].getString("hubKey"))
    }

    @Test fun musicAndRepeatShowsNeverReachContinueWatching() {
        val ep1 = """{"ratingKey":"1","type":"episode","title":"A","grandparentRatingKey":"50","parentRatingKey":"51"}"""
        val ep2 = """{"ratingKey":"2","type":"episode","title":"B","grandparentRatingKey":"50","parentRatingKey":"51"}"""
        val track = """{"ratingKey":"3","type":"track","title":"T"}"""
        val l = loader { url, _, _ -> if (url.contains("/hubs/continueWatching")) container(ep1, ep2, track) else "{}" }
        assertEquals(listOf("1"), l.load().onDeck.map { it.getString("ratingKey") })
    }

    @Test fun unheartedLibraryRowsAreLeftOut() {
        val promoted = """{"MediaContainer":{"Hub":[
            ${hub("custom.collection", "Marvel", movie(1))},
            ${hub("custom.other", "Other", """{"ratingKey":"5","type":"movie","title":"X","librarySectionID":"2"}""")}]}}"""
        val settings = HomeSettings(homeLibraryPicks = mapOf("s1::2" to false))
        val l = loader(settings) { url, _, _ -> if (url.contains("/hubs/promoted")) promoted else "{}" }
        assertEquals(listOf("custom.collection"), l.load().hubs.map { it.getString("identifier") })
    }

    @Test fun recentlyAddedFallbackOnlyWhenNothingPinned() {
        var asked = false
        val l = loader { url, _, _ ->
            if (url.contains("recentlyAdded")) asked = true
            when {
                url.contains("recentlyAdded") -> container(movie(4), movie(5))
                url.contains("/library/sections") -> sections
                else -> "{}"
            }
        }
        val r = l.load(full = true)
        assertTrue(asked)
        assertEquals(listOf("recentlyAdded.1"), r.hubs.map { it.getString("identifier") })
        assertFalse(r.partial)
    }

    @Test fun heroFlagsComeFromTheCache() {
        val cache = HeroRowCache()
        cache.hero["s1:10"] = true
        cache.labels["s1:10"] = listOf("Hero", "Kometa")
        cache.section["s1:10"] = "1"
        val promoted = """{"MediaContainer":{"Hub":[${hub("custom.collection", "Marvel", """{"ratingKey":"1","type":"movie","title":"M"}""")}]}}"""
        val l = HomeLoader(PlexClient(state) { url, _, _ -> if (url.contains("/hubs/promoted")) promoted else "{}" }, server, false,
            heroCache = cache, now = { clock }, shuffler = { it })
        val rows = l.applyHeroRowFlags(listOf(j("""{"identifier":"x","title":"Marvel","collectionRatingKey":"10","items":[{"ratingKey":"1"}]}""")))
        assertTrue(rows[0].getBoolean("heroRow"))
        assertEquals("1", rows[0].getString("librarySectionID"))
        assertEquals("1", rows[0].getJSONArray("items").getJSONObject(0).getString("librarySectionID"))
        assertEquals(2, rows[0].getJSONArray("labels").length())
    }

    @Test fun libraryPicksRules() {
        assertEquals(mapOf("a::1" to false), HomeLibraries.normalizePicks(j("""{"a::1":false,"bad":true,"a::2":"x"}""")))
        assertEquals("s1::5", HomeLibraries.homeLibraryKey("s1", "s1::5"))
        assertEquals("", HomeLibraries.homeLibraryKey("", "5"))
        val picks = mapOf("s1::1" to false)
        assertTrue(HomeLibraries.hiddenByPicks(j("""{"identifier":"x","title":"T","serverId":"s1","hubKey":"/library/sections/1/all"}"""), picks))
        assertFalse(HomeLibraries.hiddenByPicks(j("""{"identifier":"home.continue","title":"Continue Watching","serverId":"s1","librarySectionID":"1"}"""), picks))
        assertFalse(HomeLibraries.hiddenByPicks(j("""{"identifier":"x","title":"T","serverId":"s1"}"""), picks))
        // a mixed row keeps showing
        assertEquals("", HomeLibraries.hubLibrarySection(j("""{"items":[{"librarySectionID":"1"},{"librarySectionID":"2"}]}""")))
        assertEquals("2", HomeLibraries.hubLibrarySection(j("""{"items":[{"librarySectionID":"2"},{"librarySectionID":"2"},{"librarySectionID":"1"}]}""")))
    }
}
