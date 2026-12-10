package com.servermanagerportal.mediaplayer.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ContinueWatchingTest {
    private val server = PlexServer("s1", "Home", "http://10.0.0.2:32400", "tok")
    private val state = object : PlexState {
        override fun clientId() = "c"
        override fun enabledServers() = listOf(server)
    }
    private var clock = 1_800_000_000_000L

    @Before fun reset() = ContinueWatching.clearCaches()

    private fun cw(transport: PlexTransport) = ContinueWatching(PlexClient(state, transport), server, false) { clock }
    private fun j(s: String) = JSONObject(s)

    @Test fun weeksSettingIsReadFromPrefs() {
        fun prefs(row: String) = j("""{"MediaContainer":{"Setting":[{"id":"Other","value":1},$row]}}""")
        assertEquals(16.0, ContinueWatching.parseOnDeckWeeks(prefs("""{"id":"OnDeckWeeks","value":16}"""))!!, 0.0)
        assertEquals(4.0, ContinueWatching.parseOnDeckWeeks(prefs("""{"id":"OnDeckWeeks","default":4}"""))!!, 0.0)
        assertNull(ContinueWatching.parseOnDeckWeeks(prefs("""{"id":"OnDeckWeeks","value":0}""")))
        assertNull(ContinueWatching.parseOnDeckWeeks(prefs("""{"id":"OnDeckWeeks","value":"x"}""")))
        assertNull(ContinueWatching.parseOnDeckWeeks(j("""{"MediaContainer":{}}""")))
        assertNull(ContinueWatching.parseOnDeckWeeks(null))
    }

    @Test fun weeksSettingIsCachedForAnHour() {
        var calls = 0
        val c = cw { _, _, _ -> calls++; """{"MediaContainer":{"Setting":[{"id":"OnDeckWeeks","value":8}]}}""" }
        assertEquals(8.0, c.onDeckWeeks()!!, 0.0)
        assertEquals(8.0, c.onDeckWeeks()!!, 0.0)
        assertEquals(1, calls)
        clock += ContinueWatching.ON_DECK_WEEKS_TTL_MS + 1
        c.onDeckWeeks()
        assertEquals(2, calls)
    }

    @Test fun oldWatchesAreCutButNeverPlayedStay() {
        val now = clock
        val week = 7 * 86_400_000L
        val items = listOf(
            j("""{"ratingKey":"1","lastViewedAt":${now - 3 * week}}"""),
            j("""{"ratingKey":"2","lastViewedAt":${now - 9 * week}}"""),
            j("""{"ratingKey":"3"}"""),
        )
        assertEquals(listOf("1", "3"), ContinueWatching.withinOnDeckWeeks(items, 4.0, now).map { it.getString("ratingKey") })
        assertEquals(3, ContinueWatching.withinOnDeckWeeks(items, null, now).size)
    }

    @Test fun nextUpCardsSitBesideTheirWatchedNeighbour() {
        val data = """{"MediaContainer":{"Metadata":[
            {"ratingKey":"1","type":"movie","title":"A"},
            {"ratingKey":"2","type":"movie","title":"B","lastViewedAt":5000},
            {"ratingKey":"3","type":"movie","title":"C"},
            {"ratingKey":"4","type":"movie","title":"D","lastViewedAt":3000}]}}"""
        val out = cw { _, _, _ -> "{}" }.plexContinueWatchingItems(j(data))
        assertEquals(5_001_000.0, out[0].getDouble("continueWatchingViewedAt"), 0.0)
        assertFalse(out[1].has("continueWatchingViewedAt"))
        assertEquals(4_999_000.0, out[2].getDouble("continueWatchingViewedAt"), 0.0)
    }

    @Test fun hubWrappedAndUnwatchedListsAreLeftAlone() {
        val data = """{"MediaContainer":{"Hub":[{"Metadata":[{"ratingKey":"1","type":"movie","title":"A"}]}]}}"""
        val out = cw { _, _, _ -> "{}" }.plexContinueWatchingItems(j(data))
        assertEquals(1, out.size)
        assertFalse(out[0].has("continueWatchingViewedAt"))
    }

    @Test fun latestAiredNeedsReleaseDateSortAndCaches() {
        val calls = mutableListOf<String>()
        val c = cw { url, _, _ ->
            calls.add(url)
            when {
                url.contains("excludeAllLeaves") -> """{"MediaContainer":{"Metadata":[{"ratingKey":"20","index":0,"leafCount":1},{"ratingKey":"21","index":1,"leafCount":9},{"ratingKey":"22","index":2,"leafCount":6}]}}"""
                url.contains("/22/children") -> """{"MediaContainer":{"Metadata":[
                    {"originallyAvailableAt":"2024-03-01"},{"originallyAvailableAt":"2099-01-01"},{"originallyAvailableAt":"2024-04-02"}]}}"""
                url.contains("/20/children") -> """{"MediaContainer":{"Metadata":[{"originallyAvailableAt":"2023-01-01"}]}}"""
                else -> "{}"
            }
        }
        val ep = j("""{"ratingKey":"9","type":"episode","grandparentRatingKey":"10"}""")
        assertEquals(listOf(ep), c.stampShowLatestAired(listOf(ep), "plex", true))
        assertTrue(calls.isEmpty())
        val out = c.stampShowLatestAired(listOf(ep), "releaseDate", true)
        assertEquals(java.time.LocalDate.parse("2024-04-02").atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli().toDouble(), out[0].getDouble("showLatestAiredAt"), 0.0)
        assertTrue(calls.any { it.contains("X-Plex-Container-Start=2&X-Plex-Container-Size=4") })
        val before = calls.size
        c.stampShowLatestAired(listOf(ep), "releaseDate", true)
        assertEquals(before, calls.size)
    }

    @Test fun refreshUsesFreshShowAndSeasonArtwork() {
        val c = cw { url, _, _ ->
            when {
                url.contains("/library/metadata/9?") -> """{"MediaContainer":{"Metadata":[{"ratingKey":"9","type":"episode","title":"Pilot","thumb":"/library/metadata/9/thumb/11","updatedAt":11,"grandparentRatingKey":"10","parentRatingKey":"11","grandparentTitle":"Show"}]}}"""
                url.contains("/library/metadata/10,11") || url.contains("/library/metadata/10%2C11") ->
                    """{"MediaContainer":{"Metadata":[{"ratingKey":"10","thumb":"/library/metadata/10/thumb/77","updatedAt":77,"art":"/library/metadata/10/art/5"},{"ratingKey":"11","thumb":"/library/metadata/11/thumb/88","updatedAt":88}]}}"""
                else -> "{}"
            }
        }
        val ep = j("""{"ratingKey":"9","type":"episode","title":"Pilot","grandparentRatingKey":"10","parentRatingKey":"11"}""")
        val out = c.refreshContinueEpisodeThumbs(listOf(ep))[0]
        assertEquals("/library/metadata/10/art/5", out.getString("art"))
        assertEquals("/library/metadata/10/thumb/77", out.getString("grandparentThumbPath"))
        assertEquals("/library/metadata/11/thumb/88", out.getString("parentThumbPath"))
        assertEquals("Show", out.getString("showTitle"))
        assertEquals(77.0, out.getDouble("thumbUpdatedAt"), 0.0)
    }

    @Test fun refreshWithNothingToFetchStillMapsCards() {
        val c = cw { _, _, _ -> "{}" }
        val out = c.refreshContinueEpisodeThumbs(listOf(j("""{"ratingKey":"1","type":"playlist"}""")))
        assertEquals(1, out.size)
    }
}
