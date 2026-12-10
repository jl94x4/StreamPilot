package com.servermanagerportal.mediaplayer.data

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeHubFillerTest {
    private val server = PlexServer("s1", "Home", "http://10.0.0.2:32400", "tok")
    private val state = object : PlexState {
        override fun clientId() = "c"
        override fun enabledServers() = listOf(server)
    }

    private fun episode(key: Int, show: Int, addedAt: Long) =
        """{"ratingKey":"$key","type":"episode","title":"E$key","grandparentTitle":"Show$show","grandparentRatingKey":"$show","parentRatingKey":"${show}0","addedAt":$addedAt}"""

    private fun page(vararg rows: String) = """{"MediaContainer":{"Metadata":[${rows.joinToString(",")}]}}"""

    private fun filler(transport: PlexTransport) = HomeHubFiller(PlexClient(state, transport), server, false) { it }

    @Test fun oneShowBulkAddTopsUpWithLatestShows() {
        val asked = mutableListOf<String>()
        val rows = (1..5).map { episode(it, 50, 1_000_000L + it) }.toTypedArray()
        val filler = filler { url, _, _ ->
            asked.add(url)
            when {
                url.contains("/recentlyAdded") && url.contains("Start=0") -> page(*rows)
                url.contains("/all?type=2") -> page("""{"ratingKey":"50","type":"show","title":"Show50"}""", """{"ratingKey":"60","type":"show","title":"Other"}""")
                else -> page()
            }
        }
        val out = filler.loadCollapsedRecentlyAdded("6", "recentlyAdded.6", "Recently Added")
        assertEquals(listOf("1", "60"), out.map { it.getString("ratingKey") })
        assertTrue(out.all { it.getString("librarySectionID") == "6" })
        assertTrue(asked.any { it.contains("sort=updatedAt%3Adesc") })
    }

    @Test fun listThatRepeatsItselfStopsInsteadOfLooping() {
        var calls = 0
        val batch = (1..200).map { episode(it, 50, 1_000_000L + it) }.toTypedArray()
        val filler = filler { url, _, _ ->
            if (url.contains("/recentlyAdded")) { calls++; page(*batch) } else page()
        }
        val out = filler.loadCollapsedRecentlyAdded("6", "recentlyAdded.6", "Recently Added")
        assertEquals(2, calls)
        assertEquals(1, out.size)
    }

    @Test fun movieLibraryPagesUntilShort() {
        val movies = (1..30).map { """{"ratingKey":"$it","type":"movie","title":"M$it"}""" }
        val filler = filler { url, _, _ -> if (url.contains("/recentlyAdded")) page(*movies.toTypedArray()) else page() }
        val out = filler.loadCollapsedRecentlyAdded("6", "recentlyAdded.6", "Recently Added")
        assertEquals(24, out.size)
    }

    @Test fun emptySectionAndBadIdGiveNothing() {
        val filler = filler { _, _, _ -> page() }
        assertEquals(0, filler.loadCollapsedRecentlyAdded("6", "x", "y").size)
        assertEquals(0, filler.loadCollapsedRecentlyAdded("abc", "x", "y").size)
    }

    @Test fun recentSectionIdSources() {
        val f = filler { _, _, _ -> page() }
        assertEquals("6", f.recentSectionIdFromPath("/library/sections/6/recentlyAdded"))
        assertEquals("9", f.recentSectionIdFromPath("recentlyAdded.9"))
        val sections = listOf(JSONObject("""{"key":"s1::7","title":"Films"}"""))
        assertEquals("7", f.sectionIdFromRecentTitle("Recently Added · films", sections))
        assertEquals("", f.sectionIdFromRecentTitle("Other", sections))
    }

    @Test fun shellWithoutAnyPathStaysEmptyAndFailedFillDropsTheRow() {
        val f = filler { _, _, _ -> throw PlexHttpException(500, "down") }
        val data = JSONObject("""{"MediaContainer":{"Hub":[{"hubIdentifier":"custom.collection.5","key":"/library/collections/5/children","title":"Marvel"},{"hubIdentifier":"x","title":"Nothing"}]}}""")
        assertEquals(0, f.pinnedHubs(data).size)
        val inline = JSONObject("""{"MediaContainer":{"Hub":[{"hubIdentifier":"a","title":"A","Metadata":[{"ratingKey":"1","type":"movie","title":"M"}]}]}}""")
        assertEquals(1, f.pinnedHubs(inline).size)
    }

    @Test fun mapPoolKeepsOrder() {
        val f = filler { _, _, _ -> page() }
        assertEquals(listOf(0, 2, 4, 6), f.mapPool(listOf(0, 1, 2, 3), 2) { it * 2 })
    }
}
