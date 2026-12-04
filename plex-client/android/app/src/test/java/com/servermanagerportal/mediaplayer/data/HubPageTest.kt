package com.servermanagerportal.mediaplayer.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HubPageTest {
    private val server = PlexServer("a", "Alpha", "http://10.0.0.2:32400", "ta")
    private val state = object : PlexState {
        override fun clientId() = "cid"
        override fun enabledServers() = listOf(server)
    }

    private fun rows(n: Int, from: Int = 1) = (from until from + n).joinToString(",") { """{"ratingKey":"$it","title":"T$it","type":"movie"}""" }

    private fun page(urls: MutableList<String>, body: String, shuffler: (List<org.json.JSONObject>) -> List<org.json.JSONObject> = { it }) =
        HubPage(PlexClient(state) { url, _, _ -> urls.add(url); body }, state, shuffler)

    @Test fun aPlainHubAsksForItsOwnWindowAndSaysWhenThereIsMore() {
        val urls = mutableListOf<String>()
        val out = page(urls, """{"MediaContainer":{"Metadata":[${rows(80)}]}}""")
            .hub(mapOf("path" to "a::/hubs/sections/1/x?count=36", "title" to "Top"))
        assertTrue(urls[0], urls[0].contains("/hubs/sections/1/x?"))
        assertTrue(urls[0], urls[0].contains("X-Plex-Container-Size=80") && urls[0].contains("X-Plex-Container-Start=0") && !urls[0].contains("count="))
        assertEquals(80, out.getJSONArray("items").length())
        assertTrue(out.getBoolean("hasMore"))
        assertEquals(80, out.getInt("nextStart"))
    }

    @Test fun pagedAsksFromWhereTheLastOneStopped() {
        val urls = mutableListOf<String>()
        val out = page(urls, """{"MediaContainer":{"Metadata":[${rows(10, 81)}]}}""")
            .hub(mapOf("path" to "a::/hubs/sections/1/x", "start" to "80", "size" to "120"))
        assertTrue(urls[0], urls[0].contains("X-Plex-Container-Size=120") && urls[0].contains("X-Plex-Container-Start=80"))
        assertFalse(out.getBoolean("hasMore"))
        assertEquals(90, out.getInt("nextStart"))
    }

    @Test fun aRandomRowIsShuffledAndMarked() {
        val urls = mutableListOf<String>()
        val out = page(urls, """{"MediaContainer":{"Metadata":[${rows(3)}]}}""", { it.reversed() })
            .hub(mapOf("path" to "a::/library/sections/1/all?type=1&sort=random"))
        assertTrue(out.getBoolean("random"))
        assertEquals("3", out.getJSONArray("items").getJSONObject(0).getString("ratingKey"))
    }

    @Test fun noServerOrPathIsAnEmptyList() {
        val out = page(mutableListOf(), "{}").hub(mapOf("title" to "X"))
        assertEquals(0, out.getJSONArray("items").length())
    }
}
