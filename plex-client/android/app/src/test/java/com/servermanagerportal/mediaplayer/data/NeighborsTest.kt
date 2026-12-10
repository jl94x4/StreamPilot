package com.servermanagerportal.mediaplayer.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Next / previous episode resolution: siblings either side, rolling into the next season, nothing for movies. */
class NeighborsTest {
    private val server = PlexServer("s1", "Home", "http://pms.test", "TOKEN", true)
    private val state = object : PlexState {
        override fun clientId() = "t"
        override fun enabledServers() = listOf(server)
        override fun allServers() = listOf(server)
        override fun enabledIds() = listOf("s1")
    }

    private fun meta(key: String, type: String, parent: String = "", grand: String = "") =
        "{\"ratingKey\":\"$key\",\"type\":\"$type\",\"title\":\"T$key\"" +
            (if (parent.isNotEmpty()) ",\"parentRatingKey\":\"$parent\"" else "") + (if (grand.isNotEmpty()) ",\"grandparentRatingKey\":\"$grand\"" else "") + "}"

    private fun body(vararg rows: String) = "{\"MediaContainer\":{\"Metadata\":[${rows.joinToString(",")}]}}"

    private fun routes(): ItemSubRoutes {
        val transport = PlexTransport { url, _, _ ->
            when {
                url.contains("/library/metadata/e2") -> body(meta("e2", "episode", "s1x", "show"))
                url.contains("/library/metadata/e3") -> body(meta("e3", "episode", "s1x", "show"))
                url.contains("/library/metadata/m1") -> body(meta("m1", "movie"))
                url.contains("/library/metadata/s1x/children") -> body(meta("e1", "episode", "s1x", "show"), meta("e2", "episode", "s1x", "show"), meta("e3", "episode", "s1x", "show"))
                url.contains("/library/metadata/show/children") -> body(meta("s1x", "season", "show"), meta("s2x", "season", "show"))
                url.contains("/library/metadata/s2x/children") -> body(meta("f1", "episode", "s2x", "show"))
                else -> null
            }
        }
        val client = PlexClient(state, transport)
        return ItemSubRoutes(client, state, ItemService(client, state, transport, { emptyList() }))
    }

    @Test fun middleEpisodeHasBothNeighbours() {
        ItemService.clearCaches()
        val r = routes().neighbors("e2", null)
        assertEquals("e1", r.getJSONObject("previous").getString("ratingKey"))
        assertEquals("e3", r.getJSONObject("next").getString("ratingKey"))
    }

    @Test fun lastEpisodeRollsIntoTheNextSeason() {
        ItemService.clearCaches()
        val r = routes().neighbors("e3", null)
        assertEquals("e2", r.getJSONObject("previous").getString("ratingKey"))
        assertEquals("f1", r.getJSONObject("next").getString("ratingKey"))
        assertEquals("f1", routes().next("e3", null).getJSONObject("item").getString("ratingKey"))
    }

    @Test fun moviesHaveNoNeighbours() {
        ItemService.clearCaches()
        val r = routes().neighbors("m1", null)
        assertTrue(r.isNull("previous") && r.isNull("next"))
    }
}
